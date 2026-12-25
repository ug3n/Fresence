package app.fresence.widget

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WidgetPinsTest {
    @Test
    fun xiaomiFamilyPromptIsNotJudgedByLifecycle() {
        for (maker in listOf("Xiaomi", "Redmi", "POCO")) assertFalse(launcherPromptObservable(maker), maker)
    }

    @Test
    fun otherMakersKeepTheLifecycleCheck() {
        for (maker in listOf("OnePlus", "OPPO", "realme", "samsung", "Google")) assertTrue(launcherPromptObservable(maker), maker)
    }

    @Test
    fun colorOsChinaRefusesPinningBeforeColorOs17() {
        assertTrue(refusesPinning("OPPO", chinaRegion = true, sdk = 36))
        assertFalse(refusesPinning("OPPO", chinaRegion = false, sdk = 36))
        assertFalse(refusesPinning("samsung", chinaRegion = true, sdk = 36))
    }

    @Test
    fun colorOs17ChinaOffersPinning() {
        for (maker in listOf("OnePlus", "OPPO", "realme")) assertFalse(refusesPinning(maker, chinaRegion = true, sdk = 37), maker)
    }
}
