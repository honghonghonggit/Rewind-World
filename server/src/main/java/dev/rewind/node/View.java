package dev.rewind.node;

import dev.rewind.net.Buf;
import dev.rewind.region.Region;

/** 화면이 구역에 묻는 것에 답한다. */
final class View {
    private View() {}
    static byte[] answer(Region r, int region, long version, Buf ask) { return new byte[0]; }
}
