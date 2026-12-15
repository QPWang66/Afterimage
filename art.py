"""Build a private museum contact sheet and optionally sync museum images."""

import argparse
import hashlib
import html
import io
import json
import re
import time
from pathlib import Path
from urllib.error import HTTPError
from urllib.parse import quote, urlsplit

from device import PACKAGE, selected_device
from sync import ROOT, TV, fetch

CACHE = ROOT / ".art"
MET = "https://collectionapi.metmuseum.org/public/collection"
AIC = "https://api.artic.edu/api/v1/artworks"
last_aic = 0


def read(path, default):
    return json.loads(path.read_text()) if path.exists() else default


def write(path, value):
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(value, ensure_ascii=False, indent=2))
    tmp.replace(path)


def request(url):
    global last_aic
    u = urlsplit(url)
    if u.scheme != "https" or u.netloc not in {
        "images.metmuseum.org",
        "collectionapi.metmuseum.org",
        "api.artic.edu",
        "www.artic.edu",
    }:
        raise ValueError("Untrusted museum URL")
    if u.netloc.endswith("artic.edu"):
        time.sleep(max(0, last_aic + 1.2 - time.monotonic()))
        last_aic = time.monotonic()
    try:
        return fetch(
            url, headers={"User-Agent": "Afterimage/2.0 (personal museum viewer)"}
        )
    except HTTPError as error:
        if error.code == 429:
            raise SystemExit(
                "Museum rate limit reached. Retry later or use --offline."
            ) from error
        raise


def search(museum, query, page):
    q = quote(query)
    if museum == "met":
        result = json.loads(
            request(f"{MET}/v1.1/search?hasImages=true&q={q}&limit=5&offset={page * 5}")
        )
        return (result.get("objectIDs") or [])[:5]
    result = json.loads(request(f"{AIC}/search?q={q}&limit=5&page={page + 1}"))
    return [r["id"] for r in result["data"][:5]]


def metadata(museum, number, raw):
    if museum == "met":
        d = raw
        if d.get("isPublicDomain") is not True or not d.get("primaryImage"):
            return
        kind = d.get("objectName") or d.get("classification")
        artist, date, credit = (
            d.get("artistDisplayName"),
            d.get("objectDate"),
            d.get("creditLine"),
        )
        source = d.get("objectURL")
        preview = d.get("primaryImageSmall") or d["primaryImage"]
        image = d["primaryImage"]
        tags = [t["term"] for t in d.get("tags") or []]
    else:
        d = raw["data"]
        if d.get("is_public_domain") is not True or not d.get("image_id"):
            return
        kind = d.get("artwork_type_title")
        artist, date, credit = (
            d.get("artist_display"),
            d.get("date_display"),
            d.get("credit_line"),
        )
        source = f"https://www.artic.edu/artworks/{number}"
        base = raw["config"]["iiif_url"] + "/" + d["image_id"]
        preview = base + "/full/843,/0/default.jpg"
        image = base + "/full/1686,/0/default.jpg"
        tags = d.get("subject_titles") or []
    if not re.fullmatch(
        r"paintings?|prints?|drawings?|woodblock prints?|watercolou?rs?|etchings?|engravings?|lithographs?|oil on canvas|hanging scroll|handscroll",
        kind or "",
        re.IGNORECASE,
    ):
        return
    return {
        "provider": museum,
        "work_id": f"{museum}:{number}",
        "title": d["title"],
        "artist": artist or "Unknown artist",
        "date": date or "",
        "credit": credit or "",
        "source": source,
        "preview": preview,
        "image": image,
        "category": kind,
        "tags": " ".join(tags),
        "description": re.sub("<[^>]*>", " ", d.get("description") or ""),
        "public_domain": True,
    }


def jpeg(data):
    from PIL import Image, ImageOps

    with Image.open(io.BytesIO(data), formats=["JPEG"]) as im:
        if im.width * im.height > 40000000:
            raise ValueError("Image too large")
        im.draft("RGB", (1920, 1080))
        im = ImageOps.exif_transpose(im).convert("RGB")
        im.thumbnail((1920, 1080), Image.Resampling.LANCZOS)
        out = io.BytesIO()
        im.save(out, "JPEG", quality=93)
        return out.getvalue()


def digest(data):
    return hashlib.sha256(data).hexdigest()


def acquire(museum, number):
    prefix = f"{museum}-{int(number)}"
    path = CACHE / (prefix + ".json")
    raw = read(path, None)
    if raw is None:
        url = f"{MET}/v1/objects/{number}" if museum == "met" else f"{AIC}/{number}"
        raw = json.loads(request(url))
        write(path, raw)
    item = metadata(museum, number, raw)
    if not item:
        return
    for url in dict.fromkeys(
        [item["preview"], item["image"]]
        if museum == "aic"
        else [item["image"], item["preview"]]
    ):
        try:
            data = jpeg(request(url))
            break
        except (OSError, ValueError) as error:
            print(prefix, error, flush=True)
            if isinstance(error, HTTPError) and error.code == 403:
                return
    else:
        return
    key = digest(data)
    name = f"art-{prefix}-{key}.jpg"
    (CACHE / name).write_bytes(data)
    return dict(item, image_id=key, filename=name)


def discover(config, selected):
    state = read(CACHE / "state.json", {"pages": {}, "art": {}, "seen": []})
    seen = set(state["seen"])
    art = state["art"]
    attempted = set()
    for mood in config["moods"]:
        if selected and mood["id"] not in selected:
            continue
        for query in mood["queries"]:
            for museum in ("met", "aic"):
                key = museum + ":" + query
                page = state["pages"].get(key, 0)
                try:
                    ids = search(museum, query, page)
                    for number in ids:
                        work = f"{museum}:{int(number)}"
                        seen.add(work)
                        if work in art or work in attempted:
                            continue
                        attempted.add(work)
                        try:
                            item = acquire(museum, number)
                            if item:
                                art[work] = item
                        except (ValueError, OSError, KeyError, TypeError) as error:
                            print(work, error, flush=True)
                    state["pages"][key] = page + 1 if ids else 0
                    state["seen"] = sorted(seen)
                    write(CACHE / "state.json", state)
                    print(key, len(seen), len(art), flush=True)
                except (ValueError, OSError, KeyError, TypeError) as error:
                    print(key, error, flush=True)
    return state


def film_cache(tv):
    films = []
    for title, _, artist, date, name, *_ in tv.old():
        if not re.fullmatch(r"[0-9]+-[a-f0-9]+[.]jpg", name):
            continue
        path = CACHE / name
        if not path.exists():
            data = tv.shell("cat files/" + name)
            jpeg(data)
            path.write_bytes(data)
        films.append(
            {
                "title": title,
                "artist": artist,
                "date": date,
                "filename": name,
                "image_id": digest(path.read_bytes()),
                "provider": "tmdb",
                "work_id": "tmdb:" + name.split("-")[0],
            }
        )
    write(CACHE / "films.json", films)


def normalize(text):
    return " ".join(text.casefold().split())


def evidence(item, mood):
    if item["provider"] == "tmdb":
        return [], False
    fields = {
        k: normalize(item.get(k, ""))
        for k in ("title", "category", "tags", "description")
    }

    def hits(terms):
        return {
            key: term
            for key, value in fields.items()
            for term in terms
            if normalize(term)
            and re.search(r"(?<!\w)" + re.escape(normalize(term)) + r"(?!\w)", value)
        }

    blocked = hits(mood.get("exclude_terms", []))
    if blocked:
        return ["Excluded by " + term for term in blocked.values()], False
    found = hits(mood.get("terms", []))
    auto = not mood["review_required"] and ("title" in found or len(found) >= 2)
    return [f"{k} · {v}" for k, v in found.items()], auto


def arrange(items, limits):
    works = {}
    for item in items:
        group = works.setdefault(item["work_id"], [])
        if len(group) < limits["max_items_per_work"]:
            group.append(item["image_id"])
    if len(works) < limits["min_works"]:
        return []
    result = []
    previous = None
    while works:
        key = max(works, key=lambda w: (w != previous, len(works[w])))
        result.append(works[key].pop(0))
        previous = key
        if not works[key]:
            del works[key]
    return result if len(result) >= limits["min_items"] else []


def curate(config, items, overrides):
    groups, review = [], {}
    order = {key: i for i, key in enumerate(overrides)}
    ids = {m["id"] for m in config["moods"]}
    if len(ids) != len(config["moods"]):
        raise ValueError("Duplicate mood")
    for key, rule in overrides.items():
        yes, no = set(rule.get("include", [])), set(rule.get("exclude", []))
        if not re.fullmatch("[a-f0-9]{64}", key) or yes & no or (yes | no) - ids:
            raise ValueError("Invalid or conflicting override for " + key)
    for mood in config["moods"]:
        mid = mood["id"]
        confirmed, matched, rows = [], [], []
        for item in items:
            rule = overrides.get(item["image_id"], {})
            why, auto = evidence(item, mood)
            if mid in rule.get("exclude", []):
                status = "Excluded"
            elif mid in rule.get("include", []):
                status = "Confirmed"
                confirmed.append(item)
            elif auto:
                status = "Rule match"
                matched.append(item)
            else:
                status = "Review"
            if why or status != "Review":
                rows.append((item, status, why))
        review[mid] = rows
        confirmed.sort(key=lambda item: order[item["image_id"]])
        keys = arrange(confirmed + matched, {**config["defaults"], **mood})
        if keys:
            groups.append({"id": mid, "name": mood["en"], "ids": keys})
    return groups, review


def sheet(config, items, review):
    esc = html.escape
    lines = [
        """<!doctype html><meta charset="utf-8"><title>Afterimage review</title>
<style>body{font:16px system-ui;background:#181719;color:#faf5ee;margin:3%}
section{display:grid;grid-template-columns:repeat(auto-fill,minmax(270px,1fr));gap:24px}
img{width:100%;height:210px;object-fit:contain;background:#272526}
a{color:#efd4ab}code{display:block;word-break:break-all;user-select:all;padding:8px 0}
small{display:block;color:#ccc}</style><h1>Afterimage</h1>
<p>Copy the image ID into overrides.json. Assign mood IDs in include or exclude arrays.</p>"""
    ]
    for mood in config["moods"] + [{"id": "all", "en": "All images"}]:
        mid = mood["id"]
        lines.append(f"<h2>{esc(mood['en'])} · {esc(mid)}</h2>")
        lines.append(esc(" · ".join(mood.get(k, "") for k in ("visual_cues", "avoid"))))
        lines.append("<section>")
        rows = (
            review[mid] if mid != "all" else [(i, "Manual review", []) for i in items]
        )
        for item, status, why in rows:
            src = item.get("source") or item["filename"]
            if urlsplit(src).scheme not in ("", "https"):
                src = item["filename"]
            lines.append(
                f'<article><img loading="lazy" src="thumb-{item["image_id"]}.jpg">'
                f'<a href="{esc(src)}">{esc(item["title"])}</a>'
                f"<small>{esc(item['work_id'])} · {esc(item['artist'])}</small>"
                f"{status} {esc(', '.join(why))}<code>{item['image_id']}</code></article>"
            )
        lines.append("</section>")
    (CACHE / "review.html").write_text("\n".join(lines))


def validate(items):
    from PIL import Image

    valid = {}
    for item in items:
        key, name = item["image_id"], item["filename"]
        if item["provider"] == "tmdb":
            if not re.fullmatch(r"[0-9]+-[a-f0-9]+[.]jpg", name):
                raise ValueError("Invalid film")
        else:
            work = item["work_id"]
            if (
                not re.fullmatch(r"(met|aic):[0-9]+", work)
                or item.get("public_domain") is not True
                or name != "art-" + work.replace(":", "-") + "-" + key + ".jpg"
                or not re.fullmatch("[a-f0-9]{64}", key)
            ):
                raise ValueError("Invalid artwork")
        data = (CACHE / name).read_bytes()
        if digest(data) != key:
            raise ValueError("Invalid image checksum")
        thumb = CACHE / ("thumb-" + key + ".jpg")
        if not thumb.exists():
            with Image.open(io.BytesIO(jpeg(data))) as im:
                im.thumbnail((480, 320))
                im.save(thumb)
        valid[key] = item
    return list(valid.values())


def publish(tv, items):
    previous = json.loads(
        tv.shell(
            "if test -f files/art.json; then cat files/art.json; else echo '[]'; fi"
        )
    )
    art = {i["image_id"]: i for i in previous}
    for item in items:
        name = item["filename"]
        if item["provider"] == "tmdb":
            if (
                tv.shell("sha256sum files/" + name).split()[0].decode()
                != item["image_id"]
            ):
                raise ValueError("Refresh local film cache with --films")
            continue
        if not tv.shell(f"if test -f files/{name}; then echo yes; fi").strip():
            tv.write(name, (CACHE / name).read_bytes())
        if tv.shell("sha256sum files/" + name).split()[0].decode() != item["image_id"]:
            raise ValueError("TV checksum mismatch")
        art[item["image_id"]] = item
    tv.write("art.json", json.dumps(list(art.values())).encode())
    tv.run(
        "shell",
        "am",
        "start",
        "-n",
        PACKAGE + "/.Home",
        "--ez",
        "collectionsUpdated",
        "true",
    )


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--config", type=Path, default=ROOT / "docs/moods.example.json")
    p.add_argument("--moods", nargs="+", default=["sublime", "stillness", "nostalgia"])
    p.add_argument("--offline", action="store_true")
    p.add_argument("--films", action="store_true", help="read local stills from the TV")
    mode = p.add_mutually_exclusive_group()
    mode.add_argument("--dry-run", action="store_true")
    mode.add_argument("--sync", action="store_true")
    args = p.parse_args()
    config = json.loads(args.config.read_text())
    CACHE.mkdir(exist_ok=True)
    path = CACHE / "overrides.json"
    if not path.exists():
        write(path, {})
    rules = {**config.get("overrides", {}), **read(path, {})}
    curate(config, [], rules)
    tv = TV(selected_device()) if args.films or args.sync else None
    if args.films:
        film_cache(tv)
    state = (
        read(CACHE / "state.json", {"seen": [], "art": {}})
        if args.offline
        else discover(config, args.moods)
    )
    if not state["art"] and not args.offline:
        raise SystemExit("No museum images available. Existing library retained.")
    items = validate(list(state["art"].values()) + read(CACHE / "films.json", []))
    groups, review = curate(config, items, rules)
    sheet(config, items, review)
    published = {key for g in groups for key in g["ids"]}
    pending = {i["image_id"] for i in items if i["image_id"] not in rules} - published
    cleared = 0
    for work in state["seen"]:
        museum, number = work.split(":")
        raw = read(CACHE / (museum + "-" + number + ".json"), None)
        if raw and metadata(museum, number, raw):
            cleared += 1
    print(
        "Discovered",
        len(state["seen"]),
        "rights and type verified",
        cleared,
        "available art",
        len(state["art"]),
        "pending",
        len(pending),
        "in local review groups",
        len(published),
    )
    print({g["name"]: len(g["ids"]) for g in groups}, CACHE / "review.html")
    if args.sync:
        if not items:
            raise SystemExit("No validated images. Existing library retained.")
        publish(tv, items)


if __name__ == "__main__":
    main()
