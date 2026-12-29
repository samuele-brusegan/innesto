"""BlueZ RFCOMM transport. Each logical stream carries an independent TLS session."""
import socket
import struct
import threading
import logging

UUID = 'b626f392-277b-41af-a697-cb51f46ca0b4'
PATH = '/it/brusegan/Innesto/Transport'
HEADER = struct.Struct('!IH')


def serve(link, server):
    streams = {}
    lock = threading.Lock()

    def relay(number, stream):
        try:
            while True:
                data = stream.recv(4096)
                with lock:
                    link.sendall(HEADER.pack(number, len(data)) + data)
                if not data:
                    break
        except OSError:
            pass
        finally:
            streams.pop(number, None)
            stream.close()

    with link, link.makefile('rb') as src:
        try:
            while True:
                header = src.read(HEADER.size)
                if not header:
                    break
                number, size = HEADER.unpack(header)
                if size == 65535:
                    if number in streams or len(streams) >= 16:
                        break
                    stream, peer = socket.socketpair()
                    stream.settimeout(30)
                    peer.settimeout(15)
                    streams[number] = stream
                    tls = server.context.wrap_socket(peer, server_side=True, do_handshake_on_connect=False)
                    server.process_request(tls, ('bluetooth', number))
                    threading.Thread(target=relay, args=(number, stream), daemon=True).start()
                elif size <= 4096:
                    data = src.read(size)
                    if len(data) != size:
                        break
                    stream = streams.get(number)
                    if stream:
                        try:
                            if size:
                                stream.sendall(data)
                            else:
                                stream.shutdown(socket.SHUT_WR)
                        except OSError:
                            stream.close()
                else:
                    break
        except (OSError, struct.error):
            pass
        finally:
            for stream in list(streams.values()):
                try:
                    stream.shutdown(socket.SHUT_RDWR)
                except OSError:
                    pass
                stream.close()


def register(server):
    import dbus
    import dbus.service
    from dbus.mainloop.glib import DBusGMainLoop
    bus = dbus.SystemBus(private=True, mainloop=DBusGMainLoop())
    links = {}

    class Profile(dbus.service.Object):
        @dbus.service.method('org.bluez.Profile1', in_signature='oha{sv}', out_signature='', sender_keyword='sender')
        def NewConnection(self, device, fd, props, sender=None):
            if sender != bus.get_name_owner('org.bluez'):
                raise dbus.exceptions.DBusException('Invalid sender')
            link = socket.socket(fileno=fd.take())
            link.setblocking(True)
            links[device] = link
            threading.Thread(target=serve, args=(link, server), daemon=True).start()

        @dbus.service.method('org.bluez.Profile1', in_signature='o', out_signature='')
        def RequestDisconnection(self, device):
            link = links.pop(device, None)
            if link:
                try:
                    link.shutdown(socket.SHUT_RDWR)
                except OSError:
                    pass

        @dbus.service.method('org.bluez.Profile1', in_signature='', out_signature='')
        def Release(self):
            for device in list(links):
                self.RequestDisconnection(device)

    profile = Profile(bus, PATH)
    manager = dbus.Interface(bus.get_object('org.bluez', '/org/bluez'), 'org.bluez.ProfileManager1')
    manager.RegisterProfile(PATH, UUID, dict(Name='Innesto', Role='server', Channel=dbus.UInt16(22),
        RequireAuthentication=True, RequireAuthorization=False))
    return profile
