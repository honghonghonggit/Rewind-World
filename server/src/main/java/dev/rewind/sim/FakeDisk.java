package dev.rewind.sim;

import dev.rewind.node.Disk;

import java.util.*;

/** 확정 저장(sync) 전에 꺼지면 뒤가 잘리는 디스크. 잘린 자리는 글자 중간일 수도 있다. */
final class FakeDisk implements Disk {
    private static final class File { byte[] data = {}; int synced; }
    private final TreeMap<String, File> files = new TreeMap<>();

    public byte[] read(String n) { File f = files.get(n); return f == null ? null : f.data.clone(); }
    public void append(String n, byte[] d) {
        File f = files.computeIfAbsent(n, k -> new File());
        int o = f.data.length;
        f.data = Arrays.copyOf(f.data, o + d.length);
        System.arraycopy(d, 0, f.data, o, d.length);
    }
    public void sync(String n) { File f = files.get(n); if (f != null) f.synced = f.data.length; }
    public void replace(String n, byte[] d) { File f = new File(); f.data = d.clone(); f.synced = d.length; files.put(n, f); }
    public void delete(String n) { files.remove(n); }
    public List<String> list() { return new ArrayList<>(files.keySet()); }

    void crash(Random r) {
        for (File f : files.values()) if (f.synced < f.data.length) f.data = Arrays.copyOf(f.data, f.synced + r.nextInt(f.data.length - f.synced + 1));
        for (File f : files.values()) f.synced = f.data.length;
    }
    void wipe() { files.clear(); }
}
