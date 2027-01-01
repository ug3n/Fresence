tile({
  api: 2,
  name: "GPU lava lamp",
  style: "material@1",
  settings: { hot: { type: "number", label: "Hot from", min: 60, max: 95, step: 5, value: 80, unit: "°" } },
  knobs: {
    blobs: { label: "Drops", min: 3, max: 10, step: 1, value: 7 },
    pace: { label: "Pace", choice: ["Lazy", "Normal", "Lively"], value: "Normal" },
  },
  living: true,
  sample: { gpu: { load: 34, temp: 48 } },
  states: { "Hot": { gpu: { load: 96, temp: 88 } } },
  facts: { load: { type: "number", label: "GPU load", unit: "%", min: 0, max: 100, of: "gpu", value: t => t.data.gpu?.load } },
  render({ data, inputs, settings, knobs, w, h, one, cols, rows }) {
    const known = data.gpu, old = inputs.gpu.stale || !!inputs.gpu.failed;
    const load = (known?.load ?? 0) / 100, heat = remap(known?.temp ?? 0, settings.hot - 15, settings.hot + 3, 0, 1);
    const c = blend(tones("primary"), tones("error"), heat), said = known ? `${known.load}%` : "?";
    const pace = { Lazy: 1.7, Normal: 1, Lively: 0.6 }[knobs.pace] * lerp(1.2, 0.7, load);
    const side = rows === 1 && !one, left = side ? w * (cols === 2 ? 0.66 : 0.5) : w * 0.1, right = w - (one ? 8 : 16);
    const clear = x => one ? h * 0.52 : side ? 10 : cols === 4 && x > w * 0.58 ? 14 : h * 0.55;
    const floor = h - (rows === 2 ? lerp(12, 30, load) : lerp(6, 13, load));
    const awake = knobs.blobs * lerp(0.4, 1, load), unit = Math.min(w, h * 1.5) * lerp(0.85, 1.1, load);
    const blobs = range(knobs.blobs, i => {
      const a = (i * 0.618 + 0.72) % 1, r = lerp(0.075, 0.135, (i * 0.414) % 1) * unit * clamp(awake - i);
      const x = lerp(left + r, right - r, a), top = clear(x) + r, high = lerp(top, floor - r, 0.45 * ((i * 0.77) % 1));
      const s = (10 + 6 * ((i * 0.37) % 1)) * pace;
      return [sway(x, 5, s * 1.7, a), { loop: [h + r * 0.4, lerp(high, h, 0.35), high, high + 3, lerp(high, h, 0.5)], s, phase: a }, r];
    });
    return {
      plate: c.plate,
      nodes: [
        goo(blobs, { id: "lava", floor, wave: 1.8, speed: 1.1, blend: 15, inset: one || side ? 4.5 : 7, fill: c.soft, fill2: c.strong, alpha: old ? 0.5 : 1 }),
        one
          ? text(said, w / 2, 13, 24, { id: "value", base: "top", align: "center", face: "hero", fill: c.ink })
          : title({ x: 16, y: side ? 16 : 18, w: side ? w * 0.5 : cols === 4 ? w * 0.6 : w - 32, size: side ? 34 : 54 },
              { label: old ? "GPU, earlier" : "GPU", value: said, note: w > 200 && known && `${known.temp}°`, ink: c.ink }),
      ],
    };
  },
});
