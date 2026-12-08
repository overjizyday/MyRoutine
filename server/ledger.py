"""Authenticated read-only server mirror of a single device's private ledger."""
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
    with closing(connect(store)) as db:
        row=db.execute("SELECT content FROM mirror WHERE id=1").fetchone()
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
    return dict(rows=rows,fixed=data["fixed"],income=income,expense=expense,actual_fixed=actual_fixed,annual=annual,planned=planned,pending=sum(not r["reviewed"] for r in data["rows"]),categories=groups)
