"""Independent task and routine records; schedule completion is not checklist completion."""
import json
import uuid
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

def init(db):
    db.executescript("""
    CREATE TABLE IF NOT EXISTS life_groups(id TEXT PRIMARY KEY,title TEXT NOT NULL,archived INTEGER NOT NULL DEFAULT 0);
    CREATE TABLE IF NOT EXISTS life_items(id TEXT PRIMARY KEY,group_id TEXT NOT NULL,title TEXT NOT NULL,interval_days INTEGER NOT NULL,archived INTEGER NOT NULL DEFAULT 0);
    CREATE TABLE IF NOT EXISTS life_logs(item_id TEXT NOT NULL,day TEXT NOT NULL,status TEXT NOT NULL CHECK(status IN ('done','skipped')),PRIMARY KEY(item_id,day));
    CREATE TABLE IF NOT EXISTS life_tasks(id TEXT PRIMARY KEY,title TEXT NOT NULL,day TEXT NOT NULL,done INTEGER NOT NULL DEFAULT 0,archived INTEGER NOT NULL DEFAULT 0);
    """)
    if db.execute("SELECT 1 FROM routine_settings WHERE key='life_seed_v1'").fetchone(): return
    for gid,title,items in GROUPS:
        db.execute('INSERT OR IGNORE INTO life_groups VALUES(?,?,0)',(gid,title))
        for iid,label,interval in items:
            db.execute('INSERT OR IGNORE INTO life_items VALUES(?,?,?,?,0)',(iid,gid,label,interval))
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
                else:db.execute('INSERT INTO life_items VALUES(?,?,?,?,0)',(uuid.uuid4().hex,gid,title,interval))
            else:raise ValueError('항목 작업 확인')
        elif path=='log':
            active(db,'life_items',uid)
            if date.fromisoformat(day)>datetime.now(timezone(timedelta(hours=9))).date(): raise ValueError('미래 완료 기록 불가')
            status=data.get('status')
            if status=='unrecorded':db.execute('DELETE FROM life_logs WHERE item_id=? AND day=?',(uid,day))
            elif status in ('done','skipped'):db.execute('INSERT OR REPLACE INTO life_logs VALUES(?,?,?)',(uid,day,status))
            else:raise ValueError('완료 상태 확인')
        elif path=='task':
            if action=='archive':
                active(db,'life_tasks',uid);db.execute('UPDATE life_tasks SET archived=1 WHERE id=?',(uid,))
            elif action=='done':
                active(db,'life_tasks',uid)
                if type(data.get('done')) is not bool:raise ValueError('완료 여부 확인')
                db.execute('UPDATE life_tasks SET done=? WHERE id=?',(data['done'],uid))
            elif action=='save':
                title=name(data.get('title')); target=data.get('target_day',day);store.plan_date(target)
                if uid:
                    active(db,'life_tasks',uid);db.execute('UPDATE life_tasks SET title=?,day=? WHERE id=?',(title,target,uid))
                else:db.execute('INSERT INTO life_tasks VALUES(?,?,?,0,0)',(uuid.uuid4().hex,title,target))
            else:raise ValueError('할 일 작업 확인')
    return read(store,day)

def read(store,day):
    store.plan_date(day)
    with store.db() as db:
        tasks=[dict(id=r['id'],title=r['title'],day=r['day'],done=bool(r['done'])) for r in db.execute('SELECT * FROM life_tasks WHERE archived=0 AND (day=? OR (day<? AND done=0)) ORDER BY day,rowid',(day,day))]
    return dict(day=day,groups=groups(store,day),tasks=tasks)
