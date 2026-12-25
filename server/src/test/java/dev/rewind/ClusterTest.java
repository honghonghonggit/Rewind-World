package dev.rewind;

import dev.rewind.node.Node;
import dev.rewind.raft.Raft;
import dev.rewind.sim.Trial;
import org.junit.jupiter.api.Test;

import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.*;

/** 가상 시계 위에서 서버 5대를 죽이고 멈추고 끊는다. 판이 많은 시험은 docs/RUN.md의 명령으로 따로 돌린다. */
class ClusterTest {
    @Test void 서버를_죽여도_세계와_수정이_남는다() {
        LongStream.rangeClosed(1, 60).parallel().forEach(s -> assertNull(new Trial(s).run().failure, "시드 " + s));
    }

    @Test void 같은_시드는_같은_판이다() {
        Trial a = new Trial(77).run(), b = new Trial(77).run();
        assertEquals(a.kills, b.kills);
        assertEquals(a.acked, b.acked);
        assertEquals(a.midChecks, b.midChecks);
    }

    /** 시험이 잘못을 정말 잡는지: 디스크에 쓰기 전에 답하게 망가뜨리면 실패가 나와야 한다. */
    @Test void 안전장치를_끄면_시험이_잡아낸다() {
        try {
            Node.sabotage("sync");
            assertTrue(LongStream.rangeClosed(1, 40).parallel().anyMatch(s -> new Trial(s).run().failure != null));
        } finally { Raft.syncBeforeAck = true; }
    }
}
