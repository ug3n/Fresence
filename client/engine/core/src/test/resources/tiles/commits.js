tile({
  name: "Серия коммитов",
  knobs: {
    depth: { label: "Лепестки", min: 0.08, max: 0.3, step: 0.02, value: 0.18 },
    spin: { label: "Сегодня крутится", value: true },
  },
  sample: { streak: 23, days: [0, 0, 2, 5, 3, 1, 0, 3, 6, 2, 4, 3, 1, 1, 5, 7, 3, 2, 4, 1, 2, 6, 3, 2, 9, 1, 3, 4, 2, 1, 3, 2, 5, 3, 1] },
  states: { "Запушил": { streak: 23, days: [0, 0, 2, 5, 3, 1, 0, 3, 6, 2, 4, 3, 1, 1, 5, 7, 3, 2, 4, 1, 2, 6, 3, 2, 9, 1, 3, 4, 2, 1, 3, 2, 5, 3, 8] } },
  render({ data, knobs, w, h, cols, rows, one }) {
    const today = data.days.length - 1, turn = knobs.spin ? spin(24) : 0;
    const word = `${plural(data.streak, "день", "дня", "дней")} подряд`, quiet = fade("onSurface", 0.78);
    if (one) return { plate: "surfaceContainerHighest", nodes: [
      shape(lobes(data.days[today] + 2, 0.14), w / 2, h / 2, 60, { id: `day${today}`, fill: "tertiary", rotate: turn }),
      text(data.streak, w / 2, h / 2, 26, { id: "value", align: "center", base: "mid", face: "hero", fill: "onTertiary" }),
    ] };
    const small = cols === 2 && rows === 2, side = rows === 1;
    const box = side ? { x: cols === 2 ? 92 : 128, y: 0, cols: cols === 2 ? 1 : 5, rows: 1 }
      : small ? { x: 10, y: 52, cols: 7, rows: 4 } : { x: 128, y: 10, cols: 7, rows: 5 };
    const cw = (w - box.x - (side ? 14 : 10)) / box.cols, ch = (h - box.y - (side ? 0 : 10)) / box.rows;
    const size = Math.min(cw, ch, 46) * 0.94, seen = box.cols * box.rows;
    const day = i => {
      const k = i - data.days.length + seen, n = data.days[i], now = i === today;
      return shape(n === 0 ? "circle" : lobes(n + 2, knobs.depth),
        box.x + cw * (k % box.cols + 0.5), box.y + ch * (Math.floor(k / box.cols) + 0.5),
        size * (n === 0 ? 0.26 : remap(n, 1, 7, 0.62, 1)), {
          id: `day${i}`, rotate: now ? turn : 0,
          fill: n === 0 ? fade("onSurface", 0.22) : now ? "tertiary" : mix(tones("primary").plate, tones("primary").strong, remap(n, 1, 6, 0.4, 1)),
        });
    };
    const head = small
      ? [text(data.streak, 16, 16, 32, { id: "value", base: "top", face: "hero" }),
         text(word, 16 + measure(data.streak, 32, "hero") + 7, 16 + 22.4, 13, { id: "label", face: "body", fill: quiet })]
      : [text(data.streak, 16, side ? 15 : 38, side ? 36 : 68, { id: "value", base: "top", face: "hero", maxW: box.x - 26 }),
         text(word, 17, h - (side ? 16 : 40), side ? 12 : 13, { id: "label", face: "body", fill: quiet, maxW: box.x - 24 })];
    return { plate: "surfaceContainerHighest", nodes: [head, range(seen, k => data.days.length - seen + k).filter(i => i >= 0).map(day)] };
  },
});
