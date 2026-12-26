tile({
  name: "Music",
  living: true,
  render({ data }) {
    const c = tones("purple"), bars = [20, 38, 28, 48, 24, 40, 16], floor = 58;
    const bar = (tall, i) => {
      const mean = tall * 0.65, amp = tall * 0.35, seconds = 0.8 + (i % 3) * 0.25, phase = i / 7;
      const capsule = `round:${(5 / mean).toFixed(3)}:${(2.5 / mean).toFixed(3)}`;
      return shape(capsule, 83 + i * 9, sway(floor - mean / 2, -amp / 2, seconds, phase), [mean, sway(mean, amp, seconds, phase)], { id: "bar" + i, fill: i % 2 ? c.mid : c.strong });
    };
    return { plate: c.plate, nodes: [
      bars.map(bar),
      title({ x: 16, y: 17, w: 54, size: 24 }, { label: data.label, value: "1:24", ink: c.ink }),
    ] };
  },
});
