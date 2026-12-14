package br.lab.wifisensor;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.DhcpInfo;
import android.net.Uri;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Leitura do RSSI, calibração, detecção, eventos e log. Roda na thread principal (tick de 200 ms). */
public class SensorEngine {
    public static final int TICK_MS = 200;
    public static final int WIN = 25;        // 5 s
    public static final int LONG_WIN = 150;  // 30 s
    private static final double BASE_ALPHA = (TICK_MS / 1000.0) / 30.0;

    public interface Listener {
        void onTick();
        void onEvent(Event e);
        void onRoomsChanged();
        void onCalibrationDone(RoomStore.Room r, String message);
    }

    public static class Event {
        public long start, end;
        public double peak;
        public String room;
    }

    private final Context ctx;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final WifiManager wm;
    public final RoomStore store;
    private final SharedPreferences prefs;
    private Listener listener;

    private final ArrayDeque<Double> win = new ArrayDeque<>();
    private final ArrayDeque<Double> longWin = new ArrayDeque<>();

    // ---- estado público (somente leitura para a UI)
    public boolean connected;
    public double rssi, wMean, wStd;
    public int link, freq;
    public String ssid = "", bssid = "", source = "";
    public double score;
    public float dev;
    public boolean motion;
    public RoomStore.Room ref, guess;
    public double base, meanTol = 2.5;
    public boolean rssiChanged;
    public double updateInterval = 0;   // s entre mudanças de RSSI (média móvel)
    public long motionSince;

    public boolean calibrating, calRecording;
    public String calName;
    public int calLeft;
    public float calProgress;
    public int calCount;

    public final ArrayList<Event> events = new ArrayList<>();
    public File csvFile;

    // ---- interno
    private boolean procOk = true;
    private double lastRssi = Double.NaN;
    private long lastChangeAt = 0;
    private int aboveCount;
    private long lastAboveAt, evStart;
    private int stableTicks;
    private double evPeak;
    private String evRoom = "";
    private String baseRoom;
    private long lastBaseSave;
    private long calPhaseStart;
    private final List<Double> calSamples = new ArrayList<>();
    private double calLinkSum;
    private volatile boolean trafficOn;
    private BufferedWriter csv;
    private long lastFlush;
    private boolean running;

    public SensorEngine(Context c) {
        ctx = c.getApplicationContext();
        wm = (WifiManager) ctx.getSystemService(Context.WIFI_SERVICE);
        store = new RoomStore(ctx);
        prefs = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE);
        loadEvents();
    }

    public void setListener(Listener l) { listener = l; }

    public void start() {
        if (running) return;
        running = true;
        openCsv();
        setTraffic(traffic());
        handler.post(tick);
    }

    public void stop() {
        saveBase();
        running = false;
        handler.removeCallbacks(tick);
        trafficOn = false;
        try { if (csv != null) csv.close(); } catch (Exception ignored) { }
        csv = null;
    }

    // ------------------------------------------------------------ ajustes

    public int sensitivity() { return prefs.getInt("sens", 50); }
    public float threshold() { return 2.0f - 1.6f * sensitivity() / 100f; }
    public boolean vibrate() { return prefs.getBoolean("vibrate", false); }
    public boolean traffic() { return prefs.getBoolean("traffic", true); }
    public boolean keepScreen() { return prefs.getBoolean("keepScreen", true); }
    public int calDelay() { return prefs.getInt("calDelay", 10); }
    public int calDuration() { return prefs.getInt("calDuration", 60); }
    /** "" = automático */
    public String selectedRoom() { return prefs.getString("room", ""); }
    /** 0 = rocha, 1 = malha, 2 = liso */
    public int bgStyle() { return prefs.getInt("bgStyle", 0); }
    /** 0 = sutil, 1 = média, 2 = forte */
    public int bgIntensity() { return prefs.getInt("bgIntensity", 0); }
    public boolean showInfo() { return prefs.getBoolean("showInfo", true); }
    public void setShowInfo(boolean v) { prefs.edit().putBoolean("showInfo", v).apply(); }
    public void setBgStyle(int v) { prefs.edit().putInt("bgStyle", v).apply(); }
    public void setBgIntensity(int v) { prefs.edit().putInt("bgIntensity", v).apply(); }

    public void setSensitivity(int v) { prefs.edit().putInt("sens", v).apply(); }
    public void setVibrate(boolean v) { prefs.edit().putBoolean("vibrate", v).apply(); }
    public void setKeepScreen(boolean v) { prefs.edit().putBoolean("keepScreen", v).apply(); }
    public void setCalDelay(int s) { prefs.edit().putInt("calDelay", s).apply(); }
    public void setCalDuration(int s) { prefs.edit().putInt("calDuration", s).apply(); }
    public void setTrafficEnabled(boolean v) { prefs.edit().putBoolean("traffic", v).apply(); setTraffic(v); }

    public void selectRoom(String name) {
        prefs.edit().putString("room", name == null ? "" : name).apply();
        endMotion(System.currentTimeMillis(), false);
        if (listener != null) listener.onRoomsChanged();
    }

    public boolean isAuto() { return selectedRoom().isEmpty(); }

    // ------------------------------------------------------------ calibração

    public void startCalibration(String name) {
        calName = name;
        calibrating = true;
        calRecording = false;
        calPhaseStart = System.currentTimeMillis();
        calSamples.clear();
        calLinkSum = 0;
        calProgress = 0;
        calLeft = calDelay();
        endMotion(calPhaseStart, false);
    }

    public void cancelCalibration() {
        calibrating = false;
        calRecording = false;
    }

    private void finishCalibration() {
        calibrating = false;
        calRecording = false;
        if (calSamples.size() < 50) {
            if (listener != null) listener.onCalibrationDone(null, "Calibração falhou: poucas amostras (" + calSamples.size() + ").");
            return;
        }
        RoomStore.Room r = new RoomStore.Room();
        r.name = calName;
        r.bssid = bssid;
        List<Double> cs = new ArrayList<>(calSamples.subList(Math.min(WIN, calSamples.size() / 4), calSamples.size()));
        double[] ms = meanStd(cs);
        r.mean = ms[0];
        r.std = ms[1];
        r.median = quantile(cs, 0.5);
        List<Double> absDev = new ArrayList<>();
        for (double x : cs) absDev.add(Math.abs(x - r.median));
        r.sigma = Math.max(1.4826 * quantile(absDev, 0.5), 0.5);
        List<Double> w = new ArrayList<>();
        for (int i = WIN; i <= cs.size(); i++) w.add(meanStd(cs.subList(i - WIN, i))[1]);
        double sum = 0;
        for (double x : w) sum += x;
        r.wstdMean = w.isEmpty() ? 0 : sum / w.size();
        r.wstdP95 = quantile(w, 0.95);
        double wMed = quantile(w, 0.5);
        r.noise = Math.max(quantile(w, 0.75), 0.4);
        r.contaminated = r.wstdP95 > Math.max(3 * wMed, 1.2);
        r.link = calLinkSum / calSamples.size();
        r.samples = cs.size();
        r.calibratedAt = System.currentTimeMillis();
        store.save(r);
        if (!isAuto()) prefs.edit().putString("room", r.name).apply();
        baseRoom = null;
        buzz(400, true);
        String msg = String.format(Locale.getDefault(), "%s calibrado · base %.1f dBm · ruído ±%.2f dB",
                r.name, r.median, r.noise);
        if (r.contaminated) msg += "\nHouve movimento durante a medição. Recomendo recalibrar com o cômodo vazio.";
        if (listener != null) { listener.onRoomsChanged(); listener.onCalibrationDone(r, msg); }
    }

    public void deleteRoom(String name) {
        store.delete(name);
        prefs.edit().remove("base:" + name).remove("baseAt:" + name).apply();
        if (name.equals(baseRoom)) baseRoom = null;
        if (name.equals(selectedRoom())) prefs.edit().putString("room", "").apply();
        if (listener != null) listener.onRoomsChanged();
    }

    // ------------------------------------------------------------ leitura

    private Double readProc() {
        if (!procOk) return null;
        try (BufferedReader br = new BufferedReader(new FileReader("/proc/net/wireless"))) {
            String line;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.startsWith("wlan0:")) {
                    String[] t = line.split("\\s+");
                    double v = Double.parseDouble(t[3].replace(".", ""));
                    if (v < 0 && v > -120) return v;
                }
            }
        } catch (Exception e) {
            procOk = false;
        }
        return null;
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!running) return;
            try { step(); } catch (Exception ignored) { }
            if (listener != null) listener.onTick();
            handler.postDelayed(this, TICK_MS);
        }
    };

    private void step() {
        long now = System.currentTimeMillis();
        WifiInfo info = wm.getConnectionInfo();
        int apiRssi = info == null ? -127 : info.getRssi();
        connected = !(info == null || info.getNetworkId() == -1 || apiRssi <= -127);
        rssiChanged = false;
        if (!connected) return;

        Double proc = readProc();
        rssi = proc != null ? proc : apiRssi;
        source = proc != null ? "Driver (/proc/net/wireless)" : "API do Android";
        link = info.getLinkSpeed();
        freq = info.getFrequency();
        bssid = info.getBSSID() == null ? "" : info.getBSSID();
        ssid = info.getSSID() == null ? "" : info.getSSID().replace("\"", "");

        if (Double.isNaN(lastRssi) || rssi != lastRssi) {
            if (lastChangeAt > 0) {
                double iv = (now - lastChangeAt) / 1000.0;
                updateInterval = updateInterval == 0 ? iv : updateInterval * 0.9 + iv * 0.1;
            }
            lastChangeAt = now;
            rssiChanged = !Double.isNaN(lastRssi);
            lastRssi = rssi;
        }

        push(win, rssi, WIN);
        push(longWin, rssi, LONG_WIN);
        double[] w = meanStd(win);
        wMean = w[0];
        wStd = w[1];

        if (calibrating) {
            long el = (now - calPhaseStart) / 1000;
            if (!calRecording) {
                calLeft = (int) Math.max(0, calDelay() - el);
                calProgress = 0;
                if (calLeft <= 0) { calRecording = true; calPhaseStart = now; buzz(150, true); }
            } else {
                calSamples.add(rssi);
                calLinkSum += link;
                calCount = calSamples.size();
                calLeft = (int) Math.max(0, calDuration() - el);
                calProgress = Math.min(1f, (now - calPhaseStart) / (calDuration() * 1000f));
                if (calLeft <= 0) finishCalibration();
            }
        }

        List<RoomStore.Room> rooms = store.all();
        guess = guessRoom(rooms);
        ref = isAuto() ? guess : findRoom(rooms, selectedRoom());
        if (ref == null && !isAuto()) ref = guess;

        float thr = threshold();
        score = 0;
        dev = 0;
        if (ref != null && !ref.name.equals(baseRoom)) {
            saveBase();                 // guarda a base do cômodo anterior antes de trocar
            baseRoom = ref.name;
            base = loadBase(ref);
        }
        if (ref != null && win.size() >= WIN / 2) {
            meanTol = Math.max(3 * ref.sigma, 2.5);
            double devVar = wStd / (2.0 * Math.max(ref.noise, 0.4));
            double devMean = Math.abs(wMean - base) / meanTol;
            double devInst = Math.abs(rssi - base) / Math.max(5 * ref.sigma, 4.5);
            score = Math.max(devVar, Math.max(devMean, devInst));
            dev = (float) (score / thr);
            if (!motion && devVar < 0.6) base += BASE_ALPHA * (wMean - base);
            // Nível deslocado mas estável por 60 s: o RSSI não distingue pessoa parada de mudança no
            // ambiente (porta, móvel). Encerra o evento e reancora a base para não alarmar indefinidamente.
            // Acumulador tolerante: o RSSI oscila em degraus de 1 dB, então um instante de variação
            // não zera a contagem; só oscilação sustentada (movimento real) impede a reancoragem.
            if (motion) {
                if (devVar < 0.8 * thr) stableTicks++;
                else stableTicks = Math.max(0, stableTicks - 3);
                if (stableTicks >= 60_000 / TICK_MS) {
                    base = wMean;
                    saveBase();
                    endMotion(now, true);
                    if (listener != null) listener.onRoomsChanged();
                    stableTicks = 0;
                    score = 0;
                    dev = 0;
                }
            } else stableTicks = 0;
            if (now - lastBaseSave > 30_000) saveBase();   // a base adaptativa também deriva devagar
        }

        if (!calibrating && ref != null) {
            if (score > thr) {
                aboveCount++;
                lastAboveAt = now;
                if (motion) evPeak = Math.max(evPeak, score);
                if (!motion && aboveCount >= 3) {
                    motion = true;
                    motionSince = now;
                    evStart = now;
                    evPeak = score;
                    evRoom = ref.name;
                    buzz(250, false);
                }
            } else {
                aboveCount = 0;
                if (motion && now - lastAboveAt > 3000) endMotion(now, true);
            }
        }
        logCsv(now, ref == null ? "" : ref.name);
    }

    /** Renomeia o cômodo levando junto a base salva, a seleção e o histórico de eventos. */
    public boolean renameRoom(String from, String to) {
        to = to == null ? "" : to.trim();
        if (to.isEmpty() || to.equals(from) || !store.rename(from, to)) return false;
        SharedPreferences.Editor ed = prefs.edit();
        if (prefs.contains("base:" + from)) ed.putFloat("base:" + to, prefs.getFloat("base:" + from, 0)).remove("base:" + from);
        if (prefs.contains("baseAt:" + from)) ed.putLong("baseAt:" + to, prefs.getLong("baseAt:" + from, 0)).remove("baseAt:" + from);
        if (from.equals(selectedRoom())) ed.putString("room", to);
        ed.apply();
        if (from.equals(baseRoom)) baseRoom = to;
        if (from.equals(evRoom)) evRoom = to;
        if (ref != null && from.equals(ref.name)) ref.name = to;
        if (guess != null && from.equals(guess.name)) guess.name = to;
        for (Event e : events) if (from.equals(e.room)) e.room = to;
        saveEvents();
        if (listener != null) listener.onRoomsChanged();
        return true;
    }

    private void endMotion(long now, boolean record) {
        if (!motion) { aboveCount = 0; return; }
        motion = false;
        aboveCount = 0;
        if (!record) return;
        Event e = new Event();
        e.start = evStart;
        e.end = now;
        e.peak = evPeak;
        e.room = evRoom;
        events.add(0, e);
        while (events.size() > 300) events.remove(events.size() - 1);
        saveEvents();
        if (listener != null) listener.onEvent(e);
    }

    private static RoomStore.Room findRoom(List<RoomStore.Room> rooms, String name) {
        for (RoomStore.Room r : rooms) if (r.name.equals(name)) return r;
        return null;
    }

    private RoomStore.Room guessRoom(List<RoomStore.Room> rooms) {
        RoomStore.Room best = null;
        double bestC = -1;
        for (RoomStore.Room r : rooms) {
            double c = compat(r);
            if (c > bestC) { bestC = c; best = r; }
        }
        return bestC < 0 ? null : best;
    }

    /** Similaridade 0–100 entre o sinal dos últimos 30 s e a assinatura do cômodo; -1 sem dados. */
    public double compat(RoomStore.Room r) {
        if (longWin.size() < 10) return -1;
        double m = meanStd(longWin)[0];
        boolean sameAp = r.bssid == null || r.bssid.isEmpty() || bssid.isEmpty()
                || r.bssid.equalsIgnoreCase(bssid) || "02:00:00:00:00:00".equals(bssid);
        if (!sameAp) return 0;
        double d = Math.abs(m - r.median) / Math.max(r.sigma, 1.0);   // RSSI quantizado em 1 dB
        return 100 * Math.exp(-d * d / 8);
    }

    // ------------------------------------------------------------ base persistente

    /**
     * Base salva do cômodo, se for posterior à calibração dele; senão a mediana calibrada.
     * Recalibrar invalida a base salva automaticamente (a calibração fica mais recente).
     */
    private double loadBase(RoomStore.Room r) {
        long at = prefs.getLong("baseAt:" + r.name, 0);
        if (at <= r.calibratedAt) return r.median;
        double b = prefs.getFloat("base:" + r.name, (float) r.median);
        return Math.abs(b - r.median) > 20 ? r.median : b;   // proteção contra valor absurdo
    }

    private void saveBase() {
        lastBaseSave = System.currentTimeMillis();
        if (baseRoom == null || store.get(baseRoom) == null) return;
        prefs.edit().putFloat("base:" + baseRoom, (float) base).putLong("baseAt:" + baseRoom, lastBaseSave).apply();
    }

    /** Base atual do cômodo: a em uso, se for o monitorado; senão a salva. */
    public double currentBase(RoomStore.Room r) {
        return r.name.equals(baseRoom) ? base : loadBase(r);
    }

    /** Base em uso e se ela difere da mediana calibrada (para a interface). */
    public boolean baseRestored(RoomStore.Room r) {
        return r != null && prefs.getLong("baseAt:" + r.name, 0) > r.calibratedAt;
    }

    // ------------------------------------------------------------ eventos

    private void loadEvents() {
        try {
            JSONArray a = new JSONArray(prefs.getString("events", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Event e = new Event();
                e.start = o.getLong("s"); e.end = o.getLong("e"); e.peak = o.getDouble("p"); e.room = o.optString("r");
                events.add(e);
            }
        } catch (Exception ignored) { }
    }

    private void saveEvents() {
        try {
            JSONArray a = new JSONArray();
            for (Event e : events) {
                JSONObject o = new JSONObject();
                o.put("s", e.start); o.put("e", e.end); o.put("p", e.peak); o.put("r", e.room);
                a.put(o);
            }
            prefs.edit().putString("events", a.toString()).apply();
        } catch (Exception ignored) { }
    }

    public void clearEvents() {
        events.clear();
        saveEvents();
    }

    // ------------------------------------------------------------ tráfego

    private void setTraffic(boolean on) {
        if (on == trafficOn) return;
        trafficOn = on;
        if (!on) return;
        new Thread(() -> {
            try (DatagramSocket s = new DatagramSocket()) {
                byte[] payload = new byte[32];
                while (trafficOn) {
                    DhcpInfo d = wm.getDhcpInfo();
                    if (d != null && d.gateway != 0) {
                        int g = d.gateway;
                        byte[] ip = {(byte) g, (byte) (g >> 8), (byte) (g >> 16), (byte) (g >> 24)};
                        s.send(new DatagramPacket(payload, payload.length, InetAddress.getByAddress(ip), 9));
                    }
                    Thread.sleep(50);
                }
            } catch (Exception ignored) { }
        }, "traffic").start();
    }

    public boolean trafficActive() { return trafficOn; }

    // ------------------------------------------------------------ CSV

    private void openCsv() {
        try {
            File dir = ctx.getExternalFilesDir(null);
            String day = new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date());
            csvFile = new File(dir, "wifi_" + day + ".csv");
            boolean isNew = !csvFile.exists();
            csv = new BufferedWriter(new FileWriter(csvFile, true));
            if (isNew) csv.write("timestamp;comodo;rssi_dbm;link_mbps;indice;movimento\n");
        } catch (Exception e) {
            csv = null;
        }
    }

    private void logCsv(long t, String room) {
        if (csv == null) return;
        try {
            csv.write(String.format(Locale.US, "%d;%s;%.1f;%d;%.3f;%d\n", t, room, rssi, link, score, motion ? 1 : 0));
            if (t - lastFlush > 2000) { csv.flush(); lastFlush = t; }
        } catch (Exception ignored) { }
    }

    /** Copia o CSV do dia para a pasta Downloads. */
    public String exportCsv() {
        if (csvFile == null || !csvFile.exists()) return "Nenhum registro para exportar.";
        if (Build.VERSION.SDK_INT < 29) return "Exportação requer Android 10 ou superior. Arquivo: " + csvFile.getAbsolutePath();
        try {
            if (csv != null) csv.flush();
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, csvFile.getName());
            v.put(MediaStore.MediaColumns.MIME_TYPE, "text/csv");
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            Uri uri = ctx.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) return "Não foi possível criar o arquivo em Downloads.";
            try (InputStream in = new FileInputStream(csvFile);
                 OutputStream out = ctx.getContentResolver().openOutputStream(uri)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            return "Salvo em Downloads/" + csvFile.getName();
        } catch (Exception e) {
            return "Falha ao exportar: " + e.getMessage();
        }
    }

    // ------------------------------------------------------------ util

    private void buzz(int ms, boolean always) {
        if (!always && !vibrate()) return;
        Vibrator v = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
        if (v != null) v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
    }

    private static void push(ArrayDeque<Double> q, double v, int max) {
        q.addLast(v);
        while (q.size() > max) q.removeFirst();
    }

    static double[] meanStd(Iterable<Double> xs) {
        double s = 0, s2 = 0;
        int n = 0;
        for (double x : xs) { s += x; s2 += x * x; n++; }
        if (n == 0) return new double[]{0, 0};
        double m = s / n;
        return new double[]{m, Math.sqrt(Math.max(0, s2 / n - m * m))};
    }

    static double quantile(List<Double> xs, double q) {
        if (xs.isEmpty()) return 0;
        List<Double> s = new ArrayList<>(xs);
        Collections.sort(s);
        return s.get((int) Math.min(s.size() - 1, Math.floor(s.size() * q)));
    }

    public static int channel(int f) {
        if (f >= 2412 && f <= 2472) return (f - 2407) / 5;
        if (f == 2484) return 14;
        if (f >= 5000) return (f - 5000) / 5;
        return 0;
    }
}
