package dev.rewind.node;

/** 서버의 디스크. 시험에서는 가짜 디스크로 바꿔, 확정 저장하기 전에 꺼지면 내용이 사라지게 한다. */
public interface Disk {
    /** 없으면 null */
    byte[] read(String name);
    /** 끝에 붙인다. sync 전에는 꺼지면 사라질 수 있다. */
    void append(String name, byte[] data);
    void sync(String name);
    /** 통째로 바꾼다. 돌아왔으면 저장이 끝난 것이고, 도중에 꺼지면 옛 내용이나 새 내용 중 하나다. */
    void replace(String name, byte[] data);
    void delete(String name);
    java.util.List<String> list();
}
