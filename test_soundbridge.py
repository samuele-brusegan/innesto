import io
import unittest
from unittest.mock import Mock, patch
import soundbridge as bridge


class AudioTests(unittest.TestCase):
    @patch('soundbridge.items')
    def test_activity(self, items):
        stream = {'mute':False, 'corked':False, 'properties':{'application.name':'Firefox'}}
        for changes, expected in [({}, True), ({'mute':True}, False), ({'corked':True}, False),
                                  ({'properties':{'application.name':'InnestoMic'}}, False)]:
            items.return_value = [dict(stream, **changes)]
            self.assertEqual(bridge.playing(), expected)

    @patch('soundbridge.route')
    @patch('soundbridge.pulse', return_value='speakers')
    @patch('soundbridge.items', return_value=[{'name':'bluez_output.00_AB.1'}])
    def test_direct(self, items, pulse, route):
        self.assertTrue(bridge.direct('00:AB'))
        route.assert_called_once_with('bluez_output.00_AB.1', 'speakers')

    @patch('soundbridge.route')
    @patch('soundbridge.pulse', side_effect=['speakers','1','2','3','innesto_phone','','',''])
    @patch('soundbridge.subprocess.Popen')
    def test_voice_and_restore(self, popen, pulse, route):
        mic, capture = Mock(), Mock()
        popen.side_effect = [mic, capture]
        capture.stdout = io.BytesIO(bytes(1280))
        h = Mock()
        h.wfile = io.BytesIO()
        h.rfile = io.BytesIO(bytes(640))
        bridge.stream(h, True)
        mic.stdin.write.assert_called_once_with(bytes(640))
        self.assertEqual(len(h.wfile.getvalue()),1280)
        route.assert_called_with('speakers','innesto_phone')
        self.assertFalse(bridge.exclusive.locked())
        mic.terminate.assert_called_once()
        capture.terminate.assert_called_once()
