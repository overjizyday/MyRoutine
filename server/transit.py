"""Optional private commute configuration; no phone location history."""
import argparse, json, re, stat, threading, time
import xml.etree.ElementTree as ET
from datetime import datetime, timedelta, timezone
from pathlib import Path
from urllib.parse import quote, urlencode, unquote
from urllib.request import build_opener, HTTPRedirectHandler

KST=timezone(timedelta(hours=9))
CACHE={}
LIMITS={}
LOCK=threading.Lock()
class TransitError(Exception): pass
class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self,*args,**kwargs): return None

def private_read(p):
    if p.stat().st_mode & (stat.S_IRWXG|stat.S_IRWXO) or p.stat().st_size>65536:
        raise TransitError("개인 파일 권한 600 및 크기 확인")
    return p.read_text(encoding="utf-8")

def config(directory):
    try:
        profiles=json.loads(private_read(directory/"commute.json"))["profiles"]
        assert isinstance(profiles,list) and len(profiles)<=8
        ids=set()
        for p in profiles:
            assert re.fullmatch(r"[a-zA-Z0-9_-]{1,32}",p["id"]) and p["id"] not in ids
            ids.add(p["id"])
            assert isinstance(p["label"],str) and isinstance(p["titles"],list) and p["titles"] and all(isinstance(t,str) and t for t in p["titles"])
            assert 0<=p["lead"]<=120 and 1<=p.get("max_minutes",120)<=180 and -90<=p["lat"]<=90 and -180<=p["lon"]<=180
            last=0; zones=set()
            for z in p["zones"]:
                assert re.fullmatch(r"[a-zA-Z0-9_-]{1,32}",z["id"]) and z["id"] not in zones and last<z["radius"]<=10000
                last=z["radius"]; zones.add(z["id"])
                assert len(z.get("bus",[]))+len(z.get("rail",[]))<=4
                for b in z.get("bus",[]):
                    assert re.fullmatch(r"\d{5}",b["ars"]) and isinstance(b["routes"],list) and b["routes"]
                    for fb in b.get("fallback",[]):
                        assert re.fullmatch(r"\d{9}",fb["route_id"]) and 1<=fb["target_seq"]<=500 and fb["route"] in b["routes"]
                for r in z.get("rail",[]):
                    assert re.fullmatch(r"\d{4}",r["line_id"]) and isinstance(r["station"],str) and r["station"] and isinstance(r["label"],str)
                    for path in r.get("paths",[]):
                        assert path["direction"] in (0,1) and path["stations"][-1]==r["station"] and len(set(path["stations"]))==len(path["stations"])
            assert zones
        return profiles
    except FileNotFoundError: return []
    except TransitError: raise
    except Exception: raise TransitError("개인 통학 설정 형식 확인 필요") from None

def keys(directory):
    try:
        return {k.strip():unquote(v.strip().strip('"').strip("'")) for k,v in (l.split("=",1) for l in private_read(directory/"transit.env").splitlines() if "=" in l and not l.lstrip().startswith("#"))}
    except (OSError,UnicodeError): raise TransitError("교통 API 인증키 파일 확인 필요") from None

def title_key(title):
    # Normalize formatting and word order, but do not accept arbitrary substrings.
    words=re.findall(r"[^\W_]+",title.casefold())
    return "".join(sorted(words)) if len(words)>1 else "".join(words)

def title_matches(title,aliases):
    plain=re.sub(r"[\s()\[\]{}]+","",title).casefold()
    return any(plain==re.sub(r"[\s()\[\]{}]+","",a).casefold() or title_key(title)==title_key(a) for a in aliases)

def window(store,profiles,now):
    if not profiles: return None
    today=datetime.fromtimestamp(now,KST).date()
    candidates=[]
    for d in (today-timedelta(days=1),today,today+timedelta(days=1)):
        for row in store.agenda(d.isoformat())["items"]:
            if not row.get("completion_key") or row.get("completed") or row.get("skipped") or row.get("all_day"): continue
            for p in profiles:
                if not title_matches(row["title"],p["titles"]): continue
                start=row["start"]; begin=start-p["lead"]*60; end=start+p.get("max_minutes",120)*60
                if begin<=now<end: candidates.append((start,p["id"],row["completion_key"],p,begin,end))
    if not candidates:return None
    # Prefer the most recently starting eligible occurrence over older overlapping windows.
    start,pid,key,p,begin,end=min(candidates,key=lambda x:(-x[0],x[1],x[2]))
    return dict(profile=pid,occurrence=key+":"+str(start),label=p["label"],begin=begin,expires=end,lat=p["lat"],lon=p["lon"],zones=[dict(id=z["id"],radius=z["radius"]) for z in p["zones"]])

def status(store,now=None):
    now=int(time.time()) if now is None else now
    profiles=config(Path(store.path).parent)
    active=window(store,profiles,now)
    upcoming=[]
    if profiles and not active:
        today=datetime.fromtimestamp(now,KST).date()
        for d in (today,today+timedelta(days=1)):
            for row in store.agenda(d.isoformat())["items"]:
                if not row.get("completion_key") or row.get("completed") or row.get("skipped") or row.get("all_day"):continue
                for p in profiles:
                    begin=row["start"]-p["lead"]*60
                    if begin>now and title_matches(row["title"],p["titles"]):
                        upcoming.append((begin,p["label"]))
    next_window=min(upcoming) if upcoming else None
    return dict(configured=bool(profiles),active=active,server_time=now,next_window=dict(begin=next_window[0],label=next_window[1]) if next_window else None)

def get_xml(directory,provider,operation,arg):
    ck=(str(directory),provider,operation,arg)
    with LOCK:
        now=time.monotonic()
        if ck in CACHE and now-CACHE[ck][0]<60:
            result=CACHE[ck][1]
            if isinstance(result,str): raise TransitError(result)
            return result
        for k in list(CACHE):
            if now-CACHE[k][0]>=60: del CACHE[k]
        day=datetime.now(KST).date()
        q=(str(directory),provider,day)
        for k in list(LIMITS):
            if k[2]!=day: del LIMITS[k]
        if LIMITS.get(q,0)>=800: raise TransitError("일일 조회 안전 한도 도달")
        key=keys(directory).get("SEOUL_BUS_API_KEY" if provider=="bus" else "SUBWAY_API_KEY","")
        if not key:raise TransitError("교통 API 인증키 없음")
        if provider=="bus":
            url=("http://ws.bus.go.kr/api/rest/stationinfo/getStationByUid?"+urlencode(dict(serviceKey=key,arsId=arg))) if operation=="arrival" else ("http://ws.bus.go.kr/api/rest/buspos/getBusPosByRtid?"+urlencode(dict(serviceKey=key,busRouteId=arg)))
        else:
            url="http://swopenapi.seoul.go.kr/api/subway/"+quote(key,safe="")+"/xml/"+operation+"/0/999/"+quote(arg,safe="")
        LIMITS[q]=LIMITS.get(q,0)+1
        try:
            with build_opener(NoRedirect()).open(url,timeout=5) as response:raw=response.read(2000001)
            if len(raw)>2000000:raise ValueError()
            root=ET.fromstring(raw)
            if provider=="bus":
                if root.findtext(".//headerCd") not in ("0","4"):raise TransitError("서울버스 API 오류 · 서비스 승인 확인")
                rows=root.findall(".//itemList")
            else:
                if (root.findtext(".//code") or root.findtext(".//CODE")) not in ("INFO-000","INFO-200"):raise TransitError("지하철 API 오류 · 인증/제공 범위 확인")
                rows=root.findall(".//row")
            CACHE[ck]=(time.monotonic(),rows)
            return rows
        except Exception as e:
            msg=str(e) if isinstance(e,TransitError) else "교통 API 연결/응답 오류"
            CACHE[ck]=(time.monotonic(),msg)
            raise TransitError(msg) from None

def field(row,name):return (row.findtext(name) or "").strip()
def integer(v):
    try:return int(v) if int(v)>=0 else None
    except (ValueError,TypeError):return None
def remaining_stops(msg):
    m=re.search(r"(\d+)\s*(?:번째|정거장|정류장|개역|역)\s*(?:전|남)",msg)
    return int(m.group(1)) if m else (1 if "전역" in msg else None)
def result(route,stop,dest,stops,seconds,source):
    return dict(route=route,stop=stop,destination=dest,stops=stops,seconds=seconds,source=source)
def sort_key(r):return (r["seconds"] is None,r["seconds"] if r["seconds"] is not None else 10**9,r["stops"] if r["stops"] is not None else 10**9,r["route"])
def bus_arrivals(rows,b):
    out=[]
    for r in rows:
        route=field(r,"rtNm")
        if route not in b["routes"]:continue
        for n in ("1","2"):
            msg=field(r,"arrmsg"+n)
            if not msg or any(x in msg.replace(" ","") for x in ("운행종료","출발대기","정보없음","회차대기")):continue
            stops=remaining_stops(msg); a=integer(field(r,"staOrd")); c=integer(field(r,"sectOrd"+n))
            if stops is None and a is not None and c is not None and 0<c<=a:stops=a-c
            sec=integer(field(r,"traTime"+n))
            if sec==0 and stops!=0:sec=None
            if sec is None:
                m=re.search(r"(\d+)\s*분\s*(?:(\d+)\s*초)?",msg)
                if m:sec=int(m.group(1))*60+int(m.group(2) or 0)
            if stops is not None or sec is not None:out.append(result(route,b.get("label",b["ars"]),"",stops,sec,"official"))
    return out
def fresh(stamp,fmt):
    try:return -30<=time.time()-datetime.strptime(stamp,fmt).replace(tzinfo=KST).timestamp()<=180
    except ValueError:return False
def bus_positions(rows,b,fb):
    out=[]
    for r in rows:
        seq=integer(field(r,"sectOrd"))
        if seq is not None and 0<seq<=fb["target_seq"] and fresh(field(r,"dataTm"),"%Y%m%d%H%M%S"):
            out.append(result(fb["route"],b.get("label",b["ars"]),"",fb["target_seq"]-seq,None,"position"))
    return sorted(out,key=sort_key)[:3]
def rail_arrivals(rows,r):
    out=[]
    for x in rows:
        if field(x,"subwayId")!=r["line_id"] or field(x,"updnLine") not in r.get("directions",["상행","하행","내선","외선"]):continue
        if r.get("next_station") and r["next_station"]+"방면" not in field(x,"trainLineNm").replace(" ",""):continue
        code=field(x,"arvlCd")
        if code=="2" or not fresh(field(x,"recptnDt"),"%Y-%m-%d %H:%M:%S"):continue
        sec=integer(field(x,"barvlDt"))
        if sec is not None:sec=max(0,sec-int(max(0,time.time()-datetime.strptime(field(x,"recptnDt"),"%Y-%m-%d %H:%M:%S").replace(tzinfo=KST).timestamp())))
        stops=0 if code in ("0","1") else 1 if code in ("3","4","5") else remaining_stops(field(x,"arvlMsg2"))
        if sec==0 and stops not in (0,None):sec=None
        if stops is not None or sec is not None:
            item=result(r["label"],r["station"],field(x,"bstatnNm"),stops,sec,"official")
            item["train_id"]=field(x,"btrainNo");item["direction"]=field(x,"updnLine")
            out.append(item)
    return out
def rail_positions(rows,r):
    out=[]
    for x in rows:
        if field(x,"subwayId") not in ("",r["line_id"]) or not fresh(field(x,"recptnDt"),"%Y-%m-%d %H:%M:%S"):continue
        current=field(x,"statnNm");dest=field(x,"statnTnm")
        for p in r.get("paths",[]):
            stations=p["stations"]
            if field(x,"updnLine")!=str(p["direction"]) or current not in stations:continue
            if dest in stations[:-1] or (current==r["station"] and field(x,"trainSttus")=="2"):continue
            item=result(r["label"],r["station"],dest,len(stations)-1-stations.index(current),None,"position")
            item["train_id"]=field(x,"trainNo");item["direction"]="상행" if p["direction"]==0 else "하행"
            if "내선" in r.get("directions",[]) or "외선" in r.get("directions",[]):item["direction"]="내선" if p["direction"]==0 else "외선"
            item["current_station"]=current;out.append(item)
    return sorted(out,key=sort_key)[:12]

def train_key(item):
    n=item.get("train_id","").strip()
    return (n.lstrip("0") or "0",item.get("direction","")) if n.isdigit() else (n,item.get("direction","")) if n else None

def merge_rail(arrivals,positions):
    # Only join by actual train number AND direction; never infer from row order.
    by_id={train_key(x):x for x in positions if train_key(x) is not None}
    used=set()
    out=[]
    for a in arrivals:
        a=dict(a);key=train_key(a)
        p=by_id.get(key) if key is not None else None
        if p:
            used.add(key);a["current_station"]=p["current_station"]
            if a["stops"] is None:a["stops"]=p["stops"]
            a["source"]="official+position"
        out.append(a)
    # Without a trustworthy ID, avoid showing position rows as duplicate arrivals.
    return sorted(out+[p for p in positions if train_key(p) is not None and train_key(p) not in used and (not arrivals or all(train_key(a) is not None for a in arrivals))],key=sort_key) if arrivals else positions

def query_zone(directory,z):
    rows=[];errors=[]
    def fetch(provider,op,arg,parse):
        try:return parse(get_xml(directory,provider,op,arg))
        except TransitError as e:errors.append(str(e));return []
    for b in z.get("bus",[]):
        found=fetch("bus","arrival",b["ars"],lambda xs:bus_arrivals(xs,b));rows.extend(found)
        for fb in b.get("fallback",[]):
            if not any(x["route"]==fb["route"] for x in found):rows.extend(fetch("bus","position",fb["route_id"],lambda xs:bus_positions(xs,b,fb)))
    for r in z.get("rail",[]):
        found=fetch("rail","realtimeStationArrival",r["station"],lambda xs:rail_arrivals(xs,r))
        positions=fetch("rail","realtimePosition",r["label"],lambda xs:rail_positions(xs,r)) if r.get("paths") else []
        rows.extend(merge_rail(found,positions))
    return dict(rows=sorted(rows,key=sort_key)[:16],errors=list(dict.fromkeys(errors)),updated=int(time.time()))
def query(store,data):
    directory=Path(store.path).parent;profiles=config(directory);w=window(store,profiles,int(time.time()))
    if not w or data.get("profile")!=w["profile"] or data.get("occurrence")!=w["occurrence"]:return dict(active=False)
    p=next(p for p in profiles if p["id"]==w["profile"])
    z=next((z for z in p["zones"] if z["id"]==data.get("zone")),None)
    return dict(active=True,**query_zone(directory,z)) if z else dict(active=False)
if __name__=="__main__":
    parser=argparse.ArgumentParser();parser.add_argument("--data",type=Path,default=Path.home()/".myroutine");parser.add_argument("--test",action="store_true");args=parser.parse_args()
    try:
        profiles=config(args.data);k=keys(args.data)
        print("개인 설정:",len(profiles),"개");print("서울버스:","OK" if k.get("SEOUL_BUS_API_KEY") else "없음");print("지하철:","OK" if k.get("SUBWAY_API_KEY") else "없음")
        if args.test:
            for p in profiles:
                for z in p["zones"]:
                    data=query_zone(args.data,z);print(p["id"],z["id"],"조회",len(data["rows"]),"건")
                    for r in data["rows"]:print(r["route"],r["stop"],r["destination"],"현재역",r.get("current_station","-"),"정거장",r["stops"],"초",r["seconds"],r["source"])
                    for err in data["errors"]:print(err)
    except TransitError as e:print(str(e));raise SystemExit(1)
