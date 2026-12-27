tile({
  name: "Coffee",
  state: { cups: 0 },
  reset: "day",
  on: { cup: { label: "+1 cup", run: state => ({ cups: state.cups + 1 }) } },
  knobs: { limit: { label: "Too many after", min: 1, max: 8, step: 1, value: 3, unit: " cups" } },
  sample: { cups: 2 },
  states: { "None yet": { cups: 0 }, "Too many": { cups: 6 } },
  render(t) {
    const { data, knobs } = t, over = data.cups > knobs.limit;
    return {
      ...widget(t, {
        layout: "split",
        look: data.cups ? "bold" : "soft",
        color: over ? "red" : "orange",
        icon: data.cups ? "local_cafe" : "bedtime",
        shape: over ? "burst" : data.cups ? "sunny" : "cookie12",
        label: "Coffee", value: data.cups, unit: data.cups === 1 ? "cup" : "cups", foot: over ? "that is enough" : data.cups ? "awake" : "still asleep",
      }),
      tap: "cup",
    };
  },
});
