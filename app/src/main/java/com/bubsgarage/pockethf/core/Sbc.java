package com.bubsgarage.pockethf.core;

import java.io.ByteArrayOutputStream;

/**
 * SBC audio for BTech UV-Pro / Radioddity GA-5WB / Vero VR-N76 radios over Bluetooth: the radio
 * streams its receive audio, and plays our transmit audio, as SBC frames (32 kHz mono, 16 blocks,
 * 8 subbands, loudness allocation, bitpool 18) in 0x7e-framed packets on its vendor audio channel.
 *
 * Fixed-point port of HTCommander's src/native/radio_audio_codec.cpp
 * (Copyright 2026 Ylian Saint-Hilaire, Apache-2.0, github.com/Ylianst/HTCommander); framing as
 * documented by benlink (Kyle Husmann, Apache-2.0). Mono only, which is all these radios use.
 */
public final class Sbc {
    private Sbc() {}

    public static final int RATE = 32000;
    public static final int SAMPLES_PER_FRAME = 128;   // 16 blocks x 8 subbands = 4 ms
    static final int FRAME_BYTES = 44;
    static final int FRAMES_PER_PACKET = 6;

    /** The frame that tells the radio to stop transmitting. */
    public static final byte[] END = {0x7e, 0x01, 0x00, 0x01, 0, 0, 0, 0, 0, 0, 0x7e};

    // ------------------------------------------------------------ helpers (C++ semantics)
    private static short sat(long v) {
        return (short) Math.max(-32768, Math.min(32767, v));
    }

    private static short wrap(long v) {
        return (short) v;
    }

    private static long rounded(long v, int n) {
        return (v + (1L << (n - 1))) >> n;
    }

    // ------------------------------------------------------------ frame header
    static final class Frame {
        int frequency = 1, mode = 0, allocation = 0, blocks = 16, subbands = 8, bitpool = 18;

        int channels() {
            return mode == 0 ? 1 : 2;
        }

        int size() {
            return 4 + (4 * subbands * channels() + blocks * bitpool * (mode == 1 ? 2 : 1)
                    + (mode == 3 ? subbands : 0) + 7) / 8;
        }

        boolean valid() {
            int maxBits = 16 * subbands * blocks * channels() - 32 - 4 * subbands * channels() - (mode == 3 ? subbands : 0);
            return bitpool <= Math.min(maxBits / (blocks * (mode == 1 ? 2 : 1)), (mode >= 2 ? 32 : 16) * subbands);
        }
    }

    private static int crc(Frame f, byte[] p, int o) {
        int n = f.channels() * f.subbands * 4 + (f.mode == 3 ? f.subbands : 0);
        int c = CRC8[CRC8[0x0f ^ (p[o + 1] & 0xFF)] ^ (p[o + 2] & 0xFF)];
        for (int i = 4; i < 4 + n / 8; ++i) c = CRC8[c ^ (p[o + i] & 0xFF)];
        if (n % 8 != 0) c = ((c << 4) & 0xFF) ^ CRC8[(c >> 4) ^ ((p[o + 4 + n / 8] & 0xFF) >> 4)];
        return c & 0xFF;
    }

    /** Parses and checks a frame header at p[o]. Returns null if it isn't a good frame. */
    static Frame header(byte[] p, int o, int size) {
        if (size < 4) return null;
        Frame f = new Frame();
        int b0 = p[o] & 0xFF, b1 = p[o + 1] & 0xFF;
        if (b0 == 0xad) {       // mSBC
            f.frequency = 0;
            f.blocks = 15;
            f.bitpool = 26;
        } else if (b0 == 0x9c) {
            f.frequency = b1 >> 6;
            f.blocks = (1 + ((b1 >> 4) & 3)) * 4;
            f.mode = (b1 >> 2) & 3;
            f.allocation = (b1 >> 1) & 1;
            f.subbands = (1 + (b1 & 1)) * 4;
            f.bitpool = p[o + 2] & 0xFF;
        } else {
            return null;
        }
        if (!f.valid() || size < f.size()) return null;
        if (crc(f, p, o) != (p[o + 3] & 0xFF)) return null;
        return f;
    }

    private static void allocate(Frame f, int[][] scf, int[][] bits, int first) {
        int[] offsets = f.subbands == 4 ? LOUDNESS4[f.frequency] : LOUDNESS8[f.frequency];
        int channels = f.mode >= 2 ? 2 : 1;
        int[][] needs = new int[2][8];
        int maxNeed = 0;
        for (int ch = 0; ch < channels; ++ch) {
            for (int sb = 0; sb < f.subbands; ++sb) {
                int n = scf[first + ch][sb];
                if (f.allocation == 0) {
                    n = n != 0 ? n - offsets[sb] : -5;
                    if (n > 0) n /= 2;
                }
                needs[ch][sb] = n;
                maxNeed = Math.max(maxNeed, n);
            }
        }
        int count = 0, slice = maxNeed + 1;
        for (int bc = 0; bc < f.bitpool; ) {
            int bs = slice--;
            count = bc;
            for (int ch = 0; ch < channels; ++ch)
                for (int sb = 0; sb < f.subbands; ++sb) {
                    int n = needs[ch][sb];
                    bc += (n >= bs && n < bs + 15 ? 1 : 0) + (n == bs ? 1 : 0);
                }
        }
        for (int ch = 0; ch < channels; ++ch)
            for (int sb = 0; sb < f.subbands; ++sb) {
                int n = needs[ch][sb] - slice;
                bits[first + ch][sb] = n < 2 ? 0 : Math.min(n, 16);
            }
        for (int sb = 0; sb < f.subbands && count < f.bitpool; ++sb)
            for (int ch = 0; ch < channels && count < f.bitpool; ++ch) {
                int b = bits[first + ch][sb];
                int n = b > 0 && b < 16 ? 1 : (needs[ch][sb] == slice + 1 && f.bitpool > count + 1 ? 2 : 0);
                bits[first + ch][sb] += n;
                count += n;
            }
        for (int sb = 0; sb < f.subbands && count < f.bitpool; ++sb)
            for (int ch = 0; ch < channels && count < f.bitpool; ++ch)
                if (bits[first + ch][sb] < 16) {
                    ++bits[first + ch][sb];
                    ++count;
                }
    }

    // ------------------------------------------------------------ encoder
    /** Turns 32 kHz mono PCM into framed SBC packets for the radio. Keeps filter state between calls. */
    public static final class Encoder {
        private int index;
        private final short[][][] x = new short[2][8][5];
        private final long[] sy = new long[4];
        private final short[] pending = new short[SAMPLES_PER_FRAME];
        private int npending;

        private void analyze8(short[] pcm, int off, short[] output, int oo) {
            final int[] order = {7, 3, 6, 0, 5, 1, 4, 2};
            int idx = index / 2, odd = index & 1;
            int inIdx = idx != 0 ? 5 - idx : 0;
            long[] temp = new long[8], y = new long[8];
            for (int i = 0; i < 8; ++i) {
                x[odd][i][inIdx] = pcm[off + order[i]];
                for (int j = 0; j < 5; ++j) temp[i] += (long) x[odd][i][j] * enc_window8[i][idx + j];
            }
            y[0] = temp[0] + sy[0];
            y[1] = temp[2] + temp[3];
            y[2] = temp[4] + temp[5];
            y[3] = temp[6] + temp[7];
            y[4] = sy[1];
            y[5] = sy[2];
            y[6] = sy[3];
            y[7] = temp[1];
            sy[0] = sy[1] = sy[2] = sy[3] = 0;
            for (int j = 0; j < 5; ++j) {
                sy[0] += (long) x[odd][0][j] * enc_window8b[0][idx + j];
                for (int i = 1; i < 4; ++i)
                    sy[i] += (long) x[odd][2 * i][j] * enc_window8b[2 * i][idx + j]
                            - (long) x[odd][2 * i + 1][j] * enc_window8b[2 * i + 1][idx + j];
            }
            short[] y16 = new short[8];
            for (int i = 0; i < 8; ++i) y16[i] = sat(rounded(y[i], 15));
            for (int i = 0; i < 8; ++i) {
                int sum = 0;
                for (int j = 0; j < 8; ++j) sum += y16[j] * enc_cosMatrix8[i][j];
                output[oo + i] = sat(rounded(sum, 13));
            }
            index = index < 9 ? index + 1 : 0;
        }

        /** One SBC frame (44 bytes) from 128 samples; allocation 0 = loudness, 1 = SNR. */
        byte[] encodeFrame(short[] pcm, int off) {
            return encodeFrame(pcm, off, 0);
        }

        byte[] encodeFrame(short[] pcm, int off, int allocation) {
            Frame f = new Frame();
            f.allocation = allocation;
            short[] samples = new short[128];
            for (int block = 0; block < 16; ++block) analyze8(pcm, off + block * 8, samples, block * 8);
            int[][] scf = new int[2][8], bits = new int[2][8];
            for (int sb = 0; sb < 8; ++sb) {
                int maximum = 0;
                for (int block = 0; block < 16; ++block) {
                    int v = samples[block * 8 + sb];
                    maximum |= v < 0 ? ~v : v;
                }
                int factor = 0;
                for (int v = maximum; v > 1; v >>= 1) ++factor;
                scf[0][sb] = factor;
            }
            allocate(f, scf, bits, 0);
            byte[] out = new byte[FRAME_BYTES];
            out[0] = (byte) 0x9c;
            out[1] = (byte) (0x71 | (allocation << 1));
            out[2] = 18;
            int pos = 4, count = 0;
            long buffer = 0;
            for (int sb = 0; sb < 8; ++sb) {
                buffer = (buffer << 4) | (scf[0][sb] & 0xF);
                count += 4;
                while (count >= 8) {
                    count -= 8;
                    out[pos++] = (byte) (buffer >> count);
                }
            }
            for (int block = 0; block < 16; ++block)
                for (int sb = 0; sb < 8; ++sb) {
                    int n = bits[0][sb];
                    if (n == 0) continue;
                    int range = (1 << n) - 1;
                    long q = ((((long) samples[block * 8 + sb] * range) >> (scf[0][sb] + 1)) + range) >> 1;
                    buffer = (buffer << n) | (q & ((1L << n) - 1));
                    count += n;
                    while (count >= 8) {
                        count -= 8;
                        out[pos++] = (byte) (buffer >> count);
                    }
                }
            if (count != 0) out[pos] = (byte) (buffer << (8 - count));
            out[3] = (byte) crc(f, out, 0);
            return out;
        }

        /**
         * Encodes PCM (any length; a partial frame waits for the next call) into radio packets,
         * each "7e 00 [up to 6 escaped frames] 7e". Returns the bytes and, via samplesOut[0], how
         * many samples they carry.
         */
        public byte[] packets(short[] pcm, int n, int[] samplesOut) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(n / 2);
            int frames = 0, inPacket = 0;
            for (int i = 0; i < n; i++) {
                pending[npending++] = pcm[i];
                if (npending < SAMPLES_PER_FRAME) continue;
                npending = 0;
                if (inPacket == 0) {
                    out.write(0x7e);
                    out.write(0x00);
                }
                for (byte b : encodeFrame(pending, 0)) {
                    int v = b & 0xFF;
                    if (v == 0x7d || v == 0x7e) {
                        out.write(0x7d);
                        out.write(v ^ 0x20);
                    } else {
                        out.write(v);
                    }
                }
                frames++;
                if (++inPacket == FRAMES_PER_PACKET) {
                    out.write(0x7e);
                    inPacket = 0;
                }
            }
            if (inPacket != 0) out.write(0x7e);
            if (samplesOut != null) samplesOut[0] = frames * SAMPLES_PER_FRAME;
            return out.toByteArray();
        }
    }

    // ------------------------------------------------------------ decoder
    /** Takes the radio's byte stream and gives back 32 kHz PCM. */
    public static final class Decoder {
        private int index;
        private final short[][] v = new short[2][8 * 10];   // [odd][i*10 + j]
        private final byte[] packet = new byte[65536];
        private int size;
        private boolean started, escaped;
        public int badFrames, goodFrames;
        /** Command byte of the last packet: 0 = receive audio, 1 = end, 2 = ack, 9 = our own TX echo. */
        public int lastCommand = -1;

        private void synthesize8(short[] input, int io, int scale, short[] output, int oo) {
            int idx = index != 0 ? 10 - index : 0, odd = idx & 1;
            short[] o = v[odd], p = v[1 - odd];
            int shr = 12 + scale;
            long[] a = new long[4], b = new long[4];
            long s07 = ((long) input[io] + input[io + 7]) >> 1, d07 = ((long) input[io] - input[io + 7]) >> 1;
            long s16 = ((long) input[io + 1] + input[io + 6]) >> 1, d16 = ((long) input[io + 1] - input[io + 6]) >> 1;
            long s25 = ((long) input[io + 2] + input[io + 5]) >> 1, d25 = ((long) input[io + 2] - input[io + 5]) >> 1;
            long s34 = ((long) input[io + 3] + input[io + 4]) >> 1, d34 = ((long) input[io + 3] - input[io + 4]) >> 1;
            a[0] = ((s07 + s34) - (s25 + s16)) * cos16[4];
            b[3] = (-(s07 + s34) - (s25 + s16)) * 8192;
            a[2] = (s07 - s34) * cos16[6] + (s25 - s16) * cos16[2];
            b[1] = (s34 - s07) * cos16[2] + (s25 - s16) * cos16[6];
            a[1] = d07 * cos16[5] - d16 * cos16[1] + d25 * cos16[7] + d34 * cos16[3];
            b[2] = -d07 * cos16[1] - d16 * cos16[3] - d25 * cos16[5] - d34 * cos16[7];
            a[3] = d07 * cos16[7] - d16 * cos16[5] + d25 * cos16[3] - d34 * cos16[1];
            b[0] = -d07 * cos16[3] + d16 * cos16[7] + d25 * cos16[1] + d34 * cos16[5];
            for (int i = 0; i < 4; ++i) {
                a[i] = rounded(a[i], shr);
                b[i] = rounded(b[i], shr);
            }
            o[idx] = sat(a[0]);
            p[idx] = sat(-a[0]);
            for (int i = 1; i < 4; ++i) {
                o[i * 10 + idx] = sat(a[i]);
                o[(8 - i) * 10 + idx] = sat(-a[i]);
            }
            o[4 * 10 + idx] = 0;
            for (int i = 1; i <= 4; ++i) {
                p[i * 10 + idx] = sat(b[i - 1]);
                p[(8 - i) * 10 + idx] = sat(b[i - 1]);
            }
            for (int i = 0; i < 8; ++i) {
                long sum = 0;
                for (int j = 0; j < 10; ++j) sum += (long) o[i * 10 + j] * dec_window8[i][index + j];
                output[oo + i] = sat(rounded(sum, 13));
            }
            index = index < 9 ? index + 1 : 0;
        }

        /** Decodes one mono 8-subband frame into out[oo..]; returns samples written. */
        int decodeFrame(Frame f, byte[] data, int o, short[] out, int oo) {
            int pos = o + 4, count = 0;
            long buffer = 0;
            int[][] scf = new int[2][8], bits = new int[2][8];
            for (int sb = 0; sb < f.subbands; ++sb) {
                while (count < 4) {
                    buffer = (buffer << 8) | (data[pos++] & 0xFF);
                    count += 8;
                }
                count -= 4;
                scf[0][sb] = (int) ((buffer >> count) & 0xF);
            }
            allocate(f, scf, bits, 0);
            int maximum = 0;
            for (int sb = 0; sb < f.subbands; ++sb) maximum = Math.max(maximum, scf[0][sb]);
            int scale = 14 - maximum;
            short[] samples = new short[f.blocks * f.subbands];
            for (int block = 0; block < f.blocks; ++block)
                for (int sb = 0; sb < f.subbands; ++sb) {
                    int n = bits[0][sb];
                    if (n == 0) continue;
                    while (count < n) {
                        buffer = (buffer << 8) | (data[pos++] & 0xFF);
                        count += 8;
                    }
                    count -= n;
                    long q = (buffer >> count) & ((1L << n) - 1);
                    long value = (q * 2 + 1) * rangeScale[n - 1];
                    samples[block * f.subbands + sb] = wrap((value - (1L << 28)) >> (28 - (scf[0][sb] + 1 + scale)));
                }
            for (int block = 0; block < f.blocks; ++block) synthesize8(samples, block * 8, scale, out, oo + block * 8);
            return f.blocks * f.subbands;
        }

        /**
         * Feeds bytes from the radio's audio channel. Decoded receive audio (32 kHz) goes to sink.
         * Packets of our own transmit echo (command 9) are skipped.
         */
        public void feed(byte[] bytes, int n, PcmSink sink) {
            for (int i = 0; i < n; i++) {
                int b = bytes[i] & 0xFF;
                if (b == 0x7e) {
                    if (started && size > 0 && !escaped) packet(sink);
                    escaped = false;
                    started = true;
                    size = 0;
                    continue;
                }
                if (!started) continue;
                if (!escaped && b == 0x7d) {
                    escaped = true;
                    continue;
                }
                int value = escaped ? b ^ 0x20 : b;
                escaped = false;
                if (size >= packet.length) {   // runaway: drop and resync
                    started = false;
                    size = 0;
                    continue;
                }
                packet[size++] = (byte) value;
            }
        }

        private final short[] pcm = new short[16 * 8 * 64];

        private void packet(PcmSink sink) {
            lastCommand = packet[0] & 0xFF;
            if (lastCommand != 0 && lastCommand != 3) return;   // 0/3 = receive audio
            int pos = 1, outN = 0;
            while (pos < size) {
                Frame f = header(packet, pos, size - pos);
                if (f == null || f.mode != 0 || f.subbands != 8) {
                    badFrames++;
                    break;
                }
                if (outN + f.blocks * f.subbands > pcm.length) {
                    if (sink != null) sink.pcm(pcm, outN, rate(f));
                    outN = 0;
                }
                outN += decodeFrame(f, packet, pos, pcm, outN);
                goodFrames++;
                pos += f.size();
                if (sink != null && pos >= size) sink.pcm(pcm, outN, rate(f));
            }
        }

        private static int rate(Frame f) {
            return new int[]{16000, 32000, 44100, 48000}[f.frequency];
        }
    }

    /** Test hooks: one raw frame each way (no packet framing). */
    public static byte[] testEncode(Encoder e, short[] pcm, int allocation) {
        return e.encodeFrame(pcm, 0, allocation);
    }

    public static short[] testDecode(Decoder d, byte[] frame) {
        Frame f = header(frame, 0, frame.length);
        if (f == null) return null;
        short[] out = new short[f.blocks * f.subbands];
        d.decodeFrame(f, frame, 0, out, 0);
        return out;
    }

    /** Where decoded audio goes. */
    public interface PcmSink {
        void pcm(short[] samples, int n, int rate);
    }

    // ------------------------------------------------------------ tables (HTCommander radio_audio_codec_tables.h)
    static final short[][] enc_window8 = { {0, 185, 2228, -2228, -185, 0, 185, 2228, -2228, -185}, {27, 480, 4039, -480, 30, 27, 480, 4039, -480, 30}, {5, 263, 2719, -1743, -115, 5, 263, 2719, -1743, -115}, {58, 502, 4764, 290, 69, 58, 502, 4764, 290, 69}, {11, 343, 3197, -1280, -54, 11, 343, 3197, -1280, -54}, {48, 532, 4612, 96, 65, 48, 532, 4612, 96, 65}, {18, 418, 3644, -856, -6, 18, 418, 3644, -856, -6}, {37, 521, 4367, -161, 53, 37, 521, 4367, -161, 53}, };
    static final short[][] enc_window8b = { {66, 424, 4815, 424, 66, 66, 424, 4815, 424, 66}, {30, -480, 4039, 480, 27, 30, -480, 4039, 480, 27}, {69, 290, 4764, 502, 58, 69, 290, 4764, 502, 58}, {-115, -1743, 2719, 263, 5, -115, -1743, 2719, 263, 5}, {65, 96, 4612, 532, 48, 65, 96, 4612, 532, 48}, {-54, -1280, 3197, 343, 11, -54, -1280, 3197, 343, 11}, {53, -161, 4367, 521, 37, 53, -161, 4367, 521, 37}, {-6, -856, 3644, 418, 18, -6, -856, 3644, 418, 18}, };
    static final short[][] enc_cosMatrix8 = { {5793, 6811, 7568, 8035, 4551, 3135, 1598, 8192}, {-5793, -1598, 3135, 6811, -8035, -7568, -4551, 8192}, {-5793, -8035, -3135, 4551, 1598, 7568, 6811, 8192}, {5793, -4551, -7568, 1598, 6811, -3135, -8035, 8192}, {5793, 4551, -7568, -1598, -6811, -3135, 8035, 8192}, {-5793, 8035, -3135, -4551, -1598, 7568, -6811, 8192}, {-5793, 1598, 3135, -6811, 8035, -7568, 4551, 8192}, {5793, -6811, 7568, -8035, -4551, 3135, -1598, 8192}, };
    static final short[][] dec_window8 = { {0, -132, -371, -848, -4456, -9631, 4456, -848, 371, -132, 0, -132, -371, -848, -4456, -9631, 4456, -848, 371, -132}, {-10, -138, -526, -580, -5438, -9528, 3486, -1004, 229, -117, -10, -138, -526, -580, -5438, -9528, 3486, -1004, 229, -117}, {-22, -131, -685, -192, -6395, -9224, 2561, -1063, 108, -97, -22, -131, -685, -192, -6395, -9224, 2561, -1063, 108, -97}, {-36, -106, -835, 322, -7287, -8734, 1711, -1042, 12, -75, -36, -106, -835, 322, -7287, -8734, 1711, -1042, 12, -75}, {-54, -59, -960, 959, -8078, -8078, 959, -960, -59, -54, -54, -59, -960, 959, -8078, -8078, 959, -960, -59, -54}, {-75, 12, -1042, 1711, -8734, -7287, 322, -835, -106, -36, -75, 12, -1042, 1711, -8734, -7287, 322, -835, -106, -36}, {-97, 108, -1063, 2561, -9224, -6395, -192, -685, -131, -22, -97, 108, -1063, 2561, -9224, -6395, -192, -685, -131, -22}, {-117, 229, -1004, 3486, -9528, -5438, -580, -526, -138, -10, -117, 229, -1004, 3486, -9528, -5438, -580, -526, -138, -10}, };
    static final int[] CRC8 = { 0x00, 0x1d, 0x3a, 0x27, 0x74, 0x69, 0x4e, 0x53, 0xe8, 0xf5, 0xd2, 0xcf, 0x9c, 0x81, 0xa6, 0xbb, 0xcd, 0xd0, 0xf7, 0xea, 0xb9, 0xa4, 0x83, 0x9e, 0x25, 0x38, 0x1f, 0x02, 0x51, 0x4c, 0x6b, 0x76, 0x87, 0x9a, 0xbd, 0xa0, 0xf3, 0xee, 0xc9, 0xd4, 0x6f, 0x72, 0x55, 0x48, 0x1b, 0x06, 0x21, 0x3c, 0x4a, 0x57, 0x70, 0x6d, 0x3e, 0x23, 0x04, 0x19, 0xa2, 0xbf, 0x98, 0x85, 0xd6, 0xcb, 0xec, 0xf1, 0x13, 0x0e, 0x29, 0x34, 0x67, 0x7a, 0x5d, 0x40, 0xfb, 0xe6, 0xc1, 0xdc, 0x8f, 0x92, 0xb5, 0xa8, 0xde, 0xc3, 0xe4, 0xf9, 0xaa, 0xb7, 0x90, 0x8d, 0x36, 0x2b, 0x0c, 0x11, 0x42, 0x5f, 0x78, 0x65, 0x94, 0x89, 0xae, 0xb3, 0xe0, 0xfd, 0xda, 0xc7, 0x7c, 0x61, 0x46, 0x5b, 0x08, 0x15, 0x32, 0x2f, 0x59, 0x44, 0x63, 0x7e, 0x2d, 0x30, 0x17, 0x0a, 0xb1, 0xac, 0x8b, 0x96, 0xc5, 0xd8, 0xff, 0xe2, 0x26, 0x3b, 0x1c, 0x01, 0x52, 0x4f, 0x68, 0x75, 0xce, 0xd3, 0xf4, 0xe9, 0xba, 0xa7, 0x80, 0x9d, 0xeb, 0xf6, 0xd1, 0xcc, 0x9f, 0x82, 0xa5, 0xb8, 0x03, 0x1e, 0x39, 0x24, 0x77, 0x6a, 0x4d, 0x50, 0xa1, 0xbc, 0x9b, 0x86, 0xd5, 0xc8, 0xef, 0xf2, 0x49, 0x54, 0x73, 0x6e, 0x3d, 0x20, 0x07, 0x1a, 0x6c, 0x71, 0x56, 0x4b, 0x18, 0x05, 0x22, 0x3f, 0x84, 0x99, 0xbe, 0xa3, 0xf0, 0xed, 0xca, 0xd7, 0x35, 0x28, 0x0f, 0x12, 0x41, 0x5c, 0x7b, 0x66, 0xdd, 0xc0, 0xe7, 0xfa, 0xa9, 0xb4, 0x93, 0x8e, 0xf8, 0xe5, 0xc2, 0xdf, 0x8c, 0x91, 0xb6, 0xab, 0x10, 0x0d, 0x2a, 0x37, 0x64, 0x79, 0x5e, 0x43, 0xb2, 0xaf, 0x88, 0x95, 0xc6, 0xdb, 0xfc, 0xe1, 0x5a, 0x47, 0x60, 0x7d, 0x2e, 0x33, 0x14, 0x09, 0x7f, 0x62, 0x45, 0x58, 0x0b, 0x16, 0x31, 0x2c, 0x97, 0x8a, 0xad, 0xb0, 0xe3, 0xfe, 0xd9, 0xc4 };
    static final int[] rangeScale = { 0x0FFFFFFF, 0x05555556, 0x02492492, 0x01111111, 0x00842108, 0x00410410, 0x00204081, 0x00101010, 0x00080402, 0x00040100, 0x00020040, 0x00010010, 0x00008004, 0x00004001, 0x00002000, 0x00001000 };
    static final int[] cos8 = { 8192, 7568, 5793, 3135 };
    static final int[] cos16 = { 8192, 8035, 7568, 6811, 5793, 4551, 3135, 1598 };
    static final int[][] LOUDNESS4 = {{-1, 0, 0, 0}, {-2, 0, 0, 1}, {-2, 0, 0, 1}, {-2, 0, 0, 1}};
    static final int[][] LOUDNESS8 = {{-2, 0, 0, 0, 0, 0, 0, 1}, {-3, 0, 0, 0, 0, 0, 1, 2}, {-4, 0, 0, 0, 0, 0, 1, 2}, {-4, 0, 0, 0, 0, 0, 1, 2}};
}
