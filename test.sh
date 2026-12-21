#!/usr/bin/env bash
set -euo pipefail
for j in /usr/lib/jvm/java-17-openjdk-amd64 /usr/lib/jvm/java-21-openjdk-amd64; do [ -d "$j" ] && export JAVA_HOME="$j" PATH="$j/bin:$PATH" && break; done
rm -rf build/test-classes && mkdir -p build/test-classes
javac -encoding UTF-8 -d build/test-classes test/stubs/android/content/SharedPreferences.java test/stubs/android/content/Context.java test/stubs/org/json/JSONException.java test/stubs/org/json/JSONArray.java test/stubs/org/json/JSONObject.java test/stubs/it/ant1988/bustazero/SecGuard.java app/src/main/java/it/ant1988/bustazero/BustaCrypto.java app/src/main/java/it/ant1988/bustazero/EcdhHelper.java app/src/main/java/it/ant1988/bustazero/BustaStore.java app/src/main/java/it/ant1988/bustazero/MessageService.java test/BustaZeroTests.java
java -ea -cp build/test-classes BustaZeroTests
