import tempfile, unittest
from pathlib import Path
import xml.etree.ElementTree as ET
from unittest.mock import patch
from server import transit
class TransitTests(unittest.TestCase):
    def test_bus_counts(self):
        rows=ET.fromstring("<root><itemList><rtNm>101</rtNm><arrmsg1>4분25초후[2번째 전]</arrmsg1><traTime1>265</traTime1><arrmsg2>7분후[5번째 전]</arrmsg2></itemList></root>").findall("itemList")
        data=transit.bus_arrivals(rows,dict(ars="00001",routes=["101"]))
        self.assertEqual([(r["stops"],r["seconds"]) for r in data],[(2,265),(5,420)])
    def test_window(self):
        class Store:
            def agenda(self,day):return dict(items=[dict(title="이동",start=10000,completion_key="test",completed=False)])
        p=dict(id="x",titles=["이동"],label="이동",lead=30,lat=0,lon=0,zones=[dict(id="z",radius=100)])
        self.assertIsNone(transit.window(Store(),[p],8199))
        self.assertEqual(transit.window(Store(),[p],8200)["profile"],"x")
        self.assertIsNone(transit.window(Store(),[p],17200))
    def test_private_config(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d);self.assertEqual(transit.config(p),[])
            (p/"commute.json").write_text("{}");(p/"commute.json").chmod(0o644)
            with self.assertRaises(transit.TransitError):transit.config(p)
    def test_no_query_outside_window(self):
        class Store:
            path="/tmp/nonexistent/routine.sqlite3"
            def agenda(self,day):return dict(items=[])
        with patch.object(transit,"get_xml") as fetch:
            self.assertEqual(transit.query(Store(),{}),dict(active=False));fetch.assert_not_called()
