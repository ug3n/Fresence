// The unit of a tile's budget: a change here changes what every program may cost.
tile({ sample: {}, render: () => {
  const rows = [];
  for (let i = 0; i < 400; i++) rows.push({ id: "r" + i % 7, at: i * 1.5, name: String(i).padStart(4, "0") });
  const by = {};
  for (const row of rows) (by[row.id] ??= []).push(row);
  const told = JSON.parse(JSON.stringify(by));
  Object.keys(told).sort().map(id => told[id].map(row => row.name).join(""));
  return [];
} });
