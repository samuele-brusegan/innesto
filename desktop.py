"""Ephemeral GNOME remote desktop session, available only during live view."""
import contextlib
import queue
import re
import secrets
import struct
import threading
import gi
gi.require_version('Gst', '1.0')
from gi.repository import Gst, GLib, Gio
import innesto

RD = 'org.gnome.Mutter.RemoteDesktop'
SC = 'org.gnome.Mutter.ScreenCast'
guard = threading.Lock()
current = None


def session(name, path, method, signature='()', args=()):
    return innesto.call(path, name+'.Session', method, signature, args, dest=name)


def control(key, event, locked):
    with guard:
        if not current or key != current[0] or locked():
            return False
        path = current[1]
        def send(method, sig, *args):
            session(RD, path, 'Notify'+method, sig, args)
        kind = event['type']
        if kind == 'move':
            delta = lambda v: float(max(-500, min(500, int(v))))
            send('PointerMotionRelative','(dd)',delta(event['x']),delta(event['y']))
        elif kind in ('left','right'):
            for down in (True,False):
                send('PointerButton','(ib)',272 if kind=='left' else 273,down)
        elif kind in ('text','enter','back'):
            codes = {'enter':[0xff0d], 'back':[0xff08]}
            if kind=='text':
                codes[kind] = [ord(c) if ord(c)<256 else 0x1000000+ord(c)
                               for c in event['value'][:120] if c.isprintable()]
            for code in codes[kind]:
                for down in (True, False):
                    send('KeyboardKeysym','(ub)',code,down)
        else:
            return False
        return True


def requested_virtual_size(handler):
    value = handler.headers.get('X-Virtual-Size','')
    match = re.fullmatch(r'(\d{3,4})x(\d{3,4})', value or '')
    if not match:
        return 1280,720
    width,height = map(int,match.groups())
    ratio = width/height
    if (width%2 or height%2 or not 640<=width<=1920 or not 480<=height<=1080
            or not 1.1<=ratio<=3.0):
        return 1280,720
    return width,height


def live(handler, locked, connector=''):
    global current
    if locked():
        return handler.reply({},423)
    with contextlib.ExitStack() as cleanup:
        Gst.init(None)
        rd, = innesto.call('/org/gnome/Mutter/RemoteDesktop',RD,'CreateSession',dest=RD)
        def stop():
            with contextlib.suppress(GLib.Error):
                session(RD,rd,'Stop')
        cleanup.callback(stop)
        ident, = innesto.call(rd,'org.freedesktop.DBus.Properties','Get','(ss)',
                              (RD+'.Session','SessionId'),dest=RD)
        opts = {'remote-desktop-session-id':GLib.Variant('s',ident)}
        sc, = innesto.call('/org/gnome/Mutter/ScreenCast',SC,'CreateSession','(a{sv})',(opts,),dest=SC)
        virtual = connector == '@virtual'
        params = {'cursor-mode':GLib.Variant('u',1)}
        if virtual:
            stream, = session(SC,sc,'RecordVirtual','(a{sv})',(params,))
        else:
            stream, = session(SC,sc,'RecordMonitor','(sa{sv})',(connector,params))
        nodes = queue.Queue()
        sub = innesto.BUS.signal_subscribe(SC,SC+'.Stream','PipeWireStreamAdded',stream,None,
            Gio.DBusSignalFlags.NONE,lambda *a: nodes.put(a[5].unpack()[0]))
        cleanup.callback(innesto.BUS.signal_unsubscribe,sub)
        session(RD,rd,'Start')
        node = nodes.get(timeout=5)
        width,height = requested_virtual_size(handler) if virtual else (1280,720)
        caps = f'video/x-raw,width={width},height={height},framerate=0/1 ! ' if virtual else ''
        pipe = Gst.parse_launch(f'pipewiresrc path={node} do-timestamp=true ! {caps}'
            'queue max-size-buffers=1 leaky=downstream ! videorate ! video/x-raw,framerate=8/1 ! '
            f'videoconvert ! videoscale ! video/x-raw,format=I420,width={width},height={height} ! '
            'jpegenc quality=70 ! appsink name=frames drop=true max-buffers=1 sync=false')
        cleanup.callback(pipe.set_state,Gst.State.NULL)
        pipe.set_state(Gst.State.PLAYING)
        sink = pipe.get_by_name('frames')
        key = secrets.token_hex(16)
        started = False
        try:
            while not locked():
                sample = sink.emit('try-pull-sample', 2*Gst.SECOND)
                if not sample:
                    if not started:
                        return handler.reply({},503)
                    handler.wfile.write(bytes(4))
                    continue
                if locked():
                    break
                if not started:
                    with guard:
                        current = (key,rd)
                    handler.send_response(200)
                    handler.send_header('X-Session',key)
                    handler.send_header('Cache-Control','no-store')
                    handler.send_header('Content-Type','application/octet-stream')
                    handler.end_headers()
                    started = True
                buf = sample.get_buffer()
                handler.wfile.write(struct.pack('!I',buf.get_size())+buf.extract_dup(0,buf.get_size()))
        except OSError:
            pass
        finally:
            with guard:
                current = None
