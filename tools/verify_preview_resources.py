"""Check the genuine private preview resource stage and compiled native identity."""

import hashlib
import json
from pathlib import Path
import re
from string import Template

from verify_dual_native import canonical, compiled_native_target, digest, regular, relative_name, source_routes


ROOT = Path(__file__).resolve().parents[1]
GAME = "26.4-pre-2"
PREDICATE = "=26.4-pre.2"
ENTRYPOINT = "com.hawkslol.zpbw.ZpbwClient"
LEASES = ("com.hawkslol.zpbw.api.ExternalPredictionLease", "dev.zpbw.candidate.api.ExternalPredictionLease")
BRIDGE = "kotlin/com/hawkslol/zpbw/nativebridge/"


def inventory(directory):
    result = {}
    for path in directory.rglob("*"):
        if path.is_symlink() or path.resolve() != path:
            raise ValueError("Redirected resource: " + str(path))
        if path.is_file():
            result[relative_name(path.relative_to(directory).as_posix())] = regular(path, directory)
    if len(result) != len({name.casefold() for name in result}):
        raise ValueError("Case-colliding install resource paths")
    return result


def required_resources():
    names = {"fabric.mod.json", "zpbw.mixins.json", "LICENSE", "assets/zpbw/location/dungeon-block-ids.tsv"}
    names.update("assets/zpbw/font/" + f for f in ("barlow-regular.ttf", "barlow-semibold.ttf", "menu.json", "menu_strong.json"))
    names.update("META-INF/licenses/zpbw/" + f for f in ("Barlow-OFL.txt", "GUI-ASSETS.txt", "Material-Icons-Apache-2.0.txt"))
    names.update("assets/zpbw/ui-source/" + f + ".svg" for f in ("content_copy", "favorite", "settings"))
    names.update("assets/zpbw/textures/gui/" + f + ext for f in ("content_copy", "favorite", "reset", "settings")
                 for ext in (".png", ".png.mcmeta"))
    return names


def preview_ownership(root, manifest):
    spec = manifest["previewVerification"]["sourceOwnership"]
    if spec["reference"] != "26.3" or spec["nativeRoot"] != "src/native26_4":
        raise ValueError("Unexpected reference or preview source owner")
    selected = source_routes(root, manifest, spec["reference"])
    native = root / spec["nativeRoot"]
    overrides = spec["overrides"]
    if len(set(overrides)) != len(overrides) or set(overrides) != set(inventory(native)):
        raise ValueError("Exact preview override inventory differs from declaration")
    for logical in overrides:
        if logical not in selected:
            raise ValueError("Declared preview override has no reference owner: " + logical)
        path = regular(native / relative_name(logical), native)
        selected[logical] = {"path": path.relative_to(root).as_posix(), "sha256": digest(path), "owner": GAME}
    alias_file = BRIDGE + "NativeOverlayPipeline.kt"
    renderer = BRIDGE + "NativeOverlayRendering.kt"
    if spec["supersededAliases"] != {alias_file: renderer} or selected[renderer]["owner"] != GAME:
        raise ValueError("Preview renderer must supersede the reference-only overlay aliases")
    dropped = selected.pop(alias_file)
    if dropped["owner"] != spec["reference"]:
        raise ValueError("Wrong owner of superseded overlay aliases")
    # Only compile-time aliases may be omitted. Fail if the old file gains another declaration.
    alias_source = (root / dropped["path"]).read_text(encoding="utf-8")
    aliases = []
    for line in re.sub(r"/\*.*?\*/|//[^\n]*", "", alias_source, flags=re.S).splitlines():
        if not line.strip() or line.strip() == "package com.hawkslol.zpbw.nativebridge":
            continue
        declaration = re.fullmatch(r"internal typealias (\w+) = [\w.]+", line.strip())
        if not declaration:
            raise ValueError("Superseded overlay file contains more than type aliases")
        aliases.append(declaration[1])
    if not aliases or len(set(aliases)) != len(aliases):
        raise ValueError("Missing or duplicate superseded overlay aliases")
    alias_reference = re.compile(r"\b(?:" + "|".join(map(re.escape, aliases)) + r")\b")
    for row in selected.values():
        path = root / row["path"]
        if path.suffix not in (".java", ".kt"):
            continue
        # Conservatively include string templates, where Kotlin can evaluate an expression.
        if alias_reference.search(path.read_text(encoding="utf-8")):
            raise ValueError("Selected source references a superseded overlay alias: " + row["path"])
    return selected, {"excluded": dropped, "renderer": selected[renderer], "excludedAliases": aliases}


def check(root):
    manifest = json.loads(regular(root / "native-targets.json", root).read_bytes())
    preview = manifest["previewVerification"]
    version = preview["productVersion"]
    if (preview["lane"] != "26.4" or preview["projectRoot"] != "versions/mc26_4" or preview["minecraft"] != GAME
            or preview["loaderMinecraftPredicate"] != PREDICATE or preview["installable"] is not False
            or not re.fullmatch(r"(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)-pre\.[1-9][0-9]*", version)):
        raise ValueError("Wrong private preview version, launcher identity or Loader predicate")
    lane = root / preview["projectRoot"]
    stage = lane / "build/reports/preview-product/resources"
    source = root / "src/main/resources"
    originals = inventory(source)
    originals["LICENSE"] = regular(root / "LICENSE", root)
    staged = inventory(stage)
    if set(staged) != required_resources() or staged.keys() != originals.keys():
        raise ValueError("Staged resource layout differs from the declared product resources")
    hashes = {name: digest(path) for name, path in sorted(staged.items())}
    for name, path in originals.items():
        if name != "fabric.mod.json" and hashes[name] != digest(path):
            raise ValueError("Staged resource differs from product input: " + name)
    values = dict(version=version, minecraft_version=PREDICATE, loader_version=preview["loader"],
                  fabric_api_version=preview["fabricApi"], fabric_kotlin_version=manifest["fabricLanguageKotlin"])
    meta = json.loads(staged["fabric.mod.json"].read_bytes())
    if meta != json.loads(Template(originals["fabric.mod.json"].read_text(encoding="utf-8")).substitute(values)):
        raise ValueError("Expanded preview descriptor differs from the genuine product template")
    if (meta["id"] != "zpbw" or meta["schemaVersion"] != 1 or meta["version"] != version
            or meta["environment"] != "client" or meta["license"] != "MIT" or meta["authors"] != ["hawkslol"]
            or meta["entrypoints"] != {"client": [ENTRYPOINT]} or meta["mixins"] != ["zpbw.mixins.json"]
            or "jars" in meta or meta["depends"] != {
                "minecraft": PREDICATE, "fabricloader": ">=" + preview["loader"], "java": ">=25",
                "fabric-api": ">=" + preview["fabricApi"], "fabric-language-kotlin": ">=" + manifest["fabricLanguageKotlin"]}):
        raise ValueError("Unexpected preview install descriptor")
    registry = json.loads(staged["zpbw.mixins.json"].read_bytes())
    registrations = registry["client"]
    if (registry["required"] is not True or registry["compatibilityLevel"] != "JAVA_25"
            or registry["package"] != "com.hawkslol.zpbw.mixin" or registry["injectors"]["defaultRequire"] != 1
            or not registrations or len(registrations) != len(set(registrations))
            or any(not re.fullmatch(r"[A-Za-z_$][A-Za-z0-9_$]*", name) for name in registrations)):
        raise ValueError("Invalid product Mixin registration manifest")
    class_sources = {}
    selected, superseded = preview_ownership(root, manifest)
    for kind, fqcn in [("kotlin", name) for name in (ENTRYPOINT, *LEASES)] + [
            ("java", registry["package"] + "." + mixin) for mixin in registrations]:
        stem = fqcn.replace(".", "/")
        logical = kind + "/" + stem + (".kt" if kind == "kotlin" else ".java")
        if logical not in selected:
            raise ValueError("Missing selected product class declaration: " + fqcn)
        class_sources[stem + ".class"] = selected[logical]
    identity_entry = "com/hawkslol/zpbw/nativebridge/NativeIdentity.class"
    identity = regular(lane / "build/classes/kotlin/main" / identity_entry, lane)
    if compiled_native_target(identity.read_bytes()) != GAME:
        raise ValueError("NativeIdentity.TARGET must contain the raw launcher/update game ID")
    return {"scope": "Resource and identity preflight", "installable": False, "productVersion": version,
            "launcherGame": GAME, "loaderMinecraftPredicate": PREDICATE,
            "expectedInstancePath": f"mods/zpbw-mc{GAME}-{version}.jar",
            "resourceSha256": hashes, "descriptor": meta, "compiledNativeIdentity": {"entry": identity_entry, "sha256": digest(identity)},
            "declaredClassLayoutFromSelectedSources": class_sources, "supersededOverlayAliases": superseded,
            "sourceOwnershipCounts": {suffix: sum(row["path"].endswith(suffix) for row in selected.values())
                                      for suffix in (".kt", ".java")},
            "sourceInputMapSha256": hashlib.sha256(canonical({row["path"]: row["sha256"] for row in selected.values()
                                                            if row["path"].endswith((".kt", ".java"))})).hexdigest(),
            "leaseClassEntries": [x.replace(".", "/") + ".class" for x in LEASES]}


if __name__ == "__main__":
    report = check(ROOT)
    output = ROOT / "versions/mc26_4/build/reports/preview-product/layout.json"
    output.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(f"Verified {len(report['resourceSha256'])} staged resources, compiled native identity and declared class layout.")
