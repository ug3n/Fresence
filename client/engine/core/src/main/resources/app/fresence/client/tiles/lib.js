// Runs before every tile. Scene units: a cell is 72, the gap between cells is 8, so 4x2 is 312 by 152.
"use strict";
var __def = null, __src = null;
function tile(def) { __def = def; }
function source(def) { __src = def; }

const clamp = (v, a = 0, b = 1) => Math.min(b, Math.max(a, v));
const lerp = (a, b, t) => a + (b - a) * t;
const remap = (v, a, b, c, d) => lerp(c, d, clamp((v - a) / (b - a)));
const range = (n, f = i => i) => Array.from({ length: n }, (_, i) => f(i));
const sum = list => list.reduce((a, b) => a + b, 0);

const mix = (a, b, t) => `mix(${a},${b},${clamp(t).toFixed(3)})`;
const apart = (c, from, gap = 0.26) => `apart(${c},${from},${gap})`;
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
const rect = (x, y, w, h, r = Math.min(w, h) * 0.25, more = {}) => ({ k: "shape", shape: `round:${(w / h).toFixed(3)}:${(r / Math.max(w, h)).toFixed(3)}`, x: x + w / 2, y: y + h / 2, w: Math.max(w, h), h: Math.max(w, h), ...more });
const outline = (name, x, y, size, width, color, share = 1, more = {}) => shape(name, x, y, size, { stroke: color, width, trim: [0, share], ...more });
const path = (d, x, y, more = {}) => ({ k: "path", d, x, y, ...more });
const line = (points, more = {}) => ({ k: "line", points: points.flat(), ...more });
const goo = (blobs, more = {}) => ({ k: "goo", blobs: blobs.flat(), ...more });
const liquid = (level, more = {}) => ({ k: "liquid", level, ...more });
const group = (x, y, children, more = {}) => ({ k: "group", x, y, children: [children].flat(9).filter(Boolean), ...more });
const icon = (name, x, y, size, more = {}) => ({ k: "icon", text: name, face: "icon", x, y, size, ...more });
const text = (value, x, y, size, more = {}) => ({ k: "text", text: String(value), x, y, size, face: "strong", fill: "onSurface", ...more });

const __shown = value => String(value).replace(/\{(until|since):\d+:(\w+)\}/g, (_, k, f) => f === "ms" ? "00:00" : f === "hm" ? "0:00" : "00");
const measure = (value, size, face = "strong") => __measure(__shown(value), face) * size;
const fit = (value, room, size, face = "strong") => Math.min(size, room / __measure(__shown(value), face));

const until = (ms, format = "ms") => `{until:${Math.round(ms)}:${format}}`;
const since = (ms, format = "ms") => `{since:${Math.round(ms)}:${format}}`;

// Values as [x, y] pairs inside a box, the lowest value on the bottom line.
const plot = (values, x, y, w, h) => {
  const lo = Math.min(...values), hi = Math.max(...values), span = hi - lo || 1;
  return values.map((v, i) => [x + w * i / Math.max(1, values.length - 1), y + h - h * (v - lo) / span]);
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

// One Material widget in every size: a hue, a sign in a big shape, one value. The sign is an icon, "cat", "dog" or a picture in a box from -46 to 46.
const widget = ({ cols, rows, one }, { color = "primary", look, icon: sign, picture = __PETS[sign], shape: name = "cookie9", label, value, unit, foot, share = 1, count = 1 }) => {
  const kind = look === "band" && !foot ? "bold" : look ?? (picture ? "soft" : "bold"), bold = ["bold", "grow", "fill"].includes(kind), p = paints(color);
  const c = bold ? { ...p, plate: p.accent, accent: p.on, ink: p.on, on: p.accent, field: p.on } : p;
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
  const hero = (x, y, room, size, most = room) => {
    const s = fit(value, most, size, "hero"), wide = measure(value, s, "hero"), left = room - wide - 6, small = fit(unit ?? "", left, 18);
    return [
      text(value, x, y, s, { id: "value", face: "hero", base: "mid", fill: number }),
      unit && left > 0 && small >= 12 && text(unit, x + wide + 6, y + s * 0.34, small, { id: "unit", fill: c.ink }),
    ];
  };
  const shown = nodes => ({ plate: c.plate, nodes });
  const full = clamp(share), w = cols * 80 - 8, h = rows * 80 - 8;
  const line = (words, x, y, room, size) => say("foot", words, x, y, room, size, { fill: fade(c.ink, 0.85) });
  const queue = (x, y, size, step) => {
    const shownCount = clamp(Math.round(count), 1, Math.max(1, Math.floor((w + size / 2 - x) / step)));
    return [
      range(shownCount - 1, i => shownCount - 1 - i).map(i => [
        shape(name, x + i * step, y, size + 8, { id: `gap${i}`, fill: c.plate }),
        shape(name, x + i * step, y, size, { id: `copy${i}`, fill: mix(c.accent, c.plate, i % 2 ? 0.55 : 0.3) }),
      ]),
      shape(name, x, y, size + 8, { id: "gap0", fill: c.plate }),
      count < 1 ? group(0, 0, badge(x, y, size), { id: "none", alpha: 0.45 }) : badge(x, y, size),
    ];
  };
  if (["grow", "fill", "stack"].includes(kind)) {
    const water = kind === "fill" && liquid(lerp(h + 6, -8, full), { id: "level", fill: mix(p.accent, "#000000", 0.32), fill2: mix(p.accent, "#000000", 0.16), amp: 3, length: Math.max(90, w / 2) });
    const form = (x, y, small, big, step) => kind === "stack" ? queue(x, y, small * 0.45 + big * 0.55, step) : badge(x, y, kind === "fill" ? small : lerp(small, big, full));
    if (one) return shown(kind === "fill"
      ? [water, text(value, 36, 36, fit(value, 54, 34, "hero"), { id: "value", face: "hero", align: "center", base: "mid", fill: c.ink })]
      : [shape(name, 36, 36, kind === "grow" ? lerp(56, 76, full) : 66, { id: "badge", fill: c.accent }),
        text(value, 36, 36, fit(value, 46, 32, "hero"), { id: "value", face: "hero", align: "center", base: "mid", fill: c.on })]);
    if (rows === 1) {
      const wide = cols === 4, room = 72;
      return shown([water, form(wide ? kind === "stack" ? 208 : 268 : kind === "stack" ? 108 : 118, 36, wide ? 48 : 42, wide ? 88 : 64, wide ? 16 : 11),
        wide ? hero(18, 36, kind === "stack" ? 140 : 190, 48, 130)
          : [text(value, 16, unit || label ? 28 : 36, fit(value, room, 36, "hero"), { id: "value", face: "hero", base: "mid", fill: number }), say("label", unit ?? label, 16, 54, room, 14)]]);
    }
    if (cols === 2) return shown([water, form(kind === "stack" ? 92 : 112, 42, 52, 92, 15), say("label", label, 16, 92, 120, 14), hero(16, 120, 124, 46, 100)]);
    return shown([water, form(kind === "stack" ? 206 : 244, 76, 84, 160, 24), say("label", label, 20, 28, 150, 16), hero(20, 74, kind === "stack" ? 124 : 150, 72, kind === "stack" ? 96 : 150), line(foot, 20, 126, 150, 16)]);
  }

  if (cols === 1) return shown(fit(value, 48, 32, "hero") < 13 ? [badge(36, 36, 66)] : [
    shape(name, 36, 36, 66, { id: "badge", fill: c.accent }),
    text(value, 36, 36, fit(value, 48, 32, "hero"), { id: "value", face: "hero", align: "center", base: "mid", fill: c.on }),
  ]);
  if (rows === 1) {
    const room = cols === 2 ? 68 : 96;
    return shown([badge(38, 36, 54), text(value, 74, 28, fit(value, room, 32, "hero"), { id: "value", face: "hero", base: "mid", fill: number }), say("label", unit ?? label, 74, 54, room, 14), cols === 4 && pill(178, 16, 120, 40)]);
  }
  if (cols === 2) return shown(kind === "band"
    ? [rect(0, 100, 152, 52, 0, { id: "band", fill: c.accent }), say("foot", foot, 76, 126, 128, 17, { align: "center", fill: c.on }), say("label", label, 16, 24, 76, 14), badge(118, 36, 48), hero(16, 66, 120, 58, 76)]
    : [say("label", label, 16, 26, 76, 15), badge(118, 38, 52), hero(16, 74, 122, 58, 76), pill(12, 108, 128, 32)]);
  if (kind === "band") return shown([
    rect(0, 104, 312, 48, 0, { id: "band", fill: c.accent }), say("foot", foot, 20, 128, 156, 19, { fill: c.on }),
    say("label", label, 20, 28, 150, 16), hero(20, 68, 156, 62),
    shape(name, 246, 76, 132, { id: "halo", fill: c.plate }), badge(246, 76, 112),
  ]);
  return shown([say("label", label, 20, 30, 150, 16), hero(20, 72, 156, 62), pill(16, 106, 158, 34), badge(240, 76, 124)]);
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
  const acts = Object.fromEntries(Object.entries(on).map(([key, act]) => [key, { label: String(act.label ?? key), friends: !!act.friends }]));
  return JSON.stringify({
    name: String(name), every: every === undefined ? undefined : __seconds(every), keys: Object.keys(__sample()),
    stateful: !!state, daily: __own(__PERIODS, String(reset)), acts, knobs, own: __def.look === "own", moves: !!__def.living, holdsRequest: "request" in __def,
  });
}

const __VIEW_KEYS = ["name", "knobs", "sample", "states", "state", "reset", "on", "render", "living", "look"];

function __describeSource() {
  if (__def) throw new Error("tile(): belongs in tile.js, source.js has only source({ ... })");
  if (!__src) throw new Error("source.js has no source({ ... })");
  const { every, shell, url, app, read, ...unknown } = __src;
  for (const key of Object.keys(unknown)) {
    if (__VIEW_KEYS.includes(key)) throw new Error(`${key}: belongs in tile.js, inside tile({ ... })`);
    throw new Error(`source: no "${key}", it takes every, shell, url, app or read; what the tile remembers is state, on and reset in tile.js`);
  }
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

function __parsed(printed, keys) {
  const json = __json(printed);
  if (__src?.read) return __src.read(json ?? printed) || {};
  if (!printed) throw new Error("the source printed nothing");
  if (json && typeof json === "object" && !Array.isArray(json)) return json;
  const pairs = printed.split("\n").map(line => /^\s*([\w$]+)\s*=\s*(.*?)\s*$/.exec(line));
  if (pairs.every(Boolean)) return Object.fromEntries(pairs.map(([, key, value]) => [key, __json(value) ?? value]));
  const numbers = printed.split(/[\s,;]+/).map(Number);
  if (numbers.length === keys.length && !numbers.some(Number.isNaN)) return Object.fromEntries(keys.map((key, i) => [key, numbers[i]]));
  if (keys.length === 1) return { [keys[0]]: json ?? printed };
  throw new Error(`the source printed ${JSON.stringify(printed.slice(0, 80))}: not JSON, key=value lines or ${keys.length} numbers in the order of sample; add read: printed => ({ ... })`);
}

const __read = (printed, keys) => JSON.stringify(__parsed(printed.trim(), keys));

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

function __tap(tap) {
  const [act, value] = Array.isArray(tap) ? tap : [tap];
  if (!__own(__def.on || {}, act)) throw new Error(`no act "${act}"`);
  if (value !== undefined && typeof value !== "string" && !Number.isFinite(value)) throw new Error(`the value of act "${act}" is not a number or a text`);
  return { act, value, friends: !!__def.on[act].friends };
}

function __render(input) {
  const { cols, rows, data, knobs, now, zone = 0, living, memory, tone = "", people = {} } = JSON.parse(input);
  __tone = tone, __main = null;
  const local = new Date(now + zone * 60000);
  __today = __day(now, zone) * 86400000;
  const time = { hour: local.getUTCHours(), minute: local.getUTCMinutes(), weekday: (local.getUTCDay() + 6) % 7, day: local.getUTCDate(), month: local.getUTCMonth() + 1 };
  const w = cols * 72 + (cols - 1) * 8, h = rows * 72 + (rows - 1) * 8;
  const seen = { ...(data || __sample()), ...(memory && __remembered(memory, now, zone)) };
  const set = { ...Object.fromEntries(Object.entries(__def.knobs || {}).map(([k, v]) => [k, v.value])), ...knobs };
  __living = living ?? !!(typeof __def.living === "function" ? __def.living(seen, set) : __def.living);
  const out = __def.render({ data: seen, knobs: set, w, h, cols, rows, now, time, people, one: cols === 1 && rows === 1 });
  const list = nodes => nodes.flat(9).filter(Boolean);
  const nodes = list(Array.isArray(out) ? out : out.nodes);
  const back = out.back && { plate: out.back.plate || out.plate || "surfaceContainerHighest", nodes: list(out.back.nodes) };
  if (back && out.tap) throw new Error("a tile has a back or a tap of its own, not both");
  return JSON.stringify({ w, h, plate: out.plate || "surfaceContainerHighest", nodes, tap: out.tap, back }, (k, v) => k === "tap" && v ? __tap(v) : !__living && v && v.loop ? v.loop[0] : v);
}

function __toned(input) {
  __render(input);
  return String(__main !== null);
}
