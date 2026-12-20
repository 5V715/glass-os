package dev.silas.arboosteroid.boost;

/**
 * Reed–Solomon erasure code over GF(2^8) (polynomial 0x11D, generator 2), systematic:
 * the encoding matrix is the identity on top of a Cauchy block whose entries are
 * C[j][i] = 1 / ((parityShards + i) XOR j). This is the construction of the "rs.c" used by
 * moonlight-common-c (a reedsolomon-c variant), which the Boosteroid stream's FEC uses
 * (see docs/boosteroid-native-protocol.md).
 *
 * Written from the published algorithm; plain Java so it can be unit-tested anywhere.
 */
public final class ReedSolomon {
    private static final int[] EXP = new int[510];
    private static final int[] LOG = new int[256];

    static {
        int x = 1;
        for (int i = 0; i < 255; i++) {
            EXP[i] = x;
            LOG[x] = i;
            x <<= 1;
            if ((x & 0x100) != 0) x ^= 0x11D;
        }
        for (int i = 255; i < 510; i++) EXP[i] = EXP[i - 255];
    }

    static int mul(int a, int b) {
        if (a == 0 || b == 0) return 0;
        return EXP[LOG[a] + LOG[b]];
    }

    static int inv(int a) {
        if (a == 0) throw new ArithmeticException("inverse of 0");
        return EXP[255 - LOG[a]];
    }

    /** a^n with 0^0 = 1. */
    static int exp(int a, int n) {
        if (n == 0) return 1;
        if (a == 0) return 0;
        return EXP[(LOG[a] * n) % 255];
    }

    public final int dataShards;
    public final int parityShards;
    public final int totalShards;
    /** Encoding matrix, totalShards × dataShards; rows 0..data-1 are the identity. */
    private final int[][] matrix;

    public ReedSolomon(int dataShards, int parityShards) {
        // (parity + i) ^ j must stay within the field (< 256) for the Cauchy entries.
        if (dataShards <= 0 || parityShards <= 0 || dataShards + parityShards > 256) {
            throw new IllegalArgumentException("bad shard counts " + dataShards + "/" + parityShards);
        }
        this.dataShards = dataShards;
        this.parityShards = parityShards;
        this.totalShards = dataShards + parityShards;
        matrix = new int[totalShards][dataShards];
        for (int r = 0; r < dataShards; r++) matrix[r][r] = 1;
        for (int j = 0; j < parityShards; j++) {
            for (int i = 0; i < dataShards; i++) {
                int x = (parityShards + i) ^ j;
                matrix[dataShards + j][i] = x == 0 ? 0 : inv(x);
            }
        }
    }

    /** Gauss–Jordan inversion over GF(2^8). */
    static int[][] invert(int[][] m) {
        int n = m.length;
        int[][] a = new int[n][2 * n];
        for (int r = 0; r < n; r++) {
            System.arraycopy(m[r], 0, a[r], 0, n);
            a[r][n + r] = 1;
        }
        for (int col = 0; col < n; col++) {
            int pivot = -1;
            for (int r = col; r < n; r++) if (a[r][col] != 0) { pivot = r; break; }
            if (pivot < 0) throw new ArithmeticException("singular matrix");
            if (pivot != col) { int[] t = a[pivot]; a[pivot] = a[col]; a[col] = t; }
            int scale = inv(a[col][col]);
            for (int c = 0; c < 2 * n; c++) a[col][c] = mul(a[col][c], scale);
            for (int r = 0; r < n; r++) {
                if (r == col || a[r][col] == 0) continue;
                int f = a[r][col];
                for (int c = 0; c < 2 * n; c++) a[r][c] ^= mul(f, a[col][c]);
            }
        }
        int[][] out = new int[n][n];
        for (int r = 0; r < n; r++) System.arraycopy(a[r], n, out[r], 0, n);
        return out;
    }

    /**
     * Computes the parity shards. [buf] holds totalShards blocks of [blockSize] bytes
     * starting at [offset]; data blocks are read, parity blocks overwritten.
     */
    public void encode(byte[] buf, int offset, int blockSize) {
        for (int p = 0; p < parityShards; p++) {
            int out = offset + (dataShards + p) * blockSize;
            java.util.Arrays.fill(buf, out, out + blockSize, (byte) 0);
            int[] row = matrix[dataShards + p];
            for (int d = 0; d < dataShards; d++) {
                int coef = row[d];
                if (coef == 0) continue;
                int in = offset + d * blockSize;
                for (int i = 0; i < blockSize; i++) {
                    buf[out + i] ^= (byte) mul(coef, buf[in + i] & 0xFF);
                }
            }
        }
    }

    /**
     * Rebuilds missing data shards in place. marks[i] != 0 means block i is missing.
     * Uses the first available parity blocks, like the reference implementation.
     *
     * @return true if every missing data shard was rebuilt
     */
    public boolean reconstruct(byte[] buf, int offset, byte[] marks, int blockSize) {
        int missing = 0;
        for (int i = 0; i < dataShards; i++) if (marks[i] != 0) missing++;
        if (missing == 0) return true;
        // Choose dataShards present rows: present data rows plus enough parity rows.
        int[] rows = new int[dataShards];
        int n = 0;
        for (int i = 0; i < dataShards; i++) if (marks[i] == 0) rows[n++] = i;
        for (int p = 0; p < parityShards && n < dataShards; p++) {
            if (marks[dataShards + p] == 0) rows[n++] = dataShards + p;
        }
        if (n < dataShards) return false;
        int[][] sub = new int[dataShards][];
        for (int i = 0; i < dataShards; i++) sub[i] = matrix[rows[i]].clone();
        int[][] decode;
        try {
            decode = invert(sub);
        } catch (ArithmeticException e) {
            return false;
        }
        // data[d] = sum_k decode[d][k] * received[rows[k]], only for missing d.
        byte[] tmp = new byte[blockSize];
        for (int d = 0; d < dataShards; d++) {
            if (marks[d] == 0) continue;
            java.util.Arrays.fill(tmp, (byte) 0);
            for (int k = 0; k < dataShards; k++) {
                int coef = decode[d][k];
                if (coef == 0) continue;
                int in = offset + rows[k] * blockSize;
                for (int i = 0; i < blockSize; i++) tmp[i] ^= (byte) mul(coef, buf[in + i] & 0xFF);
            }
            System.arraycopy(tmp, 0, buf, offset + d * blockSize, blockSize);
        }
        return true;
    }
}
