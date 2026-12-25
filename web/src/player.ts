import { Net } from './net';
import { Change, Info, loadSpan, Span, Tiles, Trip } from './world';

/** 세계를 시간 순서로 보여 준다. 앞으로 볼 구간을 미리 받아 두고, 받은 변화를 때가 되면 칸에 적는다. */
export class Player {
  tiles: Tiles;
  /** 지금 보고 있는 틱(소수) */
  head = -1;
  playing = true;
  live = true;
  speed = 1;
  busy = false;
  onChange: (c: Change, before: number) => void = () => {};
  onReset: () => void = () => {};
  private spans: Span[] = [];
  private end = -1;
  private next = 0;
  private gen = 0;
  private loading = false;
  private wanted = -1;

  constructor(private net: Net, private info: Info, private settled: () => number) { this.tiles = new Tiles(info.size * info.size); }

  get tick() { return Math.floor(this.head); }
  /** 지금 길 위에 있는 행위자 */
  get trips(): Trip[] { return this.spans[0]?.trips ?? []; }

  /** 그 순간으로 옮긴다. 끌고 있는 동안에는 마지막으로 원한 곳만 받는다. */
  async seek(t: number): Promise<void> {
    this.wanted = Math.max(0, Math.floor(t));
    if (this.busy) return;
    this.busy = true;
    while (this.wanted >= 0) {
      const at = this.wanted;
      this.wanted = -1;
      this.gen++;
      const l = await loadSpan(this.net, this.info, at, Math.min(at + 10, Math.max(at, this.settled())), true, true);
      if (!l) { if (this.wanted < 0) { await new Promise(r => setTimeout(r, 250)); this.wanted = this.live ? Math.max(0, this.settled() - 8) : at; } continue; }
      this.show(l.base!, at, [l.span]);
    }
    this.busy = false;
  }

  /** 준비된 그림으로 바로 바꾼다. */
  show(t: Tiles, at: number, spans: Span[]) {
    this.gen++;
    this.tiles = t; this.head = at; this.spans = spans; this.next = 0;
    this.end = spans.length ? spans[spans.length - 1].t2 : at;
    this.loading = false;
    this.onReset();
  }

  private async fetch() {
    const top = this.settled(), step = this.speed > 4 ? 60 : this.speed > 1 ? 30 : 10, t2 = Math.min(this.end + step, top);
    if (this.loading || this.busy || this.end - this.head > step * 1.5 || t2 <= this.end || (this.live && t2 - this.end < 5)) return;
    this.loading = true;
    const g = this.gen, l = await loadSpan(this.net, this.info, this.end, t2, false, true);
    if (g !== this.gen) return;
    if (l) { this.spans.push(l.span); this.end = t2; } else await new Promise(r => setTimeout(r, 200));
    if (g === this.gen) this.loading = false;
  }

  frame(ms: number) {
    if (this.busy || this.head < 0) return;
    if (this.live || this.playing) this.fetch();
    if (!this.playing) return;
    const lag = this.settled() - this.head;
    let rate = this.speed;
    if (this.live) {
      if (lag > 90) { this.seek(this.settled() - 8); return; }
      rate = lag > 26 ? 1.6 : lag > 18 ? 1.12 : lag < 9 ? .9 : 1;
    } else if (lag < 14) { this.live = true; this.speed = 1; }
    this.head = Math.min(this.end, this.head + ms / this.info.tickMs * rate);
    while (this.spans.length) {
      const s = this.spans[0];
      while (this.next < s.changes.length && s.changes[this.next].t <= this.head) {
        const c = s.changes[this.next++], before = this.tiles.kind(c.pos);
        this.tiles.set(c);
        this.onChange(c, before);
      }
      if (this.head >= s.t2 && this.spans.length > 1) { this.spans.shift(); this.next = 0; } else break;
    }
  }
}
