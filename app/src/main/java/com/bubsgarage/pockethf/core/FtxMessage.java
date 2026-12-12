package com.bubsgarage.pockethf.core;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Packs and unpacks the 77-bit FT8 / FT4 message: standard QSO messages, non-standard calls,
 * free text and telemetry. Ported from ft8_lib ft8/message.c and ft8/text.c
 * (MIT License, Copyright (c) 2018 Karlis Goba).
 */
public final class FtxMessage {
    private FtxMessage() {}

    private static final int MAX22 = 4194304;
    private static final int NTOKENS = 2063592;
    private static final int MAXGRID4 = 32400;

    static final String T_FULL = " 0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ+-./?";
    static final String T_ALNUM_SP_SLASH = " 0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ/";
    static final String T_ALNUM_SP = " 0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    static final String T_LETTERS_SP = " ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    static final String T_ALNUM = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    static final String T_NUMERIC = "0123456789";

    // ------------------------------------------------------------ callsign hashes

    /**
     * Remembers full callsigns by their 22-bit hash, so a later "<...>" reference can be shown in full.
     * Entries age out after a number of slots without being seen.
     */
    public static final class CallHash {
        private final Map<Integer, String> calls = new HashMap<>();
        private final Map<Integer, Integer> age = new HashMap<>();

        synchronized void save(String callsign, int n22) {
            calls.put(n22, callsign);
            age.put(n22, 0);
        }

        /** bits = 10, 12 or 22. */
        synchronized String lookup(int bits, int hash) {
            int shift = 22 - bits;
            for (Map.Entry<Integer, String> e : calls.entrySet()) {
                if ((e.getKey() >>> shift) == hash) return e.getValue();
            }
            return null;
        }

        /** Call once per slot. */
        public synchronized void tick(int maxAge) {
            Iterator<Map.Entry<Integer, Integer>> it = age.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<Integer, Integer> e = it.next();
                int a = e.getValue() + 1;
                if (a > maxAge) {
                    calls.remove(e.getKey());
                    it.remove();
                } else {
                    e.setValue(a);
                }
            }
        }
    }

    // ------------------------------------------------------------ decode

    public static int i3(int[] p) {
        return (p[9] >> 3) & 0x07;
    }

    public static int n3(int[] p) {
        return ((p[8] << 2) & 0x04) | ((p[9] >> 6) & 0x03);
    }

    /** Message text, or null if the payload is a type we can't show. */
    public static String unpack(int[] p, CallHash hash) {
        int i3 = i3(p);
        if (i3 == 1 || i3 == 2) return unpackStd(p, hash);
        if (i3 == 4) return unpackNonstd(p, hash);
        if (i3 == 0) {
            int n3 = n3(p);
            if (n3 == 0) return unpackFree(p);
            if (n3 == 5) return unpackTelemetryHex(p);
        }
        return null;
    }

    private static String unpackStd(int[] p, CallHash hash) {
        int n29a = (p[0] << 21) | (p[1] << 13) | (p[2] << 5) | (p[3] >> 3);
        int n29b = ((p[3] & 0x07) << 26) | (p[4] << 18) | (p[5] << 10) | (p[6] << 2) | (p[7] >> 6);
        int ir = (p[7] & 0x20) >> 5;
        int igrid4 = ((p[7] & 0x1F) << 10) | (p[8] << 2) | (p[9] >> 6);
        int i3 = i3(p);
        String a = unpack28(n29a >>> 1, n29a & 1, i3, hash);
        if (a == null) return null;
        String b = unpack28(n29b >>> 1, n29b & 1, i3, hash);
        if (b == null) return null;
        String extra = unpackGrid(igrid4, ir);
        return extra.isEmpty() ? a + " " + b : a + " " + b + " " + extra;
    }

    private static String unpackNonstd(int[] p, CallHash hash) {
        int n12 = (p[0] << 4) | (p[1] >> 4);
        long n58 = ((long) (p[1] & 0x0F) << 54) | ((long) p[2] << 46) | ((long) p[3] << 38) | ((long) p[4] << 30)
                | ((long) p[5] << 22) | ((long) p[6] << 14) | ((long) p[7] << 6) | ((long) p[8] >> 2);
        int iflip = (p[8] >> 1) & 1;
        int nrpt = ((p[8] & 1) << 1) | (p[9] >> 7);
        int icq = (p[9] >> 6) & 1;
        String decoded = unpack58(n58, hash);
        String c3 = lookupCall(hash, 12, n12);
        String c1 = iflip != 0 ? decoded : c3;
        String c2 = iflip != 0 ? c3 : decoded;
        if (icq != 0) return "CQ " + c2;
        String extra = nrpt == 1 ? "RRR" : nrpt == 2 ? "RR73" : nrpt == 3 ? "73" : "";
        return extra.isEmpty() ? c1 + " " + c2 : c1 + " " + c2 + " " + extra;
    }

    private static int[] telemetry(int[] p) {
        int[] b71 = new int[9];
        int carry = 0;
        for (int i = 0; i < 9; ++i) {
            b71[i] = ((carry << 7) | (p[i] >> 1)) & 0xFF;
            carry = p[i] & 1;
        }
        return b71;
    }

    private static String unpackFree(int[] p) {
        int[] b71 = telemetry(p);
        char[] c = new char[13];
        for (int idx = 12; idx >= 0; --idx) {
            int rem = 0;
            for (int i = 0; i < 9; ++i) {
                rem = (rem << 8) | b71[i];
                b71[i] = rem / 42;
                rem = rem % 42;
            }
            c[idx] = T_FULL.charAt(rem);
        }
        return new String(c).trim();
    }

    private static String unpackTelemetryHex(int[] p) {
        int[] b71 = telemetry(p);
        StringBuilder sb = new StringBuilder();
        for (int b : b71) sb.append(String.format("%02X", b));
        return sb.toString();
    }

    private static String unpack28(int n28, int ip, int i3, CallHash hash) {
        if (n28 < NTOKENS) {
            if (n28 == 0) return "DE";
            if (n28 == 1) return "QRZ";
            if (n28 == 2) return "CQ";
            if (n28 <= 1002) return "CQ " + String.format("%03d", n28 - 3);
            if (n28 <= 532443) {
                int n = n28 - 1003;
                char[] a = new char[4];
                for (int i = 3; i >= 0; --i) {
                    a[i] = T_LETTERS_SP.charAt(n % 27);
                    n /= 27;
                }
                return "CQ " + new String(a).replaceAll("^ +", "");
            }
            return null;
        }
        n28 -= NTOKENS;
        if (n28 < MAX22) return lookupCall(hash, 22, n28);
        int n = n28 - MAX22;
        char[] c = new char[6];
        c[5] = T_LETTERS_SP.charAt(n % 27); n /= 27;
        c[4] = T_LETTERS_SP.charAt(n % 27); n /= 27;
        c[3] = T_LETTERS_SP.charAt(n % 27); n /= 27;
        c[2] = T_NUMERIC.charAt(n % 10); n /= 10;
        c[1] = T_ALNUM.charAt(n % 36); n /= 36;
        c[0] = T_ALNUM_SP.charAt(n % 37);
        String cs = new String(c);
        String result;
        if (cs.startsWith("3D0") && c[3] != ' ') result = "3DA0" + cs.substring(3).trim();
        else if (c[0] == 'Q' && Character.isLetter(c[1])) result = "3X" + cs.substring(1).trim();
        else result = cs.trim();
        if (result.length() < 3) return null;
        if (ip != 0) {
            if (i3 == 1) result += "/R";
            else if (i3 == 2) result += "/P";
            else return null;
        }
        saveCall(hash, result);
        return result;
    }

    private static String unpack58(long n58, CallHash hash) {
        char[] c = new char[11];
        for (int i = 10; i >= 0; --i) {
            c[i] = T_ALNUM_SP_SLASH.charAt((int) (n58 % 38));
            n58 /= 38;
        }
        String cs = new String(c).trim();
        if (cs.length() >= 3) saveCall(hash, cs);
        return cs;
    }

    private static String unpackGrid(int igrid4, int ir) {
        if (igrid4 <= MAXGRID4) {
            int n = igrid4;
            char[] g = new char[4];
            g[3] = (char) ('0' + n % 10); n /= 10;
            g[2] = (char) ('0' + n % 10); n /= 10;
            g[1] = (char) ('A' + n % 18); n /= 18;
            g[0] = (char) ('A' + n % 18);
            return (ir > 0 ? "R " : "") + new String(g);
        }
        int irpt = igrid4 - MAXGRID4;
        switch (irpt) {
            case 1: return "";
            case 2: return "RRR";
            case 3: return "RR73";
            case 4: return "73";
            default: {
                int v = irpt - 35;
                String s = (v < 0 ? "-" : "+") + String.format("%02d", Math.abs(v));
                return (ir > 0 ? "R" : "") + s;
            }
        }
    }

    private static String lookupCall(CallHash hash, int bits, int value) {
        String c = hash != null ? hash.lookup(bits, value) : null;
        return c == null ? "<...>" : "<" + c + ">";
    }

    // ------------------------------------------------------------ hashing

    /** The 22-bit hash of a callsign (also saves it), or -1 if it has characters FT8 can't carry. */
    static int saveCall(CallHash hash, String callsign) {
        long n58 = 0;
        int i = 0;
        for (; i < callsign.length() && i < 11; i++) {
            int j = T_ALNUM_SP_SLASH.indexOf(callsign.charAt(i));
            if (j < 0) return -1;
            n58 = 38 * n58 + j;
        }
        for (; i < 11; i++) n58 = 38 * n58;
        int n22 = (int) (((47055833459L * n58) >>> (64 - 22)) & 0x3FFFFF);
        if (hash != null) hash.save(callsign, n22);
        return n22;
    }

    // ------------------------------------------------------------ encode

    /** Packs message text into a 77-bit payload (10 bytes as ints), or returns null if it can't be sent. */
    public static int[] pack(String text, CallHash hash) {
        text = text.trim().toUpperCase().replaceAll("\\s+", " ");
        String[] tok = text.split(" ");
        String callTo, callDe, extra;
        int pos;
        if (text.startsWith("CQ ") && tok.length >= 2) {
            if (tok.length >= 3 && parseCqModifier(tok[1]) >= 0 && tok[1].length() <= 4) {
                callTo = "CQ " + tok[1];
                pos = 2;
            } else {
                callTo = "CQ";
                pos = 1;
            }
        } else {
            callTo = tok[0];
            pos = 1;
        }
        callDe = pos < tok.length ? tok[pos++] : "";
        extra = pos < tok.length ? tok[pos++] : "";
        if (extra.equals("R") && pos < tok.length && tok[pos].matches("[A-R][A-R][0-9][0-9]")) extra = "R " + tok[pos++];
        boolean leftover = pos < tok.length;
        if (!leftover && !callDe.isEmpty() && callTo.length() <= 11 && callDe.length() <= 11 && extra.length() <= 19) {
            int[] p = packStd(callTo, callDe, extra, hash);
            if (p != null) return p;
            p = packNonstd(callTo, callDe, extra, hash);
            if (p != null) return p;
        }
        return packFree(text);
    }

    private static int[] packStd(String callTo, String callDe, String extra, CallHash hash) {
        int[] ipa = new int[1], ipb = new int[1];
        int n28a = pack28(callTo, hash, ipa);
        int n28b = pack28(callDe, hash, ipb);
        if (n28a < 0 || n28b < 0) return null;
        int i3 = 1;
        if (callTo.endsWith("/P") || callDe.endsWith("/P")) {
            i3 = 2;
            if (callTo.endsWith("/R") || callDe.endsWith("/R")) return null;
        }
        int slash = callDe.indexOf('/');
        boolean icq = callTo.equals("CQ") || callTo.startsWith("CQ ");
        if (slash >= 2 && icq) {
            String suf = callDe.substring(slash);
            if (!(suf.equals("/P") || suf.equals("/R"))) return null;
        }
        int igrid4 = packGrid(extra);
        if (igrid4 < 0) return null;
        long n29a = ((long) n28a << 1) | ipa[0];
        long n29b = ((long) n28b << 1) | ipb[0];
        if (callTo.endsWith("/R")) n29a |= 1;
        else if (callTo.endsWith("/P")) {
            n29a |= 1;
            i3 = 2;
        }
        int[] p = new int[10];
        p[0] = (int) (n29a >> 21) & 0xFF;
        p[1] = (int) (n29a >> 13) & 0xFF;
        p[2] = (int) (n29a >> 5) & 0xFF;
        p[3] = (int) ((n29a << 3) | (n29b >> 26)) & 0xFF;
        p[4] = (int) (n29b >> 18) & 0xFF;
        p[5] = (int) (n29b >> 10) & 0xFF;
        p[6] = (int) (n29b >> 2) & 0xFF;
        p[7] = (int) ((n29b << 6) | (igrid4 >> 10)) & 0xFF;
        p[8] = (igrid4 >> 2) & 0xFF;
        p[9] = ((igrid4 << 6) | (i3 << 3)) & 0xFF;
        return p;
    }

    private static int[] packNonstd(String callTo, String callDe, String extra, CallHash hash) {
        boolean icq = callTo.equals("CQ") || callTo.startsWith("CQ ");
        if (!icq && (callTo.length() < 3 || !looksLikeCall(callTo))) return null;
        if (callDe.length() < 3 || !looksLikeCall(callDe)) return null;
        int iflip = 0, n12;
        String call58;
        if (!icq) {
            if (callDe.startsWith("<") && callDe.endsWith(">")) iflip = 1;
            String call12 = iflip == 0 ? callTo : callDe;
            call58 = iflip == 0 ? callDe : callTo;
            int n22 = saveCall(hash, call12.replace("<", "").replace(">", ""));
            if (n22 < 0) return null;
            n12 = n22 >> 10;
        } else {
            n12 = 0;
            call58 = callDe;
        }
        String c = call58.replace("<", "").replace(">", "");
        long n58 = 0;
        int len = 0;
        for (; len < c.length() && len < 11; len++) {
            int j = T_ALNUM_SP_SLASH.indexOf(c.charAt(len));
            if (j < 0) return null;
            n58 = n58 * 38 + j;
        }
        if (saveCall(hash, c.substring(0, len)) < 0) return null;
        int nrpt = icq ? 0 : extra.equals("RRR") ? 1 : extra.equals("RR73") ? 2 : extra.equals("73") ? 3 : 0;
        int i3 = 4;
        int[] p = new int[10];
        p[0] = (n12 >> 4) & 0xFF;
        p[1] = ((n12 << 4) | (int) (n58 >>> 54)) & 0xFF;
        p[2] = (int) (n58 >>> 46) & 0xFF;
        p[3] = (int) (n58 >>> 38) & 0xFF;
        p[4] = (int) (n58 >>> 30) & 0xFF;
        p[5] = (int) (n58 >>> 22) & 0xFF;
        p[6] = (int) (n58 >>> 14) & 0xFF;
        p[7] = (int) (n58 >>> 6) & 0xFF;
        p[8] = ((int) (n58 << 2) | (iflip << 1) | (nrpt >> 1)) & 0xFF;
        p[9] = ((nrpt << 7) | ((icq ? 1 : 0) << 6) | (i3 << 3)) & 0xFF;
        return p;
    }

    /** Free text: up to 13 characters of A-Z 0-9 space + - . / ? */
    public static int[] packFree(String text) {
        if (text.length() > 13) return null;
        int[] b71 = new int[9];
        for (int idx = 0; idx < 13; idx++) {
            char c = idx < text.length() ? text.charAt(idx) : ' ';
            int cid = T_FULL.indexOf(c);
            if (cid < 0) return null;
            int rem = cid;
            for (int i = 8; i >= 0; i--) {
                rem += b71[i] * 42;
                b71[i] = rem & 0xFF;
                rem >>= 8;
            }
        }
        int[] p = new int[10];
        int carry = 0;
        for (int i = 8; i >= 0; --i) {
            p[i] = ((b71[i] << 1) | (carry >> 7)) & 0xFF;
            carry = b71[i] & 0x80;
        }
        p[9] = 0;
        return p;
    }

    private static int parseCqModifier(String s) {
        int nnum = 0, nlet = 0, m = 0;
        for (int i = 0; i < s.length() && i < 5; i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') nnum++;
            else if (c >= 'A' && c <= 'Z') {
                nlet++;
                m = 27 * m + (c - 'A' + 1);
            } else return -1;
        }
        if (nnum == 3 && nlet == 0) return Integer.parseInt(s);
        if (nnum == 0 && nlet <= 4) return 1000 + m;
        return -1;
    }

    private static int packBasecall(String cs, int length) {
        if (length <= 2) return -1;
        char[] c6 = {' ', ' ', ' ', ' ', ' ', ' '};
        if (cs.startsWith("3DA0") && length > 4 && length <= 7) {
            "3D0".getChars(0, 3, c6, 0);
            cs.getChars(4, length, c6, 3);
        } else if (cs.startsWith("3X") && Character.isLetter(cs.charAt(2)) && length <= 7) {
            c6[0] = 'Q';
            cs.getChars(2, length, c6, 1);
        } else if (Character.isDigit(cs.charAt(2)) && length <= 6) {
            cs.getChars(0, length, c6, 0);
        } else if (Character.isDigit(cs.charAt(1)) && length <= 5) {
            cs.getChars(0, length, c6, 1);
        }
        int i0 = T_ALNUM_SP.indexOf(c6[0]);
        int i1 = T_ALNUM.indexOf(c6[1]);
        int i2 = T_NUMERIC.indexOf(c6[2]);
        int i3 = T_LETTERS_SP.indexOf(c6[3]);
        int i4 = T_LETTERS_SP.indexOf(c6[4]);
        int i5 = T_LETTERS_SP.indexOf(c6[5]);
        if (i0 < 0 || i1 < 0 || i2 < 0 || i3 < 0 || i4 < 0 || i5 < 0) return -1;
        int n = i0;
        n = n * 36 + i1;
        n = n * 10 + i2;
        n = n * 27 + i3;
        n = n * 27 + i4;
        n = n * 27 + i5;
        return n;
    }

    private static int pack28(String cs, CallHash hash, int[] ip) {
        ip[0] = 0;
        if (cs.equals("DE")) return 0;
        if (cs.equals("QRZ")) return 1;
        if (cs.equals("CQ")) return 2;
        int length = cs.length();
        if (cs.startsWith("CQ ") && length < 8) {
            int v = parseCqModifier(cs.substring(3));
            return v < 0 ? -1 : 3 + v;
        }
        int lengthBase = length;
        if (cs.endsWith("/P") || cs.endsWith("/R")) {
            ip[0] = 1;
            lengthBase = length - 2;
        }
        int n28 = packBasecall(cs, lengthBase);
        if (n28 >= 0) {
            if (saveCall(hash, cs) < 0) return -1;
            return NTOKENS + MAX22 + n28;
        }
        if (length >= 3 && length <= 11 && looksLikeCall(cs)) {
            int n22 = saveCall(hash, cs);
            if (n22 < 0) return -1;
            ip[0] = 0;
            return NTOKENS + n22;
        }
        return -1;
    }

    /** Real callsigns always mix letters and digits; this keeps words like HELLO as free text. */
    private static boolean looksLikeCall(String cs) {
        String c = cs.replace("<", "").replace(">", "");
        return c.matches(".*[0-9].*") && c.matches(".*[A-Z].*") && c.matches("[A-Z0-9/]+");
    }

    private static int packGrid(String g) {
        if (g.isEmpty()) return MAXGRID4 + 1;
        if (g.equals("RRR")) return MAXGRID4 + 2;
        if (g.equals("RR73")) return MAXGRID4 + 3;
        if (g.equals("73")) return MAXGRID4 + 4;
        if (g.length() == 4 && g.charAt(0) >= 'A' && g.charAt(0) <= 'R' && g.charAt(1) >= 'A' && g.charAt(1) <= 'R'
                && Character.isDigit(g.charAt(2)) && Character.isDigit(g.charAt(3))) {
            int ig = g.charAt(0) - 'A';
            ig = ig * 18 + (g.charAt(1) - 'A');
            ig = ig * 10 + (g.charAt(2) - '0');
            ig = ig * 10 + (g.charAt(3) - '0');
            return ig;
        }
        if (g.startsWith("R ") && g.length() == 6) {
            int ig = packGrid(g.substring(2));
            return ig >= 0 && ig <= MAXGRID4 ? (ig | 0x8000) : -1;
        }
        boolean r = g.charAt(0) == 'R';
        Integer dd = parseReport(r ? g.substring(1) : g);
        if (dd == null) return -1;           // not a grid, token or report: can't be a standard message
        int irpt = 35 + dd;
        return r ? ((MAXGRID4 + irpt) | 0x8000) : (MAXGRID4 + irpt);
    }

    private static Integer parseReport(String s) {
        if (!s.matches("[+-]?\\d{1,2}")) return null;
        int v = Integer.parseInt(s.startsWith("+") ? s.substring(1) : s);
        if (v < -30 || v > 49) return null;
        return v;
    }
}
