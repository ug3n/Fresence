package app.fresence.client.contract

class CoreModelSourceContractTest : ModelSourceContract() {
    override fun backend(): Backend = CoreBackend()
}

class SampleModelSourceContractTest : ModelSourceContract() {
    override fun backend(): Backend = SampleBackend()
}

class CoreAccountEditingContractTest : AccountEditingContract() {
    override fun backend(): Backend = CoreBackend()
}

class SampleAccountEditingContractTest : AccountEditingContract() {
    override fun backend(): Backend = SampleBackend()
}

class CorePendingWritesContractTest : PendingWritesContract() {
    override fun backend(): Backend = CoreBackend()
}

class SamplePendingWritesContractTest : PendingWritesContract() {
    override fun backend(): Backend = SampleBackend()
}

class CoreDeviceLinkingContractTest : DeviceLinkingContract() {
    override fun backend(): Backend = CoreBackend()
}

class SampleDeviceLinkingContractTest : DeviceLinkingContract() {
    override fun backend(): Backend = SampleBackend()
}

class CoreIntegrationKeyringContractTest : IntegrationKeyringContract() {
    override fun backend(): Backend = CoreBackend()
}

class SampleIntegrationKeyringContractTest : IntegrationKeyringContract() {
    override fun backend(): Backend = SampleBackend()
}

class CoreRoomAdminContractTest : RoomAdminContract() {
    override fun backend(): Backend = CoreBackend()
}

class SampleRoomAdminContractTest : RoomAdminContract() {
    override fun backend(): Backend = SampleBackend()
}

class CoreStickerBoardContractTest : StickerBoardContract() {
    override fun backend(): Backend = CoreBackend()
}

class SampleStickerBoardContractTest : StickerBoardContract() {
    override fun backend(): Backend = SampleBackend()
}

class CoreAvatarEditingContractTest : AvatarEditingContract() {
    override fun backend(): Backend = CoreBackend()
}

class SampleAvatarEditingContractTest : AvatarEditingContract() {
    override fun backend(): Backend = SampleBackend()
}

class CoreMediaPostingContractTest : MediaPostingContract() {
    override fun backend(): Backend = CoreBackend()
}

class SampleMediaPostingContractTest : MediaPostingContract() {
    override fun backend(): Backend = SampleBackend()
}

class CoreCardTilesContractTest : CardTilesContract() {
    override fun backend(): Backend = CoreBackend()
}

class SampleCardTilesContractTest : CardTilesContract() {
    override fun backend(): Backend = SampleBackend()
}

class CoreFeedbackReaderContractTest : FeedbackReaderContract() {
    override fun backend(): Backend = CoreBackend()
}

class SampleFeedbackReaderContractTest : FeedbackReaderContract() {
    override fun backend(): Backend = SampleBackend()
}

class CorePlaceSearchContractTest : PlaceSearchContract() {
    override fun backend(): Backend = CoreBackend()
}

class SamplePlaceSearchContractTest : PlaceSearchContract() {
    override fun backend(): Backend = SampleBackend()
}

class CoreAppUpdatesContractTest : AppUpdatesContract() {
    override fun backend(): Backend = CoreBackend()
}

class SampleAppUpdatesContractTest : AppUpdatesContract() {
    override fun backend(): Backend = SampleBackend()
}
