#!/usr/bin/env python3
"""Run synthetic production reader geometry, ink and mounted-card checks offline."""
import os
from pathlib import Path
import subprocess
import tempfile
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parent.parent


def main():
    parent = Path(os.environ.get('SHISHU_VERIFY_WORK', ROOT / 'build/inline-reader')).resolve()
    if parent.is_relative_to(ROOT / 'dist'):
        raise SystemExit('Refusing to use a delivery directory')
    parent.mkdir(parents=True, exist_ok=True)
    work = Path(tempfile.mkdtemp(dir=parent, prefix='inline-'))
    log = work / 'verification.log'
    with log.open('xb') as output:
        status = subprocess.run([ROOT / 'tools/build.sh', '--offline', '--max-workers=1', ':core:verifyInlineReader',
                                 ':app:testDebugUnitTest', '--rerun'], cwd=ROOT, stdout=output, stderr=subprocess.STDOUT)
    lines = [line for line in log.read_text().splitlines() if line.startswith('INLINE ')]
    for line in lines:
        print(line)
    if status.returncode or len(lines) != 3 or not all('terminal=true next=true hot=true rejected=4' in line for line in lines[:2]) or 'fallback=local' not in lines[2]:
        raise SystemExit(f'Inline verification failed; see {log}')
    reports = ROOT / 'app/build/test-results/testDebugUnitTest'
    for suite, minimum in [('LongReaderCardTest', 1), ('RenderStabilityCardTest', 3), ('I13InlineCardTest', 5)]:
        result = ET.parse(reports / f'TEST-cn.shishu.study.ui.{suite}.xml').getroot()
        if len(result.findall('testcase')) < minimum or any(int(result.attrib[field]) for field in ('skipped', 'failures', 'errors')):
            raise SystemExit(f'Incomplete mounted-card evidence: {suite}')
    print('PASS: production Kotlin geometry + offline AWT pixels and Debug Compose JVM tests; not Android device evidence')


if __name__ == '__main__':
    main()
