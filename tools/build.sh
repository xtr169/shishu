#!/usr/bin/env bash
set -euo pipefail
TASK_ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$TASK_ROOT"
export GRADLE_USER_HOME="$TASK_ROOT/.gradle-home"
export ANDROID_USER_HOME="$TASK_ROOT/.toolchain/android-user"
if [[ -z "${JAVA_HOME:-}" && -d /usr/lib/jvm/java-17-openjdk-arm64 ]]; then export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-arm64; fi
if [[ ! -f .toolchain/debug.keystore || -L .toolchain/debug.keystore || -L .toolchain ]]; then
  echo '缺少预设的项目本地签名文件；停止，不生成或寻找替代身份。' >&2
  exit 1
fi
python3 tools/check_android_sdk.py
TASK_ARGS=()
TASK_GRADLE=./gradlew
if [[ "$(uname -m)" == "aarch64" ]]; then
  TASK_ARGS+=(-PuseMirror=true -Pandroid.aapt2FromMavenOverride=/usr/bin/aapt2 -Pandroid.disableJdkImageTransform=true)
  if [[ -x .toolchain/gradle-8.10.2/bin/gradle ]]; then TASK_GRADLE=.toolchain/gradle-8.10.2/bin/gradle; fi
fi
exec "$TASK_GRADLE" --no-daemon -Dorg.gradle.internal.http.connectionTimeout=15000 \
  -Dorg.gradle.internal.http.socketTimeout=30000 "${TASK_ARGS[@]}" "$@"
