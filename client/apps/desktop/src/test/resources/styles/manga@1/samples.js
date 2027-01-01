const looks = [
  t => manga(t, { layout: "number", value: "5", unit: "cups", label: "Water", foot: "three to go" }),
  t => manga(t, { layout: "list", label: "This week", rows: [["Reading", "5 h"], ["Walking", "12 km"], ["Cooking", "3"], ["Calls", "2"]] }),
  t => manga(t, { layout: "number", value: "128", unit: "pages", label: "Reading", foot: "since Monday" }),
];

function placed(p, x, y, s) {
  const at = points => points.map((v, i) => (i % 2 ? y : x) + v * s), thick = width => width * Math.sqrt(s);
  return {
    line: (points, width = 1.8, more = {}) => p.line(at(points), { width: thick(width), wobble: 0.5 * s, ...more }),
    ring: (cx, cy, rx, ry, width = 1.8) => p.ring(x + cx * s, y + cy * s, rx * s, ry * s, { width: thick(width), wobble: 0.4 * s }),
    blob: (points, paint) => p.blob(at(points), paint),
    patch: (points, paint) => p.patch(at(points), paint),
    shade: (points, angle) => p.hatch(at(points), { angle, gap: Math.max(2, 3.2 * s), width: thick(0.8) }),
  };
}

function kettle(d) {
  const body = [22, 80, 20, 62, 29, 47, 46, 41, 63, 47, 72, 62, 70, 80];
  d.line([28, 49, 24, 24, 46, 13, 68, 24, 64, 49], 4);
  d.patch([69, 55, 82, 44, 89, 31, 96, 35, 86, 58, 72, 70]);
  d.line([69, 55, 81, 46, 89, 31], 2);
  d.line([71, 71, 86, 58, 96, 35], 2);
  d.line([89, 31, 96, 35], 2);
  d.blob([...body, 46, 85]);
  d.shade([55, 47, 68, 58, 70, 79, 50, 83, 61, 70], 60);
  d.line(body, 2.4);
  d.line([22, 80, 46, 85, 70, 80], 2.6);
  d.line([31, 48, 46, 53, 61, 48], 1.4);
  d.line([30, 66, 32, 57, 38, 51], 1.2, { press: "swell" });
  d.ring(46, 37, 5, 4, 2);
  d.line([89, 24, 83, 18, 90, 11, 85, 3], 1.5, { press: "swell" });
  d.line([97, 27, 101, 19, 95, 13, 98, 7], 1.2, { press: "swell" });
  d.shade([16, 89, 78, 89, 66, 94, 26, 94], 12);
}

function bicycle(d) {
  for (const x of [22, 78]) {
    d.ring(x, 64, 19, 19, 3);
    for (const [dx, dy] of [[15, 0], [0, 15], [11, 11], [11, -11]]) d.line([x - dx, 64 - dy, x + dx, 64 + dy], 0.7, { press: "letter" });
    d.ring(x, 64, 2.5, 2.5, 2);
  }
  d.line([22, 64, 39, 40], 2.6);
  d.line([39, 40, 66, 40], 2.6);
  d.line([66, 40, 49, 65], 2.6);
  d.line([49, 65, 22, 64], 2.6);
  d.line([37, 32, 49, 65], 2.6);
  d.line([78, 64, 63, 30], 2.6);
  d.line([63, 30, 72, 27, 76, 32, 71, 36], 2.4);
  d.blob([27, 31, 36, 28, 47, 30, 38, 34], "#14110f");
  d.ring(49, 65, 6, 6, 2);
  d.line([49, 65, 56, 74], 1.8);
  d.line([52, 74, 61, 74], 2.6);
  d.line([0, 30, 20, 30], 1.6, { press: "flick" });
  d.line([2, 40, 16, 40], 1.2, { press: "flick" });
  d.shade([6, 87, 96, 87, 84, 92, 18, 92], 10);
}

function goldfish(d) {
  const bowl = around(50, 55, 39, 36, -Math.PI * 0.34, Math.PI * 1.34, 13).flat();
  d.blob(bowl);
  d.shade([16, 72, 30, 85, 50, 89, 70, 85, 84, 72, 70, 82, 50, 85, 30, 81], 40);
  d.line(bowl, 2.4);
  d.ring(50, 22, 21, 5, 2);
  d.line([13, 42, 30, 45, 50, 41, 70, 45, 87, 42], 1.4, { press: "swell" });
  d.patch([37, 62, 20, 50, 25, 62, 20, 75], "#ffb01f");
  d.line([37, 62, 20, 50, 25, 62, 20, 75, 37, 62], 1.6);
  d.blob([35, 62, 45, 53, 60, 52, 70, 61, 61, 71, 46, 71], "#ffb01f");
  d.line([35, 62, 45, 53, 60, 52, 70, 61, 61, 71, 46, 71, 35, 62], 2);
  d.line([56, 55, 53, 61, 56, 68], 1.2, { press: "swell" });
  d.blob([61, 58, 64, 55.5, 66, 58.5, 63.5, 61], "#14110f");
  d.line([46, 54, 50, 46, 58, 52], 1.4);
  d.ring(74, 51, 3, 3, 1.2);
  d.ring(78, 35, 2, 2, 1);
  d.line([25, 83, 29, 74, 24, 68, 28, 60], 1.4, { press: "flick" });
  d.line([30, 85, 35, 78, 32, 73], 1.2, { press: "flick" });
}

const STANDS = {
  "4x2": { x: 158, y: 12, s: 1.34 },
  "2x2": { x: 26, y: 8, s: 0.98 },
  "2x1": { x: 7, y: 8, s: 0.55 },
  "1x1": { x: 13, y: 6, s: 0.46 },
};

const frame = (x0, y0, x1, y1) => [x0, y0, x1, y0, x1, y1, x0, y1];

const still = (subject, seed) => t => ({
  plate: PAPER,
  nodes: [canvas(0, 0, t.w, t.h, c => ink(c, seed + t.cols * 131 + t.rows * 13, p => {
    const size = `${t.cols}x${t.rows}`, { x, y, s } = STANDS[size];
    const drawn = () => subject.draw(placed(p, x, y, s));
    const value = (cx, foot, height, room, align) => {
      const long = Math.min(room, wide(said(subject.value)) * height), from = align === "center" ? cx - long / 2 : cx;
      if (subject.gold) p.swash(from - 3, foot - height * 0.08, from + long + 3, foot - height * 0.2, height * 0.42, { hairs: 3 });
      p.word(subject.value, cx, foot, height, { align, room, weight: 0.19, halo: 1.6 });
    };
    p.patch([-2, -2, t.w + 2, -2, t.w + 2, t.h + 2, -2, t.h + 2]);
    if (size === "4x2") {
      p.panel([5, 5, 142, 5, 126, 147, 5, 147], () => p.hatch([5, 128, 24, 147, 5, 147], { angle: 45, gap: 2.8, cross: true }));
      p.panel([147, 5, 307, 5, 307, 147, 131, 147], () => {
        p.focus(224, 78, 74, 66, [135, 5, 307, 147], { step: 9, width: 1.8 });
        drawn();
      });
      p.say(subject.title, 14, 28, 17, 108, { weight: 0.18 });
      value(14, 88, 34, 108, "start");
      p.note(subject.note, 13, 104, 9, 110, { lines: 2 });
    } else if (size === "2x2") {
      p.panel([5, 5, 147, 5, 147, 104, 5, 112], () => {
        p.focus(76, 56, 56, 50, [5, 5, 147, 112], { step: 11, width: 1.6 });
        drawn();
      });
      p.panel([5, 117, 147, 109, 147, 147, 5, 147], () => value(76, 141, 22, 124, "center"));
    } else if (size === "2x1") {
      p.panel([4, 4, 70, 4, 62, 68, 4, 68], drawn);
      p.panel([75, 4, 148, 4, 148, 68, 67, 68], () => {
        value(109, 34, 20, 66, "center");
        p.say(subject.note, 108, 52, 8.5, 66, { lines: 2, high: 24, align: "center" });
      });
    } else {
      p.panel(frame(4, 4, 68, 68), () => {
        drawn();
        value(36, 63, 13, 56, "center");
      }, { width: 1.6 });
    }
  }), { id: "scene" })],
});

const subjects = [
  still({ title: "Kettle", value: "2 min", note: "until it boils", gold: true, draw: kettle }, 3),
  still({ title: "Bicycle", value: "12 km", note: "ridden today", gold: true, draw: bicycle }, 59),
  still({ title: "Goldfish", value: "3 h", note: "since food", draw: goldfish }, 113),
];
