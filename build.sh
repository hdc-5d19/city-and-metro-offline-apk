#!/usr/bin/env bash
# 城市与地铁 · 非官方离线安卓版构建脚本
# 从仓库里已提交的 assets/web 直接打包，不联网、不依赖 Gradle。
# 原游戏与修改后的运行文件都在 assets/web 中；改 JS/CSS 后重新运行本脚本即可。
set -euo pipefail

PROJ="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/Android/Sdk}}"
BT_VERSION="${BUILD_TOOLS_VERSION:-34.0.0}"
PLATFORM="${ANDROID_PLATFORM:-android-34}"
BT="$SDK/build-tools/$BT_VERSION"
AAPT2="${AAPT2:-$BT/aapt2}"
ZIPALIGN="${ZIPALIGN:-$BT/zipalign}"
D8="$BT/lib/d8.jar"
APKSIGNER="$BT/lib/apksigner.jar"
PLAT="$SDK/platforms/$PLATFORM/android.jar"
OUT="$PROJ/build"
DIST="$PROJ/dist"

VERSION_NAME="$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' "$PROJ/AndroidManifest.xml" | head -1)"
VERSION_CODE="$(sed -n 's/.*android:versionCode="\([^"]*\)".*/\1/p' "$PROJ/AndroidManifest.xml" | head -1)"
APKNAME="${APKNAME:-城市与地铁-离线版-v${VERSION_NAME}.apk}"
MIN_SDK=24
TARGET_SDK=34

for f in "$PLAT" "$D8" "$APKSIGNER" "$AAPT2" "$ZIPALIGN"; do
  [ -e "$f" ] || { echo "缺少构建工具：$f" >&2; echo "请设置 ANDROID_SDK_ROOT 指向已安装 Android SDK（需 platform $PLATFORM 和 build-tools $BT_VERSION）。" >&2; exit 1; }
done
for c in "zip" "unzip" "javac" "keytool" "java" "sha256sum"; do
  command -v "$c" >/dev/null 2>&1 || { echo "缺少命令：$c" >&2; exit 1; }
done
[ -f "$PROJ/assets/web/index.html" ] || { echo "缺少 assets/web/index.html" >&2; exit 1; }
[ -f "$PROJ/assets/shell.js" ] || { echo "缺少 assets/shell.js" >&2; exit 1; }

# 签名密钥不随仓库分发。KS_PASS 必须由本机环境提供；KS_PATH 默认 keystore/release.jks（已被 .gitignore 忽略）。
KS="${KS_PATH:-$PROJ/keystore/release.jks}"
ALIAS="${KS_ALIAS:-citymetro}"
if [ -z "${KS_PASS:-}" ]; then
  echo "请先设置签名密码环境变量，例如：" >&2
  echo "  KS_PASS='你的密码' bash build.sh" >&2
  echo "签名密钥不包含在仓库里；如需生成自己的测试密钥：" >&2
  echo "  keytool -genkeypair -keystore keystore/release.jks -alias citymetro -keyalg RSA -keysize 2048 -validity 10000" >&2
  echo "注意：用自建密钥签出的 APK 不能直接覆盖安装官方仓库 Release 的 APK（签名不同）。" >&2
  exit 1
fi

rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex" "$DIST"

echo "==> aapt2 compile"
"$AAPT2" compile --dir "$PROJ/res" -o "$OUT/res.zip"

echo "==> aapt2 link"
"$AAPT2" link \
  -o "$OUT/base.apk" \
  -I "$PLAT" \
  --manifest "$PROJ/AndroidManifest.xml" \
  -R "$OUT/res.zip" \
  --java "$OUT/gen" \
  --auto-add-overlay \
  --min-sdk-version "$MIN_SDK" \
  --target-sdk-version "$TARGET_SDK"

echo "==> javac"
find "$PROJ/src" "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
javac -encoding UTF-8 -source 8 -target 8 -nowarn \
  -bootclasspath "$PLAT" -classpath "$PLAT" \
  -d "$OUT/classes" @"$OUT/sources.txt"

echo "==> d8"
find "$OUT/classes" -name '*.class' > "$OUT/classes.txt"
java -Xmx1g -cp "$D8" com.android.tools.r8.D8 --release --min-api "$MIN_SDK" --lib "$PLAT" \
  --output "$OUT/dex" @"$OUT/classes.txt"

echo "==> 打包 assets 与 classes.dex"
( cd "$PROJ" && zip -q -X -6 -r "$OUT/base.apk" assets )
( cd "$OUT/dex" && zip -q -X "$OUT/base.apk" classes.dex )

echo "==> zipalign"
"$ZIPALIGN" -f 4 "$OUT/base.apk" "$OUT/aligned.apk"

echo "==> 签名"
if [ ! -f "$KS" ]; then
  mkdir -p "$(dirname "$KS")"
  keytool -genkeypair -v -keystore "$KS" -alias "$ALIAS" -keyalg RSA -keysize 2048 \
    -validity 10000 -storepass "$KS_PASS" -keypass "$KS_PASS" \
    -dname "CN=CityMetro Offline (Unofficial), OU=Community, O=Community Build, L=Local, ST=Local, C=CN" \
    >/dev/null 2>&1
  chmod 600 "$KS"
  echo "    已生成新的自用密钥：$KS"
fi
java -jar "$APKSIGNER" sign \
  --ks "$KS" --ks-key-alias "$ALIAS" \
  --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
  --v4-signing-enabled false \
  --out "$DIST/$APKNAME" "$OUT/aligned.apk"

echo "==> 校验签名"
java -jar "$APKSIGNER" verify --verbose --print-certs "$DIST/$APKNAME" > "$OUT/verify.txt"
grep -E "Verified using|Verifies|Signer #1 certificate DN|Signer #1 certificate SHA-256" "$OUT/verify.txt" || true

echo "==> 校验 manifest"
"$AAPT2" dump badging "$DIST/$APKNAME" > "$OUT/badging.txt"
grep -E "^package:|^sdkVersion:|^targetSdkVersion:|^uses-permission:|^application-label:|^launchable-activity:" "$OUT/badging.txt" | head -20

echo "==> 校验 APK 内容"
unzip -t "$DIST/$APKNAME" > "$OUT/unzip-test.txt"
ASSET_IN_APK="$(unzip -l "$DIST/$APKNAME" | grep -c 'assets/web/' || true)"
echo "    APK 内 assets/web 条目数：$ASSET_IN_APK"

echo "==> 生成校验文件"
( cd "$DIST" && sha256sum "$APKNAME" > "$APKNAME.sha256" )
APK_SIZE="$(stat -c %s "$DIST/$APKNAME")"
APK_SHA="$(sha256sum "$DIST/$APKNAME" | awk '{print $1}')"
echo
echo "构建完成：$DIST/$APKNAME"
echo "大小：$APK_SIZE 字节"
echo "SHA-256：$APK_SHA"
echo "版本：$VERSION_NAME（versionCode $VERSION_CODE）"
