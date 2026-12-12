package com.bubsgarage.pockethf.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Morse tables and helpers, from ZBM2's morse.py (Deric Knight KO6EJV, MIT). */
public final class Morse {
    private Morse() {}

    public static final Map<String, String> MORSE = new HashMap<>();      // char -> ".-"
    public static final Map<String, String> PROSIGNS = new HashMap<>();   // "<SK>" -> "...-.-"
    public static final Map<String, String> DECODE = new HashMap<>();     // ".-" -> char

    static {
        String[] t = {
                "A", ".-", "B", "-...", "C", "-.-.", "D", "-..", "E", ".", "F", "..-.",
                "G", "--.", "H", "....", "I", "..", "J", ".---", "K", "-.-", "L", ".-..",
                "M", "--", "N", "-.", "O", "---", "P", ".--.", "Q", "--.-", "R", ".-.",
                "S", "...", "T", "-", "U", "..-", "V", "...-", "W", ".--", "X", "-..-",
                "Y", "-.--", "Z", "--..",
                "0", "-----", "1", ".----", "2", "..---", "3", "...--", "4", "....-",
                "5", ".....", "6", "-....", "7", "--...", "8", "---..", "9", "----.",
                ".", ".-.-.-", ",", "--..--", "?", "..--..", "/", "-..-.", "=", "-...-",
                "+", ".-.-.", "-", "-....-", "'", ".----.", "(", "-.--.", ")", "-.--.-",
                ":", "---...", "\"", ".-..-.", "@", ".--.-.",
        };
        for (int i = 0; i < t.length; i += 2) MORSE.put(t[i], t[i + 1]);
        String[] p = {"<AR>", ".-.-.", "<SK>", "...-.-", "<BT>", "-...-", "<KN>", "-.--.",
                "<AS>", ".-...", "<BK>", "-...-.-", "<CT>", "-.-.-", "<HH>", "........"};
        for (int i = 0; i < p.length; i += 2) PROSIGNS.put(p[i], p[i + 1]);
        for (Map.Entry<String, String> e : MORSE.entrySet()) DECODE.put(e.getValue(), e.getKey());
        String[] d = {"...-.-", "<SK>", "-.--.", "<KN>", "-...-.-", "<BK>", ".-...", "<AS>",
                "-.-.-", "<CT>", "........", "<HH>", ".-.-.", "<AR>", "-...-", "="};
        for (int i = 0; i < d.length; i += 2) DECODE.put(d[i], d[i + 1]);
    }

    /** Elements of a decoded token ("" if unknown). */
    public static String elements(String token) {
        for (Map.Entry<String, String> e : DECODE.entrySet()) if (e.getValue().equals(token)) return e.getKey();
        return "";
    }

    /** Splits text into single characters, prosigns like &lt;SK&gt;, and " " for word gaps. */
    public static List<String> tokenize(String text) {
        List<String> out = new ArrayList<>();
        String s = text.toUpperCase(java.util.Locale.US);
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '<') {
                int j = s.indexOf('>', i);
                if (j > i) {
                    String tok = s.substring(i, j + 1);
                    if (PROSIGNS.containsKey(tok)) {
                        out.add(tok);
                        i = j + 1;
                        continue;
                    }
                }
            }
            if (Character.isWhitespace(c)) {
                if (out.isEmpty() || !out.get(out.size() - 1).equals(" ")) out.add(" ");
            } else if (MORSE.containsKey(String.valueOf(c))) {
                out.add(String.valueOf(c));
            }
            i++;
        }
        return out;
    }

    public static String codeFor(String token) {
        String p = PROSIGNS.get(token);
        return p != null ? p : MORSE.get(token);
    }
}
