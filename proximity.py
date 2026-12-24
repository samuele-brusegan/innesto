"""One-shot proximity lock. A new beacon must be observed before arming."""
import threading
import time
from gi.repository import Gio, GLib
import innesto

mutex = threading.Lock()
watch = None


class Watch:
    def __init__(self, beacon):
        self.beacon = beacon
        self.last = None
        self.start = time.monotonic()
        self.stop = threading.Event()
        self.state = 'waiting'
        self.paths = set()
        self.rssi = {}

    def update(self, path, props):
        if self.beacon in props.get('ServiceData',{}):
            self.paths.add(path)
        if 'RSSI' in props:
            self.rssi[path] = props['RSSI']
        if path in self.paths and ('RSSI' in props or self.beacon in props.get('ServiceData',{})) and self.rssi.get(path,-127) >= -82:
            self.last = time.monotonic()
            self.state = 'armed'

    def run(self):
        bus = Gio.bus_get_sync(Gio.BusType.SYSTEM,None)
        def call(path, interface, method, sig='()', args=()):
            return bus.call_sync('org.bluez',path,interface,method,GLib.Variant(sig,args),
                                 None,Gio.DBusCallFlags.NONE,4000,None).unpack()
        subs = []
        adapter = None
        try:
            objects, = call('/','org.freedesktop.DBus.ObjectManager','GetManagedObjects')
            adapter = next(p for p,obj in objects.items() if obj.get('org.bluez.Adapter1',{}).get('Powered'))
            for p,obj in objects.items():
                self.rssi[p] = obj.get('org.bluez.Device1',{}).get('RSSI',-127)
            def changed(bus,sender,path,iface,signal,params,*rest):
                values = params.unpack()
                if signal == 'InterfacesAdded':
                    self.update(values[0],values[1].get('org.bluez.Device1',{}))
                elif values[0]=='org.bluez.Device1':
                    self.update(path,values[1])
            for signal in ('PropertiesChanged','InterfacesAdded'):
                subs.append(bus.signal_subscribe('org.bluez',None,signal,None,None,
                    Gio.DBusSignalFlags.NONE,changed))
            options = {'Transport':GLib.Variant('s','le'),'DuplicateData':GLib.Variant('b',True)}
            call(adapter,'org.bluez.Adapter1','SetDiscoveryFilter','(a{sv})',(options,))
            call(adapter,'org.bluez.Adapter1','StartDiscovery')
            while not self.stop.wait(1):
                now = time.monotonic()
                if self.last is None and now-self.start>45:
                    self.state = 'missing'
                    break
                if self.last is not None and now-self.last>35:
                    innesto.local('lock')
                    self.state = 'locked'
                    break
        except Exception:
            self.state = 'error'
        finally:
            for sub in subs:
                bus.signal_unsubscribe(sub)
            if adapter:
                try:
                    call(adapter,'org.bluez.Adapter1','StopDiscovery')
                except GLib.Error:
                    pass


def set_watch(beacon):
    global watch
    with mutex:
        if watch:
            watch.stop.set()
            watch.thread.join(5)
        watch = None
        if beacon:
            watch = Watch(beacon)
            watch.thread = threading.Thread(target=watch.run,daemon=True)
            watch.thread.start()
