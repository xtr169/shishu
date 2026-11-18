#!/usr/bin/env python3
"""Exercise real core startup data code after R8 classfile optimization on the JVM, not ART."""
import argparse
import json
from pathlib import Path
import subprocess
import zipfile

from check_android_sdk import configured_jar
from java_tools import jdk17

ROOT = Path(__file__).resolve().parent.parent


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--legacy-jar', type=Path)
    parser.add_argument('--output', type=Path, default=ROOT / '.orchestration/i06/core-probe')
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    jdk = jdk17()
    java, javac = str(jdk / 'bin/java'), str(jdk / 'bin/javac')
    harness = args.output / 'harness'
    harness.mkdir(exist_ok=True)
    subprocess.run([javac, '--release', '8', '-d', str(harness), str(ROOT / 'tools/compat/Build.java'),
                    str(ROOT / 'tools/compat/PresenceProbe.java')], check=True)
    # The CF backend leaves Java17 invokedynamic in place. Supply its actual host
    # bootstrap contracts, not dontwarn or fake Android APIs. The APK DEX backend
    # desugars these calls instead. This extra library is ONLY for the JVM harness.
    bootstrap = args.output / 'jvm-bootstrap.jar'
    with zipfile.ZipFile(jdk / 'jmods/java.base.jmod') as base, zipfile.ZipFile(bootstrap, 'w') as out:
        for name in ['LambdaMetafactory', 'StringConcatFactory', 'StringConcatException']:
            path = 'java/lang/invoke/' + name + '.class'
            out.writestr(path, base.read('classes/' + path))
    jars = [next((ROOT / 'core/build/libs').glob('*-startup-probe.jar'))]
    jars += [p for p in (ROOT / 'core/build/libs').glob('*.jar') if not p.name.endswith('-startup-probe.jar')]
    jars += [Path(p) for p in (ROOT / 'core/build/startup-runtime-classpath.txt').read_text().splitlines() if p.endswith('.jar')]
    jars = list(dict.fromkeys(jars))
    consumer = []
    for path in jars:
        with zipfile.ZipFile(path) as jar:
            consumer += [jar.read(n).decode() for n in jar.namelist()
                         if n.endswith('.pro') and n.startswith(('META-INF/proguard/', 'META-INF/com.android.tools/r8/'))]
    base_rules = '-keep class cn.shishu.core.** { *; }\n-keepattributes InnerClasses,EnclosingMethod,Signature\n' + '\n'.join(consumer)
    r8 = next((ROOT / '.gradle-home/caches/modules-2/files-2.1/com.android.tools.build/builder/8.7.3').rglob('builder-8.7.3.jar'))
    cases = [('official-full', configured_jar(), ''),
             ('official-compat', configured_jar(), '\n-dontoptimize\n-dontobfuscate\n')]
    if args.legacy_jar:
        cases.append(('legacy-full', args.legacy_jar, ''))
    results = []
    for name, library, extra in cases:
        config = args.output / (name + '.pro')
        config.write_text(base_rules + extra)
        output = args.output / (name + '.jar')
        command = [java, '-Xmx1024m', '-XX:ActiveProcessorCount=2', '-cp', str(r8), 'com.android.tools.r8.R8',
                   '--classfile', '--release', '--lib', str(library), '--lib', str(bootstrap), '--pg-conf', str(config),
                   '--output', str(output)] + [str(p) for p in jars]
        with (args.output / (name + '-build.txt')).open('w') as log:
            subprocess.run(command, stdout=log, stderr=subprocess.STDOUT, check=True)
        for absent in ['true', 'false']:
            run = subprocess.run([java, '-Xmx512m', '-cp', str(harness), 'PresenceProbe', str(output), str(harness), absent], text=True, capture_output=True)
            label = name + ('-without-classvalue' if absent == 'true' else '-with-classvalue')
            (args.output / (label + '-runtime.txt')).write_text(run.stdout + run.stderr)
            results.append({'model': label, 'exit': run.returncode, 'stdout': run.stdout, 'stderr': run.stderr})
            print(label, 'exit', run.returncode, run.stdout, run.stderr, flush=True)
            assert run.returncode == 0 and 'PASS 3 synthetic' in run.stdout, label
    (args.output / 'results.json').write_text(json.dumps(results, ensure_ascii=False, indent=2) + '\n')


if __name__ == '__main__':
    main()
