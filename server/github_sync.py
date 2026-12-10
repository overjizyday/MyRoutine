"""Opt-in, outbound-only GitHub snapshot synchronization (standard library)."""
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
            items.append(item)
        days[day]=items
    return dict(schema_version=1,today=today.isoformat(),days=days)

def request(token, method='GET', payload=None):
    headers={'Authorization':'Bearer '+token,'Accept':'application/vnd.github+json','User-Agent':'MyRoutine-Sync'}
    data=None if payload is None else json.dumps(payload).encode()
    if data is not None: headers['Content-Type']='application/json'
    with urlopen(Request(URL,data=data,headers=headers,method=method),timeout=20) as response:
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

def start(store,data,stop,tz):
    import threading
    token=os.environ.get('MYROUTINE_GITHUB_TOKEN','').strip()
    if not token:
        try: token=(data/'github_token.txt').read_text().strip()
        except FileNotFoundError: return
        except OSError:
            print('GitHub sync: token file unreadable',flush=True)
            return
    if not token: return
    def worker():
        while not stop.is_set():
            try:
                if sync_once(store,token,tz): print('GitHub sync: updated',flush=True)
            except Exception as exc:
                print('GitHub sync: '+type(exc).__name__,flush=True)
            stop.wait(300)
    threading.Thread(target=worker,daemon=True,name='github-sync').start()
