"""Schedule interchange. JSON is authoritative; ICS uses standard Gregorian dates.
No credentials, photos, or review archive are included. Import merges, never deletes.
"""
import base64, hashlib, json, re, tempfile, time, uuid
from datetime import date, datetime, timedelta, timezone
from pathlib import Path
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError
try:
    from .lunar import lunar_occurrences
    from . import life, recurrence
except ImportError:
    from lunar import lunar_occurrences
    import life, recurrence
KST=timezone(timedelta(hours=9))
FIELDS=('theme','title','start_at','duration','repeat','priority','lock','photo','all_day','dday','dday_days','lunar_month','lunar_day','lunar_leap','range_first','range_last','description','routine_group','skip_starts','repeat_until')
def description_text(value):
    if not isinstance(value,str) or len(value)>20000:raise ValueError('설명은 문자열 20,000자 이하')
    # Do not trim or normalize Markdown/LaTeX or line endings.
    try:value.encode('utf-8')
    except UnicodeEncodeError:raise ValueError('설명에 잘못된 유니코드 문자가 있습니다')
    return value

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
        exceptions=[dict(id=r['class_id'],day=r['day'],**({'replacement_id':r['replacement_id']} if r['replacement_id'] else {})) for r in db.execute('SELECT * FROM class_exceptions ORDER BY class_id,day')]
    return dict(format='myroutine-calendar',version=1,timezone='Asia/Seoul',blocks=blocks(store),themes=store.themes(),
                plans=[{k:v for k,v in store.plan(d).items() if k!='revision'} for d in days],classes=store.classes(),
                class_exceptions=exceptions)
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
    def event(uid,title,theme,start,end,whole,rule=None,extra=None,description=''):
        if len(lines)>120000:raise ValueError('ICS 일정 수가 너무 많습니다. JSON을 이용하세요.')
        typ=';VALUE=DATE' if whole else ';TZID=Asia/Seoul' if rule else ''
        lines.extend(['BEGIN:VEVENT','UID:'+escape(uid)+'@myroutine','DTSTAMP:'+stamp(now,False),
                      'DTSTART'+typ+':'+(datetime.fromtimestamp(start,KST).strftime('%Y%m%dT%H%M%S') if rule and not whole else stamp(start,whole)),'DTEND'+typ+':'+(datetime.fromtimestamp(end,KST).strftime('%Y%m%dT%H%M%S') if rule and not whole else stamp(end,whole)),
                      'SUMMARY:'+escape(title),'CATEGORIES:'+escape(theme)])
        if description:lines.append('DESCRIPTION:'+escape(description))
        if rule:lines.append('RRULE:'+rule)
        if extra:lines.extend(extra)
        lines.append('END:VEVENT')
    for b in data['blocks']:
        start=b['start_at']; duration=b['duration']; mode=b['repeat'];whole=b['all_day']
        if b.get('range_last') or recurrence.cutoff(b):
            lo,hi=block_bounds(b)
            stop=min(hi,recurrence.cutoff(b) or hi)
            if whole:
                anchor=datetime.fromtimestamp(start,KST).date();end_year=datetime.fromtimestamp(hi-1,KST).year
                if mode=='lunar_yearly':dates=lunar_occurrences(anchor,b['lunar_month'],b['lunar_day'],b['lunar_leap'],anchor.year-1,end_year)
                elif mode=='yearly':
                    dates=[]
                    for year in range(anchor.year,end_year+1):
                        try:dates.append(anchor.replace(year=year))
                        except ValueError:pass
                else:dates=[anchor]
                for d in dates:
                    at=midnight(d);left=max(lo,at);right=min(hi,at+duration)
                    if left<right:event(b['id']+'-'+d.isoformat(),b['title'],b['theme'],left,right,True,description=b.get('description',''))
            else:
                step=604800 if mode=='weekly' else 86400
                at=start if mode=='once' else start+max(0,(lo-start+step-1)//step)*step
                while at<stop:
                    if at>=lo and recurrence.allowed(b,at) and (mode!='weekdays' or datetime.fromtimestamp(at,KST).weekday()<5):event(b['id']+'-'+str(at),b['title'],b['theme'],at,min(hi,at+duration),False,description=b.get('description',''))
                    if mode=='once':break
                    at+=step
            continue
        if mode=='lunar_yearly':
            anchor=datetime.fromtimestamp(start,KST).date()
            for d in lunar_occurrences(anchor,b['lunar_month'],b['lunar_day'],b['lunar_leap'],max(anchor.year,date.today().year-1),2050):
                at=midnight(d);event(b['id']+'-'+d.isoformat(),b['title'],b['theme'],at,at+duration,True,description=b.get('description',''))
            continue
        rule={'daily':'FREQ=DAILY','weekly':'FREQ=WEEKLY','weekdays':'FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR','yearly':'FREQ=YEARLY'}.get(mode)
        if mode=='weekdays':
            while datetime.fromtimestamp(start,KST).weekday()>=5:start+=86400
        event(b['id'],b['title'],b['theme'],start,start+duration,whole,rule,extra=['EXDATE:'+','.join(stamp(int(at),False) for at in recurrence.skipped(b))] if recurrence.skipped(b) else None,description=b.get('description',''))
    for p in data['plans']:
        lo=midnight(date.fromisoformat(p['day']))
        for item in p['items']:
            if item.get('kind')=='free':continue
            whole=item.get('kind')=='all_day';start=lo if whole else lo+item['start']*60;end=lo+86400 if whole else lo+item['end']*60
            event('plan-'+p['day']+'-'+item['id'],item['title'],item.get('theme') or '기타',start,end,whole,description=item.get('description',''))
    exceptions={(x['id'],x['day']) for x in data['class_exceptions']}
    for c in data['classes']:
        d=date.fromisoformat(c['first_date']);last=date.fromisoformat(c['last_date'])
        while d<=last:
            if c['days']&(1<<d.weekday()) and (c['id'],d.isoformat()) not in exceptions:
                lo=midnight(d);event('class-'+c['id']+'-'+d.isoformat(),c['title'],c['theme'],lo+c['start_min']*60,lo+c['end_min']*60,False)
            d+=timedelta(days=1)
    lines.append('END:VCALENDAR')
    return '\r\n'.join(map(fold,lines))+'\r\n'
def export_calendar(store,fmt,bid='main'):
    if fmt not in ('json','ics'):raise ValueError('JSON 또는 ICS 형식 확인')
    data=snapshot(store) if bid=='main' else json.loads(branch_row(store,bid)['content'])
    data.setdefault('description','')
    for b in data['blocks']:b.setdefault('description','')
    for p in data['plans']:
        for item in p['items']:item.setdefault('description','')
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
                if any(k in event for k in ('RECURRENCE-ID','RDATE','EXRULE','DURATION')):raise ValueError('예외 반복 또는 DURATION 미지원')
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
                exceptions={}
                if 'EXDATE' in event:
                    if whole or repeat=='once':raise ValueError('시간 반복 일정의 EXDATE만 지원')
                    for value in get('EXDATE').split(','):
                        at,all_day=parse_dt(value,event['EXDATE'][0])
                        if all_day:raise ValueError('시간 EXDATE 확인')
                        exceptions[str(at)]=''
                result.append(dict(id=ident,skip_starts=exceptions,description=description_text(unescape(get('DESCRIPTION',''))),title=title[:100],theme=theme,start_at=start,duration=end-start,repeat=repeat,priority=0,lock=False,photo=False,all_day=whole,dday=False))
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
            linked=x.get('replacement_id','')
            if not isinstance(linked,str) or linked and (linked==x['id'] or linked not in class_ids):raise ValueError('변경 회차 ID 확인')
            temp.skip_class(class_ids[x['id']],x['day'],True)
        with temp.db() as src,store.db() as dst:
            dst.execute('BEGIN IMMEDIATE')
            if branch_id is not None:
                branch=dst.execute('SELECT state,merge_result,content FROM calendar_branches WHERE id=?',(branch_id,)).fetchone()
                if not branch:raise ValueError('없는 가져오기 브랜치')
                if branch['state']=='merged':return json.loads(branch['merge_result'])
                if branch['state']!='pending':raise ValueError('병합할 수 없는 브랜치')
                if branch['content']!=content:raise ValueError('일정 세트가 변경되었습니다. 다시 병합하세요.')
                if dst.execute('SELECT 1 FROM calendar_sets WHERE branch_id=? AND enabled=1',(branch_id,)).fetchone():raise ValueError('활성 일정 세트를 먼저 끄세요')
            counts=dict(blocks=0,plans=0,classes=0,duplicates=0)
            imported_once={old for old,new in block_ids.items() if src.execute("SELECT repeat FROM time_blocks WHERE id=?",(new,)).fetchone()[0]=='once' and not dst.execute('SELECT 1 FROM time_blocks WHERE id=?',(old,)).fetchone()}
            imported_one_day={old for old,new in class_ids.items() if src.execute("SELECT first_date=last_date FROM timetable WHERE id=?",(new,)).fetchone()[0] and not dst.execute('SELECT 1 FROM timetable WHERE id=?',(old,)).fetchone()}
            inserted_classes=set()
            for table,mapping,label in [('time_blocks',block_ids,'blocks'),('timetable',class_ids,'classes')]:
                for old,new in mapping.items():
                    row=dict(src.execute('SELECT * FROM '+table+' WHERE id=?',(new,)).fetchone());row['id']=old
                    if label=='blocks':
                        row['skip_starts']=json.dumps({k:v if v in imported_once else '' for k,v in recurrence.skipped(row).items()},separators=(',',':'))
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
                if x['id'] in inserted_classes:dst.execute('INSERT OR IGNORE INTO class_exceptions(class_id,day,replacement_id) VALUES(?,?,?)',(x['id'],x['day'],x.get('replacement_id','') if x.get('replacement_id') in imported_one_day else ''))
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


def normalized_calendar(store,fmt,content):
    """Parse and validate in an isolated database; never touch main schedule tables."""
    with tempfile.TemporaryDirectory() as td:
        scratch=type(store)(Path(td)/'branch.sqlite3')
        info=import_calendar(scratch,fmt,content)
        data=snapshot(scratch)
        data['description']=description_text(json.loads(content.lstrip('\ufeff')).get('description','')) if fmt=='json' else ''
        if not (data['blocks'] or data['plans'] or data['classes']):raise ValueError('가져올 수 있는 일정이 없습니다')
        normalized=json.dumps(data,ensure_ascii=False,separators=(',',':'))
        if len(normalized.encode())>5*1024*1024:raise ValueError('변환된 일정이 5MB를 초과합니다')
        first,last=calendar_bounds(data)
        summary=dict(description=data['description'],blocks=len(data['blocks']),plans=len(data['plans']),classes=len(data['classes']),skipped=info['skipped'],warnings=info['warnings'],first_day=first,last_day=last,format=fmt)
    return normalized,summary

def calendar_bounds(data):
    starts=[];ends=[]
    for b in data['blocks']:
        start=datetime.fromtimestamp(b['start_at'],KST).date()
        if b['repeat']=='lunar_yearly':
            dates=lunar_occurrences(start,b['lunar_month'],b['lunar_day'],b['lunar_leap'],start.year-1,2050)
            if dates:start=dates[0]
            finish=start+timedelta(days=b['duration']//86400-1)
        else:finish=datetime.fromtimestamp(b['start_at']+b['duration']-1,KST).date()
        starts.append(start.isoformat());ends.append(finish.isoformat())
    for p in data['plans']:
        starts.append(p['day'])
        last=max((i['end'] for i in p['items'] if i['kind']=='normal'),default=0)
        ends.append((date.fromisoformat(p['day'])+timedelta(days=1 if last>1440 else 0)).isoformat())
    starts.extend(c['first_date'] for c in data['classes']);ends.extend(c['last_date'] for c in data['classes'])
    return min(starts),max(ends)

def stage_calendar(store,fmt,content,name):
    if not isinstance(name,str) or not name.strip():name='가져온 일정'
    name=name.strip()[:120]
    normalized,summary=normalized_calendar(store,fmt,content)
    bid=uuid.uuid4().hex
    with store.db() as db:
        db.execute('BEGIN IMMEDIATE')
        if db.execute('SELECT COUNT(*) FROM calendar_branches').fetchone()[0]>=30:raise ValueError('브랜치 최대 30개 · 기존 브랜치를 정리하세요')
        db.execute('INSERT INTO calendar_branches(id,name,created,content,summary) VALUES(?,?,?,?,?)',(bid,name,int(time.time()),normalized,json.dumps(summary,ensure_ascii=False)))
        db.execute('INSERT INTO calendar_sets(branch_id,enabled,first_day,last_day,auto_finish) VALUES(?,0,?,?,1)',(bid,summary['first_day'],summary['last_day']))
    return dict(id=bid,name=name,state='pending',set_first=summary['first_day'],set_last=summary['last_day'],auto_finish=True,**summary)

def branches(store):
    with store.db() as db:
        rows=db.execute("SELECT b.id,b.name,b.created,b.state,b.summary,b.merged_at,b.merge_result,COALESCE(s.enabled,0) AS enabled,COALESCE(s.first_day,'') AS set_first,COALESCE(s.last_day,'') AS set_last,COALESCE(s.auto_finish,0) AS auto_finish FROM calendar_branches b LEFT JOIN calendar_sets s ON b.id=s.branch_id ORDER BY b.created DESC,b.id").fetchall()
    return dict(branches=[dict(id=r['id'],name=r['name'],created=r['created'],state=r['state'],merged_at=r['merged_at'],enabled=bool(r['enabled']),set_first=r['set_first'],set_last=r['set_last'],auto_finish=bool(r['auto_finish']),
        **{'description':'',**json.loads(r['summary'])},merge_result=json.loads(r['merge_result']) if r['merge_result'] else None) for r in rows])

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

def calendar_range(store,bid,start,days,include_descriptions=False):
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
                row={k:x[k] for k in ('id','source','title','theme','start','end','all_day','completed','skipped','photo_pending','lock','photo','dday','set_name','set_id','plan_day','routine_group','routine_day','recurring') if k in x}
                row['has_description']=bool(x.get('description',''))
                if include_descriptions:row['description']=x.get('description','')
                row['conflict']=x['id'] in conflicts.get(x['source'],set()) or (x['source']=='plan' and day in conflicts.get('plan_days',set()))
                items.append(row)
            result.append(dict(day=day,items=items,count=len(rows)))
        return result
    if bid=='main':
        result=read(store,{})
        projected=life.calendar_rows(store,start,days)
        for row in result:row['life_items']=projected[row['day']];row['life_count']=len(row['life_items'])
        return dict(branch='main',days=result,conflicts=0)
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
    sets=[dict(r) for r in db.execute('SELECT * FROM calendar_sets ORDER BY branch_id')]
    digest=hashlib.sha256(json.dumps([data,legacy,sets],sort_keys=True,ensure_ascii=False,separators=(',',':')).encode()).hexdigest()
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


def calendar_detail(store,bid,day,source,item_id,start):
    result=calendar_range(store,bid,day,1,True)
    row=next((r for r in result['days'][0]['items'] if r['source']==source and r['id']==item_id and r['start']==start),None)
    if row is None:raise ValueError('일정이 변경되었습니다. 새로고침하세요.')
    return row

def configure_set(store,bid,enabled,first_day='',last_day='',description=None):
    branch_row(store,bid)
    if type(enabled) is not bool or not isinstance(first_day,str) or not isinstance(last_day,str):raise ValueError('활성화 및 적용 기간 확인')
    if first_day:store.plan_date(first_day)
    if last_day:store.plan_date(last_day)
    if first_day and last_day and first_day>last_day:raise ValueError('적용 종료일 확인')
    with store.db() as db:
        db.execute('BEGIN IMMEDIATE')
        row=db.execute('SELECT state FROM calendar_branches WHERE id=?',(bid,)).fetchone()
        if not row or row['state']!='pending':raise ValueError('병합되지 않은 브랜치만 일정 세트로 적용 가능')
        if description is not None:
            value=description_text(description)
            old=db.execute('SELECT content,summary FROM calendar_branches WHERE id=?',(bid,)).fetchone()
            data=json.loads(old['content']);summary=json.loads(old['summary']);data['description']=summary['description']=value
            content=json.dumps(data,ensure_ascii=False,separators=(',',':'))
            if len(content.encode())>5*1024*1024:raise ValueError('일정 세트 파일 5MB 제한')
            db.execute('UPDATE calendar_branches SET content=?,summary=? WHERE id=?',(content,json.dumps(summary,ensure_ascii=False),bid))
        previous=db.execute('SELECT auto_finish FROM calendar_sets WHERE branch_id=?',(bid,)).fetchone()
        auto=bool(previous['auto_finish']) if previous else not db.execute("SELECT name FROM calendar_branches WHERE id=?",(bid,)).fetchone()[0].startswith('Main 초기화 백업')
        if auto and (not first_day or not last_day):
            inferred_first,inferred_last=calendar_bounds(json.loads(db.execute('SELECT content FROM calendar_branches WHERE id=?',(bid,)).fetchone()[0]))
            first_day=first_day or inferred_first;last_day=last_day or inferred_last
        if first_day and last_day and first_day>last_day:raise ValueError('적용 종료일 확인')
        if auto and (date.fromisoformat(last_day)-date.fromisoformat(first_day)).days>3660:raise ValueError('자동 종료 세트의 적용 기간은 최대 3661일')
        db.execute('INSERT OR REPLACE INTO calendar_sets(branch_id,enabled,first_day,last_day,auto_finish) VALUES(?,?,?,?,?)',(bid,int(enabled),first_day,last_day,int(auto)))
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
        plan_ids={r['day']:{i.get('id') for i in json.loads(r['items'])} for r in db.execute('SELECT day,items FROM daily_plans WHERE day IN (?,?)',(day,(d-timedelta(days=1)).isoformat()))}
    signatures={(x['title'],x['start'],x['end'],bool(x.get('all_day'))) for x in base_rows}
    seen=set();rows=[]
    for meta,data in enabled:
        bid=meta['id'];lower=midnight(date.fromisoformat(meta['first_day'])) if meta['first_day'] else 0
        upper=midnight(date.fromisoformat(meta['last_day'])+timedelta(days=1)) if meta['last_day'] else 2**63-1
        def add(source,original,title,theme,start,end,**extra):
            owner=extra.get('plan_day',day)
            if original in (plan_ids.get(owner,set()) if source=='plan' else base_ids.get(source,set())) or (source,original,start) in seen:return
            if not extra.get('all_day') and (start<lower or start>=upper):return
            if not extra.get('all_day'):end=min(end,upper)
            signature=(title,start,end,bool(extra.get('all_day')))
            if signature in signatures:return
            seen.add((source,original,start));signatures.add(signature)
            rows.append(dict(source=source,id=set_uid(bid,source,original),title=title,theme=theme,start=start,end=end,set_id=bid,set_name=meta['name'],**extra))
        for b in data['blocks']:
            bound_first,bound_last=block_bounds(b)
            if lo>=bound_last or hi<=bound_first:continue
            if b['all_day']:
                if any(x<=d<x+timedelta(days=b['duration']//86400) for x in all_day_starts(b,d.year)):
                    add('block',b['id'],b['title'],b['theme'],lo,lo,all_day=True,lock=False,photo=False,dday=b['dday'],description=b.get('description',''),routine_group=b.get('routine_group',''))
            else:
                for start in store.block_starts(b,lo-b['duration']+1,hi):
                    add('block',b['id'],b['title'],b['theme'],start,min(start+b['duration'],bound_last),lock=b['lock'],photo=b['photo'],description=b.get('description',''),routine_group=b.get('routine_group',''))
        exceptions={(x['id'],x['day']) for x in data['class_exceptions']}
        for c in data['classes']:
            if c['first_date']<=day<=c['last_date'] and c['days']&(1<<d.weekday()):
                add('class',c['id'],c['title'],'공부 / 수업',lo+c['start_min']*60,lo+c['end_min']*60,professor=c['professor'],location=c['location'],memo=c['memo'],skipped=(c['id'],day) in exceptions)
        for p in data['plans']:
            owner=date.fromisoformat(p['day'])
            if owner not in (d,d-timedelta(days=1)):continue
            anchor=midnight(owner)
            for i in p['items']:
                if i['kind']=='free' or (owner!=d and (i['kind']!='normal' or i['end']<=1440)):continue
                add('plan',i['id'],i['title'],i.get('theme') or '하루 계획',anchor+i['start']*60,anchor+i['end']*60,plan_day=p['day'],all_day=i['kind']=='all_day',lock=i.get('lock',False),photo=i.get('photo',False),completed=i.get('completed',False),habit=i.get('habit',''),routine_group=i.get('routine_group',''),description=i.get('description',''))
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


def move_main_blocks(store,ids,name,description=''):
    description=description_text(description)
    if not isinstance(ids,list) or not 1<=len(ids)<=1000 or any(not isinstance(x,str) for x in ids) or len(set(ids))!=len(ids):raise ValueError('이동할 일정 선택')
    if not isinstance(name,str) or not name.strip() or len(name)>120:raise ValueError('세트 이름 확인')
    with store.db() as db:
        db.execute('BEGIN IMMEDIATE')
        if db.execute('SELECT COUNT(*) FROM calendar_branches').fetchone()[0]>=30:raise ValueError('세트 최대 30개')
        data=snapshot(store)
        selected=[x for x in data['blocks'] if x['id'] in ids]
        if len(selected)!=len(ids):raise ValueError('일정 변경됨 · 다시 선택하세요')
        data.update(blocks=selected,plans=[],classes=[],class_exceptions=[],description=description)
        content=json.dumps(data,ensure_ascii=False,separators=(',',':'))
        if len(content.encode())>5*1024*1024:raise ValueError('세트 파일 5MB 제한')
        bid=uuid.uuid4().hex
        summary=dict(description=description,blocks=len(selected),plans=0,classes=0,skipped=0,warnings=[],first_day=min(datetime.fromtimestamp(x['start_at'],KST).date().isoformat() for x in selected),format='json')
        db.execute('INSERT INTO calendar_branches(id,name,created,content,summary) VALUES(?,?,?,?,?)',(bid,name.strip(),int(time.time()),content,json.dumps(summary,ensure_ascii=False)))
        db.execute("INSERT INTO calendar_sets(branch_id,enabled,first_day,last_day,auto_finish) VALUES(?,1,'','',0)",(bid,))
        for x in selected:
            db.execute('DELETE FROM time_blocks WHERE id=?',(x['id'],))
            db.execute('DELETE FROM deliveries WHERE schedule_id=? AND ack IS NULL',('block:'+x['id'],))
    return dict(id=bid,name=name.strip(),enabled=True,**summary)


def replace_set(store,bid,fmt,content):
    branch_row(store,bid)
    normalized,summary=normalized_calendar(store,fmt,content)
    with store.db() as db:
        db.execute('BEGIN IMMEDIATE')
        row=db.execute('SELECT b.state,b.name,s.enabled,s.first_day,s.last_day,s.auto_finish FROM calendar_branches b JOIN calendar_sets s ON b.id=s.branch_id WHERE b.id=?',(bid,)).fetchone()
        if not row or row['state']!='pending':raise ValueError('교체할 수 없는 브랜치')
        # An active replacement keeps the selected set identity and activation window.
        if row['enabled'] and row['auto_finish'] and (summary['first_day']<row['first_day'] or summary['last_day']>row['last_day']):raise ValueError('새 파일이 적용 기간 밖입니다. 세트 기간을 먼저 조정하세요.')
        if not row['enabled'] and row['auto_finish']:
            db.execute('UPDATE calendar_sets SET first_day=?,last_day=? WHERE branch_id=?',(summary['first_day'],summary['last_day'],bid))
        db.execute('UPDATE calendar_branches SET content=?,summary=? WHERE id=?',(normalized,json.dumps(summary,ensure_ascii=False),bid))
        db.execute("DELETE FROM deliveries WHERE ack IS NULL AND schedule_id LIKE ?",('set:'+bid+':%',))
    return dict(id=bid,name=row['name'],enabled=bool(row['enabled']),set_first=row['first_day'] if row['enabled'] or not row['auto_finish'] else summary['first_day'],set_last=row['last_day'] if row['enabled'] or not row['auto_finish'] else summary['last_day'],**summary)

def finish_sets(store,now):
    today=datetime.fromtimestamp(now,KST).date().isoformat()
    with store.db() as db:
        ids=[r[0] for r in db.execute("SELECT branch_id FROM calendar_sets WHERE enabled=1 AND auto_finish=1 AND last_day<>'' AND last_day<?",(today,))]
    for bid in ids:
        # Finalization is atomic. A failure leaves the source branch intact for retry.
        finish_set(store,bid,today,now)

def finish_set(store,bid,today,now):
    with store.db() as db:
        db.execute('BEGIN IMMEDIATE')
        row=db.execute("""SELECT b.content,b.name,s.first_day,s.last_day FROM calendar_sets s JOIN calendar_branches b ON b.id=s.branch_id
            WHERE b.id=? AND b.state='pending' AND s.enabled=1 AND s.auto_finish=1 AND s.last_day<>'' AND s.last_day<?""",(bid,today)).fetchone()
        if not row:return
        data=json.loads(row['content'])
        first=date.fromisoformat(row['first_day']);last=date.fromisoformat(row['last_day'])
        # Bound all recurrence to the activation window, preserving per-occurrence completion keys.
        # IDs stay stable via range columns instead of materializing thousands of rows.
        for b in data['blocks']:
            if db.execute('SELECT 1 FROM time_blocks WHERE id=?',(b['id'],)).fetchone():continue
            keys=['id',*FIELDS]
            b=dict(b,range_first=max(first.isoformat(),b.get('range_first','')),range_last=min(last.isoformat(),b.get('range_last') or last.isoformat()))
            if b['range_first']>b['range_last']:continue
            vals=[b.get(k,'') if k in ('description','range_first','range_last','routine_group') else b.get(k,'{}' if k=='skip_starts' else 0) if k in ('skip_starts','repeat_until') else b[k] for k in keys]
            db.execute('INSERT INTO time_blocks('+','.join(keys)+') VALUES('+','.join('?' for _ in keys)+')',vals)
        for c in data['classes']:
            if db.execute('SELECT 1 FROM timetable WHERE id=?',(c['id'],)).fetchone():continue
            start=max(c['first_date'],first.isoformat());end=min(c['last_date'],last.isoformat())
            if end<start:continue
            c=dict(c,first_date=start,last_date=end)
            keys=list(c)
            db.execute('INSERT INTO timetable('+','.join(keys)+') VALUES('+','.join('?' for _ in keys)+')',[c[k] for k in keys])
            for x in data['class_exceptions']:
                if x['id']==c['id'] and start<=x['day']<=end:db.execute('INSERT OR IGNORE INTO class_exceptions(class_id,day,replacement_id) VALUES(?,?,?)',(x['id'],x['day'],x.get('replacement_id','')))
        # Same-date main plans are merged item by item, keeping existing IDs and options.
        # Preserve original plan IDs and review records.
        for p in data['plans']:
            day=p['day']
            if not first.isoformat()<=day<=last.isoformat():continue
            old=db.execute('SELECT * FROM daily_plans WHERE day=?',(day,)).fetchone()
            items=json.loads(old['items']) if old else []
            ids={i['id'] for i in items};sigs={(i['title'],i['start'],i['end'],i['kind']) for i in items}
            for i in p['items']:
                i=dict(i)
                if i['kind']=='normal':i['end']=min(i['end'],(last-date.fromisoformat(day)).days*1440+1440)
                if i['kind']=='normal' and i['end']<=i['start']:continue
                sig=(i['title'],i['start'],i['end'],i['kind'])
                if i['id'] in ids or sig in sigs:continue
                # Retain the full original plan, even if more than the editor's normal 40 items.
                items.append(dict({'description':''},**i));ids.add(i['id']);sigs.add(sig)
            items.sort(key=lambda i:(i['start'],i['end'],i['title']))
            db.execute('INSERT OR REPLACE INTO daily_plans VALUES(?,?,?,?)',(day,json.dumps(items,ensure_ascii=False),old['confirmed'] if old else int(p['confirmed']),now))
            if not old:db.execute('INSERT OR REPLACE INTO routine_settings VALUES(?,?)',('plan_exception:'+day,json.dumps(p.get('exception',''),ensure_ascii=False)))
        db.execute("DELETE FROM deliveries WHERE ack IS NULL AND schedule_id LIKE ?",('set:'+bid+':%',))
        db.execute('DELETE FROM calendar_sets WHERE branch_id=?',(bid,))
        db.execute('DELETE FROM calendar_branches WHERE id=?',(bid,))


def block_bounds(b):
    # sqlite.Row and dict both support keys(), but Row has no get().
    first=b['range_first'] if 'range_first' in b.keys() else ''
    last=b['range_last'] if 'range_last' in b.keys() else ''
    return (midnight(date.fromisoformat(first)) if first else 0,
            midnight(date.fromisoformat(last)+timedelta(days=1)) if last else 2**63-1)



def calendar_item(store, request):
    """Edit a single original item, never an occurrence copy or a whole imported file."""
    bid=request.get('branch','main'); source=request.get('source'); uid=request.get('id')
    owner=request.get('plan_day'); action=request.get('action','get')
    if source not in ('block','class','plan') or not isinstance(uid,str) or not uid:
        raise ValueError('일정 종류 및 ID 확인')
    if source=='plan':store.plan_date(owner)
    if action not in ('get','save','delete'):raise ValueError('일정 작업 확인')
    table={'block':'time_blocks','class':'timetable'}.get(source)
    group={'block':'blocks','class':'classes','plan':'plans'}[source]
    with store.db() as db:
        db.execute('BEGIN IMMEDIATE')
        if bid!='main':
            branch=db.execute("SELECT b.*,s.enabled,s.first_day,s.last_day,s.auto_finish FROM calendar_branches b LEFT JOIN calendar_sets s ON b.id=s.branch_id WHERE b.id=?",(bid,)).fetchone()
            if not branch or branch['state']!='pending':raise ValueError('병합 전 일정 세트만 수정할 수 있습니다. Main에서 수정하세요.')
            data=json.loads(branch['content'])
            if source=='plan':
                plan=next((p for p in data['plans'] if p['day']==owner),None)
                items=plan['items'] if plan else []
            else:items=data[group]
        elif source=='plan':
            row=db.execute('SELECT * FROM daily_plans WHERE day=?',(owner,)).fetchone()
            items=store.plan(owner)['items'] if row else []
        else:
            row=db.execute('SELECT * FROM '+table+' WHERE id=?',(uid,)).fetchone()
            items=[dict(row)] if row else []
            if source=='block' and items:
                for k in ('photo','all_day','dday','lunar_leap'):items[0][k]=bool(items[0][k])
                items[0]['lock']=None if items[0]['lock'] is None else bool(items[0]['lock'])
        old=next((x for x in items if x['id']==uid),None)
        if old is None:raise ValueError('일정이 변경되었습니다. 새로고침하세요.')
        revision=hashlib.sha256(json.dumps(old,sort_keys=True,ensure_ascii=False).encode()).hexdigest()
        if action=='get':return dict(item=old,revision=revision,source=source,plan_day=owner,routine_groups=life.options(store) if source!='class' else [])
        if request.get('revision')!=revision:raise ValueError('다른 곳에서 수정된 일정입니다. 다시 열어 주세요.')
        if action=='save':
            changes=request.get('changes')
            allowed={'block':{'title','theme','description','start_at','duration','routine_group'},'class':{'title','theme','memo','first_date','last_date','start_min','end_min'},'plan':{'title','theme','description','start','end','routine_group'}}[source]
            if not isinstance(changes,dict) or set(changes)-allowed:raise ValueError('수정 항목 확인')
            new=dict(old,**changes)
            if source=='block' and recurrence.skipped(old) and new['start_at']!=old['start_at']:
                raise ValueError('회차 예외를 먼저 취소한 후 반복 시작을 수정하세요.')
            if source=='class' and bid=='main' and any(new[k]!=old[k] for k in ('first_date','last_date','start_min')) and db.execute("SELECT 1 FROM class_exceptions WHERE class_id=? AND replacement_id<>''",(uid,)).fetchone():
                raise ValueError('수정된 회차 예외를 먼저 취소하세요.')
            # Reuse the existing validators without mutating the live store.
            with tempfile.TemporaryDirectory() as td:
                scratch=type(store)(Path(td)/'edit.sqlite3')
                if source=='block':
                    key=scratch.save_block(**{k:new[k] for k in FIELDS if k in new})
                    with scratch.db() as tmp:clean=dict(tmp.execute('SELECT * FROM time_blocks WHERE id=?',(key,)).fetchone())
                    for k in ('photo','all_day','dday','lunar_leap'):clean[k]=bool(clean[k])
                    clean['lock']=None if new.get('lock') is None else bool(clean['lock'])
                elif source=='class':
                    key=scratch.save_class(**{k:v for k,v in new.items() if k!='id'})
                    clean=scratch.classes()[0]
                else:
                    scratch.save_plan(owner,[new],False)
                    clean=scratch.plan(owner)['items'][0]
                clean['id']=uid
            items[items.index(old)]=clean
        else:
            if bid=='main' and ((source=='block' and any(recurrence.skipped(old).values())) or (source=='class' and db.execute("SELECT 1 FROM class_exceptions WHERE class_id=? AND replacement_id<>''",(uid,)).fetchone())):
                raise ValueError('수정된 회차 예외를 먼저 취소하세요.')
            items.remove(old)
        if bid!='main':
            if source=='class' and action=='delete':
                data['class_exceptions']=[x for x in data['class_exceptions'] if x['id']!=uid]
            if source=='class' and action=='save':
                data['class_exceptions']=[x for x in data['class_exceptions'] if x['id']!=uid or clean['first_date']<=x['day']<=clean['last_date']]
            if source=='plan':
                plan['confirmed']=False
                if not items:data['plans'].remove(plan)
            summary=json.loads(branch['summary'])
            summary.update(blocks=len(data['blocks']),plans=len(data['plans']),classes=len(data['classes']))
            if data['blocks'] or data['plans'] or data['classes']:
                first,last=calendar_bounds(data)
                summary.update(first_day=first,last_day=last)
                if branch['auto_finish']:
                    if branch['enabled'] and (first<branch['first_day'] or last>branch['last_day']):
                        # Only expand an active window; never shorten it or hide other entries.
                        first=min(first,branch['first_day']);last=max(last,branch['last_day'])
                    elif branch['enabled']:first,last=branch['first_day'],branch['last_day']
                    if (date.fromisoformat(last)-date.fromisoformat(first)).days>3660:raise ValueError('적용 기간은 최대 3661일')
                    db.execute('UPDATE calendar_sets SET first_day=?,last_day=? WHERE branch_id=?',(first,last,bid))
            else:
                db.execute('UPDATE calendar_sets SET enabled=0 WHERE branch_id=?',(bid,))
            content=json.dumps(data,ensure_ascii=False,separators=(',',':'))
            if len(content.encode())>5*1024*1024:raise ValueError('일정 세트 파일 5MB 제한')
            db.execute('UPDATE calendar_branches SET content=?,summary=? WHERE id=?',(content,json.dumps(summary,ensure_ascii=False),bid))
            sid='set:'+bid+':'+source+':'+uid
        elif source=='plan':
            # Re-confirm the day after editing its coverage or deleting an item.
            items.sort(key=lambda x:(x['start'],x['end'],x['title']))
            db.execute('UPDATE daily_plans SET items=?,confirmed=0,updated=? WHERE day=?',(json.dumps(items,ensure_ascii=False),int(time.time()),owner))
            sid='plan:'+uid
        else:
            if action=='delete':db.execute('DELETE FROM '+table+' WHERE id=?',(uid,))
            else:
                keys=[k for k in clean if k!='id']
                db.execute('UPDATE '+table+' SET '+','.join(k+'=?' for k in keys)+' WHERE id=?',(*[clean[k] for k in keys],uid))
            if source=='class':
                if action=='delete':db.execute('DELETE FROM class_exceptions WHERE class_id=?',(uid,))
                else:db.execute('DELETE FROM class_exceptions WHERE class_id=? AND (day<? OR day>?)',(uid,clean['first_date'],clean['last_date']))
            sid=source+':'+uid
        db.execute('DELETE FROM deliveries WHERE schedule_id=? AND ack IS NULL',(sid,))
    return dict(ok=True)
