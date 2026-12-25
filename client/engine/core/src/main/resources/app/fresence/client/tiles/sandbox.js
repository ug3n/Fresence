(() => {
  const RealDate = Date;
  let clock = 0, state = 0;
  globalThis.__start = (seed, now) => { state = seed | 0; clock = now; };
  Math.random = () => {
    state = state + 0x6d2b79f5 | 0;
    let t = Math.imul(state ^ state >>> 15, 1 | state);
    t = t + Math.imul(t ^ t >>> 7, 61 | t) ^ t;
    return ((t ^ t >>> 14) >>> 0) / 4294967296;
  };
  function SandboxDate(...args) {
    if (!new.target) return new RealDate(clock).toString();
    return Reflect.construct(RealDate, args.length ? args : [clock], new.target);
  }
  SandboxDate.prototype = RealDate.prototype;
  SandboxDate.now = () => clock;
  SandboxDate.parse = RealDate.parse;
  SandboxDate.UTC = RealDate.UTC;
  RealDate.prototype.constructor = SandboxDate;
  globalThis.Date = SandboxDate;
  delete globalThis.performance;
})();
