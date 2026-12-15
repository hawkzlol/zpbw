"""Fail closed on native source ownership and RC1 compile/archive identity."""
import hashlib
import json
from pathlib import Path
from zipfile import ZipFile
from source_routes import ROOT, routes
from verify_dual_native import NATIVE_CLASSES, regular


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def verify():
    lane = Path(__file__).resolve().parent
    expected = json.loads((lane / "native-archive.json").read_bytes())
    report = json.loads((lane / "build/resolved-inputs.json").read_bytes())
    if set(report) != {"compileClasspath", "runtimeClasspath", "testCompileClasspath", "testRuntimeClasspath"}:
        raise ValueError("Incomplete resolved configuration inventory")
    inventories = {}
    game_paths = set()
    game_cache = Path.home() / '.gradle/caches/fabric-loom/26.4-rc-1'
    official = regular(game_cache / 'minecraft-client.jar')
    with official.open('rb') as stream:
        if hashlib.file_digest(stream, 'sha1').hexdigest() != 'b8967e09e2fa0ef9919b7affbaced5fb2598c2a8':
            raise ValueError('Official RC1 client hash mismatch')
    for name, entries in report.items():
        classes = []
        owners = {n: [] for n in NATIVE_CLASSES}
        paths = set()
        for entry in entries:
            path = regular(Path(entry['path']))
            if path in paths:
                raise ValueError('Duplicate dependency artifact')
            paths.add(path)
            if path.is_relative_to(ROOT / "versions") and not path.is_relative_to(lane):
                raise ValueError("Dependency from another native root")
            with ZipFile(path) as jar:
                names = jar.namelist()
                for native in set(NATIVE_CLASSES).intersection(names):
                    owners[native].append(path)
                    if json.loads(jar.read('version.json'))['id'] != '26.4-rc-1':
                        raise ValueError('Foreign native class owner')
                if "net/minecraft/client/Minecraft.class" in names:
                    classes.append(path)
                    if path.name != expected["name"] or json.loads(jar.read("version.json"))["id"] != "26.4-rc-1":
                        raise ValueError("Wrong native dependency identity")
                    if len(names) != len(set(names)):
                        raise ValueError("Duplicate native entry")
                    contents = hashlib.sha256("".join(n + " " + hashlib.sha256(jar.read(n)).hexdigest() + "\n"
                                                     for n in sorted(names)).encode()).hexdigest()
                    if contents != expected["contentsSha256"]:
                        raise ValueError("Native archive contents changed")
            inventories.setdefault(name, []).append({**entry, "sha256": digest(path)})
        if len(classes) != 1:
            raise ValueError("Expected one native class owner")
        if any(paths != classes for paths in owners.values()):
            raise ValueError('Missing, split or duplicate native class ownership')
        game_paths.update(classes)
    if len(game_paths) != 1:
        raise ValueError("Configurations disagree on native identity")
    selected = routes()
    actual = {p.relative_to(ROOT / "src/native26_4_rc1").as_posix()
              for p in (ROOT / "src/native26_4_rc1").rglob("*") if p.is_file()}
    expected_files = {"java/com/hawkslol/zpbw/mixin/ZpbwAuthoritativeMotionMixin.java",
                      "kotlin/com/hawkslol/zpbw/nativebridge/NativeIdentity.kt"}
    if actual != expected_files:
        raise ValueError("Unexpected or missing RC1 native implementation")
    output = {"sources": selected, "classpaths": inventories,
              "officialClient": {"path": str(official), "sha256": digest(official),
                                 "sha1": 'b8967e09e2fa0ef9919b7affbaced5fb2598c2a8'},
              "processedArchive": expected}
    (lane / "build/verified-inputs.json").write_text(json.dumps(output, indent=2) + "\n")
    print(f"Verified RC1 native archive and {len(selected)} selected sources/resources")


if __name__ == "__main__":
    verify()
