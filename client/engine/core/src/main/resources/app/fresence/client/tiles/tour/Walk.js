tile({
  name: "Walk",
  render({ data, cols, rows }) {
    return widget({ cols, rows }, { color: "teal", icon: "dog", label: data.label, value: "3", unit: data.unit, foot: data.foot });
  },
});
