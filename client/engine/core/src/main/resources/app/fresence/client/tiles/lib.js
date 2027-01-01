// Runs before every tile. Scene units: a cell is 72, the gap between cells is 8, so 4x2 is 312 by 152.
"use strict";
var __def = null, __src = null;
function tile(def) { __def = def; }
function source(def) { __src = def; }

const clamp = (v, a = 0, b = 1) => Math.min(b, Math.max(a, v));
const lerp = (a, b, t) => a + (b - a) * t;
const remap = (v, a, b, c, d) => lerp(c, d, clamp((v - a) / (b - a)));
const range = (n, f = i => i) => Array.from({ length: n }, (_, i) => f(i));
const sum = (list, field) => list.reduce((a, b) => a + (field === undefined ? b : b[field] ?? 0), 0);

const mix = (a, b, t) => `mix(${a},${b},${clamp(t).toFixed(3)})`;
const apart = (c, from, gap = 0.26) => `apart(${c},${from},${gap})`;
const lightDark = (light, dark) => `light-dark(${light},${dark})`;
// Colours of one role that stay apart in every scheme: plate < soft < mid < strong, ink on the plate, on for things on strong.
var __tone = "", __main = null;
const tones = asked => {
  __main ??= asked;
  const role = !__tone ? asked : asked === __main ? __tone : asked === __tone ? __main : asked;
  const plate = `${role}Container`, name = role[0].toUpperCase() + role.slice(1), strong = apart(role, plate, 0.28);
  return { plate, strong, soft: mix(plate, strong, 0.34), mid: mix(plate, strong, 0.62), ink: `on${name}Container`, on: apart(`on${name}`, strong, 0.42) };
};
const blend = (a, b, t) => typeof a === "string" ? mix(a, b, t) : Object.fromEntries(Object.keys(a).map(k => [k, mix(a[k], b[k], t)]));
const fade = (c, a) => `${c}@${a}`;

// A tile is calm unless it says `living: true`: every loop is its rest value and the scene carries no motion at all.
var __living = false;
const loop = (keys, s = 6, more = {}) => __living ? { loop: keys, s, ...more } : keys[0];
const spin = (s = 40, turn = 360) => __living ? { loop: [0, turn], s, ease: "linear" } : 0;
const sway = (at, by, s = 6, phase = 0) => __living ? { loop: [at - by, at + by], s, phase } : at;
const steps = (keys, s, phase = 0) => __living ? { loop: keys, s, phase, ease: "step" } : keys[Math.floor(phase * keys.length) % keys.length];
const between = (from, to, start, end) => ({ from, to, start, end });

const shape = (name, x, y, size, more = {}) =>
  ({ k: "shape", shape: name, x, y, w: Array.isArray(size) ? size[0] : size, h: Array.isArray(size) ? size[1] : size, ...more });
const lobes = (n, depth = 0.16) => n < 3 ? "circle" : `lobes:${Math.round(n)}:${depth}`;
let rect = (x, y, w, h, r = Math.min(w, h) * 0.25, more = {}) =>({ k: "shape", shape: `round:${(w / h).toFixed(3)}:${(r / Math.max(w, h)).toFixed(3)}`, x: x + w / 2, y: y + h / 2, w: Math.max(w, h), h: Math.max(w, h), ...more });
const outline = (name, x, y, size, width, color, share = 1, more = {}) => shape(name, x, y, size, { stroke: color, width, trim: [0, share], ...more });
let path = (d, x, y, more = {}) =>({ k: "path", d, x, y, ...more });
const line = (points, more = {}) => ({ k: "line", points: points.flat(), ...more });
const goo = (blobs, more = {}) => ({ k: "goo", blobs: blobs.flat(), ...more });
const liquid = (level, more = {}) => ({ k: "liquid", level, ...more });
const group = (x, y, children, more = {}) => ({ k: "group", x, y, children: [children].flat(9).filter(Boolean), ...more });
const icon = (name, x, y, size, more = {}) => ({ k: "icon", text: name, face: "icon", x, y, size, ...more });
const text = (value, x, y, size, more = {}) => ({ k: "text", text: String(value), x, y, size, face: "strong", fill: "onSurface", ...more });

const measure = (value, size, face = "strong") => __measure(String(value), face) * size;
const fit = (value, room, size, face = "strong") => Math.min(size, room / __measure(String(value), face));

const until = (ms, format = "ms") => `{until:${Math.round(ms)}:${format}}`;
const since = (ms, format = "ms") => `{since:${Math.round(ms)}:${format}}`;

const progress = media => {
  const { playing, length, position = 0, positionAt } = media || {};
  if (!(length > 0)) return 0;
  const done = clamp(position / length);
  return playing && positionAt !== undefined && done < 1 ? between(done, 1, positionAt, positionAt + length - position) : done;
};
const elapsed = game => game?.playing && game.since !== undefined ? since(game.since, "hm") : "";

// Values as [x, y] pairs inside a box, the lowest value on the bottom line.
const plot = (values, x, y, w, h) => {
  const lo = Math.min(...values), hi = Math.max(...values), span = hi - lo || 1;
  return values.map((v, i) => [x + w * i / Math.max(1, values.length - 1), y + h - h * (v - lo) / span]);
};

// A line with its area under it; give it the tile's own edges and bottom for the area to reach them.
const graph = (values, x, y, w, h, { fill = "primary", area = fade(fill, 0.34), area2 = fade(fill, 0.08), width = 4, id = "graph" } = {}) => {
  const points = plot(values, x, y, w, h);
  return [line(points, { id: `${id}-area`, fill: area, fill2: area2, floor: y + h }), line(points, { id, fill, width })];
};

var __w = 312, __h = 152;
const __CORNER = 16;
// A frame along the tile's edge, its inner corners concentric with the tile's own.
const border = (width, fill, more = {}) => {
  const a = width, r = __w - width, b = __h - width, k = Math.max(0, __CORNER - width), t = k * 0.448;
  return path(`M-2 -2 L${__w + 2} -2 L${__w + 2} ${__h + 2} L-2 ${__h + 2} Z M${a + k} ${a} C${a + t} ${a} ${a} ${a + t} ${a} ${a + k} L${a} ${b - k} C${a} ${b - t} ${a + t} ${b} ${a + k} ${b} L${r - k} ${b} C${r - t} ${b} ${r} ${b - t} ${r} ${b - k} L${r} ${a + k} C${r} ${a + t} ${r - t} ${a} ${r - k} ${a} Z`, 0, 0, { id: "border", fill, ...more });
};

// The house text block: a small label over one big value, with an optional quiet note on the value's line.
const title = (at, { label, value, note, ink = "onSurface", face = "hero" }) => {
  const { x, y, w, size, labelSize = 13, align = "start" } = at;
  const s = fit(value, w, size, face), top = y + (label ? labelSize * 0.7 + Math.max(9, s * 0.2) : 0);
  const wide = measure(value, s, face);
  return [
    label && text(label, x, y, labelSize, { id: "label", base: "top", face: "body", fill: fade(ink, 0.78), align, maxW: w }),
    text(value, x, top, s, { id: "value", base: "top", face, fill: ink, align, maxW: w }),
    note && wide + 8 + measure(note, 13, "body") <= w
      && text(note, x + wide + 8, top + s * 0.7, 13, { id: "note", face: "body", fill: fade(ink, 0.78) }),
  ];
};

const __ACCENTS = {
  red: "#DB4437", orange: "#D9572B", yellow: "#E3A72F", green: "#24884A", teal: "#0F8A8C", blue: "#2F6FDB", indigo: "#4C5BD4", purple: "#7436D9", pink: "#D12F72",
};
const paints = asked => {
  const c = tones(asked), accent = __ACCENTS[asked] ?? c.strong, plate = mix(c.plate, "surface", 0.6);
  return { plate, accent, soft: mix(plate, accent, 0.3), field: mix(plate, "surface", 0.7), ink: c.ink, on: asked === "yellow" ? "#3A2500" : __ACCENTS[asked] ? "#FFFFFF" : c.on };
};

const __eyes = (c, x, y) => [-1, 1].map(s => shape("circle", s * x, y, [11, 16], { id: `eye${s}`, fill: c.accent }));
const __PETS = {
  cat: c => [path("M-42 8 L-42 -26 Q-42 -44 -29 -33 L-14 -21 Q0 -24 14 -21 L29 -33 Q42 -44 42 -26 L42 8 Q42 42 0 42 Q-42 42 -42 8 Z", 0, 0, { id: "head", fill: c.on }), __eyes(c, 16, 6)],
  dog: c => [
    path("M0 -39 C18 -39 25 -28 27 -12 C28 -2 34 6 34 19 C34 36 19 43 0 43 C-19 43 -34 36 -34 19 C-34 6 -28 -2 -27 -12 C-25 -28 -18 -39 0 -39 Z", 0, 0, { id: "head", fill: c.on }),
    [-1, 1].map(s => {
      const ear = `M${s * 17} -38 C${s * 35} -46 ${s * 47} -32 ${s * 49} -12 C${s * 51} 5 ${s * 48} 20 ${s * 40} 20 C${s * 30} 20 ${s * 31} 2 ${s * 27} -10 C${s * 24} -20 ${s * 19} -27 ${s * 17} -38 Z`;
      return [path(ear, s * -8, 1.5, { id: `gap${s}`, fill: c.accent, scale: 1.2 }), path(ear, 0, 0, { id: `ear${s}`, fill: c.on })];
    }),
    __eyes(c, 12, 4),
  ],
};

const __water = (p, share, w, h) =>
  liquid(lerp(h + 6, -8, share), { id: "level", fill: mix(p.accent, "#000000", 0.32), fill2: mix(p.accent, "#000000", 0.16), amp: 3, length: Math.max(90, w / 2) });

// The sign alone, about `size` across.
const __emblem = ({ c, sign, picture }, x, y, size, fill = c.on, accent = c.accent) => picture
  ? group(x, y, typeof picture === "function" ? picture({ ...c, on: fill, accent }) : picture, { id: "picture", scale: size / 88 })
  : icon(sign, x, y, size, { id: "sign", fill, align: "center", base: "mid" });

const __words = (id, words, x, y, room, size, fill, more = {}) => {
  const s = fit(words ?? "", room, size, more.face);
  return words !== undefined && words !== "" && s >= 11 && text(words, x, y, s, { id, base: "mid", fill, ...more });
};

const __value = (value, x, y, room, size, fill, more = {}) =>
  text(value, x, y, fit(value, room, size, "hero"), { id: "value", face: "hero", base: "mid", fill, ...more });

const __inside = (value, name, size, off = 0, most = 32) => {
  const reach = size / 2 * (/burst|boom|flower|heart|clover4|very|triangle|arrow|fan|diamond/.test(name) ? 0.64 : 0.66);
  for (let s = most; s >= 15; s--) if (Math.hypot(off + measure(value, s, "hero") / 2, off + s * 0.35) <= reach) return s;
  return 0;
};
const __alone = (value, x, y, fill) => text(value, x, y, fit(value, 60, 32, "hero"), { id: "value", face: "hero", align: "center", base: "mid", fill });

// The border of a split tile from `from` to `to`: `at` is where it runs, `point` turns (along, across) into x y.
const __edge = (kind, from, to, at, deep, point) => {
  const long = to - from;
  if (kind === "slant") return `L${point(to, at - deep * 2)}`;
  const n = Math.max(2, Math.round(long / (kind === "scallop" ? 30 : 70))), step = long / n;
  return range(n, i => {
    const a = from + i * step;
    if (kind === "scallop") return `Q${point(a + step / 2, at - deep * 2)} ${point(a + step, at)}`;
    const side = i % 2 ? 1 : -1;
    return `C${point(a + step * 0.36, at + side * deep)} ${point(a + step * 0.64, at + side * deep)} ${point(a + step, at)}`;
  }).join(" ");
};

const __LAYOUTS = {
  poster: k => {
    const { cols, rows, one, w, h, c, p, kind, full, label, value, unit, foot, name, number, value: v } = k;
    const water = kind === "fill" && __water(p, full, w, h), ink = c.ink;
    const grown = kind === "grow" ? lerp(0.75, 1.25, full) : 1;
    const mark = (x, y, size) => [shape(name, x, y, size * grown, { id: "badge", fill: c.accent }), __emblem(k, x, y, size * grown * 0.56)];
    const note = unit || foot;
    if (one) return [water, __value(v, 36, 37, 60, 46, number, { align: "center" })];
    if (cols === 4 && rows === 2) {
      const room = unit ? 262 - Math.min(110, measure(unit, 18)) : 218;
      const s = fit(value, Math.min(218, room), 108, "hero"), at = 30 + measure(value, s, "hero");
      const n = fit(note ?? "", Math.min(110, 292 - at), 18);
      return [water, __words("label", label, 20, 28, 200, 17, ink), mark(274, 38, 48), __value(v, 20, 134 - s * 0.35, s * 4 + 250, s, number),
        (unit || n === 18) && __words("unit", note, at, 134 - n * 0.35, 292 - at, n, ink)];
    }
    if (cols === 4) {
      const s = fit(value, 170, 60, "hero"), at = 16 + measure(value, s, "hero") + 14;
      return [water, __value(v, 16, 36, 170, 60, number), __words("label", label, at, unit ? 27 : 36, 240 - at, 17, ink), unit && __words("unit", unit, at, 49, 240 - at, 15, ink), mark(276, 36, 44)];
    }
    if (rows === 2) return [water, __words("label", label, 16, 30, 74, 16, ink), mark(120, 30, 36), __value(v, 76, 90, 120, 74, number, { align: "center" }), __words("unit", note, 76, 134, 120, 16, ink, { align: "center" })];
    return [water, __value(v, 76, 36, 124, 56, number, { align: "center" })];
  },
  cut: k => {
    const { cols, rows, one, w, c, kind, full, label, value, unit, name, number, value: v } = k;
    const grown = kind === "grow" ? lerp(0.86, 1.08, full) : 1;
    const form = (x, y, size) => shape(name, x, y, size * grown, { id: "badge", fill: c.accent });
    if (one) {
      const s = __inside(value, name, 92 * Math.min(1, grown), 6);
      return s ? [form(48, 48, 92), __value(v, 42, 42, 60, s, c.on, { align: "center" })] : [__alone(v, 36, 36, number)];
    }
    if (cols === 4 && rows === 2) return [form(252, 92, 224), __emblem(k, 236, 82, 96), __words("label", label, 20, 28, 120, 17, c.ink),
      __value(v, 20, 84, 116, 92, number), __words("unit", unit || k.foot, 20, 132, 116, 17, c.ink)];
    if (cols === 4) {
      const s = fit(value, 100, 58, "hero"), at = 16 + measure(value, s, "hero") + 12;
      return [form(272, 36, 132), __emblem(k, 262, 36, 46), __value(v, 16, 37, 100, 58, number), __words("label", unit || label, at, 37, 196 - at, 16, c.ink)];
    }
    if (rows === 2) return [form(122, 22, 132), __emblem(k, 116, 40, 46), __value(v, 16, 108, 120, 58, number), __words("label", unit || label, 16, 138, 120, 14, c.ink)];
    return [form(132, 36, 98), __emblem(k, 122, 36, 34), __value(v, 14, 28, 66, 36, number), __words("label", unit || label, 14, 56, 66, 14, c.ink)];
  },
  center: k => {
    const { cols, rows, one, w, h, c, p, kind, full, label, value, unit, foot, name, value: v } = k;
    const water = kind === "fill" && __water(p, full, w, h), grown = kind === "grow" ? lerp(0.82, 1, full) : 1;
    const heart = (x, y, size, signed) => {
      const s = size * grown;
      const small = !signed && __inside(value, name, s);
      if (!signed && !small) return __alone(v, x, y, c.ink);
      return [shape(name, x, y, s, { id: "badge", fill: c.accent }), signed && __emblem(k, x, y - s * 0.24, s * 0.22),
        __value(v, x, y + (signed ? s * 0.11 : 0), s * 0.62, signed ? s * 0.34 : small, c.on, { align: "center" })];
    };
    const under = [unit, label].filter(Boolean)[0];
    if (one) return [water, heart(36, 36, 68)];
    if (cols === 4 && rows === 2) return [water, shape(name, 156, 76, 232 * grown, { id: "badge", fill: c.accent }), __emblem(k, 156, 28, 34),
      __value(v, 156, 80, 150, 72, c.on, { align: "center" }), __words("label", unit || label, 156, 126, 130, 17, c.on, { align: "center" })];
    if (rows === 2) return [water, __words("label", label, 76, 20, 112, 16, c.ink, { align: "center" }), heart(76, 89, 114, true)];
    if (cols === 4) return [water, heart(156, 36, 68), __words("label", label, 62, 36, 100, 18, c.ink, { align: "center" }), __words("unit", unit || foot, 250, 36, 100, 16, c.ink, { align: "center" })];
    return [water, heart(76, 36, 68), under === undefined && false];
  },
  split: k => {
    const { cols, rows, one, w, h, c, label, unit, value: v, name, number } = k;
    const kind = /cookie|flower|clover/.test(name) ? "scallop" : /burst|sunny|gem/.test(name) ? "slant" : "wave";
    const across = one || (cols === 2 && rows === 2);
    const at = one ? 34 : across ? 70 : cols === 2 ? 94 : rows === 1 ? 226 : 192, deep = one ? 4 : rows === 1 ? 6 : 10;
    const slant = kind === "slant" ? deep : 0, pt = across ? (u, t) => `${u} ${t}` : (u, t) => `${w - t} ${u}`;
    const long = across ? w : h, far = across ? -4 : w + 4, start = at + slant;
    const d = `M${pt(-4, far)} L${pt(-4, start)} ${__edge(kind, -4, long + 4, start, deep, pt)} L${pt(long + 4, far)} Z`;
    const field = path(d, 0, 0, { id: "field", fill: c.accent });
    if (one) return [field, __emblem(k, 36, 17, 26), __value(v, 36, 53, 56, 28, number, { align: "center" })];
    if (across) return [field, __emblem(k, 76, 32, 46), __value(v, 76, 103, 124, 58, number, { align: "center" }), __words("label", unit || label, 76, 137, 124, 15, c.ink, { align: "center" })];
    if (cols === 4 && rows === 2) return [field, __emblem(k, 56, 76, 80), __words("label", label, 150, 28, 144, 17, c.ink),
      __value(v, 150, 84, 144, 92, number), __words("unit", unit || k.foot, 150, 132, 144, 17, c.ink)];
    if (cols === 4) {
      const s = fit(v, 100, 58, "hero"), x = 110 + measure(v, s, "hero") + 12;
      return [field, __emblem(k, 42, 36, 40), __value(v, 110, 37, 100, 58, number), __words("label", unit || label, x, 37, 296 - x, 16, c.ink)];
    }
    return [field, __emblem(k, 28, 36, 32), __value(v, 74, 28, 66, 36, number), __words("label", unit || label, 74, 56, 66, 14, c.ink)];
  },
};

// Which looks a layout can carry; another one is drawn as bold.
const __CARRIES = { poster: ["bold", "soft", "grow", "fill"], cut: ["bold", "soft", "grow"], center: ["bold", "soft", "grow", "fill"], split: ["bold", "soft"] };

// One Material widget in every size: a hue, a sign in a big shape, one value. The sign is an icon, "cat", "dog" or a picture in a box from -46 to 46.
let widget = ({ cols, rows, one },{ color = "primary", layout = "side", look, icon: sign, picture = __PETS[sign], shape: name = "cookie9", label, value, unit, foot, share = 1, count = 1 }) => {
  const asked = look === "band" && !foot ? "bold" : look ?? (picture ? "soft" : "bold");
  const kind = layout === "side" || __CARRIES[layout]?.includes(asked) ? asked : "bold";
  const bold = ["bold", "grow", "fill"].includes(kind), p = paints(color);
  const paired = layout === "cut" || layout === "split";
  const c = bold ? { ...p, plate: p.accent, accent: paired ? mix(p.accent, "#000000", 0.26) : p.on, ink: p.on, on: paired ? p.on : p.accent, field: p.on } : p;
  const number = bold ? c.ink : apart(c.accent, c.plate, 0.42);
  const say = (id, words, x, y, room, size, more = {}) => {
    const s = fit(words ?? "", room, size, more.face);
    return words !== undefined && words !== "" && s >= 11 && text(words, x, y, s, { id, base: "mid", fill: c.ink, ...more });
  };
  const badge = (x, y, size) => group(x, y, [
    kind === "grow" && shape(name, 0, 0, 156, { id: "halo", fill: mix(c.plate, c.accent, 0.3) }),
    shape(name, 0, 0, 128, { id: "badge", fill: c.accent }),
    picture ? group(0, 0, typeof picture === "function" ? picture(c) : picture, { id: "picture", scale: ["clover4", "heart", "burst"].includes(name) ? 0.82 : 1 }) : icon(sign, 0, 0, 72, { id: "sign", fill: c.on, align: "center", base: "mid" }),
  ], { id: "mark", scale: size / 128 });
  const pill = (x, y, wide, tall) => {
    const words = say("foot", foot, x + wide / 2, y + tall / 2, wide - 20, tall * 0.5, { align: "center", fill: bold ? c.on : c.ink });
    return words && [rect(x, y, wide, tall, tall / 2, { id: "pill", fill: c.field }), words];
  };
  const air = 6, beside = (middle, size, x) => middle - size / 2 - air - x;
  const heroSize = (room, size, most = room) => fit(value, Math.min(most, room - (unit ? Math.min(60, measure(unit, 12.1) + air) : 0)), size, "hero");
  const hero = (x, y, room, size, most = room) => {
    const s = heroSize(room, size, most), wide = measure(value, s, "hero"), left = room - wide - air, small = fit(unit ?? "", left, 18);
    return [
      text(value, x, y, s, { id: "value", face: "hero", base: "mid", fill: number }),
      unit && left > 0 && small >= 12 && text(unit, x + wide + air, y + s * 0.34, small, { id: "unit", fill: c.ink }),
    ];
  };
  const shown = nodes => ({ plate: c.plate, nodes });
  const full = clamp(share), w = cols * 80 - 8, h = rows * 80 - 8;
  const line = (words, x, y, room, size) => say("foot", words, x, y, room, size, { fill: fade(c.ink, 0.85) });
  if (layout !== "side") {
    if (!__LAYOUTS[layout]) throw new Error(`widget: no layout "${layout}", it takes side, ${Object.keys(__LAYOUTS).join(", ")}`);
    return shown(__LAYOUTS[layout]({ cols, rows, one, w, h, c, p, kind, full, sign, picture, name, label, value: value ?? "", unit, foot, number }));
  }
  const queue = (middle, y, asked) => {
    const piled = clamp(Math.round(count), 1, 3), left = middle - asked / 2;
    const size = Math.min(asked, (w - 6 - left) / (1 + 0.16 * (piled - 1))), x = left + size / 2, step = size * 0.16;
    return [
      range(piled - 1, i => piled - 1 - i).map(i => [
        shape(name, x + i * step, y, size + 8, { id: `gap${i}`, fill: c.plate }),
        shape(name, x + i * step, y, size, { id: `copy${i}`, fill: mix(c.accent, c.plate, i % 2 ? 0.55 : 0.3) }),
      ]),
      shape(name, x, y, size + 8, { id: "gap0", fill: c.plate }),
      count < 1 ? group(0, 0, badge(x, y, size), { id: "none", alpha: 0.45 }) : badge(x, y, size),
    ];
  };
  const single = size => {
    const s = __inside(value, name, size);
    if (s) return [shape(name, 36, 36, size, { id: "badge", fill: c.accent }), text(value, 36, 36, s, { id: "value", face: "hero", align: "center", base: "mid", fill: c.on })];
    return fit(value, 60, 32, "hero") < 13 ? [badge(36, 36, 66)] : [__alone(value, 36, 36, number)];
  };
  if (["grow", "fill", "stack"].includes(kind)) {
    const water = kind === "fill" && liquid(lerp(h + 6, -8, full), { id: "level", fill: mix(p.accent, "#000000", 0.32), fill2: mix(p.accent, "#000000", 0.16), amp: 3, length: Math.max(90, w / 2) });
    const form = (x, y, small, big) => kind === "stack" ? queue(x, y, small * 0.45 + big * 0.55) : badge(x, y, kind === "fill" ? small : lerp(small, big, full));
    if (one) return shown(kind === "fill"
      ? [water, text(value, 36, 36, fit(value, 54, 34, "hero"), { id: "value", face: "hero", align: "center", base: "mid", fill: c.ink })]
      : single(kind === "grow" ? lerp(62, 70, full) : 68));
    if (rows === 1) {
      const wide = cols === 4, room = 72;
      return shown([water, form(wide ? kind === "stack" ? 208 : 268 : kind === "stack" ? 108 : 118, 36, wide ? 48 : 42, wide ? 88 : 64),
        wide ? hero(18, 36, kind === "stack" ? 140 : 190, 48, 130)
          : [text(value, 16, unit || label ? 28 : 36, fit(value, room, 36, "hero"), { id: "value", face: "hero", base: "mid", fill: number }), say("label", unit || label, 16, 54, room, 14)]]);
    }
    if (cols === 2) return shown([water, form(kind === "stack" ? 92 : 112, 42, 52, 92), say("label", label, 16, 92, 120, 14), hero(16, 120, 124, 46, 100)]);
    return shown([water, form(kind === "stack" ? 206 : 244, 76, 84, 160), say("label", label, 20, 28, 150, 16), hero(20, 74, kind === "stack" ? 124 : kind === "grow" ? beside(244, 160, 20) : 150, 72, kind === "stack" ? 96 : 150), line(foot, 20, 126, 150, 16)]);
  }

  if (cols === 1) return shown(single(68));
  if (rows === 1) {
    const room = cols === 2 ? 68 : 96;
    return shown([badge(38, 36, 54), text(value, 74, 28, fit(value, room, 32, "hero"), { id: "value", face: "hero", base: "mid", fill: number }), say("label", unit || label, 74, 54, room, 14), cols === 4 && pill(178, 16, 120, 40)]);
  }
  if (cols === 2) return shown(kind === "band"
    ? [rect(0, 100, 152, 52, 0, { id: "band", fill: c.accent }), say("foot", foot, 76, 126, 128, 17, { align: "center", fill: c.on }), say("label", label, 16, 24, 76, 14), badge(118, 36, 48), hero(16, 66, 120, 58, 76)]
    : [say("label", label, 16, 26, 76, 15), badge(118, 38, 52), hero(16, 74, 122, 58, 76), pill(12, 108, 128, 32)]);
  if (kind === "band") return shown([
    rect(0, 104, 312, 48, 0, { id: "band", fill: c.accent }), say("foot", foot, 20, 128, 156, 19, { fill: c.on }),
    say("label", label, 20, 28, 150, 16), hero(20, 68, beside(246, 132, 20), 62),
    shape(name, 246, 76, 132, { id: "halo", fill: c.plate }), badge(246, 76, 112),
  ]);
  // The label's cap line and the foot's or the value's bottom meet the shape's top and bottom, 14 from the edges.
  const footed = pill(16, 104, 158, 34), room = beside(240, 124, 20);
  return shown([say("label", label, 20, 20, 150, 16), hero(20, footed ? 66 : 138 - heroSize(room, 62) * 0.36, room, 62), footed, badge(240, 76, 124)]);
};

const plural = (n, one, few, many) => {
  const a = n % 10, b = n % 100;
  return a === 1 && b !== 11 ? one : a >= 2 && a <= 4 && (b < 12 || b > 14) ? few : many;
};

var __today = 0;
// Whole days from today to the next such date, 0 on the day itself; with a year, to that very date.
const daysTo = (day, month, year) => {
  const at = y => Math.round((Date.UTC(y, month - 1, day) - __today) / 86400000), now = new Date(__today).getUTCFullYear();
  return year ? at(year) : at(now) >= 0 ? at(now) : at(now + 1);
};

const __own = (object, key) => Object.prototype.hasOwnProperty.call(object, key);
const __day = (ms, zone) => Math.floor((ms + zone * 60000) / 86400000);
const __PERIODS = {
  day: day => day,
  week: day => Math.floor((day + 3) / 7),
  month: (day, date) => date.getUTCFullYear() * 12 + date.getUTCMonth(),
  year: (day, date) => date.getUTCFullYear(),
};
const __period = (ms, zone) => __PERIODS[__def.reset]?.(__day(ms, zone), new Date(ms + zone * 60000)) ?? 0;

const __sample = () => (typeof __def.sample === "function" ? __def.sample(Date.now()) : __def.sample) || {};

function __seconds(every) {
  const [, count, unit] = /^(\d+) ?(s|m|h)$/.exec(every) || [];
  if (!unit) throw new Error(`every: "${every}" is not a time such as "30s", "5m" or "1h"`);
  return count * { s: 1, m: 60, h: 3600 }[unit];
}

function __describe() {
  if (__src) throw new Error("source(): belongs in source.js, tile.js has only tile({ ... })");
  if (!__def) throw new Error("the program has no tile({ ... })");
  if ("source" in __def) throw new Error("source: belongs in source.js, as source({ ... })");
  if ("read" in __def) throw new Error("read: belongs in source.js, inside source({ ... })");
  const { name = "", every, state, reset, on = {}, knobs = {} } = __def;
  const record = __def.api === undefined ? undefined : __record(__def.record);
  const acts = Object.fromEntries(Object.entries(on).map(([key, act]) => [key, { label: String(act.label ?? key), friends: !!act.friends, ask: __ask(key, act, record), add: typeof act.add === "function" }]));
  if (__shares()) {
    if (typeof __def.share !== "function") throw new Error("share: not a function");
    if (!Object.values(acts).some(act => act.friends)) throw new Error("share: only beside an act with friends: true");
  }
  const sample = __sample();
  const parts =Object.entries(sample).filter(([, part]) => part && typeof part === "object" && !Array.isArray(part));
  return JSON.stringify({
    name: String(name), every: every === undefined ? undefined : __seconds(every), keys: Object.keys(sample),
    partKeys: Object.fromEntries(parts.map(([key, part]) => [key, Object.keys(part)])),
    stateful: !!state, daily: __own(__PERIODS, String(reset)), acts, knobs, own: __def.look === "own", moves: !!__def.living, holdsRequest: "request" in __def,
    settings: __settings(__def.settings), record, api: __def.api, shares: __shares(),
  });
}

const __ASKED_TYPES = ["text", "number", "date", "time", "choice", "place"];
const __MAX_RECORD_FIELDS = 4;

function __record(record) {
  if (record === undefined) return undefined;
  const entries = Object.entries(record);
  if (entries.length > __MAX_RECORD_FIELDS) throw new Error(`record: takes at most ${__MAX_RECORD_FIELDS} fields`);
  return Object.fromEntries(entries.map(([name, { type, value, choices, label, hint, unit, min, max, friends }]) => {
    if (type === "picture") throw new Error(`record.${name}.type: "picture" comes later`);
    if (!__ASKED_TYPES.includes(type)) throw new Error(`record.${name}.type: there is ${__ASKED_TYPES.join(", ")}`);
    const words = (given) => (given === undefined ? undefined : String(given));
    const bound = (given) => (Number.isFinite(given) ? given : undefined);
    const keys = choices ? (Array.isArray(choices) ? choices : Object.keys(choices)) : [];
    if (type === "choice" && !keys.length) throw new Error(`record.${name}: a choice takes choices`);
    return [name, {
      type, value, label: words(label), hint: words(hint), unit: words(unit), min: bound(min), max: bound(max),
      choices: keys, titles: choices ? Object.values(choices).map(String) : [], friends: !!friends,
    }];
  }));
}

function __ask(act, { ask, add }, record) {
  if (ask === undefined) return undefined;
  if (__def.api === undefined) throw new Error(`on.${act}.ask: takes api: 2`);
  if (typeof add !== "function") throw new Error(`on.${act}.ask: only an act with add asks`);
  if (typeof ask !== "string" || !__own(record || {}, ask)) throw new Error(`on.${act}.ask: "${ask}" is not a field of record`);
  return ask;
}

const __VIEW_KEYS = ["name", "knobs", "settings", "sample", "states", "state", "reset", "on", "render", "living", "look", "glyphs", "style"];

const __MAX_NEEDS = 8;

function __need(name, need) {
  if (!/^[a-zA-Z]\w{0,31}$/.test(name)) throw new Error(`needs: "${name}" is not a name of letters and digits`);
  if (!need || typeof need !== "object") throw new Error(`needs.${name}: write { app: "..." }, { shell: "..." } or { url: "..." }`);
  const { app, shell, of, url, headers, uses, every, read, label, optional, from, accessories, ...unknown } = need;
  const [extra] = Object.keys(unknown);
  if (extra) throw new Error(`needs.${name}: no "${extra}", it takes one of app, shell and url, and of, headers, uses, every, read, label, optional, from or accessories`);
  const given = [app, shell, url].filter(source => source !== undefined);
  const made = typeof url === "function";
  if (given.length !== 1 || !made && (typeof given[0] !== "string" || !given[0])) throw new Error(`needs.${name}: takes exactly one of app, shell and url, as one text`);
  if (url && !made && !/^https:\/\//.test(url)) throw new Error(`needs.${name}.url: only https:// is allowed`);
  if ((headers !== undefined || uses !== undefined) && url === undefined) throw new Error(`needs.${name}: headers and uses are only for url`);
  if (uses !== undefined && !(Array.isArray(uses) && uses.every(key => typeof key === "string"))) throw new Error(`needs.${name}.uses: a list of names of settings`);
  if (of !== undefined && (!shell || of !== "this" && of !== "any")) throw new Error(`needs.${name}.of: only "this" or "any", for shell`);
  if (read && app) throw new Error(`needs.${name}.read: only for shell and url`);
  if (optional && !app) throw new Error(`needs.${name}.optional: only for app; a line or an address that fails gives failed: true`);
  if (from !== undefined && (from !== "many" || !app)) throw new Error(`needs.${name}.from: only "many", for an app reading of several devices`);
  if (accessories && (app !== "battery" || !from)) throw new Error(`needs.${name}.accessories: only for app: "battery" with from: "many"`);
  const pace = every === undefined ? undefined : __seconds(every);
  return {
    label: typeof label === "string" ? label : undefined, app, shell, any: of === "any", url: made ? "" : url, uses, asks: made || headers !== undefined,
    every: pace, optional: !!optional, many: !!from, accessories: !!accessories,
  };
}

function __address(name, settings) {
  const { url, headers } = __src.needs[name];
  const made = part => typeof part === "function" ? part(settings) : part;
  const sent = Object.entries(made(headers) || {}).map(([key, value]) => [key, String(value)]);
  return JSON.stringify({ url: String(made(url)), headers: Object.fromEntries(sent) });
}

const __SETTING_TYPES = ["number", "date", "time", "text", "place", "choice", "switch", "key", "picture"];

function __settings(settings) {
  if (settings === undefined) return undefined;
  return Object.fromEntries(Object.entries(settings).map(([name, { type, value, choices, label, hint, unit, min, max, friends }]) => {
    if (!__SETTING_TYPES.includes(type)) throw new Error(`settings.${name}.type: there is ${__SETTING_TYPES.join(", ")}`);
    if (type === "key" && value !== undefined) throw new Error(`settings.${name}: a key has no value in the program, it is the person's`);
    const words = (given) => (given === undefined ? undefined : String(given));
    const bound = (given) => (Number.isFinite(given) ? given : undefined);
    return [name, {
      type, value, label: words(label), hint: words(hint), unit: words(unit), min: bound(min), max: bound(max),
      choices: choices && (Array.isArray(choices) ? choices : Object.keys(choices)),
      titles: choices && Object.values(choices).map(String), friends: !!friends,
    }];
  }));
}

function __describeNeeds(needs) {
  if (Object.keys(__src).length > 1) throw new Error("source: needs stands alone, every and read go inside each input");
  const entries = Object.entries(needs || {}).map(([name, need]) => [name, __need(name, need)]);
  if (!entries.length || entries.length > __MAX_NEEDS) throw new Error(`needs: takes 1 to ${__MAX_NEEDS} inputs`);
  const app = entries.filter(([, need]) => need.app && !need.optional).map(([, need]) => need.app);
  return { app: [...new Set(app)], needs: Object.fromEntries(entries) };
}

const __LOOKS = ["battery", "computer", "measure", "media", "game", "chess", "air", "weather", "text"];

function __describeLook(kind) {
  if (kind === "own") throw new Error('look: "own" belongs in tile.js, inside tile({ ... })');
  if (!__LOOKS.includes(kind)) throw new Error(`source.look: there is no look of "${kind}", only of ${__LOOKS.map((look) => `"${look}"`).join(", ")}; make a separate tile of the user's own`);
  if (Object.keys(__src).length > 1) throw new Error("source: look stands alone, it draws only what the built-in tile shows; for anything more make a separate tile of the user's own, with needs");
  return { lookOf: kind };
}

function __describeSource() {
  if (__def) throw new Error("tile(): belongs in tile.js, source.js has only source({ ... })");
  if (!__src) throw new Error("source.js has no source({ ... })");
  const { every, shell, url, app, read, needs, look, ...unknown } = __src;
  for (const key of Object.keys(unknown)) {
    if (__VIEW_KEYS.includes(key)) throw new Error(`${key}: belongs in tile.js, inside tile({ ... })`);
    throw new Error(`source: no "${key}", it takes every, shell, url, app or read, or needs alone; what the tile remembers is state, on and reset in tile.js`);
  }
  if (look !== undefined) return JSON.stringify(__describeLook(look));
  if (needs !== undefined) return JSON.stringify(__describeNeeds(needs));
  if (shell && url) throw new Error("source: shell and url exclude each other");
  if (url && !/^https:\/\//.test(url)) throw new Error("source.url: only https:// is allowed");
  return JSON.stringify({ every: every === undefined ? undefined : __seconds(every), shell, url, app: [].concat(app || []), flat: typeof app === "string" });
}

function __states() {
  const states = (typeof __def.states === "function" ? __def.states(Date.now()) : __def.states) || {};
  return JSON.stringify(Object.fromEntries(Object.entries(states).map(([key, data]) => [key, { ...__sample(), ...data }])));
}

function __json(text) {
  try { return JSON.parse(text); } catch { return undefined; }
}

function __parsed(printed, keys, name) {
  const json = __json(printed);
  const from = name ? __src?.needs[name] : __src;
  if (from?.read) return from.read(json ?? printed) || {};
  if (!printed) throw new Error("the source printed nothing");
  if (json && typeof json === "object" && !Array.isArray(json)) return json;
  const pairs = printed.split("\n").map(line => /^\s*([\w$]+)\s*=\s*(.*?)\s*$/.exec(line));
  if (pairs.every(Boolean)) return Object.fromEntries(pairs.map(([, key, value]) => [key, __json(value) ?? value]));
  const numbers = printed.split(/[\s,;]+/).map(Number);
  if (numbers.length === keys.length && !numbers.some(Number.isNaN)) return Object.fromEntries(keys.map((key, i) => [key, numbers[i]]));
  if (keys.length === 1) return { [keys[0]]: json ?? printed };
  throw new Error(`the source printed ${JSON.stringify(printed.slice(0, 80))}: not JSON, key=value lines or ${keys.length} numbers in the order of sample; add read: printed => ({ ... })`);
}

const __read = (printed, keys, name) => JSON.stringify(__parsed(printed.trim(), keys, name));

function __remembered({ keys, actedAt }, now, zone) {
  const declared = __def.state || {};
  if (actedAt !== undefined && __period(now, zone) > __period(actedAt, zone)) return { ...declared };
  return { ...declared, ...Object.fromEntries(Object.entries(keys).filter(([key]) => __own(declared, key))) };
}

function __act(input) {
  const { act, value, who, memory, now, zone } = JSON.parse(input);
  if (!__own(__def.on || {}, act)) throw new Error(`no act "${act}"`);
  const state = __remembered(memory, now, zone);
  const changed = __def.on[act].run(state, { now, value, who }) || {};
  for (const key of Object.keys(changed)) if (!__own(state, key)) throw new Error(`act "${act}" returned "${key}", which state does not declare`);
  return JSON.stringify({ before: state, after: { ...state, ...changed } });
}

const __SHARE_MAX_BYTES = 16 * 1024;
const __shares = () => __def.api !== undefined && __def.share !== undefined;

function __share(view) {
  const told = JSON.stringify(__def.share(view));
  if (told?.[0] !== "{") throw new Error("share: returns an object");
  let bytes = 0;
  for (const char of told) bytes += char < "\x80" ? 1 : char < "\u0800" ? 2 : char.length > 1 ? 4 : 3;
  if (bytes > __SHARE_MAX_BYTES) throw new Error(`share: returns at most ${__SHARE_MAX_BYTES} bytes, this is ${bytes}`);
  const closed = new Set(Object.entries(__def.record || {}).filter(([, field]) => !field.friends).map(([name]) => name));
  return JSON.parse(told, (key, value) => {
    if (closed.has(key)) throw new Error(`share: "${key}" is a field of record with no friends: true, it does not leave the owner's devices`);
    return value;
  });
}

// The view of a program with share(): the same on a friend's device and on the owner's.
function __friendly(view, { shared, waiting = [], people = {} }, me) {
  const { data, inputs, state, settings, records, today, ...common } = view;
  return { ...common, shared: shared ?? __share(view), waiting, people, me };
}

function __shared(input) {
  const view = __view(JSON.parse(input));
  return JSON.stringify(__share(view));
}

function __add(input) {
  const request = JSON.parse(input);
  const { act, value, who, memory, now, zone, records, dayStart, nextDay, settings, knobs } = request;
  const add = __own(__def.on || {}, act) && __def.on[act].add;
  if (typeof add !== "function") throw new Error(`no add act "${act}"`);
  const asked = { cols: 2, rows: 2, memory, now, zone, records, dayStart, nextDay, settings, knobs };
  const state = __remembered(memory, now, zone);
  if (__shares() && __def.on[act].friends) {
    // With no `shared` given, as in the check, it is what share() makes of the sample.
    const view = __friendly({ ...__view(asked), state }, request, who);
    return JSON.stringify(add(view, value) || {});
  }
  return JSON.stringify(add({ ...__view({ ...asked, data: {} }), state, me: who }, value) || {});
}

function __tap(tap) {
  if (tap && typeof tap === "object" && !Array.isArray(tap)) {
    const { open, friends, ...other } = tap;
    if (typeof open !== "string" || !open || Object.keys(other).length) throw new Error("a tap that opens is { open: address, friends }");
    return { open, friends: !!friends };
  }
  const [act, value] = Array.isArray(tap) ? tap : [tap];
  if (!__own(__def.on || {}, act)) throw new Error(`no act "${act}"`);
  if (value !== undefined && typeof value !== "string" && !Number.isFinite(value)) throw new Error(`the value of act "${act}" is not a number or a text`);
  return { act, value, friends: !!__def.on[act].friends };
}

function __fact(name, { type, label, of, unit, min, max, signed, choices, value }, view, inputs) {
  if (typeof value !== "function") throw new Error(`facts.${name}.value: not a function`);
  if (of !== undefined && !(typeof of === "string" && __own(inputs, of))) throw new Error(`facts.${name}.of: there is no input "${of}"`);
  const said = value(view);
  if (type !== "choice" || said === undefined || said === null) return { name, type, label, of, unit, min, max, signed, value: said };
  const known = Array.isArray(choices) ? choices.includes(said) : __own(choices || {}, said);
  if (!known) throw new Error(`facts.${name}.value: "${said}" is not one of its choices`);
  return { name, type, label, of, value: Array.isArray(choices) ? said : choices[said] };
}

function __view({ cols, rows, data, knobs, now, nextDay, zone = 0, memory, tone = "", people = {}, inputs: known = {}, settings: given = {}, records, dayStart }) {
  // A friend's device has no source.js: it knows an input by its name in the sample or the data.
  const named = __def.api === undefined ? [] : Object.keys({ ...__sample(), ...data });
  const inputs = { ...Object.fromEntries(named.map(name => [name, { stale: false }])), ...known };
  __tone = tone, __main = null;
  const local = new Date(now + zone * 60000);
  __today = __day(now, zone) * 86400000;
  const time = { hour: local.getUTCHours(), minute: local.getUTCMinutes(), weekday: (local.getUTCDay() + 6) % 7, day: local.getUTCDate(), month: local.getUTCMonth() + 1 };
  const w = cols * 72 + (cols - 1) * 8, h = rows * 72 + (rows - 1) * 8;
  __w = w, __h = h;
  const seen = { ...(data || __sample()), ...(memory && __remembered(memory, now, zone)) };
  const set = { ...Object.fromEntries(Object.entries(__def.knobs || {}).map(([k, v]) => [k, v.value])), ...knobs };
  const settings = Object.fromEntries(Object.entries(__def.settings || {}).filter(([, s]) => s.type !== "key").map(([k, s]) => [k, given[k] ?? s.value]));
  const view = { data: seen, inputs, knobs: set, settings, w, h, cols, rows, now, time, people, one: cols === 1 && rows === 1 };
  if (__def.api !== undefined) {
    time.year = local.getUTCFullYear();
    view.nextDay = nextDay ?? (__day(now, zone) + 1) * 86400000 - zone * 60000;
    // A drawing with no records given is one of the sample, whose records without `at` are of now.
    view.records = records ?? ((__def.record && (data || __sample()).records) || []).map((entry, i) => ({ id: `sample${i}`, at: now, ...entry }));
    const since = dayStart ?? __day(now, zone) * 86400000 - zone * 60000;
    view.today = view.records.filter(entry => entry.at >= since && entry.at < view.nextDay);
  }
  return view;
}

const __TILE_MOMENTS_MAX = 96;

function __moments(input) {
  const request = JSON.parse(input);
  const owner = __view(request);
  if (__def.api === undefined || !__def.moments) return "[]";
  const view = __shares() ? __friendly(owner, request) : owner;
  const times = __def.moments(view);
  if (Array.isArray(times) && request.raw) return JSON.stringify(times);
  if (!Array.isArray(times) || !times.every(Number.isFinite)) throw new Error("moments: not a list of times in ms");
  const ahead = times.map(Math.round).filter(at => at > view.now).sort((a, b) => a - b);
  return JSON.stringify(ahead.slice(0, __TILE_MOMENTS_MAX));
}

function __render(input) {
  const request = JSON.parse(input);
  const owner = __view(request);
  const view = __shares() ? __friendly(owner, request) : owner;
  const { living } = request, { data: seen = {}, knobs: set, w, h } = view;
  __living = living ?? !!(typeof __def.living === "function" ? __def.living(seen, set) : __def.living);
  __begin();
  const facts = __def.facts && Object.entries(__def.facts).map(([name, fact]) => __fact(name, fact, view, owner.inputs));
  const out = __def.render(view);
  const list = nodes => nodes.flat(9).filter(Boolean);
  const nodes = list(Array.isArray(out) ? out : out.nodes);
  const back = out.back && { plate: out.back.plate || out.plate || "surfaceContainerHighest", nodes: list(out.back.nodes) };
  if (back && out.tap) throw new Error("a tile has a back or a tap of its own, not both");
  const glyphs = __glyphSets([...nodes, ...(back ? back.nodes : [])]);
  const style = __placed ? __def.style : undefined;
  const told = JSON.stringify({ w, h, plate: out.plate || "surfaceContainerHighest", nodes, tap: out.tap, back, glyphs, facts, style }, (k, v) => k === "tap" && v ? __tap(v) : !__living && v && v.loop ? v.loop[0] : v);
  // A replacer is called for every number, and the outlines are most of them.
  return __outlines.length ? `${told.slice(0, -1)},"outlines":${JSON.stringify(__outlines)}}` : told;
}

function __toned(input) {
  __render(input);
  return String(__main !== null);
}
