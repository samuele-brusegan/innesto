"""PulseAudio/PipeWire routing for the authenticated Innesto service."""
import contextlib
import socket
import struct
import zlib
import json
import subprocess
import threading
import time

exclusive = threading.Lock()


def pulse(*args):
    return subprocess.check_output(['pactl', *args], timeout=3, text=True).strip()


def items(kind):
    return json.loads(pulse('-f', 'json', 'list', kind))


def playing():
    return any(not i['corked'] and not i['mute'] and
               i['properties'].get('application.name') != 'InnestoMic'
               for i in items('sink-inputs'))


def route(name, old):
    ids = {i['name']: i['index'] for i in items('sinks')}
    if name not in ids:
        raise RuntimeError('Output unavailable')
    pulse('set-default-sink', name)
    for stream in items('sink-inputs'):
        if stream['sink'] == ids.get(old):
            with contextlib.suppress(subprocess.CalledProcessError):
                pulse('move-sink-input', str(stream['index']), name)


def direct(mac):
    prefix = 'bluez_output.' + mac.replace(':', '_')
    for _ in range(20):
        for sink in items('sinks'):
            if sink['name'].upper().startswith(prefix.upper()):
                route(sink['name'], pulse('get-default-sink'))
                return True
        time.sleep(.25)
    return False


@contextlib.contextmanager
def module(*args):
    mid = pulse('load-module', *args)
    try:
        yield
    finally:
        with contextlib.suppress(subprocess.SubprocessError):
            pulse('unload-module', mid)


@contextlib.contextmanager
def process(*args):
    p = subprocess.Popen(args, stdin=subprocess.PIPE, stdout=subprocess.PIPE, bufsize=0)
    try:
        yield p
    finally:
        p.terminate()
        p.wait(timeout=3)
        p.stdin.close()
        p.stdout.close()


def packet(data, compact):
    # Drop every other stereo pair after a 2-sample low pass on slow links.
    if compact:
        samples = memoryview(data).cast('h')
        reduced = bytearray(len(data)//2)
        out = memoryview(reduced).cast('h')
        for i in range(0,len(samples),4):
            out[i//2] = (samples[i]+samples[i+2])//2
            out[i//2+1] = (samples[i+1]+samples[i+3])//2
        data = reduced
    payload = zlib.compress(data,1)
    return struct.pack('!BH',int(compact),len(payload))+payload


def mic_only(handler):
    if not exclusive.acquire(False):
        return handler.reply({},409)
    try:
        with contextlib.ExitStack() as stack:
            stack.enter_context(module('module-null-sink','sink_name=innesto_return','rate=16000','channels=1'))
            stack.enter_context(module('module-remap-source','master=innesto_return.monitor',
                'source_name=innesto_mic','channels=1','source_properties=device.description=InnestoMic'))
            mic = stack.enter_context(process('pacat','-p','-d','innesto_return',
                '--client-name=InnestoMic','--raw','--format=s16le','--rate=16000','--channels=1','--latency-msec=20'))
            handler.connection.settimeout(4)
            handler.send_response(200)
            handler.send_header('Connection','close')
            handler.end_headers()
            try:
                while True:
                    data = handler.rfile.read(640)
                    if len(data)!=640:
                        break
                    mic.stdin.write(data)
            except OSError:
                pass
    finally:
        exclusive.release()


def stream(handler, voice, adaptive=False):
    if not exclusive.acquire(False):
        return handler.reply({}, 409)
    try:
        with contextlib.ExitStack() as stack:
            old = pulse('get-default-sink')
            rate = 16000 if voice else 48000
            channels = 1 if voice else 2
            fmt = ['--raw', '--format=s16le', '--rate='+str(rate),
                   '--channels='+str(channels), '--latency-msec=20']
            stack.enter_context(module('module-null-sink', 'sink_name=innesto_phone',
                                       'sink_properties=device.description=Innesto', 'rate='+str(rate),
                                       'channels='+str(channels)))
            if voice:
                stack.enter_context(module('module-null-sink', 'sink_name=innesto_return',
                                           'rate=16000', 'channels=1'))
                stack.enter_context(module('module-remap-source', 'master=innesto_return.monitor',
                                           'source_name=innesto_mic', 'channels=1',
                                           'source_properties=device.description=InnestoMic'))
                mic = stack.enter_context(process('pacat', '-p', '-d', 'innesto_return',
                                                   '--client-name=InnestoMic', *fmt))
            capture = stack.enter_context(process('parec', '-d', 'innesto_phone.monitor', *fmt))
            handler.close_connection = True
            handler.send_response(200)
            handler.send_header('Content-Type', 'application/octet-stream')
            handler.send_header('Cache-Control', 'no-store')
            handler.send_header('Connection', 'close')
            handler.end_headers()
            try:
                route('innesto_phone', old)
                # One 20 ms PCM block each way. A lost peer cannot retain the route.
                handler.connection.settimeout(3)
                frame = rate * channels * 2 // 50
                compact = False
                count = 0
                while True:
                    data = capture.stdout.read(frame)
                    if not data:
                        break
                    while len(data) < frame:
                        more = capture.stdout.read(frame-len(data))
                        if not more:
                            return
                        data += more
                    if adaptive and count % 50 == 0:
                        if getattr(handler.connection, 'family', None) == socket.AF_UNIX:
                            compact = True
                        else:
                            info = handler.connection.getsockopt(socket.IPPROTO_TCP,socket.TCP_INFO,104)
                            rtt = struct.unpack_from('=I',info,68)[0]
                            compact = rtt > (35000 if compact else 75000)
                    count += 1
                    handler.wfile.write(packet(data,compact) if adaptive else data)
                    if voice:
                        block = handler.rfile.read(frame)
                        if len(block) != frame:
                            break
                        mic.stdin.write(block)
            except OSError:
                pass
            finally:
                if pulse('get-default-sink') == 'innesto_phone':
                    route(old, 'innesto_phone')
    finally:
        exclusive.release()
