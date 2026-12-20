package dev.silas.arboosteroid.boost;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.junit.Test;

/** Simulates the server side of docs/boosteroid-native-protocol.md and checks the client. */
public class StreamSimulationTest {
    private static final String KEY = "00112233445566778899aabbccddeeff";

    private static List<byte[]> frame(int frame, byte[] payload, int parity, int[] pktNo) throws Exception {
        byte[] key = VideoAssembler.hexToBytes(KEY);
        int data = (payload.length + 1407) / 1408, total = data + parity;
        byte[] buf = new byte[total * 1410];
        Cipher c = Cipher.getInstance("AES/CBC/NoPadding");
        for (int k = 0; k < data; k++) {
            int off = k * 1408, len = Math.min(1408, payload.length - off);
            byte[] p = new byte[1408];
            System.arraycopy(payload, off, p, 0, len);
            byte[] iv = new byte[16];
            iv[6] = (byte) frame; iv[7] = (byte) (frame >> 8); iv[14] = (byte) k; iv[15] = (byte) (k >> 8);
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
            byte[] e = c.doFinal(p);
            buf[k * 1410] = (byte) len; buf[k * 1410 + 1] = (byte) (len >> 8);
            System.arraycopy(e, 0, buf, k * 1410 + 2, 1408);
        }
        new ReedSolomon(data, parity).encode(buf, 0, 1410);
        List<byte[]> out = new ArrayList<>();
        for (int k = 0; k < total; k++) {
            byte[] p = new byte[1420];
            int n = pktNo[0]++ & 0xFFFF;
            int[] h = {n, frame & 0xFFFF, k, data, total};
            for (int i = 0; i < 5; i++) { p[2 * i] = (byte) h[i]; p[2 * i + 1] = (byte) (h[i] >> 8); }
            System.arraycopy(buf, k * 1410, p, 10, 1410);
            out.add(p);
        }
        return out;
    }

    @Test
    public void videoFramesSurviveLossAndReorderingAcrossWrap() throws Exception {
        Random r = new Random(1);
        List<byte[]> sent = new ArrayList<>();
        List<byte[]> got = new ArrayList<>();
        VideoAssembler va = new VideoAssembler(new VideoAssembler.Sink() {
            public void onFrame(byte[] d, int l, int f, boolean k) { got.add(Arrays.copyOf(d, l)); }
            public void onKeyframeNeeded(String s) { }
            public void onNack(List<Integer> p) { }
            public void log(String m) { }
        });
        va.setKey(KEY);
        int[] pkt = {65530};
        long now = 0;
        for (int f = 65520; f < 65520 + 90; f++) {
            int size = (f - 65520) % 30 == 0 ? 50000 + r.nextInt(20000) : 2000 + r.nextInt(9000);
            byte[] pl = new byte[size];
            r.nextBytes(pl);
            pl[0] = 0; pl[1] = 0; pl[2] = 0; pl[3] = 1;
            pl[4] = (byte) ((f - 65520) % 30 == 0 ? 0x67 : 0x41);
            int data = (size + 1407) / 1408, parity = Math.max(1, data / 5);
            List<byte[]> pk = frame(f & 0xFFFF, pl, parity, pkt);
            int drop = r.nextInt(parity + 1);
            Set<Integer> d = new HashSet<>();
            while (d.size() < drop) d.add(r.nextInt(pk.size()));
            List<byte[]> send = new ArrayList<>();
            for (int i = 0; i < pk.size(); i++) if (!d.contains(i)) send.add(pk.get(i));
            if (r.nextInt(4) == 0) Collections.shuffle(send, r);
            sent.add(pl);
            for (byte[] p : send) va.onPacket(p, 1420, now);
            now += 16;
        }
        assertEquals(sent.size(), got.size());
        for (int i = 0; i < sent.size(); i++) assertTrue("frame " + i, Arrays.equals(sent.get(i), got.get(i)));
        assertTrue(va.stats.recovered > 0);
    }

    @Test
    public void audioRecoversFromRedundancyAndConceals() throws Exception {
        byte[] key = VideoAssembler.hexToBytes(KEY);
        Random r = new Random(3);
        List<byte[]> opus = new ArrayList<>();
        for (int i = 0; i < 100; i++) { byte[] o = new byte[20 + r.nextInt(300)]; r.nextBytes(o); opus.add(o); }
        List<Integer> out = new ArrayList<>();
        AudioDepacketizer ad = new AudioDepacketizer(new AudioDepacketizer.Sink() {
            public void onOpus(byte[] d, int l) {
                byte[] c = Arrays.copyOf(d, l);
                for (int i = 0; i < opus.size(); i++) if (Arrays.equals(opus.get(i), c)) { out.add(i); return; }
                out.add(-2);
            }
            public void onLost() { out.add(-1); }
        });
        ad.setKey(KEY);
        Cipher c = Cipher.getInstance("AES/CBC/NoPadding");
        long base = 4294967290L;
        for (int s = 0; s < 100; s++) {
            long seq = (base + s) & 0xFFFFFFFFL;
            int cnt = Math.min(3, s + 1);
            int flags = (cnt << 5) | 3;
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            b.write(1); b.write(flags);
            b.write((int) (seq >> 24)); b.write((int) (seq >> 16)); b.write((int) (seq >> 8)); b.write((int) seq);
            for (int k = 0; k < cnt; k++) {
                byte[] o = opus.get(s - k);
                byte[] padded = Arrays.copyOf(o, (o.length + 15) & ~15);
                byte[] iv = new byte[16];
                long fs = (seq - k) & 0xFFFFFFFFL;
                iv[0] = (byte) (flags & 31); iv[4] = 1;
                for (int i = 0; i < 4; i++) iv[12 + i] = (byte) (fs >> (8 * i));
                c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
                byte[] e = c.doFinal(padded);
                b.write(k); b.write(o.length >> 8); b.write(o.length & 255); b.write(e, 0, e.length);
            }
            byte[] pk = b.toByteArray();
            boolean lose = (s % 10 == 4) || (s >= 50 && s <= 52);
            if (!lose) ad.onPacket(pk, pk.length);
        }
        assertEquals(100, out.size());
        for (int i = 0; i < 100; i++) {
            int v = out.get(i);
            assertTrue("frame " + i + " was " + v, v == i || v == -1);
        }
        assertEquals(1, ad.concealed); // frame 50 (51/52 come from packet 53's redundancy)
    }
}
