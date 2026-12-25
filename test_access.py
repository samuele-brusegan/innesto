import hashlib
import json
from pathlib import Path
import tempfile
from unittest import TestCase
from unittest.mock import patch
import access


class AccessTests(TestCase):
    def test_isolation(self):
        token=b'1'*64
        with tempfile.TemporaryDirectory() as d,patch.object(access,'folder',Path(d)):
            entry=Path(d)/hashlib.sha256(token).hexdigest()
            def ok(path,method='POST'):
                return access.allowed(b'Bearer '+token,b'2'*64,path,method)
            for role in ['status','media']:
                entry.write_text(json.dumps(dict(role=role,expires=9999999999)))
                self.assertTrue(ok('/status','GET'))
                self.assertEqual(ok('/media/toggle'),role=='media')
                for path in ['/camera','/input','/unlock','/lock','/audio/mic','/live']:
                    self.assertFalse(ok(path))
                    self.assertFalse(ok(path,'GET'))
            entry.unlink()
            self.assertFalse(ok('/status','GET'))

    @patch('access.subprocess.run')
    @patch('access.next_attempt',0)
    @patch('access.subprocess.check_output')
    @patch('pam.pam')
    def test_failed_auth(self,pam,session,run):
        session.return_value=f'User={access.os.getuid()}\nActive=yes\nLockedHint=yes\nId=1'
        pam.return_value.authenticate.return_value=False
        self.assertFalse(access.unlock('test-only'))
        self.assertFalse(access.unlock('test-only'))
        pam.return_value.authenticate.assert_called_once()
        run.assert_not_called()
