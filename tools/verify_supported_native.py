"""Independently build only maintained 26.3 and exact final 26.4."""
import argparse
from pathlib import Path
from datetime import datetime, timezone
import hashlib
import json
import os
import re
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
    version = definitions.get("productVersion")
    if "productVersion" in final or not isinstance(version, str) or not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version):
        raise ValueError("Expected one stable productVersion at the manifest root")
    if (final["lane"], final["minecraft"], final["projectRoot"],
            final["loaderMinecraftPredicate"],final["updateChannel"],final["sourceRoot"],
            final["loader"],final["fabricApi"]) != (
            "26.4", "26.4", "versions/mc26_4_final", "=26.4", "stable", "src/native26_4_final",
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


def stable_product(root, version, source_digest):
    pointer = json.loads((root / "artifacts/current-pair.json").read_bytes())
    run = pointer["runId"]
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9-]{0,95}", run):
        raise ValueError("Invalid stable run identity")
    pair = root / "artifacts/native-pairs" / run
    path = stable.regular(pair / "native-pair.json", root)
    if (root / pointer["manifest"] != path or stable.digest(path) != pointer["sha256"] or
            (pair / "COMPLETE").read_text().strip() != run):
        raise ValueError("Stable pointer does not identify a complete pair")
    manifest = json.loads(path.read_bytes())
    receipt = json.loads(stable.regular(pair / "receipt-mc26.3.json", pair).read_bytes())
    if (set(manifest["lanes"]) != {"26.3"} or manifest["productVersion"] != version or
            manifest["status"] != "BUILT_UNQUALIFIED" or receipt["target"] != "26.3" or
            receipt["success"] is not True or receipt["effectiveSources"]["version"] != version or
            any(r["sourceDigest"] != source_digest or r["runId"] != run for r in (manifest, receipt))):
        raise ValueError("Stable receipts do not match the current supported build")
    jar = stable.regular(pair / f"zpbw-mc26.3-{version}.jar", pair)
    identity = stable.inspect_jar(jar, "26.3", version)
    if (manifest["lanes"]["26.3"] != identity or receipt["artifact"] != identity or
            Path(receipt["artifactPath"]).name != jar.name):
        raise ValueError("Stable archive and receipt disagree")
    return path, jar, identity


def checked_copy(source, target, expected):
    if target.exists() or target.is_symlink() or stable.digest(source) != expected:
        raise ValueError("Changed input or occupied destination for " + target.name)
    shutil.copy2(source, target)
    if stable.digest(target) != expected:
        raise ValueError("Collected bytes differ for " + target.name)


def final_product(root, lane, output, version, started, completed):
    """Keep verified raw evidence inside this run, independent of subsequent clean builds."""
    counts, xml = stable.test_results(lane, started, completed)
    build = lane / "build"
    evidence = output / "evidence/mc26.4"
    evidence.mkdir(parents=True)
    log = stable.regular(output / "mc26.4.log", output)
    archived = [{"path": log.name, "sha256": stable.digest(log)}]

    def archive(path, expected=None):
        path = stable.regular(path, build)
        if not started <= path.stat().st_mtime_ns <= completed:
            raise ValueError("Stale evidence for " + path.name)
        target = evidence / path.name
        pinned = expected if expected is not None else stable.digest(path)
        checked_copy(path, target, pinned)
        archived.append({"path": target.relative_to(output).as_posix(), "sha256": pinned})
        return target

    product = json.loads(archive(build / "product-receipt.json").read_bytes())
    inputs = json.loads(archive(build / "verified-inputs.json", product["verifiedInputsSha256"]).read_bytes())
    archive(build / "resolved-inputs.json", inputs["resolvedInputsSha256"])
    effective = json.loads(archive(build / "reports/native/effective-sources.json").read_bytes())
    selected = inputs["sources"]
    expected_sources = {name: {**entry, "path": str(root / entry["path"])} for name, entry in selected.items()}
    if (not selected or selected != product["sources"] or effective["version"] != version or
            effective["target"] != "26.4" or effective["sources"] != expected_sources):
        raise ValueError("Final source reports disagree")

    jar = stable.regular(build / "libs" / f"zpbw-mc26.4-{version}.jar", build)
    if (not started <= jar.stat().st_mtime_ns <= completed or product["status"] != "BUILT_UNQUALIFIED" or
            product["artifact"] != str(jar) or product["bytes"] != jar.stat().st_size):
        raise ValueError("Stale or mismatched final product receipt")
    target = output / jar.name
    checked_copy(jar, target, product["sha256"])
    with zipfile.ZipFile(target) as z:
        metadata = json.loads(z.read("fabric.mod.json"))
        if (metadata != product["descriptor"] or
                (metadata["id"], metadata["version"], metadata["depends"]["minecraft"]) !=
                ("zpbw", version, "=26.4")):
            raise ValueError("Wrong native final product")
        if stable.compiled_native_target(z.read("com/hawkslol/zpbw/nativebridge/NativeIdentity.class")) != "26.4":
            raise ValueError("Wrong compiled final identity")

    # Rebase only the paths. Keep the original test digests, sizes and timestamps.
    files = []
    for item in xml["files"]:
        copy = archive(Path(item["path"]), item["sha256"])
        files.append({**item, "path": copy.relative_to(output).as_posix()})
    return {"game": "26.4", "name": jar.name, "sha256": product["sha256"], "metadata": metadata,
            "tests": counts, "testResults": {"files": files, "sha256": hashlib.sha256(stable.canonical(files)).hexdigest()},
            "collectedEvidence": archived}


def main(ci_evidence=False):
    definitions = plan(ROOT)
    version = definitions["productVersion"]
    before, _ = stable.fingerprint(ROOT)
    run = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ") + "-" + uuid.uuid4().hex[:8]
    output = ROOT / "artifacts/supported-builds" / run
    output.mkdir(parents=True, exist_ok=False)
    if stable.main(SimpleNamespace(initialize_locks=False)):
        raise RuntimeError("Maintained 26.3 build failed; no supported set collected")
    manifest, source, identity = stable_product(ROOT, version, before)
    lane = ROOT / definitions["finalNative"]["projectRoot"]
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
    final = final_product(ROOT, lane, output, version, started, completed)
    checked_copy(source, output / source.name, identity["sha256"])
    if stable.fingerprint(ROOT)[0] != before:
        raise ValueError("Source changed during supported builds")
    receipt = {"status": "BUILT_UNQUALIFIED", "sourceDigest": before, "runId": run,
               "productVersion": version, "stableReceipt": str(manifest), "lanes": {"26.3": identity, "26.4": final},
               "updateChannel": "stable", "publicationOrDeployment": False}
    stable.write_json(output / "receipt.json", receipt)
    (output / "COMPLETE").write_text(run + "\n")
    if ci_evidence:
        from ci_evidence import export
        export(output, manifest.parent, ROOT / "artifacts/ci-evidence", receipt)
    print("BUILT_UNQUALIFIED: " + str(output), flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ci-evidence", action="store_true", help="Export this run to a new artifacts/ci-evidence directory")
    main(parser.parse_args().ci_evidence)
