package dev.rewind.net;

import dev.rewind.node.Disk;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;

import static java.nio.file.StandardOpenOption.*;

/** 진짜 디스크. sync와 replace는 디스크에 내려갈 때까지 기다린다. */
public final class FileDisk implements Disk {
    private final Path dir;
    private final Map<String, FileChannel> open = new HashMap<>();

    public FileDisk(Path dir) {
        this.dir = dir;
        try { Files.createDirectories(dir); } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    private FileChannel channel(String n) throws IOException {
        FileChannel c = open.get(n);
        if (c == null) open.put(n, c = FileChannel.open(dir.resolve(n), CREATE, WRITE, APPEND));
        return c;
    }

    public byte[] read(String n) {
        try { return Files.readAllBytes(dir.resolve(n)); } catch (NoSuchFileException e) { return null; } catch (IOException e) { throw new UncheckedIOException(e); }
    }
    public void append(String n, byte[] d) {
        try { ByteBuffer b = ByteBuffer.wrap(d); while (b.hasRemaining()) channel(n).write(b); } catch (IOException e) { throw new UncheckedIOException(e); }
    }
    public void sync(String n) {
        try { channel(n).force(false); } catch (IOException e) { throw new UncheckedIOException(e); }
    }
    public void replace(String n, byte[] d) {
        try {
            FileChannel old = open.remove(n);
            if (old != null) old.close();
            Path tmp = dir.resolve(n + ".tmp");
            try (FileChannel c = FileChannel.open(tmp, CREATE, WRITE, TRUNCATE_EXISTING)) { ByteBuffer b = ByteBuffer.wrap(d); while (b.hasRemaining()) c.write(b); c.force(true); }
            Files.move(tmp, dir.resolve(n), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            // 이름이 바뀐 것까지 디스크에 남긴다. 윈도우는 폴더를 열 수 없어 건너뛴다
            try (FileChannel c = FileChannel.open(dir, READ)) { c.force(true); } catch (IOException ignored) {}
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }
    public void delete(String n) {
        try { FileChannel c = open.remove(n); if (c != null) c.close(); Files.deleteIfExists(dir.resolve(n)); } catch (IOException e) { throw new UncheckedIOException(e); }
    }
    public List<String> list() {
        try (var s = Files.list(dir)) { return s.map(p -> p.getFileName().toString()).filter(f -> !f.endsWith(".tmp")).sorted().toList(); } catch (IOException e) { throw new UncheckedIOException(e); }
    }
}
