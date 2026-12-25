import { paintGround } from './ground';
import { S, Sprite } from './sprites';
import { ASH, CENTER, EMBER, EMPTY, FIELD, FIRE, HOUSE, Info, RESIDENT, ROCK, SEED, STORM, Tiles, TREE, Trip } from './world';

export const COLORS = ['#e8663c', '#2f8fb3', '#6a9a3b', '#a45fb0', '#d9a21b', '#d0567d', '#4a69bd', '#7d8a94'];
const ZOOMS = [3, 4, 5.5, 8, 12, 16, 24, 32, 48], FAR = 8;

export interface Ghost { pos: number; ok: boolean; sprite: Sprite | null }
export interface Frame {
  tiles: Tiles; trips: Trip[]; head: number;
  /** 낮밤을 그릴까. 빨리 감을 때는 번쩍이지 않게 한낮으로 고정한다. */
  dayNight: boolean;
  /** 고치기 전과 달라진 칸 */
  diff: Set<number> | null;
  glow: Map<number, number>;
  owners: number[][] | null; up: boolean[];
  ghost: Ghost | null; picked: number; pins: { pos: number; tick: number }[];
}

export class Scene {
  cx: number; cy: number; z = 24;
  private goal = 24;
  private anchor: [number, number, number, number] | null = null;
  private g: CanvasRenderingContext2D;
  private ground: HTMLCanvasElement[];
  private layers: { c: HTMLCanvasElement; g: CanvasRenderingContext2D; dirty: boolean }[] = [];
  private turn = 0;
  private light: HTMLCanvasElement;
  private w = 0; private h = 0; private dpr = 1;

  constructor(private canvas: HTMLCanvasElement, private info: Info) {
    this.g = canvas.getContext('2d', { alpha: false })!;
    this.ground = paintGround(info);
    this.cx = this.cy = info.size / 2;
    const px = info.region * FAR, n = (info.size / info.region) ** 2;
    for (let i = 0; i < n; i++) {
      const c = document.createElement('canvas');
      c.width = px; c.height = px + 16;
      this.layers.push({ c, g: c.getContext('2d')!, dirty: true });
    }
    const l = this.light = document.createElement('canvas');
    l.width = l.height = 64;
    const q = l.getContext('2d')!, r = q.createRadialGradient(32, 32, 1, 32, 32, 32);
    r.addColorStop(0, 'rgba(255,196,96,.62)'); r.addColorStop(.35, 'rgba(255,170,70,.26)'); r.addColorStop(1, 'rgba(255,150,50,0)');
    q.fillStyle = r; q.fillRect(0, 0, 64, 64);
    this.resize();
    new ResizeObserver(() => this.resize()).observe(canvas);
  }

  private resize() {
    this.dpr = Math.min(2, devicePixelRatio || 1);
    this.w = this.canvas.clientWidth; this.h = this.canvas.clientHeight;
    this.canvas.width = Math.round(this.w * this.dpr); this.canvas.height = Math.round(this.h * this.dpr);
  }

  dirty(pos: number) {
    const { size, region } = this.info, x = pos % size, y = pos / size | 0, n = size / region, a = (y / region | 0) * n + (x / region | 0);
    this.layers[a].dirty = true;
  }
  dirtyAll() { for (const l of this.layers) l.dirty = true; }

  tileAt(px: number, py: number) {
    const x = Math.floor((px - this.w / 2) / this.z + this.cx), y = Math.floor((py - this.h / 2) / this.z + this.cy);
    return x < 0 || y < 0 || x >= this.info.size || y >= this.info.size ? -1 : y * this.info.size + x;
  }
  pan(dx: number, dy: number) { this.target = null; this.cx -= dx / this.z; this.cy -= dy / this.z; this.clamp(); }
  zoom(dir: number, px = this.w / 2, py = this.h / 2) {
    let i = 0;
    for (let k = 0; k < ZOOMS.length; k++) if (Math.abs(ZOOMS[k] - this.goal) < Math.abs(ZOOMS[i] - this.goal)) i = k;
    this.setZoom(ZOOMS[Math.max(0, Math.min(ZOOMS.length - 1, i + dir))], px, py);
  }
  setZoom(z: number, px = this.w / 2, py = this.h / 2) {
    this.target = null;
    this.goal = Math.max(z, Math.min(this.w, this.h) / this.info.size * .9);
    this.anchor = [px, py, (px - this.w / 2) / this.z + this.cx, (py - this.h / 2) / this.z + this.cy];
  }
  go(pos: number, z?: number) { this.target = null; this.cx = pos % this.info.size + .5; this.cy = (pos / this.info.size | 0) + .5; if (z) { this.z = this.goal = z; this.anchor = null; } this.clamp(); }
  /** 카메라가 부드럽게 갈 곳. 비어 있으면 손으로 움직이는 중 */
  private target: { x: number; y: number; z: number } | null = null;
  /** 칸들이 한눈에 들어오게 천천히 옮긴다. 멀리 떨어진 몇 칸 때문에 너무 작아지지 않도록 양 끝 3%는 뺀다. */
  fit(list: Iterable<number>, center: number) {
    const xs: number[] = [], ys: number[] = [];
    for (const p of list) { xs.push(p % this.info.size); ys.push(p / this.info.size | 0); }
    xs.sort((a, b) => a - b); ys.sort((a, b) => a - b);
    const cut = Math.floor(xs.length * .03), px = center % this.info.size, py = center / this.info.size | 0;
    const a = Math.min(px, xs[cut] ?? px), c = Math.max(px, xs[xs.length - 1 - cut] ?? px), b = Math.min(py, ys[cut] ?? py), d = Math.max(py, ys[ys.length - 1 - cut] ?? py);
    const wide = this.w > 820, z = Math.min((this.w - (wide ? 720 : 30)) / (c - a + 12), (this.h - (wide ? 260 : 420)) / (d - b + 12), 28);
    this.target = { x: (a + c) / 2 + .5, y: (b + d) / 2 + .5, z: Math.max(z, Math.min(this.w, this.h) / this.info.size * .9) };
    this.goal = this.target.z; this.anchor = null;
  }
  view() { return { x: this.cx, y: this.cy, z: this.goal }; }
  glide(v: { x: number; y: number; z: number }) { this.target = v; this.goal = v.z; this.anchor = null; }
  private clamp() {
    const s = this.info.size, hw = Math.min(s / 2, this.w / 2 / this.z - 8), hh = Math.min(s / 2, this.h / 2 / this.z - 8);
    this.cx = Math.max(hw, Math.min(s - hw, this.cx)); this.cy = Math.max(hh, Math.min(s - hh, this.cy));
  }
  screen(pos: number): [number, number] { return [(pos % this.info.size + .5 - this.cx) * this.z + this.w / 2, ((pos / this.info.size | 0) + .5 - this.cy) * this.z + this.h / 2]; }

  /** 칸 하나에 놓인 것. 키 큰 그림은 위 칸으로 넘친다. */
  private put(g: CanvasRenderingContext2D, t: Tiles, p: number, x: number, y: number, z: number, now: number, lit: boolean) {
    const k = t.lo[p] & 15, u = z / 16;
    let s: Sprite | null = null;
    if (k === TREE) {
      const age = now - t.born(p);
      s = age < 120 ? S.sprout : age < 480 ? S.young : S.trees[(p * 7 + (p >> 5)) % 4];
    } else if (k === HOUSE) s = S.houses[t.site(p) % S.houses.length][lit && p % 5 ? 1 : 0];
    else if (k === FIELD) { const age = now - t.born(p); s = S.fields[age < 90 ? 0 : age < 240 ? 1 : 2]; }
    else if (k === FIRE) s = S.fire[now + p & 1];
    else if (k === ASH) s = S.ash;
    else if (k === ROCK) s = S.rock;
    else if (k === CENTER) {
      s = t.pop(p) > 0 ? S.hall[lit ? 1 : 0] : S.empty;
      g.drawImage(s, x - 12 * u, y - 16 * u, 40 * u, 40 * u);
      return;
    }
    if (s) g.drawImage(s, x, y + z - s.height * u, z, s.height * u);
  }

  private paintLayer(i: number, t: Tiles, now: number) {
    const { size, region } = this.info, l = this.layers[i], n = size / region, ox = i % n * region, oy = (i / n | 0) * region;
    l.dirty = false;
    l.g.clearRect(0, 0, l.c.width, l.c.height);
    l.g.imageSmoothingEnabled = true;
    for (let y = 0; y < region; y++) for (let x = 0; x < region; x++) {
      const p = (oy + y) * size + ox + x;
      if ((t.lo[p] & 15) !== EMPTY) this.put(l.g, t, p, x * FAR, y * FAR + 16, FAR, now, false);
    }
  }

  draw(f: Frame, ms: number) {
    if (this.target) {
      const q = this.target, k = 1 - Math.exp(-ms / 260);
      this.z *= Math.pow(q.z / this.z, k); this.cx += (q.x - this.cx) * k; this.cy += (q.y - this.cy) * k;
      if (Math.abs(this.z / q.z - 1) < .004 && Math.hypot(this.cx - q.x, this.cy - q.y) * this.z < 1) { this.z = q.z; this.cx = q.x; this.cy = q.y; this.target = null; }
      this.clamp();
    } else if (Math.abs(this.z - this.goal) > .01) {
      this.z += (this.goal - this.z) * Math.min(1, ms / 70);
      if (Math.abs(this.z - this.goal) < this.goal * .01) this.z = this.goal;
      if (this.anchor) { const [px, py, wx, wy] = this.anchor; this.cx = wx - (px - this.w / 2) / this.z; this.cy = wy - (py - this.h / 2) / this.z; }
      this.clamp();
    }
    const { g, z, w, h } = this, { size, region } = this.info, n = size / region, now = Math.floor(f.head), t = f.tiles;
    const ox = Math.round((w / 2 - this.cx * z) * this.dpr) / this.dpr, oy = Math.round((h / 2 - this.cy * z) * this.dpr) / this.dpr;
    g.setTransform(this.dpr, 0, 0, this.dpr, 0, 0);
    g.imageSmoothingEnabled = false;
    g.fillStyle = '#3a7794'; g.fillRect(0, 0, w, h);
    const rz = region * z;
    for (let i = 0; i < this.ground.length; i++) {
      const x = ox + i % n * rz, y = oy + (i / n | 0) * rz;
      if (x < w && y < h && x + rz > 0 && y + rz > 0) g.drawImage(this.ground[i], x, y, rz + .5, rz + .5);
    }
    const x0 = Math.max(0, Math.floor(-ox / z) - 2), x1 = Math.min(size - 1, Math.ceil((w - ox) / z) + 1), y0 = Math.max(0, Math.floor(-oy / z) - 1), y1 = Math.min(size - 1, Math.ceil((h - oy) / z) + 2);
    const hour = f.dayNight ? f.head % 240 / 10 : 12, dark = night(hour), lit = dark > .35;

    // 사람은 줄마다 모아 두었다가 그 줄의 나무, 집과 함께 그려야 앞뒤가 맞는다
    const rows: { x: number; y: number; s: Sprite }[][] = [];
    const air: { type: number; x: number; y: number; k: number }[] = [];
    const ph = Math.max(4.5, z * .82), pw = ph * 12 / 14;
    for (const v of f.trips) {
      if (v.t0 > f.head || v.t1 < f.head) continue;
      const ax = v.p0 % size, ay = v.p0 / size | 0, bx = v.p1 % size, by = v.p1 / size | 0;
      const len = v.type === RESIDENT ? Math.max(1, Math.max(Math.abs(ax - bx), Math.abs(ay - by)) * 2) : v.t1 - v.t0;
      const k = Math.max(0, Math.min(1, 1 - (v.t1 - f.head) / len));
      const x = ax + (bx - ax) * k, y = ay + (by - ay) * k;
      if (v.type !== RESIDENT) { air.push({ type: v.type, x, y, k }); continue; }
      if (v.p0 === v.p1 && (v.job === 7 || v.job === 2)) continue; // 회관 안에서 쉬는 중
      if (x < x0 - 1 || x > x1 + 1 || y < y0 - 1 || y > y1 + 1) continue;
      const o = ((v.idLo >>> 8 & 7) - 3.5) / 14, look = S.people[(v.idLo >>> 3) % S.people.length];
      (rows[Math.floor(y)] ??= []).push({ x: x + .5 + o, y: y + .95, s: look[v.carry === 1 ? 1 : v.carry === 2 || v.carry === 5 ? 2 : 0][k > 0 && k < 1 ? Math.floor(f.head * 1.3 + v.idLo % 5) & 1 : 0] });
    }
    const person = (r: { x: number; y: number; s: Sprite }) => g.drawImage(r.s, ox + r.x * z - pw / 2, oy + r.y * z - ph, pw, ph);

    if (z >= 12) {
      for (let y = y0; y <= y1; y++) {
        for (let x = x0; x <= x1; x++) { const p = y * size + x, k = t.lo[p] & 15; if (k === FIELD || k === ASH) this.put(g, t, p, ox + x * z, oy + y * z, z, now, lit); }
      }
      for (let y = y0; y <= y1; y++) {
        for (let x = x0; x <= x1; x++) { const p = y * size + x, k = t.lo[p] & 15; if (k !== EMPTY && k !== FIELD && k !== ASH) this.put(g, t, p, ox + x * z, oy + y * z, z, now, lit); }
        rows[y]?.forEach(person);
      }
    } else {
      let budget = 4;
      // 늘 앞 구역만 새로 그리지 않도록 시작하는 구역을 돌린다
      const m = this.layers.length, from = this.turn;
      for (let j = 0; j < m; j++) {
        const i = (from + j) % m;
        const x = ox + i % n * rz, y = oy + (i / n | 0) * rz, l = this.layers[i];
        if (x >= w || y >= h || x + rz <= 0 || y + rz <= 0) continue;
        if (l.dirty && budget > 0) { this.paintLayer(i, t, now); budget--; this.turn = i + 1; }
        g.drawImage(l.c, x, y - 2 * z, rz, l.c.height / FAR * z);
      }
      for (const r of rows) r?.forEach(person);
    }

    // 씨앗과 불똥
    for (const a of air) {
      if (a.type === STORM) continue;
      const up = Math.sin(a.k * Math.PI) * 1.2;
      g.fillStyle = a.type === SEED ? '#fff6d8' : '#ffb13d';
      const r = Math.max(2, z / 9);
      if (a.type === SEED || a.type === EMBER) g.fillRect(ox + (a.x + .5) * z, oy + (a.y + .5 - up) * z, r, r);
    }

    if (dark > 0) {
      g.globalCompositeOperation = 'multiply';
      g.fillStyle = mix([255, 255, 255], hour > 12 && hour < 19 ? [246, 190, 150] : [132, 142, 200], hour > 12 && hour < 19 ? dark * .8 : dark);
      g.fillRect(0, 0, w, h);
      g.globalCompositeOperation = 'lighter';
      g.globalAlpha = Math.min(1, dark * 1.1);
      const e = Math.max(14, z * 3.6);
      if (lit) for (let y = y0; y <= y1; y++) for (let x = x0; x <= x1; x++) {
        const p = y * size + x, k = t.lo[p] & 15;
        if (k === FIRE || k === HOUSE && p % 5 && (z >= 8 || p % 3 === 0) || k === CENTER && t.pop(p) > 0) g.drawImage(this.light, ox + (x + .5) * z - e / 2, oy + (y + .5) * z - e / 2, e, e);
      }
      g.globalAlpha = 1;
      g.globalCompositeOperation = 'source-over';
    }

    for (const a of air) if (a.type === STORM) { const s = 11 * z; g.globalAlpha = .8; g.imageSmoothingEnabled = true; g.drawImage(S.cloud, ox + (a.x + .5) * z - s / 2, oy + (a.y + .5) * z - s * .42, s, s * .6); g.globalAlpha = 1; g.imageSmoothingEnabled = false; }

    if (f.diff && f.diff.size) {
      const beat = .5 + .18 * Math.sin(performance.now() / 260);
      // 멀리서 보면 한 칸이 몇 픽셀뿐이라 묻힌다. 땅을 어둡게 하고 칸을 키워 어디까지 퍼졌는지 보이게 한다
      const far = Math.max(0, Math.min(1, (13 - z) / 5));
      if (far > 0) { g.fillStyle = `rgba(20,24,44,${.56 * far * Math.min(1, f.diff.size / 80)})`; g.fillRect(0, 0, w, h); }
      g.fillStyle = z >= 12 ? `rgba(255,208,40,${beat * .55})` : `rgba(255,214,64,${beat + .4})`;
      const m = Math.max(0, (4 - z) / 2);
      for (const p of f.diff) { const x = ox + p % size * z, y = oy + (p / size | 0) * z; if (x > -z && y > -z && x < w && y < h) g.fillRect(x - m, y - m, z + 2 * m, z + 2 * m); }
      if (z >= 12) { g.strokeStyle = `rgba(214,120,10,${beat + .3})`; g.lineWidth = Math.max(1, z / 16); g.beginPath(); for (const p of f.diff) { const X = p % size, Y = p / size | 0, x = ox + X * z, y = oy + Y * z; if (!f.diff.has(p - 1)) { g.moveTo(x, y); g.lineTo(x, y + z); } if (!f.diff.has(p + 1)) { g.moveTo(x + z, y); g.lineTo(x + z, y + z); } if (!f.diff.has(p - size)) { g.moveTo(x, y); g.lineTo(x + z, y); } if (!f.diff.has(p + size)) { g.moveTo(x, y + z); g.lineTo(x + z, y + z); } } g.stroke(); }
    }
    for (const [p, a] of f.glow) {
      const [x, y] = [ox + (p % size + .5) * z, oy + ((p / size | 0) + .5) * z], r = z * (.5 + (1 - a) * 1.4) + 4;
      g.strokeStyle = `rgba(255,246,200,${a})`; g.lineWidth = 2.5; g.beginPath(); g.arc(x, y, r, 0, 7); g.stroke();
    }

    if (f.owners) for (let i = 0; i < this.ground.length; i++) {
      const x = ox + i % n * rz, y = oy + (i / n | 0) * rz, own = f.owners[i] ?? [];
      if (x >= w || y >= h || x + rz <= 0 || y + rz <= 0) continue;
      g.globalAlpha = .3;
      g.fillStyle = own.length ? COLORS[own[0]] : '#222'; g.fillRect(x, y, rz, rz);
      g.globalAlpha = 1;
      g.strokeStyle = own.length ? COLORS[own[0]] : '#222'; g.lineWidth = 3; g.strokeRect(x + 2, y + 2, rz - 4, rz - 4);
      const vx = Math.max(x, 0), vy = Math.max(y, 0), mx = (vx + Math.min(x + rz, w)) / 2, my = (vy + Math.min(y + rz, h)) / 2;
      own.forEach((s, k) => {
        const bx = mx - own.length * 17 + k * 34 + 17;
        g.fillStyle = f.up[s] ? COLORS[s] : '#555'; g.beginPath(); g.arc(bx, my, 14, 0, 7); g.fill();
        g.lineWidth = 2; g.strokeStyle = '#fffaf0'; g.stroke();
        g.fillStyle = '#fff'; g.font = '800 14px Pretendard'; g.textAlign = 'center'; g.textBaseline = 'middle'; g.fillText(f.up[s] ? String(s + 1) : '×', bx, my + 1);
      });
    }

    for (const q of f.pins) {
      const x = ox + (q.pos % size + .5) * z, y = oy + (q.pos / size | 0) * z;
      if (x < -20 || y < -20 || x > w + 20 || y > h + 20) continue;
      g.fillStyle = '#e8663c'; g.strokeStyle = '#fffaf0'; g.lineWidth = 2;
      g.beginPath(); g.moveTo(x, y + 2); g.lineTo(x - 7, y - 9); g.arc(x, y - 13, 8, Math.PI * .85, Math.PI * .15); g.closePath(); g.fill(); g.stroke();
      g.fillStyle = '#fffaf0'; g.beginPath(); g.arc(x, y - 13, 3, 0, 7); g.fill();
    }
    if (f.picked >= 0) this.box(ox, oy, f.picked, '#fffaf0');
    if (f.ghost) {
      const { pos, ok, sprite } = f.ghost;
      if (sprite && ok) { g.globalAlpha = .75; g.drawImage(sprite, ox + pos % size * z, oy + ((pos / size | 0) + 1) * z - sprite.height * z / 16, z, sprite.height * z / 16); g.globalAlpha = 1; }
      this.box(ox, oy, pos, ok ? '#fffaf0' : '#e0483a');
    }
  }

  private box(ox: number, oy: number, p: number, col: string) {
    const { g, z } = this, x = ox + p % this.info.size * z, y = oy + (p / this.info.size | 0) * z;
    g.lineWidth = 5; g.strokeStyle = '#2b2a3388'; g.strokeRect(x, y, z, z);
    g.lineWidth = 2.5; g.strokeStyle = col; g.strokeRect(x, y, z, z);
  }

  /** 작은 전체 지도 */
  minimap(c: HTMLCanvasElement, f: Frame) {
    const g = c.getContext('2d')!, s = c.width, n = this.info.size / this.info.region, q = s / n, u = s / this.info.size;
    g.imageSmoothingEnabled = true;
    this.ground.forEach((v, i) => g.drawImage(v, i % n * q, (i / n | 0) * q, q, q));
    for (let p = 0; p < f.tiles.n; p++) {
      const k = f.tiles.lo[p] & 15;
      if (k === EMPTY) continue;
      g.fillStyle = k === TREE ? '#35713f' : k === HOUSE ? '#c8553d' : k === FIELD ? '#d7a93c' : k === FIRE ? '#ff7a1a' : k === CENTER ? '#fff' : '#666';
      const m = k === CENTER ? 3 : 1.2;
      g.fillRect(p % this.info.size * u - (m - 1) / 2, (p / this.info.size | 0) * u - (m - 1) / 2, m, m);
    }
    if (f.diff) { g.fillStyle = '#ffd640'; for (const p of f.diff) g.fillRect(p % this.info.size * u - .5, (p / this.info.size | 0) * u - .5, 2.5, 2.5); }
    if (f.owners) f.owners.forEach((o, i) => { g.globalAlpha = .45; g.fillStyle = o.length ? COLORS[o[0]] : '#222'; g.fillRect(i % n * q, (i / n | 0) * q, q, q); g.globalAlpha = 1; });
    g.strokeStyle = '#fffaf0'; g.lineWidth = 2;
    g.strokeRect((this.cx - this.w / 2 / this.z) * u, (this.cy - this.h / 2 / this.z) * u, this.w / this.z * u, this.h / this.z * u);
  }
}

function night(h: number) {
  const s = (a: number, b: number) => { const v = Math.max(0, Math.min(1, (h - a) / (b - a))); return v * v * (3 - 2 * v); };
  return h > 12 ? s(17, 20.5) : 1 - s(4.5, 7);
}
function mix(a: number[], b: number[], k: number) { return `rgb(${a.map((v, i) => Math.round(v + (b[i] - v) * k)).join()})`; }
