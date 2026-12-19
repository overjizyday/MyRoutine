"""Single-user sports tracker using the documented API-Sports endpoints.

Only selected teams' normalized games are retained. No provider key is returned
to the browser or app. A separate worker performs bounded, cached upstream calls.
"""
import hashlib
import json
import re
import sqlite3
import threading
import time
from datetime import datetime, timedelta, timezone
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode
from urllib.request import Request, build_opener, HTTPRedirectHandler

KST=timezone(timedelta(hours=9))
PROVIDERS={
    'football':('축구','https://v3.football.api-sports.io','fixtures'),
    'baseball':('야구','https://v1.baseball.api-sports.io','games'),
    'basketball':('농구','https://v1.basketball.api-sports.io','games'),
}
DEFAULT_BUDGET=90
WINDOW=7
MAX_BYTES=12*1024*1024
LOCK=threading.Lock()
FLAGS=('start','score','end')
class SportsError(Exception):pass

def init(db):
    db.executescript('''
      CREATE TABLE IF NOT EXISTS sports_provider(sport TEXT PRIMARY KEY,api_key TEXT NOT NULL DEFAULT '',budget INTEGER NOT NULL DEFAULT 90,
        quota_day TEXT NOT NULL DEFAULT '',used INTEGER NOT NULL DEFAULT 0,remaining INTEGER NOT NULL DEFAULT -1,last_attempt INTEGER NOT NULL DEFAULT 0,
        backoff INTEGER NOT NULL DEFAULT 0,error TEXT NOT NULL DEFAULT '');
      CREATE TABLE IF NOT EXISTS sports_teams(sport TEXT NOT NULL,team_id INTEGER NOT NULL,name TEXT NOT NULL,country TEXT NOT NULL DEFAULT '',
        alert_start INTEGER NOT NULL DEFAULT 1,alert_score INTEGER NOT NULL DEFAULT 0,alert_end INTEGER NOT NULL DEFAULT 1,PRIMARY KEY(sport,team_id));
      CREATE TABLE IF NOT EXISTS sports_games(sport TEXT NOT NULL,game_id INTEGER NOT NULL,day TEXT NOT NULL,content TEXT NOT NULL,updated INTEGER NOT NULL,
        PRIMARY KEY(sport,game_id));
      CREATE INDEX IF NOT EXISTS sports_games_day ON sports_games(sport,day);
      CREATE TABLE IF NOT EXISTS sports_fetch(sport TEXT NOT NULL,day TEXT NOT NULL,last_attempt INTEGER NOT NULL DEFAULT 0,last_success INTEGER NOT NULL DEFAULT 0,
        PRIMARY KEY(sport,day));
    ''')
    for sport in PROVIDERS:db.execute('INSERT OR IGNORE INTO sports_provider(sport) VALUES(?)',(sport,))

def sport_key(sport):
    if sport not in PROVIDERS:raise ValueError('종목 선택 확인')
    return sport

def ident(value):
    if type(value) is not int or not 0<value<=2**31-1:raise ValueError('팀/경기 ID 확인')
    return value

def label(value,maxlen=120,empty=False):
    if not isinstance(value,str) or not (empty or value.strip()) or len(value)>maxlen:raise ValueError('스포츠 이름 확인')
    return re.sub(r'[\x00-\x1f\x7f]',' ',value).strip()

def utc_day(now):
    return datetime.fromtimestamp(now,timezone.utc).date().isoformat()

def local_day(now):
    return datetime.fromtimestamp(now,KST).date()

def bool_flag(value):
    if type(value) is not bool:raise ValueError('알림 설정 확인')
    return int(value)

def config(store,data):
    sport=sport_key(data.get('sport'));budget=data.get('budget',DEFAULT_BUDGET);key=data.get('key','');clear=data.get('clear',False)
    if type(budget) is not int or not 10<=budget<=2000 or type(clear) is not bool:raise ValueError('일일 요청 한도 10~2000')
    if not isinstance(key,str) or (key and not re.fullmatch(r'[A-Za-z0-9_-]{8,128}',key)) or clear and key:raise ValueError('API 키 형식 확인')
    with store.db() as db:
        db.execute('BEGIN IMMEDIATE')
        db.execute('UPDATE sports_provider SET budget=?,error=\'\',backoff=0 WHERE sport=?',(budget,sport))
        if key or clear:
            db.execute('UPDATE sports_provider SET api_key=?,remaining=-1,last_attempt=0 WHERE sport=?',(key,sport))
            db.execute('UPDATE sports_fetch SET last_success=0,last_attempt=0 WHERE sport=?',(sport,))
        if clear:db.execute("DELETE FROM deliveries WHERE ack IS NULL AND schedule_id LIKE ?",('sports:'+sport+':%',))
    return status(store)

def teams_for(db,sport):
    return {r['team_id']:dict(r) for r in db.execute('SELECT * FROM sports_teams WHERE sport=?',(sport,))}

def flags_for(game,teams,kind):
    return any(teams.get(x['id'],{}).get('alert_'+kind) for x in (game['home'],game['away']))

def change_team(store,data):
    sport=sport_key(data.get('sport'));tid=ident(data.get('team_id'));action=data.get('action','save')
    if action not in ('save','delete'):raise ValueError('팀 작업 확인')
    with store.db() as db:
        db.execute('BEGIN IMMEDIATE')
        previous=db.execute('SELECT 1 FROM sports_teams WHERE sport=? AND team_id=?',(sport,tid)).fetchone()
        if action=='delete':db.execute('DELETE FROM sports_teams WHERE sport=? AND team_id=?',(sport,tid))
        else:
            name=label(data.get('name'));country=label(data.get('country',''),80,True)
            flags=[bool_flag(data.get('alert_'+k,k!='score')) for k in FLAGS]
            if not previous and db.execute('SELECT COUNT(*) FROM sports_teams').fetchone()[0]>=30:raise ValueError('마이팀 최대 30개')
            db.execute('INSERT INTO sports_teams VALUES(?,?,?,?,?,?,?) ON CONFLICT(sport,team_id) DO UPDATE SET name=excluded.name,country=excluded.country,alert_start=excluded.alert_start,alert_score=excluded.alert_score,alert_end=excluded.alert_end',(sport,tid,name,country,*flags))
            if not previous:db.execute('UPDATE sports_fetch SET last_success=0,last_attempt=0 WHERE sport=?',(sport,))
        favorites=teams_for(db,sport)
        for d in db.execute("SELECT id,schedule_id FROM deliveries WHERE ack IS NULL AND schedule_id LIKE ?",('sports:'+sport+':%',)).fetchall():
            _,_,gid,kind=d['schedule_id'].split(':')
            game=db.execute('SELECT content FROM sports_games WHERE sport=? AND game_id=?',(sport,gid)).fetchone()
            if not game or not flags_for(json.loads(game[0]),favorites,kind):db.execute('DELETE FROM deliveries WHERE id=?',(d['id'],))
    return status(store)

def status(store,now=None):
    now=int(time.time()) if now is None else now;today=local_day(now)
    with store.db() as db:
        providers=[dict(sport=r['sport'],name=PROVIDERS[r['sport']][0],configured=bool(r['api_key']),budget=r['budget'],
                        used=r['used'] if r['quota_day']==utc_day(now) else 0,remaining=r['remaining'] if r['quota_day']==utc_day(now) else -1,
                        error=r['error'],last_attempt=r['last_attempt'],backoff=r['backoff'])
                   for r in db.execute('SELECT * FROM sports_provider ORDER BY sport')]
        teams=[dict(r) for r in db.execute('SELECT * FROM sports_teams ORDER BY sport,name,team_id')]
        favorites={(r['sport'],r['team_id']) for r in teams}
        games=[]
        for r in db.execute('SELECT * FROM sports_games WHERE day BETWEEN ? AND ? ORDER BY day,game_id',((today-timedelta(days=3)).isoformat(),(today+timedelta(days=WINDOW)).isoformat())):
            item=json.loads(r['content'])
            if (r['sport'],item['home']['id']) in favorites or (r['sport'],item['away']['id']) in favorites:
                games.append(dict(item,updated=r['updated']))
        checks=[dict(r) for r in db.execute('SELECT * FROM sports_fetch WHERE day BETWEEN ? AND ?',(today.isoformat(),(today+timedelta(days=WINDOW)).isoformat()))]
    games.sort(key=lambda g:(g['timestamp'],g['sport'],g['id']))
    return dict(teams=teams,games=games,providers=providers,checks=checks,server_time=now,days=WINDOW)

class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self,*args,**kwargs):return None

def upstream(sport,endpoint,params,key):
    # No arbitrary URL, redirects, or query credentials.
    if endpoint not in ('teams',PROVIDERS[sport][2]):raise ValueError('스포츠 API 작업')
    req=Request(PROVIDERS[sport][1]+'/'+endpoint+'?'+urlencode(params),headers={'x-apisports-key':key,'Accept':'application/json','User-Agent':'MyRoutine-Sports/1'})
    with build_opener(NoRedirect()).open(req,timeout=12) as response:
        raw=response.read(MAX_BYTES+1)
        if len(raw)>MAX_BYTES:raise SportsError('제공처 응답 크기 초과')
        try:remaining=int(response.headers.get('x-ratelimit-requests-remaining','-1'))
        except ValueError:remaining=-1
    data=json.loads(raw)
    if not isinstance(data,dict) or data.get('errors') or not isinstance(data.get('response'),list):
        raise SportsError('제공처 응답 오류 · API 키/지원 범위 확인')
    paging=data.get('paging') or {}
    if isinstance(paging,dict) and paging.get('total',1)>1:
        raise SportsError('제공처 응답이 여러 페이지로 나뉨 · 다음 갱신 시도')
    return data['response'],remaining

def reserve(store,sport,now):
    with store.db() as db:
        db.execute('BEGIN IMMEDIATE')
        row=db.execute('SELECT * FROM sports_provider WHERE sport=?',(sport,)).fetchone()
        if not row['api_key']:raise SportsError('스포츠 API 키를 먼저 등록하세요')
        today=utc_day(now);same=row['quota_day']==today
        used=row['used'] if same else 0;remaining=row['remaining'] if same else -1
        if row['backoff']>now:raise SportsError('제공처 재시도 대기 중')
        if used>=row['budget'] or remaining==0:raise SportsError('오늘 요청 한도 도달 · UTC 자정 이후 갱신')
        if now-row['last_attempt']<2:raise SportsError('잠시 후 다시 시도하세요')
        db.execute('UPDATE sports_provider SET quota_day=?,used=?,remaining=?,last_attempt=? WHERE sport=?',(today,used+1,remaining,now,sport))
        return row['api_key']

def call(store,sport,endpoint,params,now,fetcher=None):
    key=reserve(store,sport,now)
    try:
        records,remaining=(fetcher or upstream)(sport,endpoint,params,key)
    except HTTPError as e:
        message='제공처 요청 제한' if e.code==429 else 'API 키 또는 사용 권한 확인' if e.code in (401,403) else '제공처 HTTP 오류'
        delay=3600 if e.code in (401,403,429) else 300
    except (URLError,OSError,ValueError,SportsError,TypeError):
        message='제공처 연결/데이터 오류 · 키와 지원 범위 확인';delay=300
    else:
        with store.db() as db:
            db.execute("UPDATE sports_provider SET error='',backoff=0,remaining=? WHERE sport=? AND api_key=?",(remaining,sport,key))
        return records,key
    with store.db() as db:
        db.execute('UPDATE sports_provider SET error=?,backoff=? WHERE sport=? AND api_key=?',(message,now+delay,sport,key))
    raise SportsError(message)

def search(store,data,now=None,fetcher=None):
    now=int(time.time()) if now is None else now;sport=sport_key(data.get('sport'))
    query=label(data.get('query'),80)
    if len(query)<3:raise ValueError('팀 이름 3자 이상 (영문 권장)')
    records,_=call(store,sport,'teams',{'search':query},now,fetcher)
    items=[];seen=set()
    for r in records[:200]:
        if not isinstance(r,dict):continue
        team=r.get('team') if sport=='football' else r
        if not isinstance(team,dict):continue
        try:
            tid=ident(team.get('id'));name=label(team.get('name'));country=team.get('country',r.get('country',''))
            if isinstance(country,dict):country=country.get('name','')
            country=label(country or '',80,True)
        except ValueError:continue
        if tid not in seen:items.append(dict(sport=sport,team_id=tid,name=name,country=country));seen.add(tid)
    return dict(teams=items[:100])

LIVE={
    'football':{'1H','HT','2H','ET','BT','P','LIVE'},
    'baseball':{'IN'+str(i) for i in range(1,20)}|{'LIVE'},
    'basketball':{'Q1','Q2','Q3','Q4','OT','BT','HT','LIVE'},
}
FINAL={'FT','AET','PEN','AOT','AWD','WO'}
INACTIVE={'PST','POST','CANC','ABD','SUSP','INT','INTR'}
def normalize(sport,r):
    f=r.get('fixture',{}) if sport=='football' else r
    tid=ident(f.get('id'));ts=f.get('timestamp')
    if type(ts) is not int:
        dt=datetime.fromisoformat(f.get('date','').replace('Z','+00:00'))
        if dt.tzinfo is None:raise ValueError('경기 시간대')
        ts=int(dt.timestamp())
    if not 0<ts<4133980800:raise ValueError('경기 날짜')
    status=f.get('status') or {};short=label(status.get('short') or 'TBD',12)
    state='live' if short in LIVE[sport] else 'finished' if short in FINAL else 'inactive' if short in INACTIVE else 'scheduled' if short in ('NS','TBD') else 'unknown'
    title=label(status.get('long') or short,80)
    elapsed=status.get('elapsed')
    if sport=='football' and type(elapsed) is int and 0<=elapsed<=180:title=f'{title} · {elapsed}분'
    teams=r.get('teams') or {}
    def side(which):
        t=teams[which];score=(r.get('goals') or {}).get(which) if sport=='football' else (r.get('scores') or {}).get(which)
        if isinstance(score,dict):score=score.get('total')
        return dict(id=ident(t.get('id')),name=label(t.get('name')),score=score if type(score) is int and 0<=score<=999 else None)
    league=r.get('league') or {}
    return dict(sport=sport,id=tid,timestamp=ts,day=local_day(ts).isoformat(),state=state,short=short,progress=title,
                home=side('home'),away=side('away'),league=label(league.get('name') or '',120,True))

def notices(old,new,now,previous_updated):
    if not old or now-previous_updated>6*3600 or now-new['timestamp']>12*3600:return []
    if new['state']=='live' and old['state']=='scheduled':return [('start','start','경기 시작')]
    changes=[]
    if new['state']=='live' and old['state']=='live':
        a,b=(old[x]['score'] for x in ('home','away'));c,d=(new[x]['score'] for x in ('home','away'))
        if all(type(x) is int for x in (a,b,c,d)) and c>=a and d>=b and (c,d)!=(a,b):
            changes.append(('score',f'score:{c}:{d}','점수 변경'))
    if new['state']=='finished' and old['state'] in ('scheduled','live','inactive','unknown'):
        changes.append(('end','end','경기 종료'))
    return changes

def ingest(store,sport,rows,day,now,key):
    # Normalize only supported shapes; malformed selected records must not replace the cache.
    with store.db() as db: selected=teams_for(db,sport)
    matches=[]
    for row in rows:
        if not isinstance(row,dict):raise SportsError('경기 데이터 형식 오류')
        try:matches.append(normalize(sport,row))
        except (ValueError,KeyError,TypeError,AttributeError,OverflowError):
            if any(isinstance(t,dict) and t.get('id') in selected for t in (row.get('teams') or {}).values()):raise SportsError('마이팀 경기 형식 오류 · 기존 데이터 유지')
    with store.db() as db:
        db.execute('BEGIN IMMEDIATE')
        if db.execute('SELECT api_key FROM sports_provider WHERE sport=?',(sport,)).fetchone()[0]!=key:return
        favorites=teams_for(db,sport)
        received=set()
        for g in matches:
            if not any(g[x]['id'] in favorites for x in ('home','away')):continue
            received.add(g['id'])
            prior=db.execute('SELECT updated,content FROM sports_games WHERE sport=? AND game_id=?',(sport,g['id'])).fetchone()
            old=json.loads(prior['content']) if prior else None
            # Once final, do not regress due to stale provider responses.
            if old and old['state']=='finished' and g['state'] not in ('finished','inactive'):continue
            for kind,event,title in notices(old,g,now,prior['updated'] if prior else 0):
                if not flags_for(g,favorites,kind):continue
                eid=hashlib.sha256(f"sports:{sport}:{g['id']}:{event}".encode()).hexdigest()
                home,away=g['home'],g['away'];score=f" {home['score']}:{away['score']}" if home['score'] is not None and away['score'] is not None else ''
                body=f"{home['name']} vs {away['name']}{score} · {g['league'] or PROVIDERS[sport][0]}"
                db.execute('INSERT OR IGNORE INTO deliveries VALUES(?,?,?,?,?,NULL)',(eid,f"sports:{sport}:{g['id']}:{kind}",title+' · '+PROVIDERS[sport][0],body,now))
            db.execute('INSERT INTO sports_games VALUES(?,?,?,?,?) ON CONFLICT(sport,game_id) DO UPDATE SET day=excluded.day,content=excluded.content,updated=excluded.updated',(sport,g['id'],g['day'],json.dumps(g,ensure_ascii=False),now))
        for missing in db.execute('SELECT game_id,content FROM sports_games WHERE sport=? AND day=?',(sport,day)).fetchall():
            if missing['game_id'] in received:continue
            g=json.loads(missing['content'])
            if g['state'] in ('scheduled','live') and any(g[x]['id'] in favorites for x in ('home','away')):
                g.update(state='unknown',progress='제공처 최근 목록에서 확인되지 않음')
                db.execute('UPDATE sports_games SET content=? WHERE sport=? AND game_id=?',(json.dumps(g,ensure_ascii=False),sport,g['id']))
        db.execute('INSERT INTO sports_fetch VALUES(?,?,?,?) ON CONFLICT(sport,day) DO UPDATE SET last_success=excluded.last_success,last_attempt=excluded.last_attempt',(sport,day,now,now))
        cutoff=(local_day(now)-timedelta(days=7)).isoformat()
        db.execute('DELETE FROM sports_games WHERE day<?',(cutoff,));db.execute('DELETE FROM sports_fetch WHERE day<?',(cutoff,))

def select_day(store,sport,now):
    today=local_day(now)
    with store.db() as db:
        provider=db.execute('SELECT * FROM sports_provider WHERE sport=?',(sport,)).fetchone()
        if not provider['api_key'] or provider['backoff']>now or not teams_for(db,sport):return None
        if provider['quota_day']==utc_day(now) and (provider['used']>=provider['budget'] or provider['remaining']==0):return None
        state={r['day']:dict(r) for r in db.execute('SELECT * FROM sports_fetch WHERE sport=?',(sport,))}
        games=[json.loads(r['content']) for r in db.execute('SELECT content FROM sports_games WHERE sport=? AND day>=?',(sport,(today-timedelta(days=1)).isoformat()))]
        # Ignore games belonging only to a removed team.
        favorites=teams_for(db,sport)
        games=[g for g in games if g['home']['id'] in favorites or g['away']['id'] in favorites]
    for offset in (0,-1,*range(1,WINDOW+1)):
        day=(today+timedelta(days=offset)).isoformat()
        recent=[g for g in games if g['day']==day and (g['state']=='live' or g['state']=='scheduled' and -90*60<g['timestamp']-now<=20*60)]
        interval=(180 if provider['budget']<=100 else 120) if recent else 3600 if offset==0 else 43200
        # Yesterday needs polling when a game crosses midnight.
        if offset==-1 and not recent and day in state:continue
        row=state.get(day,{})
        if now-row.get('last_attempt',0)>=interval or now-row.get('last_success',0)>=interval and now-row.get('last_attempt',0)>=300:
            return day
    return None

def refresh_cycle(store,now=None,fetcher=None):
    now=int(time.time()) if now is None else now
    if not LOCK.acquire(False):return
    try:
        for sport in PROVIDERS:
            day=select_day(store,sport,now)
            if not day:continue
            with store.db() as db:
                db.execute('INSERT INTO sports_fetch(sport,day,last_attempt) VALUES(?,?,?) ON CONFLICT(sport,day) DO UPDATE SET last_attempt=excluded.last_attempt',(sport,day,now))
            try:
                rows,key=call(store,sport,PROVIDERS[sport][2],{'date':day,'timezone':'Asia/Seoul'},now,fetcher)
                ingest(store,sport,rows,day,now,key)
            except SportsError as e:
                with store.db() as db:
                    db.execute("UPDATE sports_provider SET error=CASE WHEN error='' THEN ? ELSE error END WHERE sport=?",(str(e),sport))
                continue
    finally:LOCK.release()

def refresh_requested(store,data,now=None):
    now=int(time.time()) if now is None else now;sport=sport_key(data.get('sport'))
    with store.db() as db:
        # A manual refresh schedules today's query, never bypasses quota or 1 min throttle.
        day=local_day(now).isoformat();r=db.execute('SELECT last_attempt FROM sports_fetch WHERE sport=? AND day=?',(sport,day)).fetchone()
        if not r or now-r[0]>=60:
            db.execute('INSERT INTO sports_fetch(sport,day,last_attempt,last_success) VALUES(?,?,0,0) ON CONFLICT(sport,day) DO UPDATE SET last_attempt=0,last_success=0',(sport,day))
    return status(store,now)

def start(store,stop):
    def work():
        while not stop.is_set():
            try:refresh_cycle(store)
            except (sqlite3.Error,ValueError,TypeError,KeyError,AttributeError,OverflowError):pass  # retry; don't log provider credentials
            stop.wait(30)
    threading.Thread(target=work,name='sports-poll',daemon=True).start()
