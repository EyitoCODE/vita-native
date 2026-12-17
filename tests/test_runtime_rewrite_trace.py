"""Named Android source rewrite failure and package sidecar fixtures."""
from pathlib import Path
import hashlib
import json
import sys
from tempfile import TemporaryDirectory
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
from build_debug import publish_apk
from hosted_android import RewriteTrace, text_fingerprint


class RuntimeRewriteTraceTest(unittest.TestCase):
    def test_anchor_failures_identify_file_stage_and_count(self):
        trace = RewriteTrace()
        trace.source_file = "NativActivity.java"
        for source, count in [("different layout", 0), ("old old", 2)]:
            with self.assertRaisesRegex(ValueError, rf"patch-ticket.*NativActivity.java.*found {count}"):
                trace.replace("patch-ticket", source, "old", "new")
        self.assertEqual(trace.replace("patch-ticket", "old", "old", "new"), "new")
        self.assertEqual(trace.steps["patch-ticket"], {"file": "NativActivity.java", "matches": 1})
        with self.assertRaisesRegex(ValueError, "Duplicate"):
            trace.replace("patch-ticket", "old", "old", "new")

    def test_scoped_anchor_requires_exactly_one_in_the_section(self):
        trace = RewriteTrace()
        trace.source_file = "SetupActivity.java"
        text = "XX import AA import BB"
        self.assertEqual(trace.position("body-import", text, "import", 0, 13), 3)
        with self.assertRaisesRegex(ValueError, "whole-file-import.*found 2"):
            trace.position("whole-file-import", text, "import")

    def test_normalized_text_and_apk_hash_link_the_local_report(self):
        with TemporaryDirectory() as temp:
            root = Path(temp)
            a, b = root / "original.java", root / "checkout.java"
            a.write_bytes(b"line 1\nline 2\n")
            b.write_bytes(b"line 1\r\nline 2\r\n")
            self.assertEqual(text_fingerprint(a), text_fingerprint(b))
            staged, output = root / "temporary.apk", root / "result.apk"
            data = b"synthetic-apk"
            staged.write_bytes(data)
            publish_apk(staged, output, {"schema": 1})
            self.assertEqual(output.read_bytes(), data)
            sidecar = json.loads(output.with_suffix(".runtime-sources.json").read_text(encoding="utf-8"))
            self.assertEqual(sidecar, {"schema": 1, "apk_sha256": hashlib.sha256(data).hexdigest()})
            self.assertNotIn(str(root), json.dumps(sidecar))
