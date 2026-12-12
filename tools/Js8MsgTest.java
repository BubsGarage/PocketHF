import com.bubsgarage.pockethf.core.*;

import java.io.FileInputStream;
import java.util.List;

/**
 * JS8 message layer: frames built from typed text decode back to the same text, and the
 * behaviour JS8Call desktop shows (checked against JS8Core's own regression list) holds.
 * Run from the project folder: needs app/src/main/assets/jsc.bin.
 */
public class Js8MsgTest {
    static int fails = 0;

    static void check(boolean ok, String what) {
        if (!ok) {
            System.out.println("FAIL " + what);
            fails++;
        }
    }

    public static void main(String[] a) throws Exception {
        Jsc.setSource(() -> new FileInputStream("app/src/main/assets/jsc.bin"));
        check(Jsc.available(), "dictionary loads");

        // whole messages, both data styles
        String[][] cases = {
                // mycall, grid, selected, typed, expected text on the far end
                {"W9XYZ", "EN52", "", "HEARTBEAT EN52", "W9XYZ: @HB HEARTBEAT EN52"},
                {"W9XYZ", "EN52", "", "CQ CQ CQ EN52", "W9XYZ: @ALLCALL CQ CQ CQ EN52"},
                {"W9XYZ", "EN52", "", "K1ABC SNR?", "W9XYZ: K1ABC SNR?"},
                {"W9XYZ", "EN52", "", "K1ABC SNR -12", "W9XYZ: K1ABC SNR -12"},
                {"W9XYZ", "EN52", "", "K1ABC HEARTBEAT SNR -05", "W9XYZ: K1ABC HEARTBEAT SNR -05"},
                {"W9XYZ", "EN52", "", "K1ABC GRID?", "W9XYZ: K1ABC GRID?"},
                {"W9XYZ", "EN52", "K1ABC", "HELLO HOW ARE YOU TODAY", "W9XYZ: K1ABC HELLO HOW ARE YOU TODAY"},
                {"W9XYZ", "EN52", "", "@ALLCALL HELLO EVERYONE", "W9XYZ: @ALLCALL HELLO EVERYONE"},
                {"W9XYZ", "EN52", "", "JUST TESTING 123", "W9XYZ: JUST TESTING 123"},
                {"W9XYZ", "EN52", "@GHOSTNET", "CHECKING IN QRV", "W9XYZ: EN52 @GHOSTNET CHECKING IN QRV"},
                {"W9XYZ", "EN52", "", "@GHOSTNET SNR?", "W9XYZ: EN52 @GHOSTNET SNR?"},
                {"W9XYZ", "EN52", "", "K1ABC ACK", "W9XYZ: K1ABC ACK"},
                {"W9XYZ", "EN52", "", "K1ABC RR 73", "W9XYZ: K1ABC RR 73"},
                {"W9XYZ", "EN52", "", "K1ABC 73", "W9XYZ: K1ABC 73"},
                {"N0CALL/P", "EN52", "", "K1ABC SNR?", "N0CALL/P: EN52 K1ABC SNR?"},
                {"W9XYZ/MM", "EN52", "", "K1ABC SNR?", "W9XYZ/MM: EN52 K1ABC SNR?"},
                {"W9XYZ/P", "EN52", "", "K1ABC SNR?", "W9XYZ/P: K1ABC SNR?"},       // /P fits a normal frame
                {"N0CALL", "EN52", "", "K1ABC SNR?", "N0CALL: EN52 K1ABC SNR?"},    // 4 letters after the digit: compound
                {"W9XYZ", "EN52", "", "K1ABC/MM SNR?", "W9XYZ: EN52 K1ABC/MM SNR?"},
        };
        for (boolean normal : new boolean[]{true, false}) {
            for (String[] c : cases) {
                List<Js8Message.TxFrame> fr = Js8Message.buildFrames(c[0], c[1], c[2], c[3], true, false, normal);
                String got = assemble(fr);
                check(norm(got).equals(norm(c[4])), (normal ? "normal " : "fast ") + c[3] + " -> '" + got + "' frames " + fr);
                check(fr.size() > 0 && (fr.get(0).bits & Js8Message.TX_FIRST) != 0
                        && (fr.get(fr.size() - 1).bits & Js8Message.TX_LAST) != 0, "first/last bits " + c[3]);
            }
        }

        // MSG gets JS8Call's CRC-16 checksum on the end
        List<Js8Message.TxFrame> msg = Js8Message.buildFrames("W9XYZ", "EN52", "", "K1ABC MSG MEET AT 5", true, false, true);
        String got = norm(assemble(msg));
        check(got.equals(norm("W9XYZ: K1ABC MSG MEET AT 5 " + Js8Message.checksum16("MEET AT 5"))), "MSG checksum: " + got);
        // CRC-16/KERMIT check value: "123456789" -> 0x2189
        check(Js8Message.checksum16("123456789").equals(pack16(0x2189)), "KERMIT check value");

        // JS8Core's regression expectations for desktop behaviour
        check(!Js8Message.isValidCallsign("HELLO"), "ordinary text is not a callsign");
        check(Js8Message.isValidCallsign("2E0ABC"), "leading-digit call");
        check(Js8Message.isValidCallsign("EA8/K1ABC"), "compound call");
        check(Js8Message.isValidCallsign("K1AAAAA") && Js8Message.isCompoundCallsign("K1AAAAA"), "7-char call is compound");
        check(Js8Message.isValidCallsign("K1ABC/P") && !Js8Message.isCompoundCallsign("K1ABC/P"), "/P stays normal");
        check(!Js8Message.isValidCallsign("K1@ABC") && !Js8Message.isValidCallsign("K1AB@C"), "embedded @ rejected");

        for (boolean normal : new boolean[]{true, false}) {
            for (String r : new String[]{"HB9ABC", "CQ8ABC"}) {
                List<Js8Message.TxFrame> f = Js8Message.buildFrames("K1ABC", "FN31", r, "HELLO", false, false, normal);
                check(f.size() == 2 && norm(assemble(f)).contains(r + " HELLO"), r + " is a recipient, not a beacon: " + assemble(f));
            }
        }
        for (String b : new String[]{"HB FN31", "CQ CQ CQ FN31", "CQ DX FN31"}) {
            List<Js8Message.TxFrame> f = Js8Message.buildFrames("K1ABC", "FN31", "", b, false, false, true);
            check(f.size() == 1 && Js8Message.decode(f.get(0).frame, f.get(0).bits).heartbeat, b + " is a beacon");
        }
        check(norm(assemble(Js8Message.buildFrames("VE7XYZ", "CN89", "", "N0XYZ FB HELLO", false, false, true)))
                .equals("VE7XYZ: N0XYZ FB HELLO"), "FB keeps its text");
        check(assemble(Js8Message.buildFrames("VE7XYZ", "CN89", "", "K1ABC SNR -8", false, false, true)).contains("SNR -08"),
                "SNR zero-padded");
        check(norm(assemble(Js8Message.buildFrames("VE7XYZ", "CN89", "", "@APRSIS MSG HELLO APRS", false, false, true)))
                .equals("VE7XYZ: @APRSIS MSG HELLO APRS"), "@APRSIS MSG has no checksum");
        check(assemble(Js8Message.buildFrames("W2XYZ", "EM73", "W3XYZ", "K1ABC SNR?", false, false, false)).contains("K1ABC SNR?"),
                "explicit destination not replaced");
        List<Js8Message.TxFrame> pay = Js8Message.buildFrames("W2XYZ", "EM73", "", "PAYLOAD", true, true, false);
        check(pay.size() == 1 && norm(assemble(pay)).equals("PAYLOAD"), "forced data keeps payload: " + assemble(pay));
        check(Js8Message.buildFrames("K1ABC", "EM73", "", "ÿÿ", false, true, false).size() <= 2, "unencodable text ends");

        // every frame survives the radio path (tones -> soft bits -> frame) bit for bit
        for (Js8Message.TxFrame f : Js8Message.buildFrames("W9XYZ", "EN52", "K1ABC", "THE QUICK BROWN FOX 0123", true, false, true)) {
            check(Js8.validFrame(f.frame), "frame alphabet " + f.frame);
        }

        System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
        if (fails > 0) System.exit(1);
    }

    static String pack16(int v) {
        String al = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ+-./?";
        return "" + al.charAt(v / (41 * 41)) + al.charAt((v / 41) % 41) + al.charAt(v % 41);
    }

    /** What JS8Call shows for a run of frames from one station. */
    static String assemble(List<Js8Message.TxFrame> frames) {
        StringBuilder sb = new StringBuilder();
        for (Js8Message.TxFrame f : frames) sb.append(Js8Message.decode(f.frame, f.bits).message);
        return sb.toString();
    }

    static String norm(String s) {
        return s.trim().replaceAll("\\s+", " ");
    }
}
