import tempfile
import unittest
from datetime import datetime, timedelta
from pathlib import Path
from server.server import Store, KST
from server import life, plan_tools, calendar_io

class LifeTests(unittest.TestCase):
    def setUp(self):
        tmp=tempfile.TemporaryDirectory();self.addCleanup(tmp.cleanup)
        self.path=Path(tmp.name)/'routine.db';self.s=Store(self.path)
        self.day=datetime.now(KST).date().isoformat()
    def state(self,uid,day=None):
        return next(i for g in life.groups(self.s,day or self.day) for i in g['items'] if i['id']==uid)
    def change(self,path,**values):
        return life.change(self.s,path,dict(day=self.day,**values))
    def test_semen_nested_and_interval_history(self):
        care=next(g for g in life.groups(self.s,self.day) if g['id']=='care')
        self.assertIn('손톱 관리',[i['title'] for i in care['items']])
        self.assertIn('아침 세안',[i['title'] for i in care['items']])
        self.change('log',id='nails',status='done')
        self.assertEqual(self.state('nails')['status'],'done')
        self.assertEqual(self.state('shave')['status'],'unrecorded')
        self.change('item',id='nails',group_id='care',title='손톱 관리',interval_days=3)
        self.assertEqual(self.state('nails')['last_done'],self.day)
        future=(datetime.now(KST).date()+timedelta(days=3)).isoformat()
        self.assertTrue(self.state('nails',future)['due'])
        self.assertEqual(self.state('nails',future)['age'],3)
        self.change('log',id='shave',status='skipped')
        self.assertIsNone(self.state('shave')['last_done'])
        self.s=Store(self.path)
        self.assertEqual(self.state('nails')['status'],'done')
        self.assertEqual(self.state('shave')['status'],'skipped')
        self.assertRaises(ValueError,life.change,self.s,'log',dict(day=future,id='nails',status='done'))
    def test_three_meal_template_roundtrip_and_no_daily_registration(self):
        template=plan_tools.template_items(self.s,'lifebasic')
        titles=[i['title'] for i in template]
        self.assertTrue({'아침 식사','점심 식사','저녁 식사'}<=set(titles))
        preview=plan_tools.preview(self.s,dict(day=self.day,mode='template',id='lifebasic',items=[]))
        self.assertEqual(self.s.plan(self.day)['items'],[])
        self.s.save_plan(self.day,preview['items'],False)
        care=next(i for i in self.s.plan(self.day)['items'] if i['title']=='아침 세면')
        self.assertEqual(care['routine_group'],'care')
        row=next(i for d in calendar_io.calendar_range(self.s,'main',self.day,1)['days'] for i in d['items'] if i['title']=='아침 세면')
        self.assertEqual(row['routine_group'],'care')
        self.assertEqual(self.state('nails')['status'],'unrecorded')
        plan_tools.change_template(self.s,dict(action='delete',id='lifebasic'))
        self.s=Store(self.path)
        self.assertNotIn('lifebasic',[x['id'] for x in plan_tools.templates(self.s)])
    def test_tasks_and_routines_independent(self):
        self.change('task',title='과제')
        task=life.read(self.s,self.day)['tasks'][0]
        self.change('task',action='done',id=task['id'],done=True)
        self.assertTrue(life.read(self.s,self.day)['tasks'][0]['done'])
        self.assertEqual(self.s.plan(self.day)['items'],[])
        self.assertEqual(self.state('nails')['status'],'unrecorded')
        self.change('task',action='archive',id=task['id'])
        self.assertEqual(life.read(self.s,self.day)['tasks'],[])
    def test_default_suggestion_meals_and_custom_macros(self):
        out=self.s.draft_suggestions(self.day)
        self.assertTrue({'아침 식사','점심 식사','저녁 식사'}<={x['title'] for x in out['items']})
        m=[dict(title='내 점심',theme='',start=750,duration=20,habit='')]
        self.s.save_macros(m)
        self.assertEqual(Store(self.path).macros(),m)
