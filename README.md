# CharunCore

自研高性能 Minecraft Java Edition 服务端核心（**1.21.11 / protocol 774**），Java 21 + Netty，
不依赖 Paper/Spigot，也不使用 Mojang NMS 的服务端逻辑（仅复用其注册表/数据类做原版对齐）。

---

## 一键运行（推荐）

启动器本身只要 **Java 8+** 就能跑（在默认 java 是 1.8 的机器上也不会报
`UnsupportedClassVersionError`）；它会**自动寻找本机的 JDK 21** 来启动服务端
（服务端必须 21，找不到时会提示安装或用 `--java` 指定）。

下载 `CharunLauncher.jar` 放到任意空目录，然后：

```bash
java -jar CharunLauncher.jar
```

Windows 也可以直接双击 `start.bat`。

启动器会（等价于官方启动 jar 的流程）：

1. 读取仓库里的 [`launcher.json`](launcher.json)（版本 / 运行包地址 / SHA-256 / 大小）；
2. 与本地 `run/.launcher-state.json` 比对，有新版才下载；
3. 下载 `charuncore-dist.zip`（GitHub Release 资产）→ **校验大小与 SHA-256**，不一致自动重下；
4. 解压到 `run/`，只替换受管目录（`json/ block/ data/ lib/` 与核心 jar），
   **不会动** `world/ logs/ plugins/ server.properties` 等用户数据；
5. 用当前 JVM 的 `java` 启动 `com.CharunCore.server.Main`。

### 目录结构

```
你的目录/
├─ CharunLauncher.jar       启动器（只需这一个文件）
└─ run/                     服务端工作目录（自动生成）
   ├─ charuncore-core.jar   核心（随版本更新）
   ├─ lib/                  运行依赖（随版本更新）
   ├─ json/ block/ data/    原版数据（随版本更新）
   ├─ world/                存档（不会被更新覆盖）
   ├─ logs/  plugins/       日志与插件（不会被更新覆盖）
   ├─ server.properties     配置（不会被更新覆盖）
   └─ .launcher-state.json  已安装版本 + SHA-256
```

### 启动器参数

| 参数 | 说明 |
|---|---|
| `--force` | 忽略版本比对，强制重新下载 |
| `--no-update` | 跳过更新，直接启动（离线） |
| `--check` | 只检查/安装，不启动服务端 |
| `--dir <路径>` | 指定安装根目录（默认是 jar 所在目录） |
| `--dist-file <zip>` | 用本地运行包（离线/自测） |
| `--manifest <url>` | 指定清单地址 |
| `--java <路径>` | 指定用哪个 java 启动服务端（当前 java 不是 21 时有用） |
| `-- <参数...>` | 其后的参数原样传给服务端 |

---

## 从源码构建

```bash
# 1) 编译并打出 dist/charuncore-dist.zip（含核心 jar + lib + 资源）
bash tools/build-dist.sh 26.12.10

# 2) 编译启动器
javac -encoding UTF-8 -d launcher/classes launcher/src/CharunLauncher.java
jar --create --file CharunLauncher.jar --main-class CharunLauncher -C launcher/classes .
```

`tools/build-dist.sh` 会打印运行包的 `sha256` 与大小，把这两个值写进 `launcher.json` 的
`dist` 段，然后发布 Release 并上传 `charuncore-dist.zip` 作为资产即可。

> 运行包依赖 `~/.m2/repository` 里的依赖（`pom.xml` 同版本）。换机器构建时先 `mvn dependency:go-offline`
> 或手动准备好这些 jar。

---

## 开发与测试

```bash
# 编译 + 部署到 target/classes（不走 mvn）
bash .farmtest-wd/build_direct.sh

# 无头用例（191 个）
bash .farmtest-wd/rt.sh "" all.log
iconv -f GBK -t UTF-8 .farmtest-wd/all.log | grep -E "结果:|FAIL"
```

> 详细的结构/世界生成/协议细节见 `AGENTS.md`、`bug.md`、`bug_memory.md`、`docs/`。

---

## 目录说明（源码）

| 路径 | 内容 |
|---|---|
| `src/main/java/com/CharunCore/server/` | 服务端主体（网络 / 世界 / 实体 / 命令 / 插件 API） |
| `src/main/java/com/CharunCore/server/worldgen/` | 地形、特征、结构（`structure2/` 为主链路） |
| `json/ block/ data/` | 原版数据与真值表（运行期按相对路径读取） |
| `launcher/` | 启动器源码 |
| `tools/build-dist.sh` | 打包脚本 |
| `docs/` | 任务书与设计文档 |
