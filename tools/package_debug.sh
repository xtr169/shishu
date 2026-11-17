#!/usr/bin/env bash
set -euo pipefail
TASK_ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$TASK_ROOT"
if [[ "${1:-}" != "--existing" ]]; then tools/build.sh :core:test :app:assembleDebug :app:lintDebug; fi
test -f app/build/outputs/apk/debug/app-debug.apk
TASK_DIST=dist/0.2.0
TASK_APK="$TASK_DIST/MathStudyApp-0.2.0-debug.apk"
mkdir -p "$TASK_DIST"
cp app/build/outputs/apk/debug/app-debug.apk "$TASK_APK"
apksigner verify --verbose --print-certs "$TASK_APK" > "$TASK_DIST/signature.txt"
zipalign -c 4 "$TASK_APK"
python3 tools/inspect_apk.py "$TASK_APK"
python3 tools/check_background_architecture.py
if [[ -f dist/0.1.0/MathStudyApp-debug.apk ]]; then
  python3 - <<'PY'
import subprocess, re
from pathlib import Path
old = 'dist/0.1.0/MathStudyApp-debug.apk'
new = 'dist/0.2.0/MathStudyApp-0.2.0-debug.apk'
def certificate(path):
    text = subprocess.check_output(['apksigner', 'verify', '--print-certs', path], text=True)
    return re.search(r'Signer #1 certificate SHA-256 digest: ([a-f0-9]+)', text).group(1)
assert certificate(old) == certificate(new), 'Signature changed: cannot upgrade existing installation'
Path('dist/0.2.0/upgrade-signature.txt').write_text('0.1.0 and 0.2.0 signer certificate SHA256 match: ' + certificate(new) + '\n')
print('Upgrade signing certificate matches preserved 0.1.0 APK')
PY
fi
(cd "$TASK_DIST" && sha256sum MathStudyApp-0.2.0-debug.apk > MathStudyApp-0.2.0-debug.apk.sha256)
cat > "$TASK_DIST/INSTALL.md" <<'DOC'
# 拾数 0.2.0 debug 升级安装

- Android 8.0/API26 及以上；cn.shishu.study；versionCode 2。旧版保留在 dist/0.1.0。
- 核对 MathStudyApp-0.2.0-debug.apk.sha256。使用系统安装器直接覆盖安装，不卸载、不清除数据。
- 可选：用户自行在有 adb 的电脑执行 `adb install -r MathStudyApp-0.2.0-debug.apk`。开发期间未连接或操作手机。
- 本次已比较0.1.0与0.2.0签名证书一致。正常覆盖更新保留应用目录和 Keystore；数据库有明确1→2迁移。实际设备升级仍未验。
- 升级前建议自行导出备份。若系统提示签名不同或不允许更新，请保留现有应用并核查签名；不要靠卸载解决。
- 自动分析默认关闭，在设置明确选择后，新资料/补充过程/校正会自动排队并产生接口用量。
- 后台任务页可查看、暂停、重试和取消，亦可允许处理通知。强行停止/省电限制不能保证继续运行；再次打开会核查未完成任务，已取消任务不复活。
- 程序与模型复核不是数学正确性保证。未做真机/模拟器/运行截图验收，见 docs/ITERATION_02_REPORT.md。
DOC
cat "$TASK_APK.sha256"
