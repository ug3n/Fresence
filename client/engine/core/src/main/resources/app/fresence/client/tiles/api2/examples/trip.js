tile({
  api: 2,
  name: "Vacation countdown",
  style: "material@1",
  settings: {
    flight: { type: "date", label: "Flight", hint: "the day you leave" },
    start: { type: "number", label: "Count from", min: 14, max: 120, step: 1, value: 60, unit: "days" },
  },
  knobs: { rays: { label: "Rays", choice: ["Soft", "Regular", "Sharp"], value: "Regular" } },
  sample: {},
  facts: {},
  render(t) {
    const { flight, start } = t.settings;
    const days = flight && Math.max(0, daysTo(flight.day, flight.month, flight.year)), near = flight && days <= 1;
    return widget(t, {
      layout: "cut",
      look: "grow",
      color: "orange",
      icon: near ? "flight" : "beach_access",
      shape: { Soft: "cookie9", Regular: "sunny", Sharp: "verysunny" }[t.knobs.rays],
      share: flight ? clamp(1 - days / start) : 0.5,
      label: "Vacation", value: flight ? days : "?", unit: flight && (days === 1 ? "day" : "days"), foot: !flight ? "pick the day" : near ? "time to pack" : "to the sea",
    });
  },
});
