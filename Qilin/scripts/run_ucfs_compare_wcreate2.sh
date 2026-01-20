#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

APP_SRC_DIR="$ROOT_DIR/poc/ucfs_compare_wcreate2_app/src"
APP_BUILD_DIR="$ROOT_DIR/poc/ucfs_compare_wcreate2_app/build"
APP_JAR="$APP_BUILD_DIR/poc2-app.jar"

OUT_DIR="$ROOT_DIR/poc/qilin_ucfs_compare_wcreate2/results"

rm -rf "$APP_BUILD_DIR"
mkdir -p "$APP_BUILD_DIR/classes"

echo "[1/4] Build PoC app jar: $APP_JAR"
javac --release 8 -g -d "$APP_BUILD_DIR/classes" $(find "$APP_SRC_DIR" -name "*.java")
(cd "$APP_BUILD_DIR/classes" && jar --create --file "$APP_JAR" --main-class poc2.Main .)

echo "[2/4] Build Qilin fat jar"
(cd "$ROOT_DIR" && ./gradlew -q fatJar)

QILIN_JAR="$(cd "$ROOT_DIR" && ls -1 artifact/Qilin-*.jar | tail -n 1)"

echo "[3/4] Run driver.UcfsPoC (writes results to: $OUT_DIR)"
rm -rf "$OUT_DIR"
mkdir -p "$OUT_DIR"
java -cp "$QILIN_JAR" driver.UcfsPoC \
  --out-dir="$OUT_DIR" \
  -app="$APP_JAR" \
  -main=poc2.Main \
  -pta=insens \
  -se \
  --ucfs-no-pts-dot

echo "[4/4] Done"
echo "Open: $OUT_DIR/summary.txt"
