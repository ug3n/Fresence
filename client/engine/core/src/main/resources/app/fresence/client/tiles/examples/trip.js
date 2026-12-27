const FLIGHT = 1800403200000;

tile({
  name: "Vacation countdown",
  knobs: {
    rays: { label: "Rays", choice: ["Soft", "Regular", "Sharp"], value: "Regular" },
    start: { label: "Count from", min: 14, max: 120, step: 1, value: 60, unit: " d" },
  },
  sample: { where: "Lisbon" },
  states: { "Far off": { days: 47 }, "Tomorrow": { days: 1 } },
  render(t) {
    const { data, knobs, now } = t, days = data.days ?? Math.max(0, Math.ceil((FLIGHT - now) / 86400000));
    return widget(t, {
      layout: "cut",
      look: "grow",
      color: "orange",
      icon: days > 1 ? "beach_access" : "flight",
      shape: { Soft: "cookie9", Regular: "sunny", Sharp: "verysunny" }[knobs.rays],
      share: 1 - days / knobs.start,
      label: data.where, value: days, unit: days === 1 ? "day" : "days", foot: days > 1 ? "to the sea" : "time to pack",
    });
  },
});
