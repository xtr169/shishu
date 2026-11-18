#!/usr/bin/env python3
"""Verify exact startup method definitions in final DEX. Presence is not runtime execution."""
import argparse
import gzip
import json
from pathlib import Path
import re
import zipfile

from inspect_apk import Dex


def read_mapping(path):
    if path is None:
        return {}
    data = path.read_bytes()
    text = (gzip.decompress(data) if path.suffix == '.gz' else data).decode()
    return dict(re.findall(r'^([^ #\n]+) -> ([^\n:]+):$', text, re.MULTILINE))


def load(apk):
    classes, references = {}, set()
    with zipfile.ZipFile(apk) as archive:
        for name in archive.namelist():
            if not name.endswith('.dex'):
                continue
            dex = Dex(archive.read(name))
            references.update(dex.signature(i) for i in range(dex.u32(88)))
            for owner, offset in dex.classes():
                assert owner not in classes, 'Duplicate class'
                classes[owner] = dex.definitions(offset)
    return classes, references


def verify(classes, mapping):
    def descriptor(name):
        return ('L' + mapping.get(name, name).replace('.', '/') + ';').encode()
    required = {
        'cn.shishu.study.StudyApplication': [(b'<init>', b'()V'), (b'onCreate', b'()V')],
        'cn.shishu.study.MainActivity': [(b'<init>', b'()V'), (b'onCreate', b'(Landroid/os/Bundle;)V')],
        'cn.shishu.study.StudyViewModel': [(b'<init>', b'(Landroid/app/Application;)V')],
        'androidx.core.content.FileProvider': [(b'<init>', b'()V')],
        'androidx.startup.InitializationProvider': [(b'<init>', b'()V'), (b'onCreate', b'()Z')],
        'androidx.work.WorkManagerInitializer': [(b'<init>', b'()V')],
        'androidx.lifecycle.ProcessLifecycleInitializer': [(b'<init>', b'()V')],
        'androidx.profileinstaller.ProfileInstallerInitializer': [(b'<init>', b'()V')],
        'cn.shishu.study.data.StudyDatabase_Impl': [(b'<init>', b'()V')],
        'androidx.work.impl.WorkDatabase_Impl': [(b'<init>', b'()V')],
        'cn.shishu.study.background.StudyWorker': [(b'<init>', b'(Landroid/content/Context;' + descriptor('androidx.work.WorkerParameters') + b')V')],
    }
    checked = []
    for name, methods in required.items():
        owner = descriptor(name)
        assert owner in classes, f'Missing startup class: {name}'
        for method in methods:
            assert method in classes[owner], f'Missing startup method: {name} {method}'
            flags, code = classes[owner][method]
            # Android dispatches Activity.onCreate as a protected lifecycle callback.
            # R8 may widen it, while D8/debug correctly retains protected visibility.
            visibility = 0x5 if name == 'cn.shishu.study.MainActivity' and method[0] == b'onCreate' else 0x1
            assert flags & visibility and not flags & 0x40a and code, f'Invalid visibility/static/abstract startup entry: {name} {method}'
            checked.append(name + ' -> ' + owner.decode() + ' ' + b''.join(method).decode())
    return checked


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('apk', type=Path)
    parser.add_argument('--mapping', type=Path)
    parser.add_argument('--output', type=Path)
    args = parser.parse_args()
    classes, references = load(args.apk)
    checked = verify(classes, read_mapping(args.mapping))
    classvalue = sorted(b'->'.join(ref).decode() for ref in references if ref[0] == b'Ljava/lang/ClassValue;')
    result = {'apk': str(args.apk), 'verified_entries': checked, 'classvalue_method_references': classvalue,
              'limitation': 'DEX definition audit only; no instantiation, Android/ART or device execution'}
    if args.output:
        args.output.write_text(json.dumps(result, ensure_ascii=False, indent=2) + '\n')
    print(f'PASS {len(checked)} exact startup DEX entry signatures; ClassValue method references: {len(classvalue)}. Not a device test.')
