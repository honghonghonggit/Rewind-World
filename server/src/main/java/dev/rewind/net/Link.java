package dev.rewind.net;

import java.io.*;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.function.Consumer;

/**
 * 한쪽으로 보내는 줄. 끊기면 다시 잇는다. 끊긴 동안의 소식은 버린다.
 * 버려도 되는 이유: 받는 쪽이 번호가 빈 것을 알아채고 전체를 다시 받는다.
 */
public final class Link {
    private final ArrayBlockingQueue<byte[]> out = new ArrayBlockingQueue<>(20000);
    private volatile boolean up, closed;
    private volatile Socket socket;

    /** hello: 연결하자마자 보내는 첫 글. onMessage: 상대가 같은 줄로 보내온 답. 없으면 null */
    public Link(int port, byte[] hello, Consumer<byte[]> onMessage, Runnable onLost) {
        Thread.ofVirtual().start(() -> {
            while (!closed) {
                try (Socket s = new Socket()) {
                    s.connect(new InetSocketAddress("127.0.0.1", port), 500);
                    s.setTcpNoDelay(true);
                    socket = s;
                    var o = new DataOutputStream(new BufferedOutputStream(s.getOutputStream(), 1 << 16));
                    out.clear();
                    write(o, hello);
                    o.flush();
                    up = true;
                    if (onMessage != null) Thread.ofVirtual().start(() -> {
                        try { var in = new DataInputStream(new BufferedInputStream(s.getInputStream(), 1 << 16)); while (true) onMessage.accept(read(in)); }
                        catch (IOException e) { close(s); }
                    });
                    while (!s.isClosed()) {
                        byte[] m = out.poll(500, java.util.concurrent.TimeUnit.MILLISECONDS);
                        if (m == null) continue;
                        do write(o, m); while ((m = out.poll()) != null);
                        o.flush();
                    }
                } catch (IOException e) { // 다시 잇는다
                } catch (InterruptedException e) { return; }
                boolean was = up;
                up = false;
                if (was && onLost != null) onLost.run();
                try { Thread.sleep(50); } catch (InterruptedException e) { return; }
            }
        });
    }

    public boolean up() { return up; }
    public void send(byte[] m) { if (up) out.offer(m); }
    public void close() { closed = true; Socket s = socket; if (s != null) close(s); }

    static void close(Socket s) { try { s.close(); } catch (IOException ignored) {} }
    static void write(DataOutputStream o, byte[] m) throws IOException { o.writeInt(m.length); o.write(m); }
    static byte[] read(DataInputStream in) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > 1 << 27) throw new IOException("이상한 길이");
        byte[] b = new byte[n];
        in.readFully(b);
        return b;
    }
}
