"""Export a private, consistent SQLite snapshot to JSONL. Usage: python3 export.py > collection.jsonl"""

import subprocess
import sys
import uuid
from device import selected_device


def main():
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
    try:
        subprocess.run(
            adb + ["exec-out", "run-as", "ca.qp.afterimage", "cat", name],
            stdout=sys.stdout.buffer,
            check=True,
        )
    finally:
        subprocess.run(
            adb + ["shell", "run-as", "ca.qp.afterimage", "rm", "-f", name], check=True
        )


if __name__ == "__main__":
    main()
