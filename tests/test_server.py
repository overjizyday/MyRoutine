import concurrent.futures, json, socket, tempfile, threading, time, unittest, urllib.request, urllib.error
from pathlib import Path
from server.server import Store, Server, load_token, EXPIRY

class StoreTests(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory(); self.path=Path(self.tmp.name)/'db'; self.s=Store(self.path)
    def tearDown(self): self.tmp.cleanup()
    def test_pending_exposes_schedule_origin(self):
        bid=self.s.save_block('공부','일정',100,120,'once')
        sid=self.s.add('독립 알림','메모',100)
        rows=self.s.pending(100)
        self.assertEqual({r['schedule_id'] for r in rows},{'block:'+bid,sid})
        self.assertEqual(next(r for r in rows if r['schedule_id']=='block:'+bid)['body'],'공부 · 일정 시작')
    def test_one_time_and_ack(self):
        self.s.add('테스트','한글',100); self.assertEqual(self.s.pending(99),[]); e=self.s.pending(100)[0]; self.assertEqual(e['body'],'한글');self.assertEqual(self.s.pending(101)[0]['id'],e['id']);self.assertTrue(self.s.acknowledge(e['id']));self.assertEqual(self.s.pending(102),[]);self.assertTrue(self.s.acknowledge(e['id']))
    def test_recurring(self):
        self.s.add('repeat','',100,60); a=self.s.pending(100)[0];self.s.acknowledge(a['id']);self.assertEqual(self.s.pending(159),[]);b=self.s.pending(160)[0];self.assertNotEqual(a['id'],b['id'])
    def test_coalescing(self):
        self.s.add('repeat','',100,60);e=self.s.pending(295);self.assertEqual([x['due'] for x in e],[280])
    def test_expiry(self):
        self.s.add('old','',100);self.assertEqual(self.s.pending(100+EXPIRY+1),[])
    def test_cancel(self):
        sid=self.s.add('cancel','',100,60);self.s.tick(100);self.s.cancel(sid);self.assertEqual(self.s.pending(200),[])
    def test_persistence(self):
        self.s.add('persist','',100);a=self.s.pending(100);self.assertEqual(Store(self.path).pending(100),a)
    def test_parallel_ticks(self):
        self.s.add('race','',100);with_pool=concurrent.futures.ThreadPoolExecutor(8)
        with with_pool as pool: list(pool.map(self.s.tick,[100]*20))
        self.assertEqual(len(self.s.pending(100)),1)
    def test_validation(self):
        for args in [('', '',100,0),('x','',True,0),('x','',100,1),('x','',100,True),('x','x'*1001,100,0)]:
            with self.assertRaises(ValueError): self.s.add(*args)
    def test_token_persistence(self):
        d=Path(self.tmp.name);a=load_token(d);self.assertEqual(len(a),64);self.assertEqual(load_token(d),a)

    def test_invalid_existing_token(self):
        d=Path(self.tmp.name)
        for invalid in ('a'*32, 'z'*64, 'a'*65):
            (d/'token.txt').write_text(invalid)
            with self.assertRaises(ValueError): load_token(d)

    def test_block_boundaries_and_priority(self):
        a=self.s.save_block('공부','수학',100,120,'once',1)
        b=self.s.save_block('운동','걷기',160,60,'once',2)
        self.assertIsNone(self.s.blocks(99)['active'])
        self.assertEqual(self.s.blocks(100)['active']['id'],a)
        self.assertEqual(self.s.blocks(160)['active']['id'],b)
        self.assertIsNone(self.s.blocks(220)['active'])
        self.assertTrue(self.s.delete_block(b))
        self.assertEqual(self.s.blocks(160)['active']['id'],a)
    def test_block_recurrence_and_edit(self):
        a=self.s.save_block('공부','수학',100,120,'daily')
        self.assertEqual(self.s.blocks(86500)['active']['occurrence_start'],86500)
        self.assertEqual(self.s.save_block('공부','영어',100,120,'weekly',0,a),a)
        self.assertIsNone(self.s.blocks(86500)['active'])
        self.assertEqual(Store(self.path).blocks(604900)['active']['title'],'영어')
    def test_block_weekdays(self):
        from datetime import datetime
        from server.server import KST
        friday=int(datetime(2026,12,4,23,30,tzinfo=KST).timestamp())
        a=self.s.save_block('공부','야간',friday,7200,'weekdays')
        self.assertEqual(self.s.blocks(friday+3600)['active']['id'],a)
        self.assertIsNone(self.s.blocks(friday+86400)['active'])
        self.assertEqual(self.s.blocks(friday+3*86400)['active']['id'],a)
    def test_block_validation(self):
        for args in [('', 'x',100,60,'once',0),('x','x',100,0,'once',0),('x','x',100,60,'bad',0),('x','x',100,60,'once',10)]:
            with self.assertRaises(ValueError):self.s.save_block(*args)
        self.assertIsNone(self.s.save_block('x','x',100,60,'once',0,'missing'))

    def test_timetable_semester_weekdays_and_boundaries(self):
        from datetime import datetime
        from server.server import KST
        at=lambda y,m,d,h,mi: int(datetime(y,m,d,h,mi,tzinfo=KST).timestamp())
        cid=self.s.save_class('재료','공부','2026-09-01','2026-12-21',10,630,705,2)
        for t in [at(2026,9,1,10,30),at(2026,9,3,11,44),at(2026,12,17,10,30)]:
            self.assertEqual(self.s.blocks(t)['active_classes'][0]['id'],'class:'+cid)
            self.assertIsNone(self.s.blocks(t)['active'])
        for t in [at(2026,8,27,10,30),at(2026,9,1,10,29),at(2026,9,1,11,45),at(2026,9,2,10,30),at(2026,12,22,10,30)]:
            self.assertIsNone(self.s.blocks(t)['active'])
            self.assertEqual(self.s.blocks(t)['active_classes'],[])
    def test_timetable_priority_and_persistence(self):
        from datetime import datetime
        from server.server import KST
        t=int(datetime(2026,9,1,10,30,tzinfo=KST).timestamp())
        cid=self.s.save_class('재료','공부','2026-09-01','2026-12-21',10,630,705,1)
        bid=self.s.save_block('약속','친구',t,3600,'once',9)
        self.assertEqual(self.s.blocks(t)['active']['id'],bid)
        self.assertEqual(self.s.blocks(t)['active_classes'][0]['id'],'class:'+cid)
        self.s.delete_block(bid)
        self.assertIsNone(Store(self.path).blocks(t)['active'])
        self.assertEqual(Store(self.path).blocks(t)['active_classes'][0]['id'],'class:'+cid)
        self.assertEqual(self.s.save_class('수정','공부','2026-09-01','2026-12-21',10,630,705,2,cid),cid)
        self.assertEqual(self.s.classes()[0]['title'],'수정')
        self.assertTrue(self.s.delete_class(cid))
        self.assertIsNone(self.s.blocks(t)['active'])
        self.assertEqual(self.s.blocks(t)['active_classes'],[])
    def test_timetable_validation(self):
        base=['재료','공부','2026-09-01','2026-12-21',10,630,705,1]
        for idx,v in [(2,'bad'),(3,'2026-08-01'),(4,0),(4,128),(4,True),(5,705),(6,1441),(7,10)]:
            args=base.copy();args[idx]=v
            with self.assertRaises(ValueError): self.s.save_class(*args)

    def test_deadline_kst_day_boundary_and_persistence(self):
        from datetime import datetime
        from server.server import KST
        at=lambda text:int(datetime.fromisoformat(text).replace(tzinfo=KST).timestamp())
        due=at('2026-12-20T23:59')
        did=self.s.save_deadline('기말','exam','재료',due,'범위',[14,7,0,7])
        row=Store(self.path).deadlines(at('2026-12-06T00:00'))['deadlines'][0]
        self.assertEqual((row['id'],row['dday'],row['offsets']),(did,'D-14',[0,7,14]))
        self.assertEqual(self.s.deadlines(at('2026-12-20T00:00'))['deadlines'][0]['dday'],'D-day')
        self.assertEqual(self.s.deadlines(at('2026-12-21T00:00'))['deadlines'][0]['dday'],'D+1')
    def test_deadline_notification_opt_in_and_ack(self):
        from datetime import datetime
        from server.server import KST
        due=int(datetime(2026,12,20,8,30,tzinfo=KST).timestamp())
        self.s.save_deadline('silent','exam','',due,'',[])
        did=self.s.save_deadline('알림','assignment','수학',due,'',[1,0])
        t=self.s.reminder_due(due,1)
        self.assertEqual(self.s.pending(t-1),[])
        e=self.s.pending(t)[0]
        self.assertEqual(e['title'],'D-1 · 알림')
        self.assertEqual(len(self.s.pending(t)),1)
        self.s.acknowledge(e['id'])
        self.assertEqual(self.s.pending(t+1),[])
        self.assertEqual(self.s.reminder_due(due,0),due)
        self.assertEqual(self.s.pending(due)[0]['title'],'D-day · 알림')
        self.s.finish_deadline(did,True)
        self.assertEqual(self.s.pending(due),[])
    def test_deadline_update_delete_and_validation(self):
        due=1797768000
        did=self.s.save_deadline('x','other','',due,'',[0])
        t=self.s.reminder_due(due,0)
        self.assertEqual(len(self.s.pending(t)),1)
        self.assertEqual(self.s.save_deadline('changed','exam','',due,'',[],did),did)
        self.assertEqual(self.s.pending(t),[])
        self.assertTrue(self.s.finish_deadline(did,True))
        self.assertEqual(self.s.deadlines(t)['deadlines'][0]['done'],1)
        self.assertTrue(self.s.finish_deadline(did,False))
        self.assertTrue(self.s.delete_deadline(did))
        self.assertEqual(self.s.deadlines(t)['deadlines'],[])
        for offsets in [[True],[366],[-1],'0',list(range(11))]:
            with self.assertRaises(ValueError):self.s.save_deadline('x','other','',due,'',offsets)

    def test_plan_confirmation_and_persistence(self):
        from datetime import datetime
        from server.server import KST
        at=lambda s:int(datetime.fromisoformat(s).replace(tzinfo=KST).timestamp())
        t=at('2026-12-05T22:00')
        self.assertFalse(self.s.plan_status(t-1)['needs_plan'])
        self.assertTrue(self.s.plan_status(t)['needs_plan'])
        items=[{'title':'공부','start':600,'end':720,'kind':'normal'}]
        self.s.save_plan('2026-12-06',items,False)
        self.assertTrue(self.s.plan_status(t)['needs_plan'])
        with self.assertRaises(ValueError): self.s.save_plan('2026-12-06',[],True)
        self.s.save_plan('2026-12-06',[],True,exception='휴식일')
        self.assertFalse(Store(self.path).plan_status(t)['needs_plan'])
        self.assertTrue(self.s.plan('2026-12-06')['confirmed'])
    def test_night_and_confirmed_free_period(self):
        from datetime import datetime
        from server.server import KST
        at=lambda s:int(datetime.fromisoformat(s).replace(tzinfo=KST).timestamp())
        t=at('2026-12-05T23:00')
        self.assertIsNone(self.s.plan_status(t-1)['night'])
        self.assertEqual(self.s.plan_status(t)['night']['occurrence_end'],at('2026-12-06T06:00'))
        item={'title':'약속','start':1410,'end':1440,'kind':'free'}
        self.s.save_plan('2026-12-05',[item],False)
        self.assertIsNotNone(self.s.plan_status(at('2026-12-05T23:45'))['night'])
        self.s.save_plan('2026-12-05',[item],True,exception='예외 시험')
        self.assertEqual(self.s.plan_status(t)['night']['occurrence_end'],at('2026-12-05T23:30'))
        self.assertIsNone(self.s.plan_status(at('2026-12-05T23:30'))['night'])
        self.assertIsNotNone(self.s.plan_status(at('2026-12-06T00:00'))['night'])
        self.assertIsNone(self.s.plan_status(at('2026-12-06T06:00'))['night'])
    def test_plan_validation_and_focus_independence(self):
        for day,items,confirmed in [('bad',[],True),('2026-12-05',[],1),('2026-12-05',[{'title':'x','start':1,'end':1442}],True),('2026-12-05',[{'title':'x','start':3,'end':3}],True),('2026-12-05',[{'title':'x','start':1,'end':2,'kind':'bad'}],True)]:
            with self.assertRaises(ValueError):self.s.save_plan(day,items,confirmed)
        self.s.save_plan('2026-12-05',[{'title':'공부','start':0,'end':1440}],True)
        from datetime import datetime
        from server.server import KST
        now=int(datetime(2026,12,5,12,tzinfo=KST).timestamp())
        self.assertIsNone(self.s.blocks(now)['active'])

class HTTPTests(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory(); self.server=Server(('127.0.0.1',0),Store(Path(self.tmp.name)/'db'),'a'*64);self.thread=threading.Thread(target=self.server.serve_forever,daemon=True);self.thread.start();self.base='http://127.0.0.1:'+str(self.server.server_port)
    def tearDown(self): self.server.shutdown();self.server.server_close();self.thread.join();self.tmp.cleanup()
    def call(self,path,data=None,auth=True):
        headers={'Authorization':'Bearer '+'a'*64} if auth else {}; b=json.dumps(data).encode() if data is not None else None
        req=urllib.request.Request(self.base+path,b,headers)
        try:
            with urllib.request.urlopen(req,timeout=5) as r: return r.status,json.loads(r.read())
        except urllib.error.HTTPError as e: return e.code,json.loads(e.read())
    def test_home_version_matches_running_server(self):
        from server.server import VERSION
        with urllib.request.urlopen(self.base+'/') as response:html=response.read().decode()
        self.assertIn('<title>MyRoutine v'+VERSION+'</title>',html)
        self.assertIn('<small>v'+VERSION+'</small>',html)
        self.assertNotIn('__MYROUTINE_VERSION__',html)
    def test_web_settings_page(self):
        from server.server import VERSION
        with urllib.request.urlopen(self.base+'/settings') as response:
            self.assertEqual(response.status,200)
            self.assertEqual(response.headers['Cache-Control'],'no-store')
            html=response.read().decode()
        self.assertIn('설정 · MyRoutine v'+VERSION,html)
        self.assertIn('id="githubSync"',html)
        self.assertIn('id="authForm"',html)
        with urllib.request.urlopen(self.base+'/') as response:home=response.read().decode()
        self.assertIn('href="/settings"',home)
        self.assertIn('id="drawerBackdrop"',home)
        self.assertNotIn('id="githubSync"',home)
        self.assertNotIn('id="close"',home)
        self.assertEqual(self.call('/api/github-sync',auth=False)[0],401)
    def test_auth(self): self.assertEqual(self.call('/api/status',auth=False)[0],401);self.assertEqual(self.call('/api/health')[0],200)
    def test_reset_main_http_requires_auth_and_confirmation(self):
        payload={'branch':'main','confirm':'Main 초기화'}
        self.assertEqual(self.call('/api/calendar/reset',payload,auth=False)[0],401)
        self.assertEqual(self.call('/api/calendar/reset',{'branch':'main'})[0],400)
        self.assertEqual(self.call('/api/calendar/reset',payload)[0],400)
        self.assertEqual(self.call('/api/calendar/reset/prepare',{'branch':'main'},auth=False)[0],401)
        code,backup=self.call('/api/calendar/reset/prepare',{'branch':'main'})
        self.assertEqual(code,200);self.assertEqual(backup['format'],'json')
        payload['digest']=backup['digest']
        code,out=self.call('/api/calendar/reset',payload)
        self.assertEqual(code,200);self.assertTrue(out['ok'])
    def test_http_flow(self):
        code,x=self.call('/api/schedules',{'title':'공부','body':'30분','due':int(time.time())});self.assertEqual(code,201);e=self.call('/api/pending')[1]['events'][0];self.assertEqual(e['title'],'공부');self.assertEqual(self.call('/api/ack',{'id':e['id']})[0],200);self.assertEqual(self.call('/api/pending')[1]['events'],[]);self.assertTrue(self.call('/api/status')[1]['deliveries'][0]['ack'])
    def test_bad_requests(self):
        self.assertEqual(self.call('/api/schedules',{'title':'x','due':'no'})[0],400);self.assertEqual(self.call('/api/ack',{'id':[]})[0],400);self.assertEqual(self.call('/api/cancel',{'id':'none'})[0],404)
    def test_invalid_http_version_does_not_crash_handler(self):
        with socket.create_connection(('127.0.0.1', self.server.server_port), timeout=5) as conn:
            conn.sendall(b'GET / INVALID\r\n\r\n')
            with conn.makefile('rb') as response:
                body=response.read()
            self.assertIn(b'400',body)
            self.assertIn(b'Bad request version',body)
        self.assertEqual(self.call('/api/health')[0],200)
    def test_block_http(self):
        d={'theme':'공부','title':'수학','start_at':int(time.time())-1,'duration':120,'repeat':'once','priority':1}
        self.assertEqual(self.call('/api/blocks',auth=False)[0],401)
        code,created=self.call('/api/blocks',d)
        self.assertEqual(code,201)
        bid=created['id']
        self.assertEqual(self.call('/api/blocks')[1]['active']['id'],bid)
        d.update(id=bid,title='영어')
        self.assertEqual(self.call('/api/blocks',d)[0],200)
        self.assertEqual(self.call('/api/blocks')[1]['blocks'][0]['title'],'영어')
        self.assertEqual(self.call('/api/blocks/delete',{'id':bid})[0],200)
        self.assertIsNone(self.call('/api/blocks')[1]['active'])
    def test_timetable_http(self):
        d={'title':'재료','theme':'공부','first_date':'2026-09-01','last_date':'2026-12-21','days':10,'start_min':630,'end_min':705,'priority':1}
        self.assertEqual(self.call('/api/timetable',auth=False)[0],401)
        status,result=self.call('/api/timetable',d)
        self.assertEqual(status,201)
        cid=result['id'];d.update(id=cid,title='수정')
        self.assertEqual(self.call('/api/timetable',d)[0],200)
        self.assertEqual(self.call('/api/timetable')[1]['classes'][0]['title'],'수정')
        self.assertEqual(self.call('/api/timetable/delete',{'id':cid})[0],200)
        self.assertEqual(self.call('/api/timetable')[1]['classes'],[])
        with urllib.request.urlopen(self.base+'/timetable') as response:
            self.assertIn(b'MyRoutine',response.read())
    def test_deadline_http(self):
        d={'title':'기말','category':'exam','course':'재료','due':1797768000,'notes':'','offsets':[]}
        self.assertEqual(self.call('/api/deadlines',auth=False)[0],401)
        self.assertEqual(self.call('/api/deadlines',d,auth=False)[0],401)
        code,result=self.call('/api/deadlines',d)
        self.assertEqual(code,201)
        did=result['id'];d.update(id=did,title='수정')
        self.assertEqual(self.call('/api/deadlines',d)[0],200)
        self.assertEqual(self.call('/api/deadlines')[1]['deadlines'][0]['title'],'수정')
        self.assertEqual(self.call('/api/deadlines/done',{'id':did,'done':True})[0],200)
        self.assertEqual(self.call('/api/deadlines/done',{'id':did,'done':1})[0],400)
        self.assertEqual(self.call('/api/deadlines/delete',{'id':did})[0],200)
        self.assertEqual(self.call('/api/deadlines')[1]['deadlines'],[])
        with urllib.request.urlopen(self.base+'/deadlines') as response:
            self.assertIn(b'MyRoutine',response.read())
    def test_plan_http(self):
        data={'day':'2026-12-06','items':[{'title':'수면 및 생활','start':0,'end':1200,'kind':'normal'}],'confirmed':True}
        self.assertEqual(self.call('/api/plans',auth=False)[0],401)
        self.assertEqual(self.call('/api/plans',data,auth=False)[0],401)
        self.assertEqual(self.call('/api/plans',data)[0],200)
        saved=self.call('/api/plans/get',{'day':data['day']})[1]
        self.assertEqual([{k:x[k] for k in data['items'][0]} for x in saved['items']],data['items'])
        self.assertEqual(saved['coverage'],1200)
        self.assertIn('tomorrow',self.call('/api/plans')[1])
        self.assertIn('plan_status',self.call('/api/blocks')[1])
        with urllib.request.urlopen(self.base+'/plans') as response:
            self.assertIn(b'MyRoutine',response.read())
    def test_page(self):
        with urllib.request.urlopen(self.base+'/') as r: self.assertIn(b'MyRoutine',r.read())

if __name__=='__main__':unittest.main()
