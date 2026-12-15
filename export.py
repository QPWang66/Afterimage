"""Export a private, consistent SQLite snapshot to JSONL. Usage: python3 export.py collection.jsonl"""

import os
import subprocess
import sys
import uuid
from device import selected_device


def main():
    if len(sys.argv) != 2:
        raise SystemExit("usage: python3 export.py collection.jsonl")
    adb = ["adb", "-s", selected_device()]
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
    partial = target + ".partial"
    try:
        with open(partial, "wb") as out:
            subprocess.run(
                adb + ["exec-out", "run-as", "ca.qp.afterimage", "cat", name],
                stdout=out,
                check=True,
            )
        os.replace(partial, target)
    finally:
        if os.path.exists(partial):
            os.remove(partial)
        subprocess.run(adb + ["shell", "run-as", "ca.qp.afterimage", "rm", "-f", name])


if __name__ == "__main__":
    main()
