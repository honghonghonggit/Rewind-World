package dev.rewind.raft;

import dev.rewind.net.Buf;
import dev.rewind.node.Disk;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.zip.CRC32;

/**
 * 고친 기록을 서버들이 한 줄로 세우는 합의(Raft). 과반의 디스크에 남은 것만 확정한다.
 * 사전 투표를 넣었다. 끊겼다 돌아온 서버가 임기만 올려 멀쩡한 지도자를 끌어내리는 일을 막는다.
 */
public final class Raft {
    public interface Host {
        void send(int to, byte[] msg);
        /** 확정된 기록. 순서대로 한 번씩 부른다. 빈 배열은 새 지도자의 표시다. */
        void apply(long index, byte[] data);
        void restore(long index, byte[] snapshot);
    }

    record Entry(long term, byte[] data) {}

    public static final int HEARTBEAT = 50, ELECTION = 300;
    private static final int PRE = 0, PRE_OK = 1, VOTE = 2, VOTE_OK = 3, APPEND = 4, APPEND_OK = 5, SNAP = 6;
    private static final int FOLLOWER = 0, CANDIDATE = 1, LEADER = 2;

    private final int id, n;
    private final Disk disk;
    private final Host host;
    private final Random rnd;

    public long term;
    private int votedFor = -1, role = FOLLOWER;
    public int leader = -1;
    private final List<Entry> log = new ArrayList<>(); // log.get(0)은 snapIndex+1번
    private long snapIndex, snapTerm;
    private byte[] snap;
    public long commit, applied;
    private long now, deadline, nextBeat, lastHeard;
    private int votes, preVotes;
    private final long[] next, match, heard;

    /** 시험에서 안전장치를 끌 때만 false로 둔다. */
    public static boolean needMajority = true, syncBeforeAck = true;

    public Raft(int id, int n, Disk disk, Host host, Random rnd, long now) {
        this.id = id; this.n = n; this.disk = disk; this.host = host; this.rnd = rnd; this.now = now;
        next = new long[n]; match = new long[n]; heard = new long[n];
        lastHeard = now - ELECTION;
        load();
        resetDeadline();
    }

    // ---------- 디스크 ----------
    private void load() {
        byte[] s = disk.read("snap");
        if (s != null) {
            Buf b = new Buf(s);
            snapIndex = b.num(); snapTerm = b.num(); snap = b.bytes();
            commit = applied = snapIndex;
            host.restore(snapIndex, snap);
        }
        byte[] f = disk.read("raft");
        if (f == null) return;
        Buf b = new Buf(f);
        int good = 0;
        while (b.r < b.n) {
            byte[] rec;
            try {
                rec = b.bytes();
                if (b.i64() != crc(rec)) break;
            } catch (IndexOutOfBoundsException e) { break; } // 쓰다가 꺼진 꼬리는 버린다. 확정 전이라 아무에게도 답하지 않았다
            good = b.r;
            Buf q = new Buf(rec);
            if (q.u8() == 0) { term = q.num(); votedFor = q.i32(); continue; }
            long index = q.num(), t = q.num();
            byte[] d = q.bytes();
            if (index <= snapIndex) continue;
            while (last() >= index) log.removeLast();
            if (index != last() + 1) throw new IllegalStateException("기록이 비었음: " + index + ", 마지막 " + last());
            log.add(new Entry(t, d));
        }
        if (good < f.length) rewrite();
    }

    private static long crc(byte[] b) { CRC32 c = new CRC32(); c.update(b); return c.getValue(); }
    private static void rec(Buf out, Buf r) { byte[] d = r.done(); out.bytes(d).i64(crc(d)); }
    private void saveMeta() { Buf o = new Buf(); rec(o, new Buf().u8(0).num(term).num(votedFor)); disk.append("raft", o.done()); if (syncBeforeAck) disk.sync("raft"); }
    private Buf entryRec(long index, Entry e) { return new Buf().u8(1).num(index).num(e.term).bytes(e.data); }

    private void rewrite() {
        Buf o = new Buf();
        rec(o, new Buf().u8(0).num(term).num(votedFor));
        for (int i = 0; i < log.size(); i++) rec(o, entryRec(snapIndex + 1 + i, log.get(i)));
        disk.replace("raft", o.done());
    }

    /** index까지의 결과를 snapshot으로 남기고 그 앞 기록을 지운다. */
    public void compact(long index, byte[] snapshot) {
        if (index <= snapIndex) return;
        snapTerm = termAt(index);
        for (long i = snapIndex; i < index; i++) log.removeFirst();
        snapIndex = index;
        snap = snapshot;
        disk.replace("snap", new Buf().num(snapIndex).num(snapTerm).bytes(snap).done());
        rewrite();
    }

    public long last() { return snapIndex + log.size(); }
    private long termAt(long i) { return i == snapIndex ? snapTerm : log.get((int) (i - snapIndex - 1)).term; }
    public int logSize() { return log.size(); }
    public boolean isLeader() { return role == LEADER; }

    // ---------- 시간 ----------
    private void resetDeadline() { deadline = now + ELECTION + rnd.nextInt(ELECTION); }

    public void tick(long t) {
        now = t;
        if (role == LEADER) {
            // 과반의 답을 오래 못 들었으면 물러난다. 혼자 끊긴 옛 지도자가 확정 못 할 요청을 계속 받지 않게 한다
            int alive = 1;
            for (int i = 0; i < n; i++) if (i != id && now - heard[i] < 3 * ELECTION) alive++;
            if (alive * 2 <= n) { role = FOLLOWER; leader = -1; resetDeadline(); return; }
            if (now >= nextBeat) broadcast();
        } else if (now >= deadline) {
            resetDeadline();
            leader = -1;
            preVotes = 1 << id;
            role = FOLLOWER;
            if (n == 1) { startElection(); return; }
            toAll(new Buf().u8(PRE).num(term + 1).num(last()).num(termAt(last())));
        }
    }

    private void startElection() {
        term++;
        votedFor = id;
        role = CANDIDATE;
        saveMeta();
        votes = 1 << id;
        resetDeadline();
        if (Integer.bitCount(votes) * 2 > n) { lead(); return; }
        toAll(new Buf().u8(VOTE).num(term).num(last()).num(termAt(last())));
    }

    private void lead() {
        role = LEADER;
        leader = id;
        for (int i = 0; i < n; i++) { next[i] = last() + 1; match[i] = 0; heard[i] = now; }
        propose(new byte[0]); // 앞 임기의 기록은 내 임기의 기록이 확정돼야 함께 확정된다
    }

    private void stepDown(long t) {
        if (t > term) { term = t; votedFor = -1; saveMeta(); }
        role = FOLLOWER;
        resetDeadline();
    }

    // ---------- 기록 ----------
    /** 지도자가 아니면 -1 */
    public long propose(byte[] data) {
        if (role != LEADER) return -1;
        append(last() + 1, new Entry(term, data));
        disk.sync("raft");
        match[id] = last();
        advance();
        broadcast();
        return last();
    }

    private void append(long index, Entry e) {
        while (last() >= index) log.removeLast();
        log.add(e);
        Buf o = new Buf();
        rec(o, entryRec(index, e));
        disk.append("raft", o.done());
    }

    private void toAll(Buf b) { byte[] m = b.done(); for (int i = 0; i < n; i++) if (i != id) host.send(i, m); }

    private void broadcast() {
        nextBeat = now + HEARTBEAT;
        for (int i = 0; i < n; i++) if (i != id) replicate(i);
    }

    private void replicate(int to) {
        if (next[to] <= snapIndex) {
            host.send(to, new Buf().u8(SNAP).num(term).num(snapIndex).num(snapTerm).bytes(snap).done());
            return;
        }
        long prev = next[to] - 1;
        int count = (int) Math.min(200, last() - prev);
        Buf b = new Buf().u8(APPEND).num(term).num(prev).num(termAt(prev)).num(commit).num(count);
        for (int i = 0; i < count; i++) { Entry e = log.get((int) (prev - snapIndex + i)); b.num(e.term).bytes(e.data); }
        host.send(to, b.done());
    }

    private void advance() {
        for (long i = last(); i > commit && termAt(i) == term; i--) {
            int c = 0;
            for (int k = 0; k < n; k++) if (match[k] >= i) c++;
            if (c * 2 > n || !needMajority) { commit = i; break; }
        }
        applyAll();
    }

    private void applyAll() {
        while (applied < commit) {
            applied++;
            host.apply(applied, log.get((int) (applied - snapIndex - 1)).data);
        }
    }

    // ---------- 받기 ----------
    public void receive(int from, Buf b) {
        int type = b.u8();
        long t = b.num();
        if (type == PRE) {
            long li = b.num(), lt = b.num();
            // 지도자의 소식을 최근에 들었으면 선거에 찬성하지 않는다
            boolean ok = t > term && now - lastHeard >= ELECTION && role != LEADER && fresh(li, lt);
            if (ok) host.send(from, new Buf().u8(PRE_OK).num(t).done());
            return;
        }
        if (type == PRE_OK) {
            if (t != term + 1 || role != FOLLOWER || leader >= 0) return;
            preVotes |= 1 << from;
            if (Integer.bitCount(preVotes) * 2 > n) startElection();
            return;
        }
        if (t > term) stepDown(t);
        switch (type) {
            case VOTE -> {
                long li = b.num(), lt = b.num();
                if (t < term || votedFor >= 0 && votedFor != from || !fresh(li, lt)) return;
                votedFor = from;
                saveMeta();
                resetDeadline();
                host.send(from, new Buf().u8(VOTE_OK).num(term).done());
            }
            case VOTE_OK -> {
                if (role != CANDIDATE || t != term) return;
                votes |= 1 << from;
                if (Integer.bitCount(votes) * 2 > n) lead();
            }
            case APPEND -> {
                long prev = b.num(), prevTerm = b.num(), c = b.num();
                int count = b.i32();
                if (t < term) { host.send(from, new Buf().u8(APPEND_OK).num(term).bool(false).num(0).done()); return; }
                follow(from);
                if (prev > last() || prev >= snapIndex && termAt(prev) != prevTerm) {
                    host.send(from, new Buf().u8(APPEND_OK).num(term).bool(false).num(Math.min(last(), prev - 1)).done());
                    return;
                }
                boolean wrote = false;
                for (int i = 0; i < count; i++) {
                    long index = prev + 1 + i, et = b.num();
                    byte[] d = b.bytes();
                    if (index <= snapIndex || index <= last() && termAt(index) == et) continue;
                    append(index, new Entry(et, d));
                    wrote = true;
                }
                if (wrote && syncBeforeAck) disk.sync("raft");
                long known = prev + count;
                if (Math.min(c, known) > commit) { commit = Math.min(c, known); applyAll(); }
                host.send(from, new Buf().u8(APPEND_OK).num(term).bool(true).num(known).done());
            }
            case APPEND_OK -> {
                if (role != LEADER || t != term) return;
                heard[from] = now;
                boolean ok = b.bool();
                long i = b.num();
                if (ok) {
                    if (i > match[from]) match[from] = i;
                    next[from] = Math.max(next[from], match[from] + 1);
                    advance();
                    if (next[from] <= last()) { long k = next[from]; replicate(from); if (k > snapIndex) next[from] = Math.min(last(), k + 199) + 1; }
                } else { next[from] = Math.max(match[from] + 1, Math.min(next[from] - 1, i + 1)); replicate(from); }
            }
            case SNAP -> {
                long i = b.num(), it = b.num();
                byte[] d = b.bytes();
                if (t < term) return;
                follow(from);
                if (i > commit) {
                    log.clear();
                    snapIndex = i; snapTerm = it; snap = d;
                    commit = applied = i;
                    disk.replace("snap", new Buf().num(i).num(it).bytes(d).done());
                    rewrite();
                    host.restore(i, d);
                }
                host.send(from, new Buf().u8(APPEND_OK).num(term).bool(true).num(i).done());
            }
            default -> {}
        }
    }

    private void follow(int from) {
        role = FOLLOWER;
        leader = from;
        lastHeard = now;
        resetDeadline();
    }

    private boolean fresh(long li, long lt) { return lt > termAt(last()) || lt == termAt(last()) && li >= last(); }
}
