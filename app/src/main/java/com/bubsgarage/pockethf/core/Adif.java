package com.bubsgarage.pockethf.core;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/** ADIF 3 log records, the format QRZ, LoTW, ClubLog and every logging program import. */
public final class Adif {
    private Adif() {}

    public static String header(String appVersion) {
        return "PocketHF ADIF export\n"
                + field("ADIF_VER", "3.1.4")
                + field("PROGRAMID", "PocketHF")
                + field("PROGRAMVERSION", appVersion)
                + "<EOH>\n";
    }

    public static String record(Sequencer.Qso q) {
        SimpleDateFormat d = new SimpleDateFormat("yyyyMMdd", Locale.US), t = new SimpleDateFormat("HHmmss", Locale.US);
        d.setTimeZone(TimeZone.getTimeZone("UTC"));
        t.setTimeZone(TimeZone.getTimeZone("UTC"));
        StringBuilder sb = new StringBuilder();
        sb.append(field("CALL", q.call));
        if (!q.grid.isEmpty()) sb.append(field("GRIDSQUARE", q.grid));
        if (q.modeName.equals("PSK31")) sb.append(field("MODE", "PSK")).append(field("SUBMODE", "PSK31"));
        else if (q.modeName.equals("JS8")) sb.append(field("MODE", "MFSK")).append(field("SUBMODE", "JS8"));
        else if (!q.modeName.isEmpty()) sb.append(field("MODE", q.modeName));
        else if (q.mode == Mode.FT4) sb.append(field("MODE", "MFSK")).append(field("SUBMODE", "FT4"));
        else sb.append(field("MODE", "FT8"));
        if (!q.rstSent.isEmpty()) sb.append(field("RST_SENT", q.rstSent));
        if (!q.rstRcvd.isEmpty()) sb.append(field("RST_RCVD", q.rstRcvd));
        sb.append(field("QSO_DATE", d.format(new Date(q.startUtc))));
        sb.append(field("TIME_ON", t.format(new Date(q.startUtc))));
        sb.append(field("QSO_DATE_OFF", d.format(new Date(q.endUtc))));
        sb.append(field("TIME_OFF", t.format(new Date(q.endUtc))));
        if (!q.band.isEmpty()) sb.append(field("BAND", q.band.toLowerCase(Locale.US)));
        if (q.dialKhz > 0) sb.append(field("FREQ", String.format(Locale.US, "%.6f", (q.dialKhz * 1000 + q.txHz) / 1e6)));
        if (!q.myCall.isEmpty()) sb.append(field("STATION_CALLSIGN", q.myCall));
        if (!q.myGrid.isEmpty()) sb.append(field("MY_GRIDSQUARE", q.myGrid));
        if (!q.myPark.isEmpty()) {
            // both ways: MY_SIG / MY_SIG_INFO for POTA's uploader, MY_POTA_REF (ADIF 3.1.4) for newer loggers
            sb.append(field("MY_SIG", "POTA")).append(field("MY_SIG_INFO", q.myPark)).append(field("MY_POTA_REF", q.myPark));
        }
        if (!q.theirPark.isEmpty()) {
            sb.append(field("SIG", "POTA")).append(field("SIG_INFO", q.theirPark)).append(field("POTA_REF", q.theirPark));
        }
        sb.append("<EOR>\n");
        return sb.toString();
    }

    static String field(String name, String value) {
        return "<" + name + ":" + value.length() + ">" + value + " ";
    }

    /** Reads back the records PocketHF wrote (for the log screen). Unknown fields are skipped. */
    public static List<Sequencer.Qso> parse(String text) {
        List<Sequencer.Qso> out = new ArrayList<>();
        int eoh = text.toUpperCase(Locale.US).indexOf("<EOH>");
        int i = eoh < 0 ? 0 : eoh + 5;
        Sequencer.Qso q = new Sequencer.Qso();
        String date = "", time = "", dateOff = "", timeOff = "";
        while (true) {
            int lt = text.indexOf('<', i);
            if (lt < 0) break;
            int gt = text.indexOf('>', lt);
            if (gt < 0) break;
            String tag = text.substring(lt + 1, gt);
            String[] p = tag.split(":");
            String name = p[0].toUpperCase(Locale.US);
            if (name.equals("EOR")) {
                q.startUtc = parseTime(date, time);
                q.endUtc = parseTime(dateOff.isEmpty() ? date : dateOff, timeOff.isEmpty() ? time : timeOff);
                out.add(q);
                q = new Sequencer.Qso();
                date = time = dateOff = timeOff = "";
                i = gt + 1;
                continue;
            }
            int len = 0;
            try {
                len = p.length > 1 ? Integer.parseInt(p[1].trim()) : 0;
            } catch (NumberFormatException ignored) {
            }
            int end = Math.min(text.length(), gt + 1 + len);
            String v = text.substring(gt + 1, end);
            i = end;
            switch (name) {
                case "CALL": q.call = v; break;
                case "GRIDSQUARE": q.grid = v; break;
                case "MODE":
                    if (v.equals("FT8")) q.mode = Mode.FT8;
                    else if (v.equals("CW") || v.equals("RTTY")) q.modeName = v;
                    break;
                case "SUBMODE":
                    if (v.equals("FT4")) q.mode = Mode.FT4;
                    else if (v.equals("PSK31")) q.modeName = "PSK31";
                    else if (v.equals("JS8")) q.modeName = "JS8";
                    break;
                case "RST_SENT": q.rstSent = v; break;
                case "RST_RCVD": q.rstRcvd = v; break;
                case "QSO_DATE": date = v; break;
                case "TIME_ON": time = v; break;
                case "QSO_DATE_OFF": dateOff = v; break;
                case "TIME_OFF": timeOff = v; break;
                case "BAND": q.band = v; break;
                case "FREQ":
                    try {
                        q.dialKhz = Double.parseDouble(v) * 1000;
                    } catch (NumberFormatException ignored) {
                    }
                    break;
                case "STATION_CALLSIGN": q.myCall = v; break;
                case "MY_GRIDSQUARE": q.myGrid = v; break;
                case "MY_SIG_INFO": case "MY_POTA_REF": q.myPark = v; break;
                case "SIG_INFO": case "POTA_REF": q.theirPark = v; break;
                default: break;
            }
        }
        return out;
    }

    private static long parseTime(String date, String time) {
        try {
            String t = (time + "000000").substring(0, 6);
            SimpleDateFormat f = new SimpleDateFormat("yyyyMMddHHmmss", Locale.US);
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            return f.parse(date + t).getTime();
        } catch (Exception e) {
            return 0;
        }
    }
}
