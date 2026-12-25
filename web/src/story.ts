import { Net, Reader, VIEW, Writer } from './net';
import { Info } from './world';

export interface Step { text: string; t: number; pos: number }
export const DEEDS = ['나무를 심음', '번개를 침', '바위를 놓음', '칸을 치움', '식량과 목재를 선물함'];

interface Raw { type: number; t: number; pos: number; job: number; carry: number; op: number; wrote: boolean; kind: number }

function read(r: Reader): Raw[] {
  const out: Raw[] = [];
  for (let n = r.num(); n-- > 0;) {
    const type = r.u8(), t = r.num(), pos = r.num();
    r.i64();
    const lo = r.lo;
    r.i64();
    const wrote = r.bool();
    r.i64();
    out.push({ type, t, pos, job: lo >>> 12 & 7, carry: lo >>> 15 & 7, op: lo, wrote, kind: r.lo & 15 });
  }
  return out;
}

/** 이 칸이 왜 이렇게 됐는지 과거의 수정까지 거슬러 올라간다. 수정과 관계없으면 빈 목록 */
export async function trace(net: Net, info: Info, pos: number, tick: number): Promise<Step[] | null> {
  const grid = info.size / info.region, regionOf = (p: number) => Math.floor(Math.floor(p / info.size) / info.region) * grid + Math.floor(p % info.size / info.region);
  let r = await net.call(VIEW, new Writer().num(regionOf(pos)).u8(1).num(pos).num(tick));
  const all: Raw[] = [];
  for (let hop = 0; r && hop < 60; hop++) {
    all.push(...read(r));
    if (!r.bool()) break;
    const t = r.num();
    r.i64();
    const lo = r.lo, hi = r.hi, p = r.num();
    r = await net.call(VIEW, new Writer().num(regionOf(p)).u8(2).num(t).i64(lo, hi).num(p));
  }
  if (!r) return null;
  if (!all.length || all[all.length - 1].type !== 9) return [];
  const out: Step[] = [];
  for (const e of all.reverse()) {
    const text = say(e);
    if (text && out[out.length - 1]?.text !== text) out.push({ text, t: e.t, pos: e.pos });
  }
  return out;
}

function say(e: Raw): string {
  switch (e.type) {
    case 9: return `방문자가 ${DEEDS[e.op & 7] ?? '고침'}`;
    case 1: return e.wrote ? '나무가 늙어 쓰러짐' : '나무가 씨앗을 날림';
    case 2: return e.wrote ? '씨앗이 싹을 틔움' : '';
    case 3: return e.wrote ? '집이 낡아 무너짐' : '집에서 아이가 태어남';
    case 4: return '불이 둘레로 번짐';
    case 5: return e.wrote ? '불이 옮겨붙음' : '';
    case 7: return e.wrote ? '벼락이 떨어짐' : '';
    case 8: return '집을 잃은 소식이 회관에 닿음';
    case 0:
      if (e.wrote) return e.kind === 3 ? (e.job === 4 ? '주민이 밭을 일굼' : '주민이 밭에서 수확함') : e.kind === 2 ? '주민이 집을 지음' : e.kind === 1 || e.job === 1 ? '주민이 나무를 벰'
        : e.job === 7 ? '주민이 할 일을 바꿈' : e.job === 6 ? '새 주민이 마을에 들어옴' : e.job === 5 ? '새 마을이 생김' : e.job === 0 ? '주민이 마지막 수확을 함' : '주민이 돌아와 창고가 달라짐';
      return e.job === 5 ? '주민이 새 마을을 찾아 떠남' : '';
    default: return '';
  }
}
