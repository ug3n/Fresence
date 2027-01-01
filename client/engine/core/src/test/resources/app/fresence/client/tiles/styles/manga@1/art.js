const placed = (x, y, s) => (...flat) => flat.map((v, i) => i % 2 ? y + v * s : x + v * s);

function brow(p, at, s) {
  p.leaf(at(-60, -58, -30, -74, 10, -77, 58, -60), at(20, -69, -20, -66, -60, -58));
  for (let i = 0; i < 9; i++) {
    const x = -54 + i * 11, y = -60 - 15 * Math.sin((i + 1) / 10 * Math.PI);
    p.line(at(x, y + 5, x + 6, y - 2, x + 13, y - 7), { width: 3 * s, press: "flick", wobble: 0.2 });
  }
}

function fringe(p, at, s) {
  for (const [x0, x1, y1, w] of [[-84, -50, 22, 15], [-52, -34, -20, 13], [-22, -2, -40, 14], [24, 22, -50, 11], [66, 46, -32, 14], [96, 74, 30, 15]]) {
    const mid = (x0 + x1) / 2 - 5, half = y1 - (y1 + 120) * 0.45;
    p.leaf(at(x0 - w, -125, mid - w * 0.7, half, x1, y1), at(mid + w * 0.6, half, x0 + w, -125), PAPER);
    p.line(at(x0 - w, -125, mid - w * 0.7, half, x1, y1), { width: 3.4 * s, press: "flick" });
    p.line(at(x0 + w, -125, mid + w * 0.6, half, x1, y1), { width: 2.6 * s, press: "flick" });
    for (const o of [-0.5, -0.1, 0.35]) p.line(at(x0 + o * w, -125, mid + o * w * 0.5, half - 8 + o * 22), { width: 2 * s, press: "flick" });
  }
}

function eye(p, x, y, s, open = true) {
  const at = placed(x, y, s);
  if (!open) {
    p.leaf(at(-60, -6, -34, 15, 4, 23, 42, 13, 66, -10), at(42, 7, 4, 15, -34, 9, -60, -6));
    for (const [a, b, dx, dy] of [[-40, 13, -9, 13], [-18, 20, -5, 16], [6, 22, 2, 17], [28, 19, 8, 16], [46, 11, 13, 13], [58, 0, 15, 8]]) {
      p.line(at(a, b, a + dx * 0.4, b + dy * 0.7, a + dx, b + dy), { width: 4.4 * s, press: "flick", wobble: 0.2 });
    }
    p.line(at(-48, -24, -18, -40, 20, -40, 52, -28), { width: 2 * s, press: "swell" });
  } else {
    p.ring(x + 2 * s, y + 2 * s, 25 * s, 33 * s, { width: 2.6 * s, from: -0.6, turn: 0.72 });
    for (let a = 0.35; a < 2.85; a += 0.19) {
      const k = p.any(0.58, 0.74);
      p.line(at(2 + 23 * Math.cos(a), 2 + 31 * Math.sin(a), 2 + 23 * k * Math.cos(a), 2 + 31 * k * Math.sin(a)), { width: 2.2 * s, press: "flick" });
    }
    p.patch(at(-22, -28, 26, -28, 27, -4, 22, 7, 20, -2, 16, 9, 13, 0, 8, 11, 4, 2, -2, 11, -5, 1, -10, 9, -13, -1, -18, 7, -20, -3, -23, -6), INK);
    p.blob(around(x + 2 * s, y + 5 * s, 11 * s, 14 * s, 0, 5.5, 8).flat(), INK);
    p.blob(around(x + 3 * s, y + 21 * s, 10 * s, 9 * s, 0, 5.5, 8).flat(), GOLD);
    p.line(at(3, 11, 3, 29), { width: 3 * s, press: "swell", wobble: 0 });
    p.blob(at(-17, -18, -6, -21, -3, -10, -8, -3, -16, -6), PAPER);
    p.blob(at(15, 2, 20, 1, 19, 8, 15, 8), PAPER);
    p.leaf(at(-62, 18, -46, -10, -16, -33, 20, -35, 48, -16, 64, 14, 78, 10), at(62, 21, 42, -5, 18, -22, -14, -21, -40, -2, -62, 18));
    for (const [a, b, dx, dy] of [[64, 9, 22, -10], [56, -4, 22, -17], [44, -17, 17, -19], [-48, -6, -14, -9], [-38, -17, -10, -13]]) {
      p.line(at(a, b, a + dx * 0.6, b + dy * 0.4, a + dx, b + dy), { width: 6 * s, press: "flick", wobble: 0.2 });
    }
    p.line(at(-42, 27, -18, 39, 12, 41, 40, 32, 58, 17), { width: 2.6 * s, press: "swell" });
    for (const a of [30, 40, 49]) p.line(at(a, 64 - a * 0.85, a + 6, 73 - a * 0.85), { width: 2.4 * s, press: "flick", wobble: 0 });
    p.line(at(-56, -14, -26, -46, 14, -51, 50, -36, 66, -16), { width: 2.4 * s, press: "swell" });
  }
  p.hatch(at(-66, -30, -52, -50, -40, -52, -58, -14), { angle: 62, gap: 4.4 * s, width: 1.5 * s });
  brow(p, at, s);
  p.hatch(at(-20, 58, 52, 50, 60, 64, -12, 74), { angle: 112, gap: 7 * s, width: 1.8 * s });
}

function tower(p, x, base, tall, hatched = true) {
  const at = placed(x, base, tall / 100);
  p.patch(at(-15, 0, -14, -36, -10, -37, -9, -60, -6, -61, -5, -75, 0, -101, 5, -75, 6, -61, 9, -60, 10, -37, 14, -36, 15, 0));
  if (hatched) p.hatch(at(4, 0, 4, -75, 1, -95, 5, -75, 6, -61, 9, -60, 10, -37, 14, -36, 15, 0), { angle: 58, gap: 2.1, width: 0.7, cross: true, ragged: 0.08 });
  const width = Math.max(0.8, tall / 75);
  for (const side of [-1, 1]) {
    p.edges(at(15 * side, 0, 14 * side, -36, 10 * side, -37, 9 * side, -60, 6 * side, -61, 5 * side, -75, 0, -103), { closed: false, over: 0.6, width, wobble: 0.3 });
  }
  for (const [half, y] of [[15, -36], [10.5, -60], [6.5, -75]]) p.line(at(-half - 1, y, half + 1, y), { width, wobble: 0.3 });
  for (const [y, h] of [[-13, 12], [-45, 10], [-65, 6]]) p.line(at(-4, y, -4, y - h), { width: width * 2.2, press: "letter", wobble: 0 });
  p.line(at(0, -100, 0, -110), { width: width * 0.8, wobble: 0 });
}

function house(p, x, base, w, h, lit) {
  const roof = h * 0.5, side = w * 0.52, d = p.any(-0.6, 0.6);
  const front = [x, base, x, base - h, x + side / 2, base - h - roof + d, x + side, base - h, x + side, base];
  const cover = [x + side / 2, base - h - roof + d, x + w - side / 3, base - h - roof, x + w, base - h, x + side, base - h];
  p.patch([...front.slice(0, 8), ...cover.slice(2, 6), x + w, base, x, base]);
  p.hatch(cover, { angle: 62, gap: 1.9, width: 0.6, ragged: 0.1 });
  p.edges(front, { closed: false, width: 0.9, over: 0.7, wobble: 0.3 });
  p.edges(cover, { width: 0.9, over: 0.5, wobble: 0.3 });
  p.line([x + w, base - h, x + w, base], { width: 0.9 });
  p.line([x + side / 2, base - h * 0.75, x + side / 2, base - h * 0.35], { width: 1.8, press: "letter", paint: lit ? GOLD : INK, wobble: 0 });
  if (w > 15) p.line([x + side + (w - side) / 2, base - h * 0.7, x + side + (w - side) / 2, base - h * 0.35], { width: 1.5, press: "letter", wobble: 0 });
}

function town(p, x0, x1, base, tall, spire, lamp) {
  const keep = tall * 0.17;
  tower(p, spire, base, tall, tall > 30);
  for (let x = x0 - 4, i = 0; x < x1; i++) {
    const w = tall * p.any(0.2, 0.32), h = tall * p.any(0.1, 0.19);
    if (x + w < spire - keep || x > spire + keep) house(p, x, base, w, h, lamp && i === 2);
    x += w * p.any(0.98, 1.12);
  }
}

function water(p, x0, x1, top, bottom, sun, r) {
  const { any } = p;
  p.line([x0, top, x1, top + 0.4], { width: 1.5, wobble: 0.3 });
  const rows = Math.max(2, Math.round((bottom - top) / 5));
  for (const paint of sun === undefined ? [INK] : [GOLD, INK]) {
    for (let i = 0; i < rows; i++) {
      const y = top + 3 + (bottom - top - 4) * (i + any(0, 0.5)) / rows;
      const count = paint === GOLD ? 1 : Math.ceil((x1 - x0) / 70);
      for (let k = 0; k < count; k++) {
        const long = paint === GOLD ? r * any(0.9, 1.7) : any(7, 26), x = paint === GOLD ? sun - long / 2 + any(-4, 4) : x0 + any(0, 1) * (x1 - x0 - long);
        p.line([x, y, x + long / 2, y + any(-0.8, 0.8), x + long, y], { width: paint === GOLD ? 2.4 : 1, press: "swell", paint, wobble: 0.2 });
      }
    }
  }
}

const SLEEVE = [13.5, 11.5, 9.5];
const TRUNK = [18.5, 3, 17, -22, 18, -42, 20, -54, 14, -60.5, 6, -63, 5, -70];
const SIDE = [18, -42, 17, -22, 18.5, 3];
const CROWN = [-4, -68.5, -8, -66, -9, -71, -17, -65, -12.5, -74, -23, -74, -14.5, -81, -25, -86, -14, -89, -20, -98, -8.5, -95, -10, -105, -1, -97.5, 3, -106, 6, -96, 15, -101];
const BACK_HEAD = {
  hair: [...CROWN, 11.5, -91, 19, -90, 13.5, -83, 17.5, -77, 11, -76, 12, -69, 7, -71, 5.5, -66.5, 2, -69, -1, -64.5],
};
const TURNED_HEAD = {
  hair: [...CROWN, 11, -92.5, 20, -91, 13.5, -88, 14, -81, 9, -86, 7.5, -79, 4.5, -84.5, 2, -81, 0, -80, 1, -75, 0, -73, 3.5, -69, -0.5, -69.5, -1, -61],
  face: [2, -88, 13, -88, 13, -81, 14.5, -76, 11.5, -69, 7, -66.5, 1, -70],
  lines: [[13, -84, 13, -80, 14.5, -76, 11.5, -69, 7, -66.5, 3, -69.5], [1, -76, 1.5, -80.5, 5, -80, 4, -75.5, 1.5, -74]],
};
const FIST = {
  shape: [-4, -1, -4.2, 3.5, -8, 8, -8.6, 15, -7, 20.5, -3.6, 21.6, 0, 22.6, 3.8, 21.8, 7.6, 19.5, 8.8, 14, 7.6, 7.5, 4.4, 3, 4, -1],
  lines: [[-4, 21, -4.2, 13.5], [0, 22, 0, 13.5], [4, 21.4, 3.8, 13.5], [-8.4, 13.5, -4, 12.6, -1, 13], [8.6, 13.5, 4, 11.8, -1, 12, -3.5, 9.8, -1.5, 7.4, 3, 7.6]],
};
const GRIP = {
  shape: [-3.6, -1, -4, 5, -7.5, 11, -7.5, 18, -3, 22, 3, 21, 6.5, 17, 6, 10, 3.8, 5, 3.6, -1],
  lines: [[6, 17.5, 0, 17], [6.5, 13.8, 0.5, 13.5], [6, 10.5, 1, 10.2]],
};
const CAMERA = [
  [16, -90, 19, -90, 21, -95, 29, -95, 31, -90, 33, -90, 33, -74, 16, -74],
  [32, -88, 42, -88, 43, -90.5, 54, -91.5, 54, -72.5, 43, -73.5, 42, -76, 32, -76],
];
const STANCES = {
  cheer: { near: [[18, -54], [32, -73], [37, -90]], far: [[-19, -51], [-30, -33], [-17, -21]], side: SIDE, hand: FIST, head: BACK_HEAD },
  shoot: { near: [[18.5, -51], [36, -37], [32, -62]], far: [[-19, -51], [-30, -33], [-17, -21]], side: SIDE, hand: GRIP, head: TURNED_HEAD, hide: true },
  still: { near: [[19, -51], [24.5, -30], [21, 1]], far: [[-19, -51], [-24.5, -30], [-21, 1]], side: [], head: BACK_HEAD },
};
function locks(out, list, bend = 0.16) {
  list.forEach(([x, y], i) => {
    if (!i) return void out.M(x, y);
    const [x0, y0] = list[i - 1], k = i % 2 ? bend : -bend;
    out.Q((x0 + x) / 2 - (y - y0) * k, (y0 + y) / 2 + (x - x0) * k, x, y);
  });
  return out.Z();
}
const mirrored = flat => pairs(flat).reverse().flatMap(([x, y]) => [-x, y]);
function limb(joints, wide) {
  const there = [], back = [], last = joints.length - 1;
  joints.forEach(([x, y], i) => {
    const [x0, y0] = joints[Math.max(0, i - 1)], [x1, y1] = joints[Math.min(last, i + 1)], half = wide[i] / 2 / Math.hypot(x1 - x0, y1 - y0);
    there.push([x - (y1 - y0) * half, y + (x1 - x0) * half]);
    back.push([x + (y1 - y0) * half, y - (x1 - x0) * half]);
  });
  return [there, back];
}
function held([, [x0, y0], [x, y]], shape) {
  const long = Math.hypot(x - x0, y - y0), ux = (x - x0) / long, uy = (y - y0) / long;
  return pairs(shape).map(([across, along]) => [x - uy * across + ux * along, y + ux * across + uy * along]);
}

function person(p, x, y, s, pose) {
  const { near, far, hand, head, hide, side } = STANCES[pose || "still"], at = placed(x, y, s);
  const line = (points, width = 1.5, press = "pen", paint = INK) => p.line(at(...points.flat()), { width: Math.max(0.8, width * s), wobble: 0.15, press, paint });
  const [under, over] = limb(near, SLEEVE), [outer, inner] = limb(far, SLEEVE), palm = hand && held(near, hand.shape);
  const mass = path(), add = (there, back) => spline(spline(mass, pairs(at(...there.flat()))), pairs(at(...back.flat())), true).Z();
  add(outer, [...inner].reverse());
  add(TRUNK, mirrored(TRUNK));
  add(under, [...over].reverse());
  if (palm && !hide) add(palm, palm.slice(0, 1));
  if (head.face) add(head.face, head.face.slice(0, 2));
  p.fill(mass, PAPER);
  const contour = 2.5, cuff = [under[2], over[2]];
  line([5, -69, 6, -63, ...over], contour);
  line([-5, -69, -6, -63, ...outer, ...(side.length ? [-17.5, -15, -18.5, 3] : [])], contour);
  if (side.length) {
    line([...under.slice(1).reverse(), ...side], contour);
    line([-16.5, -43, ...inner.slice(1)], 2);
    line([20.5, -46, 25, -52, 27, -58], 1.1, "flick");
    line([17, -47, 20, -51, 21, -55], 1.1, "flick");
  } else for (const k of [-1, 1]) line([k * 17, -41, k * 18.6, -29, k * 17, -12], 1.5);
  line([-12, 0, -13.5, -28, -11.5, -46, -5, -52, 5, -52, 11.5, -46, 13.5, -28, 12, 0], 2);
  line([-13, -33, 0, -29.5, 13, -33]);
  line([-8.5, -5, -8.5, -19, 0, -20.5, 8.5, -19, 8.5, -5]);
  for (const k of [-1, 1]) line([k * 7.5, -51, k * 9.5, -60], 4, "letter");
  line([0, -33, 0, -26], 3, "letter");
  for (const i of [0, 1, 2, 3, 4, 5]) line([-12.2 - i * 0.2, -44 + i * 3.4, -5 - i * 0.5, -47 + i * 3.2], 1.1, "flick");
  if (head.lines) for (const points of head.lines) line(points);
  if (palm && !hide) {
    line(cuff);
    line(palm, 2.2);
    for (const points of hand.lines) line(held(near, points), 1.3);
  }
  const ink = locks(path(), pairs(at(...head.hair)));
  if (hide) for (const part of CAMERA) ink.add(corners(pairs(at(...part))));
  p.fill(ink, INK);
  line([-9, -83, -6.5, -88, -1, -91, 5, -90], 1.7, "swell", PAPER);
  if (hide) {
    line([39.5, -88, 39.5, -76], 1.7, "swell", PAPER);
    p.blob(at(...palm.flat()));
    line(cuff);
    line(palm, 2.2);
    for (const points of hand.lines) line(held(near, points), 1.3);
  }
}

function disc(p, x, y, r) {
  p.blob(around(x, y, r, r, 0, 5.6, 9).flat(), GOLD, r * 0.03);
  p.ring(x - 0.8, y - 0.6, r + 0.9, r + 0.7, { width: 1.6 });
}

function sky(p, phase, x, y, r, [x0, y0, x1, base]) {
  if (phase === "after") {
    p.hatch([x0, y0, x1, y0, x1, base * 0.72 + y0 * 0.28, x0, base * 0.86 + y0 * 0.14], { angle: 8, gap: 2.7, width: 1.3, press: "swell", ragged: 0.25 });
    p.hatch([x0, y0, x1, y0, x1, y0 + (base - y0) * 0.5, x0, y0 + (base - y0) * 0.62], { angle: -34, gap: 3.3, width: 1, press: "flick", ragged: 0.3 });
    p.blob(around(x, y, r * 1.35, r * 1.35, 0, 5.6, 9).flat(), PAPER, 0.8);
    p.leaf(around(x, y, r, r, -1.2, 1.9 + Math.PI, 9).flat(), around(x + r * 0.42, y - r * 0.2, r * 0.8, r * 0.8, 2.6 + Math.PI * 0.95, -0.2, 7).reverse().flat(), PAPER);
    p.ring(x, y, r, r, { width: 1.5 });
    p.line(around(x + r * 0.5, y - r * 0.1, r * 0.86, r * 0.86, 1.75, 4.5, 6).flat(), { width: 1.3 });
    for (let i = 0; i < 4 + (x1 - x0) / 40; i++) {
      const sx = p.any(x0 + 5, x1 - 5), sy = p.any(y0 + 4, y0 + (base - y0) * 0.55), k = p.any(1.6, 3.2);
      if (Math.hypot(sx - x, sy - y) > r * 1.8) p.patch([sx, sy - k, sx + k * 0.25, sy - k * 0.25, sx + k, sy, sx + k * 0.25, sy + k * 0.25, sx, sy + k, sx - k * 0.25, sy + k * 0.25, sx - k, sy, sx - k * 0.25, sy - k * 0.25]);
    }
    return;
  }
  p.focus(x, y, r * 1.3, r * 1.3, [x0, y0, x1, base], { step: phase === "now" ? 6 : 10, width: phase === "now" ? 1.7 : 1.2 });
  disc(p, x, y, r);
  if (phase === "before") {
    for (const [dx, dy, k] of [[-1.5, 0.35, 1], [0.7, 0.62, 0.8]]) {
      const at = placed(x + dx * r, y + dy * r, r * 0.05 * k);
      p.leaf(at(-16, 4, -12, -3, -5, -4, 0, -10, 8, -9, 11, -3, 19, -2, 22, 4), at(22, 4, 0, 5, -16, 4), PAPER);
      p.line(at(-16, 4, -12, -3, -5, -4), { width: 1 });
      p.line(at(-5, -4, 0, -10, 8, -9, 11, -3), { width: 1 });
      p.line(at(11, -3, 19, -2, 22, 4), { width: 1 });
      p.line(at(-20, 4, 0, 5, 26, 4), { width: 0.9, press: "swell" });
    }
  }
}

function strip(p, x, y, w, h, lean) {
  const points = [x + lean, y - 1, x + w, y - 1 + p.any(-0.8, 0.8), x + w - lean, y + h, x, y + h + p.any(-0.8, 0.8)];
  p.patch(points);
  p.edges(points, { width: 1.5, over: 2, wobble: 0.5 });
  p.hatch([x + w, y + h * 0.5, x + w - lean, y + h, x + w - lean - h * 0.42, y + h], { angle: 128, gap: 2.4, width: 0.7 });
}

function silence(p, t) {
  const { w, h, one, cols, rows } = t;
  const cx = one ? 38 : cols === 4 ? w * 0.56 : w * 0.6, cy = rows === 1 ? 26 : 50, rx = one ? 24 : rows === 1 ? 34 : 42, ry = rows === 1 ? 16 : 28;
  p.panel([4, 4, w - 4, 4, w - 4, h - 4, 4, h - 4], () => {
    const ground = h - (rows === 1 ? 20 : 36);
    p.line([4, ground, w - 4, ground + 1], { width: 1.3 });
    p.hatch([4, 4, w * 0.45, 4, 4, h * 0.5], { angle: 128, gap: 4, width: 0.8 });
    p.hatch([w - 4, h * 0.35, w - 4, ground, w * 0.7, ground], { angle: 2, gap: 4.5, width: 0.7, press: "swell" });
    if (!one) person(p, rows === 1 ? 36 : w * 0.2, h - (rows === 1 ? 2 : 4), rows === 1 ? 0.55 : 0.82, false);
  }, { width: 1.8 });
  p.balloon(cx, cy, rx, ry, ...(one ? [16, 50] : [cx - rx * 1.15, cy + ry * 0.9]));
  for (const dot of [-1, 0, 1]) p.blob(around(cx + dot * rx * 0.4, cy, ry * 0.13, ry * 0.14, 0, 5.2, 6).flat(), INK, 0.3);
}

// Strokes in base 36, x then y: 0 is the left and the top of a letter, 14 its foot. A mark is written 5 lower than it stands.
const STROKES = {
  A: "500e 50ae 2989", B: "101e 1060838617 17779a7d1e", C: "926022072c6e9c", D: "101e 1061976d1e", E: "101e 1080 1767 1e8e",
  F: "101e 1080 1767", G: "926022072c6e9c 5898 989e", H: "101e 909e 1797", I: "101e", J: "606a4e1e0b", K: "101e 9018 469e",
  L: "101e 1e8e", M: "1e10 1069 69b0 b0be", N: "1e10 109e 9e90", O: "5013072d5e9ca78140", P: "101e 1070937718",
  Q: "5013072d5e9ca78140 6bag", R: "101e 1070937718 589e", S: "92501226889c5e0c", T: "00a0 505e", U: "101a5e9a90",
  V: "005e a05e", W: "003e 3e62 629e 9ec0", X: "009e 900e", Y: "0057 a057 575e", Z: "1090 900e 0e9e",
  Б: "101e 1080 16769a7e1e", Г: "101e 1080", Д: "301c 3090 909c 0cbc 0c0g bcbg", Ж: "606e 0067 c067 670e 67ce",
  З: "0240827637 37889b5e0c", И: "101e 1e90 909e", Л: "402a0e 4090 909e", П: "101e 1090 909e", У: "0057 a0683e0e",
  Ф: "606e 6214196bb9b462", Ц: "101e 1eae 909e aeah", Ч: "10154897 909e", Ш: "101e 606e c0ce 1ece",
  Щ: "101e 606e c0ce 1ede dedh", Ъ: "0030 303e 3686aa8e3e", Ы: "101e 16577a5e1e b0be", Ь: "101e 16769a7e1e",
  Э: "024093a78c4e0c 47a7", Ю: "101e 1757 90545a9edad480", Я: "909e 9030133797 570e", Є: "926022072c6e9c 0777",
  Ґ: "121e 1282 8280", Ә: "025093a78d5e1c07a7", Ө: "5013072d5e9ca78140 1797", Ү: "0057 a057 575e", Ұ: "0057 a057 575e 2a8a",
  Қ: "101e 9018 469e 9eah", Ң: "101e 909e 1797 9eah", Һ: "101e 1756989e", Җ: "606e 0067 c067 670e 67ce cedh",
  Ғ: "101e 1080 0767",
  0: "4012071c4e8c977140", 1: "0340 404e", 2: "034082770e 0e9e", 3: "0240827637 37889b5e0c", 4: "600a 0aaa 707e",
  5: "2080 2016 1665996e0d", 6: "8034093e7d9a6718", 7: "0090 90573e", 8: "57144083570a4e9b57", 9: "85480440837a3e",
  ".": "1d1e", ",": "1d0g", ":": "1415 1d1e", ";": "1415 1d0g", "!": "101a 1d1e", "?": "02408275474a 4d4e",
  "-": "1878", "+": "1878 444c", "%": "900e 2002244220 8a6c8eac8a", "/": "800f", "(": "30040a3f", ")": "00343a0f",
  "°": "2002244220", "'": "1013", '"': "1013 4043", "=": "1676 1b7b", "<": "7317 177b", ">": "1377 771b", "*": "444a 1569 6519",
  "×": "157d 751d", "·": "1718", "~": "09274987", "№": "1e10 109e 9e90 c4a6c8e6c4 abeb", $: "92501226889c5e0c 5g5f",
  "€": "926022072c6e9c 0565 0959", "₽": "101e 1070937718 0b7b", "→": "0898 6598 986b", "←": "9808 3508 083b", "↑": "404e 0440 4084",
  "↓": "404e 0a4e 4e8a", "_": "0e8e",
  "\u0300": "3064", "\u0301": "7043", "\u0302": "245074", "\u0303": "23416382", "\u0306": "204380", "\u0308": "2122 7172",
  "\u030a": "5032547250", "\u030b": "4023 8063", "\u030c": "205380", "\u0327": "5j6l4m",
};
const MARK_LOWER = 5;

function written(c) {
  const any = dice(71);
  for (const [char, { wide }] of LETTERS) {
    const top = EM + (wide ? 0 : MARK_LOWER);
    const put = (_, i, [x, y]) => [parseInt(x, 36) * NARROW + any(-0.18, 0.18), parseInt(y, 36) - top + any(-0.18, 0.18)];
    for (let hand = 0; hand < HANDS; hand++) {
      const letter = path();
      for (const stroke of STROKES[char].split(" ")) {
        const points = stroke.match(/../g).map((point, i) => put(null, i, point));
        if (points.length > 2) spline(letter, points);
        else {
          const [[x0, y0], [x1, y1]] = points;
          bow(letter, x0, y0, (x0 + x1) / 2 + any(-0.4, 0.4), (y0 + y1) / 2 + any(-0.4, 0.4), x1, y1);
        }
      }
      c.fill(letter, INK);
    }
  }
}

const { w, h, cols, rows, one } = t, size = `${cols}x${rows}`;
const SHARES = Array.from({ length: SKIES + 1 }, (_, i) => i / SKIES);

const LOOKS = {
  "4x2": { points: [5, 5, 136, 5, 108, 147, 5, 147], quiet: [60, 86, 0.76], loud: [60, 79, 0.76] },
  "4x1": { points: [4, 4, 96, 4, 80, 68, 4, 68], quiet: [42, 42, 0.44], loud: [46, 34, 0.38] },
  "2x2": { points: [5, 106, 147, 94, 147, 147, 5, 147], quiet: [104, 128, 0.42] },
  "2x1": { points: [107, 4, 148, 4, 148, 68, 99, 68], quiet: [122, 40, 0.3] },
};
const PLACES = {
  "4x2": { box: [114, 5, 307, 147], base: 108, x: 266, tall: 84, spire: 284, man: [210, 149, 0.9] },
  "4x1": { box: [85, 4, 308, 68], base: 54, x: 272, tall: 44, spire: 293, man: [216, 72, 0.58] },
  "2x2": { box: [5, 5, 147, 100], base: 76, x: 113, tall: 52, spire: 132, man: [89, 103, 0.6] },
  "2x1": { box: [4, 4, 103, 68], base: 57, x: 86, tall: 34, spire: 74 },
  "1x1": { box: [4, 4, 68, 68], base: 36, x: 28, tall: 26, spire: 53 },
};

function compose(p, phase, { share = SUN_AT, loud = true, part = (_, draw) => draw() } = {}) {
  const night = phase === "after", now = phase === "now", { points, r } = SCENES[size], { box, base, x, tall, spire, man } = PLACES[size];
  const [x0, y0, x1, y1] = box, y = night ? base - r * 2.9 : now ? base - r * 1.1 + r * share : base - r * 2;
  const look = name => part(name, () => {
    const { points, quiet, loud: shouted } = LOOKS[size], [ex, ey, s] = now && loud && shouted || quiet;
    p.panel(points, () => {
      eye(p, ex, ey, s, !night);
      fringe(p, placed(ex, ey, s), s);
    });
  });
  const ground = () => {
    p.patch([x0, base, x1, base, x1, y1, x0, y1]);
    water(p, x0, x1, base, y1, night ? undefined : x, r);
    town(p, x0, x1, base, tall, spire, false);
    if (man) person(p, ...man, now && "shoot");
  };
  const width = one ? 1.6 : 2, top = Math.max(y0 + r * 1.2, y);
  part("under", () => p.patch([-2, -2, w + 2, -2, w + 2, h + 2, -2, h + 2]));
  if (cols === 4) look("under");
  if (now) {
    part("rays", () => {
      p.fill(poly(pairs(points)), PAPER);
      p.focus(x, top, r * 1.3, r * 1.3, [x0, y0, x1, base], { step: 6, width: 1.7 });
    });
    part("sun", () => disc(p, x, top, r));
    part("over", () => {
      p.c.group(() => {
        p.c.clip(poly(pairs(points)));
        ground();
        p.dry();
      });
      p.edges(points, { width, over: 3, wobble: 0.7 });
    });
  } else {
    p.panel(points, () => {
      sky(p, phase, x, top, r, [x0, y0, x1, base]);
      ground();
    }, { width });
  }
  if (cols === 2) look("over");
}

function cheering(p) {
  p.panel([5, 5, 128, 5, 102, 147, 5, 147], () => {
    p.focus(52, 96, 36, 56, [5, 5, 128, 147], { step: 7, width: 1.8 });
    person(p, 47, 152, 0.9, "cheer");
  });
}

// The pen goes through the whole composition and only the wanted part is kept, so each part has the strokes it has in the whole.
const only = (p, wanted) => (name, draw) => {
  p.dry();
  const { c } = p;
  if (name !== wanted) p.c = new Recorder(w, h);
  draw();
  p.dry();
  p.c = c;
};
const drawing = (id, seed, draw) => canvas(0, 0, w, h, c => ink(c, seed, draw), { id });
const part = (id, name, more) => drawing(id, 11, p => compose(p, "now", { ...more, part: only(p, name) }));

const shout = worded => drawing(shoutName(t, worded), 23, p => {
  const { cx, cy, rx, ry, box } = shoutOf(t, worded);
  p.focus(cx, cy, rx * 1.15, ry * 1.15, box, { step: one ? 8 : 4.5, width: one ? 2 : 3 });
  p.burst(cx, cy, rx, ry, { spikes: one ? 11 : 15, width: one ? 1.2 : 1.7 });
});
const page = (head, count) => drawing(pageName(t, head, count), 31, p => {
  if (head) p.hatch([w - 2, 2, w - 2, 30, w - 34, 2], { angle: 130, gap: 2.8, cross: true });
  for (const at of stripsOf(t, head, count)) strip(p, ...at);
});
const pages = () => (rows === 2 ? [false, true] : [false]).flatMap(head => Array.from({ length: mostRows(t) }, (_, i) => page(head, i + 1)));

return [
  one && canvas(0, 0, w, h, written, { id: "letters" }),
  drawing(`before-${size}`, 11, p => compose(p, "before")),
  drawing(`after-${size}`, 11, p => compose(p, "after")),
  part(`under-${size}`, "under", { loud: false }),
  cols === 4 && part(`under-loud-${size}`, "under"),
  ...SHARES.map((share, i) => part(`rays-${size}-${i}`, "rays", { share })),
  part(`sun-${size}`, "sun"),
  part(`over-${size}`, "over"),
  drawing(`silence-${size}`, 31, p => silence(p, t)),
  size === "4x2" && drawing(`cheer-${size}`, 23, cheering),
  shout(true),
  shout(false),
  ...one ? [] : pages(),
].filter(Boolean);
