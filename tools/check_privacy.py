#!/usr/bin/env python3
"""Check project sources and APK for environment credentials without printing their names/values."""
from pathlib import Path
import os, re, subprocess, sys, zipfile
root = Path(__file__).resolve().parent.parent
paths = subprocess.check_output(['git', 'ls-files', '-co', '--exclude-standard', '-z'], cwd=root).decode().split('\0')
secrets = [v.encode() for k, v in os.environ.items() if re.search(r'(API.*KEY|TOKEN|SECRET|PASSWORD)', k, re.I) and len(v) >= 12]
for name in filter(None, paths):
    p = root / name
    assert p.stat().st_size < 2_000_000 or name == 'gradle/wrapper/gradle-wrapper.jar', 'Unexpected large source file'
    assert not name.endswith(('.keystore','.jks','.apk','.db','.log','.env')), 'Private/build artifact in source set'
    data = p.read_bytes()
    assert not any(secret in data for secret in secrets), 'Environment credential detected in project source'
if len(sys.argv) > 1:
    with zipfile.ZipFile(sys.argv[1]) as apk:
        for name in apk.namelist():
            data = apk.read(name)
            assert not any(secret in data for secret in secrets), 'Environment credential detected in APK'
print('PASS: source/artifact types and available environment credential values checked; no credentials printed')
