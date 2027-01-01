// The body of a function that gives the pack's helpers by name.
const REGULAR = "glass@1/InterTight-Regular", SEMI = "glass@1/InterTight-SemiBold";
const WHITE = "#ffffff", PLATE = "#0a1732";
const READABLE = 8.5;
const SOFT = { dx: 0, dy: 0.4, blur: 3, color: "#33000000" };
// Advances and left bearings of the regular figures in ems: the width tables have no pack fonts.
const ADVANCE = { 0: 0.578, 1: 0.355, 2: 0.559, 3: 0.59, 4: 0.595, 5: 0.556, 6: 0.568, 7: 0.516, 8: 0.566, 9: 0.568, ":": 0.237, ".": 0.237, ",": 0.237 };
const BEARING = { 0: 0.036, 1: 0.023, 2: 0.052, 3: 0.051, 4: 0.035, 5: 0.054, 6: 0.036, 7: 0.024, 8: 0.036, 9: 0.036 };

// The stops of a sky and a ground are points of a smooth curve in OKLab: a few straight pieces leave visible bands.
const SKIES = {
  day: {
    sky: ["#0d2f70", "#113a7e", "#15458d", "#1a509b", "#215ba6", "#2965af", "#3370b8", "#417ec1", "#558fcb", "#6fa3d5", "#8fb9df", "#b8d2e4", "#efe6d2"],
    ground: ["#8aa3b4", "#557799", "#41668d", "#355a85", "#2c517d", "#254976", "#204370", "#1c3e6a", "#173864"],
    glow: [[0, "#b3fffdf2"], [0.12, "#66fff8e6"], [0.4, "#1ffff4de"], [1, "#00fff4de"]],
    reach: 0.45, haze: "#fff3d8", cloud: "#ffffff", cloudShade: "#3f74ad", cloudAlpha: 0.34,
    glint: "#fff6e0", glintAlpha: 0.25, shade: "#5a0a2444", body: ["#2effffff", "#05ffffff", "#1fffffff"], tint: "#330a2444", lift: 1.03,
  },
  dusk: {
    sky: ["#101b31", "#16233a", "#1c2b43", "#26334a", "#333c4f", "#464451", "#5d4d4e", "#7c5243", "#9d5c38", "#c16d31", "#e18531", "#f3a34a", "#ffc468"],
    ground: ["#c46e2e", "#7f4124", "#5f3021", "#492720", "#3a201e", "#301c1d", "#28191d", "#20161c", "#18121b"],
    glow: [[0, "#fffff0c4"], [0.1, "#d9ffd982"], [0.28, "#80ffa83c"], [0.58, "#2eff7c22"], [1, "#00ff6a1a"]],
    reach: 0.62, haze: "#ffe09a", cloud: "#ffcf86", cloudShade: "#3c2c34", cloudAlpha: 0.5,
    glint: "#ffd68a", glintAlpha: 0.9, shade: "#66200a04", body: ["#33fff2d6", "#0affe2a8", "#26ffd890"], tint: "#3d200a04", lift: 1.06,
  },
  night: {
    sky: ["#040816", "#050b1c", "#060e22", "#071128", "#09152f", "#0b1b38", "#0d2244", "#112c51", "#173b60", "#215173", "#4c6b7f", "#978779", "#e89a5c"],
    ground: ["#54474c", "#1b2942", "#11203b", "#0e1b34", "#0c162e", "#091328", "#071022", "#060d1d", "#050a18"],
    glow: [[0, "#b0ff9a50"], [0.25, "#5cf08048"], [0.6, "#1cc86a50"], [1, "#00c86a50"]],
    reach: 0.55, haze: "#ffb070", cloud: "#e79a6c", cloudShade: "#081226", cloudAlpha: 0.3, stars: true,
    glint: "#ffb27a", glintAlpha: 0.22, shade: "#80000208", body: ["#2effffff", "#0affffff", "#1affffff"], tint: "#14000208", lift: 1.15,
  },
};
const PHASES = { before: SKIES.day, now: SKIES.dusk, after: SKIES.night };

// x0 is noon, x0 + q the sunset; the hour starts at the share g of the way between them; r is half the glass.
// Stars stay out of the box from the corner to quiet, where the words are.
const PLACE = {
  "1x1": { x0: 5, q: 49, y: 31, a: 19, g: 0.38, r: 6.5, sun: 4.1, from: -0.4, quiet: [0, 0] },
  "2x1": { x0: 90, q: 44, y: 45, a: 27, g: 0.38, r: 7, sun: 4.4, from: 0.05, quiet: [96, 72] },
  "2x2": { x0: 12, q: 112, y: 120, a: 38, g: 0.38, r: 10, sun: 6.4, from: -0.4, quiet: [142, 72] },
  "4x1": { x0: 160, q: 126, y: 47, a: 30, g: 0.4, r: 9, sun: 5.6, from: -0.35, quiet: [120, 72] },
  "4x2": { x0: 146, q: 128, y: 110, a: 37, g: 0.4, r: 11, sun: 7, from: -1, quiet: [146, 72] },
};

const dice = seed => {
  let s = seed;
  return () => (s = (s * 16807) % 2147483647) / 2147483647;
};
const said = v => v === undefined || v === null ? "" : String(v);
const line = (x0, y0, x1, y1) => path().M(x0, y0).L(x1, y1);

// A square, not a circle: the gradient ends clear, and arcs are dear in a drawing's budget.
const glow = (c, x, y, r, stops, more) => c.fill(rect(x - r, y - r, r * 2, r * 2), c.radial(x, y, r, stops), more);

function sky(c, w, h, p, light, sun, clouded) {
  const reach = Math.max(70, light.reach * Math.min(Math.max(w, h), 210));
  const low = Math.min(sun[1], p.y);
  c.fill(rect(0, 0, w, p.y + 0.5), c.linear(0, 0, 0, p.y, light.sky));
  if (light.stars) stars(c, w, p);
  c.group(() => {
    c.clip(rect(0, 0, w, p.y));
    c.scale(1.5, 0.82, sun[0], low);
    glow(c, sun[0], low, reach, light.glow, { blend: "screen" });
  });
  clouds(c, w, p, light, sun, light.stars ? 2 : clouded);
  c.fill(rect(-10, p.y - 2.5, w + 20, 3), light.haze, { alpha: 0.5, blur: 5 });
  c.fill(rect(0, p.y, w, h - p.y), c.linear(0, p.y, 0, p.y + Math.max(30, h - p.y), light.ground));
  if (light === SKIES.dusk) {
    c.group(() => {
      c.clip(rect(0, p.y, w, h - p.y));
      c.scale(1.5, 0.5, sun[0], p.y);
      glow(c, sun[0], p.y, reach * 0.7, light.glow, { alpha: light.glintAlpha * 0.6 });
    });
    glint(c, h, p, light, sun);
  }
  c.stroke(line(0, p.y, w, p.y), c.linear(0, 0, w, 0, ["#40ffffff", "#80ffffff", "#66ffffff"]), { width: 0.6 });
}

function clouds(c, w, p, light, sun, count) {
  const next = dice(11);
  c.group(() => {
    c.clip(rect(0, 0, w, p.y));
    for (let i = 0; i < count; i++) {
      const deep = (i + 0.6) / count;
      const y = p.y * (0.3 + 0.66 * Math.pow(deep, 0.75));
      const long = w * (0.75 - 0.35 * deep) * (0.7 + 0.6 * next());
      const x = w * (1.1 * next() - 0.05) - long / 2;
      const thick = p.y * 0.085 * (1.15 - deep) * (0.7 + 0.6 * next());
      const lift = thick * (1.2 - 2.2 * next());
      const streak = path().M(x, y).C(x + long * 0.3, y - lift, x + long * 0.62, y + lift * 0.4, x + long, y - lift * 0.7);
      const near = Math.max(0, 1 - Math.abs(x + long / 2 - sun[0]) / (w * 0.9));
      c.group(() => {
        c.translate(0, -thick * 0.35);
        c.ribbon(streak, [0, thick, thick * 0.5, thick * 0.9, 0], light.cloudShade, { alpha: light.cloudAlpha * 0.5, blur: thick * 1.5 });
      });
      c.ribbon(streak, [0, thick * 0.6, thick * 0.3, thick * 0.55, 0], light.cloud, {
        alpha: light.cloudAlpha * (0.35 + 0.65 * near), blur: thick * 0.9, blend: "screen",
      });
    }
  });
}

function stars(c, w, p) {
  const next = dice(29);
  const count = Math.round(w * p.y / 800);
  const shades = [path(), path(), path()];
  for (let i = 0; i < count; i++) {
    const [x, y] = [w * next(), p.y * 0.7 * next()];
    const [size, bright] = [0.34 + 0.4 * next(), 0.3 + 0.7 * next()];
    if (x < p.quiet[0] && y > 14 && y < p.quiet[1]) continue;
    const shade = Math.min(2, Math.floor(bright * (1 - y / p.y) * 3));
    shades[shade].M(x - size, y).L(x, y - size).L(x + size, y).L(x, y + size).Z();
  }
  shades.forEach((dots, i) => c.fill(dots, "#eaf1ff", { alpha: 0.25 + 0.3 * i }));
}

function glint(c, h, p, light, sun) {
  const next = dice(5);
  const rows = Math.min(5, Math.round((h - p.y) / 3.2));
  c.group(() => {
    c.clip(rect(0, p.y, sun[0] + 400, h - p.y));
    for (let i = 0; i < rows; i++) {
      const far = i / 5;
      const half = p.sun * (1.7 - 0.5 * far) * (0.65 + 0.6 * next());
      const y = p.y + 1 + i * 1.9 + i * i * 0.2;
      const x = sun[0] + (next() - 0.5) * p.sun * far * 1.4;
      c.ribbon(line(x - half, y, x + half, y), [0, 0.9 + 1.2 * far, 0], light.glint, {
        alpha: light.glintAlpha * (1 - far) * (0.35 + 0.4 * next()), blur: 1.4, blend: "screen",
      });
    }
  });
}

const ROUND = 0.42;

const course = (p, u) => {
  const angle = u * Math.PI / 2;
  return [p.x0 + p.q * ((1 - ROUND) * u + ROUND * Math.sin(angle)), p.y - p.a * Math.cos(angle)];
};

// A point moved off the course to the side, then the course's tangent there.
function side(p, u, off) {
  const angle = u * Math.PI / 2;
  const sin = Math.sin(angle), cos = Math.cos(angle);
  const dx = p.q * (1 - ROUND + ROUND * Math.PI / 2 * cos), dy = p.a * Math.PI / 2 * sin;
  const n = off / Math.sqrt(dx * dx + dy * dy);
  return [p.x0 + p.q * ((1 - ROUND) * u + ROUND * sin) + dy * n, p.y - p.a * cos - dx * n, dx, dy];
}

function trace(d, p, from, to, off, steps, first) {
  const k = (to - from) / steps / 3;
  let a = side(p, from, off);
  if (first) d.M(a[0], a[1]);
  for (let i = 1; i <= steps; i++) {
    const b = side(p, from + (to - from) * i / steps, off);
    d.C(a[0] + a[2] * k, a[1] + a[3] * k, b[0] - b[2] * k, b[1] - b[3] * k, b[0], b[1]);
    a = b;
  }
  return d;
}

function bent(p, r) {
  const d = trace(path(), p, p.g, 1, r, 2, true);
  const round = (u, off) => {
    const [x, y] = side(p, u, off);
    d.A(r, r, 0, 0, 1, x, y);
  };
  round(1, -r);
  trace(d, p, 1, p.g, -r, 2, false);
  round(p.g, r);
  return d.Z();
}

// Returns the travelled part, which the glass shows again on top of itself.
function way(c, p, u, light) {
  const x = course(p, p.from)[0];
  const solid = Math.min(1, u);
  const fade = alpha => c.linear(x, 0, x + (course(p, solid)[0] - x) * 0.6, 0, ["#00ffffff", alpha]);
  const done = trace(path(), p, p.from, solid, 0, 3, true);
  c.stroke(done, fade(light.stars ? "#80ffffff" : "#f2ffffff"), { width: 1.1, cap: "butt" });
  const ahead = trace(path(), p, solid, 1.4, 0, 3, true);
  c.stroke(ahead, c.linear(0, p.y, 0, p.y + p.r * 2, ["#8cffffff", "#00ffffff"]), { width: 1.1, cap: "butt" });
  return [done, ahead];
}

function disc(c, p, sun) {
  const [x, y] = sun;
  const r = p.sun * 0.8;
  glow(c, x, y, r * 3, [[0, "#fff4da"], [0.33, "#fff4da"], [1, "#00fff4da"]], { alpha: 0.55 });
  c.fill(circle(x, y, r), "#fffcf5", { shadow: { dx: 0, dy: 0, blur: 4, color: "#fff4da" } });
}

function bentEdge(p, r) {
  const points = [];
  const cap = (u, from) => {
    const [x, y] = course(p, u);
    const [sx, sy] = side(p, u, 1);
    const start = Math.atan2(sy - y, sx - x) + from;
    for (let i = 0; i <= 4; i++) {
      const a = start + Math.PI * i / 4;
      points.push([x + r * Math.cos(a), y + r * Math.sin(a), a]);
    }
  };
  const edge = (from, to, off) => {
    for (let i = 1; i < 4; i++) {
      const u = from + (to - from) * i / 4;
      const [[x, y], [sx, sy]] = [course(p, u), side(p, u, off)];
      points.push([sx, sy, Math.atan2(sy - y, sx - x)]);
    }
  };
  cap(1, 0);
  edge(1, p.g, -r);
  cap(p.g, Math.PI);
  edge(p.g, 1, r);
  return points;
}

function paneEdge(x, y, w, h, r) {
  const corners = [[x + r, y + r], [x + w - r, y + r], [x + w - r, y + h - r], [x + r, y + h - r]];
  return corners.flatMap(([cx, cy], corner) => range(4, i => {
    const a = Math.PI * (1 + corner / 2 + i / 6);
    return [cx + r * Math.cos(a), cy + r * Math.sin(a), a];
  }));
}

// Light from the upper left: an edge is as bright as its normal faces the light or its reflection from inside, after
// DefaultHighlightShaderString of https://github.com/Kyant0/AndroidLiquidGlass (Copyright 2025 Kyant, Apache-2.0).
// The edge is one stroke painted by angle around (cx, cy), which must see every point of the outline.
function rimLight(c, d, points, [cx, cy], { width, blur, falloff, alpha, angle = Math.PI / 4 }) {
  const shade = n => {
    const facing = Math.cos(n - angle);
    const share = Math.pow(Math.abs(facing), falloff) * (facing < 0 ? 1 : 0.7) * alpha;
    return "#" + Math.round(share * 255).toString(16).padStart(2, "0") + "ffffff";
  };
  const stops = points.map(([x, y, n]) => [(Math.atan2(y - cy, x - cx) / Math.PI / 2 + 1) % 1, shade(n)]).sort((a, b) => a[0] - b[0]);
  c.stroke(d, c.sweep(cx, cy, [[0, stops[0][1]], ...stops, [1, stops[0][1]]]), { width, blur, blend: "plus" });
}

// The hour as a piece of glass bent along the course. The lens is flat, so it takes the chord of the piece.
function hourGlass(c, p, light, bead, course_) {
  const d = bent(p, p.r);
  const a = course(p, p.g), b = course(p, 1);
  const [mx, my] = [(a[0] + b[0]) / 2, (a[1] + b[1]) / 2];
  const tilt = Math.atan2(b[1] - a[1], b[0] - a[0]) * 180 / Math.PI;
  const half = Math.hypot(b[0] - a[0], b[1] - a[1]) / 2 + p.r;
  const lit = light === SKIES.dusk;

  c.shadow(d, { dy: p.r * 0.55, blur: p.r * 1.5, color: light.shade });
  if (lit) c.group(() => {
    c.clip(d, { out: true });
    c.rotate(tilt, mx, my);
    c.fill(ellipse(mx + half * 0.12, my + p.r * 1.35, half * 0.62, p.r * 0.34), "#ffc25a", { alpha: 0.75, blur: p.r * 0.8, blend: "screen" });
  });

  const pane = { x: mx - half, y: my - p.r, w: half * 2, h: p.r * 2 };
  const lens = { ...pane, r: p.r, depth: p.r * 0.8, bend: p.r * 1.3, dispersion: 0.5 };
  c.group(() => {
    c.clip(d);
    c.rotate(tilt, mx, my);
    const room = rect(pane.x - p.r, pane.y - p.r, pane.w + p.r * 2, pane.h + p.r * 2);
    c.layer({ clip: room, backdrop: { blur: 1.5, saturate: 1.3, brightness: light.lift, lens } }, () => {});
  });
  c.fill(d, c.linear(mx + p.r * 0.5, my - p.r, mx - p.r * 0.5, my + p.r, light.body));

  c.group(() => {
    c.clip(d);
    if (lit && bead) {
      glow(c, bead[0], bead[1], p.r * 3, [[0, "#fffff3cc"], [0.22, "#b3ffd67a"], [0.5, "#40ffa838"], [1, "#00ff9030"]], { blend: "screen" });
    }
    for (const part of course_) c.stroke(part, lit ? "#ccffffff" : "#80ffffff", { width: 1.1 });
  });
  if (bead) {
    const [x, y] = bead;
    c.fill(circle(x, y, p.sun), "#fffdf2", { shadow: { dx: 0, dy: 0, blur: p.sun * 1.1, color: "#ffb52e" } });
  }

  c.innerShadow(d, { dx: -0.4, dy: -1.6, blur: 3, color: lit ? "#8cfff0c4" : "#59ffffff" });
  c.innerShadow(d, { dx: 0.3, dy: 1.4, blur: 2.4, color: "#8cffffff" });
  const core = course(p, (p.g + 1) / 2);
  const edge = bentEdge(p, p.r);
  c.group(() => {
    c.clip(d);
    rimLight(c, d, edge, core, { width: p.r * 0.34, blur: p.r * 0.1, falloff: 2.2, alpha: 0.4 });
    rimLight(c, d, edge, core, { width: 1.2, falloff: 1.4, alpha: 0.9 });
  });
}

// A flat piece of glass; the first of a kind bends what is behind it, the others only frost it.
function pane(c, x, y, w, h, light, lead) {
  const r = Math.min(16, w / 2, h / 2);
  const d = rect(x, y, w, h, r);
  const lens = lead ? { x, y, w, h, r, depth: r * 0.8, bend: r * 1.2, dispersion: 0.25 } : undefined;
  c.shadow(d, { dy: 2, blur: 8, color: light.shade });
  c.layer({ clip: d, backdrop: { blur: lead ? 1.5 : 4, saturate: 1.3, brightness: light.lift, lens } }, () => {
    c.fill(d, light.tint);
    c.fill(d, c.linear(x + h * 0.5, y, x, y + h, light.body));
  });
  if (lead) c.innerShadow(d, { dx: -0.3, dy: -1.2, blur: 3, color: "#40ffffff" });
  c.innerShadow(d, { dx: 0.3, dy: 1, blur: 2, color: lead ? "#8cffffff" : "#4dffffff" });
  if (!lead) return c.stroke(d, c.linear(x, y, x + h, y + h, ["#99ffffff", "#1fffffff", "#66ffffff"]), { width: 0.7 });
  c.group(() => {
    c.clip(d);
    rimLight(c, d, paneEdge(x, y, w, h, r), [x + w / 2, y + h / 2], { width: 1.6, falloff: 1.4, alpha: 0.95 });
  });
}

function write(c, value, x, y, size, room, more = {}) {
  let words = said(value);
  if (!words) return;
  const ems = __measure(words, "strong");
  const fits = Math.max(READABLE, Math.min(size, room / ems));
  if (ems * fits > room) words = `${words.slice(0, Math.floor(words.length * room / (ems * fits)) - 2).trimEnd()}...`;
  c.text(words, x, y, { font: SEMI, size: fits, paint: WHITE, shadow: SOFT, max: room, ...more });
}

const advance = s => [...s].every(mark => mark in ADVANCE) ? sum([...s].map(mark => ADVANCE[mark])) : __measure(s, "strong");

// Figures large and light, units small; the colon is lifted to the middle of the figures. Returns the width.
function figures(c, value, x, base, size, room, { align = "start", draw = true } = {}) {
  const words = said(value);
  const counted = /\d/.test(words);
  const parts = [];
  for (const word of words.split(" ").filter(Boolean)) {
    if (/\d/.test(word)) {
      word.split(/(:)/).filter(Boolean).forEach((s, i) => parts.push({ s, big: true, gap: i || !parts.length ? 0 : 0.17 }));
    } else parts.push({ s: word, big: !counted, gap: parts.length ? counted ? 0.08 : 0.22 : 0 });
  }
  if (!parts.length) return 0;
  const across = part => part.gap + advance(part.s) * (part.big ? 1 : 0.44);
  const ems = sum(parts.map(across)) - (BEARING[words[0]] || 0);
  const fits = Math.min(size, room / ems);
  if (!draw) return ems * fits;
  let at = x - (align === "end" ? ems : align === "center" ? ems / 2 : (BEARING[words[0]] || 0)) * fits;
  for (const part of parts) {
    at += part.gap * fits;
    c.text(part.s, at, base - (part.s === ":" ? 0.105 * fits : 0), {
      font: part.big ? REGULAR : SEMI, size: fits * (part.big ? 1 : 0.44), paint: WHITE, shadow: SOFT,
    });
    at += advance(part.s) * fits * (part.big ? 1 : 0.44);
  }
  return ems * fits;
}

// The words of a tile with a course: a heading, the value under it, and what stands along the bottom.
function words(c, t, p, { head, value, small = value, word, place, start, end, foot }) {
  const { w, cols, rows, one } = t;
  if (one) {
    write(c, word, 11, 48, 9.5, 52, { alpha: 0.85 });
    figures(c, small, 11, 63, 17, 50);
    return;
  }
  if (rows === 1) {
    const x = cols === 2 ? 14 : 18;
    figures(c, value, x, cols === 2 ? 36 : 38, cols === 2 ? 28 : 33, cols === 2 ? 72 : 130);
    write(c, head, x, cols === 2 ? 58 : 60, cols === 2 ? 10.5 : 12.5, cols === 2 ? 100 : 150);
    return;
  }
  const broad = cols === 4;
  write(c, head, 16, 27, 13, broad ? 160 : 120);
  figures(c, value, 16, broad ? 68 : 66, broad ? 44 : 41, broad ? 150 : 120);
  if (broad) write(c, place, w - 16, 27, 13, 104, { align: "end", alpha: 0.75 });
  if (foot) return write(c, foot, broad ? w - 16 : 16, 138, 12, broad ? 150 : 120, { align: broad ? "end" : "start", alpha: 0.9 });
  if (!broad) return write(c, [start, end].filter(Boolean).join(" - "), 16, 138, 12, 120, { alpha: 0.9 });
  write(c, start, course(p, p.g)[0], 138, 12, 60, { align: "center", alpha: 0.95 });
  write(c, end, course(p, 1)[0], 138, 12, 60, { align: "center", alpha: 0.95 });
}

const hour = (c, t, { phase = "before", start = "", end = "", left = "", lead = "", share = 0, place = "", label = "", short = "" }) => {
  const p = PLACE[`${t.cols}x${t.rows}`];
  const light = PHASES[phase] || PHASES.before;
  const night = phase === "after", now = phase === "now", early = !night && !now;
  const u = early ? p.g * clamp(share) : now ? p.g + (1 - p.g) * clamp(share) : 1.16;
  const sun = course(p, u);
  sky(c, t.w, t.h, p, light, sun, 3);
  const travelled = way(c, p, u, light);
  if (early) disc(c, p, sun);
  hourGlass(c, p, light, now ? sun : undefined, travelled);
  const counting = !night && said(left) !== "";
  const head = early && counting ? [label, lead].filter(Boolean).join(" ") : label;
  words(c, t, p, {
    head, place, value: counting ? left : start, small: now && counting ? left : start,
    word: said(short) || said(label), ...(night && t.cols === 2 ? {} : { start, end }),
  });
};

const number = (c, t, { value = "", unit = "", label = "", foot = "", share, sky: time = "dusk" }) => {
  const p = PLACE[`${t.cols}x${t.rows}`];
  const light = SKIES[time] || SKIES.dusk;
  const u = share === undefined ? 1 : p.g + (1 - p.g) * clamp(share);
  const bead = share === undefined ? undefined : course(p, u);
  sky(c, t.w, t.h, p, light, course(p, u), 3);
  hourGlass(c, p, light, bead, way(c, p, u, light));
  const whole = [said(value), said(unit)].filter(Boolean).join(" ");
  words(c, t, p, { head: said(label) || said(foot), value: whole, small: value, word: said(label) || said(unit), foot });
};

const list = (c, t, { label = "", rows: all = [], sky: time = "night" }) => {
  const { w, h, cols, rows, one } = t;
  const light = SKIES[time] || SKIES.night;
  const p = { ...PLACE[`${cols}x${rows}`], y: h * (one ? 0.6 : 0.78), quiet: [w, h] };
  sky(c, w, h, p, light, [w * 0.74, p.y - 2], 2);
  const pair = row => Array.isArray(row) ? row : [row.name, row.value];
  if (!all.length) {
    const wide = Math.min(w - 20, 108), high = one ? 28 : 34;
    const top = one ? 10 : (h - high) / 2 - 6;
    pane(c, (w - wide) / 2, top, wide, high, light, true);
    for (const dot of [-1, 0, 1]) c.fill(circle(w / 2 + dot * 11, top + high / 2, 2.4), WHITE, { alpha: 0.85 });
    return write(c, label, w / 2, h - (one ? 11 : 9), one ? 9.5 : 11, w - 16, { align: "center" });
  }
  if (one) {
    const [name, value] = pair(all[0]);
    pane(c, 8, 7, 56, 38, light, true);
    figures(c, value, 36, 33, 20, 44, { align: "center" });
    return write(c, name, 36, 61, 9.5, 58, { align: "center" });
  }
  if (rows === 1 && cols === 4) {
    const shown = all.slice(0, 3), wide = (w - 12) / shown.length;
    return shown.forEach((row, i) => {
      const [name, value] = pair(row), x = 9 + i * wide, mid = x + (wide - 6) / 2;
      pane(c, x, 8, wide - 6, h - 16, light, i === 0);
      write(c, name, mid, 25, 10.5, wide - 20, { align: "center", alpha: 0.9 });
      figures(c, value, mid, 53, 23, wide - 20, { align: "center" });
    });
  }
  const head = rows === 2 ? 32 : 0;
  const shown = all.slice(0, rows === 2 ? 4 : 2);
  if (head) write(c, label, 16, 23, 13, w - 32);
  const tall = (h - head - 8) / shown.length;
  shown.forEach((row, i) => {
    const [name, value] = pair(row), y = head + 4 + i * tall + 2, high = tall - 4, mid = y + high / 2;
    const size = Math.min(20, high * 0.72), most = w * 0.4;
    pane(c, 8, y, w - 16, high, light, i === 0);
    const taken = figures(c, value, w - 20, mid + size * 0.36, size, most, { align: "end" });
    write(c, name, 20, mid + Math.min(13, high * 0.5) * 0.36, Math.min(13, high * 0.5), w - 48 - taken);
  });
};

const COMPOSITIONS = { number, list, hour };

const glass = (t, { layout = "number", ...facts }) => {
  const composed = COMPOSITIONS[layout];
  if (!composed) throw new Error(`glass: no layout "${layout}", there is ${Object.keys(COMPOSITIONS).join(", ")}`);
  return { plate: PLATE, nodes: [canvas(0, 0, t.w, t.h, c => composed(c, t, facts), { id: "glass" })] };
};
return { glass };
