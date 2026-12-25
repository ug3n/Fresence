tile({
  name: "Фокус",
  knobs: {
    minutes: { label: "Фокус", min: 10, max: 60, step: 5, value: 25, unit: " мин" },
    cookie: { label: "Форма", choice: ["cookie12", "cookie9", "flower", "clover8"], value: "cookie12" },
  },
  sample: { mode: "focus", passed: 11 },
  states: { "Перерыв": { mode: "rest", passed: 1 } },
  render({ data, knobs, w, h, one, cols, rows, now }) {
    const work = data.mode === "focus", total = (work ? knobs.minutes : 5) * 60000, start = now - data.passed * 60000, end = start + total;
    const inside = one || (cols === 2 && rows === 2), side = rows === 1 && !one;
    const d = one ? 62 : side ? 56 : 128, x = inside ? w / 2 : w - (side ? 40 : 82), y = h / 2;
    const c = tones(work ? "secondary" : "tertiary");
    const form = work ? knobs.cookie : "flower", clock = until(end);
    const cookie = [
      shape(form, x, y, d, { id: "whole", fill: mix(c.plate, c.strong, 0.12), rotate: spin(80) }),
      shape(form, x, y, work ? between(d, d * 0.24, start, end) : { loop: [d * 0.62, d * 0.86], s: 5 },
        { id: "left", fill: inside ? mix(c.plate, c.strong, 0.24) : c.strong, rotate: spin(80) }),
    ];
    return { plate: c.plate, nodes: [cookie, inside
      ? text(clock, x, y, one ? 19 : 36, { id: "value", align: "center", base: "mid", face: "hero", fill: c.ink })
      : title({ x: 16, y: side ? 17 : 38, w: w - d - 52, size: side ? 32 : 60, labelSize: side ? 13 : 15 }, { label: work ? "Фокус" : "Перерыв", value: clock, ink: c.ink })] };
  },
});
