package dev.rewind.world;

/**
 * 칸 위에 있는 것을 long 하나에 담는다. 0이면 아무것도 없다.
 * 보통: 종류 4비트 | 생긴 틱 28비트 | 마을 번호 16비트
 * 회관: 종류 4비트 | 세운 틱/16 24비트 | 나무 9 | 먹을 것 10 | 집 5 | 밭 5 | 주민 7
 */
public final class Tile {
    private Tile() {}

    public static final int EMPTY = 0, TREE = 1, HOUSE = 2, FIELD = 3, CENTER = 4, FIRE = 5, ASH = 6, ROCK = 7;

    public static int kind(long v) { return (int) (v & 15); }
    public static int born(long v) { return (int) (v >>> 4 & 0xfffffff); }
    public static int site(long v) { return (int) (v >>> 32 & 0xffff); }

    public static long of(int kind, int born, int site) {
        return kind | (long) born << 4 | (long) site << 32;
    }

    public static long center(int born, int wood, int food, int houses, int fields, int pop) {
        return CENTER | (long) (born >> 4) << 4 | (long) Math.min(wood, 511) << 28 | (long) Math.min(food, 1023) << 37
            | (long) houses << 47 | (long) fields << 52 | (long) pop << 57;
    }

    public static int centerBorn(long v) { return (int) (v >>> 4 & 0xffffff) << 4; }
    public static int wood(long v) { return (int) (v >>> 28 & 511); }
    public static int food(long v) { return (int) (v >>> 37 & 1023); }
    public static int houses(long v) { return (int) (v >>> 47 & 31); }
    public static int fields(long v) { return (int) (v >>> 52 & 31); }
    public static int pop(long v) { return (int) (v >>> 57 & 127); }
}
