import unittest
from unittest.mock import patch
import pcstate


class StatusTests(unittest.TestCase):
    @patch('pcstate.innesto.call')
    def test_player_priority(self, call):
        prefix='org.mpris.MediaPlayer2.'
        call.side_effect=[([prefix+'first',prefix+'second'],),
                          ({'PlaybackStatus':'Paused'},),
                          ({'PlaybackStatus':'Playing','Metadata':{'xesam:title':'Test',
                            'mpris:length':3000000}},)]
        player=pcstate.players()[0]
        self.assertEqual((player['title'],player['duration_s']),('Test',3))

    @patch('pcstate.innesto.call',side_effect=RuntimeError)
    @patch('pcstate.soundbridge.items',side_effect=RuntimeError)
    @patch('pcstate.subprocess.check_output',side_effect=RuntimeError)
    def test_partial(self,*mocks):
        state=pcstate.snapshot(3,True)
        self.assertTrue(state['screen_off'])
        self.assertFalse(state['screen_active'])
        for key in ('locked','now_playing','audio_apps','open_apps'):
            self.assertIsNone(state[key])
