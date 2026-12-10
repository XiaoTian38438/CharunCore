# Bug 列表

> 编号**已重排**（2026-12-05），从 1 开始连续编号。每条后面用「旧 #xxx」标注它原来的编号，
> `bug_memory.md` 里的历史引用仍按旧号查。
>
> 标记：`~~删除线~~` = 已修复并验证 ｜ **粗体** = 已有代码修复、**待真机验证** ｜ 无标记 = 未处理
>
> 更早的条目（旧 #1..#159 与「第二轮 45 条」）在 **`bug_archive.md`**，内容原样保留。

## 一、已修 · 待真机验证

**1. 元数据序列化器 id 全表写错（生成生物 / 进末地 / 睡觉 三处断线）**（旧 #187）
   客户端 `Invalid entity data item type` 与 `set_entity_data` 解码越界的共同根因：
   id 取的是 `aly` 字段**声明顺序**，真值是 `static{}` 的**注册顺序**。
   已修：Pose 21→20、Boolean 10→8、VillagerData→18，末地水晶/婴儿标记一并纠正。

**2b. 村民元数据索引写错 → 重进游戏崩溃**（旧 #193，本轮实测）
   客户端：`Invalid entity data item type for field 17 on entity 村民: old=Integer, new=VillagerData`。
   索引 17 是 `AbstractVillager.DATA_UNHAPPY`（Integer），村民自己的访问器是 **18**。
   已修：`writeVillagerDataMetadata` 的 index 17→18（序列化器 id 也是 18）。

**2. 睡觉不躺下（站着睡）**（旧 #192 / #195 / #196）—— **实机已确认修好**
   已做三处：① `syncOnFire`/`broadcastMetadata` 不再把 pose 写死成 5/0 翻回站立；
   ② 入睡时的包序改成**先同步位置、再发 pose**（客户端处理位置包会重算一次姿态），
   并在 1 刻/3 刻后各补发一次；③ **睡眠期间每 20 刻补发一次 pose=SLEEPING**
   （客户端姿态是本地每 tick 重算的，一次丢失就立起来，原版靠每 tick 同步兜底）。
   另：`setBedOccupied` 现在会同时设置**床的两半**（原版 `BedBlock.setOccupied` 语义）。

**3. 成就界面只剩一个图标（全部重叠在原点）**（旧 #188）
   datapack 没有 x/y，我们一直发 0，客户端按 `x * 28` 摆节点。已加服务端树形布局
   （x=深度、y=叶子序、父节点取首末子中点）。

**4. 帧率低到不能玩：FluidEngine 40~95ms/tick**（旧 #189）
   单刻预算 30000→4000 + 6ms 时间闸 + 静水剪枝（六面都流不动的流体格不入队）。

**5. 三叉戟一按右键就飞出去**（旧 #190）
   改为蓄力：松手才投掷，满 0.5s 才真出手；激流在水里/雨中仍即时。

**6. 末地船有鞘翅与战利品**（旧 #185）—— 代码级已验证（`endship` 用例 12 项）。

**6b. 栅栏 / 玻璃板 / 铁栏杆的自动连接**（旧 #184）—— 实机**已确认修好**。

## 二、已修并实机确认（原"待修"里的两条）

7. ~~**石墙渲染不对**~~（旧 #191）
   三条根因：① 放置后**又用未更新的默认态广播了一次**，把刚算好的连接打回孤立态；
   ② `up` 判据写成"上方是实心方块"（原版 `shouldRaisePost` 还含"上方有 `up=true` 的墙 /
   端头·拐角·T 字口 / `#wall_post_override` 标签块"）；③ `tall` 查的是**邻格上方**，
   原版查**自身正上方**的底面是否遮盖该方向臂。另补"上层墙变化向下传播"。
   红测 `-Dcharun.legacyWall=true`（`autoconn` 9/25 红）。

8. ~~**床重进游戏后变透明**~~（旧 #191 续）
   根因：**缺 `minecraft:bed` 方块实体** —— 放置当次靠客户端本地预测渲染，重进后按区块包
   `blockEntities` 重建就没了。现在放置即建 BE（两半都建）、方块被清/替换时移除、
   旧存档在区块载入时自动补齐。红测 `-Dcharun.legacyBedBe=true`（`blockroundtrip` 2/11 红）。

9. ~~**睡觉不躺下**~~（旧 #192/#195/#196）
   根因：客户端 `LivingEntity.isSleeping()` 读的是 **`SLEEPING_POS_ID`（index 14，
   序列化器 11 = `Optional<BlockPos>`）**，**不是 Pose**。我们从来没发过 index 14，
   于是 `LocalPlayer` 每 tick 把 Pose 覆写回 STANDING。
   另：此前"每 20 刻补发 pose"反而害事 —— 每条 index 14 都会让客户端 `setPosToBed`
   把人抬回 `bedY+0.6875`，随后落回床面 `bedY+0.5625`，形成每秒一次的上下抽动。已移除。
   红测 `-Dcharun.legacySleepPos=true`（`sleep` 2/30 红）。

## 三、待修

10. ~~**折跃门样式不对**~~（旧 #180 续）—— **已修（样式 + 外岛虚空回退小岛 + 持久化）**
    - 实机反馈"样式对了，但把我传送进虚空"：根因是**落点区块没加载**时直接算落点 ——
      tick 线程读未加载区块恒为 0、`setBlock` 是空操作，于是 `surface=-1` → padY 兜底 74，
      平台一块没写进去，人直接掉虚空。现已改为**异步状态机**：
      记方向 → IO 预载 → tick 每刻查 → 沿径向外推（1024 起，每次 +16，上限 2200）找
      "有陆地的 chunk" → 按真实地形取最高可站立面 → 旁边放返程门。
    - 实测末地外岛分布：半径 200~800 全空、1024 只有 2/8 方向、1280 有 6/8
      ⇒ 原版"从 1024 起扫虚空↔陆地交界"的做法是对的，旧实现取 96~1000 随机半径必然掉虚空。
    - **外岛虚空回退与持久化已补齐**：`NetworkHandler.buildGatewayLandingPlatform` 在虚空落点处按原版 `EndIslandFeature` 生成阶梯圆锥末地石小岛（`-Dcharun.legacyGatewayVoid=true` 可复现虚空无岛）；`EndDragonFight` 已持久化 `usedGateways` 与 `podiumY`（`-Dcharun.legacyPodiumY=true`），击杀上限 20 座（每次 1 座）。
    - 坐标：`angle = 2*(-π + (π/20)*idx)`，`x=floor(96cos)`、`z=floor(96sin)`、**y 恒为 75**；3×5×3 盒子里"中心一扇门 + 上下各一顶基岩十字帽（共 12 格）+ 门平面清空"，没有地板/四角立柱。
    用例 `gatewayshape`、`structrefactor` 通过。

11. ~~**击败末影龙后祭坛样式变了 + 龙蛋不瞬移、无重力**~~（旧 #180 续）—— **已修**
    - 龙蛋：`DragonEggBlock` 在 `status=0`（`attack`）拦截触发瞬移，并补齐重力与 `dy=0` `notifyGravityAbove`；用例 `dragegg` 14 项通过（`-Dcharun.legacyDragonEgg=true`）。
    - **祭坛样式（已修）**：根因是 `EndDragonFight.onDragonDeath()` 误调用不存在于原版的 `buildRespawnPillars()`，额外造出 4 根 3 格高黑曜石柱，且水晶高度写成 `podiumY + 4` 而非基岩边缘 `podiumY + 1`。已移除虚假柱子（`-Dcharun.legacyEndPillarRespawn=true`），门框非空气方块数与原版一致为 **82**（81 + `dragon_egg`；旧实现 94）；用例 `endportal`、`dragon`、`structrefactor` 通过。

12. ~~**重进服务器区块透明 / 加载不出**~~（旧 二轮 #21）—— **已定位并发/协议两处根因并修复**：
    - `NetworkHandler` `0x25`（`ClientboundForgetLevelChunkPacket`）写成了 `writeInt(cx); writeInt(cz)`，而原版 1.21.11 线格式为 `ChunkPos.toLong()` = `writeLong((cx & 0xFFFFFFFFL) | ((cz & 0xFFFFFFFFL) << 32))`（大端序先 `cz` 后 `cx`）→ 跨区块时卸载了转置坐标 `(cz, cx)` 导致视野内真实区块被客户端删掉变透明（`-Dcharun.legacyUnloadChunkOrder=true`）。
    - `NetworkHandler.pumpChunkSends()` 提交 `ioExecutor` 后不等完成就立刻排入 `ctx.executor()`，因 `ready.isEmpty()` 丢弃整批已生成区块并反复重复入队引发 IO 积压雪崩；已改为 `inFlightChunkKeys` + `readyChunkSends` 异步就绪合批下发并显式 `ctx.flush()`（`-Dcharun.legacyChunkPump=true`）。
    - 用例 `chunk`（`TestChunkBatch`）14/14 通过。

13. **玩家莫名崩溃**（旧 二轮 #44）—— 缺可复现日志。

14. ~~**下界要塞 / 主世界要塞不连接 + 结构跨区块切断**~~（旧 #181 续）—— **已定位并修复两处真正根因**：
    - `NetherFortressPieces.Piece.worldZ` 与 `StrongholdPieces.Piece.worldZ` 对 `'W'`/`'E'` 朝向均返回 `box.minZ + z`（原版 `StructurePiece.b` 应为 `box.minZ + x`）→ 全部东西向走廊/桥梁/房间坍塌成斜线互不相通（`-Dcharun.legacyPieceWorldZ=true`）。
    - `DensityRouterChunkGenerator.generate()` 原仅预注册 `3×3` 邻域结构，且 `NonJigsawPlacer` 受 `WRITE_RADIUS=1` 裁剪 → 外围区块先于锚点生成时结构永久切碎（村庄单块实测差 1388 格）。已补充通用远窗口注册 `registerFarAllStarts` 与可裁剪 `RecordedWorldGenLevel`（`-Dcharun.legacyFarStructWindow=true`），并升级 `WorldManager.CHUNK_GEN_VERSION` 到 `3` 自动自愈旧存盘区块。

20. ~~**ticks 延迟飙升 (`FluidEngine=157.1ms` / `RandomTickEngine=9.2ms`) + 客户端帧率骤降**~~（实机 `[TickStats]` 日志定位）：
    - `FluidEngine.tick()` 原把 `PROCESS_BUDGET_NANOS` 检查放在从 `pendingFluids` 拷贝到 `batch` 的极快循环中，真正执行 4000 个 `processFluid()` 的主循环完全无时间检查，且将未到期条目混在无序集合里每刻全量扫描，瞬时洪泛数千个 `0x08` + `LightEngine` 更新拖垮帧率；已拆分为即时队列 + 按 tick 分桶的 `delayedFluids`，并在 `processFluid` 执行循环内严控 4ms / 400 条双闸门（`-Dcharun.legacyFluidBudget=true`），同时 `scheduleChunkFluids` 跳过空 section 与非流体格。
    - `RandomTickEngine.randomTickChunk` 改为直接从 `Chunk.Section.getBlocks()` 读取 `stateId` 并按静态懒加载 `INTEREST_STATES` 表 O(1) 过滤惰性地形方块（`-Dcharun.legacyRandomTickScan=true`）。

## 四、结构子系统重构（2026-12-06 已完成主体重构与三维度对拍）

按 **`docs/重构-结构系统.md`** 完成结构子系统重构与原版 1.21.11 三维度自动化对拍：
- **对拍门禁 `structure-parity`**：99 组基线样本 `OK_BASIC=82, PIECES_DIFF=13, ID_MISMATCH=3, MISSING=1`（由重构前 `OK_BASIC=7, MISSING=48, NO_START_NONJIGSAW=15, PIECES_DIFF=27, ID_MISMATCH=2` 提升至 `NO_START_NONJIGSAW=0`）；出口祭坛非空气 `82`；`spawnOverridesLoadedCount=6`；`end_city_treasure` 1000 次掷骰 `elytra=0`。
- **关键根因与修复**：退役 `worldgen/structure/` 旧 v1 代码；修 `G1 spawn_overrides` 6 项解析与查询 + `Chunk.StructureSpan` Anvil `"charun_structures"` 持久化（`G5`）；修 `G3 BlockTransform` `Mirror.LEFT_RIGHT`/`FRONT_BACK` 对调与方块状态镜像；启用 `G4 ProcessorList`（含 `blockstate_match`、`append_loot`、`capped`、内联 JSON）；新增 `FeaturePoolElement`/`ListPoolElement`/`skipAir` 与 `JigsawPlacement` 作用域裁剪（`Scope`）+ 优先级队列（`G8`）；修 `/locate` 强查找（`G6`）；修 `ConcentricRingsStructurePlacement` 切回 `LegacyRandomSource`（要塞环带 `(11,143)` 等与原版一致）；修 `EndIslandDensityFunction` 接入真实 `worldSeed`（解决外岛 `(64,-35)` 等末端城市缺失）；修 `NonJigsawPlacer` `igloo`/`ocean_ruin` 堆叠与变体。
- **专项验收**：`structrefactor` 22/22 通过，对应 12 个 `-Dcharun.legacyXxx=true` 红测开关均已验证触发 FAIL。

## 五、新增（实机反馈）

15. **鞘翅无法飞行** —— 穿上鞘翅后无法进入滑翔（需正确发 `FALL_FLYING` 标志并对移动做校验）。

16. **潜影贝攻击逻辑不对** —— 应周期性开壳发射追踪弹（`shulker_bullet`），当前行为不符。

17. **末地船战利品太少**（部分对齐：已移除 `end_city_treasure.json` 虚假 `elytra` 条目，并修复 `LootTableLoader` 缺省 `bonus_rolls` 按原版取 `0`；1000 抽样 `total=10597, elytra=0`）—— 仍需核对实机末地船宝箱容器绑定与数量体感。

18. **展示框里的物品取不下来、也不能旋转** —— 原版空手右键旋转 45°、潜行/破坏取物，两条都缺。

19. **火焰 / 岩浆 / 仙人掌不销毁掉落物** —— 原版这三类方块会销毁接触到的物品实体。
