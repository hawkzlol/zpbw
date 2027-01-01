"""Inspect the independently installable full final26.4 product; this is not runtime qualification."""
import json
from pathlib import Path
import sys
from zipfile import ZipFile

from source_routes import ROOT, routes
from verify_inputs import digest
from verify_dual_native import compiled_native_target, relative_name, PRIVATE_PREFIXES


def inspect(path):
    lane = Path(__file__).resolve().parent
    version = json.loads((ROOT / 'native-targets.json').read_bytes())['productVersion']
    expected = f'zpbw-mc26.4-{version}.jar'
    if path.name != expected or path.resolve() != path or not path.is_file():
        raise ValueError('Wrong or redirected install artifact')
    selected = routes()
    with ZipFile(path) as jar:
        names = jar.namelist()
        if len(names) != len(set(names)):
            raise ValueError('Duplicate archive entry')
        descriptor = json.loads(jar.read('fabric.mod.json'))
        if descriptor['id'] != 'zpbw' or descriptor['version'] != version or descriptor['environment'] != 'client':
            raise ValueError('Wrong product identity')
        if descriptor['depends'] != {'fabricloader': '>=0.20.1', 'minecraft': '=26.4', 'java': '>=25',
                                    'fabric-api': '>=0.169.1+26.4', 'fabric-language-kotlin': '>=1.13.13+kotlin.2.4.10'}:
            raise ValueError('Wrong exact-game/native dependencies')
        if descriptor['entrypoints'] != {'client': ['com.hawkslol.zpbw.ZpbwClient']} or descriptor['mixins'] != ['zpbw.mixins.json']:
            raise ValueError('Wrong entrypoint or registry')
        registry = json.loads(jar.read('zpbw.mixins.json'))
        original = json.loads((ROOT / 'src/main/resources/zpbw.mixins.json').read_bytes())
        if registry != original or not registry['required'] or registry['injectors']['defaultRequire'] != 1:
            raise ValueError('Changed or weakened native registry')
        required = {'com/hawkslol/zpbw/ZpbwClient.class', 'com/hawkslol/zpbw/ZpbwRuntime.class',
                    'com/hawkslol/zpbw/api/ExternalPredictionLease.class',
                    'dev/zpbw/candidate/api/ExternalPredictionLease.class', 'LICENSE'}
        required.update((registry['package'] + '.' + n).replace('.', '/') + '.class' for n in registry['client'])
        required.update(n.removeprefix('resources/') for n in selected if n.startswith('resources/'))
        if not required.issubset(names):
            raise ValueError('Missing shipped product classes/resources: ' + str(required - set(names)))
        compiled = {p.relative_to(base).as_posix() for base in
                    [lane / 'build/classes/java/main', lane / 'build/classes/kotlin/main']
                    for p in base.rglob('*.class')}
        if compiled != {n for n in names if n.endswith('.class')}:
            raise ValueError('Compiled classes and shipped archive differ')
        for name in names:
            relative_name(name.rstrip('/'))
            if name.lower().startswith(tuple(p.lower() for p in PRIVATE_PREFIXES)) or any(
                    s in name.lower() for s in ('harness', 'labfixture', 'privategraphics', 'observer', 'accounts.json', '.env')):
                raise ValueError('Private fixture or dependency leaked into product: ' + name)
            if name.endswith('.class'):
                header = jar.read(name)[:8]
                if header[:4] != b'\xca\xfe\xba\xbe' or int.from_bytes(header[6:8], 'big') != 69:
                    raise ValueError('Non-Java25 product class')
        if compiled_native_target(jar.read('com/hawkslol/zpbw/nativebridge/NativeIdentity.class')) != '26.4':
            raise ValueError('Wrong compiled native target')
        inventory = {n: __import__('hashlib').sha256(jar.read(n)).hexdigest() for n in sorted(names)}
    receipt = {'status': 'BUILT_UNQUALIFIED', 'artifact': str(path), 'sha256': digest(path), 'bytes': path.stat().st_size,
               'verifiedInputsSha256': digest(lane / 'build/verified-inputs.json'),
               'entryCount': len(names), 'classCount': len(compiled), 'mixins': registry['client'],
               'descriptor': descriptor, 'entries': inventory, 'sources': selected,
               'qualification': 'Archive inspection only. Runtime proof is separate and tied to this exact hash.'}
    (lane / 'build/product-receipt.json').write_text(json.dumps(receipt, indent=2) + '\n')
    print(f'Verified full final26.4 install JAR: {len(compiled)} classes, {len(registry["client"])} Mixins, SHA256 {receipt["sha256"]}')


if __name__ == '__main__':
    inspect(Path(sys.argv[1]))
