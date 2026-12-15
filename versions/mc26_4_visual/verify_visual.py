"""Verify the exact Java-only source set, native compile archive, and independent install JAR."""

import argparse
from io import BytesIO
import json
from pathlib import Path
import re
import sys
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parent
REPO = ROOT.parents[1]
sys.dont_write_bytecode = True
sys.path.insert(0, str(REPO / "tools"))
from verify_native_archive import verify

GAME = "26.4-pre-2"
VERSION = "1.0.6-pre.2"
NAME = f"zpbw-visual-preview-mc{GAME}-{VERSION}.jar"
PACKAGE = "com/hawkslol/zpbw/visualpreview/"
CLASSES = ("VisualPreviewClient", "VisualSettings", "VisualSettingsScreen", "TargetOverlay", "EtherwarpTarget")
ENTRY = (PACKAGE + "VisualPreviewClient").replace("/", ".")
DEPENDS = {"fabricloader": ">=0.20.1", "minecraft": "=26.4-pre.2", "java": ">=25", "fabric-api": ">=0.167.1+26.4"}


def inspect_descriptor(raw):
    data = json.loads(raw)
    if (data.get("schemaVersion") != 1 or data.get("id") != "zpbw_visual_preview" or data.get("version") != VERSION
            or data.get("environment") != "client" or data.get("license") != "MIT"
            or data.get("entrypoints") != {"client": [ENTRY]} or data.get("depends") != DEPENDS
            or any(key in data for key in ("jars", "mixins", "languageAdapters", "accessWidener", "classTweaker", "provides"))):
        raise ValueError("Wrong visual product descriptor, dependencies or entry points")


def inspect_sources():
    expected = {"main/java/" + PACKAGE + n + ".java" for n in CLASSES} | {"main/resources/fabric.mod.json"}
    actual = set()
    for f in (ROOT / "src").rglob("*"):
        if f.resolve() != f or f.is_symlink():
            raise ValueError("Redirected visual source: " + str(f))
        if f.is_file():
            actual.add(f.relative_to(ROOT / "src").as_posix())
    if actual != expected:
        raise ValueError(f"Wrong visual source layout: missing={expected - actual}, unexpected={actual - expected}")
    for name in CLASSES:
        file = ROOT / "src/main/java" / PACKAGE / (name + ".java")
        text = file.read_text(encoding="utf-8")
        if not re.search(r"^package\s+com\.hawkslol\.zpbw\.visualpreview\s*;", text, re.M):
            raise ValueError("Wrong Java namespace: " + name)
    inspect_descriptor((ROOT / "src/main/resources/fabric.mod.json").read_bytes())


def inspect_class(name, raw):
    stream = BytesIO(raw)
    if stream.read(8) != bytes.fromhex("cafebabe00000045"):
        raise ValueError("Non-Java 25 class " + name)
    def u2():
        data = stream.read(2)
        if len(data) != 2:
            raise ValueError("Incomplete class file")
        return int.from_bytes(data, "big")
    entries = [None] * u2()
    sizes = {3: 4, 4: 4, 5: 8, 6: 8, 8: 2, 9: 4, 10: 4, 11: 4, 12: 4, 15: 3, 16: 2, 17: 4, 18: 4, 19: 2, 20: 2}
    index = 1
    while index < len(entries):
        tag = stream.read(1)[0]
        if tag == 1:
            entries[index] = stream.read(u2())
        elif tag == 7:
            entries[index] = u2()
        else:
            stream.read(sizes[tag])
        index += 2 if tag in (5, 6) else 1
    u2()  # access modifiers
    if entries[entries[u2()]] != name.removesuffix(".class").encode():
        raise ValueError("Class binary name does not match its path: " + name)
    forbidden = (b"org/spongepowered/asm/", b"org/objectweb/asm/", b"dev/zpbw/candidate/", b"kotlin/",
                 b"net/minecraft/network/protocol/", b"net/minecraft/network/Connection",
                 b"net/fabricmc/fabric/api/client/networking/", b"net/fabricmc/fabric/api/networking/")
    for value in entries:
        if not isinstance(value, bytes):
            continue
        if any(token in value for token in forbidden) or re.search(rb"com/hawkslol/zpbw/(?!visualpreview/)", value):
            raise ValueError("Unexpected client or implementation dependency in " + name)


def inspect_jar(jar):
    if jar.resolve() != jar or jar.name != NAME:
        raise ValueError("Wrong visual install artifact")
    inspect_sources()
    required = {PACKAGE + n + ".class" for n in (*CLASSES, "VisualSettings$Tint")}
    with ZipFile(jar) as archive:
        entries = archive.namelist()
        files = {n for n in entries if not n.endswith("/")}
        expected = required | {"fabric.mod.json", "META-INF/MANIFEST.MF", "LICENSE"}
        directories = {parent.as_posix() + "/" for n in expected for parent in Path(n).parents if parent.as_posix() != "."}
        if len(set(entries)) != len(entries) or files != expected or set(entries) - files - directories:
            raise ValueError(f"Wrong visual install layout: missing={expected - files}, extra={files - expected}")
        for name in required:
            inspect_class(name, archive.read(name))
        raw = archive.read("fabric.mod.json")
        inspect_descriptor(raw)
        if raw != (ROOT / "src/main/resources/fabric.mod.json").read_bytes() or archive.read("LICENSE") != (REPO / "LICENSE").read_bytes():
            raise ValueError("Packaged license or descriptor differs from its source")
    print("Verified visual client archive " + NAME)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=("sources", "game", "jar"))
    parser.add_argument("file", type=Path, nargs="?")
    args = parser.parse_args()
    if args.mode == "sources":
        inspect_sources()
    elif args.mode == "game":
        path = args.file.resolve(strict=True)
        cache = ROOT / ".gradle/loom-cache/minecraftMaven"
        if cache.resolve() != cache or not path.is_relative_to(cache):
            raise ValueError("Visual lane does not own generated game archive")
        print("Verified native content " + GAME + ": " + verify(path, GAME))
    else:
        inspect_jar(args.file.absolute())
