var __outlines = [], __known = new Map(), __recording = false, __placed = false;

const __POINTS = { M: 1, L: 1, Q: 2, C: 3, Z: 0 };
const __PER_UNIT = 10, __PER_UNIT_MAX = 1000, __PATTERN_FINER = 10, __FARTHEST = 1e6;

function __begin() {
  __outlines = [];
  __known = new Map();
  __recording = false;
  __placed = false;
}

const __finite = (v, what) => {
  if (typeof v !== "number" || !Number.isFinite(v)) throw new Error(`canvas: ${what} is not a number`);
  return v;
};
const __maybe = (v, what) => v === undefined ? undefined : __finite(v, what);
const __colour = c => {
  if (typeof c !== "string") throw new Error("canvas: a colour is a string");
  return c;
};

const __near = v => typeof v === "number" && v <= __FARTHEST && v >= -__FARTHEST;

// A call of M, L, Q or C with good points makes no array and no iterator: a drawing has thousands of them.
class PathBuilder {
  constructor() { this.verbs = []; this.points = []; this.from = 0; }
  get at() {
    const { verbs, points } = this;
    if (!points.length) return [0, 0];
    const last = verbs[verbs.length - 1] === "Z" ? this.from : points.length - 2;
    return [points[last], points[last + 1]];
  }
  put(verb, xy) {
    if (!this.verbs.length && verb !== "M") throw new Error("canvas: a path begins with M");
    for (let i = 0; i < xy.length; i++) {
      if (!__near(xy[i])) {
        __finite(xy[i], "a point of a path");
        throw new Error("canvas: a point of a path is too far");
      }
    }
    if (verb === "M") this.from = this.points.length;
    this.verbs.push(verb);
    for (let i = 0; i < xy.length; i++) this.points.push(xy[i]);
    return this;
  }
  M(x, y) {
    if (!__near(x) || !__near(y)) return this.put("M", [x, y]);
    this.from = this.points.length;
    this.verbs.push("M");
    this.points.push(x, y);
    return this;
  }
  L(x, y) {
    if (!this.verbs.length || !__near(x) || !__near(y)) return this.put("L", [x, y]);
    this.verbs.push("L");
    this.points.push(x, y);
    return this;
  }
  Q(cx, cy, x, y) {
    if (!this.verbs.length || !__near(cx) || !__near(cy) || !__near(x) || !__near(y)) return this.put("Q", [cx, cy, x, y]);
    this.verbs.push("Q");
    this.points.push(cx, cy, x, y);
    return this;
  }
  C(ax, ay, bx, by, x, y) {
    if (!this.verbs.length || !__near(ax) || !__near(ay) || !__near(bx) || !__near(by) || !__near(x) || !__near(y)) {
      return this.put("C", [ax, ay, bx, by, x, y]);
    }
    this.verbs.push("C");
    this.points.push(ax, ay, bx, by, x, y);
    return this;
  }
  A(rx, ry, rotation, large, sweep, x, y) { return __arc(this, rx, ry, rotation, large, sweep, x, y); }
  Z() { return this.put("Z", []); }
  add(other) {
    const path = __pathOf(other);
    if (!path.verbs.length) return this;
    let next = 0;
    for (const verb of path.verbs) this.put(verb, path.points.slice(next, next += __POINTS[verb] * 2));
    return this;
  }
  toString() {
    let d = "", next = 0;
    for (const verb of this.verbs) d += verb + this.points.slice(next, next += __POINTS[verb] * 2).map(v => Math.round(v * 100) / 100).join(" ");
    return d;
  }
}

function __arc(path, rx, ry, rotation, large, sweep, x, y) {
  [rx, ry, rotation, x, y].forEach(v => __finite(v, "a value of an arc"));
  const [x0, y0] = path.at;
  if (x0 === x && y0 === y) return path;
  rx = Math.abs(rx);
  ry = Math.abs(ry);
  if (!rx || !ry) return path.L(x, y);
  const phi = rotation * Math.PI / 180, cos = Math.cos(phi), sin = Math.sin(phi);
  const dx = (x0 - x) / 2, dy = (y0 - y) / 2;
  const px = cos * dx + sin * dy, py = cos * dy - sin * dx;
  const over = px * px / (rx * rx) + py * py / (ry * ry);
  if (over > 1) {
    rx *= Math.sqrt(over);
    ry *= Math.sqrt(over);
  }
  const under = rx * rx * py * py + ry * ry * px * px;
  const coef = (!large === !sweep ? -1 : 1) * Math.sqrt(Math.max(0, (rx * rx * ry * ry - under) / under));
  const qx = coef * rx * py / ry, qy = -coef * ry * px / rx;
  const cx = cos * qx - sin * qy + (x0 + x) / 2, cy = sin * qx + cos * qy + (y0 + y) / 2;
  const start = Math.atan2((py - qy) / ry, (px - qx) / rx);
  let turn = Math.atan2((-py - qy) / ry, (-px - qx) / rx) - start;
  if (!sweep && turn > 0) turn -= 2 * Math.PI;
  else if (sweep && turn < 0) turn += 2 * Math.PI;
  const count = Math.max(1, Math.ceil(Math.abs(turn) / (Math.PI / 2) - 1e-9));
  const step = turn / count, k = 4 / 3 * Math.tan(step / 4);
  const on = a => [cx + rx * cos * Math.cos(a) - ry * sin * Math.sin(a), cy + rx * sin * Math.cos(a) + ry * cos * Math.sin(a)];
  const along = a => [-rx * cos * Math.sin(a) - ry * sin * Math.cos(a), ry * cos * Math.cos(a) - rx * sin * Math.sin(a)];
  for (let i = 0; i < count; i++) {
    const a = start + step * i, b = a + step;
    const p = on(a), q = i === count - 1 ? [x, y] : on(b), s = along(a), t = along(b);
    path.C(p[0] + k * s[0], p[1] + k * s[1], q[0] - k * t[0], q[1] - k * t[1], q[0], q[1]);
  }
  return path;
}

const __command = /[\s,]*([MmLlHhVvCcSsQqTtAaZz])/y;
const __number = /[\s,]*([-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?)/y;
const __flag = /[\s,]*([01])/y;
const __end = /[\s,]*$/y;

function __parse(d) {
  const path = new PathBuilder();
  const bad = () => new Error(`canvas: cannot read the path at ${next} of "${d.slice(0, 80)}"`);
  let next = 0, letter = "", cubic = null, quad = null;
  const take = pattern => {
    pattern.lastIndex = next;
    const found = pattern.exec(d);
    if (!found) throw bad();
    next = pattern.lastIndex;
    return found[1];
  };
  const value = () => Number(take(__number));
  while (true) {
    __command.lastIndex = next;
    const found = __command.exec(d);
    if (found) {
      letter = found[1];
      next = __command.lastIndex;
    } else {
      __end.lastIndex = next;
      if (__end.test(d)) return path;
      if (!letter || letter === "Z" || letter === "z") throw bad();
    }
    const verb = letter.toUpperCase();
    if (verb !== "M" && !path.verbs.length) throw bad();
    const [x0, y0] = path.at;
    const bx = letter === verb ? 0 : x0, by = letter === verb ? 0 : y0;
    const point = () => [value() + bx, value() + by];
    const mirrored = last => last ? [2 * x0 - last[0], 2 * y0 - last[1]] : [x0, y0];
    let nextCubic = null, nextQuad = null;
    if (verb === "Z") path.Z();
    else if (verb === "M") {
      path.M(...point());
      letter = letter === "M" ? "L" : "l";
    } else if (verb === "L") path.L(...point());
    else if (verb === "H") path.L(value() + bx, y0);
    else if (verb === "V") path.L(x0, value() + by);
    else if (verb === "C" || verb === "S") {
      const a = verb === "C" ? point() : mirrored(cubic);
      nextCubic = point();
      path.C(...a, ...nextCubic, ...point());
    } else if (verb === "Q" || verb === "T") {
      nextQuad = verb === "Q" ? point() : mirrored(quad);
      path.Q(...nextQuad, ...point());
    } else {
      const rx = value(), ry = value(), rotation = value(), large = take(__flag) === "1", sweep = take(__flag) === "1";
      path.A(rx, ry, rotation, large, sweep, ...point());
    }
    cubic = nextCubic;
    quad = nextQuad;
  }
}

function __pathOf(d) {
  if (d instanceof PathBuilder) return d;
  if (d && d.k) throw new Error("canvas: rect() and path() make a path only inside canvas()");
  return __parse(String(d));
}

class JoinedPath {
  constructor(of, parts) {
    this.of = of;
    this.parts = parts;
    this.pooled = new Map();
  }
  at(unit) {
    if (!this.pooled.has(unit)) this.pooled.set(unit, __outlines.push({ of: this.of, parts: this.parts, unit }) - 1);
    return this.pooled.get(unit);
  }
}

function __pooled(d, stretch) {
  const per = Math.min(__PER_UNIT_MAX, Math.max(__PER_UNIT, Math.ceil(__PER_UNIT * stretch)));
  if (d instanceof JoinedPath) return d.at(per);
  const path = __pathOf(d);
  const verbs = path.verbs.join("") || "M";
  const { points } = path, steps = [];
  let px = 0, py = 0, hash = per;
  for (let i = 0; i < points.length; i += 2) {
    const x = Math.round(points[i] * per), y = Math.round(points[i + 1] * per);
    steps.push(x - px, y - py);
    hash = (hash * 31 + x * 7 + y) | 0;
    px = x;
    py = y;
  }
  if (!steps.length) steps.push(0, 0);
  return __kept(hash, verbs, steps, per === __PER_UNIT ? undefined : per);
}

function __kept(hash, verbs, steps, unit) {
  let alike = __known.get(hash);
  if (!alike) __known.set(hash, alike = []);
  for (const at of alike) {
    if (__sameOutline(__outlines[at], verbs, steps, unit)) return at;
  }
  alike.push(__outlines.length);
  return __outlines.push({ verbs, steps, unit }) - 1;
}

function __sameOutline(outline, verbs, steps, unit) {
  if (outline.unit !== unit || outline.verbs !== verbs) return false;
  for (let i = 0; i < steps.length; i++) {
    if (outline.steps[i] !== steps[i]) return false;
  }
  return true;
}

const __rect = (x, y, w, h, r = 0) => {
  r = Math.max(0, Math.min(__finite(r, "a radius"), w / 2, h / 2));
  const p = new PathBuilder();
  if (!r) return p.M(x, y).L(x + w, y).L(x + w, y + h).L(x, y + h).Z();
  return p.M(x + r, y).L(x + w - r, y).A(r, r, 0, 0, 1, x + w, y + r)
    .L(x + w, y + h - r).A(r, r, 0, 0, 1, x + w - r, y + h)
    .L(x + r, y + h).A(r, r, 0, 0, 1, x, y + h - r)
    .L(x, y + r).A(r, r, 0, 0, 1, x + r, y).Z();
};
const ellipse = (cx, cy, rx, ry) =>
  new PathBuilder().M(cx - rx, cy).A(rx, ry, 0, 1, 1, cx + rx, cy).A(rx, ry, 0, 1, 1, cx - rx, cy).Z();
const circle = (cx, cy, r) => ellipse(cx, cy, r, r);
function poly(points, closed = true) {
  const flat = points.flat();
  const p = new PathBuilder();
  for (let i = 0; i < flat.length; i += 2) i ? p.L(flat[i], flat[i + 1]) : p.M(flat[i], flat[i + 1]);
  return closed && flat.length ? p.Z() : p;
}

const __sceneRect = rect, __scenePath = path;
rect = (...args) => __recording ? __rect(...args) : __sceneRect(...args);
path = (...args) => {
  if (!__recording) return __scenePath(...args);
  const p = new PathBuilder();
  return args.length ? p.add(args[0]) : p;
};

const __paint = (paint = "onSurface") => {
  if (typeof paint === "string") return paint;
  if (paint && paint.paint) return paint.paint;
  throw new Error("canvas: a paint is a colour, a gradient, a pattern or noise");
};
const __stops = stops => {
  if (!Array.isArray(stops) || stops.length < 2) throw new Error("canvas: a gradient takes two stops or more");
  return stops.map((s, i) => {
    const [at, colour] = Array.isArray(s) ? s : [i / (stops.length - 1), s];
    return [__finite(at, "a stop"), __colour(colour)];
  });
};
const __drop = ({ dx = 0, dy = 0, blur = 0, color = "#000000@0.3" } = {}) =>
  ({ dx: __finite(dx, "dx"), dy: __finite(dy, "dy"), blur: __finite(blur, "a blur"), color: __colour(color) });
const __effects = ({ alpha, blend, blur, shadow }) => {
  if (alpha === undefined && blend === undefined && blur === undefined && !shadow) return undefined;
  return { alpha: __maybe(alpha, "alpha"), blend, blur: __maybe(blur, "a blur"), shadow: shadow ? __drop(shadow) : undefined };
};
const __numbers = (list, what) => list.map(v => __finite(v, what));

class Recorder {
  constructor(w, h) {
    this.w = w;
    this.h = h;
    this.ops = [];
    this.open = null;
    this.stretch = 1;
    this.patterned = false;
  }
  emit(op) { this.ops.push(op); }
  inside(draw, stretch = this.stretch, patterned = this.patterned) {
    const { ops, open, stretch: outer, patterned: was } = this;
    const inner = this.ops = [];
    this.open = null;
    this.stretch = stretch;
    this.patterned = patterned;
    draw(this);
    this.ops = ops;
    this.open = open;
    this.stretch = outer;
    this.patterned = was;
    return inner;
  }
  transform(fits, change) {
    if (!this.open || this.ops.length || !fits(this.open)) {
      const group = { op: "group", ops: [] };
      this.emit(group);
      this.ops = group.ops;
      this.open = group;
    }
    change(this.open);
  }

  group(draw) { for (const op of this.inside(draw)) this.emit(op); }
  translate(x, y) {
    __finite(x, "x"), __finite(y, "y");
    this.transform(g => g.turn === undefined && g.sx === undefined && !g.clip, g => {
      g.dx = (g.dx || 0) + x;
      g.dy = (g.dy || 0) + y;
    });
  }
  rotate(degrees, cx = 0, cy = 0) {
    __finite(degrees, "an angle");
    if (cx || cy) this.translate(cx, cy);
    this.transform(g => g.sx === undefined && !g.clip, g => { g.turn = (g.turn || 0) + degrees; });
    if (cx || cy) this.translate(-cx, -cy);
  }
  scale(sx, sy = sx, cx = 0, cy = 0) {
    __finite(sx, "a scale"), __finite(sy, "a scale");
    if (cx || cy) this.translate(cx, cy);
    this.transform(g => !g.clip, g => {
      g.sx = (g.sx ?? 1) * sx;
      g.sy = (g.sy ?? 1) * sy;
    });
    this.stretch *= Math.max(Math.abs(sx), Math.abs(sy));
    if (cx || cy) this.translate(-cx, -cy);
  }
  cut(d, { out, rule } = {}) {
    return { outline: __pooled(d, this.stretch), evenOdd: rule === "evenodd" || undefined, out: out ? true : undefined };
  }
  clip(d, more) {
    const clip = this.cut(d, more);
    this.transform(g => !g.clip, g => { g.clip = clip; });
  }

  inked(op, d, paint, more, rest) {
    this.emit({ op, outline: __pooled(d, this.stretch), paint: __paint(paint), fx: __effects(more), ...rest });
  }
  background(paint) { this.fill(__rect(0, 0, this.w, this.h), paint); }
  fill(d, paint, more = {}) { this.inked("fill", d, paint, more, { evenOdd: more.rule === "evenodd" || undefined }); }
  stroke(d, paint, more = {}) {
    const { width = 1, cap, join, dash, phase } = more;
    this.inked("stroke", d, paint, more, {
      width: __finite(width, "a width"), cap, join, dash: dash && __numbers(dash, "a dash"), phase: __maybe(phase, "a phase"),
    });
  }
  ribbon(d, widths, paint, more = {}) {
    this.inked("ribbon", d, paint, more, { widths: __numbers([].concat(widths), "a width"), cap: more.cap });
  }
  shadow(d, drop) { this.emit({ op: "shade", outline: __pooled(d, this.stretch), drop: __drop(drop) }); }
  innerShadow(d, drop) { this.emit({ op: "shade", outline: __pooled(d, this.stretch), drop: __drop(drop), inner: true }); }

  letters(value, x, y, more, path) {
    const { font, size = 14, weight, paint, align, base, max, outline, letterSpacing } = more;
    this.emit({
      op: "text", text: String(value), x: __finite(x, "x"), y: __finite(y, "y"), font, size: __finite(size, "a size"),
      weight: __maybe(weight, "a weight"), paint: __paint(paint), fx: __effects(more), align, base,
      max: __maybe(max, "a width"), rim: outline && __colour(outline.color),
      rimWidth: outline && __finite(outline.width, "a width"), path,
      letterSpacing: __maybe(letterSpacing, "a letter spacing"),
    });
  }
  text(value, x, y, more = {}) { this.letters(value, x, y, more); }
  textOnPath(value, d, more = {}) {
    const { offset, dy } = more;
    this.letters(value, 0, 0, more, { outline: __pooled(d, this.stretch), offset: __maybe(offset, "an offset"), dy: __maybe(dy, "dy") });
  }
  measure(value, { font = "strong", size = 14, letterSpacing = 0 } = {}) {
    const words = String(value);
    return __measure(words, font) * size + letterSpacing * Math.max(0, [...words].length - 1);
  }

  bitmap(x, y, cell, rows, palette) {
    const cols = rows.length ? rows[0].length : 0;
    if (!cols) return;
    const cells = [];
    for (const row of rows) {
      if (row.length !== cols) throw new Error("canvas: the rows of a bitmap have one length");
      for (const mark of row) {
        const at = mark === "." ? -1 : parseInt(mark, 36);
        if (!(at >= -1 && at < palette.length)) throw new Error(`canvas: no colour "${mark}" in the palette`);
        cells.push(at + 1);
      }
    }
    this.emit({
      op: "bitmap", x: __finite(x, "x"), y: __finite(y, "y"), cell: __finite(cell, "a cell"), cols, cells,
      palette: palette.map(__colour),
    });
  }
  art(name, x = 0, y = 0, { scale, paints } = {}) {
    __placed = true;
    this.emit({
      op: "art", name: String(name), dx: __finite(x, "x"), dy: __finite(y, "y"), scale: __maybe(scale, "a scale"),
      paints: paints && Object.fromEntries(Object.entries(paints).map(([from, to]) => [from, __colour(to)])),
    });
  }
  // `parts` is flat for speed, six numbers each: the place of a command in the drawing, x, y, two scales and a turn. TileCanvas.kt reads them so.
  joined(name, parts) {
    __placed = true;
    return new JoinedPath(String(name), __numbers(parts, "a part"));
  }
  image() { throw new Error("canvas: there are no images yet"); }

  layer(more, draw) {
    const { clip, backdrop } = more;
    const behind = backdrop && {
      blur: __maybe(backdrop.blur, "a blur"),
      saturate: __maybe(backdrop.saturate, "saturate"),
      brightness: __maybe(backdrop.brightness, "brightness"),
      lens: backdrop.lens && Object.fromEntries(Object.entries(backdrop.lens).map(([k, v]) => [k, __finite(v, `lens ${k}`)])),
    };
    const cut = clip === undefined ? undefined : this.cut(clip);
    this.emit({ op: "layer", fx: __effects(more), clip: cut, backdrop: behind, ops: this.inside(draw) });
  }
  mask(content, mask, { invert, luma } = {}) {
    this.emit({
      op: "mask", content: this.inside(content), mask: this.inside(mask),
      invert: invert ? true : undefined, luma: luma ? true : undefined,
    });
  }

  linear(x0, y0, x1, y1, stops) {
    return { paint: { linear: __numbers([x0, y0, x1, y1], "a gradient"), stops: __stops(stops) } };
  }
  radial(cx, cy, r, stops) {
    return { paint: { radial: __numbers([cx, cy, r], "a gradient"), stops: __stops(stops) } };
  }
  sweep(cx, cy, stops, { from = 0, to = 360 } = {}) {
    return { paint: { sweep: __numbers([cx, cy, from, to], "a gradient"), stops: __stops(stops) } };
  }
  pattern(w, h, draw, { x, y, rotate, scale } = {}) {
    if (this.patterned) throw new Error("canvas: a pattern inside a pattern");
    const finer = this.stretch * Math.max(1, Math.abs(__maybe(scale, "a scale") ?? 1)) * __PATTERN_FINER;
    return {
      paint: {
        pattern: {
          w: __finite(w, "a width"), h: __finite(h, "a height"), x: __maybe(x, "x"), y: __maybe(y, "y"),
          turn: __maybe(rotate, "an angle"), scale, ops: this.inside(draw, finer, true),
        },
      },
    };
  }
  noise({ size = 1.5, octaves = 2, seed = 1, color = "#000000", gain = 2 } = {}) {
    const [s, o, n, g] = __numbers([size, octaves, seed, gain], "noise");
    return { paint: { noise: { size: s, octaves: o, seed: n, color: __colour(color), gain: g } } };
  }
}

const __DIGITS = "0123456789:", __MAX_GLYPH_SETS = 4;

function __glyphSet(name) {
  const sets = __def.glyphs || {};
  if (Object.keys(sets).length > __MAX_GLYPH_SETS) throw new Error(`glyphs: at most ${__MAX_GLYPH_SETS} sets`);
  if (!Object.hasOwn(sets, name)) throw new Error(`glyphs: the program has no set "${name}"`);
  const { height, draw = {} } = sets[name];
  if (__finite(height, "the height of a glyph set") <= 0) throw new Error("glyphs: the height of a set is over 0");
  const extra = Object.keys(draw).find(char => char.length !== 1 || !__DIGITS.includes(char));
  if (extra !== undefined) throw new Error(`glyphs: a set draws 0-9 and ":", not "${extra}"`);
  const glyphs = [...__DIGITS].map(char => {
    const glyph = draw[char];
    if (!glyph) throw new Error(`glyphs: the set "${name}" has no "${char}"`);
    const advance = __finite(glyph.advance, "an advance");
    return { char, advance, ops: new Recorder(advance, height).inside(c => glyph.draw(c)) };
  });
  return { name, height, glyphs };
}

function __glyphSets(nodes) {
  const named = new Set();
  const look = node => {
    if (!node) return;
    if (node.k === "text" && node.glyphs) named.add(String(node.glyphs));
    look(node.clip);
    [node.children].flat(9).forEach(look);
  };
  nodes.forEach(look);
  if (!named.size) return undefined;
  __recording = true;
  try {
    return [...named].map(__glyphSet);
  } finally {
    __recording = false;
  }
}

function canvas(x, y, w, h, draw, more = {}) {
  if (__recording) throw new Error("canvas: a canvas inside a canvas");
  __numbers([x, y, w, h], "the place of a canvas");
  if (!more.id) throw new Error("canvas: it has no id");
  __recording = true;
  try {
    return { ...more, k: "canvas", x: x + w / 2, y: y + h / 2, w, h, ops: new Recorder(w, h).inside(draw) };
  } finally {
    __recording = false;
  }
}
