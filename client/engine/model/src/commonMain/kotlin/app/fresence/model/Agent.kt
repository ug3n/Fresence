package app.fresence.model

import app.fresence.model.scene.CustomCards
import app.fresence.model.scene.CustomTiles

interface Agent :
    ModelSource,
    AccountEditing,
    PendingWrites,
    DeviceLinking,
    IntegrationKeyring,
    RoomAdmin,
    StickerBoard,
    AvatarEditing,
    MediaPosting,
    CardTiles,
    FeedbackReader,
    AppUpdates,
    PlaceSearch {
    val customTiles: CustomTiles
    val tileJournal: TileJournal get() = NoTileJournal
    val customCards: CustomCards
}
