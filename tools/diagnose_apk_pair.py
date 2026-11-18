#!/usr/bin/env python3
"""Read-only manifest/resource/DEX comparison; best used with one build variable changed."""
import argparse
import difflib
import hashlib
import json
from pathlib import Path
import subprocess
import zipfile

from java_tools import jdk17

ROOT = Path(__file__).resolve().parent.parent
DEPENDENCIES = {
    'org/smali/baksmali/2.5.2/baksmali-2.5.2.jar': '1ed236266d7dc4907aade0b19a34f77efac25342b63c8ace52e579039941b389',
    'org/smali/dexlib2/2.5.2/dexlib2-2.5.2.jar': '5a5c8982d8bd7d6e3bb1a0713049e3c78b719ec32b20f6b619885cec30a0dd61',
    'org/smali/util/2.5.2/util-2.5.2.jar': '4f580a9cff3ebb83cb3fd20bec88e37e4f183796ca652732992611620282daea',
    'com/beust/jcommander/1.64/jcommander-1.64.jar': '156be736199c990321d9ff77090b199629cfc9865e2d6c13f7cd291bb1641817',
}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('before', type=Path)
    parser.add_argument('after', type=Path)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    cache = ROOT / '.toolchain/diagnostics'
    cache.mkdir(parents=True, exist_ok=True)
    jars = []
    for artifact, digest in DEPENDENCIES.items():
        path = cache / artifact.split('/')[-1]
        if not path.exists():
            part = path.with_suffix('.part')
            subprocess.run(['curl', '-fLsS', '--connect-timeout', '15', '--max-time', '180', '--retry', '2',
                            'https://repo.maven.apache.org/maven2/' + artifact, '-o', str(part)], check=True)
            assert hashlib.sha256(part.read_bytes()).hexdigest() == digest, 'Dependency digest mismatch'
            part.replace(path)
        assert hashlib.sha256(path.read_bytes()).hexdigest() == digest, 'Dependency digest mismatch'
        jars.append(path)
    jars.append(ROOT / '.toolchain/gradle-8.10.2/lib/guava-32.1.2-jre.jar')
    args.output.mkdir(parents=True, exist_ok=True)
    snapshots, summaries = [], []
    for label, apk in [('before', args.before), ('after', args.after)]:
        folder = args.output / label
        folder.mkdir(exist_ok=True)
        for kind, extra in [('manifest', ['xmltree', '--file', 'AndroidManifest.xml']), ('resources', ['resources']), ('badging', ['badging'])]:
            command = ['aapt2', 'dump', extra[0], str(apk)] + extra[1:]
            (folder / (kind + '.txt')).write_text(subprocess.check_output(command, text=True))
        snapshot = {}
        with zipfile.ZipFile(apk) as archive:
            for name in sorted(n for n in archive.namelist() if n.endswith('.dex')):
                dex = folder / name
                dex.write_bytes(archive.read(name))
                output = folder / name.replace('.dex', '-smali')
                subprocess.run([str(jdk17() / 'bin/java'), '-Xmx512m', '-cp', ':'.join(map(str, jars)),
                                'org.jf.baksmali.Main', 'd', str(dex), '-j', '2', '-o', str(output)], check=True)
                for path in output.rglob('*.smali'):
                    key = str(path.relative_to(output))
                    assert key not in snapshot, 'Duplicate DEX class'
                    snapshot[key] = path.read_text()
        snapshots.append(snapshot)
        summaries.append({'apk': str(apk), 'sha256': hashlib.sha256(apk.read_bytes()).hexdigest(), 'classes': len(snapshot)})
    before, after = snapshots
    changed = sorted(k for k in before.keys() & after.keys() if before[k] != after[k])
    with (args.output / 'dex.diff').open('w') as output:
        for key in changed:
            output.writelines(difflib.unified_diff(before[key].splitlines(True), after[key].splitlines(True),
                                                  fromfile='before/' + key, tofile='after/' + key))
    report = {'inputs': summaries, 'added': sorted(after.keys() - before.keys()),
              'removed': sorted(before.keys() - after.keys()), 'changed': changed,
              'limitation': 'Static disassembly comparison; not semantic equivalence or Android execution proof'}
    (args.output / 'comparison.json').write_text(json.dumps(report, indent=2) + '\n')
    print(f'DEX comparison: {len(changed)} changed, {len(report["added"])} added, {len(report["removed"])} removed classes; no APK modified')


if __name__ == '__main__':
    main()
