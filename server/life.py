"""Independent task and routine records; schedule completion is not checklist completion."""
import json
import uuid
from collections import defaultdict
from bisect import bisect_right
from datetime import date, timedelta, datetime, timezone

GROUPS = [
    ('care','세면',[('washam','아침 세안',1),('brusham','아침 양치',1),('washpm','저녁 세안',1),('brushpm','저녁 양치',1),('shower','샤워',1),('shave','면도',3),('nails','손톱 관리',7),('toenails','발톱 관리',14),('moisturize','보습제 바르기',1)]),
    ('exercise','운동',[('stretch','스트레칭',1),('strength','근력 운동',3),('cardio','유산소 운동',3)])
]

def group_id(value):
    if not isinstance(value,str) or len(value)>64 or (value and not value.isalnum()):
        raise ValueError('체크리스트 ID 확인')
    return value

def name(value):
    if not isinstance(value,str) or not 1<=len(value.strip())<=100: raise ValueError('이름은 1~100자')
    return value.strip()

def today():
    return datetime.now(timezone(timedelta(hours=9))).date().isoformat()

def init(db):
    db.executescript("""
    CREATE TABLE IF NOT EXISTS life_groups(id TEXT PRIMARY KEY,title TEXT NOT NULL,archived INTEGER NOT NULL DEFAULT 0);
    CREATE TABLE IF NOT EXISTS life_items(id TEXT PRIMARY KEY,group_id TEXT NOT NULL,title TEXT NOT NULL,interval_days INTEGER NOT NULL,archived INTEGER NOT NULL DEFAULT 0);
    CREATE TABLE IF NOT EXISTS life_logs(item_id TEXT NOT NULL,day TEXT NOT NULL,status TEXT NOT NULL CHECK(status IN ('done','skipped')),PRIMARY KEY(item_id,day));
    CREATE TABLE IF NOT EXISTS life_tasks(id TEXT PRIMARY KEY,title TEXT NOT NULL,day TEXT NOT NULL,done INTEGER NOT NULL DEFAULT 0,archived INTEGER NOT NULL DEFAULT 0);
    """)
    db.execute("CREATE TABLE IF NOT EXISTS life_task_moves(seq INTEGER PRIMARY KEY AUTOINCREMENT, task_id TEXT NOT NULL, from_day TEXT NOT NULL, to_day TEXT NOT NULL, moved_at INTEGER NOT NULL)")
    if 'revision' not in {r[1] for r in db.execute('PRAGMA table_info(life_tasks)')}:
        db.execute('ALTER TABLE life_tasks ADD COLUMN revision INTEGER NOT NULL DEFAULT 0')
    # Existing item start dates were not recorded before v0.13.29. Do not invent
    # overdue entries before the first known log (or today's migration date).
    if 'created_day' not in {r[1] for r in db.execute('PRAGMA table_info(life_items)')}:
        db.execute("ALTER TABLE life_items ADD COLUMN created_day TEXT NOT NULL DEFAULT ''")
        db.execute("UPDATE life_items SET created_day=COALESCE((SELECT MIN(day) FROM life_logs WHERE item_id=life_items.id),?)",(today(),))
    if db.execute("SELECT 1 FROM routine_settings WHERE key='life_seed_v1'").fetchone(): return
    for gid,title,items in GROUPS:
        db.execute('INSERT OR IGNORE INTO life_groups VALUES(?,?,0)',(gid,title))
        for iid,label,interval in items:
            db.execute('INSERT OR IGNORE INTO life_items(id,group_id,title,interval_days,archived,created_day) VALUES(?,?,?,?,0,?)',(iid,gid,label,interval,today()))
    # Preserve relevant historical completion dates independently from the old habit settings.
    legacy={'shave','nails','toenails'}
    settings=db.execute("SELECT value FROM routine_settings WHERE key='habits'").fetchone()
    if settings:
        for k,v in json.loads(settings[0]).items():
            if k in legacy and type(v.get('recommend')) is int and 1<=v['recommend']<=365:
                db.execute('UPDATE life_items SET interval_days=? WHERE id=?',(v['recommend'],k))
    for r in db.execute('SELECT day,items FROM daily_plans'):
        for item in json.loads(r['items']):
            if item.get('habit') in legacy and item.get('completed') is True:
                db.execute("INSERT OR IGNORE INTO life_logs VALUES(?,?,'done')",(item['habit'],r['day']))
    for r in db.execute('SELECT day,snapshot FROM occurrence_completions'):
        k=json.loads(r['snapshot']).get('habit')
        if k in legacy: db.execute("INSERT OR IGNORE INTO life_logs VALUES(?,?,'done')",(k,r['day']))
    db.execute("UPDATE life_items SET created_day=MIN(created_day,COALESCE((SELECT MIN(day) FROM life_logs WHERE item_id=life_items.id),created_day))")
    # This is an editable example, never an automatically registered daily schedule.
    slots=[('수면',0,420,''),('아침 세면',420,440,'care'),('아침 식사',440,470,''),('점심 식사',720,760,''),('저녁 식사',1080,1125,''),('저녁 세면',1320,1340,'care'),('취침 준비',1340,1380,'')]
    items=[]
    for title,start,end,gid in slots:
        item=dict(id=uuid.uuid4().hex,title=title,start=start,end=end,kind='normal',theme='자기관리 / 청결' if gid else '기타',habit='',completed=False,lock=False,photo=False,description='')
        if gid: item['routine_group']=gid
        items.append(item)
    if db.execute('SELECT COUNT(*) FROM plan_templates').fetchone()[0]<30:
        db.execute('INSERT OR IGNORE INTO plan_templates VALUES(?,?,?,?)',('lifebasic','기본 하루 (예시·시간 수정 가능)',json.dumps(items,ensure_ascii=False),0))
    db.execute("INSERT INTO routine_settings VALUES('life_seed_v1','true')")

def groups(store, day):
    d=store.plan_date(day)
    out=[]
    with store.db() as db:
        for g in db.execute('SELECT * FROM life_groups WHERE archived=0 ORDER BY rowid'):
            items=[]
            for i in db.execute('SELECT * FROM life_items WHERE group_id=? AND archived=0 ORDER BY rowid',(g['id'],)):
                r=db.execute("SELECT MAX(day) FROM life_logs WHERE item_id=? AND day<=? AND status='done'",(i['id'],day)).fetchone()
                last=r[0]; due=(date.fromisoformat(last)+timedelta(days=i['interval_days'])).isoformat() if last else None
                log=db.execute('SELECT status FROM life_logs WHERE item_id=? AND day=?',(i['id'],day)).fetchone()
                status=log[0] if log else 'unrecorded'
                age=(d-date.fromisoformat(last)).days if last else None
                items.append(dict(id=i['id'],title=i['title'],interval_days=i['interval_days'],last_done=last,next_due=due,age=age,status=status,due=not due or due<=day,days_until=(date.fromisoformat(due)-d).days if due else None))
            out.append(dict(id=g['id'],title=g['title'],items=items))
    return out

def active(db,table,uid):
    if not isinstance(uid,str) or not db.execute('SELECT 1 FROM '+table+' WHERE id=? AND archived=0',(uid,)).fetchone(): raise ValueError('삭제되었거나 없는 항목')

def change(store,path,data):
    day=data.get('day')
    store.plan_date(day)
    uid=data.get('id')
    action=data.get('action','save')
    with store.db() as db:
        if path=='group':
            if action=='archive':
                active(db,'life_groups',uid);db.execute('UPDATE life_groups SET archived=1 WHERE id=?',(uid,))
            elif action=='save':
                title=name(data.get('title'))
                if uid:
                    active(db,'life_groups',uid);db.execute('UPDATE life_groups SET title=? WHERE id=?',(title,uid))
                else:db.execute('INSERT INTO life_groups VALUES(?,?,0)',(uuid.uuid4().hex,title))
            else:raise ValueError('그룹 작업 확인')
        elif path=='item':
            if action=='archive':
                active(db,'life_items',uid);db.execute('UPDATE life_items SET archived=1 WHERE id=?',(uid,))
            elif action=='save':
                gid=data.get('group_id'); active(db,'life_groups',gid)
                title=name(data.get('title')); interval=data.get('interval_days')
                if type(interval) is not int or not 1<=interval<=365: raise ValueError('주기는 1~365일')
                if uid:
                    active(db,'life_items',uid);db.execute('UPDATE life_items SET group_id=?,title=?,interval_days=? WHERE id=?',(gid,title,interval,uid))
                else:db.execute('INSERT INTO life_items(id,group_id,title,interval_days,archived,created_day) VALUES(?,?,?,?,0,?)',(uuid.uuid4().hex,gid,title,interval,today()))
            else:raise ValueError('항목 작업 확인')
        elif path=='log':
            active(db,'life_items',uid)
            if not db.execute('SELECT 1 FROM life_groups g JOIN life_items i ON i.group_id=g.id WHERE i.id=? AND g.archived=0',(uid,)).fetchone():raise ValueError('보관된 루틴')
            if date.fromisoformat(day)>datetime.now(timezone(timedelta(hours=9))).date(): raise ValueError('미래 완료 기록 불가')
            status=data.get('status')
            if status=='unrecorded':db.execute('DELETE FROM life_logs WHERE item_id=? AND day=?',(uid,day))
            elif status in ('done','skipped'):
                db.execute('INSERT OR REPLACE INTO life_logs VALUES(?,?,?)',(uid,day,status))
                db.execute('UPDATE life_items SET created_day=MIN(created_day,?) WHERE id=?',(day,uid))
            else:raise ValueError('완료 상태 확인')
        elif path=='task':
            db.execute('BEGIN IMMEDIATE')
            def task(uid, revision=None):
                active(db,'life_tasks',uid)
                r=db.execute('SELECT * FROM life_tasks WHERE id=?',(uid,)).fetchone()
                if revision is not None and (type(revision) is not int or revision!=r['revision']):
                    raise ValueError('다른 곳에서 변경된 할 일입니다. 새로고침하세요.')
                return r
            def move(r,target):
                if r['day']!=target:
                    db.execute('INSERT INTO life_task_moves(task_id,from_day,to_day,moved_at) VALUES(?,?,?,?)',(r['id'],r['day'],target,int(datetime.now(timezone.utc).timestamp())))
            if action=='rollover':
                target=data.get('target_day');store.plan_date(target)
                items=data.get('items')
                if not isinstance(items,list) or not 1<=len(items)<=200:raise ValueError('선택한 할 일은 1~200개')
                seen=set();rows=[]
                for x in items:
                    if not isinstance(x,dict) or not isinstance(x.get('id'),str) or x['id'] in seen or type(x.get('revision')) is not int:raise ValueError('할 일 선택 확인')
                    seen.add(x['id']);r=task(x['id'],x['revision'])
                    if r['done'] or r['day']>day or target<=r['day']:raise ValueError('미완료 할 일만 원래 날짜보다 이후로 이월할 수 있습니다.')
                    rows.append(r)
                for r in rows:
                    move(r,target)
                    db.execute('UPDATE life_tasks SET day=?,revision=revision+1 WHERE id=?',(target,r['id']))
            elif action=='archive':
                task(uid,data.get('revision'));db.execute('UPDATE life_tasks SET archived=1,revision=revision+1 WHERE id=?',(uid,))
            elif action=='done':
                task(uid,data.get('revision'))
                if type(data.get('done')) is not bool:raise ValueError('완료 여부 확인')
                db.execute('UPDATE life_tasks SET done=?,revision=revision+1 WHERE id=?',(data['done'],uid))
            elif action=='save':
                title=name(data.get('title')); target=data.get('target_day',day);store.plan_date(target)
                if uid:
                    r=task(uid,data.get('revision'));move(r,target);db.execute('UPDATE life_tasks SET title=?,day=?,revision=revision+1 WHERE id=?',(title,target,uid))
                else:db.execute('INSERT INTO life_tasks(id,title,day,done,archived) VALUES(?,?,?,0,0)',(uuid.uuid4().hex,title,target))
            else:raise ValueError('할 일 작업 확인')
    return read(store,day)

def read(store,day):
    store.plan_date(day)
    with store.db() as db:
        tasks=[dict(id=r['id'],title=r['title'],day=r['day'],done=bool(r['done']),revision=r['revision'],original_day=r['original_day'] or r['day'],move_count=r['move_count']) for r in db.execute('''SELECT t.*,(SELECT from_day FROM life_task_moves WHERE task_id=t.id ORDER BY seq LIMIT 1) original_day,(SELECT COUNT(*) FROM life_task_moves WHERE task_id=t.id) move_count FROM life_tasks t WHERE archived=0 AND (day=? OR (day<? AND done=0)) ORDER BY day,rowid''',(day,day))]
    return dict(day=day,groups=groups(store,day),tasks=tasks)


def options(store):
    with store.db() as db:
        return [dict(id=r['id'],title=r['title']) for r in db.execute('SELECT id,title FROM life_groups WHERE archived=0 ORDER BY rowid')]

def calendar_rows(store, first, count):
    """Read-only projection. Life rows are not timed events, alarms, coverage,
    schedule occurrences, or exportable calendar-set data."""
    start=store.plan_date(first)
    last=(start+timedelta(days=count-1)).isoformat()
    result={}
    dates=[(start+timedelta(days=n)).isoformat() for n in range(count)]
    for day in dates:result[day]=[]
    with store.db() as db:
        for r in db.execute('SELECT * FROM life_tasks WHERE archived=0 AND day BETWEEN ? AND ? ORDER BY day,rowid',(first,last)):
            result[r['day']].append(dict(id=r['id'],source='task',title=r['title'],theme='할 일',all_day=True,completed=bool(r['done']),day=r['day']))
        groups_data=[dict(r) for r in db.execute('SELECT * FROM life_groups ORDER BY rowid')]
        items=defaultdict(list)
        for r in db.execute('SELECT * FROM life_items ORDER BY rowid'):
            items[r['group_id']].append(dict(r))
        done=defaultdict(list); logs={}
        for r in db.execute('SELECT * FROM life_logs WHERE day<=? ORDER BY day',(last,)):
            logs[(r['item_id'],r['day'])]=r['status']
            if r['status']=='done':done[r['item_id']].append(r['day'])
    for day in dates:
        d=date.fromisoformat(day)
        for group in groups_data:
            due_count=done_count=skipped_count=0
            for item in items[group['id']]:
                iid=item['id']; status=logs.get((iid,day))
                if status=='done':done_count+=1
                elif status=='skipped':skipped_count+=1
                if status or group['archived'] or item['archived'] or day<item['created_day']:continue
                history=done[iid]; pos=bisect_right(history,day)
                if not pos or (d-date.fromisoformat(history[pos-1])).days>=item['interval_days']:due_count+=1
            if due_count or done_count or skipped_count:
                result[day].append(dict(id=group['id'],source='routine',title=group['title'],theme='루틴',all_day=True,day=day,archived=bool(group['archived']),due_count=due_count,done_count=done_count,skipped_count=skipped_count,projected=day>today(),completed=due_count==0 and done_count>0 and skipped_count==0,routine_group=group['id'],routine_day=day))
    return result
