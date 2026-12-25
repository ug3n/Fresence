# The Linux tray of an offload host: a StatusNotifierItem with a dbusmenu, both on the session bus.
# The state and the switch go through `sudo -n fresence-offload`, which join-linux.sh lets this user run without a password.
import os
import sys

import gi

gi.require_version("Gio", "2.0")
from gi.repository import Gio, GLib  # noqa: E402

CONTROL = "/usr/local/sbin/fresence-offload"
ICONS = os.path.dirname(os.path.abspath(__file__))
SINGLE_INSTANCE = "app.fresence.OffloadTray"
ITEM_PATH = "/StatusNotifierItem"
MENU_PATH = "/MenuBar"
WATCHER = "org.kde.StatusNotifierWatcher"
REFRESH_S = 20
READ_TIMEOUT_S = 60

ITEM_XML = """
<node><interface name="org.kde.StatusNotifierItem">
  <property name="Category" type="s" access="read"/>
  <property name="Id" type="s" access="read"/>
  <property name="Title" type="s" access="read"/>
  <property name="Status" type="s" access="read"/>
  <property name="IconName" type="s" access="read"/>
  <property name="IconThemePath" type="s" access="read"/>
  <property name="ToolTip" type="(sa(iiay)ss)" access="read"/>
  <property name="ItemIsMenu" type="b" access="read"/>
  <property name="Menu" type="o" access="read"/>
  <method name="Activate"><arg type="i" direction="in"/><arg type="i" direction="in"/></method>
  <method name="SecondaryActivate"><arg type="i" direction="in"/><arg type="i" direction="in"/></method>
  <method name="ContextMenu"><arg type="i" direction="in"/><arg type="i" direction="in"/></method>
  <method name="Scroll"><arg type="i" direction="in"/><arg type="s" direction="in"/></method>
  <signal name="NewIcon"/>
  <signal name="NewTitle"/>
  <signal name="NewToolTip"/>
  <signal name="NewStatus"><arg type="s"/></signal>
</interface></node>"""

MENU_XML = """
<node><interface name="com.canonical.dbusmenu">
  <property name="Version" type="u" access="read"/>
  <property name="Status" type="s" access="read"/>
  <property name="TextDirection" type="s" access="read"/>
  <method name="GetLayout">
    <arg type="i" direction="in"/><arg type="i" direction="in"/><arg type="as" direction="in"/>
    <arg type="u" direction="out"/><arg type="(ia{sv}av)" direction="out"/>
  </method>
  <method name="GetGroupProperties">
    <arg type="ai" direction="in"/><arg type="as" direction="in"/><arg type="a(ia{sv})" direction="out"/>
  </method>
  <method name="GetProperty">
    <arg type="i" direction="in"/><arg type="s" direction="in"/><arg type="v" direction="out"/>
  </method>
  <method name="Event">
    <arg type="i" direction="in"/><arg type="s" direction="in"/><arg type="v" direction="in"/><arg type="u" direction="in"/>
  </method>
  <method name="EventGroup">
    <arg type="a(isvu)" direction="in"/><arg type="ai" direction="out"/>
  </method>
  <method name="AboutToShow"><arg type="i" direction="in"/><arg type="b" direction="out"/></method>
  <method name="AboutToShowGroup">
    <arg type="ai" direction="in"/><arg type="ai" direction="out"/><arg type="ai" direction="out"/>
  </method>
  <signal name="LayoutUpdated"><arg type="u"/><arg type="i"/></signal>
</interface></node>"""

ICON_STATES = ("off", "idle", "working")


def log(event, **fields):
    print(event, *(f"{key}={value}" for key, value in fields.items()), file=sys.stderr, flush=True)


class Tray:
    def __init__(self, loop):
        self.loop = loop
        self.bus = Gio.bus_get_sync(Gio.BusType.SESSION)
        self.state = "idle"
        self.lines = ["Starting up"]
        self.switching = False
        self.updating = False
        self.update_note = ""
        self.reading = None
        self.read_started = 0
        self.revision = 1
        self.actions = {}
        self.item_name = f"org.kde.StatusNotifierItem-{os.getpid()}-1"
        item = Gio.DBusNodeInfo.new_for_xml(ITEM_XML).interfaces[0]
        menu = Gio.DBusNodeInfo.new_for_xml(MENU_XML).interfaces[0]
        self.bus.register_object(ITEM_PATH, item, self.item_call, self.item_property, None)
        self.bus.register_object(MENU_PATH, menu, self.menu_call, self.menu_property, None)
        Gio.bus_own_name_on_connection(self.bus, self.item_name, Gio.BusNameOwnerFlags.NONE, None, None)
        Gio.bus_watch_name_on_connection(self.bus, WATCHER, Gio.BusNameWatcherFlags.NONE, self.register, None)
        self.read()
        GLib.timeout_add_seconds(1, self.tick)

    def register(self, *_):
        self.bus.call(WATCHER, "/StatusNotifierWatcher", WATCHER, "RegisterStatusNotifierItem",
                      GLib.Variant("(s)", (self.item_name,)), None, Gio.DBusCallFlags.NONE, -1, None,
                      lambda bus, result: self.registered(bus, result))

    def registered(self, bus, result):
        try:
            bus.call_finish(result)
        except GLib.Error as error:
            log("offload_tray_register_failed", error=error.message)

    def run(self, args, done):
        process = Gio.Subprocess.new(["sudo", "-n", CONTROL, *args],
                                     Gio.SubprocessFlags.STDOUT_PIPE | Gio.SubprocessFlags.STDERR_MERGE)
        process.communicate_utf8_async(None, None, lambda p, result: done(p, *p.communicate_utf8_finish(result)[1:]))
        return process

    def read(self):
        self.read_started = GLib.get_monotonic_time()
        self.reading = self.run(["status", "--tray"], self.read_done)

    def read_done(self, process, out, _):
        self.reading = None
        lines = [line.strip() for line in (out or "").splitlines() if line.strip()]
        if process.get_exit_status() != 0 or not lines or not lines[0].startswith("state="):
            log("offload_tray_read_failed", exit=process.get_exit_status(), output=" | ".join(lines[-3:]))
            self.state, self.lines = "idle", ["Status unavailable"]
        else:
            self.state = lines[0].removeprefix("state=")
            self.lines = lines[1:] or [self.state]
        self.changed()

    def tick(self):
        now = GLib.get_monotonic_time()
        if self.reading and now - self.read_started > READ_TIMEOUT_S * 1_000_000:
            log("offload_tray_read_timed_out")
            self.reading.force_exit()
        elif not self.reading and not self.switching and now - self.read_started >= REFRESH_S * 1_000_000:
            self.read()
        return True

    def switch(self, args):
        if self.switching:
            return
        self.switching = True
        self.updating = args == ["update"]
        self.update_note = ""
        log("offload_tray_switch", action=" ".join(args))
        self.changed()
        self.run(args, self.switch_done)

    def switch_done(self, process, out, _):
        self.switching = False
        lines = (out or "").strip().splitlines()
        if process.get_exit_status() != 0:
            log("offload_tray_switch_failed", exit=process.get_exit_status(), output=" | ".join(lines[-3:]))
        if self.updating and process.get_exit_status() != 0:
            self.update_note = lines[-1] if lines else "Update failed"
        self.updating = False
        self.read()

    def title(self):
        if self.switching:
            return "Switching..."
        return self.lines[0]

    def changed(self):
        self.revision += 1
        for signal in ("NewIcon", "NewTitle", "NewToolTip"):
            self.bus.emit_signal(None, ITEM_PATH, "org.kde.StatusNotifierItem", signal, None)
        self.bus.emit_signal(None, MENU_PATH, "com.canonical.dbusmenu", "LayoutUpdated", GLib.Variant("(ui)", (self.revision, 0)))

    def item_property(self, bus, sender, path, interface, name):
        icon = f"tray-{self.state if self.state in ICON_STATES else 'idle'}"
        values = {
            "Category": GLib.Variant("s", "SystemServices"),
            "Id": GLib.Variant("s", "fresence-offload"),
            "Title": GLib.Variant("s", "Fresence build host"),
            "Status": GLib.Variant("s", "Active"),
            "IconName": GLib.Variant("s", icon),
            "IconThemePath": GLib.Variant("s", ICONS),
            "ToolTip": GLib.Variant("(sa(iiay)ss)", (icon, [], "Fresence build host", self.title())),
            "ItemIsMenu": GLib.Variant("b", True),
            "Menu": GLib.Variant("o", MENU_PATH),
        }
        return values.get(name)

    def item_call(self, bus, sender, path, interface, method, params, invocation):
        invocation.return_value(None)

    def entries(self):
        on = self.state != "off"
        items = [{"label": self.title(), "enabled": False}]
        if not self.switching:
            items += [{"label": line, "enabled": False} for line in self.lines[1:]]
        items.append({"type": "separator"})
        items.append({"id": 1, "label": "Lend this PC for builds", "toggle-type": "checkmark", "toggle-state": int(on),
                      "enabled": not self.switching, "action": ["pause"] if on else ["resume"]})
        if on:
            items.append({"id": 2, "label": "Pause for 2 hours", "enabled": not self.switching, "action": ["pause", "2h"]})
        items.append({"type": "separator"})
        items.append({"id": 3, "label": "Update from the owner's PC", "enabled": not self.switching, "action": ["update"]})
        if self.update_note:
            items.append({"label": self.update_note, "enabled": False})
        items.append({"id": 4, "label": "Hide this icon until next sign-in", "action": "quit"})
        return items

    # A menu host may click an id from a layout older than the last change, so an action keeps its id across states.
    def properties(self):
        self.actions = {}
        items = {0: {"children-display": GLib.Variant("s", "submenu")}}
        for index, entry in enumerate(self.entries()):
            number = entry.pop("id", 100 + index)
            action = entry.pop("action", None)
            if action:
                self.actions[number] = action
            items[number] = {key: GLib.Variant("s" if isinstance(value, str) else "b" if isinstance(value, bool) else "i", value)
                             for key, value in entry.items()}
        return items

    def menu_property(self, bus, sender, path, interface, name):
        return {"Version": GLib.Variant("u", 3), "Status": GLib.Variant("s", "normal"),
                "TextDirection": GLib.Variant("s", "ltr")}.get(name)

    def menu_call(self, bus, sender, path, interface, method, params, invocation):
        if method == "GetLayout":
            items = self.properties()
            children = [GLib.Variant("(ia{sv}av)", (number, props, [])) for number, props in items.items() if number]
            invocation.return_value(GLib.Variant("(u(ia{sv}av))", (self.revision, (0, items[0], children))))
        elif method == "GetGroupProperties":
            ids = params.unpack()[0]
            items = self.properties()
            invocation.return_value(GLib.Variant("(a(ia{sv}))", ([(n, p) for n, p in items.items() if n in ids or not ids],)))
        elif method == "GetProperty":
            number, name = params.unpack()
            value = self.properties().get(number, {}).get(name, GLib.Variant("s", ""))
            invocation.return_value(GLib.Variant("(v)", (value,)))
        elif method == "Event":
            number, kind = params.unpack()[:2]
            invocation.return_value(None)
            if kind == "clicked":
                self.click(number)
        elif method == "EventGroup":
            for number, kind, _, _ in params.unpack()[0]:
                if kind == "clicked":
                    self.click(number)
            invocation.return_value(GLib.Variant("(ai)", ([],)))
        elif method == "AboutToShow":
            invocation.return_value(GLib.Variant("(b)", (False,)))
        elif method == "AboutToShowGroup":
            invocation.return_value(GLib.Variant("(aiai)", ([], [])))

    def click(self, number):
        action = self.actions.get(number)
        if action == "quit":
            self.loop.quit()
        elif action:
            self.switch(action)


def main():
    loop = GLib.MainLoop()
    bus = Gio.bus_get_sync(Gio.BusType.SESSION)
    # The newest tray wins: an older one gives up the name and quits, so an update never leaves two icons.
    flags = Gio.BusNameOwnerFlags.ALLOW_REPLACEMENT | Gio.BusNameOwnerFlags.REPLACE
    Gio.bus_own_name_on_connection(bus, SINGLE_INSTANCE, flags, lambda *_: Tray(loop), lambda *_: loop.quit())
    loop.run()


if __name__ == "__main__":
    main()
