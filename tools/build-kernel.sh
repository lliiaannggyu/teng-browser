#!/usr/bin/env bash
# 打「内核包」：一个只含 Gecko 原生库的 split APK。
#
# 用法：tools/build-kernel.sh [abi] [versionCode] [versionName]
#   默认 armeabi-v7a / 1 / 1.0，必须与 app/build.gradle.kts 里的版本一致。
#
# 产物：app/build/outputs/kernel/kernel.apk（约 60MB，安装后解出 134MB 的 .so）
set -euo pipefail

cd "$(dirname "$0")/.."

ABI="${1:-armeabi-v7a}"
VER_CODE="${2:-1}"
VER_NAME="${3:-1.0}"
# 包名必须与主包一致（用 -PappIdSuffix 出测试版时要同步传 PKG_NAME）
PKG_NAME="${PKG_NAME:-com.tengwear.browser}"

SDK="${ANDROID_SDK_ROOT:-/d/sdk}"
BT="${ANDROID_BUILD_TOOLS:-$SDK/build-tools/34.0.0}"
PLATFORM="${ANDROID_PLATFORM_JAR:-$SDK/platforms/android-34/android.jar}"
GRADLE_HOME="${GRADLE_USER_HOME:-/d/zcode-sdk/gradle-home}"

# 签名必须与主包一致，否则 split 装不进应用：优先读根目录 keystore.properties，
# 没有才退回 debug 密钥（对应 assembleDebug）。
KS="$HOME/.android/debug.keystore"
KS_ALIAS="androiddebugkey"
KS_PASS="android"
KS_KEYPASS="android"
if [ -f keystore.properties ]; then
  kp() { grep -E "^$1[[:space:]]*=" keystore.properties 2>/dev/null | head -1 | sed -E "s/^[^=]*=[[:space:]]*//" | tr -d '\r'; }
  _f="$(kp storeFile)"
  if [ -n "$_f" ]; then
    case "$_f" in
      [A-Za-z]:[\\/]*) KS="$_f" ;;                 # Windows 绝对路径 D:/xxx 或 D:\xxx
      /*)              KS="$_f" ;;                 # MSYS 绝对路径 /d/xxx
      *)               KS="$PWD/app/$_f" ;;
    esac
    # 统一转成 MSYS 路径：直接把 D:/a/b 传给 java 时，MSYS 会按“路径列表”拆成 D;/a/b 弄坏
    KS="$(cygpath -u "$KS" 2>/dev/null || printf '%s' "$KS")"
    KS_ALIAS="$(kp keyAlias)"
    KS_PASS="$(kp storePassword)"
    KS_KEYPASS="$(kp keyPassword)"
    [ -n "$KS_KEYPASS" ] || KS_KEYPASS="$KS_PASS"
    echo "使用 keystore.properties 里的发布密钥: $KS ($KS_ALIAS)"
  fi
fi

# apksigner.bat 依赖 JAVA_HOME；环境里若指向已删除的 JDK 就退回本机可用的那个
if [ ! -x "${JAVA_HOME:-}/bin/java.exe" ] && [ ! -x "${JAVA_HOME:-}/bin/java" ]; then
  JAVA_HOME="/c/Program Files/Eclipse Adoptium/jdk-17.0.18.8-hotspot"
fi
export JAVA_HOME
PY="$(command -v python || command -v python3)"

AAR="$(find "$GRADLE_HOME/caches/modules-2/files-2.1/org.mozilla.geckoview/geckoview-$ABI" \
        -name "*$ABI*.aar" 2>/dev/null | sort | tail -1)"
if [ -z "$AAR" ]; then
  echo "找不到 geckoview-$ABI 的 aar，请先跑一次 ./gradlew assembleDebug -Pabi=$ABI" >&2
  exit 1
fi
echo "aar: $AAR"

WORK=build/kernel
rm -rf "$WORK"
mkdir -p "$WORK/stage" "$WORK/aar"

unzip -o -q "$AAR" "jni/$ABI/*.so" -d "$WORK/aar"
if ! ls "$WORK/aar/jni/$ABI/"*.so >/dev/null 2>&1; then
  echo "aar 里没有 jni/$ABI 的原生库" >&2
  exit 1
fi

# Gecko 的资源包（omni.ja）也搬进内核包：主包不再带这 15MB。
# 运行时由 -greomni 指向 split 路径读取，见 MainActivity.initGecko。
unzip -o -q "$AAR" "assets/omni.ja" -d "$WORK/aar"
OMNI="$WORK/aar/assets/omni.ja"
if [ ! -f "$OMNI" ]; then
  echo "aar 里没有 assets/omni.ja" >&2
  exit 1
fi

cat > "$WORK/stage/AndroidManifest.xml" <<EOF
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:dist="http://schemas.android.com/apk/distribution"
    package="$PKG_NAME"
    split="kernel"
    android:isFeatureSplit="true"
    android:versionCode="$VER_CODE"
    android:versionName="$VER_NAME">

    <!-- 与本应用同包名、同签名的 feature split：由系统解包到应用自身目录，
         这样 GeckoView 的 findLibrary("xul") 才命中（普通文件无法执行，见 KernelPack 注释）。 -->
    <dist:module dist:instant="false" dist:onDemand="false">
        <dist:delivery>
            <dist:install-time />
        </dist:delivery>
        <dist:fusing dist:include="true" />
    </dist:module>

    <application
        android:hasCode="false"
        android:extractNativeLibs="true" />
</manifest>
EOF

echo "== aapt2 link =="
"$BT/aapt2.exe" link \
  -o "$WORK/base.apk" \
  --manifest "$WORK/stage/AndroidManifest.xml" \
  -I "$PLATFORM" \
  --min-sdk-version 30 \
  --target-sdk-version 37

echo "== 注入 .so 与 omni.ja =="
"$PY" tools/pack_kernel.py "$WORK/base.apk" "$WORK/aar/jni/$ABI" "$WORK/unsigned.apk" "$ABI" "$OMNI"

echo "== zipalign + 签名 =="
"$BT/zipalign.exe" -f -p 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"

mkdir -p app/build/outputs/kernel
# 直接用 apksigner.jar：apksigner.bat 走 cmd，密钥路径含中文（TENG浏览器.jks）时会解析失败
SIGNER="$BT/lib/apksigner.jar"
"$JAVA_HOME/bin/java" -jar "$SIGNER" sign \
  --ks "$KS" --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_KEYPASS" \
  --ks-key-alias "$KS_ALIAS" \
  --out app/build/outputs/kernel/kernel.apk \
  "$WORK/aligned.apk"

"$JAVA_HOME/bin/java" -jar "$SIGNER" verify --print-certs app/build/outputs/kernel/kernel.apk | head -3

echo
echo "== 产物 =="
ls -l app/build/outputs/kernel/kernel.apk
"$BT/aapt2.exe" dump badging app/build/outputs/kernel/kernel.apk | head -2
