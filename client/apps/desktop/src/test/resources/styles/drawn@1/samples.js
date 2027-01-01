const looks = [
  t => drawn(t, { layout: "number", value: "5", unit: "cups", label: "Water today", foot: "three to go" }),
  t => drawn(t, { layout: "list", label: "This week", rows: [["Reading", "5 h"], ["Walking", "12 km"], ["Cooking", "3"], ["Calls", "2"]] }),
  t => drawn(t, { layout: "number", value: "128", unit: "pages", label: "Reading", foot: "since Monday" }),
];

const oval = (x, y, rx, ry) => Array.from({ length: 16 }, (_, i) => {
  const a = (i >> 1) / 8 * Math.PI * 2 + 4;
  return i % 2 ? y + Math.sin(a) * ry * 1.06 : x + Math.cos(a) * rx * 1.06;
});

const closed = p => corners(path(), [...p, p[0], p[1]]);

const teapot = {
  title: "Tea time", value: "3 min", note: "left to steep",
  wash(c) {
    pulls(c, [LIGHT.before.bank], [[8, 86, 92, 84, 10, 0]]);
    c.fill(blob(oval(48, 61, 27, 23)), pigment("#5f8fa8", 0.72), { alpha: 0.85 });
    c.fill(blob(oval(41, 68, 16, 12)), pigment("#3f6a86", 0.72), { alpha: 0.5 });
    c.fill(blob(oval(48, 38, 15, 5)), pigment("#c98d70"), { alpha: 0.8 });
  },
  pen(c, k) {
    ink(c, blob(oval(48, 60, 27, 23)), heavy(FIRM, 1.1 * k), { again: 1 });
    ink(c, line(path(), [73, 56, 81, 52, 85, 42, 91, 33]), heavy(NIB, 1.4 * k));
    ink(c, line(path(), [74, 70, 85, 62, 90, 47, 97, 36]), heavy(NIB, 1.4 * k));
    ink(c, line(path(), [91, 33, 94, 35, 97, 36]), heavy(NIB, 1.1 * k));
    ink(c, line(path(), [23, 49, 10, 45, 6, 59, 12, 71, 24, 73]), heavy(NIB, 1.9 * k), { again: 1 });
    ink(c, line(path(), [31, 42, 38, 34, 48, 32, 58, 34, 65, 42]), heavy(NIB, 1.3 * k));
    ink(c, line(path(), [31, 42, 48, 45, 65, 42]), heavy(FIRM, 0.9 * k));
    ink(c, blob(oval(48, 27, 4, 4)), heavy(FIRM, 1 * k));
    ink(c, line(path(), [34, 84, 48, 87, 62, 84]), heavy(NIB, 1.4 * k));
    for (const [x, y] of [[58, 78], [63, 74], [67, 69]]) ink(c, line(path(), [x, y, x + 3, y - 3, x + 6, y - 7]), heavy(FIRM, 0.6 * k));
    ink(c, line(path(), [91, 27, 86, 21, 94, 14, 90, 5]), heavy(FIRM, 0.9 * k), { alpha: 0.75 });
    ink(c, line(path(), [81, 25, 77, 19, 83, 13, 80, 8]), heavy(FIRM, 0.7 * k), { alpha: 0.6 });
  },
};

const LEAVES = [
  [50, 24, -92, 19], [50, 26, -162, 19], [50, 26, -20, 19], [34, 39, -175, 21], [34, 39, -100, 18],
  [67, 34, -5, 21], [67, 34, -80, 18], [50, 45, -150, 18], [50, 46, -28, 18],
];

function leaf(x, y, deg, long) {
  const a = deg * Math.PI / 180, dx = Math.cos(a) * long, dy = Math.sin(a) * long;
  const mx = x + dx * 0.45, my = y + dy * 0.45;
  return path().M(x, y).Q(mx - dy * 0.55, my + dx * 0.55, x + dx, y + dy).Q(mx + dy * 0.55, my - dx * 0.55, x, y);
}

const basil = {
  title: "Basil", value: "2 days", note: "since watering",
  wash(c) {
    pulls(c, [LIGHT.before.bank], [[14, 92, 86, 91, 9, 0]]);
    c.fill(closed([32, 63, 68, 63, 62, 92, 38, 92]), pigment("#b0603c", 0.7), { alpha: 0.85 });
    c.fill(closed([28, 55, 72, 55, 71, 64, 29, 64]), pigment("#c98d70", 0.8), { alpha: 0.9 });
    LEAVES.forEach((at, i) => c.fill(leaf(...at), pigment(i % 3 === 1 ? "#93a852" : "#5f8240", 0.75), { alpha: 0.85 }));
  },
  pen(c, k) {
    ink(c, line(path(), [50, 55, 49, 44, 51, 34, 50, 24]), heavy(NIB, 1.3 * k));
    ink(c, line(path(), [50, 52, 42, 44, 34, 39]), heavy(FIRM, 0.9 * k));
    ink(c, line(path(), [50, 48, 59, 40, 67, 34]), heavy(FIRM, 0.9 * k));
    for (const [x, y, deg, long] of LEAVES) {
      const a = deg * Math.PI / 180;
      ink(c, leaf(x, y, deg, long), heavy(FIRM, 0.65 * k));
      ink(c, line(path(), [x, y, x + Math.cos(a) * long * 0.4, y + Math.sin(a) * long * 0.4, x + Math.cos(a) * long * 0.7, y + Math.sin(a) * long * 0.7]), heavy(FIRM, 0.4 * k), { alpha: 0.7 });
    }
    ink(c, closed([28, 55, 72, 55, 71, 64, 29, 64]), heavy(FIRM, 1 * k), { again: 1 });
    ink(c, corners(path(), [32, 64, 38, 92, 62, 92, 68, 64]), heavy(NIB, 1.4 * k), { again: 1 });
    for (const x of [56, 60]) ink(c, line(path(), [x, 87, x + 2, 78, x + 5, 69]), heavy(FIRM, 0.6 * k));
  },
};

const BOWS = [[45, 74], [38, 87], [22, 93]];

const kite = {
  title: "Windy", value: "18 km/h", note: "good for a kite",
  wash(c) {
    pulls(c, LIGHT.before.sky, [[6, 20, 94, 17, 20, 0], [2, 40, 72, 39, 15, 1], [40, 58, 98, 56, 13, 0]], 0.6);
    const red = pigment("#c4563a", 0.8), yellow = pigment("#f2b43f", 0.8);
    c.fill(closed([60, 5, 59, 30, 34, 30]), red, { alpha: 0.9 });
    c.fill(closed([60, 5, 84, 28, 59, 30]), yellow, { alpha: 0.9 });
    c.fill(closed([34, 30, 59, 30, 54, 62]), yellow, { alpha: 0.9 });
    c.fill(closed([59, 30, 84, 28, 54, 62]), red, { alpha: 0.9 });
    for (const [x, y] of BOWS) c.fill(closed([x - 5, y - 4, x + 5, y + 4, x + 5, y - 4, x - 5, y + 4]), red, { alpha: 0.8 });
  },
  pen(c, k) {
    ink(c, closed([60, 5, 84, 28, 54, 62, 34, 30]), heavy(FIRM, 1.1 * k), { again: 1 });
    ink(c, line(path(), [60, 5, 59, 30, 54, 62]), heavy(NIB, 1 * k));
    ink(c, line(path(), [34, 30, 59, 30, 84, 28]), heavy(NIB, 1 * k));
    ink(c, line(path(), [54, 62, 43, 70, 48, 81, 36, 87, 24, 95, 13, 88]), heavy(FIRM, 0.8 * k));
    for (const [x, y] of BOWS) ink(c, closed([x - 5, y - 4, x + 5, y + 4, x + 5, y - 4, x - 5, y + 4]), heavy(FIRM, 0.7 * k));
    ink(c, line(path(), [59, 32, 69, 55, 76, 78, 94, 97]), heavy(FIRM, 0.6 * k), { alpha: 0.8 });
    ink(c, corners(path(), [9, 16, 14, 20, 19, 15]), heavy(FIRM, 0.7 * k));
    ink(c, corners(path(), [19, 28, 23, 31, 27, 27]), heavy(FIRM, 0.6 * k));
  },
};

const STANDS = {
  "4x2": { x: 158, y: 5, s: 1.42 },
  "2x2": { x: 16, y: 3, s: 1.2 },
  "2x1": { x: 3, y: 3, s: 0.67 },
  "1x1": { x: 8, y: 1, s: 0.57 },
};

const still = (subject, seed) => t => ({
  plate: PAPER,
  nodes: [canvas(0, 0, t.w, t.h, c => {
    const size = `${t.cols}x${t.rows}`, { x, y, s } = STANDS[size];
    const placed = draw => c.group(() => {
      c.translate(x, y);
      c.scale(s);
      draw();
    });
    turn = seed + t.cols * 131 + t.rows * 13;
    sheet = rect(-2, -2, t.w + 4, t.h + 4);
    paper(c);
    layer(c, 0.45, () => placed(() => subject.wash(c)));
    layer(c, 0.3, () => {
      placed(() => subject.pen(c, 1 / Math.sqrt(s)));
      if (size === "4x2") meadow(c, 10, 150, 143, t.h, false);
    });
    layer(c, 0.16, () => {
      if (size === "4x2") {
        word(c, subject.title, 18, 34, 24, { room: 140, thick: 0.045 });
        amount(c, subject.value, 18, 92, 40, 130);
        note(c, subject.note, 20, 119, 13, 134);
      } else if (size === "2x2") {
        word(c, subject.title, 76, 141, 19, { align: "center", room: 130, thick: 0.045 });
      } else if (size === "2x1") {
        word(c, subject.title, 76, 32, 18, { room: 70, thick: 0.045 });
        note(c, subject.note, 77, 50, 10, 68);
      } else {
        word(c, subject.title, 36, 67, 11, { align: "center", room: 60 });
      }
    });
  }, { id: "drawn" })],
});

const subjects = [still(teapot, 0), still(basil, 97), still(kite, 211)];
