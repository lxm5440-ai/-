#!/bin/bash
# 手动打包：本地 Gradle 走代理下不了依赖，改用 aapt2+javac+d8 组装
# ML Kit 本机 OCR（中文）依赖库。产物固定签名到 your_files。
set -e
cd "$(dirname "$0")"
export JAVA_HOME="$HOME/workspace/tools/jdk17"
export PATH="$JAVA_HOME/bin:$PATH"
SDK="$HOME/workspace/tools/android-sdk"
BT="$SDK/build-tools/34.0.0"
AJAR="$SDK/platforms/android-35/android.jar"
REPO="https://dl.google.com/dl/android/maven2"
mkdir -p deps build

# 依赖清单：仓库路径（.aar/.jar）
DEPS="
com/google/mlkit/text-recognition-chinese/16.0.1/text-recognition-chinese-16.0.1.aar
com/google/android/gms/play-services-mlkit-text-recognition-chinese/16.0.1/play-services-mlkit-text-recognition-chinese-16.0.1.aar
com/google/android/gms/play-services-mlkit-text-recognition-common/19.1.0/play-services-mlkit-text-recognition-common-19.1.0.aar
com/google/mlkit/text-recognition-bundled-common/17.0.0/text-recognition-bundled-common-17.0.0.aar
com/google/mlkit/vision-common/17.3.0/vision-common-17.3.0.aar
com/google/mlkit/vision-interfaces/16.3.0/vision-interfaces-16.3.0.aar
com/google/mlkit/common/18.11.0/common-18.11.0.aar
com/google/android/gms/play-services-base/18.5.0/play-services-base-18.5.0.aar
com/google/android/gms/play-services-basement/18.4.0/play-services-basement-18.4.0.aar
com/google/android/gms/play-services-tasks/18.2.0/play-services-tasks-18.2.0.aar
com/google/android/datatransport/transport-api/2.2.1/transport-api-2.2.1.aar
com/google/android/datatransport/transport-runtime/2.2.6/transport-runtime-2.2.6.aar
com/google/android/datatransport/transport-backend-cct/2.3.3/transport-backend-cct-2.3.3.aar
com/google/firebase/firebase-components/16.1.0/firebase-components-16.1.0.aar
com/google/firebase/firebase-encoders/16.1.0/firebase-encoders-16.1.0.jar
com/google/firebase/firebase-encoders-json/17.1.0/firebase-encoders-json-17.1.0.aar
com/google/android/odml/image/1.0.0-beta1/image-1.0.0-beta1.aar
androidx/core/core/1.2.0/core-1.2.0.aar
androidx/collection/collection/1.0.0/collection-1.0.0.jar
androidx/annotation/annotation/1.0.0/annotation-1.0.0.jar
androidx/exifinterface/exifinterface/1.0.0/exifinterface-1.0.0.aar
androidx/lifecycle/lifecycle-common/2.0.0/lifecycle-common-2.0.0.jar
androidx/lifecycle/lifecycle-runtime/2.0.0/lifecycle-runtime-2.0.0.aar
androidx/activity/activity/1.6.0/activity-1.6.0.aar
androidx/fragment/fragment/1.0.0/fragment-1.0.0.aar
androidx/loader/loader/1.0.0/loader-1.0.0.aar
androidx/lifecycle/lifecycle-viewmodel/2.0.0/lifecycle-viewmodel-2.0.0.aar
androidx/savedstate/savedstate/1.2.0/savedstate-1.2.0.aar
androidx/arch/core/core-common/2.0.0/core-common-2.0.0.jar
androidx/arch/core/core-runtime/2.0.0/core-runtime-2.0.0.aar
com/google/firebase/firebase-annotations/16.0.0/firebase-annotations-16.0.0.jar
javax/inject/javax.inject/1/javax.inject-1.jar
"
# kotlin-stdlib 在 Maven Central
for p in $DEPS; do
  f="deps/$(basename "$p")"
  [ -s "$f" ] || curl -sf --max-time 120 -o "$f" "$REPO/$p"
done
[ -s deps/kotlin-stdlib-1.7.10.jar ] || curl -sf --max-time 120 -o deps/kotlin-stdlib-1.7.10.jar \
  "https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-stdlib/1.7.10/kotlin-stdlib-1.7.10.jar"

rm -rf build && mkdir -p build/aar build/classes build/dex build/gen build/reszip
# 解 AAR
for a in deps/*.aar; do
  n=$(basename "$a" .aar)
  mkdir -p "build/aar/$n"
  unzip -oq "$a" -d "build/aar/$n"
done

# 编译资源：应用 + 有 res 的库（play-services-base/basement、androidx.core）
"$BT/aapt2" compile --dir app/src/main/res -o build/reszip/app.zip
"$BT/aapt2" compile --dir build/aar/play-services-base-18.5.0/res -o build/reszip/gms-base.zip
"$BT/aapt2" compile --dir build/aar/play-services-basement-18.4.0/res -o build/reszip/gms-basement.zip
"$BT/aapt2" compile --dir build/aar/core-1.2.0/res -o build/reszip/androidx-core.zip

# 链接资源并生成应用 R + 稳定 ID 表
"$BT/aapt2" link -o build/unsigned.apk -I "$AJAR" \
  --manifest app/src/main/AndroidManifest.xml \
  --java build/gen --emit-ids build/ids.txt --auto-add-overlay \
  build/reszip/app.zip build/reszip/gms-base.zip \
  build/reszip/gms-basement.zip build/reszip/androidx-core.zip

# 按稳定 ID 生成库 R 类（ID 与最终资源表一致）
gen_r() { # 包名 清单 reszip
  "$BT/aapt2" link -o build/tmp-lib.apk -I "$AJAR" \
    --manifest "$2" --java build/gen --custom-package "$1" \
    --stable-ids build/ids.txt --auto-add-overlay "$3" >/dev/null
}
gen_r com.google.android.gms.base build/aar/play-services-base-18.5.0/AndroidManifest.xml build/reszip/gms-base.zip
gen_r com.google.android.gms.common build/aar/play-services-basement-18.4.0/AndroidManifest.xml build/reszip/gms-basement.zip
gen_r androidx.core build/aar/core-1.2.0/AndroidManifest.xml build/reszip/androidx-core.zip
rm -f build/tmp-lib.apk

# 编译 Java（应用 + 生成的 R）
CP="$AJAR"
for j in build/aar/*/classes.jar deps/*.jar; do CP="$CP:$j"; done
find app/src/main/java build/gen -name '*.java' > build/sources.txt
javac -encoding UTF-8 -source 17 -target 17 -cp "$CP" -d build/classes @build/sources.txt

# dex：应用类 + 全部依赖 jar
"$BT/d8" --lib "$AJAR" --min-api 28 --output build/dex \
  $(find build/classes -name '*.class') build/aar/*/classes.jar deps/*.jar

# 组装 APK：dex + assets（OCR 模型）+ arm64 原生库
cd build/dex && zip -q ../unsigned.apk classes*.dex && cd ../..
if [ -d build/aar/text-recognition-chinese-16.0.1/assets ]; then
  (cd build/aar/text-recognition-chinese-16.0.1 && zip -qr ../../unsigned.apk assets)
fi
mkdir -p build/stage/lib/arm64-v8a
cp build/aar/text-recognition-bundled-common-17.0.0/jni/arm64-v8a/*.so build/stage/lib/arm64-v8a/
(cd build/stage && zip -qr ../unsigned.apk lib)

python3 ~/workspace/tools/android-signing/sign-apk.py build/unsigned.apk \
  "$HOME/workspace/your_files/圈搜-v3.0-signed.apk"
ls -l "$HOME/workspace/your_files/圈搜-v3.0-signed.apk"
sha256sum "$HOME/workspace/your_files/圈搜-v3.0-signed.apk"
"$BT/aapt2" dump badging "$HOME/workspace/your_files/圈搜-v3.0-signed.apk" | head -8
