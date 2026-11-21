#!/usr/bin/env python3
"""Archive non-secret source/toolchain/build settings alongside versioned local artifacts."""
import argparse
import gzip
import hashlib
import json
from pathlib import Path
import re
import subprocess
import zipfile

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
commit = subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=ROOT, text=True).strip()
mapping_id = None
if args.variant == 'optimized':
    match = re.search(rb'^# pg_map_id: ([0-9a-f]+)$', (mapping / 'mapping.txt').read_bytes(), re.MULTILINE)
    assert match, 'No ID in optimized mapping'
    mapping_id = match.group(1).decode()
    with zipfile.ZipFile(out / f'MathStudyApp-{VERSION}-optimized-local.apk') as apk:
        dex_ids = {json.loads(marker)['pg-map-id'] for path in apk.namelist() if path.endswith('.dex')
                   for marker in re.findall(rb'~~R8(\{[^\x00]+\})\x00', apk.read(path))}
        assert dex_ids == {mapping_id}, 'Optimized DEX does not match this mapping'
        assert f'revision: "{commit}"' in apk.read('META-INF/version-control-info.textproto').decode(), 'APK Git revision mismatch'
    for name in ['mapping.txt', 'configuration.txt', 'usage.txt', 'seeds.txt', 'resources.txt']:
        (out / ('optimized-' + name + '.gz')).write_bytes(gzip.compress((mapping / name).read_bytes(), mtime=0))
info = {
    'variant': args.variant,
    'schema': 6,
    'buildToolsStatus': 'Project ARM compatibility toolchain; not an official complete ARM SDK',
    'version': VERSION, 'versionCode': CODE, 'applicationId': 'cn.shishu.study', 'minSdk': 26, 'targetSdk': 34,
    'sourceCommit': commit,
    'trackedBuildSourceSha256': source.hexdigest(),
    'sdkJarSha256': hashlib.sha256(sdk.read_bytes()).hexdigest(),
    'gradle': '8.10.2', 'agp': '8.7.3', 'r8': '8.7.18', 'javaBuild': '17',
    'optimized': None if args.variant == 'debug' else {'debuggable': False, 'codeShrinking': True, 'resourceShrinking': True,
                  'codeOptimization': False, 'obfuscation': False, 'profileableShell': True, 'mappingId': mapping_id},
    'deviceValidation': 'NOT PERFORMED; startup crash root cause remains unconfirmed',
    'apkSha256': {p.name: hashlib.sha256(p.read_bytes()).hexdigest() for p in out.glob('*.apk')},
}
(out / ('build-info.json' if args.variant == 'debug' else 'build-info-optimized.json')).write_text(json.dumps(info, ensure_ascii=False, indent=2) + '\n')
print('Versioned build provenance archived for ' + args.variant + '; R8 reports only for an explicitly built optimized variant; no credentials or environment values recorded')
