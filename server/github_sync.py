"""Opt-in, GitHub snapshot and bounded command synchronization (standard library)."""
import base64
import json
import os
import time
from datetime import datetime, timedelta
from urllib.request import Request, urlopen
from urllib.error import HTTPError

URL = 'https://api.github.com/repos/overjizyday/MyRoutine-Sync/contents/schedule.json'
FIELDS = ('id','source','title','theme','start','end','completion_key','key','plan_day','all_day','lock','skipped','completed','outcome','completed_at')

def snapshot(store, tz, now=None):
    now = int(time.time()) if now is None else now
    today = datetime.fromtimestamp(now,tz).date()
    days = {}
    descriptions = store.setting('github_sync_descriptions', False)
    for offset in range(-7,8):
        day = (today+timedelta(days=offset)).isoformat()
        rows = store.agenda(day,True)['items']
        archived = store.review(day)['items']
        with store.db() as db:
            outcomes = db.execute('SELECT key,status,snapshot FROM occurrence_outcomes WHERE day=?',(day,)).fetchall()
        seen = {r.get('completion_key') for r in rows}
        for r in archived:
            if r.get('key') not in seen:
                rows.append(dict(r,outcome='completed'))
                seen.add(r.get('key'))
        for r in outcomes:
            if r['key'] not in seen:
                rows.append(dict(json.loads(r['snapshot']),outcome=r['status'],completed=False))
        items = []
        for row in rows:
            item = {k:row[k] for k in FIELDS if k in row}
            if row.get('skipped'): status='skipped'
            elif row.get('completed'): status='completed'
            elif row.get('outcome') in ('partial','missed'): status=row['outcome']
            elif not row.get('completion_key'): status='informational'
            elif row['end']<=now: status='unrecorded'
            elif row['start']<=now: status='in_progress'
            else: status='pending'
            item['status']=status
            if descriptions and row.get('description'): item['description']=row['description']
            items.append(item)
        days[day]=items
    return dict(schema_version=1,today=today.isoformat(),days=days,descriptions_enabled=descriptions,commands_enabled=store.setting('github_sync_commands',False))

def request(token, method='GET', payload=None, filename='schedule.json'):
    if filename not in ('schedule.json','commands.json','results.json'): raise ValueError('invalid filename')
    headers={'Authorization':'Bearer '+token,'Accept':'application/vnd.github+json','User-Agent':'MyRoutine-Sync'}
    data=None if payload is None else json.dumps(payload).encode()
    if data is not None: headers['Content-Type']='application/json'
    with urlopen(Request(URL.rsplit('/',1)[0]+'/'+filename,data=data,headers=headers,method=method),timeout=20) as response:
        return json.load(response)

def sync_once(store,token,tz):
    current=snapshot(store,tz)
    sha=None
    try:
        remote=request(token)
        sha=remote['sha']
        previous=json.loads(base64.b64decode(remote['content']))
        previous.pop('synced_at',None)
        if previous==current: return False
    except HTTPError as exc:
        if exc.code!=404: raise
    payload=dict(current,synced_at=datetime.now(tz).isoformat())
    body={'message':'Update routine snapshot','content':base64.b64encode(json.dumps(payload,ensure_ascii=False,indent=2).encode()).decode()}
    if sha: body['sha']=sha
    request(token,'PUT',body)
    return True

def read_document(token, filename):
    try:
        remote=request(token,filename=filename)
    except HTTPError as exc:
        if exc.code==404: return None,None
        raise
    return json.loads(base64.b64decode(remote['content'])),remote['sha']


def process_commands(store,token,tz):
    if __package__:
        from . import github_commands
    else:
        import github_commands
    document,_=read_document(token,'commands.json')
    if document is None: return
    if not isinstance(document,dict) or document.get('schema_version')!=1 or not isinstance(document.get('commands'),list) or len(document['commands'])>100:
        raise ValueError('Invalid command document')
    for command in document['commands']:
        github_commands.apply(store,command,tz)
    with store.db() as db:
        results=[json.loads(row['result']) for row in db.execute('SELECT result FROM github_commands ORDER BY seq DESC LIMIT 200')]
    payload={'schema_version':1,'results':list(reversed(results))}
    previous,sha=read_document(token,'results.json')
    if previous==payload: return
    body={'message':'Record routine command results','content':base64.b64encode(json.dumps(payload,ensure_ascii=False,indent=2).encode()).decode()}
    if sha: body['sha']=sha
    request(token,'PUT',body,filename='results.json')


def interval_value(value):
    if type(value) is not int or not 1 <= value <= 60:
        raise ValueError('동기화 간격은 1~60분의 정수입니다')
    return value


class SyncController:
    """Single worker, coalesced manual requests, independent periodic deadline."""
    def __init__(self, store, token, stop, tz):
        import threading
        self.store, self.token, self.stop, self.tz = store, token, stop, tz
        self.condition = threading.Condition()
        self.minutes = interval_value(store.setting('github_sync_minutes', 5))
        self.pending = bool(token)
        self.running = False
        self.last_checked = store.setting('github_sync_checked', None)
        self.last_uploaded = store.setting('github_sync_uploaded', None)
        self.result = store.setting('github_sync_result', 'never')
        self.next_due = time.monotonic() + self.minutes * 60

    def status(self):
        with self.condition:
            return dict(enabled=bool(self.token), interval_minutes=self.minutes,
                        queued=self.pending, running=self.running,
                        last_checked=self.last_checked, last_uploaded=self.last_uploaded,
                        result=self.result, descriptions_enabled=self.store.setting('github_sync_descriptions',False), commands_enabled=self.store.setting('github_sync_commands',False))

    def trigger(self):
        with self.condition:
            if not self.token: raise ValueError('GitHub 토큰이 설정되지 않았습니다')
            # Requests during a run coalesce into at most one follow-up.
            self.pending = True
            self.condition.notify()
            return self.status()

    def configure(self, minutes=None, descriptions=None, commands=None):
        if descriptions is not None and type(descriptions) is not bool: raise ValueError('설명 동기화 설정 확인')
        if commands is not None and type(commands) is not bool: raise ValueError('일정 변경 설정 확인')
        if minutes is None: minutes=self.minutes
        minutes = interval_value(minutes)
        with self.condition:
            self.store.put_setting('github_sync_minutes', minutes)
            self.minutes = minutes
            if descriptions is not None: self.store.put_setting('github_sync_descriptions',descriptions)
            if commands is not None: self.store.put_setting('github_sync_commands',commands)
            if descriptions is not None or commands is not None: self.pending=bool(self.token)
            self.next_due = time.monotonic() + minutes * 60
            self.condition.notify()
            return self.status()

    def run(self):
        while not self.stop.is_set():
            with self.condition:
                while not self.stop.is_set() and not self.pending and time.monotonic() < self.next_due:
                    self.condition.wait(min(1, max(0, self.next_due-time.monotonic())))
                if self.stop.is_set(): return
                if time.monotonic() >= self.next_due:
                    self.next_due = time.monotonic() + self.minutes * 60
                self.pending, self.running = False, True
            result = 'error'
            try:
                if self.store.setting('github_sync_commands',False):
                    try: process_commands(self.store,self.token,self.tz)
                    except Exception as exc: print('GitHub commands: '+type(exc).__name__,flush=True)
                changed = sync_once(self.store,self.token,self.tz)
                result = 'updated' if changed else 'unchanged'
                if changed: print('GitHub sync: updated',flush=True)
            except Exception as exc:
                print('GitHub sync: '+type(exc).__name__,flush=True)
            stamp = datetime.now(self.tz).isoformat()
            with self.condition:
                self.last_checked, self.result = stamp, result
                if result == 'updated': self.last_uploaded = stamp
                self.running = False
                try:
                    for name,value in [('checked',self.last_checked),('uploaded',self.last_uploaded),('result',result)]:
                        self.store.put_setting('github_sync_'+name,value)
                except Exception:
                    print('GitHub sync: status persistence failed',flush=True)


def start(store,data,stop,tz):
    import threading
    token=os.environ.get('MYROUTINE_GITHUB_TOKEN','').strip()
    if not token:
        try: token=(data/'github_token.txt').read_text().strip()
        except FileNotFoundError: pass
        except OSError: print('GitHub sync: token file unreadable',flush=True)
    controller=SyncController(store,token,stop,tz)
    if token:
        threading.Thread(target=controller.run,daemon=True,name='github-sync').start()
    return controller
