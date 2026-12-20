package dev.silas.arboosteroid.boost;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertTrue;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import org.junit.Test;

/** Vectors generated with moonlight-common-c's rs.c (the variant the Boosteroid stream uses). */
public class ReedSolomonTest {
    private static byte[] hex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    @Test
    public void matchesReferenceAndReconstructs() throws Exception {
        BufferedReader r = new BufferedReader(new InputStreamReader(
            getClass().getClassLoader().getResourceAsStream("rs_vectors.txt")));
        String line;
        int cases = 0;
        while ((line = r.readLine()) != null) {
            String[] p = line.trim().split(" ");
            if (p.length < 4) continue;
            int ds = Integer.parseInt(p[0]), ps = Integer.parseInt(p[1]), bs = Integer.parseInt(p[2]);
            byte[] expected = hex(p[3]);
            byte[] buf = Arrays.copyOf(expected, expected.length);
            Arrays.fill(buf, ds * bs, buf.length, (byte) 0);
            ReedSolomon rs = new ReedSolomon(ds, ps);
            rs.encode(buf, 0, bs);
            assertArrayEquals("parity " + ds + "/" + ps, expected, buf);

            Random rnd = new Random(ds * 31 + ps);
            byte[] marks = new byte[ds + ps];
            byte[] damaged = Arrays.copyOf(expected, expected.length);
            Set<Integer> lost = new HashSet<>();
            while (lost.size() < Math.min(ps, ds)) lost.add(rnd.nextInt(ds));
            for (int i : lost) { marks[i] = 1; Arrays.fill(damaged, i * bs, (i + 1) * bs, (byte) 0); }
            assertTrue(rs.reconstruct(damaged, 0, marks, bs));
            assertArrayEquals("reconstruct " + ds + "/" + ps,
                Arrays.copyOf(expected, ds * bs), Arrays.copyOf(damaged, ds * bs));
            cases++;
        }
        assertTrue(cases >= 4);
    }
}
