package app.fresence.baselineprofile

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.Until

private const val DEMO_TAPS = 5
private const val DEMO_TAP_GAP_MS = 200L
private const val OTHER_ROOM_LABEL = "2 of 2 online"
private const val SAMPLES_HEADER = "Example friend"
private const val UI_TIMEOUT_MS = 5_000L
private const val CLICK_ATTEMPTS = 3

fun MacrobenchmarkScope.enterDemoMode() {
    if (device.hasObject(By.desc("Switch room"))) return
    val header = checkNotNull(device.wait(Until.findObject(By.text(SAMPLES_HEADER)), UI_TIMEOUT_MS)) { "no sample friend on home" }
    val center = header.visibleCenter
    repeat(DEMO_TAPS) {
        device.click(center.x, center.y)
        Thread.sleep(DEMO_TAP_GAP_MS)
    }
    check(device.wait(Until.hasObject(By.desc("Switch room")), UI_TIMEOUT_MS)) { "demo room did not open" }
}

fun MacrobenchmarkScope.switchRoom() {
    click(By.desc("Switch room"))
    click(By.text(OTHER_ROOM_LABEL))
    device.waitForIdle()
}

private fun MacrobenchmarkScope.click(selector: BySelector) {
    repeat(CLICK_ATTEMPTS) {
        val target = checkNotNull(device.wait(Until.findObject(selector), UI_TIMEOUT_MS)) { "not found: $selector" }
        try {
            target.click()
            return
        } catch (_: StaleObjectException) {
            device.waitForIdle()
        }
    }
    error("kept going stale: $selector")
}

fun MacrobenchmarkScope.expandAndScrollMembers() {
    click(By.text("Theo"))
    device.waitForIdle()
    device.findObject(By.scrollable(true))?.scroll(Direction.DOWN, 0.8f)
    device.waitForIdle()
}

fun MacrobenchmarkScope.browseDemoRoom() {
    expandAndScrollMembers()
    switchRoom()
}

fun targetAppId(): String = InstrumentationRegistry.getArguments().getString("targetAppId") ?: error("targetAppId not set")
