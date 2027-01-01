#!/usr/bin/env python3
import argparse
import hashlib
import json
import re
import sys
from collections import defaultdict
from pathlib import Path
from tempfile import TemporaryDirectory

ID_RE = re.compile(r"[a-z0-9][a-z0-9._-]*")
TAG_RE = re.compile(r"\{(id|progress):([^{}]+)\}")
ORIGIN_RE = re.compile(r"<!--\s*origin:([a-z0-9][a-z0-9._-]*)\s*-->$")
# Only accept ASCII HTTPS links with a simple host and URI-safe suffix.
HTTPS_RE = re.compile(
    r"(?!.*%(?![0-9a-fA-F]{2}))"
    r"https://[a-zA-Z0-9][a-zA-Z0-9.-]*(?::[0-9]+)?"
    r"(?:[/?][a-zA-Z0-9._~!$&'()*+,;=:@/?%-]*)?(?:#[a-zA-Z0-9._~!$&'()*+,;=:@/?%-]*)?"
)
SOURCE_TYPES = ("QUEST", "CHARACTER", "BOOK", "ARTIFACT", "WEAPON", "MAP")


class IngestError(Exception):
    pass


def nonblank(value):
    return isinstance(value, str) and bool(value.strip())


def check_id(value, field):
    if not isinstance(value, str) or not ID_RE.fullmatch(value):
        raise IngestError(f"invalid {field}")
    return value


def load_manifest(path):
    manifest = json.loads(path.read_text(encoding="utf-8-sig"))
    if not isinstance(manifest, dict):
        raise IngestError("invalid manifest")
    progress = manifest.get("progress")
    if not isinstance(progress, list) or not progress:
        raise IngestError("invalid progress table")
    ranks = {}
    for row in progress:
        if not isinstance(row, dict) or set(row) != {"progressId", "label"}:
            raise IngestError("invalid progress entry")
        pid = check_id(row["progressId"], "progressId")
        if pid in ranks or pid == "null" or not nonblank(row["label"]):
            raise IngestError("duplicate, reserved or unlabelled progress")
        ranks[pid] = len(ranks)

    entities = manifest.get("entities", {})
    if not isinstance(entities, dict) or not all(map(nonblank, entities)):
        raise IngestError("invalid entities")
    for eid in entities.values():
        check_id(eid, "entityId")

    documents = manifest.get("documents")
    if not isinstance(documents, list) or not documents:
        raise IngestError("invalid documents")
    seen = set()
    for doc in documents:
        if not isinstance(doc, dict):
            raise IngestError("invalid document")
        did = check_id(doc.get("documentId"), "documentId")
        if did in seen:
            raise IngestError(f"duplicate documentId: {did}")
        seen.add(did)
        for key in ("file", "revision"):
            if not nonblank(doc.get(key)):
                raise IngestError(f"{did}: invalid {key}")
        if doc.get("sourceType") not in SOURCE_TYPES:
            raise IngestError(f"{did}: invalid sourceType")
        if doc.get("gameVersion") is not None and not nonblank(doc["gameVersion"]):
            raise IngestError(f"{did}: invalid gameVersion")
        default = doc.get("defaultProgressId")
        if default is not None and (not isinstance(default, str) or default not in ranks):
            raise IngestError(f"{did}: invalid defaultProgressId")
    return progress, ranks, entities, documents


def parse_header(body, prefix, where):
    label = body.partition("{")[0].strip()
    if not label or "}" in label:
        raise IngestError(f"{where}: invalid header")
    options = {}
    rest = body[len(label):].strip()
    while rest:
        match = TAG_RE.match(rest)
        if not match or match[1] in options:
            raise IngestError(f"{where}: invalid or duplicate tag")
        options[match[1]] = match[2].strip()
        rest = rest[match.end():].strip()
    key = options.get("id")
    if key is None and prefix == "b" and ID_RE.fullmatch(label):
        key = label
    if key is None:
        key = prefix + hashlib.sha256(label.encode("utf-8")).hexdigest()[:10]
    return check_id(key, f"{where} id"), label, options.get("progress")


def parse_document(base, doc, entities, ranks, report):
    did = doc["documentId"]
    title = doc.get("title")
    scene_id, scene = "sdefault", "默认场景"
    branch_id, branch = "main", "主线"
    default = doc.get("defaultProgressId")
    scene_progress = scope_progress = current = default
    positions = defaultdict(int)
    rows = []

    def review(kind, line):
        report["pendingReview"].append({"kind": kind, "documentId": did, "line": line})

    def source(value, line):
        if isinstance(value, str) and HTTPS_RE.fullmatch(value):
            return value
        if value is not None:
            review("source_url_invalid", line)
        return None

    def progress(value, parent, where):
        # None means unspecified; an explicit unknown header locks its descendants.
        if value is None:
            return parent
        if value in ("null", "未知"):
            return "null"
        if value not in ranks or parent == "null" or (parent and ranks[value] < ranks[parent]):
            raise IngestError(f"{where}: invalid progress")
        return value

    url = source(doc.get("sourceUrl"), 0)
    raw = (base / doc["file"]).read_text(encoding="utf-8-sig")
    for number, raw_line in enumerate(raw.splitlines(), 1):
        line = raw_line.strip()
        if not line:
            continue
        where = f"{did}:{number}"
        origin = ORIGIN_RE.search(line)
        if origin:
            line = line[:origin.start()].rstrip()
        if any(token in line for token in ("<!--", "-->", "｛", "｝")):
            raise IngestError(f"{where}: invalid markup")

        parts = re.split(r"[：:]", line, maxsplit=1)
        prefix, body = (parts[0].strip(), parts[1].strip()) if len(parts) == 2 else (None, line)
        if origin and (line.startswith("#") or prefix in ("来源", "场景", "分支", "进度", "选项")):
            raise IngestError(f"{where}: misplaced origin tag")
        if prefix in ("场景", "分支"):
            if prefix == "场景":
                scene_id, scene, value = parse_header(body, "s", where)
                scene_progress = progress(value, default, where)
                branch_id, branch = "main", "主线"
                scope_progress = scene_progress
            else:
                branch_id, branch, value = parse_header(body, "b", where)
                scope_progress = progress(value, scene_progress, where)
            current = scope_progress
            continue
        if "{" in line or "}" in line:
            raise IngestError(f"{where}: misplaced tag")
        if line.startswith("# "):
            title = line[2:].strip()
            continue
        if line.startswith("#"):
            review("unsupported_heading", number)
            continue
        if prefix == "来源":
            url = source(body, number)
            continue
        if prefix == "进度":
            current = progress(body, scope_progress, where)
            if branch_id == "main":
                scene_progress = current
            continue
        if prefix == "选项":
            report["skippedOptions"] += 1
            continue

        speaker = None if prefix == "旁白" else prefix
        if not body:
            report["emptySkipped"] += 1
            review("empty_dialogue" if speaker else "empty_text", number)
            continue
        if not nonblank(title):
            raise IngestError(f"{where}: invalid title")
        position = positions[scene_id, branch_id]
        positions[scene_id, branch_id] += 1
        pid = f"{did}.{scene_id}.{branch_id}.{position}"
        row = {
            "passageId": pid,
            "originId": origin[1] if origin else pid,
            "documentId": did,
            "sourceType": doc["sourceType"],
            "revision": doc["revision"],
            "title": title,
            "location": f"{scene} · {branch} · 第{position + 1}段",
            "sceneId": scene_id,
            "branchId": branch_id,
            "position": position,
            "requiredProgressId": None if current == "null" else current,
            "text": body,
            "entities": sorted({eid for word, eid in entities.items() if word in body}),
        }
        if url:
            row["sourceUrl"] = url
        if doc.get("gameVersion") is not None:
            row["gameVersion"] = doc["gameVersion"]
        if speaker:
            row["speaker"] = speaker
        if row["requiredProgressId"] is None:
            review("progress_unknown", number)
        rows.append(row)
    return rows


def export_snapshot(manifest, out):
    progress, ranks, entities, documents = load_manifest(manifest)
    report = {
        "progressCount": len(progress), "documents": len(documents), "byDocument": {},
        "emptySkipped": 0, "skippedOptions": 0, "pendingReview": [],
    }
    passages = []
    for doc in documents:
        rows = parse_document(manifest.parent, doc, entities, ranks, report)
        report["byDocument"][doc["documentId"]] = len(rows)
        passages.extend(rows)
    if len({row["passageId"] for row in passages}) != len(passages):
        raise IngestError("duplicate passageId")

    out.mkdir(parents=True, exist_ok=True)
    files = {"progress.json": [progress], "passages.jsonl": passages}
    with TemporaryDirectory(dir=out) as tmp:
        for name, records in files.items():
            with (Path(tmp) / name).open("w", encoding="utf-8", newline="\n") as stream:
                for record in records:
                    stream.write(json.dumps(record, ensure_ascii=False, separators=(",", ":")) + "\n")
        for name in files:
            (Path(tmp) / name).replace(out / name)
    report["exported"] = len(passages)
    report["pendingReviewCount"] = len(report["pendingReview"])
    return report


def main(argv=None):
    parser = argparse.ArgumentParser(description="Export authorized local transcripts to Akasha.")
    parser.add_argument("--manifest", required=True, type=Path)
    parser.add_argument("--out", required=True, type=Path)
    args = parser.parse_args(argv)
    try:
        report = export_snapshot(args.manifest, args.out)
    except IngestError as exc:
        print(f"ingest error: {exc}", file=sys.stderr)
        return 2
    except (OSError, ValueError) as exc:
        print(f"ingest error: {type(exc).__name__}", file=sys.stderr)
        return 2
    print(json.dumps(report, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
