#!/usr/bin/env bash
set -euo pipefail
TASK_ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$TASK_ROOT"
export GRADLE_USER_HOME="$TASK_ROOT/.gradle-home"
export ANDROID_USER_HOME="$TASK_ROOT/.toolchain/android-user"
if [[ -z "${JAVA_HOME:-}" && -d /usr/lib/jvm/java-17-openjdk-arm64 ]]; then export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-arm64; fi
mkdir -p .orchestration dist .toolchain
python3 tools/check_android_sdk.py
TASK_ARGS=()
TASK_GRADLE=./gradlew
if [[ "$(uname -m)" == "aarch64" ]]; then
  TASK_ARGS+=(-PuseMirror=true -Pandroid.aapt2FromMavenOverride=/usr/bin/aapt2 -Pandroid.disableJdkImageTransform=true)
  if [[ -x .toolchain/gradle-8.10.2/bin/gradle ]]; then TASK_GRADLE=.toolchain/gradle-8.10.2/bin/gradle; fi
fi
if [[ ! -f .toolchain/debug.keystore ]]; then
  keytool -genkeypair -keystore .toolchain/debug.keystore -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 -dname 'CN=Shishu Debug,O=Local,C=CN'
fi
"$TASK_GRADLE" --no-daemon -Dorg.gradle.internal.http.connectionTimeout=15000 \
  -Dorg.gradle.internal.http.socketTimeout=30000 "${TASK_ARGS[@]}" "${@:1}"
