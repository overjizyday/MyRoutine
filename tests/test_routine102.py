import tempfile, unittest
from pathlib import Path
from datetime import datetime
from server.server import Store, KST

class Routine102Test(unittest.TestCase):
    def test_persist_and_agenda(self):
        with tempfile.TemporaryDirectory() as tmp:
            p=Path(tmp)/'data.sqlite3'
            s=Store(p)
            themes=[{'name':'테스트','children':['일정']}]
            s.save_themes(themes)
            start=int(datetime(2027,3,2,9,tzinfo=KST).timestamp())
            bid=s.save_block('테스트 / 일정','계획',start,3600,'weekly')
            cid=s.save_class('과목','공부 / 수업','2027-03-02','2027-06-21',2,630,705,professor='교수',location='강의실',memo='좌석')
            s=Store(p)
            self.assertEqual(s.themes(),themes)
            items=s.agenda('2027-03-09')['items']
            self.assertEqual([i['id'] for i in items],[bid,cid])
            self.assertEqual(items[1]['memo'],'좌석')
            s.skip_class(cid,'2027-03-09',True)
            self.assertTrue(s.agenda('2027-03-09')['items'][1]['skipped'])
            s.tick(start)
            self.assertEqual(len([x for x in s.pending(start) if x['title']=='계획']),1)
            s.tick(start)
            self.assertEqual(len([x for x in s.pending(start) if x['title']=='계획']),1)
