"""Fail closed on native source ownership and final26.4 compile/archive identity."""
import hashlib
import json
import sys
from pathlib import Path
from zipfile import ZipFile
from source_routes import ROOT, routes
from verify_dual_native import NATIVE_CLASSES, regular


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


CLIENT_SHA1 = '4c2bf9e253762186ec9d85a4583ace96caa2a82e'


def official_client(gradle_home):
    official = regular(gradle_home / 'caches/fabric-loom/26.4/minecraft-client.jar')
    with official.open('rb') as stream:
        if hashlib.file_digest(stream, 'sha1').hexdigest() != CLIENT_SHA1:
            raise ValueError('Official final26.4 client hash mismatch')
    return official


def verify(gradle_home):
    lane = Path(__file__).resolve().parent
    expected = json.loads((lane / "native-archive.json").read_bytes())
    merged_module = "net.minecraft:minecraft-merged-11758013b2:26.4"
    merged_path = (lane / ".gradle/loom-cache/minecraftMaven/net/minecraft"
                   / "minecraft-merged-11758013b2/26.4" / expected["name"])
    resolved = (lane / "build/resolved-inputs.json").read_bytes()
    report = json.loads(resolved)
    if set(report) != {"compileClasspath", "runtimeClasspath", "testCompileClasspath", "testRuntimeClasspath"}:
        raise ValueError("Incomplete resolved configuration inventory")
    inventories = {}
    game_paths = set()
    official = official_client(gradle_home)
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
                owns_game = "net/minecraft/client/Minecraft.class" in names
                if (entry["module"] == merged_module or path == merged_path or owns_game) and not (
                        entry["module"] == merged_module and path == merged_path and owns_game):
                    raise ValueError("Wrong native Loom archive owner or path")
                for native in set(NATIVE_CLASSES).intersection(names):
                    owners[native].append(path)
                    if json.loads(jar.read('version.json'))['id'] != '26.4':
                        raise ValueError('Foreign native class owner')
                if owns_game:
                    classes.append(path)
                    if path.name != expected["name"] or json.loads(jar.read("version.json"))["id"] != "26.4":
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
    actual = {p.relative_to(ROOT / "src/native26_4_final").as_posix()
              for p in (ROOT / "src/native26_4_final").rglob("*") if p.is_file()}
    expected_files = {"kotlin/com/hawkslol/zpbw/nativebridge/NativeIdentity.kt"}
    if actual != expected_files:
        raise ValueError("Unexpected or missing final26.4 native implementation")
    output = {"sources": selected, "classpaths": inventories, "resolvedInputsSha256": hashlib.sha256(resolved).hexdigest(),
              "officialClient": {"path": str(official), "sha256": digest(official),
                                 "sha1": CLIENT_SHA1},
              "processedArchive": expected}
    (lane / "build/verified-inputs.json").write_text(json.dumps(output, indent=2) + "\n")
    print(f"Verified final26.4 native archive and {len(selected)} selected sources/resources")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("Expected the Gradle user home directory")
    verify(Path(sys.argv[1]))
