tile({
  name: "Heart",
  render() {
    const c = tones("primary");
    return { plate: c.plate, nodes: [
      shape("sunny", 36, 36, 62, { id: "glow", fill: c.soft }),
      shape("heart", 36, 37, 36, { id: "heart", fill: c.strong }),
    ] };
  },
});
