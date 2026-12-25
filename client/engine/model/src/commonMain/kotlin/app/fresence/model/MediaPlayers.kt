package app.fresence.model

fun isKnownPlayer(vararg ids: String?): Boolean = ids.any { it != null && appCatalog.isKnownPlayer(it) }

fun isMediaSite(address: String?): Boolean = appCatalog.isMediaSite(address)

fun isVideoSite(address: String?): Boolean = appCatalog.isVideoSite(address)

fun smtcAppName(appId: String): String? = appCatalog.smtcName(appId)

fun isMprisMusicPlayer(player: String): Boolean = appCatalog.isMprisMusicPlayer(player)
