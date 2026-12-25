package dev.rewind.net;

import dev.rewind.node.Config;
import dev.rewind.node.Node;
import dev.rewind.world.*;

import java.io.*;
import java.net.*;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;

/**
 * 서버 프로세스 하나. 소켓 스레드들은 받은 글을 줄에 넣기만 하고, Node는 스레드 하나가 혼자 만진다.
 * 포트 base+번호에서 다른 서버와 입구(Gate)의 연결을 받는다.
 */
public final class NodeMain {
    static final int FROM_GATE = 255;
    // 입구가 보내는 요청
    static final int VIEW = 1, EDIT = 2, CANCEL = 3, HISTORY = 4;

    public static void main(String[] a) throws Exception {
        int id = Integer.parseInt(a[0]), port = Integer.parseInt(a[1]);
        Path dir = Path.of(a[2]);
        Config cfg = Config.of(java.nio.file.Files.readAllBytes(dir.getParent().resolve("config")));
        if (a.length > 3) watchParent(Long.parseLong(a[3]));
        Rules rules = new Rules(new Terrain(cfg.seed(), cfg.world()));
        BlockingQueue<Runnable> todo = new LinkedBlockingQueue<>();
        SecureRandom rnd = new SecureRandom();
        Node[] box = new Node[1];
        Link[] peers = new Link[cfg.servers()];

        ServerSocket ss = new ServerSocket();
        ss.setReuseAddress(true);
        ss.bind(new InetSocketAddress("127.0.0.1", port + id));
        List<Out> gates = new CopyOnWriteArrayList<>();
        Thread.ofVirtual().start(() -> {
            while (true) {
                Socket s;
                try { s = ss.accept(); s.setTcpNoDelay(true); } catch (IOException e) { throw new UncheckedIOException(e); }
                Thread.ofVirtual().start(() -> {
                    Out o = null;
                    try (s) {
                        var in = new DataInputStream(new BufferedInputStream(s.getInputStream(), 1 << 16));
                        int from = Link.read(in)[0] & 255;
                        if (from == FROM_GATE) gates.add(o = new Out(s));
                        Out gate = o;
                        while (true) {
                            byte[] m = Link.read(in);
                            todo.add(from == FROM_GATE ? () -> gate(box[0], cfg, m, gate) : () -> box[0].receive(from, m));
                        }
                    } catch (IOException e) { // 상대가 죽음
                    } finally { if (o != null) gates.remove(o); }
                });
            }
        });
        for (int i = 0; i < peers.length; i++) if (i != id) peers[i] = new Link(port + i, new byte[]{(byte) id}, null, null);

        Node node = box[0] = new Node(id, cfg, rules, new Node.Env() {
            public long now() { return System.nanoTime() / 1_000_000; }
            public void send(int to, byte[] m) { peers[to].send(m); }
            public long random() { return rnd.nextLong(); }
        }, new FileDisk(dir));

        long nextTimer = 0, nextStatus = 0;
        while (true) {
            long t = System.nanoTime() / 1_000_000;
            if (t >= nextTimer) { node.timer(); nextTimer = t + 5; }
            if (t >= nextStatus) {
                nextStatus = t + 50;
                if (!gates.isEmpty()) { byte[] s = new Buf().num(0).bytes(node.brief()).done(); for (Out g : gates) g.send(s); }
            }
            Runnable r = todo.poll();
            for (int k = 0; r != null && k < 500; k++) { r.run(); r = todo.poll(); }
            if (r != null) r.run();
            if (!node.work() && todo.isEmpty()) {
                r = todo.poll(Math.max(1, nextTimer - System.nanoTime() / 1_000_000), TimeUnit.MILLISECONDS);
                if (r != null) r.run();
            }
        }
    }

    /** 입구가 죽으면 같이 끝낸다. 떠돌이 서버가 남지 않게 한다. */
    private static void watchParent(long pid) {
        ProcessHandle.of(pid).ifPresentOrElse(h -> h.onExit().thenRun(() -> Runtime.getRuntime().halt(0)), () -> Runtime.getRuntime().halt(0));
    }

    /** 답을 보내는 줄. 상대가 느려도 계산 스레드가 기다리지 않는다. */
    static final class Out {
        private final LinkedBlockingQueue<byte[]> q = new LinkedBlockingQueue<>(5000);
        Out(Socket s) {
            Thread.ofVirtual().start(() -> {
                try {
                    var o = new DataOutputStream(new BufferedOutputStream(s.getOutputStream(), 1 << 16));
                    while (!s.isClosed()) { byte[] m = q.poll(1, TimeUnit.SECONDS); if (m == null) continue; do Link.write(o, m); while ((m = q.poll()) != null); o.flush(); }
                } catch (IOException | InterruptedException e) { Link.close(s); }
            });
        }
        void send(byte[] m) { q.offer(m); }
    }

    /** 요청 = 번호, 종류, 내용. 답 = 번호, 내용(없으면 빈 글) */
    private static void gate(Node n, Config cfg, byte[] m, Out out) {
        Buf b = new Buf(m);
        long rid = b.num();
        switch (b.u8()) {
            case VIEW -> { int region = b.i32(); n.query(region, Arrays.copyOfRange(b.a, b.r, b.n), d -> out.send(new Buf().num(rid).bytes(d == null ? new byte[0] : d).done())); }
            case EDIT -> {
                long req = b.i64();
                int tick = b.i32();
                int[] spots = new int[b.i32()];
                for (int i = 0; i < spots.length; i++) spots[i] = b.i32();
                long luck = b.r < b.n ? b.i64() : req;
                n.edit(req, luck, tick, spots, i -> out.send(new Buf().num(rid).bytes(new Buf().i64(i)).done()));
            }
            case CANCEL -> n.cancel(b.i64(), b.num(), i -> out.send(new Buf().num(rid).bytes(new Buf().i64(i)).done()));
            case HISTORY -> out.send(new Buf().num(rid).bytes(n.meta.allEdits()).done());
            default -> {}
        }
    }
}
