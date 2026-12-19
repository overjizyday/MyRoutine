"""Authenticated ledger mirror and loss-aware per-record synchronization."""
import json, os, re, sqlite3
from pathlib import Path
from datetime import datetime, timezone, timedelta
from contextlib import closing
KST=timezone(timedelta(hours=9))
MAX=20000
def text(v,n,empty=False):
    if not isinstance(v,str) or len(v)>n or (not empty and not v.strip()): raise ValueError("가계부 입력 형식")
    return v
def num(v,lo,hi):
    if type(v) is not int or not lo<=v<=hi: raise ValueError("가계부 숫자 범위")
    return v
def boolean(v):
    if type(v) is not bool: raise ValueError("가계부 상태 형식")
    return v
def sanitize(v,n,empty=False):
    v=text(v,n,empty)
    return re.sub(r"\d(?:[\s-]*\d){3,}","****",v)
def normalize(data):
    owner=text(data["owner"],64)
    if not re.fullmatch(r"[0-9a-f-]{36}",owner):raise ValueError("기기 식별 형식")
    revision=num(data["revision"],0,2**53-1)
    rows=data["rows"];fixed=data["fixed"]
    if not isinstance(rows,list) or len(rows)>MAX or not isinstance(fixed,list) or len(fixed)>1000: raise ValueError("가계부 크기 한도")
    entries=[];ids=set()
    for r in rows:
        i=num(r["id"],1,2**53-1)
        if i in ids:raise ValueError("중복 거래")
        ids.add(i)
        category=sanitize(r["category"],40)
        note=sanitize(r["note"],500,True)
        if r["direction"] not in ("입금","출금"):raise ValueError("입출금 구분")
        reviewed=boolean(r["reviewed"])
        if reviewed and category=="미분류" and not note.strip():raise ValueError("미분류 설명 필요")
        entries.append(dict(id=i,at=num(r["at"],0,4102444800000),direction=r["direction"],amount=num(r["amount"],1,999999999999),merchant=sanitize(r["merchant"],120),category=category,note=note,reviewed=reviewed,fixed=boolean(r["fixed"]),source=text(r["source"],30)))
    rules=[];ids=set()
    for r in fixed:
        i=num(r["id"],1,2**53-1)
        if i in ids or r["cycle"] not in ("monthly","yearly"):raise ValueError("고정비 형식")
        ids.add(i)
        rules.append(dict(id=i,name=sanitize(r["name"],120),amount=num(r["amount"],1,999999999999),cycle=r["cycle"],month=num(r["month"],1,12),day=num(r["day"],1,31)))
    return owner,revision,dict(rows=entries,fixed=rules)
def connect(store):
    directory=Path(store.path).parent
    path=directory/"ledger.sqlite3"
    fd=os.open(path,os.O_CREAT|os.O_RDWR,0o600)
    os.close(fd);os.chmod(path,0o600)
    db=sqlite3.connect(path,timeout=10)
    db.execute("CREATE TABLE IF NOT EXISTS mirror(id INTEGER PRIMARY KEY CHECK(id=1), owner TEXT NOT NULL, revision INTEGER NOT NULL, content TEXT NOT NULL)")
    return db
def upload(store,data):
    owner,revision,body=normalize(data)
    with closing(connect(store)) as db,db:
        db.execute("BEGIN IMMEDIATE")
        sync_tables(db)
        if db.execute("SELECT 1 FROM sync_state WHERE id=1").fetchone():return dict(ok=False,upgrade_required=True)
        row=db.execute("SELECT owner,revision FROM mirror WHERE id=1").fetchone()
        if row and row[0]!=owner:return dict(ok=False,conflict=True)
        if not row or revision>row[1]:
            db.execute("INSERT INTO mirror VALUES(1,?,?,?) ON CONFLICT(id) DO UPDATE SET owner=excluded.owner,revision=excluded.revision,content=excluded.content",(owner,revision,json.dumps(body,ensure_ascii=False,separators=(",",":"))))
        if row and revision<row[1]:return dict(ok=False,conflict=True)
        return dict(ok=True,revision=revision)
def read(store,period):
    if not isinstance(period,str) or not re.fullmatch(r"\d{4}(?:-\d{2})?",period):raise ValueError("조회 기간 확인")
    year=int(period[:4])
    if not 1970<=year<=2099:raise ValueError("조회 연도 확인")
    if len(period)==7 and not 1<=int(period[5:])<=12:raise ValueError("조회 월 확인")
    with closing(connect(store)) as db,db:
        sync_tables(db)
        row=db.execute("SELECT content FROM sync_state WHERE id=1").fetchone() or db.execute("SELECT content FROM mirror WHERE id=1").fetchone()
    data=json.loads(row[0]) if row else dict(rows=[],fixed=[])
    rows=[r for r in data["rows"] if datetime.fromtimestamp(r["at"]/1000,KST).strftime("%Y-%m").startswith(period)]
    rows.sort(key=lambda r:(r["at"],r["id"]),reverse=True)
    income=sum(r["amount"] for r in rows if r["direction"]=="입금")
    expense=sum(r["amount"] for r in rows if r["direction"]=="출금")
    actual_fixed=sum(r["amount"] for r in rows if r["direction"]=="출금" and r["fixed"])
    groups={}
    for r in rows:
        if r["direction"]=="출금":groups[r["category"]]=groups.get(r["category"],0)+r["amount"]
    annual=sum(r["amount"]*(12 if r["cycle"]=="monthly" else 1) for r in data["fixed"])
    planned=annual if len(period)==4 else sum(r["amount"] for r in data["fixed"] if r["cycle"]=="monthly" or r["month"]==int(period[5:]))
    return dict(rows=rows,fixed=data["fixed"],income=income,expense=expense,actual_fixed=actual_fixed,annual=annual,planned=planned,pending=sum(not r["reviewed"] for r in data["rows"]),categories=groups,**personal_totals(rows))

# v2: per-record synchronization. Local integer IDs are display-only; UID is
# stable across devices. Tombstones prevent a previously deleted row returning.
import hashlib, uuid
SYNC_LIMIT=8*1024*1024
KINDS=('rows','fixed')
def uid(value):
    if not isinstance(value,str) or not re.fullmatch(r'[A-Za-z0-9:-]{1,100}',value):raise ValueError('가계부 기록 ID 확인')
    return value

def settlement(value, amount, direction):
    if value is None:
        if amount<1:raise ValueError('거래 금액 확인')
        return None
    if not isinstance(value,dict) or direction!='출금':raise ValueError('공동 정산 형식')
    total=num(value.get('total'),1,999999999999); shares=value.get('shares')
    if not isinstance(shares,list) or not 2<=len(shares)<=30:raise ValueError('정산 참여자 2~30명')
    payer=num(value.get('payer'),0,len(shares)-1)
    if amount!=(total if payer==0 else 0):raise ValueError('내 결제 금액과 총 정산 금액 확인')
    mode=value.get('mode','amount')
    if mode not in ('equal','amount','ratio'):raise ValueError('정산 분할 방식')
    clean=[]; names=set()
    for index,p in enumerate(shares):
        name=sanitize(p.get('name'),50).strip()
        if not name or name in names or (index==0 and name!='나') or (index!=0 and name=='나'):raise ValueError('정산 참여자 이름 확인')
        names.add(name)
        clean.append(dict(name=name,share=num(p.get('share'),0,total),settled=boolean(p.get('settled',False))))
    if sum(p['share'] for p in clean)!=total:raise ValueError('정산 분할 금액의 합 확인')
    return dict(total=total,payer=payer,mode=mode,shares=clean)

def row_v2(r,kind):
    if not isinstance(r,dict):raise ValueError('가계부 기록 형식')
    meta=dict(uid=uid(r.get('uid')),modified=num(r.get('modified'),0,4102444800000),legacy_rev=num(r.get('legacy_rev',0),0,2**53-1))
    ident=num(r.get('id'),1,2**53-1)
    if kind=='rows':
        category=sanitize(r.get('category'),40);note=sanitize(r.get('note'),500,True)
        direction=r.get('direction');reviewed=boolean(r.get('reviewed'))
        if direction not in ('입금','출금') or reviewed and category=='미분류' and not note.strip():raise ValueError('거래 분류 확인')
        amount=num(r.get('amount'),0,999999999999)
        split=settlement(r.get('settlement'),amount,direction)
        return dict(id=ident,at=num(r.get('at'),0,4102444800000),direction=direction,amount=amount,merchant=sanitize(r.get('merchant'),120),category=category,note=note,reviewed=reviewed,fixed=boolean(r.get('fixed')),source=text(r.get('source'),30),settlement=split,**meta)
    if kind=='fixed':
        if r.get('cycle') not in ('monthly','yearly'):raise ValueError('고정비 주기 확인')
        return dict(id=ident,name=sanitize(r.get('name'),120),amount=num(r.get('amount'),1,999999999999),cycle=r['cycle'],month=num(r.get('month'),1,12),day=num(r.get('day'),1,31),**meta)
    raise ValueError('기록 종류')

def v2_body(data):
    owner=text(data.get('owner'),64)
    if not re.fullmatch(r'[0-9a-f-]{36}',owner):raise ValueError('기기 식별 형식')
    revision=num(data.get('revision'),0,2**53-1)
    out=dict(rows=[],fixed=[],deleted=[])
    for kind,limit in [('rows',MAX),('fixed',1000)]:
        values=data.get(kind)
        if not isinstance(values,list) or len(values)>limit:raise ValueError('가계부 크기 한도')
        ids=set()
        for r in values:
            clean=row_v2(r,kind)
            if clean['uid'] in ids:raise ValueError('중복 기록 ID')
            ids.add(clean['uid']);out[kind].append(clean)
    deleted=data.get('deleted',[])
    if not isinstance(deleted,list) or len(deleted)>50000:raise ValueError('삭제 기록 한도')
    for d in deleted:
        kind=d.get('kind')
        if kind not in KINDS:raise ValueError('삭제 기록 종류')
        out['deleted'].append(dict(kind=kind,uid=uid(d.get('uid')),modified=num(d.get('modified'),1,4102444800000)))
    return owner,revision,out

def sync_tables(db):
    db.execute('CREATE TABLE IF NOT EXISTS sync_meta(id INTEGER PRIMARY KEY CHECK(id=1),server_id TEXT NOT NULL)')
    db.execute('INSERT OR IGNORE INTO sync_meta VALUES(1,?)',(str(uuid.uuid4()),))
    db.execute('CREATE TABLE IF NOT EXISTS sync_state(id INTEGER PRIMARY KEY CHECK(id=1),generation INTEGER NOT NULL,content TEXT NOT NULL)')
    db.execute('CREATE TABLE IF NOT EXISTS sync_conflicts(kind TEXT NOT NULL,uid TEXT NOT NULL,signature TEXT NOT NULL,content TEXT NOT NULL,PRIMARY KEY(kind,uid,signature))')

def sync_info(store):
    with closing(connect(store)) as db,db:
        sync_tables(db)
        sid=db.execute('SELECT server_id FROM sync_meta WHERE id=1').fetchone()[0]
        state=db.execute('SELECT generation FROM sync_state WHERE id=1').fetchone()
        return dict(server_id=sid,generation=state[0] if state else 0,protocol=2)

def legacy_state(db):
    row=db.execute('SELECT owner,revision,content FROM mirror WHERE id=1').fetchone()
    out=dict(rows=[],fixed=[],deleted=[],aliases={})
    if row:
        owner,revision,content=row
        body=json.loads(content)
        for kind in KINDS:
            for r in body[kind]:
                out[kind].append(row_v2(dict(r,uid=owner+':'+('r' if kind=='rows' else 'f')+':'+str(r['id']),modified=0,legacy_rev=revision),kind))
    return out

def canonical_content(r):
    return json.dumps({k:v for k,v in r.items() if k not in ('id','uid','modified','legacy_rev')},ensure_ascii=False,sort_keys=True,separators=(',',':'))

def identity(r,kind):
    if kind=='rows':return (r['at'],r['direction'],r['amount'],r['merchant'])
    return (r['name'],r['amount'],r['cycle'],r['month'],r['day'])

def merge_sync(local,remote):
    """Union independent records; deletion wins at same/newer timestamp.
    For legacy records, revision is comparable only for the same UID lineage.
    Exact, unambiguous legacy duplicates across owners acquire a canonical alias."""
    result=dict(rows=[],fixed=[],deleted=[],aliases=dict(remote.get('aliases',{})))
    conflicts=[]
    for kind in KINDS:
        records={r['uid']:r.copy() for r in remote.get(kind,[])}
        aliases=result['aliases']
        def canonical(key):
            return aliases.get(kind+':'+key,key)
        incoming=[dict(r,uid=canonical(r['uid'])) for r in local[kind]]
        # Pair exact matches only when each side has exactly one unmatched record
        # and at least one is legacy. Never collapse two equal entries in one ledger.
        from collections import defaultdict
        old_by=defaultdict(list);new_by=defaultdict(list)
        seen_in={r['uid'] for r in incoming}
        for key,r in records.items():
            if key not in seen_in:old_by[canonical_content(r)].append(r)
        for r in incoming:
            if r['uid'] not in records:new_by[canonical_content(r)].append(r)
        for value,group in new_by.items():
            existing=old_by.get(value,[])
            if len(group)==len(existing)==1 and group[0]['modified']==existing[0]['modified']==0:
                a,b=group[0],existing[0]
                aliases[kind+':'+a['uid']]=b['uid'];a['uid']=b['uid']
        for r in incoming:
            key=r['uid'];prior=records.get(key)
            if not prior:records[key]=r;continue
            if canonical_content(prior)==canonical_content(r):
                if (r['modified'],r['legacy_rev'])>(prior['modified'],prior['legacy_rev']):records[key]=r
                continue
            # Old SQLite IDs were reusable. If both copies predate per-record
            # timestamps and represent different transactions, keep both.
            if prior['modified']==r['modified']==0 and identity(prior,kind)!=identity(r,kind):
                newer,older=(r,prior) if (r['legacy_rev'],canonical_content(r))>(prior['legacy_rev'],canonical_content(prior)) else (prior,r)
                records[key]=newer
                fork='legacy:'+hashlib.sha256((key+'\n'+canonical_content(older)).encode()).hexdigest()
                records.setdefault(fork,dict(older,uid=fork))
                conflicts.append((kind,key,canonical_content(older)));continue
            a=(prior['modified'],prior['legacy_rev']);b=(r['modified'],r['legacy_rev'])
            if b>a:records[key]=r
            elif b==a:
                if canonical_content(r)>canonical_content(prior):records[key]=r;loser=prior
                else:loser=r
                conflicts.append((kind,key,canonical_content(loser)))
        tomb={}
        for d in remote.get('deleted',[])+local['deleted']:
            if d['kind']!=kind:continue
            key=canonical(d['uid']);tomb[key]=max(tomb.get(key,0),d['modified'])
        for key,modified in tomb.items():
            if key in records and records[key]['modified']<=modified:records.pop(key)
            result['deleted'].append(dict(kind=kind,uid=key,modified=modified))
        result[kind]=sorted(records.values(),key=lambda r:r['uid'])
    if len(result['rows'])>MAX or len(result['fixed'])>1000 or len(result['deleted'])>50000 or len(result['aliases'])>50000:raise ValueError('병합 후 가계부 크기 한도')
    return result,conflicts

def sync(store,data):
    owner,revision,local=v2_body(data)
    with closing(connect(store)) as db,db:
        sync_tables(db)
        db.execute('BEGIN IMMEDIATE') if not db.in_transaction else None
        sid=db.execute('SELECT server_id FROM sync_meta WHERE id=1').fetchone()[0]
        if data.get('server_id')!=sid:raise ValueError('서버 식별이 변경되었습니다. 다시 연결하세요.')
        prior=db.execute('SELECT generation,content FROM sync_state WHERE id=1').fetchone()
        remote=json.loads(prior[1]) if prior else legacy_state(db)
        merged,conflicts=merge_sync(local,remote)
        content=json.dumps(merged,ensure_ascii=False,sort_keys=True,separators=(',',':'))
        generation=(prior[0] if prior else 0) + (0 if prior and content==prior[1] else 1)
        response=dict(ok=True,protocol=2,server_id=sid,revision=revision,generation=generation,rows=merged['rows'],fixed=merged['fixed'],deleted=merged['deleted'])
        if len(content.encode())>SYNC_LIMIT or len(json.dumps(response,ensure_ascii=False,separators=(',',':')).encode())>SYNC_LIMIT:raise ValueError('병합 후 8MB 한도 초과')
        for kind,key,record in conflicts:
            db.execute('INSERT OR IGNORE INTO sync_conflicts VALUES(?,?,?,?)',(kind,key,hashlib.sha256(record.encode()).hexdigest(),record))
        response['conflicts']=db.execute('SELECT COUNT(*) FROM sync_conflicts').fetchone()[0]
        db.execute('INSERT INTO sync_state VALUES(1,?,?) ON CONFLICT(id) DO UPDATE SET generation=excluded.generation,content=excluded.content',(generation,content))
        return response

def personal_totals(rows):
    expense=receivable=payable=0;people={}
    for r in rows:
        if r['direction']!='출금':continue
        split=r.get('settlement')
        if not split:
            if r['category']!='정산':expense+=r['amount']
            continue
        shares=split['shares'];payer=split['payer'];expense+=shares[0]['share']
        if payer==0:
            for p in shares[1:]:
                if not p['settled']:
                    receivable+=p['share'];entry=people.setdefault(p['name'],dict(receivable=0,payable=0));entry['receivable']+=p['share']
        elif not shares[0]['settled']:
            payable+=shares[0]['share'];entry=people.setdefault(shares[payer]['name'],dict(receivable=0,payable=0));entry['payable']+=shares[0]['share']
    return dict(personal_expense=expense,receivable=receivable,payable=payable,settlement_people=people)
