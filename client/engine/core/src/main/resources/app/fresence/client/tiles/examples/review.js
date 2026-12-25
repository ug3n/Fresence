tile({
  name: "Review queue",
  knobs: {
    many: { label: "Pile-up from", min: 2, max: 15, step: 1, value: 6, unit: " PR" },
    crowd: { label: "Crowding", min: 0.22, max: 0.4, step: 0.02, value: 0.28 },
  },
  sample: { count: 3 },
  states: { "Empty": { count: 0 }, "Pile-up": { count: 12 } },
  render({ data, knobs, w, h, one, cols, rows }) {
    const c = tones(data.count >= knobs.many ? "error" : "primary");
    const side = rows === 1 && !one, small = cols === 2 && rows === 2;
    const size = one ? 60 : side ? 58 : small ? 106 : 118;
    const left = one ? 6 : side ? (cols === 4 ? 150 : 82) : small ? 8 : 140;
    const y = small ? 60 : h / 2 + (one ? 0 : 3);
    const shown = Math.min(data.count, one ? 1 : 8), step = size * (data.count >= knobs.many ? knobs.crowd / 2 : knobs.crowd);
    const right = w - 10 - size / 2;
    const front = one ? w / 2 : small ? Math.max(left + size / 2, w / 2 - (shown - 1) * step / 2)
      : Math.max(left + size / 2, right - (shown - 1) * step);
    const queue = range(shown, i => shown - 1 - i).map(i => [
      shape("ghostish", front + i * step, y, size + 8, { id: `gap${i}`, fill: c.plate }),
      shape("ghostish", front + i * step, y, size, { id: `pr${i}`, fill: i % 2 ? c.mid : c.strong }),
    ]);
    const eyes = shown > 0 && !one && [-1, 1].map(s =>
      shape("circle", front + s * size * 0.14, y - size * 0.08, size * 0.11, { id: `eye${s}`, fill: c.on }));
    const centre = one ? w / 2 : small ? w / 2 : side ? w - 40 : w - 82;
    const clear = data.count === 0 && [
      shape("clover4", centre, y, size * 0.94, { id: "clear", fill: c.soft }),
      icon("check", centre, y, size * 0.4, { id: "check", align: "center", base: "mid", fill: c.ink }),
    ];
    const nodes = [clear, queue, eyes];
    if (one) return { plate: c.plate, nodes: [nodes,
      data.count > 0 && text(data.count, w / 2, h / 2 + 6, 26, { id: "value", align: "center", base: "mid", face: "hero", fill: c.on })] };
    if (small) return { plate: c.plate, nodes: [nodes,
      text(`${data.count} ${data.count === 1 ? "PR" : "PRs"}`, w / 2, h - 14, 26, { id: "value", align: "center", face: "hero", fill: c.ink })] };
    return { plate: c.plate, nodes: [nodes,
      title({ x: 16, y: side ? 17 : 40, w: side ? left - 22 : left - 26, size: side ? 30 : 68, labelSize: side ? (cols === 2 ? 11 : 13) : 15 },
        { label: cols === 2 ? "Review" : "To review", value: data.count, note: cols === 4 && (data.count === 1 ? "PR" : "PRs"), ink: c.ink })] };
  },
});
