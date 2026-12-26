tile({
  name: "Lunch",
  state: { pick: 1 },
  on: { pick: { label: "Pick", run: (state, event) => ({ pick: event.value }) } },
  render({ data, w, h }) {
    const c = tones("secondary"), marks = ["local_pizza", "ramen_dining", "lunch_dining"];
    return { plate: c.plate, nodes: marks.map((mark, i) => {
      const on = i === data.pick;
      return group(28 + i * 48, h / 2, [
        shape(on ? "cookie9" : "circle", 0, 0, on ? 50 : 40, { id: "back" + i, fill: on ? c.strong : c.soft }),
        icon(mark, 0, 0, on ? 28 : 22, { id: "mark" + i, align: "center", base: "mid", fill: on ? c.on : c.ink }),
      ], { id: "choice" + i, tap: ["pick", i] });
    }) };
  },
});
