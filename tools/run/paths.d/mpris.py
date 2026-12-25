"""A stand-in media player on the session bus of one desktop instance of tools/run/paths, under the name of a player the app
knows: it shows no other.

It plays whatever the file in argv[1] names (artist on the first line, title on the second, then optionally a cover url, a
page url and the length in seconds, 0 for none), announces a change of the file as a track change and leaves the bus when
the file is gone. The position runs from the change. With a page url it is a browser rather than Spotify.
"""
import sys
import time
from pathlib import Path

import dbus
import dbus.mainloop.glib
import dbus.service
from gi.repository import GLib

PLAYER = "org.mpris.MediaPlayer2.Player"
ROOT = "org.mpris.MediaPlayer2"
POLL_MS = 200
track_file = Path(sys.argv[1])


class Player(dbus.service.Object):
    def __init__(self, bus):
        self.track = self.read()
        self.app = "firefox" if self.track[3] else "spotify"
        self.name = dbus.service.BusName(f"{ROOT}.{self.app}", bus)
        super().__init__(bus, "/org/mpris/MediaPlayer2")
        self.number = 1
        self.since = time.monotonic()

    def read(self):
        return (track_file.read_text().split("\n") + ["", "", ""])[:5]

    def properties(self, interface):
        if interface == ROOT:
            return {"Identity": self.app.title(), "DesktopEntry": self.app}
        artist, title, art, url, seconds = self.track
        length = int(seconds or 200) * 1_000_000
        extra = {key: value for key, value in (("mpris:artUrl", art), ("xesam:url", url),
                                              ("mpris:length", dbus.Int64(length))) if value}
        metadata = dbus.Dictionary({
            "mpris:trackid": dbus.ObjectPath(f"/track/{self.number}"),
            "xesam:title": title,
            "xesam:artist": dbus.Array([artist], signature="s"),
            **extra,
        }, signature="sv")
        return {"PlaybackStatus": "Playing", "Metadata": metadata, "Position": dbus.Int64((time.monotonic() - self.since) * 1_000_000), "CanControl": False}

    @dbus.service.method(dbus.PROPERTIES_IFACE, in_signature="ss", out_signature="v")
    def Get(self, interface, name):
        return self.properties(interface)[name]

    @dbus.service.method(dbus.PROPERTIES_IFACE, in_signature="s", out_signature="a{sv}")
    def GetAll(self, interface):
        return self.properties(interface)

    @dbus.service.signal(dbus.PROPERTIES_IFACE, signature="sa{sv}as")
    def PropertiesChanged(self, interface, changed, invalidated):
        pass

    def poll(self):
        if not track_file.exists():
            loop.quit()
            return False
        track = self.read()
        if track != self.track:
            self.track, self.number, self.since = track, self.number + 1, time.monotonic()
            self.PropertiesChanged(PLAYER, self.properties(PLAYER), [])
        return True


dbus.mainloop.glib.DBusGMainLoop(set_as_default=True)
loop = GLib.MainLoop()
player = Player(dbus.SessionBus())
GLib.timeout_add(POLL_MS, player.poll)
loop.run()
