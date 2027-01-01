const { w, h, cols, rows } = t, name = sceneName(cols, rows);

// An edge that breaks on the grain of the paper: short steps, calm in one place and torn in another.
function torn(d, p, step = 5, amount = 1.1) {
  for (let i = 2; i < p.length; i += 2) {
    const [x0, y0, x1, y1] = p.slice(i - 2, i + 2);
    const n = Math.max(1, Math.round(Math.hypot(x1 - x0, y1 - y0) / step));
    for (let k = 1; k <= n; k++) {
      const t = (k + off(0.4)) / n, rough = k % 5 < 2 ? amount * 0.3 : amount;
      d.L(x0 + (x1 - x0) * t + off(rough), y0 + (y1 - y0) * t + off(rough));
    }
  }
  return d;
}

// Pigment gathers at the edge of a wash. The ridge is soft, for the pen goes over it, and the rest is torn.
function wash(c, ridge, low, hex, deep, alpha = 0.85) {
  const d = torn(line(path(), ridge, 0.5), [...ridge.slice(-2), ...low, ridge[0], ridge[1]]).Z();
  c.fill(d, pigment(hex), { alpha });
  c.stroke(d, pigment(deep), { width: 2.6, blur: 1, alpha: 0.35 });
  c.stroke(d, pigment(deep), { width: 0.6, alpha: 0.45 });
  return d;
}

const bloom = (c, y, deep) => c.fill(rect(0, y, 320, 160), noise(c, 15, 3, 0.35, { seed: 5, hex: deep }), { blend: "src-atop" });

function sky(c, w, light, x0, x1, y0, y1) {
  const { sky: tones } = light;
  const wide = x1 - x0, tall = y1 - y0;
  const count = tall > 60 ? 7 : 5;
  const under = torn(path().M(x0 + 2, y0 + 4), [
    x0 + 2, y0 + 4, x0 + wide * 0.4, y0 + 1, x1 - 5, y0 + 5, x1 - 1, y0 + tall * 0.5, x1 - 4, y1 + 2, x0 + 3, y1 + 2, x0 - 1, y0 + tall * 0.5, x0 + 2, y0 + 4,
  ], 6, 1.6).Z();
  c.fill(under, c.linear(0, y0, 0, y1, tones.map(hex => pigment(hex))), { alpha: 0.65 });
  c.stroke(under, pigment(light.deep), { width: 0.7, alpha: 0.35 });
  pulls(c, tones, Array.from({ length: count }, (_, i) => {
    const y = y0 + tall * (i + 0.5) / count;
    const short = wide * (i % 3 === 1 ? 0.3 : i % 3 === 2 ? 0.12 : 0.02);
    return [i % 2 ? x0 + short : x0 + off(4), y + off(2), i % 2 ? x1 + off(4) : x1 - short, y + off(2), tall / count * 1.25, Math.floor((i + 0.5) / count * tones.length)];
  }), 0.62);
  hairs(c, 0, 0, w, y1 + 6, 0.45);
}

function glow(c, x, y, r, light) {
  c.fill(rect(x - r, y - r, r * 2, r * 2), c.radial(x, y, r, [light.glow, `${light.glow}@0`]), { alpha: 0.8 });
}

// A cell of loose strokes, repeated under the outline it shades.
const hatching = (c, turned, scale = 1) => c.pattern(27, 19, p => {
  const d = path();
  for (let i = 0; i < 9; i++) corners(d, [i * 3 + 0.5, between(1, 5), i * 3 + off(1) + 1, between(13, 18.5)], 0.5);
  p.ribbon(d, [0.35, 0.75, 0.5, 0.1], INK);
}, { rotate: turned, scale });

// Houses are x, y, width, height of the wall and the side of the gable.
function houses(roofs, d, list) {
  for (const [x, y, w, h, left] of list) {
    const gable = w * 0.42, peak = h * 1.85;
    const at = (...p) => p.map((v, i) => i % 2 ? y - v : left ? x + v : x + w - v);
    corners(roofs, at(gable / 2, peak, w - gable * 0.3, peak, w + 1.2, h - 0.6, gable + 0.6, h - 0.9), 0.5);
    corners(d, at(0, -0.5, 0, h, -1, h - 1, gable / 2, peak + 0.6, gable + 0.8, h - 1, gable, 0), 0.35);
    corners(d, at(gable / 2 - 0.8, peak, w - gable * 0.3, peak, w + 1.5, h - 0.9, gable, h - 0.7), 0.35);
    corners(d, at(w, h, w, 0, gable - 1, -0.3), 0.3);
  }
}

function tower(d, x, y, h) {
  const a = h * 0.13, b = a * 0.66;
  corners(d, [x - a, y, x - a * 0.85, y - h * 0.32, x - b, y - h * 0.34, x - b * 0.8, y - h * 0.62, x, y - h * 1.04, x + b * 0.9, y - h * 0.6, x + b, y - h * 0.32, x + a * 0.9, y - h * 0.3, x + a, y], 0.3);
  corners(d, [x - a * 1.2, y - h * 0.32, x + a * 1.3, y - h * 0.33], 0.2);
  corners(d, [x - b * 1.2, y - h * 0.61, x + b * 1.3, y - h * 0.63], 0.2);
  corners(d, [x + a * 0.4, y - 1, x + a * 0.3, y - h * 0.28, x + a * 0.7, y - 1], 0.2);
}

function poplar(d, x, y, h) {
  const p = [x, y + 0.5, x + off(0.5), y - h * 0.2];
  for (let i = 0; i < 9; i++) {
    const t = i / 9;
    p.push(x + (i % 2 ? 1 : -1) * h * 0.17 * (1.1 - t) * between(0.7, 1.3), y - h * (0.2 + t * 0.7));
  }
  corners(d, [...p, x, y - h], 0.3);
}

function grass(d, ridge, n, h, lean) {
  for (let i = 0; i < n; i++) {
    const t = Math.min(0.999, Math.max(0, (i + off(0.9)) / n)) * (ridge.length / 2 - 1);
    const k = Math.floor(t) * 2, s = t % 1;
    const x = ridge[k] + (ridge[k + 2] - ridge[k]) * s, y = ridge[k + 1] + (ridge[k + 3] - ridge[k + 1]) * s + 1;
    const high = h * between(0.3, 1.3), to = lean * high + off(h * 0.35);
    d.M(x, y).Q(x + to * 0.1, y - high * 0.6, x + to, y - high);
  }
}

function tripod(c, x, y, h, dir, camera, light) {
  const k = h / 46, top = y - h * 0.74;
  const at = (...p) => p.map((v, i) => i % 2 ? top + v * k : x + dir * v * k);
  const d = path();
  corners(d, at(-1, 1, -8, 18, -14, 34), 0.4);
  corners(d, at(1, 1, 7, 17, 13, 33), 0.4);
  corners(d, at(0, 0, 0.6, 18, 1.5, 37.5), 0.4);
  corners(d, at(-6, 14, 0.5, 11.4, 6, 13.6), 0.3);
  corners(d, at(-2, 0.5, -11, 5), 0.3);
  if (camera) {
    const body = corners(path(), at(-6.2, -1, -6.4, -8.5, -2.6, -8.7, -1.8, -11.5, 2.2, -11.6, 3, -8.8, 5.4, -8.6, 12, -9, 12.5, -1.4, 5.4, -2, 5.6, -1, -6.8, -0.8), 0.3);
    c.fill(body, pigment(light.earth), { alpha: 0.85 });
    ink(c, body, heavy(FIRM, 1.1 * k), { again: 1, aside: 0.6 });
  } else {
    corners(d, at(-4, 0.4, 4, 0), 0.2);
  }
  ink(c, d, heavy(FIRM, 1.15 * k), { again: 1, aside: 1 });
}

// Level strokes on the water between two lines, as far apart as their number lets them be.
function ripples(d, x0, x1, y0, y1, n, most) {
  for (let i = 0; i < n; i++) {
    const y = y0 + (y1 - y0) * i / n + off(0.8), half = most * between(0.25, 0.6), x = between(x0 + half, x1 - half);
    d.M(x - half, y).L(x + half, y + off(0.5));
  }
  return d;
}

function dots(c, list, width, paint) {
  const d = path();
  for (let i = 0; i < list.length; i += 2) d.M(list[i], list[i + 1]).L(list[i] + 0.3, list[i + 1] + 0.1);
  c.ribbon(d, [width], paint);
}

function birds(d, list) {
  for (const [x, y, k] of list) corners(d, [x - k, y - k * 0.3, x - k * 0.4, y - k * 0.6, x, y, x + k * 0.5, y - k * 0.7, x + k * 1.1, y - k * 0.35], 0.15);
}

// The way the sun is going to take.
function way(d, p) {
  for (let i = 0; i < p.length - 2; i += 2) {
    const [ax, ay, bx, by] = p.slice(i, i + 4);
    corners(d, [ax, ay, ax + (bx - ax) * 0.55, ay + (by - ay) * 0.55], 0.3);
  }
  const x = p[p.length - 2], y = p[p.length - 1];
  corners(d, [x - 5, y - 4.6, x, y + 0.4, x + 4.6, y - 5], 0.3);
}

const SCENES = {
  panorama: {
    level: 93, sky: [8, 304, 8], sun: { before: [178, 38, 8.5], now: [197, 86, 11], after: [206, 44, 8.5] },
    early: [[206, 25, 297, 24, 17, 0], [300, 56, 212, 58, 15, 1], [90, 79, 170, 80, 13, 2], [226, 102, 118, 104, 9, 3], [98, 119, 208, 116, 9, 3]],
    far: [[156, 93, 180, 86, 206, 88, 232, 80, 262, 85, 288, 77, 306, 82], [304, 94]],
    water: [[84, 99, 150, 94, 306, 93], [303, 106, 246, 109, 208, 132, 118, 133, 79, 130, 63, 115]],
    hill: [[8, 90, 38, 83, 80, 82, 122, 84, 158, 94], [124, 98, 62, 101, 9, 104]],
    bank: [[199, 133, 216, 118, 244, 108, 274, 103, 307, 107], [306, 147, 258, 141, 226, 138]],
    horizon: [148, 93, 190, 93.8, 250, 92.6, 309, 93.2],
    homes: [[62, 89, 13, 6, 1], [78, 87, 10, 5, 0], [90, 90, 14, 6, 1], [109, 89, 9, 4.5, 0], [121, 92, 13, 5.5, 0]],
    windows: [70, 86, 82.6, 84.4, 98.5, 87, 127, 89.4],
    tower: [143, 92, 27], poplars: [[22, 87, 17], [30, 86, 22], [38, 85, 15], [54, 87, 12]],
    boat: [118, 117, 1.15], water_lines: [76, 200, 100, 129, 12, 22], sparkle: [98, 128, 9, 36],
    ridge: [200, 132, 217, 118.6, 244, 108.4, 274, 104.6, 306, 107], blades: [30, 11, -0.3],
    tufts: [[222, 135, 14, 5], [242, 130, 11, 4], [288, 131, 18, 6], [268, 139, 9, 4]],
    tripod: [262, 128, 72, -1], birds: [[232, 47, 5], [243, 41, 4], [226, 38, 3.4]],
    way: [188, 45, 198, 56, 205, 69, 209, 82, 210, 92],
    stars: [176, 24, 236, 28, 262, 52, 284, 22, 152, 60, 244, 66, 296, 44], spatter: [180, 141, 189, 138, 196, 143, 201, 139.6],
  },
  view: {
    level: 95, sky: [7, 146, 9], sun: { before: [64, 72, 6.5], now: [113, 89, 9.5], after: [122, 74, 6.5] },
    early: [[82, 75, 146, 73, 11, 0], [52, 86, 138, 84, 10, 2], [142, 104, 74, 103, 8, 3], [96, 115, 143, 117, 7, 3]],
    far: [[84, 95, 100, 88, 118, 85.6, 134, 89, 147, 86], [146, 96]],
    water: [[58, 99, 100, 96, 146, 95], [145, 128, 104, 130, 82, 117, 62, 107]],
    hill: [[34, 99, 43, 88, 60, 86, 86, 88, 103, 96], [82, 100, 52, 101]],
    bank: [[6, 110, 22, 105, 44, 105, 68, 112, 104, 130], [64, 133, 7, 132]],
    horizon: [84, 95, 112, 95.6, 149, 94.6],
    homes: [[47, 92, 12, 5.5, 1], [62, 90, 9, 4.5, 0], [72, 93, 13, 5.5, 0]],
    windows: [54.6, 89, 66, 87.8, 78, 90.4],
    tower: [90, 94, 21], poplars: [[41, 92, 14]],
    water_lines: [88, 146, 101, 126, 8, 14], sparkle: [99, 125, 7, 28],
    ridge: [7, 110, 22, 105.6, 44, 106, 67, 112.6, 90, 123, 101, 129], blades: [24, 9, 0.3],
    tufts: [[12, 127, 13, 4], [52, 122, 11, 4], [72, 128, 12, 5]],
    tripod: [31, 124, 48, 1], way: [76, 68, 90, 67.6, 103, 73, 113, 82, 118, 93],
    stars: [134, 20, 104, 66, 142, 52, 70, 76, 139, 33], spatter: [122, 136, 129, 133, 136, 137],
  },
  strip: {
    level: 48, sky: [136, 304, 6], sun: { before: [196, 22, 7], now: [214, 44, 9], after: [214, 24, 7] },
    early: [[226, 21, 300, 20, 14, 0], [232, 38, 298, 36, 11, 2]],
    water: [[180, 49, 240, 48, 304, 49], [302, 61, 236, 61, 190, 57]],
    hill: [[135, 50, 146, 43, 166, 41, 190, 44, 204, 49], [168, 53, 137, 52]],
    bank: [[238, 64, 256, 55, 280, 53, 306, 56], [305, 67, 262, 68]],
    horizon: [132, 49, 180, 48.8, 240, 47.8, 308, 48.5],
    homes: [[148, 47, 12, 5, 1], [163, 46, 12, 5, 0]],
    windows: [155.6, 44.4, 168, 43.6],
    tower: [183, 47, 20], poplars: [[142, 48, 14]],
    water_lines: [180, 240, 52, 60, 4, 12], sparkle: [51, 59, 4, 26],
    ridge: [238, 63, 256, 55.4, 280, 53.4, 305, 56.6], blades: [12, 6, -0.2],
    tufts: [[250, 65, 8, 4], [292, 64, 10, 5]],
    tripod: [272, 61, 40, -1], stars: [186, 18, 240, 16, 262, 30, 286, 18],
  },
  pair: {
    level: 57, sky: [7, 146, 7], sun: { before: [131, 21, 7], now: [122, 46, 10], after: [128, 24, 7] },
    early: [[84, 55, 146, 53, 9, 2]],
    bank: [[8, 59, 50, 57.4, 104, 57, 147, 56], [145, 66, 70, 65, 10, 67]],
    horizon: [86, 56.6, 118, 55.6, 149, 56.2], ridge: [90, 58, 120, 57, 146, 56], blades: [9, 5, -0.2],
    tufts: [[138, 65, 9, 5], [106, 66, 7, 4]], stars: [142, 42, 110, 40, 124, 47],
  },
  stamp: {
    level: 58, sky: [5, 67, 6], sun: { before: [56, 16, 6], now: [52, 52, 8], after: [54, 19, 6] },
    early: [[12, 53, 64, 52, 10, 2]],
    bank: [[6, 58.6, 24, 57.6, 48, 57, 67, 57.6], [66, 66, 36, 65, 8, 67]],
    horizon: [7, 57.6, 36, 57, 67, 57.4], tufts: [[16, 65, 7, 4], [56, 66, 6, 3]],
  },
};

// `to` gives the recorder of a part. The sun stands where it is at the end of the golden hour, the kit lifts it.
function scene(to, s, light, phase) {
  const now = phase === "now", early = phase === "before", night = phase === "after";
  const [x, y, r] = s.sun[phase];
  const roofs = path(), pen = path();
  const soft = early ? 0.6 : 0.9;
  let orb, far, hill, bank, c;
  if (s.homes) houses(roofs, pen, s.homes);

  c = to("sky");
  if (early) {
    pulls(c, [...light.sky, light.water], s.early, 0.75);
    hairs(c, 0, 0, w, 130);
  } else {
    sky(c, w, light, ...s.sky, s.level);
  }
  c = to("sun");
  if (now) glow(c, x, y, r * 2.6, light);
  orb = disc(c, x, y, r, light, phase);
  c = to("land");
  if (s.far) far = wash(c, ...s.far, light.far, light.deep, 0.75);
  if (s.water && !early) wash(c, ...s.water, light.water, light.deep);
  if (s.hill) hill = wash(c, ...s.hill, light.hill, light.deep, soft);
  if (s.boat) {
    const [x0, y, k] = s.boat;
    corners(roofs, [x0 - 10 * k, y - 4 * k, x0, y - 2.4 * k, x0 + 10.5 * k, y - 4.8 * k, x0 + 7 * k, y + 0.6 * k, x0 - 7 * k, y + 0.6 * k], 0.5);
  }
  if (s.homes) c.fill(roofs, pigment(light.roof), { alpha: 0.95 });
  if (s.sparkle && !early) {
    const [top, low, n, most] = s.sparkle;
    c.ribbon(ripples(path(), x - most * 0.6, x + most * 0.6, top, low, n, most * 0.7), [0.3, 1.7, 2, 0.3], now ? "#fff0b8" : "#e9dcc4", { alpha: now ? 0.9 : 0.6 });
  }
  bank = wash(c, ...s.bank, light.bank, light.earth, soft);
  bloom(c, s.level, light.deep);

  c = to("shade");
  const shade = hatching(c, 32);
  if (s.homes || !early) c.fill(bank, shade, { alpha: 0.6 });
  if (hill) c.fill(hill, shade, { alpha: 0.35 });
  if (s.homes) c.fill(roofs, shade, { alpha: 0.9 });
  c = to("rim");
  ink(c, orb, press(0.65, 7), { again: night ? 0 : 1, aside: 1 });
  c = to("pen");
  if (far) ink(c, far, heavy(RIDGE, 0.75), { again: 1 });
  if (hill) ink(c, hill, heavy(RIDGE, 0.95), { again: 1, aside: 0.9 });
  ink(c, line(path(), s.horizon, 0.3), press(0.75, 14), { again: 1, aside: 0.6 });

  if (s.tower) tower(pen, ...s.tower);
  for (const tree of s.poplars || []) poplar(pen, ...tree);
  if (s.boat) boat(pen, ...s.boat);
  if (s.birds && !night) birds(pen, s.birds);
  if (s.way && early) way(pen, s.way);
  if (s.homes) ink(c, pen, heavy(FIRM, 0.72), { again: 1, aside: 0.45 });

  const blades = path();
  if (s.water_lines) ripples(blades, ...s.water_lines);
  if (s.ridge) grass(blades, s.ridge, ...s.blades);
  c.ribbon(blades, heavy(FLICK, 0.7), INK, { alpha: 0.9 });
  c.ribbon(bank, heavy(RIDGE, 0.8), INK, { alpha: 0.9 });
  const scribble = path();
  tufts(scribble, s.tufts, s.ridge ? s.ridge[1] > 100 && s.tripod[3] > 0 ? 0.25 : -0.2 : 0.1);
  ink(c, scribble, heavy(FIRM, 0.75));
  if (s.tripod && !night) tripod(c, ...s.tripod, now, light);

  c = to("dots");
  if (night && s.stars) dots(c, s.stars, 1.7, "#f6ecd0");
  if (night && s.windows) dots(c, s.windows, 2.3, light.glow);
  if (s.spatter) dots(c, s.spatter, 1.5, pigment(light.sky[1]));
}

const turns = {};
const drawings = Object.keys(LIGHT).flatMap(phase => ["sky", "sun", "land", "shade", "rim", "pen", "dots"].map(wanted => canvas(0, 0, w, h, c => {
  turn = cols * 131 + rows * 13;
  scene(part => part === wanted ? c : new Recorder(w, h), SCENES[name], LIGHT[phase], phase);
  turns[phase] = turn & 511;
}, { id: `${wanted}-${name}-${phase}` })));
if (JSON.stringify(turns) !== JSON.stringify(TURNS[name])) throw new Error(`TURNS.${name} of kit.js is ${JSON.stringify(turns)}`);
return drawings;
