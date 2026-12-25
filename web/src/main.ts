import { CANCEL, EDIT, FIND, FOUND, HISTORY, KILL, Net, Reader, Status, STOP, VERIFY, Writer } from './net';
import { Player } from './player';
import { COLORS, Frame, Scene } from './scene';
import { S, Sprite } from './sprites';
import { DEEDS, Step, trace } from './story';
import { ASH, CENTER, Change, Count, count, EMPTY, FIELD, HOUSE, loadInfo, loadSpan, people, ROCK, Tiles, TREE } from './world';

const $ = <T extends HTMLElement = HTMLElement>(id: string) => document.getElementById(id) as T;
const net = new Net(), info = await loadInfo(), day = info.day;
const canvas = $<HTMLCanvasElement>('map'), scene = new Scene(canvas, info);
let st: Status | null = null;
const settled = () => st?.settled ?? -1;
const player = new Player(net, info, settled);

// ---------- 말 ----------
const N = (v: number) => v.toLocaleString('ko-KR');
function clock(t: number) {
  const h = Math.floor(t % day / day * 24), w = h < 5 ? '밤' : h < 9 ? '아침' : h < 12 ? '오전' : h < 18 ? '오후' : h < 21 ? '저녁' : '밤';
  return `${Math.floor(t / day) + 1}일째 ${w} ${h % 12 || 12}시`;
}
function ago(ticks: number) {
  if (ticks < 15) return '지금';
  const d = Math.floor(ticks / day), h = Math.round(ticks % day / 10);
  return d ? `${d}일${h && d < 4 ? ` ${h}시간` : ''} 전` : `${Math.max(1, h)}시간 전`;
}
let toastTimer = 0;
function toast(s: string, ms = 2600) { $('toast').textContent = s; $('toast').hidden = false; clearTimeout(toastTimer); toastTimer = window.setTimeout(() => $('toast').hidden = true, ms); }
const sleep = (ms: number) => new Promise(r => setTimeout(r, ms));
function icon(s: Sprite, size = 24) {
  const c = document.createElement('canvas');
  c.width = c.height = size;
  const k = Math.min(size / s.width, size / s.height), g = c.getContext('2d')!;
  g.imageSmoothingEnabled = false;
  g.drawImage(s, (size - s.width * k) / 2, (size - s.height * k) / 2, s.width * k, s.height * k);
  return c;
}
function draw16(f: (r: (c: string, x: number, y: number, w: number, h: number) => void) => void) {
  const c = document.createElement('canvas'); c.width = c.height = 16;
  const g = c.getContext('2d')!; f((k, x, y, w, h) => { g.fillStyle = k; g.fillRect(x, y, w, h); }); return c;
}
const BOLT = draw16(r => { r('#b3700b', 6, 1, 6, 1); r('#ffc928', 6, 2, 5, 3); r('#ffc928', 5, 5, 4, 2); r('#ffc928', 4, 7, 8, 2); r('#ffc928', 7, 9, 3, 2); r('#ffc928', 6, 11, 3, 2); r('#ffc928', 5, 13, 2, 2); r('#fff0a8', 7, 2, 2, 3); r('#b3700b', 10, 9, 1, 1); });
const LENS = draw16(r => { r('#2b2a33', 4, 1, 6, 2); r('#2b2a33', 4, 11, 6, 2); r('#2b2a33', 1, 4, 2, 6); r('#2b2a33', 11, 4, 2, 6); r('#2b2a33', 2, 2, 3, 3); r('#2b2a33', 9, 2, 3, 3); r('#2b2a33', 2, 9, 3, 3); r('#2b2a33', 9, 9, 3, 3); r('#bfe3ee', 4, 4, 6, 6); r('#fff', 5, 4, 2, 2); r('#2b2a33', 11, 11, 2, 2); r('#2b2a33', 12, 12, 3, 3); });
const BROOM = draw16(r => { r('#8a6240', 9, 1, 2, 8); r('#d7a93c', 6, 8, 8, 2); r('#f0cd68', 5, 10, 10, 4); r('#b98a2f', 7, 10, 1, 4); r('#b98a2f', 10, 10, 1, 4); r('#b98a2f', 13, 10, 1, 4); });
const GIFT = draw16(r => { r('#c43d1d', 2, 6, 12, 9); r('#e8663c', 2, 6, 12, 3); r('#ffd34d', 7, 6, 2, 9); r('#ffd34d', 4, 3, 3, 3); r('#ffd34d', 9, 3, 3, 3); });
const STAR = draw16(r => { r('#b3700b', 7, 0, 2, 16); r('#b3700b', 0, 6, 16, 3); r('#b3700b', 3, 4, 10, 9); r('#ffc928', 7, 1, 2, 13); r('#ffc928', 1, 7, 14, 1); r('#ffc928', 4, 5, 8, 7); r('#ffd34d', 5, 6, 6, 4); r('#fff0a8', 6, 6, 2, 2); });

// ---------- 도구 ----------
const TOOLS = [
  { name: '살펴보기', icon: LENS, op: -1, hint: '' },
  { name: '나무 심기', icon: S.trees[0], op: 0, hint: '빈 풀밭을 눌러 주세요' },
  { name: '번개 치기', icon: BOLT, op: 1, hint: '나무나 집을 눌러 주세요' },
  { name: '바위 놓기', icon: S.rock, op: 2, hint: '땅을 눌러 주세요' },
  { name: '치우기', icon: BROOM, op: 3, hint: '무언가 있는 칸을 눌러 주세요' },
  { name: '선물하기', icon: GIFT, op: 4, hint: '마을 회관을 눌러 주세요' },
  { name: '소원 빌기', icon: STAR, op: -2, hint: '지금의 집, 마을 둘레의 빈 풀밭, 마을 회관 중 하나를 눌러 주세요' },
];
let tool = 0, hover = -1, picked = -1;
TOOLS.forEach((t, i) => {
  const b = document.createElement('button');
  b.append(icon(t.icon, 34), t.name);
  b.onclick = () => choose(i);
  $('tools').append(b);
});
function choose(i: number) {
  tool = i;
  [...$('tools').children].forEach((c, k) => c.setAttribute('aria-pressed', String(k === i)));
  canvas.classList.toggle('aim', i > 0);
  if (i > 0) toast(TOOLS[i].hint);
  if (TOOLS[i].op === -2 && !player.live && !fixing && !lapse && !finding) $('live').click(); // 소원은 지금의 세계에 빈다
}
choose(0);

/** 회관은 3x3칸이라 옆을 눌러도 가운데로 맞춘다. */
function snap(p: number) {
  for (let dy = -1; dy <= 1; dy++) for (let dx = -1; dx <= 1; dx++) { const q = p + dy * info.size + dx; if (q >= 0 && q < player.tiles.n && player.tiles.kind(q) === CENTER) return q; }
  return p;
}
const hall = new Set(info.sites.flatMap(p => [-1, 0, 1].flatMap(y => [-1, 0, 1].map(x => p + y * info.size + x)))), sites = new Set(info.sites);
function can(op: number, p: number) {
  const k = player.tiles.kind(p), g = info.ground[p];
  if (op === 0) return g === 2 && !hall.has(p) && (k === EMPTY || k === ASH);
  if (op === 1) return k === TREE || k === HOUSE;
  if (op === 2) return (g === 1 || g === 2) && !sites.has(p) && k !== ROCK;
  if (op === 3) return k !== EMPTY && k !== CENTER;
  return k === CENTER;
}

// ---------- 과거 고치기 ----------
interface Compare {
  from: number; to: number; base: Tiles; before: Change[]; after: Change[]; old: Tiles; now: Tiles;
  oldCount: Count; newCount: Count; gone: number; born: number; ms: number; index: number; pos: number; op: number; diff: Set<number>; undone: boolean; plan: Plan | null; /** 고치기 직전의 판 번호 */ was: number;
}
/** 찾기가 미리 돌려 본 수정 하나. to는 돌려 본 마지막 틱 */
interface Plan { kind: number; wish: number; to: number; version: number; before: number; tick: number; pos: number; op: number; luck: readonly [number, number]; score: number; changed: number }
let compare: Compare | null = null, showOld = false;
/** 빨리 감는 동안 손으로 지도를 움직였으면 카메라가 따라가지 않는다. */
let handled = false;
let lapse: { t: number; a: Tiles; b: Tiles; i: number; j: number; diff: Set<number>; ends: number; started: number } | null = null;
let fixing = false;
const glow = new Map<number, number>();

const newReq = () => { const r = crypto.getRandomValues(new Uint32Array(2)); return [r[0], r[1]] as const; };
const same = (a: Tiles, b: Tiles, p: number) => a.lo[p] === b.lo[p] && a.hi[p] === b.hi[p];

/** from 직전부터 to까지의 변화와, to 순간의 사람들 */
async function story(from: number, to: number) {
  for (let k = 0; k < 40; k++) {
    const [a, b] = await Promise.all([loadSpan(net, info, from, to, true, false), loadSpan(net, info, Math.max(0, to - 1), to, false, true)]);
    // 받는 사이에 서버가 죽어 확정이 물러났으면 덜 끝난 세계일 수 있으니 다시 받는다
    if (a && b && st && st.settled >= to && st.settledVersion >= a.span.version) return { base: a.base!, changes: a.span.changes, folk: people(b.span.trips), trips: b.span.trips };
    await sleep(250);
  }
  return null;
}
function ran(base: Tiles, list: Change[]) { const t = base.clone(); for (const c of list) t.set(c); return t; }

/** 기록을 보내고, 그 앞뒤의 세계를 받아 비교한다. */
async function change(op: number, pos: number, at: number, cancel = -1, plan: Plan | null = null) {
  if (fixing || !st) return;
  const top = st.settled;
  if (at <= st.horizon + 1) { toast('여기는 이미 굳은 과거라 고칠 수 없습니다. 조금 더 뒤의 시간을 골라 주세요.', 4000); return; }
  fixing = true;
  // 방금 일이라도 비교할 구간이 있어야 하므로 고친 뒤로 조금 더 기다린다
  const from = at - 1, to = plan ? plan.to : Math.max(top, at + 12);
  panelWait(cancel >= 0 ? '되돌리는 중' : '과거를 고치는 중', `${clock(at)}부터 지금까지 영향받은 일만 다시 계산합니다.`);
  try {
    while (settled() < to) await sleep(80);
    const a = await story(from, to);
    if (!a) { toast('서버가 회복하는 중이라 앞뒤를 비교하지 못했습니다. 잠시 뒤 다시 해 주세요.', 4000); throw 0; }
    const [lo, hi] = newReq(), t0 = performance.now(), was = st.version;
    const r = cancel >= 0 ? await net.call(CANCEL, new Writer().i64(lo, hi).num(cancel), 15000)
      : await net.call(EDIT, new Writer().i64(lo, hi).num(at).num(2).num(pos).num(op).i64(...(plan?.luck ?? [lo, hi] as const)), 15000);
    if (r) r.i64();
    if (!r || r.hi >= 0x80000000 || r.lo === 0) { toast(r && r.hi >= 0x80000000 ? '그 시간은 이미 굳어서 고칠 수 없습니다.' : '서버가 답하지 않았습니다. 다시 눌러 주세요.', 4000); throw 0; }
    const index = r.lo;
    while (!st || st.settledVersion < index || st.settled < to) await sleep(25);
    const ms = performance.now() - t0;
    const b = await story(from, to);
    if (!b) { toast('고친 것은 기록됐지만, 서버가 회복하는 중이라 앞뒤를 비교하지 못했습니다.', 4000); throw 0; }
    const old = ran(a.base, a.changes), now = ran(b.base, b.changes), diff = new Set<number>();
    for (let p = 0; p < now.n; p++) if (!same(old, now, p)) diff.add(p);
    let gone = 0, born = 0;
    for (const v of a.folk) if (!b.folk.has(v)) gone++;
    for (const v of b.folk) if (!a.folk.has(v)) born++;
    compare = { from, to, base: a.base, before: a.changes, after: b.changes, old, now, oldCount: count(old, a.trips), newCount: count(now, b.trips), gone, born, ms, index: cancel >= 0 ? -1 : index, pos, op, diff, undone: cancel >= 0, plan, was };
    seen = Math.max(seen, index);
    startLapse();
  } catch (e) { if (e !== 0) console.error(e); $('panel').hidden = true; compare = null; back(); } finally { fixing = false; }
}

function startLapse() {
  const c = compare!;
  showOld = false;
  const secs = Math.min(8, 2.2 + (c.to - c.from) / day * .55);
  lapse = { t: c.from, a: c.base.clone(), b: c.base.clone(), i: 0, j: 0, diff: new Set(), ends: secs * 1000, started: performance.now() };
  handled = false;
  player.playing = false; player.live = false;
  player.show(lapse.b, c.from, []);
  camera ??= scene.view();
  scene.fit([], c.pos);
  followAt = 0;
  panelWait(c.undone ? '되돌린 뒤의 세계' : '바뀐 역사를 빨리 감는 중', '노랗게 빛나는 칸이 원래 역사와 달라진 곳입니다.');
}
let camera: ReturnType<Scene['view']> | null = null, followAt = 0;
function runLapse(nowMs: number) {
  const l = lapse!, c = compare!, k = Math.min(1, (nowMs - l.started) / l.ends);
  l.t = c.from + (c.to - c.from) * k;
  const touch = (p: number) => { if (same(l.a, l.b, p)) l.diff.delete(p); else l.diff.add(p); };
  while (l.i < c.before.length && c.before[l.i].t <= l.t) { const v = c.before[l.i++]; l.a.set(v); touch(v.pos); }
  while (l.j < c.after.length && c.after[l.j].t <= l.t) { const v = c.after[l.j++]; l.b.set(v); touch(v.pos); scene.dirty(v.pos); }
  player.head = l.t;
  const bar = $('panel').querySelector<HTMLElement>('.load i');
  if (bar) bar.style.width = k * 100 + '%';
  if (nowMs - followAt > 350 && !handled) { followAt = nowMs; scene.fit(l.diff, c.pos); }
  if (k >= 1) { lapse = null; showCompare(false); if (c.plan) { picked = c.plan.wish; if (!handled) scene.go(picked, 24); } panelResult(); }
}
function showCompare(old: boolean) {
  const c = compare!;
  showOld = old;
  player.playing = false; player.live = false;
  player.show(old ? c.old : c.now, c.to, []);
}
function back() { if (camera) scene.glide(camera); camera = null; compare = null; lapse = null; player.live = true; player.playing = true; player.speed = 1; player.seek(settled() - 8); }

// ---------- 왼쪽 판 ----------
function panel(html: string, close?: () => void) {
  const p = $('panel');
  p.innerHTML = html + (close ? '<button class="x" aria-label="닫기">×</button>' : '');
  p.hidden = false;
  const x = p.querySelector<HTMLButtonElement>('.x');
  if (x) x.onclick = close!;
  for (const b of p.querySelectorAll<HTMLButtonElement>('[data-w]')) b.onclick = () => find(Number(b.dataset.w), picked);
}
function panelWait(title: string, text: string) { panel(`<h3>${title}</h3><p>${text}</p><div class="load"><i></i></div>`); }
function closePanel() { stopFinding(); $('panel').hidden = true; picked = -1; if (compare) back(); }
function panelResult() {
  const c = compare!, a = c.oldCount, b = c.newCount;
  const row = (n: string, x: number, y: number) => `<span>${n}</span><span>${N(x)} → ${N(y)}</span><b class="${y > x ? 'up' : y < x ? 'down' : ''}">${y === x ? '그대로' : (y > x ? '+' : '−') + N(Math.abs(y - x))}</b>`;
  const what = c.undone ? '수정을 되돌림' : DEEDS[c.op].replace(/함$/, '한 일').replace(/음$/, '은 일').replace(/침$/, '친 일').replace(/움$/, '운 일');
  panel(`<h3>${c.undone ? '되돌린 뒤 달라진 지금' : `${ago(c.to - c.from)}에 ${what.replace(' 일', '')} 결과`}</h3>
    ${c.plan ? promise(c, c.plan) : ''}<div class="big">${N(c.diff.size)}<small>칸이 달라졌습니다</small></div>
    <div class="delta">${row('주민', a.people, b.people)}${row('집', a.houses, b.houses)}${row('나무', a.trees, b.trees)}${row('밭', a.fields, b.fields)}${row('마을', a.villages, b.villages)}</div>
    <p>${c.gone || c.born ? `역사에서 사라진 주민 ${N(c.gone)}명, 새로 생겨난 주민 ${N(c.born)}명.` : '주민은 모두 그대로입니다.'} 고치고 화면에 반영되기까지 ${(c.ms / 1000).toFixed(2)}초 걸렸습니다.</p>
    <div class="pair" style="margin-top:12px"><button data-a="old" aria-pressed="false">고치기 전</button><button data-a="new" aria-pressed="true">고친 뒤</button></div>
    <div class="pair ${c.plan && (c.plan.kind === 1 || c.plan.kind === 2) ? 'three' : ''}"><button data-a="again">다시 보기</button>${c.undone ? '' : '<button data-a="undo">없던 일로</button>'}${c.plan && (c.plan.kind === 1 || c.plan.kind === 2) ? '<button data-a="why">이어진 과정</button>' : ''}</div>`, closePanel);
  for (const b of $('panel').querySelectorAll<HTMLButtonElement>('[data-a]')) b.onclick = () => {
    const a = b.dataset.a;
    if (a === 'old' || a === 'new') { showCompare(a === 'old'); $('panel').querySelectorAll('[aria-pressed]').forEach(q => q.setAttribute('aria-pressed', String(q === b))); }
    if (a === 'again') startLapse();
    if (a === 'why') why(c);
    if (a === 'undo') change(c.op, c.pos, c.from + 1, c.index);
  };
}
async function inspect(pos: number) {
  pos = snap(pos);
  picked = pos;
  const t = player.tiles, k = t.kind(pos), now = player.tick, g = info.ground[pos];
  const age = now - t.born(pos);
  const title = k === CENTER ? (t.pop(pos) ? '마을 회관' : '비어 버린 마을') : k === TREE ? (age < 480 ? '어린 나무' : '나무') : k === HOUSE ? '집' : k === FIELD ? '밭' : k === ASH ? '탄 자리' : k === ROCK ? '바위' : k === EMPTY ? ['물', '모래밭', '풀밭', '산'][g] : '불';
  const about = k === CENTER ? `주민 ${t.pop(pos)}명, 집 ${t.houses(pos)}채, 밭 ${t.fields(pos)}곳. 창고에 나무 ${t.wood(pos)}, 먹을 것 ${t.food(pos)}.` : k === EMPTY ? '아무것도 없습니다.' : `${clock(t.born(pos))}에 생겼습니다.`;
  const head = `<h3>${title}</h3><p>${about}</p>${player.live && (k === HOUSE || k === CENTER && t.pop(pos)) ? `<div class="asks">${wishesAt(pos).map(w => `<button data-w="${w}">${WISHES[w]}?</button>`).join('')}</div>` : ''}`;
  panel(head + '<p>왜 이렇게 됐는지 거슬러 올라가는 중…</p>', closePanel);
  const s = await trace(net, info, pos, now);
  if (picked !== pos || finding) return;
  if (!s) { panel(head, closePanel); return; }
  if (!s.length) { panel(head + '<p>과거의 수정에서 여기까지 이어진 과정은 보이지 않습니다.</p>', closePanel); return; }
  panel(head + chain(s), closePanel);
  for (const b of $('panel').querySelectorAll<HTMLButtonElement>('[data-p]')) b.onclick = () => { picked = pos = Number(b.dataset.p); scene.go(pos); };
}
function chain(s: Step[]) {
  const cut = s.length > 9, list = cut ? [...s.slice(0, 5), null, ...s.slice(-3)] : s;
  return `<p>과거의 수정이 여기까지 이어진 과정입니다.</p><ol class="chain">${list.map(v => v ? `<li><button data-p="${v.pos}">${v.text}</button><small>${clock(v.t)}</small></li>` : `<li><small>이런 일이 ${N(s.length - 8)}번 더 이어짐</small></li>`).join('')}</ol>`;
}

// ---------- 바라는 지금에서 거꾸로 찾기 ----------
const WISHES = ['이 집이 없었다면', '여기에 집이 있었다면', '이 마을에 주민이 더 많았다면', '이 마을 둘레에 나무가 더 많았다면'];
const DO = ['나무 심기', '번개 치기', '바위 놓기', '칸 치우기', '선물하기'];
const far = (a: number, b: number) => Math.max(Math.abs(a % info.size - b % info.size), Math.abs((a / info.size | 0) - (b / info.size | 0)));
let finding: { id: number } | null = null, plans: Plan[] = [];
function stopFinding() { if (finding?.id) net.call(STOP, new Writer().num(finding.id)); finding = null; plans = []; }

/** 이 칸에 빌 수 있는 소원 */
function wishesAt(p: number) {
  const k = player.tiles.kind(p);
  if (k === HOUSE) return [0];
  if (k === CENTER) return [2, 3];
  return info.ground[p] === 2 && !hall.has(p) && info.sites.some(s => player.tiles.pop(s) > 0 && player.tiles.kind(s) === CENTER && far(s, p) <= 8) ? [1] : [];
}
function wishAt(p: number) {
  p = snap(p);
  const w = wishesAt(p);
  if (!w.length) { toast(TOOLS[tool].hint, 4000); return; }
  if (w.length === 1) { find(w[0], p); return; }
  picked = p;
  panel(`<h3>무엇을 바라나요?</h3><p>고르면 과거를 하나하나 고쳐 보며 그렇게 되는 역사를 찾습니다.</p><div class="asks">${w.map(k => `<button data-w="${k}">${WISHES[k]}</button>`).join('')}</div>`, closePanel);
}

async function find(kind: number, wish: number) {
  if (finding || fixing || lapse) return;
  const me = finding = { id: 0 };
  plans = [];
  picked = wish;
  scene.go(wish, 16);
  const show = (note: string, k: number, done: boolean) => {
    panel(`<h3>${WISHES[kind]}</h3>${note}${done ? '' : `<div class="load"><i style="width:${k * 100}%"></i></div>`}
      ${plans.length ? `<ol class="finds">${plans.map((p, i) => `<li><button data-see="${i}"><b>${ago(p.to - p.tick)}에 ${DO[p.op]}</b><small>${kind > 1 ? `${kind === 2 ? '주민' : '나무'} ${N(p.before)} → ${N(p.score)}, ` : ''}${far(p.pos, wish)}칸 떨어진 곳. 모두 ${N(p.changed)}칸이 달라짐</small></button><button class="do" data-do="${i}">고치기</button></li>`).join('')}</ol>` : ''}
      ${done && !plans.length ? '<div class="pair one" style="margin-top:12px"><button data-more>더 찾아보기</button></div>' : ''}`, closePanel);
    const all = $('panel');
    for (const b of all.querySelectorAll<HTMLButtonElement>('[data-see]')) b.onclick = () => scene.go(plans[Number(b.dataset.see)].pos);
    for (const b of all.querySelectorAll<HTMLButtonElement>('[data-do]')) b.onclick = () => { const p = plans[Number(b.dataset.do)]; stopFinding(); choose(0); change(p.op, p.pos, p.tick, -1, p); };
    all.querySelectorAll<HTMLButtonElement>('[data-more]').forEach(b => b.onclick = () => { finding = null; find(kind, wish); });
  };
  show('<p>과거를 돌려 볼 세계를 하나 더 세우는 중입니다.</p>', 0, false);
  const r = await net.call(FIND, new Writer().u8(kind).num(wish));
  if (finding !== me) return;
  if (!r) { finding = null; panel(`<h3>${WISHES[kind]}</h3><p>다른 방문자들이 찾는 중입니다. 잠시 뒤 다시 해 주세요.</p>`, closePanel); return; }
  me.id = r.num();
  let shown = '', misses = 0;
  while (finding === me) {
    const q = await net.call(FOUND, new Writer().num(me.id), 3000);
    if (finding !== me) return;
    const state = q ? q.num() : -1;
    if (state === 3 || state < 0 && ++misses > 5) { finding = null; panel(`<h3>${WISHES[kind]}</h3><p>${state === 3 ? '그사이 이 자리의 모습이 바뀌었거나 서버가 회복하는 중이라 찾지 못했습니다.' : '서버가 답하지 않았습니다.'} 다시 해 주세요.</p>`, closePanel); return; }
    if (q && state > 0) {
      const to = q.num(), version = q.num(), ms = q.num(), all = q.num(), count = q.num(), before = q.num(), list: Plan[] = [];
      for (let n = q.num(); n-- > 0;) { const tick = q.num(), pos = q.num(), op = q.num(); q.i64(); const luck = [q.lo, q.hi] as const, score = q.num(), changed = q.num(); list.push({ kind, wish, to, version, before, tick, pos, op, luck, score, changed }); }
      for (let n = q.num(); n-- > 0;) glow.set(q.num(), 1);
      plans = list;
      const done = state === 2, key = JSON.stringify([list.map(p => [p.tick, p.pos, p.changed]), done]);
      const note = done ? (list.length ? `<p>과거를 <strong>${N(count)}번</strong> 고쳐 보고 찾았습니다. 누르면 그 자리를 보여 줍니다.</p>` : `<p>과거를 ${N(count)}번 고쳐 봤지만 그렇게 되는 역사를 찾지 못했습니다.</p>`)
        : `<div class="tries"><b>${N(count)}</b>번째 과거를 돌려 보는 중</div>`;
      if (key !== shown) { shown = key; show(note, ms / all, done); } // 단추를 누르는 사이에 판을 갈아 끼우지 않도록 답이 바뀔 때만 다시 그린다
      else if (!done) { $('panel').querySelector('.tries b')!.textContent = N(count); $('panel').querySelector<HTMLElement>('.load i')!.style.width = ms / all * 100 + '%'; }
      if (done) { me.id = 0; return; }
    }
    await sleep(180);
  }
}
/** 바라던 대로 됐는지, 미리 돌려 본 것과 실제가 같은지 */
function promise(c: Compare, p: Plan) {
  const same = c.diff.size === p.changed, clean = c.was === p.version;
  const got = score(c.now, p) > score(c.old, p);
  return `<div class="kept ${got ? '' : 'no'}"><b>${got ? '바라던 지금이 됐습니다' : '바라던 대로 되지 않았습니다'}</b>${same ? `찾을 때 미리 돌려 본 세계와 달라진 칸 수까지 같습니다.` : clean ? `미리 돌려 본 것은 ${N(p.changed)}칸이었습니다.` : `찾은 뒤에 다른 수정이 먼저 들어와 미리 돌려 본 것(${N(p.changed)}칸)과 다릅니다.`}</div>`;
}
function score(t: Tiles, p: Plan) {
  if (p.kind === 0) return t.kind(p.wish) === HOUSE ? 0 : 1;
  if (p.kind === 2) return t.kind(p.wish) === CENTER ? t.pop(p.wish) : 0;
  const d = p.kind === 1 ? 1 : 14, want = p.kind === 1 ? HOUSE : TREE, x = p.wish % info.size, y = p.wish / info.size | 0;
  let n = 0;
  for (let j = Math.max(0, y - d); j <= Math.min(info.size - 1, y + d); j++) for (let i = Math.max(0, x - d); i <= Math.min(info.size - 1, x + d); i++) if (t.kind(j * info.size + i) === want) n++;
  return p.kind === 1 ? Math.min(1, n) : n;
}
async function why(c: Compare) {
  const p = c.plan!, w = info.size, spots = p.kind === 1 ? [-1, 0, 1].flatMap(y => [-1, 0, 1].map(x => p.wish + y * w + x)) : [p.wish];
  const at = spots.find(q => c.now.kind(q) === (p.kind === 1 ? HOUSE : CENTER));
  const s = at === undefined ? null : await trace(net, info, at, c.to);
  if (compare !== c) return;
  if (!s?.length) { toast('이어진 과정을 찾지 못했습니다.'); return; }
  panel(`<h3>${ago(c.to - c.from)}의 한 번이 지금까지</h3>` + chain(s), () => { picked = p.wish; panelResult(); });
  for (const b of $('panel').querySelectorAll<HTMLButtonElement>('[data-p]')) b.onclick = () => { picked = Number(b.dataset.p); scene.go(picked); };
}

// ---------- 지도 조작 ----------
const fingers = new Map<number, [number, number]>();
let moved = 0, pinch = 0;
/** 휴대폰에서는 판이 뜨면 지도를 위로 올리므로 그만큼 뺀다. */
const inMap = (e: MouseEvent) => e.clientY - canvas.getBoundingClientRect().top;
canvas.onpointerdown = e => { canvas.setPointerCapture(e.pointerId); fingers.set(e.pointerId, [e.clientX, e.clientY]); moved = fingers.size > 1 ? 99 : 0; pinch = 0; canvas.classList.add('hold'); };
canvas.onpointermove = e => {
  hover = e.pointerType === 'mouse' ? scene.tileAt(e.clientX, inMap(e)) : -1;
  const f = fingers.get(e.pointerId);
  if (!f) return;
  const dx = e.clientX - f[0], dy = e.clientY - f[1];
  moved += Math.abs(dx) + Math.abs(dy);
  if (fingers.size === 1 && moved > 5) { scene.pan(dx, dy); handled = true; }
  fingers.set(e.pointerId, [e.clientX, e.clientY]);
  if (fingers.size === 2) {
    const [a, b] = [...fingers.values()], d = Math.hypot(a[0] - b[0], a[1] - b[1]);
    if (!pinch) pinch = d;
    else if (d / pinch > 1.35 || d / pinch < .74) { scene.zoom(d > pinch ? 1 : -1, (a[0] + b[0]) / 2, (a[1] + b[1]) / 2); pinch = d; }
  }
};
canvas.onpointerup = canvas.onpointercancel = e => {
  fingers.delete(e.pointerId);
  if (!fingers.size) canvas.classList.remove('hold');
  if (e.type === 'pointerup' && moved <= 5) click(scene.tileAt(e.clientX, inMap(e)));
};
canvas.onpointerleave = () => { hover = -1; };
let wheel = 0;
canvas.addEventListener('wheel', e => { e.preventDefault(); handled = true; wheel += e.deltaY; if (Math.abs(wheel) > 60) { scene.zoom(wheel < 0 ? 1 : -1, e.clientX, inMap(e)); wheel = 0; } }, { passive: false });
$('zin').onclick = () => scene.zoom(1); $('zout').onclick = () => scene.zoom(-1);
$('minimap').onpointerdown = $('minimap').onpointermove = e => { if (!e.buttons) return; const r = $('minimap').getBoundingClientRect(), q = (v: number) => Math.max(0, Math.min(info.size - 1, Math.floor(v * info.size))); scene.go(q((e.clientY - r.top) / r.height) * info.size + q((e.clientX - r.left) / r.width)); };

function click(p: number) {
  if (p < 0 || fixing || lapse || finding && plans.length === 0 && finding.id) return;
  const op = TOOLS[tool].op;
  if (op === -2) { if (compare) toast('결과 창을 닫으면 또 빌 수 있습니다.'); else if (!finding || !finding.id) { stopFinding(); if (player.live) wishAt(p); else $('live').click(); } return; }
  if (op < 0) { if (!compare && !finding) inspect(p); return; }
  if (compare) { toast('결과 창을 닫으면 또 고칠 수 있습니다.'); return; }
  if (finding) closePanel();
  if (op === 4 || op === 1) p = op === 4 ? snap(p) : p;
  if (!can(op, p)) { toast(TOOLS[tool].hint); return; }
  // 보고 있는 화면은 틱이 끝난 모습이므로 그다음 틱에 고친다
  if (player.live) now(op, p); else change(op, p, player.tick + 1);
}

/** 지금 하는 일은 비교할 역사가 없으므로 기록만 한다. */
async function now(op: number, pos: number) {
  const [lo, hi] = newReq();
  glow.set(pos, 1);
  const r = await net.call(EDIT, new Writer().i64(lo, hi).num(-1).num(2).num(pos).num(op), 15000);
  if (r) r.i64();
  if (!r || r.lo === 0 || r.hi >= 0x80000000) toast('서버가 답하지 않았습니다. 다시 눌러 주세요.');
  else toast(`기록했습니다: ${DEEDS[op]}. 과거에서 하면 지금이 달라집니다.`, 3200);
}

// ---------- 시간 ----------
const ICON = { play: '<svg viewBox="0 0 20 20"><path d="M5 2.5v15l12.5-7.5z"/></svg>', stop: '<svg viewBox="0 0 20 20"><path d="M4 2.5h4.5v15H4zM11.5 2.5H16v15h-4.5z"/></svg>' };
const SPEEDS = [1, 4, 16];
const first = () => Math.max(1, st?.horizon ?? 0);
/** 시간 막대의 오른쪽 끝. 고치는 동안에는 확정이 잠시 과거로 물러나는데, 막대까지 줄어들면 눈금이 튄다. */
let edge = -1;
const end = () => edge = fixing || lapse || compare ? Math.max(edge, settled()) : settled();
function leaveCompare() { if (compare && !lapse) { if (camera) scene.glide(camera); camera = null; compare = null; $('panel').hidden = true; } }
$('play').onclick = () => { if (lapse || fixing) return; if (compare) { closePanel(); return; } player.playing = !player.playing; if (!player.playing) player.live = false; };
$('speed').onclick = () => { if (player.live) { toast('지금보다 빨리 갈 수는 없습니다. 과거로 가면 빨리 감을 수 있습니다.'); return; } player.speed = SPEEDS[(SPEEDS.indexOf(player.speed) + 1) % 3]; };
$('live').onclick = () => { if (lapse || fixing || player.live) return; stopFinding(); $('panel').hidden = true; picked = -1; back(); };
const bar = $('bar');
function drag(e: PointerEvent) {
  const r = $('track').getBoundingClientRect(), k = Math.max(0, Math.min(1, (e.clientX - r.left) / r.width)), t = first() + (end() - first()) * k;
  if (k > .995) { player.live = true; player.playing = true; player.speed = 1; player.seek(settled() - 8); return; }
  player.live = false; player.playing = false;
  player.head = t;
  player.seek(t);
}
bar.onpointerdown = e => { if (lapse || fixing || finding?.id || (e.target as HTMLElement).closest('button')) return; leaveCompare(); picked = -1; $('panel').hidden = true; bar.setPointerCapture(e.pointerId); drag(e); };
bar.onpointermove = e => { if (bar.hasPointerCapture(e.pointerId)) drag(e); };
bar.onpointerup = () => { if (!player.live && tool === 0) toast('여기서 도구를 골라 과거를 고쳐 보세요.'); };
addEventListener('keydown', e => {
  if (e.key === ' ') { e.preventDefault(); $('play').click(); }
  else if (e.key === 'Escape') closePanel();
  else if (e.key >= '1' && e.key <= '7') choose(Number(e.key) - 1);
});

// ---------- 고친 자리 ----------
interface Pin { index: number; tick: number; pos: number; op: number }
let pins: Pin[] = [], histVersion = -1, histBusy = false;
async function loadPins() {
  if (histBusy || !st) return;
  histBusy = true;
  const r = await net.call(HISTORY);
  histBusy = false;
  if (!r) return;
  const v = r.num(), list: Pin[] = [];
  for (let n = r.num(); n-- > 0;) { const index = r.num(); r.i64(); r.i64(); const tick = r.num(), m = r.num(), s: number[] = []; for (let i = 0; i < m; i++) s.push(r.num()); list.push({ index, tick, pos: s[0], op: s[1] }); }
  histVersion = v; pins = list; pinAt = 0;
}
const OPICON = [S.trees[0], BOLT, S.rock, BROOM, GIFT];
let pinAt = 0;
function layoutPins() {
  const a = first(), b = end(), box = $('pins');
  box.replaceChildren(...pins.filter(p => p.tick > a).map(p => {
    const e = document.createElement('button');
    e.style.left = Math.min(100, (p.tick - a) / (b - a) * 100) + '%';
    e.title = `${clock(p.tick)}에 ${DEEDS[p.op]}`;
    e.setAttribute('aria-label', e.title);
    e.append(icon(OPICON[p.op]));
    e.onclick = () => showPin(p);
    return e;
  }));
  const days = Math.max(1, Math.round((b - a) / day)), step = days > 12 ? 5 : days > 5 ? 2 : 1, t: string[] = [`<span style="left:0">${ago(b - a)}</span>`];
  for (let d = Math.floor((days - 1) / step) * step; d > 0; d -= step) { const x = 1 - d * day / (b - a); if (x * $('track').clientWidth > 62 && (1 - x) * $('track').clientWidth > 58) t.push(`<span style="left:${x * 100}%">${d}일 전</span>`); }
  $('ticks').innerHTML = t.join('') + '<span style="left:100%">지금</span>';
}
function showPin(p: Pin) {
  if (lapse || fixing || finding?.id) return;
  stopFinding();
  leaveCompare();
  scene.go(p.pos); picked = p.pos;
  player.live = false; player.playing = false; player.seek(p.tick + 1);
  panel(`<h3>${clock(p.tick)}</h3><p>방문자가 ${DEEDS[p.op]}</p><div class="pair" style="margin-top:12px"><button data-a="go">여기서부터 보기</button><button data-a="undo">없던 일로</button></div>`, closePanel);
  $('panel').querySelector<HTMLButtonElement>('[data-a=go]')!.onclick = () => { player.playing = true; player.speed = 4; closePanel(); };
  $('panel').querySelector<HTMLButtonElement>('[data-a=undo]')!.onclick = () => { picked = -1; change(p.op, p.pos, p.tick, p.index); };
}

// ---------- 서버 ----------
let owners = false;
$('own').onclick = () => { owners = !owners; $('own').setAttribute('aria-pressed', String(owners)); };
for (let i = 0; i < info.servers; i++) {
  const li = document.createElement('li');
  li.style.setProperty('--c', COLORS[i]);
  li.innerHTML = `<i>${i + 1}</i><div><strong></strong><small></small></div><button>끄기</button>`;
  li.querySelector('button')!.onclick = async () => {
    const r = await net.call(KILL, new Writer().num(i));
    if (r && r.u8()) { toast(`${i + 1}번 서버를 강제로 껐습니다`); owners = true; $('own').setAttribute('aria-pressed', 'true'); clearTimeout(ownTimer); ownTimer = window.setTimeout(() => { owners = false; $('own').setAttribute('aria-pressed', 'false'); }, 9000); }
  };
  $('servers').append(li);
}
let ownTimer = 0;
function showServers(s: Status) {
  s.servers.forEach((v, i) => {
    const li = $('servers').children[i], n = s.assign?.filter(a => a.includes(i)).length ?? 0;
    li.classList.toggle('off', !v.up);
    li.querySelector('strong')!.textContent = v.up ? `${i + 1}번 서버` : `${i + 1}번 꺼짐`;
    li.querySelector('small')!.textContent = v.up ? (n ? `땅 ${n}곳${s.leader === i ? ' · 반장' : ''}` : '준비 중') : v.back > 0 ? `${Math.ceil(v.back / 1000)}초 뒤 다시 켜짐` : '켜지는 중';
  });
  $('kills').textContent = N(s.kills);
  $('lost').textContent = N(s.lost); $('lost').classList.toggle('bad', s.lost > 0);
  $('lostof').textContent = s.acked ? `/ ${N(s.acked)}개` : '';
  const up = s.servers.filter(v => v.up).length, most = Math.floor(info.servers / 2) + 1;
  $('sideNote').textContent = up < most ? `절반 넘게 꺼져서 시간이 잠시 멈췄습니다. ${most}대가 켜지면 이어집니다.` : s.kills ? (s.stop ? `마지막으로 껐을 때 세계는 가장 길게 ${(s.stop / 1000).toFixed(1)}초 멈췄습니다.` : '방금 껐습니다. 다른 서버가 이어받습니다.') : '서버를 아무거나 꺼 보세요. 세계는 계속됩니다.';
}
let verdictTimer = 0;
$('verify').onclick = async () => {
  const b = $<HTMLButtonElement>('verify'), v = $('verdict');
  b.disabled = true; b.textContent = '따로 돌려서 비교하는 중…';
  clearTimeout(verdictTimer); v.hidden = true;
  // 서버는 2초 안에 또 온 비교를 받지 않는다. 그보다 일찍 끝나도 단추는 그때까지 잠가 둔다
  const [r] = await Promise.all([net.call(VERIFY, new Writer(), 40000), sleep(2100)]) as [Reader | null, unknown];
  b.disabled = false; b.textContent = '정답과 비교하기'; v.hidden = false;
  if (innerWidth < 820) verdictTimer = window.setTimeout(() => v.hidden = true, 9000); // 휴대폰에서는 결과가 지도를 가린다
  if (!r) { v.className = 'bad'; v.textContent = '서버가 회복하는 중이라 비교하지 못했습니다. 잠시 뒤 다시 눌러 주세요.'; return; }
  const [t, all, bad, ev, ms, ed] = [r.num(), r.num(), r.num(), r.num(), r.num(), r.num()];
  v.className = bad ? 'bad' : '';
  v.innerHTML = `<b>${bad ? `${N(bad)}칸이 다릅니다` : `${N(all)}칸이 모두 같습니다`}</b>수정 ${N(ed)}개만 가지고 세계를 처음부터 따로 돌린 결과(${clock(t)}, 사건 ${N(ev)}개, ${(ms / 1000).toFixed(1)}초)와 비교했습니다.`;
};

// ---------- 돌리기 ----------
let seen = -1;
net.onStatus = s => {
  if (s.settled === undefined) s = { ...s, settled: st?.settled ?? -1, settledVersion: st?.settledVersion ?? -1, version: st?.version ?? -1, horizon: st?.horizon ?? 0, assign: st?.assign ?? [], leader: -1 } as Status;
  const was = st;
  st = s;
  showServers(s);
  if (s.settled < 0) return;
  if (!was || was.settled < 0 || player.head < 0) { seen = s.settledVersion; start(); return; }
  if (s.version !== histVersion) loadPins();
  // 다른 방문자가 과거를 고치면 보고 있던 순간도 달라진다
  if (s.settledVersion > seen && !fixing && !compare && s.settled >= player.head) { seen = s.settledVersion; player.seek(player.live ? s.settled - 8 : player.head); }
};
let started = false;
async function start() {
  if (started) return;
  started = true;
  await player.seek(settled() - 8);
  let best = -1, top = -1;
  for (const p of info.sites) { const n = player.tiles.pop(p), x = p % info.size, y = p / info.size | 0; if (n > top && x > 50 && y > 40 && x < info.size - 50 && y < info.size - 40) { top = n; best = p; } }
  if (best >= 0) scene.go(best, innerWidth < 820 ? 16 : 24);
  $('wait').classList.add('done');
}
player.onChange = (c, before) => {
  scene.dirty(c.pos);
  const k = c.lo & 15;
  if (player.speed < 16 && k !== before && (k === HOUSE || k === 5)) glow.set(c.pos, 1);
};
player.onReset = () => scene.dirtyAll();

let last = performance.now(), miniAt = 0, slow = 0;
function loop(ms: number) {
  const dt = Math.min(200, ms - last);
  last = ms;
  if (lapse) runLapse(ms); else if (!compare && st) player.frame(dt);
  for (const [p, a] of glow) { if (a - dt / 900 <= 0) glow.delete(p); else glow.set(p, a - dt / 900); }
  const op = TOOLS[tool].op, h = op === 4 && hover >= 0 ? snap(hover) : hover;
  const f: Frame = {
    tiles: player.tiles, trips: player.trips, head: Math.max(0, player.head), dayNight: !compare, glow,
    diff: lapse ? lapse.diff : compare ? compare.diff : null,
    owners: owners && st?.assign?.length ? st.assign : null, up: st?.servers.map(v => v.up) ?? [],
    ghost: h >= 0 && op >= 0 && !finding && !fixing && !compare ? { pos: h, ok: can(op, h), sprite: op === 4 || op === 3 ? null : TOOLS[tool].icon } : null,
    picked, pins: compare ? [{ pos: compare.pos, tick: compare.from }] : plans,
  };
  scene.draw(f, dt);
  if (ms - miniAt > 400) { miniAt = ms; scene.minimap($<HTMLCanvasElement>('minimap'), f); }
  if (ms - slow > 90 && st) {
    slow = ms;
    const a = first(), b = end(), k = player.live ? 1 : Math.max(0, Math.min(1, (player.head - a) / (b - a)));
    $('fill').style.width = $('knob').style.left = k * 100 + '%';
    $('day').textContent = clock(f.head);
    $('ago').textContent = lapse ? '빨리 감는 중' : compare ? (showOld ? '고치기 전의 역사' : '고친 뒤의 역사') : player.live ? '지금 일어나는 일' : ago(b - player.head);
    $('live').classList.toggle('on', player.live); $('live').textContent = player.live ? '지금 보는 중' : '지금으로';
    $('play').innerHTML = player.playing && !compare ? ICON.stop : ICON.play;
    $('speed').textContent = '×' + player.speed;
    if (ms - pinAt > 3000 || !pinAt) { pinAt = ms; layoutPins(); }
  }
  requestAnimationFrame(loop);
}
requestAnimationFrame(loop);
