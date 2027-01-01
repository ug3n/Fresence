tile({
  api: 2,
  name: "Water",
  style: "material@1",
  record: { ml: { type: "number", label: "Volume", unit: "ml", min: 50, max: 1000, step: 50, value: 250 } },
  settings: { goal: { type: "number", label: "Goal", min: 500, max: 5000, step: 250, value: 2000, unit: "ml" } },
  on: { drink: { label: "+1 glass", add: () => ({}) } },
  sample: { records: [{ ml: 250 }, { ml: 500 }] },
  states: { "Dry": { records: [] }, "Goal": { records: [{ ml: 2000 }] } },
  facts: { drunk: { type: "number", label: "Water today", unit: "ml", value: t => sum(t.today, "ml") } },
  render(t) {
    const ml = sum(t.today, "ml"), share = ml / t.settings.goal, done = share >= 1;
    return {
      ...widget(t, {
        look: "fill",
        color: "blue",
        icon: done ? "trophy" : "water_drop",
        shape: done ? "burst" : "cookie9",
        share,
        label: "Water", value: ml, unit: "ml", foot: done ? "done for today" : `of ${t.settings.goal}`,
      }),
      tap: "drink",
    };
  },
});
