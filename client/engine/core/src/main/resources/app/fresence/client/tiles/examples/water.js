tile({
  name: "Water",
  state: { litres: 0 },
  reset: "day",
  on: { glass: { label: "+1 glass", run: state => ({ litres: Math.round(state.litres * 10 + 2) / 10 }) } },
  knobs: {
    goal: { label: "Goal", min: 1, max: 4, step: 0.5, value: 2, unit: " L" },
    waves: { label: "Waves", min: 0, max: 5, step: 0.5, value: 2 },
  },
  sample: { litres: 0.8 },
  states: { "One more glass": { litres: 1.4 }, "Goal": { litres: 2 } },
  render({ data, knobs, w, h, one, rows, cols }) {
    const share = clamp(data.litres / knobs.goal), done = share >= 1, c = tones("blue"), ink = c.ink;
    const value = data.litres.toFixed(1);
    const side = rows === 1, size = one ? 30 : side ? 38 : cols === 2 ? 56 : 76, x = one ? w / 2 : 16, markY = side ? h / 2 : 38;
    return { plate: c.plate, tap: "glass", nodes: [
      liquid(done ? -12 : lerp(h - 4, 10, share), {
        id: "water", amp: knobs.waves, length: Math.max(90, w / 2.2),
        fill: c.soft, fill2: mix(c.plate, c.strong, 0.17),
      }),
      text(value, x, side ? h / 2 : h - 20, size, { id: "value", align: one ? "center" : "start", base: side ? "mid" : "base", face: "hero", fill: ink }),
      !one && text(cols === 2 ? "L" : `of ${knobs.goal} L`, x + measure(value, size, "hero") + 8, side ? h / 2 + size * 0.35 : h - 20, 15, { id: "goal", fill: ink }),
      w > 200 && shape(done ? "sunny" : "circle", w - 40, markY, done ? 44 : 10, { id: "done", fill: done ? c.strong : fade(c.strong, 0) }),
      w > 200 && icon("check", w - 40, markY, 24, { id: "check", align: "center", base: "mid", fill: c.on, alpha: done ? 1 : 0 }),
    ] };
  },
});
