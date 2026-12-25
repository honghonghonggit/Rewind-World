package dev.rewind.world;

import java.util.ArrayList;
import java.util.List;

import static dev.rewind.world.Tile.*;

/**
 * 세계의 규칙 전부. 사건 하나와 둘레 칸을 넣으면 결과가 나오는 순수한 함수다.
 * 지켜야 할 약속: 자기 칸에서 SIGHT칸 안만 읽는다. 자기 칸만 쓴다. 내보내는 사건은 1틱 이상 뒤이고 JUMP칸 안이다.
 * 이 약속을 어기면 영향받은 사건을 위치만으로 찾을 수 없어 재계산 결과가 틀린다.
 */
public final class Rules {
    public static final int SIGHT = 2, JUMP = 14, MAX_WALK = 100;
    public static final int DAY = 240;

    // 주민의 할 일
    static final int FOOD = 0, WOOD = 1, HOME = 2, BUILD_HOUSE = 3, BUILD_FIELD = 4, PIONEER = 5, NEWBORN = 6, REST = 7;
    // 들고 있는 것
    static final int NOTHING = 0, LOG = 1, CROP = 2, FAILED_HOUSE = 3, FAILED_FIELD = 4, LAST_CROP = 5;
    // 방문자가 하는 일
    public static final int PLANT = 0, STRIKE = 1, PUT_ROCK = 2, CLEAR = 3, GIFT = 4;

    static final int TREE_GROW = 2 * DAY, TREE_LIFE = 45 * DAY, FIELD_GROW = DAY, PACE = 2;
    static final int HOUSE_COST = 6, MAX_HOUSES = 12, MAX_WOOD = 30, MAX_FOOD = 90, STARVE = 4;
    /** 주민은 하루에 세 번, 정해진 때에만 회관을 나선다. 늦거나 일찍 돌아온 차이가 다음 외출 때 사라진다. */
    static final int OUTING = DAY / 3, MAX_TRIES = 8;
    static final int HOUSE_LIFE = 18 * DAY, HARVESTS = 9;

    /** 사건이 보는 세계. 읽은 거리를 기억해 두는 것은 구현하는 쪽의 일이다. */
    public interface View {
        /** 자기 칸에서 (dx, dy) 떨어진 칸의 값. 세계 밖이면 바위로 본다. */
        long at(int dx, int dy);
    }

    /** 실행 결과를 모으는 그릇. 다시 써서 쓰레기를 줄인다. */
    public static final class Out {
        public boolean wrote;
        public long val;
        public final List<Ev> evs = new ArrayList<>();
        private Ev e;

        void reset(Ev e) { this.e = e; wrote = false; val = 0; evs.clear(); }
        void write(long v) { wrote = true; val = v; }
        void send(int t, long id, int pos, byte type, long st, int st2) {
            evs.add(new Ev(t, id, pos, type, st, st2, e.t, e.pos));
        }
    }

    public final Terrain map;
    private final long seed;
    private final int size;

    public Rules(Terrain map) {
        this.map = map;
        this.seed = map.seed;
        this.size = map.size;
    }

    static final long ACTOR = 1L << 62;
    /** 새 행위자의 번호. 부모와 태어난 틱으로 정해지므로 다시 계산해도 같은 주민이 같은 번호를 받는다. */
    private long child(Ev e, int salt) { return Hash.of(seed ^ luck(e), e.t, salt) >>> 2 | ACTOR; }
    private long rnd(Ev e, int salt) { return Hash.of(seed + salt, luck(e), e.t); }
    /**
     * 우연을 정하는 숫자. 수정의 번호는 기록에 들어간 순서라 미리 알 수 없다. 우연까지 번호로 정하면 "이렇게 고치면 이렇게 된다"고
     * 미리 돌려 본 결과가 실제와 달라지므로, 수정은 우연을 정하는 숫자를 따로 들고 다닌다.
     */
    private static long luck(Ev e) { return e.type == Ev.COMMAND ? Hash.of(e.st >>> 3, e.id & 255, 5) : e.id; }

    public void run(Ev e, View v, Out o) {
        o.reset(e);
        switch (e.type) {
            case Ev.RESIDENT -> resident(e, v, o);
            case Ev.TREE -> tree(e, v, o);
            case Ev.SEED -> seed(e, v, o);
            case Ev.HOUSE -> house(e, v, o);
            case Ev.FIRE -> fire(e, v, o);
            case Ev.EMBER, Ev.BOLT -> ignite(e, v, o);
            case Ev.STORM -> storm(e, o);
            case Ev.NEWS -> {
                long c = v.at(0, 0);
                if (kind(c) == CENTER && houses(c) > 0) o.write(center(centerBorn(c), wood(c), food(c), houses(c) - 1, fields(c), pop(c)));
            }
            case Ev.COMMAND -> command(e, v, o);
            default -> throw new IllegalStateException();
        }
    }

    // ---------- 나무, 불, 비구름 ----------
    static boolean free(long v, int t) { return kind(v) == EMPTY || kind(v) == ASH && t - born(v) > DAY; }
    static boolean ripeTree(long v, int t) { return kind(v) == TREE && t - born(v) >= TREE_GROW; }
    static boolean ripeField(long v, int t) { return kind(v) == FIELD && t - born(v) >= FIELD_GROW; }

    private void sprout(Ev e, Out o) {
        o.write(of(TREE, e.t, 0));
        o.send(e.t + TREE_GROW + Hash.mod(rnd(e, 1), DAY), child(e, 1), e.pos, Ev.TREE, 0, e.t);
    }

    private void tree(Ev e, View v, Out o) {
        long c = v.at(0, 0);
        if (kind(c) != TREE || born(c) != e.st2) return;
        if (e.t - e.st2 > TREE_LIFE) { o.write(EMPTY); return; }
        long h = rnd(e, 2);
        int x = e.pos % size + Hash.mod(h, 9) - 4, y = e.pos / size + Hash.mod(h >> 8, 9) - 4;
        if (x >= 0 && y >= 0 && x < size && y < size && map.grass(y * size + x))
            o.send(e.t + 4 + Hash.mod(h >> 16, 12), child(e, 2), y * size + x, Ev.SEED, 0, 0);
        o.send(e.t + DAY + Hash.mod(h >> 24, 2 * DAY), e.id, e.pos, Ev.TREE, 0, e.st2);
    }

    private void seed(Ev e, View v, Out o) {
        if (map.reserved(e.pos) || !free(v.at(0, 0), e.t)) return;
        int crowd = 0;
        for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) if (kind(v.at(dx, dy)) != EMPTY) crowd++;
        if (crowd <= 3) sprout(e, o);
    }

    private void ignite(Ev e, View v, Out o) {
        long c = v.at(0, 0);
        if (kind(c) != TREE && kind(c) != HOUSE) return;
        o.write(of(FIRE, e.t, 0));
        long owner = kind(c) == HOUSE ? site(c) + 1 : 0;
        o.send(e.t + 8 + Hash.mod(rnd(e, 3), 10), child(e, 3), e.pos, Ev.FIRE, owner, e.t);
    }

    private void fire(Ev e, View v, Out o) {
        // 집이 탔다는 소식은 불이 중간에 치워졌어도 회관에 가야 집 수가 맞는다
        if (e.st > 0) news(e, (int) e.st - 1, o);
        long c = v.at(0, 0);
        if (kind(c) != FIRE || born(c) != e.st2) return;
        o.write(of(ASH, e.t, 0));
        long h = rnd(e, 4);
        for (int d = 0; d < 8; d++) {
            if ((h >>> (d * 7) & 127) >= 54) continue;
            int x = e.pos % size + Terrain.DX[d], y = e.pos / size + Terrain.DY[d];
            if (x >= 0 && y >= 0 && x < size && y < size) o.send(e.t + 1 + (int) (h >>> (56 + d % 4) & 3), child(e, 10 + d), y * size + x, Ev.EMBER, 0, 0);
        }
    }

    private void news(Ev e, int site, Out o) {
        o.send(e.t + 20, child(e, 5), map.sites[site], Ev.NEWS, 0, 0);
    }

    private void storm(Ev e, Out o) {
        long h = rnd(e, 6);
        int dir = (int) e.st;
        if (Hash.mod(h, 12) == 0) dir = (int) (h >> 10 & 7);
        int x = e.pos % size + Terrain.DX[dir] * 4, y = e.pos / size + Terrain.DY[dir] * 4;
        if (x < 0 || y < 0 || x >= size || y >= size) { dir = dir + 4 & 7; x = e.pos % size; y = e.pos / size; }
        o.send(e.t + 16, e.id, y * size + x, Ev.STORM, dir, 0);
        if (Hash.mod(h >> 20, 12) == 0) {
            int bx = e.pos % size + Hash.mod(h >> 30, 7) - 3, by = e.pos / size + Hash.mod(h >> 36, 7) - 3;
            if (bx >= 0 && by >= 0 && bx < size && by < size) o.send(e.t + 2, child(e, 6), by * size + bx, Ev.BOLT, 0, 0);
        }
    }

    // ---------- 집 ----------
    private void house(Ev e, View v, Out o) {
        long c = v.at(0, 0);
        if (kind(c) != HOUSE || born(c) != e.st2) return;
        int site = site(c), n = (int) e.st;
        if (e.t - e.st2 > HOUSE_LIFE + Hash.mod(Hash.mix(e.id), HOUSE_LIFE)) { // 낡아서 무너진다. 그래서 나무가 계속 필요하다
            o.write(EMPTY);
            news(e, site, o);
            return;
        }
        int to = map.toward(site, e.pos, 5, rnd(e, 7));
        o.send(e.t + Math.max(1, map.dist(e.pos, to) * PACE), child(e, 7), to, Ev.RESIDENT, person(site, NEWBORN, NOTHING, 0, 0, 0, 0), e.t);
        o.send(e.t + (n < 2 ? DAY : 5 * DAY), e.id, e.pos, Ev.HOUSE, n + 1, e.st2);
    }

    // ---------- 주민 ----------
    // 마을 12 | 할 일 3 | 든 것 3 | 방향 3 | 시도 4 | 갈 마을 12 | 거른 끼니 3
    static long person(int site, int job, int carry, int dir, int tries, int target, int hunger) {
        return site | (long) job << 12 | (long) carry << 15 | (long) dir << 18 | (long) tries << 21 | (long) target << 25 | (long) hunger << 37;
    }
    public static int siteOf(long s) { return (int) (s & 4095); }
    public static int jobOf(long s) { return (int) (s >>> 12 & 7); }
    public static int carryOf(long s) { return (int) (s >>> 15 & 7); }
    static int dirOf(long s) { return (int) (s >>> 18 & 7); }
    static int triesOf(long s) { return (int) (s >>> 21 & 15); }
    static int targetOf(long s) { return (int) (s >>> 25 & 4095); }
    static int hungerOf(long s) { return (int) (s >>> 37 & 7); }

    private void resident(Ev e, View v, Out o) {
        long s = e.st, h = rnd(e, 20);
        int site = siteOf(s), job = jobOf(s), hunger = hungerOf(s), tries = triesOf(s), dir = dirOf(s);
        if (job == PIONEER) {
            int target = targetOf(s);
            if (e.pos != map.sites[target]) { walkTo(e, o, target, s, h, 0); return; }
            site = target;
            job = NEWBORN;
        }
        if (e.pos == map.sites[site]) {
            long c = v.at(0, 0);
            if (kind(c) != CENTER) c = center(e.t, 14, 40, 0, 0, 0);
            if (job == REST) leave(e, o, site, c, hunger, h); else enter(e, o, site, c, v.at(0, 0), job, carryOf(s), hunger);
            return;
        }
        switch (job) {
            case HOME, NEWBORN -> walkTo(e, o, site, s, h, 0);
            case FOOD, WOOD -> gather(e, v, o, site, job, dir, tries, hunger, h);
            case BUILD_HOUSE, BUILD_FIELD -> build(e, v, o, site, job, tries, hunger, h);
            default -> throw new IllegalStateException("job " + job);
        }
    }

    private void walkTo(Ev e, Out o, int site, long s, long h, int delay) {
        int to = map.toward(site, e.pos, 6, h);
        // 길이 끊긴 칸에 설 수는 없지만, 혹시 그렇다면 잠시 뒤 다시 시도한다
        o.send(e.t + delay + (to == e.pos ? OUTING : map.dist(e.pos, to) * PACE), e.id, to, Ev.RESIDENT, s, e.st2);
    }

    private void go(Ev e, Out o, int to, long s, int delay) {
        o.send(e.t + delay + Math.max(1, map.dist(e.pos, to) * PACE), e.id, to, Ev.RESIDENT, s, e.st2);
    }

    /** 회관에 들어옴: 가져온 것을 내려놓고 다음 외출 때까지 쉰다. 창고에는 한도가 있어 넘친 것은 버린다. */
    private void enter(Ev e, Out o, int site, long c, long before, int job, int carry, int hunger) {
        int wood = wood(c), food = food(c), houses = houses(c), fields = fields(c), pop = pop(c);
        if (job == NEWBORN) pop = Math.min(127, pop + 1);
        switch (carry) {
            case LOG -> wood++;
            case CROP -> food += 3;
            case LAST_CROP -> { food += 3; fields = Math.max(0, fields - 1); }
            case FAILED_HOUSE -> { wood += HOUSE_COST; houses = Math.max(0, houses - 1); }
            case FAILED_FIELD -> fields = Math.max(0, fields - 1);
            default -> {}
        }
        long after = center(centerBorn(c), Math.min(wood, MAX_WOOD), Math.min(food, MAX_FOOD), houses, fields, pop);
        if (after != before) o.write(after);
        int phase = Hash.mod(Hash.mix(e.id), OUTING), next = e.t + 1 + Math.floorMod(phase - e.t - 1, OUTING);
        o.send(next, e.id, e.pos, Ev.RESIDENT, person(site, REST, NOTHING, 0, 0, 0, hunger), e.st2);
    }

    /** 회관을 나섬: 이틀에 한 번 먹고, 할 일을 정한다. */
    private void leave(Ev e, Out o, int site, long c, int hunger, long h) {
        int wood = wood(c), food = food(c), houses = houses(c), fields = fields(c), pop = pop(c);
        long who = Hash.mix(e.id);
        boolean dies = e.t - e.st2 > 12 * DAY + Hash.mod(who, 14 * DAY);
        if (!dies && (e.t / OUTING + (who >>> 40)) % 6 == 0) {
            if (food > 0) { food--; hunger = 0; } else dies = ++hunger >= STARVE;
        }
        if (dies) {
            o.write(center(centerBorn(c), wood, food, houses, fields, Math.max(0, pop - 1)));
            return;
        }
        int job, dir = (int) (h >> 40 & 7), target = 0;
        int[] near = map.near[site];
        if (fields < 2 + houses) { job = BUILD_FIELD; fields++; }
        else if (houses < MAX_HOUSES && wood >= HOUSE_COST) { job = BUILD_HOUSE; wood -= HOUSE_COST; houses++; }
        else if (near.length > 0 && pop > 4 && Hash.mod(h >> 26, 12) == 0 && (houses >= MAX_HOUSES && wood >= MAX_WOOD || pop > 4 + houses * 5)) {
            job = PIONEER;
            target = near[Hash.mod(h >> 5, near.length)];
            wood = Math.max(0, wood - 15);
            pop--;
        } else job = food < pop + 15 && Hash.mod(h >> 13, 8) != 0 ? FOOD : WOOD;
        long after = center(centerBorn(c), wood, food, houses, fields, pop);
        if (after != c) o.write(after);
        long s = person(site, job, NOTHING, dir, 0, target, hunger);
        if (job == PIONEER) { walkTo(e, o, target, s, h, 3); return; }
        int far = job == BUILD_HOUSE ? 3 + Hash.mod(h >> 20, 5) : job == BUILD_FIELD ? 4 + Hash.mod(h >> 20, 6) : job == FOOD ? 4 + Hash.mod(h >> 20, 4) : 6;
        go(e, o, map.straight(e.pos, dir, far), s, 3);
    }

    private void gather(Ev e, View v, Out o, int site, int job, int dir, int tries, int hunger, long h) {
        long own = v.at(0, 0);
        if (job == WOOD && ripeTree(own, e.t)) {
            // 셋 중 둘은 벤 자리에 다시 심는다. 안 그러면 마을이 숲을 다 쓰고 한꺼번에 망한다
            if (Hash.mod(h >> 25, 3) != 0) sprout(e, o); else o.write(EMPTY);
            walkTo(e, o, site, person(site, HOME, LOG, 0, 0, 0, hunger), h, 8);
            return;
        }
        if (job == FOOD && ripeField(own, e.t)) {
            int used = (site(own) >> 12) + 1;
            o.write(used >= HARVESTS ? EMPTY : of(FIELD, e.t, site(own) & 4095 | used << 12));
            // 지친 밭을 없앤 소식은 그 밭의 마을이 아니라 수확한 주민의 마을로 간다. 경계의 밭은 두 마을이 함께 쓴다
            walkTo(e, o, site, person(site, HOME, used >= HARVESTS ? LAST_CROP : CROP, 0, 0, 0, hunger), h, 5);
            return;
        }
        if (tries >= MAX_TRIES) { walkTo(e, o, site, person(site, HOME, NOTHING, 0, 0, 0, hunger), h, 0); return; }
        int best = find(e, v, h, job == WOOD ? 0 : 1);
        if (best >= 0) { go(e, o, best, person(site, job, NOTHING, dir, tries + 1, 0, hunger), 0); return; }
        int leash = job == WOOD ? 14 : 9, steps = map.steps(site, e.pos);
        if (steps < 0 || steps > leash) { walkTo(e, o, site, person(site, job, NOTHING, dir + 3 & 7, tries + 1, 0, hunger), h, 0); return; }
        if (Hash.mod(h >> 8, 3) == 0) dir = dir + (int) (h >> 16 & 1) * 2 - 1 & 7;
        int to = map.straight(e.pos, dir, 3 + Hash.mod(h >> 20, 3));
        if (to == e.pos) { dir = dir + 3 & 7; to = map.straight(e.pos, dir, 3); }
        go(e, o, to, person(site, job, NOTHING, dir, tries + 1, 0, hunger), 0);
    }

    /** 둘레에서 가장 가까운 것. want 0: 다 자란 나무, 1: 익은 밭, 2: 지을 수 있는 빈 칸 */
    private int find(Ev e, View v, long h, int want) {
        int best = -1, score = Integer.MAX_VALUE;
        for (int dy = -SIGHT; dy <= SIGHT; dy++) for (int dx = -SIGHT; dx <= SIGHT; dx++) {
            int x = e.pos % size + dx, y = e.pos / size + dy;
            if (dx == 0 && dy == 0 || !map.walkable(x, y)) continue;
            long c = v.at(dx, dy);
            boolean ok = want == 0 ? ripeTree(c, e.t) : want == 1 ? ripeField(c, e.t)
                : free(c, e.t) && map.grass(y * size + x) && !map.reserved(y * size + x);
            if (!ok) continue;
            int s = (want == 2 ? 0 : Math.max(Math.abs(dx), Math.abs(dy)) * 64) + Hash.mod(Hash.mix(h + dx * 31 + dy), 64);
            if (s < score) { score = s; best = y * size + x; }
        }
        return best;
    }

    private void build(Ev e, View v, Out o, int site, int job, int tries, int hunger, long h) {
        long own = v.at(0, 0);
        if (tries > 0 && free(own, e.t) && map.grass(e.pos) && !map.reserved(e.pos)) {
            int crowd = 0;
            for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) if ((dx != 0 || dy != 0) && kind(v.at(dx, dy)) == HOUSE) crowd++;
            if (crowd <= (job == BUILD_HOUSE ? 1 : 2)) {
                o.write(of(job == BUILD_HOUSE ? HOUSE : FIELD, e.t, site));
                if (job == BUILD_HOUSE) o.send(e.t + DAY, child(e, 8), e.pos, Ev.HOUSE, 0, e.t);
                walkTo(e, o, site, person(site, HOME, NOTHING, 0, 0, 0, hunger), h, 14);
                return;
            }
        }
        int to = tries < 8 ? find(e, v, h, 2) : -1;
        if (to < 0) {
            if (tries < 8) to = map.straight(e.pos, (int) (h >> 30 & 7), 3);
            if (to < 0 || to == e.pos) {
                walkTo(e, o, site, person(site, HOME, job == BUILD_HOUSE ? FAILED_HOUSE : FAILED_FIELD, 0, 0, 0, hunger), h, 0);
                return;
            }
        }
        go(e, o, to, person(site, job, NOTHING, 0, tries + 1, 0, hunger), 0);
    }

    // ---------- 방문자 ----------
    /** 방문자의 손길 하나. 번호가 다른 행위자보다 작아서 같은 틱에서는 늘 먼저 일어난다. */
    public static Ev commandEvent(int t, long index, int part, int pos, int op, long luck) {
        return new Ev(t, index << 8 | part, pos, Ev.COMMAND, op | luck << 3, 0, t, pos);
    }

    private void command(Ev e, View v, Out o) {
        long c = v.at(0, 0);
        int k = kind(c);
        int op = (int) e.st & 7;
        switch (op) {
            case PLANT -> { if ((k == EMPTY || k == ASH) && map.grass(e.pos) && !map.reserved(e.pos)) sprout(e, o); }
            case STRIKE -> ignite(e, v, o);
            case PUT_ROCK, CLEAR -> {
                if (k == CENTER || op == CLEAR && k == EMPTY || !map.walkable(e.pos % size, e.pos / size) || map.siteAt(e.pos) >= 0) return;
                o.write(op == PUT_ROCK ? of(ROCK, e.t, 0) : EMPTY);
                if (k == HOUSE) news(e, site(c), o);
            }
            case GIFT -> { if (k == CENTER) o.write(center(centerBorn(c), MAX_WOOD, MAX_FOOD, houses(c), fields(c), pop(c))); }
            default -> {}
        }
    }

    // ---------- 처음 상태 ----------
    public interface Start { void tile(int pos, long v); void event(Ev e); }

    /** 틱 0의 세계 */
    public void genesis(Start g) {
        for (int p = 0; p < size * size; p++) {
            if (!map.grass(p) || map.reserved(p)) continue;
            int x = p % size, y = p / size;
            long wood = Hash.of(seed ^ 77, x / 12 * 4096L + y / 12, 1), h = Hash.of(seed ^ 78, p, 1);
            if (Hash.mod(h, 100) < (Hash.mod(wood, 5) < 2 ? 34 : 6)) {
                g.tile(p, of(TREE, 0, 0));
                g.event(new Ev(TREE_GROW + Hash.mod(h >> 10, 4 * DAY), h >>> 2 | ACTOR, p, Ev.TREE, 0, 0, 0, p));
            }
        }
        for (int i = 0; i < map.sites.length; i++) {
            if (Hash.mod(Hash.of(seed ^ 79, i, 1), 3) != 0) continue;
            g.tile(map.sites[i], center(0, 14, 40, 0, 0, 5));
            for (int k = 0; k < 5; k++) {
                long h = Hash.of(seed ^ 80, i, k);
                g.event(new Ev(1 + Hash.mod(h, 20), h >>> 2 | ACTOR, map.sites[i], Ev.RESIDENT, person(i, HOME, NOTHING, 0, 0, 0, 0), 0, 0, map.sites[i]));
            }
        }
        int storms = Math.max(1, size * size / (128 * 128));
        for (int k = 0; k < storms; k++) {
            long h = Hash.of(seed ^ 81, k, 1);
            int p = Hash.mod(h, size * size);
            g.event(new Ev(1 + k % 16, h >>> 2 | ACTOR, p, Ev.STORM, h >> 50 & 7, 0, 0, p));
        }
    }
}
