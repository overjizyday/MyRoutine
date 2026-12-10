import tempfile
import unittest
from pathlib import Path
from datetime import datetime
from server.server import Store,KST
from server.github_commands import apply

class CommandTests(unittest.TestCase):
    def test_move_once_and_reject_stale(self):
        with tempfile.TemporaryDirectory() as td:
            store=Store(Path(td)/'test.sqlite3')
            day='2030-01-02'
            anchor=int(datetime.fromisoformat(day).replace(tzinfo=KST).timestamp())
            now=anchor+3600
            uid=store.save_block('공부','Study',anchor+7200,3600,'once',lock=False)
            command=dict(id='one',action='move',source='block',item_id=uid,day=day,expected_start=anchor+7200,expected_end=anchor+10800,expected_title='Study',start=anchor+14400,end=anchor+18000,expires_at=now+3600)
            apply(store,command,KST,now)
            store.put_setting('github_sync_commands',True)
            apply(store,command,KST,now)
            apply(store,command,KST,now)
            apply(store,dict(command,id='two'),KST,now)
            with store.db() as db:
                self.assertEqual(db.execute('SELECT start_at FROM time_blocks WHERE id=?',(uid,)).fetchone()[0],anchor+14400)
                rows=db.execute('SELECT result FROM github_commands ORDER BY seq').fetchall()
                self.assertEqual(len(rows),2)
                self.assertIn('"applied"',rows[0][0])
                self.assertIn('"rejected"',rows[1][0])
