#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
classes=build/test
rm -rf "$classes"
mkdir -p "$classes"
javac -encoding UTF-8 -d "$classes" src/app/keyloom/{CodeDraft,DraftRetention,DraftSize,HumanTyper,TypingSession,HidKeyboardEncoder}.java test/app/keyloom/CoreTest.java
java -ea -cp "$classes" app.keyloom.CoreTest
# The Android SDK android.jar contains throwing stubs. Use a real org.json JAR for JVM fixtures.
if [[ -n ${JSON_JAR:-} ]]; then
    javac -encoding UTF-8 -classpath "$classes:$JSON_JAR" -d "$classes" \
        src/app/keyloom/GeminiClient.java test/app/keyloom/GeminiTest.java
    java -ea -cp "$classes:$JSON_JAR" app.keyloom.GeminiTest
fi
