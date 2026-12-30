import * as Hues from "./hues.mjs";
import * as Outlines from "./outlines.mjs";
import * as Fonts from "./fonts.mjs";

export { FACES, aim, clipData, colorNow, createPlayer, dotOf, drawingData, drawingFrame, dtOf, enterScale, gooData, hexOf, lineData, liquidData, numOf, paletteOf, pictureData, picturesOf, presence, present, readable, schedule, shapeData, sideOf, stretchOf, tapAction, tapTargets, targetAt, textData, viewData };

// Twin of ScenePlayer.kt, SceneMotion.kt, SceneDrawing.kt and hueRole, held to them by SceneScriptTwinTest. Float arithmetic as there, so both rest on the same frame.

var VERSION = 1;

var f = Math.fround;

var SHAPE_SPRING = { damping: f(0.78), stiffness: f(130) };
var TONE_SPRING = { damping: f(1), stiffness: f(90) };
var MAX_STEP = f(1 / 120);
var POINT_REST = f(0.001);
var CLOCK_EASE_S = f(0.5);
var CLOCK_REST = f(0.02);
var ENTER_SCALE = f(0.6);
var KICK_PER_UNIT = f(0.16);
var MAX_KICK = 9;
var KICK_DECAY = f(1.1);
var SPAN_TICK_MS = 1000;
// Loops alone are paced as LivingPause in SceneTile.kt: every other frame at 60 Hz.
var LIVING_MS = 32;
var CALM = { alpha: true, speed: true, saturation: true };
var FINE = { alpha: true, scale: true, saturation: true };

var KINDS = ["group", "shape", "path", "line", "goo", "liquid", "text", "icon", "picture"];
var NODE_NUMS = ["x", "y", "alpha", "rotate", "scale", "delay"];
var BODY_NUMS = {
    group: [],
    shape: ["w", "h", "width", "angle"],
    path: [],
    line: ["width", "width2", "floor"],
    goo: ["blend", "floor", "wave", "speed", "inset"],
    liquid: ["level", "amp", "length", "speed"],
    text: ["size", "max_w"],
    icon: ["size", "max_w"],
    picture: ["w", "h", "saturation"]
};
var BODY_WORDS = {
    group: [],
    shape: ["shape", "stroke", "gradient"],
    path: ["d"],
    line: [],
    goo: [],
    liquid: [],
    text: ["text", "face", "align", "base"],
    icon: ["text", "face", "align", "base"],
    picture: []
};
var BODY_LISTS = { group: [], shape: ["trim"], path: [], line: [], goo: ["blobs"], liquid: [], text: [], icon: [], picture: [] };

function readNum(sent) {
    if (typeof sent === "number") return { value: f(sent) };
    var loop = sent.loop;
    if (loop) return { keys: loop.keys.map(f), seconds: f(loop.seconds), phase: f(loop.phase || 0), ease: loop.ease || "smooth" };
    var span = sent.span;
    if (span) return { from: f(span.from), to: f(span.to), startMs: span.start_ms, endMs: span.end_ms };
    return null;
}

function readNode(sent) {
    var kind = null;
    for (var k = 0; k < KINDS.length && kind === null; k++) if (sent[KINDS[k]]) kind = KINDS[k];
    if (kind === null) return null;
    var body = sent[kind];
    var node = { id: sent.id, kind: kind, nums: {}, words: {}, lists: {}, children: [], clip: null, file: body.path || null };
    function num(key, value) {
        if (value === undefined || value === null) return;
        var read = readNum(value);
        if (read !== null) node.nums[key] = read;
    }
    NODE_NUMS.forEach(function (key) { num(key, sent[key]); });
    BODY_NUMS[kind].forEach(function (key) { num(key === "max_w" ? "maxW" : key, body[key]); });
    BODY_WORDS[kind].forEach(function (key) { if (body[key]) node.words[key] = body[key]; });
    if (sent.fill) node.words.fill = sent.fill;
    if (sent.fill2) node.words.fill2 = sent.fill2;
    if (sent.out) node.words.out = "true";
    if (body.straight) node.words.smooth = "false";
    BODY_LISTS[kind].forEach(function (key) { if (body[key]) node.lists[key] = body[key].map(readNum); });
    if (body.points) node.points = body.points;
    if (body.lines) node.lines = body.lines;
    if (body.line_height) node.lineHeight = f(body.line_height);
    if (body.children) node.children = readNodes(body.children);
    if (sent.clip) node.clip = readNode(sent.clip);
    if (sent.tap) node.tap = sent.tap;
    return node;
}

function readNodes(sent) {
    return (sent || []).map(readNode).filter(function (node) { return node !== null; });
}

function linear(keys, p) {
    if (keys.length < 2) return keys[0];
    var at = f(p * (keys.length - 1));
    var i = Math.min(Math.floor(at), keys.length - 2);
    return f(keys[i] + f(f(keys[i + 1] - keys[i]) * f(at - i)));
}

function periodic(keys, p) {
    var n = keys.length;
    if (n === 1) return keys[0];
    if (n === 2) {
        var swing = f(Math.sin(f(f(f(p - 0.25) * 2) * f(Math.PI))));
        return f(f(f(keys[0] + keys[1]) / 2) + f(f(f(keys[1] - keys[0]) / 2) * swing));
    }
    var at = f(p * n);
    var i = Math.floor(at);
    var t = f(at - i);
    var a = keys[(i + n - 1) % n], b = keys[i % n], c = keys[(i + 1) % n], d = keys[(i + 2) % n];
    var cubic = f(f(f(3 * f(b - c)) + d) - a);
    var square = f(f(f(f(2 * a) - f(5 * b)) + f(4 * c)) - d);
    var slope = f(f(c - a) + f(t * f(square + f(t * cubic))));
    return f(b + f(f(0.5 * t) * slope));
}

function valueAt(num, time) {
    if (num.keys) {
        var turn = f(f(time.seconds / num.seconds) + num.phase);
        var p = f(turn - Math.floor(turn));
        if (num.ease === "linear") return linear(num.keys, p);
        if (num.ease === "step") return num.keys[Math.min(Math.floor(f(p * num.keys.length)), num.keys.length - 1)];
        return periodic(num.keys, p);
    }
    if (num.endMs !== undefined) {
        var passed = (time.wallMs - num.startMs) / Math.max(num.endMs - num.startMs, 1);
        return f(num.from + f(f(num.to - num.from) * clamp(f(passed), 0, 1)));
    }
    return num.value;
}

function sameNum(a, b) {
    if (a.keys) {
        return !!b.keys && a.seconds === b.seconds && a.phase === b.phase && a.ease === b.ease && a.keys.length === b.keys.length &&
            a.keys.every(function (key, i) { return key === b.keys[i]; });
    }
    if (a.endMs !== undefined) return a.endMs === b.endMs && a.startMs === b.startMs && a.from === b.from && a.to === b.to;
    return a.value !== undefined && a.value === b.value;
}

function Lag() {
    this.value = 0;
    this.velocity = 0;
}

Lag.prototype.resting = function () { return this.value === 0 && this.velocity === 0; };

Lag.prototype.add = function (distance) { this.value = f(this.value + distance); };

Lag.prototype.step = function (dt, spring, rest) {
    if (this.resting()) return;
    var left = dt;
    var friction = f(f(2 * spring.damping) * f(Math.sqrt(spring.stiffness)));
    while (left > 0) {
        var h = Math.min(left, MAX_STEP);
        var pull = f(f(-spring.stiffness * this.value) - f(friction * this.velocity));
        this.velocity = f(this.velocity + f(pull * h));
        this.value = f(this.value + f(this.velocity * h));
        left = f(left - h);
    }
    if (Math.abs(this.value) < f(rest) && Math.abs(this.velocity) < f(f(rest) * 10)) {
        this.value = 0;
        this.velocity = 0;
    }
};

function LiveNum(target) {
    this.target = target;
    this.lag = new Lag();
}

LiveNum.prototype.now = function (time) { return valueAt(this.target, time) + this.lag.value; };

LiveNum.prototype.aim = function (next, time, animate) {
    if (sameNum(next, this.target)) return;
    if (animate) this.lag.add(f(f(valueAt(this.target, time)) - f(valueAt(next, time))));
    this.target = next;
};

LiveNum.prototype.spanOpen = function (time) { return this.target.endMs !== undefined && time.wallMs < this.target.endMs; };

// Points that spring to a new target of the same count, any other target takes over at once.
function LivePoints(target) {
    this.target = Float32Array.from(target);
    this.offset = new Float32Array(target.length);
    this.velocity = new Float32Array(target.length);
    this.points = this.target;
    this.resting = true;
}

LivePoints.prototype.aim = function (target, animate) {
    var next = Float32Array.from(target);
    if (next.length === this.target.length && next.every(function (value, i) { return value === this.target[i]; }, this)) return;
    if (animate && next.length === this.target.length) {
        var points = this.points;
        this.offset = next.map(function (value, i) { return points[i] - value; });
        this.resting = false;
    } else {
        this.offset = new Float32Array(next.length);
        this.velocity = new Float32Array(next.length);
        this.points = next;
        this.resting = true;
    }
    this.target = next;
};

LivePoints.prototype.step = function (dt, spring) {
    if (this.resting) return;
    var offset = this.offset, velocity = this.velocity, target = this.target;
    var friction = f(f(2 * spring.damping) * f(Math.sqrt(spring.stiffness)));
    var left = dt;
    while (left > 0) {
        var h = Math.min(left, MAX_STEP);
        for (var i = 0; i < offset.length; i++) {
            var pull = f(f(-spring.stiffness * offset[i]) - f(friction * velocity[i]));
            velocity[i] = velocity[i] + f(pull * h);
            offset[i] = offset[i] + f(velocity[i] * h);
        }
        left = f(left - h);
    }
    var fast = f(POINT_REST * 10);
    this.resting = offset.every(function (value, k) { return Math.abs(value) < POINT_REST && Math.abs(velocity[k]) < fast; });
    if (this.resting) {
        offset.fill(0);
        velocity.fill(0);
        this.points = target;
    } else {
        this.points = target.map(function (value, k) { return value + offset[k]; });
    }
};

/** The outline of a path node. A new one with the same steps is reached point by point, as in CSS `d`. */
function LiveDrawing() {
    this.words = "";
    this.types = "";
    this.points = new LivePoints([]);
}

LiveDrawing.prototype.aim = function (words, animate) {
    if (words === this.words) return;
    this.words = words;
    var next = Outlines.pathSteps(words);
    if (next.types === this.types) this.points.aim(next.points, animate);
    else this.points = new LivePoints(next.points);
    this.types = next.types;
};

/** The path data of a shape node, empty when it has no outline. */
function shapeData(node, unit, time) {
    return shapeAt(node, unit, time, 0, 0);
}

function shapeAt(node, unit, time, dx, dy) {
    if (node.kind === "path") return Outlines.dataOf(node.drawing.types, node.drawing.points.points, unit, dx, dy);
    if (node.points === null) return "";
    var w = node.kind === "line" ? unit : numOf(node, "w", 40, time) * unit;
    var h = node.nums.h ? node.nums.h.now(time) * unit : w;
    var trim = node.lists.trim || [];
    var from = trim[0] ? trim[0].now(time) : 0;
    var to = trim[1] ? trim[1].now(time) : 1;
    return Outlines.loopData(node.points.points, w, h, from, to, dx, dy);
}

/** The path data that cuts `node`, or null. It keeps the outside when `node.clip.words.out` is set. */
function clipData(node, unit, time) {
    var clip = node.clip;
    return clip === null ? null : shapeAt(clip, unit, time, numOf(clip, "x", 0, time) * unit, numOf(clip, "y", 0, time) * unit);
}

/** The path data of a path node. */
function drawingData(node, unit) {
    return node.drawing === null ? "" : Outlines.dataOf(node.drawing.types, node.drawing.points.points, unit);
}

/**
 * The box of the layer that antialiases a path node, which Shape.GeometryRenderer draws. Null when it has no points
 * or when its texture would be larger than a square of `2 * reach`: the path is then drawn whole without a layer.
 */
function drawingFrame(node, unit, reach) {
    var points = node.drawing === null ? [] : node.drawing.points.points;
    if (points.length === 0) return null;
    var low = [Infinity, Infinity], high = [-Infinity, -Infinity];
    for (var i = 0; i < points.length; i++) {
        low[i % 2] = Math.min(low[i % 2], points[i] * unit);
        high[i % 2] = Math.max(high[i % 2], points[i] * unit);
    }
    var x = Math.floor(low[0]) - 1, y = Math.floor(low[1]) - 1;
    var width = Math.ceil(high[0]) + 1 - x, height = Math.ceil(high[1]) + 1 - y;
    var fits = Math.max(width, height) <= 4 * reach && width * height <= 4 * reach * reach;
    return fits ? { x: x, y: y, width: width, height: height } : null;
}

/**
 * What a line node draws with its `fill`, or null: `outline` stroked `width` wide with round ends and joins,
 * or filled when `width` is null, and `discs` of [x, y, radius]. The fill of an area goes to `fill2` at its `floor`.
 */
function lineData(node, unit, time) {
    if (node.points === null || !node.colors.fill) return null;
    var points = node.points.points;
    var n = points.length / 2;
    var end = points.length - 2;
    var floor = node.nums.floor;
    if (floor) {
        var y = floor.now(time);
        var area = [points[0], y].concat(Array.from(points), [points[end], y]);
        return { outline: Outlines.dataOf("M" + "L".repeat(n + 1) + "Z", area, unit), width: null, discs: [] };
    }
    var first = f(f(numOf(node, "width", 4, time)) * unit);
    var last = f(f(numOf(node, "width2", f(first / unit), time)) * unit);
    if (Math.abs(f(first - last)) < f(0.01)) {
        return { outline: Outlines.dataOf("M" + "L".repeat(n - 1), points, unit), width: first, discs: [] };
    }
    var sides = ribbon(points, first / 2, last / 2, unit);
    var discs = [[points[0] * unit, points[1] * unit, first / 2], [points[end] * unit, points[end + 1] * unit, last / 2]];
    return { outline: Outlines.dataOf("M" + "L".repeat(2 * n - 1) + "Z", sides, 1), width: null, discs: discs };
}

/** [x, y, radius] of a line with no length, or null. The app draws its round caps as a dot, Qt strokes nothing there. */
function dotOf(node, unit, width) {
    var points = node.points.points;
    for (var i = 2; i < points.length; i++) if (Math.abs(points[i] - points[i % 2]) > 0.001) return null;
    return [points[0] * unit, points[1] * unit, width / 2];
}

/** Both sides of a line that is `from` wide each way at its start and `to` at its end. */
function ribbon(points, from, to, unit) {
    var n = points.length / 2;
    var out = [];
    for (var k = 0; k < 2 * n; k++) {
        var side = k < n ? 1 : -1;
        var i = k < n ? k : 2 * n - 1 - k;
        var a = Math.max(i - 1, 0), b = Math.min(i + 1, n - 1);
        var dx = points[b * 2] - points[a * 2], dy = points[b * 2 + 1] - points[a * 2 + 1];
        var length = Math.max(Math.sqrt(dx * dx + dy * dy), 0.0001);
        var half = (from + (to - from) * i / (n - 1)) * side;
        out.push(points[i * 2] * unit - dy / length * half, points[i * 2 + 1] * unit + dx / length * half);
    }
    return out;
}

var GOO_STEP = 4;
var GOO_PAD = 2;
var GOO_OUTSIDE = 1000;
var GOO_MIN_RADIUS = f(0.3);
var GOO_WAVE_NUMBER = f(0.045);
var WAVE_STEPS = 64;

var TOP = 0, RIGHT = 1, BOTTOM = 2, LEFT = 3;

// Marching squares: which sides of a cell the outline joins, by the corners inside it; the bits are top left, top right, bottom right, bottom left.
var CELL_TURNS = [
    [], [BOTTOM, LEFT], [RIGHT, BOTTOM], [RIGHT, LEFT],
    [TOP, RIGHT], [TOP, LEFT, BOTTOM, RIGHT], [TOP, BOTTOM], [TOP, LEFT],
    [LEFT, TOP], [BOTTOM, TOP], [LEFT, BOTTOM, RIGHT, TOP], [RIGHT, TOP],
    [LEFT, RIGHT], [BOTTOM, RIGHT], [LEFT, BOTTOM], []
];

/** The distance from the point to the liquid: `floor` with the circles of `blobs` smoothly joined to it one by one. */
function gooDistance(x, y, blobs, blend, floor) {
    var d = floor;
    for (var b = 0; b < blobs.length; b += 3) {
        var r = blobs[b + 2];
        if (r > GOO_MIN_RADIUS) {
            var dx = f(x - blobs[b]), dy = f(y - blobs[b + 1]);
            var square = f(f(dx * dx) + f(dy * dy));
            var reach = f(f(d + blend) + r);
            if (reach <= 0 || square < f(reach * reach)) {
                var c = f(f(Math.sqrt(square)) - r);
                var h = clamp(f(0.5 + f(f(0.5 * f(d - c)) / blend)), 0, 1);
                d = f(d + f(f(f(c - d) * h) - f(f(blend * h) * f(1 - h))));
            }
        }
    }
    return d;
}

/** The field of a goo node over its tile and the outlines traced in it, in arrays kept from frame to frame. */
function Goo() {
    this.columns = 0;
    this.rows = 0;
    this.surface = new Float32Array(0);
    this.field = new Float32Array(0);
}

Goo.prototype.resize = function (columns, rows) {
    var size = columns * rows;
    this.columns = columns;
    this.rows = rows;
    if (this.surface.length !== columns) this.surface = new Float32Array(columns);
    if (this.field.length === size) return;
    this.field = new Float32Array(size);
    this.next = new Int32Array(size * 2);
    this.pointX = new Float32Array(size * 2);
    this.pointY = new Float32Array(size * 2);
    this.starts = new Int32Array(size * 2);
    this.ring = new Int32Array(size * 2);
};

/** `blobs` holds x, y, radius per circle, `floor` is null without one. */
Goo.prototype.fill = function (width, height, blobs, blend, floor, wave, phase) {
    var columns = Math.trunc(f(width / GOO_STEP)) + 2 * GOO_PAD + 2;
    var rows = Math.trunc(f(height / GOO_STEP)) + 2 * GOO_PAD + 2;
    this.resize(columns, rows);
    var surface = this.surface, field = this.field;
    if (floor !== null) {
        for (var at = 0; at < columns; at++) {
            var angle = f(f((at - GOO_PAD) * GOO_STEP * GOO_WAVE_NUMBER) + phase);
            surface[at] = floor + f(wave * f(Math.sin(angle)));
        }
    }
    for (var row = 0; row < rows; row++) {
        var y = (row - GOO_PAD) * GOO_STEP;
        for (var column = 0; column < columns; column++) {
            var edge = row === 0 || column === 0 || row === rows - 1 || column === columns - 1;
            var under = floor === null ? GOO_OUTSIDE : f(surface[column] - y);
            field[row * columns + column] = edge ? GOO_OUTSIDE : gooDistance((column - GOO_PAD) * GOO_STEP, y, blobs, blend, under);
        }
    }
};

Goo.prototype.edge = function (i, side) {
    if (side === TOP) return i;
    if (side === BOTTOM) return i + this.columns;
    var vertical = this.columns * this.rows + i;
    return side === LEFT ? vertical : vertical + 1;
};

Goo.prototype.place = function (edge, level) {
    var cells = this.columns * this.rows;
    var vertical = edge >= cells;
    var i = vertical ? edge - cells : edge;
    var j = vertical ? i + this.columns : i + 1;
    var t = clamp(f(f(level - this.field[i]) / f(this.field[j] - this.field[i])), 0, 1);
    var x = (i % this.columns - GOO_PAD) * GOO_STEP;
    var y = (Math.trunc(i / this.columns) - GOO_PAD) * GOO_STEP;
    this.pointX[edge] = vertical ? x : x + f(GOO_STEP * t);
    this.pointY[edge] = vertical ? y + f(GOO_STEP * t) : y;
};

function midway(values, a, b) { return f(f(values[a] + values[b]) / 2); }

/** The path data of the outline at `level` of the field. */
Goo.prototype.trace = function (level, unit) {
    var columns = this.columns, field = this.field, next = this.next, starts = this.starts, ring = this.ring;
    var x = this.pointX, y = this.pointY;
    var count = 0;
    next.fill(-1);
    for (var row = 0; row < this.rows - 1; row++) {
        for (var column = 0; column < columns - 1; column++) {
            var i = row * columns + column;
            var turns = CELL_TURNS[(field[i] < level ? 8 : 0) | (field[i + 1] < level ? 4 : 0) |
                (field[i + columns + 1] < level ? 2 : 0) | (field[i + columns] < level ? 1 : 0)];
            for (var t = 0; t < turns.length; t += 2) {
                var from = this.edge(i, turns[t]), to = this.edge(i, turns[t + 1]);
                this.place(from, level);
                this.place(to, level);
                next[from] = to;
                starts[count++] = from;
            }
        }
    }
    var types = "";
    var points = [];
    for (var s = 0; s < count; s++) {
        var length = 0;
        var at = starts[s];
        while (next[at] >= 0) {
            ring[length++] = at;
            var following = next[at];
            next[at] = -1;
            at = following;
        }
        if (length < 3) continue;
        types += "M" + "Q".repeat(length) + "Z";
        points.push(midway(x, ring[length - 1], ring[0]), midway(y, ring[length - 1], ring[0]));
        for (var k = 0; k < length; k++) {
            var p = ring[k], q = ring[(k + 1) % length];
            points.push(x[p], y[p], midway(x, p, q), midway(y, p, q));
        }
    }
    return Outlines.dataOf(types, points, unit);
};

/** What a goo node draws, in order: each `outline` filled with its `color`. */
function gooData(player, node, unit) {
    var color = colorNow(node, "fill");
    if (color === null) return [];
    var time = player.time;
    var sent = node.lists.blobs || [];
    var blobs = Float32Array.from(sent.slice(0, sent.length - sent.length % 3).map(function (num) { return num.now(time); }));
    var floor = node.nums.floor;
    node.goo = node.goo || new Goo();
    node.goo.fill(f(player.width()), f(player.height()), blobs, Math.max(f(numOf(node, "blend", 12, time)), 1),
        floor ? f(floor.now(time)) : null, f(numOf(node, "wave", 1.5, time)), f(time.seconds * f(numOf(node, "speed", 1, time))));
    var layers = [{ outline: node.goo.trace(0, unit), color: color }];
    var inner = colorNow(node, "fill2");
    if (inner !== null) layers.push({ outline: node.goo.trace(f(-numOf(node, "inset", 6, time)), unit), color: inner });
    return layers;
}

var FIELD_BLOBS = 16;

/** A goo node as the numbers goo.frag draws it from, in scene units, or null for one gooData() has to trace. */
function gooField(player, node) {
    var time = player.time;
    var sent = node.lists.blobs || [];
    var color = colorNow(node, "fill");
    if (node.kind !== "goo" || color === null || sent.length > 3 * FIELD_BLOBS + 2) return null;
    var blobs = [];
    for (var i = 0; i < 3 * FIELD_BLOBS; i++) blobs.push(i < sent.length - sent.length % 3 ? sent[i].now(time) : 0);
    var pad = GOO_STEP * (GOO_PAD - 1);
    function tracedSpan(side) { return pad + GOO_STEP * (Math.trunc(side / GOO_STEP) + GOO_PAD); }
    return {
        pad: pad, width: tracedSpan(player.width()), height: tracedSpan(player.height()), blobs: blobs,
        blend: Math.max(numOf(node, "blend", 12, time), 1), floor: numOf(node, "floor", GOO_OUTSIDE, time),
        wave: numOf(node, "wave", 1.5, time), phase: time.seconds * numOf(node, "speed", 1, time) % (2 * Math.PI),
        inset: numOf(node, "inset", 6, time), fill: color, fill2: colorOr(node, "fill2")
    };
}

/** The path data of a tile `width` by `height` under a sine around `level`. */
function waveData(width, height, level, amp, length, phase, unit) {
    var points = [0, height];
    for (var i = 0; i <= WAVE_STEPS; i++) {
        var x = f(f(width * i) / WAVE_STEPS);
        var angle = f(f(f(f(x / length) * 2) * f(Math.PI)) + phase);
        points.push(x, f(level + f(amp * f(Math.sin(angle)))));
    }
    points.push(width, height);
    return Outlines.dataOf("M" + "L".repeat(WAVE_STEPS + 2) + "Z", points, unit);
}

/** What a liquid node draws, in order: each `outline` filled with its `color`. */
function liquidData(player, node, unit) {
    var time = player.time;
    var width = f(player.width()), height = f(player.height());
    var level = f(numOf(node, "level", f(height / 2), time));
    var amp = f(f(numOf(node, "amp", 2.5, time)) + node.kick);
    var length = f(numOf(node, "length", 80, time));
    var layers = [];
    var back = colorNow(node, "fill2");
    if (back !== null) {
        var behind = f(f(-time.seconds * f(0.8)) + f(1.4));
        layers.push({ outline: waveData(width, height, f(level - f(amp * f(0.7))), amp, f(length * 1.25), behind, unit), color: back });
    }
    var color = colorNow(node, "fill");
    if (color !== null) {
        var phase = f(time.seconds * f(numOf(node, "speed", 1.2, time)));
        layers.push({ outline: waveData(width, height, level, amp, length, phase, unit), color: color });
    }
    return layers;
}

// The palettes of the app without an accent, for a shell that gives no whole one.
var LIGHT_PALETTE = {
    primary: "#000000", onPrimary: "#ffffff", primaryContainer: "#3b3b3b", onPrimaryContainer: "#ffffff", inversePrimary: "#c6c6c6",
    secondary: "#5e5e5e", onSecondary: "#ffffff", secondaryContainer: "#e2e2e2", onSecondaryContainer: "#1b1b1b",
    tertiary: "#474747", onTertiary: "#ffffff", tertiaryContainer: "#dadada", onTertiaryContainer: "#1b1b1b",
    error: "#ba1a1a", onError: "#ffffff", errorContainer: "#ffdad6", onErrorContainer: "#410002",
    surface: "#f9f9f9", onSurface: "#1b1b1b", onSurfaceVariant: "#474747", inverseSurface: "#303030", inverseOnSurface: "#f1f1f1",
    outline: "#777777", outlineVariant: "#c6c6c6",
    surfaceContainer: "#eeeeee", surfaceContainerHigh: "#e8e8e8", surfaceContainerHighest: "#e2e2e2"
};
var DARK_PALETTE = {
    primary: "#ffffff", onPrimary: "#1b1b1b", primaryContainer: "#d4d4d4", onPrimaryContainer: "#000000", inversePrimary: "#474747",
    secondary: "#c6c6c6", onSecondary: "#303030", secondaryContainer: "#474747", onSecondaryContainer: "#e2e2e2",
    tertiary: "#e2e2e2", onTertiary: "#303030", tertiaryContainer: "#474747", onTertiaryContainer: "#e2e2e2",
    error: "#ffb4ab", onError: "#690005", errorContainer: "#93000a", onErrorContainer: "#ffdad6",
    surface: "#131313", onSurface: "#e2e2e2", onSurfaceVariant: "#c6c6c6", inverseSurface: "#e2e2e2", inverseOnSurface: "#303030",
    outline: "#919191", outlineVariant: "#474747",
    surfaceContainer: "#1f1f1f", surfaceContainerHigh: "#2a2a2a", surfaceContainerHighest: "#353535"
};
var GAP_TOLERANCE = f(0.005);
var CHROMA_STEP = f(0.1);
var MAX_GAP = f(0.6);
var COLOR_KEYS = ["fill", "fill2", "stroke"];

// A colour is [alpha, red, green, blue] in bytes of sRGB, or [lightness, a, b, alpha] in Oklab. Both are rounded as Compose
// stores them: apart() compares lightness finely enough for the rounding to show.

function has(map, key) { return Object.prototype.hasOwnProperty.call(map, key); }

function clamp(x, low, high) { return Math.min(Math.max(x, low), high); }

function half(x) {
    if (x === 0) return 0;
    var size = Math.abs(x);
    var step = Math.pow(2, Math.max(Math.floor(Math.log2(size)), -14) - 10);
    return (x < 0 ? -step : step) * Math.round(size / step);
}

function byteOf(x) { return Math.floor(clamp(x, 0, 1) * 255 + 0.5); }

function decode(x) { return x <= 0.04045 ? x / 12.92 : Math.pow((x + 0.055) / 1.055, 2.4); }

function encode(x) { return x <= 0.0031308 ? x * 12.92 : 1.055 * Math.pow(x, 1 / 2.4) - 0.055; }

function oklab(light, a, b, alpha) {
    return [half(clamp(f(light), 0, 1)), half(clamp(f(a), -0.5, 0.5)), half(clamp(f(b), -0.5, 0.5)), Math.floor(clamp(alpha, 0, 1) * 1023 + 0.5) / 1023];
}

function toOklab(color) {
    var r = decode(color[1] / 255), g = decode(color[2] / 255), b = decode(color[3] / 255);
    // sRGB to the cone response the way Compose composes it, over XYZ: the constants of the Oklab paper are 1e-4 off, and
    // that moves a byte of a colour next to the gamut edge.
    var l = Math.cbrt(0.4121722254 * r + 0.5362846995 * g + 0.051431737 * b);
    var m = Math.cbrt(0.2119070229 * r + 0.6807314851 * g + 0.1073818147 * b);
    var s = Math.cbrt(0.0883439066 * r + 0.2818596001 * g + 0.6301750639 * b);
    return oklab(
        0.2104542553 * l + 0.793617785 * m - 0.0040720468 * s,
        1.9779984951 * l - 2.428592205 * m + 0.4505937099 * s,
        0.0259040371 * l + 0.7827717662 * m - 0.808675766 * s,
        color[0] / 255);
}

function toSrgb(lab) {
    var l = Math.pow(lab[0] + 0.3963377774 * lab[1] + 0.2158037573 * lab[2], 3);
    var m = Math.pow(lab[0] - 0.1055613458 * lab[1] - 0.0638541728 * lab[2], 3);
    var s = Math.pow(lab[0] - 0.0894841775 * lab[1] - 1.291485548 * lab[2], 3);
    return [
        byteOf(lab[3]),
        byteOf(encode(4.0772287044 * l - 3.3076564974 * m + 0.230861567 * s)),
        byteOf(encode(-1.268551121 * l + 2.6096349229 * m - 0.3411489258 * s)),
        byteOf(encode(-0.0041972468 * l - 0.7035177752 * m + 1.7070826008 * s))
    ];
}

function readHex(text) {
    if (!/^#[0-9a-fA-F]+$/.test(text)) return null;
    var value = parseInt(text.slice(1), 16);
    var alpha = text.length <= 7 ? 255 : Math.floor(value / 16777216) % 256;
    return [alpha, Math.floor(value / 65536) % 256, Math.floor(value / 256) % 256, value % 256];
}

/** `#aarrggbb`, which QML takes as a color. */
function hexOf(color) {
    return "#" + color.map(function (channel) { return (channel < 16 ? "0" : "") + channel.toString(16); }).join("");
}

var SURFACES = ["surface", "surfaceContainer", "surfaceContainerHigh", "surfaceContainerHighest"];

function accentsOf(given) {
    return Object.keys(Hues.NAMED).reduce(function (found, name) {
        var color = given && given[name] ? readHex(String(given[name])) : null;
        if (color) found.push({ degrees: Hues.NAMED[name], color: color });
        return found;
    }, []);
}

/**
 * The colours of `given`, a map of every role to a color of the shell, or else the own light or dark ones. `style`, the
 * style of the shell, puts its card colour over the surfaces and its accents over the hues.
 */
function paletteOf(given, dark, style) {
    var names = Object.keys(LIGHT_PALETTE);
    var read = names.map(function (name) { return given && given[name] ? readHex(String(given[name])) : null; });
    if (read.indexOf(null) >= 0) read = names.map(function (name) { return readHex((dark ? DARK_PALETTE : LIGHT_PALETTE)[name]); });
    var roles = {};
    names.forEach(function (name, i) { roles[name] = read[i]; });
    var card = style && style.card;
    var plate = card && card.plate ? readHex(String(card.plate)) : null;
    if (plate) SURFACES.forEach(function (name) { roles[name] = plate; });
    var back = roles.surface;
    var light = 0.2126 * decode(back[1] / 255) + 0.7152 * decode(back[2] / 255) + 0.0722 * decode(back[3] / 255);
    return { roles: roles, night: light < 0.5, accents: accentsOf(style && style.accents) };
}

function degreesOf(name) {
    if (has(Hues.NAMED, name)) return Hues.NAMED[name];
    if (!/^hue[+-]?[0-9]+$/.test(name)) return null;
    var degrees = parseInt(name.slice(3), 10);
    return degrees >= 0 && degrees <= 359 ? degrees : null;
}

function nearest(accents, degrees) {
    function far(accent) {
        var apart = Math.abs(accent.degrees - degrees);
        return Math.min(apart, 360 - apart);
    }
    return accents.reduce(function (best, accent) { return far(accent) < far(best) ? accent : best; }).color;
}

function hueColor(name, palette) {
    var contained = /Container$/.test(name);
    var base = contained ? name.slice(0, -9) : name;
    var third = base.charAt(2);
    var on = base.indexOf("on") === 0 && third !== third.toLowerCase();
    var degrees = degreesOf(on ? third.toLowerCase() + base.slice(3) : base);
    if (degrees === null) return null;
    if (palette.accents.length) {
        // A hue is the accent, its container the card, what is on the container the text, what is on the hue the card.
        if (contained && on) return palette.roles.onSurface;
        return contained || on ? palette.roles.surfaceContainerHighest : nearest(palette.accents, degrees);
    }
    var at = ((contained ? 2 : 0) + (on ? 1 : 0)) * 6;
    return readHex("#" + (palette.night ? Hues.DARK : Hues.LIGHT)[degrees].substr(at, 6));
}

function roleColor(name, palette) {
    if (name === "none" || name === "transparent") return [0, 0, 0, 0];
    if (has(palette.roles, name)) return palette.roles[name];
    return hueColor(name, palette) || palette.roles.primary;
}

function share(text, max) {
    var trimmed = text.trim();
    if (!/^[+-]?([0-9]+(\.[0-9]*)?|\.[0-9]+)([eE][+-]?[0-9]+)?[fFdD]?$/.test(trimmed)) return null;
    var value = f(parseFloat(trimmed));
    return isFinite(value) ? clamp(value, 0, max) : null;
}

function splitTop(text) {
    var depth = 0;
    var parts = [""];
    for (var i = 0; i < text.length; i++) {
        var char = text[i];
        if (char === "(") depth++;
        if (char === ")") depth--;
        if (char === "," && depth === 0) parts.push("");
        else parts[parts.length - 1] += char;
    }
    return parts;
}

function mix(from, to, part) {
    var a = toOklab(from), b = toOklab(to);
    function between(i) { return f(f(f(1 - part) * a[i]) + f(part * b[i])); }
    return toSrgb(oklab(between(0), between(1), between(2), between(3)));
}

/** `color` moved in lightness until it stands at least `gap` from `back`, losing chroma where sRGB has none left. */
function apart(color, back, gap) {
    var own = toOklab(color);
    var under = toOklab(back)[0];
    if (Math.abs(f(own[0] - under)) >= gap) return color;
    var up = f(under + gap), down = f(under - gap);
    var kept = own[0] > under ? up : down;
    var light = clamp(own[0] !== under && kept >= 0 && kept <= 1 ? kept : under < 0.5 ? up : down, 0, 1);
    var chroma = 1;
    while (true) {
        var moved = toSrgb(oklab(light, f(own[1] * chroma), f(own[2] * chroma), own[3]));
        if (chroma <= 0 || Math.abs(f(toOklab(moved)[0] - light)) < GAP_TOLERANCE) return moved;
        chroma = f(chroma - CHROMA_STEP);
    }
}

/** Twin of sceneColor: a role, a hue, `color@alpha`, `#rrggbb`, `#aarrggbb`, `mix(a,b,share)` or `apart(color,back,gap)`. */
function colorOf(spec, palette) {
    var text = spec.trim();
    var call = /^(mix|apart)\(([\s\S]*)\)$/.exec(text);
    if (call) {
        var parts = splitTop(call[2]);
        if (parts.length === 3) {
            var first = colorOf(parts[0], palette), second = colorOf(parts[1], palette);
            return call[1] === "mix" ? mix(first, second, share(parts[2], 1) || 0) : apart(first, second, share(parts[2], MAX_GAP) || 0);
        }
    }
    var at = text.lastIndexOf("@");
    if (at > 0) {
        var color = colorOf(text.slice(0, at), palette);
        var part = share(text.slice(at + 1), 1);
        return [byteOf(f(f(color[0] / 255) * (part === null ? 1 : part))), color[1], color[2], color[3]];
    }
    if (text.charAt(0) === "#") return readHex(text) || palette.roles.primary;
    return roleColor(text, palette);
}

function LiveColor() {
    this.spec = null;
    this.palette = null;
    this.target = null;
    this.lags = [new Lag(), new Lag(), new Lag(), new Lag()];
}

LiveColor.prototype.resting = function () { return this.lags.every(function (lag) { return lag.resting(); }); };

LiveColor.prototype.aim = function (next, palette, animate) {
    if (next === this.spec && palette === this.palette) return;
    var from = this.target;
    this.spec = next;
    this.palette = palette;
    this.target = colorOf(next, palette);
    if (!animate || from === null) return;
    var a = toOklab(from), b = toOklab(this.target);
    this.lags.forEach(function (lag, i) { lag.add(f(a[i] - b[i])); });
};

LiveColor.prototype.step = function (dt) { this.lags.forEach(function (lag) { lag.step(dt, TONE_SPRING, 0.002); }); };

LiveColor.prototype.now = function () {
    if (this.target === null) return "#00000000";
    if (this.resting()) return hexOf(this.target);
    var b = toOklab(this.target);
    var lags = this.lags;
    function moved(i) { return f(b[i] + lags[i].value); }
    return hexOf(toSrgb(oklab(moved(0), moved(1), moved(2), moved(3))));
};

function colorNow(node, key) {
    var color = node.colors[key];
    return color ? color.now() : null;
}

var TOKEN = /\{(until|since):(\d+):(\w+)\}/g;

function filled(text, wallMs) {
    if (text.indexOf("{") < 0) return text;
    return text.replace(TOKEN, function (match, way, at, format) {
        var left = Math.floor(Math.max(way === "until" ? Number(at) - wallMs : wallMs - Number(at), 0) / 1000);
        function two(x) { return (x < 10 ? "0" : "") + x; }
        if (format === "ms") return Math.floor(left / 60) + ":" + two(left % 60);
        if (format === "hm") return Math.floor(left / 3600) + ":" + two(Math.floor(left % 3600 / 60));
        return String(Math.floor((left + 86399) / 86400));
    });
}

/** Milliseconds until `text` reads differently, or null. */
function nextTickMs(text, wallMs) {
    var tick = null;
    text.replace(TOKEN, function (match, way, sent, format) {
        var at = Number(sent);
        var unit = format === "ms" ? 1000 : 60000;
        var next = null;
        if (way !== "until") next = wallMs < at ? at - wallMs + unit : unit - (wallMs - at) % unit;
        else if (at > wallMs) next = (at - wallMs) % unit + 1;
        tick = soonest(tick, next);
        return match;
    });
    return tick;
}

function LiveText() {
    this.text = "";
    this.before = null;
    this.face = "strong";
    this.turn = new Lag();
}

LiveText.prototype.progress = function () { return f(1 - this.turn.value); };

LiveText.prototype.aim = function (next, face, animate) {
    this.face = face;
    if (next === this.text) return;
    if (animate && this.text !== "") {
        this.before = this.text;
        this.turn.add(f(1 - this.turn.value));
    }
    this.text = next;
};

LiveText.prototype.step = function (dt) {
    this.turn.step(dt, TONE_SPRING, 0.004);
    if (this.turn.resting()) this.before = null;
    return !this.turn.resting();
};

// Width, weight and roundness per face, as in SceneText.kt.
var FACES = {
    body: [100, 500, 0],
    strong: [100, 700, 0],
    hero: [100, 800, 100],
    tall: [50, 800, 100],
    wide: [140, 800, 100],
    light: [100, 300, 0],
    mono: [100, 600, 0]
};

var FONT_UNITS = 100000;
var CAP = f(0.7);
var ROLL = f(0.42);
var CYRILLIC = /[\u0400-\u04FF]/;

var TABULAR = "-tabular";

function isRunning(text) { return text.search(TOKEN) >= 0; }

function fontOf(text, face, tabular) {
    if (face === "icon") return face;
    var font = face !== "mono" && CYRILLIC.test(text) ? face + "-cyrillic" : face;
    return tabular && face !== "mono" ? font + TABULAR : font;
}

function iconWidth(name) {
    var known = name.indexOf(" ") < 0 && (" " + Fonts.FONTS.icon.names).indexOf(" " + name + " ") >= 0;
    return Fonts.FONTS.icon.width * (known ? 1 : name.length);
}

// Google Sans raises a colon that stands between digits, and the raised one kerns with neither.
function raisedColon(text, i) {
    return text.charAt(i) === ":" && DIGIT.test(text.charAt(i - 1)) && DIGIT.test(text.charAt(i + 1));
}

var DIGIT = /[0-9]/;

function offsetOf(font, text, count) {
    if (font === "icon") {
        var name = text.replace(/ +$/, "");
        return count === 0 ? 0 : iconWidth(name) * Math.min(count / name.length, 1);
    }
    var tabular = font.endsWith(TABULAR);
    var table = Fonts.FONTS[tabular ? font.slice(0, -TABULAR.length) : font];
    if (table.every) return table.every * count;
    function kern(i) {
        if (i + 1 >= text.length || raisedColon(text, i) || raisedColon(text, i + 1)) return 0;
        var tabbed = tabular && (table.tab[text.charAt(i)] !== undefined || table.tab[text.charAt(i + 1)] !== undefined);
        return tabbed ? 0 : table.kern[text.substr(i, 2)] || 0;
    }
    function advance(i) {
        var fixed = tabular ? table.tab[text.charAt(i)] : undefined;
        var at = table.chars.indexOf(text.charAt(i));
        return fixed !== undefined ? fixed : at < 0 ? FONT_UNITS : table.adv[at];
    }
    var sum = 0;
    for (var i = 0; i < count; i++) {
        if (i === count - 1 && i + 1 < text.length && table.joined.indexOf(" " + text.substr(i, 2) + " ") >= 0) return sum + (advance(i) + kern(i) + advance(i + 1) + kern(i + 1)) / 2;
        sum += advance(i) + kern(i);
    }
    return sum;
}

/** What the pair adds to the two advances, per unit of size. */
function kernOf(font, pair) {
    return (offsetOf(font, pair, 2) - offsetOf(font, pair.charAt(0), 1) - offsetOf(font, pair.charAt(1), 1)) / FONT_UNITS;
}

function rasterSize(size) { return Math.floor(f(size) * 64) / 64; }

function widthOf(font, text) {
    var shown = text.replace(/ +$/, "");
    return offsetOf(font, shown, shown.length) / FONT_UNITS;
}

function knownFace(face) {
    return has(Fonts.FONTS, face) && face.indexOf("-") < 0 ? face : "strong";
}

function fitted(text, face, size, room, tabular) {
    var font = fontOf(text, face, tabular);
    var natural = widthOf(font, text) * size;
    return { text: text, face: face, font: font, tabular: tabular, size: room !== null && natural > room ? size * room / natural : size };
}

function spanOf(font, text, shell) {
    return shell ? shell(font, text.replace(/ +$/, "")) : widthOf(font, text);
}

function cornerOf(place, of) {
    var width = spanOf(of.font, of.text, of.shell) * rasterSize(of.size);
    var x = place.align === "center" ? -width / 2 : place.align === "end" ? -width : 0;
    if (place.icon) {
        var metrics = Fonts.FONTS.icon;
        var line = Math.round(of.size * metrics.height / FONT_UNITS);
        return { x: x, y: line / 2 - of.size * (metrics.height - metrics.baseline) / FONT_UNITS };
    }
    return { x: x, y: place.base === "top" ? of.size * CAP : place.base === "mid" ? of.size * CAP / 2 : 0 };
}

function turnRuns(old, next, place, progress, put) {
    var from = cornerOf(place, old), to = cornerOf(place, next);
    var shift = next.size * ROLL;
    var kept = old.text.length - next.text.length;
    function along(of, i) {
        var offset = of.shell ? of.shell(of.font, of.text.slice(0, i)) * FONT_UNITS : offsetOf(of.font, of.text, i);
        return offset * rasterSize(of.size) / FONT_UNITS;
    }
    function glyph(of, i, x, y, alpha) {
        var char = of.text.charAt(i);
        put({ text: char, font: fontOf(char, of.face, of.tabular), size: of.size }, x, y, alpha);
    }
    for (var i = 0; i < next.text.length; i++) {
        var end = to.x + along(next, i);
        if (old.text.charAt(i + kept) === next.text.charAt(i)) {
            var start = from.x + along(old, i + kept);
            glyph(next, i, start + (end - start) * progress, to.y, 1);
        } else {
            glyph(next, i, end, to.y + shift * (1 - progress), clamp(progress * 1.6 - 0.6, 0, 1));
        }
    }
    for (var j = 0; j < old.text.length; j++) {
        if (next.text.charAt(j - kept) === old.text.charAt(j)) continue;
        glyph(old, j, from.x + along(old, j), from.y - shift * progress, clamp(1 - progress * 1.8, 0, 1));
    }
}

// Twins of LINE_PITCH in SceneText.kt and of the line breaking Skia does for it.
var LINE_PITCH = f(20 / 14);
var ELLIPSIS = "\u2026";
var BREAKS = /[^ \-\u3000-\u9fff]*(?:-|[\u3000-\u9fff])? *|./g;

/** `text` in at most `lines` lines of `room`, broken between words where they fit. The last one ends with an ellipsis when text is left. */
function brokenLines(text, width, room, lines, joint) {
    var out = [];
    var paragraphs = text.split("\n");
    function fits(line, loose) { return room === null || width(line) + (loose || 0) <= room; }
    // Skia shapes the ellipsis apart from the line it ends, so the two never kern.
    function apart(head) { return -joint(head.slice(-1) + ELLIPSIS); }
    function headOf(chars, tail) {
        var count = chars.length;
        for (; count > 0; count--) {
            var head = chars.slice(0, count).join("");
            if (fits(head + tail, tail === ELLIPSIS ? apart(head) : 0)) break;
        }
        return count;
    }
    for (var p = 0; p < paragraphs.length; p++) {
        var rest = paragraphs[p];
        do {
            var last = out.length === lines - 1;
            if (last) {
                if (p === paragraphs.length - 1 && fits(rest)) out.push(rest);
                else {
                    var chars = Array.from(rest);
                    out.push(chars.slice(0, headOf(chars, ELLIPSIS)).join("") + ELLIPSIS);
                }
                return out;
            }
            var line = "";
            var words = rest.match(BREAKS) || [];
            for (var w = 0; w < words.length && words[w] !== "" && fits(line + words[w]); w++) line += words[w];
            if (line === "" && rest !== "") {
                var letters = Array.from(rest);
                line = letters.slice(0, Math.max(headOf(letters, ""), 1)).join("");
            }
            out.push(line);
            rest = rest.slice(line.length);
        } while (rest !== "");
    }
    return out;
}

/** The share of its size at which `text` is no wider in the shell's font than in the app. */
function shellFit(font, text, shell) {
    var own = spanOf(font, text, shell), app = widthOf(font, text);
    return own > app && app > 0 ? app / own : 1;
}

/**
 * The horizontal scale that gives a run Qt shapes `drawn` wide the `width` the app measured. A run far short of it has a
 * glyph the app's tables lack, which a stretch would distort.
 */
function stretchOf(width, drawn) {
    if (!(drawn > 0)) return 1;
    var stretch = width / drawn;
    return stretch < 1.01 ? stretch : 1;
}

/** The lines of a text that keeps its size, placed from the corner of its box: `x` and the baseline `y` of each. */
function boxed(text, face, size, room, lines, pitch, place, shell, tabular) {
    var font = fontOf(text, face, tabular);
    function width(line) { return widthOf(font, line) * rasterSize(size); }
    var limit = room === null ? null : Math.max(Math.ceil(room), 0);
    var broken = brokenLines(text, width, limit, lines, function (pair) { return kernOf(font, pair) * rasterSize(size); });
    var box = limit === null ? Math.ceil(Math.max.apply(null, broken.map(width))) : limit;
    var drawn = size * Math.min.apply(null, broken.map(function (line) { return shellFit(font, line, shell); }));
    var left = place.align === "center" ? -box / 2 : place.align === "end" ? -box : 0;
    var top = place.base === "top" ? drawn * CAP : place.base === "mid" ? drawn * CAP / 2 : 0;
    return broken.map(function (line, i) {
        var spare = box - spanOf(font, line, shell) * rasterSize(drawn);
        var x = left + (place.align === "center" ? spare / 2 : place.align === "end" ? spare : 0);
        return { text: line.replace(/ +$/, ""), font: font, size: drawn, x: x, y: top + i * pitch };
    });
}

/**
 * The runs of a text. `measure(font, text)`, given when the shell has a font of its own, is the width of `text` in it
 * per unit of size: a text wider than in the app is drawn smaller, down to the width it has in the app.
 */
function textData(node, unit, time, measure) {
    var live = node.text;
    if (live === null) return [];
    var size = numOf(node, "size", 16, time) * unit;
    var goal = (node.nums.size ? valueAt(node.nums.size.target, time) : 16) * unit;
    var room = node.nums.maxW ? node.nums.maxW.now(time) * unit : null;
    var face = knownFace(live.face);
    var icon = node.kind === "icon";
    var place = { align: node.words.align || (icon ? "center" : "start"), base: node.words.base || (icon ? "mid" : "base"), icon: icon };
    var shell = face === "icon" ? null : measure || null;
    function laid(text) {
        var of = fitted(filled(text, time.wallMs), face, goal, room, !icon && isRunning(text));
        if (!shell) return of;
        of.size *= shellFit(of.font, of.text, shell);
        of.shell = shell;
        return of;
    }
    var next = laid(live.text);
    var k = size / goal;
    var runs = [];
    function put(run, x, y, alpha) {
        runs.push({ text: run.text, font: run.font, x: x * k, y: y * k, size: run.size * k, width: spanOf(run.font, run.text, shell) * rasterSize(run.size) * k, alpha: alpha });
    }
    if (node.lines > 0 && !icon) {
        var progress = clamp(live.progress(), 0, 1);
        var roll = goal * ROLL;
        var pitch = node.lineHeight ? node.lineHeight * unit : goal * LINE_PITCH;
        function lay(text, rise, alpha) {
            boxed(filled(text, time.wallMs), face, goal, room, node.lines, pitch, place, shell, isRunning(text)).forEach(function (line) { put(line, line.x, line.y + rise, alpha); });
        }
        if (live.before === null) {
            lay(live.text, 0, 1);
        } else {
            lay(live.before, -roll * progress, clamp(1 - progress * 1.8, 0, 1));
            lay(live.text, roll * (1 - progress), clamp(progress * 1.6 - 0.6, 0, 1));
        }
    } else if (live.before === null) {
        var at = cornerOf(place, next);
        put(next, at.x, at.y, 1);
    } else {
        turnRuns(laid(live.before), next, place, clamp(live.progress(), 0, 1), put);
    }
    return runs;
}

function PictureLayer(file, drawn) {
    this.file = file;
    this.drawn = drawn;
    this.coming = new Lag();
}

PictureLayer.prototype.shown = function () { return clamp(f(1 + this.coming.value), 0, 1); };

function LivePicture() {
    this.layers = [];
    this.met = false;
}

LivePicture.prototype.aim = function (file, drawn, animate) {
    var fades = animate && this.met;
    this.met = true;
    var top = this.layers[this.layers.length - 1];
    if (top && top.file === file && top.drawn === drawn) return false;
    if (!fades) this.layers = [];
    if (!drawn && this.layers.length === 0) return false;
    var layer = new PictureLayer(file, drawn);
    if (fades) layer.coming.add(-1);
    this.layers.push(layer);
    return fades;
};

LivePicture.prototype.step = function (dt) {
    this.layers.forEach(function (layer) { layer.coming.step(dt, TONE_SPRING, 0.002); });
    var covering = this.layers.reduce(function (last, layer, i) { return layer.coming.resting() ? i : last; }, -1);
    if (covering > 0) this.layers.splice(0, covering);
    var first = this.layers[0];
    if (first && !first.drawn && first.coming.resting()) this.layers.shift();
    return this.layers.some(function (layer) { return !layer.coming.resting(); });
};

/** The loaded layers from the bottom, each with the alpha to draw it at. */
LivePicture.prototype.seen = function () {
    var layers = this.layers;
    return layers.map(function (layer, i) {
        var alpha = layers.slice(i + 1).reduce(function (left, above) {
            return above.drawn ? left : f(left * f(1 - above.shown()));
        }, layer.shown());
        return { file: layer.file, alpha: layer.drawn ? alpha : 0 };
    }).filter(function (layer, i) { return layers[i].drawn; });
};

function pictureData(node, unit, time) {
    if (node.picture === null) return null;
    var width = numOf(node, "w", 40, time);
    return {
        width: width * unit,
        height: numOf(node, "h", width, time) * unit,
        saturation: clamp(numOf(node, "saturation", 1, time), 0, 1),
        layers: node.picture.seen()
    };
}

function LiveNode(id, kind, enters) {
    this.id = id;
    this.kind = kind;
    this.nums = {};
    this.lists = {};
    this.words = {};
    this.colors = {};
    this.children = [];
    this.clip = null;
    this.points = null;
    this.drawing = kind === "path" ? new LiveDrawing() : null;
    this.goo = null;
    this.text = null;
    this.file = null;
    this.picture = null;
    this.lines = 0;
    this.lineHeight = 0;
    this.kick = 0;
    this.arrival = new Lag();
    if (enters) this.arrival.add(-1);
    this.leaves = false;
    this.waits = 0;
    this.changes = 0;
    this.restedIn = 0;
    this.view = null;
    this.viewSource = null;
}

function presence(node) {
    return Math.min(Math.max((node.leaves ? 0 : 1) + node.arrival.value, 0), 1);
}

function enterScale(node) {
    if (node.kind === "text" || node.kind === "goo" || node.kind === "liquid") return 1;
    return ENTER_SCALE + (1 - ENTER_SCALE) * ((node.leaves ? 0 : 1) + node.arrival.value);
}

function numOf(node, key, fallback, time) {
    var num = node.nums[key];
    return num ? num.now(time) : fallback;
}

function gone(node) { return node.leaves && node.arrival.resting(); }

function colorOr(node, key) { return colorNow(node, key) || "transparent"; }

function gradientData(node, unit, time) {
    if (!node.colors.fill2) return null;
    var w = numOf(node, "w", 40, time) * unit / 2;
    var h = numOf(node, "h", numOf(node, "w", 40, time), time) * unit / 2;
    var angle = numOf(node, "angle", 90, time) * Math.PI / 180;
    var x = Math.cos(angle) * w;
    var y = Math.sin(angle) * h;
    return { radial: node.words.gradient === "radial", radius: Math.max(w, h, 1), x1: -x, y1: -y, x2: x, y2: y,
        from: colorOr(node, "fill"), to: colorOr(node, "fill2") };
}

function discData(x, y, r) {
    var arc = "A" + r + " " + r + " 0 1 1 ";
    return "M" + (x - r) + " " + y + arc + (x + r) + " " + y + arc + (x - r) + " " + y + "Z";
}

function lineShapes(node, unit, time) {
    var line = lineData(node, unit, time);
    if (line === null) return [];
    var color = colorOr(node, "fill");
    if (line.width !== null) {
        var dot = dotOf(node, unit, line.width);
        return [dot === null ? { d: line.outline, stroke: color, width: line.width } : { d: discData(dot[0], dot[1], dot[2]), fill: color }];
    }
    var floor = node.nums.floor;
    var shade = floor && node.colors.fill2 ?
        { radial: false, x1: 0, y1: 0, x2: 0, y2: floor.now(time) * unit, from: color, to: colorOr(node, "fill2") } : null;
    return [{ d: line.outline, fill: color, gradient: shade }]
        .concat(line.discs.map(function (disc) { return { d: discData(disc[0], disc[1], disc[2]), fill: color }; }));
}

function shapesData(player, node, unit, reach) {
    var time = player.time;
    if (node.kind === "shape") {
        return [{ d: shapeData(node, unit, time), fill: colorOr(node, "fill"), gradient: gradientData(node, unit, time),
            stroke: colorOr(node, "stroke"), width: node.colors.stroke ? numOf(node, "width", 2, time) * unit : -1 }];
    }
    if (node.kind === "path")
        return [{ d: drawingData(node, unit), fill: colorOr(node, "fill"), kind: "path", frame: drawingFrame(node, unit, reach) }];
    if (node.kind === "goo" || node.kind === "liquid") {
        var layers = node.kind === "goo" ? gooData(player, node, unit) : liquidData(player, node, unit);
        return layers.map(function (layer) { return { d: layer.outline, fill: layer.color }; });
    }
    return node.kind === "line" ? lineShapes(node, unit, time) : [];
}

/** Everything the view of a node is made from: with an equal list the view is the same. */
function sourceOfView(player, node, unit, reach, measure, fields) {
    var time = player.time, text = node.text;
    return [
        player.epoch, node.changes, unit, reach, !!measure, !!fields, player.width(), player.height(),
        followsClock(node) ? time.seconds : null, spanning(node, time) ? time.wallMs : null,
        text === null ? null : filled(text.text, time.wallMs), text === null || text.before === null ? null : filled(text.before, time.wallMs)
    ];
}

/**
 * What to draw for a node. The object is the one given last while nothing in it changed, so it is not to be written to.
 * With `fields` the `goo` of the result, when not null, is drawn by goo.frag instead of `shapes`.
 */
function viewData(player, node, unit, reach, measure, fields) {
    var source = sourceOfView(player, node, unit, reach, measure, fields);
    if (node.view === null || source.some(function (part, i) { return part !== node.viewSource[i]; })) {
        node.view = freshView(player, node, unit, reach, measure, fields);
        node.viewSource = source;
    }
    return node.view;
}

function freshView(player, node, unit, reach, measure, fields) {
    var time = player.time;
    var clip = clipData(node, unit, time);
    var goo = fields ? gooField(player, node) : null;
    return {
        x: numOf(node, "x", 0, time) * unit,
        y: numOf(node, "y", 0, time) * unit,
        scale: numOf(node, "scale", 1, time) * enterScale(node),
        rotation: numOf(node, "rotate", 0, time),
        opacity: clamp(numOf(node, "alpha", 1, time) * presence(node), 0, 1),
        clip: clip,
        out: clip !== null && !!node.clip.words.out,
        clipKind: clip === null ? null : node.clip.kind,
        reach: clip === null ? 0 : reach,
        shapes: goo === null ? shapesData(player, node, unit, reach) : [],
        goo: goo,
        picture: pictureData(node, unit, time),
        runs: textData(node, unit, time, measure),
        ink: colorNow(node, "fill") || "#ff000000",
        children: node.children
    };
}

function any(map, test) { return Object.keys(map).some(function (key) { return test(map[key]); }); }

function looping(num) { return !!num.target.keys; }

function hasLoop(node) { return any(node.nums, looping) || any(node.lists, function (list) { return list.some(looping); }); }

/** Wider than loops(): a leaving node and the back wave of a liquid at speed 0 are still drawn by the clock. */
function followsClock(node) {
    return node.kind === "liquid" || node.kind === "goo" && !!node.nums.floor || hasLoop(node) || node.clip !== null && followsClock(node.clip);
}

function spanning(node, time) {
    function open(num) { return num.spanOpen(time); }
    return any(node.nums, open) || any(node.lists, function (list) { return list.some(open); }) || node.clip !== null && spanning(node.clip, time);
}

function loops(node) {
    if (node.leaves) return false;
    var speed = node.nums.speed;
    var waves = (node.kind === "liquid" || (node.kind === "goo" && !!node.nums.floor)) && !(speed && speed.target.value === 0);
    return waves || hasLoop(node) || (node.clip !== null && loops(node.clip)) || node.children.some(loops);
}

function soonest(a, b) { return a === null ? b : b === null ? a : Math.min(a, b); }

function tickOf(node, time) {
    if (node.leaves) return null;
    var tick = any(node.nums, function (num) { return num.spanOpen(time); }) ? SPAN_TICK_MS : null;
    if (node.text !== null) tick = soonest(tick, nextTickMs(node.text.text, time.wallMs));
    if (node.clip !== null) tick = soonest(tick, tickOf(node.clip, time));
    node.children.forEach(function (child) { tick = soonest(tick, tickOf(child, time)); });
    return tick;
}

function takeNums(live, node, animate, time) {
    Object.keys(live.nums).forEach(function (key) { if (!node.nums[key]) delete live.nums[key]; });
    Object.keys(node.nums).forEach(function (key) {
        var value = node.nums[key];
        var known = live.nums[key];
        if (!known) {
            live.nums[key] = new LiveNum(value);
            return;
        }
        if (animate && live.kind === "liquid" && key === "level") {
            var moved = f(Math.abs(f(known.now(time) - valueAt(value, time))));
            live.kick = Math.min(f(live.kick + f(moved * KICK_PER_UNIT)), MAX_KICK);
        }
        known.aim(value, time, animate);
    });
}

function takeLists(live, node, animate, time) {
    Object.keys(node.lists).forEach(function (key) {
        var known = live.lists[key] || [];
        live.lists[key] = node.lists[key].map(function (value, i) {
            if (!known[i]) return new LiveNum(value);
            known[i].aim(value, time, animate);
            return known[i];
        });
    });
}

function takeColors(player, live, node, animate) {
    COLOR_KEYS.forEach(function (key) {
        var spec = node.words[key];
        if (!spec) {
            delete live.colors[key];
            return;
        }
        live.colors[key] = live.colors[key] || new LiveColor();
        live.colors[key].aim(spec, player.palette, animate);
    });
}

function takeOutline(live, node, animate) {
    if (live.kind === "shape") {
        var next = Outlines.outlinePoints(node.words.shape || "circle");
        if (live.points === null) live.points = new LivePoints(next);
        else live.points.aim(next, animate);
    }
    // Under two points the node keeps the line it had.
    if (live.kind === "line" && node.points && node.points.length >= 4) {
        var line = Outlines.linePoints(node.points, node.words.smooth !== "false");
        if (live.points === null) live.points = new LivePoints(line);
        else live.points.aim(line, animate);
    }
    if (live.drawing !== null) live.drawing.aim(node.words.d || "", animate);
}

function take(player, live, node, animate) {
    live.words = node.words;
    live.file = node.file;
    live.lines = node.lines || 0;
    live.lineHeight = node.lineHeight || 0;
    var delay = node.nums.delay;
    var held = !player.resized && (animate || presence(live) < 1) && delay && delay.value !== undefined;
    live.waits = held ? f(delay.value / 1000) : 0;
    takeNums(live, node, animate, player.time);
    takeLists(live, node, animate, player.time);
    takeColors(player, live, node, animate);
    takeOutline(live, node, animate);
    if (live.kind === "text" || live.kind === "icon") {
        live.text = live.text || new LiveText();
        live.text.aim(node.words.text || "", node.words.face || "strong", animate);
    }
}

function retarget(player, live, node, animate) {
    take(player, live, node, animate);
    live.children = merge(player, live.children, node.children, animate);
    if (node.clip === null) {
        live.clip = null;
    } else {
        live.clip = live.clip || new LiveNode(node.clip.id, node.clip.kind, false);
        take(player, live.clip, node.clip, animate);
    }
}

function stay(node) {
    if (!node.leaves) return;
    node.leaves = false;
    node.arrival.add(-1);
}

function leave(node) {
    if (node.leaves) return;
    node.leaves = true;
    node.arrival.add(1);
}

function merge(player, before, nodes, animate) {
    var byId = Object.create(null);
    before.forEach(function (old) { byId[old.id] = old; });
    var next = nodes.map(function (node) {
        var known = byId[node.id];
        if (known && known.kind === node.kind) delete byId[node.id];
        else known = null;
        if (known) stay(known);
        var live = known || new LiveNode(node.id, node.kind, animate);
        retarget(player, live, node, animate && known !== null);
        return live;
    });
    if (!animate) return next;
    var left = before.filter(function (old) { return next.indexOf(old) < 0; });
    left.forEach(leave);
    return left.concat(next);
}

function stepNums(node, dt) {
    var busy = false;
    Object.keys(node.nums).forEach(function (key) {
        var lag = node.nums[key].lag;
        lag.step(dt, CALM[key] ? TONE_SPRING : SHAPE_SPRING, FINE[key] ? 0.001 : 0.02);
        if (!lag.resting()) busy = true;
    });
    Object.keys(node.lists).forEach(function (key) {
        node.lists[key].forEach(function (num) {
            num.lag.step(dt, SHAPE_SPRING, 0.005);
            if (!num.lag.resting()) busy = true;
        });
    });
    return busy;
}

function without(nodes, out) { return nodes.some(out) ? nodes.filter(function (node) { return !out(node); }) : nodes; }

function stepNode(node, dt, epoch) {
    var left = dt;
    if (node.waits > 0) {
        node.waits = f(node.waits - dt);
        if (node.waits > 0) return true;
        left = -node.waits;
    }
    if (node.restedIn !== epoch) node.changes++;
    node.arrival.step(left, node.leaves ? TONE_SPRING : SHAPE_SPRING, 0.002);
    node.kick = node.kick < f(0.05) ? 0 : f(node.kick * f(1 - f(KICK_DECAY * left)));
    var busy = !node.arrival.resting() || node.kick > 0;
    if (stepNums(node, left)) busy = true;
    Object.keys(node.colors).forEach(function (key) {
        node.colors[key].step(left);
        if (!node.colors[key].resting()) busy = true;
    });
    [node.points, node.drawing === null ? null : node.drawing.points].forEach(function (points) {
        if (points === null) return;
        points.step(left, SHAPE_SPRING);
        if (!points.resting) busy = true;
    });
    if (node.picture !== null && node.picture.step(left)) busy = true;
    if (node.text !== null && node.text.step(left)) busy = true;
    if (node.clip !== null && stepNode(node.clip, left, epoch)) busy = true;
    node.restedIn = busy ? 0 : epoch;
    node.children.forEach(function (child) { if (stepNode(child, left, epoch)) busy = true; });
    var stayed = without(node.children, gone);
    if (stayed !== node.children) node.changes++;
    node.children = stayed;
    return busy || node.leaves;
}

function Player() {
    this.time = { seconds: 0, wallMs: 0 };
    this.rate = 0;
    this.epoch = 0;
    this.pictures = Object.create(null);
    this.paint(null, false);
    this.forget();
}

Player.prototype.forget = function () {
    this.shown = false;
    this.settling = false;
    this.resized = false;
    this.roots = [];
    this.plate = new LiveColor();
    this.wide = 1;
    this.high = 1;
    this.spanX = new Lag();
    this.spanY = new Lag();
};

/** Takes the palette and the style of the shell, see paletteOf. The next show() moves the colours to them. */
Player.prototype.paint = function (given, dark, style) {
    this.palette = paletteOf(given, dark, style);
};

/** Takes `scene`, the `scene` object of a tile of the local API. */
Player.prototype.show = function (scene, wallMs, animate) {
    this.epoch++;
    if (!readable(scene)) {
        this.forget();
        return false;
    }
    this.time.wallMs = wallMs;
    if (animate === false) this.forget();
    var width = f(scene.width), height = f(scene.height);
    this.resized = this.shown && (this.wide !== width || this.high !== height);
    if (this.shown) {
        this.spanX.add(f(this.wide - width));
        this.spanY.add(f(this.high - height));
    }
    this.wide = width;
    this.high = height;
    this.plate.aim(scene.plate, this.palette, this.shown);
    this.roots = merge(this, this.roots, readNodes(scene.nodes), this.shown);
    this.settling = this.shown;
    this.shown = true;
    return true;
};

/** Call after show() and when a picture loads. `loaded` maps a file to whether it can be drawn; one still loading is absent. */
Player.prototype.hang = function (loaded, animate) {
    this.epoch++;
    var player = this, before = this.pictures, held = Object.create(null);
    function walk(node, path) {
        if (node.kind === "picture") {
            var picture = held[path] || before[path] || new LivePicture();
            held[path] = picture;
            node.picture = picture;
            if (node.file !== null && !has(loaded, node.file)) picture.met = true;
            else if (picture.aim(node.file, node.file !== null && loaded[node.file], animate)) player.settling = true;
        }
        node.children.forEach(function (child) { walk(child, path + "/" + child.id); });
    }
    this.roots.forEach(function (node) { walk(node, node.id); });
    this.pictures = held;
};

/** `dt` in seconds. The clock of loops eases to a stop while not `awake`. */
Player.prototype.step = function (dt, awake, wallMs) {
    var d = f(dt);
    this.time.wallMs = wallMs;
    if (awake) {
        this.rate = Math.min(1, f(this.rate + f(d / CLOCK_EASE_S)));
    } else {
        var slower = f(this.rate - f(f(this.rate * d) * 2));
        this.rate = slower < CLOCK_REST ? 0 : slower;
    }
    this.time.seconds = f(this.time.seconds + f(d * this.rate));
    this.spanX.step(d, SHAPE_SPRING, 0.05);
    this.spanY.step(d, SHAPE_SPRING, 0.05);
    this.plate.step(d);
    var busy = !this.plate.resting() || !this.spanX.resting() || !this.spanY.resting();
    var epoch = this.epoch;
    this.roots.forEach(function (node) { if (stepNode(node, d, epoch)) busy = true; });
    this.roots = without(this.roots, gone);
    this.settling = busy;
};

Player.prototype.plateColor = function () { return this.plate.now(); };
Player.prototype.width = function () { return this.wide + this.spanX.value; };
Player.prototype.height = function () { return this.high + this.spanY.value; };
Player.prototype.loops = function () { return this.roots.some(loops); };
Player.prototype.clockTurns = function () { return this.rate > 0; };
Player.prototype.lives = function (awake) { return this.loops() && (awake || this.clockTurns()); };

Player.prototype.due = function (awake) {
    if (this.settling) return 0;
    if (this.lives(awake)) return LIVING_MS;
    var tick = this.tickMs();
    return tick === null ? null : Math.max(tick, 1);
};

/** How often a tile at rest has to be drawn again, or null. */
Player.prototype.tickMs = function () {
    var time = this.time;
    return this.roots.reduce(function (tick, node) { return soonest(tick, tickOf(node, time)); }, null);
};

function createPlayer() {
    return new Player();
}

var GLYPH = f(0.8);

function readable(scene) {
    return (scene.version || 1) <= VERSION;
}

/** The side of `scene` that is drawn: `scene` itself, or its back at the same size. */
function sideOf(scene, turned) {
    var back = turned && scene.back;
    return back ? { version: scene.version, width: scene.width, height: scene.height, plate: back.plate, nodes: back.nodes } : scene;
}

function restOf(num) {
    if (num.value !== undefined) return num.value;
    return num.keys ? num.keys[0] : num.to;
}

function restNum(node, key, fallback) {
    return node.nums[key] ? restOf(node.nums[key]) : fallback;
}

function boxOf(left, top, right, bottom) {
    return { left: left, top: top, right: right, bottom: bottom };
}

function around(points) {
    if (points.length === 0) return boxOf(0, 0, 0, 0);
    var box = boxOf(Infinity, Infinity, -Infinity, -Infinity);
    for (var i = 0; i + 1 < points.length; i += 2) {
        box.left = Math.min(box.left, points[i]);
        box.right = Math.max(box.right, points[i]);
        box.top = Math.min(box.top, points[i + 1]);
        box.bottom = Math.max(box.bottom, points[i + 1]);
    }
    return box;
}

function unionOf(boxes) {
    if (boxes.length === 0) return null;
    return boxes.reduce(function (a, b) {
        return boxOf(Math.min(a.left, b.left), Math.min(a.top, b.top), Math.max(a.right, b.right), Math.max(a.bottom, b.bottom));
    });
}

function mapped(box, at) {
    return around([].concat(at(box.left, box.top), at(box.right, box.top), at(box.right, box.bottom), at(box.left, box.bottom)));
}

function placed(node, parent) {
    var x = restNum(node, "x", 0), y = restNum(node, "y", 0), scale = restNum(node, "scale", 1);
    var turn = restNum(node, "rotate", 0) * Math.PI / 180;
    var cos = Math.cos(turn) * scale, sin = Math.sin(turn) * scale;
    return function (px, py) { return parent(x + px * cos - py * sin, y + px * sin + py * cos); };
}

function textBox(node, wallMs) {
    var shown = filled(node.words.text || "", wallMs);
    if (shown.trim() === "") return null;
    var asked = restNum(node, "size", 16);
    var font = fontOf(shown, knownFace(node.words.face || "strong"));
    var natural = widthOf(font, shown.split("\n")[0]) * asked;
    var room = restNum(node, "maxW", null);
    var over = room !== null && natural > room;
    var lines = node.lines || 0;
    var size = over && lines === 0 ? asked * room / natural : asked;
    var below = over && lines > 1 ? (node.lineHeight || size * LINE_PITCH) * (lines - 1) : 0;
    var width = over ? room : natural;
    var left = node.words.align === "center" ? -width / 2 : node.words.align === "end" ? -width : 0;
    var top = node.words.base === "top" ? 0 : node.words.base === "mid" ? -size * CAP / 2 : -size * CAP;
    return boxOf(left, top, left + width, top + size * CAP + below);
}

function shapeBox(node) {
    var w = restNum(node, "w", 40), h = restNum(node, "h", w);
    var parts = (node.words.shape || "").split(":");
    var ratio = parts[0] === "round" && Number(parts[1]) > 0 ? Number(parts[1]) : 1;
    var halfW = w / 2 * Math.min(ratio, 1), halfH = h / 2 * Math.min(1 / ratio, 1);
    return boxOf(-halfW, -halfH, halfW, halfH);
}

function lineBox(node) {
    var points = (node.points || []).slice(0, Math.floor((node.points || []).length / 2) * 2);
    if (points.length < 4) return null;
    var box = around(points);
    var floor = restNum(node, "floor", null);
    if (floor !== null) return boxOf(box.left, Math.min(box.top, floor), box.right, Math.max(box.bottom, floor));
    var first = restNum(node, "width", 4);
    var half = Math.max(first, restNum(node, "width2", first)) / 2;
    return boxOf(box.left - half, box.top - half, box.right + half, box.bottom + half);
}

function gooBox(node, scene) {
    var blobs = (node.lists.blobs || []).map(restOf);
    var boxes = [];
    for (var i = 0; i + 2 < blobs.length; i += 3) {
        var x = blobs[i], y = blobs[i + 1], r = blobs[i + 2];
        boxes.push(boxOf(x - r, y - r, x + r, y + r));
    }
    var floor = restNum(node, "floor", null);
    if (floor !== null) boxes.push(boxOf(0, floor, scene.width, scene.height));
    return unionOf(boxes);
}

/** The box of a node at rest in its own coordinates, or null. A group has none. */
function boundsOf(node, scene, wallMs) {
    switch (node.kind) {
    case "text":
        return textBox(node, wallMs);
    case "icon":
        var half = restNum(node, "size", 16) * GLYPH / 2;
        return boxOf(-half, -half, half, half);
    case "shape":
        return shapeBox(node);
    case "path":
        return node.words.d ? around(Outlines.pathSteps(node.words.d).points) : null;
    case "line":
        return lineBox(node);
    case "goo":
        return gooBox(node, scene);
    case "liquid":
        return boxOf(0, restNum(node, "level", scene.height / 2), scene.width, scene.height);
    case "picture":
        var width = restNum(node, "w", 40), height = restNum(node, "h", width);
        return boxOf(-width / 2, -height / 2, width / 2, height / 2);
    default:
        return null;
    }
}

/** The files the pictures of this side name, to load for hang(). */
function picturesOf(side) {
    function walk(files, node) {
        if (node.file !== null && files.indexOf(node.file) < 0) files.push(node.file);
        return node.children.reduce(walk, files);
    }
    return readable(side) ? readNodes(side.nodes).reduce(walk, []) : [];
}

/** The nodes of this side that take a tap, parents before what they hold, at rest and in scene units: `box` in the tile, `pivot` in the parent of the node. */
function tapTargets(scene, wallMs) {
    var found = [];
    function boxes(node, parent) {
        var at = placed(node, parent);
        if (node.kind === "group") return node.children.reduce(function (all, child) { return all.concat(boxes(child, at)); }, []);
        var box = boundsOf(node, scene, wallMs);
        return box === null ? [] : [mapped(box, at)];
    }
    function same(x, y) { return [x, y]; }
    function walk(nodes, parent) {
        nodes.forEach(function (node) {
            var whole = node.tap ? unionOf(boxes(node, parent)) : null;
            if (whole !== null) {
                var own = unionOf(boxes(node, same));
                var pivot = own === null ? { x: 0, y: 0 } : { x: (own.left + own.right) / 2, y: (own.top + own.bottom) / 2 };
                found.push({ id: node.id, tap: node.tap, box: whole, pivot: pivot });
            }
            walk(node.children, placed(node, parent));
        });
    }
    if (readable(scene)) walk(readNodes(scene.nodes), same);
    return found;
}

/** At least `least` on each side around the centre of `box`, moved to lie inside a tile of `width` by `height`. */
function hitBox(box, least, width, height) {
    var w = Math.min(Math.max(box.right - box.left, least), width);
    var h = Math.min(Math.max(box.bottom - box.top, least), height);
    var left = clamp((box.left + box.right) / 2 - w / 2, 0, width - w);
    var top = clamp((box.top + box.bottom) / 2 - h / 2, 0, height - h);
    return boxOf(left, top, left + w, top + h);
}

/** The target under `x`, `y` of a tile of `width` by `height` pixels, the last one over the others, or null. */
function targetAt(scene, targets, x, y, width, height, least) {
    var unit = Math.min(width / scene.width, height / scene.height);
    var originX = (width - scene.width * unit) / 2, originY = (height - scene.height * unit) / 2;
    for (var i = targets.length - 1; i >= 0; i--) {
        var box = targets[i].box;
        var area = hitBox(boxOf(box.left * unit + originX, box.top * unit + originY, box.right * unit + originX, box.bottom * unit + originY), least, width, height);
        if (x >= area.left && x < area.right && y >= area.top && y < area.bottom) return targets[i];
    }
    return null;
}

var LEAST_HIT = 48;
var DIP = 6;
var MAX_DIP = 0.1;

/** A press at `x`, `y` of a tile of `width` by `height` pixels: `{hit, dip}`, `hit` null for the whole tile; null when nothing takes a tap there. `dip` is the part to sink by. */
function aim(scene, targets, x, y, width, height) {
    var hit = targetAt(scene, targets, x, y, width, height, LEAST_HIT);
    if (hit === null && !scene.back && !scene.tap) return null;
    var wide = hit === null ? width : (hit.box.right - hit.box.left) * Math.min(width / scene.width, height / scene.height);
    return { hit: hit, dip: Math.min(DIP / wide, MAX_DIP) };
}

/** What a finished press does with `aimed` of aim(): `{kind}` is `send` with its `tap`, `turn` or `none`. */
function tapAction(scene, aimed) {
    if (aimed === null) return { kind: "none" };
    if (aimed.hit) return { kind: "send", tap: aimed.hit.tap };
    if (scene.back) return { kind: "turn" };
    return scene.tap ? { kind: "send", tap: scene.tap } : { kind: "none" };
}

/** Shows the side of `scene` that faces the user. `files` are to be loaded for player.hang(), `targets` are for aim(). */
function present(player, scene, turned, palette, dark, style, now, animate) {
    var side = sideOf(scene, turned);
    var wasShown = player.shown;
    player.paint(palette, dark, style);
    player.show(side, now, animate);
    return { files: picturesOf(side), targets: tapTargets(side, now), appeared: player.shown && !wasShown };
}

/** `wait` is player.due(), or null for a tile not seen; `forget` drops the time of the last frame. */
function schedule(player, seen, awake) {
    var wait = seen ? player.due(awake) : null;
    return { wait: wait, forget: wait === null || wait > 0 && !player.lives(awake) };
}

/** The seconds of a frame at `now` after one at `last`, both in ms; `last` 0 or null for the first. */
function dtOf(now, last) {
    return last ? Math.min(Math.max((now - last) / 1000, 0), 0.1) : 1 / 60;
}
