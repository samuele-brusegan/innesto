import io
import json
import time
import unittest
from unittest.mock import patch
from types import SimpleNamespace
import calls
import exchange

class Continuity(unittest.TestCase):
    def test_seek(self):
        self.assertEqual(exchange.resume_url('https://youtu.be/abcd?t=0',82),'https://youtu.be/abcd?t=82s')
        self.assertEqual(exchange.resume_url('https://example.org/a.mp4',2),'https://example.org/a.mp4#t=2')
        self.assertEqual(exchange.resume_url('https://example.org/video',2),'https://example.org/video')
        self.assertIsNone(exchange.resume_url('file:///etc/hosts',2))
        self.assertIsNone(exchange.resume_url('https://user:pass@example.org',2))

    def test_reply_bound_and_once(self):
        with patch.dict(exchange._actions,{},clear=True),patch.dict(exchange._answers,{},clear=True):
            exchange._actions[91]=('key','token','Innesto test',time.monotonic()+15)
            with patch('exchange.subprocess.run',return_value=SimpleNamespace(stdout='Esempio',returncode=0)):
                exchange.answer(91,'reply')
            def read(token):
                body=json.dumps([token]).encode()
                return exchange.replies(SimpleNamespace(headers={'Content-Length':len(body)},rfile=io.BytesIO(body),reply=lambda result:result))
            self.assertEqual(read('wrong'),{})
            self.assertEqual(read('token'),{'token':'Esempio'})
            self.assertEqual(read('token'),{})

    def test_expired_reply(self):
        with patch.dict(exchange._actions,{2:('key','token','Test',time.monotonic()-1)}),patch('exchange.subprocess.run') as run:
            exchange.answer(2,'reply')
            run.assert_not_called()

    def test_pulse_route(self):
        cards=[dict(index=15,name='bluez_card.test',active_profile='headset-audio-gateway')]
        def nodes(kind):
            if kind=='cards':return cards
            return [dict(name='phone_'+kind,properties={'device.name':'bluez_card.test'})]
        def fake(*args):
            if args[0]=='get-default-sink':return 'speakers'
            if args[0]=='get-default-source':return 'mic'
            return ''
        with patch('calls.items',side_effect=nodes),patch('calls.pactl',side_effect=fake) as run:
            calls.start()
            streams=[c.args[2:4] for c in run.call_args_list if c.args[0]=='load-module']
            self.assertEqual(streams,[('source=phone_sources','sink=speakers'),('source=mic','sink=phone_sinks')])

    def test_native_gateway(self):
        def nodes(kind):
            if kind=='cards':
                return [dict(name='bluez_card.PHONE',active_profile='audio-gateway')]
            prefix='bluez_input.' if kind=='sink-inputs' else 'bluez_output.'
            return [dict(index=5,properties={'node.name':prefix+'PHONE.0'}),
                    dict(index=9,properties={'node.name':prefix+'HEADSET.1'})]
        with patch('calls.items',side_effect=nodes),patch('calls.pactl',return_value='') as run:
            calls.start()
            calls.stop()
            self.assertEqual([x.args for x in run.call_args_list if x.args[0].startswith('set-')],
                [('set-sink-input-mute','5','0'),('set-source-output-mute','5','0'),
                 ('set-sink-input-mute','5','1'),('set-source-output-mute','5','1')])

    def test_stop_only_own_modules(self):
        listing='43\tmodule-loopback\tsource=mic\n44\tmodule-loopback\tsink_input_properties=media.name=InnestoCall'
        with patch('calls.pactl',return_value=listing) as run:
            calls.unload()
            self.assertEqual(run.call_args.args,('unload-module','44'))
