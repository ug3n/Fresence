const FLIGHT = 1800403200000;

tile({
  name: "Vacation countdown",
  knobs: {
    rays: { label: "Rays", choice: ["Soft", "Regular", "Sharp"], value: "Regular" },
    start: { label: "Count from", min: 14, max: 120, step: 1, value: 60, unit: " d" },
  },
  sample: { where: "Lisbon" },
  states: { "Far off": { days: 47 }, "Tomorrow": { days: 1 } },
  render({ data, knobs, now, w, h, one, cols, rows }) {
    const days = data.days ?? Math.max(0, Math.ceil((FLIGHT - now) / 86400000));
    const near = clamp(1 - days / knobs.start), kind = { Soft: "cookie9", Regular: "sunny", Sharp: "verysunny" }[knobs.rays];
    const c = tones("blue"), sunny = apart("yellow", c.plate, 0.22), side = rows === 1 && !one, wide = cols === 4;
    const big = one ? lerp(50, 62, near) : lerp(0.45, 1, near * near) * (side ? (wide ? 92 : 56) : wide ? 158 : 92);
    const x = one ? w / 2 : w - (side ? 36 : wide ? 60 : 38), y = one || side ? h / 2 : wide ? h * 0.5 : 40;
    const word = days === 1 ? "day" : "days";
    const sun = [
      shape(kind, x, y, big * 1.3, { id: "glow", fill: mix(c.plate, sunny, 0.3), rotate: spin(90, -360) }),
      shape(kind, x, y, big, { id: "sun", fill: sunny, rotate: spin(60) }),
    ];
    if (one) return { plate: c.plate, nodes: [sun, text(days, w / 2, h / 2, 32, { id: "value", align: "center", base: "mid", face: "hero", fill: apart(c.plate, sunny, 0.5) })] };
    if (side) return { plate: c.plate, nodes: [sun, title({ x: 16, y: 16, w: w * 0.62, size: 34 }, { label: data.where, value: days, note: wide && word, ink: c.ink })] };
    const size = wide ? 92 : 64, beside = 14 + measure(days, size, "hero") + 8;
    return { plate: c.plate, nodes: [
      sun,
      text(data.where, 16, wide ? 18 : h - 26 - size * 0.7, 13, { id: "label", base: wide ? "top" : "base", face: "body", fill: fade(c.ink, 0.8), maxW: w * 0.45 }),
      text(days, 14, h - 18, size, { id: "value", face: "hero", fill: c.ink }),
      text(word, beside, h - 18, 15, { id: "word", fill: c.ink, maxW: w - beside - 12 }),
    ] };
  },
});
