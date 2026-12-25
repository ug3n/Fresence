const TRUNK = ["....XXXX", "....X.XX", "....XXXX", "X...XX..", "XX.XXXX.", "XXXXXX.X", ".XXXXX..", "..XXX..."];
const LEGS = [["..X.X..."], ["..XX...."]];
const CACTUS = ["..X..", "X.X..", "X.X.X", "XXX.X", "..XXX", "..X.."];
const pixels = (rows, s, dy = 0) => rows.flatMap((row, j) => [...row].map((c, i) =>
  c === "X" ? `M${(i * s).toFixed(2)} ${((j + dy) * s).toFixed(2)}h${s + 0.15}v${s + 0.15}h-${s + 0.15}z` : "")).join("");

tile({
  name: "Сборка",
  knobs: {
    phosphor: { label: "Люминофор", choice: ["Зеленый", "Янтарь", "Голубой"], value: "Зеленый" },
    speed: { label: "Скорость", min: 0.5, max: 2, step: 0.25, value: 1 },
  },
  living: true,
  sample: { state: "run", job: "android", share: 0.62 },
  states: { "Упала": { state: "red", job: "lint", share: 0.7 } },
  render({ data, knobs, w, h, one, rows, cols }) {
    const glow = { "Зеленый": "#7CFFB2", "Янтарь": "#FFC457", "Голубой": "#7FE3FF" }[knobs.phosphor];
    const runs = data.state === "run", tone = runs ? glow : "#FF7A6B", dim = fade(tone, 0.5);
    const side = rows === 1 && !one, s = one ? 4 : side ? 4 : cols === 2 ? 5.5 : 7, ground = h - (one ? 13 : 16);
    const x = one ? (w - 8 * s) / 2 : side ? w * (cols === 4 ? 0.4 : 0.52) : 18, top = ground - 9 * s;
    const lap = (w + 80) / 72 / knobs.speed, beat = 0.42 / knobs.speed, tall = CACTUS.length * s * 0.8;
    const meets = (w + 20 - x - 3 * s) / (w + 80), span = (8 * s + 26) / (w + 80) / 1.1;
    const leap = range(60, k => { const t = (k / 60 - meets) / span; return top - (Math.abs(t) < 1 ? (1 - t * t) * (tall + 5) : 0); });
    const crash = x + 8 * s - 4;
    return { plate: "#0C1512", nodes: [
      !one && path(pixels(CACTUS, s * 0.8), 0, ground - tall, { id: "cactus", fill: dim, x: runs ? { loop: [w + 20, -60], s: lap, ease: "linear" } : crash }),
      group(x, top, [
        path(pixels(TRUNK, s), 0, 0, { id: "trunk", fill: tone }),
        LEGS.map((legs, i) => path(pixels(legs, s, 8), 0, 0, { id: `leg${i}`, fill: tone, alpha: runs ? steps([1, 0], beat, i / 2) : i ? 0 : 1 })),
      ], { id: "dino", y: runs && !one ? { loop: leap, s: lap, ease: "linear" } : top }),
      rect(0, ground, w, 2, 0, { id: "ground", fill: fade(tone, 0.3) }),
      rect(0, ground, Math.max(2, w * data.share), 2, 0, { id: "done", fill: tone }),
      side && text(runs ? `${Math.round(data.share * 100)}%` : "FAIL", 16, h / 2 - 4, 24, { id: "value", base: "mid", face: "mono", fill: tone }),
      rows === 2 && [
        text(`ci/${data.job}`, 16, 18, 13, { id: "label", base: "top", face: "mono", fill: fade(tone, 0.7) }),
        text(runs ? `${Math.round(data.share * 100)}%` : "FAIL", cols === 4 ? w - 16 : 16, cols === 4 ? 18 : 36, cols === 4 ? 34 : 26, { id: "value", base: "top", face: "mono", align: cols === 4 ? "end" : "start", fill: tone }),
      ],
    ] };
  },
});
