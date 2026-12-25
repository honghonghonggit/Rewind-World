package dev.rewind.lab;

import dev.rewind.world.*;

/** 규칙을 손볼 때 세계가 어떻게 흘러가는지 숫자로 보는 도구 */
public final class Watch {
    public static void main(String[] a) {
        int size = Integer.parseInt(a[0]), days = Integer.parseInt(a[1]);
        for (long seed = 1; seed <= 3; seed++) {
            Terrain m = new Terrain(seed, size);
            int[] g = new int[4];
            for (byte b : m.ground) g[b]++;
            System.out.println("시드 " + seed + " 자리 " + m.sites.length + " 물/모래/풀/언덕 " + java.util.Arrays.toString(g));
            Reference r = new Reference(new Rules(m));
            long t0 = System.nanoTime();
            for (int d = 0; d <= days; d += Math.max(1, days / 10)) System.out.println("  " + r.run(d * Rules.DAY).summary());
            System.out.printf("  %.2f초%n", (System.nanoTime() - t0) / 1e9);
        }
    }
}
