package dev.rewind.net;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

/** 화면 파일과 웹소켓을 한 포트에서 내주는 작은 웹 서버 */
final class Web {
    interface Handler {
        void open(Client c);
        void message(Client c, byte[] m);
        void close(Client c);
        /** 파일이 아닌 주소. 없으면 null */
        byte[] page(String path);
    }

    private final Path root;
    private final Handler h;

    Web(int port, Path root, Handler h) throws IOException {
        this.root = root == null ? null : root.toAbsolutePath().normalize();
        this.h = h;
        ServerSocket ss = new ServerSocket();
        ss.setReuseAddress(true);
        ss.bind(new InetSocketAddress(port));
        Thread.ofPlatform().start(() -> {
            while (true) {
                try { Socket s = ss.accept(); Thread.ofVirtual().start(() -> serve(s)); }
                catch (IOException e) { throw new UncheckedIOException(e); }
            }
        });
    }

    private void serve(Socket s) {
        try (s) {
            s.setTcpNoDelay(true);
            s.setSoTimeout(15000);
            var in = new BufferedInputStream(s.getInputStream(), 1 << 14);
            var out = new BufferedOutputStream(s.getOutputStream(), 1 << 16);
            String line = line(in);
            if (line == null) return;
            String[] req = line.split(" ");
            Map<String, String> head = new HashMap<>();
            for (String l; (l = line(in)) != null && !l.isEmpty() && head.size() < 100; ) {
                int c = l.indexOf(':');
                if (c > 0) head.put(l.substring(0, c).trim().toLowerCase(Locale.ROOT), l.substring(c + 1).trim());
            }
            if (req.length < 2) return;
            String key = head.get("sec-websocket-key");
            if (key != null) { socket(s, in, out, key); return; }
            String path = URI.create(req[1]).getPath();
            byte[] body = h.page(path);
            String type = "application/octet-stream";
            if (body == null) {
                String n = path.equals("/") ? "/index.html" : path;
                body = file(n);
                if (body != null) type = n.endsWith(".html") ? "text/html; charset=utf-8" : n.endsWith(".js") ? "text/javascript; charset=utf-8" : n.endsWith(".css") ? "text/css; charset=utf-8" : n.endsWith(".svg") ? "image/svg+xml" : n.endsWith(".woff2") ? "font/woff2" : type;
            }
            byte[] b = body == null ? "없는 주소입니다".getBytes(StandardCharsets.UTF_8) : body;
            out.write(("HTTP/1.1 " + (body == null ? "404 Not Found" : "200 OK") + "\r\nContent-Type: " + (body == null ? "text/plain; charset=utf-8" : type)
                + "\r\nContent-Length: " + b.length + "\r\nX-Content-Type-Options: nosniff\r\nCache-Control: no-cache\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.write(b);
            out.flush();
        } catch (Exception e) { // 끊긴 연결이나 깨진 요청
        }
    }

    /** root가 없으면 jar 안에 함께 묶은 화면을 준다. */
    private byte[] file(String path) throws IOException {
        if (path.contains("..") || path.contains("\\")) return null;
        if (root == null) try (InputStream in = Web.class.getResourceAsStream("/web" + path)) { return in == null || path.endsWith("/") ? null : in.readAllBytes(); }
        Path f = root.resolve("." + path).normalize();
        return f.startsWith(root) && Files.isRegularFile(f) ? Files.readAllBytes(f) : null;
    }

    private static String line(InputStream in) throws IOException {
        StringBuilder b = new StringBuilder();
        for (int c; (c = in.read()) != '\n'; ) { if (c < 0) return null; if (c != '\r') b.append((char) c); if (b.length() > 8000) throw new IOException("너무 긴 줄"); }
        return b.toString();
    }

    static final class Client {
        private final LinkedBlockingQueue<byte[]> q = new LinkedBlockingQueue<>(3000);
        private final Socket s;
        final Map<String, Long> last = new HashMap<>();
        Client(Socket s) { this.s = s; }
        void send(byte[] m) { frame(2, m); }
        void text(String t) { if (q.size() < 200) frame(1, t.getBytes(StandardCharsets.UTF_8)); }
        private void frame(int op, byte[] m) {
            int n = m.length, hl = n < 126 ? 2 : n < 65536 ? 4 : 10;
            byte[] f = new byte[hl + n];
            f[0] = (byte) (128 | op);
            if (hl == 2) f[1] = (byte) n;
            else if (hl == 4) { f[1] = 126; f[2] = (byte) (n >> 8); f[3] = (byte) n; }
            else { f[1] = 127; for (int i = 0; i < 8; i++) f[2 + i] = (byte) ((long) n >> 56 - 8 * i); }
            System.arraycopy(m, 0, f, hl, n);
            if (!q.offer(f)) Link.close(s); // 못 받아 가는 손님은 끊는다. 다시 들어오면 된다
        }
        /** 같은 일을 gap(ms) 안에 다시 하지 못하게 한다. */
        boolean allow(String what, long gap) {
            long t = System.nanoTime() / 1_000_000;
            if (t - last.getOrDefault(what, -1_000_000L) < gap) return false;
            last.put(what, t);
            return true;
        }
    }

    private void socket(Socket s, InputStream in0, OutputStream out, String key) throws Exception {
        String accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII)));
        out.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: " + accept + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.flush();
        s.setSoTimeout(0);
        Client c = new Client(s);
        Thread w = Thread.ofVirtual().start(() -> {
            try { while (true) { byte[] f = c.q.take(); do out.write(f); while ((f = c.q.poll()) != null); out.flush(); } }
            catch (IOException | InterruptedException e) { Link.close(s); }
        });
        h.open(c);
        try {
            var in = new DataInputStream(in0);
            var whole = new ByteArrayOutputStream();
            while (true) {
                int a = in.readUnsignedByte(), b = in.readUnsignedByte(), op = a & 15;
                long n = b & 127;
                if (n == 126) n = in.readUnsignedShort(); else if (n == 127) n = in.readLong();
                if (n < 0 || n > 1 << 20 || (b & 128) == 0 || whole.size() > 1 << 20) return;
                byte[] mask = new byte[4], d = new byte[(int) n];
                in.readFully(mask);
                in.readFully(d);
                for (int i = 0; i < d.length; i++) d[i] ^= mask[i & 3];
                if (op == 8) return;
                if (op == 9) { c.frame(10, d); continue; }
                if (op == 10) continue;
                whole.write(d);
                if ((a & 128) == 0) continue;
                h.message(c, whole.toByteArray());
                whole.reset();
            }
        } catch (IOException e) { // 창을 닫음
        } finally { w.interrupt(); h.close(c); }
    }
}
