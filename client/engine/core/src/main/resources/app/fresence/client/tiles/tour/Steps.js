tile({
  name: "Steps",
  render({ w, h }) {
    const c = tones("primary"), week = [5, 8, 3, 9, 11, 6, 7], step = (w - 16) / 7, tall = h - 24;
    const front = [
      shape("cookie12", w / 2, h / 2, 56, { id: "ring", fill: c.soft }),
      outline("cookie12", w / 2, h / 2, 56, 7, c.strong, 0.72, { id: "done" }),
      icon("directions_walk", w / 2, h / 2, 26, { id: "walk", align: "center", base: "mid", fill: c.ink }),
    ];
    const back = week.map((value, i) =>
      rect(9 + i * step, h - 12 - tall * value / 11, step - 2, tall * value / 11, 3, { id: "bar" + i, fill: i === 6 ? c.strong : c.mid }));
    return { plate: c.plate, nodes: front, back: { plate: c.plate, nodes: back } };
  },
});
