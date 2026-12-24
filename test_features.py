import io
import struct
import unittest
from unittest.mock import patch, Mock
import zlib

import desktop
import proximity
import soundbridge


class Features(unittest.TestCase):
    def test_packets(self):
        frame = struct.pack('<hhhh',100,-100,200,-200)*480
        for slow in (False,True):
            packet = soundbridge.packet(frame,slow)
            reduced,length = struct.unpack('!BH',packet[:3])
            self.assertEqual(len(packet)-3,length)
            self.assertEqual(bool(reduced),slow)
            self.assertEqual(zlib.decompress(packet[3:]),
                             struct.pack('<hh',150,-150)*480 if slow else frame)

    @patch('desktop.current',('abc','path'))
    @patch('desktop.session')
    def test_input(self,send):
        event = dict(type='text',value='aè')
        self.assertFalse(desktop.control('wrong',event,lambda:False))
        self.assertFalse(desktop.control('abc',event,lambda:True))
        send.assert_not_called()
        self.assertTrue(desktop.control('abc',event,lambda:False))
        self.assertEqual(send.call_count,4)
        self.assertEqual(send.call_args.args[-1],(ord('è'),False))

    def test_beacon(self):
        watch = proximity.Watch('test')
        watch.update('other',dict(RSSI=-40))
        watch.update('phone',dict(ServiceData={'test':[]},RSSI=-95))
        self.assertIsNone(watch.last)
        watch.update('phone',dict(RSSI=-52))
        self.assertEqual(watch.state,'armed')
        seen = watch.last
        watch.update('phone',dict(RSSI=-96))
        self.assertEqual(watch.last,seen)

    @patch('soundbridge.pulse',side_effect=['1','2','',''])
    @patch('soundbridge.subprocess.Popen')
    def test_phone_microphone(self,process,pulse):
        client=Mock()
        client.rfile=io.BytesIO(bytes(640))
        soundbridge.mic_only(client)
        process.return_value.stdin.write.assert_called_once_with(bytes(640))
        process.return_value.terminate.assert_called_once()
        self.assertFalse(soundbridge.exclusive.locked())
