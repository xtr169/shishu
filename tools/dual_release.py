#!/usr/bin/env python3
"""Verify both native AGP outputs; archive only the selected variant, without replacement."""
import argparse
import ctypes
from dataclasses import dataclass
import fcntl
import hashlib
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile

from build_origin import (CERT, OUTPUTS, ROOT, VARIANTS, VERSION, checked_path, evidence, json_bytes,
                          read_json, receipt_path, require, sha256, source_identity)
from check_preserved_artifacts import verify_delivery_history
from inspect_apk import inspect, verify_manifest
from record_build_info import build_info


def certificate_report(apk):
    result = subprocess.run(['apksigner', 'verify', '--verbose', '--print-certs', apk], stdout=subprocess.PIPE,
                            stderr=subprocess.DEVNULL, text=True)
    require(result.returncode == 0, 'APK signature verification failed')
    return result.stdout


def check_certificate(report):
    require(re.findall(r'^Number of signers: (\d+)$', report, re.M) == ['1'] and
            re.findall(r'^Signer #(\d+) certificate SHA-256 digest: (\S+)$', report, re.M) == [('1', CERT)],
            'Not the single pinned project signer')
    require(re.search(r'^Verified using v[23] scheme [^\n]*: true$', report, re.M), 'APK lacks whole-file signing')


def verified_output(outputs, variant, identity):
    apk, proof = evidence(outputs, variant, identity)
    require(read_json(receipt_path(outputs, variant).read_bytes()) == proof, 'AGP package receipt mismatch; rebuild')
    check_certificate(certificate_report(apk))
    subprocess.run(['zipalign', '-c', '4', apk], check=True)
    verify_manifest(apk, variant)
    return apk, proof


@dataclass(frozen=True)
class Member:
    content: Path | bytes
    digest: str

    @classmethod
    def text(cls, data):
        return cls(data, hashlib.sha256(data).hexdigest())


def apk_name(variant):
    return f'MathStudyApp-{VERSION}-{variant}.apk'


def info_name(variant):
    return 'build-info.json' if variant == 'debug' else 'build-info-release.json'


def inventory(outputs, identity):
    members = {'INSTALL.md': Member.text((ROOT / 'docs/INSTALL.md').read_bytes())}
    for variant in VARIANTS:
        apk, proof = verified_output(outputs, variant, identity)
        name = apk_name(variant)
        digest = proof['outputApkSha256']
        members[name] = Member(apk, digest)
        members[name + '.sha256'] = Member.text(f'{digest}  {name}\n'.encode())
        members[info_name(variant)] = Member.text(json_bytes(build_info(proof, name)))
    require(members[apk_name('debug')].digest != members[apk_name('release')].digest, 'Identical APKs are not two variants')
    return members


def archive_dir(rehearsal):
    if rehearsal is None:
        return checked_path(ROOT / 'dist' / VERSION)
    require(re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9_-]{0,79}', rehearsal), 'Invalid rehearsal name')
    return checked_path(ROOT / 'build/dual-release-rehearsal' / rehearsal / VERSION)


def preflight(destination, members):
    checked_path(destination)
    if destination.exists():
        require(destination.is_dir(), 'Archive target is not a directory')
        for path in destination.iterdir():
            checked_path(path)
            require(path.name in members and path.is_file() and sha256(path) == members[path.name].digest,
                    'Archive conflict: existing member differs or is unexpected; nothing replaced')


def move_new(source, target):
    rename = getattr(ctypes.CDLL(None, use_errno=True), 'renameat2', None)
    require(rename is not None, 'Atomic no-replace rename unavailable; nothing overwritten')
    rename.argtypes = [ctypes.c_int, ctypes.c_char_p, ctypes.c_int, ctypes.c_char_p, ctypes.c_uint]
    rename.restype = ctypes.c_int
    at_fdcwd, rename_noreplace = -100, 1
    if rename(at_fdcwd, os.fsencode(source), at_fdcwd, os.fsencode(target), rename_noreplace) != 0:
        err = ctypes.get_errno()
        raise OSError(err, os.strerror(err), target.name)


def install_group(destination, members, variant):
    preflight(destination, members)
    name = apk_name(variant)
    missing = [item for item in (name, name + '.sha256', info_name(variant), 'INSTALL.md') if not (destination / item).exists()]
    if not missing:
        return
    private = checked_path(ROOT / 'build/dual-release-stage')
    private.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='stage-', dir=private) as temp:
        staging = Path(temp)
        for item in missing:
            member = members[item]
            if isinstance(member.content, Path):
                shutil.copyfile(checked_path(member.content), staging / item)
            else:
                (staging / item).write_bytes(member.content)
            require(sha256(staging / item) == member.digest, 'Input changed while staging; nothing archived')
        preflight(destination, members)
        destination.mkdir(parents=True, exist_ok=True)
        installed = []
        try:
            for item in missing:
                stat = (staging / item).stat()
                move_new(staging / item, destination / item)
                installed.append((destination / item, stat))
        except OSError:
            for path, stat in installed:
                if path.is_file() and os.path.samestat(path.lstat(), stat):
                    path.unlink()
            raise


def audit_payload(apk, variant):
    inspect(apk, variant, None)
    for guard in ('check_startup_apk', 'test_startup_guards', 'test_knowledge_apk_guards'):
        subprocess.run([sys.executable, '-E', ROOT / 'tools' / (guard + '.py'), apk], cwd=ROOT, check=True)
    for domain in ('background', 'capture', 'dialogue', 'mastery', 'knowledge'):
        subprocess.run([sys.executable, '-E', ROOT / 'tools' / f'check_{domain}_architecture.py'], cwd=ROOT, check=True)
    subprocess.run([sys.executable, '-E', ROOT / 'tools/check_privacy.py', apk], cwd=ROOT, check=True,
                   env={'PATH': os.defpath, 'LANG': 'C.UTF-8'})


def package(variant, rehearsal):
    require(__debug__, 'Cannot disable APK inspection assertions')
    destination = archive_dir(rehearsal)
    identity = source_identity()
    lock = checked_path(ROOT / 'build/dual-release.lock')
    lock.parent.mkdir(parents=True, exist_ok=True)
    with lock.open('a+b') as handle:
        fcntl.flock(handle, fcntl.LOCK_EX)
        members = inventory(OUTPUTS, identity)
        preflight(destination, members)
        audit_payload(members[apk_name(variant)].content, variant)
        verify_delivery_history()
        require(source_identity() == identity, 'Checkout changed during validation')
        install_group(destination, members, variant)
    print(f'{variant}: verified AGP bytes; {apk_name(variant)}  {members[apk_name(variant)].digest}')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    parser.add_argument('variant', choices=VARIANTS)
    parser.add_argument('--existing', action='store_true', required=True)
    parser.add_argument('--rehearsal', metavar='NAME', help='private build/ sandbox, never redirects dist/')
    args = parser.parse_args()
    try:
        package(args.variant, args.rehearsal)
    except (AssertionError, ValueError, KeyError, OSError, subprocess.CalledProcessError, zipfile.BadZipFile) as error:
        raise SystemExit(f'Archive refused: {error}')
