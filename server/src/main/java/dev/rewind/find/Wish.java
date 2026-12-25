package dev.rewind.find;

import dev.rewind.world.*;

import java.util.function.IntToLongFunction;

/** 바라는 지금. 세계를 보고 얼마나 이루어졌는지 센다. */
public record Wish(int kind, int pos) {
    /** 이 집이 없었다면, 여기에 집이 있었다면, 이 마을에 주민이 더 많았다면, 이 마을 둘레에 나무가 더 많았다면 */
    public static final int NO_HOUSE = 0, HOUSE = 1, PEOPLE = 2, TREES = 3;
    /** 바라는 곳에서 이만큼 안쪽은 직접 고치지 못하고, 하루가 안 지난 과거도 고치지 못한다. 그러지 않으면 찾을 것이 없다. */
    public static final int HANDS_OFF = 5, FAR = 14;

    public boolean yesNo() { return kind <= HOUSE; }

    /** 이루어진 정도. 집에 대한 소원은 0이나 1이다. */
    public int score(Rules rules, IntToLongFunction tile) {
        int size = rules.map.size, x = pos % size, y = pos / size;
        switch (kind) {
            case NO_HOUSE -> { return Tile.kind(tile.applyAsLong(pos)) == Tile.HOUSE ? 0 : 1; }
            case PEOPLE -> { long c = tile.applyAsLong(pos); return Tile.kind(c) == Tile.CENTER ? Tile.pop(c) : 0; }
            default -> {
                int far = kind == HOUSE ? 1 : FAR, want = kind == HOUSE ? Tile.HOUSE : Tile.TREE, n = 0;
                for (int j = Math.max(0, y - far); j <= Math.min(size - 1, y + far); j++)
                    for (int i = Math.max(0, x - far); i <= Math.min(size - 1, x + far); i++) if (Tile.kind(tile.applyAsLong(j * size + i)) == want) n++;
                return kind == HOUSE ? Math.min(n, 1) : n;
            }
        }
    }

    public boolean mayTouch(int size, int p) {
        return Math.max(Math.abs(p % size - pos % size), Math.abs(p / size - pos / size)) >= HANDS_OFF;
    }
}
