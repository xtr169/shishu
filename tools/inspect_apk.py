#!/usr/bin/env python3
"""Verify packaged resources and manifest without installing or publishing the app."""
from pathlib import Path
import subprocess
import struct
import sys
import zipfile

path = Path(sys.argv[1] if len(sys.argv) > 1 else 'dist/0.2.0/MathStudyApp-0.2.0-debug.apk')
badging = subprocess.check_output(['aapt2', 'dump', 'badging', str(path)], text=True)
assert "name='cn.shishu.study'" in badging
assert "versionCode='2'" in badging and "versionName='0.2.0'" in badging
assert "sdkVersion:'26'" in badging and "targetSdkVersion:'34'" in badging
for permission in ['FOREGROUND_SERVICE', 'FOREGROUND_SERVICE_DATA_SYNC', 'POST_NOTIFICATIONS', 'RECEIVE_BOOT_COMPLETED']:
    assert "android.permission." + permission in badging, 'Missing permission: ' + permission
manifest = subprocess.check_output(['aapt2', 'dump', 'xmltree', str(path), '--file', 'AndroidManifest.xml'], text=True)
assert 'SystemForegroundService' in manifest and 'foregroundServiceType' in manifest
assert 'CancelTaskReceiver' in manifest
with zipfile.ZipFile(path) as apk:
    names = set(apk.namelist())
    for required in ['AndroidManifest.xml', 'classes.dex', 'assets/math/katex.min.js',
                     'assets/math/katex.min.css', 'assets/math/LICENSE', 'prompts/base.md', 'prompts/auto_analysis.md']:
        assert required in names, 'Missing packaged resource: ' + required
    assert len([n for n in names if n.startswith('prompts/') and n.endswith('.md')]) == 11
    assert any(n.startswith('assets/math/fonts/') and n.endswith('.woff2') for n in names)
    forbidden = ('.keystore', '.jks', '.db', '.log', 'android-all-14.jar')
    assert not any(n.endswith(forbidden) for n in names)
    class_count = 0
    classes = set()
    for name in names:
        if not name.endswith('.dex'):
            continue
        data = apk.read(name)
        def u32(offset):
            return struct.unpack_from('<I', data, offset)[0]
        strings_offset, types_offset = u32(60), u32(68)
        for index in range(u32(96)):
            type_id = u32(u32(100) + index * 32)
            string_id = u32(types_offset + type_id * 4)
            pos = u32(strings_offset + string_id * 4)
            while data[pos] & 128:
                pos += 1
            pos += 1
            descriptor = data[pos:data.index(b'\0', pos)]
            assert not descriptor.startswith((b'Ljava/', b'Landroid/os/', b'Landroid/app/', b'Lcn/shishu/core/LiveSmoke', b'Lorg/sqlite/')), 'Build-only class bundled'
            class_count += 1
            classes.add(descriptor)
    assert b'Lcn/shishu/study/background/StudyWorker;' in classes
    assert b'Landroidx/work/impl/WorkManagerImpl;' in classes
print('APK verified: cn.shishu.study 0.2.0, minSdk 26, targetSdk 34, prompts and offline math assets present')
print('DEX definitions checked:', class_count, '(no SDK boot classes or live smoke harness)')
print('APK bytes:', path.stat().st_size)
