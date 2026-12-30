pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Effects
import QtQuick.Shapes
import Quickshell.Widgets
import "link.mjs" as Link
import "scene.mjs" as Scene

Item {
    id: root

    property var scene: null
    property var palette: null
    property bool dark: false
    property bool live: true
    property string motion: "calm"
    property real radius: 22
    property real zoom: 1
    property bool turned: false
    /**
     * The style of the shell, or null for the look of Fresence:
     * `{ card: { radius, border, borderColor, plate }, font, accents: { red, orange, ... } }`, any part may be absent.
     */
    property var style: null

    readonly property var card: style?.card ?? null
    readonly property real corner: card?.radius ?? radius
    readonly property string family: String(style?.font ?? "")
    readonly property bool shaders: GraphicsInfo.api !== GraphicsInfo.Software

    signal tapped(var tap)
    /** It appeared, was uncovered or was tapped while shown, or its loops began within 15 s of that. */
    signal woken

    property var targets: []
    property var aimed: null
    property real sunk: 0

    readonly property var player: Scene.createPlayer()
    property int frames: 0
    property bool ready: false
    // Item.visible stays true in a window that is hidden.
    readonly property bool shown: live && visible && (Window.window?.visible ?? false)
    // Not readonly: FresenceTile keeps one living tile per shell instead of one per player.
    property bool awake: motion === "always" || living.running
    readonly property bool loops: {
        root.frames;
        return root.player.loops();
    }
    property string taken: ""
    property bool stale: false
    property var files: []
    property double steppedAt: 0

    readonly property size extent: {
        root.frames;
        return Qt.size(root.player.width(), root.player.height());
    }
    readonly property real unit: Math.min(width / extent.width, height / extent.height) || 1

    implicitWidth: extent.width * zoom
    implicitHeight: extent.height * zoom

    onSceneChanged: take()
    onPaletteChanged: show()
    onDarkChanged: show()
    onStyleChanged: show()
    onAwakeChanged: drive()
    onLoopsChanged: {
        if (loops && living.running)
            woken();
    }
    onTurnedChanged: {
        if (turned && !(shown && scene?.back)) {
            turned = false;
            return;
        }
        if (turned)
            homing.restart();
        else
            homing.stop();
        show();
    }
    onShownChanged: {
        if (!ready)
            return;
        if (!shown) {
            turned = false;
            drive();
            return;
        }
        wake();
        if (stale) {
            show();
        } else {
            player.time.wallMs = Date.now();
            frames++;
            drive();
        }
    }
    Component.onCompleted: {
        ready = true;
        take();
    }

    function take() {
        const next = JSON.stringify(scene);
        if (!ready || !scene || next === taken)
            return;
        taken = next;
        if (turned && !scene.back)
            turned = false;
        else
            show();
    }

    function wake() {
        if (!shown)
            return;
        living.restart();
        woken();
    }

    function show() {
        if (!ready || !scene)
            return;
        if (!shown && player.shown) {
            stale = true;
            return;
        }
        const animate = shown && !stale;
        stale = false;
        const shownSide = Scene.present(player, scene, turned, palette, dark, style, Date.now(), animate);
        if (shownSide.files.join("\n") !== files.join("\n"))
            files = shownSide.files;
        hang(animate);
        targets = shownSide.targets;
        frames++;
        drive();
        if (shownSide.appeared)
            wake();
    }

    function hang(animate) {
        const loaded = {};
        for (let i = 0; i < preloads.count; i++) {
            const image = preloads.itemAt(i) as Image;
            if (image?.status === Image.Ready)
                loaded[files[i]] = true;
            else if (image?.status === Image.Error)
                loaded[files[i]] = false;
        }
        player.hang(loaded, animate);
    }

    function arrived() {
        if (!ready || !player.shown)
            return;
        hang(shown && !stale);
        frames++;
        drive();
    }

    function sourceOf(file) {
        if (!file)
            return "";
        return file.startsWith("/") ? Link.urlOf(file) : file;
    }

    Repeater {
        id: preloads
        model: root.files

        Image {
            required property string modelData
            visible: false
            asynchronous: true
            source: root.sourceOf(modelData)
            // Not at once: a cached picture is Ready before the Repeater counts it.
            onStatusChanged: Qt.callLater(root.arrived)
        }
    }

    function press(x, y) {
        homing.stop();
        aimed = scene && player.shown ? Scene.aim(scene, targets, x, y, plate.width, plate.height) : null;
        rising.stop();
        if (aimed)
            sinking.restart();
    }

    function release() {
        if (turned)
            homing.restart();
        if (!sinking.running && sunk > 0)
            rising.restart();
    }

    function act() {
        wake();
        const action = Scene.tapAction(scene, aimed);
        if (action.kind === "send")
            tapped(action.tap);
        else if (action.kind === "turn")
            turned = !turned;
    }

    function drive() {
        if (!ready)
            return;
        const {
            wait,
            forget
        } = Scene.schedule(player, shown, awake);
        everyFrame.running = wait === 0;
        // A repeating timer fires no later than `wait`, and an early frame only asks again.
        if (wait > 0) {
            later.interval = wait;
            later.running = true;
        } else {
            later.stop();
        }
        if (forget)
            steppedAt = 0;
    }

    function step() {
        const now = Date.now();
        const dt = Scene.dtOf(now, steppedAt);
        steppedAt = now;
        player.step(dt, awake && player.loops(), now);
        frames++;
        drive();
    }

    Timer {
        id: living
        interval: 15000
    }

    Timer {
        id: homing
        interval: 6000
        onTriggered: root.turned = false
    }

    NumberAnimation {
        id: sinking
        target: root
        property: "sunk"
        to: 1
        duration: 100
        easing.type: Easing.OutQuad
        onFinished: {
            if (!finger.active)
                rising.restart();
        }
    }

    NumberAnimation {
        id: rising
        target: root
        property: "sunk"
        to: 0
        duration: 100
        easing.type: Easing.OutQuad
    }

    FrameAnimation {
        id: everyFrame
        onTriggered: root.step()
    }

    Timer {
        id: later
        repeat: true
        onTriggered: root.step()
    }

    function viewOf(node) {
        const reach = Math.ceil(Math.max(extent.width, extent.height) * unit);
        return Scene.viewData(player, node, unit, reach, family ? measure : null, shaders);
    }

    function fourBlobs(blobs, from) {
        const at = i => blobs[from * 3 + i] ?? 0;
        return Qt.matrix4x4(at(0), at(3), at(6), at(9), at(1), at(4), at(7), at(10), at(2), at(5), at(8), at(11), 0, 0, 0, 0);
    }

    FontLoader {
        id: flex
        source: Qt.resolvedUrl("fonts/google_sans_flex.ttf")
    }
    FontLoader {
        id: sans
        source: Qt.resolvedUrl("fonts/google_sans.ttf")
    }
    FontLoader {
        id: mono
        source: Qt.resolvedUrl("fonts/google_sans_code.ttf")
    }
    FontLoader {
        id: symbols
        source: Qt.resolvedUrl("fonts/material_symbols_rounded.ttf")
    }

    function fontSpec(font) {
        if (font === "icon")
            return {
                family: symbols.name,
                weight: Font.Normal,
                axes: {},
                features: {}
            };
        const tabular = font.endsWith("-tabular");
        const named = tabular ? font.slice(0, -8) : font;
        const cyrillic = named.endsWith("-cyrillic");
        const face = cyrillic ? named.slice(0, -9) : named;
        const figures = tabular ? {
            tnum: 1
        } : {};
        const axes = Scene.FACES[face];
        const plain = cyrillic || face === "mono";
        // A font of the shell may be static, so the weight is asked for by name and not by axis.
        if (root.family)
            return {
                family: root.family,
                weight: axes[1],
                axes: {},
                features: figures
            };
        return {
            family: cyrillic ? sans.name : face === "mono" ? mono.name : flex.name,
            weight: Font.Normal,
            axes: plain ? {
                wght: axes[1]
            } : {
                wdth: axes[0],
                wght: axes[1],
                ROND: axes[2]
            },
            features: figures
        };
    }

    FontMetrics {
        id: ruler
    }

    /** The width of `text` in the font of the shell, per unit of size. */
    function measure(font, text) {
        const spec = fontSpec(font);
        // Set whole: writing one field of `font` reads it, and the binding that measures would loop on itself.
        ruler.font = Qt.font({
            family: spec.family,
            pixelSize: 100,
            weight: spec.weight,
            features: spec.features,
            hintingPreference: Font.PreferNoHinting
        });
        return ruler.advanceWidth(text) / 100;
    }

    Component {
        id: nodeComponent

        Item {
            id: item

            property var siblings: []
            property int place: 0
            readonly property var view: {
                root.frames;
                const node = item.siblings[item.place];
                return node ? root.viewOf(node) : null;
            }

            readonly property real dipped: {
                const hit = root.aimed?.hit;
                return hit && view !== null && siblings[place]?.id === hit.id ? 1 - root.sunk * root.aimed.dip : 1;
            }

            visible: view !== null && view.opacity > 0
            x: view?.x ?? 0
            y: view?.y ?? 0
            scale: view?.scale ?? 1
            rotation: view?.rotation ?? 0
            opacity: view?.opacity ?? 0
            transform: Scale {
                origin.x: (root.aimed?.hit?.pivot.x ?? 0) * root.unit - item.x
                origin.y: (root.aimed?.hit?.pivot.y ?? 0) * root.unit - item.y
                xScale: item.dipped
                yScale: item.dipped
            }

            Item {
                id: mask
                visible: false
                x: holder.x
                y: holder.y
                width: holder.width
                height: holder.height
                layer.enabled: holder.layer.enabled
                layer.samples: item.view?.clipKind === "path" ? 4 : 0

                Shape {
                    x: -mask.x
                    y: -mask.y
                    preferredRendererType: item.view?.clipKind === "path" ? Shape.GeometryRenderer : Shape.CurveRenderer

                    ShapePath {
                        strokeWidth: -1
                        strokeColor: "transparent"
                        fillColor: "black"
                        fillRule: ShapePath.WindingFill

                        PathSvg {
                            path: item.view?.clip ?? ""
                        }
                    }
                }
            }

            Item {
                id: holder
                x: -(item.view?.reach ?? 0)
                y: x
                width: -2 * x
                height: width
                layer.enabled: (item.view?.clip ?? null) !== null
                layer.effect: MultiEffect {
                    autoPaddingEnabled: false
                    maskEnabled: true
                    maskSource: mask
                    maskInverted: item.view?.out ?? false
                    maskThresholdMin: 0.5
                    maskSpreadAtMin: 1
                }

                Item {
                    x: -holder.x
                    y: -holder.y

                    Item {
                        id: photo
                        readonly property var of: item.view?.picture ?? null
                        x: -width / 2
                        y: -height / 2
                        width: of?.width ?? 0
                        height: of?.height ?? 0
                        layer.enabled: (of?.saturation ?? 1) < 1
                        layer.effect: MultiEffect {
                            autoPaddingEnabled: false
                            saturation: (photo.of?.saturation ?? 1) - 1
                        }

                        Repeater {
                            model: photo.of?.layers.length ?? 0

                            Image {
                                required property int index
                                readonly property var part: photo.of?.layers[index] ?? null
                                anchors.fill: parent
                                source: root.sourceOf(part?.file)
                                opacity: part?.alpha ?? 0
                                fillMode: Image.PreserveAspectCrop
                                clip: true
                                mipmap: true
                            }
                        }
                    }

                    Repeater {
                        model: item.view?.shapes.length ?? 0

                        Item {
                            id: drawn
                            required property int index
                            readonly property var part: item.view?.shapes[index] ?? null
                            readonly property var shade: part?.gradient ?? null
                            readonly property var frame: part?.frame ?? null
                            x: frame?.x ?? 0
                            y: frame?.y ?? 0
                            width: frame?.width ?? 0
                            height: frame?.height ?? 0
                            layer.enabled: frame !== null
                            layer.samples: 4
                            layer.smooth: true

                            Shape {
                                x: -drawn.x
                                y: -drawn.y
                                preferredRendererType: drawn.part?.kind === "path" ? Shape.GeometryRenderer : Shape.CurveRenderer

                                ShapePath {
                                    fillColor: drawn.part?.fill ?? "transparent"
                                    fillRule: ShapePath.WindingFill
                                    fillGradient: drawn.shade === null ? null : drawn.shade.radial ? radial : linear
                                    strokeColor: drawn.part?.stroke ?? "transparent"
                                    strokeWidth: drawn.part?.width ?? -1
                                    capStyle: ShapePath.RoundCap
                                    joinStyle: ShapePath.RoundJoin

                                    PathSvg {
                                        path: drawn.part?.d ?? ""
                                    }
                                }

                                LinearGradient {
                                    id: linear
                                    x1: drawn.shade?.x1 ?? 0
                                    y1: drawn.shade?.y1 ?? 0
                                    x2: drawn.shade?.x2 ?? 0
                                    y2: drawn.shade?.y2 ?? 0
                                    GradientStop {
                                        position: 0
                                        color: drawn.shade?.from ?? "transparent"
                                    }
                                    GradientStop {
                                        position: 1
                                        color: drawn.shade?.to ?? "transparent"
                                    }
                                }

                                RadialGradient {
                                    id: radial
                                    centerX: 0
                                    centerY: 0
                                    focalX: 0
                                    focalY: 0
                                    centerRadius: drawn.shade?.radius ?? 1
                                    GradientStop {
                                        position: 0
                                        color: drawn.shade?.from ?? "transparent"
                                    }
                                    GradientStop {
                                        position: 1
                                        color: drawn.shade?.to ?? "transparent"
                                    }
                                }
                            }
                        }
                    }

                    Loader {
                        id: pool
                        readonly property var of: item.view?.goo ?? null
                        active: of !== null

                        sourceComponent: ShaderEffect {
                            readonly property real pad: pool.of?.pad ?? 0
                            readonly property size span: Qt.size(pool.of?.width ?? 0, pool.of?.height ?? 0)
                            readonly property real blend: pool.of?.blend ?? 1
                            readonly property real level: pool.of?.floor ?? 0
                            readonly property real wave: pool.of?.wave ?? 0
                            readonly property real phase: pool.of?.phase ?? 0
                            readonly property real inset: pool.of?.inset ?? 0
                            readonly property color fill: pool.of?.fill ?? "transparent"
                            readonly property color fill2: pool.of?.fill2 ?? "transparent"
                            readonly property matrix4x4 blobs0: root.fourBlobs(pool.of?.blobs ?? [], 0)
                            readonly property matrix4x4 blobs1: root.fourBlobs(pool.of?.blobs ?? [], 4)
                            readonly property matrix4x4 blobs2: root.fourBlobs(pool.of?.blobs ?? [], 8)
                            readonly property matrix4x4 blobs3: root.fourBlobs(pool.of?.blobs ?? [], 12)
                            x: -pad * root.unit
                            y: x
                            width: span.width * root.unit
                            height: span.height * root.unit
                            fragmentShader: Qt.resolvedUrl("goo.frag.qsb")
                        }
                    }

                    Repeater {
                        model: item.view?.runs.length ?? 0

                        Text {
                            id: glyphs
                            required property int index
                            readonly property var run: item.view?.runs[index] ?? null
                            readonly property var spec: root.fontSpec(run?.font ?? "strong")
                            readonly property real shrink: (run?.size ?? 0) / font.pixelSize
                            readonly property real stretch: run ? Scene.stretchOf(run.width, implicitWidth * shrink) : 1

                            x: run?.x ?? 0
                            y: (run?.y ?? 0) - baselineOffset * shrink
                            opacity: run?.alpha ?? 0
                            text: run?.text ?? ""
                            textFormat: Text.PlainText
                            renderType: Text.CurveRendering
                            color: item.view?.ink ?? "transparent"
                            font.family: spec.family
                            font.pixelSize: 100
                            font.weight: spec.weight
                            font.variableAxes: spec.axes
                            font.features: spec.features
                            font.hintingPreference: Font.PreferNoHinting
                            transform: Scale {
                                xScale: glyphs.shrink * glyphs.stretch
                                yScale: glyphs.shrink
                            }
                        }
                    }

                    Repeater {
                        model: item.view?.children.length ?? 0

                        Loader {
                            id: child
                            required property int index
                            sourceComponent: nodeComponent
                            onLoaded: {
                                item.siblings;
                                child.item.place = child.index;
                                child.item.siblings = Qt.binding(() => item.view?.children ?? []);
                            }
                        }
                    }
                }
            }
        }
    }

    ClippingRectangle {
        id: plate
        anchors.centerIn: parent
        width: root.extent.width * root.unit
        height: root.extent.height * root.unit
        radius: root.corner * root.unit
        color: {
            root.frames;
            return root.player.plateColor();
        }

        Item {
            id: face
            readonly property real dipped: root.aimed && !root.aimed.hit ? 1 - root.sunk * root.aimed.dip : 1
            anchors.fill: parent
            transform: Scale {
                origin.x: face.width / 2
                origin.y: face.height / 2
                xScale: face.dipped
                yScale: face.dipped
            }

            Repeater {
                model: {
                    root.frames;
                    return root.player.roots.length;
                }

                Loader {
                    id: top
                    required property int index
                    sourceComponent: nodeComponent
                    onLoaded: {
                        top.item.place = top.index;
                        top.item.siblings = Qt.binding(() => {
                            root.frames;
                            return root.player.roots;
                        });
                    }
                }
            }
        }
    }

    // Over the plate and not its own border, which would inset the drawing.
    Rectangle {
        anchors.fill: plate
        visible: border.width > 0
        color: "transparent"
        radius: plate.radius
        border.width: (root.card?.border ?? 0) * root.unit
        border.color: root.card?.borderColor ?? Scene.hexOf(Scene.paletteOf(root.palette, root.dark, root.style).roles.outlineVariant)
    }

    // One pair for the whole tile: a handler per target would let all under the point fire.
    Item {
        anchors.fill: plate

        TapHandler {
            // A long hold is still a tap.
            longPressThreshold: 3600
            onTapped: root.act()
        }

        PointHandler {
            id: finger
            onActiveChanged: {
                if (active)
                    root.press(point.position.x, point.position.y);
                else
                    root.release();
            }
        }
    }
}
