import re
import unittest
from pathlib import Path
from server.server import VERSION

ROOT = Path(__file__).resolve().parents[1]

class VersionConsistencyTest(unittest.TestCase):
    def test_server_phone_and_watch_versions_match(self):
        codes = []
        for module in ("app", "wear"):
            gradle = (ROOT / "android" / module / "build.gradle").read_text()
            name = re.search(r"(?m)^\s*versionName\s+'([^']+)'\s*$", gradle)
            code = re.search(r"(?m)^\s*versionCode\s+(\d+)\s*$", gradle)
            self.assertIsNotNone(name)
            self.assertIsNotNone(code)
            self.assertEqual(name.group(1), VERSION, module)
            codes.append(int(code.group(1)))
        self.assertEqual(codes[0], codes[1])
