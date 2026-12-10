# 各域已对齐结论（详细判据）

> 从 `.workbuddy-ai/memory/MEMORY.md` 拆出来的，因为 MEMORY.md 超出注入上限会被截断。
> 证据链/实测数据在 `bug_memory.md`；这里只留**判据本身**。

## D. 各域已对齐结论

> 明细/证据链一律在 `bug_memory.md`，这里只留**跨会话仍致命**的判据。

### D1. 植被（㉒/㉖-㉙）
- ★★ `executePlacedRef` 曾丢掉内联 placed 的 `placement` 数组（33 个都是 `block_predicate_filter`）。
- ★★ `sugar_cane.canSurvive` = 下方∈{sugar_cane,#dirt,#sand} 且正下方那层水平邻格有水/霜冰。
- ★★ 双高植物默认 `half=lower`，必须显式设 `upper`；`getName()` **不含属性**，判上下半段只能比 state id。
- ★★ 云杉叶形 `fbu` = **方形只跳 (r,r) 一角**；taiga 族**四变体三 placer**（`fbu` 锯齿 / `fbs` 窄塔·
  字段名 `height`·radius 多一次 RNG / `fbr` 圆形）。
  ★★★ **【#97，2026-11-06 结论翻转】`JSON_VEG` 默认 = `true`**。旧规则"手写路径不能套原版叶几何
  （缺 `freeHeightScan`）⇒ 保持 false"**已过期**：`TreeFeatureVanilla.freeHeightScan` 早已实现，
  且 100 区块对拍真值证明**手写路径才是超量的一侧** —— `spruce_log` 156% vs JSON 93%、
  `short_grass` **1381%** vs 59%，总绝对误差 5232 vs 3908（-25%），空气 IoU 相同，代价 +2.6ms/区块。
  ★★★ **【#98】`simple_block` 的支撑检查必须前置到双高分支之前**：`large_fern`/`tall_grass`/
  `sunflower`/`lilac`/`rose_bush`/`peony` 原先走"先判双高 → 落上下两格 → `return true`"，
  把 `needsSupportBelow` 整个跳过 ⇒ 放进半空（`patch_large_fern` 16 株/区块 vs 真值 3 株）。
  修后 `large_fern` **178% → 61%**。★★ 小样本（25 区块）绝对比值波动极大（151% vs 61%），
  **断言只写相对降幅**，别写绝对 band。
  ✅ **【#110，2026-11-07 结案】`fern` 29%→86%、`short_grass` 49%→92%**：根因是
  **`WORLD_SURFACE_WG` 高度图语义错**。`_WG` = **世界生成期**高度图，在噪声地形生成完就 prime，
  **不包含之后由特征放上去的方块**（树叶/原木/草/花）。
  ❌ 旧实现「从 maxY 往下扫第一个非空气 +1」把树冠当地表 ⇒ taiga 大半列的高度图被抬到树冠上方
  10 格，`random_patch` 的 `y_spread=3` 抖动全部落在半空 ⇒ 成功率只剩 6%（理论上限 25%）。
  ✅ 修法：`PlacementModifiers.colHeight(HM_WORLD_SURFACE)` 跳过"特征方块"
  （`isFeatureBlock`：`leaves`/`log`/`wood`/`_stem`/`sapling`/`mushroom_stem`/`cave_air`/
  `needsSupportBelow`），开关 `HM_WG_NO_FEATURES` **默认开**。
  实测 144 区块：`fern` 110→**324**、`short_grass` 49→**92**、空气 IoU 97.93%→97.92%（无退化）。
  ★★★ **`MOTION_BLOCKING` 不要跟着改**：它没有 `_WG` 变体、按"运行时高度图"语义**应该**算树叶；
  A/B（`-Dcharun.hmMbNoFeatures=true`）实测 `large_fern` 427→427，无收益 ⇒ 默认关。
  ✅ **【#111】`multiface_growth` 六处语义错全部改正**（`glow_lichen` 205.4%→**180.5%**）：
  ① 方向构造序 = **UP(ceiling) → DOWN(floor) → HORIZONTAL(N,E,S,W)**（`Plane.HORIZONTAL` 实测 N,E,S,W）；
  ② **只写一个面**（第一个匹配方向），不是把所有匹配面全设上；
  ③ `getStateForPlacement` 返回 null（该面已存在）⇒ **立即放弃整次调用**；
  ④ 搜索时**每个方向各 shuffle 一次**（`getPlaceDirections(rng, opposite)`，消耗 RNG）；
  ⑤ 搜索 break 允许**穿过已存在的 glow_lichen**；
  ⑥ 扩散是 `spreadAll`（`Direction.allShuffled` + 3 种 `SpreadType`），不是"沿同方向再走一格"。
  ★★★ **`isAir()` 在 1.21 含 `CAVE_AIR`/`VOID_AIR`** ⇒ `c(eoh)` 必须把它们当空气。
  ❌ 残余：`spreadAll` 只做了 `SAME_PLANE` 单步近似（扩散占总放置 31%），
  关掉扩散为 135.7%（`-Dcharun.mfNoSpread=true`）。
  ★★★ **【#112】植被定量基线必须用 324 区块（`ProbeVegParity 24`），144 区块不可靠**：
  同一份代码只换样本，`oak_log` 29.8%→**93.4%**、`moss_block` 0%→**184.1%**、
  `short_grass` 92%→**124.3%**、`large_fern` 61.2%→**70.3%**、`glow_lichen` 180.5%→**157.3%**。
  原因：`rarity_filter` 类 1/N 门控在 144 区块只有 ~29 次采样（sd ±15%），小总量方块甚至整段为 0。
  ✅ **`large_fern` 已查明不是 bug**：每株严格 **2.00** 块（`ProbeLargeFern` 平整草地 134 株/268 块）、
  每次调用 12.3 株（真值反推 12.1）；差的是调用次数，且逐区块分布因 `setFeatureSeed` 的 `idx`
  不同而**不可比**（真值 28/0 ↔ 我方 0/34 成对反相）。
  ✅ **`Biome` 过滤器已排除**：`ProbeBiomeAt` 实测地表列 **96.97%** 与区块群系一致。
  ✅ **【#113】叶/干比偏高已修**：原版 `FoliagePlacer.placeLeavesRow` 走 **`shouldSkipLocationSigned`**
  （`fbo.b`），**先把坐标折成 `abs(dx)`/`abs(dz)`（`doubleTrunk` 时 `min(|dx|,|dx-1|)`）再调子类谓词**
  ⇒ 子类那句 `dx == radius && dz == radius` 实际是 **`|dx| == r && |dz| == r`**，即 **剔 4 个角**。
  旧实现只剔 1 个角 ⇒ 每行多 3 片叶子。实测 `spruce_leaves` 118.5%→**100.4%**、
  `oak_leaves` 140.3%→**91.8%**、空气 IoU 97.97%→**98.07%**、总绝对误差 4031→**2054**。
  ★ 每片叶子都 `foliageProvider.sample(rng)` ⇒ 叶子数变会移动 RNG 流（`spruce_log` 98.5%→102.3%）。
  ❌ 同一 bug 仍在 `bush`/`cherry`/`acacia`/`dark_oak`/`mega_pine` 的 row 助手里（缺对应真值区域，未修）。
  ✅ **【#114】`pointed_dripstone` 84→0**：`DripstoneGenerator`（手写近似）原本**每个区块无条件**跑，
  而原版滴水石只在 `dripstone_caves`（`large_dripstone` step2 + `dripstone_cluster`/`pointed_dripstone` step7，
  都挂 `biome` 修饰器）⇒ 已加 `biomeAt(x,y,z)` 群系门（**门必须在 RNG 抽取之后**，`biome` 是链尾）。
  ✅ **【#115】地下 3D 群系 = 逐列 100% 一致（原"84%"是探针 bug）**。三条独立取证：
  ① **参数表**：`block/vanilla_biome_params.txt`（`VanillaBiomeParams` 导出 **7593** 条）与
  我方 `OverworldBiomeBuilder.buildParameters()` **逐行不一致 0、集合差 0**（顺序也一致）；
  ② **气候六元组**：`VanillaClimateAt2`（必须走 `RandomState.create(settings, noiseLookup, seed)`
  再取 `sampler()`；只拿 `NoiseRouter` 直接 compute 会因 `NormalNoise` 懒加载为 null 而全 0）
  实测 1152 点六参数**全部差 0**；③ `fillBiomesFromNoise`（`eqf.a`）的 y 约定与我方三段一一对应。
  ⇒ 实测 y=60/20/0/−20/−40/−60 **各 9216/9216 = 100%**，双方分布逐类相同
  （`beach 5184 / lush_caves 32 / river 8160 / taiga 41920`）。
  ★★★ **解真值 `sections[].biomes` 的两个坑**（一次踩两个，见 #115）：
  ① `sections[].Y` 是**绝对截面坐标**（-4..19），不是"从 minY 起的序号"（`(y+64)>>4` 会把 y=0 读成 Y=4）；
  ② `biomes` 容器是 **4×4×4 = 64 项**，索引 `(qy<<4)|(qz<<2)|qx`，不是 16³ 方块索引。
  判据：`data.length` 必须等于 `ceil(64 / (64/bits))`，越界即解码错（旧代码越界后静默 `pal.get(0)`，
  把"真值分布"退化成"pal[0] 占比"，84% 就是这么来的）。
  ✅ **【#116】`vegetation_patch` 的 `depth` 是 `IntProvider`**（`ezm`：`fbb.f.a(random)`）：
  `moss_patch_ceiling.json` 用 `uniform(1,2)`，旧代码 `cfg.get("depth").getAsInt()` 抛
  `UnsupportedOperationException` 被 `place()` 的 catch 吞掉 ⇒ **整条天花板苔藓 patch 从未跑**，
  连带它的 `vegetation_feature`(`cave_vine_in_moss`) 也从未跑 —— 这才是 `cave_vines` 恒 0 的真因。
  同时按字节码改正：地基判据 `isFaceSturdy(UP/DOWN)` 查表（地板 UP、天花板 DOWN）、
  补 `isEmptyBlock(地面上方格)`、`placeGround` 比 **Block** 且命中时**不下移**。
  实测 324 区块 `moss_block` 184.1%→**140.9%**、`big_dripleaf` 325%→**150%**、
  `cave_vines` 0→**17**、`cave_vines_plant` 0→**37**，空气 IoU 不变。
  ★★★ **比值型指标先看绝对量**：`moss_block` 301 / `big_dripleaf` 4 / `cave_vines` 8（324 区块）
  ⇒ 这些百分比是小样本噪声，**不能当收敛判据**；收敛判据应是"机制是否跑起来 + 结构是否对"。
  ★★★ **【#135】`depth` 必须每列采样一次**：`ezm` 的**第 1 趟列循环**里
  `depth = fbb.f.sample(random)` + `extraBottomBlockChance` 再掷一次，紧跟 `placeGround`；
  第 2 趟才遍历 `Set<BlockPos>` 按 `vegetationChance` 放植被。旧实现整片只采 1 次
  ⇒ 一片 N 列少 N-1 次抽取 ⇒ 该区块**后续所有特征**随机流错位。
  ★ 对 `depth` 为**常量**的配置（`moss_patch`=1、clay pool=3）常量 provider 不抽 ⇒ 随机流无影响，
  只影响 `moss_patch_ceiling`（`uniform(1,2)`）。**结构判据**：真值有 45 块"苔藓叠苔藓"
  （深度 2 的上层），旧实现恒 0。红测 `-Dcharun.legacyVpDepth`，用例 `vpdepth`。
  ★★ 修好后总量指标反而更差（`moss_block` 157%→182%）：因为深度真的生效了，而**片数本身偏多**
  （`vegetation_patch` 17 次 vs 真值约 4~5）—— 两者是独立缺陷，不能为了指标好看退回错行为。
  ✅ **【#119】`glow_lichen` 157.3% → 94.1%**：根因是**搜索阶段沿方向走了 `search_range`(=20) 格**，
  而原版 `eyp.a(...)` 用的是 `mutable.setWithOffset(pos, d)`（**2 参**，`is$a.a(Ljy;Liz;)`）——
  外层 `for (i < search_range)` 每轮都把位置**重设成同一个 `pos+d`** ⇒ 等价于**每方向只探一格**，
  `search_range` 在 1.21.11 的 `place()` 里是**死参数**。候选点 121 → 7，簇数 959 → **637**（真值 702）。
  同时改正扩散：调用点是 `spreadFromFaceTowardRandomDirection`（**有 RNG**、每次最多 1 块）、
  `stateCanBeReplaced`（**不含水**）、3 种 `SpreadType`（第一个通过即返回）。
  ★★★ **经验判据**：某 `int` 字段只被当循环上限、循环体里位置每轮重设 ⇒ 整个循环是死的；
  候选点数量差一个量级时先怀疑空转循环。
  ★★★ **不要用"数字变好"验证语义假设**（扩散失效那版 113% 看着最准，但依据是错的）。
  ★★★ **【#121】植被基线必须"整片区域生成完之后再统计"，不能逐区块即时计数**：
  `patch_*` 的 `xz_spread=7`、树冠、`multiface` 扩散、结构包围盒**都会写到区块外**
  （实测 `patch_large_fern` 成功 621 株里 **164 株 = 26.4% 落在区块外**）。
  逐区块"生成完立刻数中心区块"时，落进**已统计过**的邻区块的方块永远数不到 ⇒ **单向低估**。
  同一片 324 区块、同一份代码：即时计数 937 vs 全区域生成后重读 **1100（+17.5%）**，
  且"被后续区块吃掉"只有 **2 块** ⇒ 差的全是计数漏掉。
  `ProbeVegParity` 已改两遍计数；红测 `-Dcharun.vegOnePass=true` 复现旧口径（判别力已证）。
  **修正后 324 区块基线**（IoU 98.06%）：`fern` **101.3%**、`oak_leaves` **97.3%**、
  `spruce_leaves` **104.7%**、`glow_lichen` **95.7%**、`seagrass` **93.3%**、`tall_seagrass` **88.9%**、
  `kelp` **97.2%**、`large_fern` **83.7%**、`oak_log` **79.1%**；
  过量项（以前被低估掩盖）：`short_grass` **145.3%**、`moss_block` **157.5%**、
  `birch_log`/`birch_leaves` **167%**、`cave_vines` 25/8、`cave_vines_plant` 50/13。
  ★★★ **【#122】树的"可替换"判定必须查 `#replaceable_by_trees`，不能按方块名后缀猜**：
  原版 `TrunkPlacer.validTreePos`（`fca.a` → `ezj.d`）= `isAir() || is(#replaceable_by_trees)`，
  而该标签**第一项就是 `#minecraft:leaves`**。旧实现用
  `endsWith("_grass")||endsWith("fern")||endsWith("flower")||contains("sapling")||contains("carpet")||equals("snow")`
  ⇒ **树叶不算可替换** ⇒ `FancyTrunkPlacer` 的分枝逐格检查必然失败 ⇒ 整个 attachment（6 根原木 + 一顶树冠）被丢弃。
  修后分枝原木 15→18（真值 64）、`oak_log` 746→**749**、`oak_leaves` →**7244**。
  ★★ 判别项要选**真的被漏掉**的：`large_fern`/`tall_grass` 被旧 `endsWith` **巧合覆盖**，
  拿它们做红测会直接 FAIL（A6）。
  ✅ **【#123】群系特征清单 409/409 条与原版完全一致**（`ProbeBiomeFeatures` +
  `block/vanilla_biome_features.txt` + 用例 `biomefeat`，含两项判别力自检）
  ⇒ **`short_grass` 145.3% / `moss_block` 157.5% 不是"某群系多登记了特征"**，
  只能去 placement 链或 `simple_block` 语义里找。
  ★★ `patch_grass_taiga_2` → `patch_taiga_grass` 的 `to_place` 是
  **`weighted_state_provider{short_grass:1, fern:4}`** ⇒ taiga 草 patch **80% 产出 `fern`**
  （calls=218 / tries=6976 / blocks=1103 ⇒ short_grass≈221、fern≈882）。
  ✅ **【#134】`simple_block` 的支撑判定已改为原版 `canSurvive`**：`VegetationBlock`（`ejg`）家族
  （草/蕨/双高/花/树苗/灌木）判据 = **下方 ∈ `#dirt` ∪ {farmland}**（字节码 `ejg.b` →
  `bdp.ae`=`BlockTags.DIRT`、`dzs.cZ`=`Blocks.FARMLAND`）。旧的"任意固体顶面"
  （`hasSolidTop`）会往沙滩/石头/砂砾上放草 —— `beach` 群系 `short_grass` 真值 **0** / 旧实现 **26**。
  ★★★ **白名单必须按家族分开**：蘑菇 `#mushroom_grow_block`、仙人掌 `#sand`、
  枯木 `#dead_bush_may_place_on`、甘蔗自带规则、下界根须 `#nylium` 系、附着类不要求支撑。
  红测 `-Dcharun.legacySoilSupport=true`；用例 `vegsoil`（22 项，红测 9 FAIL）。
  ★★★ **改成"更严"的判据后总量反而上升 ⇒ 先查判据自己写错**（本轮 `hasDirtSoil` 参数
  语义写成"下方坐标"、调用处又 `y-1` ⇒ 查了 `y-2` ⇒ 全拒 ⇒ 空出来的位置被**后面的**
  patch 占走，`short_grass` 反涨到 184.9%）。
  ★★★ **【#136】每区块只跑「3×3 邻域出现过的群系」登记过的 placed 特征**（`eqg.a` 的 Branch B：
  `ChunkPos.rangeClosed(cp,1)` → 每个邻区块 `for (sec : chunk.getSections()) sec.getBiomes().getAll(set::add)`
  → 并集每 step 的特征 → 映射成**全局下标** → `Arrays.sort` 后按序 `setFeatureSeed(seed,index,step)`）。
  ★★★ **群系集合必须枚举 section 调色板，不能点采样**：按 minY 角落点采样会漏掉地表群系
  （`spruce_log` 102.7%→81.4%、`tall_grass`→0、`moss_block`→0）。
  红测 `-Dcharun.globalFeatures`，用例 `biomeselect`。★ 本区域实测**指标不变**（群系并集几乎覆盖全部特征）
  ⇒ 它是架构对齐 + 省工，不是"某方块过量"的解药。

  ★★ `ProbeTrunkStats`（按 `axis=y` 极大连续段）是分离"树少了"与"树干短了"的利器：
  实测 `spruce_log` **102.9% 且均长 6.99 vs 7.01**（结构完全正确）、`oak_log` 根数 80.4%、
  `birch_log` 165.2%；真值有 13 棵段长 7~12 的高橡树（`fancy_oak`），我方 7 棵。
  ✅ **【#117】`fallen_tree` 已实现**（原版 `exw`）：旧代码把它丢给 `TreeFeatureVanilla` ⇒ 读
  `trunk_placer` 得 null 抛 **NPE**（被 `place()` 的 catch 吞掉）⇒ `fallen_birch/oak/spruce_tree`
  **从未生效**。语义：`placeStump` → `dir=Plane.HORIZONTAL`（N,E,S,W）→ `len=log_length.sample-2`
  → `start=relative(dir,2+nextInt(2))` → `setGroundHeight`（上移1、最多下移6）→
  `canPlaceEntireFallenLog`（逐格 `validTreePos`，下方非坚实连续 >2 格即失败）→
  每格 `setValue(AXIS, dir.getAxis())`。★ `place()` **恒返回 true**。
  实测 324 区块 `oak_log` 742→743 ⇒ **倒木极少触发，`oak_log` 缺口与它无关**。
  ★★★ **`birch_log` 167% / `moss_block` 140% 这类指标不是干净指标**：绝对值只有几百块，
  且处在"~88% 尝试失败"的成功率级联里，百分比会被级联放大 ⇒ **不能当收敛判据**。
  ✅ **【#118】`birch_log` 已证伪为噪声**（`-Dcharun.selTrace=true` + `ProbeTreeChunks`）：
  ① 同一批区块（`birch_log` 相关 **0.713**、`oak_log` **0.698**）；
  ② **成功率几乎相同**（oak 62.9% / birch 61.9% / spruce 65.0% / pine 60.3%）⇒ 空位检查没问题
  （`freeHeightScan` 与 `ezj.a(dwu,int,is,fay)` 逐条一致；★★ `TwoLayersFeatureSize.getSizeAtHeight`
  就是 `h<limit?lower:upper`，**没有**"上端归零"项）；③ 选择分布对（birch 24.0% vs 期望 19.95%，1.6σ）。
  换算成树：真值 ≈172 / 我方 ≈165（**-4%**），birch 树 22 vs 39 都在 n≈170 的噪声内（±5.2）。
  ★★★ **解 `block_states` 一律委托 `WorldgenParityAudit.decode`**：方块容器位宽是 **min 4 bits**
  （`RegistryHelper.computeBpeForRead`），自己写 `max(1, ceil(log2(n)))` 会在 palette 2..16 项时整段解错
  （把真值 `oak_log` 数成 1136，正确 943）。`biomes` 容器才是 **min 1 bit**。
  ★★★ **#99 诊断结论（`glow_lichen`）**：`ProbeLichenY` 按"相对地表深度"分桶 ⇒
  `surface_relative_threshold_filter(max=-13)` **过滤器正常**（浅层违规 1/42），
  过量在**中等深度**（d=14..33 真值 6 / 我方 23）⇒ 是**成功率**（1.6% vs 3.1%），
  不是"放行太多"。可疑点：`tryLichen` 缺原版 `neighbour.isFaceSturdy(...)`。
  ★★ **`spruce_leaves` 的定位方式**：区块级总量算不出（log 93% 说明树数对），
  必须**单棵树对拍**（`tmp-truth` 原版 `TreeFeature` harness 逐格 diff）。叶/干比 9.56 vs 7.84（+22%）。
  回归护栏：用例 `vegparity` 10 项（C3 是缺口回归带）。
  ★ 定位工具：`-Dcharun.featureTrace=true` 打印每区块每 step 的 `<placed> exec=N blocks=M`；
  `ProbeLichenY` 打印单方块按深度的分布。
- ★★ 地被 taiga 草丛 1:4、花 `rarity_filter 32`；树密度 `≈64/count`、**原版树无最小间距**。
- ★★ 群系图**是对的**（同口径 99.83%）；真值群系数在 `sections[i].biomes`；
  `getBiome(rx,rz)` 的 `biomePerColumn` **从未填充**，必须用 `getBiome(rx,y,rz)`。
- ★★ 海草/海带群系门**逐列**；`count` 是**总尝试数不是每列**。
  ★★★ **【#120】`seagrass` 82% 是"链末端指标"，不是海草 bug**：324 区块分解
  调用 2176（期望 2272 ✓）→ 拒绝 315（**284 是 ±7 偏移撞同一列**、25 陆地、6 kelp）→ 成功 1857
  → 存活 1623（234 被后续特征覆盖），真值 2000 株。缺口全在**随机流依赖的碰撞/覆盖**上。
  `seagrass` 是 step 9 特征链**末端**（前面约 30 条），上游任何偏差都会传导 ⇒ 不能当收敛判据。
  ★★★ **判据：先把链首指标（`glow_lichen`）收敛到 ~100%，再谈链末端。**
  ✅ 已修一处语义：`ezd` 里 `bl = true` 在 `if (canSurvive)` 内**无条件置位**（高草放不下也返回 true）。`freeze_top_layer` 的 `colHeight`
  返回 **`y+1`**；「结冰」与「落雪」是两个独立判定。

### D2. 结构（㉚/㉝-㉟）
- ★★★ **改结构前先确认文件在活跃管线上**：`worldgen/structure/MineshaftGenerator.java` 是**死代码**，
  活跃实现在 **`worldgen/structure2/`**。
- 矿井已修：栏杆 2 格→1 格、删交叉口四角木柱、`fillColumnDown` 改"先探路再整体填 / 20 格放弃"。
  ✅ **#48 结案**：支撑柱 `fhs$a.c` = `fillPillarDownOrChainUp` 有 **4 处语义错**，全部按字节码改正 ——
  ① 填充区间 `[y0-d+1, y0)` **右端开**（旧含 y0 ⇒ 每柱把一块地板木板换成原木）；
  ② 向下继续条件**只认 `isAir()`**（旧用 `isReplaceable` ⇒ 穿过水层继续找地基）；
  ③ 地基判据 `state.isFaceSturdy(UP)`（旧"非可替换" ⇒ 蛛网/铁轨/栏栅/树叶/玻璃上照样立柱）；
  ④ **向上分支**（旧完全没实现）：天花板 `canSupportCenter(DOWN) && !(block instanceof FallingBlock)`
  ⇒ `y0+1` 放栏栅、`[y0+2, y0+d)` 填 **`iron_chain`**（`dzs.fE`）。
  ★ `down` 与 `up` **同一轮同时推进**（先 down 后 up，命中即 return），有效扫描上限 down 21 / up 51。
  实测（1024 区块）`oak_log` 9280→**8241**、`oak_planks` 6108→**6383**、`iron_chain` 2→**759**，
  log/planks 1.52→**1.29**；柱长峰值 4~6 与真值同形。
  ❌ 柱**数量**仍偏多（归因 ㉞ ④：走廊更常悬在洞穴空腔上；且真值档结构层不可信）。
- ★★★ **新增运行时真值表 `block/vanilla_sturdy.txt`**（29671 个 state，
  `S <id> <isFaceSturdy(UP)> <canSupportCenter(DOWN)> <instanceof FallingBlock>`）⇒
  `BlockStateHelper.faceSturdyUp / canSupportCenterDown / isFallingBlock`。
  ★★★ **同一方块不同方向可以完全不同**：`oak_fence`/`iron_chain`/`oak_stairs`/底半砖 = (UP false, DOWN true)，
  顶半砖/双半砖 = (true,true)，`cobweb`/`rail`/`water`/`leaves`/`air` = (false,false)。
  ⇒ **凡是"能不能站上去 / 能不能挂东西"的判据都必须查这张表**，禁止用 `isSolidOpaque` 之类名字启发式。
- ★ `MineshaftType.NORMAL` = (log `dzs.X`, planks `dzs.n`, fence `dzs.ex`)；`dzs.fE` = **IRON_CHAIN**。
- ★★★ **"某结构是否生成"的判据必须同时排除三件事（#90 结案，三次栽跟头）**：
  1. **判据方块是否地形自带** —— `mud_bricks` 503 是红树林沼泽自带的，`terracotta` 也对不了；
  2. **度量环境是否真的走生成路径** —— 无头 FarmTest **不走 `placeFeatures`**
     （`registerStructuresForChunk` 0 次调用）⇒ 任何 jigsaw 结构都不落位；
     只有 **`StructureAudit`** 走真实路径；
  3. **采样是否恰好落空** —— `StructureAudit` 的 `maxAnchorsPerSet` **默认只有 3**，
     必须用第 4 个参数覆盖，且**换种子复核**。
  **正确用法**：`StructureAudit <seed> <radius> <dimFilter> <maxAnchors>`，
  第 3 参数按 `dim.key.contains(only)` 匹配（传 `""` = 全部维度）。
  **实测**：种子 42 → `trail_ruins 锚点=36 实例=1 落位方块=2992`（**正常**）；
  种子 1234567 → 实例 0（该种子采样锚点群系全不匹配，**属原版行为**）。
- ★★ **`processor_list` 此前完全不应用**：`template_pool` element 的 `processors` 被忽略。
  `ProcessorList` 已实现（`rule` 支持 `random_block_match` 的 **`tag`** 形式 + `block_rot`
  + `protected_blocks`），接在 `SinglePoolElement.place` 与 **`placeClipped`** 两处
  —— **后者才是实际生成路径**（只改前者等于没改）。
  ★★ **默认关闭**，`-Dcharun.structureProcessors=true` 开启：启用会改变所有 jigsaw 结构方块，
  实测村庄地板贴合率 60%→59%、锚点数量也变。
  ★★ `processors` 可能是**内联对象**，`getAsString()` 抛异常会**吞掉整个池**
  （村庄 `village/common/animals`/`sheep`/`butcher_animals` 三池丢光，动物全没）
  ⇒ 必须 `elem.get("processors").isJsonPrimitive()` 判一下。
- ★★★ **容器延迟加载必须"先置 `loaded` 再加载"（#91）**：`loadXxxFromBE` 内部会
  `WorldManager.getChunk` → `convertNbtToChunk` → 回调同一个容器访问器；
  `loaded` 若在加载**之后**才置位就会**无限递归**（实测 `StackOverflowError`）。
  5 个点全部中招：campfire / dispenser / chest / furnace / brewing。
  ★★ **做区域级度量前，先确认"读一片区块"本身是安全的** —— 这个递归潜伏很久，
  因为之前所有用例都是"点查"（单个方块/单个容器），从不扫一片区域。
- ★ **`ProcessorList` 的随机源用方块坐标派生**（`WorldgenRandom(XoroshiroRandomSource(h))`）
  而非共享世界随机流，保证结构重复放置**幂等**（同格每次结果一致）。


### D3. 方块域（㊲-㊹）—— 轴①..④ 全部结案
- ★★★ **state id / 属性表 / 硬度·发光·抗爆 全部 100% 对齐**：1166 方块 / 29671 state，id 无空洞；
  777 个有属性方块的属性名/声明顺序/值域**含顺序**/默认值 各 0 不一致（顺序即 state id 内权重）；
  参考 `block/vanilla_blocks.txt`、`block/vanilla_block_meta.txt`。`BlockStateHelper.propsOf` 已加。
- ★★★ **#49 抗爆**：原版 91.1% 抗爆 ≠ 1.0，旧硬编码 `default 1.0f` ⇒ 改查
  `BlockManager.getExplosionResistance`（`>=1e6 ⇒ -1.0` 射线终止）。★ `obsidian` 只有 **1200**。
- ★★★ **#50 光照不透明度必须逐 state**（10128 个 `waterlogged=true`、203 个活塞伸出态）：
  `LightEngine.loadVanillaLightBlock` 读 `block/vanilla_light_block.txt`（**运行时依赖**），
  `-Dcharun.jsonLightTable=true` 回退。★ 比"不透明度"要按**行为等价**比裸值
  （项目 `level-max(1,op)` 与原版同形，`op=0/lb=1` 在方块光上等价）。
- ★★★ **#51 放置朝向**：`BlockPlaceContext` 需真实 `Level`（class 无法桩化）⇒ 用「CFR 依赖分类 vs
  敏感性差分」。修 `_slab`/`_door`/`_fence_gate`/`_bed`/`anvil`/`cocoa` 6 族 ⇒ MISS-H 91→35、
  MISS-F 65→3，剩 35 个全 LOOK 类（需**俯仰**，API 结构性缺口）。
  ★ 四个假阳性：CFR 只认 `$$0`；必须沿继承链上溯；必须同时变 `p.yaw`；不能固定 face 测 yaw。
- ★★★ **#52 支撑需求**：`LevelReader`(`dwr`) 是接口 ⇒ `Proxy` 桩化（`a_`/`b_`）无世界跑原版。
  逐方块表 `block/vanilla_needs_support.txt`（319 条，**运行时依赖**）**默认启用**
  （`-Dcharun.legacySupport=true` 回退）。`hasSupportState` 四路：`half=upper` 看正下方同方块 /
  `hanging`·`attachment=ceiling` 看上方 / `endsWith("wall")`·`face=wall` 看 `facing` / 其余看下方；
  `lily_pad` 看水冰。★★★ **必须传 `placeStateId` 不是 `targetStateId`**。
  ★ 钟 `facing` 指向**墙内**；`attachment` 值域 `floor/ceiling/single_wall/double_wall`。
- ★★★ **#53 红石导体逐 state**：`block/vanilla_redstone_cond.txt`（`R <id> <0|1>`，**只有两个空格**，
  别照搬光照表的三字段解析 ⇒ 曾整表解析 0 行）；`2`=未列出 ⇒ 回退方块级表；
  `-Dcharun.legacyConductor=true` 回退。用例 `conductor` 两段：A 160 个 state 独立硬编码（真红测）
  / B 29671 全表 / B2 引擎答案与方块级表差集必须 = 226（★ 别拿文件期望值比，恒 226 = 零判别力）。
- ★★★ **#54 红石信号输出（`getSignal`）逐 state**：`block/vanilla_signal.txt`
  （`S <id> <6×弱> <6×强>`）。修观察者朝 `opposite(facing)`（180° 翻转）、粉朝下输出、
  6 族电源未认（`detector_rail`/`tripwire_hook`/`lightning_rod` 族/`target`/`sculk_sensor`/
  `calibrated_sculk_sensor`/`lectern`）⇒ 4461→0。纯函数 `signalToState(state,dirIdx)`，
  `-Dcharun.legacySignal=true` 回退。
  ★★★ **方向对齐必须双跑标定**（恒等 vs 翻转）：光读字节码会绕晕（`getDirectSignalTo` 传
  `pos.below()+DOWN`，与重复器语义读起来矛盾）；实测恒等下 10 个方块全 0 不一致、翻转下重复器错 64。
  ★ 粉**水平输出在桩化世界不可比**（原版用世界邻居重算 `getConnectionState`）⇒ 用例跳过。
  ★ `lectern` 判据是 `powered` 不是 `has_book`；`calibrated_sculk_sensor` 是"全向除 facing"。
- ★★★ **#55 强充能（`getDirectSignal`）逐 state**：`strongSignalTo(state, dirIdx)`，
  ★★★ **`dirIdx` 含义与弱信号相反**（弱 = 旅行方向；强 = 从被充能方块指向电源，
  依据 `getDirectSignalTo` 的 `pos.below()+DOWN` 成对同向）。旧实现拿弱信号当强信号 ⇒
  `redstone_block`/阳光传感器/靶子会强充能邻居、拉杆/按钮/压力板强充能六向。
  ★ 火把与红石粉的强充能**整体归零**（火把两种方向读法各与一条硬约束矛盾；
  粉只能弱充能），`directSignalTo` 里 `continue` 跳过。
- ★★★ **#77 比较器模拟输入**：`containerAnalogSignal(x,y,z)`（已改 public，供测试直读）。
  原版入口是 `BlockStateBase.getAnalogOutputSignal(state, level, pos, dir)`，各块类覆写
  `protected int a(eoh, dwo, is, iz)`。
  ★★★ **三个 4 参 `a(...)` 只差参数类型**：`(eoh,dwo,is,iz)` = getAnalogOutputSignal（Level）、
  `(eoh,dvt,is,iz)` = getSignal（LevelReader）、`b(...)` = getDirectSignal。判据是反编译
  `ComparatorBlock.getOutputSignal`（`ebb.b`）看它调哪个。
  | 方块 | 公式 | 值域 |
  |---|---|---|
  | `cake` | `(7 - bites) * 2`（**反向**） | 14,12,10,8,6,4,2 |
  | `composter` | `level` | 0..8 |
  | `beehive`/`bee_nest` | `honey_level` | 0..5 |
  | `water_cauldron`/`powder_snow_cauldron` | `level` | 1..3 |
  | `lava_cauldron` | **常量 3**（没有 level 属性） | 3 |
  | `respawn_anchor` | `floor(charges/4*15)` | 0,3,7,11,15 |
  | `end_portal_frame` | `eye ? 15 : 0` | 0/15 |
  | `chiseled_bookshelf` | 最高占用槽位 + 1 | 0..6 |
  开关 `-Dcharun.legacyAnalog=true` 回退（只认容器）。
  ✅ **唱片机（#78）**：`jukeboxSignal()` 读 BE 的 `RecordItem` → `block/vanilla_jukebox.txt`
  （21 张唱片 → 曲子 `comparator_output`）。★ 输出**每首曲子不同**（5→15、relic→14、13→1），
  不是"有唱片就 15"。
  ★★★ **`JukeboxPlayable.song()` 返回 `EitherHolder`(`dku`) 不是 `Holder`(`jd`)** ——
  当 `jd` 调 `unwrapKey` 会抛 `IllegalArgumentException`，被 catch 吞掉 ⇒ **导出 0 条**（假绿灯）。
  曲目是数据包注册表，harness 里只能 `unwrapKey()` 拿 key，不能取值。
  ❌ 未做：`lectern`（页码）/`decorated_pot`（**1 槽 Container 满度公式**，不是碎片数）/`crafter`/
  `beacon`/`command_block` —— 都需要方块实体或额外注册表。
- ★★★ **#79 活塞**：两处都换掉了"名字后缀猜"。
  - **破坏必掉落**：原版 `moveBlocks` 对 `PushReaction.DESTROY` 走 `level.destroyBlock(pos, true)`
    —— 第二个参数 **true 就是掉落**。项目曾只 `setBlock(air)`。
    现由 `NetworkHandler.blockDropsOf(name,state)`（走 #66 战利品表）+ `dropDestroyedBlock()` 生成 ItemEntity。
  - **推动反应逐 state**：`block/vanilla_piston_reaction.txt`（**29671** 个 state，
    `P <stateId> <ordinal>`，0=NORMAL 1=DESTROY 2=BLOCK 3=IGNORE 4=PUSH_ONLY）。
    取法 `BlockStateBase.r()`（= getPistonPushReaction，值来自 `Properties.v` 缓存）。
    分布：NORMAL 22669 / **DESTROY 6847** / BLOCK 13 种 / **PUSH_ONLY 16 种带釉陶瓦**。
  ★★★ **三个反直觉（都被真值打脸过）**：
  ① **`rail` 是 NORMAL（可推）**，不是 DESTROY；② **`obsidian`/`bedrock` 是 NORMAL** ——
  不可推靠 `PistonBaseBlock.isPushable` 的另一套判断（项目 `PISTON_IMMOVABLE` 集合覆盖）；
  ③ **`slime_block`/`honey_block` 是 NORMAL**（粘性活塞**能**拉回），真正的 PUSH_ONLY 是 16 种带釉陶瓦。
  开关 `-Dcharun.legacyPistonReaction=true` / `-Dcharun.legacyPistonDestroy=true`。
- ✅ **挖掘耗时（#82）**：`BlockManager.getBreakSeconds(block, item, efficiency)`。
  ★★★ 原版 `Player.getDestroyProgress`：
  `f = 正确工具 ? 等级速度 : **1.0**`；`if (f > 1) f += eff² + 1`；
  `秒 = hardness × (canHarvest ? 1.5 : 5) / f`。
  ★★★ **`canHarvest` = 类别 + 等级**（`heldTier >= requiredTier`），等级不够时**工具速度完全不生效**。
  旧实现只比类别 ⇒ 木镐挖钻石矿 2.25s（应 15s）、石镐挖黑曜石 18.75s（应 250s）。
  ★ `getRequiredTool` 的硬编码清单有错：`furnace`/`smoker`/`blast_furnace` 被归成 **axe**（原版镐）。
  开关 `-Dcharun.legacyBreakTime=true`。
  ✅ **剑速 + 环境惩罚（#85）**：原版 `SwordItem.getDestroySpeed` = 蛛网 **15.0** /
  `#sword_efficient` **1.5**（该 tag 第一项是嵌套的 **`#minecraft:leaves`**，必须递归展开）/
  其余 1.0。原版 `Player.getDestroySpeed` 末尾：水下（无水下速掘）`/= 5`、悬空 `/= 5`，**可叠加 /25**
  ⇒ `BlockManager.environmentFactor(inWater, onGround, aquaAffinity)`。
  ★★ **`toolCategory()` 必须认 `sword`** —— 漏了它 `canHarvest("cobweb", 剑)` 恒 false，
  蛛网按"不对工具"算 5 倍（4 秒 vs 0.4 秒）。
  ★ **蛛网硬度是 4.0**（不是 0.5）。
  开关 `-Dcharun.legacyBreakEnv=true`。
- ✅ **方块音效（#84）**：`block/vanilla_block_sound.txt`（**1166** 个方块，
  `S <block> <break> <step> <place> <hit> <fall>`）。取法 `BlockStateBase.getSoundType`(`eog$a.A`)
  → `SoundType`(`ehs`) 的 5 个私有 `SoundEvent` 字段。
  ★★ **`intentionally_empty` 是裸值**（没有 `block.` 前缀/`.break` 后缀），按后缀过滤会让
  水/岩浆发出 `minecraft:intentionally_empty`。1166 里正好 3 个无音效 ⇒ 有音效 **1163**。
  ★ 破坏/放置各播一次：音量 1.0、音调 `0.8 + rand*0.4`。开关 `-Dcharun.legacyBlockSound=true`。
  ❌ `step`（踩踏）/`hit`/`fall` 尚未接线。
- ★★★ **凡是"按方块名建表"的原版谓词，先问"原版是不是 per-state"**：per-state 的有
  `getLightBlock` / `canSurvive` / `isRedstoneConductor` / `getSignal`；
  方块级够用：`destroyTime`/`resistance`/`emitLight`。
- 用例：`blockstates`(9)、`blockmeta`(11)、`lightblock`(9)、`placedeps`(11)、`support`(13)、
  `conductor`(6)、`signals`(3)。★ `air` 默认态 id 就是 **0**，判"缺失"不能用 `<=0`。


## D5. 物品域（#63）

- ★★★ **原版物品元数据是"逐物品数据表"，不能用名字前缀推**：`iron_` 同时命中工具、盔甲、锭、块、
  矿石、刷怪蛋、栏杆、门。旧实现 `if (n.startsWith("iron_")) return 250;` 一次错 33+18 个物品。
- 权威导出：`tmp-truth/harness/ItemMetaDump.java` → `block/vanilla_item_meta.txt`（**1505 项**）
  格式 `I <itemId> <name> <maxStackSize> <maxDamage> <damageable> <nutrition> <saturation> <canAlwaysEat>`。
  ★ 取法：`BuiltInRegistries`(`mi`).`ITEM`(`h`) → `Item.getDefaultInstance()`(`dlp.m`) →
  `ItemStack.getMaxStackSize`(`k`)/`getMaxDamage`(`p`)/`isDamageableItem`(`m`)；
  `DataComponents`(`ki`).`FOOD`(`y`) 组件 → `dhf.a/b/c`。
  ★ 混淆名：`Registry`=`jq`、**`Identifier`=`amo`**（1.21.11 起 `ResourceLocation` 已改名）、
  `DataComponentType`=`kh`、`Item`=`dlp`、`ItemStack`=`dlt`。反射**不能**用 deobf 全名。
- ★★ **真值 id 与项目 `json/1.21.11/items.json` 的 id 逐条一致**（max 1504 无空洞）⇒ 可按 id 建 `int[]`。
- ★★ **盔甲耐久 ≠ 同材质工具**：皮革 55/80/75/**65**、锁链 165/240/225/**195**、铁 165/240/225/**195**、
  金 77/112/105/91、钻石 363/528/495/429、下界合金 407/592/555/481、海龟壳 275、狼铠 64。
  工具/武器：木 59、石 131、**铜 190**、铁 250、金 32、钻石 1561、下界合金 2031；
  `mace` **500**、`brush` 64、`trident` 250、`shield` 336、`elytra` 432、`bow` 384、`crossbow` 465、
  `fishing_rod`/`flint_and_steel` 64、`shears` 238、`carrot_on_a_stick` 25、`warped_fungus_on_a_stick` 100。
- ★★★ **同一个量只能有一份实现**：`NetworkHandler.getMaxDurability` 与 `MenuUtil.getMaxDurability`
  曾各一张表且互相矛盾（`mace` 250 vs 0、盔甲 250 vs 165）。现两者都委托
  `BlockManager.getMaxDurability`，用例 B3 断言两处答案一致。
- 运行时依赖表：`block/vanilla_item_meta.txt`；开关 `-Dcharun.legacyItemDurability=true` 回退旧前缀实现。
- ✅ **战利品组件（#69）**：`LootTableLoader.LootEntry` 携带 `damage`/`enchants`/`potion`/`customName`，
  由 `set_damage`/`set_potion`/`set_name`/`set_enchantments`/`enchant_randomly`/`enchant_with_levels` 填充。
  ★★★ **`set_damage` 的 `damage` 是比例**（0..1）⇒ 实际损耗 = `floor(maxDurability * ratio)`，
  上限 clamp 到 `max-1`。
  ★★ **`Enchantments`（`json/1.21.11/enchantments.json` 43 项）**：按 `weight` 加权；
  **`exclude` 双向**（`sharpness` ↔ `smite`/`bane_of_arthropods` 互斥）；tag 递归展开（深度 4）。
  ★ 接线：方块 `blockLootDropsRich` → `ItemEntity.applyLootComponents`；生物同上；
  钓鱼走 **`giveItemWithData(id,count,ench,potion,name,damage)`**。
  ★ 红测开关 `-Dcharun.legacyComponents=true`（只跳过组件函数）。
  ❌ `copy_components`(71)/`copy_state`(10) 需源物品上下文；`enchant_with_levels` 是近似算法。
- ✅ 堆叠上限：1504/1505 与原版一致（仅 `air` 原版 1 / 项目 64，空气不可获取）。
- ✅ 食物 nutrition：44/44 与原版一致（`json/1.21.11/foods.json`）。★ `cake` 没有 FOOD 组件（按片吃）。

## D6. 配方 / 战利品域（#64）

- 数据源：`json/minecraft/recipe/**`（**1470** 条，22 种 type）、`json/minecraft/loot_table/**`（**1324** 条）、
  `json/1.21.11/recipes.json`（PrismarineJS，886 结果 / 1679 variant）。
  ★ `json/minecraft/` 是**运行时数据目录**（`AdvancementLoader`、`StonecuttingRecipes` 都直接读它）。
- ✅ **合成完整**：原版 706 shaped + 320 shapeless 按 (产物, 数量) 去重 = 955 组，
  `recipes.json` 覆盖 956 组，**缺失 0**。
- ★★★ **切石机必须保留产出数量**：254 条里 147 条给 1、**67 条给 2、32 条给 4、8 条给 8**。
  旧实现 `StonecutterMenu` 两处 `slots[3] = 1` ⇒ 台阶少给一半。
  现在 `StonecuttingRecipes` 从 JSON 加载（254 条 / 58 种输入），`MenuUtil.stonecutterRecipes(in)`
  返回 `List<int[]{itemId, count}>`；`-Dcharun.legacyStonecutting=true` 回退。
  ★ 切石机槽位是 **(id, count) 成对**：`slots[0..1]` = 输入，`slots[2..3]` = 输出。
- ✅ **`loot_table` 求值器已补全（#65）**：`worldgen/structure2/LootTableLoader`，
  `Ctx`（工具/精准采集/时运/抢夺/爆炸/击杀者/**方块状态**）→ `List<LootEntry>`。
  entry：item/tag/alternatives/sequence/group/empty/loot_table；条件 12 种；函数 5 种。
  `-Dcharun.legacyLoot=true` 回退旧行为。
  ★★★ **`alternatives` 是"按顺序取第一个条件通过者"，不是加权抽取**；
  ★★★ **`block_state_property` 在上下文没给该属性时必须判"不通过"**（判 true 会让
  `decorated_pot` 选中 `dynamic` 分支 ⇒ 整表空）。
  ★ 断言"表不能全空"要遍历 **状态 × 种子** 两维（`tall_grass` 只有 12.5%、
  `pitcher_crop` 要求 age∈{0..4}）。
  ✅ **方块破坏已接线（#66）**：`NetworkHandler.blockLootDrops(name, state, heldSlotId, silk, fortune)`
  优先走 `blocks/<name>`（1083 张），表缺失或 `-Dcharun.legacyBlockDrops=true` 才回退手写。
  `blockProps` 来自 `BlockStateHelper.getByState(state).parseState(state)`。
  ★★★ **`apply_bonus` 三个公式**（`foz$b.a(bgr,int,int)`）：
  `ore_drops` = base×(max(0,nextInt(level+2)−1)+1)（**不是 2^level**）、
  `uniform_bonus_count` = base+nextInt(multiplier*level+1)、
  `binomial_with_bonus_count` = base+Binomial(extra+level, probability)。
  ✅ **实体掉落已接线（#67）**：`MobEntity.dropLoot()` 优先走 `entities/<name>`（**92** 张），
  `Ctx{killedByPlayer, looting, onFire, baby}`；表缺失或 `-Dcharun.legacyMobDrops=true` 回退手写。
  ★★★ **`killed_by_player` 是 24 个池的门**（烈焰棒/末影珍珠以外的绿宝石、金粒…）⇒
  `FarmHarness.kill()`（`damage(1000,"generic")`，无 `lastAttacker`）**拿不到**这些掉落，
  要用玩家击杀语义必须走 **`killByPlayer()`**。
  ★ **函数级 `conditions`** 必须求值（`furnace_smelt` 19 处全靠"尸体着火"门，忽略就会生肉无条件变熟肉）。
  ★ **`entity_properties`**：只支持 `flags.is_on_fire` / `flags.is_baby`；其余谓词判 **false**；
  但**空谓词 `{}` 判 true**。
  ★ `enchanted_count_increase` = `count += uniform(min..max) × 等级`。
  ✅ **钓鱼已接线（#68）**：`gameplay/fishing` 主表 **85 / 10 / 5**（fish/junk/treasure），
  子表加权（鱼 cod 60 / salmon 25 / tropical **2** / puffer 13）。
  ★★★ **`quality` 必须参与权重**：`weight = max(0, floor(weight + quality * luck))`
  （junk −2 / fish −1 / treasure +2）—— 忽略它 = **海之眷顾附魔完全无效**。
  ★★★ **`in_open_water`**：浮标周围 **5×4×5**（y=−1..2）逐层同质，且"**从下往上先水后空气、不能反复**"
  （字节码 `ddz.b(is)`）；单格：水 ⇒ INSIDE_WATER，空气/洞穴空气/睡莲 ⇒ ABOVE_WATER，其余 ⇒ INVALID。
  ★ `strip()` 之后与裸名比较（`"fishing_hook"` 不是 `"minecraft:fishing_hook"`）—— 写错会让宝藏池永远不通过。
  ★ 统计宝藏率要**排除 junk 表里也有的 `fishing_rod`**，否则把垃圾算成宝藏。
  ❌ `set_damage`/`set_potion`/`enchant_with_levels` 只影响组件，当前忽略。
- ❌ `crafting_transmute`(32) / `crafting_special_*`(11) / `crafting_decorated_pot`(1) 未实现；
  熔炉 73 / 高炉 25 / 烟熏 9 / 营火 9 / 锻造 30 条走 `SmeltingSystem` 手写表，未与 JSON 对拍。

### D5 附：物品组件与容器约定

- `pages` 一律 `String[]` 按页存、**不拼换行**；`loadChestFromBE` 与 `loadPairedFromBE` 是两个函数。
- `close_window`(0x12) 的 `windowId` 是 **signed byte**；`PacketBuffer.readByte()` 有符号，比 `0xFF` 须 `& 0xFF`。
- 展示框 `DATA_ITEM` 索引 = **9**。
- **附魔书 = `stored_enchantments`(41)**，普通物品 = `enchantments`(13)。

### D6b. 配方书命令（#107）

- `RecipeCommand`(`aqc`)，权限 **2**：
  `/recipe give|take <targets> <recipe>` 与 `/recipe give|take <targets> *`。
- ★★★ **实际变动条数为 0 时原版抛 `failed`**（`if (n == 0) throw`）—— 必须报错，不是静默成功。
- 包：`recipe_book_add`(0x48) = `varint 条数` + 每条 `RecipeDisplayEntry` + `boolean replace`；
  `recipe_book_remove`(0x49) = `varint 条数` + 每条 `varint displayId`。
  ★ `aft` 的 codec = 集合包 `dsa.a`，`dsa.a` = `aam.h` = **VAR_INT**（不是 UUID/字符串/NBT）。
  空列表 = 单个 `0` 字节。
- ★ `RecipeDisplayEntry` 字段序：`varint displayId` + `RecipeDisplay` + `varint group`
  （**移位式** `OPTIONAL_VAR_INT`：0 = 无分组，present = 值+1）+ `varint category`
  + `boolean showNotification` + `byte highlight`。**这段只能有一份实现**
  （`NetworkHandler.writeCraftingDisplayEntry`），写 `varint(-1)` 会让所有配方共享一个分组。
- ★ 本项目没有原版式配方 `ResourceLocation`（`recipes.json` 是整数 key），但配方书条目
  已按**产物物品去重** ⇒ 用 `minecraft:<产物名>` 当配方 id（1:1、可反查）。

## D7. 附魔域（#70）

- **数据源**：`json/minecraft/enchantment/*.json`（**43** 份，含 `min_cost`/`max_cost`/`max_level`/`weight`/
  `supported_items`/`exclusive_set`/`anvil_cost`）、`tags/enchantment/in_enchanting_table.json`、
  `tags/item/enchantable/*.json`（**21** 份）。
- ★★★ **宝藏附魔的判据只能是 `#minecraft:in_enchanting_table`**（其内容 = `#non_treasure` 的嵌套）：
  43 − 36 = **7 个宝藏**：`binding_curse`、`vanishing_curse`、`frost_walker`、`soul_speed`、
  `swift_sneak`、`wind_burst`、`mending`。
  ★★ **`mending` 与 `swift_sneak` 都是宝藏**（附魔台不出）—— 别凭"游戏里常见"判断，实测被数据打脸两次。
- ★★★ **适用范围必须按 `supported_items` 的 item tag 判定**，不能用名字后缀猜：
  旧 `itemCategory` 让 **钓鱼竿 → `none`（完全不能附魔）**、12 个护甲附魔混成 `armor`
  （靴子能附"水下呼吸"、头盔能附"深海探索者"）。
  关键 tag 链：`enchantable/armor` → `{head,chest,leg,foot}_armor` → `tags/item/<part>_armor.json`。
- ★ **`exclusive_set` 是 tag**（`#minecraft:exclusive_set/damage` 等），同一 tag 内互斥
  （`sharpness` ↔ `smite`/`bane_of_arthropods`）；`Enchantments`（#69）里也实现了同样的双向互斥。
- 项目入口：`EnchantSystem.loadEnchantmentData()`（启动加载）、`statsOf` / `supportedTagOf` /
  `isTreasure` / `supports` / `names`（用例只读 API）。
- ✅ **逐物品附魔能力值（#71）**：`block/vanilla_item_enchant.txt`（jar 导出，**1505 项 / 77 个非零**）。
  分布 `{0:1428, 1:5, 5:6, 8:4, 9:5, 10:10, 12:4, 13:6, 14:6, 15:21, 22:6, 25:4}`。
  ★★★ **护甲 ≠ 同材质工具**：铁护甲 **9**（不是 14）、金护甲 **25**（不是 22）——
  与 #63 耐久表完全同构，**凡是逐物品数据表的属性都不能用名字前缀推**。
  ★ 铜制工具 **13** / 铜护甲 **8**；`mace` **15**；`shield`/`elytra` **0**；
  `bow`/`crossbow`/`fishing_rod`/`trident`/`book` = **1**。
  `-Dcharun.legacyEnchantability=true` 回退旧前缀表。
  ★ 导出技巧：`Enchantable` 的映射写 `int value -> c`（字段名），但 **record 访问器是 `a()`**；
  照字段名反射会 `NoSuchMethodException` 并让整表静默变成 0。
- ✅ **酿造（#72）**：`world/BrewingSystem`。
  ★★★ **13 种基础药水**（粗制 + 金胡萝卜/蜘蛛眼/河豚/糖/烈焰粉/岩浆膏/恶魂之泪/发酵蛛眼/
  幻翼膜/兔子脚/闪烁的西瓜/**海龟壳**）—— 海龟壳给的是**双效果**
  `resistance|0|400,slowness|3|400`（神龟药水），旧实现完全没这条。
  ★★★ **延长/增强必须查显式变体**，不能用 `×2`/`+1`：夜视 3600→**9600**、迅捷增强→**1800**、
  神龟 400→**1200**。项目 `NetworkHandler.POTION_NAME_TO_EFFECTS` 就是权威表，
  `potionVariantEffects(eff, "long_"/"strong_")` 按效果串反查。
  ★ 多效果串必须按 `,` 分段处理；**神龟 + 发酵蛛眼在原版没有配方** ⇒ 不可酿。
  ★★ 结构性欠账：项目**用药效串代替药水名**（`inventoryPotion`），所以变体只能反查；
  自定义药水会退回近似。
- ✅ **酿造 46 条配方（#73）**：真值 `block/vanilla_brewing.txt`
  （3 条单物品容器 + 2 条容器转化 + **41 条药水混合**）。
  ★★★ **发酵蛛眼反转是逐药水显式**：`leaping`/`swiftness` → **`slowness`**、
  `poison` → `harming`、`healing` → `harming`、`night_vision` → `invisibility`；
  **`fire_resistance`/`strength`/`regeneration`/`water_breathing` 没有反转配方（不可酿）** ——
  旧实现"其余一律虚弱"是错的。
  ★ 还有 `water + fermented_spider_eye → weakness`（水瓶直接酿虚弱）。
  ★★ **真值导出技巧**：`PotionBrewing`(`dnq`).`BUILTIN`(`b`) 在 harness 里是 `EMPTY`（0 条），
  真正配方由 `dnq.a(RegistryAccess)` 现场构建而 harness 拿不到 `RegistryAccess`；
  **改解析 `dnq.a(Builder)` 的字节码**（`getstatic dlx.<item>` / `getstatic dns.<potion>`
  + `invokevirtual dnq$a.a`）→ 46 条。★ `Potions`=`dns`、`Potion`=`dnp`（两个类，别混）。
- ❌ **结构性**：`water + glowstone → thick`、`water + redstone → mundane` 产出**无效果**药水，
  项目用效果串表示药水 ⇒ 无法表达。
- ❌ 铁砧成本链（合并成本 / `repairCost` 先前工作惩罚 / "过于昂贵" 40 级阈值）未系统审。

## D8. 生物域（#74 / #75）

- ✅ **碰撞箱尺寸**：`block/vanilla_entity_size.txt`（jar 导出，**157 个实体**，
  `Z <name> <width> <height>`）。取法：`BuiltInRegistries`(`mi`).`ENTITY_TYPE`(`g`) →
  `EntityType`(`cgu`).`getDimensions`(`n`) → `EntityDimensions`(`cgn` record) 的 `width`(`a`)/`height`(`b`)。
- ★★★ **尺寸也是逐实体数据表**：手写 switch 在项目已实现的 38 种里错 **18 种**（47%）——
  `cave_spider` 照抄 spider（1.4×0.9 vs **0.7×0.5**）、`cow` 高 1.3 vs **1.4**、`skeleton` 1.95 vs **1.99**、
  `ravager` 宽 2.2 vs **1.95**、`snow_golem` 1.0×1.8 vs **0.7×1.9**，
  `wither`/`wolf`/`shulker`/`blaze`/`glow_squid`/`hoglin`/`squid` **漏项**退化默认 0.6×1.95。
- ★★ **史莱姆/岩浆怪 = `0.52 × size`**（原版 `SlimeEntity.getDimensions`），
  旧公式 `0.52×size+0.32` 让 size1 = 0.84（偏大 60%）。
- ★★★ **尺寸影响玩法**：刷怪位置校验（能否塞进某格）、碰撞/挤压、传送与骑乘落点。
- 开关 `-Dcharun.legacyEntitySize=true` 回退手写表 + 旧公式。
- ✅ **实体属性（#75）**：`block/vanilla_entity_attr.txt`（**92 实体 / 2040 条**，
  `A <entity> <attr> <value>`）。取法：`DefaultAttributes`(`cit`).`getSupplier`(`a`)
  → `AttributeSupplier`(`cir`) **私有字段 `a`**（`Map<Holder<Attribute>, AttributeInstance>`）
  → `AttributeInstance`(`cio`).`getValue`(`b`)；名字 `Attribute`(`cin`).`getDescriptionId`(`c`)。
  ★ 别去逐个 `cir.a(jd)`，直接反射那个 map 一次拿全。
- ★★★ **三个不能照抄表的特例**：① 史莱姆/岩浆怪生命值 = `size²`（表里 20 是模板）；
  ② 马/驴/骡/羊驼生命值原版**随机** `15+nextInt(8)`（表里 53 是模板）；
  ③ **飞行生物不吃 `MOVEMENT_SPEED`**（恶魂由 `GhastMoveControl(0.05)` 决定，套 0.7 会 4 倍速）。
- ★ **`SPEED_SCALE = 0.78`**：项目位移是 blocks/tick，原版属性值 × 0.78 折算（0.23→0.18）。
- ★ **护甲减伤** = `CombatRules.getDamageAfterAbsorb`：`g = clamp(armor - dmg/2, armor*0.2, 20)`，
  `dmg *= 1 - g/25`；**只挡物理来源**（player/mob/arrow/generic/trident），magic/drown/fall 穿透。
  ★★ 总护甲 = 天生 `baseArmor` + 装备 `armorValue()`（后者此前**只有测试在用**，从不减伤）。
- 开关 `-Dcharun.legacyEntityAttr=true` 回退手写生命值/速度表并关闭追踪范围与护甲属性。
- ✅ **武器伤害/攻速（#76）**：`block/vanilla_item_attack.txt`（**1505 件**，
  `W <item> <attack_damage> <attack_speed>`，**主手槽位**）。取法：`ItemStack`
  → `kd.a(kh)` + `DataComponents.ATTRIBUTE_MODIFIERS`(`ki.r`) → `ItemAttributeModifiers`(`don`)
  .`a(attr, base, MAINHAND)`。★★★ **别自己算 modifier** —— 那个 `compute` 已经把
  `add_value`/`add_multiplied_base`/`add_multiplied_total` 全算完。基础值：伤害 1.0、攻速 4.0。
- ★★★ **生物近战 = `ATTACK_DAMAGE` 属性 + 主手武器加成**，而物品表的值是"玩家总伤害"（含基础 1 点）
  ⇒ 加成 = `表值 − 1`。卫道士 5+8=13、猪灵 5+3=**8**、猪灵蛮兵 7+6=**13**、凋灵骷髅 2+4=**6**。
  ★ 这也是上一轮**不能**直接把 `attack_damage` 换成属性值的原因：旧手写表已含武器，
  换表会丢掉武器（卫道士变 5）。**两件事必须一起做**。
- ★ 1.21.9/1.21.11 新增 **铜制工具** 与 **长矛（spear）**，手写表天然跟不上版本；
  表是 1.21.11 导出的，新物品自动覆盖。
- 开关 `-Dcharun.legacyItemAttack=true` 回退手写伤害/攻速表（同时关闭生物武器模型）。

### D8b. 属性注册表（#105）

- ★★★ **属性 id 必须查 `block/vanilla_attributes.txt`**（35 条，`AttributeDump` 从 jar 导出，
  `A <id> <name> <default> <syncable> <min> <max>`）。注册表插入序**不是字母序**。
  实测：`0 armor / 1 armor_toughness / 2 attack_damage / 4 attack_speed / 16 knockback_resistance /
  19 max_health / 20 mining_efficiency / 22 movement_speed`。
  ❌ 旧代码手写表把 `movement_speed` 记成 **20** ⇒ 客户端从未收到 movement_speed，
  `mining_efficiency` 被污染成 0.7（原版默认 0.0）。
- ★ `attack_damage` 默认 **2.0**（空手伤害，不是 0）；它和 `knockback_resistance` **不可同步**
  （`syncable=0`）⇒ 不出现在 `update_attributes` 包里。35 条里可同步 **27** 条。
- ★★★ **取值公式**（`cio.i()` = `AttributeInstance.calculateValue`）：
  ```
  d1 = base;  for ADD_VALUE: d1 += amount;
  d3 = d1;    for ADD_MULTIPLIED_BASE: d3 += d1 * amount;   ← 乘的是 d1，不是裸 base
              for ADD_MULTIPLIED_TOTAL: d3 *= 1 + amount;
  return sanitize(d3);                                       ← RangedAttribute 钳 [min,max]
  ```
  三种 operation 处理**顺序固定**，与添加顺序无关。
- ★ `update_attributes`(0x81) 发的是**基础值 + 修饰符**，不是总数值：
  `varint eid, varint count, [varint id, double base, varint modCount, [utf id, double amount, varint op]]`。
  1.21 起 `AttributeModifier`(`ciq`) **只有 ResourceLocation id，没有独立名字**。
- ★ 装备在本项目里**折叠进基础值**（原版是 `ADD_VALUE` 修饰符）—— 数值等价。
  `armor` 上限 **30**、`armor_toughness` 上限 **20**（`RangedAttribute` 钳位）。

## D10. 战斗 / 伤害域（#80）

- ✅ **伤害类型标签**：`json/minecraft/tags/damage_type/*.json`（**33** 个 tag，50 个 `damage_type` 定义）。
  `com.CharunCore.server.world.DamageTypes` 负责映射 + 查表，`NetworkHandler.damagePlayer` 四处调用。
- ★★★ **减免链的每一步都由 tag 决定，不是按来源字符串硬编码**：
  | tag | 条数 | 作用 |
  |---|---:|---|
  | `#bypasses_armor` | **19** | 跳过护甲（含 **`fall`**/`on_fire`/`dragon_breath`/`freeze`/`stalagmite`/`cramming`/`generic`） |
  | `#bypasses_enchantments` | 1（`sonic_boom`） | 跳过保护附魔 |
  | `#bypasses_resistance` | 2（`generic_kill`/`out_of_world`） | 跳过抗性提升 |
  | `#is_fire` | 7 | `fire_protection` 生效范围（含 `campfire`/`hot_floor`/`fireball`） |
  | `#is_projectile` | 8 | `projectile_protection`（含 `mob_projectile`/`wind_charge`/`wither_skull`） |
  | `#is_explosion` | 4 | `blast_protection` |
  | `#is_fall` | 3 | `feather_falling`（EPF 3×等级） |
- ★★★ **保护附魔的门不是"穿甲就跳过"** —— 原版只有 `sonic_boom` 穿附魔；
  魔法/凋灵/摔落**都吃保护**。旧实现用 `!bypassesArmor` 当门，把这三类全排除了。
- ★ **项目没有 damage_type 体系**：`DamageTypes.SRC` 是 32 个来源字符串 → 原版 id 的**显式映射**
  （`onFire→on_fire`、`suffocate→in_wall`、`void→out_of_world`、`sweetBerry→sweet_berry_bush`…）。
  新增来源必须同步加映射，否则按原名直查 tag。
- ★ 护甲公式（`CombatRules.getDamageAfterAbsorb`）：`g = clamp(armor - dmg/(2+toughness/4), armor*0.2, 20)`，
  `dmg *= 1 - g/25`。全套钻石甲（20/8）挡 10 点 → **3.00**。
- 开关 `-Dcharun.legacyDamageTags=true` 回退全部旧判定。
- ❌ 其余 26 个 tag（`damages_helmet` / `always_hurts_ender_dragons` / `avoids_guardian_thorns`…）
  与 `death_message_type` / `exhaustion` 字段未消费。
- ✅ **击退（#81）**：两个属性都从 `block/vanilla_entity_attr.txt` 读（`KEYS` 扩到 **7 列**）。
  ★★★ **`LivingEntity.knockback`：`strength *= 1 - KNOCKBACK_RESISTANCE`**（字节码 `chl.o`），
  `<= 0` 直接 return（完全免疫）。
  | 属性 | 非零实体 |
  |---|---|
  | `knockback_resistance` | `iron_golem`/`warden` **1.0**、`ravager` **0.75**、`hoglin`/`zoglin` **0.6**、`nautilus` 0.3 |
  | `attack_knockback` | `ravager`/`warden` **1.5**、`hoglin`/`zoglin` **1.0** |
  ★ 生物互打 = `0.25 + ATTACK_KNOCKBACK * 0.5`（原版 `doHurtTarget` 用 `getKnockback() * 0.5`）。
  ★ 玩家总抗性 = Σ 四件护甲；**只有下界合金有**（`block/vanilla_item_knockback.txt`，每件 0.1，全套 0.4）。
  ★★ 导出物品加成时**逐槽取最大值**（FEET/LEGS/CHEST/HEAD）—— 护甲修饰符 group 可能是单槽，
  固定用 CHEST 会漏掉头盔/护腿/靴子（实测只有 chestplate 非零）。
  开关 `-Dcharun.legacyKnockback=true`（玩家 + 生物两侧）。
  ❌ `EXPLOSION_KNOCKBACK_RESISTANCE` 与 `ATTACK_KNOCKBACK` 的附魔/药水加成未接。
- ✅ **盾牌是黑名单（#83）**：原版 `isDamageSourceBlocked` = `!source.is(#bypasses_shield) && isBlocking()`。
  ★★★ `#bypasses_shield` 的 `values` 第一项是 **`#bypasses_armor`**（嵌套）⇒ 展开 **29** 条。
  所以改成黑名单后 **爆炸能挡**（旧白名单漏了），而摔落/魔法/岩浆/仙人掌/虚空仍挡不住。
- ✅ **无敌帧穿透（#83）**：`#bypasses_invulnerability`（`generic_kill`/`out_of_world`）完全无视
  `invulnTicks` —— 掉虚空原版是**每 tick** 掉血，旧实现每 10 刻才掉一次。
- ✅ **女巫抗性（#83）**：`#witch_resistant_to`（`magic`/`indirect_magic`/`sonic_boom`/`thorns`）× **0.15**
  （`Witch.getDamageAfterMagicAbsorb`）。旧实现女巫吃满魔法伤害。
- ✅ **受伤饥饿（#83）**：`damage_type.exhaustion` 字段（**31 个 0.1 / 19 个 0**），
  `Player.hurt` 里 `causeFoodExhaustion(dt.exhaustion())`。0.1 的是近战/弹射物/火/岩浆/爆炸；
  0 的是摔落/溺水/饥饿/魔法/凋灵/虚空。
  开关 `-Dcharun.legacyCombatFinish=true`。
- ★★ **新加红测开关必须确认它能翻转被测路径**：`#83` 第一次跑红测"全 PASS"，
  因为新方法走的是 `DamageTypes.LEGACY`（旧开关），新开关没接进去 ⇒ 假绿灯。
  修法是把 `DamageTypes.LEGACY` 定义成"两个开关任一为真"。

## D11. 命令 / 权限域（#86）

- **真值**：`block/vanilla_commands.txt`（**91** 条，`C <cmd> <level> <ClassName>`）。
  取法：`net.minecraft.server.commands.*`（93 个类）逐个 `javap -c`，
  命令名 = 该类**第一个** `ldc // String xxx`；等级 = 其后最近的 `getstatic ee.X`。
- ★★★ **`ee.b`=0、`ee.c..f`=1..4**（`ee` = `Commands`；`c..f` 来自 `bbr.a..d` →
  `PermissionLevel` `MODERATORS/GAMEMASTERS/ADMINS/OWNERS`）。
- ★★ **`literal` 的混淆名是 `ee.b(String)`**，不含 "literal" 字样 —— 按名字匹配只会提出 1 个命令。
- ★ 11 条等级未解析（`help`/`list`/`me`/`msg`/`gamemode`/`difficulty`/`sound`/`targets`/`chase`…）：
  用 lambda `.requires(s -> s.hasPermission(n))`，字节码里没有常量。
- ★★★ **`Permissions.requiredLevel` 的默认值是 Lv4** —— 所以"实现了但忘记登记"的命令
  会对**所有非 OP** 不可用。新增命令**必须同步登记**。当前 12 条已补
  （`tpa`/`tpaccept`/`tpdeny`/`tpahere`=0、`experience`/`tp`/`speed`/`clearitems`/`killitems`/
  `removeitems`=2、`ec`/`ops`=1），`seed`=2（原版需要 OP）。
- 项目分级是**自定义 0-5**（Lv2 值班协助 / Lv3 见习管理 / Lv4 正式管理 / Lv5 总负责人），
  与原版 0-4 **不是一一对应**：原版 3 级命令项目多定 Lv4（ban/kick/whitelist），
  原版 4 级定 Lv5（op/deop/stop）。**对拍时只看"是否明显错级"**，不要机械对齐。
- ✅ **Home 系统（#87）**：`PlayerData{homeSet, homeX/Y/Z, homeDim}`（**public 字段 ⇒ GSON 自动落盘**，
  与 `dimension` 同一套路）+ `/sethome` `/home` `/delhome`。
  ★ `/home` 跨维度：`DimensionType.byKey(homeDim) != currentDim` 时先
  `teleportToDimension(ctx, dim)` 再 `teleportPlayer`。`byKey` **永不返回 null**（未知 → OVERWORLD）。
  ★ 无头测试入口：`NetworkHandler.testRunCommand(cmd)` = `handleCommand(null, cmd)`。
  开关 `-Dcharun.legacyHome=true`。
  ❌ 未做：多家庭（`/sethome <name>`）、`/home` 的**床**语义。
- ✅ **补齐 4 个自定义命令（#88）**：`tppa`（并入 `tpa` 分支）/ `tphere`（拉目标到自己身边）/
  `tp2`（传送到目标）/ `rename`（改 `data.inventoryCustomName` + `savePlayerData` + `sendInventoryUpdate`，
  **支持带空格**）。跨维度都只提示不硬传（`teleportPlayer` 不改维度，要先 `teleportToDimension`）。
  开关 `-Dcharun.legacyCmdFill=true`。
- ✅ **控制台专属拦截（#89）**：`Permissions.CONSOLE_ONLY` + `isConsoleOnly()`，
  `handleCommand` 在权限校验**之前**拦截并提示"该命令只能在服务器控制台执行"。
  成员：`stop`/`end`/`shutdown`/`reloadplugins`/`rp`（都在 `ConsoleCommandHandler`）
  + `config`（**两边都没实现**）。
  ★ 别按名字猜归属：玩家侧 `case "end"` 是 `/world end` 的**子 switch**，不是顶层命令。
- ✅ **`/spreadplayers`（#89）**：`/spreadplayers <中心x> <中心z> <最小间距> <最大半径> [目标]`。
  ★ 撒点用 `sqrt(rand) * maxR`（**面积均匀**，半径均匀会让中心过密）；每目标最多试 64 次。
  ★ 落地用自写的 `topSolidY(dim,x,z)`（从 319 往下找第一个非空气）—— 项目**没有**
  `WorldManager.getHeightAt`。开关 `-Dcharun.legacyConsoleCmd=true`。
- ❌ 未修：**20 个**原版命令声明了等级但 `handleCommand` 无 case（落 default 报"未知命令"）：
  `advancement`/`data`/`tag`/`random`/`scoreboard`/`title`/`particle`/`playsound`/`trigger`/
  `damage`/`whitelist`/`ban-ip`/`pardon-ip`/`banlist`/`setworldspawn`/`defaultgamemode`/`save-*`。
  ❌ `/tick`（冻结/步进/调速）未做 —— `Main` 里没有 `tickRate` 概念。

### D11b. Boss 血条（#106）

- 包 `boss_event`(0x09)（`adk`）：`UUID id` + `varint operation` + payload。
  operation（`adk$d` 声明序）：**0 ADD / 1 REMOVE / 2 UPDATE_PROGRESS / 3 UPDATE_NAME /
  4 UPDATE_STYLE / 5 UPDATE_PROPERTIES**。
  - `ADD`：Component(name) + float progress + varint color + varint overlay + byte flags
  - `REMOVE`：无 payload（整包固定 **17 字节** = 16 + 1）
  - `UPDATE_PROGRESS`：float；`UPDATE_NAME`：Component；`UPDATE_STYLE`：color + overlay；
    `UPDATE_PROPERTIES`：byte
- ★ flags 位（`adk.a(b,b,b)`）：bit0 darkenScreen、bit1 playBossMusic、bit2 createWorldFog。
- ★★ `progress` 是 **0..1 比例**（`clamp(value/max,0,1)`），不是 value。
- 枚举序：color `PINK 0 … PURPLE 5 / WHITE 6`；overlay `PROGRESS 0 / NOTCHED_6 1 /
  NOTCHED_10 2 / NOTCHED_12 3 / NOTCHED_20 4`（第 0 项原版叫 **PROGRESS** 不叫 SOLID）。
- ★★★ **`CustomBossEvent` 默认色 = WHITE(6)**（`super(name, ccs.a.g, ccs.b.a)`）、
  默认 `value=0` / `max=100` ⇒ 新建血条是**空的**。
- ★ **`visible=false` = 给观众发 `REMOVE`**（不是透明）；隐藏期间的 set 更新一律不发。
- ★ 包里的 UUID 是随机的（`Mth.createInsecureUUID`），**与 ResourceLocation 无关**。
- ★ 换观众只给**差集**发包；`set value/max/visible` **值未变必须报错**（`aog` 里直接 throw）。

### D11c. 骑乘（#108）

- `RideCommand`(`aqf`)，权限 **2**：`/ride <target> mount <vehicle>` / `/ride <target> dismount`。
- **五类错误，检查顺序固定**：
  `already_riding`（`target.dz() != null`）→ `cant_ride_players`（vehicle 是 Player）→
  `loop`（vehicle ∈ target 的乘客栈）→ `wrong_dimension`（`target.ao() != vehicle.ao()`）→
  `mount.failure.generic`（`startRiding(...)` 返回 false）。
- ★★★ **`mount` 写的是「载具的」`passengerEid`**（玩家用 `eid`、实体用 `id`），
  不是目标自己的字段。写反会"服务端以为骑上了、客户端看到载具空着"。
- ★ `wrong_dimension` **本核心能查**：`Entity.dim` + `NetworkHandler.currentDim`。
- 包 `set_passengers`(0x69) = `varint vehicleId` + `varint 乘客数` + 每个 `varint eid`；
  下坐骑时发**空列表**（不是不发）。

### D11d. 链式执行（`/execute`，#109）

- ★★★ **权限 Lv0**（`aox` 用 `ee.b` = LEVEL_ALL）。但**权限跟着原始来源**：
  `CommandSourceStack.withEntity()` 不改 `permissionLevel` ⇒ `/execute as <普通玩家> run <Lv2 命令>`
  在 OP 手里必须成功。本项目内层命令会重新查目标 OP 等级 ⇒ 必须用
  `NetworkHandler.commandLevelOverride` 显式覆盖（`run` 期间设为原始来源等级）。
- ★★★ **上下文**：执行者 / x,y,z / yaw,pitch / dim / eyes（锚点）/ level。
  项目的命令体直接读 `player.x/y/z/yaw/pitch/currentDim` ⇒ `run` 里**临时改写 + finally 还原**。
- 已支持：`run` `as` `at` `positioned <x y z>` `positioned as` `rotated <yaw pitch>` `rotated as`
  `align <axes>` `anchored <feet|eyes>` `facing <x y z>` `facing entity <t> <feet|eyes>` `in <dimension>`
  `if|unless entity|block|dimension|score`。
- ❌ 未支持（**报错，不静默忽略**）：`store`、`on`、`positioned over`、`^ ^ ^` 局部坐标、
  `summon`/`data`/`items`/`predicate`/`function` 条件。
- ★ `facing` 角度：`yaw = atan2(dz,dx)*180/PI - 90`、`pitch = -atan2(dy, sqrt(dx²+dz²))*180/PI`；
  校验点 朝 +X ⇒ **-90**、朝 +Z ⇒ **0**、朝 -X ⇒ **90**、朝 -Z ⇒ **180**。
- ★ `if score`：`ScoreBoard.getScore` 对"没有分数"返回 `Integer.MIN_VALUE` **哨兵**（不是 0），
  条件必须显式判哨兵 ⇒ 否则"没分数"会被当成极小值参与比较。
  ★ `ScoreBoard.setScore` 对**不存在的 objective** 是静默 no-op ⇒ 用例必须先 `objectives add`。

## D12. 性能域（#92）

### 剖析方法（唯一可信的入口）
```bash
# 1) 持续负载 + JFR（.farmtest-wd/prof.sh 已封装 classpath）
cd .farmtest-wd && JFR=hot.jfr HEAP=4g bash prof.sh \
    com.CharunCore.server.worldgen.HotspotBench 45 12
# 2) 解析：按"自身时间"和"包容时间"两张表分开看
jfr print --events jdk.ExecutionSample --stack-depth 24 hot.jfr > es.txt
```
- ★★★ **JFR 的"自身时间"会把内联帧算在被调用者头上**：`ImprovedNoise.p(int)` 曾显示 51.2%，
  实际把它内联后总收益只有 -8.5%。**任何"某方法很慢"的结论必须用微基准或单变量 A/B 复核**。
- ★★ 单次测量波动 ±20% ⇒ 至少跑 3 次取中位数；A/B 必须**只翻一个开关**。

### 已确认的判据
- ★★★ **密度函数的 5 种缓存标记必须真的缓存**（`Marker.compute`）：
  `FLAT_CACHE`/`CACHE2D` 键 = **(x,z)**、`CACHE_ONCE` = (x,y,z)、
  `CACHE_ALL_IN_CELL` = (x>>2,y>>2,z>>2)、`INTERPOLATED` **保持透传**（归 `NoiseChunk` 插值器）。
  ★★ **必须每线程一份**（`ThreadLocal` + 构造期槽位号）：密度树是跨线程共享的单例，
  可变字段会产出"读到别的线程算的值"的错误地形。
- ★★ `shift_x`/`shift_z` = `flat_cache(cache_2d(shift_a/shift_b))`；
  `overworld/offset` = `flat_cache(cache_2d(add(blend, mul(…spline(continents){嵌套 spline(erosion)}…))))`
  ⇒ 透传时这两条就是 **38.4%** 的 base 生成成本。
- ★★ **区块气候采样次数 = 1536 与原版一致**：`ChunkAccess.fillBiomesFromNoise` 逐 section 调
  `LevelChunkSection.fillBiomes`，后者 4×4×4 三重循环 ⇒ 24×64。**别去"优化"次数**。
- ★★ `BlockStateHelper.getProp/withProp` 必须走 stride 直算，**不得每次 `new LinkedHashMap`**
  （结构模板逐方块调用，曾占 5%）。语义边界：属性名不存在 ⇒ 状态不变；值非法 ⇒ `values[0]`。
- 基线（种子 1234567，`HotspotBench 15 8`，中位数）：**26.41 ms/区块**（优化前 45.91，-42%）。
  剩余热点：`ImprovedNoise.sampleAndLerp` 28.7% 自身 / `ImprovedNoise.noise` 16.2% /
  `NoiseChunk.updateForX` 14.7%。

### ★★★ 原版真基准（唯一可比口径）
`tmp-truth/harness/VanillaClimateBench.java`：
`VanillaRegistries.createLookup()`（`pc.a()`）→ `noise_settings` 的 `overworld` →
`NoiseGeneratorSettings.i()`（`euv.i()`）拿 `NoiseRouter`（`euw`）→
`router.e()/f()/g()/h()/i()/j()` = temperature/vegetation/continents/erosion/depth/ridges →
`Climate$Sampler`（`dxx$f`，7 参构造）→ 反射 `sample(int,int,int)`。

| 指标 | 原版 | 项目 | 倍数 |
|---|---|---|---|
| `Climate.Sampler.sample` | **264 ns** | 1144 ns | 4.3× |
| 折算 1536 次/区块 | **0.41 ms** | 1.76 ms | |

★★★ **"原版 base 地形 2~5ms" 已证伪**：仅气候采样原版就要 0.41 ms，2~5 ms 不可能。以后只比 `sample`。
★★ 原版 `sampler.toString()` 显示 `m[type=FlatCache, wrapped=m[type=Cache2D, ...]]` ⇒
vanilla 的 `Marker` 就是**真缓存**，与本项目修法同构。

### ★★★ 基准测量的第一原则：必须消费结果
计时循环里丢弃返回值 ⇒ JIT 逃逸分析会把整条计算当死代码消掉。
原版逐参数一度测出 `temperature 25 ns`（9 octave 不可能这么快）。
**任何基准循环都要 `sink += result.hashCode()`（或 `.longValue()`）并把 sink 打印出来。**

### ★★★ 第三条"零收益微优化"：`fillArray` 临时数组复用（#133，已回退）
`TwoArgumentSimpleFunction.fillArray` 每层都 `new double[array.length]`（最外层 98304），
看着是明显的热点分配 ⇒ 改 thread-local `SCRATCH` 复用 + `-Dcharun.legacyFillAlloc` 回退开关。
**A/B 交替 3 轮：26.5 / 26.7 / 26.3 vs 26.6 / 26.4 / 26.7 ⇒ 差 < 0.3%，噪声内。已回退。**

★★★ **同构失败已累计三条**：`Integer` 装箱（#12）、`List`→数组遍历（优化 A）、`fillArray` 临时数组。
共同点：**对象/数组不逃逸** ⇒ JIT 逃逸分析 + 标量替换直接消掉分配。
**判据："热路径上有分配" ≠ "分配有成本"。** 任何以"减少这类分配"为卖点的改动，必须先 A/B
（交替跑），否则只是给代码加复杂度（thread-local 缓冲还额外引入嵌套/并发维度下互相污染的风险）。
真正剩下的空间只有**单次求值成本**（`DensityFunction.compute` 虚调用 + `FunctionContext` 接口取值），
唯一出路是"密度树拍平成操作码数组 + double 栈的解释器"。

### ★ `PerlinNoise` 两条已对齐的优化
- `wrap(v)`：`|v| < 2²⁴` 时恒等（`v/2²⁵+0.5 ∈ (0,1)` ⇒ `lfloor = 0`）。
  ★ 边界**必须严格不等号**（`v = ±2²⁴` 时不再是恒等）。
- `getValue`：把非零振幅 octave 压成 `octNoise/octAmp/octInput/octValue` 四个并行数组，
  系数建表期算好；被剔除层的贡献恒为 `0.0`，累加顺序与系数逐位不变。

## D13. 服务端 play 包覆盖（#93 / #94）

真值表 `proto/vanilla_serverbound_play_ids.txt`（66 个 id）；审计脚本口径：
在 `handlePlay` 方法体内抓 `id == 0xNN`，与真值表做**集合差**（别按包名关键词猜）。
当前 **57 / 66**。

### 已确认的坑
- ★★★ **`client_information`(0x0D) 必须解析**：字段顺序（javap `awp` 的
  `<init>(FriendlyByteBuf)`）= `readUtf(16)` / `readByte`(viewDistance) /
  `readEnum`(ChatVisiblity) / `readBoolean` / `readUnsignedByte`(skin) /
  `readEnum`(HumanoidArm) / `readBoolean` / `readBoolean` / `readEnum`(ParticleStatus)。
  不解析 ⇒ 视距永远等于服务端配置，低配客户端被强塞；主手/聊天设置全不生效。
  ★ 生效视距 = `max(2, min(ServerConfig.viewDistance, 客户端值))`（原版 `Player#requestedViewDistance`）。
- ★★★ **`use_item_on`(0x3F) / `use_item`(0x40) 的 `hand` 字段不能丢**：
  `hand == 0` → 主手 `36 + heldSlot`，`hand == 1` → **副手 45**。
  丢掉它 = 副手物品永远用不上（放方块/吃/盾/穿甲全打到主手）。
- ★★ `ping_request`(0x25) 的负载是 **long**，回包是 `pong_response` = play-s2c **0x3C**（也是 long）；
  而 `pong`(0x2C) 是**另一个包**，负载是 `int id`。别混。
- ★ `handlePlay` **没有 default 分支** ⇒ 未处理的 id 静默丢弃。行为上"安全"，
  但审计时看不出处理过；新加包一律写**显式分支**（哪怕只 `skipBytes`）。

### 剩余 9 个（低价值 / 需新基础设施）
`block_entity_tag_query`(0x01) / `entity_tag_query`(0x18) 需 NBT 序列化 + `ClientboundTagQueryPacket`；
`jigsaw_generate`(0x1A) / `set_jigsaw_block`(0x38) / `set_structure_block`(0x39) /
`set_test_block`(0x3A) / `set_command_minecart`(0x36) 是创造/开发工具；
`teleport_to_entity`(0x3D) 需旁观者模式；`custom_click_action`(0x41) 是 1.21.6+ 对话框。

## D14. 区块数据包线格式（#95）

### 线序（javap `aeq` = `ClientboundLevelChunkPacketData` 确认）
```
int x, int z
heightmaps : ByteBufCodecs.map ⇒ VarInt 计数 + 每项 [VarInt typeId, VarInt len, long×len]
             （★ 1.21.11 **不是 NBT**；key = Heightmap.Types：WORLD_SURFACE=1 / MOTION_BLOCKING=4）
VarInt dataLen + byte[dataLen]          ← 段数据
blockEntities : VarInt 计数 + 每项 [byte packedXZ, short y, VarInt typeId, NBT(无 id/x/y/z)]
light : 4×BitSet(skyMask/blockMask/emptySky/emptyBlock) + VarInt skyCount + 数组
        + VarInt blockCount + 数组
```
段数据内（`LevelChunkSection.write`）：`short nonAir` + `PalettedContainer<BlockState>` +
`PalettedContainer<Biome>`(64 项)。位宽：方块单值 0 / 全局 **15**；biome 单值 0 / 本地 1..3 / 全局 7。

### ★★★ heightmap 必须按原版 `SimpleBitStorage` 口径打包
`bgy.a(int)` 字节码：`valuesPerLong = 64/bits`、`cell = index/valuesPerLong`、
`off = (index - cell*valuesPerLong)*bits`，**不跨 long**。
⇒ 9 bit × 256 项 = **`ceil(256/7) = 37` 个 long**（不是连续位流的 36 个）。
值 = `y + 1 - worldMinY`（`Heightmap.setHeight`）；主世界 worldMinY = -64 ⇒ **要加 64，不是减**。
★ 主世界才会错（下界/末地 worldMinY = 0），这类"只在某维度错"的符号 bug 极易漏。

### ★★ 协议用例的两条硬规矩
1. **必须验载荷字节**，不能只验"该发的包发没发"。做法：按原版 read 逻辑写**解码器**，
   encode → decode → 与服务器数据**逐格**比对，并断言"实际比了多少条"。
2. **参照必须是独立实现**：用待测函数的副本当参照 = 自证（第一次写 E 段就踩了，
   改成"按原版布局解包"才有判别力）。

## D15. 进度系统（advancement，#96）

### 数据面（扫 1584 份 JSON 得到的真值）
| 维度 | 真值 |
|---|---|
| 总进度 / 带 display / 带 requirements | 1584 / **125** / 1584 |
| `rewards` 键 | `recipes` **1458**、`experience` **23**（`loot`/`function` 各 0） |
| trigger 类型 | **54 种** |

### 已接的触发点（9 种）
`inventory_changed`(1632) / `recipe_unlocked`(1458) / `player_killed_entity`(89) /
**`location`(65)** / `consume_item`(41) / `recipe_crafted`(27) / `placed_block`(15) /
`enchanted_item`(1) / `changed_dimension`(4)。

### ★★★ `location` 的条件形状只有 3 种
`conditions.player[0].predicate.*`：
- `location.biomes` —— **59 条**（`adventuring_time` 54 + `explore_nether` 5）
- `location.structures` —— **5 条**（end_city / bastion_remnant / fortress / stronghold / trial_chambers）
- `stepping_on.block.blocks` + `equipment.feet.items` —— **1 条**（细雪 + 皮革靴）

### ★★★ 名字口径：`biomeIdToName` 带命名空间，criterion 存裸名
`RegistryHelper.biomeIdToName(id)` 返回 `"minecraft:badlands"`；
loader 里 `strip()` 过的是 `"badlands"` ⇒ **必须 `normalizeBiomeName()` 剥前缀再比较**。
★ 这个 bug 是被"用例拿 criterion 自己的值去 fire"掩盖的 —— **测试参数别取自被测数据的内部表示**。

### ★★ 红测开关的放置位置
注册表在 `AdvancementManager` 的 **static init** 里构建 ⇒ 开关**不能**放那个类
（读到的永远是默认 `false`）。放 `AdvancementLoader`。

### 剩余 44 种 trigger（按 criterion 数）
`bred_animals`(27) / `tame_animal`(21) / `item_used_on_block`(10) /
`player_generates_container_loot`(10) / `player_interacted_with_entity`(7) /
`filled_bucket`(6) / `fishing_rod_hooked`(4) / 其余 1~3 —— **全部需要挂玩法钩子**。

## D16. 睡觉机制（#100）

### 已按原版字节码钉死的判据
- ★★★ **"深度睡眠"门槛 = 100 tick**：`ServerPlayer.isSleepingLongEnough()`（`ddm.gP()`）=
  `isSleeping() && sleepCounter >= bipush 100`；`ddm.tick()` 里 `++sleepCounter; if (>100) = 100;`。
  旧实现写 60 ⇒ 跳夜早 2 秒。
- ★★★ **怪物检查只在"入睡那一刻"**：在 `startSleepInBed` 的 `NOT_SAFE` 分支；
  `ddm.tick()` 字节码里**没有任何** `getEntities` / `AABB.inflate` ⇒ 睡着后怪物靠近**不会**被叫醒。
  （旧实现每 100 tick 复查 = 自创行为，夜里刷只僵尸就把人弹出床。）
- ★ 入睡窗口 `dayTime % 24000 ∈ [12542, 23459]`（与原版 `isNight` 一致）。
- ★ 跳夜后 `dayTime` 归 0（本项目 `dayTime` 就是 `% 24000` 的当日时间，等价于原版
  "先 +24000 再截到 24000 的整数倍"）。
- ★ 跳夜会 `clearWeatherForSleep()` —— 与原版 `if (DO_WEATHER_CYCLE && isRaining()) resetWeatherCycle()` 对应。
- ★ `stopSleepInBed` 原版把 `sleepCounter` 置 `wakeImmediately ? 0 : 100`；
  本项目 `startSleeping` 已置 0，**不需要**在 `stopSleeping` 里补。

### 未做
`playersSleepingPercentage` 游戏规则（固定 100%）、幻翼生成（`ticksSinceRest` 只计数）、
`block.minecraft.bed.no_sleep` / `not_safe` 原文案（现为中文硬编码）。

### ★★ 写用例的两条注意
- **多玩家场景必须同步 tick**（少 tick 一个人就会永远差 1 刻）。
- 测"睡着后才发生的事"时，**顺序**是关键：先满足入睡条件 → 入睡 → 再改变外部条件。

---

## D13. 世界生成 · 全局单例与存档链路（#124 / #21）

- ★★★ **【#124】`NoiseHolder.sharedFactory()` 的懒加载必须与 `setWorldSeed` 用同一套
  `upgradeSeedTo128bit`**。旧懒加载走**裸 64 位**种子，而 `setWorldSeed` 走 128 位升级 ⇒
  任何在 `setWorldSeed` **之前**碰噪声的代码（无头用例先跑一次区块生成、某注册表静态初始化）
  都会把 `SHARED_FACTORY` 按错种子建好；之后重建工厂也**不会更新已建好的 `NormalNoise`**
  ⇒ 全进程噪声错位。
  ★★★ **判据：单独跑 PASS / 全量跑 FAIL ⇒ 先查"谁先初始化了全局单例"**，别怀疑被测逻辑。
  用例：`aquiferparity` 现在自己 `setWorldSeed(SEED,0)`，不再依赖执行顺序。
- ★★★ **【#21】区块存档必须 24 层全写**：旧 `createAnvilNbtFromChunk` 用
  `if (!hasBlocks) continue` 只写有方块的 **8 / 24** 层 ⇒ 另 16 层 **`biomes` 全丢**
  （读回后 `getBiome(x,y,z)` 在这些高度上错，影响客户端群系混色/雾色）。
- ★★★ **光照数组不得写全零**：旧实现无条件写 `new byte[2048]` 给 `BlockLight`/`SkyLight`。
  原版**看到这两个键存在就认为"光照已计算完毕"、不会重算** ⇒ 读回整片黑暗。
  无真实数据时必须**省略该键**（而不是写零）。本项目读回不读它们（`lightComputed=false` 重算），
  所以本地没暴露，但每区块白写 **32 KB** 且给原版客户端/工具埋雷。
- 用例 `chunksave`（`TestChunkSaveRoundtrip`，9 项）：生成 → 序列化 → 落盘 → 读回 →
  **逐方块比较**（98304 列、0 差异）+ `sections` 数 = 24 + 每层 `biomes` palette 非空 +
  无全零光照 + 每层 `data` 长度 = `ceil(4096/(64/bits))` + **判别力**（清空一个 section 的
  `data` ⇒ 必须报出 3189 处差异）。
- ★ 用户报的"重进服务器区块透明"（#21）**症状未能无头复现**：以上是链路上确凿的缺陷，
  但**不能断言症状已修**，需实机验证。

---

## D14. 实体同步 · 音效（#125 / #126）

- ★★★ **"客户端自己跑物理"的实体不能每 tick 发相对增量**（#126）：`rel_entity_move(0x33)` 是相对
  **客户端当前位置**叠加的，而客户端同时也在跑 `ItemEntity.tick` 的流体/重力 ⇒ **位移算两遍** ⇒
  冲过头 → 下次同步拉回 ⇒ "水中掉落物来回抽搐"；玩家离远收不到包反而正常（症状即判据）。
  原版 `ServerEntity.updateInterval` 对掉落物 = **20 tick**，且发**累计位移**。
  本项目：`EntityManager.planItemSync(...)` 纯函数 + `Entity.syncX/Y/Z`；
  ★ 判据：**先问"客户端是否自己模拟该实体"** —— 掉落物/经验球/本机玩家 ⇒ 低频 + 累计；
  生物（客户端只按包插值）⇒ 每 tick 增量正确。
- ★★ **方块音效表 5 列全存**（#125）：`break step place hit fall`。曾只存前三列 ⇒ `hit`/`fall` 丢掉。
- ★★ **落地音只在 `dmg > 0` 时播**（`LivingEntity.causeFallDamage`，`chl`）：先
  `getFallDamageSound(dmg)`（`dmg > 4 ? big_fall : small_fall`，1.0/1.0），再
  `playBlockFallSound()`（`fm()`：`floor(y-0.2)` 那格、非空气、音量 **×0.5**、音高 **×0.75**），再受伤音。
  玩家用 `entity.player.big_fall/small_fall`。
- ★ **`step` / `hit`（挖掘）对**本机玩家**是客户端自己播的**，服务端只需给其他实体播 step；
  完整 step 需 `walkDist`/`nextStep` 积分（`cgk`：`walkDist += (onGround?f6:f7)`；
  `walkDist > nextStep && !state.isAir()`；`nextStep = floor(walkDist)+1`）。

---

## D15. 容器方块（#127 酿造台）

- ★★★ **燃料是"次数"不是"剩余 tick"**：`BrewingStandBlockEntity`（`elf`）的 `v` = 燃料**次数**
  （加一次置 **20**，每 400 tick 消耗 1 次），`s` = `brewTime`（400 倒数）。
  **启动时才 `v--`**（同一 tick 里先 `v=20` 再 `v--` ⇒ 启动瞬间显示 19）。
  ★ 客户端 data 槽只有 **2** 个（`checkContainerDataCount(containerData, 2)`）：
  0 = `brewTime`、1 = 燃料次数（0..20）—— 不是"剩余比例"。
- ★★★ **中途换材料要取消**：`if (!canBrew || !ingredient.matches(remembered)) s = 0`。
- ★★★ **`persistX` / `loadX` 必须逐字段核对**：`persistBrewingAndGet` 写 `BrewTime`/`Fuel`/`FuelTotal`，
  而 `loadBrewingFromBE` 曾**一个都没读** ⇒ 重启后进度归零、燃料清零。
- ★★★ **容器 tick 由"区块加载"驱动，不能由"打开 UI"驱动**：`ContainerStore.onChunkLoaded(dim,cx,cz)`
  扫 block entity 登记（已在 `WorldManager` 两处加载钩子调用）。
  UI 驱动 = 关掉界面就停工，而玩家恰恰是放好材料去干别的。

---

## D16. 信标（#128）

- ★★★ **层数必须每 tick 从世界重算**（原版 `BeaconBlockEntity.tick` → `updateBase`）。
  旧实现把层数缓存进 `BeaconData.levels`，只在**打开 UI / 确认效果**时写 ⇒ 金字塔后补/被拆、
  或从未确认过效果时 `levels = 0`，`if (levels < 1) continue` 把所有效果挡掉。
  `ContainerStore.beaconLevels(dim,x,y,z)`：层 l 要求 `y-l` 那层是 **(2l+1)² 实心**（不是空心环），
  自下而上连续；底座 = 铁/金/钻石/绿宝石/下界合金块。
- ★★★ **效果决策**（`ContainerStore.beaconEffectsFor`）：主效果 `amp 0`；**副效果只有 4 层才有**；
  4 层且主副相同 ⇒ 主效果升 II 级（`amp 1`）且不再单独给副效果；时长 `(9+2L)*20` = 220/260/300/340。
  旧实现主 `amp=1`、副 `amp=2`、副效果不看层数。
- ★★ **判据：`if (cached > 0)` 这类门控，先问"缓存谁来更新、漏了会怎样"** ——
  凡是原版能每 tick 重算的（信标层数、酿造可否、红石信号）都不要缓存。
- 用例 `beaconlevel` 18 项（含"顶层内部缺一块 ⇒ 掉层"的判别力：只查外环的近似会给 4 层）。

---

## D17. 矿车沿轨移动（#129）

- ★★★ **不要"先对齐格中心再出发"**：旧实现 `if (离中心 > ε) 朝中心移动 else { 吸附中心; 朝下一格 step }`
  ⇒ 前进 `step` 与后退 `step` 逐 tick 交替，**净位移 ≈ 0**（实测 20 tick 只有 0.005 格）。
  既"开不动"又"高频抖动"，一个 bug 两个症状。
  正确：**始终朝「当前格中心 + dir」前进**。
- ★★★ **"到达某点"的判定用投影，不要用"距离 < ε"**：0.3 速一步 0.3 格会**跨过**中心
  （`1.35 → 1.61`），`off` 永远 ≥ 0.11 ⇒ 弯道永不转（第一版就踩了）。
  用 `ahead = (center - pos)·dir <= 0`（跨越检测）。
- ★★ **转向时不吸附中心**（会把已越过中心的车往回拉，等于把抖动引回来）；
  转向逻辑对合法轨道幂等，每 tick 重跑安全。
- ★★ 弯道形状必须与行进方向匹配：向东行驶转南 ⇒ 弯道是 **`south_west`**（西+南两口），
  写成 `south_east`（南+东）会因"从西侧进不去"而停住。
- 用例 `minecart` 8 项（红测 `-Dcharun.legacyMinecartMove=true` ⇒ 倒退 10 次、净位移 0.005）。

---

## D18. 区块包 BE 列表（#130）

- ★★★ **`packedXZ = ((x & 15) << 4) | (z & 15)`**（x 在**高**半字节），`y` 是**世界 y**（short）。
  编码在 `aeq$a.create(BlockEntity)`，解码在 `aeq.a(...)`：`x = chunkX + ((p >> 4) & 15)`、`z = chunkZ + (p & 15)`。
  写反 ⇒ 每个 BE 落到 **(z, x)** ⇒ 告示牌/箱子/床（**模型来自 BE 渲染器**）重进后"透明"。
  ★ 正常游戏时不暴露，因为客户端在放置时自己创建了 BE。
- ★★ **两个"看起来像 bug 其实不是"**（照旧版印象去改会改坏）：
  1. `PalettedContainer` 的 `bits=15` 直连调色板 **不写调色板** —— `GlobalPalette.write` 是空方法；
  2. 1.21.11 的 `FriendlyByteBuf.writeLongArray` **不带 VarInt 长度前缀**（`wx.b(long[])` 定长循环写）。
  所以段数据 `short nonAir + byte bits + [调色板] + 裸 longs` 是对的。
- 用例 `chunkbe` 7 项（红测 `-Dcharun.legacyBePack=true` ⇒ 解出 (3,1)）。

---

## D19. 下界要塞（#131，负结果 + 回归守卫）

- ✅ **要塞里确实有烈焰人刷怪笼**：`NetherFortressPieces.CastleSmallCorridor`（MonsterThrone 变体）
  放 `spawner` + `spawnerNbt`（`SpawnData.entity.id = minecraft:blaze`）。
  实测种子 1234567、36 区块 X[0..5] Z[-8..-3] 就有一座要塞（砖 3217、笼子 2 @34,63,-86 / @58,63,-73）。
  要塞很稀疏（间距 27 区块，≈1/729），"没找到"通常是区域太小。
- ★★★ **`#31` 那类"房间有、笼子没有"是静默失效**：`ProceduralStructureStart` 对每个相交区块
  各调一次 `build()`，而 `WorldGenLevel.setBlock` 只接受以当前区块为中心的 3×3 写窗口 ⇒
  一旦用"只放一次"的布尔守卫，首次落在写不到的区块就永久跳过。
  **判定**：结构里"唯一坐标的装饰物"（刷怪笼/箱子/信标）一律**每次 clipInside 通过就写**（幂等）。
  用例 `fortresspawner` 6 项（红测 `-Dcharun.legacyNoSpawner=true` ⇒ 笼子 0）。
- 探针 `ProbeFortressSpawner <n> <seed> <x0> <z0>`：统计下界砖/笼子数/每个笼子的 `SpawnData.entity.id`。

---

## D20. 性能测量（#133，实测数据）

- **基线**：`HotspotBench 8 8`（种子 1234567，8 秒/轮）稳态 **≈26.6 ms/区块**（中位，7 次复测）。
  ★★★ **首轮必丢**（冷启动比稳态慢 20~30%，本轮首轮 34.93 vs 稳态 26.6）。
- **JFR 自耗分布**（`jfr print --events jdk.ExecutionSample` 按栈顶帧聚合，1896 样本）：
  `sampleAndLerp` **20.7%** > `RTree$SubTree.search` **10.2%** > `ImprovedNoise.noise` 8.9% >
  `aquifer.computeSubstance` 5.9% > `fillAllDirectly` 5.4% > `NoiseInterpolator.compute` 3.5% >
  `BiomeManager.getBiome` 3.4%（8 角模糊查询，与原版 `dxq` 一致）> `computeHeightmaps` 3.1%。
- ★★★ **A/B 必须交替跑**：先跑 3 次 A 再跑 3 次 B，机器漂移会被算进差值
  （本轮"28.15 → 26.64"看着像 −5.9%，交替后只有 **−0.6%**，落在噪声内）。
- ★★ **"省几次字符串比较"这类微优化不改性能**（实测 0.6%，噪声级）——
  瓶颈在**每区块 98304 次密度求值**（与原版同量），差距在**单次求值成本**（虚调用 + 接口取值）。
  再上台阶需要**密度树拍平成操作码解释器**（多轮改造）。
