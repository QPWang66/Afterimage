"""One-way Mac -> Fire TV photo sync. Never send credentials to adb."""

import argparse, getpass, hashlib, json, re, shlex, subprocess
from pathlib import Path
from urllib.request import Request, build_opener, HTTPRedirectHandler
from urllib.error import HTTPError, URLError

ROOT = Path(__file__).resolve().parent
from device import PACKAGE as PKG, selected_device


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


def fetch(url, token=None, *, headers=None):
    req = Request(url, headers=headers or {})
    if token:
        if not url.startswith("https://api.themoviedb.org/3/"):
            raise ValueError("Invalid API endpoint")
        req.add_header("Authorization", "Bearer " + token)
    with build_opener(NoRedirect).open(req, timeout=25) as response:
        data = response.read(12 * 1024 * 1024 + 1)
    if len(data) > 12 * 1024 * 1024:
        raise ValueError("Image too large")
    return data


def pick(images):
    options = [
        i
        for i in images
        if i.get("iso_639_1") is None
        and i["width"] >= 1920
        and i["height"] >= 1080
        and abs(i["width"] / i["height"] - 16 / 9) < 0.035
        and re.fullmatch(r"/[a-zA-Z0-9_-]+\.jpg", i["file_path"])
    ]
    return max(
        options,
        key=lambda i: (
            i["width"] >= 3840,
            i.get("vote_average", 0),
            i.get("vote_count", 0),
        ),
        default=None,
    )


def download(mid, token):
    result = json.loads(
        fetch(
            f"https://api.themoviedb.org/3/movie/{mid}/images?include_image_language=null",
            token,
        )
    )
    photo = pick(result["backdrops"])
    if not photo:
        raise ValueError("No suitable backdrop")
    data = fetch("https://image.tmdb.org/t/p/original" + photo["file_path"])
    if not data.startswith(b"\xff\xd8") or not data.endswith(b"\xff\xd9"):
        raise ValueError("Invalid JPEG")
    digest = hashlib.sha256(data).hexdigest()
    return (
        f"{mid}-{digest[:16]}.jpg",
        data,
        dict(
            schema_version=2,
            sha256=digest,
            source_path=photo["file_path"],
            width=photo["width"],
            height=photo["height"],
        ),
    )


class TV:
    def __init__(self, serial):
        self.adb = ["adb", "-s", serial]

    def run(self, *args, data=None):
        return subprocess.run(
            self.adb + list(args), input=data, stdout=subprocess.PIPE, check=True
        ).stdout

    def shell(self, cmd, data=None):
        return self.run(
            "shell", "-T", "run-as " + PKG + " sh -c " + shlex.quote(cmd), data=data
        )

    def write(self, name, data):
        if not re.fullmatch(r"((movies|art|moods)\.json|[0-9]+-[a-f0-9]+\.jpg|art-(met|aic)-[0-9]+-[a-f0-9]{64}\.jpg)", name):
            raise ValueError()
        self.shell(
            f"mkdir -p files && cd files && cat > {name}.tmp && test $(wc -c < {name}.tmp) -eq {len(data)} && mv {name}.tmp {name}",
            data,
        )

    def has(self, name):
        if not re.fullmatch(r"[0-9]+-[a-f0-9]+[.]jpg", name):
            return False
        return (
            self.shell(f"if test -s files/{name}; then echo yes; fi").strip() == b"yes"
        )

    def old(self):
        return json.loads(
            self.shell(
                "if test -f files/movies.json; then cat files/movies.json; else echo []; fi"
            )
        )

    def start(self):
        self.run("shell", "am", "start", "-S", "-n", PKG + "/.Home")


def sync(tv, token, movies):
    old = tv.old()
    cache = {
        int(f[4].split("-")[0]): f
        for f in old
        if re.fullmatch(r"[0-9]+-[a-f0-9]+\.jpg", f[4])
    }
    rows = []
    count = 0
    for mid, *labels in movies:
        try:
            name, data, meta = download(int(mid), token)
            if mid not in cache or cache[mid][4] != name or not tv.has(name):
                tv.write(name, data)
            rows.append(labels + [name, meta])
            count += 1
            print("OK", labels[0])
        except (HTTPError, URLError, TimeoutError, ValueError, KeyError) as err:
            if isinstance(err, HTTPError) and err.code in (401, 403, 429):
                raise SystemExit(
                    f"TMDB HTTP {err.code}. Previous catalog preserved."
                ) from None
            print("Skipped", mid, type(err).__name__)
            if mid in cache:
                rows.append(cache[mid])
    if not count:
        raise SystemExit("No new images available. Previous catalog preserved.")
    tv.write("movies.json", json.dumps(rows, ensure_ascii=False).encode())
    # Older images may still belong to Saved, including during a concurrent save.
    tv.start()


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--serial")
    p.add_argument("--clipboard", action="store_true")
    args = p.parse_args()
    tv = TV(selected_device(args.serial))
    token = (
        subprocess.check_output(["pbpaste"]).decode("utf-8", "replace")
        if args.clipboard
        else getpass.getpass("TMDB Read Access Token: ")
    ).strip()
    if not re.fullmatch(r"eyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+", token):
        raise SystemExit(
            "Expected a TMDB API Read Access Token. Copy it again or use the hidden prompt."
        )
    sync(tv, token, json.loads((ROOT / "movies.json").read_text()))


if __name__ == "__main__":
    main()
