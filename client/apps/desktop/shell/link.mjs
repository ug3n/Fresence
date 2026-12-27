export { actArguments, catalog, choose, chosenFrom, figureOf, gallery, iconOf, idOf, initial, keep, lost, notice, pathOf, reasonOf, received, sampled, switched, tileOf, unchoose, urlOf, view };

/** How long the last state stays, dimmed, after the app closed: enough for an update. */
var KEPT_MS = 10 * 60 * 1000;
/** A starting app answers on its launch socket before the local API, which `fresence` reports as "off". */
var STARTING_MS = 30 * 1000;

/** `rooms` is null when nothing of a card is kept. */
function initial() {
    return { status: "connecting", rooms: null, closedAt: 0, offAt: 0 };
}

function received(rooms) {
    return { status: "on", rooms: rooms, closedAt: 0, offAt: 0 };
}

/** Why `fresence watch` ended: "closed", "off" or "old" (the app has no scenes to give). */
function reasonOf(code, complaint) {
    if (code === 1 && complaint.indexOf("bad_request") >= 0) return "old";
    if (code === 3 && complaint.indexOf("local API is off") >= 0) return "off";
    return "closed";
}

/** The state after a connection ended or could not be made at `now`. */
function lost(state, reason, now) {
    var closed = state.status === "closed";
    var kept = state.rooms !== null && (!closed || now - state.closedAt < KEPT_MS) ? state.rooms : null;
    if (reason === "closed")
        return { status: "closed", rooms: kept, closedAt: closed ? state.closedAt : now, offAt: 0 };
    if (reason === "off" && closed && kept !== null) {
        var offAt = state.offAt || now;
        if (now - offAt < STARTING_MS) return { status: "closed", rooms: kept, closedAt: state.closedAt, offAt: offAt };
    }
    return { status: reason, rooms: null, closedAt: 0, offAt: 0 };
}

/**
 * The state when the path of samples turns from `before` to `after`, `""` being live cards. One sample file
 * follows another; live cards and invented ones never follow each other.
 */
function switched(state, before, after) {
    return before !== "" && after !== "" ? state : initial();
}

/**
 * The state of the file of samples at `path`: `{"rooms": [...]}`, with `"status": "closed"` for a lost
 * connection. A status with no rooms loses the connection of `state` and keeps what it had. A post names its
 * file beside the samples, and a playing track is at its position at `now`.
 */
function sampled(state, file, path, now) {
    if (file.status && !file.rooms) return lost(state, file.status, now);
    var rooms = file.rooms || [];
    var folder = path.slice(0, path.lastIndexOf("/") + 1);
    rooms.forEach(function (room) {
        room.people.forEach(function (person) {
            person.tiles.forEach(function (tile) {
                if (tile.playing) tile.position_at = new Date(now).toISOString();
                (tile.items || []).forEach(function (item) {
                    if (item.path && item.path.charAt(0) !== "/") item.path = folder + item.path;
                });
            });
        });
    });
    return file.status ? lost(received(rooms), file.status, now) : received(rooms);
}

function byId(list, id) {
    var found = (list || []).filter(function (entry) { return entry.id === id; });
    return found.length ? found[0] : null;
}

/** The id of a pin: the three ids, each percent-encoded. */
function idOf(room, person, tile) {
    return [room, person, tile].map(encodeURIComponent).join("/");
}

/** A tile with no id cannot be pinned, so it is not listed. */
function catalog(rooms) {
    var entries = [];
    (rooms || []).forEach(function (room) {
        room.people.forEach(function (person) {
            (person.tiles || []).forEach(function (tile) {
                if (!tile.id) return;
                entries.push({
                    id: idOf(room.id, person.id, tile.id),
                    room: room.id,
                    person: person.id,
                    tile: tile.id,
                    name: tile.label || tile.type,
                    personName: person.name,
                    type: tile.type,
                    icon: iconOf(tile),
                    cols: tile.cols,
                    rows: tile.rows
                });
            });
        });
    });
    return entries;
}

/** By what a tile shows: what the picker calls one with no label, and its icon while it has no scene. */
var KINDS = {
    air: ["Air", "air"],
    battery: ["Battery", "battery_full"],
    chess: ["Chess", "chess"],
    clips: ["Clips", "video_library"],
    clock: ["Clock", "schedule"],
    computer: ["Computer", "computer"],
    flight: ["Flight", "flight"],
    game: ["Game", "sports_esports"],
    image: ["Picture", "image"],
    music: ["Music", "music_note"],
    photos: ["Photos", "photo_library"],
    season: ["Season", "eco"],
    sleep: ["Sleep", "bedtime"],
    steps: ["Steps", "footprint"],
    text: ["Text", "notes"],
    time: ["Time", "event"],
    uptime: ["Uptime", "timer"],
    video: ["Video", "movie"],
    weather: ["Weather", "partly_cloudy_day"]
};

function kindOf(tile) {
    var kind = tile.type;
    if (kind === "media") kind = tile.kind === "video" ? "video" : "music";
    else if (kind === "value")
        kind = tile.goal ? "steps" : tile.duration_s ? "sleep" : tile.time ? "time" : tile.since ? "uptime" : kind;
    return KINDS[kind] || ["Tile", "widgets"];
}

function drawnIcon(nodes) {
    return (nodes || []).reduce(function (found, node) {
        return found || (node.icon ? node.icon.text : node.group ? drawnIcon(node.group.children) : "") || "";
    }, "");
}

/** The Material Symbol that stands for a tile: the first its scene draws, else that of what it shows. */
function iconOf(tile) {
    return tile.scene && drawnIcon(tile.scene.nodes) || kindOf(tile)[1];
}

var FIGURES = ["cookie4", "sunny", "cookie6", "cookie9", "clover4", "pill", "circle", "softburst"];

/** The outline behind the icon of the tile `id`, the same one every time. */
function figureOf(id) {
    var sum = 0;
    for (var i = 0; i < id.length; i++) sum = (sum * 31 + id.charCodeAt(i)) % 65521;
    return FIGURES[sum % FIGURES.length];
}

/** Text of a card on one line. */
function oneLine(text) {
    return String(text || "").replace(/\s+/g, " ").trim();
}

/**
 * The people of the picker, by room, the user last in each: `{key, room, roomName, person, name, tiles}`, a tile
 * being `{id, room, person, tile, name, icon, cols, rows}`. A person with nothing to add is not listed.
 */
function gallery(rooms) {
    var people = [];
    (rooms || []).forEach(function (room) {
        var own = [];
        room.people.forEach(function (person) {
            var tiles = (person.tiles || []).filter(function (tile) { return tile.id; }).map(function (tile) {
                var kind = kindOf(tile);
                return {
                    id: idOf(room.id, person.id, tile.id),
                    room: room.id,
                    person: person.id,
                    tile: tile.id,
                    name: oneLine(tile.label) || kind[0],
                    icon: iconOf(tile),
                    cols: tile.cols || 2,
                    rows: tile.rows || 2
                };
            });
            if (!tiles.length) return;
            (person.me ? own : people).push({
                key: JSON.stringify([room.id, person.id]),
                room: room.id,
                roomName: oneLine(room.name),
                person: person.id,
                name: oneLine(person.name),
                tiles: tiles
            });
        });
        people = people.concat(own);
    });
    return people;
}

/** The tiles of the file of chosen ones; a file that cannot be read has none. */
function chosenFrom(text) {
    var tiles;
    try {
        tiles = JSON.parse(text).tiles;
    } catch (e) {
        return [];
    }
    return (Array.isArray(tiles) ? tiles : []).reduce(function (chosen, one) {
        if (!one || !one.room || !one.person || !one.tile) return chosen;
        return keep(choose(chosen, one), idOf(one.room, one.person, one.tile), one);
    }, []);
}

/** `chosen` with the tile of `entry`, an entry of the catalog, at its end. */
function choose(chosen, entry) {
    var id = idOf(entry.room, entry.person, entry.tile);
    if (chosen.some(function (one) { return one.id === id; })) return chosen;
    return chosen.concat([{ id: id, room: entry.room, person: entry.person, tile: entry.tile, icon: entry.icon, cols: entry.cols, rows: entry.rows }]);
}

function unchoose(chosen, id) {
    return chosen.filter(function (one) { return one.id !== id; });
}

/** `chosen` with `values`, a place or a size of the shell, on the tile `id`. Which tile it is stays. */
function keep(chosen, id, values) {
    return chosen.map(function (one) {
        if (one.id !== id) return one;
        return Object.assign({}, one, values, { id: one.id, room: one.room, person: one.person, tile: one.tile });
    });
}

/** The tile of a card, or null. */
function tileOf(rooms, room, person, tile) {
    var there = byId(rooms, room);
    var who = there && byId(there.people, person);
    return who && tile ? byId(who.tiles, tile) : null;
}

/** Why there is nothing to show, for `kind` of `view` or a status. */
function notice(kind) {
    return {
        hidden: "Not shown now",
        closed: "Fresence is closed",
        off: "Fresence API is off",
        old: "Update Fresence",
        newer: "Reload the shell"
    }[kind] || "";
}

/**
 * What the widget of one pinned tile shows. `kind` is "scene", "picture" for a tile with no scene and a picture,
 * "hidden" (not shown now) or the status that left nothing to show: "connecting", "closed", "off", "old". A tile
 * on the card with neither is `pending`: its picture, when asked for, is still to be drawn.
 */
function view(state, room, person, tile) {
    var empty = { kind: "hidden", scene: null, own: false, dimmed: false, closed: false };
    if (state.rooms === null) {
        empty.kind = state.status === "on" ? "hidden" : state.status;
        return empty;
    }
    var shown = tileOf(state.rooms, room, person, tile);
    if (!shown) return empty;
    var closed = state.status === "closed";
    empty.icon = iconOf(shown);
    if (!shown.scene) {
        var placed = Object.assign(empty, { cols: shown.cols, rows: shown.rows });
        // A picture has the dimming of a stale tile drawn in.
        if (shown.picture)
            return Object.assign(placed, { kind: "picture", path: shown.picture.path, dimmed: closed, closed: closed });
        if (closed) return Object.assign(placed, { kind: "closed", dimmed: true, closed: true });
        return state.status === "on" && shown.type !== "unknown" ? Object.assign(placed, { pending: true }) : placed;
    }
    var own = !!byId(byId(state.rooms, room).people, person).me;
    var label = oneLine(shown.label) || kindOf(shown)[0];
    return { kind: "scene", scene: shown.scene, icon: empty.icon, label: label, own: own, dimmed: closed || !!shown.stale, closed: closed };
}

/** The arguments of `fresence` for a tap of a scene. JSON quotes keep a numeric text a text. */
function actArguments(room, tile, tap) {
    var given = ["act", room, tile, tap.act];
    if (tap.number !== undefined && tap.number !== null) given.push(String(tap.number));
    else if (tap.text !== undefined && tap.text !== null) given.push(JSON.stringify(tap.text));
    return given;
}

/** The path of a `file://` url. */
function pathOf(url) {
    return decodeURIComponent(String(url).replace(/^file:\/\//, ""));
}

/** The `file://` url of an absolute path. */
function urlOf(path) {
    return "file://" + path.split("/").map(encodeURIComponent).join("/");
}
