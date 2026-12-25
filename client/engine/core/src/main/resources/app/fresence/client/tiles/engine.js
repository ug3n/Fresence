// Runs after lib.js in the WebAssembly engine, in the same scope.
;(() => {
  const ask = host.ask, put = host.put, fail = host.fail, start = __start, Buffer = ArrayBuffer;
  const guard = run => {
    try { put(run()); } catch (e) { fail(String(e?.name ?? ""), String(e?.message ?? e), String(e?.stack ?? "")); }
  };
  globalThis.__load = () => guard(() => {
    eval(ask());
    if (!__def) throw new Error("the program has no tile({ ... })");
    // Freed at once, it stays in the engine's heap, so that a run seldom has to grow the memory.
    new Buffer(1 << 20);
    return "";
  });
  globalThis.__run = () => guard(() => {
    const { call, seed, now, friend, input } = JSON.parse(ask());
    start(seed, now);
    if (call === "describe") return __describe();
    if (call === "render") return __render(input);
    if (friend !== undefined) {
      const { act } = JSON.parse(input), on = __def.on || {};
      if (!__own(on, act) || (friend && !on[act].friends)) return "";
    }
    return __act(input);
  });
})();
