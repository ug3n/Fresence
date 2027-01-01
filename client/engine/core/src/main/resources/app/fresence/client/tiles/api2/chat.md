# Make a Fresence tile

You write a small JavaScript program for a tile, a widget on a card that friends look at. `widget` draws it in the Material 3 Expressive style, in all five sizes, light and dark. You choose what it is about and give it the words, the colour and the sign. You place nothing yourself.

Every program has `api: 2`, `style: "material@1"`, `sample` and `facts`. Without `api: 2` the app refuses it.

## 1. Choose

1. The one number the tile is about, and what it counts.
2. The sign: the thing itself. A stranger who sees only the sign should guess the subject.
3. The look:
   - `"bold"`: the whole tile in one strong colour, the sign in a white shape. For something to be proud of, or to notice.
   - `"band"`: a pale tile with a strong stripe below. For a date or an event: the stripe says which one.
   - `"soft"`: a pale tile, the sign in a strong shape. For a pet, a home matter, something quiet.

## 2. Call `widget`

`return widget(t, { ... })`, where `t` is the argument of `render`:

- `look`: `"bold"`, `"band"` or `"soft"`.
- `color`: `"red" "orange" "green" "teal" "blue" "indigo" "purple" "pink"`. The one that fits the mood of the subject.
- `icon`: the sign, only from the list below. Or `picture`, see part 3.
- `shape`: what the sign stands on. `"cookie9"` and `"cookie12"` are calm, `"sunny"`, `"softburst"` and `"burst"` are loud, `"clover4"` and `"flower"` are kind; also `"heart"`, `"gem"`, `"cookie6"`.
- `label`: what the number is, at most 11 characters: `"Не курю"`, `"Осталось"`.
- `value`: the number, at most 5 characters. Never a word with it.
- `unit`: its word: `plural(n, "день", "дня", "дней")`. Left out for a clock.
- `foot`: one more fact, at most 14 characters: `"рекорд 41"`, `"до Нового года"`. Not the same as the label. With `"band"` it is required. Only what the data or the clock knows, never an invented fact.

`label`, `value`, `unit` and `foot` read as one phrase from top to bottom. Words that are too long are replaced with shorter ones, never cut.

Icons: `cat dog celebration cake redeem favorite smoke_free no_drinks fitness_center directions_run directions_walk directions_bike hiking pool sports_soccer sports_esports skateboarding chess self_improvement menu_book school work code bug_report rocket_launch local_cafe local_pizza lunch_dining icecream restaurant kitchen water_drop potted_plant local_florist park forest eco sunny bedtime rainy ac_unit thunderstorm cloud beach_access flight train directions_car luggage home key music_note headphones movie photo_camera brush palette savings payments shopping_cart trending_up bolt battery_full computer memory timer alarm calendar_month mood medication bed shower cleaning_services local_laundry_service child_care stroller cruelty_free owl raven group call mail star trophy diamond local_fire_department ecg_heart language`

## 3. Your own picture

Only when no icon fits. `picture: c => [ ... ]` is a silhouette in the box from -46 to 46 both ways, centre `0, 0`, x right, y down. Fill the box. Two to five forms:

- `shape("circle", x, y, size, { id, fill })`: the centre and the diameter; `[w, h]` as the size gives an oval.
- `rect(x, y, w, h, r, { id, fill })`: the top left corner, the size and the corner radius.
- `path("M... Z", 0, 0, { id, fill })`: a filled SVG path.

Only two colours: `c.on` for the silhouette and `c.accent` for what is cut out of it, such as eyes. A creature has a head, ears and two oval eyes, and nothing else. No thin lines, no small details, no text. A ghost:

`picture: c => [path("M-36 42 L-36 -8 Q-36 -44 0 -44 Q36 -44 36 -8 L36 42 L18 30 L0 42 L-18 30 Z", 0, 0, { id: "body", fill: c.on }), shape("circle", -13, -8, [11, 16], { id: "eye1", fill: c.accent }), shape("circle", 13, -8, [11, 16], { id: "eye2", fill: c.accent })]`

## 4. The data

- `t.now` is the time in ms, `t.time` is `{ hour, minute, weekday, day, month, year }`, Monday is 0. No `Date`, no network in `render`.
- `daysTo(day, month)` counts the days to a date, `daysTo(day, month, year)` to that very date, below zero when it has passed. `plural(n, "день", "дня", "дней")` picks the Russian word.
- What the user does again and again is a `record` with fields, added by an act of `on` and a `tap`, as in the second and the third tile. `t.today` are the records of the day, `t.records` all of them, each with its time `at`. `sum(t.today, "times")` adds a field up. An amount the user can change is the `value` of its field.
- What the user may want to change, such as a goal, is in `settings`: `goal: { type: "number", label: "Цель", min: 1, max: 20, step: 1, value: 5 }`, and `render` reads `t.settings.goal`.
- `sample` is an example for the preview: `{ records: [...] }`, and an object under the name of each input. `states` are two or three more examples, among them nothing at all and the largest numbers. A tile that needs only the clock has `sample: {}`.
- `facts` are the numbers the tile shows, in words for a friend's screen: `{ type: "number", label: "...", value: t => ... }`. Never more than the tile shows.
- `moments: t => [...]` are the later times in ms at which the picture changes by itself, as in the second tile. Midnight needs none.
- A running time: `until(ms)` or `since(ms)` as the `value` gives a text such as 14:05 that runs by itself.
- Data from outside goes into a second call after the tile: `source({ needs: { price: { url: "https://...", every: "10m", read: answer => ({ now: answer.price }) } } })`, and `render` reads `t.data.price?.now`. It is `undefined` until the first answer: show `"?"` then. In place of `url` and `read` an input may be `app: "steps"`, which gives `{ steps, goal }`, `app: "sleep"` `{ minutes }`, `app: "battery"` `{ level, charging }`, `app: "weather"` `{ temp, feels, condition, rain, wind }`, `app: "uptime"` `{ since }`, or `shell: "..."` for a command on the user's computer. No source for what the clock or taps know.
- Friends can read the tile, so no address, key or private word outside `source`.
- The words are in the language of the task.

## Three finished tiles

A date, only the clock:

```js
tile({
  api: 2,
  name: "Новый год",
  style: "material@1",
  sample: {},
  facts: { left: { type: "number", label: "Дней до Нового года", value: () => daysTo(1, 1) } },
  render(t) {
    const left = daysTo(1, 1);
    return widget(t, { look: "band", color: "purple", icon: "celebration", shape: "sunny", label: "Осталось", value: left, unit: plural(left, "день", "дня", "дней"), foot: "до Нового года" });
  },
});
```

The time since something the user taps. Each tap is a record with its time, and before the first one there is no number yet:

```js
const fedAt = t => Math.max(...t.records.map(one => one.at));
const hours = t => Math.floor((t.now - fedAt(t)) / 3600000);

tile({
  api: 2,
  name: "Кот",
  style: "material@1",
  record: { grams: { type: "number", label: "Порция", unit: "г", value: 50 } },
  on: { fed: { label: "Кот поел", add: () => ({}) } },
  sample: now => ({ records: [{ at: now - 2 * 3600000, grams: 50 }] }),
  states: now => ({ "Еще не кормили": { records: [] }, "Давно": { records: [{ at: now - 14 * 3600000, grams: 50 }] } }),
  facts: { fed: { type: "number", label: "Часов без еды", value: t => t.records.length ? hours(t) : undefined } },
  moments: t => t.records.length ? range(24, i => fedAt(t) + (hours(t) + 1 + i) * 3600000) : [],
  render(t) {
    const never = !t.records.length, h = never ? 0 : hours(t);
    return { ...widget(t, { look: "soft", color: "indigo", icon: "cat", shape: "cookie9", label: "Кот не ел", value: never ? "?" : h, unit: never ? "" : plural(h, "час", "часа", "часов"), foot: never ? "жми, как поел" : h < 8 ? "сыт" : "пора кормить" }), tap: "fed" };
  },
});
```

A counter, one tap is one more:

```js
tile({
  api: 2,
  name: "Отжимания",
  style: "material@1",
  record: { times: { type: "number", label: "Раз в подходе", value: 20 } },
  on: { add: { label: "+1 подход", add: () => ({}) } },
  sample: { records: [{ times: 20 }, { times: 20 }, { times: 15 }] },
  states: { "Ноль": { records: [] }, "Много": { records: [{ times: 200 }, { times: 150 }] } },
  facts: { times: { type: "number", label: "Отжиманий сегодня", value: t => sum(t.today, "times") } },
  render(t) {
    const n = sum(t.today, "times");
    return { ...widget(t, { look: "bold", color: "red", icon: "fitness_center", shape: "softburst", label: "Отжимания", value: n, unit: plural(n, "раз", "раза", "раз"), foot: "за сегодня" }), tap: "add" };
  },
});
```
