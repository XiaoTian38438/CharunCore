#!/bin/bash
# 构建可分发的服务端包：dist/charuncore-dist.zip（core jar + 资源 + 运行依赖）
# 用法: bash tools/build-dist.sh [版本号]
set -e
cd "$(dirname "$0")/.." || exit 0
ROOT=$(pwd)
VER=${1:-$(date +%y.%m.%d)}
M="$HOME/.m2/repository"
OUT="$ROOT/dist"

# ── 运行期依赖（与 pom.xml 一致，含 NMS）──────────────────────────────
DEPS=(
  io/netty/netty-all/4.2.5.Final io/netty/netty-buffer/4.2.5.Final io/netty/netty-codec-base/4.2.5.Final
  io/netty/netty-codec/4.2.5.Final io/netty/netty-common/4.2.5.Final io/netty/netty-handler/4.2.5.Final
  io/netty/netty-resolver/4.2.5.Final io/netty/netty-transport/4.2.5.Final
  io/netty/netty-transport-native-unix-common/4.2.5.Final io/netty/netty-codec-compression/4.2.5.Final
  io/netty/netty-codec-http/4.2.5.Final io/netty/netty-codec-http2/4.2.5.Final
  io/netty/netty-codec-haproxy/4.2.5.Final io/netty/netty-codec-socks/4.2.5.Final
  io/netty/netty-handler-proxy/4.2.5.Final io/netty/netty-resolver-dns/4.2.5.Final
  io/netty/netty-codec-dns/4.2.5.Final io/netty/netty-codec-memcache/4.2.5.Final
  io/netty/netty-codec-mqtt/4.2.5.Final io/netty/netty-codec-redis/4.2.5.Final
  io/netty/netty-codec-smtp/4.2.5.Final io/netty/netty-codec-stomp/4.2.5.Final
  io/netty/netty-codec-xml/4.2.5.Final io/netty/netty-codec-protobuf/4.2.5.Final
  io/netty/netty-codec-marshalling/4.2.5.Final io/netty/netty-transport-rxtx/4.2.5.Final
  io/netty/netty-transport-sctp/4.2.5.Final io/netty/netty-transport-udt/4.2.5.Final
  io/netty/netty-transport-classes-epoll/4.2.5.Final io/netty/netty-transport-classes-kqueue/4.2.5.Final
  io/netty/netty-resolver-dns-classes-macos/4.2.5.Final io/netty/netty-codec-classes-quic/4.2.5.Final
  org/jctools/jctools-core/4.0.5 org/bouncycastle/bcprov-jdk18on/1.80 org/cloudburstmc/nbt/3.0.2.Final org/cloudburstmc/nbt/3.0.2.Final
  com/google/code/gson/gson/2.13.2 com/google/errorprone/error_prone_annotations/2.41.0
  com/mojang/minecraft-server/1.21.11 com/mojang/datafixerupper/9.0.19
  com/google/code/findbugs/jsr305/3.0.2 org/slf4j/slf4j-api/2.0.9
  it/unimi/dsi/fastutil/8.5.18 com/google/guava/guava/32.1.3-jre
  com/google/guava/failureaccess/1.0.1
  com/google/guava/listenablefuture/9999.0-empty-to-avoid-conflict-with-guava
  org/checkerframework/checker-qual/3.37.0 com/google/j2objc/j2objc-annotations/2.8
  org/joml/joml/1.10.5 org/apache/commons/commons-lang3/3.18.0
  com/mojang/logging/1.6.11 org/apache/logging/log4j/log4j-slf4j2-impl/2.25.2
  com/mojang/authlib/7.0.61 commons-io/commons-io/2.11.0 com/mojang/brigadier/1.3.10
  org/apache/logging/log4j/log4j-api/2.22.1 org/apache/logging/log4j/log4j-core/2.22.1
  at/yawk/lz4/lz4-java/1.8.1
)

rm -rf "$OUT"
mkdir -p "$OUT/lib" "$OUT/classes"
: > "$OUT/cp.txt"
for p in "${DEPS[@]}"; do
  j=$(ls "$M/$p"/*.jar 2>/dev/null | grep -v sources | head -1)
  if [ -z "$j" ]; then echo "缺少依赖: $p"; exit 1; fi
  cp "$j" "$OUT/lib/"
  printf '%s;' "$(cygpath -m "$j")" >> "$OUT/cp.txt"
done

# ── 编译（不含 farmtest 测试代码；含 2 个 NMS 桩）──────────────────────
SRC="$OUT/srcs.txt"
# ★ 绝不能把 .farmtest-wd/stubsrc 编进发行包：
#   它里面有 net/minecraft/SharedConstants 与 net/minecraft/server/Bootstrap 的**空实现桩**，
#   jar 在 classpath 里排在 NMS 之前 ⇒ 运行期会盖掉真正的 Bootstrap.bootStrap()，
#   注册表是空的 ⇒ 客户端连上来直接"网络协议错误"。
#   （build_direct 用桩是因为它的 classpath 没有 NMS jar；这里 DEPS 里有，用不到桩。）
find src/main/java -name "*.java" | grep -v "/farmtest/" > "$SRC"
javac -nowarn -encoding UTF-8 -d "$OUT/classes" -cp "$(cat "$OUT/cp.txt")" @"$SRC" 2> "$OUT/javac.log" || {
  echo "编译失败，前 30 行错误："; head -30 "$OUT/javac.log"; exit 1;
}
# 兜底：把 main-class 需要的资源（非 class 文件）一并塞进 jar
(cd src/main/resources 2>/dev/null && find . -type f -exec cp --parents {} "$OUT/classes/" \; ) || true

(cd "$OUT/classes" && "/c/Program Files/Java/jdk-21/bin/jar" --create --file "$OUT/charuncore-core.jar" .)

# 闸门：发行包里不允许出现 net/（那是 NMS 的命名空间，混进去就会盖掉原版类）
BAD=$(cd "$OUT/classes" && find net -name "*.class" 2>/dev/null | head -5)
if [ -n "$BAD" ]; then
  echo "构建失败：发行包里混入了 NMS 命名空间的类，会覆盖原版："
  echo "$BAD"
  exit 1
fi

# ── 资源目录（服务端按工作目录相对路径读取）──────────────────────────
# dumped_registries/ 是**登录必需的**：RegistryHelper.sendAllDumpedRegistries 直接把这些
# 预生成的 registry_data 包体发给客户端；缺了它客户端会在 "Registry Loading" 阶段
# 报 "Registry must be non-empty"（cat_variant / painting_variant …）并断开。
cp -r json block data dumped_registries "$OUT/"

# ── 组装 zip ────────────────────────────────────────────────────────
rm -f "$OUT/charuncore-dist.zip"
(cd "$OUT" && "/c/Program Files/Java/jdk-21/bin/jar" --create --file charuncore-dist.zip \
  charuncore-core.jar lib json block data dumped_registries)

SHA=$(sha256sum "$OUT/charuncore-dist.zip" | cut -d' ' -f1)
SIZE=$(stat -c%s "$OUT/charuncore-dist.zip")
cat > "$OUT/dist.json" <<EOF
{
  "version": "$VER",
  "file": "charuncore-dist.zip",
  "sha256": "$SHA",
  "size": $SIZE,
  "mainClass": "com.CharunCore.server.Main"
}
EOF
echo "版本: $VER"
echo "zip : $OUT/charuncore-dist.zip ($((SIZE/1024/1024)) MB)"
echo "sha : $SHA"
echo "jar : $OUT/charuncore-core.jar"
