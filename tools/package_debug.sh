#!/usr/bin/env bash
set -euo pipefail
TASK_ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$TASK_ROOT"
if [[ "${1:-}" != "--existing" ]]; then tools/build.sh :core:test :app:assembleDebug :app:lintDebug; fi
test -f app/build/outputs/apk/debug/app-debug.apk
mkdir -p dist
cp app/build/outputs/apk/debug/app-debug.apk dist/MathStudyApp-debug.apk
apksigner verify --verbose --print-certs dist/MathStudyApp-debug.apk > dist/signature.txt
zipalign -c 4 dist/MathStudyApp-debug.apk
python3 tools/inspect_apk.py dist/MathStudyApp-debug.apk
(cd dist && sha256sum MathStudyApp-debug.apk > MathStudyApp-debug.apk.sha256)
cat > dist/INSTALL.md <<'EOF'
# 拾数 0.1.0 debug 安装

- Android 8.0 / API26 及以上；包名 cn.shishu.study。
- 先核对同目录 MathStudyApp-debug.apk.sha256，然后复制 APK 到设备，由系统安装器安装。
- 可选：在有 adb 的电脑执行 `adb install -r MathStudyApp-debug.apk`。本项目没有执行安装。
- 首次运行没有样例学习数据。可先离线收题，再到设置配置自己的 HTTPS 提供商和 API Key。
- 更新需使用同一 debug 签名。卸载会删除本地资料；先在设置中导出完整备份。
- 本 APK 已构建、校验签名与包结构，但没有真机/模拟器验收。详见 docs/TEST_REPORT.md。
EOF
cat dist/MathStudyApp-debug.apk.sha256
