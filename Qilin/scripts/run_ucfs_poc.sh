#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

APP_SRC_DIR="$ROOT_DIR/poc/ucfs_poc_app/src"
APP_BUILD_DIR="$ROOT_DIR/poc/ucfs_poc_app/build"
APP_JAR="$APP_BUILD_DIR/poc-app.jar"

rm -rf "$APP_BUILD_DIR"
mkdir -p "$APP_BUILD_DIR/classes"

echo "[1/4] Build PoC app jar: $APP_JAR"
javac --release 8 -g -d "$APP_BUILD_DIR/classes" $(find "$APP_SRC_DIR" -name "*.java")
(cd "$APP_BUILD_DIR/classes" && jar --create --file "$APP_JAR" --main-class poc.Main .)

echo "[2/4] Build Qilin fat jar"
(cd "$ROOT_DIR" && ./gradlew -q fatJar)

QILIN_JAR="$(cd "$ROOT_DIR" && ls -1 artifact/Qilin-*.jar | tail -n 1)"
echo "[3/4] Run driver.UcfsPoC (writes results to sootOutput/ucfs_poc)"
java -cp "$QILIN_JAR" driver.UcfsPoC -app="$APP_JAR" -main=poc.Main -pta=insens -se

echo "[4/4] Done"
echo "Open: sootOutput/ucfs_poc/summary.txt"
