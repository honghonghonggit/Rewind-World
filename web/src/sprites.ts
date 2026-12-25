/** 그림 파일 없이 코드로 찍는 작은 그림들. 한 칸은 16x16이고, 키 큰 것은 위로 넘친다. */
export type Sprite = HTMLCanvasElement;

function make(w: number, h: number, draw: (r: (c: string, x: number, y: number, w?: number, h?: number) => void) => void): Sprite {
  const c = document.createElement('canvas');
  c.width = w; c.height = h;
  const g = c.getContext('2d')!;
  draw((col, x, y, ww = 1, hh = 1) => { g.fillStyle = col; g.fillRect(x, y, ww, hh); });
  return c;
}

function tree(dark: string, mid: string, light: string): Sprite {
  return make(16, 24, r => {
    r('#0002', 3, 20, 10, 3);
    r('#6b4a33', 7, 16, 3, 6); r('#553a28', 9, 16, 1, 6);
    r(dark, 3, 5, 11, 11); r(dark, 2, 7, 13, 7); r(dark, 5, 3, 7, 14);
    r(mid, 3, 6, 9, 8); r(mid, 5, 4, 6, 3);
    r(light, 4, 6, 4, 3); r(light, 6, 4, 3, 2); r(light, 9, 9, 2, 2); r(light, 4, 11, 2, 1);
  });
}
function pine(dark: string, mid: string, light: string): Sprite {
  return make(16, 24, r => {
    r('#0002', 3, 20, 10, 3);
    r('#5d4130', 7, 18, 2, 4);
    r(dark, 7, 1, 2, 3); r(dark, 6, 3, 4, 3); r(dark, 5, 6, 6, 3); r(dark, 4, 9, 8, 3); r(dark, 3, 12, 10, 3); r(dark, 2, 15, 12, 4);
    r(mid, 6, 4, 2, 3); r(mid, 5, 7, 3, 3); r(mid, 4, 10, 4, 3); r(mid, 3, 13, 5, 3); r(mid, 3, 16, 6, 2);
    r(light, 6, 5, 1, 2); r(light, 5, 8, 1, 2); r(light, 4, 13, 2, 1); r(light, 4, 16, 2, 1);
  });
}

const ROOFS = [['#c8553d', '#a5402c', '#de7a5f'], ['#4a7c9b', '#38627c', '#6f9fba'], ['#b98a2f', '#966c1f', '#d6ab55'], ['#7a5c93', '#604673', '#9a7db2'], ['#4f8a5b', '#3b6b46', '#75a97f'], ['#a34e6b', '#823a53', '#c27490']];

function house(roof: string[], lit: boolean): Sprite {
  return make(16, 20, r => {
    r('#0002', 1, 17, 15, 3);
    r('#efe2c4', 2, 10, 12, 8); r('#d9c8a2', 12, 10, 2, 8);
    r(roof[1], 0, 8, 16, 3); r(roof[0], 1, 5, 14, 4); r(roof[0], 3, 3, 10, 3); r(roof[2], 3, 3, 9, 1); r(roof[2], 1, 6, 12, 1);
    r('#8d7a66', 11, 1, 2, 4);
    r('#6a4a35', 7, 13, 3, 5);
    r(lit ? '#ffe08a' : '#7fa7b8', 3, 12, 3, 3); r(lit ? '#fff3c4' : '#a9c8d4', 3, 12, 1, 1); r(lit ? '#ffe08a' : '#7fa7b8', 11, 12, 2, 3);
  });
}

function hall(lit: boolean): Sprite {
  return make(40, 40, r => {
    r('#0002', 3, 34, 35, 5);
    r('#f3e6c9', 6, 18, 28, 18); r('#dbc9a3', 30, 18, 4, 18);
    r('#8c3f2e', 2, 15, 36, 5); r('#b2523c', 4, 10, 32, 6); r('#b2523c', 8, 7, 24, 4); r('#cf7357', 8, 7, 22, 1); r('#cf7357', 4, 12, 30, 1);
    r('#f3e6c9', 17, 1, 7, 9); r('#8c3f2e', 16, 0, 9, 2); r('#e8b84a', 19, 3, 3, 4);
    r('#6a4a35', 17, 26, 7, 10); r('#533726', 20, 26, 1, 10);
    for (const x of [9, 26]) { r(lit ? '#ffe08a' : '#7fa7b8', x, 24, 5, 5); r('#8d7a66', x + 2, 24, 1, 5); }
  });
}

function field(stage: number): Sprite {
  return make(16, 16, r => {
    r('#9a7447', 0, 1, 16, 14); for (let y = 2; y < 15; y += 4) r('#83613a', 0, y + 2, 16, 1);
    for (let y = 2; y < 15; y += 4) for (let x = 1; x < 16; x += 3) {
      if (stage === 0) r('#8fae55', x, y + 1, 1, 1);
      else if (stage === 1) { r('#6f9e45', x, y - 1, 1, 3); r('#8fbf5a', x + 1, y, 1, 1); }
      else { r('#d7a93c', x, y - 1, 2, 3); r('#f0cd68', x, y - 1, 1, 1); }
    }
  });
}

function fire(f: number): Sprite {
  return make(16, 24, r => {
    r('#0003', 2, 20, 12, 3);
    r('#d9481c', 3, 11 - f, 10, 11 + f); r('#d9481c', 5, 6 + f, 4, 8); r('#d9481c', 10, 8 - f, 3, 6);
    r('#f58a24', 4, 14, 8, 8); r('#f58a24', 6, 10 + f, 3, 6); r('#ffd34d', 6, 16, 4, 6); r('#fff2b0', 7, 19, 2, 3);
  });
}

function person(shirt: string, hair: string, carry: number, step: number): Sprite {
  return make(12, 14, r => {
    r('#0002', 2, 12, 8, 2);
    r('#4b4453', 4, 10 - step, 2, 3); r('#4b4453', 6, 9 + step, 2, 3);
    r(shirt, 3, 6, 6, 5); r('#f2c9a1', 4, 2, 4, 4); r(hair, 3, 1, 6, 2); r(hair, 3, 2, 1, 2);
    if (carry === 1) { r('#7a5236', 0, 5, 12, 2); r('#c9a06e', 0, 5, 1, 2); r('#c9a06e', 11, 5, 1, 2); }
    if (carry === 2 || carry === 5) { r('#d7a93c', 1, 0, 10, 2); r('#f0cd68', 2, -1, 8, 1); }
  });
}

function cloud(): Sprite {
  const c = document.createElement('canvas');
  c.width = 220; c.height = 130;
  const g = c.getContext('2d')!;
  for (const [x, y, s] of [[60, 70, 44], [105, 50, 48], [150, 66, 46], [110, 82, 44], [85, 58, 40]]) {
    const q = g.createRadialGradient(x, y, 4, x, y, s);
    q.addColorStop(0, 'rgba(92,102,122,.75)'); q.addColorStop(.6, 'rgba(92,102,122,.5)'); q.addColorStop(1, 'rgba(92,102,122,0)');
    g.fillStyle = q; g.fillRect(0, 0, 220, 130);
  }
  return c;
}

const SHIRTS = ['#d65f4a', '#3f7fa8', '#e0a53a', '#5f9a56', '#8b67a8', '#d98299'], HAIR = ['#3b2b23', '#6d4a2c', '#25222b', '#9a6b3a'];

export const S = {
  trees: [tree('#2f6b3c', '#3f8a4b', '#67ae62'), tree('#3b7238', '#529045', '#83b75d'), pine('#265a45', '#35775a', '#5a9d78'), tree('#446f2e', '#64933c', '#9abd57')],
  young: make(16, 16, r => { r('#0002', 4, 12, 8, 2); r('#6b4a33', 7, 9, 2, 4); r('#4f9650', 4, 4, 8, 6); r('#7dbb68', 5, 5, 3, 2); }),
  sprout: make(16, 16, r => { r('#5a8f4a', 7, 9, 2, 4); r('#7dbb68', 5, 8, 2, 2); r('#7dbb68', 9, 7, 2, 2); }),
  houses: ROOFS.map(r => [house(r, false), house(r, true)]),
  site: make(16, 20, r => { r('#0002', 1, 17, 15, 3); r('#c9a878', 1, 16, 14, 2); r('#a87d4c', 2, 8, 1, 9); r('#a87d4c', 13, 8, 1, 9); r('#a87d4c', 7, 6, 1, 11); r('#c9a06e', 2, 8, 12, 1); r('#c9a06e', 3, 12, 10, 1); }),
  hall: [hall(false), hall(true)],
  empty: make(40, 40, r => { r('#0002', 6, 33, 30, 4); r('#b9ab90', 7, 26, 4, 9); r('#a3957a', 14, 29, 6, 6); r('#b9ab90', 28, 22, 5, 13); r('#8c7f68', 22, 31, 4, 4); r('#7f9f5e', 10, 33, 3, 2); r('#7f9f5e', 25, 34, 4, 2); }),
  fields: [field(0), field(1), field(2)],
  fire: [fire(0), fire(1)],
  ash: make(16, 16, r => { r('#5b554f66', 2, 4, 12, 9); r('#4a444088', 4, 6, 8, 5); r('#2f2b29', 6, 7, 3, 3); r('#77706a', 10, 9, 2, 1); }),
  rock: make(16, 16, r => { r('#0002', 2, 12, 13, 3); r('#7f848c', 3, 5, 10, 9); r('#7f848c', 5, 3, 6, 3); r('#a4a9b0', 4, 5, 5, 3); r('#a4a9b0', 6, 3, 3, 2); r('#62676e', 9, 10, 4, 4); }),
  people: SHIRTS.flatMap(s => HAIR.map(h => [0, 1, 2].map(c => [person(s, h, c, 0), person(s, h, c, 1)]))),
  cloud: cloud(),
};
