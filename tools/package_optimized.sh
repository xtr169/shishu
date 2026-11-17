#!/usr/bin/env bash
set -euo pipefail
TASK_ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$TASK_ROOT"
if [[ "${1:-}" != "--existing" ]]; then tools/build.sh :core:test :app:assembleOptimized :app:lintOptimized; fi
TASK_DIST=dist/0.4.0
TASK_APK="$TASK_DIST/MathStudyApp-0.4.0-optimized-local.apk"
test -f app/build/outputs/apk/optimized/app-optimized.apk
test -f "$TASK_DIST/MathStudyApp-0.4.0-debug.apk"
mkdir -p "$TASK_DIST"
cp app/build/outputs/apk/optimized/app-optimized.apk "$TASK_APK"
apksigner verify --verbose --print-certs "$TASK_APK" > "$TASK_DIST/signature-optimized.txt"
zipalign -c 4 "$TASK_APK"
python3 tools/inspect_apk.py "$TASK_APK" --variant optimized
python3 tools/test_apk_guards.py "$TASK_APK"
python3 tools/check_capture_architecture.py
python3 tools/check_dialogue_architecture.py
python3 tools/check_background_architecture.py
python3 tools/check_privacy.py "$TASK_APK"
python3 - <<'PY'
import gzip
import hashlib
from pathlib import Path
import re
import shutil
import subprocess

root = Path('dist/0.4.0')
def certificate(path):
    text = subprocess.check_output(['apksigner', 'verify', '--print-certs', str(path)], text=True)
    return re.search(r'Signer #1 certificate SHA-256 digest: ([a-f0-9]+)', text).group(1)
debug = root / 'MathStudyApp-0.4.0-debug.apk'
optimized = root / 'MathStudyApp-0.4.0-optimized-local.apk'
assert certificate(debug) == certificate(optimized), 'Debug/optimized signatures differ'
expected = Path(str(debug) + '.sha256').read_text().split()[0]
assert hashlib.sha256(debug.read_bytes()).hexdigest() == expected, 'Packaged debug was changed'
with Path('app/build/outputs/mapping/optimized/mapping.txt').open('rb') as source:
    with gzip.open(root / 'optimized-mapping.txt.gz', 'wb') as target:
        shutil.copyfileobj(source, target)
(root / 'optimized-comparison.txt').write_text(
    '0.4.0/code5; cn.shishu.study; same certificate as packaged debug.\n'
    'DIAGNOSTIC ONLY - NOT RECOMMENDED FOR INSTALLATION OR USE.\n'
    'User reports 0.3.0 optimized crashes immediately at startup while debug works. Cause unresolved.\n'
    '0.4.0 has NOT been device retested; build/DEX checks do NOT prove that crash is fixed.\n'
    'Non-debuggable; profileable shell; R8/resource shrinking. Local testing signature, not production release.\n'
    'APK/DEX/mapping verified; Room/serialization/WorkManager device smoke test NOT performed.\n'
    'Certificate SHA256: ' + certificate(optimized) + '\n')
(root / 'OPTIMIZED-DO-NOT-RECOMMEND.txt').write_text(
    '仅诊断保留，暂停推荐安装或使用。用户报告0.3.0优化包启动即崩溃、debug正常；根因未明。\n'
    '0.4.0未进行设备复测，本轮未修复此故障。构建和DEX检查通过不代表崩溃已修复。\n')
print('Signature equality verified; optimized retained for diagnostics only, NOT recommended for use')
PY
(cd "$TASK_DIST" && sha256sum MathStudyApp-0.4.0-optimized-local.apk > MathStudyApp-0.4.0-optimized-local.apk.sha256)
cp docs/INSTALL.md "$TASK_DIST/INSTALL.md"
cat "$TASK_APK.sha256"
