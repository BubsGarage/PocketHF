import com.bubsgarage.pockethf.core.*;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** POTA pieces: park references, the spot message, the park finder, activations and ADIF fields. */
public class PotaTest {
    static int fails = 0;

    static void check(String what, boolean ok) {
        System.out.println("  " + (ok ? "ok  " : "BAD ") + what);
        if (!ok) fails++;
    }

    public static void main(String[] a) throws Exception {
        check("US-1234 stays", Pota.cleanRef("US-1234").equals("US-1234"));
        check("us 1234 -> US-1234", Pota.cleanRef("us 1234").equals("US-1234"));
        check("us1234 -> US-1234", Pota.cleanRef("us1234").equals("US-1234"));
        check("4X-0001 (digit in prefix)", Pota.cleanRef("4x-0001").equals("4X-0001"));
        check("US-12345 (5 digits)", Pota.cleanRef("US-12345").equals("US-12345"));
        check("rejects HELLO", Pota.cleanRef("HELLO").isEmpty());
        check("rejects US-12", Pota.cleanRef("US-12").isEmpty());

        String js = Pota.spotJson("N0CALL", "US-1234", 28074, "FT8", "via \"PocketHF\"");
        check("spot JSON " + js, js.equals("{\"activator\":\"N0CALL\",\"spotter\":\"N0CALL\",\"reference\":\"US-1234\","
                + "\"frequency\":\"28074.0\",\"mode\":\"FT8\",\"source\":\"Web\",\"comments\":\"via \\\"PocketHF\\\"\"}"));
        check("CW spot keeps CW", Pota.spotJson("A", "US-1", 28050.7, "CW", "").contains("\"frequency\":\"28050.7\",\"mode\":\"CW\""));
        check("PSK31 spot is DATA", Pota.spotJson("A", "US-1", 28120.9, "PSK31", "").contains("\"mode\":\"DATA\""));

        String csv = "﻿reference,name,active,entityId,locationDesc,latitude,longitude,grid\n"
                + "US-0001,\"Far Park, Maine\",1,291,US-ME,44.35,-68.21,FN54\n"
                + "US-1111,Near Park,1,291,US-MN,44.95,-93.10,EN34\n"
                + "US-2222,\"Closed \"\"Old\"\" Park\",0,291,US-MN,44.950,-93.100,EN34\n"
                + "US-3333,Second Park,1,291,US-MN,45.10,-93.25,EN35\n"
                + "broken line\n"
                + "US-4444,Third Park,1,291,US-MN,45.80,-94.20,EN25\n";
        List<Pota.Park> near = Pota.nearest(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), 44.94, -93.09, 3);
        StringBuilder names = new StringBuilder();
        for (Pota.Park p : near) names.append(p.ref).append(String.format(" %.1fkm ", p.km));
        check("nearest active parks in order: " + names, near.size() == 3 && near.get(0).ref.equals("US-1111")
                && near.get(1).ref.equals("US-3333") && near.get(2).ref.equals("US-4444") && near.get(0).km < 2);
        check("quoted name with comma", Pota.nearest(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), 44.3, -68.2, 1)
                .get(0).name.equals("Far Park, Maine"));

        // activations and ADIF
        List<Sequencer.Qso> log = new ArrayList<>();
        long day1 = 1765152000000L;   // 2025-12-08 00:00 UTC
        for (int i = 0; i < 12; i++) log.add(qso("W" + i + "AW", "US-1111", day1 + i * 60000L));
        log.add(qso("K1ABC", "US-3333", day1 + 3600000L));
        log.add(qso("N0CALL", "", day1));
        log.add(qso("W9XYZ", "US-1111", day1 + 86400000L));
        List<Pota.Activation> acts = Pota.activations(log);
        check("3 activations, newest first", acts.size() == 3 && acts.get(0).date.equals("20251209")
                && acts.get(1).park.equals("US-1111") && acts.get(1).qsos.size() == 12);
        check("today count", Pota.todayCount(log, "US-1111", day1 + 5000) == 12);
        check("file name", Pota.fileName("N0CALL", "US-1111", "20251208").equals("N0CALL@US-1111-20251208.adi")
                && Pota.fileName("N0CALL/P", "US-1", "x").startsWith("N0CALL_P@"));
        Sequencer.Qso q = qso("W1AW", "US-1111", day1);
        q.theirPark = "US-0001";
        String rec = Adif.record(q);
        check("ADIF has POTA fields", rec.contains("<MY_SIG:4>POTA") && rec.contains("<MY_SIG_INFO:7>US-1111")
                && rec.contains("<SIG_INFO:7>US-0001") && rec.contains("<POTA_REF:7>US-0001"));
        Sequencer.Qso back = Adif.parse(Adif.header("t") + rec).get(0);
        check("ADIF reads parks back", back.myPark.equals("US-1111") && back.theirPark.equals("US-0001"));
        check("no park, no POTA fields", !Adif.record(qso("W1AW", "", day1)).contains("SIG"));

        System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
        if (fails > 0) System.exit(1);
    }

    static Sequencer.Qso qso(String call, String park, long t) {
        Sequencer.Qso q = new Sequencer.Qso();
        q.call = call;
        q.myPark = park;
        q.startUtc = q.endUtc = t;
        q.mode = Mode.FT8;
        q.band = "10m";
        q.dialKhz = 28074;
        q.txHz = 1500;
        return q;
    }
}
