"""Export a private, consistent SQLite snapshot to JSONL. Usage: python3 export.py collection.jsonl"""

import hashlib
import json
import os
import subprocess
import sys
import tempfile
import uuid

from device import selected_device


def verify(stream, digest):
    checksum = hashlib.sha256()
    tables = set()
    try:
        for i, line in enumerate(stream):
            checksum.update(line)
            row = json.loads(line)
            if not isinstance(row, dict) or row.get("schema_version") != 2:
                raise ValueError
            kind = row.get("type")
            if i == 0:
                if kind != "schema":
                    raise ValueError
            elif kind == "fields" and isinstance(row.get("columns"), list):
                tables.add(row["table"])
            elif kind not in tables:
                raise ValueError
    except (KeyError, ValueError, TypeError) as error:
        raise SystemExit("Invalid snapshot") from error
    if tables != {"images", "favorites", "events", "candidates"}:
        raise SystemExit("Incomplete snapshot")
    if not digest or checksum.hexdigest() != digest[0]:
        raise SystemExit("Snapshot checksum mismatch")


def main():
    if len(sys.argv) != 2:
        raise SystemExit("usage: python3 export.py collection.jsonl")
    adb = ["adb", "-s", selected_device()]
    private = adb + ["shell", "-T", "run-as", "ca.qp.afterimage"]
    if subprocess.run(private + ["true"], check=False).returncode:
        raise SystemExit("Export requires the debug build and an authorized TV")
    token = uuid.uuid4().hex
    name = "files/export-" + token + ".jsonl"
    result = subprocess.check_output(
        adb
        + [
            "shell",
            "am",
            "broadcast",
            "-a",
            "ca.qp.afterimage.EXPORT",
            "-n",
            "ca.qp.afterimage/.Export",
            "--es",
            "snapshot",
            token,
        ],
        text=True,
    )
    if "result=1" not in result:
        raise SystemExit("Snapshot failed")
    # Write beside the target and rename, so a dropped connection keeps the previous export.
    target = sys.argv[1]
    try:
        digest = subprocess.check_output(
            private + ["sha256sum", name], text=True
        ).split()
        with tempfile.TemporaryDirectory(
            dir=os.path.dirname(os.path.abspath(target))
        ) as folder:
            partial = os.path.join(folder, "snapshot.jsonl")
            with open(
                partial, "x+b", opener=lambda path, flags: os.open(path, flags, 0o600)
            ) as out:
                subprocess.run(private + ["cat", name], stdout=out, check=True)
                out.seek(0)
                verify(out, digest)
            os.replace(partial, target)
    finally:
        subprocess.run(private + ["rm", "-f", name], check=False)


if __name__ == "__main__":
    main()
