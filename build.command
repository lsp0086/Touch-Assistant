#!/bin/bash
# Touch Assistant —— 一键 release 构建
#
#   ./build.command            清理 → 编译 release → 导出 dist/ → 再清理
#   ./build.command --install  同上，并在结束时把包装到已连接的设备
#   ./build.command --keep     跳过最后的清理（方便连续调试）
#
# 说明：
#  - release 签名用的 keystore/release.jks 只生成一次，之后一直复用；删掉它会导致新包无法覆盖安装旧包。
#  - 导出物在 dist/，文件名带版本号与时间，附 md5 便于核对。
set -euo pipefail

cd "$(dirname "$0")"

INSTALL=0
KEEP=0
for arg in "$@"; do
  case "$arg" in
    --install) INSTALL=1 ;;
    --keep) KEEP=1 ;;
    -h|--help)
      sed -n '2,12p' "$0"
      exit 0
      ;;
    *)
      echo "未知参数: $arg"
      exit 1
      ;;
  esac
done

# ---------- 1. 找 JDK 17 ----------
if [ -z "${JAVA_HOME:-}" ] || ! "$JAVA_HOME/bin/java" -version >/dev/null 2>&1; then
  for candidate in \
    "$HOME/Library/Java/JavaVirtualMachines"/*/Contents/Home \
    "/Library/Java/JavaVirtualMachines"/*/Contents/Home \
    "/Applications/Android Studio.app/Contents/jbr/Contents/Home"; do
    if [ -x "$candidate/bin/java" ]; then
      JAVA_HOME="$candidate"
      break
    fi
  done
fi
if [ -z "${JAVA_HOME:-}" ] || ! "$JAVA_HOME/bin/java" -version >/dev/null 2>&1; then
  echo "找不到可用的 JDK。请安装 JDK 17，或用 JAVA_HOME 指定。"
  exit 1
fi
export JAVA_HOME
echo "JDK: $("$JAVA_HOME/bin/java" -version 2>&1 | head -1)"

# ---------- 2. release keystore（只生成一次，之后指纹必须一致） ----------
mkdir -p keystore
FP_FILE="keystore/FINGERPRINT.txt"
if [ ! -f keystore/release.jks ]; then
  echo "生成 release 签名（首次构建）…"
  "$JAVA_HOME/bin/keytool" -genkeypair -v \
    -keystore keystore/release.jks \
    -storetype PKCS12 \
    -alias touchassistant \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass touchassistant -keypass touchassistant \
    -dname "CN=Touch Assistant, OU=local, O=local, L=Shanghai, S=Shanghai, C=CN" >/dev/null
fi

# 指纹：keystore/FINGERPRINT.txt 里存的就是"固定 key"，每次构建都核对一遍，
# 对不上说明拿错了 keystore（这样装在别的设备上也不会悄悄换签名）
CERT_SHA=$("$JAVA_HOME/bin/keytool" -list -v -keystore keystore/release.jks \
  -storepass touchassistant -alias touchassistant 2>/dev/null | \
  grep -m1 "SHA256:" | sed 's/.*SHA256: *//')
if [ -z "$CERT_SHA" ]; then
  echo "无法读取 keystore/release.jks 的证书（密码/别名不对？）"
  exit 1
fi
if [ -f "$FP_FILE" ]; then
  if [ "$(cat "$FP_FILE")" != "$CERT_SHA" ]; then
    echo "签名指纹和 keystore/FINGERPRINT.txt 不一致："
    echo "  当前 keystore: $CERT_SHA"
    echo "  记录在案的:    $(cat "$FP_FILE")"
    echo "换过 keystore 就会导致覆盖安装失败，请用原来那份，或删掉 FINGERPRINT.txt 重新固定。"
    exit 1
  fi
else
  echo "$CERT_SHA" > "$FP_FILE"
fi
echo "固定签名 SHA-256: $CERT_SHA"

# ---------- 3. 清理 → 编译 ----------
echo "== 清理 =="
./gradlew --no-daemon clean

echo "== 编译 release =="
./gradlew --no-daemon :app:assembleRelease

APK="app/build/outputs/apk/release/app-release.apk"
if [ ! -f "$APK" ]; then
  echo "构建失败：找不到 $APK"
  exit 1
fi

# ---------- 4. 导出 ----------
VERSION=$(grep -m1 'versionName' app/build.gradle.kts | sed -E 's/.*"([^"]+)".*/\1/')
STAMP=$(date +%Y%m%d-%H%M)
mkdir -p dist
OUT="dist/TouchAssistant-v${VERSION}-${STAMP}.apk"
cp "$APK" "$OUT"
(cd dist && md5 -q "$(basename "$OUT")" > "$(basename "$OUT").md5" 2>/dev/null || md5sum "$(basename "$OUT")" | awk '{print $1}' > "$(basename "$OUT").md5")

echo "== 导出 =="
ls -lh "$OUT"
echo "md5: $(cat "$OUT.md5")"
echo "-- APK 签名 --"
"$JAVA_HOME/bin/keytool" -printcert -jarfile "$OUT" 2>/dev/null | grep -E "Owner|SHA256" | head -2 || true

# ---------- 5. 可选安装 ----------
if [ "$INSTALL" = "1" ]; then
  ADB="$HOME/Library/Android/sdk/platform-tools/adb"
  if [ -x "$ADB" ] && "$ADB" get-state >/dev/null 2>&1; then
    echo "== 安装到设备 =="
    if ! "$ADB" install -r "$OUT"; then
      echo "覆盖安装失败，可能是旧包签名不同；卸载后重装（设置会丢）"
      "$ADB" uninstall com.local.touchassistant >/dev/null 2>&1 || true
      "$ADB" install -r "$OUT"
    fi
  else
    echo "没有已连接设备，跳过安装"
  fi
fi

# ---------- 6. 再清理 ----------
if [ "$KEEP" = "0" ]; then
  echo "== 清理中间产物 =="
  ./gradlew --no-daemon clean
  rm -rf build app/build
fi

echo "完成：$OUT"
