import os
import unittest

import run


class AffectedTest(unittest.TestCase):
    def test_a_screen_runs_its_own_flow(self):
        self.assertEqual(run.affected([run.SCREENS + "SearchScreen.kt"]), ["search"])

    def test_two_screens_run_both(self):
        paths = [run.SCREENS + "SettingsScreen.kt", run.SCREENS + "GuideGrid.kt"]
        self.assertEqual(run.affected(paths), ["live-tv-guide", "settings"])

    def test_shared_or_unknown_changes_run_everything(self):
        for path in ("app/src/main/java/com/slate/tv/ui/components/MediaCards.kt", "slate-core/build.gradle.kts",
                     "tools/mock-provider/server.py", "benchmark/src/main/java/com/slate/tv/e2e/E2eTest.kt",
                     "something/new.txt"):
            self.assertEqual(run.affected([run.SCREENS + "SearchScreen.kt", path]), list(run.FLOWS), path)

    def test_docs_and_other_platforms_run_nothing(self):
        self.assertEqual(run.affected(["README.md", "slate-apple/App.swift", "snapshot-builder/build.py"]), [])

    def test_every_flow_has_a_feature_file_and_a_test_class(self):
        for name, test in run.FLOWS.items():
            self.assertTrue(os.path.isfile(os.path.join(
                run.ROOT, ".agents/skills/verify/references/features", name + ".md")), name)
            self.assertTrue(os.path.isfile(os.path.join(
                run.ROOT, "benchmark/src/main/java/com/slate/tv/e2e", test + ".kt")), test)

    def test_only_emulators(self):
        for serial in ("192.168.28.32:5555", "R58M123", "emulator-5554;x"):
            with self.assertRaises(SystemExit):
                run.Emulator(serial)


if __name__ == "__main__":
    unittest.main()
