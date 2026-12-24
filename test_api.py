from http.client import HTTPConnection
from http.server import HTTPServer
from threading import Thread
import unittest
from unittest.mock import patch
from server import API


class TestAPI(unittest.TestCase):
    @patch('server.innesto.local')
    def test_commands(self, local):
        with HTTPServer(('127.0.0.1', 0), API) as server:
            server.token = b'test'
            Thread(target=server.serve_forever, daemon=True).start()
            try:
                def post(path, token='test'):
                    c = HTTPConnection(*server.server_address, timeout=2)
                    c.request('POST', path, headers={'Authorization': 'Bearer ' + token})
                    response = c.getresponse()
                    response.read()
                    c.close()
                    return response.status
                self.assertEqual(post('/lock', 'wrong'), 401)
                self.assertEqual(post('/unlock'), 404)
                local.assert_not_called()
                for path, key in [('/lock','lock'),('/screen/off','off'),('/screen/on','on')]:
                    self.assertEqual(post(path), 200)
                    local.assert_called_once_with(key)
                    local.reset_mock()
            finally:
                server.shutdown()
