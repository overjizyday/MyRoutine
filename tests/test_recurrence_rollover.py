import json
import tempfile
import unittest
from datetime import datetime, timedelta
from pathlib import Path
from server.server import Store, KST
from server import calendar_io, recurrence, life

class RecurrenceRolloverTests(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory();self.addCleanup(self.tmp.cleanup)
        self.s=Store(Path(self.tmp.name)/'db')
        self.at=int(datetime(2027,1,4,9,tzinfo=KST).timestamp())
    def day(self,at):return datetime.fromtimestamp(at,KST).date().isoformat()
    def rows(self,at):return self.s.agenda(self.day(at),True)['items']
    def change(self,uid,at,action,scope='one',source='block',**data):
        req=dict(id=uid,source=source,start=at,scope=scope)
        revision=recurrence.change(self.s,req)['revision']
        return recurrence.change(self.s,dict(req,action=action,revision=revision,**data))
    def changes(self,at,title='changed',duration=3600):return dict(title=title,theme='기타',start=at,end=at+duration,note='설명')
    def test_skip_and_restore_excludes_alert_focus_coverage(self):
        uid=self.s.save_block('기타','daily',self.at,3600,'daily',lock=True)
        at=self.at+86400
        self.s.tick(at)
        self.change(uid,at,'skip')
        self.assertTrue(next(x for x in self.rows(at) if x['id']==uid)['skipped'])
        self.assertFalse(self.s.blocks(at+1)['active_blocks'])
        self.s.tick(at)
        with self.s.db() as db:self.assertIsNone(db.execute('SELECT 1 FROM deliveries WHERE schedule_id=? AND due=?',('block:'+uid,at)).fetchone())
        self.assertTrue(any(x['id']==uid and not x['skipped'] for x in self.rows(at+86400)))
        self.change(uid,at,'restore')
        self.assertTrue(self.s.blocks(at+1)['active_blocks'])
    def test_one_edit_and_undo_json_roundtrip(self):
        uid=self.s.save_block('기타','weekly',self.at,3600,'weekly',photo=True,description='old')
        at=self.at+604800
        changed=self.change(uid,at,'save',changes=self.changes(at+7200))['replacement_id']
        rows=self.rows(at)
        self.assertEqual([(x['title'],x.get('skipped',False)) for x in rows],[('weekly',True),('changed',False)])
        self.assertTrue(next(x for x in rows if x['id']==changed)['photo'])
        self.assertEqual([x['id'] for x in self.rows(at+604800)],[uid])
        other=Store(Path(self.tmp.name)/'import')
        calendar_io.import_calendar(other,'json',json.dumps(calendar_io.snapshot(self.s)))
        ref=dict(id=uid,source='block',start=at,scope='one')
        got=recurrence.change(other,ref);self.assertTrue(got['changed'])
        recurrence.change(other,dict(ref,action='restore',revision=got['revision']))
        self.assertEqual([x['id'] for x in other.agenda(self.day(at),True)['items']],[uid])
        self.change(uid,at,'restore')
        self.assertEqual([x['id'] for x in self.rows(at)],[uid])
    def test_future_split_keeps_overnight_and_earlier_completion_key(self):
        at=self.at+14*3600;uid=self.s.save_block('기타','night',at,7200,'daily')
        split=at+86400
        new=self.change(uid,split,'save','future',changes=self.changes(split+60))['replacement_id']
        earlier=self.s.agenda(self.day(at),True)['items'][0]
        self.assertEqual(earlier['completion_key'],f'block:{uid}:{at}')
        rows=self.rows(split)
        old=next(x for x in rows if x['id']==uid);self.assertEqual(old['end'],at+7200)
        self.assertTrue(any(x['id']==new for x in rows))
        self.assertFalse(any(x['id']==uid for x in self.rows(split+86400)))
    def test_recorded_and_stale_rejected(self):
        uid=self.s.save_block('기타','daily',self.at,3600,'daily')
        ref=dict(id=uid,source='block',start=self.at)
        revision=recurrence.change(self.s,ref)['revision']
        self.change(uid,self.at,'skip')
        with self.assertRaises(ValueError):recurrence.change(self.s,dict(ref,revision=revision,action='skip'))
        self.change(uid,self.at,'restore')
        with self.s.db() as db:
            db.execute("INSERT INTO occurrence_outcomes VALUES(?,?,?,?,?)",(f'block:{uid}:{self.at}',self.day(self.at),'partial','{}',self.at))
        with self.assertRaises(ValueError):self.change(uid,self.at,'skip')
    def test_class_edit_skip_restore_future(self):
        uid=self.s.save_class('수업','공부 / 수업','2027-01-04','2027-02-01',1,540,600,location='강의실')
        at=self.at+604800
        changed=self.change(uid,at,'save',source='class',changes=self.changes(at+3600))['replacement_id']
        self.assertEqual([x['id'] for x in self.s.active_classes(at+3600+1)],['class:'+changed])
        self.assertFalse(self.s.active_classes(at+1))
        with self.assertRaises(ValueError):self.s.skip_class(uid,self.day(at),False)
        self.change(uid,at,'restore',source='class')
        self.assertEqual([x['id'] for x in self.s.active_classes(at+1)],['class:'+uid])
        new=self.change(uid,at,'save','future',source='class',changes=self.changes(at+3600))['replacement_id']
        self.assertEqual([x['id'] for x in self.s.active_classes(self.at+1)],['class:'+uid])
        self.assertEqual([x['id'] for x in self.s.active_classes(at+604800+3601)],['class:'+new])
    def test_ics_export_skip_and_cutoff(self):
        uid=self.s.save_block('기타','daily',self.at,3600,'daily')
        self.change(uid,self.at+86400,'skip')
        other=Store(Path(self.tmp.name)/'ics')
        ics=calendar_io.export_calendar(self.s,'ics')['content']
        self.assertIn('EXDATE:',ics)
        calendar_io.import_calendar(other,'ics',ics)
        self.assertTrue(other.agenda(self.day(self.at+86400),True)['items'][0]['skipped'])
        self.change(uid,self.at+3*86400,'save','future',changes=self.changes(self.at+3*86400))
        ics=calendar_io.export_calendar(self.s,'ics')['content']
        third=Store(Path(self.tmp.name)/'bounded')
        calendar_io.import_calendar(third,'ics',ics)
        rows=third.agenda(self.day(self.at+4*86400),True)['items']
        self.assertEqual([x['title'] for x in rows],['changed'])
    def test_batch_move_atomic_history_and_calendar(self):
        day=self.day(self.at);next_day=self.day(self.at+86400)
        for title in ('a','b','c'):life.change(self.s,'task',dict(day=day,title=title))
        a,b,c=life.read(self.s,day)['tasks']
        refs=lambda *xs:[dict(id=x['id'],revision=x['revision']) for x in xs]
        life.change(self.s,'task',dict(day=day,id=c['id'],action='done',done=True,revision=c['revision']))
        with self.assertRaises(ValueError):life.change(self.s,'task',dict(day=day,action='rollover',target_day=next_day,items=refs(a,c)))
        self.assertEqual(len(life.read(self.s,day)['tasks']),3)
        life.change(self.s,'task',dict(day=day,action='rollover',target_day=next_day,items=refs(a,b)))
        self.assertEqual([x['id'] for x in life.read(self.s,day)['tasks']],[c['id']])
        moved=life.read(self.s,next_day)['tasks'];self.assertEqual({x['id'] for x in moved},{a['id'],b['id']})
        self.assertTrue(all(x['original_day']==day and x['move_count']==1 for x in moved))
        with self.assertRaises(ValueError):life.change(self.s,'task',dict(day=next_day,action='rollover',target_day=self.day(self.at+2*86400),items=refs(a)))
        self.assertEqual({x['id'] for x in life.calendar_rows(self.s,next_day,1)[next_day] if x['source']=='task'},{a['id'],b['id']})
