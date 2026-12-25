package app.fresence.ui.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import app.fresence.card.resources.tile_unrecognized
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.label
import app.fresence.model.ClientError
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.background_clip
import app.fresence.ui.resources.background_game
import app.fresence.ui.resources.background_missing_clip
import app.fresence.ui.resources.background_missing_game
import app.fresence.ui.resources.background_missing_music
import app.fresence.ui.resources.background_missing_photo
import app.fresence.ui.resources.background_music
import app.fresence.ui.resources.background_photo
import app.fresence.ui.resources.background_url
import app.fresence.ui.resources.card_editor_changes_not_saved
import app.fresence.ui.resources.card_editor_return
import app.fresence.ui.resources.card_editor_save_offline
import app.fresence.ui.resources.card_editor_save_too_large
import app.fresence.ui.resources.card_editor_switch_back
import app.fresence.ui.resources.editor_date
import app.fresence.ui.resources.editor_group_activity
import app.fresence.ui.resources.editor_group_photo
import app.fresence.ui.resources.editor_group_system
import app.fresence.ui.resources.editor_group_time
import app.fresence.ui.resources.editor_value_kind_command
import app.fresence.ui.resources.editor_value_kind_fill
import app.fresence.ui.resources.editor_value_kind_text
import app.fresence.ui.resources.form_banner
import app.fresence.ui.resources.form_board
import app.fresence.ui.resources.form_chip
import app.fresence.ui.resources.form_clock
import app.fresence.ui.resources.form_cover
import app.fresence.ui.resources.form_day
import app.fresence.ui.resources.form_dial
import app.fresence.ui.resources.form_face
import app.fresence.ui.resources.form_figure
import app.fresence.ui.resources.form_fir
import app.fresence.ui.resources.form_globe
import app.fresence.ui.resources.form_hero
import app.fresence.ui.resources.form_moon
import app.fresence.ui.resources.form_number
import app.fresence.ui.resources.form_player
import app.fresence.ui.resources.form_poster
import app.fresence.ui.resources.form_rating
import app.fresence.ui.resources.form_ring
import app.fresence.ui.resources.form_sky
import app.fresence.ui.resources.form_sleeve
import app.fresence.ui.resources.form_sun
import app.fresence.ui.resources.form_tangerine
import app.fresence.ui.resources.form_temp
import app.fresence.ui.resources.form_text
import app.fresence.ui.resources.form_timer
import app.fresence.ui.resources.form_vinyl
import app.fresence.ui.resources.form_wave
import app.fresence.ui.resources.on_missing_dim
import app.fresence.ui.resources.on_missing_hide
import app.fresence.ui.resources.shape_circle
import app.fresence.ui.resources.shape_clover
import app.fresence.ui.resources.shape_cookie
import app.fresence.ui.resources.shape_heart
import app.fresence.ui.resources.shape_rounded
import app.fresence.ui.resources.time_mode_auto
import app.fresence.ui.resources.time_mode_since
import app.fresence.ui.resources.time_mode_until
import app.fresence.ui.resources.type_air
import app.fresence.ui.resources.type_photos_gallery
import app.fresence.ui.viewmodel.roomErrorText
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.Notice
import app.fresence.uikit.NoticeKind
import app.fresence.uikit.NoticeResult
import app.fresence.uikit.describe
import app.fresence.uikit.errorDetails
import app.fresence.uikit.limitText
import app.fresence.uikit.resources.action_copy
import app.fresence.uikit.resources.loadString
import fresence.content.v1.Form
import fresence.content.v1.OnMissing
import fresence.content.v1.TileShape
import fresence.content.v1.TimeMode
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import app.fresence.card.resources.Res as CardRes
import app.fresence.uikit.resources.Res as KitRes

val WidgetKind.galleryLabel: StringResource
    get() = when (this) {
        WidgetKind.AIR -> Res.string.type_air
        WidgetKind.PHOTOS -> Res.string.type_photos_gallery
        else -> label
    }

val Form.label: StringResource
    get() = when (this) {
        Form.FORM_RING -> Res.string.form_ring
        Form.FORM_DIAL -> Res.string.form_dial
        Form.FORM_CHIP -> Res.string.form_chip
        Form.FORM_FACE -> Res.string.form_face
        Form.FORM_FIGURE -> Res.string.form_figure
        Form.FORM_NUMBER -> Res.string.form_number
        Form.FORM_TEXT -> Res.string.form_text
        Form.FORM_CLOCK -> Res.string.form_clock
        Form.FORM_BANNER -> Res.string.form_banner
        Form.FORM_SKY -> Res.string.form_sky
        Form.FORM_TEMP -> Res.string.form_temp
        Form.FORM_MOON -> Res.string.form_moon
        Form.FORM_SUN -> Res.string.form_sun
        Form.FORM_COVER -> Res.string.form_cover
        Form.FORM_POSTER -> Res.string.form_poster
        Form.FORM_VINYL -> Res.string.form_vinyl
        Form.FORM_SLEEVE -> Res.string.form_sleeve
        Form.FORM_WAVE -> Res.string.form_wave
        Form.FORM_PLAYER -> Res.string.form_player
        Form.FORM_TIMER -> Res.string.form_timer
        Form.FORM_HERO -> Res.string.form_hero
        Form.FORM_BOARD -> Res.string.form_board
        Form.FORM_RATING -> Res.string.form_rating
        Form.FORM_DAY -> Res.string.form_day
        Form.FORM_GLOBE -> Res.string.form_globe
        Form.FORM_TANGERINE -> Res.string.form_tangerine
        Form.FORM_FIR -> Res.string.form_fir
        else -> CardRes.string.tile_unrecognized
    }

val TileShape.label: StringResource
    get() = when (this) {
        TileShape.TILE_SHAPE_ROUNDED -> Res.string.shape_rounded
        TileShape.TILE_SHAPE_CIRCLE -> Res.string.shape_circle
        TileShape.TILE_SHAPE_COOKIE -> Res.string.shape_cookie
        TileShape.TILE_SHAPE_CLOVER -> Res.string.shape_clover
        TileShape.TILE_SHAPE_HEART -> Res.string.shape_heart
        else -> CardRes.string.tile_unrecognized
    }

val GalleryGroup.label: StringResource
    get() = when (this) {
        GalleryGroup.SYSTEM -> Res.string.editor_group_system
        GalleryGroup.ACTIVITY -> Res.string.editor_group_activity
        GalleryGroup.TIME -> Res.string.editor_group_time
        GalleryGroup.PHOTO -> Res.string.editor_group_photo
    }

val ValueKind.label: StringResource
    get() = when (this) {
        ValueKind.TEXT -> Res.string.editor_value_kind_text
        ValueKind.DATE -> Res.string.editor_date
        ValueKind.FILL -> Res.string.editor_value_kind_fill
        ValueKind.COMMAND -> Res.string.editor_value_kind_command
    }

val TimeMode.label: StringResource
    get() = when (this) {
        TimeMode.TIME_MODE_AUTO -> Res.string.time_mode_auto
        TimeMode.TIME_MODE_UNTIL -> Res.string.time_mode_until
        TimeMode.TIME_MODE_SINCE -> Res.string.time_mode_since
        else -> CardRes.string.tile_unrecognized
    }

val OnMissing.label: StringResource
    get() = when (this) {
        OnMissing.ON_MISSING_DIM -> Res.string.on_missing_dim
        OnMissing.ON_MISSING_HIDE -> Res.string.on_missing_hide
        else -> CardRes.string.tile_unrecognized
    }

val BackgroundKind.label: StringResource
    get() = when (this) {
        BackgroundKind.MUSIC -> Res.string.background_music
        BackgroundKind.GAME -> Res.string.background_game
        BackgroundKind.PHOTO -> Res.string.background_photo
        BackgroundKind.CLIP -> Res.string.background_clip
        BackgroundKind.URL -> Res.string.background_url
    }

val BackgroundKind.missing: StringResource?
    get() = when (this) {
        BackgroundKind.MUSIC -> Res.string.background_missing_music
        BackgroundKind.GAME -> Res.string.background_missing_game
        BackgroundKind.PHOTO -> Res.string.background_missing_photo
        BackgroundKind.CLIP -> Res.string.background_missing_clip
        BackgroundKind.URL -> null
    }

val BackgroundKind.symbol: String
    get() = when (this) {
        BackgroundKind.MUSIC -> "music_note"
        BackgroundKind.GAME -> "sports_esports"
        BackgroundKind.PHOTO -> "photo_camera"
        BackgroundKind.CLIP -> "video_camera_front"
        BackgroundKind.URL -> "link"
    }

val PopularIcons = listOf(
    "planner_review", "memory", "storage", "speed", "battery_full", "schedule", "alarm", "event_busy",
    "web_asset", "apps", "terminal", "code", "desktop_windows", "inventory_2", "music_note", "sports_esports",
    "mood", "location_on", "favorite", "bolt", "coffee", "work", "home", "bedtime",
)

@Composable
internal fun EditorSavingNotice(saves: EditorSaves, open: (EditorScope) -> Unit) {
    val runner = LocalRunner.current
    val latestOpen by rememberUpdatedState(open)
    saves.events.firstOrNull()?.let { event ->
        LaunchedEffect(event) {
            when (event) {
                is EditorEvent.Reverted -> {
                    val action = loadString(if (event.inEditor) Res.string.card_editor_switch_back else Res.string.card_editor_return)
                    val result = runner.notices.show(Notice(loadString(Res.string.card_editor_changes_not_saved), action, NoticeKind.ERROR))
                    if (result == NoticeResult.ACTION) latestOpen(event.scope)
                }
                is EditorEvent.TuneRefused -> runner.offer(describe(event.error), loadString(KitRes.string.action_copy), NoticeKind.ERROR) {
                    runner.copy(errorDetails(event.error))
                }
            }
            saves.consumed(event)
        }
    }
}

internal fun saveLimitText(error: ClientError.Limit): StringResource = when {
    error.reason == "too_large" || error.reason.endsWith("_too_large") -> Res.string.card_editor_save_too_large
    else -> limitText(error)
}

@Composable
internal fun saveRefusalText(error: ClientError): String = when (error) {
    is ClientError.Limit -> stringResource(saveLimitText(error))
    ClientError.Offline, ClientError.NotSent -> stringResource(Res.string.card_editor_save_offline)
    else -> roomErrorText(error)
}
