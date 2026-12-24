import os
os.environ['GSETTINGS_BACKEND'] = 'memory'
import unittest
from unittest.mock import patch
import innesto


class TestFaro(unittest.TestCase):
    def test_settings(self):
        prefs = innesto.settings('test')
        before = prefs.get_value('command-list')
        innesto.configure('test', True)
        after = prefs.get_value('command-list')
        for key, value in innesto.entries().items():
            self.assertEqual(after.lookup_value(key, None), value)
        innesto.configure('test', False)
        self.assertEqual(prefs.get_value('command-list'), before)

    @patch('innesto.call')
    def test_remote(self, call):
        device = dict(Id='abc', Name='Studio', Type='desktop', Connected=True, Paired=True)
        def reply(path, interface, method, signature=None, args=None):
            if method == 'GetManagedObjects':
                return ({'/pc': {innesto.GS + '.Device': device}},)
            if method == 'Describe':
                return ((True, 's', []),)
            if method == 'Start':
                group = args[0][0]
                items = [{':submenu': (1, 0)}] if not group else [
                    {'action': 'device.executeCommand', 'target': k}
                    for k in ['restart', 'innesto-lock', 'innesto-on', 'innesto-off']]
                return ([(group, 0, items)],)
        call.side_effect = reply
        self.assertEqual(len(innesto.listing(True)), 1)
        for action in innesto.LABELS:
            innesto.send('abc', action)
            self.assertEqual(call.call_args.args[2], 'Activate')
            self.assertEqual(call.call_args.args[4][1][0].unpack(), 'innesto-' + action)
        with self.assertRaises(RuntimeError):
            innesto.send('abc', 'restart')
        device['Connected'] = False
        self.assertEqual(innesto.listing(True), [])
        with self.assertRaises(RuntimeError):
            innesto.send('abc', 'lock')
