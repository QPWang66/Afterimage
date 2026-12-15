import hashlib
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import export


class ExportTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.target = Path(folder.name, "collection.jsonl")
        self.target.write_bytes(b"previous")
        rows = [{"type": "schema", "schema_version": 2}]
        for table in ("images", "favorites", "events", "candidates"):
            rows.append(
                {
                    "type": "fields",
                    "schema_version": 2,
                    "table": table,
                    "columns": ["id"],
                }
            )
        self.valid = b"".join(json.dumps(row).encode() + b"\n" for row in rows)

    def transfer(self, data, source):
        def output(cmd, **kwargs):
            if "sha256sum" in cmd:
                return hashlib.sha256(source).hexdigest() + "  snapshot"
            return "Broadcast completed: result=1"

        def run(cmd, **kwargs):
            if "cat" in cmd:
                kwargs["stdout"].write(data)
            return subprocess.CompletedProcess(cmd, 0)

        with (
            patch.object(sys, "argv", ["export.py", str(self.target)]),
            patch.object(export, "selected_device", return_value="dummy"),
            patch.object(subprocess, "check_output", side_effect=output),
            patch.object(subprocess, "run", side_effect=run),
        ):
            export.main()

    def test_failed_copy_keeps_previous(self):
        for data in (b"run-as: package not debuggable", b"", self.valid[:-1]):
            with self.assertRaises(SystemExit):
                self.transfer(data, self.valid)
            self.assertEqual(self.target.read_bytes(), b"previous")
        for data in (b"{}\n", self.valid + b"invalid\n"):
            with self.assertRaises(SystemExit):
                self.transfer(data, data)
        self.assertEqual(self.target.read_bytes(), b"previous")
        self.assertEqual(list(self.target.parent.iterdir()), [self.target])

    def test_release_does_not_create_or_overwrite_snapshot(self):
        with (
            patch.object(sys, "argv", ["export.py", str(self.target)]),
            patch.object(export, "selected_device", return_value="dummy"),
            patch.object(
                subprocess, "run", return_value=subprocess.CompletedProcess([], 1)
            ),
            patch.object(subprocess, "check_output") as snapshot,
        ):
            with self.assertRaises(SystemExit):
                export.main()
            snapshot.assert_not_called()
        self.assertEqual(self.target.read_bytes(), b"previous")

    def test_success(self):
        self.transfer(self.valid, self.valid)
        self.assertEqual(self.target.read_bytes(), self.valid)
