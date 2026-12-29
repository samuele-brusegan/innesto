import hmac
import io
import tempfile
import threading
from PIL import Image
import json
import os
import re
import secrets
import ssl
import subprocess
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
import innesto
import soundbridge
import desktop
import proximity
import pcstate
import exchange
import access
import time
camera = (0,b'')
from gi.repository import GLib

CONFIG = Path.home() / '.config/innesto'


def bluetooth(*args):
    return subprocess.run(['bluetoothctl', *args], capture_output=True, text=True,
                          timeout=15, check=True).stdout


def paired():
    active = {s.split()[1] for s in bluetooth('devices', 'Connected').splitlines()
              if s.startswith('Device ')}
    result = {}
    for line in bluetooth('devices', 'Paired').splitlines():
        match = re.fullmatch(r'Device ([0-9A-F:]{17}) (.+)', line)
        if match:
            addr, name = match.groups()
            result[addr] = dict(name=name, connected=addr in active)
    return result


capture_lock = threading.Lock()


def locked():
    active, = innesto.call('/org/gnome/ScreenSaver', 'org.gnome.ScreenSaver',
                           'GetActive', dest='org.gnome.ScreenSaver')
    return active or subprocess.check_output(
        ['loginctl', 'show-session', 'auto', '-p', 'LockedHint', '--value'],
        timeout=2).strip() != b'no'


def preview():
    with tempfile.TemporaryDirectory(dir=os.environ['XDG_RUNTIME_DIR']) as folder:
        path = Path(folder) / 'screen.png'
        subprocess.run(['gnome-screenshot', '-f', str(path)], check=True, timeout=8)
        with Image.open(path) as image:
            image.thumbnail((1920, 1200))
            out = io.BytesIO()
            image.convert('RGB').save(out, 'JPEG', quality=85)
            return out.getvalue()


class API(BaseHTTPRequestHandler):
    def reply(self, data, status=200):
        body = json.dumps(data).encode()
        self.send_response(status)
        self.send_header('Content-Type', 'application/json')
        self.send_header('Cache-Control', 'no-store')
        self.send_header('Content-Length', str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def authorized(self):
        return access.allowed(self.headers.get('Authorization','').encode(),
                              self.server.token,self.path,self.command)

    def do_GET(self):
        if not self.authorized():
            return self.reply({}, 401)
        try:
            if self.path.startswith('/drop/'):
                if self.path in ('/drop/clip','/drop/image','/drop/media') and locked():
                    return self.reply({},423)
                return exchange.handle(self)
            if self.path == '/proximity':
                watch = proximity.watch
                return self.reply({'state':watch.state if watch else 'off'})
            if self.path == '/app-icons':
                return self.reply(pcstate.icons(tuple((pcstate.applications() or [])[:100])))
            if self.path == '/camera':
                stamp,data=camera
                if time.monotonic()-stamp>2 or not data:
                    return self.reply({},404)
                self.send_response(200)
                self.send_header('Content-Type','image/jpeg')
                self.send_header('Cache-Control','no-store')
                self.send_header('Content-Length',str(len(data)))
                self.end_headers()
                self.wfile.write(data)
                return
            if self.path == '/live':
                if not capture_lock.acquire(False):
                    return self.reply({},429)
                try:
                    connector=self.headers.get('X-Monitor','')
                    if connector and connector!='@virtual' and connector not in (pcstate.monitors() or []):
                        return self.reply({},404)
                    return desktop.live(self,locked,connector)
                finally:
                    capture_lock.release()
            if self.path == '/audio/status':
                return self.reply(dict(playing=soundbridge.playing(),
                                       relay=soundbridge.exclusive.locked()))
            if self.path == '/preview':
                if not capture_lock.acquire(False):
                    return self.reply({}, 429)
                try:
                    if locked():
                        return self.reply({}, 423)
                    frame = preview()
                    if locked():
                        return self.reply({}, 423)
                    self.send_response(200)
                    self.send_header('Content-Type', 'image/jpeg')
                    self.send_header('Content-Length', str(len(frame)))
                    self.send_header('Cache-Control', 'no-store')
                    self.end_headers()
                    self.wfile.write(frame)
                    return
                finally:
                    capture_lock.release()
            if self.path == '/bluetooth':
                return self.reply(paired())
            if self.path in ('/computers', '/devices'):
                return self.reply(innesto.listing(self.path == '/computers'))
            if self.path == '/status':
                name = 'org.gnome.Mutter.DisplayConfig'
                try:
                    mode, = innesto.call('/org/gnome/Mutter/DisplayConfig',
                        'org.freedesktop.DBus.Properties', 'Get', '(ss)', (name, 'PowerSaveMode'), name)
                    active, = innesto.call('/org/gnome/ScreenSaver', 'org.gnome.ScreenSaver',
                                           'GetActive', dest='org.gnome.ScreenSaver')
                except Exception:
                    # File exchange remains available outside a GNOME session.
                    mode, active = -1, None
                if self.headers.get('X-Innesto-Compact')=='1':
                    return self.reply(dict(screen_active=mode==0 if mode>=0 else None,screensaver=active))
                status=pcstate.snapshot(mode,active)
                if active is None:
                    status.update(screen_active=None,locked=None,portable=True)
                if hasattr(self.server,'profile'):
                    status['radio'] = self.server.radio_addresses
                if not hmac.compare_digest(self.headers.get('Authorization','').encode(),b'Bearer '+self.server.token):
                    for key in ('open_apps','bluetooth_receiver','audio_apps','monitors','radio'):
                        status.pop(key,None)
                    status['shared']=True
                return self.reply(status)
            self.reply({}, 404)
        except (BrokenPipeError,ConnectionResetError):
            return
        except Exception:
            self.reply({}, 503)

    def do_POST(self):
        global camera
        if not self.authorized():
            return self.reply({}, 401)
        actions = {'/lock': 'lock', '/screen/on': 'on', '/screen/off': 'off'}
        bt = re.fullmatch('/bluetooth/([A-F0-9:]{17})/(connect|disconnect)', self.path)
        try:
            if self.path.startswith('/drop/'):
                if self.path in ('/drop/link','/drop/clip','/drop/alert','/drop/replies','/drop/page') and locked():
                    return self.reply({},423)
                return exchange.handle(self)
            if self.path == '/proximity':
                import uuid
                value = self.headers.get('X-Beacon')
                proximity.set_watch(str(uuid.UUID(value)) if value else None)
                return self.reply({'ok':True})
            if self.path in ('/unlock','/camera'):
                size=int(self.headers.get('Content-Length','0'))
                if size<1 or size>(1024 if self.path=='/unlock' else 700000):
                    return self.reply({},400)
                body=self.rfile.read(size)
                if self.path=='/unlock':
                    success=access.unlock(body.decode())
                    return self.reply({'ok':success},200 if success else 403)
                if not body.startswith(b'\xff\xd8') or not body.endswith(b'\xff\xd9'):
                    return self.reply({},400)
                camera=(time.monotonic(),body)
                return self.reply({'ok':True})
            if self.path in ('/media/toggle','/media/next','/media/previous'):
                ok = pcstate.control(self.path.split('/')[-1])
                return self.reply({'ok':ok},200 if ok else 404)
            if self.path == '/input':
                size = int(self.headers.get('Content-Length','0'))
                if not 0 < size <= 2048:
                    return self.reply({},400)
                event = json.loads(self.rfile.read(size))
                ok = desktop.control(self.headers.get('X-Session'),event,locked)
                return self.reply({'ok':ok},200 if ok else 423)
            if self.path == '/audio/mic':
                return soundbridge.mic_only(self)
            if self.path == '/audio/adaptive':
                return soundbridge.stream(self,False,True)
            if self.path in ('/audio/stereo', '/audio/voice'):
                return soundbridge.stream(self, self.path.endswith('/voice'))
            direct = re.fullmatch('/audio/direct/([A-F0-9:]{17})', self.path)
            if direct and direct[1] in paired():
                if not paired()[direct[1]]['connected']:
                    bluetooth('connect', direct[1])
                return self.reply({'ok': soundbridge.direct(direct[1])})
            if self.path in actions:
                innesto.local(actions[self.path])
            elif bt and bt[1] in paired():
                bluetooth(bt[2], bt[1])
                if paired().get(bt[1], {}).get('connected') != (bt[2] == 'connect'):
                    return self.reply({}, 409)
            else:
                return self.reply({}, 404)
            self.reply({'ok': True})
        except Exception:
            self.reply({}, 503)


class Server(ThreadingHTTPServer):
    def get_request(self):
        sock, addr = super().get_request()
        import socket
        sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        sock.settimeout(8)
        return self.context.wrap_socket(sock, server_side=True, do_handshake_on_connect=False), addr


if __name__ == '__main__':
    os.umask(0o077)
    CONFIG.mkdir(exist_ok=True, parents=True)
    os.chdir(CONFIG)
    if not Path('cert.pem').exists():
        subprocess.run(['openssl', 'req', '-x509', '-newkey', 'rsa:3072', '-nodes',
                        '-keyout', 'key.pem', '-out', 'cert.pem', '-days', '730',
                        '-subj', '/CN=Innesto', '-addext', 'subjectAltName=IP:' + os.environ['INNESTO_IP']],
                       check=True, stderr=subprocess.DEVNULL)
    if not Path('token').exists():
        Path('token').write_text(secrets.token_hex(32))
    import socket
    server = Server((os.environ['INNESTO_IP'], 8743), API, bind_and_activate=False)
    # Keep the Bluetooth endpoint alive while the configured LAN address is absent.
    server.socket.setsockopt(socket.IPPROTO_IP, getattr(socket, 'IP_FREEBIND', 15), 1)
    server.server_bind()
    server.server_activate()
    server.context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    server.context.minimum_version=ssl.TLSVersion.TLSv1_3
    server.context.load_cert_chain('cert.pem', 'key.pem')
    server.token = Path('token').read_bytes().strip()
    if len(server.token) < 32:
        raise ValueError('Token non valido')
    try:
        import radio
        server.radio_addresses = re.findall(r'Controller ([0-9A-F:]{17})', bluetooth('list'))
        server.profile = radio.register(server)
    except Exception as error:
        print('Bluetooth Innesto non disponibile:', error, flush=True)
    threading.Thread(target=GLib.MainLoop().run,daemon=True).start()
    server.serve_forever()
