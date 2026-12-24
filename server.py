import hmac
import json
import os
import re
import secrets
import ssl
import subprocess
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
import innesto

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
        return hmac.compare_digest(self.headers.get('Authorization', '').encode(),
                                   b'Bearer ' + self.server.token)

    def do_GET(self):
        if not self.authorized():
            return self.reply({}, 401)
        try:
            if self.path == '/bluetooth':
                return self.reply(paired())
            if self.path in ('/computers', '/devices'):
                return self.reply(innesto.listing(self.path == '/computers'))
            if self.path == '/status':
                name = 'org.gnome.Mutter.DisplayConfig'
                mode, = innesto.call('/org/gnome/Mutter/DisplayConfig',
                    'org.freedesktop.DBus.Properties', 'Get', '(ss)', (name, 'PowerSaveMode'), name)
                active, = innesto.call('/org/gnome/ScreenSaver', 'org.gnome.ScreenSaver',
                                       'GetActive', dest='org.gnome.ScreenSaver')
                return self.reply(dict(screen_active=mode == 0, screensaver=active))
            self.reply({}, 404)
        except Exception:
            self.reply({}, 503)

    def do_POST(self):
        if not self.authorized():
            return self.reply({}, 401)
        actions = {'/lock': 'lock', '/screen/on': 'on', '/screen/off': 'off'}
        bt = re.fullmatch('/bluetooth/([A-F0-9:]{17})/(connect|disconnect)', self.path)
        try:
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
    server = Server((os.environ['INNESTO_IP'], 8743), API)
    server.context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    server.context.load_cert_chain('cert.pem', 'key.pem')
    server.token = Path('token').read_bytes().strip()
    if len(server.token) < 32:
        raise ValueError('Token non valido')
    server.serve_forever()
