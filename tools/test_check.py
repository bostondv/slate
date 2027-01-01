import subprocess
import tempfile
import unittest
from pathlib import Path

import check


class FingerprintTest(unittest.TestCase):
    def test_changes_with_inputs_but_not_with_docs(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            subprocess.run(["git", "init", "-q", tmp], check=True)
            (root / "a.kt").write_text("1")
            subprocess.run(["git", "add", "a.kt"], cwd=root, check=True)
            seen = [check.fingerprint(root, {})]

            def changed():
                seen.append(check.fingerprint(root, {}))
                return seen[-1] != seen[-2]

            (root / "README.md").write_text("docs")
            self.assertFalse(changed())
            for name in ("CHANGELOG.md", "untracked.kt", "local.properties"):
                (root / name).write_text("new")
                self.assertTrue(changed(), name)
            (root / "a.kt").unlink()
            self.assertTrue(changed())
            self.assertNotEqual(seen[-1], check.fingerprint(root, {"TMDB_API_KEY": "x"}))


if __name__ == "__main__":
    unittest.main()
