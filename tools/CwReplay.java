import com.bubsgarage.pockethf.core.*;

import java.io.File;

/**
 * Replays a recorded WAV (from CW > Record CW audio, or any mono/stereo 16-bit WAV) into the CW
 * decoder and prints what it copied. Give the message that was sent to get a character error rate.
 *   java -cp /tmp/hf CwReplay cw-20261224-191500.wav "CQ CQ CQ DE N0CALL N0CALL N0CALL K"
 */
public class CwReplay {
    public static void main(String[] a) throws Exception {
        if (a.length < 1) {
            System.out.println("usage: CwReplay file.wav [\"text that was sent\"]");
            return;
        }
        byte[] b = java.nio.file.Files.readAllBytes(new File(a[0]).toPath());
        int ch = b[22] & 0xff, rate = (b[24] & 0xff) | (b[25] & 0xff) << 8 | (b[26] & 0xff) << 16;
        int data = 12;
        while (!(b[data] == 'd' && b[data + 1] == 'a' && b[data + 2] == 't' && b[data + 3] == 'a')) {
            int len = (b[data + 4] & 0xff) | (b[data + 5] & 0xff) << 8 | (b[data + 6] & 0xff) << 16;
            data += 8 + len;
        }
        data += 8;
        int n = (b.length - data) / (2 * ch);
        short[] pcm = new short[n];
        for (int i = 0; i < n; i++) pcm[i] = (short) ((b[data + i * 2 * ch] & 0xff) | b[data + i * 2 * ch + 1] << 8);
        float[] x;
        if (rate == Resampler.OUT_RATE) {
            x = new float[n];
            for (int i = 0; i < n; i++) x[i] = pcm[i] / 32767f;
        } else {
            Resampler rs = new Resampler(rate);
            float[] out = new float[(int) ((long) n * Resampler.OUT_RATE / rate) + 64];
            x = java.util.Arrays.copyOf(out, rs.process(pcm, n, out));
        }
        CwDecoder d = new CwDecoder(Resampler.OUT_RATE);
        StringBuilder got = new StringBuilder();
        d.setSink(got::append);
        CwTest.feed(d, x);
        CwTest.feed(d, new float[Resampler.OUT_RATE]);
        d.flush();
        String g = got.toString().trim().replaceAll(" +", " ");
        System.out.printf("%s: %.1f s, tone %.0f Hz, %.1f WPM%n%s%n", new File(a[0]).getName(), n / (double) rate, d.tone(), d.wpm(), g);
        if (a.length > 1) System.out.printf("character errors vs sent text: %.1f%%%n", CwTest.cer(a[1].trim().replaceAll(" +", " "), g) * 100);
    }
}
