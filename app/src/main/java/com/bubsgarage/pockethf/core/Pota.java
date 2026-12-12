package com.bubsgarage.pockethf.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * Parks on the Air: park references, self-spotting and finding the park you're in. The spot and the
 * park list follow ZBM2 Field Tools in hConsole by KO6EJV (MIT): POST JSON to api.pota.app/spot, and
 * POTA's all_parks_ext.csv for park locations.
 */
public final class Pota {
    private Pota() {}

    public static final String SPOT_URL = "https://api.pota.app/spot";
    public static final String PARKS_URL = "https://pota.app/all_parks_ext.csv";
    /** POTA activations need 10 contacts. */
    public static final int ACTIVATION_QSOS = 10;

    /** Cleans up a typed park reference: "us 1234" -> "US-1234". Returns "" if it isn't one. */
    public static String cleanRef(String s) {
        if (s == null) return "";
        String r = s.trim().toUpperCase(Locale.US).replace(' ', '-').replace("--", "-");
        if (!r.contains("-")) {
            // "US1234" -> "US-1234"
            int i = 0;
            while (i < r.length() && !Character.isDigit(r.charAt(i))) i++;
            // a prefix can itself contain a digit (4X, 9M): only split at the last run of digits
            int j = r.length();
            while (j > 0 && Character.isDigit(r.charAt(j - 1))) j--;
            if (j > 0 && j < r.length()) r = r.substring(0, j) + "-" + r.substring(j);
        }
        return r.matches("[A-Z0-9]{1,4}-[0-9]{4,5}") ? r : "";
    }

    /** POTA's mode names for a spot. */
    public static String spotMode(String mode) {
        switch (mode) {
            case "FT8": case "FT4": case "CW": return mode;
            default: return "DATA";   // RTTY, PSK31
        }
    }

    public static String spotJson(String activator, String ref, double khz, String mode, String comment) {
        return "{\"activator\":" + q(activator) + ",\"spotter\":" + q(activator) + ",\"reference\":" + q(ref)
                + ",\"frequency\":" + q(String.format(Locale.US, "%.1f", khz)) + ",\"mode\":" + q(spotMode(mode))
                + ",\"source\":\"Web\",\"comments\":" + q(comment == null ? "" : comment) + "}";
    }

    private static String q(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c < 0x20) b.append(String.format(Locale.US, "\\u%04x", (int) c));
            else b.append(c);
        }
        return b.append('"').toString();
    }

    /** Posts a self-spot. Returns null when POTA took it, else what went wrong. */
    public static String postSpot(String activator, String ref, double khz, String mode, String comment, String ua) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(SPOT_URL).openConnection();
            c.setRequestMethod("POST");
            c.setConnectTimeout(15000);
            c.setReadTimeout(15000);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("User-Agent", ua);
            byte[] body = spotJson(activator, ref, khz, mode, comment).getBytes(StandardCharsets.UTF_8);
            try (OutputStream o = c.getOutputStream()) {
                o.write(body);
            }
            int code = c.getResponseCode();
            if (code >= 200 && code < 300) return null;
            return "POTA answered " + code;
        } catch (IOException e) {
            return "no internet? (" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()) + ")";
        } finally {
            if (c != null) c.disconnect();
        }
    }

    // ------------------------------------------------------------ parks near you

    public static final class Park {
        public final String ref, name;
        public final double lat, lon, km;

        Park(String ref, String name, double lat, double lon, double km) {
            this.ref = ref;
            this.name = name;
            this.lat = lat;
            this.lon = lon;
            this.km = km;
        }
    }

    /** The n active parks closest to lat/lon, read from POTA's park list (CSV with a header row). */
    public static List<Park> nearest(InputStream csv, double lat, double lon, int n) throws IOException {
        List<Park> best = new ArrayList<>();
        BufferedReader r = new BufferedReader(new InputStreamReader(csv, StandardCharsets.UTF_8));
        String head = r.readLine();
        if (head == null) return best;
        if (head.startsWith("﻿")) head = head.substring(1);
        List<String> h = splitCsv(head);
        int iRef = h.indexOf("reference"), iName = h.indexOf("name"), iAct = h.indexOf("active"),
                iLat = h.indexOf("latitude"), iLon = h.indexOf("longitude");
        if (iRef < 0 || iLat < 0 || iLon < 0) throw new IOException("park list has an unexpected layout");
        String line;
        while ((line = r.readLine()) != null) {
            List<String> f = splitCsv(line);
            try {
                if (iAct >= 0 && iAct < f.size()) {
                    String a = f.get(iAct).trim();
                    if (!(a.equals("1") || a.equalsIgnoreCase("true"))) continue;
                }
                double pl = Double.parseDouble(f.get(iLat)), po = Double.parseDouble(f.get(iLon));
                double km = Grid.km(lat, lon, pl, po);
                if (best.size() == n && km >= best.get(n - 1).km) continue;
                Park p = new Park(f.get(iRef).trim(), iName >= 0 && iName < f.size() ? f.get(iName).trim() : "", pl, po, km);
                int at = 0;
                while (at < best.size() && best.get(at).km <= km) at++;
                best.add(at, p);
                if (best.size() > n) best.remove(best.size() - 1);
            } catch (RuntimeException ignored) {
                // short or malformed line
            }
        }
        return best;
    }

    /** Splits one CSV line, honouring "quoted, fields" and "" escapes. */
    static List<String> splitCsv(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQ = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (inQ) {
                if (c == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        cur.append('"');
                        i++;
                    } else {
                        inQ = false;
                    }
                } else {
                    cur.append(c);
                }
            } else if (c == '"') {
                inQ = true;
            } else if (c == ',') {
                out.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        out.add(cur.toString());
        return out;
    }

    // ------------------------------------------------------------ activations

    public static final class Activation {
        public final String park, date;            // date as yyyyMMdd UTC
        public final List<Sequencer.Qso> qsos = new ArrayList<>();

        Activation(String park, String date) {
            this.park = park;
            this.date = date;
        }
    }

    public static String utcDate(long ms) {
        SimpleDateFormat d = new SimpleDateFormat("yyyyMMdd", Locale.US);
        d.setTimeZone(TimeZone.getTimeZone("UTC"));
        return d.format(new Date(ms));
    }

    /** Contacts made from a park, grouped by park and UTC day (POTA's activation), newest first. */
    public static List<Activation> activations(List<Sequencer.Qso> log) {
        Map<String, Activation> m = new LinkedHashMap<>();
        for (Sequencer.Qso q : log) {
            if (q.myPark.isEmpty()) continue;
            String d = utcDate(q.startUtc), k = q.myPark + "|" + d;
            Activation a = m.get(k);
            if (a == null) m.put(k, a = new Activation(q.myPark, d));
            a.qsos.add(q);
        }
        List<Activation> out = new ArrayList<>(m.values());
        out.sort((a, b) -> b.date.compareTo(a.date) != 0 ? b.date.compareTo(a.date) : a.park.compareTo(b.park));
        return out;
    }

    /** Contacts from this park today (UTC), the count POTA's 10-contact rule goes by. */
    public static int todayCount(List<Sequencer.Qso> log, String park, long nowUtc) {
        String d = utcDate(nowUtc);
        int n = 0;
        for (Sequencer.Qso q : log) if (park.equals(q.myPark) && d.equals(utcDate(q.startUtc))) n++;
        return n;
    }

    /** POTA's suggested upload name: N0CALL@US-1234-20261208.adi */
    public static String fileName(String call, String park, String date) {
        return call.replace('/', '_') + "@" + park + "-" + date + ".adi";
    }
}
