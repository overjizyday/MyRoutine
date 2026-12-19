"""Non-destructive planning helpers. Preview never writes a schedule."""
import json
import re
import time
import uuid
from datetime import timedelta

MAX_TEMPLATES = 30
MAX_ITEMS = 1000
MAX_CONFLICTS = 100
CLOCK = re.compile(r'^(\d{1,2}):(\d{2})$')
LINE = re.compile(r'^(\d{1,2}:\d{2})\s*[-~–]\s*(\d{1,2}:\d{2})\s+(.+)$')

def minutes(value, end=False):
    match = CLOCK.fullmatch(value)
    if not match:
        raise ValueError('HH:MM 형식 확인')
    h,m = map(int, match.groups())
    if end and h == 24 and m == 0:
        return 1440
    if not 0 <= h < 24 or not 0 <= m < 60:
        raise ValueError('시각 범위 확인')
    return h*60+m

def parse_text(text):
    if not isinstance(text,str) or len(text)>100000:
        raise ValueError('일괄 입력 최대 100,000자')
    items=[]
    for n,line in enumerate(text.splitlines(),1):
        line=line.strip()
        if not line:
            continue
        try:
            if line.startswith('종일 '):
                items.append(dict(title=line[3:].strip(),kind='all_day'))
            else:
                match=LINE.fullmatch(line)
                if not match:
                    raise ValueError('HH:MM-HH:MM 제목 형식')
                a,b,title=match.groups()
                start,end=minutes(a),minutes(b,True)
                if start == end:
                    raise ValueError('시작과 종료가 같습니다 (24시간은 00:00-24:00)')
                if end<start:
                    end+=1440
                items.append(dict(title=title, start=start,end=end))
        except ValueError as e:
            raise ValueError(f'{n}번째 줄: {e}') from e
    if not items:
        raise ValueError('입력할 일정이 없습니다')
    return items

def clone(items):
    # New schedule occurrence identities, never inherit completion/evidence.
    return [dict({k:v for k,v in x.items() if k not in ('id','completed')},id=uuid.uuid4().hex,completed=False) for x in items]

def templates(store):
    with store.db() as db:
        return [dict(id=r['id'],name=r['name'],count=len(json.loads(r['items']))) for r in db.execute('SELECT * FROM plan_templates ORDER BY created,id')]

def change_template(store, data):
    action=data.get('action','save')
    if action=='save':
        name=data.get('name')
        if not isinstance(name,str) or not name.strip() or len(name.strip())>60:
            raise ValueError('템플릿 이름 1~60자')
        clean=store.clean_plan_items(clone(store.clean_plan_items(data.get('items'))))
        if not clean: raise ValueError('템플릿 일정이 없습니다')
        content=json.dumps(clean,ensure_ascii=False,separators=(',',':'))
        if len(content.encode())>5*1024*1024: raise ValueError('템플릿 최대 5MB')
        with store.db() as db:
            db.execute('BEGIN IMMEDIATE')
            if db.execute('SELECT COUNT(*) FROM plan_templates').fetchone()[0]>=MAX_TEMPLATES:
                raise ValueError('템플릿 최대 30개')
            if db.execute('SELECT 1 FROM plan_templates WHERE name=?',(name.strip(),)).fetchone():
                raise ValueError('같은 이름의 템플릿이 있습니다')
            db.execute('INSERT INTO plan_templates VALUES(?,?,?,?)',(uuid.uuid4().hex,name.strip(),content,int(time.time())))
    elif action=='delete':
        with store.db() as db:
            if not isinstance(data.get('id'),str) or not db.execute('DELETE FROM plan_templates WHERE id=?',(data['id'],)).rowcount:
                raise ValueError('존재하지 않는 템플릿')
    else: raise ValueError('템플릿 작업 확인')
    return dict(templates=templates(store))

def template_items(store,uid):
    if not isinstance(uid,str): raise ValueError('템플릿 선택 필요')
    with store.db() as db:
        r=db.execute('SELECT items FROM plan_templates WHERE id=?',(uid,)).fetchone()
    if not r: raise ValueError('템플릿이 삭제되었습니다')
    return json.loads(r[0])

def fixed_events(store, day, include_next=False):
    # Exclude the persisted Main plan for the edited day (local draft replaces it).
    # Other days' overnight plans, regular blocks/classes and active sets stay authoritative.
    d=store.plan_date(day)
    from datetime import datetime, timezone
    anchor=int(datetime.combine(d,datetime.min.time(),timezone(timedelta(hours=9))).timestamp())
    seen=set()
    rows=[]
    dates=[day]
    if include_next and d.isoformat()<'2101-01-01':
        dates.append((d+timedelta(days=1)).isoformat())
    for q in dates:
        for r in store.agenda(q,True)['items']:
            if r['source']=='plan' and not r.get('set_id') and r.get('plan_day')==day:
                continue
            if r.get('skipped') or r.get('all_day') or r['source'] not in ('plan','block','class') or r['end']<=r['start']:
                continue
            k=(r['source'],r['id'],r['start'],r['end'])
            if k in seen: continue
            seen.add(k)
            start=(r['start']-anchor)//60
            end=(r['end']-anchor+59)//60
            if start>=2880 or end<=0: continue
            rows.append(dict(title=r['title'],start=max(0,start),end=min(2880,end),kind='normal',source=r['source'],id=r['id']))
    return sorted(rows,key=lambda r:(r['start'],r['end'],r['title']))

def signature(item):
    return (item['title'].strip(),item['kind'],item['start'],item['end'])

def conflicts(items,fixed):
    # Check draft/draft and draft/fixed (not fixed/fixed). Half-open intervals.
    timed=[(x,False) for x in items if x['kind']=='normal']+[(x,True) for x in fixed]
    timed.sort(key=lambda pair:pair[0]['start'])
    active=[]; result=[]; count=0
    for row,is_fixed in timed:
        active=[(x,f) for x,f in active if x['end']>row['start']]
        for x,f in active:
            if f and is_fixed: continue
            count+=1
            if len(result)<MAX_CONFLICTS:
                result.append(dict(first=x['title'],second=row['title'],start=max(x['start'],row['start']),end=min(x['end'],row['end']),fixed=f or is_fixed))
        active.append((row,is_fixed))
    return result,count

def preview(store,data):
    day=data.get('day')
    store.plan_date(day)
    current=store.clean_plan_items(data.get('items',[]))
    mode=data.get('mode','check')
    rejected=[]
    if mode=='copy':
        source=data.get('source_day')
        store.plan_date(source)
        if source==day: raise ValueError('현재 날짜와 다른 원본 날짜를 선택하세요')
        candidates=clone(store.plan(source)['items'])
    elif mode=='template':
        candidates=clone(template_items(store,data.get('id')))
    elif mode=='text':
        candidates=clone(store.clean_plan_items(parse_text(data.get('text'))))
    elif mode=='suggest':
        suggested=store.draft_suggestions(day,current)
        candidates=suggested['items']; rejected=suggested['conflicts']
    elif mode=='check':
        candidates=[]
    else:
        raise ValueError('초안 작업 확인')
    candidates=store.clean_plan_items(candidates)
    fixed=fixed_events(store,day,any(x['end']>1440 for x in current+candidates))
    signatures={signature(x) for x in current+fixed}
    additions=[]
    duplicates=[]
    for x in candidates:
        sig=signature(x)
        if sig in signatures:
            duplicates.append(x['title']);continue
        signatures.add(sig);additions.append(x)
    if len(current)+len(additions)>MAX_ITEMS:
        raise ValueError('하루 계획 최대 1000개')
    all_items=current+additions
    overlaps,count=conflicts(all_items,fixed)
    coverage,gaps=store.plan_coverage(day,all_items)
    return dict(items=additions,duplicates=duplicates,rejected=rejected,conflicts=overlaps,conflict_count=count,
                fixed=[r for r in fixed if r['start']<1440],coverage=coverage,gaps=gaps)
