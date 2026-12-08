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

    def test_title_normalization(self):
        self.assertTrue(transit.title_matches("이동 (귀가)",["귀가(이동)"]))
        self.assertTrue(transit.title_matches("귀가 (이동)",["귀가(이동)"]))
        self.assertFalse(transit.title_matches("귀가 준비",["귀가"]))
        self.assertFalse(transit.title_matches("이동 (출발)",["귀가(이동)"]))
    def test_merge_rail_by_train_and_direction(self):
        a=dict(route="X",stop="B",destination="C",seconds=100,stops=None,source="official",train_id="0042",direction="외선")
        p=dict(route="X",stop="B",destination="C",seconds=None,stops=2,source="position",train_id="42",direction="외선",current_station="A")
        other=dict(p,train_id="43",stops=4)
        data=transit.merge_rail([a],[p,other])
        self.assertEqual(len(data),2)
        self.assertEqual((data[0]["seconds"],data[0]["stops"],data[0]["current_station"],data[0]["source"]),(100,2,"A","official+position"))
        self.assertIsNone(transit.merge_rail([a],[dict(p,direction="내선")])[0]["stops"])
    def test_rail_always_queries_position(self):
        r=dict(label="X",station="B",line_id="9999",paths=[dict(direction=1,stations=["A","B"])])
        a=dict(route="X",stop="B",destination="C",seconds=100,stops=None,source="official",train_id="42",direction="하행")
        with patch.object(transit,"get_xml",return_value=[]) as get,patch.object(transit,"rail_arrivals",return_value=[a]),patch.object(transit,"rail_positions",return_value=[]):
            transit.query_zone(Path("/tmp"),dict(rail=[r]))
            self.assertEqual([c.args[2] for c in get.call_args_list],["realtimeStationArrival","realtimePosition"])
