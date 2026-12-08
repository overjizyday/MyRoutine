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
