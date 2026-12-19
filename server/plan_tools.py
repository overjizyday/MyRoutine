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
            rows.append(dict(title=r['title'],start=max(0,start),end=min(2880,end),kind='normal',source=r['source'],id=r['id'],plan_day=r.get('plan_day','')))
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
    rejected=[]; notes=[]
    if mode=='copy':
        source=data.get('source_day')
        store.plan_date(source)
        if source==day: raise ValueError('현재 날짜와 다른 원본 날짜를 선택하세요')
        candidates=clone(store.plan(source)['items'])
    elif mode=='template':
        candidates=clone(template_items(store,data.get('id')))
    elif mode=='text':
        candidates=clone(store.clean_plan_items(parse_text(data.get('text'))))
    elif mode=='natural':
        parsed,notes=parse_natural(data.get('text'),day,data.get('default_duration',60))
        candidates=clone(store.clean_plan_items(parsed))
    elif mode=='suggest':
        suggested=store.draft_suggestions(day,current)
        candidates=suggested['items']; rejected=suggested['conflicts']
    elif mode=='check':
        candidates=[]
    else:
        raise ValueError('초안 작업 확인')
    candidates=store.clean_plan_items(candidates)
    buffer=data.get('buffer_minutes',0)
    if type(buffer) is not int or not 0<=buffer<=180:raise ValueError('이동 여유 0~180분')
    fixed=fixed_events(store,day,any(x['end']+buffer>1440 for x in current+candidates))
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
    travel,travel_count=travel_warnings(all_items,fixed,data.get('buffer_minutes',0))
    coverage,gaps=store.plan_coverage(day,all_items)
    return dict(items=additions,duplicates=duplicates,rejected=rejected,conflicts=overlaps,conflict_count=count,
                fixed=[r for r in fixed if r['start']<1440],coverage=coverage,gaps=gaps,notes=notes,travel=travel,travel_count=travel_count)

# Korean quick entry deliberately uses a bounded grammar, not implicit date guessing.
NAT_TIME = re.compile(r'(?:(오전|오후)\s*)?(?:(\d{1,2}):(\d{2})|(\d{1,2})\s*시(?:\s*(\d{1,2})\s*분)?)')
DATE_PREFIX = re.compile(r'^(오늘|내일|모레|\d{4}-\d{2}-\d{2})\s+')
DURATION = re.compile(r'\s*\((\d{1,4})\s*분\)\s*$')

def natural_clock(match, previous=None, end=False):
    meridiem,h,m,kh,km=match.groups()
    hour=int(h if h is not None else kh); minute=int(m or km or 0)
    if not 0<=minute<60:raise ValueError('분 범위 확인')
    inferred=False
    if meridiem:
        if not 1<=hour<=12:raise ValueError('오전/오후는 1~12시')
        hour=hour%12+(12 if meridiem=='오후' else 0)
    elif hour==24 and minute==0 and end:return 1440,False
    elif not 0<=hour<24:raise ValueError('시각 범위 확인')
    # In a chronological Korean list, "9시, 12시, 3시" is commonly afternoon.
    # Only infer for Korean hour words (never explicit HH:MM), and show the inference.
    elif kh is not None and 1<=hour<12 and previous is not None and hour*60+minute<previous<=hour*60+minute+720:
        hour+=12;inferred=True
    return hour*60+minute,inferred

def parse_natural(text,day,default_duration=60,today=None):
    from datetime import date,datetime,timezone
    if not isinstance(text,str) or len(text)>100000:raise ValueError('빠른 입력 최대 100,000자')
    if type(default_duration) is not int or not 1<=default_duration<=1440:raise ValueError('기본 일정 길이 1~1440분')
    chosen=date.fromisoformat(day)
    now=today or datetime.now(timezone(timedelta(hours=9))).date()
    items=[];notes=[];previous=None
    for index,raw in enumerate(re.split(r'[,，;；\n]+',text),1):
        part=raw.strip()
        if not part:continue
        try:
            prefix=DATE_PREFIX.match(part)
            if prefix:
                word=prefix.group(1); target=now+timedelta(days={'오늘':0,'내일':1,'모레':2}[word]) if word in ('오늘','내일','모레') else date.fromisoformat(word)
                if target!=chosen:raise ValueError(f'입력 날짜 {target}와 선택 날짜 {chosen}가 다릅니다. 날짜를 먼저 변경하세요')
                part=part[prefix.end():].strip()
            if part.startswith('종일 '):
                title=part[3:].strip()
                if not title:raise ValueError('제목 필요')
                items.append(dict(title=title,kind='all_day'));continue
            match=NAT_TIME.match(part)
            if not match:raise ValueError('시각으로 시작하세요 (예: 오전 9시 수업)')
            start,inferred=natural_clock(match,previous)
            rest=part[match.end():].strip()
            sep=re.match(r'^([-~–～]|부터)\s*',rest)
            if sep:
                finish=NAT_TIME.match(rest,sep.end())
                if not finish:raise ValueError('종료 시각 확인')
                end,inferred_end=natural_clock(finish,start,True)
                rest=rest[finish.end():].strip()
                if rest.startswith('까지'):rest=rest[2:].strip()
                if end==start:raise ValueError('시작과 종료 시각이 같습니다')
                if end<start:end+=1440
                if inferred_end:notes.append(f'{index}번째 일정 종료 시각은 오후로 해석')
                if DURATION.search(rest):raise ValueError('종료 시각과 소요 시간 중 하나만 입력')
            else:
                duration=DURATION.search(rest)
                length=int(duration.group(1)) if duration else default_duration
                if not 1<=length<=1440:raise ValueError('일정 길이 1~1440분')
                if duration:rest=rest[:duration.start()].strip()
                else:notes.append(f'{index}번째 일정 기본 {default_duration}분 적용')
                end=start+length
            if not rest:raise ValueError('일정 제목 필요')
            if inferred:notes.append(f'{index}번째 일정 시작 시각은 오후로 해석')
            elif match.group(1) is None and match.group(4) is not None and 1<=int(match.group(4))<=12:
                notes.append(f"{index}번째 일정 시작 시각은 {'오전' if start<720 else '정오'}으로 해석")
            items.append(dict(title=rest,start=start,end=end));previous=start
        except ValueError as e:raise ValueError(f'{index}번째 일정: {e}') from e
    if not items:raise ValueError('입력할 일정이 없습니다')
    return items,notes

def travel_warnings(items,fixed,buffer):
    if type(buffer) is not int or not 0<=buffer<=180:raise ValueError('이동 여유 0~180분')
    if not buffer:return [],0
    # Examine all pairs separated by less than buffer, but omit fixed/fixed and overlaps.
    timed=sorted([(x,False) for x in items if x['kind']=='normal']+[(x,True) for x in fixed],key=lambda p:p[0]['start'])
    active=[];out=[];count=0
    for r,is_fixed in timed:
        active=[(x,f) for x,f in active if x['end']+buffer>r['start']]
        for x,f in active:
            gap=r['start']-x['end']
            if gap<0 or f and is_fixed:continue
            count+=1
            if len(out)<MAX_CONFLICTS:out.append(dict(first=x['title'],second=r['title'],gap=gap,required=buffer,first_end=x['end'],second_start=r['start'],fixed=f or is_fixed))
        active.append((r,is_fixed))
    return out,count

class PlanTransferConflict(ValueError):pass

def transfer(store,data):
    """Preview or atomically copy/move saved selected plan rows between dates."""
    day,target=data.get('day'),data.get('target_day')
    store.plan_date(day);store.plan_date(target)
    if day==target:raise ValueError('다른 날짜를 선택하세요')
    move=data.get('move',False)
    if type(move) is not bool:raise ValueError('이동/복사 확인')
    ids=data.get('ids')
    if not isinstance(ids,list) or not ids or len(ids)>MAX_ITEMS or any(not isinstance(x,str) or not x for x in ids) or len(set(ids))!=len(ids):raise ValueError('선택 일정 확인')
    source,dest=store.plan(day),store.plan(target)
    if data.get('revision')!=source['revision']:raise PlanTransferConflict('원본 날짜가 변경되었습니다. 다시 불러오세요.')
    selected=[r for r in source['items'] if r['id'] in ids]
    if len(selected)!=len(ids):raise ValueError('저장된 일정만 날짜 이동/복사할 수 있습니다')
    if move and any(r.get('completed') for r in selected):raise ValueError('완료된 일정은 이동할 수 없습니다. 복사를 이용하세요.')
    candidates=store.clean_plan_items(clone(selected))
    buffer=data.get('buffer_minutes',0)
    if type(buffer) is not int or not 0<=buffer<=180:raise ValueError('이동 여유 0~180분')
    fixed=fixed_events(store,target,any(x['end']+buffer>1440 for x in dest['items']+candidates))
    if move:fixed=[r for r in fixed if not (r.get('plan_day')==day and r['id'] in ids and r['source']=='plan')]
    signatures={signature(x) for x in dest['items']+fixed}
    additions=[];duplicates=[]
    for x in candidates:
        sig=signature(x)
        if sig in signatures:duplicates.append(x['title']);continue
        additions.append(x);signatures.add(sig)
    if move and duplicates:raise ValueError('대상 날짜에 같은 일정이 있습니다. 원본 삭제 방지를 위해 이동하지 않았습니다: '+', '.join(duplicates[:10]))
    clean=store.clean_plan_items(dest['items']+additions,{r['id']:r for r in dest['items']})
    overlap,count=conflicts(clean,fixed)
    travel,travel_count=travel_warnings(clean,fixed,data.get('buffer_minutes',0))
    result=dict(items=additions,duplicates=duplicates,conflicts=overlap,conflict_count=count,travel=travel,travel_count=travel_count,
                target_revision=dest['revision'],target_day=target,move=move)
    if data.get('action','preview')=='preview':return result
    if data.get('action')!='apply':raise ValueError('날짜 이동 작업 확인')
    if data.get('target_revision')!=dest['revision']:raise PlanTransferConflict('대상 날짜가 변경되었습니다. 다시 미리보세요.')
    if not additions:return dict(ok=True,count=0,target=dest)
    if (count or travel_count) and data.get('accept_conflicts') is not True:raise ValueError('충돌/이동 여유를 확인하고 다시 적용하세요')
    remaining=store.clean_plan_items([r for r in source['items'] if r['id'] not in ids],{r['id']:r for r in source['items']})
    with store.db() as db:
        db.execute('BEGIN IMMEDIATE')
        if store.plan_snapshot(db,day)[3]!=source['revision'] or store.plan_snapshot(db,target)[3]!=dest['revision']:
            raise PlanTransferConflict('계획이 변경되었습니다. 다시 미리보세요.')
        # Both dates become drafts after material changes. Existing exceptions and history stay.
        now=int(time.time())
        for d,rows in [(target,clean)]+([(day,remaining)] if move else []):
            db.execute('INSERT INTO daily_plans VALUES(?,?,0,?) ON CONFLICT(day) DO UPDATE SET items=excluded.items,confirmed=0,updated=excluded.updated',(d,json.dumps(rows,ensure_ascii=False),now))
    return dict(ok=True,count=len(additions),target=store.plan(target))
