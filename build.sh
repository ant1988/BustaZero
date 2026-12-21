#!/usr/bin/env bash
set -euo pipefail
SDK="$HOME/android-sdk"
BT="$SDK/build-tools/30.0.3"
PLAT="$SDK/platforms/android-33"
KS="$HOME/android-keys/bustazero.jks"
for j in /usr/lib/jvm/java-17-openjdk-amd64 /usr/lib/jvm/java-21-openjdk-amd64; do [ -d "$j" ] && export JAVA_HOME="$j" PATH="$j/bin:$PATH" && break; done
echo "Using: $(javac -version 2>&1)"
mkdir -p build/gen build/classes build/dex "$HOME/android-keys"
rm -rf build/gen/* build/classes/* build/dex/* build/res.zip build/unaligned.apk build/aligned.apk build/AndroidManifest.xml
sed "s|<manifest |<manifest package=\"it.ant1988.bustazero\" |" app/src/main/AndroidManifest.xml > build/AndroidManifest.xml
"$BT/aapt2" compile --dir app/src/main/res -o build/res.zip
"$BT/aapt2" link -o build/unaligned.apk -I "$PLAT/android.jar" --manifest build/AndroidManifest.xml --min-sdk-version 26 --target-sdk-version 35 --version-code 5 --version-name 0.5-dev --java build/gen build/res.zip
find build/gen app/src/main/java -name "*.java" > build/sources.txt
javac -encoding UTF-8 -source 8 -target 8 -bootclasspath "$PLAT/android.jar:$BT/core-lambda-stubs.jar" -d build/classes @build/sources.txt
find build/classes -name "*.class" -print0 | xargs -0 "$BT/d8" --min-api 26 --lib "$PLAT/android.jar" --output build/dex
python3 -c "import zipfile,glob,os; z=zipfile.ZipFile('build/unaligned.apk','a',zipfile.ZIP_STORED); [z.write(f,os.path.basename(f)) for f in sorted(glob.glob('build/dex/*.dex'))]; z.close()"
"$BT/zipalign" -f 4 build/unaligned.apk build/aligned.apk
if [ ! -f "$KS" ]; then keytool -genkeypair -keystore "$KS" -alias bustazero -keyalg RSA -keysize 2048 -validity 10000 -storepass bustazero -keypass bustazero -dname "CN=BustaZero,O=FOSS,C=IT" >/dev/null 2>&1 && chmod 600 "$KS"; fi
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:bustazero --key-pass pass:bustazero --out BustaZero-v0.5-dev.apk build/aligned.apk
"$BT/apksigner" verify BustaZero-v0.5-dev.apk
ls -lh BustaZero-v0.5-dev.apk && sha256sum BustaZero-v0.5-dev.apk
