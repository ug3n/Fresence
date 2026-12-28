package app.fresence.desktop.journey

import java.awt.Color
import kotlin.test.Test

class DroppedPhotosJourneyTest {
    @Test
    fun photosDroppedTogetherOpenOneAfterAnother() = journey("three photos dropped together", computer("ann")) { (ann) ->
        ann.opensTheApp()
        ann.isCalled("Ann")
        ann.drops(somePhoto(Color.ORANGE), somePhoto(Color.GREEN), somePhoto(Color.MAGENTA))

        ann.seesInTheSendStep(Color.ORANGE)
        ann.cancelsWhatIsOpen()
        ann.seesInTheSendStep(Color.GREEN)
        ann.sendsWhatIsOpen()
        ann.seesInTheSendStep(Color.MAGENTA)
        ann.cancelsWhatIsOpen()
        ann.hasNoSendStep()
    }
}
