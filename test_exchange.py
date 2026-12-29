import io
import json
import tempfile
import unittest
from unittest.mock import patch
from threading import Thread
from pathlib import Path
from http.client import HTTPConnection
from http.server import HTTPServer
from PIL import Image
import exchange
import server

class ExchangeTests(unittest.TestCase):
    def setUp(self):
        tmp=tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        for key in ('INBOX','OUTBOX'):
            self.enterContext(patch.object(exchange,key,Path(tmp.name)/key))
        exchange.prepare()
        self.server=self.enterContext(HTTPServer(('127.0.0.1',0),server.API))
        self.server.token=b'owner'
        Thread(target=self.server.serve_forever,args=(.01,),daemon=True).start()
        self.addCleanup(self.server.shutdown)

    def call(self,path,data=None,token='owner',**headers):
        conn=HTTPConnection(*self.server.server_address,timeout=3)
        try:
            conn.request('GET' if data is None else 'POST','/drop/'+path,data,
                         {'Authorization':'Bearer '+token,**headers})
            r=conn.getresponse()
            return r.status,r.read(),r.getheader('ETag')
        finally:
            conn.close()

    def test_owner(self):
        for route in ['clip','image','file','list','alert','scan','quiet']:
            for data in (None,b'bad'):
                self.assertEqual(self.call(route,data,'wrong')[0],401)
        with patch('server.locked',return_value=True):
            for route in ['clip','image']:
                self.assertEqual(self.call(route)[0],423)

    def test_duplicate(self):
        for content in [b'hello',b'world']:
            self.assertEqual(self.call('file',content,**{'X-Name':'test.txt'})[0],200)
        self.assertEqual({p.read_bytes() for p in exchange.INBOX.iterdir()},{b'hello',b'world'})

    @patch('server.locked',return_value=False)
    def test_invalid_link(self,locked):
        for url in (b'file:///tmp/no',b'javascript:alert(1)',b'https://example.org@bad.invalid',b'https://a\nb'):
            self.assertEqual(self.call('link',url)[0],400)

    def test_partial(self):
        with self.assertRaises(EOFError):
            exchange.put(exchange.INBOX,'f',io.BytesIO(b'1'),10)
        self.assertFalse(list(exchange.INBOX.iterdir()))

    def test_names(self):
        for name in ['../out','/tmp/foo','.hidden','a/b','a\n']:
            with self.assertRaises(ValueError):
                exchange.name(name)

    def test_resume(self):
        f=exchange.OUTBOX/'book'
        f.write_bytes(b'123456')
        (exchange.OUTBOX/'link').symlink_to(f)
        self.assertEqual(json.loads(self.call('list')[1]),{'files':['book']})
        headers={'X-Name':'book'}
        status,data,tag=self.call('file',**headers)
        self.assertEqual((status,data),(200,b'123456'))
        headers.update({'X-Offset':'3','If-Match':tag})
        self.assertEqual(self.call('file',**headers)[1],b'456')
        f.write_bytes(b'new')
        self.assertEqual(self.call('file',**headers)[0],412)

    def test_scan(self):
        photo=io.BytesIO()
        Image.new('RGB',(90,140),'white').save(photo,'JPEG')
        self.assertEqual(self.call('scan',photo.getvalue(),**{'X-Name':'foto.jpg'})[0],200)
        self.assertTrue((exchange.INBOX/'foto.pdf').read_bytes().startswith(b'%PDF'))

    @patch('server.locked',return_value=False)
    @patch('exchange.subprocess.run')
    def test_clip(self,run,locked):
        run.return_value.stdout=b'hello'
        self.assertEqual(json.loads(self.call('clip')[1]),{'text':'hello'})
        self.assertEqual(self.call('clip',b'world')[0],200)
        self.assertEqual(run.call_args.kwargs['input'],b'world')
