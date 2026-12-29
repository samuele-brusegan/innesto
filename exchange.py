"""Owner-only transfers. Never execute incoming files or URLs."""
from pathlib import Path
import os, subprocess, tempfile, shutil, re, threading
from urllib.parse import unquote

ROOT = Path.home()/'.local/share/innesto'
INBOX = ROOT/'Ricevuti'
OUTBOX = ROOT/'Da inviare'
LIMIT = 256*1024*1024

def prepare():
    for folder in (INBOX, OUTBOX):
        folder.mkdir(parents=True, mode=0o700, exist_ok=True)

def name(value):
    if (not value or value.startswith('.') or '/' in value or '\\' in value
            or len(value.encode())>210 or re.search(r'[\x00-\x1f\x7f\u202a-\u202e]',value)):
        raise ValueError('Nome file non valido')
    return value

def put(folder, filename, source, size, scan=False):
    name(filename)
    if not 0 <= size <= LIMIT:
        raise ValueError('Limite di 256 MiB')
    with tempfile.NamedTemporaryFile(dir=folder) as tmp:
        while size:
            block=source.read(min(size,131072))
            if not block:
                raise EOFError()
            tmp.write(block)
            size-=len(block)
        tmp.flush()
        if scan:
            from PIL import Image, ImageOps
            tmp.seek(0)
            with Image.open(tmp) as img:
                if img.width*img.height > 32000000:
                    raise ValueError()
                page=ImageOps.autocontrast(ImageOps.exif_transpose(img).convert('L'))
            tmp.seek(0)
            tmp.truncate()
            page.save(tmp,'PDF',resolution=200)
            tmp.flush()
            filename=Path(filename).stem+'.pdf'
        for i in range(1000):
            dest=folder/(filename if not i else f'{i}-{filename}')
            try:
                os.link(tmp.name,dest)
                return dest.name
            except FileExistsError:
                continue
        raise FileExistsError()

_alerts={}
_alert_lock=threading.Lock()

_actions={}
_answers={}
_subscription=None

def answer(number,action):
    import time
    if action!='reply':
        return
    with _alert_lock:
        target=_actions.get(number)
    if not target:
        return
    key,token,title,deadline=target
    if deadline<time.monotonic():
        return
    result=subprocess.run(['zenity','--entry','--no-markup','--title=Innesto · Rispondi',
        '--text='+title,'--ok-label=Invia','--cancel-label=Annulla','--timeout=90'],
        capture_output=True,text=True,timeout=95)
    value=result.stdout.strip()
    with _alert_lock:
        if result.returncode==0 and value and _actions.get(number)==target and deadline>time.monotonic():
            _answers[token]=(value[:2000],deadline)
            _actions.pop(number,None)

def on_action(bus,sender,path,iface,signal,params):
    threading.Thread(target=answer,args=params.unpack(),daemon=True).start()

def replies(api):
    import json,time
    length=int(api.headers.get('Content-Length',-1))
    if not 0<length<=8192:
        return api.reply({},413)
    tokens=json.loads(api.rfile.read(length))
    if not isinstance(tokens,list):
        return api.reply({},400)
    result={}
    with _alert_lock:
        for token in list(_answers):
            text,deadline=_answers[token]
            if deadline<time.monotonic():
                del _answers[token]
            elif token in tokens:
                result[token]=text
                del _answers[token]
    return api.reply(result)

def alert(api):
    global _subscription
    import time
    import json, html
    from gi.repository import Gio, GLib
    size=int(api.headers.get('Content-Length',-1))
    if not 0<size<=16384:
        return api.reply({},413)
    info=json.loads(api.rfile.read(size))
    key=info['key'][:512]
    bus=Gio.bus_get_sync(Gio.BusType.SESSION,None)
    service='org.freedesktop.Notifications'
    def invoke(method,args):
        return bus.call_sync(service,'/org/freedesktop/Notifications',service,method,args,
                             None,Gio.DBusCallFlags.NONE,3000,None).unpack()
    with _alert_lock:
        if _subscription is None:
            _subscription=bus.signal_subscribe(service,service,'ActionInvoked','/org/freedesktop/Notifications',
                None,Gio.DBusSignalFlags.NONE,on_action)
        previous=_alerts.pop(key,0)
        _actions.pop(previous,None)
        if info.get('remove'):
            if previous:
                invoke('CloseNotification',GLib.Variant('(u)',(previous,)))
        else:
            title=info['app'][:64]+' · '+info['title'][:140]
            body=html.escape(info['body'][:512])
            token=info.get('reply','')
            actions=['reply','Rispondi'] if re.fullmatch('[a-f0-9-]{36}',token) else []
            number,=invoke('Notify',GLib.Variant('(susssasa{sv}i)',
                ('Innesto',previous,'phone-symbolic',title,body,actions,{},-1)))
            if actions:
                _actions[number]=(key,token,title,time.monotonic()+300)
            if len(_alerts)>=256:
                _actions.pop(_alerts.pop(next(iter(_alerts))),None)
            _alerts[key]=number
    return api.reply({'ok':True})

_prompt=threading.Lock()

def offer_link(url):
    try:
        answer=subprocess.run(['zenity','--question','--title=Innesto','--no-markup',
            '--ok-label=Apri','--cancel-label=Ignora','--timeout=45',
            '--text=Continuare nel browser?\n\n'+url],timeout=50)
        if answer.returncode==0:
            subprocess.Popen(['xdg-open',url])
    finally:
        _prompt.release()

def resume_url(url,seconds):
    from urllib.parse import urlsplit,urlunsplit,parse_qsl,urlencode
    parts=urlsplit(url)
    if parts.scheme not in ('http','https') or not parts.hostname or parts.username is not None:
        return None
    t=max(0,int(seconds))
    if parts.hostname in ('youtube.com','www.youtube.com','m.youtube.com','youtu.be','music.youtube.com'):
        query=[(k,v) for k,v in parse_qsl(parts.query) if k not in ('t','start')]
        return urlunsplit(parts._replace(query=urlencode(query+[('t',str(t)+'s')]),fragment=''))
    if parts.path.lower().endswith(('.mp4','.webm','.ogv','.mp3','.m4a','.ogg')):
        return urlunsplit(parts._replace(fragment='t='+str(t)))
    return url

def media_position():
    import innesto,pcstate
    for player in pcstate.players():
        props,=innesto.call(pcstate.PATH,'org.freedesktop.DBus.Properties','GetAll',
                           '(s)',(pcstate.PLAYER,),player['id'])
        original=props.get('Metadata',{}).get('xesam:url','')
        seconds=props.get('Position',0)//1000000
        url=resume_url(original,seconds)
        if url:
            return dict(url=url,seconds=seconds,seek=url!=original,title=player.get('title') or 'Media')
    return {}

def shared_pdf(api):
    path=OUTBOX/name(unquote(api.headers.get('X-Name','')))
    if path.suffix.lower()!='.pdf' or path.is_symlink() or not path.is_file():
        raise ValueError()
    return path

def handle(api):
    prepare()
    route=api.path
    if api.command=='GET':
        if route=='/drop/media':
            return api.reply(media_position())
        if route=='/drop/list':
            return api.reply({'files':sorted(p.name for p in OUTBOX.iterdir()
                if not p.name.startswith('.') and not p.is_symlink() and p.is_file() and p.stat().st_size<=LIMIT)})
        if route=='/drop/image':
            png=subprocess.run(['wl-paste','--no-newline','--type','image/png'],capture_output=True,timeout=8,check=True).stdout
            if len(png)>32*1024*1024 or not png.startswith(b'\x89PNG\r\n\x1a\n'):
                return api.reply({},413)
            api.send_response(200)
            api.send_header('Content-Type','image/png')
            api.send_header('Content-Length',str(len(png)))
            api.send_header('Cache-Control','no-store')
            api.end_headers()
            return api.wfile.write(png)
        if route=='/drop/clip':
            result=subprocess.run(['wl-paste','--no-newline','--type','text'],capture_output=True,timeout=4,check=True)
            if len(result.stdout)>65536:
                return api.reply({},413)
            return api.reply({'text':result.stdout.decode()})
        if route=='/drop/file':
            path=OUTBOX/name(unquote(api.headers.get('X-Name','')))
            with open(path,'rb',opener=lambda p,f:os.open(p,f|os.O_NOFOLLOW)) as src:
                size=os.fstat(src.fileno()).st_size
                if size>LIMIT:
                    return api.reply({},413)
                offset=int(api.headers.get('X-Offset','0'))
                tag=f'{size}-{os.fstat(src.fileno()).st_mtime_ns}-{os.fstat(src.fileno()).st_ino}'
                if offset<0 or offset>size or (offset and api.headers.get('If-Match')!=tag):
                    return api.reply({},412)
                src.seek(offset)
                size-=offset
                api.send_response(200)
                api.send_header('ETag',tag)
                api.send_header('Content-Type','application/octet-stream')
                api.send_header('Cache-Control','no-store')
                api.send_header('Content-Length',str(size))
                api.end_headers()
                return shutil.copyfileobj(src,api.wfile,131072)
    elif route=='/drop/page':
        path=shared_pdf(api)
        page=int(api.headers.get('X-Page','0'))
        if not 1<=page<=100000:
            return api.reply({},400)
        subprocess.Popen(['evince','--page-index='+str(page),str(path)])
        return api.reply({'ok':True})
    elif route=='/drop/link':
        from urllib.parse import urlsplit
        size=int(api.headers.get('Content-Length',-1))
        if not 0<size<=4096:
            return api.reply({},413)
        url=api.rfile.read(size).decode()
        parts=urlsplit(url)
        if (parts.scheme not in ('http','https') or not parts.hostname or parts.username is not None
                or re.search(r'[\x00-\x20\x7f\u202a-\u202e]',url)):
            return api.reply({},400)
        if not _prompt.acquire(False):
            return api.reply({},409)
        threading.Thread(target=offer_link,args=(url,),daemon=True).start()
        return api.reply({'ok':True})
    elif route=='/drop/replies':
        return replies(api)
    elif route=='/drop/alert':
        return alert(api)
    elif route in ('/drop/file','/drop/scan','/drop/clip'):
        size=int(api.headers.get('Content-Length',-1))
        if not 0<=size<=(65536 if route=='/drop/clip' else LIMIT):
            return api.reply({},413)
        api.connection.settimeout(45)
        if route=='/drop/clip':
            data=api.rfile.read(size)
            if len(data)!=size:
                raise EOFError()
            data.decode()
            subprocess.run(['wl-copy','--type','text/plain;charset=utf-8'],input=data,check=True,timeout=5)
            return api.reply({'ok':True})
        saved=put(INBOX,name(unquote(api.headers.get('X-Name',''))),api.rfile,size,route=='/drop/scan')
        return api.reply({'name':saved})
    elif route in ('/drop/quiet','/drop/loud'):
        subprocess.run(['gsettings','set','org.gnome.desktop.notifications','show-banners',
                        'false' if route.endswith('quiet') else 'true'],check=True,timeout=4)
        return api.reply({'ok':True})
    return api.reply({},404)
