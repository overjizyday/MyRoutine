import json
import base64
import unittest
import threading
from datetime import timezone
from unittest.mock import Mock, patch
from server import github_sync

class GitHubSyncTests(unittest.TestCase):
    def test_identical_snapshot_skips_write(self):
        data={'schema_version':1,'days':{}}
        old=dict(data,synced_at='old')
        with patch.object(github_sync,'snapshot',return_value=data), patch.object(github_sync,'request',return_value={'sha':'old','content':base64.b64encode(json.dumps(old).encode()).decode()}) as request:
            self.assertFalse(github_sync.sync_once(None,'fake',timezone.utc))
            request.assert_called_once_with('fake')

    def test_changed_snapshot_uses_existing_sha(self):
        with patch.object(github_sync,'snapshot',return_value={'days':{'new':[]}}), patch.object(github_sync,'request',return_value={'sha':'old','content':base64.b64encode(b'{"days":{}}').decode()}) as request:
            self.assertTrue(github_sync.sync_once(None,'fake',timezone.utc))
            self.assertEqual(request.call_count,2)
            self.assertEqual(request.call_args.args[2]['sha'],'old')

    def test_settings_and_coalesced_requests(self):
        from unittest.mock import MagicMock
        store=MagicMock()
        store.setting.side_effect=lambda key,default:default
        controller=github_sync.SyncController(store,'fake',threading.Event(),timezone.utc)
        self.assertEqual(controller.status()['interval_minutes'],5)
        self.assertEqual(controller.configure(10)['interval_minutes'],10)
        store.put_setting.assert_called_with('github_sync_minutes',10)
        for invalid in (0,61,True,1.5,'5'):
            with self.assertRaises(ValueError):controller.configure(invalid)
        controller.pending=False
        controller.trigger()
        controller.trigger()
        self.assertTrue(controller.status()['queued'])
        self.assertFalse(controller.status()['running'])
        disabled=github_sync.SyncController(store,'',threading.Event(),timezone.utc)
        with self.assertRaises(ValueError):disabled.trigger()
