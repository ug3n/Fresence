import * as Shapes from "./shapes.mjs";

export { dataOf, linePoints, loopData, outlinePoints, pathSteps };

// Twin of SceneOutline.kt and of what Compose and Skia do for it: PathParser, the path iterator and the contour measure.

var f = Math.fround;

var OUTLINE_POINTS = 240;
var MAX_LOBES = 24;
var MIN_ASPECT = f(0.01);
var MEASURE_SCALE = 500;
var MEASURE_TOLERANCE = 0.5;
var MAX_T = 0x3fffffff;
var CACHE_SIZE = 200;
var PI = f(Math.PI);
var QUARTER_WEIGHT = f(Math.SQRT1_2);

var cache = Object.create(null);
var cached = 0;

/** `name` is a MaterialShapes name, `lobes:<count>:<depth>`, `round:<ratio>:<radius>` or an SVG path in the unit square. */
function outlinePoints(name) {
    var points = cache[name];
    if (points) return points;
    points = build(name);
    if (cached >= CACHE_SIZE) {
        cache = Object.create(null);
        cached = 0;
    }
    cache[name] = points;
    cached++;
    return points;
}

function build(name) {
    var parts = name.split(":");
    if (parts[0] === "lobes") return lobed(numberAt(parts, 1, 6), numberAt(parts, 2, f(0.16)));
    if (parts[0] === "round") return roundRect(clamp(numberAt(parts, 1, 1), MIN_ASPECT, f(1 / MIN_ASPECT)), numberAt(parts, 2, 0.25));
    var second = name.charAt(1);
    if (name.length > 1 && name.charAt(0) === "M" && second.toUpperCase() === second.toLowerCase()) {
        var steps = pathSteps(name);
        return measured(steps.types, steps.points) || named("circle");
    }
    return named(name.toLowerCase());
}

function named(name) {
    var hex = (Object.prototype.hasOwnProperty.call(Shapes.POINTS, name) ? Shapes.POINTS[name] : Shapes.POINTS.circle).join("");
    var bits = new Uint32Array(OUTLINE_POINTS * 2);
    for (var i = 0; i < bits.length; i++) bits[i] = parseInt(hex.substr(i * 8, 8), 16);
    return new Float32Array(bits.buffer);
}

function numberAt(parts, index, fallback) {
    var text = (parts[index] || "").trim();
    if (!/^[+-]?([0-9]+(\.[0-9]*)?|\.[0-9]+)([eE][+-]?[0-9]+)?[fFdD]?$/.test(text)) return fallback;
    var value = f(parseFloat(text));
    return isFinite(value) ? value : fallback;
}

function clamp(x, low, high) { return Math.min(Math.max(x, low), high); }

function lobed(count, depth) {
    var whole = count < 0 ? Math.ceil(count) : Math.floor(count);
    var dip = whole < 2 ? 0 : clamp(depth, 0, f(0.6));
    var waves = Math.min(whole, MAX_LOBES);
    var points = new Float32Array(OUTLINE_POINTS * 2);
    for (var i = 0; i < OUTLINE_POINTS; i++) {
        var turn = f(f(f(2 * PI) * i) / OUTLINE_POINTS);
        var wave = f(0.5 - f(0.5 * f(Math.cos(f(turn * waves)))));
        var reach = f(0.5 * f(1 - f(dip * wave)));
        points[i * 2] = f(Math.sin(turn)) * reach;
        points[i * 2 + 1] = -f(Math.cos(turn)) * reach;
    }
    return points;
}

// The contour of a round rect as Skia adds it clockwise from its bottom left, which collapses to a rect or an oval at the ends.
function roundRect(aspect, radius) {
    var w = aspect >= 1 ? 1 : aspect;
    var h = aspect >= 1 ? f(1 / aspect) : 1;
    var r = clamp(radius, 0, f(Math.min(w, h) / 2));
    var l = f(0.5 - f(w / 2)), t = f(0.5 - f(h / 2)), right = f(0.5 + f(w / 2)), b = f(0.5 + f(h / 2));
    var types = [], points = [];
    function step(type, at) {
        types.push(type);
        points.push.apply(points, at);
    }
    var wide = f(right - l), high = f(b - t);
    var inLeft = f(l + r), inRight = f(right - r), inTop = f(t + r), inBottom = f(b - r);
    if (r === 0) {
        step("M", [l, b]);
        step("L", [l, t]);
        step("L", [right, t]);
        step("L", [right, b]);
    } else if (r >= f(wide / 2) && r >= f(high / 2)) {
        var x = f(f(l + right) / 2), y = f(f(t + b) / 2);
        step("M", [l, y]);
        step("K", [l, t, x, t]);
        step("K", [right, t, right, y]);
        step("K", [right, b, x, b]);
        step("K", [l, b, l, y]);
    } else {
        step("M", [l, inBottom]);
        step("L", [l, inTop]);
        step("K", [l, t, inLeft, t]);
        step("L", [inRight, t]);
        step("K", [right, t, right, inTop]);
        step("L", [right, inBottom]);
        step("K", [right, b, inRight, b]);
        step("L", [inLeft, b]);
        step("K", [l, b, l, inBottom]);
    }
    step("Z", []);
    return measured(types.join(""), points) || named("square");
}

function mid(a, b) { return [f(f(a[0] + b[0]) * 0.5), f(f(a[1] + b[1]) * 0.5)]; }

function far(a, b) { return Math.max(Math.abs(f(a[0] - b[0])), Math.abs(f(a[1] - b[1]))) > MEASURE_TOLERANCE; }

function between(a, b, t) { return [f(a[0] + f(f(b[0] - a[0]) * t)), f(a[1] + f(f(b[1] - a[1]) * t))]; }

function curveAt(pts, conic, t) {
    if (conic) {
        var u = 1 - t, w = QUARTER_WEIGHT;
        var a = u * u, b = 2 * u * t * w, c = t * t;
        return [f((a * pts[0][0] + b * pts[1][0] + c * pts[2][0]) / (a + b + c)), f((a * pts[0][1] + b * pts[1][1] + c * pts[2][1]) / (a + b + c))];
    }
    var rest = pts;
    while (rest.length > 1) {
        var next = [];
        for (var i = 0; i + 1 < rest.length; i++) next.push(between(rest[i], rest[i + 1], t));
        rest = next;
    }
    return rest[0];
}

function Contour(start) {
    this.start = start;
    this.pen = start;
    this.length = 0;
    this.segments = [];
}

Contour.prototype.chord = function (from, to, t, curve) {
    var dx = f(to[0] - from[0]), dy = f(to[1] - from[1]);
    var next = f(this.length + f(Math.sqrt(f(f(dx * dx) + f(dy * dy)))));
    if (next > this.length) {
        this.length = next;
        this.segments.push({ end: next, t: t, curve: curve });
    }
};

/** Adds the chords of a quadratic or a cubic, halved until flat enough. */
Contour.prototype.bezier = function (pts, low, high, curve) {
    var last = pts.length - 1;
    var curvy;
    if (pts.length === 3) {
        var dx = f(f(pts[1][0] * 0.5) - f(f(f(pts[0][0] + pts[2][0]) * 0.5) * 0.5));
        var dy = f(f(pts[1][1] * 0.5) - f(f(f(pts[0][1] + pts[2][1]) * 0.5) * 0.5));
        curvy = Math.max(Math.abs(dx), Math.abs(dy)) > MEASURE_TOLERANCE;
    } else {
        curvy = far(pts[1], between(pts[0], pts[3], f(1 / 3))) || far(pts[2], between(pts[0], pts[3], f(2 / 3)));
    }
    if (((high - low) >> 10) === 0 || !curvy) {
        this.chord(pts[0], pts[last], high / MAX_T, curve);
        return;
    }
    var left = [pts[0]], right = [pts[last]], rest = pts;
    while (rest.length > 1) {
        var next = [];
        for (var i = 0; i + 1 < rest.length; i++) next.push(mid(rest[i], rest[i + 1]));
        left.push(next[0]);
        right.unshift(next[next.length - 1]);
        rest = next;
    }
    var half = (low + high) >> 1;
    this.bezier(left, low, half, curve);
    this.bezier(right, half, high, curve);
};

Contour.prototype.conic = function (from, low, high, to, curve) {
    var half = (low + high) >> 1;
    var middle = curveAt(curve.pts, true, half / MAX_T);
    if (((high - low) >> 10) !== 0 && far(middle, mid(from, to))) {
        this.conic(from, low, half, middle, curve);
        this.conic(middle, half, high, to, curve);
    } else {
        this.chord(from, to, high / MAX_T, curve);
    }
};

Contour.prototype.add = function (type, pts) {
    var all = [this.pen].concat(pts);
    var end = all[all.length - 1];
    var curve = { pts: all, conic: type === "K" };
    if (type === "L") this.chord(this.pen, end, 1, curve);
    else if (curve.conic) this.conic(this.pen, 0, MAX_T, end, curve);
    else this.bezier(all, 0, MAX_T, curve);
    this.pen = end;
};

Contour.prototype.at = function (distance) {
    var low = 0, high = this.segments.length - 1;
    while (low < high) {
        var half = (low + high) >> 1;
        if (this.segments[half].end < distance) low = half + 1;
        else high = half;
    }
    var segment = this.segments[low];
    var before = low > 0 ? this.segments[low - 1] : null;
    var from = before ? before.end : 0;
    var start = before && before.curve === segment.curve ? before.t : 0;
    var t = f(start + f(f(f(segment.t - start) * f(distance - from)) / f(segment.end - from)));
    return curveAt(segment.curve.pts, segment.curve.conic, t);
};

/** The first contour of the path with a length, closed, or null. */
function contourOf(types, points) {
    var at = 0;
    var contour = null;
    function take() { at += 2; return [f(points[at - 2] * MEASURE_SCALE), f(points[at - 1] * MEASURE_SCALE)]; }
    function closed() {
        if (contour === null) return null;
        contour.add("L", [contour.start]);
        return contour.length > 0 ? contour : null;
    }
    for (var i = 0; i < types.length; i++) {
        var type = types[i];
        if (type === "M") {
            var done = closed();
            if (done) return done;
            contour = new Contour(take());
        } else if (type !== "Z") {
            var pts = [take()];
            if (type !== "L") pts.push(take());
            if (type === "C") pts.push(take());
            contour.add(type, pts);
        }
    }
    return closed();
}

// Skia flattens a path in the unit square to a handful of segments, so it is measured large.
function measured(types, points) {
    var contour = contourOf(types, points);
    if (contour === null) return null;
    var raw = new Float32Array(OUTLINE_POINTS * 2);
    for (var i = 0; i < OUTLINE_POINTS; i++) {
        var at = contour.at(f(f(contour.length * i) / OUTLINE_POINTS));
        raw[i * 2] = f(at[0] / MEASURE_SCALE) - 0.5;
        raw[i * 2 + 1] = f(at[1] / MEASURE_SCALE) - 0.5;
    }
    return fromTop(raw);
}

function fromTop(points) {
    var n = points.length / 2;
    var area = 0, top = 0, best = Infinity;
    for (var i = 0; i < n; i++) {
        var j = (i + 1) % n;
        area = f(area + f(f(points[i * 2] * points[j * 2 + 1]) - f(points[j * 2] * points[i * 2 + 1])));
        var off = f(Math.abs(f(Math.atan2(points[i * 2], -points[i * 2 + 1]))) / PI);
        if (off < best) {
            best = off;
            top = i;
        }
    }
    var turn = area >= 0 ? 1 : -1;
    var out = new Float32Array(points.length);
    for (var k = 0; k < out.length; k++) {
        var from = ((top + turn * Math.floor(k / 2)) % n + n) % n;
        out[k] = points[from * 2 + k % 2];
    }
    return out;
}

var LINE_POINTS = 96;
var CURVE_STEPS = 12;
var FLAT = f(0.0001);

function linePoints(sent, smooth) {
    var points = Float32Array.from(sent);
    return smooth ? smoothLine(points, LINE_POINTS) : resample(points, LINE_POINTS);
}

/** `count` points evenly spaced along the open line through two or more `points`. */
function resample(points, count) {
    var n = points.length / 2;
    var lengths = new Float32Array(n);
    for (var i = 0; i + 1 < n; i++) {
        var dx = f(points[i * 2 + 2] - points[i * 2]), dy = f(points[i * 2 + 3] - points[i * 2 + 1]);
        lengths[i + 1] = lengths[i] + f(Math.sqrt(dx * dx + dy * dy));
    }
    var out = new Float32Array(count * 2);
    var at = 0;
    for (var k = 0; k < count; k++) {
        var want = f(f(lengths[n - 1] * k) / (count - 1));
        while (at < n - 2 && lengths[at + 1] < want) at++;
        var span = f(lengths[at + 1] - lengths[at]);
        var t = span <= 0 ? 0 : clamp(f(f(want - lengths[at]) / span), 0, 1);
        out[k * 2] = points[at * 2] + f(f(points[at * 2 + 2] - points[at * 2]) * t);
        out[k * 2 + 1] = points[at * 2 + 1] + f(f(points[at * 2 + 3] - points[at * 2 + 1]) * t);
    }
    return out;
}

/** A curve through `points` that never overshoots between two of them, measured into `count`. */
function smoothLine(points, count) {
    var n = points.length / 2;
    if (n < 3) return resample(points, count);
    var grows = false, falls = false;
    for (var p = 0; p < n - 1; p++) {
        if (points[p * 2 + 2] > points[p * 2]) grows = true;
        if (points[p * 2 + 2] < points[p * 2]) falls = true;
    }
    if (grows && falls) return resample(bentLine(points), count);
    var secant = new Float32Array(n - 1);
    for (var j = 0; j < n - 1; j++) {
        var run = f(points[j * 2 + 2] - points[j * 2]);
        secant[j] = f(points[j * 2 + 3] - points[j * 2 + 1]) / (Math.abs(run) < FLAT ? FLAT : run);
    }
    var slope = new Float32Array(n);
    slope[0] = secant[0];
    slope[n - 1] = secant[n - 2];
    for (var m = 1; m < n - 1; m++) {
        slope[m] = f(secant[m - 1] * secant[m]) <= 0 ? 0 : 2 / f(f(1 / secant[m - 1]) + f(1 / secant[m]));
    }
    var dense = new Float32Array(((n - 1) * CURVE_STEPS + 1) * 2);
    var o = 0;
    for (var i = 0; i < n - 1; i++) {
        var x0 = points[i * 2], y0 = points[i * 2 + 1], y1 = points[i * 2 + 3];
        var dx = f(points[i * 2 + 2] - x0);
        for (var s = 0; s < CURVE_STEPS; s++) {
            var t = f(s / CURVE_STEPS);
            var t2 = f(t * t), t3 = f(t2 * t);
            var from = f(f(f(f(2 * t3) - f(3 * t2)) + 1) * y0);
            var leaving = f(f(f(f(t3 - f(2 * t2)) + t) * dx) * slope[i]);
            var to = f(f(f(-2 * t3) + f(3 * t2)) * y1);
            var arriving = f(f(f(t3 - t2) * dx) * slope[i + 1]);
            dense[o++] = x0 + f(dx * t);
            dense[o++] = f(f(from + leaving) + to) + arriving;
        }
    }
    dense[o++] = points[n * 2 - 2];
    dense[o] = points[n * 2 - 1];
    return resample(dense, count);
}

/** A line that turns back, a tail or a spiral, which has no one height for an x: centripetal Catmull-Rom through its points. */
function bentLine(points) {
    var kept = [], gaps = [];
    for (var i = 0; i < points.length / 2; i++) {
        var gap = i === 0 ? 1 : f(Math.hypot(f(points[i * 2] - points[i * 2 - 2]), f(points[i * 2 + 1] - points[i * 2 - 1])));
        if (gap > FLAT) kept.push([points[i * 2], points[i * 2 + 1]]);
    }
    for (var j = 0; j + 1 < kept.length; j++) {
        gaps.push(f(Math.sqrt(f(Math.hypot(f(kept[j + 1][0] - kept[j][0]), f(kept[j + 1][1] - kept[j][1]))))));
    }
    function over(from, axis) {
        return f(f(kept[from + 1][axis] - kept[from][axis]) / gaps[from]);
    }
    function speed(at, axis) {
        if (at === 0) return over(0, axis);
        if (at === kept.length - 1) return over(at - 1, axis);
        var across = f(f(kept[at + 1][axis] - kept[at - 1][axis]) / f(gaps[at - 1] + gaps[at]));
        return f(f(over(at - 1, axis) - across) + over(at, axis));
    }
    var bent = [];
    for (var k = 0; k < gaps.length; k++) {
        for (var s = 0; s < CURVE_STEPS; s++) {
            var t = f(s / CURVE_STEPS);
            var t2 = f(t * t), t3 = f(t2 * t);
            for (var axis = 0; axis < 2; axis++) {
                var from = f(f(f(f(2 * t3) - f(3 * t2)) + 1) * kept[k][axis]);
                var leaving = f(f(f(f(t3 - f(2 * t2)) + t) * gaps[k]) * speed(k, axis));
                var to = f(f(f(-2 * t3) + f(3 * t2)) * kept[k + 1][axis]);
                var arriving = f(f(f(t3 - t2) * gaps[k]) * speed(k + 1, axis));
                bent.push(f(f(f(from + leaving) + to) + arriving));
            }
        }
    }
    return new Float32Array(bent.concat(kept[kept.length - 1]));
}

var ARGUMENTS = { m: 2, l: 2, h: 1, v: 1, c: 6, s: 4, q: 4, t: 2, a: 7, z: 0 };

/** The commands of path data as [letter, numbers], or null for data with an unknown letter. */
function commandsOf(data) {
    var number = /-?([0-9]+(\.[0-9]*)?|\.[0-9]+)([eE][+-]?[0-9]+)?/y;
    var out = [];
    var i = 0;
    while (i < data.length) {
        var letter = data.charAt(i++);
        if (!/[a-df-zA-DF-Z]/.test(letter)) continue;
        var size = ARGUMENTS[letter.toLowerCase()];
        if (size === undefined) return null;
        if (size === 0) {
            out.push([letter, []]);
            continue;
        }
        var numbers = [];
        while (i < data.length) {
            while (i < data.length && data.charCodeAt(i) <= 32) i++;
            number.lastIndex = i;
            var found = number.exec(data);
            if (found === null) break;
            i = number.lastIndex;
            numbers.push(f(parseFloat(found[0])));
            while (data.charAt(i) === ",") i++;
        }
        for (var at = 0; at + size <= numbers.length; at += size) {
            var name = at > 0 && letter === "m" ? "l" : at > 0 && letter === "M" ? "L" : letter;
            out.push([name, numbers.slice(at, at + size)]);
        }
    }
    return out;
}

/** The steps of path data as the path iterator of the app gives them: `types` of M, L, Q, C and Z, and the points each adds. */
function pathSteps(data) {
    var types = [], points = [];
    var penX = 0, penY = 0, startX = 0, startY = 0;
    var x = 0, y = 0, ctrlX = 0, ctrlY = 0, firstX = 0, firstY = 0;
    var before = "z";

    function move(toX, toY) {
        types.push("M");
        points.push(toX, toY);
        penX = startX = toX;
        penY = startY = toY;
    }

    function add(type, at) {
        if (types.length === 0) move(0, 0);
        types.push(type);
        points.push.apply(points, at);
        penX = at[at.length - 2];
        penY = at[at.length - 1];
    }

    function close() {
        if (types.length === 0 || types[types.length - 1] === "Z") return;
        if (penX !== startX || penY !== startY) add("L", [startX, startY]);
        types.push("Z");
        penX = startX;
        penY = startY;
    }

    var commands = commandsOf(data);
    if (commands === null) return { types: "", points: [] };
    commands.forEach(function (command) {
        var letter = command[0].toLowerCase();
        var relative = command[0] === letter;
        var n = command[1];
        var baseX = relative ? penX : 0, baseY = relative ? penY : 0;
        var fromX = relative ? x : 0, fromY = relative ? y : 0;
        function atX(i) { return f(baseX + n[i]); }
        function atY(i) { return f(baseY + n[i]); }
        var smooth = (letter === "s" && /[cs]/.test(before)) || (letter === "t" && /[qt]/.test(before));
        var mirrorX = smooth ? f(f(2 * x) - ctrlX) : x, mirrorY = smooth ? f(f(2 * y) - ctrlY) : y;
        if (relative) {
            mirrorX = f(penX + (smooth ? f(x - ctrlX) : 0));
            mirrorY = f(penY + (smooth ? f(y - ctrlY) : 0));
        }
        if (letter === "z") {
            // Skia keeps one contour of a close that follows a close.
            var closedTwice = /ZM$/.test(types.join(""));
            if (!closedTwice) close();
            x = ctrlX = firstX;
            y = ctrlY = firstY;
            if (!closedTwice) move(x, y);
        } else if (letter === "m") {
            x = firstX = f(fromX + n[0]);
            y = firstY = f(fromY + n[1]);
            move(atX(0), atY(1));
        } else if (letter === "l") {
            x = f(fromX + n[0]);
            y = f(fromY + n[1]);
            add("L", [atX(0), atY(1)]);
        } else if (letter === "h") {
            x = f(fromX + n[0]);
            add("L", [atX(0), relative ? penY : y]);
        } else if (letter === "v") {
            y = f(fromY + n[0]);
            add("L", [relative ? penX : x, atY(0)]);
        } else if (letter === "c") {
            ctrlX = f(fromX + n[2]);
            ctrlY = f(fromY + n[3]);
            x = f(fromX + n[4]);
            y = f(fromY + n[5]);
            add("C", [atX(0), atY(1), atX(2), atY(3), atX(4), atY(5)]);
        } else if (letter === "s") {
            ctrlX = f(fromX + n[0]);
            ctrlY = f(fromY + n[1]);
            x = f(fromX + n[2]);
            y = f(fromY + n[3]);
            add("C", [mirrorX, mirrorY, atX(0), atY(1), atX(2), atY(3)]);
        } else if (letter === "q") {
            ctrlX = f(fromX + n[0]);
            ctrlY = f(fromY + n[1]);
            x = f(fromX + n[2]);
            y = f(fromY + n[3]);
            add("Q", [atX(0), atY(1), atX(2), atY(3)]);
        } else if (letter === "t") {
            ctrlX = relative ? f(x + (smooth ? f(x - ctrlX) : 0)) : mirrorX;
            ctrlY = relative ? f(y + (smooth ? f(y - ctrlY) : 0)) : mirrorY;
            x = f(fromX + n[0]);
            y = f(fromY + n[1]);
            add("Q", [mirrorX, mirrorY, atX(0), atY(1)]);
        } else {
            var endX = f(fromX + n[5]), endY = f(fromY + n[6]);
            arc(add, x, y, endX, endY, n[0], n[1], n[2], n[3] !== 0, n[4] !== 0);
            x = ctrlX = endX;
            y = ctrlY = endY;
        }
        before = letter;
    });
    if (types[types.length - 1] === "M") {
        types.pop();
        points.length -= 2;
    }
    return { types: types.join(""), points: points };
}

/** An SVG arc as cubics of at most an eighth of a turn each, as Compose draws it. */
function arc(add, x0, y0, x1, y1, a, b, degrees, large, positive) {
    var theta = degrees / 180 * Math.PI;
    var cos = Math.cos(theta), sin = Math.sin(theta);
    var x0p = (x0 * cos + y0 * sin) / a, y0p = (-x0 * sin + y0 * cos) / b;
    var x1p = (x1 * cos + y1 * sin) / a, y1p = (-x1 * sin + y1 * cos) / b;
    var dx = x0p - x1p, dy = y0p - y1p;
    var squared = dx * dx + dy * dy;
    if (!(squared > 0) || !isFinite(squared)) return;
    var disc = 1 / squared - 1 / 4;
    if (disc < 0) {
        var grow = f(Math.sqrt(squared) / 1.99999);
        arc(add, x0, y0, x1, y1, f(a * grow), f(b * grow), degrees, large, positive);
        return;
    }
    var s = Math.sqrt(disc);
    var side = large === positive ? -1 : 1;
    var cx = (x0p + x1p) / 2 + side * s * dy, cy = (y0p + y1p) / 2 - side * s * dx;
    var eta = Math.atan2(y0p - cy, x0p - cx);
    var sweep = Math.atan2(y1p - cy, x1p - cx) - eta;
    if (positive !== (sweep >= 0)) sweep += sweep > 0 ? -2 * Math.PI : 2 * Math.PI;
    var centreX = cx * a * cos - cy * b * sin, centreY = cx * a * sin + cy * b * cos;
    var count = Math.ceil(Math.abs(sweep * 4 / Math.PI));
    var each = sweep / count;
    var fromX = x0, fromY = y0;
    var slopeX = -a * cos * Math.sin(eta) - b * sin * Math.cos(eta);
    var slopeY = -a * sin * Math.sin(eta) + b * cos * Math.cos(eta);
    for (var i = 0; i < count; i++) {
        var next = eta + each;
        var sinNext = Math.sin(next), cosNext = Math.cos(next);
        var toX = centreX + a * cos * cosNext - b * sin * sinNext;
        var toY = centreY + a * sin * cosNext + b * cos * sinNext;
        var endX = -a * cos * sinNext - b * sin * cosNext;
        var endY = -a * sin * sinNext + b * cos * cosNext;
        var tan = Math.tan((next - eta) / 2);
        var alpha = Math.sin(next - eta) * (Math.sqrt(4 + 3 * tan * tan) - 1) / 3;
        add("C", [f(fromX + alpha * slopeX), f(fromY + alpha * slopeY), f(toX - alpha * endX), f(toY - alpha * endY), f(toX), f(toY)]);
        eta = next;
        fromX = toX;
        fromY = toY;
        slopeX = endX;
        slopeY = endY;
    }
}

function rounded(value) { return Math.round(value * 1000) / 1000; }

/** Path data for QML of steps as pathSteps gives them, scaled by `unit` and moved by `dx`, `dy`. */
function dataOf(types, points, unit, dx, dy) {
    var at = 0;
    var out = "";
    for (var i = 0; i < types.length; i++) {
        var type = types[i];
        var count = type === "C" ? 6 : type === "Q" ? 4 : type === "Z" ? 0 : 2;
        out += type;
        for (var k = 0; k < count; k++) out += (k ? " " : "") + rounded(points[at++] * unit + ((k % 2 ? dy : dx) || 0));
    }
    return out;
}

/** The part of a closed loop from `from` to `to` of its length, the whole of it closed. The loop is `w` by `h` around `dx`, `dy`. */
function loopData(points, w, h, from, to, dx, dy) {
    var n = points.length / 2;
    function step(type, x, y) { return type + rounded(x * w + dx) + " " + rounded(y * h + dy); }
    function along(type, position) {
        // Toward zero as `toInt` in ScenePlayer.kt: a trim can spring below 0.
        var i = Math.trunc(position);
        var t = f(position - i);
        var a = ((i % n) + n) % n, b = (a + 1) % n;
        return step(type, points[a * 2] + (points[b * 2] - points[a * 2]) * t, points[a * 2 + 1] + (points[b * 2 + 1] - points[a * 2 + 1]) * t);
    }
    var out = "";
    if (from <= 0 && to >= 1) {
        for (var k = 0; k < n; k++) out += step(k === 0 ? "M" : "L", points[k * 2], points[k * 2 + 1]);
        return out + "Z";
    }
    if (to - from <= 0) return out;
    var first = f(f(from) * n), last = f(f(to) * n);
    out = along("M", first);
    for (var j = Math.trunc(first) + 1; j < last; j++) out += along("L", j);
    return out + along("L", last);
}
