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


def unlock(password):
    import pam
    import pwd
    global next_attempt
    with mutex:
        if not password or '\x00' in password or time.monotonic()<next_attempt:
            return False
        next_attempt=time.monotonic()+10
        def current():
            return dict(row.split('=',1) for row in subprocess.check_output(
                ['loginctl','show-session','auto','-p','Id','-p','User','-p','Active','-p','LockedHint'],
                text=True,timeout=2).splitlines())
        session=current()
        if session['User']!=str(os.getuid()) or session['Active']!='yes' or session['LockedHint']!='yes':
            return False
        if not pam.pam().authenticate(pwd.getpwuid(os.getuid()).pw_name,password,service='login',resetcreds=False):
            return False
        if current()!=session:
            return False
        subprocess.run(['loginctl','unlock-session',session['Id']],check=True,timeout=3)
        time.sleep(.5)
        return current()['LockedHint']=='no'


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
            json.dump(dict(name=socket.gethostname(),host=ip,token=key,certificate=(config/'cert.pem').read_text()),f)
        print(profile)
