/** 서버가 보내는 바이트를 읽고 쓰는 도구. 서버의 Buf.java와 짝이다. */
export class Reader {
  at = 0;
  private view: DataView;
  constructor(public a: Uint8Array) { this.view = new DataView(a.buffer, a.byteOffset, a.byteLength); }
  u8() { return this.a[this.at++]; }
  bool() { return this.u8() !== 0; }
  num() {
    let v = 0, m = 1;
    for (;;) { const b = this.a[this.at++]; v += (b & 127) * m; if (b < 128) return v - 1; m *= 128; }
  }
  /** 64비트를 아래 32비트와 위 32비트로 나눠 읽는다. */
  lo = 0; hi = 0;
  i64() { this.lo = this.view.getUint32(this.at, true); this.hi = this.view.getUint32(this.at + 4, true); this.at += 8; }
  raw(n: number) { this.at += n; return this.a.subarray(this.at - n, this.at); }
}

export class Writer {
  b: number[] = [];
  u8(v: number) { this.b.push(v & 255); return this; }
  num(v: number) { v++; while (v >= 128) { this.b.push(v % 128 | 128); v = Math.floor(v / 128); } this.b.push(v); return this; }
  i64(lo: number, hi: number) { for (const w of [lo, hi]) for (let i = 0; i < 4; i++) this.b.push(w >>> i * 8 & 255); return this; }
}

export interface Status {
  now?: number; settled: number; version: number; settledVersion: number; horizon: number; base: number; leader: number; term: number; commit: number;
  assign: number[][]; trusted: number[][];
  servers: { up: boolean; back: number; events: number; executed: number; regions: number }[];
  kills: number; acked: number; lost: number; stop: number; viewers: number; up: number;
}

export const VIEW = 1, EDIT = 2, CANCEL = 3, HISTORY = 4, KILL = 5, VERIFY = 7, FIND = 8, FOUND = 9, STOP = 10;

export class Net {
  private ws?: WebSocket;
  private rid = 0;
  private waits = new Map<number, (r: Reader | null) => void>();
  onStatus: (s: Status) => void = () => {};
  open = false;

  constructor() { this.connect(); }

  private connect() {
    const ws = this.ws = new WebSocket(`${location.protocol === 'https:' ? 'wss' : 'ws'}://${location.host}/ws`);
    ws.binaryType = 'arraybuffer';
    ws.onopen = () => { this.open = true; };
    ws.onmessage = e => {
      if (typeof e.data === 'string') { this.onStatus(JSON.parse(e.data)); return; }
      const r = new Reader(new Uint8Array(e.data)), id = r.num(), n = r.num();
      const f = this.waits.get(id);
      this.waits.delete(id);
      f?.(n > 0 ? new Reader(r.raw(n)) : null);
    };
    ws.onclose = () => {
      this.open = false;
      for (const f of this.waits.values()) f(null);
      this.waits.clear();
      setTimeout(() => this.connect(), 700);
    };
  }

  /** 답이 없거나 거절이면 null */
  call(kind: number, body: Writer = new Writer(), timeout = 12000): Promise<Reader | null> {
    return new Promise(done => {
      if (!this.open) { setTimeout(() => done(null), 300); return; }
      const id = ++this.rid;
      this.waits.set(id, done);
      setTimeout(() => { if (this.waits.delete(id)) done(null); }, timeout);
      this.ws!.send(new Uint8Array([...new Writer().num(id).u8(kind).b, ...body.b]));
    });
  }
}
