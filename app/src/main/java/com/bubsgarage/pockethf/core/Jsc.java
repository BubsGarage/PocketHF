package com.bubsgarage.pockethf.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * JS8Call's JSC word compression: a 262,144-entry dictionary and (s,c)-dense codewords (s = 7,
 * c = 9, 4-bit bytes). Port of JS8Call-improved JS8_JSC/JSC.cpp (GPL-3.0-or-later, Jordan Sherer
 * KN4CRD). The tables (JSC_map.cpp, JSC_list.cpp) ship verbatim in assets/jsc.bin, including their
 * quirks, so compression matches JS8Call bit for bit.
 */
public final class Jsc {
    private Jsc() {}

    public static final int SIZE = 262144;
    private static final int B = 4, S = 7, C = 16 - S;

    /** Where the app or a test gets jsc.bin from. */
    public interface Source {
        InputStream open() throws IOException;
    }

    private static Source source;
    private static volatile boolean loaded;
    private static byte[] mapBytes;      // all map strings, Latin-1
    private static int[] mapOff;         // start of map[i] in mapBytes
    private static byte[] mapLen, mapSize;
    private static int[] listIdx;        // list[i] -> map index (its string)
    private static byte[] listSize;
    private static byte[] prefixChar;
    private static int[] prefixSize, prefixIndex;

    public static void setSource(Source s) {
        source = s;
    }

    public static boolean available() {
        try {
            ensure();
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static synchronized void ensure() throws IOException {
        if (loaded) return;
        if (source == null) throw new IOException("no JSC table");
        byte[] d;
        try (InputStream in = source.open()) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream(3_300_000);
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            d = bo.toByteArray();
        }
        if (d.length < 16 || d[0] != 'J' || d[1] != 'S' || d[2] != 'C' || d[3] != '2') throw new IOException("bad JSC table");
        int p = 4;
        int nMap = be32(d, p), nList = be32(d, p + 4), nPre = be32(d, p + 8);
        p += 12;
        if (nMap != SIZE || nList != SIZE) throw new IOException("bad JSC table size");
        mapOff = new int[nMap];
        mapLen = new byte[nMap];
        mapSize = new byte[nMap];
        ByteArrayOutputStream mb = new ByteArrayOutputStream(1_600_000);
        for (int i = 0; i < nMap; i++) {
            int len = d[p] & 0xFF;
            mapLen[i] = (byte) len;
            mapSize[i] = d[p + 1];
            mapOff[i] = mb.size();
            mb.write(d, p + 2, len);
            p += 2 + len;
        }
        mapBytes = mb.toByteArray();
        listIdx = new int[nList];
        listSize = new byte[nList];
        for (int i = 0; i < nList; i++) {
            listIdx[i] = ((d[p] & 0xFF) << 16) | ((d[p + 1] & 0xFF) << 8) | (d[p + 2] & 0xFF);
            listSize[i] = d[p + 3];
            p += 4;
        }
        prefixChar = new byte[nPre];
        prefixSize = new int[nPre];
        prefixIndex = new int[nPre];
        for (int i = 0; i < nPre; i++) {
            prefixChar[i] = d[p];
            prefixSize[i] = be32(d, p + 1);
            prefixIndex[i] = be32(d, p + 5);
            p += 9;
        }
        loaded = true;
    }

    private static int be32(byte[] d, int p) {
        return ((d[p] & 0xFF) << 24) | ((d[p + 1] & 0xFF) << 16) | ((d[p + 2] & 0xFF) << 8) | (d[p + 3] & 0xFF);
    }

    /** The dictionary word at index (as JS8Call prints it: its first size chars). */
    static String word(int index) {
        int n = Math.min(mapSize[index] & 0xFF, mapLen[index] & 0xFF);
        return new String(mapBytes, mapOff[index], n, StandardCharsets.ISO_8859_1);
    }

    /** JSC::lookup: first list entry (in the table's own order) that the word starts with. -1 if none. */
    static int lookup(byte[] b) {
        if (b.length == 0) return -1;
        for (int i = 0; i < prefixChar.length; i++) {
            if (b[0] != prefixChar[i]) continue;
            if (prefixSize[i] == 1) return listIdx[prefixIndex[i]];
            int from = prefixIndex[i], to = from + prefixSize[i];
            for (int k = from; k < to; k++) if (startsWith(b, k)) return listIdx[k];
            return -1;
        }
        return -1;
    }

    /** strncmp(b, list[k].str, list[k].size) == 0, with C string ends. */
    private static boolean startsWith(byte[] b, int k) {
        int idx = listIdx[k], len = listSize[k] & 0xFF, slen = mapLen[idx] & 0xFF, off = mapOff[idx];
        for (int j = 0; j < len; j++) {
            int x = j < b.length ? b[j] : 0;
            int y = j < slen ? mapBytes[off + j] : 0;
            if (x != y) return false;
            if (x == 0) return true;
        }
        return true;
    }

    /** One codeword and how many characters of the text it stands for. */
    public static final class Word {
        public final String bits;
        public final int chars;

        Word(String bits, int chars) {
            this.bits = bits;
            this.chars = chars;
        }
    }

    static String codeword(int index, boolean separate) {
        int v = ((index % S) << 1) + (separate ? 1 : 0);
        StringBuilder sb = new StringBuilder(Js8Message.intToBits(v, B + 1));
        int x = index / S;
        while (x > 0) {
            x -= 1;
            sb.insert(0, Js8Message.intToBits((x % C) + S, B));
            x /= C;
        }
        return sb.toString();
    }

    public static List<Word> compress(String text) throws IOException {
        ensure();
        List<Word> out = new ArrayList<>();
        String[] words = text.split(" ", -1);
        for (int i = 0; i < words.length; i++) {
            String w = words[i];
            boolean isLastWord = i == words.length - 1;
            boolean isSpace = false;
            if (w.isEmpty() && !isLastWord) {
                w = " ";
                isSpace = true;
            }
            while (!w.isEmpty()) {
                int index = lookup(w.getBytes(StandardCharsets.ISO_8859_1));
                if (index < 0) break;
                int size = mapSize[index] & 0xFF;
                w = size >= w.length() ? "" : w.substring(size);
                boolean appendSpace = w.isEmpty() && !isSpace && !isLastWord;
                out.add(new Word(codeword(index, appendSpace), size + (appendSpace ? 1 : 0)));
            }
        }
        return out;
    }

    public static String decompress(String bits) throws IOException {
        ensure();
        long[] base = new long[8];            // base[k] = base[k-1] + s * c^(k-1)
        long pw = S;
        for (int k = 1; k < 8; k++) {
            base[k] = base[k - 1] + pw;
            pw *= C;
        }
        List<Integer> bytes = new ArrayList<>();
        List<Integer> seps = new ArrayList<>();
        int i = 0, count = bits.length();
        while (i < count) {
            if (i + 4 > count) break;
            int by = Integer.parseInt(bits.substring(i, i + 4), 2);
            bytes.add(by);
            i += 4;
            if (by < S) {
                if (count - i > 0 && bits.charAt(i) == '1') seps.add(bytes.size() - 1);
                i += 1;
            }
        }
        StringBuilder out = new StringBuilder();
        int start = 0;
        while (start < bytes.size()) {
            int k = 0;
            long j = 0;
            while (start + k < bytes.size() && bytes.get(start + k) >= S) {
                j = (j * C + (bytes.get(start + k) - S)) & 0xFFFFFFFFL;   // quint32, as JS8Call
                k++;
            }
            if (j >= SIZE) break;
            if (start + k >= bytes.size()) break;
            j = (j * S + bytes.get(start + k) + base[k]) & 0xFFFFFFFFL;
            if (j >= SIZE) break;
            out.append(word((int) j));
            if (!seps.isEmpty() && seps.get(0) == start + k) {
                out.append(' ');
                seps.remove(0);
            }
            start = start + k + 1;
        }
        return out.toString();
    }
}
