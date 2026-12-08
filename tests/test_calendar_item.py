import json
import tempfile
import unittest
from datetime import datetime
from pathlib import Path
from server.server import Store, KST
from server import calendar_io

class CalendarItemTest(unittest.TestCase):
    def test_import_edit_delete_preserve_main(self):
        with tempfile.TemporaryDirectory() as td:
            src=Store(Path(td)/'src.db')
            dst=Store(Path(td)/'dst.db')
            at=int(datetime(2027,3,2,9,tzinfo=KST).timestamp())
            uid=src.save_block('공부','original',at,3600,'weekly',description='keep')
            other=src.save_block('공부','other',at+7200,3600,'once')
            main=dst.save_block('공부','main',at,3600,'once')
            branch=calendar_io.stage_calendar(dst,'json',json.dumps(calendar_io.snapshot(src)),'test')['id']
            calendar_io.configure_set(dst,branch,True)
            req=dict(branch=branch,source='block',id=uid)
            before=calendar_io.calendar_item(dst,req)
            calendar_io.calendar_item(dst,dict(req,action='save',revision=before['revision'],changes={'title':'edited','start_at':at+60}))
            after=calendar_io.calendar_item(dst,req)
            self.assertEqual(after['item']['description'],'keep')
            self.assertEqual(after['item']['repeat'],'weekly')
            self.assertEqual(after['item']['title'],'edited')
            with self.assertRaises(ValueError):
                calendar_io.calendar_item(dst,dict(req,action='delete',revision=before['revision']))
            calendar_io.calendar_item(dst,dict(req,action='delete',revision=after['revision']))
            self.assertEqual(calendar_io.calendar_item(dst,dict(req,id=other))['item']['title'],'other')
            self.assertEqual(calendar_io.calendar_item(dst,dict(branch='main',source='block',id=main))['item']['title'],'main')
            self.assertEqual(calendar_io.branches(dst)['branches'][0]['blocks'],1)
            last=calendar_io.calendar_item(dst,dict(req,id=other))
            calendar_io.calendar_item(dst,dict(req,id=other,action='delete',revision=last['revision']))
            self.assertFalse(calendar_io.branches(dst)['branches'][0]['enabled'])

    def test_main_plan_and_class(self):
        with tempfile.TemporaryDirectory() as td:
            s=Store(Path(td)/'data.db')
            day='2027-03-02'
            s.save_plan(day,[dict(id='p1',title='plan',start=540,end=600,description='note'),dict(id='p2',title='keep',start=600,end=660)],False)
            req=dict(branch='main',source='plan',id='p1',plan_day=day)
            before=calendar_io.calendar_item(s,req)
            calendar_io.calendar_item(s,dict(req,action='save',revision=before['revision'],changes={'title':'changed'}))
            self.assertEqual(s.plan(day)['items'][0]['description'],'note')
            before=calendar_io.calendar_item(s,req)
            calendar_io.calendar_item(s,dict(req,action='delete',revision=before['revision']))
            self.assertEqual([x['id'] for x in s.plan(day)['items']],['p2'])
            cid=s.save_class('course','공부',day,'2027-06-30',2,540,600,memo='memo')
            req=dict(branch='main',source='class',id=cid)
            before=calendar_io.calendar_item(s,req)
            calendar_io.calendar_item(s,dict(req,action='save',revision=before['revision'],changes={'title':'new'}))
            self.assertEqual(s.classes()[0]['memo'],'memo')
            before=calendar_io.calendar_item(s,req)
            calendar_io.calendar_item(s,dict(req,action='delete',revision=before['revision']))
            self.assertEqual(s.classes(),[])
