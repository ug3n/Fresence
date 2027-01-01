package app.fresence.model

import app.fresence.model.scene.CustomCards
import app.fresence.model.scene.CustomTiles
import app.fresence.model.tiles.TileJournal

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
    val tileJournal: TileJournal
    val customCards: CustomCards
}
