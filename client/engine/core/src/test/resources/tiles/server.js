tile({
  name: "Домашний сервер",
  knobs: {
    body: { label: "Тело", choice: ["cookie9", "bun", "puffy", "ghostish"], value: "cookie9" },
    slow: { label: "Медленно от", min: 50, max: 500, step: 50, value: 200, unit: " мс" },
  },
  sample: { up: true, ping: 24, days: 41 },
  states: { "Тормозит": { up: true, ping: 310 }, "Упал": { up: false, ping: 0 } },
  render({ data, knobs, w, h, one, rows, cols }) {
    const mood = !data.up ? "down" : data.ping >= knobs.slow ? "slow" : "well";
    const c = tones({ down: "error", slow: "secondary", well: "primary" }[mood]), tone = c.strong, back = c.plate, ink = c.ink, face = c.on;
    const side = rows === 1 && !one, small = cols === 2 && rows === 2;
    const d = one || side ? 58 : small ? 104 : 124, x = one || small ? w / 2 : side ? w - 42 : w - 80, y = small ? 60 : h / 2;
    const eye = d * 0.115, open = eye * { down: 0.22, slow: 0.42, well: 1.5 }[mood];
    const blink = mood === "well" ? steps([...range(23, () => open), eye * 0.2], 4.6) : open;
    const pet = group(x, y, [
      shape({ down: "boom", slow: "puffy", well: knobs.body }[mood], 0, 0, d, { id: "body", fill: tone, rotate: data.up ? spin(mood === "slow" ? 60 : 30) : 12 }),
      [-1, 1].map(s => shape("circle", s * d * 0.14, -d * 0.03, eye, { id: `eye${s}`, h: blink, fill: face, rotate: data.up ? 0 : s * 24 })),
      shape("semicircle", 0, d * 0.14, d * 0.2, { id: "mouth", h: d * (mood === "well" ? 0.1 : 0.03), rotate: data.up ? 180 : 0, fill: face }),
    ], { id: "pet", y: data.up ? sway(y, mood === "slow" ? 0.8 : 2, mood === "slow" ? 6 : 3.2) : y + 3 });
    if (one) return { plate: back, nodes: [pet] };
    const value = data.up ? `${data.ping} мс` : "Упал";
    return { plate: back, nodes: [pet, small
      ? text(value, w / 2, h - 16, 24, { id: "value", align: "center", face: "hero", fill: ink })
      : title({ x: 16, y: side ? 17 : 44, w: w - d - 40, size: side ? 30 : 48, labelSize: side ? 13 : 15 }, { label: "Сервер", value, ink })] };
  },
});
