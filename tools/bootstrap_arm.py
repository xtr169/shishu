#!/usr/bin/env python3
"""Project-local ARM/proot fallback. Never installs globally or touches other projects."""
from pathlib import Path
import hashlib
import shutil
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / '.toolchain/downloads'
ARTIFACTS = [
    ('gradle-8.10.2-bin.zip', 'https://mirrors.huaweicloud.com/gradle/gradle-8.10.2-bin.zip',
     '31c55713e40233a8303827ceb42ca48a47267a0ad4bab9177123121e71524c26'),
    ('platform34.zip', ('https://dl.google.com/android/repository/platform-34-ext7_r03.zip',
                        'https://mirrors.cloud.tencent.com/AndroidSDK/platform-34-ext7_r03.zip'),
     '16fdb74c55e59ae3ef52def135aec713508467bd56d7dabcd8c9be31fa8b20f3'),
    ('build-tools29.zip', 'https://mirrors.huaweicloud.com/android/repository/build-tools_r29.0.3-linux.zip',
     '5652d8cd5eaaade0b853bfe0ae6cbfa0706a6f70a0ebb25ca24a6f484ec3d855'),
    ('platform-tools29.zip', 'https://mirrors.huaweicloud.com/android/repository/platform-tools_r29.0.6-linux.zip',
     'cc9e9d0224d1a917bad71fe12d209dfffe9ce43395e048ab2f07dcfc21101d44'),
]


def fetch(name, url, sha):
    path = CACHE / name
    if not path.exists() or hashlib.sha256(path.read_bytes()).hexdigest() != sha:
        part = path.with_suffix('.part')
        urls = (url,) if isinstance(url, str) else url
        for candidate in urls:
            result = subprocess.run(['curl', '-fLsS', '--retry', '2', '--connect-timeout', '15',
                                     '--max-time', '300', candidate, '-o', str(part)])
            if result.returncode == 0:
                break
        else:
            raise RuntimeError('Download failed: ' + name)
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
    # Public framework AND Java library contracts must come from the same official
    # platform. Runtime android-all + older Java stubs is unsafe input for R8.
    with zipfile.ZipFile(CACHE / 'platform34.zip') as archive:
        for name in archive.namelist():
            rel = Path(name)
            if rel.is_absolute() or '..' in rel.parts or rel.parts[0] != 'android-34':
                raise ValueError('Unsafe platform archive')
            if name.endswith('/'):
                continue
            target = sdk / 'platforms' / rel
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(archive.read(name))
    from check_android_sdk import check
    check(sdk / 'platforms/android-34/android.jar')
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
    print('Official SDK34 platform + ARM compatibility build tools prepared; see docs/BUILD.md.')


if __name__ == '__main__':
    main()
