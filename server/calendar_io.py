"""Schedule interchange. JSON is authoritative; ICS uses standard Gregorian dates.
No credentials, photos, or review archive are included. Import merges, never deletes.
"""
import base64, hashlib, json, re, tempfile, time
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
def import_calendar(store,fmt,content):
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
        return dict(**counts,skipped=len(skipped),warnings=skipped[:10])
