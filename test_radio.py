import socket
import os
import ssl
import subprocess
import tempfile
from pathlib import Path
import threading
import unittest
from unittest.mock import Mock
import radio


class TlsTransportTest(unittest.TestCase):
    def test_tls_file_round_trip(self):
        # Replace only the radio with a stream socket. TLS terminates inside serve.
        with tempfile.TemporaryDirectory() as folder:
            cert, key = Path(folder)/'cert', Path(folder)/'key'
            subprocess.run(['openssl','req','-x509','-newkey','rsa:2048','-nodes',
                '-keyout',key,'-out',cert,'-days','1','-subj','/CN=localhost',
                '-addext','subjectAltName=DNS:localhost'],check=True,stderr=subprocess.DEVNULL)
            server=Mock()
            server.context=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
            server.context.minimum_version=ssl.TLSVersion.TLSv1_3
            server.context.load_cert_chain(cert,key)
            ctx=ssl.create_default_context(cafile=str(cert))
        data=os.urandom(65536)
        def echo(peer):
            with peer, peer.makefile('rb') as src:
                peer.sendall(src.read(len(data)))
        server.process_request.side_effect=lambda peer, addr: threading.Thread(
            target=echo,args=(peer,),daemon=True).start()
        link, remote=socket.socketpair()
        remote.settimeout(4)
        worker=threading.Thread(target=radio.serve,args=(link,server),daemon=True)
        worker.start()
        with remote, remote.makefile('rb') as reader:
            remote.sendall(radio.HEADER.pack(1,65535))
            incoming,outgoing=ssl.MemoryBIO(),ssl.MemoryBIO()
            client=ctx.wrap_bio(incoming,outgoing,server_hostname='localhost')
            def flush():
                while outgoing.pending:
                    block=outgoing.read(4096)
                    remote.sendall(radio.HEADER.pack(1,len(block))+block)
            def receive():
                flush()
                number,size=radio.HEADER.unpack(reader.read(6))
                self.assertEqual(number,1)
                self.assertGreater(size,0)
                incoming.write(reader.read(size))
            while True:
                try:
                    client.do_handshake()
                    break
                except ssl.SSLWantReadError:
                    receive()
            self.assertEqual(client.write(data),len(data))
            flush()
            result=bytearray()
            while len(result)<len(data):
                try:
                    result.extend(client.read(16384))
                except ssl.SSLWantReadError:
                    receive()
            self.assertEqual(result,data)
        worker.join(3)
        self.assertFalse(worker.is_alive())


class RadioTests(unittest.TestCase):
    def setUp(self):
        self.client, link = socket.socketpair()
        self.client.settimeout(3)
        self.reader = self.client.makefile('rb')
        self.peers = {}
        server = Mock()
        server.context.wrap_socket.side_effect = lambda peer, **kwargs: peer

        def accept(peer, address):
            self.peers[address[1]] = peer
            peer.sendall(b'ready')

        server.process_request.side_effect = accept
        self.worker = threading.Thread(target=radio.serve, args=(link, server), daemon=True)
        self.worker.start()

    def tearDown(self):
        self.reader.close()
        self.client.close()
        self.worker.join(3)
        for peer in self.peers.values():
            peer.close()
        self.assertFalse(self.worker.is_alive())

    def packet(self):
        number, size = radio.HEADER.unpack(self.reader.read(6))
        return number, self.reader.read(size)

    def test_interleaved_bidirectional_streams(self):
        for number in (1, 2):
            self.client.sendall(radio.HEADER.pack(number, 65535))
            self.assertEqual(self.packet(), (number, b'ready'))
        for number in (1, 2, 1, 2):
            data = bytes([number]) * 4096
            self.client.sendall(radio.HEADER.pack(number, len(data)) + data)
            self.assertEqual(self.peers[number].recv(len(data), socket.MSG_WAITALL), data)
            self.peers[number].sendall(data)
            self.assertEqual(self.packet(), (number, data))
        self.client.sendall(radio.HEADER.pack(1, 0))
        self.assertEqual(self.peers[1].recv(1), b'')
        self.peers[1].close()
        self.assertEqual(self.packet(), (1, b''))
        self.peers[2].sendall(b'still open')
        self.assertEqual(self.packet(), (2, b'still open'))

    def test_oversized_frame_closes_link(self):
        self.client.sendall(radio.HEADER.pack(3, 4097))
        self.assertEqual(self.reader.read(1), b'')
