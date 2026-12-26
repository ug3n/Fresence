tile({
  name: "Coffee",
  state: { cups: 2 },
  on: { cup: { label: "+1", run: state => ({ cups: (state.cups + 1) % 9 }) } },
  render({ data, w, h }) {
    const wake = clamp(data.cups / 3), c = tones("orange"), d = 58, x = w - 40, y = h / 2;
    const eye = d * lerp(0.14, 0.22, wake), open = data.cups === 0 ? d * 0.035 : eye * lerp(0.6, 1.1, wake);
    const body = data.cups === 0 ? "circle" : lobes(data.cups + 4, 0.04 + 0.08 * wake);
    return { plate: c.plate, tap: "cup", nodes: [
      shape(body, x, y, d, { id: "body", fill: c.strong }),
      [-1, 1].map(s => shape("circle", x + s * d * 0.16, y - d * 0.04, eye, { id: `eye${s}`, h: open, fill: c.on })),
      title({ x: 16, y: 17, w: 64, size: 30 }, { label: data.label, value: data.cups, ink: c.ink }),
    ] };
  },
});
