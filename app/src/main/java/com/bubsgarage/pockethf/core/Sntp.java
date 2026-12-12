package com.bubsgarage.pockethf.core;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;

/** Minimal SNTP client: how far the phone clock is from internet time. */
public final class Sntp {
    private Sntp() {}

    private static final long EPOCH_DIFF = 2208988800L;   // 1900 -> 1970 in seconds

    /** Clock offset in ms (add it to System.currentTimeMillis() for true UTC). Throws on failure. */
    public static long offsetMs(String host, int timeoutMs) throws Exception {
        try (DatagramSocket s = new DatagramSocket()) {
            s.setSoTimeout(timeoutMs);
            byte[] buf = new byte[48];
            buf[0] = 0x1B;   // LI 0, version 3, mode 3 (client)
            InetAddress addr = InetAddress.getByName(host);
            long t1 = System.currentTimeMillis();
            writeTime(buf, 40, t1);
            s.send(new DatagramPacket(buf, buf.length, addr, 123));
            DatagramPacket resp = new DatagramPacket(new byte[48], 48);
            s.receive(resp);
            long t4 = System.currentTimeMillis();
            byte[] r = resp.getData();
            long t2 = readTime(r, 32), t3 = readTime(r, 40);
            if ((r[1] & 0xFF) == 0) throw new Exception("server not synchronised");
            return ((t2 - t1) + (t3 - t4)) / 2;
        }
    }

    private static long readTime(byte[] b, int off) {
        long sec = 0, frac = 0;
        for (int i = 0; i < 4; i++) sec = (sec << 8) | (b[off + i] & 0xFF);
        for (int i = 4; i < 8; i++) frac = (frac << 8) | (b[off + i] & 0xFF);
        return (sec - EPOCH_DIFF) * 1000 + (frac * 1000L) / 0x100000000L;
    }

    private static void writeTime(byte[] b, int off, long ms) {
        long sec = ms / 1000 + EPOCH_DIFF;
        long frac = (ms % 1000) * 0x100000000L / 1000;
        for (int i = 3; i >= 0; i--) {
            b[off + i] = (byte) sec;
            sec >>= 8;
        }
        for (int i = 7; i >= 4; i--) {
            b[off + i] = (byte) frac;
            frac >>= 8;
        }
    }
}
