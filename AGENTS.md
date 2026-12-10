# AGENTS.md — yanrong mc-server-core 1.21.11 AI 工作指引

## 项目概览
- 自研高性能 Minecraft Java Edition 服务器核心 (1.21.11 / Protocol 774)
- Java 21 + Netty；不依赖 Paper/Spigot/Mojang NMS
- 包名：`com.yanrong.server`
- 主类：`com.CharunCore.server.Main`

## 2026-10-05 性能定位：区块生成 620ms/区块（已定位到具体环节）

### 实测数据（`GenProfile`，单线程，24 区块取平均）
| 维度 | 地形 | +特征 | +特征+结构 |
|---|---|---|---|
| 主世界 | 134 ms | 486 ms | **620 ms** |
| 下界 | 17 ms | 43 ms | 67 ms |
| 末地 | 20 ms | 51 ms | 69 ms |

原版约 2~5 ms/区块 -> 主世界慢了 **100 倍以上**。

### 关键结论（逐层排除后得到）
1. **结构几乎不耗时**（<1ms/区块）。`structure_set` 20 个全部载入、锚点数量符合原版间距
   —— 结构审查本身没问题，是**被生成速度卡死**。
2. **"特征阶段"的 486ms 其实是 3×3 邻域 base 地形生成**：`generate()` 会为窗口内 8 个邻居
   补 `generateBase()`（每个 134ms），顺序生成时平均每区块多出 ~3 个邻域 base。
   真正的特征生成器（水生/泉/树/地被/地表装饰/群系装饰）合计只有 **0.9 ms/区块**。
3. **base 地形 134ms 的构成**（逐项对照实验）：
   - 材料规则（aquifer + ore vein）：**4 ms**（`-Dcharun.densityMode=none` 对照）
   - 内循环"状态计算 + 写方块"：**34 ms**（`-Dcharun.skipInner=1` 对照）
   - 剩余 **~104 ms 花在每方块 3 次插值更新调用上**：98,304 方块 × 3 次 × 8 个插值器
     ≈ 103 万次 `NoiseInterpolator.updateForX/Y/Z`/区块，折合约 100 ns/次（明显偏慢，
     正常应为 5~10 ns）。
4. 已排除：插值器数量（8 个，正常）、单元尺寸（cellWidth=4/cellHeight=8，原版值）、
   群系采样（按 quart，正常）、材料规则。

### 优化尝试 1（已做，无收益）与修正后的判断
- **A. 插值器列表 -> 数组**：已把 `NoiseChunk.interpolators`(List) 改成 `interpArr`(数组)+`interpCount`，
  三个热循环改成数组遍历。**实测无收益**（134ms -> 133.6ms），说明 `List` 遍历不是瓶颈。
- 用 `-XX:+PrintCompilation` 确认：`updateForZ` / `generateBase` **确实被 JIT 编译**（level 3/4），
  不是解释执行；`-XX:-DontCompileHugeMethods` 也无明显变化 -> "巨型方法未编译"假设**排除**。
- `wrap()` 已按原版 Marker 类型完整处理（INTERPOLATED / FLAT_CACHE / CACHE2D / CACHE_ONCE /
  CACHE_ALL_IN_CELL），与 `-Dcharun.densityMode=none` 只差 4ms 的结果一致 -> 材料规则**排除**。
- **结论：那 ~104ms 的具体归属仍未定位**，需要用采样剖析器（JFR）而不是继续二分。
  下一步：`-XX:StartFlightRecording=duration=60s` + `jfr print --events jdk.ExecutionSample`
  拿到真实调用栈热点，再动手。

### 下一步优化方向（修正后）
- **A. 插值更新热路径**：把 `NoiseChunk.updateForX/Y/Z` 对 `List<NoiseInterpolator>` 的三次遍历
  合并/内联（或用数组 + 手写展开），目标把这 104ms 压到 10ms 以内。
- ~~**B. 消除 3×3 邻域 base 生成的重复开销**~~ —— **2026-10-06 证伪，无空间，见下节**。
- **C. 减少每方块 Integer 装箱**：`getInterpolatedState()` 与两个 filler 都返回 `Integer`，
  每区块约 20~30 万次装箱。
- 修完再回来跑完整结构审查（工具已就绪：`StructureAudit` / `StructurePlacementDiag` / `GenProfile`）。

## 2026-10-06 ★ 性能优化 B 证伪：3×3 邻域 base 重复是"线性访问假象"

**起因**：原计划"消除 3×3 邻域 base 重复生成"，依据是 `GenProfile` 显示"特征阶段 486ms"。
新建 `BaseGenDiag` 直接计数 `generateBase()` 调用次数，结果**推翻了前提**：

| 访问模式 | base调用/区块 | 说明 |
|---|---|---|
| 线性（`GenProfile` 口径：`(0..N, z=100)`） | **3.38 ~ 3.75** | 邻居永不作为中心生成 → 病态 |
| **网格（真实世界加载）** n=8 | **1.56** | = 理论边界值 (n+2)²/n² = 100/64 ✓ |
| **网格** n=16 | **1.27** | = 理论边界值 324/256 = 1.2656 ✓ |
| 网格热态重访 | **0.00** | 缓存 100% 命中 |

**关键结论**：真实网格加载的 base 冗余**纯粹是有限区域的边界效应**，
随区域增大收敛到 1.0。**稳态下每个区块的 base 恰好只生成一次** —— 缓存复用已经正确工作，
`chunkCache.get(nkey)` 早就在做复用。`GenProfile` 的 486ms 是被线性访问模式夸大的假象。

**修正后的真实基线**（`RealisticProfile`，网格 16×16，扣除边界）：

| 维度 | 原始 ms/区块 | 稳态 ms/区块 |
|---|---|---|
| 主世界 | 92.4 | **81.7** |
| 下界 | 18.9 | **17.2** |
| 末地 | 6.1 | **4.0** |

**转向**：真正的瓶颈是**单次 base 地形生成的 ~51ms**（主世界），即方向 **A（插值热路径）
与 C（Integer 装箱）**，而不是邻域复用。B 从此不列入计划。

**新增诊断工具**：`worldgen/BaseGenDiag`（base 调用计数 × 三种访问模式）、
`worldgen/RealisticProfile`（网格稳态、扣除边界）。
**保留的诊断埋点**：`DensityRouterChunkGenerator.countBase` / `baseCalls` / `resetBaseCounters()`。

## 2026-10-06 ★ 性能优化 C 证伪：消除 Integer 装箱无收益（已回退）

**假设**：热循环每方块一次 `noiseChunk.getInterpolatedState()` 返回 `Integer`，
20~30 万次装箱/区块可能有开销 → 改用 int 哨兵路径（`NO_BLOCK = Integer.MIN_VALUE`）消除装箱。

**实测**（`CpuPathBench`，同一 JVM 内交替测两条路径）：装箱 **128.7ms** vs int **131.3ms** ——
int 路径**反而慢 2.0%**，且单次方差 ±12% 远大于差异 → **统计上不可区分**。

**根因**：JIT 逃逸分析 + 标量替换。`getInterpolatedState()` 是**单态调用点**，
返回的 `Integer` 从不出逃逸，JIT 把装箱整个消除。GC 日志证实稳态几乎零分配。

**结论**：**无收益却多 ~250 行复杂度 → 整体回退。** `noisechunk/` 四文件已 `git checkout`；
`DensityRouterChunkGenerator.java` 热循环已手工折叠回单一装箱路径（该文件含有效诊断埋点，
不能整体 checkout）。

**校验和归因**（重要）：回退后下界 `5ac9db9502a7d490`、末地 `94a6618cff822355` 与基线**逐字一致**；
主世界 `66d08311dd7fa4a1` 有变（非空 1,206,150→1,205,098），但**不是回退造成的** ——
是本会话更早的**原版对齐特征修复**（`PlacementModifiers` RarityFilter 改用 `nextInt`、
新增 BiomeFilter；`FeaturePipeline` 改深度优先惰性流）。判据：热循环是三维度共用的纯重构，
若它出错三维度会一起漂移；实际只有主世界漂移。
**教训**：跨维度校验和里"只有主世界变"应优先怀疑主世界独有的特征/矿石改动，而非共享路径。

## 2026-10-07 洞穴雕刻：还原原版概率（#45）

**`VanillaCarvers` 的三个概率曾被误改小 3.7 倍，现已还原官方值**：
`cave` 0.15、`cave_extra_underground` 0.07、`canyon` 0.01
（见 `data/minecraft/worldgen/configured_carver/*.json`）。

**误改的由来**：早期用 `CaveParityDiag` 测出"参数对齐原版时洞穴体积超量 ~3.7 倍"，
于是把概率按比例缩小来凑总量。**该结论是度量错误造成的假象**：
`CaveParityDiag` 用 `private static final int CAVE_AIR = BlockStateHelper.getDefault("cave_air")`
取 stateId —— **静态字段在类加载时求值，早于 `main()` 里的 `BlockStateHelper.init()`**，
那时方块表还空 → 恒为 **0**。后果是度量只把 `stateId==0` 认作空气，
把雕刻器写入的 `cave_air`(15091) 当成**固体**：既漏计雕刻空气，又抬高 `topSolid`
使上方空气被误计 → 凭空造出"超量 3.7 倍"的假象。

**修好度量后的同种子 256 区块实测**：

| 场景 | 总量 | y<-54 | y=0..31 | y=32..63 | y=64+ |
|---|---|---|---|---|---|
| 旧度量 + 缩概率 0.04 | 157% | 9% | 51% | 81% | 657% |
| 新度量 + 缩概率 0.04 | 87% | 32% | 74% | 104% | 74% |
| **新度量 + 原版概率** | **106%** | **99.8%** | **99.97%** | 143% | 76% |

**结论：原版概率本来就是对的。** 逐区块吻合 `|Δ|<200` 由 70/256 → **94/256**。

**★ 校验和基线已变更**：`a8bf3908205a5364` → `bde63e3f1acc2a74` → **`063c7d0e813ca0ab`**
（下界 `5ac9db9502a7d490` / 末地 `94a6618cff822355` **始终不变**；
主世界非空气 1,205,098 → 1,214,040 → 1,177,631）。**这是预期结果**，后续回归请以新值为基线。

**含水层接入**：项目本就有 `NoiseBasedAquifer`（`NoiseChunk` 在
`aquiferEnabled=(维度==主世界)` 时已建好），但**雕刻器从未咨询它**。
现已按原版 `WorldCarver.getCarveState` 语义接上：`y<=lavaLevel → 熔岩`，
否则 `aquifer.computeSubstance(pos, 0.0)`，**返回 null 则不雕**。
含水层由 `generateBase` 留存、经 `ThreadLocal` 传到 6 层深的 `carveBlock`；
开关 `-Dcharun.carver.aquifer=false`。

效果：总量 106%→**97%**，逐区块吻合 94/256→**119/256**，水 77%→84%，熔岩 91%→105%；
但 `y=0..31`（99.97%→83%）与 `y<-54`（99.8%→9%）回退 ——
项目的含水层在水位/水带上与原版仍有差异，是下一步。

**剩余未解决**：`y=32..63` 143%（偏多）、`y=64+` 76%（偏少）、水 77%
（后者需实现**含水层 aquifer**：原版 `carveBlock` 经 `aquifer.computeSubstance` 决定空气/水/熔岩）。

**教训**：**测量工具出错比被测代码出错更致命** —— 它会让你"修好"一个本来没坏的东西。
凡是用静态字段缓存"依赖 init 的表"，一律要警惕初始化顺序。


## 2026-10-05 结构生成审查（进行中）：审查工具就绪 + 发现性能阻塞

### 新增审查工具
- `worldgen/StructureAudit`：三维结构审查器。做法是用**两个独立生成器**跑同一片区域 ——
  一个 `StructureManager2.DISABLED=true` 出"地形+特征、无结构"的基线，一个正常出全量，
  逐方块相减得到**纯结构方块**，据此判定：
  · 没落位（包围盒内与基线完全一致 = 登记了却没放方块）
  · 浮空 / 嵌入地（结构最低/最高方块 vs 该列地形表面，按结构类型区分地表/地下/下界/末地）
  · 断层（跨多区块却只在少数区块落位）
  同时改为**按锚点定向生成**（先按放置规则枚举锚点区块，只生成锚点周围的 5×5 窗口）。
- `worldgen/StructurePlacementDiag`：逐层统计 structure_set → 网格锚点 → 维度白名单 →
  群系标签各环节的淘汰量，用来定位"某类结构完全不生成"卡在哪一步。
- `worldgen/GenProfile`：区块生成耗时分解（地形 / +特征 / +特征+结构）。
- `StructureManager2.DISABLED`：结构放置总开关（审查/诊断用，默认 false）。

### 已确认健康的结论
- `structure_set` 20 个全部载入；`villages` 在 65×65 区块内有 4 个锚点、
  `pillager_outposts` 1 个、`desert_pyramids` 4 个、`mineshafts` 17 个、
  `end_cities` 9 个、`nether_complexes` 4 个 —— **放置规则与锚点数量符合原版间距**。
- 早期"289 区块里只有矿井和要塞"的现象是**区域太小**（村庄每 34 区块一个），不是不生成。
- 结构本身几乎不耗时（<1ms/区块）。

### 发现的阻塞问题（转性能批次处理）
`GenProfile` 实测（单线程）：
| 维度 | 地形 | +特征 | +特征+结构 |
|---|---|---|---|
| 主世界 | 134 ms | +491 ms | 621 ms |
| 下界 | 17 ms | +43 ms | 67 ms |
| 末地 | 20 ms | +51 ms | 69 ms |

- 主世界单区块 620ms ≈ 原版（约 2~5ms）的 **100 倍以上**，导致任何大范围结构审查都跑不动。
- 已排除：材料规则（aquifer/vein，关闭后仅快 4ms）、插值器数量（8 个，正常）、
  群系采样（按 quart 采样，正常）。剩余开销在**每方块密度循环**与**特征阶段**。
- 下一步（性能批次）：先优化密度循环与主世界特征，再回来用审查器跑完整结构审查。

## 2026-10-05 生电批次 4：生电特性（BUD / 复制机 / 1 刻脉冲）（已编译通过）

### F10 活塞"伸头即捕获"时序（所有复制类机器的地基）
- 原版 `PistonBaseBlock.triggerEvent` 在活塞开始伸出的**同一刻**调用 `moveBlocks`：把每个被推
  方块换成 MOVING_PISTON 并**记下当时的方块状态**，2 刻后由 `PistonMovingBlockEntity.tick` 落位。
- 本引擎原来是"2 刻后重新读取方块再移动" —— 读到的是空气，直接跳过，于是：
  · **TNT 复制**（伸头瞬间捕获 TNT，期间 TNT 被点燃变成实体，2 刻后仍落位一份 TNT）
  · **刷沙**（捕获沙子后沙子被触发下落，目标格照样生成一份沙子）
  · **刷铁轨**（捕获铁轨后底座被抽走使铁轨掉落成物品，目标格照样生成一份铁轨）
  三类机器**一台都做不出来**。现新增 `PendingPiston` 快照表：伸头时捕获，2 刻后照搬落位；
  源格只有在"仍等于捕获状态"时才清空（已被改动就只落位不清源 = 复制语义）。

### F11 准连接性 Quasi-Connectivity（BUD）
- 原版 `PistonBaseBlock.getNeighborSignal` 会额外检查**正上方那一格**的所有邻居信号；
  `DispenserBlock.neighborChanged` 同样是 `hasNeighborSignal(pos) || hasNeighborSignal(pos.above())`。
- 新增 `receivesAnyPowerQC()`，作用于活塞/粘性活塞/发射器/投掷器（红石灯等**不吃 QC**，已加反向断言）。
- 语义确认：QC 供电的活塞要等一次方块更新才"察觉"（这正是 BUD 开关的原理），测试按真实 BUD 机器操作。

### F12 重力方块即时下落
- `notifyGravityAbove` 原来只在"玩家挖方块"那条路径被调用 -> 活塞推走沙子底座、爆炸炸掉底座时，
  沙子要等随机刻（平均 ~68 秒）才落。现移入 `WorldManager.setBlock` 的方块移除路径（原版
  onRemove -> scheduleFall），并加重入保护。

### F13 1 刻脉冲也能推动活塞
- 原版活塞在收到上升沿的**那一刻**就 `moveBlocks` 提交了这次推动，所以 1 刻脉冲（最短脉冲）
  同样能把方块推出去，之后缩回是独立事件。
- 原实现把"信号是否还在"的检查放在 2 刻后 -> 信号一消失就取消，**1 刻脉冲推不动任何东西**，
  而几乎所有生电机器的触发脉冲都是 1 刻。已改为伸头即提交。

### 关于"零刻"
1.21 已不存在 1.16 之前那种"0 刻活塞"（活塞固定 2 游戏刻延迟，本引擎一致）。实际生电里
等价且必需的是 **1 刻脉冲**（F13）与**方块更新顺序/QC**（F11），这两项已实现并通过测试。

### 新增测试
`TestRedstoneExploits` 13/13：QC 驱动活塞（+红石灯不吃 QC 的反向断言）、TNT 复制、刷沙、刷铁轨、1 刻脉冲。

## 2026-10-05 生电批次 3：物流收尾 + 末影人塔 + 刷金塔/下界（已编译通过）

### 第二批收尾（投掷器/矿车/熔炉经验）
- 核查结论：投掷器/发射器（`dispenseFrom`，含放方块/装桶/射箭/随机取槽）、熔炉经验取出
  （`NetworkHandler` 取出输出槽时 `xpStore` 转经验）**原本已实现**，本批补测试验证。
- **漏斗矿车卸货缺失**：原版 `MinecartHopper` 要在"下方是容器"时按 8 刻节拍把货推下去，
  原实现只有吸货 -> 矿车吸满 5 格后整条收集线堵死。新增 `pushDownToContainer()`；
  同时修正漏斗矿车容量 27 -> **5 格**（原版值）。
- 新增 `TestLogistics` 6/6：投掷器 8 脉冲 8 件入箱、发射器射箭、漏斗矿车吸 10 件并全部卸入下方箱子。

### 末影人塔（批次 3-1）
- **末影人搬方块完全缺失**：按原版 `EnderMan.EndermanTakeBlockGoal`（**1/10 每刻**，
  搜索体 x∈[X-2,X+1]、y∈[Y,Y+2]、z∈[Z-2,Z+1]，Y 为脚所在层）与
  `EndermanLeaveBlockGoal`（1/1000 每刻，放置要求目标为空气 + 下方满碰撞非基岩）实现；
  死亡时掉落手里的方块。注意：原版搜索体**不含脚下那一格**，所以可搬方块必须在
  "末影人脚所在层"才搬得到（测试布局踩过这个坑）。
- 新增 `TestEndermanFarm` 4/4：末地刷 21 只末影人、掉 14 颗末影珍珠、遇水受伤并瞬移、搬走 6 块草方块。

### 刷金塔 / 下界（批次 3-2）
- **地狱门刷僵尸猪灵完全缺失**（刷金塔全部依据）：按原版 `NetherPortalBlock.randomTick` 实现
  —— 仅下界维度、非和平、`nextInt(2000) < 难度等级`、128 格内有玩家；从传送门方块向下走到
  第一个非传送门方块，其下方实心则在上一格刷一只。
- **猪灵/猪灵蛮兵未列入中立生物**：`isNeutral()` 只有 wolf/zombified_piglin/enderman ->
  打猪灵不还手。已补上，并新增 `angerNearbySameKind()`（原版 16 格内同类一起敌对）。
- 以物易物战利品表拼写错误 `cry_obsidian` -> `crying_obsidian`（该项永远不掉）。
- 新增 `TestGoldFarm` 9/9：地狱门刷 28~44 只、主世界不刷、和平不刷、掉落金粒+腐肉、
  群体仇恨（16 格内/外）、以物易物。

### 关键机制修正：随机刻密度（F8）
- **原版 `ServerLevel.tickChunk` 是每个 16³ 子区块 3 次随机刻**，原实现只做"每个区块列 3 次"
  -> 密度只有原版的 **1/24**：作物/树苗/火蔓延/冰雪融化/地狱门刷猪灵全部慢 24 倍
  （农场主最直观的感受就是"作物不长"）。现按原版实现 `randomTickChunk()`，
  跳过空子区块（等价原版 `isRandomlyTicking` 快速路径）。

### 新增测试入口
`FarmTestMain smoke|iron|breeder|smelter|water|mob|logistics|enderman|gold`

## 2026-10-05 生电批次 2：刷怪塔 / 水流搬运 / 自动熔炉（已编译通过）

### 新增测试
- `TestSuperSmelter`(自动熔炉 7/7)、`TestWaterFlow`(水流搬运 4/4)、`TestMobFarm`(刷怪塔 6/6)。
- 入口 `FarmTestMain smoke|iron|breeder|smelter|water|mob`（不带参数跑全部）。

### 修复
- **F5 红石变化源自身不评估**：`RedstoneEngine.onBlockChanged` 的 BFS 只评估变化方块的 6 个邻居，
  自身从不重算 -> 刚放下的比较器/中继器没有初始状态（"贴着满箱子的比较器放下去不输出"）。
  现对 BFS 起点额外评估一次自身。
- **F6 流动水不推动实体**（刷怪塔命脉）：实体物理里只有水中重力/阻力，没有水平推力 ->
  水道冲不动怪、掉落物不汇流、物品电梯入口失效。新增
  `FluidEngine.flowVector(dim,x,y,z)`（原版 `FlowingFluid.getFlow` 的等价：按 4 邻居液面高度
  梯度取下游方向）与 `Entity.applyFluidPush()`（**必须在 AI 之后调用** —— 本引擎生物 AI 直接
  覆写 vx/vz，放在 AI 前会被整段丢弃）。`MobEntity` 新增"在流动水中不做陆地游荡"分支，
  让水流真正接管搬运。实测 120 刻冲 6.1 格(≈3 格/秒)。
- **F7 放置流体自身不调度流体刻**：`WorldManager.setBlock` 只对邻居调度(`neighborChanged`)，
  新放下的水源/岩浆是"死水"，只有玩家用水桶那条路径会调 `spreadSource` ->
  /setblock、活塞推水、结构模板放的水永远不流动。现放置流体时对自己调度一次。
- **刷怪点光照判定顺序错误**：`findSpawnY` 先返回"列里第一个可站立点"，再由调用方判亮度 ->
  被照亮的屋顶/地表会把黑暗的洞穴、刷怪塔内部完全挡住（塔只在屋顶刷、内部空转）。
  现把光照判定并入扫描循环（`findSpawnY(..., darkOnly)`），继续往下找黑暗落点。
- **`NetworkHandler.wearingCarvedPumpkin()` 未判空 `data`** -> 登录早期/无头环境附近末影人
  每刻抛 NPE，整只当刻 AI/物理被跳过。
- `EntityManager.NATURAL_SPAWNING` 开关（默认 true，测试/诊断可关）。

### 测试框架修正（踩坑记录）
- `FarmHarness.ensureLight` 必须**两趟**：先把范围内所有区块光照作废、再统一重算。
  曾"边清边算" -> 先算的区块会从"还没作废"的邻居导入过期光照（盖屋顶后屋内仍是天光 15）。
- 测试场地若用 `rawSet` 批量改方块，必须显式 `clearLight()`；生产走 `setBlock` 的增量光照不受影响。
- 刷怪塔测试的房间必须整体落在原版刷怪窗口 24~64 格内（玩家离得太近不刷）。
- 刷铁塔测试的僵尸必须**不可达**（用"实心箱中间掏一格"关起来）：否则铁傀儡第一只就把僵尸打死、
  恐慌中断，产铁量从 21 只掉到 3 只（表现为随机抖动）。同时全封闭可挡天光，僵尸白天不烧。
- 刷铁塔 3 个村民单元格间距取 4 格：原版 `spawnGolemIfNeeded` 只在 10 格膨胀盒内统计
  "想召唤"的村民，间距 5 时村民游荡出去就会被排除（只剩 2 只达标）。

### 验收数据（全套 6 个测试 34/34 通过）
- 刷铁塔：12000 刻 21 只铁傀儡（触发 376 / 599 刻冷却 356 / 村民不够 0 / 成功 20）——完全确定。
- 刷怪塔：2400 刻刷满上限 51 只；掉落腐肉 20 / 线 9 / 骨 6 / 火药 13 / 末影珍珠 3 / 蜘蛛眼 3 / 箭 4。
- 水流：掉落物 120 刻位移 6.09 格，生物 6.40 格；静水塘不产生推力。
- 自动熔炉：16/16 铁矿石全自动烧成铁锭，熔炉累计经验 11.2，比较器读满度输出正常。
- 村民繁殖：无食物不繁殖；喂 12 胡萝卜产 1 只幼崽；6000 刻冷却内不再繁殖。
- 框架自检：漏斗→箱子、熔炉烧炼、掉落物物理 7/7。

## 2026-10-05 生电批次 1：无头农场测试框架 + 村庄/铁傀儡/容器基础（已编译通过）

### 新增：无头生电模拟测试框架（farmtest 包）
- `FarmHarness`：不启 Netty/客户端，直接按 Main 的子系统顺序驱动 tick
  (EntityManager/SpawnerSystem/FluidEngine/ContainerStore/RedstoneEngine/RandomTickEngine/LightEngine)；
  提供 rawSet/set/fill/state/name、spawnMob/dropItem/countItems/mobs、chest/furnace/hopper 读写、expect/report。
- `FarmTestMain`：`java ... com.CharunCore.server.farmtest.FarmTestMain [smoke|iron|breeder]`。
- 运行方式：工作目录必须是隔离目录 `.farmtest-wd`（json/block/data/dumped_registries 用 junction 链接，
  world/ 为空），否则测试区块会写进真实存档。`EntityManager.NATURAL_SPAWNING=false` 关掉自然刷怪。
- 已通过：`TestSmoke`(漏斗/熔炉/掉落物 7/7)、`TestIronFarm`(刷铁塔 6/6)、
  `TestVillagerBreeder`(村民繁殖 4/4)、`TestSuperSmelter`(自动熔炉+比较器 7/7)。

### 修复：生电致命 bug（F1–F4）
- **F1 容器放置不注册**：`WorldManager.setBlock` 只在区块从磁盘回读或玩家右键打开 UI 时才把
  熔炉/漏斗/酿造台/营火注册进 `ContainerStore` -> 刚放下的漏斗/熔炉在有人打开它之前完全不 tick
  （超熔不烧、分类机不吸物）。现改为方块增删即注册/注销，并加 `sweepGhostContainers()` 每 100 刻
  清理"方块已被拆但登记还在"的幽灵容器（原来会永久空转且可能被落盘复活）。
- **F2 漏斗吸取区不符原版**：原判定只有"上方 0.9~2.4 格"一层薄片 -> 从漏斗颈掉进去、或紧贴漏斗
  上表面/内部落定的掉落物吸不到。改为原版区间：正上方一格(±0.75, dy∈[-0.05,1.5]) ∪ 漏斗内腔(±0.5, dy∈[-1,0))。
- **F3 布尔属性默认值取错**：`BlockStateHelper.BlockData.computeState` 对未指定属性回落到
  "属性表最后一个值"，而布尔表是 [true,false] -> `getState("hopper",{facing})` 得到 `enabled=false`：
  **玩家放下的每一个漏斗都是红石锁死状态**。现回落到该方块 `defaultState` 的真实默认值。
  影响 84 个布尔属性（redstone_torch.lit、墙 up、珊瑚 waterlogged…）与 841 个枚举/整数属性（facing/axis/age/level/power…）。
- **F5 红石变化源自身不评估**：`RedstoneEngine.onBlockChanged` 的 BFS 只评估变化方块的 6 个邻居，
  变化源自身从不重新评估 -> **刚放下的比较器/中继器不计算初始状态**（"贴着满箱子的比较器放下去
  不输出"、"中继器要等旁边变一次才工作"）。现对 BFS 起点额外评估一次自身（等价原版放置后
  对自己触发 neighborChanged）。
- **F4 床 POI 索引**：`VillageSystem` 新增按区块缓存的床头索引（`WorldManager.setBlock` 在床增删时失效），
  替代每次 33×33×13 全扫；床坐标用 3 个 int 存（曾用 long 打包，负坐标溢出成负数被当成"无床"哨兵值）。

### 重写：村庄系统对齐原版（刷铁塔依据）
- 旧实现"≥10 村民 + ≥20 床 + 玩家 100 格内 + 1/40 概率"与原版完全不符 -> 刷铁塔搭好不产铁。
- 现按 1.21 原版（Villager/VillagerPanicTrigger/GolemSensor/SpawnUtil，用 CFR 反编译原版 jar 核对）：
  · 触发 A 恐慌：村民看到敌对生物/受伤，**每 100 刻** `spawnGolemIfNeeded(3)`；
  · 触发 B 闲聊：两村民间隔 ≥1200 刻 `gossip` -> `spawnGolemIfNeeded(5)`；
  · 门槛 `wantsToSpawnGolem` = 24000 刻内睡过觉(LAST_SLEPT) 且 599 刻内没侦测到铁傀儡(GOLEM_DETECTED_RECENTLY)；
  · 邻居 = 10 格膨胀盒内同样想召唤的村民，取前 5 只，少于门槛放弃；
  · 生成点 = 10 次尝试、±8 水平、从头顶 +6 格向下扫 13 层，落脚方块实心且不在
    (玻璃/玻璃板/染色玻璃/树叶/冰/蜘蛛网/仙人掌/TNT/荧石/信标/海晶灯/霜冰/遮光玻璃) 黑名单，上方须空气或流体；
  · 生成成功后 10 格内村民全部记 599 刻冷却 —— 这正是"每村约 30 秒一只"的节拍来源。
- 村民记忆字段（MobEntity）：lastSleptTick / golemDetectedUntil / lastGossipTick / homeBedXYZ / panicUntil。
- 繁殖对齐原版：双方成年 + 各 12 点食物(面包4/胡萝卜·马铃薯·甜菜根1) + 不在 6000 刻冷却 + 48 格内**有空床**；
  幼体 20 分钟成年。
- 村民夜间回床：`MobEntity` 新增定点移动分支（走 `Pathfinder` A* 绕障，纯直线会被床卡死）。

### 其他修复
- **铁傀儡掉落**：`MobEntity.dropLoot` 补 `iron_golem -> iron_ingot 3~5 + poppy 0~2`（原来一个铁锭都不掉）。
- **NPE**：`NetworkHandler.wearingCarvedPumpkin()` 未判空 `data` -> 登录早期/无头环境附近末影人每刻抛
  NPE，整只末影人当刻 AI/物理被跳过。
- **EntityManager.NATURAL_SPAWNING** 开关（默认 true，仅测试/诊断用）。

### 验收数据
- 刷铁塔：12000 刻产出 19 只铁傀儡（≈1 只/31.6 秒，对上原版 599 刻节拍），掉落 5 铁锭/只。
- 村民繁殖：无食物不繁殖；喂 12 胡萝卜后产 1 只幼崽；6000 刻冷却内不再繁殖。
- 自动熔炉：原料箱→漏斗→熔炉→漏斗→产出箱全自动，16/16 铁矿石烧成铁锭，熔炉累计经验 11.2；
  比较器读容器满度输出信号正常（模拟信号 `fillSignal` 已有）。

## 2026-08-19 玩家验收 bug 批次 5：红石/实体/世界/容器深项修复（已编译通过）
- **红石**: 红石粉放置后重读实际状态再 broadcastBlockChange(原用放置前状态广播->新放的不连线/红石灯不亮,重进才好); 红石线网络多轮收敛重算(BFS单次通过不收敛->拆电源后长线残留微弱信号且落盘); 动力铁轨激活后沿同种铁轨链两侧各传播8格共17格(原仅单格激活); 活塞伸头/缩回加 block_event(0x07 action=0/1)+音效(原无动画无音效); 新增 broadcastBlockEvent/broadcastSoundAt(dim) 工具
- **实体**: TNT爆炸摧毁范围内掉落物(原仅击退); 爆炸 y 击背包限制≤0.4 防玩家被推入方块假死卡住; 环境伤害 blockY/eyeY 用 Math.floor(原(int)对负数向零取整->洞底玩家窒息);
- **世界**: 末影人在末地无视光照生成(原light>7跳过->末地恒亮天空光15不生末影人); 火随机刻蔓延(点燃相邻可燃方块木/叶/羊毛等)+雨天露天熄灭+无支撑熄灭+age上限熄灭(原火永不蔓延永不自然灭); 水桶放水/岩浆接触火熄灭相邻火(WorldManager.setBlock 检测); 玩家进水熄灭身上火(fireTicks清零)
- **容器/交互**: 火焰弹(fire_charge)右键放火+消耗; 信标右键打开 UI(beacon menu); 唱片机右键放/取唱片(RecordItem BE + 音效); 刷怪笼右键用刷怪蛋改 SpawnData/SpawnPotentials(原刷怪蛋在刷怪笼上直接生成生物); ChunkEncoder 用 RegistryHelper.blockEntityTypeId 规范化材质前缀(原 oak_sign->chest 导致告示牌/床渲染错误透明); canPlaceInto 改用 isReplaceable(原!isSolidOpaque过宽->火焰/火把可堆叠隔空放); /killitem 清除掉落物命令
- **死亡F3+F4**: 重生补发 player_info_update(0x44 UPDATE_GAMEMODE) 给自己, 客户端 LocalPlayer.getPermissionLevel 据此刷新->创造=2->F3+F4可用(原仅发Respawn包不够)

## 2026-08-18 玩家验收 bug 批次 4：崩溃踢出 + 关键功能修复（已编译通过）
- **踢出崩溃(3个)**: 难度切换误发 0x03(award_stats) -> 改 0x0A(change_difficulty: byte+boolean locked); 告示牌编辑广播误用 0x09(boss_event) -> 改 0x06(block_entity_data: pos+typeId+NBT); 铁砧重命名 custom_name 组件多写 writeBoolean(true) -> 去掉(原版 CUSTOM_NAME 的 StreamCodec 直接写 Component NBT 无 boolean 前缀)
- **铁砧修复**: recomputeAnvil 同种可损伤物品合并不再 outCount=leftCount+rightCount(输出两件堆叠), 改为输出 1 件+耐久度相加(maxDmg-leftDmg + maxDmg-rightDmg + 12% 奖励, 上限 maxDmg); 新增 AnvilData.leftDamage/rightDamage/outDamage + setSlotItem 同步耐久转移 + takeProcessorResult 把 outDamage 转光标
- **营火右键误丢出**: 营火分支原来手持食物但4槽满/非食物时会走到"取出"逻辑 dropItemInFront 误丢光标物品 -> 改为仅空手(heldItemId<=0)才取出, 手持非食物直接 return
- **箱子开合动画**: 新增 sendChestBlockEvent 广播 0x07 block_event(action=1 param=open?1:0), 打开/关闭箱子时播放箱盖动画(原无任何 block_event 发送)
- **死亡后F3+F4无权限**: 重生流程补发 player_info_update(0x44 action=UPDATE_GAMEMODE=0x04) 给自己, 客户端 LocalPlayer.getPermissionLevel() 据此刷新 gamemode -> 创造=2 -> F3+F4 可用(原仅发 Respawn 包不够)
- **/killitem 命令**: 新增 killitem/killitems/clearitems/removeitems [半径] 清除当前维度所有 ItemEntity(解决水中掉落物抽搐堆积), 加入 ALL_COMMANDS tab 补全

## 2026-08-18 玩家验收 bug 批次 3：已知缺失补全（已全部编译通过）
- **树密度过高**: DensityRouterChunkGenerator.placeTrees 新增 placed 列表, 新树与已放树树干水平距离 < 3 格则跳过, 消除树冠重叠挤一起
- **营火烤食**: ContainerStore 新增 CampfireData(4 食物槽+独立 cookTime)+ tickCampfire(原版 600 tick/灵魂营火 300 tick)+ load/persistCampfire(BE 持久化); NetworkHandler use_item_on 营火分支: 手持食物右键放生食(扣物品), 右键取出已熟食弹出到掉落物; SmeltingSystem.isFood 改 public 复用
- **猪灵以物易物 barter**: MobEntity 新增 barterTimer 字段, piglin tick 检测 4 格内金锭 ItemEntity 并拾取, 120 tick(6 秒)后吐出随机战利品(rollBarterLoot: 末影珍珠/线/皮革/下界石英/黑曜石/哭泣黑曜石/火焰弹/灵魂沙/下界砖/光灵箭/荧石粉/铁粒/金粒/黑石/沙砾/水肺药水/抗火药水/下界合金锄)
- **告示牌/刷怪笼/信标 BE NBT 持久化**: createInitialBlockEntity 在放置 sign/spawner/beacon/campfire 时创建初始 BE NBT(告示牌 front_text/back_text 各 4 行空文本+color+has_glowing_text, 刷怪笼 Delay/SpawnCount/Range 等, 信标 Levels/Primary/Secondary); 告示牌右键打开编辑器(0x3A open_sign_editor)+ isInteractable 加 sign; serverbound 0x3B sign_update 回写 4 行文本到 BE + broadcastBlockEntityData(0x09)广播刷新; RegistryHelper.blockEntityTypeId 规范化(oak_sign->sign, *_bed->bed, *_skull->skull 等)
- **统计系统**: 新建 StatisticsManager(按 UUID 存 minecraft:<category>:<key>->count, 持久化 world/stats/<uuid>.json 原版格式); 埋点: 挖矿(mined)/放置(used)/合成(crafted)/击杀生物(killed)/拾取掉落物(picked_up); 进服 preload + savePlayerData 调 saveAll 落盘
- **已知缺失(本次未做)**: 无(本批 5 项已知缺失全部补全)

## 2026-08-18 玩家验收 bug 批次 2（已全部编译通过）
- **崩溃**: 酿造台 setSlotItem AIOOBE(potionType[3] 仅 3 格却访问燃料/原料槽 3/4 -> 限 s<3); 铁砧 container_set_content 超长(writeStackWithComponents 缺 enchantments.showInTooltip + potion_contents 末尾多写 + custom_name 误用 component id 4 应为 6); 活塞 StackOverflow(onBlockChangedInner putState 回调 setBlock->onBlockChanged 无限递归 -> ThreadLocal IN_UPDATE 重入保护)
- **耐久/组件**: writeStackWithComponents 新增 minecraft:damage 组件(id 3)并扩展签名传 damage; damageHeldItem 每次扣耐久即 sendSlotUpdate(原仅耗尽发包->耐久条不动); carriedDamage 随光标转移
- **容器 UI**: 切石机 menu type 修复(MENU_ORDER 缺 stonecutter -> 返回 0=漏斗, 补 stonecutter); 磨石去附魔(recomputeGrindstone 单/双输入产出干净物品, takeProcessorResult 清空光标元数据)
- **红石**: 红石粉 power/shape 变化不再发 level_event 2001 破坏粒子; 中继器右键调档(delay 1->2->3->4->1); isInteractable 加入 repeater/comparator/note_block/daylight_detector/jukebox; 红石粉上下坡连接已有
- **世界**: 进服/重生时间闪修复(0x6F 原发固定 dayTime=6000 -> 改用 Main.worldAge/dayTime); 功能方块朝向(applyPlacementContext 补熔炉/高炉/烟熏炉/酿造台/木桶/制图台/锻造台/织布机/砂轮设 facing)
- **已验证已有(无需改)**: 饱食度/装备切换/Q扔/下蹲放方块/破坏非完整方块/重生 abilities/附魔台/铁砧合并/村民交易入包/熔炉进度/矿车放置/压力板/阳光传感器
- **已知缺失(本次未做)**: 营火烤食(批次3已补); 统计系统(批次3已补); 猪灵以物易物 barter(批次3已补); 告示牌/刷怪笼/信标 BE NBT 持久化(批次3已补); 树密度过高(批次3已补)

## 2026-08-17 玩家验收 bug 批次 + 插件加强（已全部编译+冒烟验证）
- **崩溃**: 聊天 0x21 ChatType.Bound holder=varint(id+1)(774 变更); 村民 0x32 ItemCost=[id][count][谓词0]+boolean前缀Optional+过滤空结果; 挖掘硬度从 blocks.json 全量载入(花/火把可秒破)
- **数据安全**: AnvilManager setLength 截断根因(复用旧扇区把文件砍短->区块物理丢失错乱)+loadChunkNbt 并发锁; ChunkEncoder 单值 palette 仅限整节均匀(16³沙块根因)
- **特效**: 玩家死亡 entity_status3+音效广播; mob受伤+damage_event(0x19方向); 苦力怕 SWELL_DIR(index16)膨胀+6格中止; TNT 实体化(primeTnt: FUSE元数据index8+80刻引信+连锁引爆+打火石点燃+水吸收射线防爆); 末影人改中立/蜘蛛昼间中立; 远程生物<5格面向玩家倒退
- **容器/合成**: 数字键换位36+button; 窗外丢弃左右键修正; 2x2 shift 全部合成; 拖拽/右键放置后刷新结果预览; 双击收集(6); 漏斗朝下; 熔炉/漏斗/酿造台 BE 回读+熔炉进度落盘; 箱子内存权威
- **OP 分级 Lv1-5**: OpList(uuid+name 双键,空表=开发模式Lv5)+Permissions 命令等级表+BanList(banned-players.json 登录拒绝)+/op [等级]/ops/ban/unban/banlist/mute/unmute/tempkick/playerinfo/adminmenu; keepInventory gamerule 原有
- **结构 NBT**: 客户端 jar 提取 1202 个原版模板 -> json/minecraft/structure/ (structure2 jigsaw 加载器 TEMPLATE_DIR 就位, village/bastion/end_city/igloo/mansion/shipwreck/trial_chambers/ancient_city 全套)
- **插件加强(对标Paper)**: plugin.api 包(Player门面/ItemStack/World/BossBar 0x09/PermissionManager everyone-op-nobody+附件); NetworkHandler 新增 sendTitle(0x70/0x6E/0x71)/sendActionBar(0x55)/sendParticle(0x2E,particles.json)/setGameModeInternal; 新事件10个(Teleport/ItemHeld/ToggleSprint/InventoryClick/Close/Kick/ExpChange/EntityDamageByEntity等,共26); TabCompleter 接入 0x0E; plugin.yml permissions 块解析; Server.dispatchCommand; 文档 docs/PLUGIN_API.md 全量重写
- **已知待办**: 红石需真机验证(方向/负坐标/火把已修未实测); ItemMeta/lore/自定义Inventory/Scoreboard/PDC 未做; 比较器二值; 末影箱持久化; 容器components落盘; EntityTarget/EntityDeath事件部分接线

## 2026-08-16 大版本更新（已全部编译+冒烟验证）
- **网络**: `ServerConfig`(server.properties: 端口/视距/MOTD/压缩阈值/在线模式)；zlib 双向压缩(login 0x03 set_compression, `Compression.java`, 阈值可配)；混合登录 offline+UUID fix(`MojangProfileService`: 正版名→正版UUID+签名皮肤, 8s超时回退离线)；完整在线模式(RSA+AES-CFB8 `MinecraftCipher` + sessionserver hasJoined)；keep-alive 30s 超时踢人。冒烟测试: `scripts/LoginSmokeTest.java`(自实现协议, 全链路 PASS)
- **光照**: `world/light/LightEngine.java` 真实天空光/方块光 BFS(初始 ~70ms/chunk + 增量增暗/增亮), 区块包+Update Light(0x2F) 真实数据, 刷怪光照接入(`EntityManager.skyDarkenNow`)。诊断: `LightDiagnostic`
- **玩家数据**: `world/playerdata/<uuid>.dat` 原版 gzip NBT(含 components 物品组件), `PlayerDataManager` 自动迁移旧 players/*.json; 进度 → world/advancements/<uuid>.json
- **插件**: `plugin/` 包 — 事件总线(EventManager/@EventHandler/优先级/取消, 16个核心事件已接线), JAR 加载(plugin.yml+依赖拓扑+URLClassLoader 热重载 /reloadplugins), 命令(registerCommand+Brigadier树刷新), 调度器(ServerScheduler), YAML 子集解析器(Yaml.java)。文档: docs/PLUGIN_API.md
- **审计修复**: 配方去旋转匹配(原版仅恒等+水平镜像, recipes.json 标签已展开无需tag支持); FluidEngine 下落流体 level=8(修复水源复制机)/岩浆30/10tick/下界岩浆7格/维度扫描键; RedstoneEngine posKey符号扩展(负坐标组件复活)/中继器比较器从背面读输入/观察者背面输出/火把弱充能全邻/BFS深度256/setBlock补红石通知; ContainerStore 熔炉/漏斗/酿造台BE回读+熔炉进度持久化/漏斗朝下传输/箱子内存权威防覆盖; NetworkHandler 数字键换位36+button/窗外丢弃左右键修正; AnvilManager gzip区块读取+255扇区溢出防护; TpaSystem(/tpa /tpahere /tpaccept /tpdeny)
- **已知待办(优先级降序)**: NetworkHandler 9000行拆分(建议借事件系统逐步抽离); 末影箱持久化; 比较器模拟信号(当前二值)+容器满度按堆叠; 活塞推方块实体(当前可推); 容器物品components落盘(箱子附魔物品重启掉附魔); 准连接性(BUD)/火把烧毁/TNT游戏刻引信; 拖拽分配在结果槽扣减bug; 双击收集(6)未处理; 跨线程Chunk.setBlock同步化


## 构建与运行
- Maven，Java 21 编译
- 编译：`mvn -o compile -DskipTests`
- 运行：通过 Main 类启动服务器，Minecraft 客户端连接服务器验证地形
- 注意：Windows PowerShell 不支持 `&&`，命令链接用 `;` 或 `if ($?)`
- PowerShell 中包含 `$` 的字符串若用于 javap 参数必须用单引号
- mvn 输出对中文乱码 → 用 `chcp 65001 | Out-Null; [Console]::OutputEncoding = [System.Text.Encoding]::UTF8` 修复

## 代码风格
- 不添加 emoji
- 不添加注释（除非用户明确要求）
- Java 21 records 可用
- 适配项目现有 `BlockStateHelper.getDefault(String name)` 取方块 ID

## 原版源码参考
- 反编译位置：`mapping\remapped_server_1.21.11.jar.src\net\minecraft\world\...`
- 完整 jar（用于 javap 反编译）：`mapping\deobf-work\remapped_server_1.21.11.jar`
- 关键路径：
  - `world\level\levelgen\NoiseBasedChunkGenerator.java` 主入口
  - `world\level\levelgen\NoiseRouterData.java` 完整密度链（727 行已可读）
  - `world\level\levelgen\aquifer\Aquifer$NoiseBasedAquifer.java` 含水层
- 反编译状态：JD-Core 对约 17 个核心类报 `INTERNAL ERROR`；用 `javap -p -classpath "...\remapped_server_1.21.11.jar" '类名'` 取真实签名

## 官方数据
- `json\1.21.11\*.json` — 方块/群系/物品等数据
- `dumped_registries\` — 注册表 dump
- 项目已实现：Anvil MCA 读写、NBT 解析、协议包序列化

## 已有移植路线图（分阶段实施）

### 完成阶段
- Stage 0A-0D：DensityFunction 子系统（22 类）
  - 位置：`src/main/java/com/CharunCore/server/worldgen/density/`
  - 关键文件：`DensityFunction.java` 接口；`DensityFunctions.java` 工厂；`functions/` 包含 22 个实现类（Constant/YClampedGradient/Clamp/Mapped/TwoArgumentSimpleFunction/Lerp/Marker/Noise/ShiftedNoise/ShiftedNoise2D/ShiftA/ShiftB/ShiftNoise/MappedNoise/SplineAdapter/RangeChoice/WeirdScaledSampler/BlendAlpha/BlendOffset/BlendDensity/FindTopSurface/EndIslandDensityFunction）
- Stage 0E：`NoiseRouter.java` 数据类（15 字段路由）
  - 位置：`src/main/java/com/CharunCore/server/worldgen/density/NoiseRouter.java`
- **Bugfix (2026-07-11):** `FindTopSurface.java` 原是直接返回 `upperBound.compute(ctx)`（raw clamped height，可能返回~237）
  → 改为实现正确扫描逻辑：`floor(upperBound/cellHeight)*cellHeight` 向下扫描 `density > 0` 找真实地表 Y
  → 影响：`preliminarySurfaceLevel` 在 aquifer 中用于确定地表位置和流体压力；修复后 aquifer 中心 fluid level 始终为 63（海平面），无异常压力 → 消除 y=91-92 浮空方块
- Stage 0F：`NoiseRouterData.overworld()` 277 行 + `TerrainSplineProvider`（包装项目现有 `CubicSpline`）已移植
  - 位置：`src/main/java/com/CharunCore/server/worldgen/density/NoiseRouterData.java`、`TerrainSplineProvider.java`
- Stage 0G：**NoiseChunk 坐标插补 — 已完成**
  - 位置：`src/main/java/com/CharunCore/server/worldgen/noisechunk/NoiseChunk.java` (614 行)
  - 用 CFR 重反编译 `mapping/cfr-source/.../NoiseChunk.java`（785 行，无 INTERNAL ERROR）
  - 移植了全部内部类：NoiseInterpolator / CacheAllInCell / FlatCache / Cache2D / CacheOnce + 辅助类 QuartPos / ChunkPos / ColumnPos / NoiseSettings / Blender
  - 已重构：`blockStateRule` 返回 null 表示固体（vanilla 协议），生成器填入默认方块 STONE
  - `MaterialRuleList` 链式判定：Aquifer → OreVeinifier → null（固体）
  - 关键修复：`Marker.mapAll()` 必须调 `visitor.apply(new Marker(...))`；`BlendAlpha` 返回 1.0
- Stage 0H：**集成密度路由发生器 — 已完成（合并入 Stage 0G）**
  - `DensityRouterChunkGenerator` 通过 NoiseChunk 调用插补后的 `finalDensity`
  - 性能：~100ms/chunk（含 Aquifer + OreVeinifier 开销）

- Stage 1A：**NoiseBasedAquifer — 已完成**
  - 位置：`src/main/java/com/CharunCore/server/worldgen/noisechunk/aquifer/NoiseBasedAquifer.java` (457 行)
  - 完整含水层：流体屏障/压力/表面采样/随机化
  - `Aquifer.java` 接口：FluidStatus record、FluidPicker @FunctionalInterface、createDisabled()

- Stage 1B：**OreVeinifier — 已完成**
  - 位置：`src/main/java/com/CharunCore/server/worldgen/noisechunk/OreVeinifier.java` (80 行)
  - 铜矿脉(y 0-50)：铜矿石/粗铜/花岗岩；铁矿脉(y -60 to -8)：深层铁矿石/粗铁/凝灰岩
  - 完整噪声阈值、边角圆化、富集度判定
  - 集成进 NoiseChunk MaterialRuleList（Aquifer 之后执行）
  - 测试：42 chunks 中 42 个含矿脉，~~0 个为空

- Stage 1C：**SurfaceSystem 简化版 — 已完成**
  - `DensityRouterChunkGenerator.applySurfaceSystem()` 三阶段后处理：
    - Phase 1: 地表方块替换（8种表面：grass/sand/gravel/snow/packed_ice/podzol/coarse_dirt/clay）
    - Phase 2: 深板岩梯度（stone at y&lt;0 → deepslate，与原版 y=0 边界一致）
    - Phase 3: 基岩地板（stone/deepslate at minY → bedrock）
  - 次表层替换：沙下砂岩、草地下泥土（变深度 1-4）、砾石下石头
  - 水下表面检测：海底用 sand/gravel/clay（非 grass）

- Stage 3A：**Carvers — 已完成**
  - 位置：`src/main/java/com/CharunCore/server/worldgen/noisechunk/carver/`
  - `CaveWorldCarver.java`（~136 行）：随机游走隧道 + 房间，具分支/变向/变厚行为
  - `CanyonWorldCarver.java`（~132 行）：峡谷雕刻，具垂直平滑/随机宽度/水下检测
  - `CarvingMask.java`：BitSet 雕刻掩码，防止重复雕刻
  - `WorldCarver.java`：抽象基类，含 carveEllipsoid/carveBlock 通用方法
  - 集成进 `DensityRouterChunkGenerator.generate()`，在 SurfaceSystem 之后执行
  - 参考 CFR 反编译：`mapping/cfr-source/.../carver/CaveWorldCarver.java` 等

- Stage 3B Part 1：**Biome Resolution — 已完成**
  - 位置：`src/main/java/com/CharunCore/server/worldgen/biome/`
  - `Climate.java`：TargetPoint/Parameter/ParameterPoint/Sampler 记录 + ParameterList<T>（含 brute-force fitness 搜索）
  - `OverworldBiomeBuilder.java`：完整移植原版 5×5 温度×湿度查找表 + 大陆度/侵蚀度/怪异度分类 + addSurface/Underground/Bottom 分层（~440 行）
  - `MultiNoiseBiomeSource.java`：桥接 NoiseRouter 的 6 个气候 DensityFunction 到 Climate.Sampler → ParameterList 查询 → biome ID
  - 集成进 `DensityRouterChunkGenerator`：采样气候 → 逐列写入 Chunk.setBiome()
  - SurfaceSystem 已升级为 biome-aware：沙漠→sand、雪原→snow、恶地→coarse_dirt、平原→grass 等
  - 不含 R-Tree（brute-force 仅 ~400 条目，够快）

### 已完成阶段
- Stage 2：**SurfaceRules DSL + SurfaceSystem — 已完成**
  - 位置：`src/main/java/com/CharunCore/server/worldgen/surfacerule/`
  - `SurfaceRules.java`：完整 DSL（ConditionSource/RuleSource/Condition/SurfaceRule 接口 + StoneDepthCheck/NotCondition/YCondition/WaterCondition/BiomeCondition/NoiseThreshold/Steep/Hole/AbovePreliminarySurface/Temperature 条件；TestRule/SequenceRule/StateRule/Bandlands 规则；LazyYCondition/LazyXZCondition 延迟求值）
  - `SurfaceRuleContext.java`：Context 类，含 updateXZ/updateY、stoneDepthAbove/stoneDepthBelow/waterHeight/surfaceDepth 跟踪、温度/陡坡/空洞/预表面 lazy 条件
  - `SurfaceSystem.java`：buildSurface() 按原版语义（n7 自增 for 每个固体方块，非替换方块也计数）
  - `OverworldSurfaceRules.java`：完整覆盖 65 个 biome 的规则树（恶地陶土带、沼泽黏土、沙漠砂岩、雪原雪块、冰原冰、河流沙、海洋砾石/沙、通用草地/泥土等）
  - 集成进 DensityRouterChunkGenerator，保持深板岩梯度/基岩地板后处理
  - 测试验证：chunk(0,0) 产出 Stone 12.9% / Deepslate 15.0% / Dirt 2.0% / Grass 0.8% / Bedrock 0.3%，地形剖面正确

- Stage 3B Part 2：**Features + Placement — 已完成**
  - 位置：`src/main/java/com/CharunCore/server/worldgen/feature/`
  - `SimpleTreeFeature.java`：橡树/白桦/云杉/深色橡树 4 种树，带树干+树冠+泥土填充逻辑
  - `SimplePatchFeature.java`：grass/fern + flower 斑块（蒲公英/虞美人/兰花/绒球葱/矢车菊），按 biome 选择花种
  - 集成进 `DensityRouterChunkGenerator.placeFeatures()`，在 Carvers 之后、return 之前调用
  - 随机种子：`seedLo + chunkX*L + chunkZ*L + 98765L`
  - 测试验证：chunk(0,0) 产出 53 个特征方块（30 短草 + 12 蒲公英 + 11 虞美人），无树（1/12 概率未触发）

### 关键架构笔记
- 原版 `getInterpolatedState()` 返回 null → 生成器用 `settings.defaultBlock()`（通常为 STONE）
  → MaterialRuleList 链式判定：Aquifer → OreVeinifier，首个非 null 胜出
  → SurfaceRules DSL 替换默认方块（stone）为地表方块（grass/sand/snow 等）
  → 深板岩梯度（y<0）和基岩地板（minY）是独立后处理，在 SurfaceSystem 之后执行
  → Carvers（洞穴/峡谷）在 SurfaceSystem 之后应用，用 RandomSource + Aquifer + CarvingMask 雕刻洞穴
  → Biome Resolution 用 Climate.Sampler 采样 6 个路由器 → TargetPoint → brute-force ParameterList → biome ID
- `NoiseChunk` 内部类全部非静态（有隐式 outer this 引用），和原版一致
- `OreVeinifier.create()` 返回值遵循 `BlockStateFiller` 协议（Integer or null）

## 重要点
- NoiseRouterData 已完整可读（727 行），是移植密度链的"黄金"
- 项目已有简化 TerrainProvider（多个 `CubicSpline` 工厂）— 必须复用，重写会浪费
- 项目 noise 参数在 `com.CharunCore.server.world.gen.NoiseParameters` 已硬编码（35 个 noise 字段）
- `BlockStateHelper.getDefault(String name)` 是项目方块 ID 查询入口
- 现有 `com.CharunCore.server.world.gen.CubicSpline` 使用 `float[]` 上下文（4 元素: continentalness/erosion/ridges/ridges_folded）
  → `SplineAdapter` 已桥接：接受 4 个 `DensityFunction` 作坐标源，返回 spline.apply() 结果

## 三维结构生成审查（2026-10-06 收尾）

### 工具链
| 工具 | 作用 |
|------|------|
| `StructureAudit` | 主审查器。禁结构基线 vs 正常生成逐方块差分，判定没落位/浮空/嵌入地/分件断点 |
| `StructurePlacementDiag` | 候选筛选链路定位：structure_set → 网格锚点 → 群系标签 |
| `VillageProbe` / `EndCityProbe` | 单结构定向诊断（锚点群系 + 是否注册 start） |
| `PieceAudit` / `PieceDiffProbe` | 分件断点归因（模板统计 / 真实差分） |
| `MarkerPieceProbe` | 打印模板模板块构成，验证纯锚点假设 |
| `BiomeGateProbe` | 「实例=0」归因：区分群系过滤 / 抽样漏采 / 真坏 |
| `GenProfile` | 区块生成耗时分解（base / +features / +features+structure）|

`StructureManager2.DISABLED` 是全局开关，打开即得"只有地形+特征、没有结构"的基线区块。

### 三个关键教训（都是审查器自身的 bug，不是引擎 bug）

**1. "没报错"不等于"审到了"——必须自带覆盖度自述。**
原审查器固定用半径 r(=12)，spacing=32 的 `strongholds`、spacing=80 的 `woodland_mansions`
在范围内一个锚点都没有，被 `all.isEmpty() -> continue` **静默跳过**，
最后却报告"未发现结构生成问题"。这是典型的**假阴性**。
修复：`searchRadius(set, r)` 按 `spacing * 3` 自适应；输出三态覆盖度
（已审计 / 被群系过滤 / 完全未审），未审的记入 `SKIPPED` 显式打印。
覆盖率从 3 类结构提升到全部 20 个 set。

**2. 注册表按 id 索引，不是 type 名。**
`StructureRegistry` 以 **json 文件名 = id** 为 key：
`jungle_pyramid`(type=jungle_temple) / `mansion`(type=woodland_mansion) / `monument`(type=ocean_monument)。
曾用 type 名去查，三者全返回 null 被打印成"未注册"，差点当成真缺口去补实现。
`StructurePlacementDiag` 已改为从 structure_set 成员 id 自动收集。

**3. 差分检测前必须先确认"这东西本来该不该产生差分"。**
审查器报 `village_plains/分件断点 x29`，追查发现那 29 个全是 **1×N×1 纯 jigsaw 锚点 piece**
（`village/common/animals/cows_1`、`cat_tabby`、`village/plains/villagers/unemployed`、
`village/common/iron_golem`，模板 1×3×1，只有 1 个 jigsaw + 2 个 air）。
村民/动物靠 jigsaw 挂点定位，模板本就不放实心方块；而 `StructureTemplate:108`
按原版 `keepJigsaws=false` 把 jigsaw **回填空气**，所以差分必然为 0 —— 属于**正确行为**。
修复：审查器新增 `hasSolidBlock(piece)`，排除四类不产生可见方块的模板块：
- `air`/`cave_air`/`void_air`（`StructureTemplate:119` 显式跳过不写）
- `jigsaw`（`:108` 回填空气）
- `structure_void`（`:113` 占位不放置）
- `structure_block`（走 dataMarker，由 `StructureMarkerProcessor` 延后处理）

### 末地城 end_city 结论：完全正常
`end_city` 只允许群系 `end_highlands`(id 17) + `end_midlands`(id 18)。
`EndCityProbe` 半径 200 区块：401 锚点中 **154 个成功注册**，恰好 = 54(highlands) + 100(midlands)；
其余 247 个落在 small_end_islands(180)/end_barrens(35)/the_end(32)，被正确过滤。
之前审查区没有实例纯粹是**半径太小**，不是 bug。

### 关键 API 备忘
- `PoolElementStructurePiece` 包围盒是 `getBoundingBox()`；`box()` 属于另一接口 `BuildablePiece`
  （只用于要塞/末地城等过程化分件）。
- `StructureTemplate.blocks()` 暴露模板块列表；`sizeX/sizeY/sizeZ` 是 public final 字段。
- `SinglePoolElement.getTemplateId()` + `StructureTemplateManager.getOrCreate(id)` 取模板。
- `StructureStart.placeInChunk` 用 AABB 相交判定选择要放置的 piece，逻辑正确。

### 审查耗时参考（seed=1234567, r=12）
`[锚点 48 个, 耗时 131335 ms]`（主世界）/ `[锚点 9 个, 35675 ms]`（下界）/ `[锚点 3 个, 2652 ms]`（末地）。
慢的原因是每个 piece 都要做两套生成器的逐方块差分；`generate()` 内部有 chunkCache，
但 base/full 是两个独立生成器实例，缓存不共享。

### ★ 真实引擎 bug 修复：重复放置 jigsaw 连接板会清空兄弟 piece

**症状**：审查报 `pillager_outpost/分件断点 x3`，但该结构整体是生成的（区块材质统计 20~72/区块）。

**定位链路**（每一步都排除了一个可能）：
1. `PieceAudit` — 31 个 piece 全有实心方块 → 与断点矛盾，说明判定有问题
2. `PieceDiffProbe` — 断点 piece 采样点全是空气，`与基线相同=0/36`
3. `PlaceTraceProbe` — **手工调 `piece.place()` 成功落 52/21/21 方块** → 模板与放置逻辑都正常
4. `PieceWorldProbe`（决定性）— 三数字对照 `模板实心 / 世界非空气 / 差分`：
   ```
   #05 feature_tent2  模板实心=35  世界非空气=0  差分=0   <<< 真未落位
   #04 feature_cage2  模板实心=48  世界非空气=0  差分=17  <<< 真未落位
   汇总: 正常=14  世界为空(真未落位)=13
   ```
   "差分非零但世界为空" = 基线实心、生成后变空气 → **被清掉**，不是没生成。

**根因三层**：
- `pillager_outpost/feature_plate` 是 16×4×32 = 2048 格（**2032 air + 16 jigsaw**），
  `base_plate` 16×30×16 = 7680 格几乎全 air —— 都是**纯 jigsaw 连接板**。
- `StructureTemplate:108-111` jigsaw 分支**无条件 `setBlock(...,0)`**（原版 keepJigsaws=false 语义）。
- `StructureStart.placeInChunk` 对**每个相交区块**都重放所有相交 piece。
  前哨站跨 4×4=16 区块 → 同一 plate piece 被**重复放置 16 次**。
  `OverlapProbe` 实测 plate 的 jigsaw 世界坐标与兄弟 piece（cage/tent/logs）
  实心方块坐标**重叠 9 处** → 后放的 plate 把先放好的笼子/帐篷/木堆清成空气。

**修复**（`StructureStart.placeInChunk`，对齐原版 `StructurePiece.placeInChunk` 语义）：
**按当前区块裁剪**，每个区块只写落在自己范围内的那部分方块。
链路：`StructureStart.placeInChunk` → `PoolElementStructurePiece.placeClipped`
→ `SinglePoolElement.placeClipped` → `StructureTemplate.placeInWorld(..., clipMinX, clipMaxX, clipMinZ, clipMaxZ)`。
模板遍历时跳过落在裁剪范围外的方块；`dataMarker` 与待生成实体**同样裁剪**
（否则跨区块结构会重复登记 marker、重复刷同一只生物）。

```java
public void placeInChunk(WorldGenLevel level, StructureTemplateManager manager, int chunkX, int chunkZ) {
    int minX = chunkX << 4, minZ = chunkZ << 4, maxX = minX + 15, maxZ = minZ + 15;
    for (PoolElementStructurePiece piece : pieces) {
        BoundingBox bb = piece.getBoundingBox();
        if (bb.maxX < minX || bb.minX > maxX) continue;
        if (bb.maxZ < minZ || bb.minZ > maxZ) continue;
        piece.placeClipped(level, manager, minX, maxX, minZ, maxZ);
    }
}
```

**❌ 错误的尝试（已废弃）**：一开始改成"每个 piece 只放一次"（`IdentityHashMap` 去重）。
前哨站表象修好了（`正常=27 世界为空=0`），但**实测丢块** —— 原因：
`WorldGenLevel.ensureCanWrite` 只允许 **3×3 写入窗口**，越界写入被静默丢弃；
原来"每个相交区块都重放"其实在补偿这个限制，一旦去重就丢掉跨窗口的部分。

**✅ 实测对照**（`ClipIntegrityProbe`，village_taiga 锚点 (38,-15)，三种生成次序量差分方块数）：

| 生成次序 | 裁剪版（本实现） | 去重版（已废弃） |
|---|---|---|
| 按 bbox 行序（仿审查） | **5973** | 5321 |
| 外扩 1 圈（仿真实加载） | **5973** | 5375 |
| 仅 bbox 内区块 | **5973** | 5375 |

裁剪版三种次序**完全一致（5973）**，证明落位与区块生成顺序无关 —— 这正是正确行为；
去重版随次序漂移且少放约 600 块。**效果**：前哨站 `正常=14 世界为空=13` → `正常=27 世界为空=0`；
结构审查 `pillager_outpost/分件断点 x3` 消失。

**⚠️ 审查器数值不可跨锚点比较（踩过的坑）**：审查报的"落位方块"是 `stat[4]=max(placed)`，
而 120 个锚点里 village 实例只有 **1 个**。曾误把两次审查该值的差异（6376 vs 5027）
当成"裁剪版回退"，实为两次抽样命中的**不同村庄实例**。**必须同锚点对照才算有效口径。**

**为什么之前没被发现**：村庄/矿井没有这种"纯 jigsaw 大平板 + 兄弟件重叠"的结构形态，
只有前哨站的 plate 模板是 16×4×32 全 air。属于模板数据特征触发的隐性 bug。

### Windows 中文环境调试注意
`javac`/`java` 输出含中文时，`grep` 会判定为二进制文件而**静默不输出任何内容**。
管道加 `| tr -d '\000'`，或用 Python `open(..., 'rb').read().decode('utf-8','replace')` 读取。

## 2026-10-06 ★★ 方向 A：JFR 采样定位真实热点 + 发现 End 函数主世界泄漏 bug

### JFR 采样配方（复用）
```bash
# 1) 持续负载: 反复跑不同 offset 网格, 每轮 purgeChunkCache 防内存增长
java -Xmx4g \
  -XX:FlightRecorderOptions=stackdepth=256 \
  -XX:StartFlightRecording=filename=out.jfr,settings=default,maxsize=512m,dumponexit=true \
  -cp "classes;runcp" com.CharunCore.server.worldgen.HotspotBench 40 20
# 2) 导出并统计
jfr print --events jdk.ExecutionSample out.jfr > samples.txt
```
**坑**：`settings=profile` + 默认 250MB 上限 → JVM **静默死亡**（exit 1 / jfr 0 字节 / 无 hs_err）。
**坑**：不显式设 `stackdepth=256` 时调用链被截断成 `...`，看不到真正调用者。

### 结论 1：Perlin 噪声 50% 是真实且不可优化的工作
`ImprovedNoise.p(int)` 占 48.7%（exclusive==inclusive），但 `-XX:+PrintInlining` 证明
`p()` **已被完全内联**（14 处）。采样归到 `p()` 是 JFR 对内联体的行号归属，
不是未内联的调用开销。**Perlin 哈希查表 = ~50% 真实工作量，与 vanilla 逐字一致。**

### 结论 2（真实 bug）：End 专用函数在主世界被调用 7,886 次/区块
`EndIslandDensityFunction.compute` 计数（`CALLS` + `EndLeakProbe`）：

| 维度 | 调用/区块 |
|---|---|
| **主世界** | **7,886**（单区块最坏 182,308） |
| 下界 | 0 |
| 末地 | 550 |

主世界比末地高 **14 倍**。完整调用栈（`printStackTrace` 捕获）指向：

```
compute → Marker → Climate$Sampler.sample → MultiNoiseBiomeSource.getBiome
  → DensityRouterChunkGenerator.lambda$new$0:164      ← ringSampler 的 resolver
    → ConcentricRingsStructurePlacement.findBiomeHorizontal:125
      → generate → positionsFor → ringPositions
        → isStrongholdRingChunk → lambda$new$1:171     ← 要塞环带后台预热线程
```

**泄漏路径 = 要塞环带群系搜索**，非普通区块生成。
`RouterLeakMap` 已证明 overworld router 的 15 条通道**都不含** endIslands
（erosion = `Marker(FLAT_CACHE, ShiftedNoise2D)`），所以泄漏在 resolver 链而非 router。

**结构性问题**：`ConcentricRingsStructurePlacement.setBiomeResolver` 是**静态全局**，
lambda 捕获构造时的 sampler；`CACHE` 静态、按 seed 共享、**从不清理**。
`findBiomeHorizontal` 每轮扫 128 环点 × 57×57 quart ≈ 数十万次 sample，每次走完整 6 通道。

**修复方向**：把 `ringSampler` 收窄成只含环带搜索所需通道；核对 `findBiomeHorizontal`
扫描步长/范围是否与 vanilla `bl=false` 一致；`endBiomeForChunk` 加 dimension guard。

### 修复 #1：要塞环带 RNG 序列 + 群系扫描范围（已实施并验证）

`ConcentricRingsStructurePlacement` 原有 **两处** 与 vanilla 不符：

1. **RNG 消耗错位**：`generate()` 每个环点用 `rnd.fork()`（内部消耗 **两次** `nextLong()`）
   作为搜索 RNG 种子；而原版（1.20+）只消耗 **一次**。且原实现把「半径抖动 `nextDouble()`」
   放在推进**之前**，原版放在**最后**。两处叠加 → 首点之后所有环点整体错位。
2. **群系扫描范围错误**：`findBiomeHorizontal` 写成 `for (int i = q9; i <= q9; i += 1)`
   —— 只扫最外圈一层 quart，中间区域全跳过。

**修复后**（对齐 Cubiomes `finders.c` MC_1_18+ / MC_1_20+ 分支）：

```java
// generate(): 每点消耗恰好一次 nextLong
RandomSource searchRnd = new XoroshiroRandomSource(rnd.nextLong());
// findBiomeHorizontal(): 完整方形 j,i ∈ [-radius,+radius]，步长 1 quart
for (int j = -q9; j <= q9; j++)
  for (int i = -q9; i <= q9; i++) { ... if (found==0 || rnd.nextInt(found+1)==0) ... found++; }
```

**验证（独立预言机）**：`.farmtest-wd/xoroshiro_ref.py` 是从零手写的
Xoroshiro128++ + `RandomSupport.upgradeSeedTo128bit` + vanilla `StrongholdIter` 参考实现。
`RngStreamDump` 从 Java 侧 dump 同一 seed 的 128 点骨架，**逐点 bit-identical**：

```
SKEL: 1752,-488 -456,1848 -1432,-1400 -4808,-2808 40,-5560 3928,-2232 ...
```

**关键坑（Python 参照系的隐形错误）**：`hi = lo + 0x9E3779B97F4A7C15` 在 Java 中
`long` 64 位会 **wrap**，但 Python bigint 多出第 65 位 —— 必须显式 `& (2**64-1)`
再喂给 `mixStafford13`，否则 hi 的混合结果全错（lo 恰好不受影响，极具迷惑性）。
核对常量：`lo = seed ^ 0x6A09E667F3BCC909`，`hi = lo + 0x9E3779B97F4A7C15`（均取 64 位掩码）。

**环分布**（修复前后均为正确值）：`[3,6,10,15,21,28,36,9]`，半径 1819–24132 方块。
要塞区块校验和（seed=1234567，含群系吸附）= `4cfd3c5d403f9a8a`。

**仍未处理**：`setBiomeResolver` 静态全局、`CACHE` 永不清除、`ringSampler` 走完整 6 通道
（性能），以及 `endBiomeForChunk` 缺维度 guard（End 泄漏根因之一）。

## 2026-10-06 ★★★ 要塞环带修复（含上一节结论更正）

### 更正：endIslands 泄漏不是「每区块」开销
上一节称「主世界 7,886 次/区块」——**错误**。分离构造/生成后实测：

| 阶段 | endIslands 调用 |
|---|---|
| 构造 + 环带预热（一次性） | ~36 万次 |
| **稳态区块生成** | **0 次** |

JFR 佐证：156 个 End/Simplex 样本全部来自 `pool-1-thread-1`（预热线程），`main` 为 0。
**教训**：诊断指标必须**分离阶段**再归一化，否则一次性成本会被误算成单位成本。

### 修复的内容（4 处）
1. **`findBiomeHorizontal` 扫描语义**：原 `for (int i = q9; i <= q9; i += 1)` 只扫最外圈；
   原版是**完整方形** `for j∈[-r,r] for i∈[-r,r]`（Cubiomes `locateBiome` MC_1_18+ 分支）。
2. **resolver 跨维度覆盖**（泄漏根因）：`setBiomeResolver` 原为单一静态全局，
   被 overworld/nether/end 三个生成器反复覆盖 → 留下末地 sampler → 主世界要塞搜索
   走末地噪声路由。改为 `Map<Integer, RingBiomeResolver>` 按维度归档。
   **A/B 决定性验证**：只还原 resolver 语义、其余不动 → 构造预热 endIslands
   **341,145 次（修复前） vs 0 次（修复后）**。
3. **位置缓存双键**：`CACHE` 从仅按 seed → 按 `(dimOrdinal, seed)`。
4. **`generate()` RNG 次序**：`rnd.fork()`（消耗 2 次 nextLong）→ `new XoroshiroRandomSource(rnd.nextLong())`
   （消耗 1 次，对齐原版 1.20+）；半径抖动的取用位置也移到与原版一致。

### 验证手法（**强烈推荐复用**）
1. **独立 Python 参考实现**：重写 Xoroshiro128++ / `upgradeSeedTo128bit` / `nextDouble`，
   与 Java 逐值比对，确认 RNG 本身一致。
2. **骨架点逐点对比**：将 128 个未吸附环骨架点同时用 Java 与 Python 导出，要求 **128/128 完全一致**。
3. **环分布核对**：应为 `[3, 6, 10, 15, 21, 28, 36, 9]`（Minecraft Wiki 记载）。
4. 工具：`worldgen/StrongholdRingProbe`（导出位置 + FNV 校验和）、
   `worldgen/EndLeakProbe`（分离构造/生成阶段计数）。

### ★ 编译工具链（务必遵守）
```bash
# 1) 生成 argfile（含 net.minecraft 最小 stub）
printf '%s\n' .farmtest-wd/stubsrc/net/minecraft/SharedConstants.java \
              .farmtest-wd/stubsrc/net/minecraft/server/Bootstrap.java > .farmtest-wd/args.txt
find src/main/java -name "*.java" >> .farmtest-wd/args.txt
# 2) 一次性编译（@argfile，绝不用 xargs）
javac -nowarn -encoding UTF-8 -cp "$(cat .farmtest-wd/runcp_win.txt)" -d .farmtest-wd/classes @.farmtest-wd/args.txt
```
- **禁止 `xargs`**：>400 文件时会静默拆成多次 javac 调用，第二批解析不到第一批的包，
  报数百个「程序包不存在」的假错误。
- **javac 有错则零 .class 输出**：删 `classes/` 后若单文件失败，全部无产物。
- `Main.java` 需要的 `net.minecraft.*` 用 `.farmtest-wd/stubsrc/` 的最小 stub 顶上；
  `.m2` 的 `minecraft-server-*.jar` 是 bundler 壳，里面的真实类**不可直接解析**。

## 2026-10-06 性能优化 D：stateId 查找 TreeMap → 数组（行为不变）

**发现**：重新用 `jfr print --stack-depth 64` 重导既有 JFR（原 dump 被截断到 6 帧），
生成阶段 exclusive 栈顶：`ImprovedNoise.p` 53.4%、RTree 5.5%、Aquifer 4.7%、
`fillAllDirectly` 4.6%、**`TreeMap.getFloorEntry` 3.1%**（热路径里的 TreeMap，异常）。

**根因**：`BlockStateHelper.getByState` 走 `byMin.floorEntry`（O(log n) + Integer 装箱），
被 `computeTopSolidY`（逐列）与 `VanillaCarvers.carveBlock`（逐雕刻方块）调用。

**修复**：
1. 建 `BlockData[] byStateArr`（长度 = maxStateId+1 = 29671），`getByState` → **O(1) 无装箱**；删掉 `byMin`。
2. `computeTopSolidY` 用预计算 `boolean[] decorationArr` 替代热循环里的 `getName` + 5×`String.contains`。
3. `getByState`/`getName` 全项目 293 处调用一并受益。

**验证**：微基准数组 **1.3~1.8 ns** vs TreeMap **75.9~93.0 ns** → **42~72×**；
`BlockChecksum` 三维度逐字不变。端到端 ~3% 低于本机噪声底（±20%），不夸大为端到端加速。

**工具**：`worldgen/SteadyBench`（先等预热线程结束再测稳态）、`utils/StateLookupBench`。

**机器约束**：本机反复启动 5~6GB JVM 会被 SIGTERM/静默 kill，可靠网格 n≤10。
JFR 现场录制易死 → 优先离线重导既有 `.jfr`。

## 2026-10-06 要塞修复的多种子强化验证 + 剩余热点排查结论

### 多种子验证（8/8 通过）
1. **骨架交叉验证**：`RngStreamDump <seed>` vs 独立 Python 参考 `.farmtest-wd/ref_skel.py <seed>`，
   128 点逐字一致。种子含 **0 / -1 / 2147483647 / Long.MAX_VALUE** 等边界值 → 全通过。
2. **不变量校验**：新增 `worldgen/StrongholdValidate`（一次 JVM 跑多种子；失败非 0 退出）：
   数量==128、无重复、环带分布==`[3,6,10,15,21,28,36,9]`、半径落在环带区间
   （环 k 中心 128+192k 区块、半宽 96）。**8/8 OK**。

### 剩余 JFR 热点排查（结论：无低垂果实）
逐一审阅后确认**都是忠实移植**，不宜再动：
| 热点 | 占比 | 判定 |
|---|---|---|
| `ImprovedNoise.p` | 53.4% | 原版逐字移植，`p()` 已完全内联 |
| `Climate$RTree$SubTree.search` | 5.5% | 原版 RTree 算法 |
| `NoiseBasedAquifer.computeSubstance` | 4.7% | 原版 5×5×5 + `aquiferLocationCache` |
| `NoiseChunk.fillAllDirectly` | 4.6% | 原版填充循环 |

**重要更正**：`NoiseChunk.updateForX/Y/Z` 是**每方块**调用 —— 但 **vanilla 亦如此**，
且方法体只是几个 `Mth.lerp`（极廉价）。此前 AGENTS.md 里"约 100 ns/次、明显偏慢"的
判断是**误归因**（JFR 把内联体归到了这些方法上）。

⇒ 剩余 46.6% 被摊薄在众多原版算法上，**没有下一个 ≥3% 的单一杠杆**。
与 "vanilla 2–5 ms" 的量级差距更可能来自**单线程 vs 多线程**与 JIT 成熟度，
而非可摘的低垂果实。后续若继续攻性能，方向应是**并行化**（按区块并行生成）而非微优化。

## 2026-10-06 结构审查补齐 + BiomeTagResolver 前缀 off-by-2 修复

### 结构审查（分维度、有界，终于跑通）
用法：`StructureAudit <seed> <半径> <每集抽查锚点数> <维度子串>`。结果：

| 维度 | 参数 | 结果 |
|---|---|---|
| 下界 | r=8 anchors=3 | 未发现结构生成问题 |
| 末地 | r=8 anchors=4 | 未发现结构生成问题 |
| 主世界 | r=4 anchors=1 | 未发现结构生成问题 |

⚠️ **主世界 anchors≥2 时本机必崩**（SIGTERM/OOM）。审计器自带提示：抽查锚点过少会
因"恰好都不匹配群系"而误报，故 `实例=0(全部被群系标签过滤)` **不可**单独当 bug 证据；
要看 `StructurePlacementDiag` 的链路统计。

### `StructurePlacementDiag`（纯放置数学，秒级）
20 个 structure_set 全部载入；30+ 个成员结构**全部已注册、biome 标签全部解析出非空集合**。
锚点数与 spacing 吻合（nether_fossils 1089、buried_treasures≈1%、mineshafts 17；
strongholds/mansions 为 0 是 r=32 网格小于其间距，非缺陷）。

### ★ 修复：`BiomeTagResolver` 前缀长度 off-by-2（潜伏 bug）
`"minecraft:has_structure/"` 实为 **24** 字符，旧代码写死 `substring(22)` → 剥成 `"e/xxx"`
→ 标签解析**静默返回空集** → 结构永不落位。当前所有调用方都在上游（`StructureRegistry`）
用 `.length()` 正确剥离过前缀，故从未触发；已按真实长度修正。
**行为不变**（`BlockChecksum` 总计 `a8bf3908205a5364` 不变）。

### 新工具
`worldgen/structure2/TagProbe` —— 断言"完整前缀名"与"裸名"解析结果一致且非空（失败非 0 退出）。

## 2026-10-06 正常生存模式跑测（FarmTestMain）+ 修掉 2 个真实 NPE

### 跑法
`FarmTestMain [测试名...]`（不带参数 = 全部 10 个）。`FarmHarness.boot()` 设定即**正常生存**：
假玩家 `gameMode=0`、难度普通、关自然刷怪、关自动存档。

### 结果：10/10 通过 / 66 项检查 / 0 异常
smoke7 + iron6 + breeder4 + smelter7 + mob6 + water4 + logistics6 + enderman4 + gold9 + exploit13。
⚠️ 本机**无法一次跑完 10 个**（每次在 EndermanFarm 段 SIGTERM，内存限制）→ 必须分批（前 7 + 后 3）。

### ★ bug #1：`NetworkHandler.sendPacket` 未判空 `ctx`（8632 条 NPE）
玩家断开后 `ctx` 为 null，实体广播仍会遍历到该玩家 → `ctx.writeAndFlush` 抛 NPE。
（同方法上方 30 行已有 `if (PACKET_LOG && ctx != null)`，说明作者知道可为空，只是最后写包漏判。）
**修复**：方法开头 `if (ctx == null) return;`。

### ★ bug #2（被 #1 掩盖）：`damagePlayer` 未判空 `data`（15938 条 NPE）
栈：`MobEntity.tick:825 → damagePlayer:8504 → data.inventoryIds`。
**危害不止日志**：NPE 中断整段伤害结算 → 表现为**「生物打玩家不掉血」**。
**修复**：护甲块与附魔块各加 `data != null &&`。

### 顺带修：测试假玩家缺 `PlayerData`
`FarmHarness.addPlayer` 从未装配 `data`（真实玩家登录必装配）→ 补 `p.data = new PlayerData();`。

### 教训
`[实体] tick 异常` 是**高价值信号**，不要当噪音。建议 CI 对它的计数**断言为 0**。
用 `ENTITY_DEBUG=1` 环境变量可打开栈打印（`EntityManager` 已内置该开关）。

### 验证
前 7 测试 0 异常（修复前同序列数千条）；后 3 测试 0 异常；
`BlockChecksum` 总计 `a8bf3908205a5364` 未变。

## 2026-10-06 生存测试套件：用例间 teardown → 一次跑完 10/10

### 问题
完整 10 用例一次跑**必崩**（每次死在 EndermanFarm 段）。根因：**用例之间不回收常驻状态** ——
生物留在 `EntityManager.entities` 被后续每 tick 继续驱动、区块留在 `WorldManager.dimChunks`、
容器留在 `ContainerStore` 的 17 张静态表；叠加后内存峰值撑爆 JVM。

### 修复：新增 4 个清理 API（**仅供测试/诊断**）
| API | 作用 |
|---|---|
| `EntityManager.clearAll()` | 清 entities/trackingFor/partOwner（**不清 nextId**） |
| `WorldManager.purgeAllChunks()` | 清 chunkCache + dimChunks（保留 forceLoaded） |
| `ContainerStore.clearAll()` | 清 17 张静态容器表 |
| `FarmHarness.teardownAll()` | 上面三个 + 清 players |

`FarmTestMain` 改为 `run(name, test)` 包装，**每个用例后 finally 里 teardownAll()**。

### 效果
| | 之前 | 之后 |
|---|---|---|
| 一次跑完 10 个 | ❌ 必崩 | ✅ |
| 总耗时 | — | **~13 s** |
| 结果 | 需分批 7+3 | **10/10 PASS，0 异常**（连续 3 次） |

### 顺带修：刷金塔"以物易物"flaky
固定 200 tick 窗口 + 猪灵 AI 可能先游荡 → 偶发"还没拾取到"或"120 tick 倒计时没走完"。
修复：**先轮询等拾取**（≤400 tick），再给 200 tick；断言改严为
`金锭已消失 && 掉落物非空`（旧断言只查 `!isEmpty()`，若猪灵没拾取会**假通过**）。
修复后 10 次执行全通过。

### 复用要点
1. 无头长跑测试**必须**在用例之间回收：实体 / 区块缓存 / 容器 / 玩家。
2. 固定 tick 窗口断言 AI 行为 = flaky 温床 → 先轮询前置条件，再断言结果，
   且断言要**同时校验前置条件**，避免假阳性。

### 验证
`BlockChecksum` 总计 `a8bf3908205a5364` 未变。

## 2026-10-06 完整通关链路测试（出生 → 击败末影龙）

### 新增 `TestPlaythrough`（`FarmTestMain play`，已并入默认套件）
11 里程碑分 3 阶段，**22 项检查全通过**（连续 5 次完整跑 0 失败 0 异常）：
出生点 → 撸树 → 木板/木棍/工作台/木镐 → 挖石/铁/钻石 → 熔炼铁锭 → 黑曜石门+打火石 →
烈焰棒 → 末影珍珠 → 末影之眼 → 要塞定位 → 12 眼激活末地传送门 → 破坏水晶 → **击败末影龙**。

### 新增驱动 hook（都走真实链路，非绕过）
- `NetworkHandler.testBreakBlock` —— 走 `breakBlockAt` 全链路。
- `NetworkHandler.holdItem/countItem/consumeItem` —— 背包读写。
- `NetworkHandler.insertEyeIntoFrame` —— **从 `handlePlay` 右键分支提取**，测试与真实交互同链路。
- `EndDragonFight.resetFightState()` —— 重置龙战状态 + 删持久化文件（测试可复现"未通关"）。
- `FarmHarness`：`give/invCount/craft/breakBlock/holdItem/insertEye/changeDim`。

### ★ 真实 bug：以物易物战利品表含 6 个不存在的物品名（≈1/6 概率吞金锭不吐货）
`BARTER_LOOT` 的 `nether_quartz`×4（正确名 `quartz`）、`water_breathing_potion`、
`fire_resistance_potion`（原版是带组件的 `potion`/`splash_potion`）→ 解析为 0 → **静默不掉落**。
这正是"刷金塔以物易物偶发失败"的根因（实测 ≈1/6，与 6/36 吻合）。已改名 + 解析失败**显式告警一次**。
其余掉落表已核查无同类问题（`poison`/`wither` 是状态效果名）。

### ★ 工具链坑：`args.txt` 未随新增文件重建
新增源文件后 `@argfile` 编译**不编新文件**，症状是"改了代码但输出不变、且编译 0 错误"。
**新增 .java 后必须重建 args.txt。**

### 测试自身的坑（已修）
- 建 harness 忘 `buildArena` → 无地板，掉落物坠入虚空 → 误判"不掉落"。
- 烈焰棒/末影珍珠掉落 0~1 随机 → 杀 1 只可能不掉 → 改杀 6 只。
- 工作台需 4 木板，只合成 1 次 → 原料不足。
- 末地传送门直接放 `eye=true` 不触发激活（激活只在"插入"时发生）→ 改用 `insertEye`。

### 验证
完整套件 ×5：13 结果（10 生存 + 3 通关阶段）0 失败 0 异常，约 12 s；`BlockChecksum` 未变。

## 2026-10-07 通关链路深化：真实传送门传送（替换 changeDim 假步骤）

### ★ 发现 1：`FarmHarness.tickOnce()` 从不驱动 `tickSurvival()`
只 tick 世界子系统，**没有玩家侧 tick** → 传送门传送、饥饿、环境伤害（溺水/岩浆/窒息/
虚空）、着火、盾牌冷却在测试里全是死代码。
修复：新增 `FarmHarness.TICK_PLAYER` 开关（**默认 false**，保持既有用例行为不变）。

### ★ 发现 2：`teleportToDimension` 的 2 处 `ctx.executor()` 未判空 → NPE 中断传送
- 10562 的 `schedule`（装饰性延迟发包）NPE → **中断坐标赋值与 buildReturnPortal** →
  "维度变了但人没挪窝"（落点 (0,0)，应为 (4,4)）。
- 10633 / 10677 的 `sendInitialChunks` 异步投递。
均已加 `if (ctx != null)`。教训：**判空不能只在 `sendPacket` 做**，`ctx.executor()`
这类直接用法同样要判，否则 NPE 半途中断，症状是"状态改了一半"。

### 新增步骤「通关 6b/11：站进传送门被送到另一维度」
下界 → 主世界，断言维度改变 **且坐标 ×8 缩放**（落点 (4,4)）。只断言维度变化会漏掉中断问题。

### 结果
阶段 1/3 = 13、2/3 = 6、3/3 = 5，**合计 24 项 0 失败 0 异常**；
完整套件 ×3：13 结果 0 失败 0 异常；`BlockChecksum` 未变。

## 2026-10-07 环境伤害测试：抗性提升公式修正 + 三条测试自身陷阱

新增 `farmtest/TestEnvironmentDamage`（注册名 `env`），用上一轮引入的
`FarmHarness.TICK_PLAYER` 把 `tickSurvival()` 里**其余全部**玩家侧机制打穿
（此前它们一行都没执行过）。**60 项检查全通过**。

### ★ 修复：抗性提升减伤系数（20 → 5）
```java
// 修复前: 抗性 I → ×0.2(减伤 80%, 与原版相反); 抗性 II 及以上 → 归零 = 完全免疫
int reductionPermille = 25 - (resistance + 1) * 20;
// 修复后: 抗性 I 减伤 20%, IV 减伤 80%
int reductionPercent = 25 - (resistance + 1) * 5;
```
**从原版二进制确认**（勿靠记忆）：`LivingEntity` 混淆名 `chl`，反编译
`getDamageAfterMagicAbsorb` → `25 - (level+1)*5`，再 `× (n/25)`。
危害：喝金苹果（抗性 II）后**无敌**。实测抗性 I 岩浆 30 刻 2.52 → 修复后 9.60（理论 9.6）。

### ★ 测试自身的三条陷阱（都曾造成**假通过**）
1. **漏开 `TICK_PLAYER`** → 首版 30 项全 FAIL（反证该开关必要）。
2. **`reset()` 会清空竖井**（避免残留岩浆在空跑 12 tick 杀死玩家触发死亡掉落），
   所以介质**必须在 reset 之后铺**。reset 前铺水 → "呼吸附魔消耗气泡 0 格"假通过。
   **约定**：`reset() → 铺介质 → 断言`，并给每个介质加**前置校验断言**。
3. **摔落免疫读的是脚下格 `blockY-1`**，不是脚下那一层的任意格 —— 干草块铺错层就失效。

### 期望值写错的一次（实现是对的）
摔落缓冲 IV **不是**完全免疫：`feather_falling.json` 里
`damage_protection = add linear(base 3, per_level 3)` → EPF = 3+3×(lv−1) = **12**，
减伤 ×(1−12/25)=×0.52。15 点摔伤经皮靴护甲 → 14.88 × 0.52 = **7.74**，实测 7.74。
**教训：附魔/效果数值查 json + 原版反编译，别凭印象写期望值，否则会把对的实现判成 bug。**

### 有意保留的偏差
抗性 IV 岩浆 30 刻实测 2.52 vs 理论 2.4 —— 站在岩浆里**同一 tick 挨两次**
（`lava` 4 点 + `inFire` 1 点），各过一次抗性，再叠加无敌帧"更强才穿透"。容差 0.4。

### 结果与工具
- `env` **60 项 PASS**；完整套件 ×3 每次 **14 结果组 / 150 项 / 0 失败 0 异常**，三次逐字相同。
- `BlockChecksum 6` = `a8bf3908205a5364` **未变** → 世界生成零漂移。
- 新增 `.farmtest-wd/rt.sh`（封装 Windows classpath + 工作目录）。
- 新增 `.farmtest-wd/summarize.py`：**测试日志是 GBK 编码**，
  `grep "结果"` 会因编码不匹配**静默返回空**（曾误判成"无输出"）。脚本自动解码汇总。

### 长期规则
- 环境伤害类测试必须关 `naturalRegeneration`，否则回血污染血量断言。
- 复用假玩家跨子场景时，必须重置 `lastX/lastY/lastZ` 并空跑 >10 tick，
  否则瞬移被当水平移动加消耗，且上一条 `invulnTicks` 会吞掉下一次首次伤害。

---

## 环境伤害测试（续）：状态效果审计，60 → 76 项

### ★ 饥饿效果消耗速率放大 20 倍（0.1 → 0.005）
```java
if (hunger >= 0) addExhaustion(0.005f * (hunger + 1));   // 修复后
```
`0.1` 是原版"**疾跑每移动一格**"的消耗量，被当成"每 tick"用了。
原版 `HungerMobEffect`（混淆名 `cfh`）：`$$3.a(0.005f * (level+1))`。
100 tick：修复前 exhaustion 2.00 / saturation 3.00 → 修复后 **0.50 / 5.00**（原版一致）。

> **测试要点**：只断言 `exhaustion` 会被"消耗达标即扣饱和度"的循环吃掉、
> 掩盖真实速率；必须**同时断言 `saturation`** —— 玩家感知的是饱和度掉多快。

### ★★ 生命上限硬编码 20.0f（4 处）→ 大补血药后回血卡在 20
`health_boost` 把 `maxHealth` 抬到 36，但回血路径全写死 20：
`tickEffects()` 再生、`tickFoodSystem()` 自然恢复（2 处）、金苹果（2 处）。
**危害**：喝大补血药后再生药水只回血到 20 就停，剩下 16 点永远补不上 ——
"8 金苹果 + 附魔金苹果"的正常玩法上限依然是 20，`health_boost` 毫无实际作用。

```java
health < maxHealth                       // 判定
Math.min(maxHealth, health + x)          // 结算
Math.min(maxHealth - health, heal)       // 事件参数
```
实测：再生 300 刻 19→**25.00**；自然恢复 200 刻 12→**24.50**（修复前 20.0）。

> **长期规则**：上限类字段（`maxHealth`/最大吸收/最大冷却）**只读字段不写字面量**。
> `grep "20.0f"` 是这类 bug 的通用嗅探手段。

### 测试自身新增的两条陷阱
4. **本类全程 `naturalRegeneration=false`** —— 新用例忘了自己打开 gamerule，
   跑出"12.00 原地不动"像 bug。→ 与 `TICK_PLAYER` 同类：
   **全局开关会静默吃掉局部用例的因果链**，局部用例必须自己开关并复原。
5. **验证"上限类"缺陷，起点必须在阈值另一侧** —— 从 10 血起算永远碰不到旧上限 20，
   测不出"能否越过"会误报 FAIL。改从 **19** 起算（19+6=25 明确越过 20）。

### 工具修复
- `rt.sh` 的 `$2`（日志名）可选却当必填 → `bash rt.sh env` 静默失败
  （`line 11: : No such file or directory` + `EXIT=1`），易误读成"测试挂了"。
  改为 `LOG="${2:-rt_last.log}"`。
- 新增 `.farmtest-wd/build.sh`（此前编译是手工 javac）。

### 状态效果审计结论（玩家侧实际结算的只有 9 个）
已生效：`haste` `mining_fatigue` `strength` `weakness` `hunger` `saturation`
`levitation` `slow_falling` `resistance`。

**只有名字/协议映射、玩家侧不生效**（客户端显示图标但服务端无结算）：
`speed` `slowness` `jump_boost` `luck` `bad_luck` `dolphins_grace` `conduit_power`
`wind_charged` `weaving` `oozing` `infested` `hero_of_the_village`
`glow` `invisibility` `blindness` `nausea`。

影响面最大的三个（后续处理）：
1. `speed`/`slowness` —— `movement_speed` 属性恒为 `0.7`，位移客户端权威且服务端无校验。
2. `luck` —— 掉落掷骰只接了 `fortune` 附魔，`luck` 完全没接入。
3. `jump_boost` —— 全项目只有效果名列表与协议映射，无任何属性实现。

### 结果
- `env` **76 项 PASS**；完整套件 ×3 每次 **14 结果组 / 166 项 / 0 失败 0 异常**。
- `BlockChecksum 6` = `a8bf3908205a5364` **未变**。
- 报告：`.farmtest-wd/环境伤害测试报告.md`（含 5 个真实缺陷 + 7 条测试自身教训）。

> `BlockChecksum` 只能证明**世界生成**没漂移，证明不了玩家逻辑没变 ——
> 玩家侧改动的回归依据是 `env`/`play` 用例 + 完整套件。

---

## 成就包 / A* 坐标：两条闸门（2026-12-04）

**`bash tmp-truth/adv-parity.sh`** —— 成就包与 datapack 的全量对拍：

1. `rt.sh advbytes` 写出 **1584 条全量包体** → `tmp-truth/adv_body_full.bin`；
2. `VanillaAdvancementDecodeCsv` 用**原版 `aht` 构造函数**解码成 `adv_full.csv`；
3. `adv_parity.py` 与 `json/minecraft/advancement/**` 逐条 diff
   （parent / frame / showToast / hidden / icon / title / background）。

★ 关键前提：`RegistryFriendlyByteBuf` 需要**完整** `RegistryAccess`。
`BuiltInRegistries` 的 public `mi.a` 里没有 item（95 个键对不上），
必须反射取 **`private static jz<jz<?>> mi.aU`**，再 `jr.a(jq)`。
写错这里就只会得到 `Missing registry: minecraft:item`。

**`bash .farmtest-wd/build_direct.sh`** —— 编译到 `classes_dev`。
`build2.sh` 里 `rm -rf .farmtest-wd/classes_prev_*` 这条**会被 safe-delete 钩子拦下**
（`SAFE_DELETE_INVALID_PATH`），表现为 `BUILD_EXIT=1` 但 `错误行数: 0`。
遇到就改用 build_direct，然后
`FARMTEST_DIR="C://Users//tian_//Desktop//CharunCore//.farmtest-wd//classes_dev" bash .farmtest-wd/rt.sh <case>`。

★ **坐标打包类**（把 x/y/z 压进 long/int）的用例，必须同时覆盖 **负 x / 负 y / 负 z**。
`navUnpackY/Z` 少了符号扩展这件事，在全是正坐标的用例里跑了几个月都没暴露。

## 文档分工（2026-12-04 重整）

- **`bug.md`**：只放**最近两批**条目（当前 = #160..#186，27 条）+ 顶部「未闭环」表。
  编号沿用历史序号，**不重新编号**（`bug_memory.md` 里的 `#176` 之类引用都指向这个号）。
- **`bug_archive.md`**：`#1..#159` 与「第二轮 45 条」的历史原文，**未删改**，溯源查这里。
- **`bug_memory.md`**：根因/修法/实测数据/教训，只增不删。
- 新条目**追加到 `bug.md` 末尾并按历史序号续编**；条目关闭时在正文写「【已修】」+ 指向 `bug_memory.md` 的编号，不要删行。

## 结构子系统任务书（2026-12-06）

`docs/重构-结构系统.md` —— 交给外部模型重构"结构"这一整块：**主世界 / 下界 / 末地 三维度全量**
（19 + 4 + 1 个结构集 + 末地祭坛/折跃门/龙蛋/外岛地形），含结构对拍闸门、两套结构系统并存问题、
`spawn_overrides` 未实现等通用缺陷。
里面固化了这些**已验证**的真值，别再重新推导：

- 折跃门环位 `angle = 2*(-π + (π/20)*idx)`、`floor(96cos/96sin)`、**y 恒 75**；
  外观是 3×5×3 盒里"中心门 + 8 格空气 + 上下各 6 格基岩十字帽"，无地板无立柱。
- 折跃门落点（`TheEndGatewayBlockEntity.findExitPosition`，任务书 §4.1）：1024 格外起，
  先跳过非空 chunk 回退、再跳过空 chunk 前进，33×33 内取最高非通行方块上方 2 格；
  找不到陆地就**现场生成末地小岛**（我们还没实现，目前退化成 5×5 悬浮平台）。
- 末地祭坛（`EndPortalFeature`）逐格规则见任务书 §4.2；龙蛋（`DragonEggBlock`）左键即瞬移、有重力，见 §4.3。
- 末地外岛实测分布：半径 200~800 全空、1024 仅 2/8 方向有陆地、1280 有 6/8
  ⇒ 任何"固定半径直接落地"都会掉虚空。
