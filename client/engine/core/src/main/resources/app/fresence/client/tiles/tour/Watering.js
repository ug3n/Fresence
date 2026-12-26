tile({
  name: "Watering",
  knobs: { petals: { label: "Petals", min: 3, max: 13, step: 1, value: 5 } },
  render({ data, knobs }) {
    const c = tones("pink");
    return { plate: c.plate, nodes: [
      title({ x: 16, y: 18, w: 70, size: 22 }, { label: data.label, value: data.value, ink: c.ink }),
      shape(lobes(knobs.petals, 0.2), 116, 36, 58, { id: "flower", fill: c.strong }),
      shape("circle", 116, 36, 18, { id: "heart", fill: c.on }),
    ] };
  },
});
