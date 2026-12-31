package app.fresence.web

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.media.CanvasView
import app.fresence.media.canvasFrame
import app.fresence.media.clipFrames
import app.fresence.media.cutClipUrl
import app.fresence.ui.clip.ClipAnswer
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.clip.ClipHints
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.platform.ClipCapture
import app.fresence.ui.platform.ClipOutcome
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.ClipResult
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.platform.ClipTake
import app.fresence.ui.platform.DetachedClip
import app.fresence.ui.platform.StillShot
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.demo_app_only
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.await
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.js.Promise
import kotlin.time.Duration
import kotlin.time.TimeSource

private const val CLIP_SIDE = 480
private const val CLIP_FPS = 30
private const val CLIP_BITRATE = 1_000_000
private const val DEFAULT_ZOOM = 1f
private const val MAX_ZOOM = 4f
private const val STILL_QUALITY = 0.92

private fun recordingSupported(): Boolean =
    js("!!(navigator.mediaDevices && navigator.mediaDevices.getUserMedia && window.MediaRecorder && HTMLCanvasElement.prototype.captureStream)")

private fun permissionsGranted(): Promise<JsBoolean> = js(
    """Promise.all(['camera', 'microphone'].map(name => navigator.permissions.query({ name }).then(status => status.state === 'granted')))
        .then(states => states.every(Boolean))
        .catch(() => false)""",
)

private fun askPermissions(): Promise<JsBoolean> = js(
    """navigator.mediaDevices.getUserMedia({ video: true, audio: true })
        .then(stream => { stream.getTracks().forEach(track => track.stop()); return true; })
        .catch(e => { console.error('clip: no camera or microphone', e); return false; })""",
)

private fun newRig(side: Int): JsAny = js(
    """(() => {
        const canvas = document.createElement('canvas');
        canvas.width = side;
        canvas.height = side;
        const context = canvas.getContext('2d');
        const video = document.createElement('video');
        video.muted = true;
        video.playsInline = true;
        const rig = { canvas, video, mirrored: false, muted: false, zoom: 1, camera: null, mic: null, audio: null, sound: null, source: null, micRecorded: false, recorder: null, chunks: [], frame: 0, opening: 0 };
        rig.after = (recorder, name) => new Promise(resolve => {
            recorder.addEventListener(name, () => resolve(), { once: true });
            recorder.addEventListener('stop', () => resolve(), { once: true });
            // A failed recorder may fire nothing else; one task later its last data has landed.
            recorder.addEventListener('error', () => setTimeout(resolve), { once: true });
        });
        rig.file = (recorder, chunks) => {
            if (!chunks.length) return null;
            try {
                return URL.createObjectURL(new Blob(chunks, { type: recorder.mimeType }));
            } catch (e) {
                console.error('clip: export failed', e);
                return null;
            }
        };
        rig.take = () => rig.file(rig.recorder, rig.chunks);
        // Calls stop() before its first await, so the next recording can start right after this returns its promise.
        rig.stop = async recorder => {
            if (!recorder) return;
            if (recorder.state !== 'inactive') {
                try {
                    const stopped = rig.after(recorder, 'stop');
                    recorder.stop();
                    await stopped;
                } catch (e) {
                    console.error('clip: stop failed', e);
                }
            }
            recorder.stream.getVideoTracks().forEach(track => track.stop());
        };
        rig.paint = () => {
            if (video.readyState < 2 || !video.videoWidth) return false;
            const crop = Math.min(video.videoWidth, video.videoHeight) / rig.zoom;
            context.setTransform(rig.mirrored ? -1 : 1, 0, 0, 1, rig.mirrored ? side : 0, 0);
            context.drawImage(video, (video.videoWidth - crop) / 2, (video.videoHeight - crop) / 2, crop, crop, 0, 0, side, side);
            return true;
        };
        const draw = () => {
            rig.frame = requestAnimationFrame(draw);
            rig.paint();
        };
        rig.frame = requestAnimationFrame(draw);
        return rig;
    })()""",
)

private fun addInputs(rig: JsAny): Unit = js(
    """{
        // A recorder keeps the audio track it started with, so it records this output and the microphone behind it can close and reopen.
        rig.mute = on => {
            rig.muted = on;
            rig.mic?.getAudioTracks().forEach(track => { track.enabled = !on; });
        };
        rig.listen = async mic => {
            rig.mic = mic;
            rig.mute(rig.muted);
            rig.source?.disconnect();
            rig.source = null;
            try {
                rig.audio ??= new AudioContext();
                rig.sound ??= rig.audio.createMediaStreamDestination();
                const source = rig.audio.createMediaStreamSource(mic);
                source.connect(rig.sound);
                rig.source = source;
                // Before the first tap on the page the browser leaves resume() pending.
                await Promise.race([rig.audio.resume(), new Promise(resolve => setTimeout(resolve, 100))]);
            } catch (e) {
                console.error('clip: the microphone is recorded directly', e);
            }
        };
        rig.close = () => {
            rig.opening++;
            rig.camera?.getTracks().forEach(track => track.stop());
            rig.camera = null;
            rig.video.srcObject = null;
            if (rig.micRecorded) return;
            rig.mic?.getTracks().forEach(track => track.stop());
            rig.mic = null;
        };
    }""",
)

private fun rigCanvas(rig: JsAny): JsAny = js("rig.canvas")

private fun setZoom(rig: JsAny, zoom: Float): Unit = js("rig.zoom = zoom")

private fun muteMic(rig: JsAny, on: Boolean): Unit = js("rig.mute(on)")

// Phones refuse to open the second camera while the first is held, so the old one stops before the new one is asked for.
// A 16:9 mode is already a crop of the 4:3 sensor, and Chrome crops to the ideal size unless resizeMode is none: a square ideal
// without resizing lands on the full 4:3 mode, the field of view a native camera shows at 1x.
private fun openCamera(rig: JsAny, facing: String): Promise<JsBoolean> = js(
    """(async () => {
        const opening = ++rig.opening;
        rig.camera?.getTracks().forEach(track => track.stop());
        rig.camera = null;
        let stream = null;
        try {
            stream = await navigator.mediaDevices.getUserMedia({
                video: { facingMode: facing, width: { ideal: 1080 }, height: { ideal: 1080 }, resizeMode: 'none' },
                audio: !rig.mic,
            });
            if (opening !== rig.opening) {
                stream.getTracks().forEach(track => track.stop());
                return false;
            }
            if (stream.getAudioTracks().length) await rig.listen(new MediaStream(stream.getAudioTracks()));
            if (opening !== rig.opening) {
                stream.getTracks().forEach(track => track.stop());
                return false;
            }
            rig.camera = new MediaStream(stream.getVideoTracks());
            rig.mirrored = (stream.getVideoTracks()[0]?.getSettings().facingMode ?? facing) === 'user';
            rig.video.srcObject = rig.camera;
            await rig.video.play();
            return true;
        } catch (e) {
            console.error('clip: camera failed to open', e);
            stream?.getTracks().forEach(track => track.stop());
            if (stream?.getAudioTracks().length) rig.mic = null;
            return false;
        }
    })()""",
)

private fun record(rig: JsAny, fps: Int, bitrate: Int): Promise<JsBoolean> = js(
    """(async () => {
        try {
            let recorder = rig.recorder;
            if (recorder && recorder.state !== 'inactive') {
                if (recorder.state === 'paused') {
                    const resumed = rig.after(recorder, 'resume');
                    recorder.resume();
                    await resumed;
                }
                return recorder.state === 'recording';
            }
            // A new recorder writes a new file, which cannot be appended to the kept one.
            if (rig.chunks.length) return false;
            // Chrome writes mp4 whole on stop, so a paused take is playable only from webm; Safari records only mp4.
            const type = ['video/webm;codecs=vp8,opus', 'video/webm', 'video/mp4;codecs=avc1.42E01E,mp4a.40.2', 'video/mp4'].find(t => MediaRecorder.isTypeSupported(t));
            if (!type) {
                console.error('clip: no supported recording format');
                return false;
            }
            rig.micRecorded = !rig.source || rig.audio.state !== 'running';
            const sound = rig.micRecorded ? rig.mic : rig.sound.stream;
            const tracks = [...rig.canvas.captureStream(fps).getVideoTracks(), ...(sound?.getAudioTracks() ?? [])];
            recorder = new MediaRecorder(new MediaStream(tracks), { mimeType: type, videoBitsPerSecond: bitrate });
            const chunks = rig.chunks;
            recorder.ondataavailable = event => {
                if (event.data.size) chunks.push(event.data);
            };
            recorder.onerror = event => console.error('clip: recorder failed', event.error ?? event);
            const started = rig.after(recorder, 'start');
            recorder.start();
            rig.recorder = recorder;
            await started;
            if (recorder.state === 'recording') return true;
            rig.chunks = [];
            return false;
        } catch (e) {
            console.error('clip: recording failed to start', e);
            return false;
        }
    })()""",
)

private fun isRecording(rig: JsAny): Boolean = js("rig.recorder?.state === 'recording'")

private fun hasData(holder: JsAny): Boolean = js("holder.chunks.length > 0")

private fun pauseRecording(rig: JsAny): Promise<JsString?> = js(
    """(async () => {
        const recorder = rig.recorder;
        if (recorder && recorder.state !== 'inactive') {
            try {
                if (recorder.state === 'recording') recorder.pause();
                const flushed = rig.after(recorder, 'dataavailable');
                recorder.requestData();
                await flushed;
            } catch (e) {
                console.error('clip: pause failed', e);
            }
        }
        return rig.take();
    })()""",
)

private fun stopRecording(rig: JsAny): Promise<JsString?> = js(
    """(async () => {
        await rig.stop(rig.recorder);
        rig.micRecorded = false;
        return rig.take();
    })()""",
)

private fun detachRecording(rig: JsAny): JsAny = js(
    """(() => {
        const recorder = rig.recorder;
        const chunks = rig.chunks;
        rig.recorder = null;
        rig.chunks = [];
        rig.micRecorded = false;
        const stopped = rig.stop(recorder);
        return { chunks, file: () => stopped.then(() => rig.file(recorder, chunks)) };
    })()""",
)

private fun detachedFile(detached: JsAny): Promise<JsString?> = js("detached.file()")

private fun dropDetached(detached: JsAny): Unit = js("{ detached.chunks.length = 0; }")

private fun dropRecording(rig: JsAny): Unit = js(
    """(() => {
        const recorder = rig.recorder;
        rig.recorder = null;
        if (recorder) recorder.ondataavailable = null;
        rig.stop(recorder);
        rig.chunks = [];
        rig.micRecorded = false;
    })()""",
)

private fun takeStill(rig: JsAny, quality: Double): Promise<JsString?> = js(
    """new Promise(resolve => {
        if (!rig.paint()) return resolve(null);
        rig.canvas.toBlob(blob => resolve(blob ? URL.createObjectURL(blob) : null), 'image/jpeg', quality);
    })""",
)

private fun lost(hasData: Boolean): ClipResult<Nothing> = if (hasData) ClipResult.Failed else ClipResult.Empty

private fun closeInputs(rig: JsAny): Unit = js("rig.close()")

private fun tabHidden(): Boolean = js("document.hidden")

private fun releaseRig(rig: JsAny): Unit = js(
    """(() => {
        cancelAnimationFrame(rig.frame);
        rig.close();
        rig.audio?.close();
        rig.audio = null;
    })()""",
)

private fun revoke(url: String): Unit = js("URL.revokeObjectURL(url)")

private val ClipCamera.facing: String
    get() = when (this) {
        ClipCamera.FRONT -> "user"
        ClipCamera.BACK -> "environment"
    }

class WebClipRecorder private constructor(private val locked: Boolean) : ClipRecorder {
    override var permitted by mutableStateOf(false)
        private set

    override var camera: ClipCamera = ClipCamera.FRONT

    override var hints by mutableStateOf(if (locked) ClipHints.Learned else ClipHints())

    override val refusal: ClipAnswer? = ClipAnswer.locked(Res.string.demo_app_only).takeIf { locked }

    init {
        if (!locked) MainScope().launch { permitted = permissionsGranted().await<JsBoolean>().toBoolean() }
    }

    override suspend fun requestPermissions(): Boolean {
        if (locked) return false
        permitted = askPermissions().await<JsBoolean>().toBoolean()
        return permitted
    }

    @Composable
    override fun rememberSession(): ClipSession {
        val session = remember { WebClipSession() }
        DisposableEffect(session) { onDispose { session.release() } }
        return session
    }

    companion object {
        fun takeIfSupported(): WebClipRecorder? = if (recordingSupported()) WebClipRecorder(locked = false) else null

        fun locked(): WebClipRecorder = WebClipRecorder(locked = true)
    }
}

private class WebDetachedClip(private val detached: JsAny, private val length: Duration) : DetachedClip {
    private var finished: String? = null

    override suspend fun finish(): ClipResult<String> {
        val url = finished ?: detachedFile(detached).await<JsString?>()?.toString() ?: return lost(hasData(detached))
        finished = url
        return ClipResult.Done(cutClipUrl(url, Duration.ZERO, length, muted = false))
    }

    override suspend fun delivered() = dropDetached(detached)

    // The finished URL is never revoked: the demo's posted media plays this very URL.
    override suspend fun discard() = dropDetached(detached)
}

private class WebClipSession : ClipSession {
    private val mutex = Mutex()
    private val rig = newRig(CLIP_SIDE).also(::addInputs)
    private var opened: ClipCamera? = null
    private var recorded = Duration.ZERO
    private var starting = false
    private var since: TimeSource.Monotonic.ValueTimeMark? = null
    private val parts = mutableListOf<Duration>()
    private val previews = mutableListOf<String>()
    override var zoomRatio by mutableFloatStateOf(DEFAULT_ZOOM)
        private set
    override val maxZoom: Float = MAX_ZOOM

    @Composable
    override fun Viewfinder(modifier: Modifier) = CanvasView(rigCanvas(rig), modifier)

    override val capture: ClipCapture
        get() {
            val mark = since ?: return if (starting) ClipCapture.Starting else ClipCapture.Idle
            return if (isRecording(rig)) ClipCapture.Recording(recorded + mark.elapsedNow()) else ClipCapture.Failed
        }

    override fun shownFrame(): ImageBitmap? = opened?.let { canvasFrame(rigCanvas(rig)) }

    override suspend fun use(camera: ClipCamera): ClipOutcome = mutex.withLock {
        if (opened == camera) return@withLock ClipOutcome.DONE
        if (tabHidden()) return@withLock ClipOutcome.FAILED
        opened = null
        opened = camera.takeIf { openCamera(rig, it.facing).await<JsBoolean>().toBoolean() }
        zoomTo(DEFAULT_ZOOM)
        if (opened == null) ClipOutcome.FAILED else ClipOutcome.DONE
    }

    override fun zoom(scale: Float) = zoomTo(zoomRatio * scale)

    override fun zoomTo(ratio: Float) {
        zoomRatio = ratio.coerceIn(DEFAULT_ZOOM, maxZoom)
        setZoom(rig, zoomRatio)
    }

    override fun mute(on: Boolean) = muteMic(rig, on)

    override suspend fun start(): ClipOutcome = mutex.withLock {
        if (opened == null) return@withLock ClipOutcome.FAILED
        if (since == null) {
            starting = true
            // Cancelled here, the started recorder would run with no clock.
            withContext(NonCancellable) {
                if (record(rig, CLIP_FPS, CLIP_BITRATE).await<JsBoolean>().toBoolean()) since = TimeSource.Monotonic.markNow()
                starting = false
            }
        }
        if (since == null) ClipOutcome.FAILED else ClipOutcome.DONE
    }

    override suspend fun pause(): ClipResult<ClipTake> = mutex.withLock {
        closePart()
        val url = thenCloseCamera { pauseRecording(rig) } ?: return@withLock lost(hasData(rig))
        previews += url
        ClipResult.Done(ClipTake(url, recorded, parts.dropLast(1)))
    }

    override fun frames(file: String, times: List<Duration>, side: Int): Flow<ImageBitmap?> = clipFrames(file, times, side)

    override suspend fun finish(cut: ClipCut?): ClipResult<String> = mutex.withLock {
        closePart()
        val url = thenCloseCamera { stopRecording(rig) } ?: return@withLock lost(hasData(rig))
        val kept = cut ?: ClipCut(Duration.ZERO, recorded)
        ClipResult.Done(cutClipUrl(url, kept.start, minOf(kept.end, recorded), kept.muted))
    }

    override suspend fun shoot(framed: () -> Unit): StillShot? {
        if (opened == null) return null
        framed()
        return takeStill(rig, STILL_QUALITY).await<JsString?>()?.let { StillShot(it.toString()) }
    }

    override suspend fun detach(): DetachedClip? = mutex.withLock {
        closePart()
        if (parts.isEmpty()) return@withLock null
        WebDetachedClip(detachRecording(rig), recorded).also { clear() }
    }

    override suspend fun delivered() = mutex.withLock { clear() }

    override suspend fun discard() = mutex.withLock { clear() }

    override suspend fun stop() = mutex.withLock { closeCamera() }

    private suspend fun thenCloseCamera(end: () -> Promise<JsString?>): String? = try {
        end().await<JsString?>()?.toString()
    } finally {
        closeCamera()
    }

    private fun closeCamera() {
        opened = null
        closeInputs(rig)
    }

    private fun clear() {
        since = null
        recorded = Duration.ZERO
        parts.clear()
        dropRecording(rig)
    }

    private fun closePart() {
        val mark = since ?: return
        since = null
        recorded += mark.elapsedNow()
        parts += recorded
    }

    fun release() {
        dropRecording(rig)
        releaseRig(rig)
        previews.forEach(::revoke)
    }
}
