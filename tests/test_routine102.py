import tempfile, unittest, sqlite3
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

    def test_old_timetable_upgrade(self):
        with tempfile.TemporaryDirectory() as tmp:
            p=Path(tmp)/'old.sqlite3'
            with sqlite3.connect(p) as db:
                db.execute("CREATE TABLE timetable(id TEXT PRIMARY KEY,title TEXT NOT NULL,theme TEXT NOT NULL,first_date TEXT NOT NULL,last_date TEXT NOT NULL,days INTEGER NOT NULL,start_min INTEGER NOT NULL,end_min INTEGER NOT NULL,priority INTEGER NOT NULL)")
                db.execute("INSERT INTO timetable VALUES('old','기존 과목','직접 입력','2027-03-02','2027-06-21',2,540,615,1)")
            s=Store(p)
            self.assertEqual(s.classes()[0]['id'],'old')
            self.assertEqual(s.classes()[0]['theme'],'직접 입력')
            s.save_class('기존 과목','공부 / 수업','2027-03-02','2027-06-21',2,540,615,1,'old','교수','장소','좌석')
            s.save_class('수정','공부 / 수업','2027-03-02','2027-06-21',2,540,615,1,'old')
            c=Store(p).classes()[0]
            self.assertEqual((c['professor'],c['location'],c['memo']),('교수','장소','좌석'))

    def test_settings_merge_restore_and_validation(self):
        with tempfile.TemporaryDirectory() as tmp:
            p=Path(tmp)/'data.sqlite3'
            s=Store(p)
            self.assertEqual(s.app_settings(),{})
            s.save_app_settings({'focus.theme':'공부','wake.hour':8},{'wake.minute':15})
            self.assertEqual(Store(p).app_settings(),{'focus.theme':'공부','wake.hour':8,'wake.minute':15})
            # A new installation must not replace previously saved settings with defaults.
            result=s.save_app_settings({}, {'wake.hour':7,'wake.minute':0,'ui.last_theme':'기타'})
            self.assertEqual(result['wake.hour'],8)
            self.assertEqual(result['wake.minute'],15)
            s.save_app_settings({'wake.hour':9},{})
            self.assertEqual(s.app_settings()['focus.theme'],'공부')
            for invalid in ({'token':'secret'},{'wake.hour':24},{'focus.enabled':1},{'focus.allowed':['a','a']}):
                with self.assertRaises(ValueError):
                    s.save_app_settings(invalid,{})
            self.assertEqual(s.app_settings()['wake.hour'],9)
