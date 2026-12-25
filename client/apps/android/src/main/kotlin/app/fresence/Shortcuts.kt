package app.fresence

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat

internal const val ACTION_TAKE_PHOTO = "app.fresence.action.TAKE_PHOTO"

internal fun publishShortcuts(context: Context) {
    val incognito = ShortcutInfoCompat.Builder(context, "incognito")
        .setShortLabel(context.getString(R.string.shortcut_incognito))
        .setLongLabel(context.getString(R.string.shortcut_incognito_long))
        .setIcon(IconCompat.createWithResource(context, R.drawable.ic_tile_incognito))
        .setIntent(Intent(Intent.ACTION_VIEW).setClass(context, IncognitoShortcutActivity::class.java))
        .build()
    ShortcutManagerCompat.setDynamicShortcuts(context, listOf(incognito))
}
