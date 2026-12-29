import contextlib
import importlib.util
import io
import json
import os
from pathlib import Path
import stat
import tempfile
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location('installer', Path(__file__).parent / 'packaging' / 'install.py')
installer = importlib.util.module_from_spec(spec)
spec.loader.exec_module(installer)


class InstallerTest(unittest.TestCase):
    def test_adb_devices_parses_only_online_devices(self):
        output = 'List of devices attached\none\tdevice\ntwo\toffline\nthree\tunauthorized\n'
        with patch.object(installer, 'run', return_value=type('R', (), {'stdout': output})()):
            self.assertEqual(installer.adb_devices('adb'), ['one'])

    def test_write_profile_contains_owner_material_and_private_permissions(self):
        with tempfile.TemporaryDirectory() as folder:
            config = Path(folder)
            (config / 'network').write_text('INNESTO_IP=192.168.1.20\n')
            (config / 'token').write_text('a' * 64 + '\n')
            (config / 'cert.pem').write_text('-----BEGIN CERTIFICATE-----\nabc\n-----END CERTIFICATE-----\n')
            with patch.object(installer, 'radio_addresses', return_value=['AA:BB:CC:DD:EE:FF']):
                path = installer.write_profile(config)
            data = json.loads(path.read_text())
            self.assertEqual(data['host'], '192.168.1.20')
            self.assertEqual(data['token'], 'a' * 64)
            self.assertEqual(data['radio'], ['AA:BB:CC:DD:EE:FF'])
            self.assertEqual(stat.S_IMODE(path.stat().st_mode), 0o600)

    def test_main_installs_payload_without_systemd_or_adb(self):
        with tempfile.TemporaryDirectory() as home_folder, tempfile.TemporaryDirectory() as payload_folder:
            home = Path(home_folder)
            payload = Path(payload_folder) / 'payload'
            app = payload / 'app'
            (app / 'bin').mkdir(parents=True)
            (app / 'assets').mkdir()
            (app / 'android').mkdir()
            (app / 'bin' / 'innesto').write_text('#!/bin/sh\n')
            (app / 'assets' / 'innesto.svg').write_text('<svg/>\n')
            (app / 'android' / 'Innesto.apk').write_bytes(b'apk')
            (app / 'hub.py').write_text('# hub\n')
            state = home / '.local' / 'share' / 'innesto'
            config = home / '.config' / 'innesto'
            argv = [
                str(payload), '--prefix', str(state), '--config', str(config),
                '--ip', '192.0.2.20', '--yes', '--skip-deps', '--no-service',
                '--no-adb', '--no-open',
            ]
            with patch.object(Path, 'home', return_value=home), \
                    patch.object(installer, 'download_dir', return_value=home), \
                    contextlib.redirect_stdout(io.StringIO()):
                self.assertEqual(installer.main(argv), 0)
            self.assertTrue((state / 'innesto').exists())
            self.assertTrue((config / 'cert.pem').exists())
            self.assertEqual((config / 'network').read_text(), 'INNESTO_IP=192.0.2.20\n')
            desktop = (home / '.local/share/applications/innesto.desktop').read_text()
            self.assertIn('Exec=' + str(state / 'innesto'), desktop)
            unit = (home / '.config/systemd/user/innesto.service').read_text()
            self.assertIn('ExecStart=/usr/bin/python3 %h/.local/share/innesto/app/server.py', unit)
            self.assertIn('EnvironmentFile=%h/.config/innesto/network', unit)
            self.assertTrue(list(config.glob('profile-*.json')))
            self.assertEqual((home / 'Innesto.apk').read_bytes(), b'apk')

    def test_service_write_replaces_symlink_without_touching_target(self):
        with tempfile.TemporaryDirectory() as home_folder, tempfile.TemporaryDirectory() as target_folder:
            home = Path(home_folder)
            target = Path(target_folder) / 'innesto.service'
            target.write_text('contenuto originale\n')
            units = home / '.config' / 'systemd' / 'user'
            units.mkdir(parents=True)
            (units / 'innesto.service').symlink_to(target)
            state = home / '.local' / 'share' / 'innesto'
            config = home / '.config' / 'innesto'
            with patch.object(Path, 'home', return_value=home):
                installer.install_user_service(state, config, type('A', (), {'no_service': True})())
            self.assertFalse((units / 'innesto.service').is_symlink())
            self.assertEqual(target.read_text(), 'contenuto originale\n')
            self.assertIn('ExecStart=/usr/bin/python3', (units / 'innesto.service').read_text())



if __name__ == '__main__':
    unittest.main()
