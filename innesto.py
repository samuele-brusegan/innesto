#!/usr/bin/python3
import json
import os
import shlex
import socketserver
import sys
import threading
from http.server import BaseHTTPRequestHandler
from pathlib import Path
from gi.repository import Gio, GLib

GS = 'org.gnome.Shell.Extensions.GSConnect'
ROOT = '/' + GS.replace('.', '/')
LABELS = {'lock': 'Blocca PC', 'off': 'Spegni schermo', 'on': 'Accendi schermo'}
BUS = Gio.bus_get_sync(Gio.BusType.SESSION, None)


def call(path, interface, method, signature='()', args=(), dest=GS):
    return BUS.call_sync(dest, path, interface, method, GLib.Variant(signature, args),
                         None, Gio.DBusCallFlags.NONE, 2500, None).unpack()


def local(action):
    if action == 'lock':
        call('/org/gnome/ScreenSaver', 'org.gnome.ScreenSaver', 'Lock',
             dest='org.gnome.ScreenSaver')
    else:
        name = 'org.gnome.Mutter.DisplayConfig'
        call('/org/gnome/Mutter/DisplayConfig', 'org.freedesktop.DBus.Properties',
             'Set', '(ssv)', (name, 'PowerSaveMode', GLib.Variant('i', {'off': 3, 'on': 0}[action])), name)


def settings(uid):
    folder = 'gnome-shell/extensions/gsconnect@andyholmes.github.io/schemas'
    for base in [GLib.get_user_data_dir(), *GLib.get_system_data_dirs()]:
        path = Path(base) / folder
        if (path / 'gschemas.compiled').exists():
            source = Gio.SettingsSchemaSource.new_from_directory(str(path), None, False)
            schema = source.lookup(GS + '.Plugin.RunCommand', False)
            if schema:
                return Gio.Settings.new_full(schema, None,
                    ROOT.lower() + '/device/' + uid + '/plugin/runcommand/')
    raise RuntimeError('Schema RunCommand di GSConnect assente')


def entries():
    program = shlex.quote(str(Path(__file__).resolve()))
    return {'innesto-' + key: GLib.Variant('a{ss}', {
        'name': 'Innesto · ' + label, 'command': f'/usr/bin/python3 {program} --local {key}'})
        for key, label in LABELS.items()}


def configure(uid, enabled):
    prefs = settings(uid)
    current = prefs.get_value('command-list')
    values = {key: current.lookup_value(key, None) for key in current.keys()}
    for key, value in entries().items():
        if enabled:
            if key in values and not values[key].equal(value):
                raise RuntimeError('Comando già occupato · ' + key)
            values[key] = value
        elif key in values and values[key].equal(value):
            del values[key]
    if not prefs.set_value('command-list', GLib.Variant('a{sv}', values)):
        raise RuntimeError('Scrittura impostazioni fallita')
    Gio.Settings.sync()


def targets(path):
    pending, visited, found = [0], set(), set()
    while pending:
        group = pending.pop()
        if group in visited:
            continue
        visited.add(group)
        menus, = call(path, 'org.gtk.Menus', 'Start', '(au)', ([group],))
        try:
            for _, _, items in menus:
                for item in items:
                    if item.get('action') == 'device.executeCommand':
                        found.add(item.get('target'))
                    for link in (':submenu', ':section'):
                        if link in item:
                            pending.append(item[link][0])
        finally:
            call(path, 'org.gtk.Menus', 'End', '(au)', ([group],))
    return {k: 'innesto-' + k for k in LABELS if 'innesto-' + k in found} | (
        {'lock': 'lock'} if 'lock' in found and 'innesto-lock' not in found else {})


def devices():
    objects, = call(ROOT, 'org.freedesktop.DBus.ObjectManager', 'GetManagedObjects')
    for path, obj in objects.items():
        d = obj.get(GS + '.Device', {})
        if not d.get('Paired'):
            continue
        info = {k.lower(): d[k] for k in ('Id', 'Name', 'Type', 'Connected')}
        info.update(battery=None, charging=None, actions=[])
        commands = {}
        if d['Connected']:
            try:
                (_, _, state), = call(path, 'org.gtk.Actions', 'Describe', '(s)', ('battery',))
                if state and state[0][2] >= 0:
                    info.update(battery=state[0][2], charging=state[0][0])
            except GLib.Error:
                pass
            try:
                (enabled, _, _), = call(path, 'org.gtk.Actions', 'Describe', '(s)', ('executeCommand',))
                if enabled:
                    commands = targets(path)
                    info['actions'] = list(commands)
            except GLib.Error:
                pass
        yield info, path, commands


def listing(pcs=False):
    return [d for d, _, _ in devices() if not pcs or
            (d['connected'] and d['type'] in ('desktop', 'laptop', 'computer'))]


def send(uid, action):
    for d, path, commands in devices():
        if d['id'] == uid and action in commands:
            call(path, 'org.gtk.Actions', 'Activate', '(sava{sv})',
                 ('executeCommand', [GLib.Variant('s', commands[action])], {}))
            return
    raise RuntimeError('Dispositivo offline o comando non disponibile')


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path not in ('/devices', '/computers'):
            return self.send_error(404)
        try:
            data = json.dumps(listing(self.path == '/computers')).encode()
        except GLib.Error:
            return self.send_error(503)
        self.send_response(200)
        self.send_header('Content-Type', 'application/json')
        self.send_header('Content-Length', str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def log_message(self, *args):
        pass


def start_api():
    path = Path(GLib.get_user_runtime_dir()) / 'innesto.sock'
    path.unlink(missing_ok=True)
    server = socketserver.ThreadingUnixStreamServer(str(path), Handler)
    path.chmod(0o600)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return path


def gui():
    import gi
    gi.require_version('Gtk', '4.0')
    from gi.repository import Gtk
    app = Gtk.Application(application_id='it.brusegan.Innesto')

    def activate(app):
        if app.get_active_window():
            app.get_active_window().present()
            return
        socket = start_api()
        app.connect('shutdown', lambda *_: socket.unlink(missing_ok=True))
        win = Gtk.ApplicationWindow(application=app, title='Innesto', default_width=590, default_height=460)
        header = Gtk.HeaderBar()
        win.set_titlebar(header)
        refresh = Gtk.Button(icon_name='view-refresh-symbolic', tooltip_text='Aggiorna')
        header.pack_end(refresh)
        body = Gtk.Box(orientation=1, spacing=14, margin_top=22, margin_bottom=22,
                       margin_start=24, margin_end=24)
        win.set_child(body)
        title = Gtk.Label(xalign=0)
        title.add_css_class('title-1')
        body.append(title)
        scroll = Gtk.ScrolledWindow(vexpand=True)
        body.append(scroll)
        status = Gtk.Label(xalign=0, wrap=True, label='GSConnect  ·  Solo dispositivi associati')
        body.append(status)

        def run(fn, message):
            try:
                fn()
                status.set_text(message)
            except Exception as error:
                status.set_text(str(error))
            redraw()

        def redraw(*_):
            box = Gtk.Box(orientation=1, spacing=12)
            scroll.set_child(box)
            try:
                rows = listing()
                title.set_text(f'Dispositivi   {sum(d["connected"] for d in rows)} / {len(rows)} online')
                if not rows:
                    box.append(Gtk.Label(label='Associa un dispositivo nelle impostazioni di GSConnect.'))
                for d in rows:
                    uid = d['id']
                    card = Gtk.Box(orientation=1, spacing=12, margin_bottom=12)
                    box.append(card)
                    name = Gtk.Label(label=d['name'], xalign=0, wrap=True, selectable=True)
                    name.add_css_class('title-2')
                    card.append(name)
                    detail = d['type'] + ('   ·   Online' if d['connected'] else '   ·   Offline')
                    if d['battery'] is not None:
                        detail += f'   ·   {d["battery"]}%' + (' in carica' if d['charging'] else '')
                    card.append(Gtk.Label(label=detail, xalign=0, tooltip_text=uid))
                    if d['actions']:
                        bar = Gtk.Box(spacing=6)
                        card.append(bar)
                        for key in d['actions']:
                            button = Gtk.Button(label=LABELS[key])
                            button.connect('clicked', lambda _, u=uid, k=key: run(
                                lambda: send(u, k), 'Richiesta inviata a GSConnect. Esito remoto non confermato.'))
                            bar.append(button)
                    elif d['connected']:
                        card.append(Gtk.Label(label='Nessun comando disponibile sul dispositivo.', xalign=0))
                    values = settings(uid).get_value('command-list')
                    active = all(values.lookup_value(k, None) == v for k, v in entries().items())
                    toggle = Gtk.CheckButton(label='Consenti di bloccare questo PC e spegnere o accendere lo schermo',
                                             active=active)
                    toggle.connect('toggled', lambda b, u=uid: run(
                        lambda: configure(u, b.get_active()), 'Comandi Innesto aggiornati per questo dispositivo.'))
                    card.append(toggle)
                    card.append(Gtk.Separator())
            except Exception as error:
                status.set_text(str(error))
            return True

        refresh.connect('clicked', redraw)
        redraw()
        GLib.timeout_add_seconds(10, redraw)
        win.present()

    app.connect('activate', activate)
    return app.run([])


if __name__ == '__main__':
    if len(sys.argv) == 3 and sys.argv[1] == '--local' and sys.argv[2] in LABELS:
        local(sys.argv[2])
    elif sys.argv[1:] in (['--devices'], ['--computers']):
        print(json.dumps(listing(sys.argv[1] == '--computers'), indent=2))
    elif len(sys.argv) == 1:
        sys.exit(gui())
    else:
        sys.exit('Uso: innesto.py [--devices | --computers | --local lock|off|on]')
