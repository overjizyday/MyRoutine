import json
import tempfile
import threading
import unittest
import urllib.request
import urllib.error
from datetime import datetime
from pathlib import Path
from server.server import Store, Server, KST, PlanConflict
from server import plan_tools

class PlanToolsTests(unittest.TestCase):
    def setUp(self):
        tmp=tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.s=Store(Path(tmp.name)/'routine.sqlite3')
        self.day='2027-01-02'
        self.previous='2027-01-01'

    def item(self, title='수업', start=540, end=600, **options):
        return dict(title=title,start=start,end=end,**options)

    def test_copy_removes_completion_and_new_ids_no_mutation(self):
        source=self.item('운동',600,660,id='old',completed=True,description='기록\n원문',habit='exercise',lock=True,photo=True)
        self.s.save_plan(self.previous,[source],False)
        old=self.s.plan(self.previous)
        result=plan_tools.preview(self.s,dict(day=self.day,mode='copy',source_day=self.previous,items=[]))
        item=result['items'][0]
        self.assertNotEqual(item['id'],'old')
        self.assertFalse(item['completed'])
        self.assertEqual(item['description'],source['description'])
        self.assertTrue(item['lock'])
        self.assertTrue(item['photo'])
        self.assertEqual(self.s.plan(self.day)['items'],[])
        self.assertEqual(self.s.plan(self.previous),old)
        self.assertNotEqual(plan_tools.preview(self.s,dict(day=self.day,mode='copy',source_day=self.previous))['items'][0]['id'],item['id'])

    def test_template_roundtrip_delete_and_duplicate_name(self):
        item=self.item('샤워',600,630,id='id1',completed=True)
        templates=plan_tools.change_template(self.s,dict(name='평일',items=[item]))['templates']
        own=next(t for t in templates if t['name']=='평일')
        self.assertEqual(own['count'],1)
        uid=own['id']
        with self.assertRaises(ValueError):plan_tools.change_template(self.s,dict(name='평일',items=[item]))
        a=plan_tools.preview(self.s,dict(day=self.day,mode='template',id=uid,items=[]))['items'][0]
        b=plan_tools.preview(self.s,dict(day=self.day,mode='template',id=uid,items=[]))['items'][0]
        self.assertNotEqual(a['id'],b['id'])
        self.assertFalse(a['completed'])
        self.s.save_plan(self.day,[a],False)
        self.assertNotIn(uid,[t['id'] for t in plan_tools.change_template(self.s,dict(action='delete',id=uid))['templates']])
        self.assertEqual(self.s.plan(self.day)['items'][0]['title'],'샤워')

    def test_text_overnight_and_reject_partial_failure(self):
        out=plan_tools.preview(self.s,dict(day=self.day,mode='text',text='7:00-07:30 기상\n23:00~06:00 수면\n종일 과제\n',items=[]))
        self.assertEqual([(i['title'],i['start'],i['end']) for i in out['items']],[('과제',0,0),('기상',420,450),('수면',1380,1800)])
        with self.assertRaisesRegex(ValueError,'2번째 줄'):
            plan_tools.preview(self.s,dict(day=self.day,mode='text',text='09:00-10:00 공부\n잘못된 줄'))
        self.assertEqual(self.s.plan(self.day)['items'],[])

    def test_duplicate_conflict_fixed_and_unsaved_plan(self):
        at=int(datetime(2027,1,2,9,0,tzinfo=KST).timestamp())
        self.s.save_block('공부','수업',at,3600,'once')
        self.s.save_plan(self.day,[self.item('저장된 옛 계획',800,900)],False)
        out=plan_tools.preview(self.s,dict(day=self.day,mode='text',text='09:00-10:00 수업\n09:30-10:30 약속\n13:00-14:00 공부',items=[self.item('공부',780,840)]))
        self.assertEqual(out['duplicates'],['수업','공부'])
        self.assertEqual([i['title'] for i in out['items']],['약속'])
        self.assertEqual(out['conflict_count'],1)
        self.assertTrue(out['conflicts'][0]['fixed'])
        self.assertEqual(out['fixed'][0]['title'],'수업')
        self.assertEqual(self.s.plan(self.day)['items'][0]['title'],'저장된 옛 계획')

    def test_overnight_next_day_and_half_open_intervals(self):
        self.s.save_plan('2027-01-03',[self.item('다음날',60,120)],False)
        out=plan_tools.preview(self.s,dict(day=self.day,mode='check',items=[
            self.item('야간',1380,1560),self.item('앞 일정',1320,1380)]))
        self.assertEqual(out['conflict_count'],1)
        self.assertEqual(out['conflicts'][0]['second'],'다음날')
        self.assertEqual(out['conflicts'][0]['start'],1500)

    def test_suggest_uses_unsaved_items(self):
        out=plan_tools.preview(self.s,dict(day=self.day,mode='suggest',items=[self.item('개인 일정',0,480)]))
        self.assertIn('수면',out['rejected'])
        self.assertFalse(any(i['title']=='수면' for i in out['items']))

    def test_stale_plan_write_rejected_and_free_preserved(self):
        p=self.s.plan(self.day)
        self.s.save_plan(self.day,[self.item('자유',1380,1440,kind='free',id='free')],True,'예외',revision=p['revision'])
        after=self.s.plan(self.day)
        with self.assertRaises(PlanConflict):self.s.save_plan(self.day,[],False,revision=p['revision'])
        self.assertEqual(self.s.plan(self.day),after)
        self.s.save_plan(self.day,after['items'],True,'예외',revision=after['revision'])
        self.assertEqual(self.s.plan(self.day)['items'][0]['kind'],'free')

    def test_http_preview_and_stale_conflict(self):
        token='1'*64
        server=Server(('127.0.0.1',0),self.s,token)
        thread=threading.Thread(target=server.serve_forever,daemon=True);thread.start()
        self.addCleanup(thread.join,3)
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        base='http://127.0.0.1:'+str(server.server_address[1])
        def request(path,payload=None,auth=True):
            headers={'Authorization':'Bearer '+token} if auth else {}
            data=json.dumps(payload).encode() if payload is not None else None
            if data is not None:headers['Content-Type']='application/json'
            with urllib.request.urlopen(urllib.request.Request(base+path,data=data,headers=headers),timeout=3) as f:return json.load(f)
        with self.assertRaises(urllib.error.HTTPError) as unauthorized:request('/api/plans/templates',auth=False)
        self.assertEqual(unauthorized.exception.code,401)
        first=request('/api/plans/get',{'day':self.day})
        preview=request('/api/plans/preview',dict(day=self.day,mode='text',text='09:00-10:00 공부',items=[]))
        updated=request('/api/plans',dict(day=self.day,items=preview['items'],confirmed=False,revision=first['revision']))
        self.assertNotEqual(first['revision'],updated['revision'])
        with self.assertRaises(urllib.error.HTTPError) as stale:request('/api/plans',dict(day=self.day,items=[],confirmed=False,revision=first['revision']))
        self.assertEqual(stale.exception.code,409)
        self.assertEqual(len(self.s.plan(self.day)['items']),1)

class NaturalAndTransferTests(unittest.TestCase):
    def setUp(self):
        tmp=tempfile.TemporaryDirectory();self.addCleanup(tmp.cleanup)
        self.s=Store(Path(tmp.name)/'routine.sqlite3');self.day='2027-01-02';self.target='2027-01-03'
    def test_korean_input_preview_and_default_duration(self):
        items,notes=plan_tools.parse_natural('2027-01-02 9시 수업, 12시 점심 (40분), 3시 운동 (45분)\n오후 6시~오후 7시 저녁\n종일 과제',self.day,60)
        self.assertEqual([(x['title'],x.get('start'),x.get('end')) for x in items],[('수업',540,600),('점심',720,760),('운동',900,945),('저녁',1080,1140),('과제',None,None)])
        self.assertTrue(any('오후' in x for x in notes));self.assertTrue(any('60분' in x for x in notes))
        out=plan_tools.preview(self.s,dict(day=self.day,mode='natural',text='23:00~06:00 수면, 오전 9시 수업',default_duration=50))
        self.assertEqual(out['items'][1]['end'],1800);self.assertEqual(self.s.plan(self.day)['items'],[])
    def test_date_mismatch_invalid_line(self):
        from datetime import date
        with self.assertRaisesRegex(ValueError,'입력 날짜'):plan_tools.parse_natural('내일 9시 수업',self.day,today=date(2027,1,2))
        with self.assertRaisesRegex(ValueError,'2번째 일정'):plan_tools.parse_natural('09:00 수업, 알수없음',self.day)
        with self.assertRaises(ValueError):plan_tools.parse_natural('오후 13시 수업',self.day)
        with self.assertRaises(ValueError):plan_tools.parse_natural('9시 수업 (0분)',self.day)
    def test_buffer_fixed_and_overlap(self):
        at=int(datetime(2027,1,2,9,0,tzinfo=KST).timestamp())
        self.s.save_block('공부','고정 수업',at,3600,'once')
        out=plan_tools.preview(self.s,dict(day=self.day,mode='natural',text='10:05 약속 (30분), 10:20 겹침 (30분)',buffer_minutes=15))
        self.assertEqual(out['conflict_count'],1)
        self.assertEqual(out['travel_count'],1);self.assertEqual(out['travel'][0]['gap'],5);self.assertTrue(out['travel'][0]['fixed'])
        with self.assertRaises(ValueError):plan_tools.preview(self.s,dict(day=self.day,buffer_minutes=181))
    def test_transfer_atomic_copy_and_move(self):
        self.s.save_plan(self.day,[dict(id='abc',title='공부',start=600,end=660,description='설명',routine_group='care'),dict(id='def',title='운동',start=700,end=740)],False)
        self.s.save_plan(self.target,[dict(id='other',title='식사',start=800,end=830)],False)
        req=dict(day=self.day,target_day=self.target,ids=['abc'],move=False,revision=self.s.plan(self.day)['revision'])
        preview=plan_tools.transfer(self.s,req)
        self.assertEqual(len(self.s.plan(self.target)['items']),1)
        copied=plan_tools.transfer(self.s,dict(req,action='apply',target_revision=preview['target_revision']))
        self.assertEqual(copied['count'],1);self.assertEqual(len(self.s.plan(self.day)['items']),2)
        new=next(x for x in self.s.plan(self.target)['items'] if x['title']=='공부')
        self.assertNotEqual(new['id'],'abc');self.assertEqual(new['routine_group'],'care');self.assertEqual(new['description'],'설명')
        req.update(ids=['def'],move=True)
        preview=plan_tools.transfer(self.s,req)
        plan_tools.transfer(self.s,dict(req,action='apply',target_revision=preview['target_revision']))
        self.assertEqual([x['id'] for x in self.s.plan(self.day)['items']],['abc'])
        self.assertEqual(len(self.s.plan(self.target)['items']),3)
    def test_transfer_duplicate_completed_and_stale_conflict(self):
        a=dict(id='abc',title='공부',start=600,end=660)
        self.s.save_plan(self.day,[a,dict(id='done',title='완료',start=800,end=830,completed=True)],False)
        self.s.save_plan(self.target,[dict(a,id='target')],False)
        req=dict(day=self.day,target_day=self.target,ids=['abc'],move=True,revision=self.s.plan(self.day)['revision'])
        with self.assertRaises(ValueError):plan_tools.transfer(self.s,req)
        with self.assertRaises(ValueError):plan_tools.transfer(self.s,dict(req,ids=['done']))
        p=plan_tools.transfer(self.s,dict(req,ids=['done'],move=False))
        self.s.save_plan(self.target,[],False)
        with self.assertRaises(plan_tools.PlanTransferConflict):plan_tools.transfer(self.s,dict(req,ids=['done'],move=False,action='apply',target_revision=p['target_revision']))
        self.assertEqual(len(self.s.plan(self.day)['items']),2)
