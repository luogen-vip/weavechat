#!/bin/bash
# 构建入口：先让残留守护进程体面退出（不删锁文件，避免锁文件被写坏）
set -u
cd "$(dirname "$0")"
export JAVA_HOME=/home/user/work/toolchain/jdk17
export ANDROID_HOME=/home/user/android-sdk
export GRADLE_USER_HOME=${GRADLE_USER_HOME:-/home/user/.gradle}
export PATH=$JAVA_HOME/bin:$PATH

pkill -f GradleDaemon >/dev/null 2>&1
for i in $(seq 1 40); do
  if ! fuser "$GRADLE_USER_HOME/caches/journal-1/journal-1.lock" >/dev/null 2>&1; then
    break
  fi
  sleep 1
done

exec timeout 1200 ./gradlew "$@" --no-daemon
