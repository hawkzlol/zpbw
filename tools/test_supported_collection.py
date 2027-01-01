"""Offline tests for the maintained two-version collector. No native builds or game launches."""
from contextlib import redirect_stdout
from datetime import datetime, timezone
import hashlib
import io
import json
from pathlib import Path
import shutil
import sys
import tempfile
import unittest
from unittest import mock
import zipfile

import ci_evidence
import test_dual_native as fixtures
import verify_supported_native as supported

stable = supported.stable
FINAL = supported.ROOT / "versions/mc26_4_final"


class SupportedCollectionTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory(prefix="supported build ")
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name).resolve()
        self.definitions = supported.plan()
        self.version = "1.2.34"
        self.definitions["productVersion"] = self.version
        self.lane = self.root / self.definitions["finalNative"]["projectRoot"]
        self.lane.mkdir(parents=True)
        (self.lane / "verify_product.py").touch()
        stable.write_json(self.root / "native-targets.json", self.definitions)
        for name in ("build.gradle", "settings.gradle", "gradle.properties", "gradlew", "gradlew.bat", "LICENSE"):
            (self.root / name).touch()
        self.source = stable.fingerprint(self.root)[0]
        self.pair = self.root / "artifacts/native-pairs/stable"
        self.pair.mkdir(parents=True)
        fixture = fixtures.NativeGuardTests()
        fixture.root, fixture.version = self.root, self.version
        jar = fixture.jar("26.3")
        self.stable_jar = self.pair / jar.name
        shutil.copyfile(jar, self.stable_jar)
        identity = stable.inspect_jar(self.stable_jar, "26.3", self.version)
        self.manifest = dict(status="BUILT_UNQUALIFIED", runId="stable", productVersion=self.version,
                             sourceDigest=self.source, lanes={"26.3": identity})
        self.receipt = dict(runId="stable", target="26.3", sourceDigest=self.source, success=True,
                            effectiveSources={"version": self.version}, artifact=identity, artifactPath=str(jar))
        (self.pair / "COMPLETE").write_text("stable")
        self.published = self.root / "artifacts/supported-builds"
        self.serial = 0

    def fake_build(self, *args, **kwargs):
        self.serial += 1
        build = self.lane / "build"
        if build.exists():
            shutil.rmtree(build)
        self.jar = build / "libs" / f"zpbw-mc26.4-{self.version}.jar"
        self.jar.parent.mkdir(parents=True)
        self.descriptor = {"id": "zpbw", "version": self.version, "depends": {"minecraft": "=26.4"}}
        self.write_jar()
        sources = {"Main.kt": {"owner": "26.4", "path": "src/Main.kt", "sha256": hashlib.sha256(b"").hexdigest()}}
        effective = {"Main.kt": {**sources["Main.kt"], "path": str(self.root / "src/Main.kt")}}
        stable.write_json(build / "reports/native/effective-sources.json",
                          dict(target="26.4", version=self.version, sources=effective))
        stable.write_json(build / "resolved-inputs.json", {"serial": self.serial})
        stable.write_json(build / "verified-inputs.json", dict(
            sources=sources, resolvedInputsSha256=stable.digest(build / "resolved-inputs.json")))
        self.product = dict(status="BUILT_UNQUALIFIED", artifact=str(self.jar), descriptor=self.descriptor,
                            sha256=stable.digest(self.jar), bytes=self.jar.stat().st_size, sources=sources,
                            verifiedInputsSha256=stable.digest(build / "verified-inputs.json"))
        self.xml = build / "test-results/test/TEST-sample.xml"
        self.xml.parent.mkdir(parents=True)
        stamp = datetime.now(timezone.utc).isoformat()
        self.xml.write_text(f'<testsuite timestamp="{stamp}" tests="1"><testcase name="run{self.serial}"/></testsuite>')
        self.mutate()
        stable.write_json(build / "product-receipt.json", self.product)
        return mock.Mock(returncode=0)

    def write_jar(self):
        with zipfile.ZipFile(self.jar, "w") as jar:
            jar.writestr("fabric.mod.json", json.dumps(self.descriptor))
            jar.writestr("com/hawkslol/zpbw/nativebridge/NativeIdentity.class", fixtures.identity_class("26.4"))

    def collect(self, mutate=lambda: None, export=False):
        self.mutate = mutate
        path = self.pair / "native-pair.json"
        stable.write_json(path, self.manifest)
        stable.write_json(self.pair / "receipt-mc26.3.json", self.receipt)
        stable.write_json(self.root / "artifacts/current-pair.json",
                          dict(runId="stable", manifest=str(path.relative_to(self.root)), sha256=stable.digest(path)))
        with mock.patch.object(supported, "ROOT", self.root), mock.patch.object(stable, "main", return_value=0), \
                mock.patch.object(stable, "java_environment", return_value={}), \
                mock.patch.object(supported.subprocess, "run", self.fake_build), redirect_stdout(io.StringIO()):
            supported.main(ci_evidence=export)

    def prepare_ci(self):
        (self.root / "src").mkdir()
        (self.root / "src/Main.kt").touch()
        (self.root / "tools").mkdir()
        shutil.copyfile(ci_evidence.__file__, self.root / "tools/ci_evidence.py")
        self.source, files = stable.fingerprint(self.root)
        self.manifest["sourceDigest"] = self.source
        stable.write_json(self.root / "artifacts/build-runs/stable/inputs.json", dict(files=files, sourceDigest=self.source))
        evidence = self.pair / "evidence/mc26.3"
        evidence.mkdir(parents=True)
        effective = dict(target="26.3", version=self.version, buildRunId="stable", sources={
            "Main.kt": dict(path=r"C:\previous checkout\src\Main.kt", sha256=stable.digest(self.root / "src/Main.kt"))})
        report = evidence / "effective-sources.json"
        stable.write_json(report, effective)
        xml = evidence / "TEST-stable.xml"
        xml.write_bytes(b'<testsuite tests="1"><testcase name="stable"/></testsuite>')
        (evidence / "mc26.3.log").write_text("private build log")
        archived = [dict(path=p.relative_to(self.pair).as_posix(), sha256=stable.digest(p)) for p in evidence.iterdir()]
        (evidence / "unrelated.txt").write_text("not evidence")
        xml_list = [dict(path=r"C:\gone\build\TEST-stable.xml", sha256=stable.digest(xml), bytes=xml.stat().st_size)]
        self.receipt.update(sourceDigest=self.source, effectiveSources=effective, effectiveSourcesSha256=stable.digest(report),
                            tests=dict(tests=1, failures=0, errors=0, skipped=0), collectedEvidence=archived,
                            testResults=dict(files=xml_list, sha256=hashlib.sha256(stable.canonical(xml_list)).hexdigest()))
        return self.root / "artifacts/ci-evidence"

    def test_two_ci_exports_survive_removing_the_checkout(self):
        output = self.prepare_ci()
        with tempfile.TemporaryDirectory(prefix="downloaded evidence ") as temp:
            for number in (1, 2):
                self.collect(export=True)
                output.rename(Path(temp) / str(number))
            shutil.rmtree(self.root / "artifacts")
            shutil.rmtree(self.lane / "build")
            for number in (1, 2):
                bundle = Path(temp) / str(number)
                ci_evidence.verify(bundle)
                self.assertIn(f"run{number}", (bundle / "evidence/mc26.4/TEST-sample.xml").read_text())
                self.assertEqual(2, len((bundle / "JAR-SHA256SUMS").read_text().splitlines()))
                self.assertFalse(any(p.suffix in (".log", ".jar", ".txt") for p in bundle.rglob("*")))

    def test_ci_rejects_modified_evidence_even_with_rewritten_checksums(self):
        bundle = self.prepare_ci()
        self.collect(export=True)
        for name in ("evidence/mc26.3/TEST-stable.xml", "evidence/mc26.4/verified-inputs.json",
                     "stable/COMPLETE", "JAR-SHA256SUMS"):
            path = bundle / name
            original = path.read_bytes()
            path.write_bytes(original + b"x")
            (bundle / "SHA256SUMS").write_bytes(ci_evidence.checksums(bundle))
            with self.assertRaises(ValueError, msg=name):
                ci_evidence.verify(bundle)
            path.write_bytes(original)

    def test_ci_rejects_unlisted_paths_and_existing_output(self):
        bundle = self.prepare_ci()
        self.receipt["collectedEvidence"].append(dict(path="../unrelated.txt", sha256="a" * 64))
        with self.assertRaisesRegex(ValueError, "inventory"):
            self.collect(export=True)
        with self.assertRaises(FileExistsError):
            self.collect(export=True)

    def reject(self, mutate=lambda: None):
        with self.assertRaises((ValueError, FileNotFoundError)):
            self.collect(mutate)
        self.assertEqual([], list(self.published.glob("*/COMPLETE")))

    def test_bump_and_second_clean_build_leave_both_sets_verifiable(self):
        self.collect()
        self.collect()
        shutil.rmtree(self.lane / "build")
        cases = set()
        sets = list(self.published.iterdir())
        self.assertEqual(2, len(sets))
        for folder in sets:
            data = json.loads((folder / "receipt.json").read_bytes())
            self.assertEqual(folder.name, (folder / "COMPLETE").read_text().strip())
            self.assertEqual("BUILT_UNQUALIFIED", data["status"])
            self.assertEqual(self.version, data["productVersion"])
            for game, item in data["lanes"].items():
                self.assertEqual(self.version, item["metadata"]["version"])
                self.assertEqual(f"zpbw-mc{game}-{self.version}.jar", item["name"])
                self.assertEqual(item["sha256"], stable.digest(folder / item["name"]))
            final = data["lanes"]["26.4"]
            self.assertEqual(6, len(final["collectedEvidence"]))
            for entry in final["collectedEvidence"]:
                path = (folder / entry["path"]).resolve()
                self.assertTrue(path.is_relative_to(folder))
                self.assertEqual(entry["sha256"], stable.digest(path))
            xml = final["testResults"]
            self.assertEqual(xml["sha256"], hashlib.sha256(stable.canonical(xml["files"])).hexdigest())
            file, = xml["files"]
            copy = folder / file["path"]
            self.assertEqual(file["sha256"], stable.digest(copy))
            cases.add(copy.read_text().split('testcase name="')[1].split('"')[0])
        self.assertEqual({"run1", "run2"}, cases)

    def test_wrong_stable_manifest_or_receipt_is_rejected(self):
        self.manifest["productVersion"] = "1.2.33"
        self.reject()
        self.manifest["productVersion"] = self.version
        self.receipt["effectiveSources"]["version"] = "1.2.33"
        self.reject()
        self.assertEqual(0, self.serial)

    def test_wrong_stable_jar_name_is_rejected(self):
        self.manifest["lanes"]["26.3"]["name"] = "zpbw-mc26.3-1.2.33.jar"
        self.reject()

    def test_mixed_pair_rejected_even_when_the_final_receipt_matches_its_jar(self):
        def mismatch():
            self.descriptor["version"] = "1.2.33"
            self.write_jar()
            self.product.update(sha256=stable.digest(self.jar), bytes=self.jar.stat().st_size)
        self.reject(mismatch)

    def test_final_name_and_report_identity_are_checked(self):
        self.reject(lambda: self.jar.rename(self.jar.with_name("zpbw-mc26.4-1.2.33.jar")))
        self.reject(lambda: self.product.update(descriptor={**self.descriptor, "version": "1.2.33"}))
        self.reject(lambda: self.product.update(sha256="0" * 64))
        self.reject(lambda: self.product.update(verifiedInputsSha256="0" * 64))
        self.reject(lambda: (self.lane / "build/resolved-inputs.json").write_text("{}"))
        self.reject(lambda: self.product.update(sources={}))

    def test_xml_replaced_after_validation_prevents_completion(self):
        read = stable.test_results
        def replace(*args):
            results = read(*args)
            self.xml.write_text("unexpected replacement")
            return results
        with mock.patch.object(stable, "test_results", replace):
            self.reject()

    def test_corrupt_archive_copy_prevents_completion(self):
        copy = shutil.copy2
        def corrupt(source, target):
            copy(source, target)
            if target.name == "TEST-sample.xml":
                target.write_text("incomplete")
        with mock.patch.object(shutil, "copy2", corrupt):
            self.reject()


class FinalCacheTest(unittest.TestCase):
    def test_only_explicit_gradle_home_is_accepted_and_hash_checked(self):
        with mock.patch.object(sys, "path", [str(FINAL), *sys.path]):
            import verify_inputs as verifier
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp).resolve()
            home = root / "custom gradle cache"
            relative = "caches/fabric-loom/26.4/minecraft-client.jar"
            client = home / relative
            client.parent.mkdir(parents=True)
            client.write_bytes(b"synthetic archive")
            default = root / ".gradle" / relative
            expected = hashlib.sha1(client.read_bytes()).hexdigest()
            with mock.patch.object(Path, "home", return_value=root), mock.patch.object(verifier, "CLIENT_SHA1", expected):
                self.assertEqual(client, verifier.official_client(home))
                default.parent.mkdir(parents=True)
                default.write_bytes(b"stale")
                self.assertEqual(client, verifier.official_client(home))
                default.write_bytes(client.read_bytes())
                client.write_bytes(b"stale")
                with self.assertRaises(ValueError):
                    verifier.official_client(home)
                client.unlink()
                with self.assertRaises(ValueError):
                    verifier.official_client(home)
                client.mkdir()
                with self.assertRaises(ValueError):
                    verifier.official_client(home)
