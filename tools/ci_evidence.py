"""Collect one supported build, or verify its extracted evidence with Python alone."""
import argparse
import hashlib
import json
from pathlib import Path
import re
from xml.etree import ElementTree

STATUS = "BUILT_UNQUALIFIED"
REPORTS = {"26.3": ("effective-sources.json",),
           "26.4": ("effective-sources.json", "product-receipt.json", "verified-inputs.json", "resolved-inputs.json")}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def inventory_digest(items):
    return sha(json.dumps(items, sort_keys=True, separators=(",", ":")).encode())


def basename(path):
    # Original receipts contain absolute paths on either runner OS. Never open them.
    return path.replace("\\", "/").split("/")[-1]


def reports(game, lane):
    prefix = f"evidence/mc{game}/"
    files = lane["testResults"]["files"]
    require(files and inventory_digest(files) == lane["testResults"]["sha256"], "Invalid XML inventory")
    expected = {prefix + name for name in REPORTS[game]}
    for item in files:
        name = basename(item["path"])
        require(re.fullmatch(r"TEST-[\w.$-]+\.xml", name) and prefix + name not in expected, "Invalid test filename")
        expected.add(prefix + name)
    entries = lane["collectedEvidence"]
    pins = {entry["path"]: entry["sha256"] for entry in entries}
    log = "mc26.4.log" if game == "26.4" else prefix + "mc26.3.log"
    require(len(pins) == len(entries) and set(pins) == expected | {log}, "Unexpected evidence inventory")
    return {path: pins[path] for path in sorted(expected)}


def jar_sums(receipt):
    lines = []
    for game in REPORTS:
        lane = receipt["lanes"][game]
        name = f"zpbw-mc{game}-{receipt['productVersion']}.jar"
        require(lane["name"] == name and re.fullmatch("[0-9a-f]{64}", lane["sha256"]), "Invalid JAR identity")
        lines.append(f"{lane['sha256']}  {name}\n")
    return "".join(lines).encode()


def export(output, pair, destination, receipt):
    """Use the two just-built directories, never the latest build pointer or a wildcard."""
    import verify_dual_native as stable

    root = output.parents[2]
    require(destination.parent == root / "artifacts" and destination.name not in ("", ".", ".."),
            "CI evidence must have its own directory under artifacts")
    destination.mkdir(exist_ok=False)
    require(destination.resolve() == destination, "Redirected CI directory")

    def copy(source, name, expected=None):
        data = stable.regular(source, root).read_bytes()
        require(expected is None or sha(data) == expected, "Changed build evidence: " + name)
        path = destination / name
        path.parent.mkdir(parents=True, exist_ok=True)
        with path.open("xb") as stream:
            stream.write(data)
        return data

    require(output.name == receipt["runId"] and str(pair / "native-pair.json") == receipt["stableReceipt"],
            "Wrong build directories")
    require(json.loads(copy(output / "receipt.json", "receipt.json")) == receipt, "Supported receipt changed")
    copy(output / "COMPLETE", "COMPLETE")
    copy(pair / "COMPLETE", "stable/COMPLETE")
    copy(pair / "native-pair.json", "stable/native-pair.json")
    first = json.loads(copy(pair / "receipt-mc26.3.json", "stable/receipt-mc26.3.json"))
    copy(root / "artifacts/build-runs" / pair.name / "inputs.json", "inputs.json")
    copy(root / "tools/ci_evidence.py", "ci_evidence.py")
    for game, folder, lane in (("26.3", pair, first), ("26.4", output, receipt["lanes"]["26.4"])):
        identity = receipt["lanes"][game]
        require(stable.digest(stable.regular(output / identity["name"], output)) == identity["sha256"],
                "Built JAR changed")
        for name, digest in reports(game, lane).items():
            copy(folder / name, name, digest)
    (destination / "JAR-SHA256SUMS").write_bytes(jar_sums(receipt))
    (destination / "SHA256SUMS").write_bytes(checksums(destination))
    verify(destination)


def checksums(folder):
    lines = []
    for path in sorted(folder.rglob("*"), key=lambda p: p.relative_to(folder).as_posix()):
        require(not path.is_symlink() and path.resolve() == path, "Redirected evidence path")
        if path.is_file() and path != folder / "SHA256SUMS":
            lines.append(f"{sha(path.read_bytes())}  {path.relative_to(folder).as_posix()}\n")
    return "".join(lines).encode()


def verify(folder):
    folder = folder.resolve()
    require(checksums(folder) == (folder / "SHA256SUMS").read_bytes(), "Evidence checksum mismatch")

    def read(name):
        return json.loads((folder / name).read_bytes())

    receipt, pair = read("receipt.json"), read("stable/native-pair.json")
    first, inputs = read("stable/receipt-mc26.3.json"), read("inputs.json")
    version = receipt["productVersion"]
    lanes = receipt["lanes"]
    require(receipt["status"] == pair["status"] == STATUS and receipt["publicationOrDeployment"] is False
            and set(lanes) == set(REPORTS) and pair["productVersion"] == version
            and receipt["runId"] == (folder / "COMPLETE").read_text().strip()
            and pair["runId"] == first["runId"] == (folder / "stable/COMPLETE").read_text().strip()
            and receipt["stableReceipt"].replace("\\", "/").endswith(f"/{pair['runId']}/native-pair.json")
            and first["success"] is True and first["target"] == "26.3"
            and pair["lanes"] == {"26.3": first["artifact"]} and first["artifact"] == lanes["26.3"]
            and jar_sums(receipt) == (folder / "JAR-SHA256SUMS").read_bytes(), "Inconsistent build identities")
    sources = dict(inputs["files"])
    require(inputs["sourceDigest"] == receipt["sourceDigest"] == pair["sourceDigest"] == first["sourceDigest"]
            == inventory_digest(inputs["files"]) and sources["tools/ci_evidence.py"] == sha((folder / "ci_evidence.py").read_bytes()),
            "Source fingerprint mismatch")
    expected = {"COMPLETE", "receipt.json", "stable/COMPLETE", "stable/native-pair.json", "stable/receipt-mc26.3.json",
                "inputs.json", "JAR-SHA256SUMS", "SHA256SUMS", "ci_evidence.py"}
    for game, lane in (("26.3", first), ("26.4", lanes["26.4"])):
        pins = reports(game, lane)
        expected.update(pins)
        for name, digest in pins.items():
            require(sha((folder / name).read_bytes()) == digest, "Receipt mismatch: " + name)
        evidence = folder / f"evidence/mc{game}"
        effective = read(evidence / "effective-sources.json")
        metadata = lanes[game]["metadata"]
        require(effective["target"] == game and effective["version"] == metadata["version"] == version
                and metadata["id"] == "zpbw" and metadata["depends"]["minecraft"].lstrip("=") == game
                and effective["sources"], "Wrong effective sources or mod descriptor")
        for entry in effective["sources"].values():
            path = entry["path"].replace("\\", "/").rsplit("/src/", 1)
            require(len(path) == 2 and sources.get("src/" + path[1]) == entry["sha256"], "Source not in build inventory")
        if game == "26.3":
            require(effective == first["effectiveSources"] and effective["buildRunId"] == pair["runId"]
                    and first["effectiveSourcesSha256"] == pins["evidence/mc26.3/effective-sources.json"],
                    "Stable source report mismatch")
        else:
            product = read(evidence / "product-receipt.json")
            verified = read(evidence / "verified-inputs.json")
            require(product["status"] == STATUS and product["descriptor"] == metadata
                    and product["sha256"] == lane["sha256"] and basename(product["artifact"]) == lane["name"]
                    and product["verifiedInputsSha256"] == pins["evidence/mc26.4/verified-inputs.json"]
                    and verified["resolvedInputsSha256"] == pins["evidence/mc26.4/resolved-inputs.json"]
                    and product["sources"] == verified["sources"], "Final verification receipt mismatch")
        tests = 0
        for item in lane["testResults"]["files"]:
            xml = (evidence / basename(item["path"])).read_bytes()
            require(len(xml) == item["bytes"] and sha(xml) == item["sha256"], "XML changed")
            suite = ElementTree.fromstring(xml)
            count = len(suite.findall("testcase"))
            require(suite.tag == "testsuite" and int(suite.attrib["tests"]) == count
                    and all(int(suite.get(key, 0)) == 0 for key in ("failures", "errors", "skipped"))
                    and not any(suite.findall(".//" + tag) for tag in ("failure", "error", "skipped")), "Invalid test suite")
            tests += count
        require(tests > 0 and lane["tests"] == dict(tests=tests, failures=0, errors=0, skipped=0), "Wrong test totals")
    require({p.relative_to(folder).as_posix() for p in folder.rglob("*") if p.is_file()} == expected,
            "Unexpected bundle contents")
    print(f"{STATUS} {receipt['runId']} verified for ZPBW {version} (26.3 and 26.4)")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path, nargs="?", default=Path(__file__).parent)
    verify(parser.parse_args().directory)
