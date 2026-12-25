tile({
  name: "Биткоин",
  knobs: {
    fat: { label: "Толщина", min: 6, max: 26, step: 1, value: 18 },
    coin: { label: "Монета", choice: ["cookie9", "sunny", "clover4", "circle"], value: "cookie9" },
    range: { label: "Период", choice: ["День", "Неделя", "Месяц"], value: "День" },
  },
  sample: { price: 69900, change: 4.1, history: [61, 62, 60.5, 63, 62.4, 64.5, 63.8, 63, 65, 66.4, 66, 68.5, 69.9] },
  states: { "Падает": { price: 66100, change: -2.3, history: [69.9, 70.4, 69.6, 69.8, 68.2, 68.9, 67.5, 68, 67.4, 66.2, 66.9, 65.8, 66.1] } },
  render({ data, knobs, w, h, one, cols, rows }) {
    const up = data.change >= 0, value = `$${(data.price / 1000).toFixed(1)}k`, change = `${up ? "+" : "-"}${Math.abs(data.change).toFixed(1)}%`;
    const c = tones(up ? "primary" : "error");
    const coin = (x, y, size) => [
      shape(knobs.coin, x, y, size, { id: "coin", fill: c.strong, rotate: spin(50) }),
      icon("arrow_upward", x, y, size * 0.56, { id: "arrow", align: "center", base: "mid", fill: c.on, rotate: up ? 45 : 135 }),
    ];
    if (one) return { plate: c.plate, nodes: [shape(knobs.coin, w / 2, h / 2, 66, { id: "coin", fill: c.strong }), text(value, w / 2, h / 2, 17, { id: "value", align: "center", base: "mid", face: "hero", fill: c.on, maxW: 54 })] };
    if (rows === 1 && cols === 2) return { plate: c.plate, nodes: [coin(w - 34, h / 2, 46), title({ x: 14, y: 17, w: w - 76, size: 28 }, { label: "Bitcoin", value, ink: c.ink })] };
    const side = rows === 1, head = side ? 40 : 52, fat = side ? knobs.fat * 0.6 : knobs.fat;
    const box = side ? { x: 152, y: 23, w: w - 152 - 36, h: 26 } : { x: -14, y: cols === 2 ? 92 : 86, w: w - 26, h: cols === 2 ? 26 : 34 };
    const points = plot(data.history, box.x, box.y, box.w, box.h), end = points[points.length - 1];
    return { plate: c.plate, nodes: [
      line(points, { id: "ribbon", fill: c.soft, width: fat * 0.45, width2: fat }),
      coin(end[0], end[1], head),
      title({ x: 16, y: side ? 17 : 18, w: side ? 126 : w - 32, size: side ? 32 : cols === 2 ? 36 : 50 }, { label: "Bitcoin", value, note: !side && change, ink: c.ink }),
    ] };
  },
});
