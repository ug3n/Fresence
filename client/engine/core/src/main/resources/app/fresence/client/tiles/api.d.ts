// API 2 of a tile. tile.js makes one call of tile(), source.js one call of source(). A key that is not here is an error, and so
// is one marked "later" until it is built.
// Every function is pure: no network, files, clock or random numbers. Times are ms of server time.

declare function tile(def: Tile): void;
declare function source(def: { needs: Record<string, Need> }): void;

interface Tile {
  api: 2;
  name: string;
  style?: string; // "manga@1"; absent = the app's own
  living?: boolean;
  record?: Record<string, RecordField>; // at most 4
  state?: Record<string, Json>; // what has no history, at most 2 KiB
  reset?: "day" | "week" | "month"; // of state, at the start of the owner's day
  settings?: Record<string, Setting>; // change the content
  knobs?: Record<string, Knob>; // change the look, at most 2
  on?: Record<string, Act>;
  glyphs?: Record<string, GlyphSet>;
  sample: Sample | (() => Sample);
  states?: Record<string, Partial<Sample>> | (() => Record<string, Partial<Sample>>); // each laid over the sample
  moments?(t: View): number[]; // when the drawing changes with no new data, in order
  share?(t: OwnerView): { [key: string]: Json }; // all that friends' devices get, at most 16 KiB; needed when an act has friends: true
  render(t: View): Drawing;
  page?(t: View): Page; // later
}

// What the check draws from. Records without `at` are of now.
interface Sample {
  data?: Record<string, Json>;
  records?: Array<{ at?: number; by?: string; [field: string]: Value | undefined }>;
  state?: Record<string, Json>;
  shared?: Json;
  people?: Record<string, string>;
}

// The owner's view. A tile with an act of friends: true gets FriendlyView instead, on every device, the owner's too.
interface OwnerView extends Common {
  data: Record<string, Json | undefined>; // by input name, what `read` returned; undefined = never read
  inputs: Record<string, InputState>;
  records: Entry[]; // by `at`
  today: Entry[]; // those of the owner's present day
  state: Record<string, Json>;
  settings: Record<string, Value | undefined>; // undefined = the person has not given it yet; a key is never here
}

interface FriendlyView extends Common {
  shared: Json;
  waiting: Array<Entry & { act: string }>; // acts no device of the owner has folded into `shared` yet
  people: Record<string, string>; // names by id
  me?: string; // who looks; absent in a drawing made for everybody. It hides on the screen only and keeps no secret
}

type View = OwnerView & FriendlyView;

interface Common {
  now: number;
  nextDay: number; // the next start of the owner's day
  time: { hour: number; minute: number; weekday: number; day: number; month: number; year: number }; // the owner's; weekday 0 = Monday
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
  failed?: { at: number; status: number }; // later than the last good read; status 0 = no answer
}

interface Entry {
  id: string;
  at: number;
  by?: string; // a friend; absent = the owner
  [field: string]: Value | undefined;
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
  | { choice: string[] | Record<string, string>; value: string }
  | { min: number; max: number; step: number; value: number; unit?: string }
  | { value: boolean }
);

// Exactly one of add and set.
type Act = { label: string; friends?: true } & (
  | { add(t: View, value?: number | string): Record<string, Value>; ask?: string } // ask: the one field the app asks for first
  | { set(t: View, value?: number | string): Record<string, Json> }
);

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

type Tap = string | [act: string, value: number | string] | { open: string; friends?: true }; // https: or tel:

type Colour = string; // a role, role@alpha, #rrggbb, mix(a,b,share), apart(colour,back,gap)
type Node = { k: string; id?: string; tap?: Tap; drag?: Json; ink?: Json; [key: string]: unknown }; // drag and ink: later, on a page only

// Time that runs evenly needs no new drawing.
declare function until(at: number, format?: "ms" | "hm" | "d"): string;
declare function since(at: number, format?: "ms" | "hm" | "d"): string;
declare function between(from: number, to: number, start: number, end: number): unknown;
declare function progress(media: Json): unknown; // 0-1 of the track, standing when it is paused
declare function elapsed(game: Json): string;

declare function canvas(x: number, y: number, w: number, h: number, draw: (c: Canvas) => void, more: { id: string }): Node;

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
type Type = { font?: string; size?: number; weight?: number };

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
  layer(more: Effects & { clip?: Path; backdrop?: { blur?: number; saturate?: number; brightness?: number; lens?: { x: number; y: number; w: number; h: number; r?: number; depth?: number; bend?: number } } }, draw: (c: Canvas) => void): void;
  mask(content: (c: Canvas) => void, mask: (c: Canvas) => void, more?: { invert?: boolean; luma?: boolean }): void;

  linear(x0: number, y0: number, x1: number, y1: number, stops: Stops): Paint;
  radial(cx: number, cy: number, r: number, stops: Stops): Paint;
  sweep(cx: number, cy: number, stops: Stops, more?: { from?: number; to?: number }): Paint;
  pattern(w: number, h: number, draw: (c: Canvas) => void, more?: { rotate?: number; scale?: number; x?: number; y?: number }): Paint;
  noise(more?: { size?: number; octaves?: number; seed?: number; color?: Colour; gain?: number }): Paint;
}
