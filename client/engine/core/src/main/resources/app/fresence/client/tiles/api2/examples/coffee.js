tile({
  api: 2,
  name: "Coffee",
  style: "material@1",
  record: { cups: { type: "number", label: "Cups", min: 1, max: 4, step: 1, value: 1 } },
  settings: { limit: { type: "number", label: "Too many after", min: 1, max: 8, step: 1, value: 3, unit: "cups" } },
  on: { cup: { label: "+1 cup", add: () => ({}) } },
  sample: { records: [{ cups: 1 }, { cups: 1 }] },
  states: { "None yet": { records: [] }, "Too many": { records: [{ cups: 2 }, { cups: 4 }] } },
  facts: { cups: { type: "number", label: "Coffee today", value: t => sum(t.today, "cups") } },
  render(t) {
    const cups = sum(t.today, "cups"), over = cups > t.settings.limit;
    return {
      ...widget(t, {
        layout: "split",
        look: cups ? "bold" : "soft",
        color: over ? "red" : "orange",
        icon: cups ? "local_cafe" : "bedtime",
        shape: over ? "burst" : cups ? "sunny" : "cookie12",
        label: "Coffee", value: cups, unit: cups === 1 ? "cup" : "cups", foot: over ? "that is enough" : cups ? "awake" : "still asleep",
      }),
      tap: "cup",
    };
  },
});
