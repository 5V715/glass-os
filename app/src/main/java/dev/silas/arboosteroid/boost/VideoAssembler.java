package dev.silas.arboosteroid.boost;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Turns Boosteroid video datagrams into decoder access units (see
 * docs/boosteroid-native-protocol.md, "Video packets"): collects the shards of each
 * frame (FEC group), rebuilds missing ones with Reed–Solomon parity, decrypts the data
 * shards and hands out complete frames strictly in order.
 *
 * Not thread-safe: feed it from the single UDP receive thread.
 */
public final class VideoAssembler {
    public static final int PACKET_SIZE = 1420;
    public static final int HEADER = 10;
    public static final int SHARD = 1410;
    public static final int PAYLOAD = 1408;
    static final int SLOTS = 8;
    static final int MAX_SHARDS = 1024;
    /** The Cauchy FEC over GF(2^8) only works up to 256 shards per group. */
    static final int MAX_FEC_SHARDS = 256;

    public static final int CODEC_H264 = 0;
    public static final int CODEC_HEVC = 1;
    public static final int CODEC_AV1 = 2;

    public interface Sink {
        /** One complete frame (Annex-B for H.264/HEVC). [data] is only valid during the call. */
        void onFrame(byte[] data, int length, int frameNumber, boolean keyframe);

        /** The stream needs an IDR frame (lost data or start). */
        void onKeyframeNeeded(String reason);

        /** Packet numbers worth re-requesting. */
        void onNack(List<Integer> packetNumbers);

        void log(String message);
    }

    /** Counters for the debug overlay. */
    public static final class Stats {
        public long packets, frames, keyframes, recovered, fecFailures, skipped, dropped, nacks;
        public long fecChecks, fecCheckMismatches;
    }

    private static final class Slot {
        int frame = -1;
        int dataShards, totalShards;
        int dataCount, parityCount;
        int firstPacketNumber;
        boolean complete, nacked;
        byte[] marks = new byte[MAX_SHARDS];
        byte[] buf = new byte[0];

        void reset() {
            frame = -1;
            dataShards = totalShards = dataCount = parityCount = 0;
            complete = nacked = false;
        }

        void start(int f, int data, int total, int packetNumber, int index) {
            frame = f;
            dataShards = data;
            totalShards = total;
            dataCount = parityCount = 0;
            complete = nacked = false;
            firstPacketNumber = (packetNumber - index) & 0xFFFF;
            Arrays.fill(marks, 0, total, (byte) 1);
            int need = total * SHARD;
            if (buf.length < need) buf = new byte[need];
        }
    }

    private final Sink sink;
    private final Slot[] slots = new Slot[SLOTS];
    private final ReedSolomon[] rsCache = new ReedSolomon[MAX_FEC_SHARDS + 1];
    private final Cipher cipher;
    private volatile SecretKeySpec key;
    private final byte[] iv = new byte[16];
    private byte[] out = new byte[256 * 1024];
    private final byte[] plain = new byte[PAYLOAD];

    private int codec = CODEC_H264;
    /** Next frame number to deliver, or -1 before the first packet. */
    private int expected = -1;
    /** After a loss, frames are discarded until the next keyframe. */
    private boolean waitForKeyframe = true;
    private long stallSince = 0;
    private long lastKeyframeRequest = 0;
    /** Verify our parity against the server's for the first few frames (debug log). */
    public boolean selfCheckFec = true;
    private int selfChecksLeft = 12;
    /** Parity we computed for a delivered frame, compared with the server's as it arrives. */
    private int checkFrame = -1, checkData, checkTotal, checkSeen, checkBad;
    private byte[] checkParity;

    public final Stats stats = new Stats();

    public VideoAssembler(Sink sink) throws java.security.GeneralSecurityException {
        this.sink = sink;
        for (int i = 0; i < SLOTS; i++) slots[i] = new Slot();
        cipher = Cipher.getInstance("AES/CBC/NoPadding");
    }

    public void setCodec(int codec) {
        this.codec = codec;
    }

    /**
     * From "stream/setstatus": with svc != 1 the encoder's odd frames are not used as
     * references, so a lost odd frame can be skipped without waiting for a keyframe.
     */
    private boolean oddFramesDroppable = true;

    public void setSvc(int svc) {
        oddFramesDroppable = svc != 1;
    }

    /** AES-128 key as hex string, from the "stream/key" control message. */
    public void setKey(String hex) {
        key = new SecretKeySpec(hexToBytes(hex), "AES");
    }

    public static byte[] hexToBytes(String hex) {
        if (hex == null || hex.isEmpty() || (hex.length() & 1) != 0) {
            throw new IllegalArgumentException("bad hex key");
        }
        byte[] b = new byte[hex.length() / 2];
        for (int i = 0; i < b.length; i++) {
            int hi = Character.digit(hex.charAt(2 * i), 16);
            int lo = Character.digit(hex.charAt(2 * i + 1), 16);
            if (hi < 0 || lo < 0) throw new IllegalArgumentException("bad hex key");
            b[i] = (byte) ((hi << 4) | lo);
        }
        return b;
    }

    static int u16(byte[] b, int off) {
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8);
    }

    /** True if a is before b in 16-bit sequence space. */
    static boolean before(int a, int b) {
        int d = (b - a) & 0xFFFF;
        return d != 0 && d < 0x8000;
    }

    public void reset() {
        for (Slot s : slots) s.reset();
        expected = -1;
        waitForKeyframe = true;
        stallSince = 0;
    }

    /** Handles one datagram; [now] is a millisecond clock (injectable for tests). */
    public void onPacket(byte[] pkt, int len, long now) {
        if (len != PACKET_SIZE || key == null) return;
        stats.packets++;
        int number = u16(pkt, 0);
        int frame = u16(pkt, 2);
        int index = u16(pkt, 4);
        int data = u16(pkt, 6);
        int total = u16(pkt, 8);
        if (data <= 0 || total < data || total > MAX_SHARDS || index >= total) {
            stats.dropped++;
            return;
        }
        if (expected < 0) {
            expected = frame;
            requestKeyframe("start", now);
        }
        if (checkFrame >= 0 && ((frame - checkFrame) & 0xFFFF) > SLOTS && !before(frame, checkFrame)) {
            sink.log("video: FEC self-check frame " + checkFrame + " incomplete (" + checkSeen + " parity shards seen, "
                + checkBad + " mismatched)");
            if (checkSeen > 0) { stats.fecChecks++; if (checkBad > 0) stats.fecCheckMismatches++; }
            checkFrame = -1;
            checkParity = null;
        }
        if (frame == checkFrame && index >= checkData && index < checkTotal && total == checkTotal) {
            compareParity(pkt, index);
        }
        if (before(frame, expected)) {
            stats.dropped++;
            return;
        }
        if (((frame - expected) & 0xFFFF) >= SLOTS) {
            sink.log("video: jumped from frame " + expected + " to " + frame + ", resetting");
            for (Slot s : slots) s.reset();
            expected = frame;
            waitForKeyframe = true;
            requestKeyframe("frame gap", now);
        }
        Slot slot = slots[frame % SLOTS];
        if (slot.frame != frame) slot.start(frame, data, total, number, index);
        if (slot.complete || slot.marks[index] == 0 || slot.totalShards != total) return;

        System.arraycopy(pkt, HEADER, slot.buf, index * SHARD, SHARD);
        slot.marks[index] = 0;
        if (index < slot.dataShards) slot.dataCount++; else slot.parityCount++;

        if (slot.dataCount == slot.dataShards) {
            slot.complete = true;
            if (selfCheckFec && selfChecksLeft > 0 && slot.parityCount == 0 && checkFrame < 0) prepareCheck(slot);
        } else if (slot.parityCount > 0 && slot.dataCount + slot.parityCount >= slot.dataShards) {
            tryReconstruct(slot);
        }
        if (!slot.complete && index == total - 1 && !slot.nacked) {
            slot.nacked = true;
            List<Integer> missing = new ArrayList<>();
            for (int k = 0; k < slot.totalShards; k++) {
                if (slot.marks[k] != 0) missing.add((slot.firstPacketNumber + k) & 0xFFFF);
            }
            if (!missing.isEmpty()) {
                stats.nacks += missing.size();
                sink.onNack(missing);
            }
        }
        if (slot.complete && frame != expected && isKeyframe(slot)) {
            // A newer keyframe makes everything before it obsolete.
            for (Slot s : slots) if (s != slot && s.frame >= 0 && before(s.frame, frame)) s.reset();
            expected = frame;
        }
        deliver(now);
    }

    private void tryReconstruct(Slot slot) {
        if (slot.totalShards > MAX_FEC_SHARDS) return;
        ReedSolomon rs = rsCache[slot.totalShards];
        if (rs == null || rs.dataShards != slot.dataShards) {
            rs = new ReedSolomon(slot.dataShards, slot.totalShards - slot.dataShards);
            rsCache[slot.totalShards] = rs;
        }
        for (int k = 0; k < slot.dataShards; k++) {
            if (slot.marks[k] != 0) Arrays.fill(slot.buf, k * SHARD, (k + 1) * SHARD, (byte) 0);
        }
        boolean ok = rs.reconstruct(slot.buf, 0, slot.marks, SHARD);
        if (ok) {
            for (int k = 0; k < slot.dataShards; k++) {
                if (u16(slot.buf, k * SHARD) > PAYLOAD) { ok = false; break; }
            }
        }
        if (ok) {
            for (int k = 0; k < slot.dataShards; k++) slot.marks[k] = 0;
            slot.dataCount = slot.dataShards;
            slot.complete = true;
            stats.recovered++;
        } else {
            stats.fecFailures++;
            sink.log("video: FEC reconstruct failed for frame " + slot.frame);
            for (int k = 0; k < slot.dataShards; k++) {
                // Rebuilt garbage must not count as received.
                if (slot.marks[k] != 0) Arrays.fill(slot.buf, k * SHARD, (k + 1) * SHARD, (byte) 0);
            }
        }
    }

    /**
     * Computes the parity for a frame that arrived complete without any parity yet; the
     * server's parity shards are compared as they come in. Proves our FEC matches theirs.
     */
    private void prepareCheck(Slot slot) {
        if (slot.totalShards > MAX_FEC_SHARDS || slot.totalShards == slot.dataShards) return;
        selfChecksLeft--;
        int n = slot.totalShards * SHARD;
        byte[] copy = Arrays.copyOf(slot.buf, n);
        new ReedSolomon(slot.dataShards, slot.totalShards - slot.dataShards).encode(copy, 0, SHARD);
        checkParity = copy;
        checkFrame = slot.frame;
        checkData = slot.dataShards;
        checkTotal = slot.totalShards;
        checkSeen = checkBad = 0;
    }

    private void compareParity(byte[] pkt, int index) {
        boolean same = true;
        int base = index * SHARD;
        for (int i = 0; i < SHARD; i++) {
            if (checkParity[base + i] != pkt[HEADER + i]) { same = false; break; }
        }
        checkSeen++;
        if (!same) checkBad++;
        if (checkSeen == checkTotal - checkData) {
            stats.fecChecks++;
            if (checkBad > 0) stats.fecCheckMismatches++;
            sink.log("video: FEC self-check frame " + checkFrame + " (" + checkData + "+" + (checkTotal - checkData)
                + "): " + (checkBad == 0 ? "parity matches" : "PARITY MISMATCH in " + checkBad + " shard(s)"));
            checkFrame = -1;
            checkParity = null;
        }
    }

    private void requestKeyframe(String reason, long now) {
        if (now - lastKeyframeRequest < 400) return;
        lastKeyframeRequest = now;
        sink.onKeyframeNeeded(reason);
    }

    private void deliver(long now) {
        for (int guard = 0; guard < SLOTS; guard++) {
            Slot slot = slots[expected % SLOTS];
            if (slot.frame == expected && slot.complete) {
                emit(slot);
                slot.reset();
                expected = (expected + 1) & 0xFFFF;
                stallSince = 0;
                continue;
            }
            // The expected frame is missing or incomplete: wait a little if newer frames are done.
            int newerComplete = 0;
            for (Slot s : slots) if (s.complete && s.frame >= 0 && before(expected, s.frame)) newerComplete++;
            if (newerComplete == 0) return;
            if (stallSince == 0) stallSince = now;
            if (newerComplete < 3 && now - stallSince < 60) return;
            stats.skipped++;
            if (slot.frame == expected) slot.reset();
            boolean droppable = oddFramesDroppable && (expected & 1) == 1;
            sink.log("video: giving up on frame " + expected + (droppable ? " (non-reference)" : ""));
            expected = (expected + 1) & 0xFFFF;
            stallSince = 0;
            if (!droppable) {
                waitForKeyframe = true;
                requestKeyframe("lost frame", now);
            }
        }
    }

    private void decryptShard(Slot slot, int k) throws java.security.GeneralSecurityException {
        Arrays.fill(iv, (byte) 0);
        iv[6] = (byte) slot.frame;
        iv[7] = (byte) (slot.frame >> 8);
        iv[14] = (byte) k;
        iv[15] = (byte) (k >> 8);
        cipher.init(Cipher.DECRYPT_MODE, key, new IvParameterSpec(iv));
        cipher.doFinal(slot.buf, k * SHARD + 2, PAYLOAD, plain, 0);
    }

    private boolean isKeyframe(Slot slot) {
        try {
            Arrays.fill(iv, (byte) 0);
            iv[6] = (byte) slot.frame;
            iv[7] = (byte) (slot.frame >> 8);
            cipher.init(Cipher.DECRYPT_MODE, key, new IvParameterSpec(iv));
            byte[] head = cipher.doFinal(slot.buf, 2, 16);
            return isKeyframeStart(head, codec);
        } catch (java.security.GeneralSecurityException e) {
            return false;
        }
    }

    static boolean isKeyframeStart(byte[] c, int codec) {
        if (codec == CODEC_AV1) {
            // OBU header: sequence header OBU (type 1) without extension at the start.
            return c.length >= 3 && (c[2] & 0x80) == 0 && (c[2] & 0x08) != 0;
        }
        if (c.length < 5 || c[0] != 0 || c[1] != 0 || c[2] != 0 || c[3] != 1) return false;
        if (codec == CODEC_HEVC) return ((c[4] & 0x7E) >> 1) == 32;
        return (c[4] & 0x1F) == 7;
    }

    private void emit(Slot slot) {
        int size = 0;
        int maxSize = slot.dataShards * PAYLOAD;
        if (out.length < maxSize) out = new byte[maxSize];
        try {
            for (int k = 0; k < slot.dataShards; k++) {
                int len = u16(slot.buf, k * SHARD);
                decryptShard(slot, k);
                System.arraycopy(plain, 0, out, size, len);
                size += len;
            }
        } catch (java.security.GeneralSecurityException e) {
            sink.log("video: decrypt failed for frame " + slot.frame + ": " + e.getMessage());
            waitForKeyframe = true;
            return;
        }
        boolean keyframe = size >= 5 && isKeyframeStart(Arrays.copyOf(out, Math.min(size, 16)), codec);
        if (keyframe) {
            waitForKeyframe = false;
            stats.keyframes++;
        }
        if (waitForKeyframe) {
            stats.dropped++;
            return;
        }
        stats.frames++;
        sink.onFrame(out, size, slot.frame, keyframe);
    }
}
