const looks = [
  t => glass(t, { layout: "number", value: "5", unit: "cups", label: "Water", foot: "three to go", sky: "day" }),
  t => glass(t, { layout: "list", label: "This week", rows: [["Reading", "5 h"], ["Walking", "12 km"], ["Cooking", "3"], ["Calls", "2"]] }),
  t => glass(t, { layout: "number", value: "128", unit: "pages", label: "Reading", foot: "since Monday", share: 0.6 }),
];

const ringOf = (x, y, r) => range(16, i => {
  const a = i / 8 * Math.PI;
  return [x + r * Math.cos(a), y + r * Math.sin(a), a];
});

function lensDisc(c, x, y, r, light) {
  const d = circle(x, y, r);
  const lens = { x: x - r, y: y - r, w: r * 2, h: r * 2, r, depth: r * 0.7, bend: r * 0.9, dispersion: 0.4 };
  c.shadow(d, { dy: r * 0.2, blur: r * 0.6, color: light.shade });
  c.layer({ clip: d, backdrop: { blur: 1.5, saturate: 1.3, brightness: light.lift, lens } }, () => {});
  c.fill(d, c.linear(x + r, y - r, x - r, y + r, light.body));
}

function lensRim(c, x, y, r) {
  const d = circle(x, y, r);
  c.innerShadow(d, { dx: 0.3, dy: 1.2, blur: 2.4, color: "#8cffffff" });
  c.group(() => {
    c.clip(d);
    rimLight(c, d, ringOf(x, y, r), [x, y], { width: r * 0.2, blur: r * 0.08, falloff: 2.2, alpha: 0.4 });
    rimLight(c, d, ringOf(x, y, r), [x, y], { width: 1.2, falloff: 1.4, alpha: 0.9 });
  });
}

function moonLens(c, x, y, r, light) {
  glow(c, x, y, r * 2, [[0, "#66dfe9ff"], [0.45, "#38cfe0ff"], [1, "#00cfe0ff"]], { blend: "screen" });
  lensDisc(c, x, y, r, light);
  const m = r * 0.8;
  const lit = path().M(x, y - m).A(m, m, 0, 0, 1, x, y + m).A(m * 0.62, m, 0, 0, 1, x, y - m).Z();
  c.fill(lit, c.linear(x + m, y - m, x - m, y + m, ["#fffdf6", "#e4e6ee"]), { shadow: { dx: 0, dy: 0, blur: r * 0.25, color: "#b3fff4da" } });
  for (const [dx, dy, size] of [[0.28, -0.4, 0.17], [0.5, 0.12, 0.11], [0.02, 0.3, 0.2], [-0.25, -0.12, 0.09]]) {
    c.fill(circle(x + dx * r, y + dy * r, size * r), "#2e5a6a8c", { blur: r * 0.02 });
  }
  lensRim(c, x, y, r);
}

const NIGHTS = [0.52, 0.7, 0.46, 0.82, 0.62, 0.74, 0.94];

function sleepBars(c, x, base, wide, high, count, light) {
  const step = wide / count, thick = step * 0.72;
  NIGHTS.slice(-count).forEach((share, i) => {
    const tall = high * share, left = x + i * step, lead = i === count - 1;
    if (lead) glow(c, left + thick / 2, base - tall / 2, tall * 0.8, [[0, "#80ffd9a0"], [1, "#00ffd9a0"]], { blend: "screen" });
    pane(c, left, base - tall, thick, tall, light, lead);
    if (lead) c.fill(rect(left + thick * 0.2, base - tall + thick * 0.2, thick * 0.6, tall - thick * 0.4, thick * 0.3), "#fff1d6", {
      alpha: 0.92, shadow: { dx: 0, dy: 0, blur: thick * 0.6, color: "#ffc265" },
    });
    else c.fill(rect(left + thick * 0.28, base - tall + thick * 0.28, thick * 0.44, tall - thick * 0.56, thick * 0.22), "#dfe8ff", { alpha: 0.5 });
  });
}

function poolGauge(c, x, top, bottom, thick, water, light) {
  const bulb = thick * 0.95, low = bottom - bulb, r = thick / 2;
  const tube = rect(x - r, top, thick, low - top, r);
  for (const [dy, half] of [[1, 3.4], [4.5, 2.6], [8, 1.8]]) {
    c.ribbon(line(x - half * thick, water + dy, x + half * thick, water + dy), [0, 1.4, 0], "#ffffff", { alpha: 0.55, blur: 0.6 });
  }
  c.shadow(tube, { dy: 2, blur: 8, color: light.shade });
  const lens = { x: x - r, y: top, w: thick, h: low - top, r, depth: r * 0.8, bend: r, dispersion: 0.3 };
  c.layer({ clip: tube, backdrop: { blur: 1.5, saturate: 1.3, brightness: light.lift, lens } }, () => {
    c.fill(tube, c.linear(x + r, top, x - r, top + thick * 3, light.body));
  });
  lensDisc(c, x, low, bulb, light);
  const inner = thick * 0.34, full = top + (low - top) * 0.34;
  const warm = c.linear(0, full, 0, bottom, ["#ffb347", "#f0553a"]);
  c.fill(rect(x - inner / 2, full, inner, low - full, inner / 2), warm);
  c.fill(circle(x, low, bulb * 0.62), warm, { shadow: { dx: 0, dy: 0, blur: thick * 0.5, color: "#ff8a3d" } });
  for (let i = 1; i < 6; i++) {
    const y = top + (low - bulb - top) * i / 6;
    c.stroke(line(x + r + 2, y, x + r + (i % 2 ? 6 : 9), y), "#ccffffff", { width: 1 });
  }
  c.stroke(tube, c.linear(x - r, top, x + r, low, ["#ccffffff", "#40ffffff", "#99ffffff"]), { width: 0.8 });
  c.innerShadow(tube, { dx: 0.3, dy: 1, blur: 2, color: "#8cffffff" });
  c.group(() => {
    c.clip(tube);
    rimLight(c, tube, paneEdge(x - r, top, thick, low - top, r), [x, (top + low) / 2], { width: 1.4, falloff: 1.4, alpha: 0.9 });
  });
  lensRim(c, x, low, bulb);
}

const HORIZON = { "4x2": 124, "2x2": 108, "2x1": 45, "1x1": 44 };

const still = subject => t => ({
  plate: PLATE,
  nodes: [canvas(0, 0, t.w, t.h, c => {
    const size = `${t.cols}x${t.rows}`;
    const light = subject.light;
    const p = { ...PLACE[size], y: HORIZON[size], quiet: size === "4x2" ? [150, 112] : [0, 0] };
    sky(c, t.w, t.h, p, light, subject.sun[size], 2);
    subject.draw(c, size, light);
    if (size === "4x2") {
      write(c, subject.title, 18, 32, 14, 140);
      figures(c, subject.value, 18, 86, 46, 140);
      write(c, subject.note, 18, 109, 12, 140, { alpha: 0.9 });
    } else if (size === "2x2") {
      figures(c, subject.value, 76, 140, 32, 132, { align: "center" });
    } else if (size === "2x1") {
      figures(c, subject.value, 70, 36, 27, 74);
      write(c, subject.note, 70, 60, 10.5, 76, { alpha: 0.9 });
    } else {
      figures(c, subject.short || subject.value, 36, 63, 18, 60, { align: "center" });
    }
  }, { id: "glass" })],
});

const moon = {
  title: "Full moon", value: "3 days", note: "until full", light: SKIES.night,
  sun: { "4x2": [232, 120], "2x2": [76, 104], "2x1": [36, 43], "1x1": [36, 42] },
  draw(c, size, light) {
    const [x, y, r] = { "4x2": [232, 66, 47], "2x2": [76, 58, 42], "2x1": [35, 35, 26], "1x1": [36, 25, 19] }[size];
    moonLens(c, x, y, r, light);
  },
};

const slept = {
  title: "Sleep", value: "7:20 h", short: "7:20", note: "last night", light: SKIES.dusk,
  sun: { "4x2": [284, 110], "2x2": [128, 98], "2x1": [54, 40], "1x1": [54, 40] },
  draw(c, size, light) {
    const [x, base, wide, high, count] = {
      "4x2": [164, 124, 134, 96, 7], "2x2": [18, 108, 120, 86, 7], "2x1": [9, 45, 56, 36, 5], "1x1": [13, 43, 49, 33, 5],
    }[size];
    sleepBars(c, x, base, wide, high, count, light);
  },
};

const pool = {
  title: "Pool", value: "27 °C", short: "27°", note: "warm enough", light: SKIES.day,
  sun: { "4x2": [276, 34], "2x2": [120, 30], "2x1": [10, 14], "1x1": [56, 14] },
  draw(c, size, light) {
    const [x, top, bottom, thick] = { "4x2": [224, 16, 142, 21], "2x2": [72, 9, 110, 19], "2x1": [35, 5, 64, 12], "1x1": [34, 5, 47, 9] }[size];
    poolGauge(c, x, top, bottom, thick, HORIZON[size], light);
  },
};

const subjects = [still(moon), still(slept), still(pool)];
