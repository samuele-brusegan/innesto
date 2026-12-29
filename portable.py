"""Portable profile for Windows and Linux user sessions. Requires cryptography and psutil."""
import datetime
import ctypes
import http.server
import ipaddress
import json
import os
import pathlib
import re
import secrets
import socket
import ssl
import subprocess
import sys
import time
import psutil
import access

ROOT=access.folder.parent
WIN=sys.platform=='win32'


def setup(ip):
    from cryptography import x509
    from cryptography.hazmat.primitives import hashes,serialization
    from cryptography.hazmat.primitives.asymmetric import rsa
    if (ROOT/'network').exists():
        raise SystemExit('Profilo già configurato')
    addr=ipaddress.ip_address(ip)
    key=rsa.generate_private_key(public_exponent=65537,key_size=3072)
    name=x509.Name([x509.NameAttribute(x509.NameOID.COMMON_NAME,'Innesto')])
    now=datetime.datetime.now(datetime.timezone.utc)
    cert=(x509.CertificateBuilder().subject_name(name).issuer_name(name)
        .public_key(key.public_key()).serial_number(x509.random_serial_number())
        .not_valid_before(now-datetime.timedelta(minutes=1)).not_valid_after(now+datetime.timedelta(days=365))
        .add_extension(x509.SubjectAlternativeName([x509.IPAddress(addr)]),critical=False)
        .sign(key,hashes.SHA256()))
    (ROOT/'key.pem').write_bytes(key.private_bytes(serialization.Encoding.PEM,
        serialization.PrivateFormat.PKCS8,serialization.NoEncryption()))
    (ROOT/'cert.pem').write_bytes(cert.public_bytes(serialization.Encoding.PEM))
    (ROOT/'token').write_text(secrets.token_hex(32))
    (ROOT/'network').write_text('INNESTO_IP='+str(addr))


def windows_apps():
    user=ctypes.windll.user32
    pids=set()
    @ctypes.WINFUNCTYPE(ctypes.c_int,ctypes.c_void_p,ctypes.c_void_p)
    def window(hwnd,_):
        h=ctypes.c_void_p(hwnd)
        if user.IsWindowVisible(h) and user.GetWindowTextLengthW(h):
            pid=ctypes.c_ulong()
            user.GetWindowThreadProcessId(h,ctypes.byref(pid))
            pids.add(pid.value)
        return 1
    user.EnumWindows(window,0)
    return sorted({p.info['name'] for p in psutil.process_iter(['name']) if p.pid in pids and p.info['name']})


def screen_state():
    if WIN:
        return None, None
    try:
        out = subprocess.check_output(
            ['gdbus', 'call', '--session',
             '--dest', 'org.gnome.Mutter.DisplayConfig',
             '--object-path', '/org/gnome/Mutter/DisplayConfig',
             '--method', 'org.freedesktop.DBus.Properties.Get',
             'org.gnome.Mutter.DisplayConfig', 'PowerSaveMode'],
            timeout=2, stderr=subprocess.DEVNULL, text=True)
        match = re.search(r'<(\d+)>', out)
        if match:
            mode = int(match.group(1))
            return mode == 0, mode in (1, 2, 3)
    except (OSError, subprocess.SubprocessError):
        pass
    if os.getenv('XDG_SESSION_TYPE') == 'x11' or os.getenv('DISPLAY'):
        try:
            out = subprocess.check_output(['xset', 'q'], timeout=2, stderr=subprocess.DEVNULL, text=True)
            if 'Monitor is On' in out:
                return True, False
            if re.search(r'Monitor is (?:Off|in Standby|in Suspend)', out):
                return False, True
        except (OSError, subprocess.SubprocessError):
            pass
    return None, None


def state():
    locked=apps=None
    if WIN:
        apps=windows_apps()
        user=ctypes.windll.user32
        user.OpenInputDesktop.restype=ctypes.c_void_p
        desk=user.OpenInputDesktop(0,False,0x100)
        locked=not desk
        if desk:
            user.CloseDesktop(ctypes.c_void_p(desk))
    else:
        try:
            locked=access.session_state(access.user_session()).get('LockedHint')=='yes'
        except (OSError,subprocess.SubprocessError):
            pass
    active,off=screen_state()
    return dict(hostname=socket.gethostname(),locked=locked,open_apps=apps,
        cpu_percent=psutil.cpu_percent(.1),ram_percent=psutil.virtual_memory().percent,
        uptime_s=int(time.time()-psutil.boot_time()),screen_active=active,screen_off=off,
        screensaver=locked,players=[],audio_apps=None,portable=True,can_unlock=not WIN)


class Handler(http.server.BaseHTTPRequestHandler):
    def reply(self,data,status=200):
        body=json.dumps(data).encode()
        self.send_response(status)
        self.send_header('Content-Type','application/json')
        self.send_header('Cache-Control','no-store')
        self.send_header('Content-Length',str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def dispatch(self):
        if not access.allowed(self.headers.get('Authorization','').encode(),self.server.token,self.path,self.command):
            return self.reply({},401)
        try:
            if self.command=='GET' and self.path=='/status':
                result=state()
                if secrets.compare_digest(self.headers.get('Authorization','').encode(),b'Bearer '+self.server.token):
                    if hasattr(self.server,'profile'):
                        result['radio']=self.server.radio_addresses
                else:
                    result['shared']=True
                return self.reply(result)
            if not WIN and self.path in ('/drop/file','/drop/list','/drop/scan'):
                import exchange
                return exchange.handle(self)
            if self.command=='POST' and self.path=='/unlock':
                if WIN:
                    return self.reply({},501)
                size=int(self.headers.get('Content-Length','0'))
                if size<1 or size>1024:
                    return self.reply({},400)
                success=access.unlock(self.rfile.read(size).decode())
                return self.reply({'ok':success},200 if success else 403)
            if self.command=='POST' and self.path=='/lock':
                if WIN:
                    if not ctypes.windll.user32.LockWorkStation():
                        return self.reply({},503)
                else:
                    subprocess.run(['loginctl','lock-session',access.user_session()],timeout=3,check=True)
            elif self.command=='POST' and self.path in ('/screen/on','/screen/off'):
                on=self.path.endswith('/on')
                if WIN:
                    ctypes.windll.user32.SendMessageTimeoutW(0xffff,0x112,0xf170,-1 if on else 2,2,2000,None)
                elif os.getenv('XDG_SESSION_TYPE')=='x11':
                    subprocess.run(['xset','dpms','force','on' if on else 'off'],check=True,timeout=3)
                else:
                    subprocess.run([
                        'gdbus','call','--session',
                        '--dest','org.gnome.Mutter.DisplayConfig',
                        '--object-path','/org/gnome/Mutter/DisplayConfig',
                        '--method','org.freedesktop.DBus.Properties.Set',
                        'org.gnome.Mutter.DisplayConfig','PowerSaveMode',
                        '<int32 %d>' % (0 if on else 3)],
                        check=True,timeout=3,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
            else:
                return self.reply({},404)
            self.reply({'ok':True})
        except Exception:
            self.reply({},503)
    do_GET=do_POST=dispatch


if __name__=='__main__':
    os.umask(0o077)
    ROOT.mkdir(mode=0o700,parents=True,exist_ok=True)
    if len(sys.argv)==2:
        setup(sys.argv[1])
    addr=(ROOT/'network').read_text().split('INNESTO_IP=')[1].splitlines()[0]
    srv=http.server.ThreadingHTTPServer((addr,8743),Handler,bind_and_activate=False)
    if sys.platform.startswith('linux'):
        srv.socket.setsockopt(socket.IPPROTO_IP,getattr(socket,'IP_FREEBIND',15),1)
    srv.server_bind()
    srv.server_activate()
    srv.token=(ROOT/'token').read_bytes().strip()
    if len(srv.token)!=64:
        raise SystemExit('Token non valido')
    ctx=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.minimum_version=ssl.TLSVersion.TLSv1_3
    ctx.load_cert_chain(ROOT/'cert.pem',ROOT/'key.pem')
    srv.socket=ctx.wrap_socket(srv.socket,server_side=True)
    if sys.platform.startswith('linux'):
        try:
            import threading
            import radio
            from gi.repository import GLib
            srv.context=ctx
            controllers=subprocess.check_output(['bluetoothctl','list'],timeout=3,text=True)
            srv.radio_addresses=re.findall(r'Controller ([0-9A-F:]{17})',controllers)
            srv.profile=radio.register(srv)
            threading.Thread(target=GLib.MainLoop().run,daemon=True).start()
        except Exception as error:
            print('Bluetooth Innesto non disponibile:',error,flush=True)
    srv.serve_forever()
