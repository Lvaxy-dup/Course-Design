#!/usr/bin/env bash
# 本机（macOS）构建脚本。
#
# 系统默认 JDK 是 26，Gradle 8.11.1 的 Kotlin 只能解析到 JDK 24 的版本号，
# 所以这里显式用 .jdks 下的 Temurin 21。
set -euo pipefail
cd "$(dirname "$0")"

JDK="${COURSETABLE_JDK:-${JAVA_HOME:-}}"
if [ ! -x "$JDK/bin/java" ]; then
  echo "找不到 JDK：$JDK"
  echo "请设置 COURSETABLE_JDK 环境变量，或安装 JDK 17~24 后重试。"
  exit 1
fi

export JAVA_HOME="$JDK"
# 复用工作区里已经下好的 Gradle 依赖缓存，避免每个项目重复下载一份。
export GRADLE_USER_HOME="${GRADLE_USER_HOME:-$HOME/.gradle}"

GRADLE_BIN="${GRADLE_BIN:-$PWD/gradlew}"
if [ ! -x "$GRADLE_BIN" ]; then
  GRADLE_BIN="$PWD/gradlew"
fi

exec "$GRADLE_BIN" "$@"
