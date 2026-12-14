package br.lab.wifisensor;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Guarda a "assinatura" de cada cômodo calibrado com o ambiente vazio. */
public class RoomStore {
    public static class Room {
        public String name;
        public String bssid;
        public double mean;      // RSSI médio (dBm) com o cômodo vazio
        public double std;       // desvio padrão global
        public double wstdMean;  // desvio médio em janelas de 5 s
        public double wstdP95;   // percentil 95 do desvio em janelas (ruído natural)
        public double link;      // velocidade média do link (Mbps)
        public int samples;
        public long calibratedAt;
        // v2 (robusto): mediana, sigma via MAD, ruído = p75 do desvio em janelas
        public double median, sigma, noise;
        public boolean contaminated;

        JSONObject toJson() throws Exception {
            JSONObject o = new JSONObject();
            o.put("name", name); o.put("bssid", bssid); o.put("mean", mean); o.put("std", std);
            o.put("wstdMean", wstdMean); o.put("wstdP95", wstdP95); o.put("link", link);
            o.put("samples", samples); o.put("calibratedAt", calibratedAt);
            o.put("median", median); o.put("sigma", sigma); o.put("noise", noise); o.put("contaminated", contaminated);
            return o;
        }

        static Room fromJson(JSONObject o) {
            Room r = new Room();
            r.name = o.optString("name"); r.bssid = o.optString("bssid", null);
            r.mean = o.optDouble("mean"); r.std = o.optDouble("std");
            r.wstdMean = o.optDouble("wstdMean"); r.wstdP95 = o.optDouble("wstdP95");
            r.link = o.optDouble("link", 0); r.samples = o.optInt("samples");
            r.calibratedAt = o.optLong("calibratedAt");
            r.median = o.optDouble("median", r.mean);
            r.sigma = o.optDouble("sigma", Math.max(r.std, 0.5));
            r.noise = o.optDouble("noise", Math.max(r.wstdMean, 0.4));
            r.contaminated = o.optBoolean("contaminated", false);
            return r;
        }
    }

    private final SharedPreferences prefs;

    public RoomStore(Context c) {
        prefs = c.getSharedPreferences("rooms", Context.MODE_PRIVATE);
    }

    public List<Room> all() {
        List<Room> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs.getString("list", "[]"));
            for (int i = 0; i < a.length(); i++) out.add(Room.fromJson(a.getJSONObject(i)));
        } catch (Exception ignored) { }
        return out;
    }

    public Room get(String name) {
        for (Room r : all()) if (r.name.equals(name)) return r;
        return null;
    }

    public void save(Room room) {
        List<Room> list = all();
        list.removeIf(r -> r.name.equals(room.name));
        list.add(room);
        write(list);
    }

    /** Troca o nome mantendo a assinatura; falso se o novo nome já existir ou o antigo não. */
    public boolean rename(String from, String to) {
        List<Room> list = all();
        Room found = null;
        for (Room r : list) {
            if (r.name.equals(to)) return false;
            if (r.name.equals(from)) found = r;
        }
        if (found == null) return false;
        found.name = to;
        write(list);
        return true;
    }

    public void delete(String name) {
        List<Room> list = all();
        list.removeIf(r -> r.name.equals(name));
        write(list);
    }

    private void write(List<Room> list) {
        try {
            JSONArray a = new JSONArray();
            for (Room r : list) a.put(r.toJson());
            prefs.edit().putString("list", a.toString()).apply();
        } catch (Exception ignored) { }
    }
}
