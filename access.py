"""Owner-only PAM authentication and revocable, scoped client grants."""
import hashlib
import hmac
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess
import threading
import time

folder = Path.home()/'.config/innesto/clients'
mutex = threading.Lock()
next_attempt = 0


def allowed(header,owner,path,method):
    if hmac.compare_digest(header,b'Bearer '+owner):
        return True
    if not header.startswith(b'Bearer ') or len(header)!=71:
        return False
    try:
        grant=json.loads((folder/hashlib.sha256(header[7:]).hexdigest()).read_text())
    except (OSError,ValueError):
        return False
    if grant['expires']<time.time():
        return False
    if path=='/status' and method=='GET':
        return True
    return grant['role']=='media' and path in ('/media/toggle','/media/next','/media/previous')


def user_session():
    uid=str(os.getuid())
    try:
        rows=subprocess.check_output(['loginctl','list-sessions','--no-legend'],
            text=True,timeout=2).splitlines()
    except (OSError,subprocess.SubprocessError):
        return 'auto'
    graphical=[]
    for row in rows:
        cols=row.split()
        if len(cols)<4 or cols[1]!=uid or cols[3]=='-':
            continue
        try:
            props=dict(r.split('=',1) for r in subprocess.check_output(
                ['loginctl','show-session',cols[0],'-p','Type','-p','Active'],
                text=True,timeout=2).splitlines())
        except (OSError,subprocess.SubprocessError):
            continue
        if props.get('Type') in ('wayland','x11','mir'):
            graphical.append((props.get('Active')!='yes',cols[0]))
    if graphical:
        return sorted(graphical)[0][1]
    return 'auto'


def session_state(sid):
    return dict(row.split('=',1) for row in subprocess.check_output(
        ['loginctl','show-session',sid,'-p','Id','-p','User','-p','Active','-p','LockedHint'],
        text=True,timeout=2).splitlines())


def pam_check(username,password,service='login'):
    import ctypes
    import ctypes.util
    libpam_name=ctypes.util.find_library('pam')
    libc_name=ctypes.util.find_library('c')
    if not libpam_name or not libc_name:
        return False
    libpam=ctypes.CDLL(libpam_name)
    libc=ctypes.CDLL(libc_name)
    class PamMessage(ctypes.Structure):
        _fields_=[('msg_style',ctypes.c_int),('msg',ctypes.c_char_p)]
    class PamResponse(ctypes.Structure):
        _fields_=[('resp',ctypes.c_void_p),('resp_retcode',ctypes.c_int)]
    CONV=ctypes.CFUNCTYPE(ctypes.c_int,ctypes.c_int,
        ctypes.POINTER(ctypes.POINTER(PamMessage)),
        ctypes.POINTER(ctypes.POINTER(PamResponse)),ctypes.c_void_p)
    class PamConv(ctypes.Structure):
        _fields_=[('conv',CONV),('appdata_ptr',ctypes.c_void_p)]
    libc.calloc.restype=ctypes.c_void_p
    libc.calloc.argtypes=[ctypes.c_size_t,ctypes.c_size_t]
    libc.strdup.restype=ctypes.c_void_p
    libc.strdup.argtypes=[ctypes.c_char_p]
    secret=password.encode('utf-8')
    def respond(n_msg,msg,resp,_data):
        addr=libc.calloc(n_msg,ctypes.sizeof(PamResponse))
        if not addr:
            return 19
        out=ctypes.cast(addr,ctypes.POINTER(PamResponse))
        for i in range(n_msg):
            if msg[i].contents.msg_style in (1,2):
                out[i].resp=libc.strdup(secret)
                out[i].resp_retcode=0
        resp[0]=out
        return 0
    conv=PamConv(CONV(respond),None)
    handle=ctypes.c_void_p()
    status=libpam.pam_start(service.encode(),username.encode(),ctypes.byref(conv),ctypes.byref(handle))
    if status!=0:
        return False
    try:
        status=libpam.pam_authenticate(handle,0)
        return status==0
    finally:
        libpam.pam_end(handle,status)


def unlock(password):
    import pwd
    global next_attempt
    with mutex:
        if not password or '\x00' in password or time.monotonic()<next_attempt:
            print('unlock: rejected input/rate-limit',flush=True)
            return False
        next_attempt=time.monotonic()+10
        sid=user_session()
        def current():
            return session_state(sid)
        session=current()
        if session['User']!=str(os.getuid()) or session['Active']!='yes' or session['LockedHint']!='yes':
            print('unlock: session not locked',session,flush=True)
            return False
        if not pam_check(pwd.getpwuid(os.getuid()).pw_name,password,service='login'):
            print('unlock: pam failed',flush=True)
            return False
        if current()!=session:
            print('unlock: session changed',current(),session,flush=True)
            return False
        try:
            subprocess.run(['loginctl','unlock-session',session['Id']],check=True,timeout=3)
        except Exception as e:
            print('unlock-session failed',e,flush=True)
            raise
        deadline=time.monotonic()+6
        while time.monotonic()<deadline:
            time.sleep(.4)
            try:
                if current()['LockedHint']=='no':
                    print('unlock: result True',current(),flush=True)
                    return True
            except Exception:
                pass
        print('unlock: result False',current(),flush=True)
        return False


if __name__=='__main__':
    import argparse
    parser=argparse.ArgumentParser()
    parser.add_argument('action',choices=['grant','list','revoke','owner','pair'])
    parser.add_argument('name',nargs='?')
    parser.add_argument('--role',choices=['status','media'],default='status')
    args=parser.parse_args()
    folder.mkdir(mode=0o700,parents=True,exist_ok=True)
    if args.action not in ('list','owner','pair') and not args.name:
        parser.error('Specificare un nome')
    for f in folder.iterdir():
        entry=json.loads(f.read_text())
        if args.action=='list':
            print(entry)
        elif entry['name']==args.name:
            f.unlink()
    if args.action=='grant':
        key=secrets.token_hex(32)
        (folder/hashlib.sha256(key.encode()).hexdigest()).write_text(json.dumps(
            dict(name=args.name,role=args.role,expires=time.time()+30*86400)))
    if args.action in ('grant','owner','pair'):
        config=folder.parent
        import ipaddress
        ip=str(ipaddress.ip_address((config/'network').read_text().split('INNESTO_IP=')[1].splitlines()[0]))
        if args.action in ('owner','pair'):
            key=(config/'token').read_text().strip()
        profile=config/('profile-'+secrets.token_hex(4)+'.json')
        with open(profile,'x',opener=lambda path,flags:os.open(path,flags,0o600)) as f:
            profile_data=dict(name=socket.gethostname(),host=ip,token=key,certificate=(config/'cert.pem').read_text())
            if args.action in ('owner','pair'):
                try:
                    import re
                    controllers=subprocess.check_output(['bluetoothctl','list'],timeout=3,text=True)
                    profile_data['radio']=re.findall(r'Controller ([0-9A-F:]{17})',controllers)
                except (OSError,subprocess.SubprocessError):
                    pass
            json.dump(profile_data,f)
        print(profile)
