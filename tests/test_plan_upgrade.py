import tempfile
import unittest
from pathlib import Path
from server.server import Store, VERSION

class PlanUpgradeTests(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.s=Store(Path(self.tmp.name)/'db')
    def test_coverage_overlap_and_all_day(self):
        items=[dict(title='수면',start=0,end=480),dict(title='공부',start=400,end=1200),dict(title='생일',kind='all_day')]
        self.s.save_plan('2027-01-02',items,True)
        p=self.s.plan('2027-01-02')
        self.assertEqual(p['coverage'],1200)
        self.assertEqual(p['gaps'],[dict(start=1200,end=1440)])
        self.assertTrue(self.s.agenda('2027-01-02')['items'][0]['all_day'])
    def test_theme_options_and_misc(self):
        with self.assertRaises(ValueError): self.s.save_themes([dict(name='기타',children=['x'])])
        self.s.save_themes([dict(name='공부',children=['전공'],options={'전공':{'lock':True,'photo':True}})])
        self.s.save_plan('2027-01-02',[dict(title='공부',start=0,end=1200,theme='공부 / 전공')],True)
        self.assertTrue(self.s.plan('2027-01-02')['items'][0]['lock'])
    def test_habit_and_macro(self):
        self.s.save_habits({'exercise':dict(enabled=True,since='2027-01-01',recommend=2,required=4)})
        self.assertEqual(self.s.habit_status('2027-01-05')[1]['state'],'required')
        with self.assertRaises(ValueError): self.s.save_plan('2027-01-05',[dict(title='계획',start=0,end=1200)],True)
        self.s.save_plan('2027-01-05',[dict(title='운동',start=0,end=1200,habit='exercise',completed=True)],True)
        self.assertEqual(self.s.habit_status('2027-01-06')[1]['state'],'normal')
        m=dict(title='식사',theme='기타',start=720,duration=30,habit='')
        self.assertEqual(self.s.save_macros([m]),[m])
        self.assertEqual(self.s.macros(),[m])
    def test_fixed_time_suggestions(self):
        result=self.s.draft_suggestions('2027-01-02')
        self.assertTrue(result['items'])
        self.assertEqual(self.s.plan('2027-01-02')['items'],[])
    def test_all_day_block(self):
        from datetime import datetime
        from server.server import KST
        at=int(datetime(2027,1,2,tzinfo=KST).timestamp())
        self.s.save_block('기타','생일',at,86400,'yearly',all_day=True)
        self.assertTrue(self.s.agenda('2028-01-02')['items'][0]['all_day'])
        self.assertEqual(self.s.plan('2028-01-02')['coverage'],0)
        self.assertIsNone(self.s.blocks(at)['active'])
    def test_focus_in_saved_draft_and_overlap(self):
        from datetime import datetime
        from server.server import KST
        at=int(datetime(2027,1,2,10,0,tzinfo=KST).timestamp())
        self.s.save_plan('2027-01-02',[dict(title='전공',start=600,end=660,lock=True)],False)
        self.assertEqual(self.s.plan_status(at)['planned_focus']['title'],'전공')
        self.assertIsNone(self.s.plan_status(at+3600)['planned_focus'])
        self.s.save_plan('2027-01-02',[dict(title='전공',start=600,end=660,lock=False)],False)
        self.assertIsNone(self.s.plan_status(at)['planned_focus'])
        self.s.save_block('공부','집중',at,3600,'once',lock=True)
        self.s.save_block('기타','일반',at,3600,'once',priority=9,lock=False)
        result=self.s.blocks(at)
        self.assertEqual(result['active']['title'],'일반')
        self.assertEqual([b['lock'] for b in result['active_blocks']],[False,True])
        self.assertEqual(self.s.blocks(at+3600)['active_blocks'],[])
    def test_focus_endpoint_state(self):
        from datetime import datetime
        from server.server import KST
        at=int(datetime(2027,1,2,10,0,tzinfo=KST).timestamp())
        self.s.save_block('공부','집중 일정',at,3600,'once',lock=True)
        state=self.s.focus_state(at)
        self.assertEqual(state['active_blocks'][0]['title'],'집중 일정')
        self.assertTrue(state['active_blocks'][0]['lock'])
        self.assertEqual(state['version'],VERSION)
        self.assertEqual(self.s.focus_state(at+3600)['active_blocks'],[])

    def test_completion_photo_and_repeat(self):
        import base64, hashlib, time
        from datetime import datetime
        from server.server import KST
        now=int(time.time())
        day=datetime.fromtimestamp(now,KST).date().isoformat()
        bid=self.s.save_block('공부','사진 일정',now-30,60,'daily',lock=True,photo=True)
        row=next(r for r in self.s.agenda(day)['items'] if r['id']==bid)
        key=row['completion_key']
        jpeg=bytes.fromhex('ffd8ffd9')
        data=base64.b64encode(jpeg).decode()
        sha=hashlib.sha256(jpeg).hexdigest()
        with self.assertRaises(ValueError): self.s.attach_evidence(key,data,sha)
        self.assertTrue(self.s.complete_occurrence(day,key)['photo_pending'])
        self.assertTrue(next(r for r in self.s.agenda(day)['items'] if r['id']==bid)['photo_pending'])
        self.assertEqual(self.s.focus_state(now)['active_blocks'],[])
        with self.assertRaises(ValueError): self.s.attach_evidence(key,data,'wrong')
        self.assertTrue(self.s.attach_evidence(key,data,sha)['stored'])
        self.assertTrue(self.s.attach_evidence(key,data,sha)['stored'])
        self.assertFalse(any(r['id']==bid for r in self.s.agenda(day)['items']))
        self.assertEqual(self.s.evidence(key),jpeg)
        self.assertTrue(self.s.review(day)['items'][0]['photo_attached'])
        from datetime import timedelta
        tomorrow=(datetime.fromtimestamp(now,KST).date()+timedelta(days=1)).isoformat()
        self.assertTrue(any(r['id']==bid for r in self.s.agenda(tomorrow)['items']))

    def test_plan_completion_archive_survives_edit(self):
        from datetime import datetime, timedelta
        from server.server import KST
        day=(datetime.now(KST).date()-timedelta(days=1)).isoformat()
        item=dict(id='abc',title='면도',start=0,end=60,habit='shave',lock=True)
        self.s.save_plan(day,[item],False)
        key=self.s.agenda(day)['items'][0]['completion_key']
        self.assertFalse(self.s.complete_occurrence(day,key)['photo_pending'])
        self.assertEqual(self.s.agenda(day)['items'],[])
        self.s.save_plan(day,[],False)
        self.assertEqual(self.s.review(day)['items'][0]['title'],'면도')

    def test_unified_dday_and_migration(self):
        from datetime import datetime
        from server.server import KST
        at=int(datetime(2027,1,2,tzinfo=KST).timestamp())
        old=self.s.save_deadline('등록금','semester','',at,'기존 메모',[1])
        self.s=Store(self.s.path)
        self.assertEqual(len(self.s.dday_items(at)['items']),1)
        self.assertEqual(self.s.deadlines(at)['deadlines'][0]['notes'],'기존 메모')
        self.assertEqual(len(self.s.agenda('2027-01-02')['items']),1)
        self.s=Store(self.s.path)
        self.assertEqual(len(self.s.dday_items(at)['items']),1)
        self.s.save_block('교류','생일',at,86400,'yearly',all_day=True,dday=True,dday_days=366)
        self.s.save_block('공부','시험기간',at,86400*3,'once',all_day=True,dday=True)
        self.assertEqual(next(x for x in self.s.dday_items(at+86400)['items'] if x['title']=='시험기간')['dday'],'진행 중')
        self.assertEqual(next(x for x in self.s.dday_items(at+86400)['items'] if x['title']=='생일')['start_day'],'2028-01-02')
    def test_current_schedule(self):
        from datetime import datetime
        from server.server import KST
        at=int(datetime(2027,1,2,10,tzinfo=KST).timestamp())
        self.s.save_block('공부','현재',at,3600,'once')
        self.s.save_block('공부','다음',at+3600,3600,'once')
        result=self.s.current_schedule(at+1800)
        self.assertEqual(result['active']['title'],'현재')
        self.assertEqual(result['next']['title'],'다음')

    def test_lunar_dday_and_interchange(self):
        from datetime import datetime, date
        from server.server import KST
        from server.lunar import lunar_date
        from server import calendar_io
        self.assertEqual(lunar_date(2026,8,15),date(2026,9,25))
        self.assertEqual(lunar_date(2027,1,1),date(2027,2,7))
        at=int(datetime(2027,1,1,tzinfo=KST).timestamp())
        bid=self.s.save_block('교류','음력 생일',at,86400,'lunar_yearly',all_day=True,dday=True,lunar_month=1,lunar_day=1)
        self.assertEqual(self.s.dday_items(at)['items'],[])
        self.assertEqual(self.s.dday_items(at+10*86400)['items'][0]['days_left'],27)
        self.assertEqual(self.s.agenda('2027-02-07')['items'][0]['id'],bid)
        payload=calendar_io.export_calendar(self.s,'json')
        other=Store(Path(self.tmp.name)/'other.sqlite3')
        self.assertEqual(calendar_io.import_calendar(other,'json',payload['content'])['blocks'],1)
        self.assertEqual(calendar_io.import_calendar(other,'json',payload['content'])['duplicates'],1)
        self.assertEqual(other.agenda('2027-02-07')['items'][0]['id'],bid)
        ics=calendar_io.export_calendar(self.s,'ics')['content']
        self.assertIn('DTSTART;VALUE=DATE:20270207',ics)
        self.assertGreater(calendar_io.import_calendar(other,'ics',ics)['blocks'],0)

    def test_calendar_branches_are_isolated_until_merge(self):
        from datetime import datetime
        from server.server import KST
        from server import calendar_io as c
        at=int(datetime(2027,1,2,10,tzinfo=KST).timestamp())
        source=Store(Path(self.tmp.name)/'source')
        bid=source.save_block('공부','가져올 일정',at,3600,'weekly',lock=True)
        source.save_plan('2027-01-02',[dict(title='계획',start=0,end=480)],False)
        payload=c.export_calendar(source,'json')['content']
        branch=c.stage_calendar(self.s,'json',payload,'테스트')
        self.assertEqual(self.s.agenda('2027-01-02')['items'],[])
        self.assertEqual(self.s.current_schedule(at)['active'],None)
        self.s=Store(self.s.path)
        self.assertEqual(c.branches(self.s)['branches'][0]['id'],branch['id'])
        preview=c.calendar_range(self.s,branch['id'],'2027-01-01',7)
        self.assertEqual(len(preview['days'][1]['items']),2)
        self.assertEqual(preview['conflicts'],0)
        self.s.save_plan('2027-01-02',[dict(title='기존 계획',start=60,end=120)],False)
        self.assertEqual(c.calendar_range(self.s,branch['id'],'2027-01-02',1)['conflicts'],1)
        result=c.merge_branch(self.s,branch['id'])
        self.assertEqual((result['blocks'],result['plans'],result['duplicates']),(1,0,1))
        self.assertEqual(c.merge_branch(self.s,branch['id']),result)
        self.assertEqual(self.s.plan('2027-01-02')['items'][0]['title'],'기존 계획')
        self.assertEqual(self.s.current_schedule(at)['active']['id'],bid)
        c.discard_branch(self.s,branch['id'])
        self.assertEqual(c.branches(self.s)['branches'],[])
        self.assertEqual(self.s.current_schedule(at)['active']['id'],bid)
    def test_calendar_discard_pending_and_range(self):
        from datetime import datetime
        from server.server import KST
        from server import calendar_io as c
        at=int(datetime(2027,1,2,tzinfo=KST).timestamp())
        source=Store(Path(self.tmp.name)/'other')
        source.save_block('기타','기간',at,3*86400,'once',all_day=True)
        branch=c.stage_calendar(self.s,'json',c.export_calendar(source,'json')['content'],'검토')
        preview=c.calendar_range(self.s,branch['id'],'2027-01-01',7)
        self.assertEqual([x['count'] for x in preview['days']],[0,1,1,1,0,0,0])
        c.discard_branch(self.s,branch['id'])
        with self.assertRaises(ValueError): c.merge_branch(self.s,branch['id'])
        with self.assertRaises(ValueError): c.calendar_range(self.s,'main','2027-01-01',43)
        self.assertEqual(sum(x['count'] for x in c.calendar_range(self.s,'main','2027-01-01',7)['days']),0)

    def test_release_version_matches_android(self):
        import re
        gradle=(Path(__file__).resolve().parents[1]/'android/app/build.gradle').read_text()
        self.assertEqual(re.search(r"versionName\s+'([^']+)'",gradle).group(1),VERSION)

    def test_reset_main_backup_and_remerge(self):
        from datetime import datetime
        from server.server import KST
        from server import calendar_io as c
        at=int(datetime(2025,1,2,10,tzinfo=KST).timestamp())
        bid=self.s.save_block('공부','반복',at,3600,'weekly',lock=True)
        self.s.save_plan('2025-01-02',[dict(title='계획',start=0,end=60)],False,'예외 사유')
        cid=self.s.save_class('수업','공부','2025-01-01','2025-02-01',8,600,660)
        self.s.skip_class(cid,'2025-01-02',True)
        self.s.add('기존 예약','',at,3600)
        self.s.save_themes([dict(name='공부',children=['전공'])])
        self.s.complete_occurrence('2025-01-02',self.s.completion_key(dict(source='block',id=bid,start=at),at))
        imported=c.stage_calendar(self.s,'json',c.export_calendar(self.s,'json')['content'],'원본')
        c.merge_branch(self.s,imported['id'])
        themes_before=self.s.themes()
        with self.assertRaises(ValueError): c.reset_main(self.s,'main','')
        with self.assertRaises(ValueError): c.reset_main(self.s,imported['id'],'Main 초기화')
        self.assertEqual(len(self.s.blocks()['blocks']),1)
        result=c.reset_main(self.s,'main','Main 초기화',c.reset_payload(self.s)['digest'])
        self.assertEqual((result['blocks'],result['plans'],result['classes']),(1,1,1))
        self.assertEqual(self.s.agenda('2025-01-02')['items'],[])
        self.assertEqual(self.s.plan('2025-01-02')['exception'],'')
        self.assertEqual(self.s.review('2025-01-02')['items'][0]['title'],'반복')
        self.assertEqual(self.s.themes(),themes_before)
        self.assertEqual(self.s.pending(at),[])
        self.s=Store(self.s.path)
        self.assertEqual(self.s.agenda('2025-01-02')['items'],[])
        self.assertEqual(len(c.branches(self.s)['branches']),2)
        self.assertEqual(c.branch_row(self.s,imported['id'])['state'],'pending')
        self.assertEqual(c.merge_branch(self.s,result['backup_id'])['blocks'],1)
        self.assertEqual(self.s.plan('2025-01-02')['exception'],'예외 사유')
        self.assertIn((cid,'2025-01-02'),self.s.class_exceptions())
        self.assertEqual(c.reset_main(self.s,'main','Main 초기화',c.reset_payload(self.s)['digest'])['blocks'],1)
        self.assertEqual(c.reset_main(self.s,'main','Main 초기화',c.reset_payload(self.s)['digest'])['backup_id'],None)
    def test_reset_main_refuses_without_backup_space(self):
        from datetime import datetime
        from server.server import KST
        from server import calendar_io as c
        at=int(datetime(2027,1,2,tzinfo=KST).timestamp())
        self.s.save_block('기타','유지',at,86400,'once',all_day=True)
        with self.s.db() as db:
            db.executemany('INSERT INTO calendar_branches(id,name,created,content,summary) VALUES(?,?,?,?,?)',[(str(i),'test',0,'{}','{}') for i in range(30)])
        with self.assertRaises(ValueError): c.reset_main(self.s,'main','Main 초기화',c.reset_payload(self.s)['digest'])
        self.assertEqual(self.s.agenda('2027-01-02')['items'][0]['title'],'유지')

    def test_reset_requires_matching_export(self):
        from datetime import datetime
        from server.server import KST
        from server import calendar_io as c
        import json
        at=int(datetime(2027,1,2,tzinfo=KST).timestamp())
        self.s.save_block('기타','처음',at,86400,'once',all_day=True)
        backup=c.reset_payload(self.s)
        self.assertEqual(json.loads(backup['content'])['blocks'][0]['title'],'처음')
        with self.assertRaises(ValueError):c.reset_main(self.s,'main','Main 초기화')
        self.s.save_block('기타','변경',at,86400,'once',all_day=True)
        with self.assertRaises(ValueError):c.reset_main(self.s,'main','Main 초기화',backup['digest'])
        self.assertEqual(len(self.s.blocks()['blocks']),2)
        fresh=c.reset_payload(self.s)
        result=c.reset_main(self.s,'main','Main 초기화',fresh['digest'])
        self.assertEqual(c.branch_row(self.s,result['backup_id'])['content'],fresh['content'])
        self.assertEqual(self.s.blocks()['blocks'],[])

    def test_schedule_set_window_toggle_and_completion(self):
        from datetime import datetime
        from server.server import KST
        from server import calendar_io as c
        at=int(datetime(2025,1,2,10,tzinfo=KST).timestamp())
        src=Store(Path(self.tmp.name)/'set')
        src.save_block('공부','시험 공부',at,3600,'daily',lock=True)
        src.save_block('기타','시험',at-36000,86400,'once',all_day=True,dday=True)
        src.save_plan('2025-01-02',[dict(title='복습',start=720,end=780,lock=True)],False)
        branch=c.stage_calendar(self.s,'json',c.export_calendar(src,'json')['content'],'시험')
        self.assertEqual(self.s.agenda('2025-01-02')['items'],[])
        c.configure_set(self.s,branch['id'],True,'2025-01-02','2025-01-03')
        self.assertEqual(len(self.s.agenda('2025-01-02')['items']),3)
        self.assertEqual(self.s.agenda('2025-01-04')['items'],[])
        self.assertEqual(self.s.focus_state(at+10)['active_blocks'][0]['title'],'시험 공부')
        self.assertEqual(self.s.dday_items(at)['items'][0]['title'],'시험')
        self.assertTrue(any(r['title']=='시험 공부' for r in self.s.pending(at)))
        key=self.s.current_schedule(at+10)['active']['completion_key']
        self.s.complete_occurrence('2025-01-02',key)
        self.assertEqual(self.s.focus_state(at+10)['active_blocks'],[])
        c.configure_set(self.s,branch['id'],False,'2025-01-02','2025-01-03')
        self.assertEqual(self.s.agenda('2025-01-03')['items'],[])
        self.assertEqual(self.s.pending(at),[])
        c.configure_set(self.s,branch['id'],True,'2025-01-02','2025-01-03')
        self.assertEqual(self.s.focus_state(at+10)['active_blocks'],[])
        self.assertEqual(self.s.review('2025-01-02')['items'][0]['title'],'시험 공부')
        with self.assertRaises(ValueError):c.merge_branch(self.s,branch['id'])
        c.discard_branch(self.s,branch['id'])
        self.assertEqual(self.s.agenda('2025-01-03')['items'],[])

    def test_move_main_blocks_into_set_preserves_identity_and_reset(self):
        from datetime import datetime
        from server.server import KST
        from server import calendar_io as c
        at=int(datetime(2025,1,2,10,tzinfo=KST).timestamp())
        bid=self.s.save_block('공부','평상시 공부',at,3600,'daily',lock=True)
        key=self.s.current_schedule(at)['active']['completion_key']
        self.s.complete_occurrence('2025-01-02',key)
        moved=c.move_main_blocks(self.s,[bid],'평상시')
        self.assertEqual(self.s.blocks()['blocks'],[])
        self.assertEqual(self.s.agenda('2025-01-02')['items'],[])
        self.assertEqual(self.s.agenda('2025-01-03')['items'][0]['id'],bid)
        c.configure_set(self.s,moved['id'],False)
        self.assertEqual(self.s.agenda('2025-01-03')['items'],[])
        c.configure_set(self.s,moved['id'],True)
        self.assertEqual(self.s.agenda('2025-01-03')['items'][0]['title'],'평상시 공부')
        c.reset_main(self.s,'main','Main 초기화',c.reset_payload(self.s)['digest'])
        self.assertEqual(self.s.agenda('2025-01-03')['items'],[])
        self.assertFalse(c.branches(self.s)['branches'][0]['enabled'])
        self.assertEqual(self.s.review('2025-01-02')['items'][0]['title'],'평상시 공부')

    def test_auto_set_dates_replacement_and_finish(self):
        from datetime import datetime
        from server.server import KST
        from server import calendar_io as c
        at=int(datetime(2025,1,2,10,tzinfo=KST).timestamp())
        src=Store(Path(self.tmp.name)/'finite')
        src.save_block('공부','원래 공부',at,3600,'daily',lock=True)
        src.save_block('기타','시험',at-36000+2*86400,2*86400,'once',all_day=True)
        p=c.stage_calendar(self.s,'json',c.export_calendar(src,'json')['content'],'시험')
        self.assertEqual((p['first_day'],p['last_day']),('2025-01-02','2025-01-05'))
        c.configure_set(self.s,p['id'],True,p['first_day'],p['last_day'])
        replacement=Store(Path(self.tmp.name)/'replace')
        bid=replacement.save_block('공부','새 공부',at+86400,3600,'daily',lock=True)
        with self.assertRaises(ValueError):c.replace_set(self.s,p['id'],'json','{}')
        self.assertEqual(self.s.agenda('2025-01-02')['items'][0]['title'],'원래 공부')
        c.replace_set(self.s,p['id'],'json',c.export_calendar(replacement,'json')['content'])
        self.assertEqual(self.s.agenda('2025-01-02')['items'],[])
        self.assertEqual(self.s.agenda('2025-01-03')['items'][0]['title'],'새 공부')
        key=self.s.current_schedule(at+86400)['active']['completion_key']
        self.s.complete_occurrence('2025-01-03',key)
        c.finish_sets(self.s,at+4*86400)
        self.assertEqual(c.branches(self.s)['branches'],[])
        self.assertEqual(self.s.agenda('2025-01-03')['items'],[])
        self.assertEqual(self.s.agenda('2025-01-04')['items'][0]['id'],bid)
        self.assertEqual(self.s.agenda('2025-01-06')['items'],[])
        self.assertEqual(self.s.focus_state(at+4*86400)['active_blocks'],[])
        self.assertEqual(self.s.review('2025-01-03')['items'][0]['title'],'새 공부')
        other=Store(Path(self.tmp.name)/'restored')
        c.import_calendar(other,'json',c.export_calendar(self.s,'json')['content'])
        self.assertEqual(other.agenda('2025-01-06')['items'],[])

    def test_auto_finish_merges_same_date_plans(self):
        from datetime import datetime
        from server.server import KST
        from server import calendar_io as c
        day='2025-01-02'
        at=int(datetime(2025,1,2,10,tzinfo=KST).timestamp())
        self.s.save_plan(day,[dict(id='base',title='원래 계획',start=0,end=60)],False)
        src=Store(Path(self.tmp.name)/'planmerge')
        src.save_plan(day,[dict(id='added',title='새 계획',start=60,end=120)],False)
        p=c.stage_calendar(self.s,'json',c.export_calendar(src,'json')['content'],'계획')
        c.configure_set(self.s,p['id'],True)
        self.assertEqual(len(self.s.agenda(day)['items']),2)
        c.finish_sets(self.s,at+86400)
        self.assertEqual(c.branches(self.s)['branches'],[])
        self.assertEqual([i['id'] for i in self.s.plan(day)['items']],['base','added'])

    def test_wake_schedule_uses_sleep_end_and_merges_midnight(self):
        from datetime import datetime
        from server.server import KST
        at=int(datetime(2026,12,7,20,tzinfo=KST).timestamp())
        self.s.save_plan('2026-12-07',[dict(title='취침 준비',start=1320,end=1380),dict(title='수면',start=1380,end=1440)],False)
        self.s.save_plan('2026-12-08',[dict(title='수면',start=0,end=420),dict(title='공부',start=420,end=480)],False)
        due=int(datetime(2026,12,8,7,tzinfo=KST).timestamp())
        result=self.s.wake_schedule(at)
        self.assertEqual(result['items'],[dict(start=at+3*3600,end=due)])
        self.assertEqual(self.s.wake_schedule(due)['items'][0]['end'],due)
        self.assertEqual(self.s.wake_schedule(due+121)['items'],[])
        self.s.save_plan('2026-12-08',[dict(title='수면',start=0,end=480)],False)
        self.assertEqual(self.s.wake_schedule(at)['items'][0]['end'],due+3600)
    def test_wake_schedule_active_sets_replacement_and_disable(self):
        from datetime import datetime
        from server.server import KST
        from server import calendar_io as c
        at=int(datetime(2026,12,7,23,tzinfo=KST).timestamp())
        src=Store(Path(self.tmp.name)/'wake-source')
        src.save_block('기타','수면',at,8*3600,'once')
        branch=c.stage_calendar(self.s,'json',c.export_calendar(src,'json')['content'],'시험')
        self.assertEqual(self.s.wake_schedule(at)['items'],[])
        c.configure_set(self.s,branch['id'],True,branch['first_day'],branch['last_day'])
        self.assertEqual(self.s.wake_schedule(at)['items'][0]['end'],at+8*3600)
        other=Store(Path(self.tmp.name)/'wake-replacement')
        other.save_block('기타','취침',at,7*3600,'once')
        c.replace_set(self.s,branch['id'],'json',c.export_calendar(other,'json')['content'])
        self.assertEqual(self.s.wake_schedule(at)['items'][0]['end'],at+7*3600)
        c.configure_set(self.s,branch['id'],False,branch['first_day'],branch['last_day'])
        self.assertEqual(self.s.wake_schedule(at)['items'],[])

    def test_description_json_roundtrip_and_set_lifecycle(self):
        import json
        from datetime import datetime
        from server.server import KST
        from server import calendar_io as c
        desc='  # 공부\n\n$\\frac{a}{b}$\n'+chr(96)*3+'python\nprint(1)\n'+chr(96)*3+'\n  '
        day='2026-12-01'; at=int(datetime(2026,12,1,10,tzinfo=KST).timestamp())
        src=Store(Path(self.tmp.name)/'desc-src')
        bid=src.save_block('공부','전공',at,3600,'once',lock=True,photo=True,description=desc)
        src.save_plan(day,[dict(id='plan1',title='영어',start=720,end=780,lock=True,description=desc)],False)
        raw=json.loads(c.export_calendar(src,'json')['content']);raw['description']=desc
        branch=c.stage_calendar(self.s,'json',json.dumps(raw,ensure_ascii=False),'공부')
        self.assertEqual(c.branches(self.s)['branches'][0]['description'],desc)
        c.configure_set(self.s,branch['id'],True,day,day)
        self.assertEqual(self.s.focus_state(at)['active_blocks'][0]['description'],desc)
        self.assertEqual(self.s.agenda(day)['items'][1]['description'],desc)
        self.assertEqual(c.calendar_detail(self.s,branch['id'],day,'block',bid,at)['description'],desc)
        exported=json.loads(c.export_calendar(self.s,'json',branch['id'])['content'])
        self.assertEqual(exported['description'],desc)
        self.assertEqual(exported['blocks'][0]['description'],desc)
        self.assertEqual(exported['plans'][0]['items'][0]['description'],desc)
        key=self.s.agenda(day)['items'][0]['completion_key']
        self.assertTrue(self.s.complete_occurrence(day,key)['photo_pending'])
        c.finish_sets(self.s,at+86400)
        self.assertEqual(self.s.review(day)['items'][0]['description'],desc)
        self.assertEqual(self.s.blocks()['blocks'][0]['description'],desc)
        self.assertEqual(self.s.plan(day)['items'][0]['description'],desc)
        other=Store(Path(self.tmp.name)/'desc-restored')
        c.import_calendar(other,'json',c.export_calendar(self.s,'json')['content'])
        self.assertEqual(other.blocks()['blocks'][0]['description'],desc)
        self.assertEqual(other.plan(day)['items'][0]['description'],desc)

    def test_description_legacy_and_limit(self):
        import json
        from server import calendar_io as c
        at=1764547200;day='2026-12-01'
        bid=self.s.save_block('공부','이전',at,3600,'once')
        self.assertEqual(self.s.blocks()['blocks'][0]['description'],'')
        self.s.save_plan(day,[dict(id='legacy',title='이전',start=0,end=60)],False)
        with self.s.db() as db:
            items=json.loads(db.execute('SELECT items FROM daily_plans WHERE day=?',(day,)).fetchone()[0])
            items[0].pop('description',None)
            db.execute('UPDATE daily_plans SET items=? WHERE day=?',(json.dumps(items),day))
        self.assertEqual(self.s.plan(day)['items'][0]['description'],'')
        self.s.save_block('공부','이전',at,3600,'once',block_id=bid,description='한'*20000)
        self.s.save_block('공부','수정',at,3600,'once',block_id=bid)
        self.assertEqual(self.s.blocks()['blocks'][0]['description'],'한'*20000)
        with self.assertRaises(ValueError):self.s.save_block('공부','초과',at,3600,'once',description='a'*20001)
        with self.assertRaises(ValueError):self.s.save_plan(day,[dict(title='초과',start=0,end=60,description='a'*20001)],False)
        old=json.loads(c.export_calendar(self.s,'json')['content'])
        old['blocks'][0].pop('description');old['plans'][0]['items'][0].pop('description')
        other=Store(Path(self.tmp.name)/'desc-legacy')
        c.import_calendar(other,'json',json.dumps(old))
        self.assertEqual(other.blocks()['blocks'][0]['description'],'')
        self.assertEqual(other.plan(day)['items'][0]['description'],'')

    def test_description_migrates_preexisting_sqlite_and_ics(self):
        from server import calendar_io as c
        path=Path(self.tmp.name)/'pre-description'
        old=Store(path)
        bid=old.save_block('공부','기존',1764547200,3600,'once')
        with old.db() as db:db.execute('ALTER TABLE time_blocks DROP COLUMN description')
        migrated=Store(path)
        self.assertEqual(migrated.blocks()['blocks'][0]['description'],'')
        desc='  # 학습\n'+chr(92)+'frac{x}{y}\n\n  '
        migrated.save_block('공부','기존',1764547200,3600,'once',block_id=bid,description=desc)
        other=Store(Path(self.tmp.name)/'ics-desc')
        c.import_calendar(other,'ics',c.export_calendar(migrated,'ics')['content'])
        self.assertEqual(other.blocks()['blocks'][0]['description'],desc)
        migrated.save_plan('2026-12-01',[dict(id='same',title='기존',start=0,end=60,description=desc)],False)
        migrated.save_plan('2026-12-01',[dict(id='same',title='수정',start=0,end=60)],False)
        self.assertEqual(migrated.plan('2026-12-01')['items'][0]['description'],desc)

    def test_overnight_plan_single_identity_and_coverage(self):
        from datetime import datetime
        from server.server import KST
        day='2025-01-02';following='2025-01-03'
        self.s.save_plan(day,[dict(id='sleep',title='수면',start=1380,end=420,lock=True,photo=True,description='기상')],False)
        self.assertEqual(self.s.plan(day)['items'][0]['end'],1860)
        self.assertEqual(self.s.plan(day)['coverage'],60)
        self.assertEqual(self.s.plan(following)['coverage'],420)
        first=self.s.agenda(day)['items'][0];second=self.s.agenda(following)['items'][0]
        self.assertEqual(first['completion_key'],second['completion_key'])
        self.assertEqual(first['end']-first['start'],8*3600)
        at=int(datetime(2025,1,3,1,tzinfo=KST).timestamp())
        self.assertEqual(self.s.current_schedule(at)['active']['id'],'sleep')
        self.assertEqual(self.s.focus_state(at)['plan_status']['planned_focus']['id'],'plan:sleep')
        self.assertEqual(self.s.wake_schedule(at)['items'][0]['end'],first['end'])
        self.assertTrue(self.s.complete_occurrence(following,second['completion_key'])['photo_pending'])
        self.assertTrue(self.s.plan(day)['items'][0]['completed'])
        self.assertEqual(self.s.review(day)['items'][0]['description'],'기상')
        self.assertIsNone(self.s.focus_state(at)['plan_status']['planned_focus'])
        with self.assertRaises(ValueError):self.s.save_plan(day,[dict(title='too long',start=60,end=1501)],False)
        with self.assertRaises(ValueError):self.s.save_plan(day,[dict(title='zero',start=60,end=60)],False)
    def test_overnight_plan_set_roundtrip_and_finish(self):
        from datetime import datetime
        from server.server import KST
        from server import calendar_io as c
        day='2025-01-02';following='2025-01-03'
        src=Store(Path(self.tmp.name)/'overnight')
        src.save_plan(day,[dict(id='sleep',title='수면',start=1380,end=1860,lock=True)],False)
        branch=c.stage_calendar(self.s,'json',c.export_calendar(src,'json')['content'],'시험')
        self.assertEqual(branch['last_day'],following)
        c.configure_set(self.s,branch['id'],True,day,following)
        a=self.s.agenda(day)['items'][0];b=self.s.agenda(following)['items'][0]
        self.assertEqual(a['completion_key'],b['completion_key'])
        self.assertEqual(self.s.plan(following)['coverage'],420)
        at=int(datetime(2025,1,3,1,tzinfo=KST).timestamp())
        self.assertEqual(self.s.focus_state(at)['active_blocks'][0]['id'],'sleep')
        self.assertEqual(self.s.wake_schedule(at)['items'][0]['end'],a['end'])
        c.finish_sets(self.s,at+86400)
        self.assertEqual(c.branches(self.s)['branches'],[])
        self.assertEqual(self.s.agenda(following)['items'][0]['completion_key'],a['completion_key'])
        self.assertEqual(self.s.plan(day)['items'][0]['end'],1860)
