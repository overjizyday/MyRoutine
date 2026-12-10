"""Export one explicitly selected branch; apply revision-checked future plan changes only."""
import hashlib
import json
import re
import time
from datetime import datetime, date, timedelta
if __package__:
    from . import calendar_io
else:
    import calendar_io

def revision(content):
    return hashlib.sha256(content.encode()).hexdigest()

def export(store,bid):
    with store.db() as db:
        row=db.execute("SELECT b.*,s.enabled,s.first_day,s.last_day FROM calendar_branches b JOIN calendar_sets s ON s.branch_id=b.id WHERE b.id=? AND b.state='pending'",(bid,)).fetchone()
        if not row:return {'schema_version':1,'enabled':False}
        return dict(schema_version=1,enabled=True,set_id=bid,name=row['name'],active=bool(row['enabled']),first_day=row['first_day'],last_day=row['last_day'],revision=revision(row['content']),calendar=json.loads(row['content']))

def require(ok,msg):
    if not ok:raise ValueError(msg)

def apply(store,command,tz,now=None):
    now=int(time.time()) if now is None else now
    if not isinstance(command,dict):return None
    cid=command.get('id')
    if not isinstance(cid,str) or not re.fullmatch(r'[A-Za-z0-9_-]{1,80}',cid):return None
    digest=hashlib.sha256(json.dumps(command,sort_keys=True,ensure_ascii=False).encode()).hexdigest()
    with store.db() as db:
        db.execute('BEGIN IMMEDIATE')
        prior=db.execute('SELECT result,digest FROM github_commands WHERE id=?',(cid,)).fetchone()
        if prior:return json.loads(prior['result']) if prior['digest']==digest else {'id':cid,'status':'rejected','reason':'Command ID reused'}
        settings={r['key']:json.loads(r['value']) for r in db.execute("SELECT key,value FROM routine_settings WHERE key IN ('github_sync_commands','github_sync_descriptions','github_sync_set')")}
        if not settings.get('github_sync_commands') or not settings.get('github_sync_descriptions'):return None
        try:
            require(set(command)=={'id','set_id','expected_revision','expires_at','calendar'},'Invalid fields')
            bid=command['set_id']
            require(isinstance(bid,str) and bid==settings.get('github_sync_set'),'Not selected set')
            require(type(command['expires_at']) is int and now<command['expires_at']<=now+86400,'Expired request')
            row=db.execute("SELECT b.*,s.first_day,s.last_day FROM calendar_branches b JOIN calendar_sets s ON s.branch_id=b.id WHERE b.id=? AND b.state='pending'",(bid,)).fetchone()
            require(row is not None,'Set unavailable')
            require(revision(row['content'])==command['expected_revision'],'Stale set revision')
            old=json.loads(row['content']);new=command['calendar']
            require(isinstance(new,dict) and {k:v for k,v in new.items() if k!='plans'}=={k:v for k,v in old.items() if k!='plans'},'Only daily plans may change')
            require(isinstance(new.get('plans'),list),'Invalid plans')
            incoming=json.dumps(new,ensure_ascii=False)
            normalized,summary=calendar_io.normalized_calendar(store,'json',incoming)
            clean=json.loads(normalized)
            today=datetime.fromtimestamp(now,tz).date()
            old_days={p['day']:p for p in old['plans']};new_days={p['day']:p for p in new['plans']}
            require(set(old_days)==set(new_days),'Plan days must be preserved')
            clean_days={p['day']:p for p in clean['plans']}
            final=[]
            for day,previous in old_days.items():
                candidate=new_days[day]
                if candidate==previous:final.append(previous);continue
                d=date.fromisoformat(day)
                require(today<=d<=today+timedelta(days=7),'Only upcoming plan days may change')
                require(not row['first_day'] or day>=row['first_day'],'Outside set window')
                require(not row['last_day'] or day<=row['last_day'],'Outside set window')
                anchor=calendar_io.midnight(d)
                old_items={i['id']:i for i in previous['items']};new_items={i['id']:i for i in candidate['items']}
                require(len(new_items)==len(candidate['items']),'Duplicate item ID')
                for uid,item in old_items.items():
                    key='plan:'+uid+':'+str(anchor)
                    protected=(item.get('kind')=='all_day' or item.get('completed') or item.get('habit') or anchor+item['start']*60<=now or db.execute('SELECT 1 FROM occurrence_completions WHERE key=?',(key,)).fetchone() or db.execute('SELECT 1 FROM occurrence_outcomes WHERE key=?',(key,)).fetchone())
                    if protected:require(new_items.get(uid)==item,'Past or recorded item protected')
                for uid,item in new_items.items():
                    if old_items.get(uid)==item:continue
                    require(item.get('kind') in ('normal','free') and not item.get('completed') and not item.get('habit') and anchor+item['start']*60>now,'New or edited item must be future and unrecorded')
                    key='plan:'+uid+':'+str(anchor)
                    require(not db.execute('SELECT 1 FROM occurrence_completions WHERE key=?',(key,)).fetchone() and not db.execute('SELECT 1 FROM occurrence_outcomes WHERE key=?',(key,)).fetchone(),'Recorded ID protected')
                # Keep all original metadata on the day, only replace validated items.
                changed=dict(previous,items=clean_days[day]['items'],confirmed=False,updated=now)
                final.append(changed)
            old['plans']=final
            content=json.dumps(old,ensure_ascii=False,separators=(',',':'))
            require(len(content.encode())<=700000,'Set exceeds GitHub sync size limit')
            if row['last_day']:require(calendar_io.calendar_bounds(old)[1]<=row['last_day'],'Outside set window')
            original_summary=json.loads(row['summary'])
            original_summary.update(plans=len(final))
            db.execute('UPDATE calendar_branches SET content=?,summary=? WHERE id=?',(content,json.dumps(original_summary,ensure_ascii=False),bid))
            db.execute("DELETE FROM deliveries WHERE ack IS NULL AND schedule_id LIKE ?",('set:'+bid+':%',))
            result={'id':cid,'status':'applied','set_id':bid,'revision':revision(content)}
        except (ValueError,TypeError,KeyError,OverflowError) as exc:
            result={'id':cid,'status':'rejected','reason':str(exc)[:200]}
        result['processed_at']=datetime.fromtimestamp(now,tz).isoformat()
        db.execute('INSERT INTO github_commands(id,digest,result) VALUES(?,?,?)',(cid,digest,json.dumps(result,ensure_ascii=False)))
        return result
