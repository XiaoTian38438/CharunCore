#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT_DIR"

JAVAC="/mnt/c/Program Files/Java/jdk-21/bin/javac.exe"
JAR="/mnt/c/Program Files/Java/jdk-21/bin/jar.exe"
OUT_BASE="examples/out"
DIST_DIR="examples/dist"
CORE_CP="target/classes;$(cat dist/cp.txt)"

rm -rf "$OUT_BASE" "$DIST_DIR"
mkdir -p "$OUT_BASE" "$DIST_DIR"

build_plugin() {
  local name="$1"
  local extra_cp="${2:-}"
  local src_dir="examples/$name"
  local cls_dir="$OUT_BASE/$name"
  mkdir -p "$cls_dir"
  local cp="$CORE_CP"
  if [ -n "$extra_cp" ]; then
    cp="$cp;$extra_cp"
  fi
  "$JAVAC" -proc:none -encoding UTF-8 -cp "$cp" -d "$cls_dir" "$src_dir"/*.java < /dev/null
  cp "$src_dir/plugin.yml" "$cls_dir/plugin.yml"
  if [ -f "$src_dir/config.yml" ]; then
    cp "$src_dir/config.yml" "$cls_dir/config.yml"
  fi
  "$JAR" -cf "$DIST_DIR/$name.jar" -C "$cls_dir" . < /dev/null
  echo "[打包完成] $DIST_DIR/$name.jar"
}

build_plugin "EssentialsGUI"
build_plugin "InfoBoard"
build_plugin "Guard"
build_plugin "CharunEconomy"
build_plugin "SkyShop" "$OUT_BASE/CharunEconomy"
build_plugin "MechanicsPlus"

echo "全部 6 个示例插件打包完成 -> $DIST_DIR"
