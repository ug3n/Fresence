// The body of a function that gives the pack's helpers by name.
const PAPER = "mix(surface,#c8a050,0.18)";
const INK = "mix(onSurface,#b08040,0.22)";
const HAND = "drawn@1/BadScript-Subset";
const READABLE = 8.5;
const pigment = (hex, share = 0.82) => `mix(surface,${hex},${share})`;

const LIGHT = {
  before: {
    sky: ["#9fc0cf", "#b9d0d2", "#e9dcb8"], far: "#b3bfc0", hill: "#b9bd92", bank: "#a8a878",
    water: "#a9c7d2", deep: "#6d8a98", earth: "#7d8058", roof: "#c98d70", sun: "#f7dc8c", glow: "#f3e2ae",
  },
  now: {
    sky: ["#cf7f92", "#e58d62", "#f2a63c", "#f8c659"], far: "#a5809f", hill: "#b07a3c", bank: "#6e6334",
    water: "#f3b95a", deep: "#b4552f", earth: "#4c4326", roof: "#b0452c", sun: "#fff0b8", glow: "#ffd778",
  },
  after: {
    sky: ["#41598f", "#5b659a", "#8a78a4", "#cf9496"], far: "#59658f", hill: "#46527a", bank: "#37415f",
    water: "#6d80ae", deep: "#2c3c70", earth: "#262f4c", roof: "#5c4a6c", sun: "#f6ecd0", glow: "#f2c869",
  },
};

// A tremor is taken from a table: a roll for every point of a drawing costs more than the point.
const TREMOR = (() => {
  let s = 7;
  const roll = () => (s = (s * 16807) % 2147483647) / 2147483647;
  return Array.from({ length: 512 }, () => roll() + roll() - 1);
})();
let turn = 0;
let sheet;
const off = a => TREMOR[turn = (turn + 1) & 511] * a;
const between = (a, b) => (a + b) / 2 + off((b - a) / 2);

// One pull of the pen that bends at the points between its ends.
function line(d, p, err = 0.3) {
  const last = p.length - 2;
  d.M(p[0] + off(err), p[1] + off(err));
  let k = turn;
  for (let i = 2; i < last; i += 2) {
    const x = p[i] + TREMOR[++k & 511] * err, y = p[i + 1] + TREMOR[++k & 511] * err;
    if (i + 2 === last) d.Q(x, y, p[last], p[last + 1]);
    else d.Q(x, y, (x + p[i + 2]) / 2, (y + p[i + 3]) / 2);
  }
  turn = k;
  return d;
}

function corners(d, p, err = 0.3) {
  d.M(p[0] + off(err), p[1] + off(err));
  let k = turn;
  for (let i = 2; i < p.length; i += 2) d.L(p[i] + TREMOR[++k & 511] * err, p[i + 1] + TREMOR[++k & 511] * err);
  turn = k;
  return d;
}

function blob(p, err = 0.5) {
  const n = p.length;
  const d = path().M((p[n - 2] + p[0]) / 2, (p[n - 1] + p[1]) / 2);
  for (let i = 0; i < n; i += 2) {
    const x = p[i] + off(err), y = p[i + 1] + off(err);
    d.Q(x, y, (x + p[(i + 2) % n]) / 2, (y + p[(i + 3) % n]) / 2);
  }
  return d.Z();
}

const press = (w, n) => Array.from({ length: n }, () => w * between(0.35, 1.6));
const FIRM = [0.75, 1.25, 0.6, 1.15, 0.8, 1.3, 0.3];
const NIB = [0.8, 1.05, 1.2, 1, 0.55];
const FLICK =[0.9, 1.2, 0.75, 0.15];
const RIDGE = [0.3, 1.1, 0.5, 1.3, 0.75, 1.2, 0.4, 0, 0, 0, 0, 0, 0];
const heavy = (list, w) => list.map(v => v * w);

// The second pass goes over the same outline a little aside, as a hand that looks for the line does.
function ink(c, d, widths, { alpha = 0.95, paint = INK, again = 0, aside = 0.7 } = {}) {
  c.ribbon(d, widths, paint, { alpha });
  for (let i = 0; i < again; i++) {
    c.group(() => {
      c.translate(i % 2 ? -aside : aside, off(0.3) - aside * 0.6);
      c.ribbon(d, widths.map((v, k) => v * (k % 2 ? 0.4 : 0.7)), paint, { alpha: alpha * 0.7 });
    });
  }
}

const noise = (c, size, gain, share, { octaves = 3, seed = 3, hex = "#000000" } = {}) =>
  c.noise({ size, octaves, seed, color: `${hex}@${share}`, gain });

// Paint and ink lie in a layer each, and the tooth of the paper bites both.
const layer = (c, bite, draw) => c.layer({}, () => {
  draw();
  c.fill(sheet, noise(c, 0.62, 5, bite), { blend: "dst-out" });
});

function paper(c) {
  c.fill(sheet, PAPER);
  c.fill(sheet, noise(c, 46, 1.6, 0.2, { seed: 11, hex: "#8a6a3c" }));
  c.fill(sheet, noise(c, 0.62, 2.6, 0.11, { hex: "#2a1c0c" }));
}

// Flat pulls of a wide brush: each is x0, y0, x1, y1, width and tone.
function pulls(c, tones, list, alpha = 0.8) {
  for (const [x0, y0, x1, y1, w, tone] of list) {
    const d = line(path(), [x0, y0, (x0 + x1) / 2, (y0 + y1) / 2 + off(1.5), x1, y1], 0.8);
    c.ribbon(d, [w * 0.85, w, w * 0.93, w * 1.05, w * 0.9], pigment(tones[tone]), { alpha, cap: "butt" });
  }
}

const DRY = 20;
function hairs(c, x, y, w, h, share = 0.7) {
  c.group(() => {
    c.scale(DRY, 1);
    c.fill(rect(x / DRY, y, w / DRY, h), noise(c, 1.9, 5, share, { seed: 21 }), { blend: "dst-out" });
  });
}

const around = (x, y, r) => Array.from({ length: 16 }, (_, i) => {
  const a = (i >> 1) / 8 * Math.PI * 2 + 4;
  return i % 2 ? y + Math.sin(a) * r * 1.06 : x + Math.cos(a) * r * 1.06;
});

// Paints the disc and gives its outline for the pen.
function disc(c, x, y, r, light, phase) {
  const d = phase === "after"
    ? line(path(), [x + r * 0.5, y - r, x - r * 0.9, y - r * 0.9, x - r * 1.1, y + r * 0.6, x - r * 0.2, y + r * 1.25, x + r * 0.9, y + r * 0.75], 0.1)
      .Q(x - r * 0.5, y + r * 0.5, x + r * 0.5, y - r)
    : blob(around(x, y, r), r * 0.05);
  c.fill(d, light.sun);
  return d;
}

const DIGITS = {
  0: [[.4, .03, .1, .06, 0, .62, .16, 1.05, .5, .96, .6, .42, .46, .02, .24, .04]],
  1: [[.04, .32, .18, .2, .32, .02], [.32, .02, .29, .5, .25, 1.01]],
  2: [[.05, .28, .18, -.03, .5, 0, .54, .34, .28, .66, .03, .95], [.03, .95, .18, .87, .38, .97, .62, .91]],
  3: [[.08, .12, .32, -.06, .58, .14, .4, .43, .19, .46], [.19, .46, .5, .45, .62, .84, .3, 1.07, .01, .89]],
  4: [[.3, .02, .17, .33, .03, .63], [.03, .63, .3, .61, .62, .58], [.47, .33, .45, .66, .41, 1.05]],
  5: [[.17, .07, .13, .26, .1, .46], [.1, .46, .38, .28, .64, .6, .46, 1, .17, 1.05, -.01, .89], [.16, .07, .35, .07, .58, .01]],
  6: [[.46, .01, .14, .22, -.03, .78, .2, 1.1, .54, .92, .55, .52, .28, .47, .07, .72]],
  7: [[.03, .09, .28, .11, .57, .04], [.57, .04, .36, .47, .22, 1.02], [.15, .52, .3, .5, .47, .46]],
  8: [[.47, .17, .3, -.06, .03, .13, .2, .43, .56, .66, .45, 1.03, .12, 1.06, -.03, .76, .2, .5, .47, .34, .47, .13]],
  9: [[.48, .2, .27, -.06, .02, .2, .1, .52, .4, .48, .5, .18], [.5, .18, .48, .6, .27, 1.03]],
};
const advance = s => s === "1" ? 0.5 : s === ":" ? 0.32 : 0.72;

// The width tables have no pack fonts: Bad Script is narrower than a strong face, except in capitals.
const narrower = s => /^[0-9: .,-]*$/.test(s) ? 0.93 : s === s.toUpperCase() && s !== s.toLowerCase() ? 1 : 0.86;
const span = s => __measure(s, "strong") * narrower(s);
const said = v => v === undefined || v === null ? "" : String(v);

function word(c, value, x, y, size, { align = "start", room = 1000, tilt = off(1.4), thick = 0.03 } = {}) {
  const s = said(value);
  if (!s) return;
  const fits = Math.max(7, Math.min(size, room / span(s)));
  c.group(() => {
    c.rotate(tilt, x, y);
    c.text(s, x, y, { font: HAND, size: fits, paint: INK, align, max: room, outline: { color: INK, width: fits * thick } });
  });
}

// One line while it stays readable, else the two most even halves.
function lines(value, room, size) {
  const words = said(value).split(" ").filter(Boolean);
  if (!words.length) return [];
  const one = words.join(" ");
  if (words.length < 2 || room / span(one) >= Math.min(size, 10)) return [one];
  let best, longest = Infinity;
  for (let i = 1; i < words.length; i++) {
    const pair = [words.slice(0, i).join(" "), words.slice(i).join(" ")];
    const length = Math.max(span(pair[0]), span(pair[1]));
    if (length < longest) [best, longest] = [pair, length];
  }
  return best;
}

function note(c, value, x, y, size, room, { lift = false, ...more } = {}) {
  const set = lines(value, room, size);
  if (!set.length) return;
  const fits = Math.max(READABLE, Math.min(size, ...set.map(one => room / span(one))));
  const first = lift ? y - (set.length - 1) * fits * 1.05 : y;
  set.forEach((one, i) => word(c, one, x, first + i * fits * 1.05, fits, { ...more, room, tilt: -0.6 }));
}

function figure(d, s, x, y, height) {
  if (s === ":") {
    for (const py of [0.38, 0.82]) corners(d, [x + height * 0.13, y - height * (1 - py), x + height * 0.15, y - height * (0.95 - py)], 0.2);
    return;
  }
  for (const stroke of DIGITS[s]) {
    line(d, stroke.map((v, i) => i % 2 ? y - height + v * height : x + (v + (1 - stroke[i + 1]) * 0.06) * height), height * 0.012);
  }
}

// A value with its digits drawn stroke by stroke and the rest written, as large as `height` and `room` let it be.
function amount(c, value, x, y, height, room, { weight = 0.125, unit = 0.62, sketched = false, align = "start" } = {}) {
  const parts = said(value).match(/[\d:]+|\s+|[^\d:\s]+/g) || [];
  if (!parts.length) return 0;
  const digits = part => /^[\d:]/.test(part);
  const width = size => parts.reduce((sum, part) => sum + (/^\s/.test(part) ? size * 0.15
    : digits(part) ? [...part].reduce((a, ch) => a + advance(ch), 0) * size + size * 0.06
    : span(part) * size * unit + size * 0.08), 0);
  const size = Math.min(height, height * room / width(height));
  const wide = width(size);
  const d = path();
  let at = align === "center" ? x - wide / 2 : align === "end" ? x - wide : x;
  for (const part of parts) {
    if (/^\s/.test(part)) at += size * 0.15;
    else if (digits(part)) {
      for (const ch of part) {
        figure(d, ch, at, y + off(size * 0.03), size * between(0.96, 1.04));
        at += advance(ch) * size;
      }
      at += size * 0.06;
    } else {
      word(c, part, at, y, size * unit, { thick: sketched ? 0.012 : 0.035 });
      at += span(part) * size * unit + size * 0.08;
    }
  }
  if (sketched) ink(c, d, heavy(FIRM, size * weight * 0.5), { again: 2, aside: size * 0.025 });
  else ink(c, d, heavy(NIB, size * weight), { alpha: 1, again: 1, aside: size * 0.03 });
  return wide;
}

// Tufts are x, y, height and the number of blades, each one scribble without lifting the pen.
function tufts(d, list, lean) {
  for (const [x, y, h, n] of list) {
    const p = [];
    for (let i = 0; i < n; i++) {
      const foot = x + (i / n - 0.5) * h * 0.9;
      p.push(foot, y + off(0.8), foot + lean * h + off(h * 0.2), y - h * between(0.45, 1.1));
    }
    corners(d, p, 0.3);
  }
}

function boat(d, x, y, k) {
  line(d, [x - 10 * k, y - 4 * k, x - 5 * k, y - 2.2 * k, x + 4 * k, y - 2.4 * k, x + 10.5 * k, y - 4.8 * k]);
  line(d, [x - 10 * k, y - 4 * k, x - 8 * k, y + 1.4 * k, x + 7 * k, y + 1.4 * k, x + 10.5 * k, y - 4.8 * k]);
  corners(d, [x - 3 * k, y - 2.6 * k, x - 13 * k, y + 2.4 * k]);
  corners(d, [x - 9 * k, y + 2.6 * k, x + 7 * k, y + 2.8 * k]);
  corners(d, [x - 4 * k, y + 4.4 * k, x + 10 * k, y + 4.2 * k]);
}

const CLIMB = { panorama: 24, view: 17, strip: 14, pair: 12, stamp: 8 };
const TURNS = {
  panorama: { before: 188, now: 286, after: 193 },
  view: { before: 500, now: 352, after: 289 },
  strip: { before: 19, now: 375, after: 312 },
  pair: { before: 63, now: 281, after: 272 },
  stamp: { before: 358, now: 501, after: 492 },
};
const sceneName = (cols, rows) => rows === 2 ? cols === 4 ? "panorama" : "view" : cols === 4 ? "strip" : cols === 2 ? "pair" : "stamp";

function scene(c, name, phase, share) {
  const lift = phase === "now" ? CLIMB[name] * (share - 1) : 0;
  const art = (part, dy) => c.art(`${part}-${name}-${phase}`, 0, dy);
  layer(c, 0.32, () => {
    art("sky");
    art("sun", lift);
    art("land");
  });
  layer(c, phase === "now" ? 0.35 : 0.5, () => {
    art("shade");
    art("rim", lift);
    art("pen");
  });
  art("dots");
  // The text is lettered as if the pen had just drawn the scene: art.js throws when a number here is stale.
  turn = TURNS[name][phase];
}

const PLACES = {
  panorama: { over: [18, 26, 16, 150], big: [18, 65, 33, 120], foot: [22, 142, 11, 160] },
  view: { over: [17, 25, 14.5, 122], big: [17, 61, 30, 120], foot: [21, 143, 10, 112] },
  strip: { over: [17, 21, 14, 112], big: [17, 58, 27, 112], lifted: [17, 50, 23, 112], under: [17, 66, 9.5] },
  pair: { over: [16, 20, 13.5, 100], big: [15, 53, 25, 100], lifted: [15, 48, 22, 100], under: [16, 66, 9.5] },
};

const hour = (c, t, { phase: asked = "before", start = "", left = "", lead = "", share = 0, place = "", label = "" }) => {
  const { cols, rows } = t;
  const phase = LIGHT[asked] ? asked : "before";
  const early = phase === "before";
  const counting = phase !== "after" && said(left) !== "";
  const big = said(counting ? left : start);
  const over = said(early && counting && lead ? lead : label);
  const figures = { sketched: early, weight: phase === "now" ? 0.135 : 0.115 };
  const name = sceneName(cols, rows);
  scene(c, name, phase, clamp(share));

  layer(c, 0.16, () => {
    if (name === "stamp") {
      const [count, ...unit] = big.split(" ");
      if (phase === "now" && unit.length) {
        amount(c, count, 13, 38, 26, 44, { weight: 0.14 });
        return word(c, unit.join(" "), 13, 53, 13, { thick: 0.05, room: 40 });
      }
      if (!early) note(c, over, 10, 18, 11, 38, { thick: 0.05 });
      return amount(c, big, 10, 50, 20, 53, { weight: 0.12, sketched: early });
    }
    const at = PLACES[name];
    const under = at.under && early && counting ? [label, start].filter(Boolean).join(", ") : "";
    note(c, over, ...at.over);
    amount(c, big, ...(under ? at.lifted : at.big), figures);
    if (under) word(c, under, ...at.under, { room: 112 });
    if (at.foot) note(c, (counting ? phase === "now" ? [place, start] : [label, place, start] : [place]).filter(Boolean).join(", "), ...at.foot, { lift: true });
  });
};

// A sheet of paint behind a value or a row, as wide as it is asked.
function patch(c, x, y, w, h, hex, alpha = 0.75) {
  const count = Math.max(2, Math.round(h / 17)), wide = h / count;
  pulls(c, [hex], Array.from({ length: count }, (_, i) => {
    const at = y + wide * (i + 0.5), short = w * (i % 2 ? 0.07 : 0.015);
    return [i % 2 ? x + short : x + off(2), at + off(1), i % 2 ? x + w + off(2) : x + w - short, at + off(1), wide * 1.15, 0];
  }), alpha);
  hairs(c, x - 6, y - 4, w + 12, h + 8, 0.5);
}

// The pen over a low bank with grass and, on a wide one, a boat.
function meadow(c, x0, x1, base, high, rowing) {
  const wide = x1 - x0, d = path(), scribble = path();
  ink(c, line(path(), [x0, base, x0 + wide * 0.35, base - 1.4, x0 + wide * 0.7, base + 0.6, x1, base - 0.6]), press(0.9, 9), { again: 1 });
  if (rowing) {
    boat(d, x0 + wide * 0.35, base - 5, 1);
    ink(c, d, heavy(FIRM, 0.9), { again: 1, aside: 0.5 });
  }
  tufts(scribble, [[x0 + wide * 0.16, base + 4, Math.min(9, high * 0.1), 5], [x1 - wide * 0.14, base + 3, Math.min(14, high * 0.13), 6]], -0.15);
  ink(c, scribble, heavy(FIRM, 0.8));
}

const number = (c, t, { value = "", unit = "", label = "", foot = "" }) => {
  const { w, h, cols, rows, one } = t;
  const light = LIGHT.before;
  const tall = rows === 2, broad = cols === 4;
  const [under, over, sunny] = one ? [[7, 8, 58, 34]]
    : tall ? broad ? [[12, 34, 190, 74], [210, 16, 94, 56], [262, 44, 12]] : [[10, 34, w - 20, 74], [70, 8, 76, 30], [124, 26, 8]]
    : broad ? [[8, 22, 170, 36], [200, 7, 104, 34], [282, 20, 7]] : [[8, 22, 128, 36]];
  const room = broad ? 170 : w - 32, footSize = broad ? 13 : 11;
  const footed = lines(foot, room, footSize).length;
  const low = footed ? 123 - 12 * (footed - 1) : 131;
  const ground = one ? null : tall ? broad ? [196, 304, 128] : [10, 142, low] : broad ? [196, 304, 56] : [104, 148, 58];
  let orb;
  layer(c, 0.45, () => {
    patch(c, ...under, light.sky[2], 0.9);
    if (over) patch(c, ...over, light.sky[0], 0.6);
    if (ground) pulls(c, [light.bank], [[ground[0], ground[2] + 4, ground[1], ground[2] + 3, 10, 0]]);
    if (sunny) orb = disc(c, ...sunny, light, "before");
  });
  layer(c, 0.35, () => {
    if (orb) ink(c, orb, press(0.85, 7), { again: 2, aside: 0.9 });
    if (ground) meadow(c, ...ground, h, broad);
  });
  layer(c, 0.16, () => {
    if (one) {
      amount(c, value, 36, 37, 26, 56, { align: "center" });
      word(c, unit, 36, 50, 10, { align: "center", room: 58 });
      word(c, label, 36, 65, 10, { align: "center", room: 60 });
    } else if (!tall) {
      const edge = broad ? 188 : 146;
      word(c, label, 15, 20, 13.5, { room: edge - 30 });
      const wide = amount(c, value, 15, 53, 26, broad ? 110 : 82);
      word(c, unit, 19 + wide, 53, 14, { room: edge - 26 - wide });
      note(c, foot, 15, 67, 10, broad ? 180 : 90);
    } else {
      const middle = broad ? 106 : w / 2;
      note(c, label, 16, 22, broad ? 17 : 14, broad ? 180 : 96);
      amount(c, value, middle, unit ? 86 : 94, broad ? 50 : 44, room, { align: "center" });
      word(c, unit, middle, 105, broad ? 17 : 14, { align: "center", room });
      note(c, foot, broad ? 20 : 16, h - 9, footSize, room, { lift: true });
    }
  });
};

const pairOf = row => Array.isArray(row) ? row : [row.name, row.value];

function empty(c, t, label) {
  const { w, h, one } = t;
  const light = LIGHT.before;
  const cx = w / 2, cy = one ? 34 : h * 0.5;
  const k = one ? 1.4 : h > 100 ? 2.4 : 1.6;
  layer(c, 0.45, () => patch(c, cx - 14 * k, cy - 10 * k, 28 * k, 14 * k, light.water));
  layer(c, 0.3, () => {
    const d = path();
    boat(d, cx, cy, k);
    ink(c, d, heavy(FIRM, 0.7 * k), { again: 2, aside: 0.5 * k });
  });
  layer(c, 0.16, () => note(c, label, cx, h - 7, one ? 10 : 13, w - 14, { align: "center", lift: true }));
}

const list = (c, t, { label = "", rows: all = [] }) => {
  const { w, h, cols, rows, one } = t;
  const light = LIGHT.before;
  if (!all.length) return empty(c, t, label);
  if (one) {
    const [name, value] = pairOf(all[0]);
    layer(c, 0.45, () => patch(c, 7, 9, 58, 36, light.sky[0]));
    return layer(c, 0.16, () => {
      amount(c, value, 36, 39, 26, 54, { align: "center" });
      note(c, name, 36, 62, 11, 60, { align: "center" });
    });
  }
  if (rows === 1 && cols === 4) {
    const shown = all.slice(0, 3), wide = (w - 12) / shown.length;
    layer(c, 0.45, () => shown.forEach((_, i) => patch(c, 7 + i * wide, 27, wide - 8, 36, light.sky[i === 0 ? 2 : 0], i === 0 ? 0.9 : 0.65)));
    return layer(c, 0.16, () => shown.forEach((row, i) => {
      const [name, value] = pairOf(row), x = 6 + i * wide + wide / 2;
      word(c, name, x, 21, 13, { align: "center", room: wide - 12 });
      amount(c, value, x, 55, 24, wide - 20, { align: "center" });
    }));
  }
  const head = rows === 2 ? 34 : 6;
  const shown = all.slice(0, rows === 2 ? 4 : 2);
  const tall = (h - head - 8) / shown.length;
  const size = Math.min(20, tall * 0.62), most = w * 0.4;
  layer(c, 0.45, () => {
    if (rows === 2) pulls(c, light.sky, [[8, 20, Math.min(w - 14, cols === 4 ? 180 : 132), 19, 17, 2]]);
    hairs(c, 0, 0, w, 32);
    patch(c, 7, head + 1, w - 14, Math.min(tall, 34) - 2, light.sky[0], 0.7);
  });
  layer(c, 0.16, () => {
    const rules = path();
    if (rows === 2) word(c, label, 15, 25, 16, { room: w - 30 });
    shown.forEach((row, i) => {
      const [name, value] = pairOf(row), middle = head + 2 + i * tall + tall / 2, low = head + 2 + (i + 1) * tall;
      const taken = amount(c, value, w - 15, middle + size * 0.4, size, most, { align: "end" });
      word(c, name, 15, middle + size * 0.32, Math.min(15, tall * 0.6), { room: w - 40 - taken });
      if (i < shown.length - 1) line(rules, [12, low, w * 0.4, low + off(1.6), w * 0.7, low + off(1.6), w - 12, low], 0.5);
    });
    if (shown.length > 1) ink(c, rules, press(0.75, 9), { alpha: 0.7, again: 1, aside: 0.5 });
  });
};

const COMPOSITIONS = { number, list, hour };

const drawn = (t, { layout = "number", ...facts }) => {
  const composed = COMPOSITIONS[layout];
  if (!composed) throw new Error(`drawn: no layout "${layout}", there is ${Object.keys(COMPOSITIONS).join(", ")}`);
  return {
    plate: PAPER,
    nodes: [canvas(0, 0, t.w, t.h, c => {
      turn = t.cols * 131 + t.rows * 13;
      sheet = rect(-2, -2, t.w + 4, t.h + 4);      paper(c);
      composed(c, t, facts);
    }, { id: "drawn" })],
  };
};
return { drawn };
