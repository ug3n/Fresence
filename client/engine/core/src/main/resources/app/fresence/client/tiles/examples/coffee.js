tile({
  name: "Coffee",
  state: { cups: 0 },
  reset: "day",
  on: { cup: { label: "+1 cup", run: state => ({ cups: state.cups + 1 }) } },
  knobs: {
    limit: { label: "Too many after", min: 1, max: 8, step: 1, value: 3, unit: " cups" },
    shake: { label: "Shake", min: 1, max: 6, step: 1, value: 3 },
  },
  sample: { cups: 2 },
  states: { "None yet": { cups: 0 }, "Too many": { cups: 5 }, "Way too many": { cups: 12 } },
  living: (data, knobs) => data.cups > knobs.limit,
  render({ data, knobs, w, h, one, cols, rows }) {
    const over = data.cups > knobs.limit, wake = clamp(data.cups / knobs.limit);
    const c = tones(over ? "red" : "orange");
    const side = rows === 1 && !one, small = cols === 2 && rows === 2;
    const d = one ? 58 : side ? 58 : small ? 100 : 128;
    const x = one || small ? w / 2 : side ? w - 40 : w - 82, y = small ? 60 : h / 2;
    const body = over ? "softburst" : data.cups === 0 ? "circle" : lobes(data.cups + 4, 0.04 + 0.08 * wake);
    const eye = d * lerp(0.14, 0.22, wake), open = data.cups === 0 ? d * 0.035 : eye * lerp(0.6, 1.1, wake);
    const jolt = over ? knobs.shake * d / 128 : 0;
    const quake = (at, by) => over ? steps([at - by, at + by, at - by / 2, at + by / 2], 0.4) : at;
    const me = [
      [-1, 1].map(s => shape(body, x + s * d * 0.16, y, d, { id: `echo${s}`, fill: fade(c.strong, over ? 0.42 : 0), rotate: s * 14 })),
      group(x, y, [
        shape(body, 0, 0, d, { id: "body", fill: c.strong }),
        [-1, 1].map(s => [
          shape("circle", s * d * 0.16, -d * 0.04, eye, { id: `eye${s}`, h: open, fill: c.on }),
          over && shape("circle", s * d * 0.16, -d * 0.04, Math.max(3, eye * 0.3), { id: `pupil${s}`, fill: c.strong }),
        ]),
      ], { id: "me", x: quake(x, jolt), rotate: over ? quake(0, 5) : 0 }),
    ];
    if (one) return { plate: c.plate, tap: "cup", nodes: [me] };
    const word = data.cups === 1 ? "cup" : "cups";
    if (small) return { plate: c.plate, tap: "cup", nodes: [me,
      text(`${data.cups} ${word}`, w / 2, h - 14, 26, { id: "value", align: "center", face: "hero", fill: c.ink })] };
    return { plate: c.plate, tap: "cup", nodes: [me,
      title({ x: 16, y: side ? 17 : 44, w: w - d - 46, size: side ? 30 : 56, labelSize: side ? 13 : 15 },
        { label: "Coffee", value: data.cups, note: cols === 4 && word, ink: c.ink })] };
  },
});
