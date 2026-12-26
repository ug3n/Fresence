tile({
  name: "Review",
  render({ data, w, h }) {
    const c = tones("primary"), count = 3, size = 52, y = h / 2, step = size * 0.28;
    const front = w - 10 - size / 2 - (count - 1) * step;
    const queue = range(count, i => count - 1 - i).map(i => [
      shape("ghostish", front + i * step, y, size + 8, { id: `gap${i}`, fill: c.plate }),
      shape("ghostish", front + i * step, y, size, { id: `pr${i}`, fill: i % 2 ? c.mid : c.strong }),
    ]);
    const eyes = [-1, 1].map(s => shape("circle", front + s * size * 0.14, y - size * 0.08, size * 0.11, { id: `eye${s}`, fill: c.on }));
    return { plate: c.plate, nodes: [queue, eyes,
      title({ x: 16, y: 17, w: 66, size: 30, labelSize: 13 }, { label: data.label, value: count, ink: c.ink })] };
  },
});
