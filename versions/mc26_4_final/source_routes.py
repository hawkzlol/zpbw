"""Resolve one exact final26.4 implementation per logical production source."""
import hashlib
import json
from pathlib import Path
import sys

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools"))
from verify_dual_native import source_routes


def routes():
    definitions = json.loads((ROOT / "native-targets.json").read_bytes())
    selected = source_routes(ROOT, definitions, "26.3")
    selected.pop("kotlin/com/hawkslol/zpbw/nativebridge/NativeOverlayPipeline.kt")
    expected = {
        "src/native26_4": ["NativeGuiTexture.kt", "NativeSettingsScreen.kt", "NativeOverlayRendering.kt", "NativeUiSound.kt"],
        "src/native26_4_rc1": ["ZpbwAuthoritativeMotionMixin.java"],
        "src/native26_4_final": ["NativeIdentity.kt"],
    }
    for directory, files in expected.items():
        for name in files:
            language = "java" if name.endswith(".java") else "kotlin"
            package = "mixin" if language == "java" else "nativebridge"
            relative = f"{language}/com/hawkslol/zpbw/{package}/{name}"
            source = ROOT / directory / relative
            if not source.is_file() or source.resolve() != source:
                raise ValueError("Missing or redirected final26.4 source " + str(source))
            if relative not in selected:
                raise ValueError("Unknown final26.4 replacement " + relative)
            selected[relative] = {"path": source.relative_to(ROOT).as_posix(),
                                  "sha256": hashlib.sha256(source.read_bytes()).hexdigest(),
                                  "owner": "26.4"}
    return selected


if __name__ == "__main__":
    print(json.dumps(routes()))
