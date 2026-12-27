package app.fresence.ui.room

import androidx.compose.ui.geometry.Offset
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.card_edit
import app.fresence.ui.resources.hold_hide
import app.fresence.ui.resources.hold_sticker
import app.fresence.ui.resources.incognito_show
import fresence.local.v1.OwnQuickAction
import fresence.local.v1.QuickActions
import org.jetbrains.compose.resources.StringResource

internal enum class QuickAction(val symbol: String, val label: StringResource) {
    EDIT("edit", Res.string.card_edit),
    HIDE("visibility_off", Res.string.hold_hide),
    SHOW("visibility", Res.string.incognito_show),
    STICKER("sticky_note_2", Res.string.hold_sticker),
}

internal fun QuickActions.on(target: HoldTarget, hidden: Boolean, computer: Boolean): QuickAction? = when (target) {
    is HoldTarget.Friend -> QuickAction.STICKER.takeIf { sticker }
    HoldTarget.Own -> when (own) {
        OwnQuickAction.OWN_QUICK_ACTION_UNSPECIFIED -> QuickAction.EDIT.takeIf { computer }
        OwnQuickAction.OWN_QUICK_ACTION_NONE -> null
        OwnQuickAction.OWN_QUICK_ACTION_EDIT -> QuickAction.EDIT
        OwnQuickAction.OWN_QUICK_ACTION_HIDE -> if (hidden) QuickAction.SHOW else QuickAction.HIDE
    }
}

internal fun QuickActions.waitsForPointer(target: HoldTarget): Boolean = target == HoldTarget.Own && own == OwnQuickAction.OWN_QUICK_ACTION_UNSPECIFIED

internal fun HoldMenu.runQuick(action: QuickAction, target: HoldTarget, held: HeldCard, at: Offset?) {
    when (action) {
        QuickAction.EDIT -> onPick(HoldItem.EditCard)
        QuickAction.HIDE -> showAt(held, at, HoldStep.HIDE)
        QuickAction.SHOW -> showAt(held, at)
        QuickAction.STICKER -> held.coordinates?.let { writeSticker(target as HoldTarget.Friend, it) }
    }
}
