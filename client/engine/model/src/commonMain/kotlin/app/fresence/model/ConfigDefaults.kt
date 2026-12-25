package app.fresence.model

import fresence.local.v1.Config

val Config.detectsDnd: Boolean get() = detect_dnd != false

fun Config.mutes(room: RoomId): Boolean = room.bytes.hex() in muted_rooms

fun Config.withMute(room: RoomId, muted: Boolean): Config = copy(muted_rooms = muted_rooms.toggled(room.bytes.hex(), muted))

fun Config.sharesPlayer(id: String, known: Boolean): Boolean = if (known) id !in players_off else id in players

fun Config.withPlayer(id: String, on: Boolean, known: Boolean): Config =
    if (known) copy(players_off = players_off.toggled(id, !on)) else copy(players = players.toggled(id, on))

fun Config.sharesApp(id: String): Boolean = id in shown_apps

fun Config.withShownApp(id: String, on: Boolean): Config = copy(shown_apps = shown_apps.toggled(id, on))

private fun List<String>.toggled(id: String, on: Boolean): List<String> = if (on) (this + id).distinct() else this - id
