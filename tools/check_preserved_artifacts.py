#!/usr/bin/env python3
"""Verify the pinned pre-0.4.1 APK/mapping samples, including missing-file detection."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess

from build_origin import CERT, VERSION, checked_path, require, sha256

ROOT = Path(__file__).resolve().parent.parent


def certificate(path):
    result = subprocess.check_output(['apksigner', 'verify', '--print-certs', str(path)], text=True)
    return re.search(r'Signer #1 certificate SHA-256 digest: ([a-f0-9]+)', result).group(1)


def verify_delivery_history():
    root = checked_path(ROOT / 'dist')
    digest = hashlib.sha256()
    checksums = {}
    for path in sorted(root.rglob('*')):
        name = path.relative_to(root)
        if name.parts[0] == VERSION:
            continue
        checked_path(path)
        if path.is_file():
            checksums[path] = sha256(path)
            digest.update(name.as_posix().encode() + b'\0' + bytes.fromhex(checksums[path]))
    require(len(checksums) == 204 and digest.hexdigest() == '561d28946662c28a324374b9639d25532a35b7c7f115d0ff050859dd40849fee',
            'Historical 204-file delivery set missing or changed; preserve it before archiving')
    for name, pinned in json.loads((ROOT / 'tools/compat/preserved-artifacts.json').read_bytes()).items():
        require(checksums.get(ROOT / name) == pinned, 'Pinned historical artifact changed')
    for path, checksum in checksums.items():
        if path.suffix == '.apk':
            sidecar = root / '0.1.0/MathStudyApp-debug.apk.sha256' if path.parent == root else Path(str(path) + '.sha256')
            require(sidecar.read_text().split()[0] == checksum and certificate(path) == CERT,
                    'Historical APK checksum or signing identity changed')
    print('PASS 204 historical file digests, pinned samples and historical APK signatures (read-only)')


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
