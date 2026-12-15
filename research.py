"""Personal collection tools. Read a JSONL snapshot from export.py. No credentials required."""

import argparse
import collections
import hashlib
import json
import math
import random
import re
import subprocess
import tempfile
from pathlib import Path

from sync import TV, fetch
from device import selected_device


def restore(tv, images):
    for im in images:
        if im.get("provider") != "tmdb":
            continue
        name, digest = im["filename"], im["sha256"]
        if not re.fullmatch(r"[0-9]+-[a-f0-9]+\.jpg", name) or not re.fullmatch(
            "[a-f0-9]{64}", digest
        ):
            raise ValueError("Invalid image metadata")
        if tv.shell(f"if test -f files/{name}; then echo yes; fi").strip():
            continue
        path = im.get("source_path")
        if not path or not re.fullmatch(r"/[A-Za-z0-9_-]+\.jpg", path):
            print("Source path unavailable:", im["title"])
            continue
        data = fetch("https://image.tmdb.org/t/p/original" + path)
        if hashlib.sha256(data).hexdigest() != digest:
            raise ValueError("Downloaded image differs from snapshot")
        tv.write(name, data)
        print("Restored", im["title"])


def color(im):
    rgb = im.get("palette")
    return tuple(int(rgb[i : i + 2], 16) / 255 for i in (1, 3, 5)) if rgb else None


def features(tv, images):
    import numpy as np

    result = {}
    with tempfile.TemporaryDirectory() as temp:
        root = Path(temp)
        for im in images:
            name = im["filename"]
            if not re.fullmatch(r"[0-9]+-[a-f0-9]+\.jpg", name):
                raise ValueError("Invalid image filename")
            try:
                data = tv.run(
                    "exec-out", "run-as", "ca.qp.afterimage", "cat", "files/" + name
                )
            except subprocess.CalledProcessError:
                continue
            if hashlib.sha256(data).hexdigest() == im["sha256"]:
                (root / (im["sha256"] + ".jpg")).write_bytes(data)
        command = ["swift", str(Path(__file__).with_name("features.swift")), str(root)]
        for line in subprocess.check_output(command, text=True).splitlines():
            item = json.loads(line)
            result[item["id"]] = np.asarray(item["vector"])
    return result


def compare(rows, images, vectors):
    import numpy as np

    by_id = {im["image_id"]: im for im in images}
    sets = {
        r["candidate_set_id"]: json.loads(r["ids"])
        for r in rows
        if r["type"] == "candidates"
    }
    saves = sorted(
        (
            r
            for r in rows
            if r["type"] == "events" and r["action"] == "save" and not r["auto"]
        ),
        key=lambda r: r["time_utc"],
    )
    if len(saves) < 2:
        return {"held_out_examples": 0, "reason": "Insufficient chronological saves"}
    cut = max(1, int(len(saves) * 0.8))
    cutoff = saves[cut]["time_utc"]
    history = set()
    for r in sorted(
        (r for r in rows if r["type"] == "events" and r["time_utc"] < cutoff),
        key=lambda r: r["time_utc"],
    ):
        if r["action"] == "save":
            history.add(r["image_id"])
        if r["action"] == "unsave":
            history.discard(r["image_id"])
    training = [
        by_id[i] for i in history if i in vectors and i in by_id and color(by_id[i])
    ]
    training_movies = {im["movie_id"] for im in training}
    ranks = []
    if training:
        center = np.mean([vectors[i["image_id"]] for i in training], axis=0)
        for event in saves[cut:]:
            options = [
                i
                for i in sets.get(event["candidate_set_id"], [])
                if i in vectors
                and i in by_id
                and by_id[i]["movie_id"] not in training_movies
                and color(by_id[i])
            ]
            target = event["image_id"]
            if target not in options or len(options) < 2:
                continue
            baseline = options.copy()
            random.Random(event["event_id"]).shuffle(baseline)

            def theme(i):
                return min(
                    math.dist(color(by_id[i]), color(im))
                    + (by_id[i]["director"] != im["director"])
                    for im in training
                )

            orders = [
                baseline,
                sorted(options, key=theme),
                sorted(
                    options, key=lambda i: float(np.linalg.norm(vectors[i] - center))
                ),
            ]
            ranks.append([order.index(target) + 1 for order in orders])
    return {
        "held_out_examples": len(ranks),
        "rank_order": ["random", "director_and_color", "vision_similarity"],
        "observed_ranks": ranks,
        "training_images": len(training),
    }


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("snapshot", type=Path)
    p.add_argument(
        "command",
        choices=["summary", "restore-saved", "compare"],
        default="summary",
        nargs="?",
    )
    args = p.parse_args()
    rows = [json.loads(line) for line in args.snapshot.read_text().splitlines()]
    if not rows or any(row.get("schema_version") != 2 for row in rows):
        raise SystemExit("Expected v2 JSONL")
    images = [r for r in rows if r["type"] == "images" and r.get("provider") == "tmdb"]
    ids = {r["image_id"] for r in rows if r["type"] == "favorites"}
    saved = [im for im in images if im["image_id"] in ids]
    if args.command == "summary":
        print(
            json.dumps(
                {
                    "saved_images": len(saved),
                    "directors": collections.Counter(i["director"] for i in saved),
                    "sampled_colors": collections.Counter(i["palette"] for i in saved),
                },
                ensure_ascii=False,
                indent=2,
            )
        )
        return
    tv = TV(selected_device())
    if args.command == "restore-saved":
        restore(tv, saved)
    else:
        print(json.dumps(compare(rows, images, features(tv, images)), indent=2))


if __name__ == "__main__":
    main()
