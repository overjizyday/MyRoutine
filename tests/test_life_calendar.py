import json
import tempfile
import unittest
from datetime import datetime, timedelta
from pathlib import Path
from server.server import Store, KST
from server import life, calendar_io

class LifeCalendarTests(unittest.TestCase):
    def setUp(self):
        tmp=tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.path=Path(tmp.name)/'db.sqlite3'
        self.s=Store(self.path)
        self.today=datetime.now(KST).date()
        self.day=self.today.isoformat()
        self.next=(self.today+timedelta(days=1)).isoformat()
        self.previous=(self.today-timedelta(days=1)).isoformat()
    def at(self, day, hour):
        return int(datetime.fromisoformat(day).replace(hour=hour,tzinfo=KST).timestamp())
    def change(self,path,**values):
        return life.change(self.s,path,dict(day=self.day,**values))
    def range(self,first=None,days=1,branch='main'):
        return calendar_io.calendar_range(self.s,branch,first or self.day,days)['days']
    def test_calendar_separate_types_and_no_schedule_side_effect(self):
        self.change('task',title='과제 제출')
        task=life.read(self.s,self.day)['tasks'][0]
        self.s.save_block('공부','시험',self.at(self.day,0),86400,'once',all_day=True,dday=True)
        self.s.save_block('기타','수업',self.at(self.day,10),3600,'once')
        self.change('log',id='nails',status='done')
        self.change('log',id='shave',status='skipped')
        rows=self.range()[0];self.assertEqual({x['title'] for x in rows['items']},{'시험','수업'})
        self.assertTrue(next(x for x in rows['items'] if x['title']=='시험')['dday'])
        care=next(x for x in rows['life_items'] if x['id']=='care')
        self.assertEqual((care['done_count'],care['skipped_count'],care['due_count']),(1,1,7))
        self.assertEqual(next(x for x in rows['life_items'] if x['source']=='task')['completed'],False)
        self.change('task',id=task['id'],action='done',done=True)
        self.assertTrue(next(x for x in self.range()[0]['life_items'] if x['source']=='task')['completed'])
        future=self.range(self.next)[0]
        self.assertFalse(any(x['source']=='task' for x in future['life_items']))
        self.assertTrue(next(x for x in future['life_items'] if x['id']=='care')['projected'])
        self.assertEqual(self.s.plan(self.day)['items'],[])
        self.assertTrue(all(x['source']!='routine' for x in self.s.agenda(self.day,True)['items']))
        # No fake historical dues before initial item creation.
        self.assertEqual(self.range(self.previous)[0]['life_items'],[])
    def test_recurring_and_overnight_group_link(self):
        bid=self.s.save_block('자기관리','세면',self.at(self.day,23),7200,'daily',routine_group='care')
        first=next(x for x in self.s.agenda(self.day,True)['items'] if x['id']==bid)
        self.assertEqual(first['routine_day'],self.day)
        next_day=[x for x in self.range(self.next)[0]['items'] if x['id']==bid]
        self.assertEqual({x['routine_day'] for x in next_day},{self.day,self.next})
        self.change('log',id='nails',status='done')
        with self.s.db() as db:self.assertEqual(db.execute('SELECT COUNT(*) FROM occurrence_completions').fetchone()[0],0)
        # An edit from an old client must preserve the link.
        self.s.save_block('자기관리','세면 수정',self.at(self.day,23),7200,'daily',block_id=bid)
        self.assertEqual(self.s.blocks()['blocks'][0]['routine_group'],'care')
        ref=dict(branch='main',source='block',id=bid)
        item=calendar_io.calendar_item(self.s,ref)
        self.assertIn('care',[g['id'] for g in item['routine_groups']])
        calendar_io.calendar_item(self.s,dict(ref,action='save',revision=item['revision'],changes={'routine_group':'exercise'}))
        self.assertEqual(self.s.blocks()['blocks'][0]['routine_group'],'exercise')
        item=calendar_io.calendar_item(self.s,ref)
        calendar_io.calendar_item(self.s,dict(ref,action='save',revision=item['revision'],changes={'routine_group':''}))
        self.assertEqual(self.s.blocks()['blocks'][0]['routine_group'],'')
        self.assertEqual(life.groups(self.s,self.day)[0]['items'][6]['status'],'done')
    def test_json_set_roundtrip_and_old_set_without_group(self):
        uid=self.s.save_block('자기관리','운동',self.at(self.day,12),3600,'daily',routine_group='exercise')
        data=calendar_io.snapshot(self.s)
        copy=Store(self.path.with_name('copy.db'))
        info=calendar_io.stage_calendar(copy,'json',json.dumps(data),'루틴 세트')
        branch=info['id']
        # Scratch preview and active-set occurrence both retain the ID, but private life data stays in Main.
        row=self.range_for(copy,branch)[0]['items'][0]
        self.assertEqual(row['routine_group'],'exercise')
        self.assertNotIn('life_items',self.range_for(copy,branch)[0])
        calendar_io.configure_set(copy,branch,True,self.day,self.next)
        self.assertEqual(next(r for r in copy.agenda(self.day,True)['items'] if r['id']==uid)['routine_group'],'exercise')
        calendar_io.configure_set(copy,branch,False)
        calendar_io.merge_branch(copy,branch)
        self.assertEqual(copy.blocks()['blocks'][0]['routine_group'],'exercise')
        for b in data['blocks']:b.pop('routine_group',None)
        other=Store(self.path.with_name('old.db'))
        calendar_io.import_calendar(other,'json',json.dumps(data))
        self.assertEqual(other.blocks()['blocks'][0]['routine_group'],'')
    def range_for(self,store,bid):
        return calendar_io.calendar_range(store,bid,self.day,1)['days']
    def test_all_day_link_and_legacy_migration(self):
        uid=self.s.save_block('자기관리','관리일',self.at(self.day,0),86400,'once',all_day=True,routine_group='care')
        row=next(x for x in self.range()[0]['items'] if x['id']==uid)
        self.assertEqual(row['routine_day'],self.day)
        with self.s.db() as db:
            # Simulate a pre-upgrade schema with real rows intact.
            db.execute('ALTER TABLE time_blocks DROP COLUMN routine_group')
            db.execute('ALTER TABLE life_items DROP COLUMN created_day')
        self.s=Store(self.path)
        self.assertEqual(self.s.blocks()['blocks'][0]['title'],'관리일')
        self.assertEqual(self.s.blocks()['blocks'][0]['routine_group'],'')
        self.assertEqual(len(life.groups(self.s,self.day)[0]['items']),9)
