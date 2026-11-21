#!/usr/bin/env bash
set -euo pipefail
TASK_ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$TASK_ROOT"
if [[ "${1:-}" != "--existing" ]]; then tools/build.sh :core:test --rerun :app:assembleDebug :app:lintDebug; fi
test -f app/build/outputs/apk/debug/app-debug.apk
python3 tools/check_preserved_artifacts.py
TASK_VERSION=$(python3 -c 'from tools.inspect_apk import VERSION; print(VERSION)')
TASK_DIST="dist/$TASK_VERSION"
TASK_NAME="MathStudyApp-$TASK_VERSION-debug.apk"
TASK_APK="$TASK_DIST/$TASK_NAME"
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
python3 tools/test_startup_guards.py "$TASK_APK"
python3 tools/test_knowledge_apk_guards.py "$TASK_APK"
python3 tools/check_preserved_artifacts.py --compare-signature "$TASK_APK"
python3 tools/check_background_architecture.py
python3 tools/check_capture_architecture.py
python3 tools/check_dialogue_architecture.py
python3 tools/check_mastery_architecture.py
python3 tools/check_knowledge_architecture.py
if [[ -f dist/0.1.0/MathStudyApp-debug.apk ]]; then
  python3 - "$TASK_APK" <<'PY'
import hashlib, subprocess, re, sys
from pathlib import Path
new = Path(sys.argv[1])
def certificate(path):
    text = subprocess.check_output(['apksigner', 'verify', '--print-certs', path], text=True)
    return re.search(r'Signer #1 certificate SHA-256 digest: ([a-f0-9]+)', text).group(1)
signer = certificate(new)
reports = []
for old in sorted(Path('dist').rglob('*.apk')):
    if old.parent == new.parent:
        continue
    assert certificate(old) == signer, 'Signature changed: cannot upgrade existing installation'
    checksum = Path(str(old) + '.sha256')
    if not checksum.exists() and old == Path('dist/MathStudyApp-debug.apk'):
        checksum = Path('dist/0.1.0/MathStudyApp-debug.apk.sha256')
    expected = checksum.read_text().split()[0]
    assert hashlib.sha256(old.read_bytes()).hexdigest() == expected, 'Preserved APK was changed'
    reports.append(f'{old}: original SHA256 unchanged; certificate matches {new.parent.name}')
(new.parent / 'upgrade-signature.txt').write_text('\n'.join(reports) + '\nCertificate SHA256: ' + signer + '\n')
print('Upgrade signing certificate and all preserved older APK hashes verified')
PY
fi
(cd "$TASK_DIST" && sha256sum "$TASK_NAME" > "$TASK_NAME.sha256")
cp docs/INSTALL.md "$TASK_DIST/INSTALL.md"
python3 tools/check_privacy.py "$TASK_APK"
python3 tools/record_build_info.py --variant debug
cat "$TASK_APK.sha256"
