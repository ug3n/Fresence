tile({
  name: "Review queue",
  knobs: { many: { label: "Pile-up from", min: 2, max: 15, step: 1, value: 6, unit: " PR" } },
  sample: { count: 3 },
  states: { "Empty": { count: 0 }, "Pile-up": { count: 12 } },
  render(t) {
    const { data, knobs } = t, pile = data.count >= knobs.many;
    return widget(t, {
      look: "stack",
      color: pile ? "red" : "purple",
      icon: data.count ? "code" : "celebration",
      shape: data.count ? "ghostish" : "clover4",
      count: data.count,
      label: "To review", value: data.count, unit: data.count === 1 ? "PR" : "PRs", foot: data.count ? "GitHub" : "all clear",
    });
  },
});
