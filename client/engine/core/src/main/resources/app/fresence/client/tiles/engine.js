// Runs after lib.js in the WebAssembly engine, in the same scope.
;(() => {
  const ask = host.ask, put = host.put, fail = host.fail, start = __start, clockRead = __clockRead, Buffer = ArrayBuffer;
  const guard = run => {
    try { put(run()); } catch (e) { fail(String(e?.name ?? ""), String(e?.message ?? e), String(e?.stack ?? "")); }
  };
  let view = true, open = false;
  const wear = style => {
    if (!__own(__packs, style)) throw new Error(`style: no "${style}", there is ${Object.keys(__packs).join(", ")}`);
    for (const [name, helper] of Object.entries(__packs[style]())) {
      globalThis.__helper = helper;
      // Only an assignment by name reaches a helper lib.js declares with let; one declared const throws here.
      (0, eval)(`${name} = __helper`);
    }
  };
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
    toned: input => __toned(input),
    states: () => __states(),
    sample: () => JSON.stringify(__sample()),
    read: input => __read(...JSON.parse(input)),
    address: input => __address(...JSON.parse(input)),
  };
  // The answer says whether the program read the clock while it loaded.
  globalThis.__load = () => guard(() => {
    eval(program());
    const answer = clockRead() ? "clock" : "";
    if (view && !__def) throw new Error("the program has no tile({ ... })");
    if (view && __def.api !== undefined && !open) throw new Error("api: only a development build runs it yet");
    if (view && __def.style !== undefined) wear(__def.style);
    // Freed at once, it stays in the engine's heap, so that a run seldom has to grow the memory.
    new Buffer(1 << 20);
    return answer;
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
