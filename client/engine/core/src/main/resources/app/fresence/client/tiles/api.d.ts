// API 2 of a tile. tile.js makes one call of tile(), source.js one call of source(). A key that is not here is an error, and so
// is one marked "later" until it is built.
// Every function is pure: no network, files, clock or random numbers. Times are ms of server time.

declare function tile(def: OwnTile): void;
declare function tile(def: SharedTile): void;
declare function source(def: { needs: Record<string, Need> }): void;

interface TileBase {
  api: 2;
  name: string;
  style?: string; // "manga@1"; absent = the app's own
  living?: boolean;
  record?: Record<string, RecordField>; // at most 4
  state?: Record<string, Json>; // what has no history, at most 2 KiB
  reset?: "day" | "week" | "month"; // of state, at the start of the owner's day
  settings?: Record<string, Setting>; // change the content
  knobs?: Record<string, Knob>; // change the look, at most 2
  glyphs?: Record<string, GlyphSet>; // at most 4, named by TextMore.glyphs
  sample: Sample | (() => Sample);
  states?: Record<string, Partial<Sample>> | (() => Record<string, Partial<Sample>>); // each laid over the sample
}

// Friends get its drawings.
interface OwnTile extends TileBase {
  share?: never;
  on?: Record<string, OwnAct>;
  moments?(t: OwnerView): number[]; // when the drawing changes with no new data, in order
  render(t: OwnerView): Drawing;
  facts: Facts<OwnerView>;
  page?(t: OwnerView): Page; // later
}

// Friends act on it, so it runs on their devices too and sees there and here only what share() gave.
interface SharedTile extends TileBase {
  share(t: OwnerView): { [key: string]: Json }; // all that friends' devices get, at most 16 KiB
  on: Record<string, FriendAct | OwnAct>; // at least one with friends: true
  moments?(t: FriendlyView): number[];
  render(t: FriendlyView): Drawing;
  facts: Facts<FriendlyView>;
  page?(t: FriendlyView): Page; // later
}

// What the tile says, apart from how it looks: a friend may draw it in a style of their own. At most 8, the first is the main
// one, all of them at one moment at most 1 KiB. {} is right for a tile that is only a picture. A fact says what the cell
// already says, never more: friends get it. They are read with the `t` of render, at every moment.
type Facts<T> = Record<string, Fact<T>>;
type Fact<T> = {
  label: string;
  of?: string; // the input it is from: friends see its age
} & (
  | { type: "number"; unit?: string; min?: number; max?: number; signed?: true; value(t: T): number | undefined } // signed: a change, with its plus
  | { type: "choice"; choices: string[] | Record<string, string>; value(t: T): string | undefined }
  | { type: "text"; value(t: T): string | undefined } // at most 80 characters
  | { type: "time"; value(t: T): number | undefined }
  | { type: "date"; value(t: T): DateValue | undefined }
  | { type: "place"; value(t: T): PlaceValue | undefined }
  | { type: "picture"; value(t: T): PictureValue | undefined } // later
);

// What the check draws from. Records without `at` are of now.
interface Sample {
  data?: Record<string, Json>;
  records?: Array<{ at?: number; by?: string; [field: string]: Value | undefined }>;
  state?: Record<string, Json>;
  shared?: Json;
  people?: Record<string, string>;
}

// The owner's view. A tile with share() gets FriendlyView instead, on every device, the owner's too.
interface OwnerView extends Common {
  data: Record<string, Json | undefined>; // by input name, what `read` returned; undefined = never read
  inputs: Record<string, InputState>;
  records: Entry[]; // by `at`; in share() the owner's own and those made in the room it is for
  today: Entry[]; // those of the owner's present day
  state: Record<string, Json>;
  settings: Record<string, Value | undefined>; // undefined = the person has not given it yet; a key is never here
}

interface FriendlyView extends Common {
  shared: Json;
  waiting: Array<Entry & { act: string }>; // acts no device of the owner has folded into `shared` yet
  people: Record<string, string>; // names by id
  me?: string; // who looks, in an act who acted; absent in a drawing made for everybody. It hides on the screen only and keeps no secret
}

interface Common {
  now: number;
  nextDay: number; // the next start of the owner's day
  time: { hour: number; minute: number; weekday: number; day: number; month: number; year: number }; // the owner's clock and calendar, whenever the day starts; weekday 0 = Monday
  knobs: Record<string, number | string | boolean>;
  w: number;
  h: number;
  cols: number;
  rows: number;
  one: boolean; // 1x1
}

interface InputState {
  at?: number; // of the last good read
  stale: boolean; // past its validity: the value is the last one, draw it as old
  failed?: { at: number; since: number; status: number }; // later than the last good read; since = the first failure after it; status 0 = no answer
}

interface Entry {
  id: string;
  at: number;
  by?: string; // a friend; absent = the owner
  [field: string]: Value | undefined; // undefined also when an older version of the program gave the field another type
}

type Json = null | boolean | number | string | Json[] | { [key: string]: Json };
type Value = number | string | boolean | DateValue | PlaceValue | PictureValue;
type DateValue = { year: number; month: number; day: number; at: number }; // at = its start in the owner's zone
type PlaceValue = { name: string; lat: number; lon: number };
type PictureValue = { picture: string; w: number; h: number }; // later. A name for c.image, never the pixels

type Typed =
  | { type: "number"; unit?: string; min?: number; max?: number; step?: number; value: number }
  | { type: "choice"; choices: string[] | Record<string, string>; value: string } // the record gives labels by key
  | { type: "text" | "date" | "time" | "place" | "picture"; hint?: string }; // no value: it is the person's. time is minutes of the day

type RecordField = Typed & { label: string; friends?: true }; // friends: it may leave the owner's devices
type Setting = (Typed | { type: "switch"; value: boolean } | { type: "key"; hint?: string }) & { label: string; friends?: true };
type Knob = { label: string } & (
  | { choices: string[] | Record<string, string>; value: string }
  | { min: number; max: number; step: number; value: number; unit?: string }
  | { value: boolean }
);

// Exactly one of add and set. `add` returns fields of the new record; one left out takes its declared value, and the one named
// by `ask` always holds what the person entered.
type OwnAct = { label: string; friends?: never } & (
  | { add(t: OwnerView, value?: number | string): Record<string, Value>; ask?: string; set?: never }
  | { set(t: OwnerView, value?: number | string): Record<string, Json>; add?: never; ask?: never }
);

// Runs at the friend and once more on a device of the owner, both times with t.me = the friend. It only adds.
type FriendAct = { label: string; friends: true; add(t: FriendlyView, value?: number | string): Record<string, Value>; ask?: string; set?: never };

type Need = { label?: string } & (
  | { app: string; from?: "many"; accessories?: true; optional?: true }
  // The scheme and the host may not depend on settings. A key goes to one input only.
  | {
      url: string | ((settings: Record<string, Value>) => string);
      headers?: Record<string, string> | ((settings: Record<string, Value>) => Record<string, string>);
      uses?: string[]; // the settings url and headers get
      every: string; // "30s", "5m", "1h"
      read?(answer: Json | string): Json;
    }
  // The line itself goes to tile_put. of: "any" = about the world, any computer where it is approved may run it.
  | { shell: true; of?: "this" | "any"; gives: string; every: string; read?(answer: Json | string): Json }
);

interface Drawing {
  plate?: Colour;
  nodes: Node[]; // group, shape, text, icon, line, path, goo, liquid, canvas; helpers make them
  tap?: Tap;
  back?: { plate?: Colour; nodes: Node[] }; // not with tap
}

interface Page extends Drawing {
  height: number;
}

type Tap = string | [act: string, value: number | string] | { open: string; friends?: true };
// open: https: or tel:, all ASCII (encodeURIComponent what a setting or data gives). Friends see it only with friends.

type Colour = string; // a role, role@alpha, #rrggbb, mix(a,b,share), apart(colour,back,gap), light-dark(a,b)

// A number, or one that runs by itself: `from` to `to` between two times, or a loop of a living tile.
type Num = number | Span | Loop;
type Span = { from: number; to: number; start: number; end: number };
type Loop = { loop: number[]; s: number; phase?: number; ease?: "linear" | "step" };

type More = {
  id?: string; // the same thing in two drawings has the same id and moves between them
  alpha?: Num;
  rotate?: Num;
  scale?: Num;
  fill?: Colour;
  fill2?: Colour;
  gradient?: "radial"; // from fill to fill2, linear without it
  angle?: Num;
  clip?: Node;
  out?: boolean; // on a clip: cut the outline away
  delay?: number;
  tap?: Tap;
  drag?: Json; // later, on a page
  ink?: Json; // later, on a page
};
type Stroke = { stroke?: Colour; width?: Num; trim?: [Num, Num] };
type TextMore = More & { face?: Face; align?: "start" | "center" | "end"; base?: "top" | "mid" | "base"; maxW?: Num; glyphs?: string };
type Face = "strong" | "hero" | "body" | "mono"; // a style pack adds its own

interface Node { readonly k: "group" | "shape" | "text" | "icon" | "line" | "path" | "goo" | "liquid" | "canvas" }

declare function group(x: Num, y: Num, children: Node | Array<Node | null | false | undefined>, more?: More): Node;
declare function shape(name: string, x: Num, y: Num, size: Num | [Num, Num], more?: More & Stroke): Node; // a MaterialShapes name, lobes(), round:<ratio>:<radius>
declare function rect(x: number, y: number, w: number, h: number, r?: number, more?: More & Stroke): Node; // x, y = the upper left corner
declare function outline(name: string, x: Num, y: Num, size: Num | [Num, Num], width: Num, color: Colour, share?: Num, more?: More): Node;
declare function text(value: string | number, x: Num, y: Num, size: Num, more?: TextMore): Node;
declare function icon(name: string, x: Num, y: Num, size: Num, more?: More): Node;
declare function line(points: Array<[number, number]> | number[], more?: More & { width?: Num; width2?: Num; floor?: Num; smooth?: false }): Node;
declare function path(d: string, x: Num, y: Num, more?: More): Node;
declare function path(): PathBuilder; // inside a canvas
declare function goo(blobs: Array<[Num, Num, Num]>, more?: More & { blend?: Num; floor?: Num; wave?: Num; speed?: Num; inset?: Num }): Node;
declare function liquid(level: Num, more?: More & { amp?: Num; length?: Num; speed?: Num }): Node;

interface PathBuilder {
  M(x: number, y: number): PathBuilder;
  L(x: number, y: number): PathBuilder;
  Q(cx: number, cy: number, x: number, y: number): PathBuilder;
  C(ax: number, ay: number, bx: number, by: number, x: number, y: number): PathBuilder;
  A(rx: number, ry: number, rotation: number, large: boolean | 0 | 1, sweep: boolean | 0 | 1, x: number, y: number): PathBuilder;
  Z(): PathBuilder;
  add(other: Path): PathBuilder;
  toString(): string;
}

declare function clamp(v: number, from?: number, to?: number): number;
declare function lerp(a: number, b: number, share: number): number;
declare function remap(v: number, from: number, to: number, a: number, b: number): number;
declare function range<T = number>(n: number, each?: (i: number) => T): T[];
declare function sum(list: number[]): number;
declare function sum(list: Entry[], field: string): number;
declare function mix(a: Colour, b: Colour, share: number): Colour;
declare function fade(color: Colour, alpha: number): Colour;
declare function apart(color: Colour, back: Colour, gap?: number): Colour;
declare function lightDark(light: Colour, dark: Colour): Colour; // one of the two by the theme of the viewer
declare function lobes(count: number, depth?: number): string;
declare function measure(value: string | number, size: number, face?: Face): number;
declare function fit(value: string | number, room: number, size: number, face?: Face): number;
declare function plural(n: number, one: string, few: string, many: string): string;
declare function loop(keys: number[], s?: number, more?: { phase?: number; ease?: "linear" | "step" }): Num;
declare function spin(s?: number, turn?: number): Num;
declare function sway(at: number, by: number, s?: number, phase?: number): Num;

// Time that runs evenly needs no new drawing.
declare function until(at: number, format?: "ms" | "hm" | "d"): string;
declare function since(at: number, format?: "ms" | "hm" | "d"): string;
declare function between(from: number, to: number, start: number, end: number): Span;
declare function progress(media: Json): Num; // 0-1 of the track, standing when it is paused
declare function elapsed(game: Json): string; // the running session as 2:14, "" when nothing is on

declare function canvas(x: number, y: number, w: number, h: number, draw: (c: Canvas) => void, more: { id: string }): Node;

// A text with glyphs is drawn in them when it holds digits and ":" only. A glyph stands on y = 0 from x = 0 to advance and
// rises to -height; what is further out than a quarter of the height is cut off. size of the text is the height on the tile.
interface GlyphSet {
  height: number;
  draw: Record<string, { advance: number; draw(c: Canvas): void }>; // 0-9 and ":"
}

type Path = string | { toString(): string }; // SVG path data, path(), rect(), circle(), ellipse(), poly()
type Paint = Colour | { readonly paint: unknown };
type Stops = Array<Colour | [at: number, colour: Colour]>;
type Drop = { dx?: number; dy?: number; blur?: number; color?: Colour };
type Effects = { alpha?: number; blend?: Blend; blur?: number; shadow?: Drop };
type Blend =
  | "multiply" | "screen" | "overlay" | "darken" | "lighten" | "color-dodge" | "color-burn" | "hard-light" | "soft-light"
  | "difference" | "exclusion" | "hue" | "saturation" | "color" | "luminosity" | "plus"
  | "src-in" | "src-atop" | "dst-in" | "dst-out";
type Type = { font?: string; size?: number; weight?: number; letterSpacing?: number }; // letterSpacing: units between two characters

interface Canvas {
  background(paint: Paint): void;
  fill(d: Path, paint: Paint, more?: Effects & { rule?: "evenodd" }): void;
  stroke(d: Path, paint: Paint, more?: Effects & { width?: number; cap?: "round" | "butt" | "square"; join?: "round" | "miter" | "bevel"; dash?: [number, number]; phase?: number }): void;
  ribbon(d: Path, widths: number[], paint: Paint, more?: Effects & { cap?: "round" | "butt" }): void; // ink of a changing width
  shadow(d: Path, drop: Drop): void; // outside the outline only
  innerShadow(d: Path, drop: Drop): void;
  text(text: string, x: number, y: number, more?: Effects & Type & { paint?: Paint; align?: "start" | "center" | "end"; base?: "alphabetic" | "middle" | "top"; max?: number; outline?: { color: Colour; width: number } }): void;
  textOnPath(text: string, d: Path, more?: Effects & Type & { paint?: Paint; align?: "start" | "center" | "end"; offset?: number; dy?: number; outline?: { color: Colour; width: number } }): void;
  measure(text: string, more?: Type): number;
  bitmap(x: number, y: number, cell: number, rows: string[], palette: Colour[]): void; // 0-9a-z of the palette, "." is empty
  image(picture: PictureValue, x: number, y: number, w: number, h: number, more?: Effects & { fit?: "cover" | "contain"; focus?: [number, number] }): void; // later

  group(draw: (c: Canvas) => void): void; // what moves or clips inside it ends with it
  translate(x: number, y: number): void;
  rotate(degrees: number, cx?: number, cy?: number): void;
  scale(sx: number, sy?: number, cx?: number, cy?: number): void;
  clip(d: Path, more?: { out?: boolean; rule?: "evenodd" }): void;
  layer(more: Effects & { clip?: Path; backdrop?: { blur?: number; saturate?: number; brightness?: number; lens?: { x: number; y: number; w: number; h: number; r?: number; depth?: number; bend?: number; dispersion?: number } } }, draw: (c: Canvas) => void): void;
  mask(content: (c: Canvas) => void, mask: (c: Canvas) => void, more?: { invert?: boolean; luma?: boolean }): void;

  linear(x0: number, y0: number, x1: number, y1: number, stops: Stops): Paint;
  radial(cx: number, cy: number, r: number, stops: Stops): Paint;
  sweep(cx: number, cy: number, stops: Stops, more?: { from?: number; to?: number }): Paint;
  pattern(w: number, h: number, draw: (c: Canvas) => void, more?: { rotate?: number; scale?: number; x?: number; y?: number }): Paint;
  noise(more?: { size?: number; octaves?: number; seed?: number; color?: Colour; gain?: number }): Paint;
}
