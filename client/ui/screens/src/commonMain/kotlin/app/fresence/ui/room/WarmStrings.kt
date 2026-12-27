package app.fresence.ui.room

import app.fresence.ui.resources.Res
import app.fresence.ui.resources.account_rename
import app.fresence.ui.resources.avatar_title
import app.fresence.ui.resources.card_change_photo
import app.fresence.ui.resources.card_edit
import app.fresence.ui.resources.card_editor_scope_own_state
import app.fresence.ui.resources.card_editor_title
import app.fresence.ui.resources.card_editor_unpublished_title
import app.fresence.ui.resources.card_editor_use_main
import app.fresence.ui.resources.devices_scope_all
import app.fresence.ui.resources.hold_hide
import app.fresence.ui.resources.hold_hides_all
import app.fresence.ui.resources.hold_sticker
import app.fresence.ui.resources.hold_sticker_full
import app.fresence.ui.resources.incognito_15m
import app.fresence.ui.resources.incognito_1h
import app.fresence.ui.resources.incognito_3h
import app.fresence.ui.resources.incognito_edit_note
import app.fresence.ui.resources.incognito_morning
import app.fresence.ui.resources.incognito_no_end
import app.fresence.ui.resources.incognito_unit_hour
import app.fresence.ui.resources.incognito_unit_hours
import app.fresence.ui.resources.incognito_unit_min
import app.fresence.ui.resources.incognito_unit_morning
import app.fresence.ui.resources.incognito_until
import app.fresence.ui.resources.incognito_with_note
import app.fresence.ui.resources.invite_no_limit
import app.fresence.ui.resources.invite_people
import app.fresence.ui.resources.member_me
import app.fresence.ui.resources.member_unnamed
import app.fresence.ui.resources.pack_developer
import app.fresence.ui.resources.pack_friends
import app.fresence.ui.resources.packs_current
import app.fresence.ui.resources.packs_open
import app.fresence.ui.resources.room_invite
import app.fresence.ui.resources.room_join
import app.fresence.ui.resources.room_leave
import app.fresence.ui.resources.room_new
import app.fresence.ui.resources.room_rename
import app.fresence.ui.resources.roompage_admin
import app.fresence.ui.resources.roompage_admin_line
import app.fresence.ui.resources.roompage_deleted
import app.fresence.ui.resources.roompage_hidden
import app.fresence.ui.resources.roompage_incognito
import app.fresence.ui.resources.roompage_invites
import app.fresence.ui.resources.roompage_left_fresence
import app.fresence.ui.resources.roompage_link_by
import app.fresence.ui.resources.roompage_link_by_you
import app.fresence.ui.resources.roompage_link_used
import app.fresence.ui.resources.roompage_mute
import app.fresence.ui.resources.roompage_online
import app.fresence.ui.resources.roompage_revoke
import app.fresence.ui.resources.status_seen
import app.fresence.uikit.resources.action_back
import app.fresence.uikit.resources.date_named
import app.fresence.uikit.resources.date_named_year
import app.fresence.uikit.resources.date_short
import app.fresence.uikit.resources.date_short_year
import app.fresence.uikit.resources.date_with_weekday
import app.fresence.uikit.resources.decimal_separator
import app.fresence.uikit.resources.loadPluralString
import app.fresence.uikit.resources.loadString
import app.fresence.uikit.time.warmAgoAndLeftTexts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.StringResource
import app.fresence.card.resources.Res as CardRes
import app.fresence.card.resources.allPluralStringResources as cardPlurals
import app.fresence.card.resources.allStringResources as cardStrings
import app.fresence.uikit.resources.Res as KitRes

private val EditorStrings: List<StringResource> = listOf(
    KitRes.string.action_back, Res.string.card_editor_title, Res.string.card_editor_use_main, Res.string.card_editor_scope_own_state,
    Res.string.card_editor_unpublished_title, Res.string.avatar_title, Res.string.devices_scope_all, Res.string.packs_open,
    Res.string.packs_current, Res.string.pack_friends, Res.string.pack_developer,
)

private val HoldMenuStrings: List<StringResource> = listOf(
    Res.string.hold_hide, Res.string.hold_hides_all, Res.string.hold_sticker,
    Res.string.hold_sticker_full, Res.string.card_edit, Res.string.card_change_photo, Res.string.account_rename, Res.string.incognito_no_end,
    Res.string.incognito_with_note, Res.string.incognito_edit_note, Res.string.incognito_15m,
    Res.string.incognito_1h, Res.string.incognito_3h, Res.string.incognito_morning,
    Res.string.incognito_unit_min, Res.string.incognito_unit_hour,
    Res.string.incognito_unit_hours, Res.string.incognito_unit_morning,
)

private val RoomPageStrings: List<StringResource> = listOf(
    KitRes.string.action_back, Res.string.room_invite, Res.string.room_new, Res.string.room_join, Res.string.room_rename, Res.string.member_me,
    Res.string.member_unnamed,
    Res.string.status_seen, Res.string.roompage_online, Res.string.roompage_hidden,
    Res.string.roompage_deleted, Res.string.roompage_left_fresence, Res.string.roompage_admin, Res.string.roompage_admin_line,
    Res.string.roompage_invites, Res.string.room_leave,
    Res.string.invite_no_limit,
    Res.string.roompage_link_by_you, Res.string.roompage_link_by, Res.string.roompage_revoke,
    Res.string.roompage_mute, Res.string.roompage_incognito, Res.string.incognito_until, Res.string.incognito_no_end,
)

private val TileFormatStrings: List<StringResource> = listOf(
    KitRes.string.date_short,
    KitRes.string.date_short_year,
    KitRes.string.date_named,
    KitRes.string.date_named_year,
    KitRes.string.date_with_weekday,
    KitRes.string.decimal_separator,
)

suspend fun warmRoomPageStrings() = withContext(Dispatchers.Default) {
    RoomPageStrings.forEach { loadString(it) }
    listOf(Res.plurals.invite_people, Res.plurals.roompage_link_used).forEach { loadPluralString(it, 1) }
    warmAgoAndLeftTexts()
}

suspend fun warmEditorStrings() = withContext(Dispatchers.Default) {
    EditorStrings.forEach { loadString(it) }
    HoldMenuStrings.forEach { loadString(it) }
    warmAgoAndLeftTexts()
    TileFormatStrings.forEach { loadString(it) }
    CardRes.cardStrings.values.forEach { loadString(it) }
    CardRes.cardPlurals.values.forEach { loadPluralString(it, 1) }
}
