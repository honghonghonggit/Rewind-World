package dev.rewind.lab;

import dev.rewind.region.Region;
import dev.rewind.world.*;

import java.nio.file.*;
import java.util.*;

/**
 * 비교 실험 1: 과거를 하나 고쳤을 때 지금을 다시 만드는 데 드는 일과 시간.
 * 네 방식 모두 같은 세계, 같은 수정, 스레드 하나다. 결과가 기준 프로그램과 다르면 멈춘다.
 *   scratch  처음부터 모두 다시 실행 (이력을 남기는 같은 엔진)
 *   snapshot 고친 날의 저장본부터 모두 다시 실행 (이력을 남기는 같은 엔진)
 *   plain    고친 날의 저장본부터 모두 다시 실행 (이력을 남기지 않는 가장 단순한 프로그램)
 *   ours     영향받은 사건만 다시 실행
 */
public final class Redo {
    private static final int REGION = 64, AHEAD = 48;
    private static final double[] AGES = {0.5, 1, 2, 5, 10, 19};

    public static void main(String[] a) throws Exception {
        int size = Integer.parseInt(a[0]), days = 25, T = days * Rules.DAY, per = Integer.parseInt(a[2]);
        Path out = Path.of(a[3]);
        List<String> rows = new ArrayList<>(List.of("world,seed,age_days,op,method,events,ms"));
        for (long seed = 1; seed <= Long.parseLong(a[1]); seed++) {
            Rules rules = new Rules(new Terrain(seed, size));
            Mesh m = new Mesh(rules, REGION);
            m.run(T, AHEAD);
            List<Region.Image[]> images = new ArrayList<>();
            List<Reference> plain = new ArrayList<>();
            Reference r = new Reference(rules);
            for (int d = 0; d < days; d++) { images.add(m.images(d * Rules.DAY)); plain.add(r.run(d * Rules.DAY).copy()); }
            Random rnd = new Random(seed);
            edits(rules, m, images, plain, rnd, 2, T, null, seed); // 기계어로 바뀔 시간을 준다
            for (int k = 0; k < 3; k++) {
                System.gc();
                long t0 = System.nanoTime();
                Mesh s = new Mesh(rules, REGION);
                s.run(T, AHEAD);
                rows.add(String.format("%d,%d,,,scratch,%d,%.2f", size, seed, s.work(), (System.nanoTime() - t0) / 1e6));
            }
            edits(rules, m, images, plain, rnd, per, T, rows, seed);
        }
        Files.createDirectories(out.toAbsolutePath().getParent());
        Files.write(out, rows);
    }

    private static void edits(Rules rules, Mesh m, List<Region.Image[]> images, List<Reference> plain, Random rnd, int per, int T, List<String> rows, long seed) {
        int size = rules.map.size, index = 1;
        long clean = m.digest(T);
        for (double age : AGES) for (int k = 0; k < per; k++) {
            int t = T - (int) (age * Rules.DAY) + rnd.nextInt(20) - 10, op = k % 2 == 0 ? Rules.PLANT : Rules.STRIKE, pos, kind;
            // 실제로 효과가 있는 자리만 고른다: 빈 풀밭에 심거나, 나무나 집에 번개
            do {
                pos = rnd.nextInt(size * size);
                kind = Tile.kind(m.regions[Region.regionOf(pos, size, REGION)].tileAfter(pos, t - 1));
            } while (op == Rules.PLANT ? kind != Tile.EMPTY || !rules.map.grass(pos) || rules.map.reserved(pos) : kind != Tile.TREE && kind != Tile.HOUSE);
            int day = (t - 1) / Rules.DAY, id = index++;
            java.util.function.Supplier<Ev> cmd = commandOf(t, id, pos, op);

            Reference p = plain.get(day).copy();
            long had = p.executed, t0 = System.nanoTime();
            p.add(List.of(cmd.get()));
            p.run(T);
            row(rows, size, seed, age, op, "plain", p.executed - had, t0);

            t0 = System.nanoTime();
            Mesh s = new Mesh(rules, REGION, images.get(day));
            s.command(cmd.get());
            s.run(T, AHEAD);
            row(rows, size, seed, age, op, "snapshot", s.work(), t0);
            s = null;

            long before = m.work();
            t0 = System.nanoTime();
            m.command(cmd.get());
            m.run(T, AHEAD);
            row(rows, size, seed, age, op, "ours", m.work() - before, t0);
            if (m.digest(T) != p.digest()) throw new IllegalStateException("정답과 다름: 시드 " + seed + " 수정 " + id);
            m.cancel(cmd.get());
            m.run(T, AHEAD);
            if (m.digest(T) != clean) throw new IllegalStateException("되돌린 뒤가 처음과 다름: 시드 " + seed + " 수정 " + id);
        }
    }
    private static java.util.function.Supplier<Ev> commandOf(int t, int id, int pos, int op) { return () -> Rules.commandEvent(t, id, 0, pos, op, id); }

    private static void row(List<String> rows, int size, long seed, double age, int op, String method, long events, long t0) {
        double ms = (System.nanoTime() - t0) / 1e6;
        if (rows != null) rows.add(String.format("%d,%d,%s,%s,%s,%d,%.3f", size, seed, age, op == Rules.PLANT ? "plant" : "strike", method, events, ms));
    }
}
