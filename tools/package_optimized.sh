#!/usr/bin/env bash
set -euo pipefail
TASK_ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$TASK_ROOT"
if [[ "${1:-}" != "--existing" ]]; then tools/build.sh :core:test --rerun :app:assembleOptimized :app:lintOptimized; fi
TASK_VERSION=$(python3 -c 'from tools.inspect_apk import VERSION; print(VERSION)')
TASK_DIST="dist/$TASK_VERSION"
TASK_NAME="MathStudyApp-$TASK_VERSION-optimized-local.apk"
TASK_APK="$TASK_DIST/$TASK_NAME"
test -f app/build/outputs/apk/optimized/app-optimized.apk
test -f "$TASK_DIST/MathStudyApp-$TASK_VERSION-debug.apk"
python3 tools/check_preserved_artifacts.py
mkdir -p "$TASK_DIST"
if [[ -f "$TASK_APK" ]] && ! cmp -s app/build/outputs/apk/optimized/app-optimized.apk "$TASK_APK"; then
  echo 'Refusing to overwrite an existing versioned APK; preserve it and use a new version/path.' >&2
  exit 1
fi
cp app/build/outputs/apk/optimized/app-optimized.apk "$TASK_APK"
apksigner verify --verbose --print-certs "$TASK_APK" > "$TASK_DIST/signature-optimized.txt"
zipalign -c 4 "$TASK_APK"
python3 tools/inspect_apk.py "$TASK_APK" --variant optimized
python3 tools/test_apk_guards.py "$TASK_APK"
python3 tools/test_knowledge_apk_guards.py "$TASK_APK"
python3 tools/check_startup_apk.py "$TASK_APK" --mapping app/build/outputs/mapping/optimized/mapping.txt --output "$TASK_DIST/optimized-startup-audit.json"
python3 tools/test_startup_guards.py "$TASK_APK" app/build/outputs/mapping/optimized/mapping.txt
python3 tools/check_preserved_artifacts.py --compare-signature "$TASK_APK"
python3 tools/check_capture_architecture.py
python3 tools/check_dialogue_architecture.py
python3 tools/check_mastery_architecture.py
python3 tools/check_knowledge_architecture.py
python3 tools/check_background_architecture.py
python3 tools/check_privacy.py "$TASK_APK"
python3 - <<'PY'
import hashlib
from pathlib import Path
import re
import subprocess
from tools.inspect_apk import CODE, VERSION

root = Path('dist') / VERSION
def certificate(path):
    text = subprocess.check_output(['apksigner', 'verify', '--print-certs', str(path)], text=True)
    return re.search(r'Signer #1 certificate SHA-256 digest: ([a-f0-9]+)', text).group(1)
debug = root / f'MathStudyApp-{VERSION}-debug.apk'
optimized = root / f'MathStudyApp-{VERSION}-optimized-local.apk'
assert certificate(debug) == certificate(optimized), 'Debug/optimized signatures differ'
expected = Path(str(debug) + '.sha256').read_text().split()[0]
assert hashlib.sha256(debug.read_bytes()).hexdigest() == expected, 'Packaged debug was changed'
config = Path('app/build/outputs/mapping/optimized/configuration.txt').read_text().splitlines()
assert '-dontoptimize' in config and '-dontobfuscate' in config and '-dontshrink' not in config
assert Path('app/build/outputs/mapping/optimized/usage.txt').stat().st_size > 0, 'No shrinking report'
assert optimized.stat().st_size < debug.stat().st_size, 'Unexpected unshrunk candidate'
(root / 'optimized-comparison.txt').write_text(
    f'{VERSION}/code{CODE}; cn.shishu.study; same certificate as packaged debug.\n'
    'CONSERVATIVE COMPATIBILITY CANDIDATE - DEBUG REMAINS THE DEFAULT.\n'
    'User reports 0.3.0 optimized crashes immediately at startup while debug works. Cause unresolved.\n'
    f'{VERSION} has NOT been device retested; build/DEX checks do NOT prove that crash is fixed.\n'
    'Official SDK34 library model. R8 code/resource shrinking ON; code optimization and obfuscation OFF.\n'
    'Containment only: no device confirmation that this addresses the reported startup crash.\n'
    'Non-debuggable; profileable shell. Local testing signature, not production release.\n'
    'APK/DEX/mapping verified; Room/serialization/WorkManager device smoke test NOT performed.\n'
    'Certificate SHA256: ' + certificate(optimized) + '\n')
(root / 'OPTIMIZED-DO-NOT-RECOMMEND.txt').write_text(
    '保守兼容候选，暂停推荐，默认使用debug。0.3.0优化包启动即崩溃的设备根因仍未确认。\n'
    '已修正SDK库模型；保留R8代码/资源裁剪，停用代码重写与名称混淆作为规避。\n'
    '没有设备复测；构建、JVM或DEX检查通过不代表手机启动崩溃已修复，请勿反复试装旧故障包。\n')
print('Signature equality verified; optimized retained for diagnostics only, NOT recommended for use')
PY
(cd "$TASK_DIST" && sha256sum "$TASK_NAME" > "$TASK_NAME.sha256")
cp docs/INSTALL.md "$TASK_DIST/INSTALL.md"
python3 tools/record_build_info.py --variant optimized
cat "$TASK_APK.sha256"
