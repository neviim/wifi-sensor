package br.lab.wifisensor;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Lê no Home Assistant (API REST) os dados de um radar de presença LD2450 (ESPHome)
 * e/ou de um sensor de presença qualquer, como um PIR.
 *
 * Radar: a partir do nome do dispositivo ESPHome (ex.: "ld2450_escritorio") usa as entidades padrão
 *   sensor.<disp>_presence_target_count e sensor.<disp>_target_{1..3}_{x,y} (mm).
 * Presença: um binary_sensor qualquer (ex.: binary_sensor.pir_motion_sensor_movimento).
 *
 * Consulta a cada 1 s numa thread própria; a interface só lê os campos voláteis.
 */
public class HaClient {

    public static final int MAX_TARGETS = 3;
    private static final long PERIOD_MS = 1000;

    private final SharedPreferences prefs;
    private Thread worker;
    private volatile boolean running;

    // estado lido pela interface
    public volatile boolean ok;              // última consulta bem-sucedida
    public volatile String error = "";       // mensagem curta do último erro
    public volatile int count = -1;          // pessoas no radar (-1 = desconhecido/sem radar)
    public final float[] tx = new float[MAX_TARGETS], ty = new float[MAX_TARGETS];   // mm, radar na origem
    public volatile int presence = -1;       // 1 presença, 0 livre, -1 desconhecido
    public volatile String presenceName = "";
    public volatile long updatedAt;

    public HaClient(Context c) {
        prefs = c.getSharedPreferences("ha", Context.MODE_PRIVATE);
    }

    // ------------------------------------------------------------------ configuração

    public String url() { return prefs.getString("url", ""); }
    public String token() { return prefs.getString("token", ""); }
    public String radar() { return prefs.getString("radar", ""); }
    public String presenceEntity() { return prefs.getString("presence", ""); }

    public boolean configured() {
        return !url().isEmpty() && !token().isEmpty() && (!radar().isEmpty() || !presenceEntity().isEmpty());
    }
    public boolean radarEnabled() { return configured() && !radar().isEmpty(); }

    public void set(String key, String value) {
        if (value == null) return;
        value = value.trim();
        if (key.equals("url")) {
            while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
            if (!value.isEmpty() && !value.startsWith("http")) value = "http://" + value;
        }
        if (key.equals("radar")) {   // aceita "ld2450_x" ou uma entidade completa do dispositivo
            value = value.replaceFirst("^(sensor|binary_sensor)\\.", "")
                    .replaceFirst("_(presence_target_count|target_\\d_[xy]|presence)$", "");
        }
        prefs.edit().putString(key, value).apply();
        resetState();
    }

    private void resetState() {
        ok = false; error = ""; count = -1; presence = -1; presenceName = ""; updatedAt = 0;
    }

    // ------------------------------------------------------------------ ciclo

    public synchronized void start() {
        if (running) return;
        running = true;
        worker = new Thread(this::loop, "ha-client");
        worker.setDaemon(true);
        worker.start();
    }

    public synchronized void stop() {
        running = false;
        if (worker != null) worker.interrupt();
        worker = null;
    }

    private void loop() {
        while (running) {
            long t0 = System.currentTimeMillis();
            if (configured()) poll();
            long wait = PERIOD_MS - (System.currentTimeMillis() - t0);
            try { Thread.sleep(Math.max(200, wait)); } catch (InterruptedException e) { return; }
        }
    }

    private void poll() {
        String base = url(), tok = token();
        try {
            String pe = presenceEntity();
            if (!pe.isEmpty()) {
                JSONObject s = get(base, tok, pe);
                String st = s.optString("state");
                presence = st.equals("on") ? 1 : st.equals("off") ? 0 : -1;
                presenceName = s.optJSONObject("attributes") != null
                        ? s.optJSONObject("attributes").optString("friendly_name", pe) : pe;
            }
            String dev = radar();
            if (!dev.isEmpty()) {
                int n = (int) num(get(base, tok, "sensor." + dev + "_presence_target_count"), -1);
                n = Math.min(n, MAX_TARGETS);
                for (int i = 0; i < Math.max(n, 0); i++) {
                    tx[i] = (float) num(get(base, tok, "sensor." + dev + "_target_" + (i + 1) + "_x"), 0);
                    ty[i] = (float) num(get(base, tok, "sensor." + dev + "_target_" + (i + 1) + "_y"), 0);
                }
                count = n;
            }
            ok = true;
            error = "";
            updatedAt = System.currentTimeMillis();
        } catch (HttpError e) {
            ok = false;
            error = e.code == 401 ? "token recusado (401)" : e.code == 404 ? "entidade não encontrada: " + e.what
                    : "HTTP " + e.code;
        } catch (Exception e) {
            ok = false;
            error = "sem conexão com o Home Assistant";
        }
    }

    private static double num(JSONObject s, double def) {
        try { return Double.parseDouble(s.optString("state")); } catch (Exception e) { return def; }
    }

    private static final class HttpError extends Exception {
        final int code; final String what;
        HttpError(int code, String what) { super("HTTP " + code); this.code = code; this.what = what; }
    }

    private static JSONObject get(String base, String token, String entity) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(base + "/api/states/" + entity).openConnection();
        c.setConnectTimeout(3000);
        c.setReadTimeout(3000);
        c.setRequestProperty("Authorization", "Bearer " + token);
        c.setRequestProperty("Content-Type", "application/json");
        int code = c.getResponseCode();
        if (code != 200) {
            InputStream es = c.getErrorStream();
            if (es != null) es.close();   // devolve a conexão ao pool (keep-alive)
            throw new HttpError(code, entity);
        }
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[2048];
            int r;
            while ((r = in.read(buf)) > 0) bo.write(buf, 0, r);
            return new JSONObject(bo.toString("UTF-8"));
        }
    }
}
