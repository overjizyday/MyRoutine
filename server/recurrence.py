"""Occurrence-specific edits. A changed occurrence is a linked, independent event;
the original anchor remains suppressed, and older occurrence keys remain unchanged."""
import hashlib
import json
import re
import uuid
from datetime import datetime, timedelta, timezone
KST=timezone(timedelta(hours=9))

def skipped(b):
    return json.loads(b['skip_starts']) if 'skip_starts' in b.keys() else {}

def cutoff(b):
    return b['repeat_until'] if 'repeat_until' in b.keys() else 0

def allowed(b,at):
    return (not cutoff(b) or at<cutoff(b)) and str(at) not in skipped(b)

def normalize(exceptions,end,repeat,all_day):
    if isinstance(exceptions,str):
        try:exceptions=json.loads(exceptions)
        except ValueError:raise ValueError('반복 예외 형식 확인')
    if not isinstance(exceptions,dict) or len(exceptions)>5000 or any(not isinstance(k,str) or not k.isdigit() or len(k)>10 or not 0<=int(k)<=4102444800 or not isinstance(v,str) or (v and not re.fullmatch('[A-Za-z0-9]{1,64}',v)) for k,v in exceptions.items()):
        raise ValueError('반복 예외 형식 확인')
    if type(end) is not int or not 0<=end<=4102444800:raise ValueError('반복 종료 시각 확인')
    if (exceptions or end) and (all_day or repeat not in ('daily','weekly','weekdays')):raise ValueError('시간 반복 일정만 회차별 수정 가능')
    return json.dumps(exceptions,sort_keys=True,separators=(',',':')),end

def recorded(db,source,uid,at,future=False):
    prefix=source+':'+uid+':'
    op='>=' if future else '='
    return any(db.execute('SELECT 1 FROM '+table+' WHERE substr(key,1,?)=? AND CAST(substr(key,?) AS INTEGER) '+op+' ? LIMIT 1',(len(prefix),prefix,len(prefix)+1,at)).fetchone() for table in ('occurrence_completions','occurrence_outcomes'))

def insert(db,table,row):
    keys=list(row)
    db.execute('INSERT INTO '+table+'('+','.join(keys)+') VALUES('+','.join('?' for _ in keys)+')',[row[k] for k in keys])

def change(store,request):
    from_day=lambda at:datetime.fromtimestamp(at,KST).date().isoformat()
    source=request.get('source');uid=request.get('id');at=request.get('start');action=request.get('action','get');scope=request.get('scope','one')
    if request.get('branch','main')!='main' or source not in ('block','class') or not isinstance(uid,str) or type(at) is not int or not 0<=at<=4102444800 or action not in ('get','save','skip','restore') or scope not in ('one','future'):
        raise ValueError('회차 및 수정 범위 확인')
    table='time_blocks' if source=='block' else 'timetable'
    day=from_day(at);d=datetime.fromtimestamp(at,KST)
    with store.db() as db:
        db.execute('BEGIN IMMEDIATE')
        row=db.execute('SELECT * FROM '+table+' WHERE id=?',(uid,)).fetchone()
        if not row:raise ValueError('일정이 변경되었습니다. 새로고침하세요.')
        old=dict(row)
        if source=='block':
            if row['all_day'] or row['repeat']=='once' or at not in store.block_starts(row,at,at+1,include_skipped=True):raise ValueError('시간 반복 회차가 아닙니다.')
            ex=skipped(row);replacement=ex.get(str(at));end=at+row['duration'];note=row['description']
            future_ex=any(int(k)>=at for k in ex)
        else:
            if not row['first_date']<=day<=row['last_date'] or not row['days']&(1<<d.weekday()) or d.hour*3600+d.minute*60+d.second!=row['start_min']*60:raise ValueError('수업 회차가 아닙니다.')
            ex=db.execute('SELECT * FROM class_exceptions WHERE class_id=? AND day=?',(uid,day)).fetchone()
            replacement=ex['replacement_id'] if ex else None;end=at+(row['end_min']-row['start_min'])*60;note=row['memo']
            future_ex=bool(db.execute('SELECT 1 FROM class_exceptions WHERE class_id=? AND day>=?',(uid,day)).fetchone())
        original_recorded=recorded(db,source,uid,at)
        revision=hashlib.sha256(json.dumps([old,replacement,original_recorded,future_ex],sort_keys=True,ensure_ascii=False).encode()).hexdigest()
        if action=='get':
            return dict(revision=revision,skipped=replacement is not None,changed=bool(replacement),recorded=original_recorded,item=dict(title=row['title'],theme=row['theme'],start=at,end=end,note=note))
        if request.get('revision')!=revision:raise ValueError('다른 곳에서 수정된 회차입니다. 다시 열어 주세요.')
        if original_recorded or scope=='future' and recorded(db,source,uid,at,True):raise ValueError('완료 또는 수행 기록이 있는 회차는 변경할 수 없습니다.')
        if scope=='future' and (action!='save' or future_ex):raise ValueError('이후 회차의 예외를 먼저 취소한 후 일괄 수정하세요.')
        if action=='restore':
            if replacement is None:raise ValueError('취소할 예외가 없습니다.')
            if replacement:
                linked=db.execute('SELECT * FROM '+table+' WHERE id=?',(replacement,)).fetchone()
                if replacement==uid or linked and (linked['repeat']!='once' if source=='block' else linked['first_date']!=linked['last_date']):
                    raise ValueError('변경 회차가 별도의 반복 일정으로 바뀌었습니다. 먼저 원래 상태로 수정하세요.')
                if recorded(db,source,replacement,0,True):raise ValueError('변경한 회차에 완료·수행 기록이 있어 되돌릴 수 없습니다.')
                db.execute('DELETE FROM '+table+' WHERE id=?',(replacement,))
                db.execute('DELETE FROM deliveries WHERE schedule_id=? AND ack IS NULL',(source+':'+replacement,))
            if source=='block':
                del ex[str(at)]
                db.execute('UPDATE time_blocks SET skip_starts=? WHERE id=?',(json.dumps(ex,separators=(',',':')),uid))
            else:db.execute('DELETE FROM class_exceptions WHERE class_id=? AND day=?',(uid,day))
            return dict(ok=True)
        if replacement is not None:raise ValueError('기존 예외를 먼저 취소하세요.')
        new_id=''
        if action=='save':
            changes=request.get('changes')
            if not isinstance(changes,dict) or set(changes)!={'title','theme','start','end','note'}:raise ValueError('회차 수정 항목 확인')
            title,theme,start,finish,note=(changes[k] for k in ('title','theme','start','end','note'))
            if not isinstance(title,str) or not 1<=len(title.strip())<=100 or not isinstance(theme,str) or not 1<=len(theme.strip())<=40 or not isinstance(note,str) or len(note)>(20000 if source=='block' else 1000) or type(start) is not int or type(finish) is not int or not 0<=start<finish<=4102444800 or not 60<=finish-start<=86400:raise ValueError('제목, 테마, 시작/종료 시간 확인')
            try:note.encode('utf-8')
            except UnicodeEncodeError:raise ValueError('메모 문자 확인')
            if scope=='future' and from_day(start)<day:raise ValueError('이후 회차는 선택한 날짜보다 이전으로 옮길 수 없습니다.')
            new_id=uuid.uuid4().hex
            new=dict(old,id=new_id,title=title.strip(),theme=theme.strip())
            if source=='block':
                new.update(start_at=start,duration=finish-start,description=note,skip_starts='{}',repeat_until=0)
                if scope=='one':new.update(repeat='once',range_first='',range_last='')
                else:
                    if new['repeat']=='weekdays' and datetime.fromtimestamp(start,KST).weekday()>=5:raise ValueError('평일 반복은 평일에 시작해야 합니다.')
                    new['range_first']=max(new['range_first'],day)
                    if new['range_last'] and from_day(start)>new['range_last']:raise ValueError('반복 적용 기간을 벗어났습니다.')
                    new['repeat_until']=cutoff(old)
                    if new['repeat_until'] and start>=new['repeat_until']:raise ValueError('기존 반복 종료 시각을 벗어났습니다.')
                    db.execute('UPDATE time_blocks SET repeat_until=? WHERE id=?',(at,uid))
            else:
                a=datetime.fromtimestamp(start,KST);b=datetime.fromtimestamp(finish,KST)
                if a.date()!=b.date() or a.second or b.second:raise ValueError('수업은 같은 날 분 단위 시작/종료만 지원합니다.')
                new.update(first_date=from_day(start),start_min=a.hour*60+a.minute,end_min=b.hour*60+b.minute,memo=note)
                if scope=='one':new.update(last_date=from_day(start),days=1<<a.weekday())
                else:
                    if from_day(start)!=day:raise ValueError('이후 수업 수정은 선택한 날짜의 시각만 변경할 수 있습니다.')
                    if day==old['first_date']:
                        # No earlier dates: update this series in place.
                        db.execute('UPDATE timetable SET title=?,theme=?,start_min=?,end_min=?,memo=? WHERE id=?',(new['title'],new['theme'],new['start_min'],new['end_min'],note,uid))
                        db.execute('DELETE FROM deliveries WHERE schedule_id=? AND ack IS NULL AND due>=?',(source+':'+uid,at))
                        return dict(ok=True)
                    db.execute('UPDATE timetable SET last_date=? WHERE id=?',((d.date()-timedelta(days=1)).isoformat(),uid))
            insert(db,table,new)
        if scope=='one':
            if source=='block':
                ex[str(at)]=new_id
                recurrence_json,_=normalize(ex,cutoff(old),old['repeat'],bool(old['all_day']))
                db.execute('UPDATE time_blocks SET skip_starts=? WHERE id=?',(recurrence_json,uid))
            else:db.execute('INSERT INTO class_exceptions(class_id,day,replacement_id) VALUES(?,?,?)',(uid,day,new_id))
        db.execute('DELETE FROM deliveries WHERE schedule_id=? AND ack IS NULL AND due'+('>=?' if scope=='future' else '=?'),(source+':'+uid,at))
        return dict(ok=True,replacement_id=new_id)

def ensure_current(store,db,row):
    source=row['source'];uid=row['id'];at=row['start']
    if row.get('set_id') or source not in ('block','class'):return
    if source=='block':
        old=db.execute('SELECT * FROM time_blocks WHERE id=?',(uid,)).fetchone()
        if not old or at not in store.block_starts(old,at,at+1):raise ValueError('일정 회차가 변경되었습니다. 새로고침하세요.')
    else:
        old=db.execute('SELECT * FROM timetable WHERE id=?',(uid,)).fetchone()
        d=datetime.fromtimestamp(at,KST);day=d.date().isoformat()
        if not old or not old['first_date']<=day<=old['last_date'] or not old['days']&(1<<d.weekday()) or d.hour*60+d.minute!=old['start_min'] or db.execute('SELECT 1 FROM class_exceptions WHERE class_id=? AND day=?',(uid,day)).fetchone():
            raise ValueError('수업 회차가 변경되었습니다. 새로고침하세요.')
