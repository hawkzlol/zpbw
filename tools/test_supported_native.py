"""Supported-route regressions use synthetic configuration, never native clients/builds."""
import copy
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

import verify_supported_native as supported


class SupportPolicyTest(unittest.TestCase):
    def test_independent_wrapper_handles_unix_mode_and_windows_paths(self):
        lane=Path("native root with spaces")
        self.assertEqual(supported.wrapper_command(lane,True),[str(lane/"gradlew.bat")])
        self.assertEqual(supported.wrapper_command(lane,False),["sh",str(lane/"gradlew")])

    def test_current_policy_selects_only_supported_routes(self):
        definitions = supported.plan()
        self.assertEqual(list(definitions["targets"]), ["26.3"])
        self.assertEqual(definitions["finalNative"]["minecraft"], "26.4")
        self.assertNotIn("productVersion", definitions["finalNative"])
        self.assertEqual("1.0.6-pre.1", definitions["previewVerification"]["productVersion"])
        self.assertEqual("1.0.6-rc.2", definitions["historicalPreviews"][0]["productVersion"])
        self.assertNotIn("activePreview",definitions)
        self.assertEqual(supported.stable.ACTIVE_TARGETS, ("26.3",))

    def test_retired_prerelease_and_wrong_final_routes_fail_before_any_build(self):
        definitions = supported.plan()
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder).resolve()
            lane = root / "versions/mc26_4_final"
            lane.mkdir(parents=True)
            (lane / "verify_product.py").write_text("# fixture")
            for mutation in ("retired-lane", "wrong-game", "wrong-root", "preview-selection", "wrong-channel",
                             "pin-drift", "missing-retirement", "split-version", "missing-version"):
                changed = copy.deepcopy(definitions)
                if mutation == "split-version":
                    changed["finalNative"]["productVersion"] = "1.2.33"
                if mutation == "missing-version":
                    del changed["productVersion"]
                if mutation == "retired-lane":
                    changed["targets"]["26.2"] = {}
                if mutation == "wrong-game":
                    changed["finalNative"]["minecraft"] = "26.4-rc-1"
                if mutation == "wrong-root":
                    changed["finalNative"]["projectRoot"] = "versions/mc26_4_rc1"
                if mutation == "preview-selection":changed["activePreview"] = {"minecraft":"26.4-rc-1"}
                if mutation == "wrong-channel":changed["finalNative"]["updateChannel"] = "preview"
                if mutation == "pin-drift":changed["finalNative"]["toolchain"]["loom"] = "unknown"
                if mutation == "missing-retirement":
                    changed["retiredMinecraft"]["26.2"]["retiredStartingWith"] = "1.0.7"
                (root / "native-targets.json").write_text(json.dumps(changed))
                with self.subTest(mutation=mutation), self.assertRaises(ValueError):
                    supported.plan(root)

    def test_retired_cli_target_is_rejected_without_a_native_build(self):
        result = subprocess.run([sys.executable, "-B", str(Path(__file__).with_name("verify_dual_native.py")),
                                 "--check-sources", "26.2"], capture_output=True, text=True)
        self.assertEqual(result.returncode, 2)
        self.assertIn("invalid choice", result.stderr)


if __name__ == "__main__":
    unittest.main()
