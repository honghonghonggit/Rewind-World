import { Net, Reader, VIEW, Writer } from './net';

export const EMPTY = 0, TREE = 1, HOUSE = 2, FIELD = 3, CENTER = 4, FIRE = 5, ASH = 6, ROCK = 7;
export const RESIDENT = 0, SEED = 2, EMBER = 5, STORM = 6;

export interface Info { size: number; region: number; tickMs: number; day: number; window: number; servers: number; ground: Uint8Array; sites: number[] }
export interface Change { pos: number; t: number; lo: number; hi: number }
export interface Trip { idLo: number; idHi: number; type: number; site: number; job: number; carry: number; born: number; t0: number; p0: number; t1: number; p1: number }
export interface Span { t1: number; t2: number; version: number; changes: Change[]; trips: Trip[] }

export async function loadInfo(): Promise<Info> {
  const r = new Reader(new Uint8Array(await (await fetch('/terrain')).arrayBuffer()));
  const size = r.num(), region = r.num(), tickMs = r.num(), day = r.num(), window = r.num(), servers = r.num();
  const ground = r.raw(size * size), sites: number[] = [];
  for (let n = r.num(); n-- > 0;) sites.push(r.num());
  return { size, region, tickMs, day, window, servers, ground, sites };
}

/** 어느 한 순간의 칸 전체 */
export class Tiles {
  lo: Uint32Array; hi: Uint32Array;
  constructor(public n: number) { this.lo = new Uint32Array(n); this.hi = new Uint32Array(n); }
  clone() { const t = new Tiles(this.n); t.lo.set(this.lo); t.hi.set(this.hi); return t; }
  set(c: Change) { this.lo[c.pos] = c.lo; this.hi[c.pos] = c.hi; }
  kind(p: number) { return this.lo[p] & 15; }
  born(p: number) { return this.lo[p] >>> 4; }
  site(p: number) { return this.hi[p] & 0xfff; }
  wood(p: number) { return (this.lo[p] >>> 28 | this.hi[p] << 4) & 511; }
  food(p: number) { return this.hi[p] >>> 5 & 1023; }
  houses(p: number) { return this.hi[p] >>> 15 & 31; }
  fields(p: number) { return this.hi[p] >>> 20 & 31; }
  pop(p: number) { return this.hi[p] >>> 25 & 127; }
}

export interface Loaded { base: Tiles | null; span: Span }

/** 모든 구역에 같은 구간을 물어 하나로 합친다. 하나라도 못 받으면 null */
export async function loadSpan(net: Net, info: Info, t1: number, t2: number, whole: boolean, people: boolean): Promise<Loaded | null> {
  const grid = info.size / info.region, asks: Promise<Reader | null>[] = [];
  for (let r = 0; r < grid * grid; r++) asks.push(net.call(VIEW, new Writer().num(r).u8(0).num(t1).num(t2).u8(whole ? 1 : 0).u8(people ? 1 : 0)));
  const base = whole ? new Tiles(info.size * info.size) : null;
  const span: Span = { t1, t2, version: -1, changes: [], trips: [] };
  for (const r of await Promise.all(asks)) {
    if (!r) return null;
    r.num();
    const version = r.num();
    // 구역마다 다른 판을 답했으면 고치기 전과 뒤가 섞인 세계가 된다
    if (whole && span.version >= 0 && span.version !== version) return null;
    span.version = version;
    r.num(); r.num();
    if (r.bool()) for (let n = r.num(); n-- > 0;) { const p = r.num(); r.i64(); base!.lo[p] = r.lo; base!.hi[p] = r.hi; }
    for (let n = r.num(); n-- > 0;) { const pos = r.num(), t = r.num(); r.i64(); span.changes.push({ pos, t, lo: r.lo, hi: r.hi }); }
    for (let n = r.num(); n-- > 0;) {
      r.i64();
      const idLo = r.lo, idHi = r.hi, type = r.u8();
      r.i64();
      const s = r.lo;
      span.trips.push({ idLo, idHi, type, site: s & 4095, job: s >>> 12 & 7, carry: s >>> 15 & 7, born: r.num(), t0: r.num(), p0: r.num(), t1: r.num(), p1: r.num() });
    }
  }
  span.changes.sort((a, b) => a.t - b.t);
  return { base, span };
}

export interface Count { people: number; houses: number; trees: number; villages: number; fields: number }
export function count(t: Tiles, trips: Trip[]): Count {
  const c = { people: 0, houses: 0, trees: 0, villages: 0, fields: 0 };
  for (let p = 0; p < t.n; p++) {
    const k = t.lo[p] & 15;
    if (k === TREE) c.trees++; else if (k === HOUSE) c.houses++; else if (k === FIELD) c.fields++; else if (k === CENTER && t.pop(p) > 0) c.villages++;
  }
  for (const v of trips) if (v.type === RESIDENT) c.people++;
  return c;
}

export function people(trips: Trip[]): Set<string> {
  const s = new Set<string>();
  for (const v of trips) if (v.type === RESIDENT) s.add(v.idHi + ':' + v.idLo);
  return s;
}
