import type { Info } from './world';

const PX = 16, CELL = 2;
const COL = {
  deep: [58, 119, 148], water: [79, 148, 176], shore: [140, 190, 198], sand: [226, 207, 160], sand2: [216, 194, 144],
  grass: [138, 176, 94], grass2: [120, 160, 82], grass3: [156, 192, 108], flower: [250, 236, 190], hill: [150, 146, 128], hill2: [131, 127, 112], hill3: [172, 168, 150],
} as Record<string, number[]>;

function rnd(x: number, y: number) { let h = x * 374761393 + y * 668265263 | 0; h = Math.imul(h ^ h >>> 13, 1274126177); return ((h ^ h >>> 16) >>> 0) / 4294967296; }

function soft(x: number, y: number, k: number) {
  const X = Math.floor(x / k), Y = Math.floor(y / k), u = x / k - X, v = y / k - Y, a = u * u * (3 - 2 * u), b = v * v * (3 - 2 * v);
  return (rnd(X, Y) * (1 - a) + rnd(X + 1, Y) * a) * (1 - b) + (rnd(X, Y + 1) * (1 - a) + rnd(X + 1, Y + 1) * a) * b;
}

/** 구역마다 땅 그림을 한 번만 만들어 둔다. 땅은 바뀌지 않는다. */
export function paintGround(info: Info): HTMLCanvasElement[] {
  const { size, region, ground } = info, grid = size / region, out: HTMLCanvasElement[] = [];
  const at = (x: number, y: number) => ground[Math.min(size - 1, Math.max(0, y)) * size + Math.min(size - 1, Math.max(0, x))];
  const n = PX / CELL;
  for (let r = 0; r < grid * grid; r++) {
    const c = document.createElement('canvas');
    c.width = c.height = region * PX / CELL;
    const g = c.getContext('2d')!, im = g.createImageData(c.width, c.height), d = im.data;
    const ox = r % grid * region, oy = Math.floor(r / grid) * region;
    for (let py = 0; py < c.height; py++) for (let px = 0; px < c.width; px++) {
      // 칸 가운데 값을 부드럽게 이어 물가와 산자락을 둥글게 만든다
      const fx = (px + .5) / n - .5 + ox, fy = (py + .5) / n - .5 + oy, x = Math.floor(fx), y = Math.floor(fy), u = fx - x, v = fy - y;
      const a = at(x, y), b = at(x + 1, y), e = at(x, y + 1), f = at(x + 1, y + 1);
      const mix = (k: number) => ((a === k ? 1 - u : 0) + (b === k ? u : 0)) * (1 - v) + ((e === k ? 1 - u : 0) + (f === k ? u : 0)) * v;
      const w = mix(0), s = mix(1), h = mix(3), q = rnd(px + ox * n, py + oy * n);
      let col;
      if (w > .5) col = w > .97 ? (rnd((px + ox * n) >> 2, py + oy * n) < .025 ? COL.water : COL.deep) : w > .72 ? COL.water : COL.shore;
      else if (h > .5) {
        // 비스듬한 결을 넣어 바위산처럼 보이게 한다
        const X = px + ox * n, Y = py + oy * n, m = soft(X + Y * .6, Y * 1.6, 26) * .6 + soft(X, Y, 9) * .4, z = m < .5 ? COL.hill2 : COL.hill3, k = Math.min(1, Math.abs(m - .5) * 3);
        col = h < .6 ? COL.hill2 : COL.hill.map((c, i) => c + (z[i] - c) * k + (q - .5) * 7);
      }
      else if (w + s > .5) col = q < .12 ? COL.sand2 : COL.sand;
      else {
        // 넓게 번지는 밝고 어두운 풀, 드문 풀잎과 꽃
        const X = px + ox * n, Y = py + oy * n, m = soft(X, Y, 70) * .65 + soft(X, Y, 23) * .35 + (q - .5) * .06, z = m < .5 ? COL.grass2 : COL.grass3, k = Math.min(1, Math.abs(m - .5) * 2.6);
        col = q < .012 ? COL.grass2 : q > .9985 ? COL.flower : COL.grass.map((c, i) => c + (z[i] - c) * k);
      }
      const i = (py * c.width + px) * 4;
      d[i] = col[0]; d[i + 1] = col[1]; d[i + 2] = col[2]; d[i + 3] = 255;
    }
    g.putImageData(im, 0, 0);
    out.push(c);
  }
  return out;
}
