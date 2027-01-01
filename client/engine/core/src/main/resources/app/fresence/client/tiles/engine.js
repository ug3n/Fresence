// Runs after lib.js in the WebAssembly engine, in the same scope.
// A direct eval here: a kit sees what lib.js declares with let and const.
const __kit = __body => eval(`(() => {${__body}\n})()`);
;(() => {
  const ask = host.ask, put = host.put, fail = host.fail, start = __start, clockRead = __clockRead, Buffer = ArrayBuffer;
  const guard = run => {
    try { put(run()); } catch (e) { fail(String(e?.name ?? ""), String(e?.message ?? e), String(e?.stack ?? "")); }
  };
  let view = true, open = false;
  // Freed at once, it stays in the engine's heap, so that a run seldom has to grow the memory.
  const spare = () => { new Buffer(1 << 20); };
  const program = () => {
    const { code, seed, now, source, newApi } = JSON.parse(ask());
    view = !source, open = newApi;
    start(seed, now);
    return code;
  };
  const calls = {
    describe: () => __describe(),
    describeSource: () => __describeSource(),
    render: input => __render(input),
    moments: input => __moments(input),
    add: input => __add(input),
    share: input => __shared(input),
    toned: input => __toned(input),
    states: () => __states(),
    sample: () => JSON.stringify(__sample()),
    read: input => __read(...JSON.parse(input)),
    address: input => __address(...JSON.parse(input)),
  };
  // SharedEngine.load reads the answer: "c" for a program that read the clock while it loaded, else "-", then "+" and
  // the style it names, whose kit __wear is then asked to put on.
  globalThis.__load = () => guard(() => {
    eval(program());
    const answer = clockRead() ? "c" : "-";
    if (view && !__def) throw new Error("the program has no tile({ ... })");
    if (view && __def.api !== undefined && !open) throw new Error("api: only a development build runs it yet");
    if (view && __def.style !== undefined) return `${answer}+${String(__def.style)}`;
    spare();
    return answer;
  });
  globalThis.__wear = () => guard(() => {
    for (const [name, helper] of Object.entries(__kit(ask()))) {
      globalThis.__helper = helper;
      // Only an assignment by name reaches a helper lib.js declares with let; one declared const throws here.
      (0, eval)(`${name} = __helper`);
    }
    spare();
    return "";
  });
  globalThis.__run = () => guard(() => {
    const { call, seed, now, friend, input } = JSON.parse(ask());
    start(seed, now);
    if (call !== "act") return calls[call](input);
    if (friend !== undefined) {
      const { act } = JSON.parse(input), on = __def.on || {};
      if (!__own(on, act) || (friend && !on[act].friends)) return "";
    }
    return __act(input);
  });
})();
