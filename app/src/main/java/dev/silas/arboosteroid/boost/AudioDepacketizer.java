package dev.silas.arboosteroid.boost;

import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Boosteroid audio datagrams → Opus frames in order (see docs/boosteroid-native-protocol.md,
 * "Audio packets"). Each packet carries the newest frame plus up to 7 older ones, used to
 * fill gaps; gaps that cannot be filled are reported for loss concealment.
 *
 * Not thread-safe: feed it from the single UDP receive thread.
 */
public final class AudioDepacketizer {
    public interface Sink {
        /** One Opus packet (48 kHz stereo, 20 ms). [data] is only valid during the call. */
        void onOpus(byte[] data, int length);

        /** One frame is missing; conceal it. */
        void onLost();
    }

    static final int MAX_OPUS = 1275;
    static final int MAX_BACK = 8;

    private final Sink sink;
    private final Cipher cipher;
    private volatile SecretKeySpec key;
    private final byte[] iv = new byte[16];
    private final byte[] plain = new byte[(MAX_OPUS + 15) & ~15];

    private boolean started;
    private long lastSeq;

    // Entries of the current packet, indexed by how many frames back they are.
    private final int[] entryOffset = new int[MAX_BACK];
    private final int[] entryLength = new int[MAX_BACK];
    private final boolean[] entryPresent = new boolean[MAX_BACK];

    public long packets, frames, recovered, concealed, dropped;

    public AudioDepacketizer(Sink sink) throws java.security.GeneralSecurityException {
        this.sink = sink;
        cipher = Cipher.getInstance("AES/CBC/NoPadding");
    }

    public void setKey(String hex) {
        key = new SecretKeySpec(VideoAssembler.hexToBytes(hex), "AES");
    }

    /** Older protocol: RTP (v2, payload type 97) with plain Opus payload. */
    public static boolean isRtpOpus(byte[] p, int len) {
        return len >= 12 && (p[0] & 0xC0) == 0x80 && (p[1] & 0x7F) == 97;
    }

    public void onPacket(byte[] p, int len) {
        if (len >= 12 && isRtpOpus(p, len)) {
            int cc = p[0] & 0x0F;
            int off = 12 + 4 * cc;
            if (off < len) { frames++; sink.onOpus(Arrays.copyOfRange(p, off, len), len - off); }
            return;
        }
        if (len < 9 || (p[0] & 0xFF) != 1) { dropped++; return; }
        int flags = p[1] & 0xFF;
        int count = (flags >> 5) & 7;
        if (count == 0 || (flags & 2) == 0) { dropped++; return; }
        boolean encrypted = (flags & 1) != 0;
        if (encrypted && key == null) { dropped++; return; }
        long seq = ((p[2] & 0xFFL) << 24) | ((p[3] & 0xFFL) << 16) | ((p[4] & 0xFFL) << 8) | (p[5] & 0xFFL);
        packets++;

        Arrays.fill(entryPresent, false);
        int pos = 6;
        for (int i = 0; i < count; i++) {
            if (pos + 3 > len) { dropped++; return; }
            int back = p[pos] & 7;
            int opusLen = ((p[pos + 1] & 0xFF) << 8) | (p[pos + 2] & 0xFF);
            if (opusLen == 0 || opusLen > MAX_OPUS) { dropped++; return; }
            int stored = encrypted ? (opusLen + 15) & ~15 : opusLen;
            int start = pos + 3;
            if (start + stored > len) { dropped++; return; }
            entryOffset[back] = start;
            entryLength[back] = opusLen;
            entryPresent[back] = true;
            pos = start + stored;
        }

        if (started) {
            long ahead = (seq - lastSeq) & 0xFFFFFFFFL;
            if (ahead == 0 || ahead >= 0x80000000L) return; // duplicate or old
            long gap = ahead - 1;
            // Fill up to 7 missing frames (from redundancy or concealment); after a longer
            // interruption just resync instead of playing out a burst of filler.
            if (gap > 0 && gap < MAX_BACK) {
                for (int k = (int) gap; k >= 1; k--) {
                    if (entryPresent[k]) {
                        recovered++;
                        emit(p, k, flags, encrypted, seq);
                    } else {
                        concealed++;
                        sink.onLost();
                    }
                }
            }
        }
        started = true;
        lastSeq = seq;
        if (entryPresent[0]) emit(p, 0, flags, encrypted, seq); else { concealed++; sink.onLost(); }
    }

    private void emit(byte[] p, int back, int flags, boolean encrypted, long seq) {
        int off = entryOffset[back];
        int len = entryLength[back];
        if (!encrypted) {
            frames++;
            sink.onOpus(Arrays.copyOfRange(p, off, off + len), len);
            return;
        }
        long frameSeq = (seq - back) & 0xFFFFFFFFL;
        putLe32(iv, 0, flags & 0x1F);
        putLe32(iv, 4, 1);
        putLe32(iv, 8, 0);
        putLe32(iv, 12, frameSeq);
        try {
            int stored = (len + 15) & ~15;
            cipher.init(Cipher.DECRYPT_MODE, key, new IvParameterSpec(iv));
            cipher.doFinal(p, off, stored, plain, 0);
            frames++;
            sink.onOpus(plain, len);
        } catch (java.security.GeneralSecurityException e) {
            concealed++;
            sink.onLost();
        }
    }

    static void putLe32(byte[] b, int off, long v) {
        b[off] = (byte) v;
        b[off + 1] = (byte) (v >> 8);
        b[off + 2] = (byte) (v >> 16);
        b[off + 3] = (byte) (v >> 24);
    }
}
