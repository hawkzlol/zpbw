"""Independently build only maintained 26.3 and exact final 26.4."""
from pathlib import Path
from datetime import datetime, timezone
import json
import os
import shutil
import subprocess
import time
from types import SimpleNamespace
import uuid
import zipfile

import verify_dual_native as stable

ROOT = Path(__file__).resolve().parents[1]


def wrapper_command(lane, windows=None):
    windows = os.name == "nt" if windows is None else windows
    # Source ZIPs/new checkouts need not preserve an executable mode bit.
    return [str(lane / "gradlew.bat")] if windows else ["sh", str(lane / "gradlew")]


def plan(root=ROOT):
    definitions = json.loads((root / "native-targets.json").read_text())
    if definitions.get("supportedMinecraft") != ["26.3", "26.4"] or tuple(definitions["targets"]) != ("26.3",):
        raise ValueError("Supported lanes must be Minecraft 26.3 and 26.4; 26.2 is retired")
    if "activePreview" in definitions:
        raise ValueError("Prerelease selection is historical, never a maintained build")
    final = definitions["finalNative"]
    if (final["lane"], final["minecraft"], final["projectRoot"], final["productVersion"],
            final["loaderMinecraftPredicate"],final["updateChannel"],final["sourceRoot"],
            final["loader"],final["fabricApi"]) != (
            "26.4", "26.4", "versions/mc26_4_final", "1.0.6", "=26.4", "stable", "src/native26_4_final",
            "0.20.1", "0.169.1+26.4"):
        raise ValueError("Unexpected exact final identity or dependency route")
    if final["toolchain"] != {"java":25,"gradle":"9.8.0","loom":"1.19.7","kotlin":"2.4.10",
                              "fabricLanguageKotlin":"1.13.13+kotlin.2.4.10"}:
        raise ValueError("Final toolchain pin drift")
    lane = root / final["projectRoot"]
    if lane.resolve() != lane or not (lane / "verify_product.py").is_file():
        raise ValueError("Missing or redirected maintained final root")
    if definitions["retiredMinecraft"]["26.2"]["retiredStartingWith"] != "1.0.6":
        raise ValueError("Missing 26.2 retirement policy")
    return definitions


def main():
    definitions = plan()
    before, _ = stable.fingerprint(ROOT)
    run = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ") + "-" + uuid.uuid4().hex[:8]
    output = ROOT / "artifacts/supported-builds" / run
    output.mkdir(parents=True, exist_ok=False)
    if stable.main(SimpleNamespace(initialize_locks=False)):
        raise RuntimeError("Maintained 26.3 build failed; no supported set collected")
    pointer = json.loads((ROOT / "artifacts/current-pair.json").read_text())
    stable_pair = ROOT / "artifacts/native-pairs" / pointer["runId"]
    manifest = json.loads((stable_pair / "native-pair.json").read_text())
    if set(manifest["lanes"]) != {"26.3"} or manifest["sourceDigest"] != before:
        raise ValueError("Stable output does not match the current supported source")
    final = definitions["finalNative"]
    lane = ROOT / final["projectRoot"]
    command = wrapper_command(lane) + ["clean", "test", "build", "effectiveSources", "--console=plain",
               "--no-daemon", "--no-configuration-cache", "--max-workers=4"]
    started = time.time_ns()
    with (output / "mc26.4.log").open("w", encoding="utf8") as log:
        log.write(json.dumps({"arguments": command, "sourceDigest": before}) + "\n")
        log.flush()
        result = subprocess.run(command, cwd=lane, env=stable.java_environment(), stdout=log,
                                stderr=subprocess.STDOUT)
    completed = time.time_ns()
    if result.returncode:
        raise RuntimeError("Final26.4 build failed; partial set remains uncollected at " + str(output))
    counts, xml = stable.test_results(lane, started, completed)
    name = f"zpbw-mc{final['minecraft']}-{final['productVersion']}.jar"
    artifact = lane / "build/libs" / name
    if not artifact.is_file() or not started <= artifact.stat().st_mtime_ns <= completed:
        raise ValueError("Missing or stale exact final artifact")
    with zipfile.ZipFile(artifact) as jar:
        metadata = json.loads(jar.read("fabric.mod.json"))
        if (metadata["id"], metadata["version"], metadata["depends"]["minecraft"]) != (
                "zpbw", final["productVersion"], "=26.4"):
            raise ValueError("Wrong native final product")
        if stable.compiled_native_target(jar.read("com/hawkslol/zpbw/nativebridge/NativeIdentity.class")) != "26.4":
            raise ValueError("Wrong compiled final identity")
    if stable.fingerprint(ROOT)[0] != before:
        raise ValueError("Source changed during supported builds")
    stable_identity = manifest["lanes"]["26.3"]
    source = stable_pair / stable_identity["name"]
    if stable.digest(source) != stable_identity["sha256"]:
        raise ValueError("Stable collection changed")
    shutil.copy2(source, output / source.name)
    shutil.copy2(artifact, output / name)
    for original, copied in ((source, output / source.name), (artifact, output / name)):
        if stable.digest(original) != stable.digest(copied):
            raise ValueError("Collected native bytes differ")
    receipt = {"status": "BUILT_UNQUALIFIED", "sourceDigest": before, "runId": run,
               "stableReceipt": str(stable_pair / "native-pair.json"),
               "lanes": {"26.3": stable_identity, "26.4": {
                   "game": final["minecraft"], "name": name, "sha256": stable.digest(artifact),
                   "tests": counts, "testResults": xml}},
               "updateChannel": "stable", "publicationOrDeployment": False}
    (output / "receipt.json").write_text(json.dumps(receipt, indent=2) + "\n", encoding="utf8")
    (output / "COMPLETE").write_text(run + "\n")
    print("BUILT_UNQUALIFIED: " + str(output), flush=True)


if __name__ == "__main__":
    main()
