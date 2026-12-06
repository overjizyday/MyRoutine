"""Schedule interchange. JSON is authoritative; ICS uses standard Gregorian dates.
No credentials, photos, or review archive are included. Import merges, never deletes.
"""
import base64, hashlib, json, re, tempfile, time, uuid
from datetime import date, datetime, timedelta, timezone
from pathlib import Path
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError
try:
    from .lunar import lunar_occurrences
except ImportError:
    from lunar import lunar_occurrences
KST=timezone(timedelta(hours=9))
FIELDS=('theme','title','start_at','duration','repeat','priority','lock','photo','all_day','dday','dday_days','lunar_month','lunar_day','lunar_leap')
def blocks(store):
    with store.db() as db:
        rows=[dict(r) for r in db.execute('SELECT * FROM time_blocks ORDER BY id')]
    for r in rows:
        for k in ('photo','all_day','dday','lunar_leap'):r[k]=bool(r[k])
        r['lock']=None if r['lock'] is None else bool(r['lock'])
    return rows
def snapshot(store):
    with store.db() as db:
        days=[r['day'] for r in db.execute('SELECT day FROM daily_plans ORDER BY day')]
    return dict(format='myroutine-calendar',version=1,timezone='Asia/Seoul',blocks=blocks(store),themes=store.themes(),
                plans=[store.plan(d) for d in days],classes=store.classes(),
                class_exceptions=[dict(id=i,day=d) for i,d in sorted(store.class_exceptions())])
def escape(s):
    return str(s).replace('\\','\\\\').replace('\r\n','\n').replace('\r','\n').replace('\n','\\n').replace(';','\\;').replace(',','\\,')
def unescape(s):
    return re.sub(r'\\([nN,;\\])',lambda m:'\n' if m[1].lower()=='n' else m[1],s)
def fold(line):
    result=[];part='';size=0
    for c in line:
        n=len(c.encode('utf-8'))
        if size+n>75:result.append(part);part=' ';size=1
        part+=c;size+=n
    result.append(part)
    return '\r\n'.join(result)
def stamp(t,whole):
    return datetime.fromtimestamp(t,KST if whole else timezone.utc).strftime('%Y%m%d' if whole else '%Y%m%dT%H%M%SZ')
def midnight(d):
    return int(datetime.combine(d,datetime.min.time(),KST).timestamp())
def to_ics(data):
    lines=['BEGIN:VCALENDAR','VERSION:2.0','PRODID:-//MyRoutine//Calendar 1//KO','CALSCALE:GREGORIAN','BEGIN:VTIMEZONE','TZID:Asia/Seoul','BEGIN:STANDARD','DTSTART:19700101T000000','TZOFFSETFROM:+0900','TZOFFSETTO:+0900','TZNAME:KST','END:STANDARD','END:VTIMEZONE']
    now=int(time.time())
    def event(uid,title,theme,start,end,whole,rule=None,extra=None):
        if len(lines)>120000:raise ValueError('ICS 일정 수가 너무 많습니다. JSON을 이용하세요.')
        typ=';VALUE=DATE' if whole else ';TZID=Asia/Seoul' if rule else ''
        lines.extend(['BEGIN:VEVENT','UID:'+escape(uid)+'@myroutine','DTSTAMP:'+stamp(now,False),
                      'DTSTART'+typ+':'+(datetime.fromtimestamp(start,KST).strftime('%Y%m%dT%H%M%S') if rule and not whole else stamp(start,whole)),'DTEND'+typ+':'+(datetime.fromtimestamp(end,KST).strftime('%Y%m%dT%H%M%S') if rule and not whole else stamp(end,whole)),
                      'SUMMARY:'+escape(title),'CATEGORIES:'+escape(theme)])
        if rule:lines.append('RRULE:'+rule)
        if extra:lines.extend(extra)
        lines.append('END:VEVENT')
    for b in data['blocks']:
        start=b['start_at']; duration=b['duration']; mode=b['repeat'];whole=b['all_day']
        if mode=='lunar_yearly':
            anchor=datetime.fromtimestamp(start,KST).date()
            for d in lunar_occurrences(anchor,b['lunar_month'],b['lunar_day'],b['lunar_leap'],max(anchor.year,date.today().year-1),2050):
                at=midnight(d);event(b['id']+'-'+d.isoformat(),b['title'],b['theme'],at,at+duration,True)
            continue
        rule={'daily':'FREQ=DAILY','weekly':'FREQ=WEEKLY','weekdays':'FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR','yearly':'FREQ=YEARLY'}.get(mode)
        if mode=='weekdays':
            while datetime.fromtimestamp(start,KST).weekday()>=5:start+=86400
        event(b['id'],b['title'],b['theme'],start,start+duration,whole,rule)
    for p in data['plans']:
        lo=midnight(date.fromisoformat(p['day']))
        for item in p['items']:
            if item.get('kind')=='free':continue
            whole=item.get('kind')=='all_day';start=lo if whole else lo+item['start']*60;end=lo+86400 if whole else lo+item['end']*60
            event('plan-'+p['day']+'-'+item['id'],item['title'],item.get('theme') or '기타',start,end,whole)
    exceptions={(x['id'],x['day']) for x in data['class_exceptions']}
    for c in data['classes']:
        d=date.fromisoformat(c['first_date']);last=date.fromisoformat(c['last_date'])
        while d<=last:
            if c['days']&(1<<d.weekday()) and (c['id'],d.isoformat()) not in exceptions:
                lo=midnight(d);event('class-'+c['id']+'-'+d.isoformat(),c['title'],c['theme'],lo+c['start_min']*60,lo+c['end_min']*60,False)
            d+=timedelta(days=1)
    lines.append('END:VCALENDAR')
    return '\r\n'.join(map(fold,lines))+'\r\n'
def export_calendar(store,fmt):
    if fmt not in ('json','ics'):raise ValueError('JSON 또는 ICS 형식 확인')
    data=snapshot(store)
    content=json.dumps(data,ensure_ascii=False,indent=2) if fmt=='json' else to_ics(data)
    if len(content.encode())>5*1024*1024:raise ValueError('내보낼 일정 파일이 5MB를 초과합니다')
    return dict(format=fmt,content=content,filename='MyRoutine-calendar.'+fmt)
def parse_dt(value,params):
    if params.get('VALUE')=='DATE' or re.fullmatch(r'\d{8}',value):
        return midnight(datetime.strptime(value,'%Y%m%d').date()),True
    zone=timezone.utc if value.endswith('Z') else ZoneInfo(params.get('TZID','Asia/Seoul'))
    dt=datetime.strptime(value.rstrip('Z'),'%Y%m%dT%H%M%S' if len(value.rstrip('Z'))==15 else '%Y%m%dT%H%M')
    return int(dt.replace(tzinfo=zone).timestamp()),False
def parse_ics(content):
    lines=re.sub(r'\r?\n[ \t]','',content).splitlines()
    if not any(x.strip().upper()=='BEGIN:VCALENDAR' for x in lines):raise ValueError('ICS 캘린더 형식 확인')
    result=[];skipped=[];event=None;alarm=0
    for line in lines:
        upper=line.upper()
        if upper=='BEGIN:VEVENT':event={};continue
        if event is None:continue
        if upper=='BEGIN:VALARM':alarm+=1;continue
        if upper=='END:VALARM':alarm=max(0,alarm-1);continue
        if alarm:continue
        if upper=='END:VEVENT':
            try:
                def get(k,default=None):return event.get(k,({},default))[1]
                title=unescape(get('SUMMARY','제목 없음'))
                if any(k in event for k in ('RECURRENCE-ID','EXDATE','RDATE','EXRULE','DURATION')):raise ValueError('예외 반복 또는 DURATION 미지원')
                if get('STATUS','').upper()=='CANCELLED':raise ValueError('취소 일정')
                start,whole=parse_dt(event['DTSTART'][1],event['DTSTART'][0])
                end,other=parse_dt(event['DTEND'][1],event['DTEND'][0]) if 'DTEND' in event else (start+(86400 if whole else 3600),whole)
                if other!=whole or end<=start:raise ValueError('종료 시각 확인')
                # Non-KST recurring schedules with DST cannot be represented exactly.
                if get('RRULE') and not whole and event['DTSTART'][0].get('TZID','Asia/Seoul') not in ('Asia/Seoul','UTC','Etc/UTC'):raise ValueError('다른 시간대 반복 미지원')
                rules=get('RRULE','').upper();repeat={'':'once','FREQ=DAILY':'daily','FREQ=WEEKLY':'weekly','FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR':'weekdays','FREQ=YEARLY':'yearly'}.get(rules)
                if repeat is None:raise ValueError('지원하지 않는 반복 규칙')
                if whole and repeat not in ('once','yearly'):raise ValueError('종일 반복 규칙 미지원')
                if not whole and (repeat=='yearly' or end-start>86400):raise ValueError('시간 일정 범위 미지원')
                if start<0 or start>4102444800 or end-start<60 or end-start>366*86400:raise ValueError('날짜/길이 범위')
                theme=unescape(get('CATEGORIES','기타')).split(',')[0].strip()[:40] or '기타'
                uid=get('UID') or json.dumps(event,sort_keys=True)
                if uid.endswith('@myroutine') and re.fullmatch(r'[A-Za-z0-9]{1,64}',uid[:-10]):ident=uid[:-10]
                else:ident=hashlib.sha256(('ics:'+uid).encode()).hexdigest()[:32]
                result.append(dict(id=ident,title=title[:100],theme=theme,start_at=start,duration=end-start,repeat=repeat,priority=0,lock=False,photo=False,all_day=whole,dday=False))
            except (ValueError,KeyError,TypeError,ZoneInfoNotFoundError,OverflowError) as e:
                skipped.append(str(e))
            event=None;alarm=0;continue
        if ':' not in line:continue
        left,value=line.split(':',1);parts=left.split(';');name=parts[0].upper();params=dict((k.upper(),v.strip('"')) for k,v in (p.split('=',1) for p in parts[1:] if '=' in p))
        if name in event and name in ('RRULE','EXDATE','RDATE'):event['EXRULE']=({},'unsupported')
        event[name]=(params,value)
    return dict(blocks=result),skipped
def import_calendar(store,fmt,content,branch_id=None):
    if fmt not in ('json','ics') or not isinstance(content,str) or len(content.encode())>5*1024*1024:raise ValueError('5MB 이하 JSON/ICS 파일만 지원')
    if fmt=='json':
        data=json.loads(content.lstrip('\ufeff'));skipped=[]
        if not isinstance(data,dict) or data.get('format')!='myroutine-calendar' or data.get('version')!=1:raise ValueError('MyRoutine JSON 버전 확인')
    else:data,skipped=parse_ics(content)
    for k in ('blocks','plans','classes','class_exceptions'):
        if not isinstance(data.get(k,[]),list) or len(data.get(k,[]))>10000:raise ValueError('일정 목록 확인')
    # Validate all rows on an isolated temporary DB before touching live data.
    with tempfile.TemporaryDirectory() as td:
        temp=type(store)(Path(td)/'import.sqlite3')
        if 'themes' in data:temp.save_themes(data['themes'])
        else:temp.save_themes(store.themes())
        block_ids={};class_ids={}
        def ident(x):
            v=x.get('id')
            if not isinstance(v,str) or not re.fullmatch(r'[A-Za-z0-9]{1,64}',v):raise ValueError('일정 ID 확인')
            return v
        for x in data.get('blocks',[]):
            if not isinstance(x,dict):raise ValueError('일정 항목 확인')
            old=ident(x)
            if old in block_ids:continue
            try:new=temp.save_block(**{k:x[k] for k in FIELDS if k in x})
            except (ValueError,TypeError) as e:
                if fmt=='json':raise ValueError('JSON 일정 오류: '+str(e))
                skipped.append(str(e));continue
            if fmt=='json' and x.get('lock') is None and 'lock' in x:
                with temp.db() as db:db.execute('UPDATE time_blocks SET lock=NULL WHERE id=?',(new,))
            block_ids[old]=new
        for x in data.get('classes',[]):
            old=ident(x)
            if old in class_ids:continue
            new=temp.save_class(**{k:x[k] for k in ('title','theme','first_date','last_date','days','start_min','end_min','priority','professor','location','memo') if k in x});class_ids[old]=new
        seen_days=set()
        for x in data.get('plans',[]):
            day=x['day']
            if day in seen_days:raise ValueError('중복 계획 날짜')
            seen_days.add(day)
            if type(x.get('confirmed')) is not bool:raise ValueError('계획 확정 값 확인')
            temp.save_plan(day,x['items'],False,x.get('exception',''))
            with temp.db() as db:db.execute('UPDATE daily_plans SET confirmed=? WHERE day=?',(int(x['confirmed']),day))
        for x in data.get('class_exceptions',[]):
            if x['id'] not in class_ids:raise ValueError('휴강 수업 ID 확인')
            temp.skip_class(class_ids[x['id']],x['day'],True)
        with temp.db() as src,store.db() as dst:
            dst.execute('BEGIN IMMEDIATE')
            if branch_id is not None:
                branch=dst.execute('SELECT state,merge_result FROM calendar_branches WHERE id=?',(branch_id,)).fetchone()
                if not branch:raise ValueError('없는 가져오기 브랜치')
                if branch['state']=='merged':return json.loads(branch['merge_result'])
                if branch['state']!='pending':raise ValueError('병합할 수 없는 브랜치')
                if dst.execute('SELECT 1 FROM calendar_sets WHERE branch_id=? AND enabled=1',(branch_id,)).fetchone():raise ValueError('활성 일정 세트를 먼저 끄세요')
            counts=dict(blocks=0,plans=0,classes=0,duplicates=0)
            inserted_classes=set()
            for table,mapping,label in [('time_blocks',block_ids,'blocks'),('timetable',class_ids,'classes')]:
                for old,new in mapping.items():
                    row=dict(src.execute('SELECT * FROM '+table+' WHERE id=?',(new,)).fetchone());row['id']=old
                    keys=list(row)
                    changed=dst.execute('INSERT OR IGNORE INTO '+table+'('+','.join(keys)+') VALUES('+','.join('?' for _ in keys)+')',tuple(row[k] for k in keys)).rowcount
                    counts[label]+=changed;counts['duplicates']+=1-changed
                    if label=='classes' and changed:inserted_classes.add(old)
            for row in src.execute('SELECT * FROM daily_plans'):
                changed=dst.execute('INSERT OR IGNORE INTO daily_plans VALUES(?,?,?,?)',tuple(row)).rowcount
                counts['plans']+=changed;counts['duplicates']+=1-changed
                if changed:
                    value=src.execute('SELECT value FROM routine_settings WHERE key=?',('plan_exception:'+row['day'],)).fetchone()
                    if value:dst.execute('INSERT OR REPLACE INTO routine_settings VALUES(?,?)',('plan_exception:'+row['day'],value[0]))
            for x in data.get('class_exceptions',[]):
                if x['id'] in inserted_classes:dst.execute('INSERT OR IGNORE INTO class_exceptions VALUES(?,?)',(x['id'],x['day']))
            if 'themes' in data:
                old=json.loads(dst.execute("SELECT value FROM routine_settings WHERE key='themes'").fetchone()[0])
                existing={t['name']:t for t in old}
                for t in data['themes']:
                    if t['name'] not in existing and len(old)<30:old.append(t);existing[t['name']]=t
                    elif t['name'] in existing:
                        target=existing[t['name']]
                        for c in t['children']:
                            if c not in target['children'] and len(target['children'])<30:target['children'].append(c)
                        for key,value in t.get('options',{}).items():
                            if key==target['name'] or key in target['children']:target.setdefault('options',{}).setdefault(key,value)
                dst.execute("UPDATE routine_settings SET value=? WHERE key='themes'",(json.dumps(old,ensure_ascii=False),))
            result=dict(**counts,skipped=len(skipped),warnings=skipped[:10])
            if branch_id is not None:
                dst.execute("UPDATE calendar_branches SET state='merged',merged_at=?,merge_result=? WHERE id=?",(int(time.time()),json.dumps(result,ensure_ascii=False),branch_id))
        return result


def stage_calendar(store,fmt,content,name):
    """Parse and validate in an isolated database; never touch main schedule tables."""
    if not isinstance(name,str) or not name.strip():name='가져온 일정'
    name=name.strip()[:120]
    with tempfile.TemporaryDirectory() as td:
        scratch=type(store)(Path(td)/'branch.sqlite3')
        info=import_calendar(scratch,fmt,content)
        data=snapshot(scratch)
        if not (data['blocks'] or data['plans'] or data['classes']):raise ValueError('가져올 수 있는 일정이 없습니다')
        normalized=json.dumps(data,ensure_ascii=False,separators=(',',':'))
        if len(normalized.encode())>5*1024*1024:raise ValueError('변환된 일정이 5MB를 초과합니다')
        dates=[datetime.fromtimestamp(x['start_at'],KST).date().isoformat() for x in data['blocks']]
        dates.extend(x['day'] for x in data['plans'])
        dates.extend(x['first_date'] for x in data['classes'])
        summary=dict(blocks=len(data['blocks']),plans=len(data['plans']),classes=len(data['classes']),skipped=info['skipped'],warnings=info['warnings'],first_day=min(dates),format=fmt)
    bid=uuid.uuid4().hex
    with store.db() as db:
        db.execute('BEGIN IMMEDIATE')
        if db.execute('SELECT COUNT(*) FROM calendar_branches').fetchone()[0]>=30:raise ValueError('브랜치 최대 30개 · 기존 브랜치를 정리하세요')
        db.execute('INSERT INTO calendar_branches(id,name,created,content,summary) VALUES(?,?,?,?,?)',(bid,name,int(time.time()),normalized,json.dumps(summary,ensure_ascii=False)))
    return dict(id=bid,name=name,state='pending',**summary)

def branches(store):
    with store.db() as db:
        rows=db.execute("SELECT b.id,b.name,b.created,b.state,b.summary,b.merged_at,b.merge_result,COALESCE(s.enabled,0) AS enabled,COALESCE(s.first_day,'') AS set_first,COALESCE(s.last_day,'') AS set_last FROM calendar_branches b LEFT JOIN calendar_sets s ON b.id=s.branch_id ORDER BY b.created DESC,b.id").fetchall()
    return dict(branches=[dict(id=r['id'],name=r['name'],created=r['created'],state=r['state'],merged_at=r['merged_at'],enabled=bool(r['enabled']),set_first=r['set_first'],set_last=r['set_last'],
        **json.loads(r['summary']),merge_result=json.loads(r['merge_result']) if r['merge_result'] else None) for r in rows])

def branch_row(store,bid):
    if not isinstance(bid,str) or not re.fullmatch(r'[a-f0-9]{32}',bid):raise ValueError('브랜치 ID 확인')
    with store.db() as db:
        row=db.execute('SELECT * FROM calendar_branches WHERE id=?',(bid,)).fetchone()
    if not row:raise ValueError('없는 브랜치')
    return dict(row)

def merge_branch(store,bid):
    row=branch_row(store,bid)
    if row['state']=='merged':return json.loads(row['merge_result'])
    return import_calendar(store,'json',row['content'],branch_id=bid)

def discard_branch(store,bid):
    branch_row(store,bid)
    with store.db() as db:
        # Removing a staged/merged snapshot never deletes anything from main.
        db.execute('DELETE FROM calendar_sets WHERE branch_id=?',(bid,))
        db.execute("DELETE FROM deliveries WHERE ack IS NULL AND schedule_id LIKE ?",('set:'+bid+':%',))
        db.execute('DELETE FROM calendar_branches WHERE id=?',(bid,))
    return dict(ok=True)

def calendar_range(store,bid,start,days):
    first=store.plan_date(start)
    if type(days) is not int or not 1<=days<=42:raise ValueError('조회 범위는 1~42일')
    store.plan_date((first+timedelta(days=days-1)).isoformat())
    def read(source,conflicts):
        result=[]
        for i in range(days):
            day=(first+timedelta(days=i)).isoformat()
            rows=source.agenda(day,include_finished=True)['items']
            items=[]
            for x in rows[:60]:
                # Compact data for month/week rendering; don't return photo bytes.
                row={k:x[k] for k in ('id','source','title','theme','start','end','all_day','completed','skipped','photo_pending','lock','photo','dday','set_name','set_id') if k in x}
                row['conflict']=x['id'] in conflicts.get(x['source'],set()) or (x['source']=='plan' and day in conflicts.get('plan_days',set()))
                items.append(row)
            result.append(dict(day=day,items=items,count=len(rows)))
        return result
    if bid=='main':return dict(branch='main',days=read(store,{}),conflicts=0)
    branch=branch_row(store,bid)
    data=json.loads(branch['content'])
    with store.db() as db:
        live_blocks={r[0] for r in db.execute('SELECT id FROM time_blocks')}
        live_classes={r[0] for r in db.execute('SELECT id FROM timetable')}
        live_days={r[0] for r in db.execute('SELECT day FROM daily_plans')}
    conflicts=dict(block={x['id'] for x in data['blocks']} & live_blocks,
                   **{'class':{x['id'] for x in data['classes']} & live_classes},
                   plan_days={x['day'] for x in data['plans']} & live_days)
    with tempfile.TemporaryDirectory() as td:
        scratch=type(store)(Path(td)/'preview.sqlite3')
        import_calendar(scratch,'json',branch['content'])
        return dict(branch=bid,state=branch['state'],name=branch['name'],days=read(scratch,conflicts),
                    conflicts=sum(map(len,conflicts.values())))


def reset_payload(store):
    # Keep the writer lock while reading the calendar and legacy reminder metadata.
    with store.db() as db:
        db.execute('BEGIN IMMEDIATE')
        return reset_snapshot(store,db)

def reset_snapshot(store,db):
    data=snapshot(store)
    content=json.dumps(data,ensure_ascii=False,separators=(',',':'))
    if len(content.encode())>5*1024*1024:raise ValueError('백업이 5MB를 초과했습니다. 초기화하지 않았습니다.')
    # Legacy reminders are kept as disabled rows, not exported into the calendar.
    legacy=[dict(r) for r in db.execute('SELECT * FROM schedules WHERE active=1 ORDER BY id')]
    # next_at can advance naturally when reminders fire; conservative retry is safe.
    digest=hashlib.sha256(json.dumps([data,legacy],sort_keys=True,ensure_ascii=False,separators=(',',':')).encode()).hexdigest()
    return dict(format='json',content=content,filename='MyRoutine-before-reset-'+datetime.now(KST).strftime('%Y%m%d-%H%M%S')+'.json',digest=digest)

def reset_main(store,branch,confirm,digest=None):
    """Reset only main, atomically preserving a recoverable calendar branch.
    Review/photos and configuration remain in the live database.
    Old reminder rows remain as disabled history, not as reactivated imports.
    """
    if branch!='main' or confirm!='Main 초기화':raise ValueError('Main 초기화 확인 문구를 입력하세요')
    now=int(time.time())
    with store.db() as db:
        db.execute('BEGIN IMMEDIATE')
        # The RESERVED writer lock protects the read-only snapshot from concurrent writes.
        prepared=reset_snapshot(store,db)
        if not isinstance(digest,str) or digest!=prepared['digest']:raise ValueError('백업 이후 일정이 변경되었거나 백업이 없습니다. 다시 내보낸 뒤 초기화하세요.')
        data=json.loads(prepared['content'])
        counts={k:len(data[k]) for k in ('blocks','plans','classes')}
        backup=None
        if any(counts.values()):
            if db.execute('SELECT COUNT(*) FROM calendar_branches').fetchone()[0]>=30:
                raise ValueError('백업 브랜치 공간이 부족합니다. 브랜치 하나를 정리한 뒤 다시 시도하세요.')
            content=prepared['content']
            if len(content.encode())>5*1024*1024:
                raise ValueError('백업이 5MB를 초과하여 초기화를 중단했습니다. 서버 DB를 별도로 백업하세요.')
            dates=[datetime.fromtimestamp(x['start_at'],KST).date().isoformat() for x in data['blocks']]
            dates.extend(x['day'] for x in data['plans'])
            dates.extend(x['first_date'] for x in data['classes'])
            backup=uuid.uuid4().hex
            name='Main 초기화 백업 · '+datetime.fromtimestamp(now,KST).strftime('%Y-%m-%d %H:%M:%S')
            summary=dict(**counts,skipped=0,warnings=[],first_day=min(dates),format='json')
            db.execute('INSERT INTO calendar_branches(id,name,created,content,summary) VALUES(?,?,?,?,?)',
                       (backup,name,now,content,json.dumps(summary,ensure_ascii=False)))
        db.execute('UPDATE calendar_sets SET enabled=0')
        db.execute('DELETE FROM class_exceptions')
        db.execute('DELETE FROM timetable')
        db.execute('DELETE FROM time_blocks')
        db.execute('DELETE FROM daily_plans')
        db.execute("DELETE FROM routine_settings WHERE substr(key,1,15)='plan_exception:'")
        legacy=db.execute('UPDATE schedules SET active=0 WHERE active=1').rowcount
        # Old migrated deadline rows are retained; their reminders are already
        # gated by the corresponding block, so restoring that block restores the linkage.
        unmigrated=db.execute('UPDATE deadlines SET done=1 WHERE done=0 AND id NOT IN (SELECT id FROM migrated_deadlines)').rowcount
        deliveries=db.execute('DELETE FROM deliveries WHERE ack IS NULL').rowcount
        reopened=db.execute("UPDATE calendar_branches SET state='pending',merged_at=NULL,merge_result=NULL WHERE state='merged'").rowcount
    return dict(ok=True,backup_id=backup,**counts,legacy_reminders=legacy,legacy_deadlines=unmigrated,
                pending_deliveries=deliveries,reopened_branches=reopened)


def configure_set(store,bid,enabled,first_day='',last_day=''):
    branch_row(store,bid)
    if type(enabled) is not bool or not isinstance(first_day,str) or not isinstance(last_day,str):raise ValueError('활성화 및 적용 기간 확인')
    if first_day:store.plan_date(first_day)
    if last_day:store.plan_date(last_day)
    if first_day and last_day and first_day>last_day:raise ValueError('적용 종료일 확인')
    with store.db() as db:
        db.execute('BEGIN IMMEDIATE')
        row=db.execute('SELECT state FROM calendar_branches WHERE id=?',(bid,)).fetchone()
        if not row or row['state']!='pending':raise ValueError('병합되지 않은 브랜치만 일정 세트로 적용 가능')
        db.execute('INSERT OR REPLACE INTO calendar_sets VALUES(?,?,?,?)',(bid,int(enabled),first_day,last_day))
        db.execute("DELETE FROM deliveries WHERE ack IS NULL AND schedule_id LIKE ?",('set:'+bid+':%',))
    return dict(ok=True,id=bid,enabled=enabled,set_first=first_day,set_last=last_day)

def active_sets(store,day):
    with store.db() as db:
        rows=db.execute("""SELECT b.id,b.name,b.content,s.first_day,s.last_day FROM calendar_sets s JOIN calendar_branches b ON b.id=s.branch_id
          WHERE b.state='pending' AND s.enabled=1 AND (s.first_day='' OR s.first_day<=?) AND (s.last_day='' OR s.last_day>=?) ORDER BY b.created,b.id""",(day,day)).fetchall()
    return [(dict(r),json.loads(r['content'])) for r in rows]

def set_uid(bid,source,original):
    return original  # stable logical ID across activation, merge and completion history

def all_day_starts(b,year):
    first=datetime.fromtimestamp(b['start_at'],KST).date()
    if b['repeat']=='lunar_yearly':return lunar_occurrences(first,b['lunar_month'],b['lunar_day'],b['lunar_leap'],year-2,year)
    if b['repeat']!='yearly':return [first]
    out=[]
    for y in (year-1,year):
        if y>=first.year:
            try:out.append(first.replace(year=y))
            except ValueError:pass
    return out

def set_rows(store,day,base_rows=()):
    d=store.plan_date(day);lo=midnight(d);hi=lo+86400
    enabled=active_sets(store,day)
    if not enabled:return []
    # Main stays authoritative for identical IDs; exact duplicate occurrences are also suppressed.
    with store.db() as db:
        base_ids={'block':{r[0] for r in db.execute('SELECT id FROM time_blocks')},'class':{r[0] for r in db.execute('SELECT id FROM timetable')}}
        p=db.execute('SELECT items FROM daily_plans WHERE day=?',(day,)).fetchone()
        base_ids['plan']={i.get('id') for i in json.loads(p[0])} if p else set()
    signatures={(x['title'],x['start'],x['end'],bool(x.get('all_day'))) for x in base_rows}
    seen=set();rows=[]
    for meta,data in enabled:
        bid=meta['id'];lower=midnight(date.fromisoformat(meta['first_day'])) if meta['first_day'] else 0
        upper=midnight(date.fromisoformat(meta['last_day'])+timedelta(days=1)) if meta['last_day'] else 2**63-1
        def add(source,original,title,theme,start,end,**extra):
            if original in base_ids.get(source,set()) or (source,original,start) in seen:return
            if not extra.get('all_day') and (start<lower or start>=upper):return
            if not extra.get('all_day'):end=min(end,upper)
            signature=(title,start,end,bool(extra.get('all_day')))
            if signature in signatures:return
            seen.add((source,original,start));signatures.add(signature)
            rows.append(dict(source=source,id=set_uid(bid,source,original),title=title,theme=theme,start=start,end=end,set_id=bid,set_name=meta['name'],**extra))
        for b in data['blocks']:
            if b['all_day']:
                if any(x<=d<x+timedelta(days=b['duration']//86400) for x in all_day_starts(b,d.year)):
                    add('block',b['id'],b['title'],b['theme'],lo,lo,all_day=True,lock=False,photo=False,dday=b['dday'])
            else:
                for start in store.block_starts(b,lo-b['duration']+1,hi):
                    add('block',b['id'],b['title'],b['theme'],start,start+b['duration'],lock=b['lock'],photo=b['photo'])
        exceptions={(x['id'],x['day']) for x in data['class_exceptions']}
        for c in data['classes']:
            if c['first_date']<=day<=c['last_date'] and c['days']&(1<<d.weekday()):
                add('class',c['id'],c['title'],'공부 / 수업',lo+c['start_min']*60,lo+c['end_min']*60,professor=c['professor'],location=c['location'],memo=c['memo'],skipped=(c['id'],day) in exceptions)
        for p in data['plans']:
            if p['day']!=day:continue
            for i in p['items']:
                if i['kind']=='free':continue
                add('plan',i['id'],i['title'],i.get('theme') or '하루 계획',lo+i['start']*60,lo+i['end']*60,all_day=i['kind']=='all_day',lock=i.get('lock',False),photo=i.get('photo',False),completed=i.get('completed',False),habit=i.get('habit',''))
    return rows

def set_dday_blocks(store,day):
    with store.db() as db:seen={r[0] for r in db.execute('SELECT id FROM time_blocks')}
    result=[]
    for meta,data in active_sets(store,day):
        for b in data['blocks']:
            if not b['all_day'] or not b['dday'] or b['id'] in seen:continue
            seen.add(b['id'])
            result.append(dict(b,id=set_uid(meta['id'],'block',b['id']),set_first=meta['first_day'],set_last=meta['last_day']))
    return result


def move_main_blocks(store,ids,name):
    if not isinstance(ids,list) or not 1<=len(ids)<=1000 or any(not isinstance(x,str) for x in ids) or len(set(ids))!=len(ids):raise ValueError('이동할 일정 선택')
    if not isinstance(name,str) or not name.strip() or len(name)>120:raise ValueError('세트 이름 확인')
    with store.db() as db:
        db.execute('BEGIN IMMEDIATE')
        if db.execute('SELECT COUNT(*) FROM calendar_branches').fetchone()[0]>=30:raise ValueError('세트 최대 30개')
        data=snapshot(store)
        selected=[x for x in data['blocks'] if x['id'] in ids]
        if len(selected)!=len(ids):raise ValueError('일정 변경됨 · 다시 선택하세요')
        data.update(blocks=selected,plans=[],classes=[],class_exceptions=[])
        content=json.dumps(data,ensure_ascii=False,separators=(',',':'))
        if len(content.encode())>5*1024*1024:raise ValueError('세트 파일 5MB 제한')
        bid=uuid.uuid4().hex
        summary=dict(blocks=len(selected),plans=0,classes=0,skipped=0,warnings=[],first_day=min(datetime.fromtimestamp(x['start_at'],KST).date().isoformat() for x in selected),format='json')
        db.execute('INSERT INTO calendar_branches(id,name,created,content,summary) VALUES(?,?,?,?,?)',(bid,name.strip(),int(time.time()),content,json.dumps(summary,ensure_ascii=False)))
        db.execute('INSERT INTO calendar_sets VALUES(?,1,\'\',\'\')',(bid,))
        for x in selected:
            db.execute('DELETE FROM time_blocks WHERE id=?',(x['id'],))
            db.execute('DELETE FROM deliveries WHERE schedule_id=? AND ack IS NULL',('block:'+x['id'],))
    return dict(id=bid,name=name.strip(),enabled=True,**summary)
