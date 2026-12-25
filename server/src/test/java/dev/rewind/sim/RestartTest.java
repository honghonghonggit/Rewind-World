package dev.rewind.sim;

import dev.rewind.world.Rules;
import dev.rewind.world.Terrain;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RestartTest {
    /** 아무도 고치지 않은 채 오래 돈 세계를 모두 껐다 켠다. 시간이 처음 켠 때나 굳힌 때로 돌아가면 고칠 수 있는 과거가 사라진다. */
    @Test void 모두_껐다_켜도_마을의_시간이_이어진다() {
        var cfg = Trial.SMALL;
        World w = new World(cfg, new Rules(new Terrain(cfg.seed(), cfg.world())), 5);
        w.run(12_000_000);
        int before = w.m[0].node.nowTick;
        assertTrue(before > cfg.start() + 400);
        for (int i = 0; i < cfg.servers(); i++) w.kill(i);
        for (int i = 0; i < cfg.servers(); i++) w.boot(i);
        for (var x : w.m) assertTrue(x.node.nowTick >= before - 60, "켠 직후 " + x.node.nowTick + ", 끄기 전 " + before);
        w.run(20_000_000);
        for (var x : w.m) assertTrue(x.node.settled > before, "확정 " + x.node.settled + ", 끄기 전 " + before);
    }
}
