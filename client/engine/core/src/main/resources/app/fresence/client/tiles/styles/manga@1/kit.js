// The body of a function that gives the pack's helpers by name.
const INK = "#14110f", PAPER = "#f6f0e2", GOLD = "#ffb01f";
const FACE = "manga@1/BalsamiqSans-BoldItalic";
// The width tables have no pack fonts: a pack text is about this many times as wide as a strong one.
const FACE_WIDER = 1.12, FACE_CAPITAL = 0.7;
const READABLE = 6;
const EM = 14, NARROW = 0.84, GAP = 3, SPACE = 5, BLANK = (SPACE + GAP) * NARROW / EM;
// How the nib is pressed from the start of a stroke to its end.
const PRESS = {
  pen: [0.5, 1.1, 0.8, 1.15, 0.9, 0.4],
  flick: [1.1, 0.9, 0.5, 0.06],
  swell: [0.08, 0.8, 1.15, 0.7, 0.08],
  letter: [0.85, 1.12, 0.92, 1.1, 0.72],
};

// Each letter with its width in base 36, a mark with 0. The ready drawing "letters" has HANDS of each, in this order.
const WIDTHS = "AaB9C9D9E8F8G9H9I2J7K9L8MbN9OaP9QaR9S9TaU9VaWcX9YaZ9" +
  "Б9Г8ДbЖcЗ9И9Л9П9УaФcЦaЧ9ШcЩdЪaЫbЬ9ЭaЮdЯ9Є9Ґ8ӘaӨaҮaҰaҚ9Ң9Һ9Җc" +
  "091529394a5969798998" + ".2,2:2;2!2?8-8+8%a/8(3)3°4'2\"5=8<8>8*8×8·2~8№e$9€9₽9→9←9↑8↓8_8" +
  "\u03000\u03010\u03020\u03030\u03060\u03080\u030a0\u030b0\u030c0\u03270Ғ8";
const HANDS = 3;
const LETTERS = new Map(Array.from({ length: WIDTHS.length / 2 }, (_, at) => [WIDTHS[at * 2], { at, wide: parseInt(WIDTHS[at * 2 + 1], 36) }]));
const TWINS = {
  А: "A", В: "B", С: "C", Е: "E", Н: "H", І: "I", К: "K", М: "M", О: "O", Р: "P", Т: "T", Х: "X", Ј: "J", "\u2013": "-", "\u2014": "-", "\u2212": "-",
  "\u2019": "'", "\u2018": "'", "\u201c": '"', "\u201d": '"', "\u00ab": '"', "\u00bb": '"',
};

const dice = seed => {
  let s = (Math.round(seed) % 2147483646) + 1;
  for (let i = 0; i < 3; i++) s = (s * 16807) % 2147483647;
  return (from = 0, to = 1) => from + (to - from) * ((s = (s * 16807) % 2147483647) / 2147483647);
};
const said = v => v === undefined || v === null ? "" : String(v).toUpperCase().replace(/…/g, "...").trim().normalize("NFC");
function pairs(points) {
  const flat = points.some(Array.isArray) ? points.flat() : points, out = [];
  for (let i = 1; i < flat.length; i += 2) out.push([flat[i - 1], flat[i]]);
  return out;
}

const hundredths = v => Math.round(v * 100) / 100;

const glyphs = new Map();
function glyph(char) {
  if (!glyphs.has(char)) glyphs.set(char, glyphOf(char));
  return glyphs.get(char);
}
function glyphOf(char) {
  const ready = one => LETTERS.get(one) || LETTERS.get(TWINS[one]), whole = ready(char);
  const parts = whole ? [whole] : [...char.normalize("NFD")].map(ready);
  return parts.every(Boolean) && parts[0].wide ? { wide: parts[0].wide, parts: parts.map(part => part.at) } : null;
}

const lettersOf = word => {
  const letters = [...word].map(glyph);
  return letters.every(Boolean) ? letters : null;
};
// In heights of a capital.
const faceWide = word => __measure(word, "strong") * FACE_WIDER / FACE_CAPITAL;
const widths = new Map();
function wide(value) {
  if (!widths.has(value)) widths.set(value, wideOf(value));
  return widths.get(value);
}
function wideOf(value) {
  const words = value.split(" ").map(word => {
    const letters = lettersOf(word);
    return letters ? letters.reduce((sum, letter) => sum + letter.wide + GAP, -GAP) * NARROW / EM : faceWide(word);
  });
  return words.reduce((sum, w) => sum + w, 0) + (words.length - 1) * BLANK;
}

function hyphenated(word, room) {
  const pieces = [];
  while (word.length > 3 && wide(word) > room) {
    let cut = word.length - 2;
    const letters = lettersOf(word), most = room * EM / NARROW - LETTERS.get("-").wide;
    if (letters) {
      let full = 0, fit = 0;
      while (fit < cut && (full += letters[fit].wide + GAP) <= most) fit++;
      cut = Math.max(2, fit);
    } else {
      while (cut > 2 && wide(`${word.slice(0, cut)}-`) > room) cut--;
    }
    pieces.push(`${word.slice(0, cut)}-`);
    word = word.slice(cut);
  }
  return [...pieces, word];
}

/** Lines of words no wider than `room` and the height of their capitals; what does not fit at a readable height ends in "...". */
function setLines(value, height, room, { lines: most = 1, high = Infinity } = {}) {
  const words = said(value).split(/\s+/), widest = Math.max(...words.map(wide));
  const wrap = (words, size) => {
    const lines = [];
    let full = 0;
    for (const word of words) {
      const last = lines.length - 1, joined = full + BLANK + wide(word);
      if (lines.length && !lines[last].endsWith("-") && joined * size <= room) {
        lines[last] += ` ${word}`;
        full = joined;
      } else {
        lines.push(word);
        full = wide(word);
      }
    }
    return lines;
  };
  for (let size = height; size > READABLE; size -= Math.max(0.25, size * 0.04)) {
    if (widest * size > room) continue;
    const lines = wrap(words, size);
    if (lines.length <= most && lines.length * size * 1.5 - size * 0.5 <= high) return { lines, size };
  }
  const size = Math.min(height, READABLE), lines = wrap(words.flatMap(word => hyphenated(word, room / size)), size);
  const count = Math.max(1, Math.min(most, Math.floor((high + size * 0.5) / (size * 1.5))));
  if (lines.length <= count) return { lines, size };
  let last = lines[count - 1].replace(/-$/, "");
  while (last.length > 1 && wide(`${last}...`) * size > room) last = last.slice(0, -1).trimEnd();
  return { lines: [...lines.slice(0, count - 1), `${last}...`], size };
}

// A PathBuilder checks each point by itself, which takes most of the work a drawing may do: strokes are written into its lists.
function segment(p, x0, y0, x1, y1) {
  p.verbs.push("M", "L");
  p.points.push(x0, y0, x1, y1);
}
function bow(p, x0, y0, cx, cy, x1, y1) {
  p.verbs.push("M", "Q");
  p.points.push(x0, y0, cx, cy, x1, y1);
}
function between(points, a, b, c, d) {
  const bx = b[0], by = b[1], cx = c[0], cy = c[1];
  points.push(bx + (cx - a[0]) / 6, by + (cy - a[1]) / 6, cx - (d[0] - bx) / 6, cy - (d[1] - by) / 6, cx, cy);
}
function spline(p, list, go = false) {
  const { verbs, points } = p, last = list.length - 1;
  verbs.push(go ? "L" : "M");
  points.push(list[0][0], list[0][1]);
  for (let i = 0; i < last; i++) {
    verbs.push("C");
    between(points, list[i ? i - 1 : 0], list[i], list[i + 1], list[i + 2 > last ? last : i + 2]);
  }
  return p;
}
function loopOf(p, list) {
  const { verbs, points } = p, n = list.length;
  verbs.push("M");
  points.push(list[0][0], list[0][1]);
  for (let i = 0; i < n; i++) {
    verbs.push("C");
    between(points, list[(i + n - 1) % n], list[i], list[(i + 1) % n], list[(i + 2) % n]);
  }
  verbs.push("Z");
  return p;
}
function corners(list) {
  const p = path(), { verbs, points } = p;
  for (let i = 0; i < list.length; i++) {
    verbs.push(i ? "L" : "M");
    points.push(list[i][0], list[i][1]);
  }
  verbs.push("Z");
  return p;
}
const around = (cx, cy, rx, ry, from = 0, to = Math.PI * 2, count = 9) =>
  Array.from({ length: count }, (_, i) => from + (to - from) * i / (count - 1)).map(a => [cx + Math.cos(a) * rx, cy + Math.sin(a) * ry]);

class Pen {
  constructor(c, seed) {
    this.c = c;
    this.any = dice(seed);
    this.wet = new Map();
    this.paint = INK;
  }
  dry() {
    for (const { path: strokes, width, press, paint } of this.wet.values()) {
      this.c.ribbon(strokes, PRESS[press].map(v => hundredths(v * width)), paint, press === "pen" ? {} : { cap: "butt" });
    }
    this.wet = new Map();
  }
  // Strokes of one paint, press and width are one command: what lies under them has to be dry first.
  strokes(width, press, paint) {
    if (paint !== this.paint) this.dry();
    this.paint = paint;
    const step = width < 1.6 ? 2 : 5, drawn = Math.max(3, Math.round(width * 10 / step) * step), key = press + drawn;
    let held = this.wet.get(key);
    if (!held) this.wet.set(key, held = { path: path(), width: drawn / 10, press, paint });
    return held.path;
  }
  line(points, { width = 1.4, press = "pen", paint = INK, wobble = 0.5 } = {}) {
    const { any } = this, list = pairs(points), out = this.strokes(width, press, paint);
    const shaken = ([x, y]) => [x + any(-wobble, wobble), y + any(-wobble, wobble)];
    if (list.length > 2) return void spline(out, list.map(shaken));
    const [[x0, y0], [x1, y1]] = list, long = Math.hypot(x1 - x0, y1 - y0), parts = Math.ceil(long / 34);
    if (long < 9) return void segment(out, x0, y0, x1, y1);
    const on = (t, by) => [x0 + (x1 - x0) * t - (y1 - y0) / long * by, y0 + (y1 - y0) * t + (x1 - x0) / long * by];
    if (parts < 2) {
      const [cx, cy] = on(any(0.35, 0.65), any(-2, 2) * wobble);
      return void bow(out, x0, y0, cx, cy, x1, y1);
    }
    spline(out, Array.from({ length: parts + 1 }, (_, i) => on(i / parts, i % parts ? any(-1, 1) * wobble : 0)));
  }
  edges(points, { over = 0, closed = true, ...more } = {}) {
    const list = pairs(points);
    for (let i = 0; i < list.length - (closed ? 0 : 1); i++) {
      const [x0, y0] = list[i], [x1, y1] = list[(i + 1) % list.length], long = Math.hypot(x1 - x0, y1 - y0) || 1;
      const ux = (x1 - x0) / long * over, uy = (y1 - y0) / long * over;
      this.line([x0 - ux, y0 - uy, x1 + ux, y1 + uy], more);
    }
  }
  place(name, seed) {
    this.dry();
    this.c.art(name);
    this.any = dice(seed);
  }
  fill(shape, paint) {
    this.dry();
    this.c.fill(shape, paint);
  }
  patch(points, paint = PAPER) { this.fill(corners(pairs(points)), paint); }
  blob(points, paint = PAPER, wobble = 0) {
    this.fill(loopOf(path(), pairs(points).map(([x, y]) => [x + this.any(-wobble, wobble), y + this.any(-wobble, wobble)])), paint);
  }
  leaf(there, back, paint = INK) { this.fill(spline(spline(path(), pairs(there)), pairs(back), true).Z(), paint); }
  ring(cx, cy, rx, ry, { from = this.any(0, 6), turn = 1.06, ...more } = {}) {
    this.line(around(cx, cy, rx, ry, from, from + turn * Math.PI * 2, 10).map(([x, y], i) => [x + i * 0.04, y - i * 0.05]), more);
  }
  hatch(points, { angle = 50, gap = 3, width = 0.7, cross = false, press = "flick", paint = INK, ragged = 0.2 } = {}) {
    const { any } = this, list = pairs(points), turn = angle * Math.PI / 180, ux = Math.cos(turn), uy = Math.sin(turn);
    const along = list.map(([x, y]) => x * ux + y * uy), across = list.map(([x, y]) => y * ux - x * uy);
    const last = Math.max(...across), n = list.length;
    for (let o = Math.min(...across) + gap * any(0.3, 0.8); o < last; o += gap * any(0.75, 1.25)) {
      const hits = [];
      for (let i = 0, j = n - 1; i < n; j = i++) {
        const p = across[i], q = across[j];
        if (p <= o !== q <= o) hits.push(along[i] + (along[j] - along[i]) * (o - p) / (q - p));
      }
      if (hits.length > 2) hits.sort((a, b) => a - b);
      else if (hits[0] > hits[1]) hits.reverse();
      for (let i = 0; i + 1 < hits.length; i += 2) {
        const long = hits[i + 1] - hits[i], s = hits[i] + long * any(0, ragged * 0.3), e = hits[i + 1] - long * any(-0.04, ragged);
        if (e - s < 0.8) continue;
        const lean = o + any(-0.35, 0.35), stroke = this.strokes(width * any(0.8, 1.25), press, paint);
        segment(stroke, s * ux - o * uy, s * uy + o * ux, e * ux - lean * uy, e * uy + lean * ux);
      }
    }
    if (cross) this.hatch(points, { angle: angle + 62, gap: gap * 1.15, width: width * 0.9, press, paint, ragged });
  }
  focus(cx, cy, rx, ry, [x0, y0, x1, y1], { step = 7, width = 2.2, paint = INK } = {}) {
    const { any } = this;
    for (let a = any(0, step); a < 360; a += step * any(0.5, 1.5)) {
      const ux = Math.cos(a * Math.PI / 180), uy = Math.sin(a * Math.PI / 180);
      const edge = Math.min(ux > 0 ? (x1 - cx) / ux : ux < 0 ? (x0 - cx) / ux : 1e4, uy > 0 ? (y1 - cy) / uy : uy < 0 ? (y0 - cy) / uy : 1e4);
      const gap = 1 / Math.hypot(ux / rx, uy / ry) * any(1.05, 1.6);
      if (edge - gap < 6) continue;
      segment(this.strokes(width * any(0.3, 1.3), "flick", paint), cx + ux * edge, cy + uy * edge, cx + ux * gap, cy + uy * gap);
    }
  }
  panel(points, draw, { paint = PAPER, width = 2, over = 3 } = {}) {
    this.dry();
    const shape = poly(pairs(points));
    this.c.group(() => {
      this.c.clip(shape);
      this.c.fill(shape, paint);
      draw(this);
      this.dry();
    });
    if (width) this.edges(points, { width, over, wobble: 0.7 });
  }
  box(x, y, w, h, { paint = PAPER, width = 1.3 } = {}) {
    const { any } = this, d = () => any(-0.9, 0.9);
    const points = [x + d(), y + d(), x + w + d(), y + d(), x + w + d(), y + h + d(), x + d(), y + h + d()];
    this.patch(points, paint);
    this.edges(points, { width, over: 1.6 });
  }
  balloon(cx, cy, rx, ry, tx, ty, { width = 1.7 } = {}) {
    const { any } = this, a = Math.atan2((ty - cy) / ry, (tx - cx) / rx), open = Math.min(0.3, 7 / Math.min(rx, ry));
    const ring = around(cx, cy, rx, ry, a + open, a + Math.PI * 2 - open, 11).map(([x, y]) => [x + any(-0.8, 0.8), y + any(-0.8, 0.8)]);
    const first = ring[0], last = ring[10], bend = [(cx + tx) / 2 + rx * 0.1, (cy + ty) / 2 + ry * 0.35];
    const mid = ([x, y]) => [(x + tx) / 2 + (bend[0] - (x + tx) / 2) * 0.15, (y + ty) / 2 + (bend[1] - (y + ty) / 2) * 0.15];
    this.fill(spline(path(), ring).L(tx, ty).Z(), PAPER);
    this.line(ring, { width, wobble: 0 });
    this.line([last, mid(last), [tx, ty]], { width: width * 0.9, press: "flick", wobble: 0 });
    this.line([first, mid(first), [tx, ty]], { width: width * 0.9, press: "flick", wobble: 0 });
  }
  burst(cx, cy, rx, ry, { spikes = 15, width = 1.5, paint = PAPER } = {}) {
    const { any } = this, step = Math.PI * 2 / spikes, turn = any(0, 1);
    const on = (t, k) => [cx + Math.cos(t) * rx * k, cy + Math.sin(t) * ry * k];
    const tips = Array.from({ length: spikes }, (_, i) => [on(turn + i * step + any(-0.06, 0.06), any(1.12, 1.4)), on(turn + (i + 0.5) * step, any(0.94, 1.02))]);
    this.patch(tips.flat(2), paint);
    const out = this.strokes(width, "pen", INK);
    tips.forEach(([tip, dip], i) => {
      const next = tips[(i + 1) % spikes][0], pull = ([x, y], k) => [x + (cx - x) * k, y + (cy - y) * k];
      out.M(...tip).Q(...pull([(tip[0] + dip[0]) / 2, (tip[1] + dip[1]) / 2], 0.04), ...pull(dip, -0.02));
      out.M(...next).Q(...pull([(next[0] + dip[0]) / 2, (next[1] + dip[1]) / 2], 0.04), ...pull(dip, 0.02));
    });
  }
  swash(x0, y0, x1, y1, thick, { paint = GOLD, hairs = 4 } = {}) {
    const { any } = this, each = thick / hairs;
    for (let i = 0; i < hairs; i++) {
      const o = (i - (hairs - 1) / 2) * each, trim = any(0, 0.12) * (x1 - x0);
      this.line([x0 + any(0, 5), y0 + o, (x0 + x1) / 2, (y0 + y1) / 2 + o + any(-1, 1), x1 - trim, y1 + o], { width: each * 1.5, paint, press: "pen", wobble: 0.3 });
    }
  }
  word(value, x, y, height, { align = "start", room = Infinity, weight = 0.15, paint = INK, halo = 0, tilt = 0 } = {}) {
    const text = said(value);
    if (!text) return 0;
    this.dry();
    const { c, any } = this, full = wide(text), size = Math.min(height, room / full), s = size / EM;
    const left = x - full * size * (align === "center" ? 0.5 : align === "end" ? 1 : 0);
    const lean = Math.tan(tilt * Math.PI / 180), parts = [], face = [], written = new Map(), first = Math.floor(any(0, HANDS));
    let at = left;
    for (const word of text.split(" ")) {
      const letters = lettersOf(word);
      if (!letters) {
        face.push([word, at]);
        at += faceWide(word) * size;
      } else {
        for (const letter of letters) {
          const count = written.get(letter) || 0, hand = (first + count) % HANDS;
          const foot = y + any(-0.03, 0.03) * size + (at - x) * lean, high = s * any(0.95, 1.06), turn = any(-1.7, 0.9);
          written.set(letter, count + 1);
          for (const part of letter.parts) parts.push(part * HANDS + hand, hundredths(at), hundredths(foot), hundredths(s), hundredths(high), hundredths(turn));
          at +=(letter.wide + GAP) * NARROW * s;
        }
        at -= GAP * NARROW * s;
      }
      at += (SPACE + GAP) * NARROW * s;
    }
    const nib = Math.max(0.85, size * weight);
    if (parts.length) {
      const strokes = c.joined("letters", parts);
      if (halo) c.stroke(strokes, PAPER, { width: nib + halo * 2, cap: "round", join: "round" });
      c.ribbon(strokes, PRESS.letter.map(v => hundredths(v * nib)), paint);
    }
    for (const [word, from] of face) {
      c.text(word, from, y + (from - x) * lean, { font: FACE, size: size / FACE_CAPITAL, paint, ...(halo ? { outline: { color: PAPER, width: halo } } : {}) });
    }
    return full * size;
  }
  /** Lines of words around `y`, their middle; gives how tall and wide they came out. */
  say(value, x, y, height, room, { lines = 1, high, ...more } = {}) {
    if (!said(value)) return { tall: 0, wide: 0 };
    const set = setLines(value, height, room, { lines, high }), step = set.size * 1.5, tall = step * set.lines.length - set.size * 0.5;
    set.lines.forEach((line, i) => this.word(line, x, y - tall / 2 + set.size + i * step, set.size, { room, ...more }));
    return { tall, wide: Math.max(...set.lines.map(line => wide(line) * set.size)) };
  }
  note(value, x, y, height, room, { lines = 1, high, align = "start", up = false } = {}) {
    if (!said(value)) return 0;
    const set = setLines(value, height, room - 9, { lines, high }), w = Math.max(...set.lines.map(line => wide(line) * set.size)) + 9;
    const tall = set.lines.length * set.size * 1.5 + 4, left = x - (align === "center" ? w / 2 : align === "end" ? w : 0), top = up ? y - tall : y;
    this.box(left, top, w, tall);
    this.say(value, left + w / 2, top + tall / 2, set.size, w - 8, { lines, high, align: "center" });
    return tall;
  }
}

const ink = (c, seed, draw) => {
  const pen = new Pen(c, seed);
  draw(pen);
  pen.dry();
};

const big = (p,value, x, y, height, room, more) => p.say(value, x, y, height, room, { align: "center", weight: 0.17, ...more });

function speech(p, cx, cy, rx, ry, tail, over, value, night) {
  p.balloon(cx, cy, rx, ry, ...tail);
  const top = said(over), many = !/^\S{1,6}$/.test(said(value)) && ry > 26;
  if (top) p.say(top, cx, cy - ry * (many ? 0.6 : 0.52), Math.min(9, ry * 0.25), rx * 1.25, { align: "center" });
  const set = big(p, value, cx, cy + (top ? ry * 0.18 : 0), ry * (top ? 0.72 : 0.84), rx * 1.5, { lines: many ? 2 : 1, high: ry * (top ? 1.05 : 1.2) });
  if (night) p.swash(cx - set.wide * 0.4, cy + ry * 0.72, cx + set.wide * 0.4, cy + ry * 0.68, 2.4, { hairs: 2 });
}

const SCENES = {
  "4x2": { points: [142, 5, 307, 5, 307, 147, 114, 147], r: 32 },
  "4x1": { points: [101, 4, 308, 4, 308, 68, 85, 68], r: 18 },
  "2x2": { points: [5, 5, 147, 5, 147, 88, 5, 100], r: 22 },
  "2x1": { points: [4, 4, 103, 4, 95, 68, 4, 68], r: 14 },
  "1x1": { points: [4, 4, 68, 4, 68, 68, 4, 68], r: 11 },
};
// Rays are ready for each tenth of the hour, the sun for one place, from where it goes down with the time.
const SKIES = 10, SUN_AT = 0.4;
function goldenHour(c, size, share, loud) {
  const { points, r } = SCENES[size];
  c.art(`under${loud ? "-loud" : ""}-${size}`);
  c.group(() => {
    c.clip(poly(pairs(points)));
    c.art(`rays-${size}-${Math.round(share * SKIES)}`);
    c.art(`sun-${size}`, 0, r * (share - SUN_AT));
  });
  c.art(`over-${size}`);
}

// Seeds of what is drawn in a run over the ready art.
const WORDS = {
  before: { "4x2": 1275680450, "4x1": 1766501762, "2x2": 2054425700, "2x1": 1791701888, "1x1": 1424523587 },
  now: { "4x2": 252942007, "4x1": 588689592, "2x2": 1380736951, "2x1": 1291627574, "1x1": 1043554116 },
  after: { "4x2": 394031729, "4x1": 1813711128, "2x2": 640860782, "2x1": 1156568348, "1x1": 37465870 },
  silence: { "4x2": 1987294312, "4x1": 796989180, "2x2": 1064424277, "2x1": 690291389, "1x1": 983662251 },
  cheer: 1283463246,
  number: 23,
  list: 31,
};
const sized = t => `${t.cols}x${t.rows}`;

const hour = (c, t, { phase = "before", start = "", left = "", lead = "", share = 0, place = "", label = "", sound = "" }) => ink(c, (WORDS[phase] || WORDS.before)[sized(t)], p => {
  const { cols, rows, one } = t, size = sized(t);
  const night = phase === "after", now = phase === "now", counting = !night && said(left) !== "";
  const value = counting ? left : start, over = !night && !now && counting ? lead : label;
  const rest = (counting ? [place, start] : [place]).filter(Boolean).join(", ");
  if (now) goldenHour(c, size, clamp(share), cols === 4 && said(sound) !== "");
  else c.art(`${night ? "after" : "before"}-${size}`);
  if (one) {
    p.box(6, 39, 60, 27);
    if (said(label) || said(over)) p.say(said(label) || over, 36, 45.5, 6.5, 53, { align: "center" });
    return void big(p, value, 36, said(label) || said(over) ? 57 : 52.5, 11, 54);
  }
  if (rows === 1 && cols === 2) {
    speech(p, 42, 27, 34, 19, [72, 44], over, value, night);
    return void p.note(rest, 8, 66, 6.5, 84, { up: true });
  }
  if (rows === 1) {
    speech(p, 150, 28, 45, 20, [200, 36], over, value, night);
    p.note(rest, 102, 66, 6.5, 92, { up: true });
    if (now) p.word(sound, 13, 66, 12, { weight: 0.2, halo: 1.8, tilt: -5, room: 62 });
    return;
  }
  if (cols === 2) {
    speech(p, 42, 36, 33, 27, [75, 52], over, value, night);
    if (now) p.word(sound, 11, 126, 15, { weight: 0.2, halo: 2, tilt: -5, room: 58 });
    return void p.note(rest, 9, 144, 6.8, now && said(sound) ? 64 : 76, { up: true, lines: now && said(sound) ? 1 : 2 });
  }
  speech(p, 180, 41, 39, 31, [202, 66], over, value, night);
  p.note(rest, 303, 143, 7.5, 66, { up: true, align: "end", lines: 2 });
  if (now) p.word(sound, 52, 141, 24, { weight: 0.2, halo: 2.6, tilt: -7, room: 112 });
});

const CUT = { 2: 72, 4: 158 };
function shoutOf({ w, h, cols, rows, one }, worded) {
  if (one) return { cx: 36, cy: worded ? 27 : 36, rx: 25, ry: worded ? 19 : 24, box: [4, 4, 68, 68], tall: worded ? 19 : 24 };
  if (!worded) return { cx: w / 2, cy: h / 2, rx: Math.min(w * 0.3, h * 0.62), ry: h * 0.33, box: [5, 5, w - 5, h - 5], tall: h * 0.36 };
  if (rows === 1) return { cx: (CUT[cols] + w) / 2 + 1, cy: 36, rx: cols === 2 ? 29 : 52, ry: 22, box: [CUT[cols] - 1, 4, w - 4, 68], tall: 26 };
  return cols === 2 ? { cx: 76, cy: 54, rx: 50, ry: 33, box: [5, 5, 147, 110], tall: 36 } : { cx: 214, cy: 76, rx: 62, ry: 44, box: [108, 5, 307, 147], tall: 50 };
}
const shoutName = (t, worded) => `shout-${sized(t)}${worded ? "" : "-bare"}`;

const number = (c, t, { value = "", unit = "", label = "", foot = "" }) => ink(c, WORDS.number, p => {
  const { w, h, cols, rows, one } = t;
  const worded = said(label) !== "" || !one && said(foot) !== "";
  const shout = () => {
    const { cx, cy, rx, ry, tall } = shoutOf(t, worded);
    p.place(shoutName(t, worded), WORDS.number);
    const room = said(unit) ? ry * (ry < 30 ? 0.9 : 1.02) : tall;
    const size = Math.min(tall, room, rx * 1.55 / wide(said(value) || "0")), mid = said(unit) ? cy - ry * 0.18 : cy, half = wide(said(value) || "0") * size / 2;
    p.swash(cx - half - 4, mid + size * 0.36, cx + half + 5, mid + size * 0.22, size * 0.34);
    big(p, value, cx, mid, size, rx * 1.6, { weight: 0.19 });
    p.say(unit, cx, cy + ry * 0.62, Math.max(READABLE, ry * 0.24), rx * 1.25, { align: "center" });
  };
  p.patch([-2, -2, w + 2, -2, w + 2, h + 2, -2, h + 2]);
  if (one) {
    p.panel([4, 4, 68, 4, 68, 68, 4, 68], shout, { width: 1.6 });
    return void p.note(label, 36, 66, 6.6, 62, { align: "center", up: true, lines: 2, high: 16 });
  }
  if (!worded) return void p.panel([5, 5, w - 5, 5, w - 5, h - 5, 5, h - 5], shout);
  const words = (x, y, room, high, size) => {
    const head = p.say(label, x, y + (said(foot) ? high * 0.3 : high * 0.5), size, room, { lines: 3, high: high * (said(foot) ? 0.56 : 0.95), halo: 1.4 });
    if (said(foot)) {
      if (said(label) && high > 40) p.line([x, y + high * 0.67, x + Math.min(room, head.wide), y + high * 0.65], { width: 1.6 });
      p.say(foot, x, y + high * 0.85, Math.min(size * 0.72, 9), room, { lines: 2, high: high * 0.3, halo: 1.4 });
    }
  };
  if (rows === 1) {
    const cut = CUT[cols];
    p.panel([4, 4, cut + 5, 4, cut - 6, 68, 4, 68], () => p.hatch([cut + 5, 4, cut, 26, cut - 24, 4], { gap: 2.6, angle: 130, cross: true }));
    p.panel([cut + 10, 4, w - 4, 4, w - 4, 68, cut - 1, 68], shout);
    return words(10, 9, cut - 17, 54, cols === 2 ? 11 : 15);
  }
  if (cols === 2) {
    p.panel([5, 5, 147, 5, 147, 100, 5, 110], shout);
    p.panel([5, 116, 147, 106, 147, 147, 5, 147], () => p.hatch([147, 114, 147, 147, 112, 147], { gap: 2.8, angle: 50, cross: true }));
    return words(11, 115, 122, 29, 11);
  }
  p.place("cheer-4x2", WORDS.cheer);
  p.panel([134, 5, 307, 5, 307, 147, 108, 147], shout);
  p.note(label, 9, 9, 9, 108, { lines: 2 });
  p.note(foot, 303, 143, 7.5, 120, { align: "end", up: true });
});

const pairOf = row => Array.isArray(row) ? row : [row.name, row.value];

const mostRows = ({ cols, rows }) => rows === 2 ? 4 : cols === 4 ? 3 : 2;
function stripsOf({ w, h, cols, rows }, head, count) {
  if (rows === 1 && cols === 4) {
    const room = (w - 8) / count;
    return Array.from({ length: count }, (_, i) => [4 + i * room + (i ? 1 : 0), 4, room + (i < count - 1 ? 4 : 0), 64, i ? 8 : 0.01]);
  }
  const top = head ? 36 : 4, tall = (h - top - 1) / count;
  return Array.from({ length: count }, (_, i) => [5, top + i * tall, w - 10, tall - 4, 4]);
}
const pageName = (t, head, count) => `page-${sized(t)}-${head ? "head-" : ""}${count}`;

const list = (c, t, { label = "", rows: all = [] }) => ink(c, WORDS.list, p => {
  const { w, h, cols, rows, one } = t;
  p.patch([-2, -2, w + 2, -2, w + 2, h + 2, -2, h + 2]);
  if (!all.length) {
    p.place(`silence-${sized(t)}`, WORDS.silence[sized(t)]);
    return void p.note(label, one ? 36 : w - 8, h - 7, one ? 6.6 : 9, one ? 60 : w * 0.66, { align: one ? "center" : "end", up: true, lines: rows === 1 ? 1 : 2 });
  }
  const first = (value, x, y, size, room, align) => {
    const long = Math.min(room, wide(said(value)) * size), from = align === "end" ? x - long : x - long / 2;
    if (said(value)) p.swash(from - 3, y + size * 0.42, from + long + 4, y + size * 0.32, size * 0.4, { hairs: 3 });
  };
  if (one) {
    const [name, value] = pairOf(all[0]);
    return p.panel([4, 4, 68, 4, 68, 68, 4, 68], () => {
      p.hatch([4, 4, 26, 4, 4, 26], { angle: 130, gap: 2.6, cross: true });
      p.hatch([68, 46, 68, 68, 46, 68], { angle: 130, gap: 2.6, cross: true });
      first(value, 36, 23, 19, 52);
      big(p, value, 36, 23, 20, 52, { weight: 0.19, halo: 2 });
      p.line([9, 39, 63, 38], { width: 1.5 });
      p.say(name, 36, 53, 8.5, 55, { lines: 2, high: 20, align: "center", halo: 1.6 });
    }, { width: 1.6 });
  }
  const head = rows === 2 && said(label) !== "", shown = all.slice(0, mostRows(t));
  if (head) {
    const set = p.say(label, 11, 17, 14, w - 24, { weight: 0.19 });
    p.line([8, 29, 12 + set.wide, 27.5], { width: 2.2 });
    p.line([14, 32, 4 + set.wide, 31], { width: 1.1, press: "flick" });
  }
  p.place(pageName(t, head, shown.length), WORDS.list);
  if (rows === 1 && cols === 4) {
    const room = (w - 8) / shown.length;
    return shown.forEach((row, i) => {
      const [name, value] = pairOf(row), x = 4 + i * room;
      if (!i) first(value, x + room / 2, 49, 21, room - 26);
      big(p, value, x + room / 2, 49, 21, room - 26, { weight: 0.18, halo: 1.6 });
      p.say(name, x + room / 2 + 2, 20, 9, room - 24, { lines: 2, high: 20, align: "center" });
    });
  }
  const strips = stripsOf(t, head, shown.length);
  shown.forEach((row, i) => {
    const [name, value] = pairOf(row), [, y, , high] = strips[i], mid = y + high / 2, size = Math.min(22, high * (i ? 0.56 : 0.64));
    const taken = Math.min(w * 0.42, wide(said(value)) * size);
    if (!i) first(value, w - 18, mid, size, taken, "end");
    big(p, value, w - 18, mid, size, taken, { align: "end", halo: 1.6 });
    p.say(name, 15, mid, Math.min(12, high * 0.46), w - 44 - taken, { lines: 2, high: high - 5 });
  });
});

const COMPOSITIONS = { number, list, hour };

const manga = (t, { layout = "number", ...facts }) => {
  const composed = COMPOSITIONS[layout];
  if (!composed) throw new Error(`manga: no layout "${layout}", there is ${Object.keys(COMPOSITIONS).join(", ")}`);
  return { plate: PAPER, nodes: [canvas(0, 0, t.w, t.h, c => composed(c, t, facts), { id: "manga" })] };
};
return { manga, ink };
