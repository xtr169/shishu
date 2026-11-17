#!/usr/bin/env python3
"""Project-local ARM/proot fallback. Never installs globally or touches other projects."""
from pathlib import Path
import hashlib
import io
import shutil
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / '.toolchain/downloads'
ARTIFACTS = [
    ('gradle-8.10.2-bin.zip', 'https://mirrors.huaweicloud.com/gradle/gradle-8.10.2-bin.zip',
     '31c55713e40233a8303827ceb42ca48a47267a0ad4bab9177123121e71524c26'),
    ('android-all-14.jar', 'https://repo.maven.apache.org/maven2/org/robolectric/android-all/14-robolectric-10818077/android-all-14-robolectric-10818077.jar',
     '6be2218c6a53fe3c57bc22ebdc723edcb7270a8a6f187545708aa5c0ed813977'),
    ('build-tools29.zip', 'https://mirrors.huaweicloud.com/android/repository/build-tools_r29.0.3-linux.zip',
     '5652d8cd5eaaade0b853bfe0ae6cbfa0706a6f70a0ebb25ca24a6f484ec3d855'),
    ('platform-tools29.zip', 'https://mirrors.huaweicloud.com/android/repository/platform-tools_r29.0.6-linux.zip',
     'cc9e9d0224d1a917bad71fe12d209dfffe9ce43395e048ab2f07dcfc21101d44'),
    ('platform29.zip', 'https://mirrors.huaweicloud.com/android/repository/platform-29_r04.zip',
     'c9eaf2ce4e8fa6f5a8036bd3c95363d003733bf0a1bd349718cadf802db44c69'),
]


def fetch(name, url, sha):
    path = CACHE / name
    if not path.exists() or hashlib.sha256(path.read_bytes()).hexdigest() != sha:
        part = path.with_suffix('.part')
        subprocess.run(['curl', '-fLsS', '--retry', '2', '--connect-timeout', '20',
                        '--max-time', '300', url, '-o', str(part)], check=True)
        if hashlib.sha256(part.read_bytes()).hexdigest() != sha:
            raise ValueError('Checksum mismatch: ' + name)
        part.replace(path)
    print('Verified:', name, flush=True)
    return path


def main():
    CACHE.mkdir(parents=True, exist_ok=True)
    for tool in ['aapt2', 'aapt', 'zipalign', 'apksigner', 'java', 'keytool']:
        if not shutil.which(tool):
            raise RuntimeError('Required native tool unavailable: ' + tool)
    for spec in ARTIFACTS:
        fetch(*spec)
    gradle = ROOT / '.toolchain/gradle-8.10.2'
    if not gradle.exists():
        subprocess.run(['unzip', '-q', str(CACHE / ARTIFACTS[0][0]), '-d', str(gradle.parent)], check=True)
    sdk = ROOT / '.toolchain/sdk'
    if not (sdk / 'platform-tools').exists():
        subprocess.run(['unzip', '-q', str(CACHE / 'platform-tools29.zip'), '-d', str(sdk)], check=True)
    platform = sdk / 'platforms/android-34'
    platform.mkdir(parents=True, exist_ok=True)
    # android-all omits most Java boot classes. Reuse official SDK public core stubs.
    with zipfile.ZipFile(CACHE / 'platform29.zip') as sdk_archive:
        with zipfile.ZipFile(io.BytesIO(sdk_archive.read('android-10/android.jar'))) as core_stubs:
            prefixes = ('java/', 'javax/', 'org/xml/', 'org/w3c/')
            with zipfile.ZipFile(CACHE / 'android-all-14.jar') as framework, zipfile.ZipFile(platform / 'android.jar', 'w', zipfile.ZIP_DEFLATED) as out:
                for name in framework.namelist():
                    if not name.startswith(prefixes): out.writestr(name, framework.read(name))
                for name in core_stubs.namelist():
                    if name.startswith(prefixes): out.writestr(name, core_stubs.read(name))
        module = 'android-10/core-for-system-modules.jar'
        if module in sdk_archive.namelist():
            (platform / 'core-for-system-modules.jar').write_bytes(sdk_archive.read(module))
    (platform / 'source.properties').write_text('Pkg.Desc=Android API 34 (Robolectric compile fallback)\nPkg.Revision=3\nAndroidVersion.ApiLevel=34\n')
    (platform / 'build.prop').write_text('ro.build.version.sdk=34\nro.build.version.codename=REL\nro.build.version.release=14\n')
    (platform / 'framework.aidl').write_text('')
    build = sdk / 'build-tools/34.0.0'
    build.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(CACHE / 'build-tools29.zip') as archive:
        for name in archive.namelist():
            if name.endswith('/'):
                continue
            rel = Path(name).relative_to('android-10')
            if '..' in rel.parts or rel.is_absolute():
                raise ValueError('Unsafe SDK archive')
            target = build / rel
            if target.is_symlink():
                target.unlink()
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(archive.read(name))
            if target.suffix not in ('.jar', '.txt', '.so'):
                target.chmod(0o755)
    (build / 'source.properties').write_text('Pkg.Desc=Project-local ARM compatibility tools (29.0.3 base; AGP D8)\nPkg.Revision=34.0.0\n')
    (build / 'package.xml').unlink(missing_ok=True)
    for name in ['aapt', 'aapt2', 'zipalign', 'apksigner']:
        target = build / name
        target.unlink(missing_ok=True)
        target.symlink_to(shutil.which(name))
    (ROOT / 'local.properties').write_text('sdk.dir=' + str(sdk) + '\n')
    print('ARM fallback prepared. This is a compile-only compatibility SDK; see docs/BUILD.md.')


if __name__ == '__main__':
    main()
