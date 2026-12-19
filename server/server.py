"""MyRoutine: single-user, single receiving device, Python 3.10+."""
import argparse, base64, binascii, hashlib, hmac, json, os, secrets, sqlite3, threading, time, uuid
from contextlib import contextmanager
from datetime import datetime, date, timezone, timedelta
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlsplit
try:
    from .lunar import lunar_date, lunar_occurrences
    from . import calendar_io, transit, ledger, github_sync, sleep_data, plan_tools, life, sports, recurrence
except ImportError:
    from lunar import lunar_date, lunar_occurrences
    import calendar_io, transit, ledger, github_sync, sleep_data, plan_tools, life, sports, recurrence

KST = timezone(timedelta(hours=9))
EXPIRY = 3600  # do not deliver reminders more than one hour late
VERSION = '0.13.32'
PLAN_LIMIT = 1000

class PlanConflict(ValueError):
    pass
HTML = Path(__file__).with_name('index.html')
CALENDAR = Path(__file__).with_name('calendar.html')
TIMETABLE = Path(__file__).with_name('timetable.html')
DEADLINES = Path(__file__).with_name('deadlines.html')
PLANS = Path(__file__).with_name('plans.html')

DEFAULT_THEMES=[{'name':'공부','children':['수업','전공','영어']},
    {'name':'자기관리','children':['청결','운동','건강']},
    {'name':'교류','children':['동아리','팀플','친구 모임','생일']},
    {'name':'스포츠','children':[]},
    {'name':'행정','children':['등록금','서류','신청']},
    {'name':'기타','children':[]}]

class Store:
    def __init__(self, path):
        self.path = path
        with self.db() as db:
            db.executescript('''PRAGMA journal_mode=WAL;
            CREATE TABLE IF NOT EXISTS schedules(id TEXT PRIMARY KEY, title TEXT NOT NULL,
                body TEXT NOT NULL, next_at INTEGER NOT NULL, period INTEGER NOT NULL, active INTEGER NOT NULL DEFAULT 1);
            CREATE TABLE IF NOT EXISTS deliveries(id TEXT PRIMARY KEY, schedule_id TEXT NOT NULL,
                title TEXT NOT NULL, body TEXT NOT NULL, due INTEGER NOT NULL, ack INTEGER,
                UNIQUE(schedule_id,due));
            CREATE TABLE IF NOT EXISTS time_blocks(
                id TEXT PRIMARY KEY, theme TEXT NOT NULL, title TEXT NOT NULL,
                start_at INTEGER NOT NULL, duration INTEGER NOT NULL,
                repeat TEXT NOT NULL, priority INTEGER NOT NULL DEFAULT 0);
            CREATE TABLE IF NOT EXISTS timetable(
                id TEXT PRIMARY KEY, title TEXT NOT NULL, theme TEXT NOT NULL,
                first_date TEXT NOT NULL, last_date TEXT NOT NULL,
                days INTEGER NOT NULL, start_min INTEGER NOT NULL, end_min INTEGER NOT NULL,
                priority INTEGER NOT NULL);
            CREATE TABLE IF NOT EXISTS deadlines(
                id TEXT PRIMARY KEY, title TEXT NOT NULL, category TEXT NOT NULL,
                course TEXT NOT NULL, due INTEGER NOT NULL, notes TEXT NOT NULL,
                offsets TEXT NOT NULL, done INTEGER NOT NULL DEFAULT 0);
            CREATE TABLE IF NOT EXISTS daily_plans(
                day TEXT PRIMARY KEY, items TEXT NOT NULL, confirmed INTEGER NOT NULL,
                updated INTEGER NOT NULL);
            CREATE TABLE IF NOT EXISTS routine_settings(key TEXT PRIMARY KEY,value TEXT NOT NULL);
            CREATE TABLE IF NOT EXISTS plan_templates(
                id TEXT PRIMARY KEY,name TEXT NOT NULL UNIQUE,items TEXT NOT NULL,created INTEGER NOT NULL);
            CREATE TABLE IF NOT EXISTS github_commands(seq INTEGER PRIMARY KEY AUTOINCREMENT, id TEXT UNIQUE NOT NULL, digest TEXT NOT NULL, result TEXT NOT NULL);
            CREATE TABLE IF NOT EXISTS occurrence_completions(
                key TEXT PRIMARY KEY, day TEXT NOT NULL, snapshot TEXT NOT NULL,
                completed_at INTEGER NOT NULL, requires_photo INTEGER NOT NULL,
                photo BLOB, photo_sha256 TEXT, attached_at INTEGER);
            CREATE INDEX IF NOT EXISTS occurrence_completions_day ON occurrence_completions(day);
            CREATE TABLE IF NOT EXISTS occurrence_outcomes(key TEXT PRIMARY KEY, day TEXT NOT NULL, status TEXT NOT NULL CHECK(status IN ('partial','missed')), snapshot TEXT NOT NULL, recorded_at INTEGER NOT NULL);
            CREATE INDEX IF NOT EXISTS occurrence_outcomes_day ON occurrence_outcomes(day);
            CREATE TABLE IF NOT EXISTS calendar_branches(
                id TEXT PRIMARY KEY,name TEXT NOT NULL,created INTEGER NOT NULL,
                state TEXT NOT NULL DEFAULT 'pending',content TEXT NOT NULL,summary TEXT NOT NULL,
                merged_at INTEGER,merge_result TEXT);
            CREATE TABLE IF NOT EXISTS class_exceptions(class_id TEXT NOT NULL, day TEXT NOT NULL, PRIMARY KEY(class_id,day));''')
            columns={r['name'] for r in db.execute('PRAGMA table_info(timetable)')}
            for name in ('professor','location','memo'):
                if name not in columns:
                    db.execute("ALTER TABLE timetable ADD COLUMN "+name+" TEXT NOT NULL DEFAULT ''")
            block_columns={r['name'] for r in db.execute('PRAGMA table_info(time_blocks)')}
            for name,decl in [('lock','INTEGER'),('photo','INTEGER NOT NULL DEFAULT 0'),('all_day','INTEGER NOT NULL DEFAULT 0'),('dday','INTEGER NOT NULL DEFAULT 0'),('dday_days','INTEGER NOT NULL DEFAULT 30'),('lunar_month','INTEGER NOT NULL DEFAULT 0'),('lunar_day','INTEGER NOT NULL DEFAULT 0'),('lunar_leap','INTEGER NOT NULL DEFAULT 0')]:
                if name not in block_columns: db.execute('ALTER TABLE time_blocks ADD COLUMN '+name+' '+decl)
            db.execute('INSERT OR IGNORE INTO routine_settings VALUES(?,?)',('themes',json.dumps(DEFAULT_THEMES,ensure_ascii=False)))
            db.execute('CREATE TABLE IF NOT EXISTS migrated_deadlines(id TEXT PRIMARY KEY, block_id TEXT NOT NULL)')
            db.execute("CREATE TABLE IF NOT EXISTS calendar_sets(branch_id TEXT PRIMARY KEY, enabled INTEGER NOT NULL DEFAULT 0, first_day TEXT NOT NULL DEFAULT '', last_day TEXT NOT NULL DEFAULT '')")
            if 'auto_finish' not in {r[1] for r in db.execute('PRAGMA table_info(calendar_sets)')}:
                db.execute('ALTER TABLE calendar_sets ADD COLUMN auto_finish INTEGER NOT NULL DEFAULT 0')
                db.execute("UPDATE calendar_sets SET auto_finish=1 WHERE first_day<>'' AND last_day<>''")
            for col in ('range_first','range_last','description','routine_group'):
                if col not in {r[1] for r in db.execute('PRAGMA table_info(time_blocks)')}:
                    db.execute("ALTER TABLE time_blocks ADD COLUMN "+col+" TEXT NOT NULL DEFAULT ''")
            for col,decl in [('skip_starts',"TEXT NOT NULL DEFAULT '{}'"),('repeat_until','INTEGER NOT NULL DEFAULT 0')]:
                if col not in {r[1] for r in db.execute('PRAGMA table_info(time_blocks)')}:
                    db.execute('ALTER TABLE time_blocks ADD COLUMN '+col+' '+decl)
            if 'replacement_id' not in {r[1] for r in db.execute('PRAGMA table_info(class_exceptions)')}:
                db.execute("ALTER TABLE class_exceptions ADD COLUMN replacement_id TEXT NOT NULL DEFAULT ''")
            # One-way, idempotent migration; keep original rows, notes, offsets and completed history.
            legacy=db.execute('SELECT * FROM deadlines WHERE done=0 AND id NOT IN (SELECT id FROM migrated_deadlines)').fetchall()
            for old in legacy:
                bid=hashlib.sha256(('legacy-deadline:'+old['id']).encode()).hexdigest()[:32]
                at=int(datetime.combine(datetime.fromtimestamp(old['due'],KST).date(),datetime.min.time(),KST).timestamp())
                theme={'exam':'공부 / 시험','assignment':'공부 / 과제','semester':'행정','other':'기타'}.get(old['category'],'기타')
                db.execute("INSERT OR IGNORE INTO time_blocks(id,theme,title,start_at,duration,repeat,priority,lock,photo,all_day,dday) VALUES(?,?,?,?,86400,'once',0,0,0,1,1)",(bid,theme,old['title'],at))
                db.execute('INSERT INTO migrated_deadlines VALUES(?,?)',(old['id'],bid))
            # Make migrated subthemes selectable without disturbing custom themes.
            if legacy:
                themes=json.loads(db.execute("SELECT value FROM routine_settings WHERE key='themes'").fetchone()[0])
                for t in themes:
                    if t['name']=='공부':
                        for c in ('시험','과제'):
                            if c not in t['children'] and len(t['children'])<30:t['children'].append(c)
                db.execute("UPDATE routine_settings SET value=? WHERE key='themes'",(json.dumps(themes,ensure_ascii=False),))
            life.init(db)
            sports.init(db)
    @contextmanager
    def db(self):
        db = sqlite3.connect(self.path, timeout=10)
        db.row_factory = sqlite3.Row
        try:
            with db: yield db
        finally: db.close()
    def add(self, title, body, due, period=0):
        if not isinstance(title,str) or not title.strip() or len(title)>100: raise ValueError('제목은 1~100자')
        if not isinstance(body,str) or len(body)>1000: raise ValueError('내용은 최대 1000자')
        if type(due) is not int or not 0<=due<=4102444800: raise ValueError('잘못된 시간')
        if type(period) is not int or not (period==0 or 60<=period<=604800): raise ValueError('반복은 60~604800초')
        sid=uuid.uuid4().hex
        with self.db() as db: db.execute('INSERT INTO schedules VALUES(?,?,?,?,?,1)',(sid,title.strip(),body,due,period))
        return sid
    def save_block(self, theme, title, start_at, duration, repeat, priority=0, block_id=None, lock=None, photo=None, all_day=False, dday=None, dday_days=None, lunar_month=None, lunar_day=None, lunar_leap=None, range_first=None, range_last=None, description=None, routine_group=None, skip_starts=None, repeat_until=None):
        if not isinstance(theme,str) or not theme.strip() or len(theme)>40: raise ValueError('테마는 1~40자')
        if not isinstance(title,str) or not title.strip() or len(title)>100: raise ValueError('제목은 1~100자')
        if type(start_at) is not int or not 0<=start_at<=4102444800: raise ValueError('잘못된 시작 시간')
        if type(all_day) is not bool or (dday is not None and type(dday) is not bool) or (lock is not None and type(lock) is not bool) or (photo is not None and type(photo) is not bool): raise ValueError('일정 옵션 확인')
        if dday_days is not None and (type(dday_days) is not int or not 0<=dday_days<=3660): raise ValueError('D-Day 표시 기간은 0~3660일')
        if all_day:
            if type(duration) is not int or not 86400<=duration<=366*86400 or duration%86400 or datetime.fromtimestamp(start_at,KST).hour or datetime.fromtimestamp(start_at,KST).minute or datetime.fromtimestamp(start_at,KST).second or repeat not in ('once','yearly','lunar_yearly'): raise ValueError('종일 일정 날짜 및 반복 확인')
            lock=False; photo=False
        else:
            if type(duration) is not int or not 60<=duration<=86400: raise ValueError('시간 길이는 1~1440분')
            if repeat not in ('once','daily','weekly','weekdays'): raise ValueError('잘못된 반복')
            defaults=self.theme_options(theme)
            if lock is None: lock=defaults.get('lock')
            if photo is None: photo=defaults.get('photo',False)
        if type(priority) is not int or not 0<=priority<=9: raise ValueError('우선순위는 0~9')
        if block_id is not None and not isinstance(block_id,str): raise ValueError('id 필요')
        with self.db() as db:
            prior_range=db.execute('SELECT * FROM time_blocks WHERE id=?',(block_id,)).fetchone()
            range_first=range_first if range_first is not None else prior_range['range_first'] if prior_range else ''
            range_last=range_last if range_last is not None else prior_range['range_last'] if prior_range else ''
            description=calendar_io.description_text(description if description is not None else prior_range['description'] if prior_range else '')
            routine_group=life.group_id(routine_group if routine_group is not None else prior_range['routine_group'] if prior_range else '')
            if prior_range and recurrence.skipped(prior_range) and (start_at!=prior_range['start_at'] or repeat!=prior_range['repeat'] or int(all_day)!=prior_range['all_day'] or range_first!=prior_range['range_first'] or range_last!=prior_range['range_last']):
                raise ValueError('회차 예외를 먼저 취소한 후 반복 규칙을 수정하세요.')
            skip_starts,repeat_until=recurrence.normalize(skip_starts if skip_starts is not None else prior_range['skip_starts'] if prior_range else {},repeat_until if repeat_until is not None else prior_range['repeat_until'] if prior_range else 0,repeat,all_day)
            if range_first:self.plan_date(range_first)
            if range_last:self.plan_date(range_last)
            if range_first and range_last and range_first>range_last:raise ValueError('반복 적용 기간 확인')
            if dday is None:
                old=db.execute('SELECT dday FROM time_blocks WHERE id=?',(block_id,)).fetchone()
                dday=bool(old['dday']) if old else False
            old=db.execute('SELECT dday_days,lunar_month,lunar_day,lunar_leap FROM time_blocks WHERE id=?',(block_id,)).fetchone()
            dday_days=dday_days if dday_days is not None else old['dday_days'] if old else 30
            if repeat=='lunar_yearly':
                lunar_month=lunar_month if lunar_month is not None else old['lunar_month'] if old else 0
                lunar_day=lunar_day if lunar_day is not None else old['lunar_day'] if old else 0
                lunar_leap=lunar_leap if lunar_leap is not None else bool(old['lunar_leap']) if old else False
                if not all_day or type(lunar_month) is not int or not 1<=lunar_month<=12 or type(lunar_day) is not int or not 1<=lunar_day<=30 or type(lunar_leap) is not bool: raise ValueError('음력 월/일 및 윤달 확인')
                anchor=datetime.fromtimestamp(start_at,KST).date()
                if not 1970<=anchor.year<=2050: raise ValueError('음력 반복 지원 시작 연도: 1970~2050')
                if not lunar_occurrences(anchor,lunar_month,lunar_day,lunar_leap,anchor.year-1,2050): raise ValueError('지원 범위 내 음력 회차 없음')
            else: lunar_month=lunar_day=0; lunar_leap=False
            dday=bool(dday and all_day)
            if block_id is None:
                block_id=uuid.uuid4().hex
                db.execute('INSERT INTO time_blocks(id,theme,title,start_at,duration,repeat,priority,lock,photo,all_day,dday,dday_days,lunar_month,lunar_day,lunar_leap,range_first,range_last,description,routine_group) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)',(block_id,theme.strip(),title.strip(),start_at,duration,repeat,priority,lock,int(bool(photo)),int(all_day),int(dday),dday_days,lunar_month,lunar_day,int(lunar_leap),range_first,range_last,description,routine_group))
            else:
                changed=db.execute('UPDATE time_blocks SET theme=?,title=?,start_at=?,duration=?,repeat=?,priority=?,lock=?,photo=?,all_day=?,dday=?,dday_days=?,lunar_month=?,lunar_day=?,lunar_leap=?,range_first=?,range_last=?,description=?,routine_group=? WHERE id=?',(theme.strip(),title.strip(),start_at,duration,repeat,priority,lock,int(bool(photo)),int(all_day),int(dday),dday_days,lunar_month,lunar_day,int(lunar_leap),range_first,range_last,description,routine_group,block_id)).rowcount
                if not changed: return None
                db.execute('DELETE FROM deliveries WHERE schedule_id=? AND ack IS NULL',('block:'+block_id,))
            db.execute('UPDATE time_blocks SET skip_starts=?,repeat_until=? WHERE id=?',(skip_starts,repeat_until,block_id))
        return block_id
    def delete_block(self,block_id):
        with self.db() as db:
            old=db.execute('SELECT * FROM time_blocks WHERE id=?',(block_id,)).fetchone()
            if old and any(recurrence.skipped(old).values()):raise ValueError('수정된 회차 예외를 먼저 취소하세요.')
            db.execute('DELETE FROM deliveries WHERE schedule_id=? AND ack IS NULL',('block:'+block_id,))
            return db.execute('DELETE FROM time_blocks WHERE id=?',(block_id,)).rowcount>0
    def save_class(self, title, theme, first_date, last_date, days, start_min, end_min, priority=0, class_id=None, professor=None, location=None, memo=None):
        if not isinstance(title,str) or not title.strip() or len(title)>100: raise ValueError('과목명은 1~100자')
        if not isinstance(theme,str) or not theme.strip() or len(theme)>40: raise ValueError('테마는 1~40자')
        if not isinstance(first_date,str) or not isinstance(last_date,str): raise ValueError('학기 날짜 필요')
        first=date.fromisoformat(first_date); last=date.fromisoformat(last_date)
        if first.isoformat()!=first_date or last.isoformat()!=last_date or not date(2000,1,1)<=first<=last<=date(2100,1,1):
            raise ValueError('학기 날짜 확인')
        if type(days) is not int or not 1<=days<=127: raise ValueError('요일을 하나 이상 선택하세요')
        if type(start_min) is not int or type(end_min) is not int or not 0<=start_min<end_min<1440: raise ValueError('같은 날의 시작/종료 시각 확인')
        if type(priority) is not int or not 0<=priority<=9: raise ValueError('우선순위는 0~9')
        if class_id is not None and (not isinstance(class_id,str) or not class_id): raise ValueError('id 필요')
        # Older clients omit new metadata when editing an existing class.
        if class_id is not None and (professor is None or location is None or memo is None):
            with self.db() as db:
                old=db.execute('SELECT professor,location,memo FROM timetable WHERE id=?',(class_id,)).fetchone()
            if old:
                professor=old['professor'] if professor is None else professor
                location=old['location'] if location is None else location
                memo=old['memo'] if memo is None else memo
        professor='' if professor is None else professor
        location='' if location is None else location
        memo='' if memo is None else memo
        for value,limit in ((professor,100),(location,100),(memo,1000)):
            if not isinstance(value,str) or len(value)>limit: raise ValueError('수업 정보 길이 확인')
        values=(title.strip(),theme.strip(),first_date,last_date,days,start_min,end_min,priority,professor.strip(),location.strip(),memo)
        with self.db() as db:
            if class_id is not None and db.execute("SELECT 1 FROM class_exceptions WHERE class_id=? AND replacement_id<>''",(class_id,)).fetchone():
                old=db.execute('SELECT * FROM timetable WHERE id=?',(class_id,)).fetchone()
                if old and (first_date,last_date,days,start_min)!=(old['first_date'],old['last_date'],old['days'],old['start_min']):
                    raise ValueError('변경 회차 예외를 먼저 취소하세요.')
            if class_id is None:
                class_id=uuid.uuid4().hex
                db.execute('INSERT INTO timetable(id,title,theme,first_date,last_date,days,start_min,end_min,priority,professor,location,memo) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)',(class_id,*values))
            elif not db.execute('UPDATE timetable SET title=?,theme=?,first_date=?,last_date=?,days=?,start_min=?,end_min=?,priority=?,professor=?,location=?,memo=? WHERE id=?',(*values,class_id)).rowcount:
                return None
            else:
                db.execute('DELETE FROM deliveries WHERE schedule_id=? AND ack IS NULL',('class:'+class_id,))
        return class_id
    def delete_class(self,class_id):
        with self.db() as db:
            if db.execute("SELECT 1 FROM class_exceptions WHERE class_id=? AND replacement_id<>''",(class_id,)).fetchone():raise ValueError('수정된 회차 예외를 먼저 취소하세요.')
            db.execute('DELETE FROM class_exceptions WHERE class_id=?',(class_id,))
            db.execute('DELETE FROM deliveries WHERE schedule_id=? AND ack IS NULL',('class:'+class_id,))
            return db.execute('DELETE FROM timetable WHERE id=?',(class_id,)).rowcount>0
    def classes(self):
        with self.db() as db:
            return [dict(r) for r in db.execute('SELECT * FROM timetable ORDER BY start_min,title,id')]
    def active_classes(self,now):
        local=datetime.fromtimestamp(now,KST); day=local.date().isoformat()
        midnight=int(local.replace(hour=0,minute=0,second=0,microsecond=0).timestamp())
        result=[]
        exceptions=self.class_exceptions()
        for c in self.classes():
            if c['first_date']<=day<=c['last_date'] and c['days'] & (1<<local.weekday()) and (c['id'],day) not in exceptions:
                start=midnight+c['start_min']*60; end=midnight+c['end_min']*60
                if start<=now<end:
                    result.append({**c,'id':'class:'+c['id'],'source':'timetable','occurrence_start':start,'occurrence_end':end})
        return result
    @staticmethod
    def validate_app_settings(values):
        if not isinstance(values,dict): raise ValueError('설정 형식 확인')
        bools={'focus.enabled','focus.night_enabled','focus.plan_reminder','wake.enabled'}
        ints={'wake.hour':(0,23),'wake.minute':(0,59),'wake.days':(0,127),'wake.volume':(10,70),'wake.once_at':(0,4102444800000)}
        strings={'focus.theme':40,'ui.last_theme':40,'ui.deadline_selection':100}
        for k,v in values.items():
            if k in bools and type(v) is bool: continue
            if k in ints and type(v) is int and ints[k][0]<=v<=ints[k][1]: continue
            if k in strings and isinstance(v,str) and len(v)<=strings[k]: continue
            if k=='focus.allowed' and isinstance(v,list) and len(v)<=200 and all(isinstance(x,str) and 0<len(x)<=200 for x in v) and len(set(v))==len(v): continue
            raise ValueError('지원하지 않거나 잘못된 설정')
    def app_settings(self):
        with self.db() as db:
            row=db.execute("SELECT value FROM routine_settings WHERE key='app_settings'").fetchone()
            return json.loads(row[0]) if row else {}
    def save_app_settings(self,values,seed):
        self.validate_app_settings(values); self.validate_app_settings(seed)
        with self.db() as db:
            db.execute('BEGIN IMMEDIATE')
            row=db.execute("SELECT value FROM routine_settings WHERE key='app_settings'").fetchone()
            current=json.loads(row[0]) if row else {}
            for k,v in seed.items(): current.setdefault(k,v)
            current.update(values)
            db.execute("INSERT INTO routine_settings VALUES('app_settings',?) ON CONFLICT(key) DO UPDATE SET value=excluded.value",(json.dumps(current,ensure_ascii=False),))
            return current
    def themes(self):
        with self.db() as db:
            themes=json.loads(db.execute("SELECT value FROM routine_settings WHERE key='themes'").fetchone()[0])
        for t in themes:
            if t['name']=='기타':
                t['children']=[]
                if 'options' in t: t['options']={k:v for k,v in t['options'].items() if k=='기타'}
        return themes
    def save_themes(self, themes):
        if not isinstance(themes,list) or not 1<=len(themes)<=30: raise ValueError('대테마 1~30개')
        seen=set()
        for t in themes:
            if not isinstance(t,dict): raise ValueError('테마 형식 확인')
            name=t.get('name'); children=t.get('children')
            if not isinstance(name,str) or not name.strip() or len(name)>20 or '/' in name or name in seen: raise ValueError('대테마 이름 확인')
            if not isinstance(children,list) or len(children)>30: raise ValueError('소테마 형식 확인')
            if any(not isinstance(c,str) or not c.strip() or '/' in c or len(c)>17 for c in children) or len(set(children))!=len(children): raise ValueError('소테마 이름 확인')
            if name.strip()=='기타' and children: raise ValueError('기타에는 소테마를 추가할 수 없습니다')
            options=t.get('options',{})
            if not isinstance(options,dict) or any(k not in [name]+children or not isinstance(v,dict) or any(flag not in ('lock','photo') or type(value) is not bool for flag,value in v.items()) for k,v in options.items()): raise ValueError('테마 옵션 확인')
            seen.add(name)
        with self.db() as db:
            db.execute("UPDATE routine_settings SET value=? WHERE key='themes'",(json.dumps(themes,ensure_ascii=False),))
    def class_exceptions(self):
        with self.db() as db:
            return {(r['class_id'],r['day']) for r in db.execute('SELECT * FROM class_exceptions')}
    def skip_class(self, cid, day, skip):
        self.plan_date(day)
        if not isinstance(cid,str) or type(skip) is not bool: raise ValueError('수업 및 날짜 확인')
        with self.db() as db:
            if not db.execute('SELECT 1 FROM timetable WHERE id=?',(cid,)).fetchone(): raise ValueError('없는 수업')
            if skip:
                db.execute('INSERT OR IGNORE INTO class_exceptions(class_id,day) VALUES(?,?)',(cid,day))
                lo=int(datetime.combine(date.fromisoformat(day),datetime.min.time(),KST).timestamp())
                db.execute('DELETE FROM deliveries WHERE schedule_id=? AND ack IS NULL AND due>=? AND due<?',('class:'+cid,lo,lo+86400))
            else:
                linked=db.execute('SELECT replacement_id FROM class_exceptions WHERE class_id=? AND day=?',(cid,day)).fetchone()
                if linked and linked[0]:raise ValueError('수정된 회차는 캘린더의 회차 예외 취소를 이용하세요.')
                db.execute('DELETE FROM class_exceptions WHERE class_id=? AND day=?',(cid,day))
    @staticmethod
    def block_starts(b, lo, hi, include_skipped=False):
        if b['all_day']: return
        first,last=calendar_io.block_bounds(b);lo=max(lo,first);hi=min(hi,last)
        start=b['start_at']; repeat=b['repeat']
        if recurrence.cutoff(b):hi=min(hi,recurrence.cutoff(b))
        exceptions=recurrence.skipped(b)
        if repeat=='once':
            if lo<=start<hi: yield start
            return
        step=604800 if repeat=='weekly' else 86400
        start+=max(0,(lo-start+step-1)//step)*step
        while start<hi:
            if (repeat!='weekdays' or datetime.fromtimestamp(start,KST).weekday()<5) and (include_skipped or str(start) not in exceptions): yield start
            start+=step
    def agenda(self, day, include_finished=False):
        d=self.plan_date(day)
        lo=int(datetime.combine(d,datetime.min.time(),KST).timestamp()); hi=lo+86400
        rows=[]
        def add(source,id,title,theme,start,end,**extra):
            rows.append(dict(source=source,id=id,title=title,theme=theme,start=start,end=end,**extra))
        with self.db() as db:
            for b in db.execute('SELECT * FROM time_blocks'):
                bound_first,bound_last=calendar_io.block_bounds(b)
                if lo>=bound_last or hi<=bound_first:continue
                if b['all_day']:
                    first=datetime.fromtimestamp(b['start_at'],KST).date()
                    begins=[first]
                    if b['repeat']=='lunar_yearly':
                        begins=lunar_occurrences(first,b['lunar_month'],b['lunar_day'],bool(b['lunar_leap']),d.year-2,d.year)
                    elif b['repeat']=='yearly':
                        begins=[]
                        for y in (d.year-1,d.year):
                            if y<first.year: continue
                            try: begins.append(first.replace(year=y))
                            except ValueError: pass
                    if any(begin<=d<begin+timedelta(days=b['duration']//86400) for begin in begins):
                        add('block',b['id'],b['title'],b['theme'],lo,lo,all_day=True,lock=False,photo=False,dday=bool(b['dday']),description=b['description'],routine_group=b['routine_group'])
                    continue
                for start in self.block_starts(b,lo-b['duration']+1,hi,include_skipped=True):
                    add('block',b['id'],b['title'],b['theme'],start,min(start+b['duration'],bound_last),lock=None if b['lock'] is None else bool(b['lock']),photo=bool(b['photo']),description=b['description'],routine_group=b['routine_group'],recurring=b['repeat']!='once',skipped=str(start) in recurrence.skipped(b))
            for c in db.execute('SELECT * FROM timetable'):
                if c['first_date']<=day<=c['last_date'] and c['days']&(1<<d.weekday()):
                    skipped=bool(db.execute('SELECT 1 FROM class_exceptions WHERE class_id=? AND day=?',(c['id'],day)).fetchone())
                    add('class',c['id'],c['title'],'공부 / 수업',lo+c['start_min']*60,lo+c['end_min']*60,professor=c['professor'],location=c['location'],memo=c['memo'],skipped=skipped,recurring=c['last_date']>c['first_date'] or skipped)
            for item in db.execute('SELECT * FROM deadlines WHERE due>=? AND due<? AND done=0 AND id NOT IN (SELECT id FROM migrated_deadlines)',(lo,hi)):
                add('deadline',item['id'],item['title'],'마감',item['due'],item['due'])
            for item in db.execute('SELECT * FROM schedules WHERE active=1'):
                due=item['next_at']; step=item['period']
                if step: due+=max(0,(lo-due+step-1)//step)*step
                if lo<=due<hi: add('reminder',item['id'],item['title'],'기존 알림',due,due)
        owners=[(day,lo)]
        if d>date(1970,1,1):owners.insert(0,((d-timedelta(days=1)).isoformat(),lo-86400))
        for owner,anchor in owners:
            for p in self.plan(owner)['items']:
                if p['kind']=='free' or (owner!=day and (p['kind']!='normal' or p['end']<=1440)):continue
                add('plan',p['id'],p['title'],p.get('theme') or '하루 계획',anchor+p['start']*60,anchor+p['end']*60,plan_day=owner,all_day=p['kind']=='all_day',lock=p.get('lock',False),photo=p.get('photo',False),completed=p.get('completed',False),habit=p.get('habit',''),routine_group=p.get('routine_group',''),description=p.get('description',''))
        rows.extend(calendar_io.set_rows(self,day,rows))
        # Completion is per occurrence, not per repeating schedule. Plan IDs are stable across time edits.
        with self.db() as db:
            records={r['key']:dict(r) for r in db.execute('SELECT key,completed_at,requires_photo,photo_sha256 FROM occurrence_completions')}
            outcomes={r['key']:r['status'] for r in db.execute('SELECT key,status FROM occurrence_outcomes')}
        visible=[]
        for r in rows:
            r.setdefault('description','')
            if r.get('routine_group'):
                r['routine_day']=r.get('plan_day') or (day if r.get('all_day') else datetime.fromtimestamp(r['start'],KST).date().isoformat())
            if r['source'] in ('block','plan','class') and not r.get('skipped') and not r.get('all_day'):
                key=self.completion_key(r,lo)
                record=records.get(key)
                r['completion_key']=key
                r['completed']=bool(record or r.get('completed'))
                r['outcome']='completed' if r['completed'] else outcomes.get(key,'unrecorded')
                r['photo']=bool(record['requires_photo']) if record else bool(r.get('photo'))
                r['photo_attached']=bool(record and record['photo_sha256'])
                r['photo_pending']=r['completed'] and r['photo'] and not r['photo_attached']
                if r['completed'] and not r['photo_pending'] and not include_finished: continue
            visible.append(r)
        return {'day':day,'items':sorted(visible,key=lambda r:(not r.get('all_day',False),r['start'],r['end'],r['title'])),'server_time':int(time.time())}
    @staticmethod
    def completion_key(row,day_start):
        return row['source']+':'+row['id']+':'+str(calendar_io.midnight(date.fromisoformat(row['plan_day'])) if row['source']=='plan' and row.get('plan_day') else day_start if row['source']=='plan' else row['start'])
    def record_outcome(self,day,key,status):
        self.plan_date(day)
        if not isinstance(key,str) or len(key)>180 or status not in ('partial','missed','unrecorded'):
            raise ValueError('일정 상태 확인')
        row=next((r for r in self.agenda(day,True)['items'] if r.get('completion_key')==key),None)
        if not row or row.get('completed') or row['start']>time.time():
            raise ValueError('시작한 미완료 일정만 변경할 수 있습니다')
        day=row.get('plan_day',day)
        with self.db() as db:
            db.execute('BEGIN IMMEDIATE')
            recurrence.ensure_current(self,db,row)
            if db.execute('SELECT 1 FROM occurrence_completions WHERE key=?',(key,)).fetchone():
                raise ValueError('이미 완료된 일정입니다')
            if status=='unrecorded':
                db.execute('DELETE FROM occurrence_outcomes WHERE key=?',(key,))
            else:
                db.execute('INSERT INTO occurrence_outcomes VALUES(?,?,?,?,?) ON CONFLICT(key) DO UPDATE SET day=excluded.day,status=excluded.status,snapshot=excluded.snapshot,recorded_at=excluded.recorded_at',
                           (key,day,status,json.dumps(row,ensure_ascii=False),int(time.time())))
        return dict(key=key,outcome=status,completed=False)

    def complete_occurrence(self,day,key):
        self.plan_date(day)
        if not isinstance(key,str) or len(key)>180: raise ValueError('일정 식별자 확인')
        with self.db() as db:
            old=db.execute('SELECT key,requires_photo,photo_sha256 FROM occurrence_completions WHERE key=?',(key,)).fetchone()
        if old: return dict(key=key,completed=True,photo_pending=bool(old['requires_photo'] and not old['photo_sha256']))
        row=next((r for r in self.agenda(day,True)['items'] if r.get('completion_key')==key),None)
        if not row: raise ValueError('완료할 일정이 없습니다')
        stamp=int(time.time())
        if row['start']>stamp: raise ValueError('시작 전 일정은 완료할 수 없습니다')
        requires=bool(row.get('photo'))
        if row['source']=='plan':day=row.get('plan_day',day)
        with self.db() as db:
            db.execute('BEGIN IMMEDIATE')
            recurrence.ensure_current(self,db,row)
            db.execute('INSERT OR IGNORE INTO occurrence_completions(key,day,snapshot,completed_at,requires_photo) VALUES(?,?,?,?,?)',
                       (key,day,json.dumps(row,ensure_ascii=False),stamp,int(requires)))
            if row['source']=='plan' and not row.get('set_id'):
                plan=db.execute('SELECT items FROM daily_plans WHERE day=?',(day,)).fetchone()
                if plan:
                    items=json.loads(plan['items'])
                    for i,item in enumerate(items):
                        uid=item.get('id') or hashlib.sha256((day+':'+str(i)).encode()).hexdigest()[:32]
                        if uid==row['id']: item.update(id=uid,completed=True)
                    db.execute('UPDATE daily_plans SET items=?,updated=? WHERE day=?',(json.dumps(items,ensure_ascii=False),stamp,day))
            db.execute('DELETE FROM occurrence_outcomes WHERE key=?',(key,))
            result=db.execute('SELECT requires_photo,photo_sha256 FROM occurrence_completions WHERE key=?',(key,)).fetchone()
        return dict(key=key,completed=True,photo_pending=bool(result['requires_photo'] and not result['photo_sha256']))
    def attach_evidence(self,key,encoded,sha):
        if not isinstance(key,str) or not isinstance(encoded,str) or len(encoded)>16*1024*1024 or not isinstance(sha,str): raise ValueError('사진 요청 확인')
        try: photo=base64.b64decode(encoded,validate=True)
        except (ValueError,binascii.Error): raise ValueError('사진 인코딩 확인')
        if not 4<=len(photo)<=12*1024*1024 or not photo.startswith(bytes.fromhex('ffd8')) or not photo.endswith(bytes.fromhex('ffd9')): raise ValueError('12MB 이하 JPEG 사진만 허용')
        digest=hashlib.sha256(photo).hexdigest()
        if not hmac.compare_digest(digest,sha): raise ValueError('사진 무결성 확인 실패')
        with self.db() as db:
            db.execute('BEGIN IMMEDIATE')
            row=db.execute('SELECT requires_photo,photo_sha256 FROM occurrence_completions WHERE key=?',(key,)).fetchone()
            if not row or not row['requires_photo']: raise ValueError('먼저 일정 완료 후 사진을 첨부하세요')
            if row['photo_sha256'] and row['photo_sha256']!=digest: raise ValueError('이미 다른 사진이 첨부되었습니다')
            db.execute('UPDATE occurrence_completions SET photo=?,photo_sha256=?,attached_at=COALESCE(attached_at,?) WHERE key=?',(photo,digest,int(time.time()),key))
        return dict(key=key,stored=True,sha256=digest)
    def review(self,day):
        self.plan_date(day)
        with self.db() as db:
            records=db.execute('SELECT key,snapshot,completed_at,requires_photo,photo_sha256,attached_at FROM occurrence_completions WHERE day=? ORDER BY completed_at',(day,)).fetchall()
        return dict(day=day,items=[dict({'description':'',**json.loads(r['snapshot'])},key=r['key'],completed=True,completed_at=r['completed_at'],
            photo_pending=bool(r['requires_photo'] and not r['photo_sha256']),photo_attached=bool(r['photo_sha256']),attached_at=r['attached_at']) for r in records])
    def evidence(self,key):
        with self.db() as db:
            row=db.execute('SELECT photo FROM occurrence_completions WHERE key=?',(key,)).fetchone()
        return row['photo'] if row else None
    @staticmethod
    def occurrence(block,now):
        start=block['start_at']; repeat=block['repeat']
        if now<start: return None
        first,last=calendar_io.block_bounds(block)
        if not first<=now<last:return None
        if repeat!='once':
            period=604800 if repeat=='weekly' else 86400
            start+=((now-start)//period)*period
            if repeat=='weekdays':
                while datetime.fromtimestamp(start,KST).weekday()>=5:
                    start-=86400
                if start<block['start_at']: return None
        return start if first<=start<=now<min(last,start+block['duration']) and recurrence.allowed(block,start) else None
    @staticmethod
    def plan_date(day):
        if not isinstance(day,str): raise ValueError('날짜 필요')
        d=date.fromisoformat(day)
        if d.isoformat()!=day or not date(1970,1,1)<=d<=date(2101,1,1): raise ValueError('날짜 확인')
        return d
    HABITS={'english':('영어 공부',1,3),'exercise':('운동',2,4),'shave':('면도',1,2),'nails':('손톱 확인·관리',7,14),'toenails':('발톱 확인·관리',14,28),'laundry':('세탁',4,7),'room':('방 청소',3,7),'bedding':('침구 세탁',7,14),'hair':('머리 자르기',28,42)}
    def theme_options(self,theme):
        group,_,child=theme.partition(' / ')
        for t in self.themes():
            if t['name']==group: return t.get('options',{}).get(child or group,{})
        return {}
    def setting(self,key,default):
        with self.db() as db:
            row=db.execute('SELECT value FROM routine_settings WHERE key=?',(key,)).fetchone()
        return json.loads(row['value']) if row else default
    def put_setting(self,key,value):
        with self.db() as db:
            db.execute('INSERT OR REPLACE INTO routine_settings VALUES(?,?)',(key,json.dumps(value,ensure_ascii=False)))
    def macros(self):
        legacy=[
            dict(title='수면',theme='기타',start=0,duration=480,habit=''),
            dict(title='식사',theme='기타',start=720,duration=30,habit=''),
            dict(title='전공 공부',theme='공부 / 전공',start=840,duration=90,habit=''),
            dict(title='영어 공부',theme='공부 / 영어',start=1140,duration=20,habit='english'),
            dict(title='운동',theme='자기관리 / 운동',start=1020,duration=45,habit='exercise'),
            dict(title='면도',theme='자기관리 / 청결',start=420,duration=5,habit='shave'),
            dict(title='손톱 확인·관리',theme='자기관리 / 청결',start=1260,duration=5,habit='nails'),
            dict(title='발톱 확인·관리',theme='자기관리 / 청결',start=1265,duration=5,habit='toenails'),
            dict(title='아침 루틴',theme='자기관리 / 청결',start=425,duration=30,habit=''),
            dict(title='취침 준비',theme='자기관리 / 청결',start=1350,duration=30,habit='')]
        saved=self.setting('macros',None)
        if saved is not None and saved!=legacy:return saved
        return [
            dict(title='수면',theme='기타',start=0,duration=420,habit=''),
            dict(title='아침 식사',theme='기타',start=440,duration=30,habit=''),
            dict(title='점심 식사',theme='기타',start=720,duration=40,habit=''),
            dict(title='저녁 식사',theme='기타',start=1080,duration=45,habit=''),
            dict(title='전공 공부',theme='공부 / 전공',start=840,duration=90,habit=''),
            dict(title='영어 공부',theme='공부 / 영어',start=1140,duration=20,habit='english'),
            dict(title='운동',theme='자기관리 / 운동',start=1020,duration=45,habit='exercise',routine_group='exercise'),
            dict(title='아침 세면',theme='자기관리 / 청결',start=420,duration=20,habit='',routine_group='care'),
            dict(title='저녁 세면',theme='자기관리 / 청결',start=1320,duration=20,habit='',routine_group='care'),
            dict(title='취침 준비',theme='자기관리 / 청결',start=1350,duration=30,habit='')]
    def save_macros(self,macros):
        if not isinstance(macros,list) or len(macros)>50: raise ValueError('매크로 최대 50개')
        clean=[]
        for m in macros:
            if not isinstance(m,dict): raise ValueError('매크로 형식')
            title,theme,start,duration,habit=(m.get(k) for k in ('title','theme','start','duration','habit'))
            if not isinstance(title,str) or not title.strip() or len(title)>100 or not isinstance(theme,str) or len(theme)>40 or type(start) is not int or type(duration) is not int or not 0<=start<1440 or not 1<=duration<=1440 or start+duration>1440 or habit not in ('',*self.HABITS): raise ValueError('매크로 이름, 기본 시각, 길이 확인 (자정 이내)')
            clean.append(dict(title=title.strip(),theme=theme,start=start,duration=duration,habit=habit))
            if m.get('routine_group'):clean[-1]['routine_group']=life.group_id(m['routine_group'])
        self.put_setting('macros',clean)
        return clean
    def save_habits(self,values):
        if not isinstance(values,dict): raise ValueError('반복 설정 확인')
        for k,v in values.items():
            if k not in self.HABITS or not isinstance(v,dict) or type(v.get('recommend')) is not int or type(v.get('required')) is not int or not 1<=v['recommend']<=v['required']<=365 or type(v.get('enabled')) is not bool: raise ValueError('반복 주기 확인')
            self.plan_date(v.get('since'))
        self.put_setting('habits',values)
    def habit_status(self,day):
        d=self.plan_date(day); settings=self.setting('habits',{})
        with self.db() as db:
            rows=db.execute('SELECT day,items FROM daily_plans WHERE day<? ORDER BY day',(day,)).fetchall()
            archived=db.execute('SELECT day,snapshot FROM occurrence_completions WHERE day<?',(day,)).fetchall()
            nested=db.execute("SELECT day,item_id FROM life_logs WHERE day<? AND status='done' AND item_id IN ('shave','nails','toenails')",(day,)).fetchall()
        done={k:set() for k in self.HABITS}
        for row in rows:
            for i in json.loads(row['items']):
                if i.get('habit') in done and i.get('completed') is True: done[i['habit']].add(date.fromisoformat(row['day']))
        for row in archived:
            habit=json.loads(row['snapshot']).get('habit')
            if habit in done: done[habit].add(date.fromisoformat(row['day']))
        for r in nested: done[r['item_id']].add(date.fromisoformat(r['day']))
        result=[]
        for k,(title,soft,hard) in self.HABITS.items():
            v=settings.get(k,{}); enabled=v.get('enabled',False); since=date.fromisoformat(v.get('since',day))
            soft=v.get('recommend',soft); hard=v.get('required',hard)
            last=max(done[k],default=since); age=max(0,(d-last).days)
            count=sum(1 for x in done[k] if d-timedelta(days=6)<=x<d)
            due=enabled and (age>=hard or (k=='exercise' and (d-since).days>=7 and count<2))
            result.append(dict(id=k,title=title,enabled=enabled,since=since.isoformat(),recommend=soft,required=hard,age=age,week_count=count,state='required' if due else 'recommended' if enabled and age>=soft else 'normal'))
        return result
    def plan_coverage(self,day,items):
        d=self.plan_date(day); lo=int(datetime.combine(d,datetime.min.time(),KST).timestamp()); hi=lo+86400
        spans=[(i['start'],i['end']) for i in items if i.get('kind','normal')=='normal']
        with self.db() as db:
            previous=db.execute('SELECT items FROM daily_plans WHERE day=?',((d-timedelta(days=1)).isoformat(),)).fetchone()
            if previous:
                spans.extend((0,i['end']-1440) for i in json.loads(previous['items']) if i.get('kind','normal')=='normal' and i['end']>1440)
            for b in db.execute('SELECT * FROM time_blocks'):
                for start in self.block_starts(b,lo-b['duration']+1,hi): spans.append((max(0,(start-lo)//60),min(1440,(min(start+b['duration'],calendar_io.block_bounds(b)[1])-lo)//60)))
            for c in db.execute('SELECT * FROM timetable'):
                if c['first_date']<=day<=c['last_date'] and c['days']&(1<<d.weekday()) and not db.execute('SELECT 1 FROM class_exceptions WHERE class_id=? AND day=?',(c['id'],day)).fetchone(): spans.append((c['start_min'],c['end_min']))
        for r in calendar_io.set_rows(self,day):
            if not r.get('all_day') and not r.get('skipped'):spans.append((max(0,(r['start']-lo)//60),min(1440,(r['end']-lo)//60)))
        covered=set()
        for a,b in spans: covered.update(range(max(0,a),min(1440,b)))
        gaps=[]; start=None
        for minute in range(1441):
            if minute<1440 and minute not in covered:
                if start is None: start=minute
            elif start is not None:
                gaps.append(dict(start=start,end=minute)); start=None
        return len(covered),gaps
    def draft_suggestions(self,day,items=None):
        if items is None: items=self.plan(day)['items']
        _,gaps=self.plan_coverage(day,items)
        required={h['id'] for h in self.habit_status(day) if h['state']=='required'}
        recommended={h['id'] for h in self.habit_status(day) if h['state']=='recommended'}
        present={i.get('habit') for i in items if i['kind']=='normal'}
        macros=self.macros()
        candidates=[m for m in macros if m['habit'] in required and m['habit'] not in present]
        candidates += [m for m in macros if m['title'] in ('수면','식사','아침 식사','점심 식사','저녁 식사','아침 루틴','아침 세면','저녁 세면','취침 준비') or (m['habit'] in recommended and m['habit'] not in present)]
        additions=[]; conflicts=[]
        for m in candidates:
            if m['habit'] and m['habit'] in present: continue
            start=m['start']; end=start+m['duration']
            if not any(g['start']<=start and end<=g['end'] for g in gaps):
                conflicts.append(m['title']); continue
            o=self.theme_options(m['theme'])
            item=dict(id=uuid.uuid4().hex,title=m['title'],theme=m['theme'],habit=m['habit'],start=start,end=end,kind='normal',lock=o.get('lock',False),photo=o.get('photo',False),completed=False)
            if m.get('routine_group'):item['routine_group']=m['routine_group']
            if len(items)+len(additions)>=PLAN_LIMIT: break
            additions.append(item); present.add(m['habit'])
            _,gaps=self.plan_coverage(day,items+additions)
        return dict(items=additions,conflicts=conflicts)
    def clean_plan_items(self,items,prior=None):
        if not isinstance(items,list) or len(items)>PLAN_LIMIT: raise ValueError('하루 계획 최대 %d개'%PLAN_LIMIT)
        prior=prior or {}
        clean=[]; seen_ids=set()
        for item in items:
            if not isinstance(item,dict): raise ValueError('계획 항목 확인')
            title=item.get('title'); start=item.get('start'); end=item.get('end'); kind=item.get('kind','normal')
            if not isinstance(title,str) or not title.strip() or len(title)>100: raise ValueError('제목은 1~100자')
            if kind not in ('normal','free','all_day'): raise ValueError('종류 확인')
            if kind=='all_day': start=end=0
            else:
                if type(start) is not int or type(end) is not int or not 0<=start<1440 or not 0<=end<=2879:raise ValueError('시작/종료 시간 확인')
                if kind=='normal' and end<start:end+=1440
                if not start<end<=start+1440 or (kind=='free' and end>1440):raise ValueError('종료 시간 확인 (최대 24시간)')
            theme=item.get('theme',''); habit=item.get('habit',''); uid=item.get('id') or uuid.uuid4().hex
            if not isinstance(theme,str) or len(theme)>40 or habit not in ('',*self.HABITS) or not isinstance(uid,str) or len(uid)>64 or not uid.isalnum() or uid in seen_ids: raise ValueError('일정 테마, 반복 또는 ID 확인')
            seen_ids.add(uid); defaults=self.theme_options(theme)
            lock=item.get('lock',defaults.get('lock',False)); photo=item.get('photo',defaults.get('photo',False)); completed=item.get('completed',False)
            if any(type(x) is not bool for x in (lock,photo,completed)): raise ValueError('일정 옵션 확인')
            completed=completed or bool(prior.get(uid,{}).get('completed'))
            description=calendar_io.description_text(item.get('description',prior.get(uid,{}).get('description','')))
            clean.append(dict(description=description,title=title.strip(),start=start,end=end,kind=kind,id=uid,theme=theme,habit=habit if kind=='normal' else '',lock=lock if kind=='normal' else False,photo=photo if kind=='normal' else False,completed=completed if kind=='normal' else False))
            gid=life.group_id(item.get('routine_group',prior.get(uid,{}).get('routine_group','')))
            if gid and kind=='normal':clean[-1]['routine_group']=gid
        clean.sort(key=lambda x:(x['start'],x['end'],x['title']))
        return clean

    @staticmethod
    def plan_snapshot(db,day):
        row=db.execute('SELECT * FROM daily_plans WHERE day=?',(day,)).fetchone()
        exc=db.execute('SELECT value FROM routine_settings WHERE key=?',('plan_exception:'+day,)).fetchone()
        exception=json.loads(exc[0]) if exc else ''
        done={r['key'] for r in db.execute('SELECT key FROM occurrence_completions WHERE day=? AND key LIKE ?', (day,'plan:%'))}
        # A content revision also detects multiple writes within the same second.
        raw=[dict(row) if row else None,exception,sorted(done)]
        revision=hashlib.sha256(json.dumps(raw,sort_keys=True,ensure_ascii=False).encode()).hexdigest()
        return row,exception,done,revision

    def save_plan(self,day,items,confirmed,exception='',revision=None):
        self.plan_date(day)
        if type(confirmed) is not bool: raise ValueError('계획 형식 확인')
        if not isinstance(exception,str) or len(exception)>200: raise ValueError('예외 사유 확인')
        prior_plan=self.plan(day)
        if revision is not None and revision!=prior_plan['revision']:
            raise PlanConflict('다른 화면에서 계획이 변경되었습니다. 변경 내용을 확인한 후 다시 불러오세요.')
        clean=self.clean_plan_items(items,{i['id']:i for i in prior_plan['items']})
        coverage,_=self.plan_coverage(day,clean)
        missing=[h['title'] for h in self.habit_status(day) if h['state']=='required' and not any(i['kind']=='normal' and (i['habit']==h['id'] or (h['id'] in ('shave','nails','toenails') and i.get('routine_group')=='care')) for i in clean)]
        if confirmed and not exception.strip():
            if coverage<1200: raise ValueError('최소 20시간 계획 필요 (현재 %d분)'%coverage)
            if missing: raise ValueError('필수 계획 누락: '+', '.join(missing))
        with self.db() as db:
            db.execute('BEGIN IMMEDIATE')
            # Guard the entire read/validate/write sequence, including older clients.
            if self.plan_snapshot(db,day)[3]!=prior_plan['revision']:
                raise PlanConflict('다른 화면에서 계획이 변경되었습니다. 변경 내용을 확인한 후 다시 불러오세요.')
            db.execute('INSERT INTO daily_plans VALUES(?,?,?,?) ON CONFLICT(day) DO UPDATE SET items=excluded.items,confirmed=excluded.confirmed,updated=excluded.updated',
                       (day,json.dumps(clean,ensure_ascii=False),int(confirmed),int(time.time())))
            db.execute('INSERT OR REPLACE INTO routine_settings VALUES(?,?)',('plan_exception:'+day,json.dumps(exception,ensure_ascii=False)))
    def plan(self,day):
        self.plan_date(day)
        with self.db() as db:
            db.execute('BEGIN')
            row,exception,done,revision=self.plan_snapshot(db,day)
        items=json.loads(row['items']) if row else []
        lo=int(datetime.combine(self.plan_date(day),datetime.min.time(),KST).timestamp())
        for index,i in enumerate(items):
            i.setdefault('description','')
            i.setdefault('id',hashlib.sha256((day+':'+str(index)).encode()).hexdigest()[:32])
            if 'plan:'+i['id']+':'+str(lo) in done: i['completed']=True
        coverage,gaps=self.plan_coverage(day,items)
        return {'day':day,'items':items,'confirmed':bool(row['confirmed']) if row else False,'updated':row['updated'] if row else 0,'coverage':coverage,'gaps':gaps,'exception':exception,'revision':revision}
    def plan_status(self,now=None):
        now=int(time.time()) if now is None else now
        local=datetime.fromtimestamp(now,KST); today=local.date(); minute=local.hour*60+local.minute
        current=self.plan(today.isoformat()); tomorrow=self.plan((today+timedelta(days=1)).isoformat())
        free=[x for x in current['items'] if current['confirmed'] and x['kind']=='free' and x['start']<=minute<x['end']]
        night=None
        if minute>=1380 or minute<360:
            end_day=today+timedelta(days=1) if minute>=1380 else today
            start_day=end_day-timedelta(days=1)
            start=int(datetime.combine(start_day,datetime.min.time(),KST).timestamp())+1380*60
            end=int(datetime.combine(end_day,datetime.min.time(),KST).timestamp())+360*60
            # Next approved free period cuts the current night window short.
            for x in current['items']:
                if current['confirmed'] and x['kind']=='free' and x['start']>minute:
                    end=min(end,int(datetime.combine(today,datetime.min.time(),KST).timestamp())+x['start']*60)
            if minute>=1380 and tomorrow['confirmed']:
                for x in tomorrow['items']:
                    if x['kind']=='free':
                        end=min(end,int(datetime.combine(end_day,datetime.min.time(),KST).timestamp())+x['start']*60)
            if not free and end>now:
                night={'id':'night:'+start_day.isoformat(),'title':'취침 시간','occurrence_start':start,'occurrence_end':end}
        lo=int(datetime.combine(today,datetime.min.time(),KST).timestamp()); planned=None
        candidates=[(current,lo)]
        if today>date(1970,1,1):candidates.insert(0,(self.plan((today-timedelta(days=1)).isoformat()),lo-86400))
        for plan,anchor in candidates:
            for item in plan['items']:
                start=anchor+item['start']*60;end=anchor+item['end']*60
                if item.get('kind')=='normal' and not item.get('completed') and item.get('lock') is True and start<=now<end:
                    planned=dict(id='plan:'+item['id'],theme=item.get('theme',''),title=item['title'],description=item.get('description',''),occurrence_start=start,occurrence_end=end)
                    break
            if planned:break
        return {'today':current,'tomorrow':tomorrow,'needs_plan':minute>=1320 and not tomorrow['confirmed'],'free_now':bool(free),'night':night,'planned_focus':planned,'server_time':now}
    def blocks(self,now=None):
        now=int(time.time()) if now is None else now
        with self.db() as db:
            blocks=[dict(r) for r in db.execute('SELECT * FROM time_blocks ORDER BY start_at,id')]
        active=[]
        for b in blocks:
            b['lock']=None if b['lock'] is None else bool(b['lock']); b['photo']=bool(b['photo']); b['all_day']=bool(b['all_day']); b['dday']=bool(b['dday']); b['lunar_leap']=bool(b['lunar_leap'])
            if b['all_day']: continue
            start=self.occurrence(b,now)
            if start is not None:
                active.append({**b,'occurrence_start':start,'occurrence_end':min(start+b['duration'],calendar_io.block_bounds(b)[1])})
        active.sort(key=lambda b:(b['priority'],b['occurrence_start'],b['id']),reverse=True)
        return {'blocks':blocks,'active':active[0] if active else None,'active_blocks':active,'active_classes':self.active_classes(now),'plan_status':self.plan_status(now),'server_time':now}
    def dday_items(self,now=None):
        now=int(time.time()) if now is None else now
        today=datetime.fromtimestamp(now,KST).date()
        result=[]
        with self.db() as db:
            blocks=db.execute('SELECT * FROM time_blocks WHERE all_day=1 AND dday=1').fetchall()
        blocks=[dict(b) for b in blocks]+calendar_io.set_dday_blocks(self,today.isoformat())
        for b in blocks:
            first=datetime.fromtimestamp(b['start_at'],KST).date()
            length=timedelta(days=b['duration']//86400)
            starts=[first]
            if b['repeat']=='lunar_yearly':
                starts=lunar_occurrences(first,b['lunar_month'],b['lunar_day'],bool(b['lunar_leap']),today.year-2,2050)
            elif b['repeat']=='yearly':
                starts=[]
                for year in range(max(first.year,today.year-1),max(first.year,today.year)+9):
                    try: starts.append(first.replace(year=year))
                    except ValueError: pass
            if b.get('range_last') and today.isoformat()>b['range_last']:continue
            possible=[d for d in starts if (not b.get('range_last') or d.isoformat()<=b['range_last']) and (not b.get('range_first') or (d+length-timedelta(days=1)).isoformat()>=b['range_first']) and d+length>today and (not b.get('set_first') or d.isoformat()>=b['set_first']) and (not b.get('set_last') or d.isoformat()<=b['set_last'])]
            if not possible: continue
            start=min(possible); end=start+length-timedelta(days=1)
            days=(start-today).days
            if days>b['dday_days']: continue
            due=int(datetime.combine(start,datetime.min.time(),KST).timestamp())
            result.append(dict(id=b['id'],title=b['title'],theme=b['theme'],due=due,start_day=start.isoformat(),
                               end_day=end.isoformat(),days_left=days,dday='진행 중' if days<=0 and end>start else self.deadline_label(days),done=0))
        return dict(items=sorted(result,key=lambda r:(r['due'],r['id'])),server_time=now)
    def wake_schedule(self,now=None):
        """Find planned sleep ends, including sleep across midnight and active sets."""
        now=int(time.time()) if now is None else now
        today=datetime.fromtimestamp(now,KST).date()
        names={'수면','취침','취침시간','수면시간','취침예정','취침예정시간','잠자기','잠','sleep','bedtime','sleeping'}
        def is_sleep(value):
            return ''.join(str(value).casefold().split()) in names
        spans=set()
        for offset in range(-1,8):
            day=today+timedelta(days=offset)
            for r in self.agenda(day.isoformat(),include_finished=True)['items']:
                if r['source'] not in ('block','plan') or r.get('all_day') or r.get('skipped'):continue
                if r['end']<=r['start']:continue
                if is_sleep(r['title']) or is_sleep(r['theme'].split(' / ')[-1]):
                    spans.add((r['start'],r['end']))
        merged=[]
        for start,end in sorted(spans):
            if merged and start<=merged[-1][1]:
                merged[-1][1]=max(merged[-1][1],end)
            else:merged.append([start,end])
        horizon=int(datetime.combine(today+timedelta(days=7),datetime.min.time(),KST).timestamp())
        # A short lookback lets a previously scheduled alarm survive a poll at its exact boundary.
        return dict(items=[dict(start=start,end=end) for start,end in merged if now-120<=end<horizon],server_time=now)
    def current_schedule(self,now=None):
        now=int(time.time()) if now is None else now
        day=datetime.fromtimestamp(now,KST).date().isoformat()
        rows=[r for r in self.agenda(day)['items'] if not r.get('completed') and not r.get('skipped') and not r.get('all_day') and r.get('completion_key')]
        active=[r for r in rows if r['start']<=now<r['end']]
        future=[r for r in rows if r['start']>now]
        if not future:
            tomorrow=(date.fromisoformat(day)+timedelta(days=1)).isoformat()
            future=[r for r in self.agenda(tomorrow)['items'] if not r.get('completed') and not r.get('skipped') and not r.get('all_day') and r.get('completion_key') and r['start']>now]
        return dict(day=day,active=active[0] if active else None,next=future[0] if future else None,server_time=now)
    def focus_state(self,now=None):
        state=self.blocks(now)
        plan=state['plan_status']
        with self.db() as db:
            done={r['key'] for r in db.execute("SELECT key FROM occurrence_completions WHERE key LIKE 'block:%'")}
        active=[b for b in state['active_blocks'] if 'block:'+b['id']+':'+str(b['occurrence_start']) not in done]
        at=state['server_time']; day=datetime.fromtimestamp(at,KST).date().isoformat()
        for r in self.agenda(day)['items']:
            if r.get('set_id') and r['source']!='class' and not r.get('completed') and not r.get('all_day') and not r.get('skipped') and r['start']<=at<r['end']:
                active.append(dict(r,occurrence_start=r['start'],occurrence_end=r['end']))
        return dict(version=VERSION,server_time=state['server_time'],active_blocks=active,
                    plan_status=dict(planned_focus=plan['planned_focus'],night=plan['night']))
    @staticmethod
    def deadline_label(days):
        return 'D-day' if days==0 else f'D-{days}' if days>0 else f'D+{-days}'
    @staticmethod
    def reminder_due(due,offset):
        local=datetime.fromtimestamp(due,KST)
        day=local.date()-timedelta(days=offset)
        morning=int(datetime.combine(day,datetime.min.time(),KST).timestamp())+9*3600
        return min(morning,due)
    def save_deadline(self,title,category,course,due,notes,offsets,deadline_id=None):
        if not isinstance(title,str) or not title.strip() or len(title)>100: raise ValueError('제목은 1~100자')
        if category not in ('exam','assignment','semester','other'): raise ValueError('분류 확인')
        if not isinstance(course,str) or len(course)>80: raise ValueError('과목명은 최대 80자')
        if type(due) is not int or not 946684800<=due<=4102444800: raise ValueError('날짜/시간 확인')
        if not isinstance(notes,str) or len(notes)>1000: raise ValueError('메모는 최대 1000자')
        if not isinstance(offsets,list) or len(offsets)>10 or any(type(x) is not int or not 0<=x<=365 for x in offsets): raise ValueError('알림은 0~365일 전, 최대 10개')
        if deadline_id is not None and (not isinstance(deadline_id,str) or not deadline_id): raise ValueError('id 필요')
        values=(title.strip(),category,course.strip(),due,notes,json.dumps(sorted(set(offsets))))
        with self.db() as db:
            db.execute('BEGIN IMMEDIATE')
            if deadline_id is None:
                if db.execute('SELECT COUNT(*) FROM deadlines').fetchone()[0]>=200: raise ValueError('최대 200개, 완료 항목을 정리하세요')
                deadline_id=uuid.uuid4().hex
                db.execute('INSERT INTO deadlines VALUES(?,?,?,?,?,?,?,0)',(deadline_id,*values))
            elif not db.execute('UPDATE deadlines SET title=?,category=?,course=?,due=?,notes=?,offsets=? WHERE id=?',(*values,deadline_id)).rowcount:
                return None
            db.execute('DELETE FROM deliveries WHERE schedule_id=? AND ack IS NULL',('deadline:'+deadline_id,))
        return deadline_id
    def finish_deadline(self,deadline_id,done):
        if type(done) is not bool: raise ValueError('완료 상태 확인')
        with self.db() as db:
            db.execute('BEGIN IMMEDIATE')
            changed=db.execute('UPDATE deadlines SET done=? WHERE id=?',(int(done),deadline_id)).rowcount
            if done: db.execute('DELETE FROM deliveries WHERE schedule_id=? AND ack IS NULL',('deadline:'+deadline_id,))
            return changed>0
    def delete_deadline(self,deadline_id):
        with self.db() as db:
            db.execute('BEGIN IMMEDIATE')
            changed=db.execute('DELETE FROM deadlines WHERE id=?',(deadline_id,)).rowcount
            db.execute('DELETE FROM deliveries WHERE schedule_id=? AND ack IS NULL',('deadline:'+deadline_id,))
            return changed>0
    def deadlines(self,now=None):
        now=int(time.time()) if now is None else now
        today=datetime.fromtimestamp(now,KST).date()
        with self.db() as db:
            rows=[dict(r) for r in db.execute('SELECT * FROM deadlines ORDER BY done,due,id')]
        for row in rows:
            days=(datetime.fromtimestamp(row['due'],KST).date()-today).days
            row.update(offsets=json.loads(row['offsets']),days_left=days,dday=self.deadline_label(days),
                       overdue=not row['done'] and row['due']<now)
        return {'deadlines':rows,'server_time':now}
    def tick(self, now=None):
        now=int(time.time()) if now is None else now
        calendar_io.finish_sets(self,now)
        days={datetime.fromtimestamp(x,KST).date().isoformat() for x in (now,now-EXPIRY)}
        set_events={}
        for day in days:
            if not calendar_io.active_sets(self,day):continue
            for r in self.agenda(day)['items']:
                if r.get('set_id') and not r.get('all_day') and not r.get('skipped') and not r.get('completed') and now-EXPIRY<=r['start']<=now:
                    sid='set:'+r['set_id']+':'+r['source']+':'+r['id']
                    set_events[(sid,r['start'])]=r
        with self.db() as db:
            db.execute('BEGIN IMMEDIATE')
            for s in db.execute('SELECT * FROM schedules WHERE active=1 AND next_at<=?',(now,)).fetchall():
                due=s['next_at']; p=s['period']
                if p: due += ((now-due)//p)*p  # coalesce missed recurring events
                if now-due<=EXPIRY:
                    eid=hashlib.sha256(f"{s['id']}:{due}".encode()).hexdigest()
                    db.execute('INSERT OR IGNORE INTO deliveries VALUES(?,?,?,?,?,NULL)',(eid,s['id'],s['title'],s['body'],due))
                db.execute('UPDATE schedules SET next_at=?,active=? WHERE id=?',(due+p if p else due,int(bool(p)),s['id']))
            for item in db.execute('SELECT * FROM deadlines WHERE done=0'):
                migrated=db.execute('SELECT block_id FROM migrated_deadlines WHERE id=?',(item['id'],)).fetchone()
                if migrated:
                    block=db.execute('SELECT * FROM time_blocks WHERE id=?',(migrated['block_id'],)).fetchone()
                    if not block or not block['all_day'] or block['repeat']!='once' or datetime.fromtimestamp(block['start_at'],KST).date()!=datetime.fromtimestamp(item['due'],KST).date(): continue
                sid='deadline:'+item['id']
                for offset in json.loads(item['offsets']):
                    due=self.reminder_due(item['due'],offset)
                    if now-EXPIRY<=due<=now:
                        eid=hashlib.sha256(f"{sid}:{due}".encode()).hexdigest()
                        title=f"{self.deadline_label(offset)} · {item['title']}"
                        body=(item['course']+' · ' if item['course'] else '')+datetime.fromtimestamp(item['due'],KST).strftime('%Y-%m-%d %H:%M KST')
                        db.execute('INSERT OR IGNORE INTO deliveries VALUES(?,?,?,?,?,NULL)',(eid,sid,title,body,due))
            # Existing notification IDs remain stable; one start notice per occurrence.
            for b in db.execute('SELECT * FROM time_blocks').fetchall():
                if b['range_last'] and datetime.fromtimestamp(now,KST).date().isoformat()>b['range_last']:continue
                for due in self.block_starts(b,now-EXPIRY,now+1):
                    sid='block:'+b['id']
                    eid=hashlib.sha256(f"{sid}:{due}".encode()).hexdigest()
                    db.execute('INSERT OR IGNORE INTO deliveries VALUES(?,?,?,?,?,NULL)',(eid,sid,b['title'],b['theme']+' · 일정 시작',due))
            for c in db.execute('SELECT * FROM timetable').fetchall():
                for day in {datetime.fromtimestamp(now,KST).date(),datetime.fromtimestamp(now-EXPIRY,KST).date()}:
                    ds=day.isoformat()
                    due=int(datetime.combine(day,datetime.min.time(),KST).timestamp())+c['start_min']*60
                    if c['first_date']<=ds<=c['last_date'] and c['days']&(1<<day.weekday()) and now-EXPIRY<=due<=now and not db.execute('SELECT 1 FROM class_exceptions WHERE class_id=? AND day=?',(c['id'],ds)).fetchone():
                        sid='class:'+c['id']; eid=hashlib.sha256(f"{sid}:{due}".encode()).hexdigest()
                        db.execute('INSERT OR IGNORE INTO deliveries VALUES(?,?,?,?,?,NULL)',(eid,sid,c['title'],'수업 시작 · '+c['location'],due))
            today=datetime.fromtimestamp(now,KST).date().isoformat()
            enabled={r['branch_id'] for r in db.execute("SELECT branch_id FROM calendar_sets WHERE enabled=1 AND (first_day='' OR first_day<=?) AND (last_day='' OR last_day>=?)",(today,today))}
            for (sid,due),r in set_events.items():
                if r['set_id'] not in enabled:continue
                eid=hashlib.sha256(f"{sid}:{due}".encode()).hexdigest()
                db.execute('INSERT OR IGNORE INTO deliveries VALUES(?,?,?,?,?,NULL)',(eid,sid,r['title'],r['theme']+' · '+r['set_name']+' · 일정 시작',due))
            for delivery in db.execute("SELECT id,schedule_id FROM deliveries WHERE ack IS NULL AND schedule_id LIKE 'set:%'").fetchall():
                if delivery['schedule_id'].split(':')[1] not in enabled:db.execute('DELETE FROM deliveries WHERE id=?',(delivery['id'],))
            db.execute('DELETE FROM deliveries WHERE due<?',(now-7*86400,))
    def pending(self, now=None):
        now=int(time.time()) if now is None else now
        self.tick(now)
        with self.db() as db:
            return [dict(r) for r in db.execute('SELECT id,schedule_id,title,body,due FROM deliveries WHERE ack IS NULL AND due BETWEEN ? AND ? ORDER BY due,id LIMIT 50',(now-EXPIRY,now))]
    def acknowledge(self, eid):
        with self.db() as db:
            return db.execute('UPDATE deliveries SET ack=COALESCE(ack,?) WHERE id=?',(int(time.time()),eid)).rowcount>0
    def cancel(self,sid):
        with self.db() as db:
            db.execute('BEGIN IMMEDIATE')
            changed=db.execute('UPDATE schedules SET active=0 WHERE id=?',(sid,)).rowcount
            db.execute('DELETE FROM deliveries WHERE schedule_id=? AND ack IS NULL',(sid,))
            return changed>0
    def status(self):
        with self.db() as db:
            return {'schedules':[dict(r) for r in db.execute('SELECT * FROM schedules ORDER BY active DESC,next_at DESC LIMIT 200')],
                'deliveries':[dict(r) for r in db.execute('SELECT * FROM deliveries ORDER BY due DESC LIMIT 50')]}

class Handler(BaseHTTPRequestHandler):
    def setup(self):
        super().setup(); self.connection.settimeout(10)
    def respond(self, status, data, content_type='application/json; charset=utf-8'):
        body=json.dumps(data,ensure_ascii=False).encode() if not isinstance(data,bytes) else data
        self.send_response(status); self.send_header('Content-Type',content_type); self.send_header('Content-Length',str(len(body)))
        self.send_header('Cache-Control','no-store'); self.send_header('X-Content-Type-Options','nosniff')
        self.send_header('Referrer-Policy','no-referrer'); self.send_header('X-Frame-Options','DENY')
        self.end_headers(); self.wfile.write(body)
    def authorized(self):
        # Compare bytes to tolerate arbitrary HTTP header input.
        return hmac.compare_digest(self.headers.get('Authorization','').encode('utf-8'),('Bearer '+self.server.token).encode())
    def do_GET(self): self.route('GET')
    def do_POST(self): self.route('POST')
    def route(self, method):
        path=urlsplit(self.path).path
        if method=='GET' and path=='/':
            return self.respond(200,HTML.read_bytes().replace(b'__MYROUTINE_VERSION__',VERSION.encode('ascii')),'text/html; charset=utf-8')
        if method=='GET' and path=='/settings':
            return self.respond(200,Path(__file__).with_name('settings.html').read_bytes().replace(b'__MYROUTINE_VERSION__',VERSION.encode('ascii')),'text/html; charset=utf-8')
        if method=='GET' and path=='/calendar':
            return self.respond(200,CALENDAR.read_bytes(),'text/html; charset=utf-8')
        if method=='GET' and path=='/timetable':
            return self.respond(200,TIMETABLE.read_bytes(),'text/html; charset=utf-8')
        if method=='GET' and path=='/deadlines':
            return self.respond(200,DEADLINES.read_bytes(),'text/html; charset=utf-8')
        if method=='GET' and path=='/sports':
            return self.respond(200,Path(__file__).with_name('sports.html').read_bytes(),'text/html; charset=utf-8')
        if method=='GET' and path=='/ledger':
            return self.respond(200,Path(__file__).with_name('ledger.html').read_bytes(),'text/html; charset=utf-8')
        if method=='GET' and path in ('/tasks','/routines','/manage'):
            return self.respond(200,Path(__file__).with_name('life.html').read_bytes(),'text/html; charset=utf-8')
        if method=='GET' and path=='/plans':
            return self.respond(200,PLANS.read_bytes(),'text/html; charset=utf-8')
        if not self.authorized(): return self.respond(401,{'error':'인증 실패'})
        s=self.server.store
        try:
            if method=='GET':
                if path=='/api/sleep/history': return self.respond(200,sleep_data.history(s))
                if path=='/api/pending': return self.respond(200,{'events':s.pending()})
                if path=='/api/status': s.tick(); return self.respond(200,s.status())
                if path=='/api/plans': return self.respond(200,s.plan_status())
                if path=='/api/plans/templates': return self.respond(200,{'templates':plan_tools.templates(s)})
                if path=='/api/macros': return self.respond(200,{'macros':s.macros()})
                if path=='/api/deadlines': return self.respond(200,s.deadlines())
                if path=='/api/timetable': return self.respond(200,{'classes':s.classes(),'exceptions':[{'id':cid,'day':day} for cid,day in sorted(s.class_exceptions())]})
                if path=='/api/calendar/branches': return self.respond(200,calendar_io.branches(s))
                if path=='/api/calendar/export': return self.respond(200,calendar_io.export_calendar(s,'json'))
                if path=='/api/dday': return self.respond(200,s.dday_items())
                if path=='/api/wake/next': return self.respond(200,s.wake_schedule())
                if path=='/api/commute/status': return self.respond(200,transit.status(s))
                if path=='/api/current': return self.respond(200,s.current_schedule())
                if path=='/api/focus': return self.respond(200,s.focus_state())
                if path=='/api/blocks': return self.respond(200,s.blocks())
                if path=='/api/themes': return self.respond(200,{'themes':s.themes()})
                if path=='/api/app-settings': return self.respond(200,{'settings':s.app_settings()})
                if path=='/api/agenda': return self.respond(200,s.agenda(datetime.now(KST).date().isoformat()))
                if path=='/api/github-sync': return self.respond(200,self.server.github_sync.status() if self.server.github_sync else {'enabled':False,'interval_minutes':5,'result':'never'})
                if path=='/api/sports/status': return self.respond(200,sports.status(s))
                if path=='/api/ledger/sync-info': return self.respond(200,ledger.sync_info(s))
                if path=='/api/life/groups': return self.respond(200,{'groups':life.options(s)})
                if path=='/api/health': return self.respond(200,{'version':VERSION,'time':int(time.time())})
            if method=='POST':
                n=int(self.headers.get('Content-Length','0'))
                if not 0<n<=(16*1024*1024+4096 if path=='/api/completion/photo' else 8*1024*1024 if path in ('/api/sleep/upload','/api/ledger/upload','/api/ledger/sync','/api/calendar/import','/api/calendar/set/replace','/api/plans','/api/plans/preview','/api/plans/templates') else 256*1024 if path in ('/api/blocks','/api/calendar/set','/api/calendar/set/move','/api/calendar/item','/api/calendar/recurrence') else 65536): return self.respond(400,{'error':'잘못된 요청 크기'})
                data=json.loads(self.rfile.read(n))
                if not isinstance(data,dict): raise ValueError('JSON 객체 필요')
                if path in ('/api/github-sync/run','/api/github-sync/settings'):
                    controller=self.server.github_sync
                    if controller is None: raise ValueError('GitHub 동기화 미설정')
                    return self.respond(200,controller.trigger() if path.endswith('/run') else controller.configure(data.get('interval_minutes'),data.get('descriptions_enabled'),data.get('commands_enabled'),data.get('selected_set')))
                if path=='/api/sleep/upload': return self.respond(200,sleep_data.upload(s,data))
                if path=='/api/sleep/detail': return self.respond(200,sleep_data.detail(s,data))
                if path=='/api/sleep/export': return self.respond(200,sleep_data.export_csv(s,data))
                if path=='/api/sleep/mood': return self.respond(200,sleep_data.mood(s,data))
                if path=='/api/sleep/delete': return self.respond(200,sleep_data.delete(s,data))
                if path=='/api/ledger/sync': return self.respond(200,ledger.sync(s,data))
                if path=='/api/ledger/upload': return self.respond(200,ledger.upload(s,data))
                if path=='/api/ledger/read': return self.respond(200,ledger.read(s,data.get('period')))
                if path=='/api/commute/query': return self.respond(200,transit.query(s,data))
                if path=='/api/calendar/export': return self.respond(200,calendar_io.export_calendar(s,data.get('format','json'),data.get('branch','main')))
                if path=='/api/calendar/import': return self.respond(201,calendar_io.stage_calendar(s,data.get('format'),data.get('content'),data.get('name','가져온 일정')))
                if path=='/api/calendar/recurrence': return self.respond(200,recurrence.change(s,data))
                if path=='/api/calendar/item': return self.respond(200,calendar_io.calendar_item(s,data))
                if path=='/api/calendar/detail': return self.respond(200,calendar_io.calendar_detail(s,data.get('branch','main'),data.get('day'),data.get('source'),data.get('id'),data.get('start')))
                if path=='/api/calendar/range': return self.respond(200,calendar_io.calendar_range(s,data.get('branch','main'),data.get('start'),data.get('days')))
                if path=='/api/calendar/set/replace': return self.respond(200,calendar_io.replace_set(s,data.get('id'),data.get('format'),data.get('content')))
                if path=='/api/calendar/set/move': return self.respond(201,calendar_io.move_main_blocks(s,data.get('ids'),data.get('name'),data.get('description','')))
                if path=='/api/calendar/set': return self.respond(200,calendar_io.configure_set(s,data.get('id'),data.get('enabled'),data.get('first_day',''),data.get('last_day',''),data.get('description')))
                if path=='/api/calendar/merge': return self.respond(200,calendar_io.merge_branch(s,data.get('id')))
                if path=='/api/calendar/discard': return self.respond(200,calendar_io.discard_branch(s,data.get('id')))
                if path=='/api/calendar/reset/prepare':
                    if data.get('branch')!='main': raise ValueError('Main만 초기화할 수 있습니다')
                    return self.respond(200,calendar_io.reset_payload(s))
                if path=='/api/calendar/reset': return self.respond(200,calendar_io.reset_main(s,data.get('branch'),data.get('confirm'),data.get('digest')))
                if path=='/api/app-settings':
                    return self.respond(200,{'settings':s.save_app_settings(data.get('values',{}),data.get('seed',{}))})
                if path=='/api/themes':
                    s.save_themes(data.get('themes')); return self.respond(200,{'themes':s.themes()})
                if path=='/api/agenda': return self.respond(200,s.agenda(data.get('day')))
                if path=='/api/outcome': return self.respond(200,s.record_outcome(data.get('day'),data.get('key'),data.get('status')))
                if path=='/api/completion': return self.respond(200,s.complete_occurrence(data.get('day'),data.get('key')))
                if path=='/api/completion/photo': return self.respond(200,s.attach_evidence(data.get('key'),data.get('jpeg'),data.get('sha256')))
                if path=='/api/review': return self.respond(200,s.review(data.get('day')))
                if path=='/api/review/photo':
                    photo=s.evidence(data.get('key'))
                    return self.respond(200,photo,'image/jpeg') if photo else self.respond(404,{'error':'사진 없음'})
                if path=='/api/timetable/skip':
                    s.skip_class(data.get('id'),data.get('day'),data.get('skip')); return self.respond(200,{'ok':True})
                if path=='/api/macros': return self.respond(200,{'macros':s.save_macros(data.get('macros'))})
                if path=='/api/life/day': return self.respond(200,life.read(s,data.get('day')))
                if path in ('/api/life/group','/api/life/item','/api/life/log','/api/life/task'): return self.respond(200,life.change(s,path.rsplit('/',1)[1],data))
                if path=='/api/habits': return self.respond(200,{'habits':s.habit_status(data.get('day'))})
                if path=='/api/habits/settings':
                    s.save_habits(data.get('settings')); return self.respond(200,{'habits':s.habit_status(data.get('day'))})
                if path=='/api/plans':
                    s.save_plan(data.get('day'),data.get('items'),data.get('confirmed'),data.get('exception',''),data.get('revision'))
                    return self.respond(200,s.plan(data['day']))
                if path=='/api/plans/get': return self.respond(200,s.plan(data.get('day')))
                if path=='/api/plans/suggest': return self.respond(200,s.draft_suggestions(data.get('day')))
                if path=='/api/sports/config': return self.respond(200,sports.config(s,data))
                if path=='/api/sports/search': return self.respond(200,sports.search(s,data))
                if path=='/api/sports/team': return self.respond(200,sports.change_team(s,data))
                if path=='/api/sports/refresh': return self.respond(200,sports.refresh_requested(s,data))
                if path=='/api/plans/transfer': return self.respond(200,plan_tools.transfer(s,data))
                if path=='/api/plans/preview': return self.respond(200,plan_tools.preview(s,data))
                if path=='/api/plans/templates': return self.respond(200,plan_tools.change_template(s,data))
                if path=='/api/deadlines':
                    did=s.save_deadline(data.get('title'),data.get('category'),data.get('course',''),data.get('due'),data.get('notes',''),data.get('offsets',[]),data.get('id'))
                    return self.respond(200 if data.get('id') else 201,{'id':did}) if did else self.respond(404,{'error':'없는 마감'})
                if path in ('/api/deadlines/done','/api/deadlines/delete'):
                    if not isinstance(data.get('id'),str): raise ValueError('id 필요')
                    ok=s.finish_deadline(data['id'],data.get('done')) if path.endswith('/done') else s.delete_deadline(data['id'])
                    return self.respond(200 if ok else 404,{'ok':ok})
                if path=='/api/timetable':
                    cid=s.save_class(data.get('title'),data.get('theme'),data.get('first_date'),data.get('last_date'),data.get('days'),data.get('start_min'),data.get('end_min'),data.get('priority',0),data.get('id'),data.get('professor'),data.get('location'),data.get('memo'))
                    return self.respond(200 if data.get('id') else 201,{'id':cid}) if cid else self.respond(404,{'error':'없는 수업'})
                if path=='/api/timetable/delete':
                    if not isinstance(data.get('id'),str): raise ValueError('id 필요')
                    ok=s.delete_class(data['id'])
                    return self.respond(200 if ok else 404,{'ok':ok})
                if path=='/api/blocks':
                    bid=s.save_block(data.get('theme'),data.get('title'),data.get('start_at'),data.get('duration'),data.get('repeat','once'),data.get('priority',0),data.get('id'),data.get('lock'),data.get('photo'),data.get('all_day',False),data.get('dday'),data.get('dday_days'),data.get('lunar_month'),data.get('lunar_day'),data.get('lunar_leap'),description=data.get('description'),routine_group=data.get('routine_group'))
                    return self.respond(200 if data.get('id') else 201,{'id':bid}) if bid else self.respond(404,{'error':'없는 시간 블록'})
                if path=='/api/blocks/delete':
                    if not isinstance(data.get('id'),str): raise ValueError('id 필요')
                    ok=s.delete_block(data['id'])
                    return self.respond(200 if ok else 404,{'ok':ok})
                if path=='/api/schedules':
                    sid=s.add(data.get('title'),data.get('body',''),data.get('due'),data.get('period',0)); s.tick()
                    return self.respond(201,{'id':sid})
                if path=='/api/cancel':
                    if not isinstance(data.get('id'),str): raise ValueError('id 필요')
                    ok=s.cancel(data['id']); return self.respond(200 if ok else 404,{'ok':ok})
                if path=='/api/ack':
                    if not isinstance(data.get('id'),str): raise ValueError('id 필요')
                    ok=s.acknowledge(data['id']); return self.respond(200 if ok else 404,{'ok':ok})
            return self.respond(404,{'error':'없는 경로'})
        except (PlanConflict,plan_tools.PlanTransferConflict) as e: return self.respond(409,{'error':str(e)})
        except (ValueError,TypeError,OverflowError,UnicodeError,KeyError,AttributeError) as e: return self.respond(400,{'error':str(e)})
        except (transit.TransitError,sports.SportsError) as e: return self.respond(503,{'error':str(e)})
        except sqlite3.Error: return self.respond(503,{'error':'DB 오류; 재시도 필요'})
    def log_message(self,fmt,*args):
        # Don't log bearer keys or request bodies.
        # Invalid request lines may be rejected before parse_request sets path.
        if not getattr(self,'path','').startswith('/api/ledger/') and getattr(self, 'path', None) not in ('/api/pending','/api/ack','/api/commute/status','/api/commute/query'):
            super().log_message(fmt,*args)

class Server(ThreadingHTTPServer):
    daemon_threads=True
    def __init__(self,addr,store,token):
        super().__init__(addr,Handler); self.store=store; self.token=token; self.github_sync=None

def load_token(directory):
    path=directory/'token.txt'
    try:
        fd=os.open(path,os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600)
        with os.fdopen(fd,'w') as f: f.write(secrets.token_hex(32)+'\n')
    except FileExistsError: pass
    token=path.read_text().strip()
    if len(token)!=64 or any(c not in '0123456789abcdefABCDEF' for c in token):
        raise ValueError('token.txt must contain exactly 64 hexadecimal characters')
    return token

def main():
    p=argparse.ArgumentParser(); p.add_argument('--host',default='127.0.0.1'); p.add_argument('--port',type=int,default=8765); p.add_argument('--data',type=Path,default=Path.home()/'.myroutine'); args=p.parse_args()
    args.data.mkdir(parents=True,exist_ok=True,mode=0o700)
    store=Store(args.data/'routine.sqlite3'); token=load_token(args.data)
    server=Server((args.host,args.port),store,token); stop=threading.Event()
    def scheduler():
        while not stop.is_set():
            try: store.tick()
            except sqlite3.Error as e: print('DB scheduler error:',e,flush=True)
            stop.wait(2)
    threading.Thread(target=scheduler,daemon=True).start()
    sports.start(store,stop)
    server.github_sync=github_sync.start(store,args.data,stop,KST)
    print(f'MyRoutine v{VERSION} | http://{args.host}:{args.port}/\nToken file: {args.data / "token.txt"}',flush=True)
    try: server.serve_forever()
    except KeyboardInterrupt: pass
    finally: stop.set(); server.server_close()
if __name__=='__main__': main()
