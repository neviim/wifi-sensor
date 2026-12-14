package br.lab.wifisensor;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Publica o estado do sensor no Home Assistant por MQTT (3.1.1, QoS 0), com descoberta automática:
 * o celular aparece como o dispositivo "Sensor Wi-Fi" na área sugerida (Escritório), com as entidades
 * movimento, RSSI, desvio e cômodo. Cliente mínimo, sem bibliotecas, numa thread própria.
 *
 * Tópicos: sensorwifi/<id>/state (JSON) e sensorwifi/<id>/availability (online/offline, com LWT).
 */
public class MqttPublisher {

    private static final String DISCOVERY = "homeassistant";
    private static final int KEEPALIVE_S = 30;

    private final SharedPreferences prefs;
    private final String id;            // identificador estável do aparelho
    private final String base;          // sensorwifi/<id>
    private final String version;
    private Thread worker;
    private volatile boolean running;
    private volatile Socket socket;

    // estado para a interface
    public volatile boolean connected;
    public volatile String status = "";

    // último estado recebido do motor
    private volatile boolean motion;
    private volatile double rssi = Double.NaN, deviation = Double.NaN;
    private volatile String room = "";
    private volatile boolean dirty;

    public MqttPublisher(Context c, String version) {
        prefs = c.getSharedPreferences("mqtt", Context.MODE_PRIVATE);
        String aid = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ANDROID_ID);
        id = "sensor_wifi_" + (aid == null ? "0" : aid.substring(0, Math.min(8, aid.length())));
        base = "sensorwifi/" + id;
        this.version = version;
    }

    // ------------------------------------------------------------------ configuração

    public String host() { return prefs.getString("host", ""); }
    public int port() { return prefs.getInt("port", 1883); }
    public String user() { return prefs.getString("user", ""); }
    public String pass() { return prefs.getString("pass", ""); }
    public boolean configured() { return !host().isEmpty() && !user().isEmpty(); }

    public void set(String key, String value) {
        if (value == null) return;
        value = value.trim();
        SharedPreferences.Editor e = prefs.edit();
        if (key.equals("host")) {   // aceita host ou host:porta
            int i = value.lastIndexOf(':');
            if (i > 0) {
                try { e.putInt("port", Integer.parseInt(value.substring(i + 1))); value = value.substring(0, i); }
                catch (NumberFormatException ignored) { }
            } else e.putInt("port", 1883);
        }
        e.putString(key, value).apply();
        reconnect();
    }

    public String hostPort() { return host().isEmpty() ? "" : host() + ":" + port(); }

    /** Chamado a cada tick do motor. Movimento publica na hora; o resto, a cada 5 s. */
    public void update(boolean motion, double rssi, double deviation, String room) {
        if (motion != this.motion) dirty = true;
        this.motion = motion;
        this.rssi = rssi;
        this.deviation = deviation;
        this.room = room == null ? "" : room;
    }

    // ------------------------------------------------------------------ ciclo

    public synchronized void start() {
        if (running) return;
        running = true;
        worker = new Thread(this::loop, "mqtt");
        worker.setDaemon(true);
        worker.start();
    }

    public synchronized void stop() {
        running = false;
        closeSocket();
        if (worker != null) worker.interrupt();
        worker = null;
    }

    private void reconnect() { closeSocket(); }

    private void closeSocket() {
        Socket s = socket;
        socket = null;
        if (s != null) try { s.close(); } catch (Exception ignored) { }
    }

    private void loop() {
        while (running) {
            if (!configured()) {
                connected = false;
                status = "";
                sleep(1000);
                continue;
            }
            try {
                session();
            } catch (Exception e) {
                if (!running) return;
                if (status.isEmpty() || connected) status = "sem conexão com o broker";
            }
            connected = false;
            closeSocket();
            sleep(5000);
        }
    }

    private void session() throws Exception {
        Socket s = new Socket();
        s.connect(new InetSocketAddress(host(), port()), 4000);
        s.setSoTimeout(5000);
        s.setTcpNoDelay(true);
        socket = s;
        OutputStream out = s.getOutputStream();
        DataInputStream in = new DataInputStream(s.getInputStream());

        out.write(connectPacket());
        out.flush();
        int type = in.readUnsignedByte();
        in.readUnsignedByte();
        in.readUnsignedByte();
        int rc = in.readUnsignedByte();
        if (type != 0x20) throw new Exception("resposta inesperada");
        if (rc != 0) {
            status = rc == 4 ? "usuário ou senha incorretos" : rc == 5 ? "não autorizado pelo broker" : "recusado (código " + rc + ")";
            throw new Exception(status);
        }
        connected = true;
        status = "";
        publishDiscovery(out);
        publish(out, base + "/availability", "online", true);
        publishState(out);

        long lastState = System.currentTimeMillis(), lastPing = lastState;
        while (running && socket == s) {
            long now = System.currentTimeMillis();
            if (dirty || now - lastState >= 5000) { publishState(out); lastState = now; }
            if (now - lastPing >= (KEEPALIVE_S - 5) * 1000L) {
                out.write(new byte[]{(byte) 0xC0, 0});   // PINGREQ
                out.flush();
                lastPing = now;
            }
            // descarta o que o broker enviar (PINGRESP); detecta conexão fechada
            s.setSoTimeout(200);
            try {
                while (in.available() > 0) if (in.read() < 0) throw new Exception("fechada");
            } catch (java.net.SocketTimeoutException ignored) { }
            sleep(200);
        }
        if (socket == s) {   // saída limpa: avisa offline e desconecta
            try {
                publish(out, base + "/availability", "offline", true);
                out.write(new byte[]{(byte) 0xE0, 0});
                out.flush();
            } catch (Exception ignored) { }
        }
    }

    private void publishState(OutputStream out) throws Exception {
        dirty = false;
        JSONObject j = new JSONObject();
        j.put("motion", motion ? "ON" : "OFF");
        if (!Double.isNaN(rssi)) j.put("rssi", Math.round(rssi));
        if (!Double.isNaN(deviation)) j.put("deviation", Math.round(deviation));
        j.put("room", room.isEmpty() ? "—" : room);
        publish(out, base + "/state", j.toString(), false);
    }

    private void publishDiscovery(OutputStream out) throws Exception {
        JSONObject dev = new JSONObject();
        dev.put("identifiers", new JSONArray().put(id));
        dev.put("name", "Sensor Wi-Fi");
        dev.put("manufacturer", "Samsung");
        dev.put("model", "Galaxy J8 · detecção por RSSI");
        dev.put("sw_version", version);
        dev.put("suggested_area", "Escritório");

        entity(out, dev, "binary_sensor", "movimento", "Movimento", "{{ value_json.motion }}", "motion", null, null, "mdi:motion-sensor");
        entity(out, dev, "sensor", "rssi", "Sinal Wi-Fi", "{{ value_json.rssi }}", "signal_strength", "dBm", "measurement", null);
        entity(out, dev, "sensor", "desvio", "Desvio", "{{ value_json.deviation }}", null, "%", "measurement", "mdi:chart-bell-curve");
        entity(out, dev, "sensor", "comodo", "Cômodo", "{{ value_json.room }}", null, null, null, "mdi:home-search");
    }

    private void entity(OutputStream out, JSONObject dev, String component, String key, String name, String tpl,
                        String deviceClass, String unit, String stateClass, String icon) throws Exception {
        JSONObject c = new JSONObject();
        c.put("name", name);
        c.put("unique_id", id + "_" + key);
        c.put("default_entity_id", component + ".sensor_wifi_" + key);
        c.put("state_topic", base + "/state");
        c.put("value_template", tpl);
        c.put("availability_topic", base + "/availability");
        c.put("device", dev);
        if (deviceClass != null) c.put("device_class", deviceClass);
        if (unit != null) c.put("unit_of_measurement", unit);
        if (stateClass != null) c.put("state_class", stateClass);
        if (icon != null) c.put("icon", icon);
        if (component.equals("binary_sensor")) { c.put("payload_on", "ON"); c.put("payload_off", "OFF"); }
        if (key.equals("rssi")) c.put("entity_category", "diagnostic");
        publish(out, DISCOVERY + "/" + component + "/" + id + "/" + key + "/config", c.toString(), true);
    }

    // ------------------------------------------------------------------ pacotes MQTT 3.1.1

    private byte[] connectPacket() {
        ByteArrayOutputStream v = new ByteArrayOutputStream();
        str(v, "MQTT");
        v.write(4);                                         // nível do protocolo 3.1.1
        int flags = 0x02 | 0x04 | 0x20 | 0x80;              // sessão limpa, LWT, LWT retido, usuário
        if (!pass().isEmpty()) flags |= 0x40;
        v.write(flags);
        v.write(0); v.write(KEEPALIVE_S);
        str(v, id + String.format(Locale.ROOT, "_%04x", (int) (Math.random() * 0xffff)));
        str(v, base + "/availability");
        str(v, "offline");
        str(v, user());
        if (!pass().isEmpty()) str(v, pass());
        return packet(0x10, v.toByteArray());
    }

    private static void publish(OutputStream out, String topic, String payload, boolean retain) throws Exception {
        ByteArrayOutputStream v = new ByteArrayOutputStream();
        str(v, topic);
        byte[] p = payload.getBytes(StandardCharsets.UTF_8);
        v.write(p, 0, p.length);
        out.write(packet(0x30 | (retain ? 1 : 0), v.toByteArray()));
        out.flush();
    }

    private static byte[] packet(int header, byte[] body) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(header);
        int len = body.length;
        do {
            int b = len % 128;
            len /= 128;
            if (len > 0) b |= 0x80;
            o.write(b);
        } while (len > 0);
        o.write(body, 0, body.length);
        return o.toByteArray();
    }

    private static void str(ByteArrayOutputStream o, String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        o.write(b.length >> 8);
        o.write(b.length & 0xff);
        o.write(b, 0, b.length);
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }
}
