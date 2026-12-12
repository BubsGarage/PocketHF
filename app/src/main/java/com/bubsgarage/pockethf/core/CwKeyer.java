package com.bubsgarage.pockethf.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Text to keyed CW audio: a clean tone switched on and off with 5 ms raised-cosine edges (no key
 * clicks). Sent on USB this is a proper CW signal at dial + tone.
 */
public final class CwKeyer {
    private CwKeyer() {}

    public static TxAudio synthesize(String text, double wpm, double hz, int rate) {
        double ditS = 1.2 / wpm;
        int dit = (int) Math.round(ditS * rate);
        int ramp = Math.max(1, (int) (0.005 * rate));
        // timeline of key-down/up durations in dits
        List<int[]> keyed = new ArrayList<>();   // {on(1)/off(0), samples}
        String up = text.toUpperCase(java.util.Locale.US);
        int[] charStart = new int[text.length()];
        java.util.Arrays.fill(charStart, -1);
        int total = dit;   // short lead-in
        keyed.add(new int[]{0, dit});
        boolean prevChar = false;
        int i = 0;
        while (i < up.length()) {
            char c = up.charAt(i);
            String token = null;
            int len = 1;
            if (c == '<') {
                int j = up.indexOf('>', i);
                if (j > i && Morse.PROSIGNS.containsKey(up.substring(i, j + 1))) {
                    token = up.substring(i, j + 1);
                    len = j + 1 - i;
                }
            }
            if (token == null && Character.isWhitespace(c)) {
                // word gap: 7 dits total, 3 already after the last character
                if (prevChar) {
                    keyed.add(new int[]{0, 4 * dit});
                    total += 4 * dit;
                }
                charStart[i] = total;
                prevChar = false;
                i++;
                continue;
            }
            if (token == null) token = String.valueOf(c);
            String code = Morse.codeFor(token);
            if (code == null) {
                i += len;
                continue;
            }
            charStart[i] = total;
            for (int k = 0; k < code.length(); k++) {
                int on = code.charAt(k) == '.' ? dit : 3 * dit;
                keyed.add(new int[]{1, on});
                total += on;
                int off = k == code.length() - 1 ? 3 * dit : dit;
                keyed.add(new int[]{0, off});
                total += off;
            }
            prevChar = true;
            i += len;
        }
        float[] out = new float[total + ramp];
        double w = 2 * Math.PI * hz / rate;
        int pos = 0;
        for (int[] seg : keyed) {
            if (seg[0] == 1) {
                int n = seg[1];
                for (int k = 0; k < n + ramp && pos + k < out.length; k++) {
                    double g;
                    if (k < ramp) g = 0.5 - 0.5 * Math.cos(Math.PI * k / ramp);
                    else if (k < n) g = 1;
                    else g = 0.5 + 0.5 * Math.cos(Math.PI * (k - n) / ramp);
                    out[pos + k] += (float) (g * Math.sin(w * (pos + k)));
                }
            }
            pos += seg[1];
        }
        return new TxAudio(out, charStart);
    }
}
