#!/usr/bin/env python3
"""Run actual R8/JVM positive and negative library-callback regressions; no APK execution."""
import argparse
import json
from pathlib import Path
import subprocess
import zipfile

from check_android_sdk import check, configured_jar
from classfile import ClassFile
from java_tools import jdk17

ROOT = Path(__file__).resolve().parent.parent


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--sdk-jar', type=Path)
    parser.add_argument('--legacy-jar', type=Path)
    parser.add_argument('--output', type=Path, default=ROOT / '.orchestration/i06/library-probe')
    args = parser.parse_args()
    args.sdk_jar = args.sdk_jar or configured_jar()
    java = jdk17() / 'bin/java'
    javac = java.parent / 'javac'
    check(args.sdk_jar)
    args.output.mkdir(parents=True, exist_ok=True)
    classes = args.output / 'classes'
    classes.mkdir(exist_ok=True)
    subprocess.run([str(javac), '--release', '8', '-d', str(classes), str(ROOT / 'tools/compat/CacheProbe.java')], check=True)
    source = args.output / 'input.jar'
    with zipfile.ZipFile(source, 'w') as out:
        for path in classes.glob('*.class'):
            out.write(path, path.name)
    missing = args.output / 'missing-classvalue.jar'
    with zipfile.ZipFile(args.sdk_jar) as original, zipfile.ZipFile(missing, 'w', zipfile.ZIP_DEFLATED) as out:
        for name in original.namelist():
            if not name.startswith('java/lang/ClassValue'):
                out.writestr(name, original.read(name))
    # Reject the known defect at build entry, including a real legacy SDK when available.
    for library in [missing] + ([args.legacy_jar] if args.legacy_jar else []):
        try:
            check(library)
        except AssertionError:
            pass
        else:
            raise AssertionError('SDK guard accepted the missing callback contract')
    r8 = next((ROOT / '.gradle-home/caches/modules-2/files-2.1/com.android.tools.build/builder/8.7.3').rglob('builder-8.7.3.jar'))
    cases = [('official', args.sdk_jar, '', True), ('missing', missing, '', False),
             ('missing-no-optimization', missing, '-dontoptimize', False),
             ('missing-no-obfuscation', missing, '-dontobfuscate', False)]
    if args.legacy_jar:
        cases.append(('legacy', args.legacy_jar, '', False))
    results = []
    for name, library, extra, success in cases:
        config = args.output / (name + '.pro')
        # This dontwarn reproduces the actual coroutines consumer rule. It is deliberately
        # confined to the probe; it is not a new application workaround.
        config.write_text('-keep class CacheProbe { public static void main(java.lang.String[]); }\n'
                          '-dontwarn java.lang.ClassValue\n' + extra + '\n')
        output = args.output / (name + '.jar')
        command = [str(java), '-Xmx768m', '-XX:ActiveProcessorCount=2', '-cp', str(r8), 'com.android.tools.r8.R8',
                   '--classfile', '--release', '--lib', str(library), '--pg-conf', str(config),
                   '--output', str(output), str(source)]
        with (args.output / (name + '-build.txt')).open('w') as log:
            subprocess.run(command, stdout=log, stderr=subprocess.STDOUT, check=True)
        run = subprocess.run([str(java), '-cp', str(output), 'CacheProbe'], capture_output=True, text=True)
        (args.output / (name + '-runtime.txt')).write_text(run.stdout + run.stderr)
        with zipfile.ZipFile(output) as jar:
            callbacks = [ClassFile(jar.read(n)) for n in jar.namelist() if n.endswith('.class')]
        callbacks = [c for c in callbacks if c.parent == 'java/lang/ClassValue']
        has_override = any(('computeValue', '(Ljava/lang/Class;)Ljava/lang/Object;') in c.methods for c in callbacks)
        assert has_override == success, (name, 'unexpected callback bytecode')
        if success:
            assert run.returncode == 0 and run.stdout.strip() == 'cached:java.lang.String', name
        else:
            assert run.returncode != 0 and 'java.lang.AbstractMethodError' in run.stderr, name
        results.append({'case': name, 'callback_retained': has_override, 'exit': run.returncode,
                        'expected': 'success' if success else 'AbstractMethodError'})
        print(name + ': expected ' + results[-1]['expected'] + ' verified', flush=True)
    (args.output / 'results.json').write_text(json.dumps(results, indent=2) + '\n')
    print(f'PASS {len(results)} controlled R8/JVM cases plus SDK guard rejection. No device/ART execution.')


if __name__ == '__main__':
    main()
