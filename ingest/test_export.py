import json
import subprocess
import sys
import tempfile
import unittest
from collections import defaultdict
from pathlib import Path

from jsonschema import Draft202012Validator, FormatChecker

INGEST_DIR = Path(__file__).resolve().parent
REPO_ROOT = INGEST_DIR.parent
EXPORT_SCRIPT = INGEST_DIR / "export.py"
SCHEMA = json.loads((REPO_ROOT / "contracts" / "passage.schema.json").read_text(encoding="utf-8"))
VALIDATOR = Draft202012Validator(SCHEMA, format_checker=FormatChecker())
MANIFEST = INGEST_DIR / "examples" / "manifest.json"


def visible_passages(passages, progress_ids, current_progress):
    rank = {pid: index for index, pid in enumerate(progress_ids)}
    return [
        row for row in passages
        if row["requiredProgressId"] is not None
        and rank[row["requiredProgressId"]] <= rank[current_progress]
    ]


class ExportSnapshotTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory(dir=INGEST_DIR)
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.out = self.root / "out"

    def fixture(self, text, **metadata):
        manifest = json.loads(MANIFEST.read_text(encoding="utf-8"))
        manifest["documents"] = [{
            "documentId": "demo", "file": "demo.txt", "sourceType": "QUEST",
            "revision": "v1", "defaultProgressId": "start", **metadata,
        }]
        (self.root / "demo.txt").write_text("# 雾港\n" + text, encoding="utf-8-sig")
        path = self.root / "manifest.json"
        path.write_text(json.dumps(manifest), encoding="utf-8")
        return path

    def run_cli(self, manifest, out_dir, expected=0):
        proc = subprocess.run(
            [sys.executable, "-B", str(EXPORT_SCRIPT), "--manifest", str(manifest), "--out", str(out_dir)],
            cwd=str(REPO_ROOT),
            capture_output=True,
        )
        self.assertEqual(proc.returncode, expected, proc.stderr)
        if expected:
            self.assertFalse(proc.stdout)
            return proc.stderr.decode("utf-8")
        self.assertFalse(proc.stderr)
        return json.loads(proc.stdout.decode("utf-8"))

    def snapshot(self, out):
        for name in ("progress.json", "passages.jsonl"):
            raw = (out / name).read_bytes()
            self.assertTrue(raw.endswith(b"\n"))
            self.assertNotIn(b"\r", raw)
        progress = json.loads((out / "progress.json").read_text(encoding="utf-8"))
        self.assertEqual(progress, json.loads(MANIFEST.read_text(encoding="utf-8"))["progress"])
        ids = [p["progressId"] for p in progress]
        with (out / "passages.jsonl").open(encoding="utf-8") as stream:
            rows = [json.loads(line) for line in stream]
        self.assertEqual(len(rows), len({r["passageId"] for r in rows}))
        positions = defaultdict(int)
        for row in rows:
            VALIDATOR.validate(row)
            self.assertIn(row["requiredProgressId"], [None, *ids])
            key = (row["documentId"], row["sceneId"], row["branchId"])
            self.assertEqual(row["position"], positions[key])
            positions[key] += 1
        return ids, rows

    def test_example_export_twice_matches_contract(self):
        other = self.root / "second"
        report = self.run_cli(MANIFEST, self.out)
        self.assertEqual(report, self.run_cli(MANIFEST, other))
        for name in ("progress.json", "passages.jsonl"):
            self.assertEqual((self.out / name).read_bytes(), (other / name).read_bytes())
        ids, rows = self.snapshot(self.out)
        self.assertEqual(len(rows), 14)
        self.assertEqual(report["exported"], len(rows))
        self.assertEqual(report["emptySkipped"], 1)
        self.assertEqual(report["skippedOptions"], 1)
        self.assertEqual(report["pendingReviewCount"], 3)
        self.assertCountEqual([item["kind"] for item in report["pendingReview"]],
                              ["empty_dialogue", "progress_unknown", "source_url_invalid"])
        self.assertEqual(rows[0]["entities"], ["mist-lamp"])
        self.assertEqual(rows[0]["speaker"], "船工")
        self.assertNotIn("speaker", rows[2])
        self.assertNotIn("speaker", rows[3])
        self.assertNotIn("sourceUrl", rows[-1])
        signal = [r for r in rows if r["originId"] == "mist-lamp-signal"]
        self.assertEqual(len({r["documentId"] for r in signal}), 2)
        warnings = [r for r in rows if r["text"] == "雾还没散，先别点灯。"]
        self.assertEqual([r["originId"] for r in warnings],
                         ["shared-warning", "mist-harbor.pier.leave.0", "shared-warning"])
        self.assertEqual(len(visible_passages(rows, ids, "start")), 9)
        self.assertEqual(len(visible_passages(rows, ids, "dawn")), 13)

    def test_branches_inherit_scene_including_unknown(self):
        path = self.fixture("""场景：石阶 {progress:low-tide}
分支：问路 {progress:dawn}
甲
分支：回头
乙
场景：远岸 {progress:null}
分支：驻足
丙
场景：渡口
丁""")
        self.run_cli(path, self.out)
        ids, rows = self.snapshot(self.out)
        self.assertEqual([r["requiredProgressId"] for r in rows], ["dawn", "low-tide", None, "start"])
        self.assertEqual([r["text"] for r in visible_passages(rows, ids, "start")], ["丁"])
        self.assertNotIn(rows[2], visible_passages(rows, ids, "dawn"))

    def test_source_changes_only_affect_following_lines(self):
        path = self.fixture("""甲
来源：https://example.org/a
乙
来源：https://bad url
丙
来源：https://example.org/b
丁""")
        report = self.run_cli(path, self.out)
        _, rows = self.snapshot(self.out)
        self.assertEqual([r.get("sourceUrl") for r in rows],
                         [None, "https://example.org/a", None, "https://example.org/b"])
        self.assertEqual(report["pendingReviewCount"], 1)

    def test_progress_directive_stays_in_its_scope(self):
        path = self.fixture("""未分级
场景:石阶 {progress:low-tide}
进度:dawn
分支:登塔
甲
进度:未知
乙
分支:下楼
丙""", defaultProgressId=None)
        self.run_cli(path, self.out)
        ids, rows = self.snapshot(self.out)
        self.assertEqual([r["requiredProgressId"] for r in rows], [None, "dawn", None, "dawn"])
        self.assertEqual(visible_passages(rows, ids, "low-tide"), [])

    def test_empty_lines_and_report_privacy(self):
        path = self.fixture("""场景：隐蔽的码头 {progress:未知}
旁白：  <!-- origin:empty -->
报信人：
<!-- origin:alone -->
报信人：密文。""", sourceUrl="https://[bad")
        report = self.run_cli(path, self.out)
        _, rows = self.snapshot(self.out)
        self.assertEqual([r["text"] for r in rows], ["密文。"])
        self.assertNotIn("sourceUrl", rows[0])
        self.assertEqual(report["emptySkipped"], 3)
        self.assertEqual(report["pendingReviewCount"], 5)
        for item in report["pendingReview"]:
            self.assertLessEqual(set(item), {"kind", "documentId", "line", "passageId"})
        self.assertTrue(json.dumps(report, ensure_ascii=False).isascii())

    def test_invalid_input_never_publishes_or_echoes_content(self):
        for line in ("场景：码头 {progress:}", "分支：岸边 {progress:dawn", "场景：岸 {id:}",
                     "场景：岸 {progress:dawn} {progress:start}", "分支：岸 {progess:dawn}",
                     "场景：岸 {progress:dawn}\n分支：路 {progress:start}",
                     "场景：岸 {progress:null}\n分支：路 {progress:start}",
                     "分支：路 {progress:dawn}\n进度：low-tide", "场景：岸 ｛progress:dawn｝",
                     "进度：missing", "正文 <!-- origin:BAD -->", "正文 {progress:dawn}"):
            with self.subTest(line=line):
                path = self.fixture(line + "\n未公开。")
                error = self.run_cli(path, self.out, 2)
                self.assertNotIn("未公开", error)
                self.assertNotIn("missing", error)
                self.assertFalse(self.out.exists())
        path = self.fixture("正文", defaultProgressId="missing")
        self.run_cli(path, self.out, 2)
        self.assertFalse(self.out.exists())


if __name__ == "__main__":
    unittest.main()
