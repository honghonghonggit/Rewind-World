package dev.rewind.world;

/**
 * 사건. 앞부분은 "무슨 일이 도착했나"이고, 뒷부분은 실행한 결과다.
 * 결과를 남겨 두어야 과거가 바뀌었을 때 무엇이 달라졌는지 견줄 수 있다.
 */
public final class Ev {
    public static final byte RESIDENT = 0, TREE = 1, SEED = 2, HOUSE = 3, FIRE = 4, EMBER = 5, STORM = 6, BOLT = 7, NEWS = 8, COMMAND = 9;

    public final int t;
    public final long id;
    public final int pos;
    public final byte type;
    public long st;
    public int st2;
    /** 내보낸 사건의 틱과 칸. 화면에서 걸어가는 모습을 그릴 때와, 어느 시점의 그림에 넣을지 정할 때 쓴다. */
    public int fromT, fromPos;

    // 실행 결과
    public boolean done, wrote;
    public long val;
    /** 실행하면서 읽은 가장 먼 거리. 아무것도 안 읽었으면 -1 */
    public byte reach;
    public Ev[] outs = NONE;

    // 구역 엔진이 쓰는 표시
    public boolean queued, dead;
    /** 이 사건을 보낸 옆 구역의 자리. 우리 구역에서 나왔으면 -1, 기록에서 왔으면 -2 */
    public byte via = -1;
    /** 과거를 고친 일이 어디를 거쳐 여기까지 왔는지. 관계없으면 null */
    public Cause cause;

    public static final Ev[] NONE = {};

    public record Cause(int t, long id, int pos) {}

    public Ev(int t, long id, int pos, byte type, long st, int st2, int fromT, int fromPos) {
        this.t = t; this.id = id; this.pos = pos; this.type = type;
        this.st = st; this.st2 = st2; this.fromT = fromT; this.fromPos = fromPos;
    }

    public static int cmp(int t1, long id1, int t2, long id2) {
        return t1 != t2 ? Integer.compare(t1, t2) : Long.compare(id1, id2);
    }

    public boolean same(Ev o) {
        return t == o.t && id == o.id && pos == o.pos && type == o.type && st == o.st && st2 == o.st2
            && fromT == o.fromT && fromPos == o.fromPos;
    }

    /** 내용의 지문. 순서와 상관없이 더해서 쓴다. */
    public long digest() {
        return Hash.of(Hash.of(t, id, pos), Hash.of(type, st, st2), Hash.of(fromT, fromPos, 7));
    }

    @Override public String toString() {
        return "Ev[t=" + t + " id=" + Long.toHexString(id) + " pos=" + pos + " type=" + type + " st=" + Long.toHexString(st)
            + "," + st2 + " from=" + fromT + "@" + fromPos + (dead ? " dead" : "") + (done ? " done" : "") + "]";
    }
}
