package dev.rewind.lab;

import dev.rewind.net.Buf;
import dev.rewind.world.*;

import java.net.URI;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;

/**
 * 비교 실험 3: 진짜 서버 프로세스 5개를 띄우고, 화면과 같은 통로로 과거를 고치면서 프로세스를 계속 강제 종료한다.
 * 재는 것: 답까지 걸린 시간, 화면에 반영되기까지 걸린 시간, 종료 뒤 확정이 멈춘 시간, 사라진 수정, 정답과 다른 칸.
 */
public final class Storm {
    private static volatile String status = "";
    private static final Map<Long, CompletableFuture<Buf>> waits = new ConcurrentHashMap<>();
    private static WebSocket ws;
    private static long rid;
    private static final List<String> rows = Collections.synchronizedList(new ArrayList<>(List.of("kind,at_ms,value,extra")));
    private static long start;

    public static void main(String[] a) throws Exception {
        int seconds = Integer.parseInt(a[0]), port = 8093;
        Path out = Path.of(a[1]), dir = Files.createTempDirectory("rewind-storm");
        Process gate = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp", System.getProperty("java.class.path"),
            "dev.rewind.net.Gate", "port=" + port, "base=7300", "dir=" + dir).redirectErrorStream(true).redirectOutput(dir.resolve("gate.log").toFile()).start();
        try { storm(port, seconds); } finally { gate.destroy(); gate.waitFor(10, TimeUnit.SECONDS); }
        Files.createDirectories(out.toAbsolutePath().getParent());
        Files.write(out, rows);
    }

    private static void storm(int port, int seconds) throws Exception {
        HttpClient http = HttpClient.newHttpClient();
        byte[] land = null;
        for (int i = 0; i < 100 && land == null; i++) try { land = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/terrain")).build(), HttpResponse.BodyHandlers.ofByteArray()).body(); } catch (java.io.IOException e) { Thread.sleep(100); }
        int world = new Buf(land).i32();
        ws = http.newWebSocketBuilder().buildAsync(URI.create("ws://localhost:" + port + "/ws"), new WebSocket.Listener() {
            final StringBuilder text = new StringBuilder();
            final Buf bin = new Buf();
            public CompletionStage<?> onText(WebSocket w, CharSequence d, boolean last) { text.append(d); if (last) { status = text.toString(); text.setLength(0); } w.request(1); return null; }
            public CompletionStage<?> onBinary(WebSocket w, ByteBuffer d, boolean last) {
                byte[] b = new byte[d.remaining()];
                d.get(b);
                bin.raw(b, 0, b.length);
                if (last) { Buf m = new Buf(bin.done()); bin.n = 0; var f = waits.remove(m.num()); if (f != null) f.complete(new Buf(m.bytes())); }
                w.request(1);
                return null;
            }
        }).join();
        while (num("settled") < 25 * Rules.DAY) Thread.sleep(50);
        Random rnd = new Random(1);
        start = System.nanoTime();
        long nextEdit = 0, nextKill = 2000, nextVerify = 20_000, moved = 0, killed = -1, worst = 0;
        long seenTick = num("settled"), seenVersion = num("settledVersion");
        var pool = Executors.newVirtualThreadPerTaskExecutor();
        while (now() < seconds * 1000L) {
            Thread.sleep(3);
            long t = now(), tick = num("settled"), version = num("settledVersion");
            if (tick > seenTick || version > seenVersion) {
                if (killed >= 0) worst = Math.max(worst, t - Math.max(moved, killed));
                moved = t; seenTick = Math.max(seenTick, tick); seenVersion = version;
            }
            // 아직 멈춰 있으면 끝까지 기다려 잰다. 다음 종료 때까지도 멈춰 있으면 거기서 끊고 끊었다고 적는다
            if (killed >= 0 && t - killed > 2300 && t - moved < 300) { rows.add("stop," + killed + "," + worst + ",0"); killed = -1; }
            if (t >= nextEdit) {
                nextEdit = t + 300 + rnd.nextInt(700);
                int back = 5 + rnd.nextInt(19 * Rules.DAY), at = (int) seenTick - back, pos = rnd.nextInt(world * world), op = rnd.nextInt(4);
                long req = rnd.nextLong();
                pool.submit(() -> edit(at, pos, op, req, back));
            }
            if (t >= nextKill) {
                // 앞의 3분의 2는 대개 과반이 살아 있는 간격, 뒤의 3분의 1은 과반이 자주 무너지게 몰아친다
                nextKill = t + (t < seconds * 667L ? 5000 + rnd.nextInt(3000) : 2500 + rnd.nextInt(2000));
                if (killed >= 0) { rows.add("stop," + killed + "," + Math.max(worst, t - Math.max(moved, killed)) + ",1"); killed = -1; }
                // 살아 있는 서버만 고른다. 여섯 번에 한 번은 두 대를 잇달아 죽여 과반이 무너지는 때도 만든다
                List<Integer> up = new ArrayList<>();
                Matcher m = Pattern.compile("\\{\"up\":(true|false)").matcher(status);
                for (int k = 0; m.find(); k++) if (m.group(1).equals("true")) up.add(k);
                Collections.shuffle(up, rnd);
                int n = 0, want = rnd.nextInt(6) == 0 ? 2 : 1;
                for (int k = 0; k < want && k < up.size(); k++) { if (k > 0) Thread.sleep(160); Buf r = ask(new Buf().u8(5).num(up.get(k))).join(); if (r.n > 0 && r.u8() == 1) n++; }
                if (n == 0) continue;
                rows.add("kill," + t + "," + n + "," + (up.size() - n));
                killed = t; worst = 0;
            }
            if (t >= nextVerify) { nextVerify = t + 20_000; pool.submit(Storm::verify); }
        }
        Thread.sleep(9000); // 모두 돌아오기를 기다린 뒤 마지막으로 비교
        verify();
        rows.add("lost," + now() + "," + num("lost") + "," + num("acked"));
        rows.add("kills," + now() + "," + num("kills") + ",");
        pool.shutdownNow();
        ws.abort();
        http.shutdownNow();
    }

    private static void edit(int at, int pos, int op, long req, int back) {
        try {
            long t0 = System.nanoTime();
            Buf b = ask(new Buf().u8(2).i64(req).num(at).num(2).num(pos).num(op)).get(20, TimeUnit.SECONDS);
            long i = b.n == 0 ? 0 : b.i64();
            rows.add("answer," + now() + "," + (i > 0 ? (System.nanoTime() - t0) / 1_000_000 : -1) + "," + back);
            if (i <= 0) return;
            while (num("settledVersion") < i || num("settled") < at) Thread.sleep(3);
            rows.add("shown," + now() + "," + (System.nanoTime() - t0) / 1_000_000 + "," + back);
        } catch (Exception e) { rows.add("answer," + now() + ",-1," + back); }
    }

    private static void verify() {
        for (int i = 0; i < 20; i++) try {
            Buf b = ask(new Buf().u8(7)).get(40, TimeUnit.SECONDS);
            if (b.n == 0) { Thread.sleep(700); continue; }
            b.num();
            long all = b.num(), bad = b.num();
            rows.add("verify," + now() + "," + bad + "," + all);
            return;
        } catch (Exception e) { return; }
        rows.add("verify," + now() + ",-1,");
    }

    private static CompletableFuture<Buf> ask(Buf body) {
        var f = new CompletableFuture<Buf>();
        synchronized (Storm.class) {
            waits.put(++rid, f);
            ws.sendBinary(ByteBuffer.wrap(new Buf().num(rid).raw(body.a, 0, body.n).done()), true).join();
        }
        return f;
    }

    private static final Map<String, Pattern> PAT = new ConcurrentHashMap<>();
    private static long num(String key) {
        Matcher m = PAT.computeIfAbsent(key, k -> Pattern.compile("\"" + k + "\":(-?\\d+)")).matcher(status);
        return m.find() ? Long.parseLong(m.group(1)) : -1;
    }
    private static long now() { return (System.nanoTime() - start) / 1_000_000; }
}
