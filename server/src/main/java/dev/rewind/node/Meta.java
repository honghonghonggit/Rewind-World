package dev.rewind.node;

import dev.rewind.net.Buf;
import dev.rewind.world.Ev;
import dev.rewind.world.Rules;

import java.util.*;

/**
 * 확정된 기록을 순서대로 반영한 결과: 고친 내용, 구역 배정, 굳힌 시점.
 * 모든 서버가 같은 기록을 같은 순서로 넣으므로 모두 같은 상태가 된다. 시계나 난수를 쓰면 안 된다.
 */
public final class Meta {
    static final int EDIT = 1, CANCEL = 2, ASSIGN = 3, HORIZON = 4, DISCARD = 5;

    /** 고친 일 하나. spots는 (칸, 한 일)의 짝, luck은 이 수정이 일으키는 우연을 정하는 숫자 */
    public record Edit(long index, long req, long luck, int tick, int[] spots) {
        List<Ev> events() {
            List<Ev> l = new ArrayList<>();
            for (int i = 0; i < spots.length; i += 2) l.add(Rules.commandEvent(tick, index, i / 2, spots[i], spots[i + 1], luck));
            return l;
        }
    }

    public long index;
    /** 살아 있는 수정. 굳힌 것과 취소된 것은 빠진다. */
    public final TreeMap<Long, Edit> edits = new TreeMap<>();
    /** 굳혀서 더는 고칠 수 없는 수정. 처음부터 다시 돌려 확인할 때만 쓴다. */
    public final TreeMap<Long, Edit> archive = new TreeMap<>();
    /** 요청 번호 -> 확정 번호(거절이면 음수). 다시 보낸 같은 요청을 두 번 반영하지 않으려고 둔다. */
    public final LinkedHashMap<Long, Long> requests = new LinkedHashMap<>();
    /** 구역 -> 맡은 서버들. 첫 번째가 화면 색의 주인 */
    public int[][] assign;
    public long assignIndex;
    /** 이 틱까지는 고칠 수 없다. */
    public int horizon;
    /** 굳히기로 한 순간의 판 번호. 이 판 이상에서 h까지 확정됐으면 h의 그림은 더 바뀌지 않는다. */
    public long horizonVersion;
    /** 이 틱까지는 이력을 버렸다. 모든 서버에 그림이 있다. */
    public int discard;
    /** 마지막으로 세계를 바꾼 기록. 화면에 보이는 판 번호 */
    public long version;

    public Meta(int regions) { assign = new int[regions][0]; }

    // ---------- 기록 만들기 ----------
    static byte[] edit(long req, long luck, int tick, int[] spots) {
        Buf b = new Buf().u8(EDIT).i64(req).i64(luck).num(tick).num(spots.length);
        for (int s : spots) b.num(s);
        return b.done();
    }
    static byte[] cancel(long req, long edit) { return new Buf().u8(CANCEL).i64(req).num(edit).done(); }
    static byte[] assign(int[][] a) { Buf b = new Buf().u8(ASSIGN); writeAssign(b, a); return b.done(); }
    static byte[] horizon(int h, long seenAssign, long seenVersion) { return new Buf().u8(HORIZON).num(h).num(seenAssign).num(seenVersion).done(); }
    static byte[] discard(int h) { return new Buf().u8(DISCARD).num(h).done(); }

    private static void writeAssign(Buf b, int[][] a) { for (int[] r : a) { b.num(r.length); for (int s : r) b.num(s); } }
    private static void readAssign(Buf b, int[][] a) { for (int r = 0; r < a.length; r++) { a[r] = new int[b.i32()]; for (int i = 0; i < a[r].length; i++) a[r][i] = b.i32(); } }

    /** 이번 기록으로 구역에 생긴 변화를 받는 곳 */
    interface Effects {
        void added(Edit e);
        void removed(Edit e);
        void assigned();
        void horizon(int h);
        void discarded(int h);
    }

    void apply(long i, byte[] data, Effects fx) {
        index = i;
        if (data.length == 0) return;
        Buf b = new Buf(data);
        switch (b.u8()) {
            case EDIT -> {
                long req = b.i64(), luck = b.i64();
                int tick = b.i32();
                int[] spots = new int[b.i32()];
                for (int k = 0; k < spots.length; k++) spots[k] = b.i32();
                if (requests.containsKey(req)) return;
                // 같은 우연을 가진 수정이 같은 때에 둘이면 거기서 태어난 두 행위자의 번호가 같아진다
                boolean twin = edits.values().stream().anyMatch(e -> e.tick == tick && e.luck == luck);
                if (tick <= horizon || twin) { answer(req, -i); return; }
                Edit e = new Edit(i, req, luck, tick, spots);
                edits.put(i, e);
                version = i;
                answer(req, i);
                fx.added(e);
            }
            case CANCEL -> {
                long req = b.i64(), target = b.num();
                if (requests.containsKey(req)) return;
                Edit e = edits.get(target);
                if (e == null || e.tick <= horizon) { answer(req, -i); return; }
                edits.remove(target);
                version = i;
                answer(req, i);
                fx.removed(e);
            }
            case ASSIGN -> { readAssign(b, assign); assignIndex = i; fx.assigned(); }
            case HORIZON -> {
                int h = b.i32();
                long seenAssign = b.num(), seenVersion = b.num();
                // 지도자가 "h까지 확정됐다"고 본 뒤에 배정이나 h 이전의 세계가 바뀌었으면 그 판단은 낡은 것이다
                if (h <= horizon || horizon != discard || seenAssign != assignIndex || seenVersion != version) return;
                horizon = h;
                horizonVersion = seenVersion;
                fx.horizon(h);
            }
            case DISCARD -> {
                int h = b.i32();
                if (h != horizon || h == discard) return;
                discard = h;
                edits.values().removeIf(e -> { if (e.tick <= h) archive.put(e.index, e); return e.tick <= h; });
                fx.discarded(h);
            }
            default -> throw new IllegalStateException("모르는 기록");
        }
    }

    public static List<Ev> eventsOf(Edit e) { return e.events(); }

    /** 시험에서 정답을 만들 때: 굳혀서 목록에서 빠진 수정까지 모두 all에 남긴다. */
    public void replay(long i, byte[] data, SortedMap<Long, Edit> all) {
        apply(i, data, new Effects() {
            public void added(Edit e) { all.put(e.index, e); }
            public void removed(Edit e) { all.remove(e.index); }
            public void assigned() {}
            public void horizon(int h) {}
            public void discarded(int h) {}
        });
    }

    private void answer(long req, long i) {
        requests.put(req, i);
        if (requests.size() > 2000) { var it = requests.keySet().iterator(); it.next(); it.remove(); }
    }

    byte[] save() {
        Buf b = new Buf().num(index).num(horizon).num(horizonVersion).num(discard).num(version).num(assignIndex);
        writeAssign(b, assign);
        saveEdits(b, edits);
        saveEdits(b, archive);
        b.num(requests.size());
        requests.forEach((k, v) -> b.i64(k).i64(v));
        return b.done();
    }

    public byte[] allEdits() { Buf b = new Buf().num(version); saveEdits(b, edits); saveEdits(b, archive); return b.done(); }

    static void saveEdits(Buf b, SortedMap<Long, Edit> m) {
        b.num(m.size());
        for (Edit e : m.values()) { b.num(e.index).i64(e.req).i64(e.luck).num(e.tick).num(e.spots.length); for (int s : e.spots) b.num(s); }
    }
    public static void loadEdits(Buf b, SortedMap<Long, Edit> m) {
        m.clear();
        for (int n = b.i32(); n-- > 0; ) {
            long i = b.num(), req = b.i64(), luck = b.i64();
            int t = b.i32();
            int[] s = new int[b.i32()];
            for (int k = 0; k < s.length; k++) s[k] = b.i32();
            m.put(i, new Edit(i, req, luck, t, s));
        }
    }

    void load(byte[] d) {
        Buf b = new Buf(d);
        index = b.num(); horizon = b.i32(); horizonVersion = b.num(); discard = b.i32(); version = b.num(); assignIndex = b.num();
        readAssign(b, assign);
        loadEdits(b, edits);
        loadEdits(b, archive);
        requests.clear();
        for (int n = b.i32(); n-- > 0; ) requests.put(b.i64(), b.i64());
    }
}
