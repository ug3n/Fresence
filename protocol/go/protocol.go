package protocol

//go:generate go tool go-jsonschema --only-models --tags json --package protocol --capitalization ID,URL,MS --resolve-extension json --output types.go ../json/schema/common.json ../json/schema/feedback.json ../json/schema/helper.json ../json/schema/local_api.json
//go:generate go run ./internal/kotlingen

const (
	MaxBlobBytes         = 16 << 20
	DeliveryBlobMaxBytes = 64 << 10
	HeartbeatSeconds     = 45

	FeedOpMaxBytes       = 32 << 10
	FeedSlotsPerRoom     = 2048
	FeedBytesPerRoom     = 1 << 20
	FeedKeysMailMaxBytes = 64 << 10
)

// What a viewer takes from a card, whoever sent it; lengths are in UTF-16 units.
const (
	CardGridCols        = 4
	CardRowGridRows     = 1
	CardDetailGridRows  = 4
	CardNameMaxChars    = 64
	CardTextMaxChars    = 256
	CardURLMaxChars     = 2048
	CardDevicesMax      = 16
	CardFormsMax        = 8
	CardComputerElemMax = 3
	CardSeasonYearMin   = 2026
	CardSeasonYearMax   = 2100
)

// What a viewer takes from a custom tile's scene; a scene over one of these draws the widget's fallback.
const (
	SceneVersion          = 1
	SceneMaxBytes         = 8 * 1024
	SceneMaxNodes         = 200
	SceneMaxLoopKeys      = 400
	SceneMaxGoo           = 4
	SceneMaxGooBlobs      = 12
	SceneMaxTextChars     = 1000
	SceneMaxPathBytes     = 2 * 1024
	SceneMaxTapValueBytes = 64
	SectionScenesMaxBytes = 40 * 1024
)

// A custom tile's program as its owner keeps it in account data.
const (
	TileProgramsMax     = 12
	TileCodeMaxBytes    = 16 * 1024
	TileProgramMaxBytes = 20 * 1024
	TileNameMaxChars    = 64
	TileStateMaxBytes   = 2 * 1024
	TileDraftsMax       = 12
	TileNoteMaxChars    = 120
	TileWishesMax       = 12
	TileWishMaxChars    = 1000
)

// A card the account keeps with the programs of its custom tiles. It takes any legal card; a card the agent makes has
// the narrower AgentCard bounds, checked where it is put.
const (
	SavedCardsMax         = 24
	SavedCardTilesMax     = TileProgramsMax
	AgentCardTilesMax     = 8
	AgentCardMaxBytes     = 64 * 1024
	SavedCardMaxBytes     = SavedCardTilesMax*TileProgramMaxBytes + 32*1024
	SavedCardNameMaxChars = 40
	SavedCardPlanMaxChars = 2000
)

// The room objects of a tile that friends act on, encoded; a body over its bound is neither sent nor read. A tile with
// drag gets the stroke and drawing limits instead of the value and state ones.
const (
	TileViewMaxBytes         = TileProgramMaxBytes
	TileSnapshotMaxBytes     = 28 * 1024
	TileSharedDataMaxBytes   = 8 * 1024
	TileDrawingStateMaxBytes = 16 * 1024
	TileTouchesMaxBytes      = 8 * 1024
	TileTouchesMax           = 100
	TileValueMaxBytes        = 64
	TileStrokeMaxBytes       = 512
	TileTouchAheadMaxSeconds = 5 * 60
	TileOwnerTouchHoldMillis = 10_000
)

// A tile of the kind ProgramTile (tile.proto). A packed body is raw DEFLATE; whoever unpacks it stops at the second bound.
const (
	TileFormat                = 1
	TileArtMaxPackedBytes     = 64 * 1024
	TileArtMaxUnpackedBytes   = 512 * 1024
	TileArtPicturesMax        = 4
	TileArtGlyphSetsMax       = 4
	TileMomentsMax            = 96
	TileSourceMaxBytes        = 32 * 1024
	TileInputMaxBytes         = 16 * 1024
	TileCodeMaxPackedBytes    = 16 * 1024
	TileCodeMaxUnpackedBytes  = 64 * 1024
	TileKnobsMax              = 2
	TileSharedMaxBytes        = 16 * 1024
	TileAskedMaxBytes         = 800
	TileRecordFieldsMax       = 4
	TileRecordTextMaxChars    = 200
	TileFriendRecordsPerDay   = 50 // of one friend on one tile; a touch past it is folded into nothing
	TileRecordsObjectMaxBytes = 64 * 1024
	TileRecordsMaxBytes       = 1024 * 1024
	AccountRecordsMaxBytes    = 4 * 1024 * 1024
	AccountRecordsMaxObjects  = 500
	TileFactsMax              = 8
	TileFactTextMaxChars      = 80 // of a label, a unit, a text and a choice
	TileFactsMaxBytes         = 1024
	OffCardTilesMax           = 12
	TilesPlacedMax            = 64
)

// What one size of a canvas may cost, about three times the dearest accepted drawing (0.3 s on a weak phone). An area is in
// areas of the tile. The nesting stays far below the 100 levels a protobuf reader takes, at two a group.
const (
	CanvasOpsMax          = 1500
	CanvasSegmentsMax     = 12000
	CanvasDepthMax        = 16
	CanvasLayersAreaMax   = 48
	CanvasBlursMax        = 64
	CanvasBlurMaxRadius   = 40 // units
	CanvasNoiseAreaMax    = 48 // area times octaves
	CanvasNoiseOctavesMax = 4
	CanvasPatternCellsMax = 16000 // of one paint
	CanvasDashesMax       = 2000  // of all strokes
	CanvasBitmapCellsMax  = 16384
	CanvasCharsMax        = 1000
)
