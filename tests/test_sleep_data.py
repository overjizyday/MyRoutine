import unittest,tempfile
from pathlib import Path
from server.server import Store
from server import sleep_data
class SleepDataTest(unittest.TestCase):
    def test_missing_and_phone_wake(self):
        with tempfile.TemporaryDirectory() as folder:
            store=Store(str(Path(folder)/'db'))
            due=1800000000000
            raw=f'due,{due}\ntime_ms,kind,estimate,motion_samples,moving_samples,hr_samples,mean_bpm,baseline_bpm,consecutive,reason\n{due-120000},minute,unknown,0,0,0,NaN,NaN,0,v4 missing\n{due-60000},minute,pre_sleep,100,0,4,60,NaN,0,v4\n{due},phone,unknown,0,0,0,NaN,NaN,0,phone music\n'
            sleep_data.upload(store,{'csv':raw})
            result=sleep_data.detail(store,{'id':str(due)})
            self.assertEqual(result['measured_minutes'],1)
            self.assertEqual(result['missing_minutes'],1)
            self.assertEqual(result['wake_at'],due)
            self.assertEqual(result['algorithm_version'],'4')
    def test_roundtrip(self):
        with tempfile.TemporaryDirectory() as d:
            s=Store(str(Path(d)/'db'))
            due=1800000000000
            csv=f'due,{due}\ntime_ms,kind,estimate,motion_samples,moving_samples,hr_samples,mean_bpm,baseline_bpm,consecutive,reason\n{due-60000},minute,light,100,5,4,60,55,1,test\n'
            x=sleep_data.upload(s,{'csv':csv})
            self.assertEqual(x,sleep_data.upload(s,{'csv':csv}))
            exported=sleep_data.export_csv(s,{'id':x['id']})
            self.assertEqual(exported['csv'],csv)
            self.assertEqual(exported['digest'],x['digest'])
            self.assertEqual(sleep_data.detail(s,{'id':x['id']})['mean_bpm'],60)
            sleep_data.mood(s,{'id':x['id'],'mood':4})
            self.assertEqual(sleep_data.history(s)['items'][0]['mood'],4)
            sleep_data.delete(s,{'id':x['id']})
            with self.assertRaises(ValueError): sleep_data.export_csv(s,{'id':x['id']})
            self.assertEqual(sleep_data.history(s)['items'],[])
            self.assertTrue(sleep_data.upload(s,{'csv':csv})['deleted'])
            self.assertEqual(sleep_data.history(s)['items'],[])
