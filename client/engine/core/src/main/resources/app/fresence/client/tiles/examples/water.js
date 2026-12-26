tile({
  name: "Water",
  state: { glasses: 0 },
  reset: "day",
  on: { glass: { label: "+1 glass", run: state => ({ glasses: state.glasses + 1 }) } },
  knobs: { goal: { label: "Goal", min: 4, max: 12, step: 1, value: 8, unit: " gl" } },
  sample: { glasses: 3 },
  states: { "Dry": { glasses: 0 }, "Goal": { glasses: 8 } },
  render(t) {
    const { data, knobs } = t, share = data.glasses / knobs.goal, done = share >= 1;
    return {
      ...widget(t, {
        look: "fill",
        color: "blue",
        icon: done ? "trophy" : "water_drop",
        shape: done ? "burst" : "cookie9",
        share,
        label: "Water", value: data.glasses, unit: `of ${knobs.goal}`, foot: done ? "done for today" : "glasses today",
      }),
      tap: "glass",
    };
  },
});
