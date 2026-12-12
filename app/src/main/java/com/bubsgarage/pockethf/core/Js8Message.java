package com.bubsgarage.pockethf.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * JS8's message layer: turning typed text into 12-character frames (heartbeats, compound and
 * directed frames, Huffman and JSC data frames) and back. A port of JS8Call-improved's
 * JS8_Main/Varicode.cpp and JS8_Mode/DecodedText.cpp (GPL-3.0-or-later, Jordan Sherer KN4CRD and
 * contributors). Kept close to the original, including its orderings, so frames match JS8Call's.
 */
public final class Js8Message {
    private Js8Message() {}

    // Transmission bits (the 3-bit frame type sent alongside the 72 bits)
    public static final int TX_FIRST = 1, TX_LAST = 2, TX_DATA = 4;
    // Frame types (first 3 bits of the 72)
    public static final int FRAME_HEARTBEAT = 0, FRAME_COMPOUND = 1, FRAME_COMPOUND_DIRECTED = 2,
            FRAME_DIRECTED = 3, FRAME_DATA = 4, FRAME_UNKNOWN = 255;

    static final String ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ+-./?";
    static final int NALPHABET = 41;
    static final String ALPHABET72 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz-+/?.";
    static final String ALPHANUMERIC = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ /@";

    static final String GRID_PATTERN = "(?<grid>[A-X]{2}[0-9]{2}(?:[A-X]{2}(?:[0-9]{2})?)*)+";
    static final String BASE_CALLSIGN_PATTERN =
            "(?<callsign>\\b(?<base>([0-9A-Z])?([0-9A-Z])([0-9])([A-Z])?([A-Z])?([A-Z])?)(?<portable>[/][P])?\\b)";
    static final String COMPOUND_CALLSIGN_PATTERN =
            "(?<callsign>(?:[@]?|\\b)(?<extended>[A-Z0-9/@][A-Z0-9/]{0,2}[/]?[A-Z0-9/]{0,3}[/]?[A-Z0-9/]{0,3})\\b)";
    static final Pattern PACK_CALLSIGN = Pattern.compile("([0-9A-Z ])([0-9A-Z])([0-9])([A-Z ])([A-Z ])([A-Z ])");

    /** directed_cmds, in QMap (sorted key) order so key-by-value lookups match JS8Call. */
    static final TreeMap<String, Integer> CMDS = new TreeMap<>();

    static {
        Object[][] c = {
                {" HEARTBEAT", -1}, {" HB", -1}, {" CQ", -1},
                {" SNR?", 0}, {"?", 0}, {" DIT DIT", 1}, {" HEARING?", 3}, {" GRID?", 4}, {">", 5},
                {" STATUS?", 6}, {" STATUS", 7}, {" HEARING", 8}, {" MSG", 9}, {" MSG TO:", 10},
                {" QUERY", 11}, {" QUERY MSGS", 12}, {" QUERY MSGS?", 12}, {" QUERY CALL", 13},
                {" GRID", 15}, {" INFO?", 16}, {" INFO", 17}, {" FB", 18}, {" HW CPY?", 19},
                {" SK", 20}, {" RR", 21}, {" QSL?", 22}, {" QSL", 23}, {" CMD", 24}, {" SNR", 25},
                {" NO", 26}, {" YES", 27}, {" 73", 28}, {" NACK", 2}, {" ACK", 14},
                {" HEARTBEAT SNR", 29}, {" AGN?", 30}, {"  ", 31}, {" ", 31},
        };
        for (Object[] e : c) CMDS.put((String) e[0], (Integer) e[1]);
    }

    static final Set<Integer> SNR_CMDS = new HashSet<>(Arrays.asList(25, 29));
    static final Set<Integer> BUFFERED_CMDS = new HashSet<>(Arrays.asList(5, 9, 10, 11, 12, 13, 15, 24));
    static final Set<Integer> AUTOREPLY_CMDS = new HashSet<>(Arrays.asList(0, 2, 3, 4, 6, 9, 10, 11, 12, 13, 14, 16, 30));
    static final Map<Integer, Integer> CHECKSUM_CMDS = new HashMap<>();

    static {
        int[][] c = {{5, 16}, {9, 16}, {10, 16}, {11, 16}, {12, 16}, {13, 16}, {15, 0}, {24, 16}};
        for (int[] e : c) CHECKSUM_CMDS.put(e[0], e[1]);
    }

    static final String CALLSIGN_PATTERN = "(?<callsign>[@]?[A-Z0-9/]+)";
    static final String OPTIONAL_CMD_PATTERN = "(?<cmd>\\s?(?:AGN[?]|QSL[?]|HW CPY[?]|MSG TO[:]|SNR[?]|INFO[?]|GRID[?]|STATUS[?]|QUERY "
            + "MSGS[?]|HEARING[?]|(?:(?:STATUS|HEARING|QUERY CALL|QUERY MSGS|QUERY|CMD|MSG|NACK|ACK|73|YES|NO|HEARTBEAT "
            + "SNR|SNR|QSL|RR|SK|FB|INFO|GRID|DIT DIT)(?=[ ]|$))|[?> ]))?";
    static final String OPTIONAL_GRID_PATTERN = "(?<grid>\\s?[A-R]{2}[0-9]{2})?";
    static final String OPTIONAL_NUM_PATTERN = "(?<num>(?<=SNR)\\s?[-+]?(?:3[01]|[0-2]?[0-9]))?";

    static final Pattern DIRECTED_RE = Pattern.compile("^" + CALLSIGN_PATTERN + OPTIONAL_CMD_PATTERN + OPTIONAL_NUM_PATTERN);
    static final Pattern HEARTBEAT_RE = Pattern.compile(
            "^\\s*(?<callsign>[@](?:ALLCALL|HB)\\s+)?(?<type>CQ CQ CQ|CQ DX|CQ QRP|CQ CONTEST|CQ FIELD|CQ FD|CQ CQ|CQ|HB|HEARTBEAT(?!\\s+SNR))(?:\\s(?<grid>[A-R]{2}[0-9]{2}))?\\b");
    static final Pattern COMPOUND_RE = Pattern.compile("^\\s*[`]" + CALLSIGN_PATTERN + "(?<extra>" + OPTIONAL_GRID_PATTERN
            + OPTIONAL_CMD_PATTERN + OPTIONAL_NUM_PATTERN + ")");

    /** Huffman table for Normal-speed data frames (char, code). */
    static final LinkedHashMap<Character, String> HUFF = new LinkedHashMap<>();

    static {
        String[] h = {
                " ", "01", "E", "100", "T", "1101", "A", "0011", "O", "11111", "I", "11100", "N", "10111",
                "S", "10100", "H", "00011", "R", "00000", "D", "111011", "L", "110011", "C", "110001",
                "U", "101101", "M", "101011", "W", "001011", "F", "001001", "G", "000101", "Y", "000011",
                "P", "1111011", "B", "1111001", ".", "1110100", "V", "1100101", "K", "1100100", "-", "1100001",
                "+", "1100000", "?", "1011001", "!", "1011000", "\"", "1010101", "X", "1010100", "0", "0010101",
                "J", "0010100", "1", "0010001", "Q", "0010000", "2", "0001001", "Z", "0001000", "3", "0000101",
                "5", "0000100", "4", "11110101", "9", "11110100", "8", "11110001", "6", "11110000",
                "7", "11101011", "/", "11101010",
        };
        for (int i = 0; i < h.length; i += 2) HUFF.put(h[i].charAt(0), h[i + 1]);
    }

    static final long NBASECALL = 37L * 36 * 10 * 27 * 27 * 27;
    static final int NBASEGRID = 180 * 180;
    static final int NUSERGRID = NBASEGRID + 10;
    static final int NMAXGRID = (1 << 15) - 1;

    /** basecalls, in QMap order. */
    static final TreeMap<String, Long> BASECALLS = new TreeMap<>();

    static {
        String[] g = {"<....>", "@ALLCALL", "@JS8NET", "@DX/NA", "@DX/SA", "@DX/EU", "@DX/AS", "@DX/AF", "@DX/OC",
                "@DX/AN", "@REGION/1", "@REGION/2", "@REGION/3", "@GROUP/0", "@GROUP/1", "@GROUP/2", "@GROUP/3",
                "@GROUP/4", "@GROUP/5", "@GROUP/6", "@GROUP/7", "@GROUP/8", "@GROUP/9", "@COMMAND", "@CONTROL",
                "@NET", "@NTS", "@RESERVE/0", "@RESERVE/1", "@RESERVE/2", "@RESERVE/3", "@RESERVE/4", "@APRSIS",
                "@RAGCHEW", "@JS8", "@EMCOMM", "@ARES", "@MARS", "@AMRRON", "@RACES", "@RAYNET", "@RADAR",
                "@SKYWARN", "@CQ", "@HB", "@QSO", "@QSOPARTY", "@CONTEST", "@FIELDDAY", "@SOTA", "@IOTA",
                "@POTA", "@QRP", "@QRO"};
        for (int i = 0; i < g.length; i++) BASECALLS.put(g[i], NBASECALL + 1 + i);
    }

    static final String[] CQS = {"CQ CQ CQ", "CQ DX", "CQ QRP", "CQ CONTEST", "CQ FIELD", "CQ FD", "CQ CQ", "CQ"};

    // ------------------------------------------------------------ bit helpers (strings of 0/1)

    static String intToBits(long value, int expected) {
        String s = value == 0 ? "" : Long.toBinaryString(value);
        StringBuilder sb = new StringBuilder();
        for (int i = s.length(); i < expected; i++) sb.append('0');
        return sb.append(s).toString();
    }

    static long bitsToInt(String bits) {
        long v = 0;
        for (int i = 0; i < bits.length(); i++) v = (v << 1) + (bits.charAt(i) == '1' ? 1 : 0);
        return v;
    }

    static String pack72bits(long value, int rem) {
        char[] p = new char[12];
        int remHigh = (int) (((value & 0xF) << 2) | ((rem & 0xFF) >> 6));
        int remLow = rem & 0x3F;
        value = value >>> 4;
        p[11] = ALPHABET72.charAt(remLow);
        p[10] = ALPHABET72.charAt(remHigh);
        for (int i = 0; i < 10; i++) {
            p[9 - i] = ALPHABET72.charAt((int) (value & 0x3F));
            value = value >>> 6;
        }
        return new String(p);
    }

    /** Returns {value (64 bits), rem (8 bits)}. */
    static long[] unpack72bits(String text) {
        long value = 0;
        for (int i = 0; i < 10; i++) value |= ((long) ALPHABET72.indexOf(text.charAt(i))) << (58 - 6 * i);
        int remHigh = ALPHABET72.indexOf(text.charAt(10));
        value |= remHigh >> 2;
        int remLow = ALPHABET72.indexOf(text.charAt(11));
        int rem = (((remHigh & 3) << 6) | remLow) & 0xFF;
        return new long[]{value, rem};
    }

    /** The 72 bits of a frame as a 0/1 string. */
    static String frameBits(String text) {
        long[] v = unpack72bits(text);
        return intToBits(v[0], 64) + intToBits(v[1], 8);
    }

    static String bitsToFrame(String bits72) {
        return pack72bits(bitsToInt(bits72.substring(0, 64)), (int) bitsToInt(bits72.substring(64, 72)));
    }

    static String pack16bits(int packed) {
        packed &= 0xFFFF;
        int a = packed / (NALPHABET * NALPHABET);
        int b = (packed - a * NALPHABET * NALPHABET) / NALPHABET;
        int c = packed % NALPHABET;
        return "" + ALPHABET.charAt(a) + ALPHABET.charAt(b) + ALPHABET.charAt(c);
    }

    static String pack32bits(long packed) {
        return pack16bits((int) ((packed >>> 16) & 0xFFFF)) + pack16bits((int) (packed & 0xFFFF));
    }

    // ------------------------------------------------------------ checksums

    /** CRC-16/KERMIT, base-41 packed to 3 characters. */
    public static String checksum16(String input) {
        int crc = 0;
        for (byte b : input.getBytes(StandardCharsets.UTF_8)) {
            crc ^= b & 0xFF;
            for (int i = 0; i < 8; i++) crc = (crc & 1) != 0 ? (crc >>> 1) ^ 0x8408 : crc >>> 1;
        }
        return pack16bits(crc);
    }

    /** CRC-32/BZIP2, base-41 packed to 6 characters. */
    public static String checksum32(String input) {
        long crc = 0xFFFFFFFFL;
        for (byte b : input.getBytes(StandardCharsets.UTF_8)) {
            crc ^= (long) (b & 0xFF) << 24;
            for (int i = 0; i < 8; i++) crc = ((crc & 0x80000000L) != 0 ? (crc << 1) ^ 0x04C11DB7L : crc << 1) & 0xFFFFFFFFL;
        }
        return pack32bits(crc ^ 0xFFFFFFFFL);
    }

    // ------------------------------------------------------------ text helpers

    public static String formatSnr(int snr) {
        if (snr < -60 || snr > 60) return "";
        return snr >= 0 ? String.format(Locale.US, "+%02d", snr) : String.format(Locale.US, "-%02d", -snr);
    }

    static String lstrip(String s) {
        int i = 0;
        while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        return s.substring(i);
    }

    static boolean startsWithCq(String t) {
        for (String c : CQS) if (t.startsWith(c)) return true;
        return false;
    }

    static boolean startsWithHb(String t) {
        return t.startsWith("HB");
    }

    // ------------------------------------------------------------ callsigns and grids

    static long packAlphaNumeric50(String value) {
        StringBuilder w = new StringBuilder(value.replaceAll("[^A-Z0-9 /@]", ""));
        if (w.length() > 3 && w.charAt(3) != '/') w.insert(3, ' ');
        if (w.length() > 7 && w.charAt(7) != '/') w.insert(7, ' ');
        while (w.length() < 11) w.append(' ');
        long[] m = {38L * 38 * 38 * 2 * 38 * 38 * 38 * 2 * 38 * 38, 38L * 38 * 38 * 2 * 38 * 38 * 38 * 2 * 38,
                38L * 38 * 38 * 2 * 38 * 38 * 38 * 2, 38L * 38 * 38 * 2 * 38 * 38 * 38, 38L * 38 * 38 * 2 * 38 * 38,
                38L * 38 * 38 * 2 * 38, 38L * 38 * 38 * 2, 38L * 38 * 38, 38L * 38, 38, 1};
        long packed = 0;
        for (int i = 0; i < 11; i++) {
            long v = (i == 3 || i == 7) ? (w.charAt(i) == '/' ? 1 : 0) : ALPHANUMERIC.indexOf(w.charAt(i));
            packed += m[i] * v;   // indexOf -1 behaves as in JS8Call (it multiplies the same way)
        }
        return packed;
    }

    static String unpackAlphaNumeric50(long packed) {
        char[] w = new char[11];
        w[10] = ALPHANUMERIC.charAt((int) (packed % 38)); packed /= 38;
        w[9] = ALPHANUMERIC.charAt((int) (packed % 38)); packed /= 38;
        w[8] = ALPHANUMERIC.charAt((int) (packed % 38)); packed /= 38;
        w[7] = packed % 2 == 1 ? '/' : ' '; packed /= 2;
        w[6] = ALPHANUMERIC.charAt((int) (packed % 38)); packed /= 38;
        w[5] = ALPHANUMERIC.charAt((int) (packed % 38)); packed /= 38;
        w[4] = ALPHANUMERIC.charAt((int) (packed % 38)); packed /= 38;
        w[3] = packed % 2 == 1 ? '/' : ' '; packed /= 2;
        w[2] = ALPHANUMERIC.charAt((int) (packed % 38)); packed /= 38;
        w[1] = ALPHANUMERIC.charAt((int) (packed % 38)); packed /= 38;
        w[0] = ALPHANUMERIC.charAt((int) (packed % 39));
        return new String(w).replace(" ", "");
    }

    /** Returns the 28-bit value (0 = can't pack); portable[0] set for /P. */
    static long packCallsign(String value, boolean[] portable) {
        String call = value.toUpperCase(Locale.US).trim();
        Long base = BASECALLS.get(call);
        if (base != null) return base;
        if (call.endsWith("/P")) {
            call = call.substring(0, call.length() - 2);
            if (portable != null) portable[0] = true;
        }
        if (call.startsWith("3DA0")) call = "3D0" + call.substring(4);
        if (call.startsWith("3X") && call.length() > 2 && call.charAt(2) >= 'A' && call.charAt(2) <= 'Z') call = "Q" + call.substring(2);
        int n = call.length();
        if (n < 2 || n > 6) return 0;
        List<String> perms = new ArrayList<>();
        perms.add(call);
        if (n == 2) perms.add(" " + call + "   ");
        if (n == 3) {
            perms.add(" " + call + "  ");
            perms.add(call + "   ");
        }
        if (n == 4) {
            perms.add(" " + call + " ");
            perms.add(call + "  ");
        }
        if (n == 5) {
            perms.add(" " + call);
            perms.add(call + " ");
        }
        String matched = "";
        for (String p : perms) {
            Matcher m = PACK_CALLSIGN.matcher(p);
            if (m.find()) matched = m.group(0);
        }
        if (matched.length() < 6) return 0;
        long packed = ALPHANUMERIC.indexOf(matched.charAt(0));
        packed = 36 * packed + ALPHANUMERIC.indexOf(matched.charAt(1));
        packed = 10 * packed + ALPHANUMERIC.indexOf(matched.charAt(2));
        packed = 27 * packed + ALPHANUMERIC.indexOf(matched.charAt(3)) - 10;
        packed = 27 * packed + ALPHANUMERIC.indexOf(matched.charAt(4)) - 10;
        packed = 27 * packed + ALPHANUMERIC.indexOf(matched.charAt(5)) - 10;
        return packed & 0xFFFFFFFFL;
    }

    static String unpackCallsign(long value, boolean portable) {
        for (Map.Entry<String, Long> e : BASECALLS.entrySet()) if (e.getValue() == value) return e.getKey();
        char[] w = new char[6];
        w[5] = ALPHANUMERIC.charAt((int) (value % 27 + 10)); value /= 27;
        w[4] = ALPHANUMERIC.charAt((int) (value % 27 + 10)); value /= 27;
        w[3] = ALPHANUMERIC.charAt((int) (value % 27 + 10)); value /= 27;
        w[2] = ALPHANUMERIC.charAt((int) (value % 10)); value /= 10;
        w[1] = ALPHANUMERIC.charAt((int) (value % 36)); value /= 36;
        int v0 = (int) value;
        w[0] = v0 >= 0 && v0 < ALPHANUMERIC.length() ? ALPHANUMERIC.charAt(v0) : '?';
        String call = new String(w);
        if (call.startsWith("3D0")) call = "3DA0" + call.substring(3);
        if (call.startsWith("Q") && call.charAt(1) >= 'A' && call.charAt(1) <= 'Z') call = "3X" + call.substring(1);
        if (portable) call = call.trim() + "/P";
        return call.trim();
    }

    static String deg2grid(float dlong, float dlat) {
        if (dlong < -180) dlong += 360;
        if (dlong > 180) dlong -= 360;
        int nlong = (int) (60.0 * (180.0 - dlong) / 5);
        int n1 = nlong / 240, n2 = (nlong - 240 * n1) / 24, n3 = nlong - 240 * n1 - 24 * n2;
        char[] g = new char[6];
        g[0] = (char) ('A' + n1);
        g[2] = (char) ('0' + n2);
        g[4] = (char) ('a' + n3);
        int nlat = (int) (60.0 * (dlat + 90) / 2.5);
        n1 = nlat / 240;
        n2 = (nlat - 240 * n1) / 24;
        n3 = nlat - 240 * n1 - 24 * n2;
        g[1] = (char) ('A' + n1);
        g[3] = (char) ('0' + n2);
        g[5] = (char) ('a' + n3);
        return new String(g);
    }

    static float[] grid2deg(String grid) {
        String g = grid;
        if (g.length() < 6) g = grid.substring(0, 4) + "mm";
        g = g.substring(0, 4).toUpperCase(Locale.US) + g.substring(g.length() - 2).toLowerCase(Locale.US);
        int nlong = 180 - 20 * (g.charAt(0) - 'A');
        int n20d = 2 * (g.charAt(2) - '0');
        float xminlong = (float) (5 * (g.charAt(4) - 'a' + 0.5));
        float dlong = (float) (nlong - n20d - xminlong / 60.0);
        int nlat = -90 + 10 * (g.charAt(1) - 'A') + g.charAt(3) - '0';
        float xminlat = (float) (2.5 * (g.charAt(5) - 'a' + 0.5));
        float dlat = (float) (nlat + xminlat / 60.0);
        return new float[]{dlong, dlat};
    }

    static int packGrid(String value) {
        String grid = value.trim();
        if (grid.length() < 4) return NMAXGRID;
        float[] p = grid2deg(grid.substring(0, 4));
        int ilong = (int) p[0];
        int ilat = (int) (p[1] + 90);
        return ((ilong + 180) / 2) * 180 + ilat;
    }

    static String unpackGrid(int value) {
        if (value > NBASEGRID) return "";
        float dlat = value % 180 - 90;
        float dlong = value / 180 * 2 - 180 + 2;
        return deg2grid(dlong, dlat).substring(0, 4);
    }

    static int packNum(String num, boolean[] ok) {
        if (num.isEmpty()) {
            if (ok != null) ok[0] = false;
            return 0;
        }
        int v;
        try {
            v = Integer.parseInt(num.startsWith("+") ? num.substring(1) : num);
            if (ok != null) ok[0] = true;
        } catch (NumberFormatException e) {
            v = 0;
            if (ok != null) ok[0] = false;
        }
        v = Math.max(-30, Math.min(v, 31));
        return v + 30 + 1;
    }

    static String cmdKey(int value) {
        for (Map.Entry<String, Integer> e : CMDS.entrySet()) if (e.getValue() == value) return e.getKey();
        return "";
    }

    static boolean isSnrCommand(String cmd) {
        Integer c = CMDS.get(cmd);
        return c != null && SNR_CMDS.contains(c);
    }

    static boolean isCommandAllowed(String cmd) {
        return CMDS.containsKey(cmd);
    }

    public static boolean isCommandBuffered(String cmd) {
        Integer c = CMDS.get(cmd);
        return c != null && (cmd.contains(" ") || BUFFERED_CMDS.contains(c));
    }

    public static int isCommandChecksumed(String cmd) {
        Integer c = CMDS.get(cmd);
        if (c == null || !CHECKSUM_CMDS.containsKey(c)) return 0;
        return CHECKSUM_CMDS.get(c);
    }

    public static boolean isCommandAutoreply(String cmd) {
        Integer c = CMDS.get(cmd);
        return c != null && AUTOREPLY_CMDS.contains(c);
    }

    static int packCmd(int cmd, int num, boolean[] packedNum) {
        String cmdStr = cmdKey(cmd);
        int value;
        if (isSnrCommand(cmdStr)) {
            value = ((1 << 1) | (cmdStr.equals(" HEARTBEAT SNR") ? 1 : 0)) << 6;
            value = value + (num & 0x3F);
            if (packedNum != null) packedNum[0] = true;
        } else {
            value = cmd & 0x7F;
            if (packedNum != null) packedNum[0] = false;
        }
        return value & 0xFF;
    }

    /** Returns {cmd, num}. */
    static int[] unpackCmd(int value) {
        if ((value & 0x80) != 0) {
            int cmd = CMDS.get(" SNR");
            if ((value & 0x40) != 0) cmd = CMDS.get(" HEARTBEAT SNR");
            return new int[]{cmd, value & 0x3F};
        }
        return new int[]{value & 0x7F, 0};
    }

    static boolean fullMatch(Pattern p, String s) {
        Matcher m = p.matcher(s);
        return m.find() && m.group().length() == s.length();
    }

    static final Pattern BASE_CALL_RE = Pattern.compile(BASE_CALLSIGN_PATTERN);
    static final Pattern COMPOUND_CALL_RE = Pattern.compile("^" + COMPOUND_CALLSIGN_PATTERN);
    static final Pattern ALNUM_MIX = Pattern.compile("[0-9][A-Z]|[A-Z][0-9]");

    static boolean isValidCompound(String call) {
        int slashes = 0;
        for (int i = 0; i < call.length(); i++) if (call.charAt(i) == '/') slashes++;
        if (call.length() - slashes > 9) return false;
        int idx = call.indexOf('/');
        if (idx != -1) return !BASECALLS.containsKey(call.substring(0, idx));
        if (call.startsWith("@")) return true;
        return call.length() > 2 && ALNUM_MIX.matcher(call).find();
    }

    /** Returns {valid, compound}. */
    static boolean[] validCallsign(String call) {
        if (BASECALLS.containsKey(call)) return new boolean[]{true, false};
        if (fullMatch(BASE_CALL_RE, call)) return new boolean[]{call.length() > 2 && ALNUM_MIX.matcher(call).find(), false};
        Matcher m = COMPOUND_CALL_RE.matcher(call);
        if (m.find() && m.group().length() == call.length()) {
            boolean v = isValidCompound(m.group(0));
            return new boolean[]{v, v};
        }
        return new boolean[]{false, false};
    }

    public static boolean isValidCallsign(String call) {
        return validCallsign(call)[0];
    }

    public static boolean isCompoundCallsign(String call) {
        if (BASECALLS.containsKey(call) && !call.startsWith("@")) return false;
        if (fullMatch(BASE_CALL_RE, call)) return false;
        Matcher m = COMPOUND_CALL_RE.matcher(call);
        if (!m.find() || m.group().length() != call.length()) return false;
        return isValidCompound(m.group(0));
    }

    static List<String> parseCallsigns(String input) {
        List<String> out = new ArrayList<>();
        Matcher it = Pattern.compile(COMPOUND_CALLSIGN_PATTERN).matcher(input);
        Pattern grid = Pattern.compile(GRID_PATTERN);
        while (it.find()) {
            String c = it.group("callsign").trim();
            if (!isValidCallsign(c)) continue;
            if (grid.matcher(c).find()) continue;
            out.add(c);
        }
        return out;
    }

    // ------------------------------------------------------------ compound and heartbeat frames

    static String packCompoundFrame(String callsign, int type, int num, int bits3) {
        if (type == FRAME_DATA || type == FRAME_DIRECTED) return "";
        long packedCall = packAlphaNumeric50(callsign);
        if (packedCall == 0) return "";
        int packed11 = (num & (((1 << 11) - 1) << 5)) >> 5;
        int packed5 = num & 0x1F;
        int packed8 = ((packed5 << 3) | bits3) & 0xFF;
        String bits = intToBits(type, 3) + intToBits(packedCall, 50) + intToBits(packed11, 11);
        return pack72bits(bitsToInt(bits), packed8);
    }

    /** Returns {callsign, type, num, bits3} or null. */
    static Object[] unpackCompoundFrame(String text) {
        if (text.length() < 12 || text.contains(" ")) return null;
        long[] v = unpack72bits(text);
        String bits = intToBits(v[0], 64);
        int packed8 = (int) v[1];
        int packed5 = packed8 >> 3, packed3 = packed8 & 7;
        int flag = (int) bitsToInt(bits.substring(0, 3));
        if (flag == FRAME_DATA || flag == FRAME_DIRECTED) return null;
        long packedCall = bitsToInt(bits.substring(3, 53));
        int packed11 = (int) bitsToInt(bits.substring(53, 64));
        return new Object[]{unpackAlphaNumeric50(packedCall), flag, (packed11 << 5) | packed5, packed3};
    }

    /** Returns {frame, consumed}. */
    static Object[] packHeartbeat(String text, String callsign) {
        Matcher m = HEARTBEAT_RE.matcher(text);
        if (!m.find() || callsign.isEmpty()) return new Object[]{"", 0};
        String extra = m.group("grid") == null ? "" : m.group("grid");
        String type = m.group("type");
        boolean isAlt = type.startsWith("CQ");
        int packedExtra = NMAXGRID;
        if (extra.length() == 4 && Pattern.compile(GRID_PATTERN).matcher(extra).find()) packedExtra = packGrid(extra);
        int cqNumber = 0;   // hbs.key("HB") == 0
        if (isAlt) {
            packedExtra |= 1 << 15;
            cqNumber = Arrays.asList(CQS).indexOf(type);
            if (cqNumber < 0) cqNumber = 0;
        }
        String frame = packCompoundFrame(callsign, FRAME_HEARTBEAT, packedExtra, cqNumber);
        return new Object[]{frame, frame.isEmpty() ? 0 : m.group(0).length()};
    }

    static Object[] packCompound(String text) {
        Matcher m = COMPOUND_RE.matcher(text);
        if (!m.find()) return new Object[]{"", 0};
        String call = m.group("callsign");
        String grid = m.group("grid") == null ? "" : m.group("grid");
        String cmd = m.group("cmd") == null ? "" : m.group("cmd");
        String num = m.group("num") == null ? "" : m.group("num").trim();
        if (call == null || call.isEmpty()) return new Object[]{"", 0};
        int type = FRAME_COMPOUND;
        int extra = NMAXGRID;
        if (!cmd.isEmpty() && CMDS.containsKey(cmd)) {
            int inum = packNum(num, null);
            extra = NUSERGRID + packCmd(CMDS.get(cmd), inum, null);
            type = FRAME_COMPOUND_DIRECTED;
        } else if (!grid.isEmpty()) {
            extra = packGrid(grid);
        }
        return new Object[]{packCompoundFrame(call, type, extra, 0), m.group(0).length()};
    }

    // ------------------------------------------------------------ directed frames

    static final class Directed {
        String frame = "", to = "", cmd = "", num = "";
        boolean toCompound;
        int consumed;
    }

    static Directed packDirected(String text, String mycall) {
        Directed d = new Directed();
        Matcher m = DIRECTED_RE.matcher(text);
        if (!m.find()) return d;
        String from = mycall;
        if (isCompoundCallsign(from)) from = "<....>";
        String to = m.group("callsign");
        String cmd = m.group("cmd") == null ? "" : m.group("cmd");
        String num = m.group("num") == null ? "" : m.group("num");
        if (cmd.isEmpty()) return d;
        boolean[] v = validCallsign(to);
        boolean isToCompound = v[1];
        if (to.equals(mycall) || !v[0]) return d;
        d.to = to;
        d.toCompound = isToCompound;
        if (isToCompound) to = "<....>";
        if (!isCommandAllowed(cmd) && !isCommandAllowed(cmd.trim())) return d;
        boolean[] numOk = {false};
        int inum = packNum(num.trim(), numOk);
        if (numOk[0]) d.num = num;
        boolean[] pf = {false}, pt = {false};
        long packedFrom = packCallsign(from, pf);
        long packedTo = packCallsign(to, pt);
        if (packedFrom == 0 || packedTo == 0) return d;
        String cmdOut = "";
        int packedCmd = 0;
        if (CMDS.containsKey(cmd)) {
            cmdOut = cmd;
            packedCmd = CMDS.get(cmd);
        }
        if (CMDS.containsKey(cmd.trim())) {
            cmdOut = cmd.trim();
            packedCmd = CMDS.get(cmdOut);
        }
        int packedExtra = ((pf[0] ? 1 : 0) << 7) + ((pt[0] ? 1 : 0) << 6) + inum;
        String bits = intToBits(FRAME_DIRECTED, 3) + intToBits(packedFrom, 28) + intToBits(packedTo, 28)
                + intToBits(Math.floorMod(packedCmd, 32), 5);
        d.cmd = cmdOut;
        d.consumed = m.group(0).length();
        d.frame = pack72bits(bitsToInt(bits), packedExtra & 0xFF);
        return d;
    }

    /** Returns {from, to, cmd[, num]} or null. */
    static List<String> unpackDirected(String text) {
        if (text.length() < 12 || text.contains(" ")) return null;
        long[] v = unpack72bits(text);
        String bits = intToBits(v[0], 64);
        int extra = (int) v[1];
        if (bitsToInt(bits.substring(0, 3)) != FRAME_DIRECTED) return null;
        long from = bitsToInt(bits.substring(3, 31));
        long to = bitsToInt(bits.substring(31, 59));
        int cmd = (int) bitsToInt(bits.substring(59, 64));
        boolean pf = ((extra >> 7) & 1) == 1, pt = ((extra >> 6) & 1) == 1;
        extra = extra % 64;
        List<String> out = new ArrayList<>();
        out.add(unpackCallsign(from, pf));
        out.add(unpackCallsign(to, pt));
        String c = cmdKey(cmd % 32);
        out.add(c);
        if (extra != 0) out.add(isSnrCommand(c) ? formatSnr(extra - 31) : String.valueOf(extra - 31));
        return out;
    }

    // ------------------------------------------------------------ data frames

    /** Pads to 72 bits: a 0, then 1s. */
    private static String pad72(StringBuilder bits) {
        int pad = 72 - bits.length();
        for (int i = 0; i < pad; i++) bits.append(i == 0 ? '0' : '1');
        return bitsToFrame(bits.toString());
    }

    /** Returns {frame, chars}. */
    static Object[] packHuff(String input, String prefix) {
        for (int i = 0; i < input.length(); i++) {
            if (!HUFF.containsKey(Character.toUpperCase(input.charAt(i)))) return new Object[]{"", 0};
        }
        StringBuilder bits = new StringBuilder(prefix);
        int n = 0;
        for (int i = 0; i < input.length(); i++) {
            String code = HUFF.get(input.charAt(i));
            if (code == null) continue;   // JS8Call's huffEncode skips what it can't code
            if (bits.length() + code.length() < 72) {
                bits.append(code);
                n++;
                continue;
            }
            break;
        }
        return new Object[]{pad72(bits), n};
    }

    static Object[] packCompressed(String input, String prefix) throws IOException {
        StringBuilder bits = new StringBuilder(prefix);
        int n = 0;
        for (Jsc.Word w : Jsc.compress(input)) {
            if (bits.length() + w.bits.length() < 72) {
                bits.append(w.bits);
                n += w.chars;
                continue;
            }
            break;
        }
        return new Object[]{pad72(bits), n};
    }

    /** Normal speed: Huffman or JSC, whichever carries more characters. */
    static Object[] packData(String input) throws IOException {
        Object[] h = packHuff(input, "10");
        Object[] c = packCompressed(input, "11");
        return (int) h[1] > (int) c[1] ? h : c;
    }

    static Object[] packFastData(String input) throws IOException {
        return packCompressed(input, "");
    }

    static String huffDecode(String bits) {
        StringBuilder out = new StringBuilder();
        int p = 0;
        outer:
        while (p < bits.length()) {
            for (Map.Entry<Character, String> e : HUFF.entrySet()) {
                if (bits.startsWith(e.getValue(), p)) {
                    out.append(e.getKey());
                    p += e.getValue().length();
                    continue outer;
                }
            }
            break;
        }
        return out.toString();
    }

    static String unpackData(String text) throws IOException {
        if (text.length() < 12 || text.contains(" ")) return "";
        String bits = frameBits(text);
        if (bits.charAt(0) != '1') return "";
        bits = bits.substring(1);
        boolean compressed = bits.charAt(0) == '1';
        int n = bits.lastIndexOf('0');
        if (n < 1) return "";
        bits = bits.substring(1, n);
        return compressed ? Jsc.decompress(bits) : huffDecode(bits);
    }

    static String unpackFastData(String text) throws IOException {
        if (text.length() < 12 || text.contains(" ")) return "";
        String bits = frameBits(text);
        int n = bits.lastIndexOf('0');
        if (n < 0) return "";
        return Jsc.decompress(bits.substring(0, n));
    }

    // ------------------------------------------------------------ building a transmission

    /** One frame to send: 12 characters and its 3 transmission bits. */
    public static final class TxFrame {
        public final String frame;
        public int bits;

        TxFrame(String frame, int bits) {
            this.frame = frame;
            this.bits = bits;
        }

        @Override
        public String toString() {
            return frame + "/" + bits;
        }
    }

    /**
     * Varicode::buildMessageFrames. text is what the operator typed (upper-cased here);
     * selectedCall is the station picked to talk to ("" for none); normal = Normal speed.
     */
    public static List<TxFrame> buildFrames(String mycall, String mygrid, String selectedCall, String text,
                                            boolean forceIdentify, boolean forceData, boolean normal) throws IOException {
        mycall = mycall.toUpperCase(Locale.US).trim();
        mygrid = mygrid.length() > 4 ? mygrid.substring(0, 4) : mygrid;
        String line = text.toUpperCase(Locale.US).replace('\n', ' ').replace('\r', ' ');
        boolean mycallCompound = isCompoundCallsign(mycall);
        List<TxFrame> frames = new ArrayList<>();
        boolean hasDirected = false, hasData = false;
        if (forceData) {
            forceIdentify = false;
            hasData = true;
        }
        if (line.startsWith(mycall + ":") || line.startsWith(mycall + " ")) line = lstrip(line.substring(mycall.length() + 1));
        if (!selectedCall.isEmpty() && !line.startsWith(selectedCall) && !line.startsWith("`") && !forceData) {
            boolean baseCall = line.startsWith("@ALLCALL") || startsWithCq(line) || startsWithHb(line);
            List<String> calls = parseCallsigns(line);
            boolean stdCall = !calls.isEmpty() && line.startsWith(calls.get(0)) && calls.get(0).length() > 3;
            if (!baseCall && !stdCall) line = selectedCall + (line.startsWith(" ") ? "" : " ") + line;
        }
        int guard = 0;
        while (!line.isEmpty() && guard++ < 200) {
            Object[] bcn = packHeartbeat(line, mycall);
            int l = (int) bcn[1];
            Object[] cmp = packCompound(line);
            int o = (int) cmp[1];
            Directed dir = packDirected(line, mycall);
            int n = dir.consumed;
            boolean likelyData = frames.isEmpty() && selectedCall.isEmpty() && dir.to.isEmpty() && l == 0 && o == 0;
            if (forceIdentify && likelyData && !line.contains(mycall)) line = mycall + ": " + line;
            Object[] dat = normal ? packData(line) : packFastData(line);
            int m = (int) dat[1];

            if (!hasDirected && !hasData && l > 0) {
                frames.add(new TxFrame((String) bcn[0], 0));
                line = line.substring(l);
            } else if (!hasDirected && !hasData && o > 0) {
                frames.add(new TxFrame((String) cmp[0], 0));
                line = line.substring(o);
            } else if (!hasDirected && !hasData && n > 0) {
                hasDirected = true;
                if (mycallCompound || dir.toCompound) {
                    Object[] de = packCompound("`" + mycall + " " + mygrid);
                    if (!((String) de[0]).isEmpty()) frames.add(new TxFrame((String) de[0], 0));
                    Object[] dc = packCompound("`" + dir.to + dir.cmd + dir.num);
                    if (!((String) dc[0]).isEmpty()) frames.add(new TxFrame((String) dc[0], 0));
                } else {
                    frames.add(new TxFrame(dir.frame, 0));
                }
                line = line.substring(n);
                if (isCommandBuffered(dir.cmd) && !line.isEmpty()) {
                    line = lstrip(line);
                    boolean skip = dir.to.equalsIgnoreCase("@APRSIS") && (dir.cmd.equals(" MSG") || dir.cmd.equals(" MSG TO:"));
                    int size = skip ? 0 : isCommandChecksumed(dir.cmd);
                    if (size == 32) line = line + " " + checksum32(line);
                    else if (size == 16) line = line + " " + checksum16(line);
                }
            } else if (m > 0) {
                hasData = true;
                frames.add(new TxFrame((String) dat[0], normal ? 0 : TX_DATA));
                line = line.substring(Math.min(m, line.length()));
            } else {
                line = line.substring(1);   // nothing can carry this character: drop it
            }
        }
        if (!frames.isEmpty()) {
            frames.get(0).bits |= TX_FIRST;
            frames.get(frames.size() - 1).bits |= TX_LAST;
        }
        return frames;
    }

    // ------------------------------------------------------------ reading a received frame

    /** A frame turned back into text, as JS8Call's DecodedText. */
    public static final class Decoded {
        public final String frame;
        public final int bits;
        public int frameType = FRAME_UNKNOWN;
        public String message;
        public boolean heartbeat, alt;
        public String compound = "", extra = "";
        public List<String> directed;   // {from, to, cmd[, num]} for directed frames

        Decoded(String frame, int bits) {
            this.frame = frame;
            this.bits = bits;
            this.message = frame;
        }

        public boolean first() {
            return (bits & TX_FIRST) != 0;
        }

        public boolean last() {
            return (bits & TX_LAST) != 0;
        }
    }

    private static String buildCompound(String a, String b) {
        if (a.isEmpty()) return b;
        if (b.isEmpty()) return a;
        return a + "/" + b;
    }

    public static Decoded decode(String frame, int bits) {
        Decoded d = new Decoded(frame, bits);
        String m = frame.trim();
        if (m.length() < 12 || m.contains(" ")) return d;
        try {
            if (tryFastData(d, m) || tryData(d, m) || tryHeartbeat(d, m) || tryCompound(d, m) || tryDirected(d, m)) return d;
        } catch (IOException e) {
            // no dictionary: leave the raw frame
        }
        return d;
    }

    private static boolean tryFastData(Decoded d, String m) throws IOException {
        if ((d.bits & TX_DATA) != TX_DATA) return false;
        String data = unpackFastData(m);
        if (data.isEmpty()) return false;
        d.message = data;
        d.frameType = FRAME_DATA;
        return true;
    }

    private static boolean tryData(Decoded d, String m) throws IOException {
        if ((d.bits & TX_DATA) == TX_DATA) return false;
        String data = unpackData(m);
        if (data.isEmpty()) return false;
        d.message = data;
        d.frameType = FRAME_DATA;
        return true;
    }

    private static boolean tryHeartbeat(Decoded d, String m) {
        if ((d.bits & TX_DATA) == TX_DATA) return false;
        Object[] u = unpackCompoundFrame(m);
        if (u == null || (int) u[1] != FRAME_HEARTBEAT) return false;
        int num = (int) u[2], bits3 = (int) u[3];
        d.frameType = FRAME_HEARTBEAT;
        d.heartbeat = true;
        d.alt = (num & (1 << 15)) != 0;
        d.extra = unpackGrid(num & ((1 << 15) - 1));
        d.compound = (String) u[0];
        StringBuilder sb = new StringBuilder(d.compound).append(": ");
        if (d.alt) sb.append("@ALLCALL ").append(bits3 < CQS.length ? CQS[bits3] : "");
        else sb.append("@HB HEARTBEAT");
        sb.append(' ').append(d.extra).append(' ');
        d.message = sb.toString();
        return true;
    }

    private static boolean tryCompound(Decoded d, String m) {
        Object[] u = unpackCompoundFrame(m);
        if (u == null) return false;
        int type = (int) u[1];
        if (type != FRAME_COMPOUND && type != FRAME_COMPOUND_DIRECTED) return false;
        if ((d.bits & TX_DATA) == TX_DATA) return false;
        int extra = (int) u[2];
        List<String> parts = new ArrayList<>();
        if (extra <= NBASEGRID) {
            parts.add(" " + unpackGrid(extra));
        } else if (NUSERGRID <= extra && extra < NMAXGRID) {
            int[] c = unpackCmd(extra - NUSERGRID);
            String cmd = cmdKey(c[0]);
            parts.add(cmd);
            if (isSnrCommand(cmd)) parts.add(formatSnr(c[1] - 31));
        }
        d.frameType = type;
        d.extra = String.join(" ", parts);
        d.compound = buildCompound((String) u[0], "");
        if (type == FRAME_COMPOUND) {
            d.message = d.compound + ": " + d.extra.trim() + " ";
        } else {
            d.message = d.compound + d.extra + " ";
            d.directed = new ArrayList<>();
            d.directed.add("<....>");
            d.directed.add(d.compound);
            d.directed.addAll(parts);
        }
        return true;
    }

    private static boolean tryDirected(Decoded d, String m) {
        if ((d.bits & TX_DATA) == TX_DATA) return false;
        List<String> parts = unpackDirected(m);
        if (parts == null) return false;
        if (parts.size() == 3 || parts.size() == 4) {
            d.message = parts.get(0) + ": " + parts.get(1) + String.join(" ", parts.subList(2, parts.size())) + " ";
        } else {
            d.message = String.join("", parts);
        }
        d.directed = parts;
        d.frameType = FRAME_DIRECTED;
        return true;
    }
}
