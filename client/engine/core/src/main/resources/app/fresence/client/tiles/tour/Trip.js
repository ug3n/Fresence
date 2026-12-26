tile({
  name: "Trip",
  render({ data, w, h }) {
    const c = tones("blue"), sun = "#EFA41B", x = w - 36, y = h / 2;
    return { plate: c.plate, nodes: [
      shape("sunny", x, y, 78, { id: "glow", fill: mix(c.plate, sun, 0.3) }),
      shape("sunny", x, y, 60, { id: "sun", fill: sun }),
      title({ x: 16, y: 16, w: w * 0.55, size: 32 }, { label: data.label, value: 12, ink: c.ink }),
    ] };
  },
});
