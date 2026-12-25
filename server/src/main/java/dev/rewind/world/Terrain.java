package dev.rewind.world;

import java.util.ArrayList;
import java.util.List;

/**
 * 시드로 정해지고 바뀌지 않는 것: 지형, 마을이 설 수 있는 자리, 자리까지 가는 길.
 * 바뀌지 않으므로 사건이 아무리 멀리 읽어도 의존 관계로 세지 않는다.
 */
public final class Terrain {
    public static final byte WATER = 0, SAND = 1, GRASS = 2, HILL = 3;
    public static final int[] DX = {1, 1, 0, -1, -1, -1, 0, 1}, DY = {0, 1, 1, 1, 0, -1, -1, -1};
    private static final int GRID = 24, WAY = 60;

    public final int size;
    public final long seed;
    public final byte[] ground;
    /** 자리 번호 -> 칸 */
    public final int[] sites;
    /** 자리 번호 -> 걸어서 갈 수 있는 가까운 자리들 */
    public final int[][] near;
    private final int[] siteAt;
    private final boolean[] reserved;
    private final short[][] way;

    public Terrain(long seed, int size) {
        this.seed = seed;
        this.size = size;
        ground = new byte[size * size];
        for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) {
            double e = 0.6 * noise(x, y, 46, 1) + 0.28 * noise(x, y, 19, 2) + 0.12 * noise(x, y, 8, 3);
            ground[y * size + x] = e < 0.36 ? WATER : e < 0.395 ? SAND : e > 0.67 ? HILL : GRASS;
        }
        List<Integer> s = new ArrayList<>();
        for (int gy = 0; gy < size / GRID; gy++) for (int gx = 0; gx < size / GRID; gx++) for (int k = 0; k < 8; k++) {
            long h = Hash.of(seed ^ 0x51731, gy * 4096L + gx, k);
            int x = gx * GRID + 4 + Hash.mod(h, GRID - 8), y = gy * GRID + 4 + Hash.mod(h >> 20, GRID - 8);
            if (openField(x, y, 5)) { s.add(y * size + x); break; }
        }
        sites = s.stream().mapToInt(i -> i).toArray();
        siteAt = new int[size * size];
        reserved = new boolean[size * size];
        java.util.Arrays.fill(siteAt, -1);
        way = new short[sites.length][];
        for (int i = 0; i < sites.length; i++) {
            siteAt[sites[i]] = i;
            int cx = sites[i] % size, cy = sites[i] / size;
            for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) reserved[(cy + dy) * size + cx + dx] = true;
        }
        near = new int[sites.length][];
        for (int i = 0; i < sites.length; i++) {
            List<Integer> n = new ArrayList<>();
            for (int j = 0; j < sites.length; j++) if (i != j && dist(sites[i], sites[j]) <= 38) {
                int d = steps(i, sites[j]);
                if (d >= 0 && d <= 70) n.add(j);
            }
            near[i] = n.stream().mapToInt(z -> z).toArray();
        }
    }

    private boolean openField(int x, int y, int r) {
        int ok = 0;
        for (int dy = -r; dy <= r; dy++) for (int dx = -r; dx <= r; dx++) {
            int X = x + dx, Y = y + dy;
            if (X >= 0 && Y >= 0 && X < size && Y < size && ground[Y * size + X] == GRASS) ok++;
            else if (Math.abs(dx) <= 2 && Math.abs(dy) <= 2) return false;
        }
        return ok >= (2 * r + 1) * (2 * r + 1) * 0.8;
    }

    // 정수 격자의 값을 부드럽게 잇는다. 사칙연산만 써서 어느 컴퓨터에서나 같은 지형이 나온다.
    private double noise(int x, int y, int scale, int layer) {
        int gx = x / scale, gy = y / scale;
        double fx = (x % scale) / (double) scale, fy = (y % scale) / (double) scale;
        fx = fx * fx * (3 - 2 * fx);
        fy = fy * fy * (3 - 2 * fy);
        double a = corner(gx, gy, layer), b = corner(gx + 1, gy, layer), c = corner(gx, gy + 1, layer), d = corner(gx + 1, gy + 1, layer);
        return (a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy;
    }

    private double corner(int gx, int gy, int layer) {
        return (Hash.of(seed, gx * 65536L + gy, layer) >>> 40) / (double) (1 << 24);
    }

    public boolean walkable(int x, int y) {
        return x >= 0 && y >= 0 && x < size && y < size && (ground[y * size + x] == GRASS || ground[y * size + x] == SAND);
    }

    public boolean grass(int pos) { return ground[pos] == GRASS; }
    /** 회관 바로 옆은 비워 둔다. */
    public boolean reserved(int pos) { return reserved[pos]; }
    public int siteAt(int pos) { return siteAt[pos]; }

    public int dist(int a, int b) {
        return Math.max(Math.abs(a % size - b % size), Math.abs(a / size - b / size));
    }

    /** 이 칸에서 자리까지 몇 걸음인지. 길이 없으면 -1 */
    public int steps(int site, int pos) {
        int dx = pos % size - sites[site] % size + WAY, dy = pos / size - sites[site] / size + WAY, w = 2 * WAY + 1;
        return dx < 0 || dy < 0 || dx >= w || dy >= w ? -1 : field(site)[dy * w + dx];
    }

    private short[] field(int site) {
        short[] f = way[site];
        if (f != null) return f;
        int w = 2 * WAY + 1, ox = sites[site] % size - WAY, oy = sites[site] / size - WAY;
        f = new short[w * w];
        java.util.Arrays.fill(f, (short) -1);
        int[] q = new int[w * w];
        int head = 0, tail = 0;
        q[tail++] = WAY * w + WAY;
        f[WAY * w + WAY] = 0;
        while (head < tail) {
            int c = q[head++], x = c % w, y = c / w;
            for (int d = 0; d < 8; d++) {
                int nx = x + DX[d], ny = y + DY[d];
                if (nx < 0 || ny < 0 || nx >= w || ny >= w || f[ny * w + nx] >= 0) continue;
                if (!step(ox + x, oy + y, d)) continue;
                f[ny * w + nx] = (short) (f[c] + 1);
                q[tail++] = ny * w + nx;
            }
        }
        way[site] = f; // 여러 스레드가 동시에 만들어도 같은 값이라 그냥 덮어쓴다
        return f;
    }

    /** 한 걸음. 물 모서리를 가로지르지 않는다. */
    public boolean step(int x, int y, int d) {
        return walkable(x + DX[d], y + DY[d]) && (d % 2 == 0 || walkable(x + DX[d], y) && walkable(x, y + DY[d]));
    }

    /** 자리 쪽으로 한 방향을 유지하며 많아야 max걸음 간 칸. 길이 없으면 제자리 */
    public int toward(int site, int pos, int max, long h) {
        int s = steps(site, pos);
        if (s <= 0) return pos;
        int x = pos % size, y = pos / size, dir = -1;
        for (int k = 0; k < 8 && dir < 0; k++) {
            int d = (int) ((h & 7) + k) & 7;
            if (step(x, y, d) && steps(site, (y + DY[d]) * size + x + DX[d]) == s - 1) dir = d;
        }
        if (dir < 0) return pos;
        for (int i = 0; i < max && step(x, y, dir) && steps(site, (y + DY[dir]) * size + x + DX[dir]) == s - 1 - i; i++) {
            x += DX[dir];
            y += DY[dir];
        }
        return y * size + x;
    }

    /** 한 방향으로 많아야 max걸음. 막히면 그 앞에서 멈춘다. */
    public int straight(int pos, int dir, int max) {
        int x = pos % size, y = pos / size;
        for (int i = 0; i < max && step(x, y, dir); i++) {
            x += DX[dir];
            y += DY[dir];
        }
        return y * size + x;
    }
}
