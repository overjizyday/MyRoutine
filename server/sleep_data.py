"""Private single-user sleep records. Measurements are experimental proxies."""
import csv, io, math, hashlib, time

def init(db):
    db.execute("CREATE TABLE IF NOT EXISTS sleep_deleted(id TEXT PRIMARY KEY)")
    db.execute("CREATE TABLE IF NOT EXISTS sleep_sessions(id TEXT PRIMARY KEY, due INTEGER NOT NULL, csv TEXT NOT NULL, digest TEXT NOT NULL, saved INTEGER NOT NULL, mood INTEGER)")

def upload(store, data):
    raw=data.get('csv')
    if not isinstance(raw,str) or not 1<=len(raw.encode())<=512000: raise ValueError('invalid sleep CSV size')
    rows=list(csv.reader(io.StringIO(raw)))
    if len(rows)<2 or len(rows)>1502 or len(rows[0])!=2 or rows[0][0]!='due': raise ValueError('invalid sleep CSV')
    due=int(rows[0][1])
    if not 946684800000<=due<=4102444800000: raise ValueError('invalid due')
    if rows[1]!=['time_ms','kind','estimate','motion_samples','moving_samples','hr_samples','mean_bpm','baseline_bpm','consecutive','reason']: raise ValueError('invalid header')
    for row in rows[2:]:
        if len(row)!=len(rows[1]) or not due-86400000<=int(row[0])<=due+86400000: raise ValueError('invalid row')
        if row[1] not in ('minute','start','sensor','wake','stop','error','link','phone','onset'): raise ValueError('invalid row kind')
        if row[2] not in ('light','deep','uncertain','unknown','pre_sleep','awake'): raise ValueError('invalid stage')
        if min(map(int,row[3:6]))<0 or int(row[4])>int(row[3]): raise ValueError('invalid samples')
        for v in row[6:8]:
            x=float(v)
            if not math.isnan(x) and not 35<=x<=150: raise ValueError('invalid heart rate')
        if row[1]=='minute':
            if min(map(int,row[3:6]))<0 or int(row[4])>int(row[3]): raise ValueError('invalid samples')
            for v in row[6:8]:
                x=float(v)
                if not math.isnan(x) and not 35<=x<=150: raise ValueError('invalid heart rate')
    digest=hashlib.sha256(raw.encode()).hexdigest()
    sid=str(due)
    with store.db() as db:
        init(db)
        if db.execute('SELECT 1 FROM sleep_deleted WHERE id=?',(sid,)).fetchone(): return {'ok':True,'id':sid,'digest':digest,'deleted':True}
        old=db.execute('SELECT csv,digest FROM sleep_sessions WHERE id=?',(sid,)).fetchone()
        if old and old['digest']!=digest and not raw.startswith(old['csv']):
            if old['csv'].startswith(raw): return {'ok':True,'id':sid,'digest':digest}
            raise ValueError('conflicting session')
        db.execute('INSERT INTO sleep_sessions(id,due,csv,digest,saved) VALUES(?,?,?,?,?) ON CONFLICT(id) DO UPDATE SET csv=excluded.csv,digest=excluded.digest,saved=excluded.saved',(sid,due,raw,digest,int(time.time())))
    return {'ok':True,'id':sid,'digest':digest}

def summarize(row,detail=False):
    rows=list(csv.reader(io.StringIO(row['csv'])))[2:]
    minutes=[r for r in rows if r[1]=='minute']
    hrs=[float(r[6]) for r in minutes if math.isfinite(float(r[6]))]
    counts={k:sum(r[2]==k for r in minutes) for k in ('light','deep','uncertain','unknown','pre_sleep','awake')}
    out=dict(id=row['id'],due=row['due'],measured_minutes=sum(int(r[3])>0 or int(r[5])>0 for r in minutes),counts=counts,mean_bpm=round(sum(hrs)/len(hrs),1) if hrs else None,min_bpm=min(hrs) if hrs else None,max_bpm=max(hrs) if hrs else None,mood=row['mood'],first_at=int(rows[0][0]) if rows else None,wake_at=next((int(r[0]) for r in rows if r[1]=='wake'),None))
    out['missing_minutes']=sum(int(r[3])==0 and int(r[5])==0 for r in minutes)
    out['recorded_minutes']=len(minutes)
    out['phone_wake_at']=next((int(r[0]) for r in rows if r[1]=='phone'),None)
    out['wake_at']=out['wake_at'] or out['phone_wake_at']
    out['estimated_sleep_minutes']=counts['light']+counts['deep']
    out['onset_at']=next((int(r[9].split()[-1]) for r in rows if r[1]=='onset' and r[9].split()[-1].isdigit()),None)
    out['algorithm_version']='4' if any('v4' in r[9] for r in rows) else '3' if any('v3' in r[9] for r in rows) else 'legacy'
    if detail: out['rows']=[dict(at=int(r[0]),kind=r[1],stage=r[2],motion=int(r[3]),moving=int(r[4]),heart=int(r[5]),bpm=float(r[6]) if math.isfinite(float(r[6])) else None,reason=r[9]) for r in rows]
    return out

def history(store):
    with store.db() as db:
        init(db)
        items=[summarize(r) for r in db.execute('SELECT * FROM sleep_sessions ORDER BY due DESC LIMIT 90')]
        def period(days):
            recent=[r for r in items if r['due']>=int(time.time()*1000)-days*86400000]
            return {'sessions':len(recent),'average_measured_minutes':round(sum(r['measured_minutes'] for r in recent)/len(recent),1) if recent else None,'average_sleep_candidate_minutes':round(sum(r['estimated_sleep_minutes'] for r in recent)/len(recent),1) if recent else None}
        return {'items':items,'week':period(7),'month':period(30)}

def detail(store,data):
    with store.db() as db:
        init(db)
        r=db.execute('SELECT * FROM sleep_sessions WHERE id=?',(str(data.get('id')),)).fetchone()
        if not r: raise ValueError('session not found')
        return summarize(r,True)

def export_csv(store,data):
    with store.db() as db:
        init(db)
        r=db.execute('SELECT id,csv,digest FROM sleep_sessions WHERE id=?',(str(data.get('id')),)).fetchone()
        if not r: raise ValueError('session not found')
        return dict(id=r['id'],csv=r['csv'],digest=r['digest'])

def mood(store,data):
    value=data.get('mood')
    if type(value) is not int or not 1<=value<=5: raise ValueError('invalid mood')
    with store.db() as db:
        init(db)
        if not db.execute('UPDATE sleep_sessions SET mood=? WHERE id=?',(value,str(data.get('id')))).rowcount: raise ValueError('session not found')
    return {'ok':True}

def delete(store,data):
    with store.db() as db:
        init(db)
        db.execute('INSERT OR IGNORE INTO sleep_deleted VALUES(?)',(str(data.get('id')),))
        db.execute('DELETE FROM sleep_sessions WHERE id=?',(str(data.get('id')),))
    return {'ok':True}
