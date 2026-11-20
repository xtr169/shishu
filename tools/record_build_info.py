#!/usr/bin/env python3
"""Archive non-secret source/toolchain/build settings alongside versioned local artifacts."""
import argparse
import gzip
import hashlib
import json
from pathlib import Path
import subprocess

from check_android_sdk import configured_jar
from inspect_apk import CODE, VERSION

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--variant', choices=['debug', 'optimized'], default='debug')
args = parser.parse_args()
ROOT = Path(__file__).resolve().parent.parent
out = ROOT / 'dist' / VERSION
out.mkdir(parents=True, exist_ok=True)
sdk = configured_jar()
names = subprocess.check_output(['git', 'ls-files', 'app', 'core', 'tools', 'gradle', 'gradlew', 'gradlew.bat', 'gradle.properties', 'build.gradle.kts', 'settings.gradle.kts'], cwd=ROOT, text=True).splitlines()
source = hashlib.sha256()
for name in names:
    source.update(name.encode() + b'\0' + (ROOT / name).read_bytes() + b'\0')
mapping = ROOT / 'app/build/outputs/mapping/optimized'
if args.variant == 'optimized':
    for name in ['mapping.txt', 'configuration.txt', 'usage.txt', 'seeds.txt', 'resources.txt']:
        (out / ('optimized-' + name + '.gz')).write_bytes(gzip.compress((mapping / name).read_bytes(), mtime=0))
info = {
    'variant': args.variant,
    'schema': 6,
    'buildToolsStatus': 'Project ARM compatibility toolchain; not an official complete ARM SDK',
    'version': VERSION, 'versionCode': CODE, 'applicationId': 'cn.shishu.study', 'minSdk': 26, 'targetSdk': 34,
    'sourceCommit': subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=ROOT, text=True).strip(),
    'trackedBuildSourceSha256': source.hexdigest(),
    'sdkJarSha256': hashlib.sha256(sdk.read_bytes()).hexdigest(),
    'gradle': '8.10.2', 'agp': '8.7.3', 'r8': '8.7.18', 'javaBuild': '17',
    'optimized': None if args.variant == 'debug' else {'debuggable': False, 'codeShrinking': True, 'resourceShrinking': True,
                  'codeOptimization': False, 'obfuscation': False, 'profileableShell': True},
    'deviceValidation': 'NOT PERFORMED; startup crash root cause remains unconfirmed',
    'apkSha256': {p.name: hashlib.sha256(p.read_bytes()).hexdigest() for p in out.glob('*.apk')},
}
(out / 'build-info.json').write_text(json.dumps(info, ensure_ascii=False, indent=2) + '\n')
print('Versioned build provenance archived for ' + args.variant + '; R8 reports only for an explicitly built optimized variant; no credentials or environment values recorded')
