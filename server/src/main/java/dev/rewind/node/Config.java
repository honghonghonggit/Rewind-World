package dev.rewind.node;

/** 모든 서버가 똑같이 가져야 하는 설정 */
public record Config(int servers, long seed, int world, int region, int copies,
                     /** 1틱이 몇 ms인가 */ int tickMs,
                     /** 고칠 수 있는 과거의 길이(틱) */ int window,
                     /** 굳히는 간격(틱) */ int foldEvery,
                     /** 처음 켤 때 이미 지나 있는 틱 */ int start,
                     /** 옆 구역보다 앞서갈 수 있는 틱 */ int ahead,
                     /** 이만큼 소식이 없으면 죽은 것으로 본다(ms) */ int deadAfter) {
    public int regions() { return world / region * (world / region); }

    public byte[] save() {
        return new dev.rewind.net.Buf().num(servers).num(seed).num(world).num(region).num(copies).num(tickMs).num(window).num(foldEvery).num(start).num(ahead).num(deadAfter).done();
    }
    public static Config of(byte[] d) {
        var b = new dev.rewind.net.Buf(d);
        return new Config(b.i32(), b.num(), b.i32(), b.i32(), b.i32(), b.i32(), b.i32(), b.i32(), b.i32(), b.i32(), b.i32());
    }

    public static final int DAY = dev.rewind.world.Rules.DAY;

    public static Config demo(int servers) {
        return new Config(servers, 7, 256, 64, 2, 200, 20 * DAY, DAY, 25 * DAY, 48, 500);
    }
}
