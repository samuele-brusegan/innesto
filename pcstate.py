"""Read-only session information with independent fallbacks."""
import functools
import json
import os
import socket
import subprocess
import sys
import time
import psutil
import innesto
import soundbridge

PLAYER = 'org.mpris.MediaPlayer2.Player'
PATH = '/org/mpris/MediaPlayer2'


def optional(fn):
    @functools.wraps(fn)
    def read(*args):
        try:
            return fn(*args)
        except Exception:
            return None
    return read


def players():
    names, = innesto.call('/org/freedesktop/DBus','org.freedesktop.DBus','ListNames',
                          dest='org.freedesktop.DBus')
    result = []
    for name in names:
        if not name.startswith('org.mpris.MediaPlayer2.'):
            continue
        try:
            props, = innesto.call(PATH,'org.freedesktop.DBus.Properties','GetAll',
                                   '(s)',(PLAYER,),name)
            meta = props.get('Metadata',{})
            result.append(dict(id=name, player=name.split('.')[3], state=props.get('PlaybackStatus'),
                title=meta.get('xesam:title'), artist=meta.get('xesam:artist',[]),
                album=meta.get('xesam:album'), duration_s=meta.get('mpris:length',0)/1000000 or None))
        except Exception:
            continue
    return sorted(result,key=lambda p:p['state']!='Playing')


def control(action):
    available = players()
    if not available:
        return False
    innesto.call(PATH,PLAYER,{'toggle':'PlayPause','next':'Next','previous':'Previous'}[action],
                 dest=available[0]['id'])
    return True


@optional
def applications():
    env = os.environ.copy()
    env.pop('AT_SPI_BUS_ADDRESS',None)
    return json.loads(subprocess.check_output([sys.executable,__file__],env=env,timeout=2,
                                              stderr=subprocess.DEVNULL))


@functools.lru_cache(maxsize=8)
def icons(names):
    return json.loads(subprocess.check_output(
        [sys.executable,os.path.join(os.path.dirname(__file__),'icons.py')],
        input=json.dumps(names).encode(),timeout=4))


@optional
def output():
    default = soundbridge.pulse('get-default-sink')
    sink = next(s for s in soundbridge.items('sinks') if s['name']==default)
    return dict(name=sink['description'], muted=sink['mute'],
                volume_percent=round(max(v['value'] for v in sink['volume'].values())*100/65536))


@optional
def receiver():
    import re
    info = subprocess.check_output(['bluetoothctl','show'],timeout=2,text=True,
                                               env=dict(os.environ,LC_ALL='C.UTF-8'))
    mac = re.search(r'Controller ([0-9A-F:]{17})',info)
    alias = re.search(r'Alias: (.+)',info)
    if mac and alias and '0000110b-' in info and 'Powered: yes' in info:
        return {'address':mac[1],'name':alias[1]}
    return None


@optional
def monitors():
    name='org.gnome.Mutter.DisplayConfig'
    config=innesto.call('/org/gnome/Mutter/DisplayConfig',name,'GetCurrentState',dest=name)
    return [spec[0] for group in config[2] for spec in group[5]]


def snapshot(mode, screensaver):
    media = optional(players)()
    streams = optional(soundbridge.items)('sink-inputs')
    active = None if streams is None else sorted({i['properties'].get('application.name','Audio')
        for i in streams if not i['corked'] and not i['mute']
        and i['properties'].get('application.name')!='InnestoMic'})
    lock = optional(lambda:subprocess.check_output(
        ['loginctl','show-session','auto','-p','LockedHint','--value'],timeout=1).strip()==b'yes')()
    battery = optional(psutil.sensors_battery)()
    idle = optional(lambda:innesto.call('/org/gnome/Mutter/IdleMonitor/Core',
        'org.gnome.Mutter.IdleMonitor','GetIdletime',dest='org.gnome.Mutter.IdleMonitor')[0]//1000)()
    return dict(hostname=socket.gethostname(),monitors=monitors(),bluetooth_receiver=receiver(),locked=lock,screen_active=mode==0,
        screen_off=mode in (1,2,3) if mode>=0 else None,screensaver=screensaver,
        open_apps=applications(),players=media,now_playing=next(
            (p for p in media or [] if p['state']=='Playing'),None),
        audio_apps=active,audio_output=output(),relay=soundbridge.exclusive.locked(),
        uptime_s=int(time.time()-psutil.boot_time()),idle_s=idle,
        ram_percent=psutil.virtual_memory().percent,cpu_percent=psutil.cpu_percent(.05),
        battery_percent=battery.percent if battery else None,
        charging=battery.power_plugged if battery else None)


if __name__=='__main__':
    import gi
    gi.require_version('Atspi','2.0')
    from gi.repository import Atspi
    Atspi.set_timeout(200,400)
    desktop = Atspi.get_desktop(0)
    apps = set()
    for i in range(desktop.get_child_count()):
        try:
            app = desktop.get_child_at_index(i)
            name = app.get_name()
            if name and name!='gnome-shell' and app.get_child_count():
                apps.add(name)
        except Exception:
            continue
    print(json.dumps(sorted(apps,key=str.lower)))
