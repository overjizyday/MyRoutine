import tempfile, unittest
from pathlib import Path
from server import ledger
class LedgerTests(unittest.TestCase):
    def test_mirror(self):
        with tempfile.TemporaryDirectory() as d:
            class Store: path=Path(d)/"routine.sqlite3"
            s=Store();p=dict(owner="12345678-1234-1234-1234-123456789abc",revision=1,rows=[dict(id=1,at=1796680000000,direction="출금",amount=1200,merchant="예시",category="미분류",note="",reviewed=False,fixed=True,source="직접 입력")],fixed=[dict(id=1,name="예시 구독",amount=12000,cycle="yearly",month=12,day=1)])
            self.assertTrue(ledger.upload(s,p)["ok"])
            self.assertTrue(ledger.upload(s,p)["ok"])
            self.assertEqual(ledger.read(s,"2026")["expense"],1200)
            self.assertEqual(ledger.read(s,"2026-12")["planned"],12000)
            self.assertEqual(ledger.read(s,"2026-11")["planned"],0)
            self.assertEqual(ledger.read(s,"2026")["pending"],1)
            p["rows"][0]["reviewed"]=True
            with self.assertRaises(ValueError):ledger.upload(s,p)
            p["rows"][0]["note"]="검토 완료"
            p["revision"]=2
            self.assertTrue(ledger.upload(s,p)["ok"])
            self.assertEqual(ledger.read(s,"2026")["pending"],0)
            p["revision"]=1;self.assertFalse(ledger.upload(s,p)["ok"])
            p["revision"]=3;p["owner"]="abcdefab-1234-1234-1234-123456789abc";self.assertFalse(ledger.upload(s,p)["ok"])

class LedgerMergeTests(unittest.TestCase):
    A="12345678-1234-1234-1234-123456789abc"
    B="abcdefab-1234-1234-1234-123456789abc"
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.store=type("Store",(),{"path":Path(self.tmp.name)/"routine.sqlite3"})()
        self.sid=ledger.sync_info(self.store)["server_id"]
    def row(self,uid=None,**kw):
        r=dict(id=1,at=1796680000000,direction="출금",amount=60000,merchant="식당",category="식비",note="",reviewed=True,fixed=False,source="직접 입력")
        if uid:r.update(uid=uid,modified=0,legacy_rev=1,settlement=None)
        return dict(r,**kw)
    def sync(self,rows=(),fixed=(),deleted=(),owner=None,revision=1):
        return ledger.sync(self.store,dict(owner=owner or self.A,server_id=self.sid,revision=revision,protocol=2,rows=list(rows),fixed=list(fixed),deleted=list(deleted)))
    def test_legacy_union_and_update(self):
        old=self.row()
        ledger.upload(self.store,dict(owner=self.A,revision=10,rows=[old],fixed=[]))
        result=self.sync([self.row(self.B+":r:2",merchant="다른 가게",id=2)],owner=self.B)
        self.assertEqual(len(result["rows"]),2)
        uid=self.A+":r:1"
        newer=self.row(uid,modified=2000,category="카페")
        r=self.sync([newer]);self.assertEqual(next(x for x in r["rows"] if x["uid"]==uid)["category"],"카페")
        stale=self.sync([self.row(uid,modified=1000,category="기타")])
        self.assertEqual(next(x for x in stale["rows"] if x["uid"]==uid)["category"],"카페")
        self.assertEqual(stale["generation"],r["generation"])
        self.assertTrue(ledger.upload(self.store,dict(owner=self.A,revision=20,rows=[old],fixed=[]))["upgrade_required"])
    def test_tombstone_beats_stale_and_is_idempotent(self):
        uid=self.A+":r:1"; r=self.row(uid,modified=100)
        self.sync([r]);deleted=dict(kind="rows",uid=uid,modified=300)
        result=self.sync(deleted=[deleted]);self.assertEqual(result["rows"],[])
        stale=self.sync([r])
        self.assertEqual(stale["rows"],[]);self.assertEqual(stale["generation"],result["generation"])
        restored=self.sync([dict(r,modified=400)])
        self.assertEqual(len(restored["rows"]),1)
    def test_legacy_alias_and_collision(self):
        a=self.A+":r:1";b=self.B+":r:1"
        self.sync([self.row(a)])
        result=self.sync([self.row(b)],owner=self.B)
        self.assertEqual(len(result["rows"]),1)
        result=self.sync(deleted=[dict(kind="rows",uid=b,modified=20)],owner=self.B)
        self.assertEqual(result["rows"],[])
        self.assertEqual(self.sync([self.row(a)])["rows"],[])
        c=self.A+":r:2"
        self.sync([self.row(c,id=2)])
        result=self.sync([self.row(c,id=2,merchant="다른 가게",legacy_rev=3)])
        self.assertEqual(len(result["rows"]),2)
        self.assertGreater(result["conflicts"],0)
    def test_fixed_and_settlement(self):
        uid=self.A+":r:1"; fixed=dict(id=1,uid=self.A+":f:1",modified=1,legacy_rev=0,name="구독",amount=5000,cycle="monthly",month=1,day=10)
        shares=[dict(name="나",share=20000,settled=True),dict(name="친구A",share=20000,settled=False),dict(name="친구B",share=20000,settled=True)]
        split=dict(total=60000,payer=0,mode="equal",shares=shares)
        self.sync([self.row(uid,modified=1,settlement=split)],fixed=[fixed])
        d=ledger.read(self.store,"2026")
        self.assertEqual((d["expense"],d["personal_expense"],d["receivable"],d["payable"]),(60000,20000,20000,0))
        split["payer"]=1;shares[0]["settled"]=False
        self.sync([self.row(self.B+":r:2",id=2,amount=0,modified=2,settlement=split)],owner=self.B)
        d=ledger.read(self.store,"2026")
        self.assertEqual((d["expense"],d["personal_expense"],d["receivable"],d["payable"]),(60000,40000,20000,20000))
        self.assertEqual(d["settlement_people"]["친구A"],{"receivable":20000,"payable":20000})
        self.assertEqual(d["annual"],60000)
        shares[0]["share"]=100
        with self.assertRaises(ValueError):self.sync([self.row(uid,settlement=dict(split,payer=0))])
        self.assertEqual(ledger.sync_info(self.store)["server_id"],self.sid)
    def test_wrong_server_and_equal_conflict(self):
        with self.assertRaises(ValueError):ledger.sync(self.store,dict(owner=self.A,revision=1,server_id="other",rows=[],fixed=[],deleted=[]))
        a=self.row(self.A+":r:1",modified=500)
        self.sync([a]);r=self.sync([dict(a,category="교통")]);self.assertEqual(r["conflicts"],1)
        self.assertEqual(self.sync([a])["conflicts"],1)
    def test_distinct_new_identical_payments_do_not_collapse(self):
        self.sync([self.row("new-a",modified=100)])
        r=self.sync([self.row("new-b",modified=100)])
        self.assertEqual(len(r["rows"]),2)
