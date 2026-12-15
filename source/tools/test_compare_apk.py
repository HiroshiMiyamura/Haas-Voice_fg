"""Regression tests for comparing release APK contents, independent of Android tools."""

from contextlib import redirect_stderr, redirect_stdout
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
import warnings
import zipfile

from compare_apk import REQUIRED, SIGNING_ENTRIES, compare, payload


class CompareApkTest(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.folder = Path(temp.name)
        self.content = {name: name.encode() for name in REQUIRED | {"assets/Terms.txt"}}
        self.left = self.archive("reference.apk", self.content.items())

    def archive(self, filename, entries):
        path = self.folder / filename
        with zipfile.ZipFile(path, "w") as archive, warnings.catch_warnings():
            warnings.filterwarnings("ignore", "Duplicate name:", UserWarning)
            for name, data in entries:
                archive.writestr(name, data)
        return path

    def result(self, data):
        right = self.archive("other.apk", data.items())
        with redirect_stdout(StringIO()), redirect_stderr(StringIO()):
            return compare(self.left, right)

    def test_only_known_signature_entries_are_ignored(self):
        self.assertEqual(0, self.result({**self.content, **dict.fromkeys(SIGNING_ENTRIES, b"signature")}))
        for extra in ("META-INF/OTHER.RSA", "META-INF/extra", "classes2.dex"):
            with self.subTest(extra=extra):
                self.assertEqual(1, self.result({**self.content, extra: b"extra"}))

    def test_changes_and_omissions_are_detected(self):
        for name in self.content:
            with self.subTest(name=name):
                self.assertEqual(1, self.result({**self.content, name: b"changed"}))
        self.assertEqual(1, self.result({k: v for k, v in self.content.items() if k in REQUIRED}))

    def test_missing_or_duplicate_required_entries_are_refused(self):
        for items in [[], [*self.content.items(), ("classes.dex", b"x")]]:
            with self.assertRaises(ValueError):
                payload(self.archive("invalid.apk", items))


if __name__ == "__main__":
    unittest.main()
