# 方法论细则（从 MEMORY.md 拆出）

> MEMORY.md 超注入上限会被截断，故把 A 节细则放这里。
> MEMORY.md 只留条目名 + 最致命的几条。证据链在 `bug_memory.md`。

## A. 方法论

### A1. 混淆名必须反查 mapping，禁止猜
- 表 `/c/Users/tian_/Desktop/1.21.11server/versions/1.21.11/server.txt`（`deobf -> obf:`）：
  `grep -nE "^net\.minecraft\.<类全名> ->"` 拿类名 → 段内 `grep -E "\-> <短名>$"` 反查成员。
  字段行 `    type name -> X`，方法行 `    n:n:ret name(...) -> x`。
- ★ `Direction` 声明序 DOWN,UP,NORTH,SOUTH,WEST,EAST ⇒ **a=DOWN b=UP c=NORTH d=SOUTH e=WEST f=EAST**。
- ★★ CFR 仅索引导览，**随机流/分支一律 `javap -c` 终裁**。全量源码 `tmp-truth/tools/allsrc/`（4645 java）。
- ★ 配置类 ≠ Feature 类（`GeodeFeature->eyd` / `GeodeConfiguration->fad`）。

### A2. 随机流以字节码为准（注释会"一致地错"）
- `WorldgenRandom`(`evp`) 只覆写 `next(int)`；其余走 `BitRandomSource`：`nextLong` 2 draw、`nextInt(b)` 1、
  `nextFloat` 1、`nextDouble` 2、`consumeCount(n)` 循环 `nextInt()`。曾直接转发 Xoroshiro ⇒ 取值+消耗双错。
- ★ `RarityFilter`=`nextFloat()<1f/chance`；`UniformInt.sample` 单层；carver caveCount 三层特例。
- `Mth`：`between(rng,int,int)->b` 闭区间单次；`between(rng,float,float)->b`=min+nextFloat*(max-min)；
  `c(rng,mean,dev)`=mean+(float)nextDouble()*dev；`sin(d)->a`、`cos(d)->b`（反直觉）。
- 终裁：`ccn`=UniformInt 单层；`cbz`=BiasedToBottomInt 双层 `min+nextInt(nextInt(span+1)+1)`；
  `fdz` 首采 `rbi(min+inner,max)`；`bgj.a` 带守卫、`bgj.b` 无守卫。

### A3. 每条 bug 完成标准
(a) 真实根因（反编译/实测，不推测）；(b) 无头用例；(c) **旧实现跑 FAIL（红测）**；
(d) `bug.md` 加一行 + `bug_memory.md` 加一节。

### A4. farmtest
- `bash .farmtest-wd/build.sh` → `timeout N bash .farmtest-wd/rt.sh "<用例名>" <日志>`；日志 GBK；结果行 `^ *结果`。
  基线见 G 节，全量 ~3min，**前台跑**。
- ★★ `FarmHarness.tickOnce` 必须与 `Main` 主循环逐项对齐（曾漏 `EndDragonFight.tick()`）。
- ★★ 真实包分发：`PacketBuffer` 写负载 → 反射 `NetworkHandler.handlePlay(ctx, pb, id)`，**ctx 传 null**
  （用 `ctx.executor()` 处必须 `if (ctx != null)`）。模板 `TestArmorEquip`(0x40) / `TestProtocolCoverage.dispatch`。
- ★★ `handlePlay` 顶部过滤守卫别把分派链挂错分支。★ `FarmHarness` 每次 new 都注册假玩家
  （同坐标 → `nearestPlayer` 二义）；`teardownAll()` 全清。★ 命令类用例先过权限门（`OpList.clearForTest()`）。
- 用例计数：`FarmTestMain` 主列表 + switch **双注册**；`TestPlaythrough` 含 3 段 ⇒ 日志行数 > 用例数。
- ★★★ **删多行别用绝对行号**（`sed -i '110d;213d'` 删完第一行就移位，误删 `run("play")`，98→96 仍 0 FAIL）。

### A5. ★★★ 度量/诊断自身的缺陷会伪装成"可信根因"（最高频陷阱）
- 参照侧与实现侧共享同一份项目代码 ⇒ "两侧不等"实为**构造条件不同**；`max(0,A-B)`/clamp 式归因一律当红灯。
- **对比两数据源必须断言"实际比了多少条"**（路径错 → 0 比对 → 假绿灯）。
- ★★★ **近似谓词当代理 = 系统性 bug 源，必须全枚举差集不许抽样**（`isRedstoneConductor` 曾用
  `isSolidOpaque` 代理，284/1140 判错）。
- ★★ **同源自证陷阱**：`block/blocks.json` 是 PrismarineJS minecraft-data、项目表就派生自它
  ⇒ 必须用 jar 独立导出（`tmp-truth/harness/*.java`）。该表 hardness/resistance/emitLight 与原版
  **逐条 100% 一致**，但 state id/属性表当初就是靠 jar 才发现"表本身对、用法错"。
- ★★ **用「分布形态」反推算法语义**比总量对比有力（真值平均柱长 4.65 vs 我方 4.59 几乎相同，
  但真值最长 12、我方 19 根正好 20 ⇒ 一眼看出"截断 vs 放弃"语义差异）。
- ★★ 真值样本**稀疏不均**：`-32..-1` 1024 chunk 只有 324 个 full，`0..15` 全满，密度差 40 倍
  ⇒ 结构类指标**两区并列看**；探针 y 范围与主探针对齐（`ProbeVegParity` 扫 -64..200）。
- ★ 计数器每方块只数一次；"合计"与"打印"分开循环；别用并集包围盒做匹配。
- ★★★ **静态字段缓存 init 表 = 恒 0**：`private static final int CAVE_AIR = BlockStateHelper.getDefault(...)`
  在 `init()` 前求值 ⇒ 把 `cave_air` 当固体，凭空造出"洞穴超量 3.7 倍"，害得把原版概率改小 3.7 倍（#45）。

### A6. ★ 测试断言的脆弱性
- 别用"位置巧合"当回归门（`treecfg` 的"逐位重合"已降级 note），优先机制级不变量。
- **红测要精确区分**：失败数应与目标断言数吻合（#9:7/13、#11:2/19、#4:32/56），对不上 ⇒ 有断言零判别力。
- ★★ **"期望值=默认值"的断言零判别力**（多数方块默认 `facing=north`）⇒ 换输入再测。
- ★★ **只断言"表里有值"也零判别力**：必须断言**引擎真的用了表**（`ExplosionEngine.blastResistance`
  为此提为 `public`）。把实现改回旧版仍全绿 = 断言无效。
- ★★ **新写的反向对照必须先在"故意改坏"的实现上跑出 FAIL**，否则可能两种实现都绿
  （曾用灯读输出、布置在正对面 ⇒ 无判别力）。
- ★★ "0..3→水平方向"有多套映射且顺序不同（`from2DDataValue` 0=S vs `HORIZONTAL.random()` {N,E,S,W}）；
  用错后**随机流指纹完全一致、只朝向错**（#31）。
- 方法名回表核对（`dpu/dpw`：`getClickedFace->k`、`getHorizontalDirection->g`、`getNearestLookingDirection->d`；
  `orderedByNearest`：`getViewXRot->i`(俯仰)、`getViewYRot->j`(偏航)——写反后水平注视碰对、俯仰非零即全错）。

### A7. 原版 harness（`tmp-truth/run-harness.sh <MainClass>`）
- 先 `Class.forName("w").getMethod("a").invoke(null)` 再 `amv.a()`；★★ `bootStrap()` 会 `System.setOut`
  ⇒ **bootstrap 前抓真实 `PrintStream`**。跑时 `PATH="/c/Program Files/Java/jdk-21/bin:$PATH"`。
- 通用混淆名：`w`=SharedConstants、`amv`=Bootstrap、`evp`=WorldgenRandom、`eur`=LegacyRandomSource、
  `bgj`=Mth、`ccn`=UniformInt、`eqg`=ChunkGenerator、`dxn`=WorldGenLevel、`mi`=BuiltInRegistries、
  `exx`=Feature、`exi`=ConfiguredFeature、`fes`=PlacedFeature、`jd`=Holder、`eog`=BlockBehaviour、
  `eog$a`=BlockStateBase、`eoh`=BlockState、`dzq`=Block、`dzs`=Blocks、`kg`=ResourceLocation、
  `is`=BlockPos、`iz`=Direction、`dwr`=LevelReader（**接口，可 Proxy 桩化**）、`dvt`=BlockGetter（同）、
  `aib`=ServerGamePacketListener、`aia`=GameProtocols、`abf`=UnboundProtocol。
- ★★ **枚举 `dzs`(Blocks) 静态字段会漏 24 个方块**（copper_bars/chain/lantern 家族循环注册、无独立字段，
  只得 1142）⇒ 必须遍历 `Block.BLOCK_STATE_REGISTRY`（`dzq.k`，`d()`=size、`a(int)`=byId）。
- 方块元数据取法：`dzq.B()`=defaultDestroyTime、`dzq.e()`=getExplosionResistance、`eoh.k()`=getLightEmission、
  `eoh.t()`=canOcclude、`eoh.s()`=isSolidRender、`eoh.b()`=getBlock；属性表解析 state 的 `toString()`。

