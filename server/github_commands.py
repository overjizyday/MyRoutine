"""Restricted, idempotent remote time edits. No arbitrary code or database queries."""
import hashlib
import json
import re
import time
from datetime import datetime, date, timedelta

def require(ok,message):
    if not ok: raise ValueError(message)

def apply(store, command, tz, now=None):
    now=int(time.time()) if now is None else now
    if not isinstance(command,dict): return
    cid=command.get('id')
    if not isinstance(cid,str) or not re.fullmatch(r'[A-Za-z0-9_-]{1,80}',cid): return
    digest=hashlib.sha256(json.dumps(command,sort_keys=True,ensure_ascii=False).encode()).hexdigest()
    with store.db() as db:
        db.execute('BEGIN IMMEDIATE')
        if db.execute('SELECT 1 FROM github_commands WHERE id=?',(cid,)).fetchone(): return
        # Revocation is checked inside the same write transaction.
        permission=db.execute("SELECT value FROM routine_settings WHERE key='github_sync_commands'").fetchone()
        if not permission or json.loads(permission[0]) is not True: return
        db.execute('SAVEPOINT change')
        try:
            edit(db,command,tz,now)
            result={'id':cid,'digest':digest,'status':'applied'}
            db.execute('RELEASE change')
        except ValueError as exc:
            db.execute('ROLLBACK TO change')
            db.execute('RELEASE change')
            result={'id':cid,'digest':digest,'status':'rejected','reason':str(exc)}
        result['processed_at']=datetime.fromtimestamp(now,tz).isoformat()
        db.execute('INSERT INTO github_commands(id,digest,result) VALUES(?,?,?)',(cid,digest,json.dumps(result,ensure_ascii=False)))

def edit(db,c,tz,now):
    require(set(c)=={'id','action','source','item_id','day','expected_start','expected_end','expected_title','start','end','expires_at'},'Invalid command fields')
    require(c['action']=='move' and c['source'] in ('plan','block'),'Only plan and one-time block moves supported')
    uid=c['item_id']
    require(isinstance(uid,str) and 0<len(uid)<=64,'Invalid item ID')
    require(all(type(c[k]) is int for k in ('expected_start','expected_end','start','end','expires_at')),'Invalid timestamps')
    require(now<c['expires_at']<=now+86400,'Command expired or expiry too far')
    start,end=c['start'],c['end']
    require(now<start<end<=now+8*86400 and end-start<=86400,'New time must be in the next 7 days')
    require(start%60==0 and end%60==0,'Minute precision required')
    require(now<c['expected_start']<c['expected_end'],'Started schedules cannot be moved')
    require(isinstance(c['day'],str),'Invalid day')
    day=date.fromisoformat(c['day'])
    anchor=int(datetime.combine(day,datetime.min.time(),tz).timestamp())
    require(anchor<=c['expected_start']<anchor+86400 and anchor<=start<end<=anchor+86400,'Moves must stay on the same day')
    source=c['source']
    key=source+':'+uid+':'+str(anchor if source=='plan' else c['expected_start'])
    for table in ('occurrence_completions','occurrence_outcomes'):
        require(not db.execute('SELECT 1 FROM '+table+' WHERE key=?',(key,)).fetchone(),'Recorded occurrence is protected')
    if source=='plan':
        row=db.execute('SELECT items FROM daily_plans WHERE day=?',(c['day'],)).fetchone()
        require(row is not None,'Plan not found')
        items=json.loads(row['items'])
        old=next((x for x in items if x.get('id')==uid),None)
        require(old is not None,'Plan item not found')
        require(old.get('kind')=='normal' and not old.get('completed') and not old.get('habit') and not old.get('lock'),'Protected plan item')
        require(old['title']==c['expected_title'] and anchor+old['start']*60==c['expected_start'] and anchor+old['end']*60==c['expected_end'],'Stale schedule')
        # Do not introduce overlap with other normal items of this plan.
        require(not any(x is not old and x.get('kind')=='normal' and start<anchor+x['end']*60 and end>anchor+x['start']*60 for x in items),'Overlapping daily plan')
        old.update(start=(start-anchor)//60,end=(end-anchor)//60)
        items.sort(key=lambda x:(x['start'],x['end'],x['title']))
        db.execute('UPDATE daily_plans SET items=?,confirmed=0,updated=? WHERE day=?',(json.dumps(items,ensure_ascii=False),now,c['day']))
    else:
        old=db.execute('SELECT * FROM time_blocks WHERE id=?',(uid,)).fetchone()
        require(old is not None,'Block not found')
        require(old['repeat']=='once' and not old['all_day'] and not old['dday'] and not old['lock'] and not old['range_first'] and not old['range_last'],'Protected block')
        require(old['title']==c['expected_title'] and old['start_at']==c['expected_start'] and old['start_at']+old['duration']==c['expected_end'],'Stale schedule')
        db.execute('UPDATE time_blocks SET start_at=?,duration=? WHERE id=?',(start,end-start,uid))
    db.execute('DELETE FROM deliveries WHERE schedule_id=? AND ack IS NULL',(source+':'+uid,))
