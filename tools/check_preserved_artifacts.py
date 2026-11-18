#!/usr/bin/env python3
"""Verify the pinned pre-0.4.1 APK/mapping samples, including missing-file detection."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess

ROOT = Path(__file__).resolve().parent.parent


def certificate(path):
    result = subprocess.check_output(['apksigner', 'verify', '--print-certs', str(path)], text=True)
    return re.search(r'Signer #1 certificate SHA-256 digest: ([a-f0-9]+)', result).group(1)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--compare-signature', type=Path)
    args = parser.parse_args()
    expected = json.loads((ROOT / 'tools/compat/preserved-artifacts.json').read_text())
    signer = certificate(args.compare_signature) if args.compare_signature else None
    for name, checksum in expected.items():
        path = ROOT / name
        assert path.is_file(), 'Missing preserved artifact: ' + name
        assert hashlib.sha256(path.read_bytes()).hexdigest() == checksum, 'Preserved artifact changed: ' + name
        if signer and name.endswith('.apk'):
            assert certificate(path) == signer, 'Signing identity changed: ' + name
    print(f'PASS {len(expected)} preserved APK/mapping SHA256 values' + (' and all APK certificates' if signer else ''))
