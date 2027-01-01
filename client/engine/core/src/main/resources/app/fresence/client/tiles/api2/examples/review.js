tile({
  api: 2,
  name: "Review queue",
  style: "material@1",
  settings: { many: { type: "number", label: "Pile-up from", min: 2, max: 15, step: 1, value: 6, unit: "PRs" } },
  sample: { queue: { count: 3 } },
  states: { "Empty": { queue: { count: 0 } }, "Pile-up": { queue: { count: 12 } } },
  facts: { count: { type: "number", label: "To review", unit: "PRs", of: "queue", value: t => t.data.queue?.count } },
  render(t) {
    const count = t.data.queue?.count, { stale, failed } = t.inputs.queue, pile = count >= t.settings.many;
    return widget(t, {
      look: count === undefined ? "soft" : "stack",
      color: pile ? "red" : "purple",
      icon: count === 0 ? "celebration" : "code",
      shape: count === 0 ? "clover4" : "ghostish",
      count: count ?? 0,
      label: "To review", value: count ?? "?", unit: count === undefined ? "" : count === 1 ? "PR" : "PRs",
      foot: stale || failed ? "not up to date" : count ? "GitHub" : "all clear",
    });
  },
});
