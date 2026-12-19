import tempfile
import unittest
from pathlib import Path
from datetime import datetime,timezone,timedelta
from server.server import Store,Server,KST
from server import sports
from urllib.error import HTTPError

class SportsTests(unittest.TestCase):
    def setUp(self):
        tmp=tempfile.TemporaryDirectory();self.addCleanup(tmp.cleanup)
        self.s=Store(Path(tmp.name)/'routine.sqlite3')
        self.now=int(datetime(2026,12,19,18,0,tzinfo=KST).timestamp())
        self.day=sports.local_day(self.now).isoformat()
        self.key='test_API_key_12345'
        sports.config(self.s,dict(sport='football',key=self.key,budget=90))
        self.team=dict(sport='football',team_id=12,name='Team A',country='Korea',alert_start=True,alert_score=True,alert_end=True)
        sports.change_team(self.s,self.team)
    def fixture(self,short='NS',score=(None,None),gid=42,home=12,away=13):
        return dict(fixture=dict(id=gid,timestamp=self.now+600,status=dict(short=short,long=short,elapsed=45)),teams=dict(home=dict(id=home,name='Team A'),away=dict(id=away,name='Team B')),league=dict(name='League'),goals=dict(home=score[0],away=score[1]))
    def ingest(self,row,when):
        sports.ingest(self.s,'football',[row],self.day,when,self.key)
    def test_config_no_secret_status_team_options(self):
        state=sports.status(self.s,self.now)
        self.assertNotIn(self.key,str(state));self.assertTrue(next(p for p in state['providers'] if p['sport']=='football')['configured'])
        self.assertEqual(state['teams'][0]['alert_score'],1)
        sports.change_team(self.s,dict(self.team,alert_score=False))
        self.assertEqual(sports.status(self.s,self.now)['teams'][0]['alert_score'],0)
        sports.config(self.s,dict(sport='football',clear=True,budget=90))
        self.assertFalse(next(p for p in sports.status(self.s,self.now)['providers'] if p['sport']=='football')['configured'])
    def test_search_provider_selection_and_budget(self):
        def fake(sport,endpoint,params,key):
            self.assertEqual((sport,endpoint,params,key),('football','teams',{'search':'Team'},self.key))
            return [dict(team=dict(id=12,name='Team A',country='Korea'))],0
        a=sports.search(self.s,dict(sport='football',query='Team'),self.now,fake)
        self.assertEqual(a['teams'][0]['team_id'],12)
        with self.assertRaises(sports.SportsError):sports.search(self.s,dict(sport='football',query='Team'),self.now+20,fake)
        self.assertIsNone(sports.select_day(self.s,'football',self.now+60))
        self.assertEqual(sports.select_day(self.s,'football',self.now+86400),sports.local_day(self.now+86400).isoformat())
    def test_poll_notifications_and_idempotence(self):
        self.ingest(self.fixture(),self.now)
        self.assertEqual(self.s.pending(self.now),[])
        self.ingest(self.fixture('1H',(0,0)),self.now+660)
        self.ingest(self.fixture('1H',(0,0)),self.now+700)
        self.ingest(self.fixture('2H',(1,0)),self.now+900)
        self.ingest(self.fixture('2H',(1,0)),self.now+950)
        self.ingest(self.fixture('FT',(2,0)),self.now+1200)
        self.ingest(self.fixture('FT',(2,0)),self.now+1250)
        events=self.s.pending(self.now+1250)
        self.assertEqual([e['schedule_id'].split(':')[-1] for e in events],['start','score','end'])
        self.assertEqual(len({e['id'] for e in events}),3)
        self.assertEqual(sports.status(self.s,self.now+1250)['games'][0]['state'],'finished')
        self.s.acknowledge(events[0]['id'])
        self.assertEqual(len(self.s.pending(self.now+1250)),2)
    def test_notifications_disabled_and_initial_finished(self):
        sports.change_team(self.s,dict(self.team,alert_score=False))
        self.ingest(self.fixture(),self.now)
        self.ingest(self.fixture('1H',(0,0)),self.now+600)
        self.ingest(self.fixture('2H',(1,0)),self.now+900)
        self.ingest(self.fixture('FT',(1,0),gid=99),self.now+1200)
        self.assertEqual(len(self.s.pending(self.now+1200)),1)
        sports.change_team(self.s,dict(self.team,action='delete'))
        self.assertEqual(self.s.pending(self.now+1200),[])
        self.assertEqual(sports.status(self.s,self.now+1200)['games'],[])
    def test_sport_parsers(self):
        for sport,short in [('baseball','IN4'),('basketball','Q3')]:
            record=dict(id=3,timestamp=self.now,status=dict(short=short,long='In play'),teams=dict(home=dict(id=1,name='Home'),away=dict(id=2,name='Away')),league=dict(name='League'),scores=dict(home={'total':5},away={'total':4}))
            g=sports.normalize(sport,record)
            self.assertEqual((g['state'],g['home']['score'],g['away']['score']),('live',5,4))
    def test_cache_poll_filters_and_backoff(self):
        calls=[]
        def fake(sport,endpoint,params,key):
            calls.append(params['date'])
            return [self.fixture(),self.fixture(gid=44,home=101,away=102)],80
        sports.refresh_cycle(self.s,self.now,fake)
        self.assertEqual(calls,[self.day])
        self.assertEqual(len(sports.status(self.s,self.now)['games']),1)
        self.assertNotEqual(sports.select_day(self.s,'football',self.now+30),self.day)
        sports.refresh_cycle(self.s,self.now+180,lambda *a: (_ for _ in ()).throw(HTTPError('test',429,'quota',{},None)))
        p=next(x for x in sports.status(self.s,self.now+180)['providers'] if x['sport']=='football')
        self.assertGreater(p['backoff'],self.now+180)
        self.assertEqual(len(sports.status(self.s,self.now+180)['games']),1)
    def test_missing_cached_game_unknown_and_credential_change_race(self):
        self.ingest(self.fixture(),self.now)
        sports.ingest(self.s,'football',[],self.day,self.now+180,self.key)
        self.assertEqual(sports.status(self.s,self.now+180)['games'][0]['state'],'unknown')
        sports.config(self.s,dict(sport='football',key='different_test_key',budget=90))
        self.ingest(self.fixture('1H',(0,0)),self.now+600)
        self.assertEqual(sports.status(self.s,self.now+600)['games'][0]['state'],'unknown')
    def test_authenticated_http_status_and_config(self):
        import threading,json,urllib.request,urllib.error
        host=Server(('127.0.0.1',0),self.s,'token')
        thread=threading.Thread(target=host.serve_forever,daemon=True);thread.start()
        self.addCleanup(thread.join,3);self.addCleanup(host.server_close);self.addCleanup(host.shutdown)
        base=f'http://127.0.0.1:{host.server_address[1]}'
        with self.assertRaises(urllib.error.HTTPError) as err:urllib.request.urlopen(base+'/api/sports/status')
        self.assertEqual(err.exception.code,401)
        def api(path,data=None):
            req=urllib.request.Request(base+path,data=json.dumps(data).encode() if data is not None else None,headers={'Authorization':'Bearer token','Content-Type':'application/json'})
            return json.loads(urllib.request.urlopen(req).read())
        status=api('/api/sports/status');self.assertNotIn(self.key,str(status))
        changed=api('/api/sports/config',dict(sport='baseball',key='privateBaseballKey',budget=90))
        self.assertNotIn('privateBaseballKey',str(changed))
        self.assertTrue(next(p for p in changed['providers'] if p['sport']=='baseball')['configured'])
        with urllib.request.urlopen(base+'/sports') as r:self.assertEqual(r.status,200)
