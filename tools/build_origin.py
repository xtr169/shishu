#!/usr/bin/env python3
"""Bind an AGP output to the clean checkout; the archiver only reads this evidence."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parent.parent
APP_ID = 'cn.shishu.study'
VERSION = '0.8.1'
CODE = 12
VARIANTS = ('debug', 'release')
CERT = 'd195de18bc1483fa98a523269fc7ed56118ec5bda2ee2eba18466911c1b910ae'
MARKER = 'assets/shishu-build.json'
OUTPUTS = ROOT / 'app/build/outputs'
SIGNING_STORE = ROOT / '.toolchain/debug.keystore'
TRACKED = ('app', 'core', 'tools', 'gradle', 'gradlew', 'gradlew.bat', 'gradle.properties',
           'build.gradle.kts', 'settings.gradle.kts')


def require(condition, message):
    if not condition:
        raise ValueError(message)


def git(*args):
    return subprocess.check_output(['git', *args], cwd=ROOT)


def checked_path(path):
    relative = path.relative_to(ROOT)
    require('..' not in relative.parts and not any(node.is_symlink() for node in (path, *path.parents)
                                                    if node.is_relative_to(ROOT)), 'Unsafe path or symlink')
    return path


def sha256(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def source_identity():
    require(not git('status', '--porcelain=v1', '--untracked-files=all', '--ignore-submodules=none'),
            'Build provenance requires a clean, committed checkout')
    require(not git('ls-files', '--others', '-z', '--', 'app/src', 'core/src', 'app/schemas',
                    'app/libs', 'core/libs', 'gradle', 'buildSrc'), 'Untracked Gradle/source-set input')
    commit = git('rev-parse', '--verify', 'HEAD').decode().strip()
    require(re.fullmatch('[0-9a-f]{40}', commit), 'Expected a full Git commit')
    source = hashlib.sha256()
    for name in git('ls-files', '-z', '--', *TRACKED).split(b'\0')[:-1]:
        source.update(name + b'\0' + checked_path(ROOT / name.decode()).read_bytes() + b'\0')
    return {'sourceCommit': commit, 'trackedBuildSourceSha256': source.hexdigest()}


def marker(variant, identity):
    require(variant in VARIANTS, 'Unknown delivery variant')
    return dict(identity, variant=variant, applicationId=APP_ID, versionCode=CODE, versionName=VERSION)


def read_json(data):
    def unique(pairs):
        obj = dict(pairs)
        require(len(obj) == len(pairs), 'Duplicate JSON field')
        return obj
    return json.loads(data, object_pairs_hook=unique)


def output_apk(directory, variant):
    metadata = checked_path(directory / 'output-metadata.json')
    doc = read_json(metadata.read_bytes())
    require(type(doc['version']) is int and doc['version'] == 3 and doc['artifactType'] == {'type': 'APK', 'kind': 'Directory'} and
            doc['elementType'] == 'File' and type(doc['minSdkVersionForDexing']) is int and doc['minSdkVersionForDexing'] == 26,
            'Not AGP APK metadata')
    require(doc['variantName'] == variant and doc['applicationId'] == APP_ID, 'Metadata variant/package mismatch')
    require(isinstance(doc['elements'], list) and len(doc['elements']) == 1, 'Expected one AGP output')
    entry = doc['elements'][0]
    require(entry['type'] == 'SINGLE' and entry['filters'] == [] and entry['attributes'] == [] and
            entry['versionName'] == VERSION and type(entry['versionCode']) is int and entry['versionCode'] == CODE,
            'Metadata version/output mismatch')
    name = entry['outputFile']
    require(isinstance(name, str) and re.fullmatch(r'[A-Za-z0-9_-][A-Za-z0-9._-]*\.apk', name), 'Invalid APK basename')
    apk = checked_path(directory / name)
    require(apk.is_file(), 'Missing AGP APK')
    return apk, metadata


def local_signer_witness():
    store = checked_path(SIGNING_STORE)
    require(store.is_file(), 'Missing preset local signing identity; archiving refused')
    stat = store.stat()
    fields = (stat.st_dev, stat.st_ino, stat.st_size, stat.st_mtime_ns, stat.st_ctime_ns)
    return hashlib.sha256(':'.join(map(str, fields)).encode('ascii')).hexdigest()


def evidence(outputs, variant, identity):
    from check_android_sdk import configured_jar
    apk, metadata = output_apk(outputs / 'apk' / variant, variant)
    expected = marker(variant, identity)
    with zipfile.ZipFile(apk) as archive:
        require(archive.namelist().count(MARKER) == 1, 'Missing or duplicate signed source marker')
        require(read_json(archive.read(MARKER)) == expected, 'Stale or mismatched signed source marker')
        if variant == 'release':
            revisions = re.findall(rb'^\s*revision: "([0-9a-f]{40})"\s*$', archive.read('META-INF/version-control-info.textproto'), re.M)
            require(revisions == [identity['sourceCommit'].encode()], 'AGP Release VCS revision mismatch')
    return apk, dict(expected, outputFile=apk.name, outputMetadataSha256=sha256(metadata),
                     outputApkSha256=sha256(apk), sdkJarSha256=sha256(configured_jar()), localSignerWitness=local_signer_witness())


def receipt_path(outputs, variant):
    return checked_path(outputs / 'shishu' / (variant + '.json'))


def json_bytes(value):
    return (json.dumps(value, ensure_ascii=False, indent=2, sort_keys=True) + '\n').encode()


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    action = parser.add_subparsers(dest='action', required=True)
    action.add_parser('source')
    action.add_parser('receipt').add_argument('variant', choices=VARIANTS)
    args = parser.parse_args()
    try:
        identity = source_identity()
        if args.action == 'source':
            print(identity['sourceCommit'], identity['trackedBuildSourceSha256'])
        else:
            _, receipt = evidence(OUTPUTS, args.variant, identity)
            output = receipt_path(OUTPUTS, args.variant)
            output.parent.mkdir(parents=True, exist_ok=True)
            output.write_bytes(json_bytes(receipt))
    except (ValueError, KeyError, OSError, zipfile.BadZipFile) as error:
        raise SystemExit(str(error))
