#!/usr/bin/env python3
"""Reject known unsafe R8 library models before building (not a device compatibility test)."""
import argparse
import os
from pathlib import Path
import zipfile

from classfile import ClassFile

ROOT = Path(__file__).resolve().parent.parent


def check(jar):
    with zipfile.ZipFile(jar) as archive:
        names = set(archive.namelist())
        assert 'java/lang/ClassValue.class' in names, 'API34 Java model missing ClassValue'
        model = ClassFile(archive.read('java/lang/ClassValue.class'))
        signature = ('computeValue', '(Ljava/lang/Class;)Ljava/lang/Object;')
        assert signature in model.methods, 'ClassValue.computeValue contract missing'
        flags = model.methods[signature][0]
        assert flags & 0x404 == 0x404, 'ClassValue.computeValue must be protected abstract'
        assert 'android/app/ActivityThread.class' not in names, 'Runtime framework is not a public SDK stub library'
        canvas = ClassFile(archive.read('android/graphics/Canvas.class'))
        assert canvas.parent == 'java/lang/Object', 'Hidden implementation hierarchy in compile SDK'
        version = ClassFile(archive.read('android/os/Build$VERSION.class'))
        assert 'ConstantValue' not in version.fields[('SDK_INT', 'I')][1], 'SDK_INT must be determined at runtime'


def configured_jar():
    properties = ROOT / 'local.properties'
    if properties.exists():
        for line in properties.read_text().splitlines():
            if line.startswith('sdk.dir='):
                return Path(line.split('=', 1)[1]) / 'platforms/android-34/android.jar'
    sdk = os.environ.get('ANDROID_HOME') or os.environ.get('ANDROID_SDK_ROOT')
    if not sdk:
        raise ValueError('Configure SDK34 or run python3 tools/bootstrap_arm.py')
    return Path(sdk) / 'platforms/android-34/android.jar'


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('jar', nargs='?', type=Path)
    args = parser.parse_args()
    try:
        check(args.jar or configured_jar())
    except (AssertionError, ValueError, KeyError, OSError, zipfile.BadZipFile) as error:
        raise SystemExit(f'Unsafe/incomplete SDK model: {error}. Use the official SDK34 platform; see docs/BUILD.md.')
    print('SDK34 public framework/Java model checks passed (not Android runtime verification)')
