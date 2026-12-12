#!/usr/bin/env python3
"""Negative checks against copies of final APK method definitions; never edits the APK."""
from pathlib import Path
import sys

from check_startup_apk import load, read_mapping, verify

classes, _ = load(Path(sys.argv[1]))
mapping = read_mapping(Path(sys.argv[2]) if len(sys.argv) > 2 else None)
verify(classes, mapping)
checked = 0
for original in ['cn.shishu.study.StudyViewModel', 'cn.shishu.study.data.StudyDatabase_Impl',
                 'androidx.work.impl.WorkDatabase_Impl', 'androidx.work.WorkManagerInitializer', 'cn.shishu.study.MainActivity']:
    owner = ('L' + mapping.get(original, original).replace('.', '/') + ';').encode()
    entry = b'onCreate' if original == 'cn.shishu.study.MainActivity' else b'<init>'
    ctor = next(m for m in classes[owner] if m[0] == entry)
    for mutation in ['missing-class', 'missing-method', 'private', 'abstract', 'no-code']:
        altered = classes.copy()
        altered[owner] = classes[owner].copy()
        flags, code = altered[owner][ctor]
        if mutation == 'missing-class':
            del altered[owner]
        elif mutation == 'missing-method':
            del altered[owner][ctor]
        elif mutation == 'private':
            altered[owner][ctor] = (flags & ~0x5 | 2, code)
        elif mutation == 'abstract':
            altered[owner][ctor] = (flags | 0x400, code)
        else:
            altered[owner][ctor] = (flags, 0)
        try:
            verify(altered, mapping)
        except AssertionError:
            checked += 1
        else:
            raise AssertionError('Invalid startup entry accepted: ' + original + ' ' + mutation)
print(f'PASS {checked} negative startup signature guard cases; no APK modified or executed')
