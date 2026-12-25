package dev.rewind.lab;

import dev.rewind.region.Region;
import dev.rewind.world.*;
import java.util.*;

public final class Try {
    public static void main(String[] a) {
        int size = Integer.parseInt(a[0]), T = Integer.parseInt(a[1]), rs = Integer.parseInt(a[2]), ahead = Integer.parseInt(a[3]);
        for (long seed = 1; seed <= Integer.parseInt(a[4]); seed++) {
            Rules rules = new Rules(new Terrain(seed, size));
            Mesh m = new Mesh(rules, rs);
            long t0 = System.nanoTime();
            m.run(T, ahead);
            double live = (System.nanoTime() - t0) / 1e9;
            Reference r = new Reference(rules).run(T);
            System.out.printf("시드 %d 앞으로 %.2f초 실행 %d (기준 %d) 같음 %b%n", seed, live, m.work(), r.executed, m.digest(T) == r.digest());
            List<Ev> cmds = new ArrayList<>();
            Random rnd = new Random(seed);
            for (int k = 1; k <= 12; k++) {
                int t = rnd.nextInt(T - 1) + 1, op = rnd.nextInt(5), pos;
                do pos = rnd.nextInt(size * size); while (!rules.map.grass(pos));
                if (op == 4) pos = rules.map.sites[rnd.nextInt(rules.map.sites.length)];
                long w = m.work();
                t0 = System.nanoTime();
                boolean undo = k % 4 == 0;
                if (undo) { Ev e = cmds.remove(rnd.nextInt(cmds.size())); m.cancel(e); t = e.t; }
                else { Ev e = Rules.commandEvent(t, k, 0, pos, op); cmds.add(e); m.command(Rules.commandEvent(t, k, 0, pos, op)); }
                m.run(T, ahead);
                double inc = (System.nanoTime() - t0) / 1e6;
                Reference f = new Reference(rules); f.add(cmds); f.run(T);
                Reference p = new Reference(rules); p.run(t - 1);
                System.out.printf("  %s 틱 %d(%.1f일 전) 일 %d 기준뒷부분 %d (%.2f%%) %.1fms 같음 %b%n", undo ? "취소" : "수정" + op, t, (T - t) / 240.0, m.work() - w, f.executed - p.executed,
                    100.0 * (m.work() - w) / (f.executed - p.executed), inc, m.digest(T) == f.digest());
            }
        }
    }
}
