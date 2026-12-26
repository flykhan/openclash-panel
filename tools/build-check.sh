#!/usr/bin/env bash
# 构建验证脚本 —— 三判据，缺一不可
#
# 为什么需要它（踩过的坑）：
#   1. `./gradlew ... | grep | head` 的退出码是 head 的，不是 gradle 的 → 假绿
#   2. 并发构建会互踩：另一个 agent 的 clean 会删掉你刚构建的产物 → 「构建成功但 APK 不在」
#   3. 只看 `BUILD SUCCESSFUL` 字样不算数，必须确认产物存在
#
# 用法：
#   bash tools/build-check.sh              # debug 构建
#   bash tools/build-check.sh release      # release 构建
set -u

MODE="${1:-debug}"
TASK="assembleDebug"
APK="app/build/outputs/apk/debug/app-debug.apk"
if [ "$MODE" = "release" ]; then
  TASK="assembleRelease"
  APK="app/build/outputs/apk/release/app-release.apk"
fi

cd "$(dirname "$0")/.." || exit 1

# ---- 前置：确认没有人在构建 ----
# 注意 pgrep 会自匹配（命令行本身含 "gradle-wrapper.jar"），必须过滤掉 bash -c
count_builds() {
  pgrep -af "gradle-wrapper.jar" 2>/dev/null | grep -v "bash -c" | grep -v "build-check.sh" | wc -l
}

WAITED=0
while [ "$(count_builds)" -gt 0 ]; do
  if [ "$WAITED" -eq 0 ]; then
    echo "⚠️  检测到其他 gradle 构建在跑，等待它结束..."
  fi
  sleep 3
  WAITED=$((WAITED + 3))
  if [ "$WAITED" -ge 300 ]; then
    echo "❌ 等了 5 分钟还没人让出，放弃"
    exit 2
  fi
done

# ---- 环境 ----
export JAVA_HOME="${JAVA_HOME:-/home/lsl/.jdks/jdk-21.0.13+9}"
export PATH="$JAVA_HOME/bin:$PATH"
# SDK 路径以 local.properties 为准（环境变量可能指向已被迁移/清空的旧路径）
if [ -f local.properties ]; then
  SDK_FROM_PROP=$(grep '^sdk.dir=' local.properties 2>/dev/null | head -1 | cut -d= -f2-)
  if [ -n "$SDK_FROM_PROP" ] && [ -d "$SDK_FROM_PROP/platforms" ]; then
    export ANDROID_HOME="$SDK_FROM_PROP"
  fi
fi

if [ ! -d "$ANDROID_HOME/platforms" ]; then
  echo "❌ Android SDK 不完整（缺 platforms 目录）：$ANDROID_HOME"
  echo "   恢复：\$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager 'platform-tools' 'platforms;android-37.0' 'build-tools;36.0.0'"
  exit 3
fi

# ---- 构建 ----
LOG="/tmp/build-check.log"
echo "=== 构建 $MODE（clean + no-build-cache）==="
./gradlew clean "$TASK" --no-daemon --no-build-cache --console=plain > "$LOG" 2>&1
EXIT=$?

# ---- 判据 1：退出码 ----
echo "判据1 退出码: $EXIT"
if [ "$EXIT" -ne 0 ]; then
  echo "--- 构建日志尾部 ---"
  tail -30 "$LOG"
  exit 1
fi

# ---- 判据 2：产物存在 ----
if [ ! -f "$APK" ]; then
  echo "判据2 产物: ❌ 不存在（$APK）"
  echo "--- 构建日志尾部 ---"
  tail -30 "$LOG"
  exit 1
fi
echo "判据2 产物: $(ls -lh "$APK" | awk '{print $5}')  md5=$(md5sum "$APK" | cut -c1-16) ✅"

# ---- 判据 3：dex 里能搜到关键符号（抽查，可选）----
if [ "$MODE" = "debug" ]; then
  DEXDUMP=$(ls "$ANDROID_HOME"/build-tools/*/dexdump 2>/dev/null | tail -1)
  if [ -n "$DEXDUMP" ]; then
    TMP=$(mktemp -d)
    unzip -o -q "$APK" "classes*.dex" -d "$TMP" 2>/dev/null
    FOUND=0
    for f in "$TMP"/classes*.dex; do
      if "$DEXDUMP" -f "$f" 2>/dev/null | grep -q "Landroidx/startup/R\$string"; then
        FOUND=1
        break
      fi
    done
    rm -rf "$TMP"
    if [ "$FOUND" -eq 1 ]; then
      echo "判据3 R 类打包: ✅ androidx/startup/R\$string 在 dex 里"
    else
      echo "判据3 R 类打包: ❌ 缺失（症状：启动即 NoClassDefFoundError）"
      exit 1
    fi
  fi
fi

echo
echo "✅ 构建通过（$MODE）"

# ---------------------------------------------------------------------------
# 已知构建坑（2026-12-26 实测）
#
# 症状：compileDebugUnitTestKotlin 报 Unresolved reference，且【三个测试文件同时报】
#   （GroupPickerTest + ConfigCipherTest + RouterProberTest 一起报几十上百处）
# 根因：测试编译的 classpath 指向
#   app/build/intermediates/runtime_app_classes_jar/debug/bundleDebugClassesToRuntimeJar/classes.jar
#   并发构建时 clean 会把别人刚写的 jar 删掉/覆盖，jar 里只剩 R 类没有 app 类，
#   于是所有测试都找不到 main 里的类。
# 判据：单个测试文件报错 = 代码问题；三个文件同时报错 = 构建并发问题。
# 处理：等并发构建结束，重跑一次即可（实测连跑 3 次都 0 错误）。
# 预防：不要用 `clean` + 多任务同一条命令（`clean assembleDebug testDebugUnitTest`），
#       分开跑。
# ---------------------------------------------------------------------------
