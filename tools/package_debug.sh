#!/usr/bin/env bash
set -euo pipefail
TASK_ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$TASK_ROOT"
if [[ "${1:-}" != "--existing" ]]; then tools/build.sh :core:test --rerun :app:assembleDebug :app:lintDebug; fi
test -f app/build/outputs/apk/debug/app-debug.apk
python3 tools/check_preserved_artifacts.py
TASK_DIST=dist/0.6.0
TASK_APK="$TASK_DIST/MathStudyApp-0.6.0-debug.apk"
mkdir -p "$TASK_DIST"
if [[ -f "$TASK_APK" ]] && ! cmp -s app/build/outputs/apk/debug/app-debug.apk "$TASK_APK"; then
  echo 'Refusing to overwrite an existing versioned APK; preserve it and use a new version/path.' >&2
  exit 1
fi
cp app/build/outputs/apk/debug/app-debug.apk "$TASK_APK"
apksigner verify --verbose --print-certs "$TASK_APK" > "$TASK_DIST/signature.txt"
zipalign -c 4 "$TASK_APK"
python3 tools/inspect_apk.py "$TASK_APK"
python3 tools/check_startup_apk.py "$TASK_APK" --output "$TASK_DIST/debug-startup-audit.json"
python3 tools/check_preserved_artifacts.py --compare-signature "$TASK_APK"
python3 tools/check_background_architecture.py
python3 tools/check_capture_architecture.py
python3 tools/check_dialogue_architecture.py
python3 tools/check_mastery_architecture.py
python3 tools/check_knowledge_architecture.py
if [[ -f dist/0.1.0/MathStudyApp-debug.apk ]]; then
  python3 - <<'PY'
import subprocess, re
from pathlib import Path
new = 'dist/0.6.0/MathStudyApp-0.6.0-debug.apk'
def certificate(path):
    text = subprocess.check_output(['apksigner', 'verify', '--print-certs', path], text=True)
    return re.search(r'Signer #1 certificate SHA-256 digest: ([a-f0-9]+)', text).group(1)
import hashlib
reports = []
for old in [str(p) for p in sorted(Path('dist').rglob('*.apk')) if '0.6.0' not in p.parts]:
    if not Path(old).exists():
        continue
    assert certificate(old) == certificate(new), 'Signature changed: cannot upgrade existing installation'
    checksum = Path(old + '.sha256')
    if not checksum.exists() and old == 'dist/MathStudyApp-debug.apk':
        checksum = Path('dist/0.1.0/MathStudyApp-debug.apk.sha256')
    expected = checksum.read_text().split()[0]
    assert hashlib.sha256(Path(old).read_bytes()).hexdigest() == expected, 'Preserved APK was changed'
    reports.append(old + ': original SHA256 unchanged; certificate matches 0.6.0')
Path('dist/0.6.0/upgrade-signature.txt').write_text('\n'.join(reports) + '\nCertificate SHA256: ' + certificate(new) + '\n')
print('Upgrade signing certificate and all preserved older APK hashes verified')
PY
fi
(cd "$TASK_DIST" && sha256sum MathStudyApp-0.6.0-debug.apk > MathStudyApp-0.6.0-debug.apk.sha256)
cp docs/INSTALL.md "$TASK_DIST/INSTALL.md"
python3 tools/check_privacy.py "$TASK_APK"
cat "$TASK_APK.sha256"
