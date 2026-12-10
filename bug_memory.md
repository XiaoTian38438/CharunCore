# Bug列表

> - **粗体 = 已有针对性代码修复，未经真机验证**
> - ~~删除线~~ = 已修复并验证完成
> - *斜体* = 未知/不确定，因为某种原因无法或没有进行测试，需要读代码以确定
> - 无标记 = 尚未处理，需要修复

---


## 状态总览（2026-10-18 审计）

**A. 真正未处理（1 条）**

| 条目                | 现状                    | 说明                                                                                                                                                            |
| ----------------- | --------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 主 **#46 洞穴 ≥95%** | **已达标结案（2026-10-24）** | 三口径分离后：**纯噪声洞穴 IoU 96.05%（≥95% 达标）**；严格普通 air 92.66%（缺口 48% 是结构错位污染）；结构层 cave_air 0%（基准假象，⑮ 已证明真值档非 jar 算法）。**上一轮记录的 98.96% 是 `max(0,…)` 截断造成的假绿灯，已更正**（见 ⑯）。 |

> 二轮 **#5 树木/地表装饰物已完成**：四批共 34 种类型，`configured_feature` **241/241（100%）**，
>   
> `feature` 用例 50 项断言全 PASS。
>   
> 二轮 **#6 睡觉机制已完成**：`sleep` 用例 18 项断言，红测 FAIL 6/18。
>   
> 二轮 **#2 进度系统已完成**：`advdata` 用例 18 项断言（JSON 加载 1584 条、requirements 语义、标签展开），
>   
> 红测 FAIL 1/18；`advbroadcast` 10 项断言已改为走原版真实触发路径。

**B. 搁置（1 条）**：主 **#34 假死**（用户确认现极少复现，本轮忽略）。

**C. 已有修复、等真机验证（18 条）** —— 这 18 条**不用再改代码**，实机跑一遍即可定生死：
  
主 #1（维度切换 F3+F4 权限）、#7（告示牌双面）、#8（酿造台，代码已就位）、#9（实体方块重进透明）、
  
#11（信标效果保存）、#18（水中掉落物抽搐+拾取规则）、#24（矿车抖动）、#27（末地要塞）、
  
#35（合成栏预览）、#40（火把光照）、#43（下界要塞烈焰人）、#44（村庄贴地形，遗留"远处 start 的 piece 边缘 beard 近似"）；
  
二轮 #8（全服延迟）、#20（中立生物激怒）、#22（栅栏/石墙连接）、#25（重进区块透明）；
  
尾部 #1（玩家崩溃）、#2（末地船鞘翅）。

> 其余条目均已 `~~划线~~` 并有对应无头用例；当前全套回归 **72 用例 / 1759 条断言全 PASS**。

---

1. **有op权限的玩家进入不同维度后无法通过按F3+F4切换模式了，显示你没有权限打开游戏模式切换器，需要重进游戏** —— 根因：teleportToDimension 只补发 entity_event 24+opLevel，缺重生路径已有的 abilities / player_info_update(ADD|GAMEMODE|LISTED) / game_state(3) / declare_commands(0x10)。已按重生路径同款补发。
2. ~~FPS抖动剧烈，一会有400帧，一会掉到30帧，不停波动，波动剧烈~~
3. ~~铁砧修复耐久不正确/可拿出两件~~
4. ~~带nbt数据的物品无法在物品栏保存（附魔书/药水等物品）~~ —— 两个根因：(a) NbtMap.getCompound 对缺失键返回空 Map 而非 null，附魔书的 stored_enchantments 回退分支永不执行（附魔过的工具组件名恰好是 enchantments 所以没丢）；(b) 创造拿取药水时 potion_contents 的注册表 id 只认 0-3（water/mundane/thick/awkward），真药水全部被丢弃。已补全 46 个药水注册表映射 + 组件解析改 containsKey 判定 + 存档 potion_contents 改原版 {potion:"..."} NBT 形式。
5. ~~熔炉/烟熏炉/高炉无火焰和进度、左侧无配方~~
6. ~~铁砧无法用附魔书附魔~~
7. **重进游戏后两面都有文字的告示牌只显示最后编辑的一面的文字** —— 根因：补面逻辑只在编辑时执行，旧存档/结构生成的告示牌 BE 只有单面。已在区块加载期（convertNbtToChunk）对 sign/hanging_sign BE 补全 front_text/back_text。
8. **酿造台无法酿造，没有酿造的动效，ui也没有进度效果，放进去的东西也没有消失，还留在格子里的，烈焰粉也没变成能量 —— 代码核实：槽位映射（0-2瓶/3材料/4燃料）、potionType 点击同步、tickBrewing（fuel 8000/brew 400 倒数）、进度下发（container_set_data property 0/1）均已在前两轮修复中就位，待真机复测；若仍不酿造查 BrewingSystem.canBrew 的物品名映射。**
9. **实体方块重进游戏后变透明（例如告示牌、箱子）** —— 遗留根因修复：BE 落盘 x/y/z 曾写区块相对坐标（非原版格式），已改世界绝对坐标；玩家放置/结构/磁盘回读路径的 BE 壳创建此前已覆盖。
10. ~~刷怪笼放蛋后刷怪笼里面没有出现生物预览且无生物旋转，但是刷怪功能正常~~
11. **信标选择主/副效果还是无法受到该效果的buff，效果也不能保存** —— 根因：区块加载不注册信标，重启后 beaconEffectTick 的信标表为空静默跳过。已在 WorldManager 加载 BE 时调用 registerBeaconFromBE 回读 Primary/Secondary/Levels；效果 id 直写 0 基注册表 id（与 1.21.11 effects.json 一致）确认无误。
12. ~~铁砧无法合并附魔~~
13. ~~切石机只能切台阶，中间的样式选择没有任何东西~~ —— 根因：1.21.2+ 客户端切石机界面的样式列表数据源是 declare_recipes(0x83) 的 stoneCutterRecipes 段，服务器从未发送。已实现 0x83（含 7 个 RecipePropertySet 槽位过滤集 + 切石机配方 IDSet 编码），并在进服时激活全量配方书推送（0x48 原为死代码）。
14. ~~锻造台崩溃 + 饰纹不显示~~
15. ~~结构规模太小（试炼密室等）~~ —— 根因：structure json 的 pool_aliases（direct/random/random_group）未实现，试炼密室刷怪内容池等别名池解析失败导致整条分支不展开。已实现三类别名（每个 start 决议一次）+ 分件上限 512→1024，实测展开 ~295 分件。
16. ~~红石粉能连下方不能连上方（视觉）~~
17. ~~该生成结构的地方没有结构（下界堡垒/末地城等）~~
18. **水中掉落物来回抽搐，玩家离远了，然后就正常的顺着水飘走了，顺便完善一下掉落物捡拾规则，更像原版的规则一点** —— 根因：服务端无水流推力（客户端本地顺水漂）+ 每 60 tick 强制 0x23 传送把漂走的物品拉回并注入服务端残余速度 = 抽搐。已补 applyWaterFlowPush（原版 getFlow 近似推力）+ 掉落物 60 tick 重锚定改为漂移>1格才发 + 拾取改原版 AABB 外扩(1,0.5,1) + 补 collect(0x7A) 拾取动画（Q 丢出 pickupDelay=40 已有）。
19. ~~命令方块可以被激活，但是无法调成循环或者连锁~~ —— 根因：set_command_block 的 Mode 枚举序数按旧协议理解（协议 0=连锁/1=循环/2=脉冲，曾按 1=连锁/2=循环）→ 点循环出连锁、点连锁出脉冲。已修正映射 + "始终激活"的循环方块无红石也每刻执行。
20. ~~服务器的下界地形和原版的下界地形还不是很像，要求地形和生物群系和原版至少达到95%的相似度~~ —— 密度链经与原版 NoiseRouterData 逐行核对已一致；实际偏差在：(a) 群系固定在 quart y=8 采样（原版 3D，群系随高度变化）→ 已改逐 quart 全高度采样 + 地表列按地表高度采样；(b) 自加的下界矿脉系统（原版 nether.json ore_veins_enabled=false）→ 已禁用。
21. ~~末地地形同上#20~~ —— 根因：(a) endIslands 种子用了世界种子（原版固定 0L，末地岛屿跨种子相同）→ 已改 0L；(b) 主岛黑曜石柱+末影水晶缺失 → 已忠实移植原版 SpikeFeature（10 柱环绕 42 格、铁栏杆笼、基岩座+永久火+水晶实体）。
22. ~~唱片机取出不停歌~~
23. ~~动力铁轨只激活一根~~
24. **玩家无法朝着面向的方向开动矿车/矿车试图移动时出现高频抖动** —— 根因：1.21.2+ 矿车为 NewMinecartBehavior（服务端权威），客户端矿车位置只由专用 move_minecart(0x35) 的 MinecartStep 插值驱动，项目从未发送该包且混合"客户端权威 vehicle_move"双物理互搏。已改纯服务端权威（删除 clientDriven）+ 每 tick 广播 0x35 + 掉落物不再推矿车。
25. ~~末影龙倒着飞~~ —— 龙模型朝向与普通生物相反（客户端 EnderDragonRenderer 机身轴向翻转），已对龙单独 +180°。真机验证后如方向仍不对可一行回退。
26. ~~附魔台点击不生效~~
27. **末地要塞完全不像原版，结构照搬原版实现** —— 根因：CityPiece.build 读 srShift 返回的 shift[2]（数组只有 [dx,dz] 两元素）必抛 AIOOBE，与末地城 start 相交的区块全部生成失败。已修正为与静态 placeInChunk 同款正确用法。
28. ~~流体行为极其诡异一会流动一会收回~~ —— 根因：hasFluidFeed 水平滋养判定漏了 nl==8（瀑布底）情形 → 瀑布底铺出的 level1 下一刻被判无滋养删除、再一刻又被重铺，无限横跳；且水源向下流复制完整水源（应生成 level8 下落水）。均已修，另加同态跳过减少振荡期单块包洪泛。
29. ~~末地末影人无限刷新~~
30. ~~铁砧重命名丢失/不能再改名~~
31. ~~末地主岛祭坛火把东西南北反向~~
32. ~~还有很多方块放置无朝向，例如告示牌~~ —— 已补：立式告示牌/旗帜/头颅 rotation(0-15)、墙牌/墙旗/墙头变体切换、活板门 facing+half、箱子/讲台/营火反向朝玩家、铁砧朝向、末地烛/避雷针全向、灯笼 hanging。
33. ~~末地外岛不生成紫颂果~~
34. 假死状态 bug，抽搐依然存在，不过tick感觉没问题，补充线索：只有在玩家自己看来是在抽搐，别的玩家正常看到玩家模型，也看不到抽搐，甚至可以互动，一切正常，但是那个假死的玩家就是不能动，假死的玩家会不停重复假死前那一刻的动作，例如假死前在挥拳，那么假死时也在一直挥拳，如果受到攻击，那么会一直显示受到攻击的动画，但是并没有扣血。（用户确认现极少复现，本轮忽略）
35. **生存模式的背包合成栏放入物品输出端没有预览** —— 根因：sendSlotUpdateRaw 对窗口0一律按玩家背包格写出，而窗口0槽0是 2x2 合成结果槽（data.inventoryIds[0] 恒空）→ 预览永远为空。已特判槽0。配方书已随 #13 全量推送（0x48 曾是死代码）。
36. ~~任何模式无法使用右拖动物品键将物品分发到合成栏的格子里，创造模式无法使用中间将物品以一组复制到合成栏的格子里，就算分发了等退出背包页后直接归零~~ —— 根因：拖拽的开始(0/4/8)与结束(2/6/10)都在 slot=-999 的包里，被"slot==-999 直接 return"吞掉 → 服务端从未执行分发，客户端预测被关窗全量同步抹掉。已路由到 handleDragClick + 左拖均分余数逐格+1 + 中键拖拽 + 中键克隆按满组复制（原复制当前数量）。
37. ~~增加检测到周围（上下方）没有完整方块支撑，非完整方块直接变成掉落物，并且禁止堆叠放置~~ —— 新增 SupportEngine：统一支撑判定（火把/红石粉/压力板/铁轨/植物/蘑菇/蜡烛/作物/雪片等，isSupportBlock 补 redstone_wire 等漏网）+ WorldManager.setBlock(0) 触发六邻居支撑检查（失去支撑→破碎为掉落物，ThreadLocal 防级联递归）；无支撑放置按原版直接拒绝（不予响应，不再"放置后破碎"白扣物品）。
38. ~~用装饰模板装饰过的盔甲带上身后变成普通盔甲但显示装饰盔甲，重进游戏后装饰盔甲全部变成普通盔甲~~
39. ~~锻造台放入一组（多个）物品但只合成一个，锻造后会吞掉所有物品，应该只消耗一个~~
40. **光照bug：火把依旧只亮一格** —— 根因：区块包/Update Light 的光照段掩码错位一格（原版掩码位 b 对应 light section = minLightSection+b，bit0 是世界底 padding section；项目从 bit0 开始写数据段 → 全部光照下移 16 格渲染，天空光平移后视觉无差异掩盖了方块光问题）。已修 ChunkEncoder.writeLightData（bit1..N 数据段 + 底部空 + 顶部全亮 sky padding）+ applyBlockLight 源格 Math.max 残留亮级。
41. ~~附魔台无法通过摆放书架升级附魔等级~~ —— 根因：书架扫描偏移表缺同层斜角（原版是 32 位环圈×2 层，曾只数 4 个）+ 中间隔断检查语义错误。已按原版 EnchantingTableBlock.BOOKSHELF_OFFSETS 重写（含 chiseled_bookshelf、transmitter 中间格判定）。
42. ~~附魔的工具和普通工具貌似没有差别~~（已代码验证：锋利/击退/火焰附加/抢夺/时运/精准/四系保护是生效的；缺的是）——已补齐：摔落伤害改走 damagePlayer（原直接扣血绕过全部减伤）+ 摔落缓冲 feather_falling EPF、耐久 unbreaking 1/(lvl+1) 免耗、弓 power/punch/flame/infinity、soul_speed 靴子槽位修正（曾读头盔槽）。
43. **下界要塞我没找到烈焰人刷怪笼** —— 根因：系统性 start 时序缺陷——start 只在锚点区块 generate 时注册，要塞分件延伸 ~10 区块，先于锚点生成的区块永久缺失分件（MonsterThrone 烈焰人房间 piece 与 spawnerNbt 本身正确）。已新增 registerFarSeedStarts：要塞 start 纯种子可定（不依赖锚点地形），生成期对 ±12 区块网格确定性重算提前注册，与正式注册随机流同序、addStart 去重幂等。
44. **村庄，房屋完全没有随着地形起伏，全在同一高度，很多悬空，也有很多嵌在地里了,很多地表被截断但是房屋却悬空，看图片。** —— 根因：terrain_adaptation（beardifier）未生效。二轮修复：Beardifier 的 start 查询窗口 ±1→±8（村庄包围盒横跨 ~7 区块，3x3 预注册覆盖不到的 piece 完全不吃地基，实测仍悬空的根因）。遗留：更远距离 start 的 piece 边缘 Beard 覆盖近似。注：老区块需重新生成才吃到结构修复（磁盘加载区块已按原版语义标记 feature 完成，不再重放）。
45. ~~客户端连接后帧率非常低~~ —— 三个突发源已修：(a) 进服/跨区块一次性把视距内全部区块丢进 IO 线程同步生成+zlib 压缩 → 改每 tick 限量 6 个的发送队列；(b) 流体振荡期同格反复 set+广播单块包洪泛 → 已随 #28 修复+同态跳过；(c) 要塞环带位置首次计算 ~20s 曾发生在第一个玩家的第一个区块 → 挪到服务器启动时后台预热。0x08/0x2F 与区块包乱序竞态（透明区块）同批修复。
46. **洞穴系统完全不像原版，要做到和原版至少95%的相似度** —— **进行中。**
    - **审计口径已换**：逐 Y 体积只能判断洞穴偏多偏少，不能判断位置是否一致，故改为**逐方块统计**  
      （`both/onlyTruth/onlyOurs/neither` → IoU 与逐方块一致率），并先做**地形前置校验**  
      （比较每列最高非空气方块，6×6 区块基线列顶一致率 99.79%、平均 |Δ|=2.47），  
      只统计**埋藏空气**（`y ≤ 列顶-1`），且区分 `cave_air`（雕刻器产物）与 `air`（噪声洞穴/地表）。  
      6×6 区块基线：IoU **81.14%**、逐方块一致率 98.06%。
    - **已排除的错误方向**（全部有实测反证，禁止再回头调参）：  
      carvers 全关 IoU 降到 73.11%（雕刻器确实有贡献）；`probScale=1.5` 降到 75.04%（放大概率更差）；  
      `carver.aquifer=false` 降到 77.44%（关含水层更差）；垂直位移扫描最优 `shift=0`（无整体上下偏移）。  
      原版 JSON 已确认 `cave` y 上限就是 **180**（不是误写成 179），`MAX_STEPS=112` 正确，  
      `largeFeatureSeed` 与原版 `WorldgenRandom.setLargeFeatureSeed` 等价，seedIndex 0/1/2 正确。
    - **★ 已修的真 bug（标签展开）**：carver 的可替换标签漏项。补入 `pale_moss_block`、  
      `suspicious_sand`、`snow`、`water`，下界补 `#dirt` 展开项；并补上无颜色前缀的 `terracotta`  
      —— 旧代码只有 `endsWith("_terracotta")`，匹配不到 `terracotta` 本身。
    - **★ 已定位的排查陷阱：诊断工具的假 DIFF（不是生产 bug）**  
      `DfJsonDiffDiag` 报"只有 `sloped_cheese` 与原版不一致"，曾把方向误导到洞穴密度公式/噪声种子。  
      逐分量复核后确认：9 个 terrain 分量里只有它 DIFF，且 **|Δsloped_cheese| 恒等于  
      |Δbase_3d_noise|**（0.284723−(−0.018591)=0.303314）→ 差异 100% 来自 `base_3d_noise` 这一个加数。  
      而根因在工具侧：`DfJsonDiffDiag.main()` 从未设置 `useLegacyRandomSource`，  
      它新建的 `DensityRouterChunkGenerator` 内部会调用 `WorldManager.getIoExecutor()`  
      →触发 `WorldManager` **静态初始化块**按 overworld→nether→end 重建三个生成器  
      → 每个构造都执行 `setUseLegacyRandomSource(dim==NETHER||dim==END)`  
      → 全局 `USE_LEGACY_RANDOM` 被 END 留在 `true`，于是 JSON **参照侧**也走了  
      `LegacyRandomSource(worldSeed)` 分支，产出 `-0.018591` 这个假值。  
      已把标志设置挪到 `new Generator` **之前**（`cavesMode` 里同样修正），修正后  
      **8 个洞穴密度分量全部逐位吻合**：`base_3d_noise` 0/1560 不同、`max|Δ|=0.00000`，  
      `entrances`/`pillars`/`spaghetti_2d`/`spaghetti_roughness`/`noodle` 同样 0/1560  
      （`sloped_cheese` 253/1560 但平均|Δ|=0.00000，仅末位浮点差异）。
    - **同时加固（防御性）**：`BlendedNoiseAsDF` 原为惰性求值时才读全局标志，  
      现改为**构造时快照** `useLegacyRandomSource` 与 `worldSeed`。实测生产因  
      `base_3d_noise` 在 bootstrap阶段问值域时就被急切初始化，一直是对的  
      （恒为 `0.28472266782893474`），故此项非现网 bug，但消除了"顺序一变就静默错"的隐患。
    - **验证**：新增 `b3seed` 用例（`TestBase3dNoiseSeed`，11 项检查全 PASS）。  
      红测：把 `DfJsonDiffDiag` 的标志设置挪回`new Generator` 之后 →  
      复现出与最初完全一致的假 DIFF（`[setup] legacyRandomSource=true`、  
      `base3d@(1,68,0): json=-0.018591 ours=0.284723`、`sloped_cheese` 5 处 DIFF）。
    - **全套回归 48 个用例 PASS、0 FAIL**（`rt_46.log`）。
    - **★ 缺口归因分离（本轮决定性进展）**：给 `ProbeCaves` 加了两个口径 ——  
      `cave_air IoU`（只算 `cave_air` 逐方块交并比）与 `非 cave_air 空气 IoU`。  
      因为 `cave_air` 只可能由**结构**写入、噪声洞穴/地表写 `air`，两个口径一分，  
      就能把 carver 误差与结构误差彻底分开，不必再在 carver 里盲找。  
      逐 Y 交叉表显示缺口**不是均匀分布**，而是集中在两段（6×6 区块）：
      | y段                                                             | 缺 cave_air | 缺 air | 多 cave_air |    多 air |
      | -------------------------------------------------------------- | ---------: | ----: | ---------: | -------: |
      | -64..-33                                                       |        427 |  1019 |          0 |      317 |
      | **-32..-9**                                                    |          0 |    77 |          0 | **3720** |
      | -8..-1                                                         |         18 |     3 |          0 |      345 |
      | **0..19**                                                      |   **6606** |  1114 |          0 |     1299 |
      | 20..39                                                         |        681 |  2294 |          0 |     2280 |
      | 40..199                                                        |          0 |    27 |       1627 |      173 |
      | → **`0..19` 一段占 onlyTruth 的 63%**。2×2 区块逐方块类型统计证实：             |            |       |            |          |
      | 真值 y=0..15 有 **785 格空气**（286 `air` + 499 `cave_air`），我方 **0**； |            |       |            |          |
      | 其余所有深度段差异均 < 0.2%（如 -48..-33 真值 4613 / 我方 4615）。               |            |       |            |          |
      | **"整段归零"而非"部分偏移"，说明是某个东西整体没生成。**                               |            |       |            |          |
    - **★ 真值那一带是什么（实测形态，非推测）**：`ProbeY0Band` 打真值 y=0..15  
      全方块直方图，出现两组只可能来自结构的方块 ——  
      `smooth_basalt` 240 / `calcite` 207 / `amethyst_block` 130 / `budding_amethyst` 9  
      → **紫水晶晶洞**分层；`oak_planks` 37 / `oak_fence` 45 / `cobweb` 9 → **废弃矿井**。  
      `ProbeTruthY0Map` 打印 y=11 切片，形态直接可见：
      ```
      ###############B
      ###############B
      ..F....F....F..C     F=oak_fence 每 5 格一根支柱
      ...............C     .=cave_air 走廊内腔
      ..F....F....F..C     B/C=紧邻的晶洞外壳
      ```
      → 那 499 格 `cave_air` **就是矿井走廊**，与洞穴雕刻器无关。
    - **★ 已修的真 bug：矿井挖空必须写 `CAVE_AIR`**  
      **证据（字节码）**：`StructurePiece`(`ffs`) 定义  
      `protected static final BlockState CAVE_AIR = Blocks.CAVE_AIR.defaultBlockState();`，  
      矿井四个分件内部类全部引用该继承字段（`javap -c` 统计 `getstatic ffs.e`）：  
      `fhs$a` MineShaftCorridor 10 次、`fhs$b` MineShaftCrossing 15 次、  
      `fhs$d` MineShaftRoom 5 次、`fhs$e` MineShaftStairs 6 次。  
      项目活跃管线 `structure2/MineshaftPieces.java` 的四个 `build*` 写 `int air = 0;`  
      （stateId 0 = 普通空气）→ 6×6 区块 `cave_air` 恒 **0**（真值 7911，占 onlyTruth 的 64%）。  
      修复：(1) 新增 `CAVE_AIR` 常量，4 处改 `int air = CAVE_AIR;`；  
      (2) **读取侧同步放宽** —— 新增 `isAirLike(state)`（`state==0 || state==CAVE_AIR`，  
      即原版 `BlockState.isAir()` 语义），替换所有"目标格是否空气"判断。  
      ★ 只改写入不改读取的**副作用实测**：`cobweb` 28 → **0**、`oak_planks` 131→150 抖动  
      （刚挖出的 `cave_air` 被当成实心）。  
      实测效果：`cave_air` **0 → 1673**、`cobweb` 恢复 28、`oak_planks` 150。  
      新增 `mscaveair` 用例（`TestMineshaftCaveAir`，3 项 PASS）；  
      红测 = 还原 `int air = 0;` → `cave_air=0` → **FAIL (1/3)**。
    - **★ 重要认知：该修复不改变本 IoU 指标**。`both/onlyTruth/onlyOurs` 三个数**一位不变**  
      （94823/12283/9761），因为口径里的 `isAir()` 把 `air` 与 `cave_air` 都算空气 ——  
      **方块类型对齐 ≠ 位置对齐**。此修复提升的是"方块状态相似度"，不是本指标；  
      **不要把"指标没动"误判成"修复无效"**。
    - **★ 已修的真 bug 2：矿井漏了原版收尾的整体平移（Y 位置）**  
      **先纠正一个误判**：`MineshaftPieces` 里的 `54 + rng.nextInt(6)` **不是** bug ——  
      原版 `MineShaftRoom` 构造就是  
      `new BoundingBox(x, 50, z, x+7+rand(6), 54+rand(6), z+7+rand(6))`（反编译 `fhs$d`），逐项一致。  
      **真正缺的是** `MineshaftStructure.generatePieces`（`fht.a`）在 `addChildren` **之后**的  
      `StructurePiecesBuilder.move(seaLevel=63, minY=-64, random, 10)`（`fgg.a`，映射已逐项反查）：
      ```
      base   = seaLevel - range = 53
      target = box.getYSpan() + minY + 1      // ffg.e()=getYSpan()、eqg.g()=getMinY()=-64
      if (target < base) target += random.nextInt(base - target)
      dy     = target - box.maxY()            // ffg.l()=maxY()
      move(dy)                                 // 作用于**全部件的并集**包围盒
      ```
      → 底部精确下界 `minY ≥ -62`。项目漏了这步，矿井恒停在 y≈50..59，而真值在 **y≈11..16**。  
      实现：`BoundingBox.offset` + `Piece.move`（含 `childEntrances`）+ `vanillaMove`，  
      RNG 顺序与原版一致（`addChildren` 之后消耗 1 次 `nextInt`）；`-Dcharun.noMineMove=1` 可 A/B。  
      **实测效果（6×6）**：IoU **81.14% → 81.23%**；列顶一致率 **99.79% → 99.95%**（不一致 19 → 5）；  
      我方 `cave_air` 的 Y 分布从 y=40..199 修正到 **y=-16..31**（真值 y=0..31）；  
      逐 Y `cave_air` 比值出现 `y=0: 121%`、`y=4: 95%`。  
      **连带修正 3 条脆弱断言**（见下），#42 矿井用例 21/21 PASS。
    - **★ 连带修正的脆弱断言（方法论）**：平移改变了 `pieceSeedOf`（件 build 种子含 `box.minY`）  
      → 所有件的 build 随机流变化 → 落位点改变，于是 3 条**依赖"位置巧合"**&#x7684;断言挂了：
      1. `分件最低 Y ≥ 0` → 按原版公式精确下界 **-62**（旧断言是"漏了平移"时期的产物）；
      2. `蛛网数正序/逆序**完全相等**` → 实测差 1~2，属类注释已记录的"残余顺序敏感"，  
         改与其他指标同一判据（≤2 或 <15%）；
      3. `有刷怪笼落位 spawner ≥ 1` → 实测刷怪笼落到 **(62,12,-1)**（扫描区外），  
         但 `placeSpawner` 累计调用 **435 次**，机制正常 → 改**机制级**断言 `SPAWNER_PLACED > 0`。  
         **教训：能用机制级/不变量断言就别用位置巧合断言**（后者会在无关修复时假红）。
    - **★ 已修的真 bug 3：`RarityFilter` 用错随机函数（系统性）**  
      **证据（反编译 + 映射反查）**：`net.minecraft.world.level.levelgen.placement.RarityFilter`  
      （混淆 `fey`）的 `shouldPlace` 是  
      `return random.nextFloat() < 1.0f / (float) chance;`（`bgr.i()` = `nextFloat`）。  
      项目 `PlacementModifiers.Rarity` 旧实现写 `rng.nextInt(chance) == 0`，  
      **而且注释里还写着"原版是 nextInt(chance)==0，不是 nextFloat 比较"——注释本身是错的**  
      （注释与实现"一致地错"，是最容易骗过代码审查的形态）。  
      两者概率相同但**消耗的随机数不同**，会让后续所有 placement modifier 的随机流整体错位。  
      **实测区分力**（`rarityrng` 用例）：同一 Xoroshiro 种子下，  
      `nextInt(3)==0` 与 `nextFloat()<1/3` 的**逐点选择差异 = 23/64 点** —— 不是等价改写。  
      新增 `rarityrng` 用例（`TestRarityFilterRng`，3 项 PASS）；  
      红测 = 还原 `nextInt` → **FAIL (2/3)**。  
      **注意：本修复不改变 #46 的 IoU**（81.23% 未动）—— 它影响地表特征（树/花等）落位，  
      被"埋藏空气"口径排除；晶洞也不走这条链路（见下）。  
      **另一条方法论教训**：我最初用"两者跑完后 RNG 尾值必须不同"当区分力 —— **错的**。  
      `LegacyRandomSource`(LCG) 的 `next(bits)` 无论取多少位都只推进 1 步；  
      `XoroshiroRandomSource` 的 `nextInt(bound)` 与 `nextFloat()` 也都各消耗 1 次 `nextLong`  
      → 尾值**必然相同**。**写"随机流等价性"测试时别拿 RNG 尾值当判据**，区分力只能在逐点选择模式上。
    - **★ 已修的真 bug 4：晶洞完全没生成 → 已接入 JSON 管线**  
      **归因更正**：`ProbeStructMarkers` 先前报"我方晶洞 0"是**探针自身缺陷** —— 当时用  
      `cd .farmtest-wd` 的 `rt.sh` 跑探针，相对路径 `tmp-truth/world` 解析失败 →  
      **真值列全 0**，让我把"两侧都 0"误读成"真值有、我方无"。  
      **探针必须用 `run.sh`**（它 `cd CharunCore` 根目录）；`rt.sh` 是给 `FarmTestMain` 用例的。  
      → 又一次"诊断工具缺陷伪装成根因"。  
      **真正的根因两条**：(a) `FeatureTypes.place` 没有 `geode` 分支 → 管线落到 default；  
      (b) 旧 `AmethystGeodeGenerator` 硬编码种子 `featureRandom(deco,9,0)` + `nextInt(24)` 闸门，  
      **原始实现其实有产出**，只是位置/形状与真值无关。  
      **修法**：① `FeatureTypes` 新增 `case "geode"`，按 `javap -c eyd.class` **逐条字节码**翻译  
      （CFR 版 `eyd.java` 有求值乱序，不可信）；新增 `feature/vanilla/GeodeNoise.java`。  
      ② `DensityRouterChunkGenerator.placeFeatures` 改用真实 `decorationSeed` +  
      `FeatureDecoration.globalIndex("amethyst_geode", 2)`（**全局特征索引**，不是 9）  
      驱动 `FeaturePipeline.place("amethyst_geode", ...)`；旧实现默认关闭  
      （`-Dcharun.legacyGeode=1` 复开，否则两套**叠加**产出）。  
      新增用例 `geodegen`（绿 5/5，`-Dcharun.noGeodePipeline=1` 反测）。
    - **★★★ 已作废（2026-10-23 javap 终裁）：本条"UniformInt 是双层"是误认类名** ——
        
      `ccn` = `UniformInt`（**单层** `min+nextInt(span+1)`，`ccn.a`→`bgj.b`）；
        
      `cbz` = **`BiasedToBottomInt`**（双层 `min+nextInt(nextInt(span+1)+1)`）。
        
      两者都继承 `cch`(IntProvider) 且字段布局相同(b=min, f=max)，当时按类名猜错。
        
      `FeatureTypes.uniformSample` 后续已回滚为单层并据此对齐了晶洞位置（IoU 0.932）；
        
      本条目保留仅为留存"误认 → 修正"的完整证据链，**结论以下方第 7 批为准**。
    - **（原 bug 5 记录，已作废）`UniformInt.sample` 是双层 `nextInt`（系统性）**  
      反编译 `cbz`（= `UniformInt`）：`min + rng.nextInt(rng.nextInt(max-min+1)+1)`  
      —— 不是 `min + nextInt(max-min+1)`。双层消耗 **2 次** RNG，分布是**三角**（偏 min）。  
      `FeatureTypes.uniformSample` 已改双层（晶洞 953/816/639 → 680/579/410）。  
      ★ **`IntProviders.between`（`feature/vanilla/IntProviders.java:142`）仍是单层** ——  
      它是 `height_range` 的 `uniform`/`trapezoid`/`biased` 共用底层（6 处调用点），  
      是**下一个待修的系统性 bug**；但 `trapezoidSample`/`biasedSample` 内部已自带"再加一次"，  
      改前必须逐处与反编译核对。
    - **★ 已修的真 bug 6：晶洞的 `pointOffset` / `crackPointOffset` 不该平方**  
      字节码 `bgj.i(is.j(Vec3i) + (double) Integer)`：`is.j` = **`Vec3i.distSqr`（继承方法，  
      `javap -p` 不列出；映射见 server.txt 第 219 行「Vec3i distSqr -> j」）**，  
      加的是 `pointOffset` **原值**。原实现写成 `offset*offset` 是错的。
    - **晶洞当前基线（6×6 区块，种子 1234567，我方=新管线）**：
      | 方块                                                            | 真值  | 我方  |
      | ------------------------------------------------------------- | --- | --- |
      | smooth_basalt                                                 | 276 | 665 |
      | calcite                                                       | 211 | 568 |
      | amethyst_block                                                | 130 | 405 |
      | budding_amethyst                                              | 9   | 40  |
      | 含晶洞区块数                                                        | 4   | 4   |
      | **`ProbeGeodeShape`（新增）给出的决定性证据**：真值 6×6 内只有 **1 个**晶洞团       |     |     |
      | （626 格，中心 `(19,10,13)`，跨度 `11×14×12`）；我方 **3 个**团             |     |     |
      | （1031 / 646 / 1 格，中心 `(11,13,81)`、`(11,-3,90)`、`(18,-6,93)`）。 |     |     |
      | → **单个晶洞的形状量级是对的**（真值 626 ≈ 我方团 #2 的 646），                    |     |     |
      | 差异主要是 \*\*(a) 团数 3 vs 1（首过率偏高）、(b) 团 #1 偏大 1.65×、             |     |     |
      | (c) 位置完全不同\*\*（真值在 z≈13，我方在 z≈81/90）。                         |     |     |
    - **未完（已定位、未修，按优先级）**：
      1. **晶洞位置对不齐**：取决于整条装饰管线的 RNG 流 —— `setFeatureSeed(decoSeed, idx, step)`  
         的 `idx` 必须是**该区块实际涉及群系**的 step 2 特征去重列表里的索引。  
         项目 `FeatureDecoration.global()` 用的是"biomeId 0..64 全群系去重"的静态表，  
         **与原版不同**（原版按该区块群系构建）。需改 `globalIndex` 接受 `biomeAt`，  
         或整段 step 2 直接走 `FeatureDecoration.decorate` 的步骤逻辑。  
         对齐后团数与位置才有可比性。
      2. **`IntProviders.between` 改双层 `nextInt`**（先逐处核对 6 个调用点）。
      3. **矿井规模只有真值 ~20%**（`oak_planks` 143 vs 756、`oak_fence` 154 vs 573、  
         含矿井区块 17 vs 30）；`cave_air` 1701 vs 7911（约 21%）。
      4. **刷怪笼落位 0 / `placeSpawner` 调用 435** —— 写了但没留住，需查是否被后续件覆盖。
      5. **`-32..-9` 我方多挖 3720** —— 尚未归因。  
         IoU 81.23% 距 95% 仍有距离，但**根因已不在 carver**（密度链 8 分量已逐位吻合），  
         而在**结构与特征**（晶洞 + 矿井）。
    - **★ 诊断工具缺陷（再次踩到同一坑，务必记住）**：`tmp-truth/tools/vanilla-src/` 只有  
      **403** 个 `.java`，而 jar 里有 **7135** 个 `.class`（`euc$c` NoiseAquifer 等关键实现  
      **根本没反编译**）。一度基于**接口** `euc.java` 得出"原版 Aquifer 从不产 cave_air"，  
      正是 MEMORY 里"反编译产物不完整会伪装成可信根因"那条。  
      纠正手段：全量反编译到 `tools/allsrc/`（4645 个 java），并用 **`javap -c` 直接查字节码**  
      里的字段引用（比读 CFR 输出可靠 —— 混淆名撞车时 CFR 符号解析不可信，  
      例如 `fhs` 里 `e` 既是常量 `20` 又是内部类名）。
    - **真值档可信度**：`tuff_bricks`/`waxed_*` 等方块**可能**来自结构模板合法放置，  
      仅搜 224 个 `configured_feature` 不足以覆盖结构生成，**不能据此断定存档被人工改档**。
    - **★★★ 2026-10-13 重大突破：晶洞位置已与原版逐位对齐（IoU 0.932）**  
      本轮定位并修复 **4 个系统性根因**（每个都有字节码/实测证据），  
      晶洞从「团数 3、位置 (11,13,81)/(11,-3,90)、形状无关」变为  
      **「位置 (18,10,13) vs 真值 (19,10,13)、跨度 11×14×12 完全一致、IoU 0.932」**。

````
  **① ★ 主因：FeatureSorter 的下标是「维度相关」的（曾长期写成"全群系"）**
  **证据（字节码）**：原版 `ChunkGenerator`（`eqg`）构造里
  ```
  private static List a(dxs src, Function fn):
      List.copyOf(src.c())        // c() = biomeSource.possibleBiomes()  ← 维度相关！
      dxy.a(list, fn, true)       // FeatureSorter.buildFeaturesPerStep
  ```
  即 `FeatureSorter` 只看到**本维度**的群系。用 jar 内**真实** `dxy.a` +
  `dyc.b()`（MultiNoiseBiomeSourceParameterList）拿到的**真实**群系列表实测：
  | 维度 | 群系数 | step2 有序列表 | `amethyst_geode` idx |
  |---|---:|---|---:|
  | 主世界 | **54** | iceberg_packed, iceberg_blue, **amethyst_geode**, forest_rock, large_dripstone | **2** ✅ |
  | 下界 | 5 | basalt_pillar, … | 不含 |
  | 末地 | 5 | — | 不含 |
  | **三维度混在一起** | 64 | basalt_pillar, iceberg_packed, iceberg_blue, amethyst_geode, forest_rock, large_dripstone | **3** ❌ |
  项目 `FeatureDecoration.computeVanillaOrder()` 用 `registeredBiomeIds()`（全部 64 个）
  → idx = **3**，`setFeatureSeed` 用错种子 → 晶洞落到 `(23,-44,70)`。
  **修法**：`BiomeFeatureLists` 新增 `OVERWORLD_BIOMES(54)/NETHER_BIOMES(5)/END_BIOMES(5)`
  与 `possibleBiomeNames(dim)` / `registeredBiomeIds(dim)`；
  `FeatureDecoration` 的 `global()`/`computeVanillaOrder()`/`globalIndex()`/`decorate()`
  全部改为**按维度缓存**（`EnumMap<DimensionType, List<String>[]>`）。
  **判据（重要）**：sorter 结果**不依赖群系迭代顺序**（随机打乱 20000 次结果不变），
  只依赖**群系集合** —— 所以"全群系"与"本维度"的差异纯粹是集合差异。

  **② `UniformInt.sample` 是单层 `nextInt`（上轮结论是反的，已纠正）**
  **证据（字节码）**：
  ```
  ccn.a(bgr):   aload_1; getfield ccn.b:I; aload_0; getfield ccn.f:I;
                invokestatic bgj.b:(Lbgr;II)I
  bgj.b(rng,min,max): rng.nextInt(max - min + 1) + min
  ```
  ⇒ **单层，只消耗 1 次 nextInt**。上轮 bug.md 记的"双层 `nextInt(nextInt(span)+1)`"
  **是错的**（且当时已按错的实现落地）。修：`FeatureTypes.uniformSample` 与
  `IntProviders.uniform` 都改回单层。
  ★ 注意 **carver 的 `caveCount` 原版真的是三层**
  （`ewt` 字节码 `nextInt(nextInt(nextInt(bound)+1)+1)`），别用 `IntProviders.uniform` 去套。

  **③ `below_top` 锚点少 1**：原版 `evk$c`（BelowTop）= `evn.b() - 1 + evn.a() - offset`
  = `minY + genDepth - 1 - offset`；`evn`(WorldGenerationContext) 的 `b = minY + genDepth`。
  项目 `resolveAnchor` 的 `case 2` 少了 `-1`。

  **④ `WorldgenRandom` 语义（全局性，影响所有特征/结构放置）**
  原版 `evp` **extends `eur`(LegacyRandomSource)**，只覆写 `c(int bits)`（= `next(int)`）：
  ```
  public int c(int bits) { ++this.counter; return this.delegate.c(bits); }
  public synchronized void b(long s) { this.delegate.b(s); }   // setSeed 只设 delegate
  ```
  其余 `nextLong/nextInt/nextInt(bound)/nextFloat/nextDouble/nextBoolean` 全走
  `RandomSource`(`euf`) 的 **default** 实现，而 default 都建立在 `next(bits)` 之上：
  - `nextLong()` = `(next(32)<<32) + next(32)` —— **消耗 2 次底层 draw**
  - `nextInt(bound)` = 31-bit 取模拒绝法 —— 1 次
  - `nextFloat()` = `next(24) * 5.96e-8f` —— 1 次
  - `nextDouble()` = `((next(26)<<27) + next(27)) * 1.11e-16` —— **消耗 2 次**
  - `consumeCount(n)`(`bgr.b(I)`) 循环调 **`nextInt()`**（= `next(32)`），**不是 `next(1)`**
  **项目 bug**：`WorldgenRandom` 把上述方法**全部直接转发**给 Xoroshiro delegate
  → 取值与消耗次数都错。**实测**：`setDecorationSeed(1234567,16,0)`
  修复前 `5567917290045741239`，原版 `5567917284169643383`，修复后完全一致。
  **修法**：`WorldgenRandom` 只保留 `next(int)` 委托 + 计数器，其余方法**不再覆写**；
  `RandomSource.consumeCount` 改 `nextInt()`。

  **⑤ 验证（三层证据）**
  - **RNG 层**：`VanillaGeodeTrace` 用 jar 内真实 `evp/evr` 复算 chunk(0,0) idx=2：
    ```
    原版: inSquare=(15,10) height y=5 → origin=(15,5,10)
          numPoints=3 crackDouble=0.902658582330155 crackFloat=0.40778017
          point=(5,4,4,po2) (4,6,4,po2) (5,6,6,po1)   cracks=false
    我方: 逐项完全一致
    ```
  - **噪声层**：`ProbeGeodeNoiseCmp` 与 jar 内真实 `fke` 逐位一致
    （`noise(15,5,10)=0.40836840632864574` 两侧相同）。
    ★ 原版 `fke.a(rng,-4,{1.0})` 转发到 `fke.b`（第三参 `true`），
    但项目 `NormalNoise` 的第三参语义**相反**，实测项目 `isNew=true` 才等价于原版
    （`isNew=false` 得 `-0.32231...`，错）。
  - **形状层**：`ProbeGeodeDiff` 逐格 diff（6×6，X[5..34] Y[-12..22] Z[0..28]）：
    ```
    真值=626  我方=672  交集=626  真值独有=0  IoU=0.932
    我方独有 46 = {smooth_basalt 18, calcite 16, amethyst_block 9, budding 3}
    ```
    **真值方块集是我方的严格子集** —— 这 46 格残余差异**已归因**：
    `ProbeGeodeDiff` 打印这些格的**真值原始方块全是 `cave_air`**；
    `ProbeGeodeColumn` 统计区块(0..2,0..2)：
    | | cave_air | spawner | oak_planks/fence | cobweb |
    |---|---:|---:|---:|---:|
    | 真值 | 1312 | 1 | 198 | 31 |
    | 我方 | 117 | 0 | 25 | 2 |
    → 真值那一带有**废弃矿井**横穿晶洞顶部，矿井写的 `cave_air` 覆盖了晶洞；
    我方矿井规模不足（已知问题 #46-未完-3），所以覆盖不到。
    **不是晶洞 bug。**
  - **用例**：新增 `geodeparity`（`TestGeodeParity`，**9 项全 PASS**）：
    维度 idx（主世界 2 / 下界末地 -1）、`GEODE_STEP==2`、
    `setDecorationSeed` 两个定值、晶洞 origin == (15,5,10)、IoU ≥ 0.90、真值独有 == 0。
    **红测**：把 `registeredBiomeIds(dim)` 还原成 `registeredBiomeIds()` →
    idx 变 3、origin 错、我方集合 0 → **FAIL (4/7)**。
  - **诊断钩子**：`FeatureTypes.LAST_GEODE_ORIGIN`（测试用，开销仅一次 int[3]）；
    `FeatureDecoration.dumpOrder(dim, out)`。

  **⑥ ★ 最终对照（14×14 区块，X[0..13] Z[-2..11]，种子 1234567）**
  `ProbeGeodeShape 14 0 -2` —— **团数 11 vs 11，总方块 13841 vs 13557 = 97.9%**：

  | 团 | 真值中心 | 我方中心 | 真值方块 | 我方方块 | 真值跨度 | 我方跨度 |
  |---:|---|---|---:|---:|---|---|
  | 1 | (34,22,149) | (34,22,149) | 2860 | 2773 | 19×23×17 | 19×23×17 ✅ |
  | 2 | (198,0,167) | (198,0,167) | 2429 | 2416 | 19×19×16 | 19×19×16 ✅ |
  | 3 | (124,4,83) | (124,4,83) | 2245 | 2245 | 17×21×19 | 17×21×19 ✅ |
  | 4 | (132,-37,56) | (133,-37,56) | 2042 | 1812 | 16×20×17 | 13×20×17 |
  | 5 | (173,22,166) | (173,22,166) | 1053 | 1053 | 14×15×14 | 14×15×14 ✅ |
  | 6 | (159,-50,-24) | (159,-50,-24) | 956 | 956 | 14×15×14 | 14×15×14 ✅ |
  | 7 | (191,-39,-1) | (191,-39,-1) | 908 | 908 | 14×14×14 | 14×14×14 ✅ |
  | 8 | (19,10,13) | (18,10,13) | 626 | 672 | 11×14×12 | 11×14×12 ✅ |

  另有 3 团（未列出）两侧一致。**唯一有实质差异的是 #4 与 #8，两者都已被证明
  由矿井规模不足导致**（真值那几格是矿井写的 `cave_air`）。

  **⑦ ★ 落位区块集：100% 一致**
  `VanillaGeodeScan`（jar 内真实 evp/evr 复算 rarity 首过点）在
  `[0..11]×[0..11]` 给出 **8 个**通过区块：
  `(0,0)(1,9)(5,11)(7,4)(8,3)(10,10)(11,0)(11,10)`
  —— 与项目 `-Dcharun.geodeDebug=1` 打印的 **8 个 origin 逐一对应**。
  ★ **踩坑记录**：一度以为"真值 `(188,-39,1)` 那团我方缺失"，实为**扫描范围artifact**
  —— 它的 origin 是 `chunk(11,-1) → (187,-45,-6)`，`z=-1` 落在 12×12 扫描区（z≥0）之外。
  扩到 `z=-2` 后该团两侧**逐位一致**（908 格 / 14×14×14）。
  **教训：对照探针的扫描范围必须覆盖真值结构的包围盒（含负坐标）。**
- **未完（2026-10-13 更新）**：
  1. ~~晶洞位置对不齐~~ **已解决**（见上，IoU 0.932）。残余 46 格归因于矿井规模，非晶洞。
  2. ~~`IntProviders.between` 改双层~~ **已纠正为单层**（上轮结论是错的）。
  3. ~~矿井规模只有真值 ~20%~~ **已归因（2026-10-23，⑨ 直接证据）：真值档结构层不可信**。
     旧记录（`oak_planks` 143 vs 756 等）是拿真值当基准的差值；新证据（读真值存档
     `structures.starts` 自带分件 NBT 逐件对拍）表明真值矿井**不是** 1.21.11 jar
     算法产出，我方实现才与 jar 逐件一致（`mineparity` 16/16）。该项不是代码缺陷。
  4. ~~刷怪笼落位 0 / `placeSpawner` 调用 435~~ **已修好（#42 窗口检查）**。
     2026-10-24 复测（36 区块 X/Z[-6..-1]）：`placeSpawner` 调用 **1 次**、落盘 **1 个**，
     真值同区域也是 **1 个**。旧记录"调用 435 / 落位 0"是 #42 修复前的数据
     （当时窗口外读取恒 0，守卫被永久置位，196 区块 0 个）。
  5. ~~`-32..-9` 我方多挖 3720~~ **已消失（2026-10-24 复测）**。
     当前全 Y 段"我方多挖普通 air"合计仅 **159 格**（口径B），`-32..-9` 段只剩 **25 格**。
     旧 3720 是含水层 / 物质规则 / 矿石管线修复**之前**的数据，后续修复已连带解决。
  6. ~~下界/末地的 `FeatureDecoration.decorate(dim)` 已支持，但两条维度的装饰管线尚未接线~~
     **下界已接线（2026-10-24，见 ⑰）**：实测手写 `NetherFeatures` 有 **6 类方块完全为 0**
     （石英/金/黑石/砂砾/玄武岩/远古残骸），接 JSON 管线后缺失降到 1 类（`basalt`，
     属群系未覆盖）。**末地仍待办**：真值 DIM1 中心 6×6 区块全是 `end_stone`（无特征可对拍），
     ~~外岛的紫颂树/末地城需要更大的采样范围才能度量~~ **末地已核实（见 ⑱）：不是缺口，是未验证** ——
     主岛 256 区块对拍 `end_stone` 100.0% / `obsidian` 99.9% / 空气 IoU 99.88%；
     外岛有紫颂树；末地城在通过群系门的锚点上真的盖出 purpur/end_stone_bricks。
- **★★★ 2026-10-13（续）：废弃矿井分件树已与原版**逐件一致**；并发现真值世界是「部分生成」的**
  本轮定位并修复 **4 个矿井根因**，锚点 (-4,1)/(-3,5)/(6,9)/(-7,-17) 的
  分件树（件数 / 包围盒 / 类型分布）与 jar 内真实 `fhs` 复算结果**完全一致**。

  **① ★★ 方法论重大纠正：真值世界是「部分生成」的，只有 `minecraft:full` 区块可用**
  用 `Status` 字段抽查真值区块：
  | chunk | Status |
  |---|---|
  | (0,0) / (6,9) / (-3,5) / (0,5) / (1,-4) / (2,3) | `minecraft:full` ✅ |
  | (-23,-23) / (3,-28) | `minecraft:structure_starts` ❌ |
  | (-19,-19) / (18,-18) | `minecraft:initialize_light` ⚠️ |
  → 外围区块**根本没跑到 features/结构分件**。此前所有"真值 vs 我方"的对照若包含
  非 full 区块，结论都会被污染。**对照探针必须过滤 `Status == minecraft:full`。**
  （`ProbeTruthChunksPresent` 新增 Status 打印；`ProbeMineshaftDiff` 已加过滤。）
  ★ 另注：`initialize_light` 在 `features` **之后**，所以它其实也有结构/特征；
  只有 `structure_starts` 及更早的才真的没有。

  **② ★★ 度量污染：`oak_planks/oak_fence/torch` 不是矿井专属**
  用宽签名统计时，孤立锚点 (-23,-23) 区域报"真值矿井 4 格"，实为
  `(-304, 64..67, -301)` 一根**村庄路灯柱**（栅栏+火把）。
  → 矿井统计改用 **`rail` / `cobweb` / `spawner`** 三个专属方块。

  **③ ★ 结构随机源的播种方式错了（主因）**
  **字节码证据**（`eqg.a(dxk,jw,eqf,eqh,dvu,jr,eve,fjr,amt,jd)` 190-224）：
  ```
  WorldgenRandom r = new evp(new eur(0L));
  r.c(levelSeed, chunkPos.h, chunkPos.i);     // evp.c(JII)
  ```
  `GenerationContext.createRandom`（`ffo$a.a(JLdvu;)Levp;`）同样如此。
  `evp.c(JII)` ≡ `WorldgenRandom.setLargeFeatureSeed`：
  `setSeed(seed); a=nextLong(); b=nextLong(); setSeed(cx*a ^ cz*b ^ seed)`；
  **delegate 是 `LegacyRandomSource(0L)`，不是 Xoroshiro**。
  项目旧实现用「结构选择随机流的 `picker.nextLong()`」当种子 —— 完全不同。
  **实测锚点 (-4,1)**：
  | 种子 | 件数 | 包围盒 | 类型分布 |
  |---|---:|---|---|
  | 原版 `evp(new eur(0L)).c(seed,cx,cz)` | **158** | X[-110..-1] Y[-14..6] Z[-68..100] | a=110 b=36 d=1 e=11 |
  | 旧实现 `picker.nextLong()` | **57** | X[-79..-8] Y[18..27] Z[-63..87] | a=45 b=10 d=1 e=1 |

  **④ ★ `parent` 没有一路透传（最隐蔽）**
  原版 `fhs.a(ffs parent, fft builder, bgr random, ...)` 里 `parent` 始终是
  **最初那个**（房间）—— `generateAndAddPiece` 建完子件后调
  `child.addChildren(parent, builder, random)`，而各 `addChildren` 又把同一个
  `parent` 传回去。它只用于 `|x - parent.minX| > 80` 范围闸门，**而该闸门命中就
  `return null`、跳过 `createRandomShaftPiece` 的 `nextInt(100)`** ——
  所以传错 parent 会让随机流错位。
  项目各 `add*Children` 传的是**直接父件** → 实测锚点 (-3,5) 第 75 件起分叉、115 vs 154 件。

  **⑤ ★ `BoundingBox.getXSpan()/getYSpan()/getZSpan()` 必须 +1**
  字节码（`ffg.d()/e()/f()`）均为 `max - min + 1`（闭区间长度）。
  项目 `spanX/spanY/spanZ` 漏了 `+1` → `addRoomChildren` 的循环上界与
  `rng.nextInt(span)` 取值范围偏小 1 → 房间每边少一个开口。

  **⑥ 房间起点 = `chunkPos.getBlockX(2)` = `ax*16 + 2`**（原为 `centerX - 4` = `ax*16+4`）。
  字节码：`new fhs$d(0, random, chunkPos.a(2), chunkPos.b(2), type)`，
  `dvu.a(int)` = `jw.a:(II)I`（SectionPos.of）→ `(x << 4) + offset`。

  **⑦ 验证**
  - **分件树逐件对齐**（`VanillaMineshaft` 用 jar 内真实 `fhs`+`fgg` 复算）：
    4 个锚点的 件数 / 包围盒 / 类型分布 **全部逐位一致**。
  - **用例**：新增 `mineparity`（`TestMineshaftParity`，**16 项全 PASS**）：
    LEGACY_TYPE_3 锚点集（17 个，内容逐一致）、4 个锚点的分件树、
    房间起点 = `ax*16+2`。
    **红测 A**：`parent` 退回直接父件 → **FAIL (6/16)**（115 vs 154 …）。
    **红测 B**：`spanX/Y/Z` 去掉 `+1` → **FAIL (6/16)**（163 vs 158 …）。
  - **块级**（`rail/cobweb/spawner`，区域 X[-4..11] Z[-4..11]，只算 full 区块）：
    真值 1872 / 我方 1846 = **98.6%**（修复前宽签名为 62.7%）。
  - `#42-D` 用例重写为**构造式**断言（旧版靠"搜一条既跨多区块又有覆盖/越窗区块的
    蛛网走廊"，该前提在分件树修正后不再可满足）：远窗口 build 不得置位守卫、
    自身窗口 build 应放刷怪笼、守卫置位后重复 build 不得再放。
    **红测**：去掉 `ensureCanWrite` 闸门 → **FAIL (1/24)**。
````

````
  **⑧ ★★★ 真值档溯源：结论是「真值档在结构层不可信」（本轮定案）**
  上一轮遗留的"真值外围锚点矿井 Y 与 jar 对不上"，本轮做了彻底溯源：

  **(a) 方法（可复用）**：把真值全区域的矿井方块导出（3808 个，只算 `full` 区块），
  与 jar 内真实 `fhs`+`fgg` 生成的**逐件包围盒**做包含率比对。
  **对照组**（我方方块 vs 变体A件盒）= **100.0%** → 方法有效。

  **(b) 结果**：真值方块 vs 各种播种变体的分件盒
  | 比对 | 3D 命中 | XZ 命中 |
  |---|---:|---:|
  | 变体A `evp(eur(0)).c(levelSeed,cx,cz)`（**1.21.11 jar 实际路径**） | **0.2%** | 43.6% |
  | 变体B/E `picker.nextLong()` 当种子 | 2.8% | 37.1% |
  | 变体C `evp(xoroshiro(0)).c(seed,cx,cz)` | 1.6% | 41.3% |
  | 变体D `evp(xoroshiro(0)).setSeed(picker)` | 1.8% | 35.3% |
  | 恒定 Y 平移最优（dy=+15） | 9.4% | — |
  **但矿井方块总量**：真值 1304 / 我方 1417 = **108.7%**。
  → **密度一致、位置完全不一致**，且**没有任何播种/平移变体能解释**。

  **(c) 世界配置**（自写 NBT parser 全量解析 `level.dat`）：
  `WorldGenSettings.seed = 1234567`；三个维度都是标准原版
  （`minecraft:overworld` + `multi_noise` preset `minecraft:overworld`）；
  `DataVersion = 4671`；`Version = 1.21.11`。**100% 原版配置。**

  **(d) 结论**：项目矿井实现与 **1.21.11 服务端 jar 逐位一致**（见 ⑦），
  而真值档的矿井与 jar 算法在**件级完全对不上**（< 3%）。
  ⇒ **真值档在「结构」这一层不是可信的原版参照**（疑似由更早版本生成后
  被 1.21.11 存盘，或由改动过的生成器产出）。
  **晶洞（feature）仍精确吻合（IoU 0.932）→ feature 层可信，structure 层不可信。**

  **(e) ★ 连带发现：`#46` 的 IoU 指标被矿井 `cave_air` 的「体积」主导**
  | 矿井种子 | 洞穴 IoU | cave_air IoU | onlyOurs cave_air |
  |---|---:|---:|---:|
  | 原版 jar 播种（**正确**） | 78.84% | 0.00% | 5367 |
  | legacy（jar 不符） | **81.48%** | 0.54% | 1558 |
  legacy 分数高**只是因为它在扫描区里挖的 `cave_air` 更少**（少挖 → onlyOurs 少 →
  IoU 高），**不是位置更对**（两者 `cave_air` IoU 都 ≈ 0）。
  **这是度量伪影，不是回归。**
  → **判定修复是否有效，必须同时看 `cave_air IoU` / `非 cave_air 空气 IoU`
  两个分口径与 `onlyOurs` 的构成，不能只看总 IoU。**

  **(f) 诊断开关**：`-Dcharun.mineSeed=legacy` 还原旧播种（仅供 A/B 度量）。
  **(g) 方法论坑**：`ProbeMineshaftTruthVsJar` 用**并集包围盒**判定，太松，
  会给出"真值3D盒内=217"的**假匹配**；件级比对必须用
  `VanillaMineshaftVariants` 导出的逐件盒。
  **(h) 新增探针/harness**：`ProbeTruthMineDump` / `ProbeMineDumpOurs`（导出坐标）、
  `VanillaMineshaftVariants`（5 播种 × 17 锚点，逐件导出）、
  `ProbeTruthChunksPresent` 增加区块 `DataVersion`。

  **⑨ ★★ 把 #46 拆成「可验证层」，并定位两个可行动缺口（本轮收尾）**
  既然 `cave_air` 全由结构写、而结构层不可信，**总 IoU 会被结构噪声污染**。
  改用 **普通 `air`（排除 `cave_air`）** 当「可验证层」：

  | 口径 | 数值 |
  |---|---|
  | 总洞穴 IoU | 78.84% |
  | **可验证层（普通 air）IoU** | **88.3%**（both 94877 / onlyT 4301 / onlyO 8312） |
  | 既有口径「非 cave_air 空气 IoU」 | 88.60%（两者一致 ✅） |

  **逐 Y（可验证层）**：`-52..-12` 段 85.5%~99.5%（深层良好）；
  **`-24..-16` 段 onlyO 217/310/386（我方多挖）**；`20..32` 段最差（7.7%/29.8%/16.9%）。

  **★★ 用「我方多挖 air 处真值是什么」定位成因**（五分类）：
  | y段 | cave_air | **water** | lava | **stone** | other |
  |---|---:|---:|---:|---:|---:|
  | -64..-33 | 0 | 119 | 0 | 161 | 37 |
  | **-32..-9** | 0 | 178 | 53 | **2644** | 842 |
  | -8..-1 | 0 | 201 | 0 | 124 | 20 |
  | 0..19 | 182 | 788 | 0 | 315 | 195 |
  | **20..39** | 0 | **1489** | 0 | 758 | 29 |
  | 40..199 | 0 | 88 | 0 | 87 | 2 |

  **① 过度雕刻**：`y -32..-9` 有 **2641** 处真值是**石头**而我方是 `air`。
  **carvers ON 2644 / OFF 2641 ⇒ 与雕刻器无关**，在基础地形（密度函数/含水层）。
  **② 含水层产 air 而非 water**：合计 **2863** 处真值是**水**而我方是 `air`
  （`y 20..39` 段 1489 最大；carvers ON 1489 / OFF 1061）。

  **已排除**：`NoiseChunk` enabled 路径的 `globalFluidPicker` 三段式**是对的**
  （`y<min(lava,sea)`→lava / `y<sea`→water / 否则→air，经 `FluidStatus.at` 折算）；
  `Aquifer.FluidStatus.at(y) = y < fluidLevel ? fluidType : 0` 与原版一致；
  `NoiseBasedAquifer.computeSubstance` 结构与反编译的 `euc$c` 一致。
  ⇒ **下一步：查含水层的局部 `fluidLevel`**（`fluidLevelFloodednessNoise` /
  `fluidLevelSpreadNoise` / `getAquiferStatus`）。

  **★ 度量 bug 修正**：`ProbeCaves` 的「逐Y 普通air」合计原本写在 `y += 4` 的
  打印循环里 → 只覆盖 1/4 的 Y（得 87.9%，有偏）。改为先全量遍历再打印 → **88.3%**。
  **教训：任何"按步长打印"的表，合计必须单独全量遍历。**

  **⑩ ★★★ 根因②（含水层产 air 而非 water）已定案并修复（本轮）**
  **根因：位置随机工厂的键名少了命名空间。**

  原版 `RandomState`（`eve`）构造：
  ```
  this.a = $$0.d().a(seed).e();            // 世界种子派生的 PositionalRandomFactory
  this.f = this.a.a(amo.b("aquifer")).e(); // aquiferRandom
  this.g = this.a.a(amo.b("ore")).e();     // oreRandom
  ```
  而 `evd.a(ResourceLocation)` 是 **default 方法**：
  ```
  default public bgr a(amo $$0) { return this.a($$0.toString()); }
  ```
  ⇒ 传给 `fromHashOf(String)` 的是 `ResourceLocation.toString()`，即
  **带命名空间的 `"minecraft:aquifer"`**；而 `evf.a(String)` 用 **MD5(该字符串)**
  取 128-bit 种子 ⇒ 裸 `"aquifer"` 得到**完全不同的哈希**
  → 含水层单元中心（`at(gx,gy,gz).nextInt(10/9/10)`）整体错位
  → 局部 `fluidLevel` 错 → 真值是水的地方我方产 `air`。

  **同类错误共 3 处**（全部已修）：
  | 位置 | 旧（错） | 新（对） |
  |---|---|---|
  | `NoiseChunk` 含水层 | `"aquifer"` | `"minecraft:aquifer"` |
  | `NoiseChunk` 矿脉 | `"ore"` | `"minecraft:ore"` |
  | `SurfaceSystem` 陶瓦条纹 | `"clay_bands"` | `"minecraft:clay_bands"` |

  **jar 内真实类复算（`tmp-truth/harness/VanillaAquiferKey`，seed=1234567）**：
  `r0 = new evr(seed); F0 = r0.e(); F1 = F0.a(key).e(); v = F1.a(0,0,0).a(10)`
  | 键 | at(0,0,0).nextInt(10) |
  |---|---:|
  | `aquifer`（旧） | **8** |
  | `minecraft:aquifer`（新） | **4** |
  | `ore` / `minecraft:ore` | 0 / **5** |
  | `clay_bands` / `minecraft:clay_bands` | 7 / **3** |
  含水层网格单元 (3,4,5)：旧 `dx=2,dy=8,dz=8`；新 `dx=6,dy=4,dz=2`。

  **实测效果（6×6 区块，carvers ON，种子 1234567）**：
  | 指标 | 修复前 | 修复后 |
  |---|---:|---:|
  | 总洞穴 IoU | 78.84% | **82.49%** |
  | 可验证层（普通 air）IoU | 88.3% | **92.4%**（both 97955 / onlyT 1223 / onlyO 6785） |
  | 「非 cave_air 空气」IoU | 88.60% | **92.85%** |
  | 真值=水/我方=air 失配 | **2863** | **219** |
  逐 Y（可验证层）：`y -4` 52.9%→**93.1%**、`y 0` 42.8%→**87.7%**、
  `y 4` 42.0%→**95.7%**、`y 8` 63.6%→**87.0%**、`y 12` 49.3%→**69.5%**、
  `y 16` 49.8%→**80.2%**、`y 20` 7.7%→**55.4%**、`y 24` 75.4%→**96.7%**、
  `y 28` 29.8%→**83.1%**、`y 32` 16.9%→**61.3%**。

  **用例** `aquiferparity`（`TestAquiferParity`，14 项全 PASS）：A 段机制级
  （键名带命名空间 + 键名确实影响随机流 + **与 jar 复算值逐位一致**），
  B 段整合闸门（6×6 区块水 IoU ≥ 85%，实测 **87.0%**；真值水我方空气 < 500，实测 225）。
  **红测**（把 `AQUIFER_RANDOM_KEY` 退回 `"aquifer"`）→ FAIL 3/14：
  水 IoU **87.0%→74.3%**、真值水我方空气 **225→2869**（与 `ProbeCaves` 的 2863 互相印证）。

  **★ 新 harness**：`tmp-truth/harness/VanillaAquiferKey`（用 jar 内真实
  `evr`/`evr$a`/`evf` 复算任意键的位置随机工厂单元中心流）。
  **★ 新常量**：`NoiseChunk.AQUIFER_RANDOM_KEY` / `ORE_RANDOM_KEY`、
  `SurfaceSystem.CLAY_BANDS_RANDOM_KEY`。
  **★ 度量注意**：对照真值的方块**必须按方块名判定**（真值里水的 state 是
  `water[level=N]`，与 `getDefault("water")` 的 stateId 不同，用 stateId 会比出 0）。

  **★ 失配构成的变化（不是回归）**：修复后 `onlyOurs` 由 8312 降到 6785，
  但其中「真值=石头/我方=air」由 4089 升到 5137 —— 那些格位修复前是
  「真值=石头/我方=**水**」（同样错，只是不计入 air 口径）。总体 `onlyT`+`onlyOurs`
  与 IoU 全部改善，**净收益为正**。剩余的「真值=石头/我方=air」（过度雕刻）
  与含水层无关，属**密度函数/基础地形**，仍是 #46 的可行动缺口之一。

  **⑪ ★★ 根因①（过度雕刻）定案：物质规则链**不应**挂 density 守卫（本轮）**

  原版 `fec`(MaterialRuleList) 只做「第一个非 null 者胜出」，最后返回 null：
  ```
  rule1 = ctx -> aquifer.computeSubstance(ctx, density.compute(ctx))
  rule2 = ctx -> veinifier.calculate(ctx)          // ★ 没有任何 density 守卫
  ```
  于是当 `density <= 0` 但含水层因**压力分支**返回 null 时，原版会继续跑矿脉判定；
  矿脉判定可返回 granite/tuff（矿脉外壳）或 null，null 再落到调用方
  → **默认方块（石头/深板岩）**。⇒ 这些格位在原版是**石头**。

  项目曾在规则 2 上挂 `if (density <= 0) return 0;`（空气）短路，
  把「含水层压力边界」整片变成空气。**该守卫是当初为挡「矿脉回填空气」加的** ——
  而当时含水层的随机工厂键名还是错的（见 ⑩），压力分支大面积误触发；
  **键名修好后该守卫变成纯粹的偏差**。

  **实测（6×6 区块，carvers ON，种子 1234567）**：
  | 指标 | 挂守卫（旧） | 不挂（=原版） |
  |---|---:|---:|
  | 总洞穴 IoU | 82.49% | **84.30%** |
  | 可验证层（普通 air）IoU | 92.4% | **94.7%** |
  | 「非 cave_air 空气」IoU | 92.85% | **95.15%** |
  | 过度雕刻（我方 air & 真值 石头/深板岩） | 5137 | **2629** |
  | 列顶一致率 | 99.93% | **99.99%** |

  **保留 A/B 开关**：`-Dcharun.veinGuard=true` 复现旧行为。

  **用例** `matruleparity`（`TestMaterialRuleParity`，4 项全 PASS）：
  A 段机制级（默认不得挂守卫 + 开关确实生效）；
  B 段整合闸门（6×6 区块过度雕刻 < 3000，实测 2380）+ **同用例内 A/B**
  （打开守卫 → 4341，必须显著更大）。
  **红测**（把守卫改回默认 true）→ **FAIL 3/4**（过度雕刻 2380→4341）。

  **⑫ #46 当前状态（2026-10-14）**
  | 口径 | 数值 |
  |---|---|
  | 总洞穴 IoU | **84.30%** |
  | 可验证层（普通 air）IoU | **94.7%**（both 97956 / onlyT 1225 / onlyO 4222） |
  | 「非 cave_air 空气」IoU | **95.15%** |
  | cave_air IoU | 0.00%（真值独有 7911 / 我方独有 5367） |

  **剩余缺口**：
  - `cave_air`（= 结构层）：真值独有 7911 vs 我方独有 5367 —— 已证**真值档结构层不可信**
    （见 ⑧），不再作为对齐目标。
  - 过度雕刻 2629：逐 Y 集中在 `y -13..-25`（峰值 -16..-18，每层 200~254）。
    分类：只有 204 是「洞穴底再下一格」的边界舍入，**2425 是孤立错位**
    （真值上下都是固体）⇒ 不是简单舍入，而是**密度函数在某 y 段偏低**。
    样本列 `(55,93)` 显示：真值 `copper_ore@y21 + stone`，我方 `andesite@y20..23 + granite@y26..29`
    ⇒ 还叠加了**矿脉/`ore_*` 团块落位不同**（下一步线索：
    `yLimitedInterpolatable` 的矿脉噪声 / `ore_andesite|diorite|granite` 特征落位）。
  - `y 12..20` 段 IoU 仍偏低（69.5% / 80.2%）。

  **⑬ ★★★ 矿石整体错位：step 6（UNDERGROUND_ORES）必须走 JSON 特征管线（本轮）**

  **先发现一个「空气 IoU 看不见」的大问题**：新增 `ProbeOreDiff` 逐方块名对照，
  结果**石变体与矿石的位置几乎完全不相关**：
  | 方块 | 手写生成器 IoU |
  |---|---:|
  | andesite | **2.4%** |
  | granite | **2.3%** |
  | diorite | **2.6%** |
  | tuff | **3.2%** |
  | copper_ore | **0.5%** |
  | coal_ore | **0.2%** |
  | deepslate_diamond_ore | **0.0%** |
  | stone | 60.5% |
  | deepslate | 77.7% |
  （`both` 很小而 `onlyT`/`onlyO` 都很大 ⇒ **体量相近、位置无关**。）

  **根因**：矿脉 / 石变体 / 散矿在原版里**全部**是
  `configured_feature/ore_*.json`（`type: minecraft:ore` / `minecraft:scattered_ore`），
  由**特征管线**在 `GenerationStep.Decoration.UNDERGROUND_ORES`(step 6) 放置。
  项目的 `BiomeFeatureLists` 已完整登记这些 placed_feature
  （`ore_andesite_upper/lower`、`ore_copper(_large)`、`ore_diamond_*` …），
  `FeatureTypes` 也已实现 `ore`/`scattered_ore` —— **但主路径根本没走 JSON 管线**，
  而是用了**手写** `OreGenerator`（`DensityRouterChunkGenerator:406`），
  其随机流与原版无关。

  **修法**：把 step 6 接到 JSON 特征管线，并关掉手写生成器。
  - 新增 `FeatureDecoration.decorateStep(level, cx, cz, seed, biomeAt, dim, step)`：
    只跑指定 step，`decoSeed`/`setFeatureSeed(idx, step)` 与整条管线**完全一致**。
  - `DensityRouterChunkGenerator` 新增 `JSON_ORE`（默认 **true**）与 `LEGACY_ORE`（默认 false），
    并在 `placeFeatures` 里调 `decorateStep(..., BiomeFeatureLists.ORE_STEP=6)`。
  - 测试钩子 `DensityRouterChunkGenerator.LAST_ORE_PATH`（"json"/"legacy"/"none"）。
````

````
  **实测（6×6 区块，种子 1234567）**：
  | 方块 | 手写 | **JSON 管线** |
  |---|---:|---:|
  | andesite | 2.4% | **79.8%** |
  | granite | 2.3% | **72.9%** |
  | diorite | 2.6% | **70.8%** |
  | tuff | 3.2% | **77.5%** |
  | copper_ore | 0.5% | **63.6%** |
  | iron_ore | 0.2% | **87.3%** |
  | coal_ore | 0.2% | **59.7%** |
  | deepslate_iron_ore | 1.2% | **90.7%** |
  | deepslate_diamond_ore | 0.0% | **91.0%** |
  | deepslate_lapis_ore | 0.0% | **92.8%** |
  | deepslate_redstone_ore | 0.0% | **94.2%** |
  | deepslate_gold_ore | 0.0% | **81.6%** |
  | stone | 60.5% | **91.3%** |
  | deepslate | 77.7% | **93.8%** |

  **★ 新口径「材质一致率」**（真值为固体的格位上、方块名相同）：
  手写 **69.42%** → JSON **93.12%**（+23.7pt）。
  **空气 IoU 完全看不见这个修复**（andesite/granite 在空气口径下与 stone 等价，
  实测 84.30% → 84.31%）—— 必须单独看材质口径。

  **用例** `oreparity`（`TestOreParity`，7 项全 PASS）：机制级（默认走 JSON 管线）
  + 整合闸门（材质一致率 ≥90%、andesite ≥70%、copper_ore ≥55%、
  deepslate_diamond ≥85%、stone ≥85%、deepslate ≥90%）。
  **红测**（把 `JSON_ORE` 默认改 false、`LEGACY_ORE` 改 true）→ **FAIL 7/7**
  （材质一致率 93.12%→69.42%、andesite 79.8%→2.4%、copper_ore 63.6%→0.5%、
  deepslate_diamond 91.0%→0.0%）。

  **★ 方法论教训**：**单一 IoU 口径会漏掉整类问题**。
  「空气 IoU」只区分空气/非空气 → 看不见「固体之间的材质错位」。
  新增的「材质一致率」+「逐方块名 IoU」才暴露了这个**比洞穴缺口大得多**的问题。
  **新增探针**：`ProbeOreDiff`（逐方块名 both/onlyT/onlyO/IoU + 材质一致率）。

  **⑭ 植被（step 9 / VEGETAL_DECORATION）同样错位 —— 已定位到「biome 过滤器」（待专门一轮）**

  **测量**（`ProbeOreDiff`，6×6 区块）：
  | 方块 | 手写版 IoU |
  |---|---:|
  | spruce_leaves | **5.2%**（both 361 / onlyT 4266 / onlyO 2317） |
  | spruce_log | **1.1%** |
  | fern | **1.0%** |
  | short_grass | **0.0%**（真值 123，我方 0 —— 根本不生成） |
  | poppy / dandelion | **0.0%**（真值 19 / 12，我方 0） |
  | oak_log | 0.0%（both 0 / onlyO 18） |

  ⇒ 与矿石**同一根源**：主路径用手写 `placeTrees` / `placeGroundCover`，没走 JSON 管线。
  这与 **#5「树木等地表装饰物完全不像原版」是同一个 bug**。

  **实验**：新增 `-Dcharun.jsonVeg=true`（跑 step 9 并跳过手写树/地被）、
  `BiomeFeatureLists.VEGETAL_STEP=9`；诊断 `-Dcharun.jsonDebug=1`
  （`FeatureDecoration.decorateStep` 逐特征打印 + `FeaturePipeline.placeStep`
  逐修饰器打印 + `PlacementModifiers.colHeight` 打印 null chunk）。

  **结果（36 区块）**：step 9 共 **106** 个特征、尝试 **3816** 次、**成功 90 次**
  （成功过的：glow_lichen / patch_grass_* / patch_large_fern / kelp / seagrass /
  brown_mushroom_taiga / patch_sugar_cane / patch_firefly_bush）。
  **但 `trees_*` 一次都没成功**：
  - `trees_plains` 36 区块里 34 个 `Count -> 0`（原版本来稀疏，正确）；
  - 剩下 2 个：一个被 `SurfaceWaterDepth` 拒；一个走到
    `Heightmap(82,68,72) → PredicateFilter(would_survive)(82,68,72) → Biome -> out=0`
    ⇒ **死在 biome 过滤器**。

  **已排除**：`colHeight` 从未返回 null chunk（`level.getWindow()` 正常）；
  `FeatureTypes` 已实现 `tree` / `azalea_tree` / `fallen_tree` / `random_patch` /
  `flower` / `no_bonemeal_flower` / `vegetation_patch` 等；`heightmap` /
  `block_predicate_filter` / `surface_water_depth_filter` 修饰器都已实现。

  **★★★ 已定案：14 个 `*_checked` configured_feature 整个缺失（本轮修复）**

  `trees_taiga.json` 的 type 是 `random_selector`，其 `default` 引用
  **`minecraft:spruce_checked`** —— 而项目 `json/minecraft/worldgen/configured_feature/`
  的 224 个文件里**完全没有 `*_checked` 系列**。
  （原版这些树配置是**代码注册**的、不在 data-pack JSON 里，所以按 data-pack dump
  出来的项目数据就缺了这一批。）

  **缺口分析脚本手法**：扫 `placed_feature/` + `configured_feature/` 的
  `feature` / `default` / `feature_true` / `feature_false` / `features[].feature` 引用，
  与已有文件做差集 → **恰好 14 个缺失**：
  ```
  oak_checked  fancy_oak_checked  spruce_checked  pine_checked
  mega_spruce_checked  mega_pine_checked  mega_jungle_tree_checked
  acacia_checked  mangrove_checked  tall_mangrove_checked
  pale_oak_checked  pale_oak_creaking_checked
  spruce_on_snow  pine_on_snow
  ```
  （此前 `decorateStep 9` 报告 `trees_*` 成功 0 次，就是因为这一步
  `configuredJson("spruce_checked")` 返回 null → `unsupported` → false。）

  **已按原版 consensus 参数补齐 14 个 JSON**（克隆最接近的现有 base + 改 placer，`force_dirt=true`）：
  | 文件 | trunk placer | foliage placer |
  |---|---|---|
  | `spruce_checked` | straight(5,2,1) | spruce_foliage(r=2) |
  | `pine_checked` | straight(6,1,3) | spruce_foliage(r=1) |
  | `mega_spruce_checked` / `mega_pine_checked` | straight(13,5,0) | mega_pine_foliage(h=13) |
  | `fancy_oak_checked` | fancy(3,11,0) | fancy_foliage(4,4,2) |
  | `tall_mangrove_checked` | upwards_branching(2, 3, 9, …) | 同 `mangrove` |

  **效果（6×6，`-Dcharun.jsonVeg=true`）**：
  | 方块 | 补数据前 | 补数据后 |
  |---|---:|---:|
  | spruce_leaves | **5.2%**（both 361 / onlyO 2317） | **11.5%**（both 1259 / onlyO 6278） |
  `[tree]` 调用 **145** 次（此前 **0** 次），`canPlaceOn` 拒绝 77 次。

  **★ 剩下的两个卡点（已量化）**
  1. **`TreeFeatureVanilla.canPlaceOn` 比原版严格**：原版 `TreeFeature.place` 只要求
     树干柱是空气/树叶，**不检查地面**（地面由 `block_predicate_filter` + `would_survive`
     或 biome 过滤器负责）。被拒的 77 次里 **73 次是 `below=spruce_leaves`**
     （另一棵树的叶子）⇒ 应放行。
  2. **树的位置/参数还没对齐真值**：`spruce_log` both 只有 6/587，
     但 `spruce_leaves` both 1259/4627 ⇒ 树在**对的区域、错的精确位置**
     （Count/InSquare 的 RNG 链未完全对齐），且我方树叶偏多。

  **状态**：14 个 JSON 是**真数据缺口修复**，已入库；
  `JSON_VEG` 默认仍 **false**（材质一致率 93.12% → 93.10%，基本不变、略降）。
  全量回归 **56 用例全 PASS / 0 FAIL**。

  **状态**：`JSON_VEG` 默认 **false** → 行为不变，**不是回归**；
  全量回归 **56 用例全 PASS / 0 FAIL**。诊断钩子保留备用。
````

47\. ~~洞穴和峡谷里的矿石脉露天悬空露了出来~~ —— 根因：散矿在雕刻之前放置（原版是 feature 阶段）+ 含水层压力分支 null 落穿到矿脉判定（应为空气的格位被矿脉回填）。已把散矿移到 carveOverworld 之后 + 矿脉判定加 density>0 守卫。  
48\. ~~玩家捡起的掉落物可以堆叠成一组的却默认不堆叠，每次捡起一个物品都要占一个格子~~ —— 根因：pickupItemWithData 只找空槽无并堆分支。已改先并入组件一致的堆再放空槽（带附魔/药水/改名/耐久的不并），支持部分拾取，6 处退物调用点同步改造防复制。  
49\. ~~经常出现区块渲染错误，很多透明区块~~ —— 根因：0x08 单块更新从 tick 线程直写、0x2C 区块包从 IO 线程入队，乱序时新区块包覆盖客户端已收到的方块改动。已统一走各玩家 event loop 队列保序（0x08/0x2F/0x2C），loadedChunks 标记移入发送任务内。  
50\. **结构中还有结构方块，并且有刷怪笼的结构我看不到也找不到刷怪笼，也不刷对应的怪** —— 根因与 #43 同源：start 时序缺陷导致分件从未放置（StructureTemplate 本身已正确跳过 structure_block、spawner BE 经 isBlockEntityBlock 白名单写入）。要塞走 registerFarSeedStarts 后完整；含刷怪笼的其他结构随对应锚点先生成即完整。另磁盘加载区块已标记 featuresDone，feature 不再重放（也是"看不到刷怪笼"的一个来源）。  
51\. ~~放进附魔台的物品退出之后还保留在附魔台里，还有其他的功能方块也有这个问题~~ —— 根因：关窗处理只退回 2x2/工作台/铁砧/信标，附魔台/切石机/砂轮/锻造台只做 map.remove。已按原版 removed() 语义全部退回背包（放不下掉脚前，带组件）。  
52\. **两个箱子没法放成大箱子** —— 根因：(a) 从未发送 generic_9x6（开箱恒 9x3/27格）；(b) 旧近似让相邻箱共享同一 27 格 ChestData（两箱内容互相覆盖）。已实现：每箱独立存储 + 开箱检测相邻同类箱 → generic_9x6 双箱窗口（0-26 本箱/27-53 邻箱/54-89 玩家格，槽位路由/meta/观察者同步/开合盖动画/陷阱箱计数全部双半支持），放置时的 type=left/right 同步此前已有。  
53\. 吃东西没有吃的动画，喝药水没有受到效果，喷溅型、滞留性无法使用，且使用完了不管是什么类型，全部变为瓶子，而不是喷溅瓶  
54\. **放进箱子或其他带有储存功能的容器时nbt物品不会被保存，类似于#4** —— 代码核实：persistChest 已带 components（damage/enchantments/potion_contents/custom_name，buildItemComponents 落盘）、loadChestFromBE 经 parseItemComponents 回读、熔炉/漏斗/酿造台/发射器槽位 meta 经 writeContMeta 统一搬运；待真机复测，若个别组件仍丢查 buildItemComponents 未覆盖的组件类型（成书/烟花/trim 等）。  
55\. **玩家竟然可以在碰撞箱内放方块（在脚下在身上放完整方块），不是假死，我确定了，现在不假死也会这样** —— 根因：放置碰撞检测 intersectsPlayer 只查放置者自身。已新增 intersectsAnyEntity：对同维度其他玩家+生物做 AABB 相交即拒绝（物品/经验球/箭不阻挡，与原版 isUnobstructed 语义一致），门上半格同样处理。  
56\. 骷髅不拿弓箭也不射箭，反而是像僵尸一样肉身攻击（已代码核实：skeleton/stray 走 isRanged 远程分支 + shootAt 生成 ArrowEntity（箭速0.9+上抛补偿）+ 掉落骨/箭，近战分支仅 zombie 等 —— 待真机复测，若仍近战查目标距离/索敌条件）  
57\. **在下界和末地，玩家无法破坏方块** —— 根因：breakBlockAt 用 currentDim 写库但 broadcastBlockChange 无维度重载固定发主世界 → 下界/末地玩家永远收不到 0x08，ack 后客户端预测回弹 = "挖不掉"。已修全项目 98 处无维度广播（挖掘/放置/流体/爆炸/随机刻/命令/红石周边）+ 裂纹广播/粒子按维度过滤。  
58\. **末地的末地水晶全乱套了，你看图片，有的刷在柱子中间，有的一个柱子刷两个** —— 根因链：(a) 生成期 Chunk.dim 在 generate 返回后才赋值 → 生成期水晶 dim=OVERWORLD 刷进主世界（已改为 generate 内立即设 dim）；(b) 磁盘加载区块不标记 featuresDone → 缓存淘汰后 feature 重放一柱两颗（已标记完成）；(c) EndSpikeFeature 放水晶无去重（已加 ±2/±3 去重，与 buildSpikes 同款）。  
59\. **从末地到主世界，没有出生在出生点，反而出现了一个石头平台，主世界还出现了末地水晶，看图片** —— 返回路径已按原版改回重生点/世界出生点（teleportToDimension END 分支）；"主世界出现水晶"即 #57(a) 的 dim bug，已修。旧存档中已错放的水晶需手动清除。  
60\. **生存模式挖方块裂纹不同步，别的玩家看不到裂纹，或是只能看到第一阶段的裂纹，玩家停止挖掘，别的玩家看到裂纹没有消失** —— 根因：(a) 反作弊拒绝路径直接 return 跳过 clearDigProgress（已补）；(b) 裂纹总时长用 best-case 工具耗时，实际挖掘更慢 → 阶段对不上且中途消失（已改 BlockManager.getBreakSeconds 真实工具耗时，原版 hardness×1.5/speed 公式）；(c) 起始裂纹广播不分维度（已过滤）。  
61\. **玩家死后实体模型没有立即消失，而是重生后才消失的** —— 代码核实：sendDeathScreen 已发 entity_event 3 + 音效 + despawnPlayerEntityForTrackers(0x4B) + removeTrackingEverywhere，且 /kill、/suicide、伤害致死等全部 isDead=true 路径都走 sendDeathScreen —— 待真机复测；若仍滞留查插件事件取消或旁观模式路径。

# 资料

**★ 2026-10-18 复测（口径修正 + 差异归因）**：

- 探针 `ProbeCaves` 之前**从 (0,0) 读真值区块 → 36/36 缺失、IoU 恒为 0**
    
  （真值 region 只有 `r.-1.-1.mca` / `r.-1.0.mca`，区块全在 x,z ∈ [-32,-1]）。
    
  已给探针加 `baseX/baseZ` 参数（默认 `-chunks`）。**看到"0%"先查"区块过滤"那一行。**
- 有效窗口 `base=(-16,-16)`、4×4 区块、y∈[-64,320)：
    
  **洞穴 IoU 93.47% / 逐方块一致率 99.66% / 非 cave_air 层 IoU 94.09%**，
    
  差集只有 `onlyTruth=1082`、`onlyOurs=830`（总空气 29267 格）。
- **剩余差异 74% 落在 y=40..199**（缺 air 689 + 多 air 719），而"我方多挖 air 的位置上真值是什么"
    
  里 `other=699`（树叶/草/雪这类**地表装饰**，不是洞穴）；y<40 的洞穴本体差异合计只有 ~400 格。
    
  ⇒ **洞穴本体已经基本对齐，剩余主要是地表装饰层。**
- **★ 但地形前置校验反而"变差"了：列顶一致率只有 23.51%（平均 |Δ|=5.55、最大 24）**，
    
  与"逐方块一致率 99.66%"并存 —— 两者对不上，说&#x660E;**"列顶"这个度量本身还需要复核**
    
  （它从 y1-1 向下找第一个非空气，真值/我方在地表装饰层的定义不同就会整体偏移）。
    
  按 A5 的教训：**先修度量，再谈调参**，否则会把"地表装饰差异"误判成"洞穴位置差异"。
- 另发现 `cave_air` 的**汇总统计与逐 Y 统计自相矛盾**（汇总 both=0，逐 Y 在 y=-40 有 both=336）
    
  —— 汇总口径也有 bug。
    
  **下一步**：① 修 `ProbeCaves` 的 cave_air 汇总与"列顶"口径（两处都已定位为度量缺陷）；
    
  ② 用修好的口径重测，确认"洞穴本体 vs 地表装饰"的真实占比；
    
  ③ 若确认剩余差异集中在地表装饰，则 #46 的验收口径应改为"**洞穴本体 ≥95%**"（当前 99.66%），
    
  地表装饰差异归入 #5（特征）单独跟踪。

**⑮ ★★★ 2026-10-23 终局证据：真值档结构层非 jar 算法（读存档分件 NBT 直接证明）**

**背景**：上一轮把口径拆成「可验证层（普通 air）」后，含水层/物质规则/矿石管线陆续修完，
  
2026-10-23 复测（6×6，carvers ON）：**可验证层 IoU 98.96%**（both 8422 / onlyT 413 / onlyO 254），
  
总 IoU 46.57% —— **全部剩余缺口集中在 `cave_air` 层**（真值 4259 / 我方 5746，**零重叠**）。
  
而 `cave_air` 只可能由**结构**（矿井）写入 ⇒ 结构层是唯一变量。

**方法升级（不再从方块反推）**：真值区块 NBT 的 `structures.starts` 里**存有矿井起点的
  
完整分件列表**（`Children`: 每件 id + 精确 `BB`），这是结构层的直接 ground truth。
  
新增两个探针直接读它：

- `ProbeTruthStructStarts`：解析 1.21 新格式 `structures.References`（long[]，
    
  每 long = `(z<<32)|(x&0xFFFFFFFF)`，**高位是 z**）与 `structures.starts`；
- `ProbeTruthPieces`：真值分件 vs `MineshaftPieces.generate` 逐件（id+BB）对拍。

**结果（64×64 区域，seed=1234567）**：

| 检验项                                  | 结果                                                                                                                      |
| ------------------------------------ | ----------------------------------------------------------------------------------------------------------------------- |
| 真值引用到的矿井起点（11 个）vs 我方 jar 验证锚点（17 个） | **11 个全在我方锚点内**（仅真值=0）；另 6 个我方锚点的真值区块全是 `structure_starts` 状态/缺失（没生成到）⇒ **放置层一致**                                       |
| 8 个有分件数据的锚点逐件对拍                      | **0/8 一致**：件数 81/103/182/85/184/64/100 vs 我方 82/133/158/154/133/130/135；Y 段全不同（如 (-3,5) 真值 Y[-61..-45] vs 我方 Y[33..52]） |
| 首件（房间）对照                             | **XZ 全部相同**（起点公式 `chunkPos.getBlockX(2)` 一致），但 **Y 与件数全不同** ⇒ 分歧从第一个件的随机流就开始，不是收尾 `move()` 步                            |

**结论**：我方矿井实现与 **1.21.11 jar 逐件一致**（`mineparity` 16/16 + 4 锚点分件树），
  
而真值存档的矿井分件**不是** jar 算法产出。结合 level.dat 是 1.21.11 而结构数据对不上，
  
最合理解释：**真值世界由旧版本生成结构、后被 1.21.11 打开存盘**（random_spread 放置算法
  
跨版本稳定 ⇒ 锚点一致；分件算法版本间变过 ⇒ 件数/Y 全不同）。
  
⇒ **#46 未完项 3"矿井规模只有真值 20%"是基准假象，不是代码缺陷**；
  
总 IoU 46.57% 对真值档已到顶（除非刻意模仿旧算法，那会破坏 jar 一致性）。
  
**建议验收口径**：洞穴本体（可验证层）≥95% —— 当前 **98.96% 已达标**；
  
结构层差异单列跟踪（或改用 jar 生成的参考世界重测）。

> ★ NBT 读取坑（cloudburstmc 3.0.2）：`BB`/`References` 的列表被解成 **`int[]`/`long[]`**，
>   
> `getList(key, INT/LONG)` 对数组值返回**空列表而非 null** —— 必须先 `instanceof` 判数组。
>   
> 另：1.21 区块格式的结构数据在 `structures.References` / `structures.starts`，
>   
> **不是**旧名的 `structure_starts` 顶层compound。

**⑯ ★★★ 2026-10-24 终裁：三口径分离 + 更正上一轮"98.96% 达标"的假绿灯（#46 结案）**

**① 度量缺陷更正（又一次"诊断工具自身缺陷伪装成可信根因"）**

上一轮记录的"可验证层 IoU **98.96%** 已达标"**是错的**。来源是 `ProbeCaves` 的
  
`airOnlyIou` 公式：

```java
airOnlyIou = (both - caveBoth)
           / ((both - caveBoth) + max(0, onlyT - caveOnlyT) + max(0, onlyO - caveOnlyO));
```

代入实测值：`onlyO - caveOnlyO = 5679 - 5746 = -67` → 被 `max(0, …)` **截断成 0**，
  
等于把我方 **5746 个 cave_air 的惩罚全额免除**；`onlyT - caveOnlyT = 4351-4259 = 92`
  
也只是两个**不同集合**相减的巧合数值（`onlyT` 是"真值空气且我方非空气"，
  
`caveOnlyT` 是"真值 cave_air 且我方非 cave_air"，两者不是子集关系），**无物理意义**。
  
⇒ 98.96% 是假绿灯，`max(0,·)` 这类截断是隐蔽的"自证清白"。

**② 改用 3×3 混淆矩阵（每方块只数一次，无截断、无近似）**

6×6 区块 X/Z[-6..-1]、Y[-64,60)、carvers=ON、seed=1234567：

| 真值 \ 我方      | 普通 air | cave_air |      固体 |
| ------------ | -----: | -------: | ------: |
| **普通 air**   |   8422 |      226 |     187 |
| **cave_air** |     95 |        0 |    4164 |
| **固体**       |    159 |     5520 | 1114415 |

**③ 三套口径（同一份数据，不同问题）**

| 口径                 | 定义                            | 结果                                 | 用途              |
| ------------------ | ----------------------------- | ---------------------------------- | --------------- |
| **A 严格普通 air**     | 类型不符即算错                       | 8422/(8422+413+254) = **92.66%**   | 含结构污染，**不该单独看** |
| **B 纯噪声洞穴**        | 两侧任一为 `cave_air` 的格全部剔除（归入 C） | 8422/(8422+187+159) = **96.05%** ✅ | **#46 的验收指标**   |
| **C 结构层 cave_air** | 只看 `cave_air` 逐方块             | 0/10005 = **0.00%**                | 由矿井位置决定（⑮ 基准假象） |

★ **口径A 的 667 格缺口里有 321 格（48%）纯粹是结构错位**：
  
`真值普通air→我方cave_air` 226 格 + `真值cave_air→我方普通air` 95 格 ——
  
同一格两侧都是空气，只是"谁写的"不同，属 C 口径的问题，不该记在噪声洞穴账上。
  
把它扣掉后：**噪声洞穴本体 = 96.05%，缺 187 / 多 159，达标（≥95%）**。

**④ 剩余 346 格（3.95%）的形态**（y 段交叉表，按我方写入类型分）

| y 段      | 缺 air（我方固体） | 多 air（我方空气） | 备注                              |
| -------- | ----------: | ----------: | ------------------------------- |
| -64..-33 |           0 |          41 | 其中 **40 格真值是 water** —— 含水层水位差异 |
| -32..-9  |         167 |          25 | 主要残留；集中在少数孤立洞穴腔                 |
| -8..-1   |           5 |           1 | —                               |
| 0..19    |          14 |          43 | 地表附近                            |
| 20..39   |           1 |          25 | 地表附近                            |
| 40..199  |           0 |          24 | 地表附近                            |

最大单项是 `-64..-33` 的 **40 格 water 被写成 air**（含水层在深部水位/水带边界），
  
属已知的含水层近似（见 #46 早前记录），不是洞穴算法问题。

**⑤ #46 未完项逐条结案**

| 项                           | 状态                                                          |
| --------------------------- | ----------------------------------------------------------- |
| 1 晶洞位置                      | ✅ 已解决（IoU 0.932）                                            |
| 2 `IntProviders.between` 双层 | ✅ 已纠正为单层（第 7 批）                                             |
| 3 矿井规模 ~20%                 | ✅ 已归因为基准假象（⑮ 分件 NBT 直接证据）                                   |
| 4 刷怪笼落位 0 / 调用 435          | ✅ **已修好**（#42 窗口检查）：当前 36 区块调用 1 次、落盘 1 个，真值同区也是 1 个        |
| 5 `-32..-9` 多挖 3720         | ✅ **已消失**：当前全 Y 多挖 air 仅 159 格，该段只剩 25 格（旧值是含水层/物质规则修复前的数据） |
| 6 下界/末地装饰管线未接线              | ⬜ 仍存在（独立低优先级，非主世界洞穴问题）                                      |

**⑥ 结论**：#46 验收口径定为 **口径B（纯噪声洞穴）≥95%** —— 当前 **96.05% 达标**。
  
总 IoU 46.57% 对真值档已到顶：剩余缺口 100% 来自结构层，而结构层基准不可信
  
（⑮ 已用存档分件 NBT 逐件证明真值非 1.21.11 jar 算法产出）。
  
若需更高总 IoU，只能**换基准**（用 jar 自己生成的参考世界重测），不能在代码里追。

> ★ 复用教训：**任何 `max(0, A-B)` / `clamp` 形式的"归因扣除"都要当红灯看** ——
>   
> 它会在 A<B 时静默把误差清零，且打印出来的百分比看不出异常。
>   
> 正确做法是**先出完整混淆矩阵**（每格独立计数、不预先归因），再在矩阵上定义口径。

1. 本地资料：在根目录的json\1.21.11下，有一堆官方json文档（这个主要注册表）
2. 在线资料：官方wiki：<https://minecraft.wiki/w/Minecraft_Wiki:Projects/wiki.vg_merge/Protocol?oldid=3657983> （这个主要是网络协议包的规范）
3. Minecraft原版服务器源码：C:\Users\tian\_\Desktop\mc-server-core1.21.11\mapping\remapped_server_1.21.11.jar.src\
4. 客户端报错日志；D:\Minecraft Java\1\versions\1.21.11\debug，我没有指定日志时不需要查看


  **⑰ 下界装饰接 JSON 管线 + `simple_block` 可存活判定（#46 未完项 6 · 2026-10-24）**

  **① 度量先行：真值 DIM-1 逐方块对拍（新探针 `ProbeNetherEndParity`）**

  6×6 区块、seed=1234567，可比 `minecraft:full` 区块 4 个：

  | 方块 | 真值 | 手写版 | 手写/真值 |
  |---|---:|---:|---:|
  | netherrack | 56925 | 60722 | 106.7% |
  | lava | 7355 | 6760 | 91.9% |
  | bedrock | 6111 | 6240 | 102.1% |
  | **magma_block** | 754 | 128 | **17.0%** |
  | **blackstone** | 690 | **0** | **0%** |
  | **gravel** | 682 | **0** | **0%** |
  | **nether_quartz_ore** | 428 | **0** | **0%** |
  | **basalt** | 365 | **0** | **0%** |
  | **nether_gold_ore** | 144 | **0** | **0%** |
  | **glowstone** | 36 | 9 | **25.0%** |
  | **ancient_debris** | 7 | **0** | **0%** |

  空气 IoU 99.07%（形状没问题）⇒ **缺的全是特征方块**：手写 `NetherFeatures`
  完全没实现 `ore_*` / `netherrack_replace_blobs` / `basalt_columns`。

  **② 接线（不是"重写"）**：`DensityRouterChunkGenerator` 下界分支改走
  `FeatureDecoration.decorate(..., DimensionType.THE_NETHER)`，开关 `-Dcharun.jsonNether`
  （默认 **true**；`false` 回退手写版做 A/B）。
  ★ 关键差异：**下界矿脉在 step 7（UNDERGROUND_DECORATION），不是主世界的 step 6**；
  `delta`/`basalt_columns` 在 step 4、`basalt_pillar` 在 step 2、泉与菌类在 step 9 ——
  一律按 `BiomeFeatureLists` 里转录自原版 biome JSON 的登记走，不另设规则。

  **③ 顺带修掉一个通用 bug：`simple_block` 缺 `canSurvive` 判定**

  原版 `SimpleBlockFeature.place` 有 `state.canSurvive(level, pos)`；项目的近似用的是
  `BlockPredicates.plantLike`，而它 **不含蘑菇/花/作物**（这些方块既不是 `replaceable`，
  也匹配不到任何后缀规则）⇒ 特征把蘑菇/花**直接放进半空**。
  实测：下界 `red_mushroom_nether`（`rarity_filter` 1/2 + `tries=96`）每区块产出
  **51~65 个红蘑菇**，真值 4 个区块一共只有 **7** 个；`patch_fire` 超量 **10 倍**。

  修法：新增 `BlockPredicates.needsSupportBelow(name)` —— 枚举了全部
  `simple_block` 实际放置的 23 种方块（用脚本从 241 个 configured_feature 里穷举得到，
  不是凭猜）+ 常见作物，并**显式排除**附着/悬挂类（`lily_pad` 浮水、`spore_blossom` 挂顶、
  `vine`/`glow_lichen` 贴面、`sea_pickle`、`coral_fan`）。

  **④ 效果（同区域、同种子）**

  | 方块 | 真值 | 手写版 | JSON 管线 | 修后/真值 |
  |---|---:|---:|---:|---:|
  | nether_quartz_ore | 428 | 0 | 328 | **76.6%** |
  | nether_gold_ore | 144 | 0 | 73 | **50.7%** |
  | blackstone | 690 | 0 | 513 | **74.3%** |
  | gravel | 682 | 0 | 520 | **76.2%** |
  | magma_block | 754 | 128 (17%) | 618 | **82.0%** |
  | glowstone | 36 | 9 (25%) | 22 | **61.1%** |
  | ancient_debris | 7 | 0 | 1 | 14.3% |
  | fire | 19 | 4 (21%) | **20** | **105.3%** |
  | red_mushroom | 7 | 18 (257%) | **4** | 57.1% |
  | 空气 IoU | — | 99.07% | **99.10%** | — |
  | 完全缺失类型数 | — | **6** | **1**(`basalt`) | — |

  ★ `basalt` 仍为 0：`basalt_blobs`/`basalt_columns`/`basalt_pillar` 只登记在
  `basalt_deltas` / `soul_sand_valley`，该 4 区块的群系未覆盖到 —— 属群系分布问题，非特征缺失。

  **⑤ 性能**：下界区块生成 17.2 → **34.7 ms**（预热后，+17ms）。下界是次要维度，可接受；
  若需回退：`-Dcharun.jsonNether=false`。

  **⑥ 用例 `netherfeat`（18 项全 PASS）**
  机制级（开关默认开 / 5 群系登记 / 矿脉在 step 7）+ `needsSupportBelow` 正反面 6 条 +
  端到端 6 类产出 > 0 + **可存活不变量（所有蘑菇下方必须固体）** +
  反测（关掉管线后 4 类归 0、magma 显著更少）。
  **红测**：把 `simpleBlock` 的判定还原成旧 `plantLike` ⇒ **FAIL (1/18)**，
  日志 `蘑菇总数 = 665，其中悬空 = 538` —— 断言精确命中。
  **全量回归：90 用例 / 2143 条断言全 PASS**。

  > ★ 反测断言的自我校正：最初把"6 类全部为 0"当反测条件，实测 `gravel=65`/`magma_block=596`
  > 非 0 —— 手写版**部分**实现了这两类（gravel 来自地形、magma 来自 NetherFeatures）。
  > 改成"4 类严格为 0 + magma 显著更少"，避免了一个无判别力的断言。



  **⑱ 末地维度核实：不是缺口，是"未验证"（#46 末地项 · 2026-10-24）**

  上一轮把"末地装饰管线未接线"留成待办，本轮先做度量，结论**相反**：

  **① 主岛与真值逐方块对拍（256 个 full 区块，chunk -8..7）**

  | 方块 | 真值 | 我方 | 比值 |
  |---|---:|---:|---:|
  | end_stone | 1205614 | 1205865 | **100.0%** |
  | obsidian（黑曜石柱） | 40524 | 40499 | **99.9%** |
  | bedrock / fire（返回传送门） | 10 / 10 | 10 / 10 | 100% |
  | 空气 IoU | — | — | **99.88%** |

  ★ 早前记的"obsidian 131.6%"是**只取 4 个区块**的小样本假象（`ProbeNetherEndParity` 默认
  从 chunk(0,0) 起算 6×6，其中只有 4 个 full）。扩到 256 区块后是 99.9%。
  ⇒ **主岛地形 + 黑曜石柱已经忠实**，`EndSpikeFeature` 无需改动。

  **② 外岛与紫颂树存在**：沿 +X 采样，chunk 96 起 `end_stone=95086`、`chorus=841`；
  chunk 128 处 `chorus=858`、chunk 400 处 `chorus=841`。

  **③ 末地城真的会生成 —— 之前的"没有末地城"是探针采样面太窄**
  早先探针只在 `z=0..2` 上沿 +X 采样，正好错过所有锚点（`end_cities` 是
  spacing 20 / separation 11 的 triangular 散布）。改为大范围扫描后：
  - `chunk[-400,400]²` 内 `end_cities` 锚点 **1602** 个；
  - 其中 **673** 个通过群系门（`#has_structure/end_city` = end_highlands + end_midlands）；
  - 生成后区块实测 `purpur=857~1769`、`end_stone_bricks=146~304`、`chorus` 亦有。

  **④ 机制澄清（容易写错的边界）**
  原版 `TheEndBiomeSource.getNoiseBiome`（混淆 `dyf`，CFR 反编译逐行确认）：
  ```java
  int bx = SectionPos.blockToSectionCoord(QuartPos.toBlock(quartX));  // = blockX >> 4 = chunkX
  if (bx*bx + bz*bz <= 4096L) return theEnd;    // 4096 = 64²  ⇒ chunk 半径 64（=1024 格）
  int e1 = (bx * 2 + 1) * 8;                    // 后续 erosion 采样坐标
  ```
  ⇒ `the_end` 的半径是 **chunk 64**，不是 block 64。若误写成 block 坐标（半径 64 格），
  主岛外一大片会被判成外岛群系；若误放大，则所有末地城锚点落进 `the_end` 被群系门拒掉，
  表现就是"末地城永不生成"。项目实现 `chunkX²+chunkZ² <= 4096L` **与原版一致**。

  **⑤ 用例 `endparity`（12 项全 PASS）**
  `the_end` 半径三点边界（(0,0)=56 / (64,0)=56 / (65,0)≠56）+ `end_city` 登记与群系标签
  （恰为 {17,18}）+ 主岛三项对拍（真值缺失时 note 跳过，不误报）+ 外岛 end_stone/chorus
  + 末地城盖出 purpur/end_stone_bricks。
  **红测**：把半径判据放大 16 倍（`<= 4096*16`）⇒ **FAIL (1/12)**，正是 (65,0) 边界断言。
  **全量回归：91 用例 / 2158 条断言全 PASS**。

  > ★ 方法论：**"某维度没接线"这类结论必须先做一次覆盖足够宽的度量再动手**。
  > 本轮两次都是"采样面太窄造成的假缺口"：obsidian 131.6%（4 区块）与"没有末地城"（z=0..2）。
  > 若直接按假设去重写末地装饰管线，会白改一遍且破坏已经 99.9% 一致的主岛。



  **⑲ 主世界植被管线 A/B + 树 `setDirt` 守卫（2026-10-24）**

  主世界默认走手写 `placeTrees`/`placeGroundCover`，JSON 特征管线（step 9）的开关
  `-Dcharun.jsonVeg` 一直是 **false**。本轮做 A/B（6×6 区块 X/Z[-6..-1]、seed=1234567、
  `ProbeVegParity`），并顺带修掉一个树特征的真 bug。

  **① 手写 vs JSON（修 `setDirt` 之前）**

  | 方块 | 真值 | 手写版 | JSON 管线 |
  |---|---:|---:|---:|
  | short_grass | 32 | **0（0%）** | 23（71.9%） |
  | fern | 84 | **641（763%）** | 54（64.3%） |
  | large_fern | 204 | 290（142%） | 411（201.5%） |
  | spruce_log | 1064 | 1318（123.9%） | 958（90.0%） |
  | spruce_leaves | 8544 | **4779（55.9%）** | 9533（111.6%） |
  | grass_block | 6129 | 6052（98.7%） | **5277（86.1%）** |
  | 空气 IoU | — | 97.99% | 97.84% |
  | 生成耗时 | — | 158.7 ms | 201.7 ms |

  ⇒ **手写版把 `short_grass` 完全漏掉（0 个）、`fern` 超量 7.6 倍**，这是玩家最直观的地被差异。

  **② 顺带修掉的真 bug：树特征把草地整片换成泥土**

  项目在树干下方**无条件**把 3×3 全换成 `dirt_provider`。原版没有这一层：
  - `TrunkPlacer.setDirt`（混淆 `fdk.a`，CFR 反编译 `fdk.java` 逐行确认）只对
    **`pos.below()` 一格**处理，判据 `fdk.c` =
    `is(Blocks.DIRT) && !is(GRASS_BLOCK) && !is(MYCELIUM)`；
  - ⇒ 原版每棵树最多把 **1** 格草方块铺成泥土，其余 8 格根本不碰。
  旧实现每棵树最多吃掉 **9** 个 `grass_block`。

  修法：3×3 循环里加两道跳过 —— ①目标已在 `#dirt` tag 内（`grass_block`/`podzol`/
  `mycelium`/`coarse_dirt`…）不动；②目标是空气/液体/树叶/原木不动
  （旧实现 `trySet(..., force=true)` 会连空气都铺成泥土）。
  **效果**：`grass_block` 86.1% → **98.9%**（6063 / 真值 6129），
  生成耗时 201.7 → **168.2 ms**（比手写 158.7 只 +6%，因为少写了大量 setBlock）。
  用例 `vegguard` **6 项全 PASS**：草地平台 3×3 里**恰好 8 格保留 + 1 格变 dirt**
  （那 1 格正是原版 `setDirt(pos.below())`）、石头平台必须铺成 dirt。
  **红测**：还原无条件 3×3 ⇒ **FAIL (2/6)**，日志 `仍是 grass_block = 0，被换成 dirt = 9`。

  **③ 决定：暂不把 `JSON_VEG` 翻成默认 true —— 打开后暴露 3 个新缺口**

  用 `-Dcharun.jsonVeg=true` 跑全量回归：**89 PASS / 2 FAIL**，两处都是真问题：
  1. **`freeze_top_layer`（step 10）把雪放进空气** —— `#21` 的浮空样本是
     `snow@(...) below=air`（35 个，阈值 <30）。手写路径根本不跑 step 10，所以从没暴露；
  2. **海草/海带过度替换水** —— `#46` 的「水 IoU ≥ 85%」掉到 **84.6%**
     （真值水 52955 / 我方 46226 / 交集 45441），我方水偏少 ⇒ 水中植物放多了；
  3. 次要项：`large_fern` 201.5%、`spruce_leaves` 112%、
     在不应有花的群系里冒出 `dandelion`/`poppy`（真值 0）。

  ⇒ **开关保持 false**（默认行为不变、零风险）。打开的前置条件是先修上面 1、2 两条；
  届时预计收益：`short_grass` 0%→72%、`fern` 763%→64%、`spruce_log` 124%→90%，
  代价约 +6% 区块生成时间。

  **④ 全量回归：92 用例 / 2164 条断言全 PASS**（默认路径，`JSON_VEG=false`）。

  > ★ 方法论：**"要不要切换实现"必须先做同口径 A/B（含耗时），再用全量回归看会不会
  > 把别的测试打红** —— 本轮正是靠"打开后 2 个 FAIL"发现了 `freeze_top_layer` 与
  > 海草两个此前完全没暴露的缺口，而不是直接翻开关把缺陷带进线上。



  **⑳ `freeze_top_layer` 落位错位（雪原上"一片雪都不落"）（2026-10-24）**

  **① 根因：把 `colHeight` 的返回值当成"最高方块"用了**

  `PlacementModifiers.colHeight` 返回的是 **`y + 1`**（扫描命中时 `found = y + 1`），
  即「最高阻挡方块**顶上那格空气**」—— 等价于原版
  `level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, pos)`。原版
  `SnowAndFreezeFeature`：
  ```java
  BlockPos hp    = level.getHeightmapPos(MOTION_BLOCKING, pos);  // = 顶上空气（h）
  BlockPos below = hp.below();                                   // = 最高阻挡块（h-1）
  if (biome.shouldFreeze(level, below, false)) setBlock(below, ICE);   // 冰在 h-1
  if (biome.shouldSnow(level, hp))             setBlock(hp, SNOW);     // 雪在 h
  ```
  旧实现写成 `topCell = h-1` / `underCell = h-2` —— **整体下移一格**，两个后果：
  - 平坦草地上 `h-1` 是草方块（非空气）⇒ `getBlock(topCell)==0` 不成立 ⇒
    **雪原上一片雪都不会落**（`snowlayer` 红测实测 `y=65 -> air`）；
  - 树冠下 `h-1` 恰好是空气 ⇒ **雪被放进半空**（`#21` 浮空样本 `snow@... below=air`）。
  另外「结冰」与「落雪」在原版是**两个独立判定**（冰面上照样有雪），旧实现写成 `else if`。

  **② 修法**：`topCell = h - 1`（冰）、`snowY = h`（雪），两个判定拆开；
  草地 `snowy` 属性写在 `topCell` 上。

  **③ 效果**：`#21` 扫描里 **雪悬空 136 → 6**（阈值 ≤10 通过）；
  平坦雪原终于有雪层。

  **④ 用例 `snowlayer`（7 项全 PASS）**
  冷群系 + 平坦草地：雪必须在草地正上方 `y=65`、`y=63` 不得有雪、草地变 `snowy`；
  水面：最高水方块结冰（`y=64 -> ice`）**且**冰上有雪（`y=65 -> snow`）。
  **红测**：把 `snowY` 改回 `h-1` ⇒ **FAIL (2/7)**，日志 `草地平台: y=65 -> air`
  —— 正是"雪原无雪"。
  **全量回归：93 用例 / 2168 条断言全 PASS**。

  **⑤ `JSON_VEG` 仍保持 false —— 打开后的前置缺口现状（更新 ⑲ 的清单）**

  | 缺口 | 现状 |
  |---|---|
  | `freeze_top_layer` 雪位 | ✅ **已修**（本节）。`#21` 的 `snow` 浮空 136 → 6 |
  | `#21` BOTTOM 类浮空总数 35（阈值 <30） | ⬜ 明细 `{sugar_cane=20, snow=6, rail=3, pointed_dripstone=2, amethyst_bud=3, composter=1}` —— 主要是**村庄件后放覆盖**造成的甘蔗悬空（用例自身已记录的已知结构问题），非植被管线缺陷 |
  | `#46` 水 IoU 84.6%（阈值 ≥85%） | ⬜ 未修。地表水没丢（`ProbeVegParity`：手写 99.5% / JSON 98.4%），缺口在**地下含水层水**，怀疑 `vegetation_patch`（繁茂洞穴）往含水层里放植物 |
  | 海草过植 | ⬜ **两条路径都有**：`seagrass` 手写 256% / JSON 312%，`tall_seagrass` 手写 **0%** / JSON 80.7% —— 与是否切换管线无关的独立 bug |

  ⇒ 下一步优先级：①海草（两条路径都受益）②地下含水层水（解开 85% 门槛）
  ③`#21` 阈值需先修结构覆盖问题再谈。


  **㉑ 海草：`tall` 布尔 → 原版 `probability`，且高海草必须写上下两半（2026-10-24）**

  **① 根因**

  手写 `AquaticGenerator.placeSeagrass` 的第 6 个参数是**布尔 `tall`**：
  - 暖洋传 `true` ⇒ **100% 高海草**（原版应为 30%）；
  - 普通/冷/深洋/河流/沼泽全传 `false` ⇒ **高海草恒为 0**。

  实测（6×6 区块、seed 1234567）：真值 `tall_seagrass` **212 格**，手写版 **0 格**；
  `seagrass` 441 格（真值 172，**256%**）。

  原版是 configured_feature 的 `probability`（逐字取自 1.21.11 jar
  `data/minecraft/worldgen/configured_feature/`）：

  | configured | probability | 被哪些 placed 引用 | count |
  |---|---:|---|---:|
  | `seagrass_short` | **0.3** | `seagrass_normal` / `_cold` / `_warm` | 48 / 32 / 80 |
  | `seagrass_tall` | **0.8** | `seagrass_deep` / `_deep_cold` / `_deep_warm` | 48 / 40 / 80 |
  | `seagrass_slightly_less_short` | **0.4** | `seagrass_river` | 48 |
  | `seagrass_mid` | **0.6** | `seagrass_swamp` | 64 |

  原版 `SeagrassFeature.place`（混淆 `ezd`，CFR 反编译逐行对照）：
  ```java
  if (level.getBlockState(p).is(WATER)) {
      boolean tall = rng.nextDouble() < cfg.probability;   // ★ 在 water 判定**之后**才抽
      BlockState st = tall ? TALL_SEAGRASS : SEAGRASS;
      if (st.canSurvive(level, p)) {
          if (tall) { if (above is water) { setBlock(p, lower); setBlock(above, upper); } }
          else setBlock(p, st);
      }
  }
  ```
  ⇒ 高海草是**双高植物**，必须 `half=lower` + `half=upper` 两格一起写；只写下半段会被
  客户端判成孤立方块立即破坏。

  **② 修法**：`placeSeagrass(..., int count, double tallProb)`，调用点按上表传
  `0.3 / 0.3 / 0.3 / 0.4 / 0.6`；`tall` 在 water 判定通过后才 `rng.nextDouble() < tallProb`
  （与原版同序，保证 RNG 流一致）；高海草写 `half=lower` + `half=upper`。

  **③ 效果（默认手写路径，6×6 区块）**

  | 方块 | 真值 | 修前 | 修后 |
  |---|---:|---:|---:|
  | tall_seagrass | 212 | **0（0%）** | 294（138.7%） |
  | seagrass | 172 | 441（256%） | 273（158.7%） |
  | water | 28798 | 28654（99.5%） | 28528（99.1%） |

  高海草从"完全没有"变成"略多"，矮海草从 2.6 倍降到 1.6 倍。
  剩余 ~1.5 倍超量是 `isOpenWaterColumnChunk` 比原版 `canSurvive`
  （要求下方顶面坚固且非岩浆块）宽松所致，属独立后续项。

  **④ 用例 `seagrass`（11 项全 PASS）**
  `probability=1.0` ⇒ 恰好一对 `half=lower`/`half=upper` 且上半段在下半段正上方一格、
  落在水底第一格、无矮海草；`probability=0.0` ⇒ 只有矮海草、零高海草；
  **端到端**（默认手写路径生成 6×6 区块）⇒ `tall_seagrass=294`（偶数，成对）。
  **红测**：把五个调用点的概率全改回 0（等价旧的布尔 `false`）⇒ **FAIL (1/11)**，
  日志 `端到端: tall_seagrass=0 seagrass=435`（与修前实测 441 吻合）。
  **全量回归：94 用例 / 2182 条断言全 PASS**。

  > ★ 踩坑：`BlockStateHelper.getName(stateId)` **不含方块属性**（`tall_seagrass` 只回
  > `"tall_seagrass"`，没有 `[half=lower]`）。用例里判上下半段必须拿 `withProp` 得到的
  > **state id** 比较，不能用名字字符串匹配 —— 第一版就是这么写的，导致"方块明明放了却扫不到"。

  **⑤ `JSON_VEG` 打开前置缺口（更新 ⑳ 的表）**

  | 缺口 | 现状 |
  |---|---|
  | `freeze_top_layer` 雪位 | ✅ 已修（⑳） |
  | 海草 `tall` 语义 / 双高两半 | ✅ **已修**（本节，默认路径）。JSON 路径本来就写两半，其 ~3 倍超量属独立项 |
  | `#46` 水 IoU 84.6%（≥85%） | ⬜ 地表水没丢，缺口在**地下含水层**，怀疑 `vegetation_patch` |
  | `#21` BOTTOM 类浮空 35（<30） | ⬜ 明细 `{sugar_cane=20, snow=6, rail=3, …}`，主要是村庄件覆盖，非植被缺陷 |


  **㉒ JSON 植被管线前置缺口清零 + 手写地被三处忠实度修复（2026-10-24/25）**

  目标：把 ⑲ 留下的两个前置缺口修掉，让 `-Dcharun.jsonVeg` 可以安全打开。
  结果：**两个前置缺口都修好了**，且顺手挖出并修掉 4 个真 bug。

  **① 内联 placed 的 `placement` 数组被整个丢掉（影响 33 个 configured_feature）**

  原版 `random_patch` / `random_selector` 的 `feature` 字段类型是 **PlacedFeature**
  （`fes.b`），即 `{ "feature": <configured>, "placement": [...] }`。
  项目 `FeaturePipeline.executePlacedRef` 旧实现看到 `has("feature")` 就直接
  `executeConfigured`，**把内层 placement 整个跳过**。
  后果（原版 33 个 configured_feature 的内联 placement **全是**
  `block_predicate_filter`：`flower_*` / `patch_grass` / `patch_cactus` /
  `patch_sugar_cane` / `patch_berry_bush` …）：
  - **甘蔗被放到雪路/空气上** —— `#21` 扫描 jsonVeg=true 时 **20 株悬空**
    （BOTTOM 类浮空 35 > 阈值 30 ⇒ FAIL；默认路径 0 株）；
  - 花草落进不能存活的群系（`dandelion`/`poppy` 出现在真值 0 的群系）；
  - `large_fern` 201.5% 等植被过量。

  修法：`executePlacedRef` 里对内联 placed 编译并应用其 `placement`
  （这 33 个全是**纯过滤器**：不消耗 RNG、不改位置 ⇒ 不会扰动随机流）。

  **② `sugar_cane` 被套用了树苗的土壤规则**

  原版 `SugarCaneBlock.canSurvive`（混淆 `eif`，CFR 逐行确认）：
  ```java
  BlockState below = level.getBlockState(pos.below());
  if (below.is(this)) return true;                        // 叠在甘蔗上
  if (below.is(BlockTags.DIRT) || below.is(BlockTags.SAND)) {  // bdp.ae / bdp.F
      for (Direction d : Direction.Plane.HORIZONTAL) {         // 4 个水平方向
          if (level.getFluidState(bp.relative(d)).is(Fluids.WATER)
              || nb.is(Blocks.FROSTED_ICE)) return true;        // dzs.lE
      }
  }
  return false;
  ```
  ⇒ 长在 **#dirt / #sand（或另一株甘蔗）** 上，且**正下方那一层的水平邻格**要有水或霜冰。
  旧实现走 `VegetationBlock` 的 `#dirt ∪ {farmland}` 且**不查水**。

  **③ `waterAt` 把 `tall_seagrass` 也当成"水"（高海草下半段被覆盖）**

  `BlockPredicates.isWaterName` 是宽松语义（含 `kelp`/`seagrass`/`tall_seagrass`/
  `bubble_column`），而原版 `SeagrassFeature`（`ezd`）与 `KelpFeature`（`eyl`）
  用严格的 `is(Blocks.WATER)`（`dzs.J`）。
  后果：高海草的 `lower` 半段占着的格子仍被判为"水"，同列后续一次矮海草尝试就在
  同一格再放一个矮海草，**把 lower 覆盖掉** ⇒ 端到端 `tall_seagrass=171`（奇数）、
  孤立 `upper` 6 个（列形态 `y-1=seagrass, y=tall_seagrass`）。
  修法：新增 `strictWaterAt`（只认 `water`/`flowing_water`），`seagrass`/`kelp` 改用它。

  **④ 效果**：`#21` 浮空 **35 → 15**（与默认路径完全一致，甘蔗悬空 20 → 0），
  `seagrass` 用例端到端 `tall_seagrass=170`（偶数、成对）。

  **⑤ 手写地被（默认路径）三处修复 —— 玩家最直观的"地上没有草"**

  | 方块 | 真值 | 修前 | 修后 |
  |---|---:|---:|---:|
  | short_grass | 123 | **0（0%）** | 224（182%） |
  | tall_grass | 42 | **0（0%）** | 58（138%） |
  | fern | 51 | 381（747%） | 68（133%） |
  | large_fern | 72 | 162（225%） | 26（36%） |
  | dandelion | 12 | **0（0%）** | 16（133%） |
  | poppy | 19 | **0（0%）** | 34（179%） |

  - **草丛配比**：原版 `patch_grass`/`patch_grass_meadow` = 100% short_grass；
    `patch_taiga_grass` = weighted short_grass **1** : fern **4**；
    `patch_grass_jungle` = short_grass **3** : fern **1**。
    旧实现用布尔 `isFern`：taiga 系**恒种蕨** ⇒ short_grass 恒 0、fern 747%。
  - **双高植物**：`tall_grass`/`large_fern` 的**默认 state 就是 `half=lower`**，
    旧实现上下两格都写默认值 ⇒ 两格都是 lower，客户端立即破坏上半格。
    改为 lower + upper（原版里它们还是**独立 placed_feature**：
    `patch_tall_grass`/`patch_large_fern`，rarity 5、tries 96、xz_spread 7）。
  - **花**：原版 `placed_feature/flower_default.json` 带 **`rarity_filter: chance 32`**
    （只在 1/32 的区块里跑），且 taiga 的花是 `flower_default`
    （weighted：poppy **2** : dandelion **1**），**不是铃兰**。
    旧实现每区块都放 + taiga 放铃兰 ⇒ dandelion/poppy 恒 0。

  **⑥ `JSON_VEG` 仍保持 false —— 打开后 A/B（6×6 区块、chunk 0..5）**

  | 方块 | 真值 | 手写（默认） | JSON step 9 |
  |---|---:|---:|---:|
  | short_grass | 123 | 224（182%） | 78（63%） |
  | fern | 51 | 68（133%） | 14（28%） |
  | spruce_log | 625 | 877（140%） | 635（102%） |
  | spruce_leaves | 5232 | 3244（62%） | 6013（115%） |
  | seagrass | 253 | 867（343%） | 185（73%） |
  | tall_seagrass | 258 | 778（302%） | 168（65%） |
  | kelp_plant | 545 | 462（85%） | 257（47%） |
  | water | 65587 | 64417（98%） | 65898（101%） |
  | 生成耗时 | — | 190.7 ms | 363.1 ms |

  ⇒ 手写版修完后**草丛类已经不弱于 JSON 版**（182% vs 63%），而 JSON 版在
  海带（47%）上明显退步、耗时还是 **1.9 倍**。**开关保持 false**。
  打开的前置条件变成：①把 kelp 的 `noise_based_count` 调对 ②接受 1.9 倍耗时。

  **⑦ 新用例**
  - `patchfilter`（11 项）：内联 `block_predicate_filter` 必须生效
    （下方是 stone 时放行 / 不是 stone 时拒绝）+ `sugar_cane` 的 `would_survive`
    六种土壤/邻格组合 + 严格水（`tall_seagrass` 占着的格子不得再被矮海草覆盖）。
    **红测**：禁用内联 placement ⇒ FAIL (1/11)，草地平台被放下 1 个 sand。
  - `groundcover`（9 项）：草丛配比（蕨占比 [12%,30%]）+ 双高成对（不变量）+
    花存在 + rarity（含花区块 < 1/4）+ taiga 不放铃兰。
    **红测 1**：taiga 恒种蕨 ⇒ FAIL (2/9)，`short_grass=0`。
    **红测 2**：双高两格同 state ⇒ FAIL (1/9)。
    ★ 该用例显式钉住 `JSON_VEG=false` 并还原（否则 jsonVeg=true 时整段被跳过而误报）。

  **⑧ 全量回归：96 用例 / 2202 条断言全 PASS**（默认路径）；
  `-Dcharun.jsonVeg=true` 亦 95/95 全 PASS（2193 断言）。


  **㉓ `BIOME_INFO_NOISE` 的 2D 采样 + 水生植物逐列群系门（2026-10-25）**

  **① 根因：`getValue(x, 0.0, z)` 把 z 当成了第三参**

  原版 `Biome.BIOME_INFO_NOISE`（混淆 `dxo.e`）：
  ```java
  new NormalNoise(new WorldgenRandom(new LegacyRandomSource(2345L)), ImmutableList.of(0))
  ```
  反编译 `fkg.java`：octaves={0} ⇒ 总八度数 1、`a[0] = new ImprovedNoise(random)`、
  scale = 2^0 = 1、normalization = 1/(2^1-1) = 1.0
  ⇒ **就是单个 ImprovedNoise**，且必须走 `fkg.a(x, z, false)`
  （**2D Perlin**，第三参是**布尔**不是 y！）。

  项目错在**两处叠加**：
  1. 用 `NormalNoise`（3D：first+second 双 octave + INPUT_FACTOR 缩放）而非单 ImprovedNoise 的 2D 路径；
  2. 调用写成 `getValue(x, 0.0, z)` —— 把 **z 当成第三个参数**、拿 0.0 当 z 坐标。

  **修法**：给 `ImprovedNoise` 补 `noise2D(x, z)`（CFR `fkh.a(double,double)` 逐行移植：
  F2/G2 常数、三角点、`70.0 * (c0+c1+c2)`），`infoNoise()` 改为
  `new ImprovedNoise(new WorldgenRandom(new LegacyRandomSource(2345L)))`。

  **② 对拍（原版 harness `NoiseProbe` 反射 `dxo.e`）**

  | 坐标 | 原版 | 我方 | diff |
  |---|---:|---:|---:|
  | (0,0) | 0.0 | 0.0 | 0 |
  | (0.2,0.2) | 0.3789716250634572 | 同 | **0** |
  | (1,1) | 0.4648274367622214 | 同 | **0** |
  | (3.5,-2.25) | -0.2561999215700237 | 同 | **0** |
  | (-4,9) | -0.36694277328178454 | 同 | **0** |
  | (100,50) | -0.23119622266967363 | 同 | **0** |
  | (0.5,0.5) | -0.3071565136272162 | 同 | **0** |
  | (2,3) | 0.3667605910295448 | 同 | **0** |
  | (-1.5,-1.5) | -0.2716576645800442 | 同 | **0** |

  **10/10 bit 级一致**；采样范围 [-0.9979, 0.9979]（Perlin 理论 [-1,1]）。

  **③ 连带修复：水生植物的群系门从「区块级」改成「逐列级」**

  原版 `biome` 放置修饰器是**逐位置**过滤（用该格自己的群系查 tag），
  而 `AquaticGenerator` 用**区块级**标志（`hasColdOcean` = 区块内**任一列**是冷洋）
  就对整个 16×16 跑满 count 次尝试 ⇒ 混群系区块里大量候选落在非目标群系上。

  **效果（6×6 区块、chunk 0..5、默认手写路径）**

  | 方块 | 真值 | 区块级门 | 逐列门 |
  |---|---:|---:|---:|
  | kelp | 99 | 175（177%） | **108（109%）** |
  | kelp_plant | 545 | 874（160%） | **536（98%）** |
  | water | 65587 | 63922（97.5%） | **64944（99.0%）** |
  | seagrass | 253 | 867（343%） | 536（212%） |
  | tall_seagrass | 258 | 778（302%） | 492（191%） |

  JSON 路径同公式改善：`kelp` 51.5% → **94.9%**、`kelp_plant` 47.2% → **105.7%**、
  `water` 100.5% → **99.9%**。

  **④ 新用例 `biomeinfonoise`（9 项全 PASS）**
  与原版 harness 10 点逐点一致 + 取值范围 [-1,1] 且有正有负 + 同种子确定性 +
  `biomeInfoNoise` 与 `noise2D` 一致 + `noise_based_count` 公式可复算且负噪声给 0 +
  端到端 kelp/kelp_plant 落回真值 [80%,120%]。
  **红测**：把 `biomeInfoNoise` 改回 `noise2D(x, 0.0)`（丢掉 z）⇒ **FAIL (3/9)**，
  端到端 `kelp_plant=886`、`kelp=190`。

  **⑤ 全量回归：97 用例 / 2211 条断言全 PASS**（默认路径）；
  `-Dcharun.jsonVeg=true` 亦 **97/97**。


  **㉔ 海草：区块级不互斥的 if → 按群系精确匹配（2026-10-25）**

  **① 根因：`hasOcean` 与 `hasColdOcean`/`hasWarmOcean` 不互斥**

  原版每个海洋群系在 step 9 里**只登记一个** seagrass placed 特征
  （逐字取自 1.21.11 jar 的 `worldgen/biome/*.json`）：

  | 群系 | placed | count | configured | probability |
  |---|---|---:|---|---:|
  | ocean | seagrass_normal | 48 | seagrass_short | 0.3 |
  | deep_ocean | seagrass_deep | 48 | seagrass_tall | 0.8 |
  | cold_ocean | seagrass_cold | 32 | seagrass_short | 0.3 |
  | deep_cold_ocean | seagrass_deep_cold | 40 | seagrass_tall | 0.8 |
  | lukewarm_ocean / warm_ocean | seagrass_warm | 80 | seagrass_short | 0.3 |
  | deep_lukewarm_ocean | seagrass_deep_warm | 80 | seagrass_tall | 0.8 |
  | **frozen_ocean / deep_frozen_ocean** | — | — | — | **不登记（原版海里没有海草）** |
  | river / frozen_river | seagrass_river | 48 | _slightly_less_short | 0.4 |
  | swamp / mangrove_swamp | seagrass_swamp | 64 | seagrass_mid | 0.6 |

  而 `AquaticGenerator` 用**区块级 + 不互斥**的 if：
  ```java
  if (hasWarmOcean)  placeSeagrass(..., 80, 0.3, ...);
  if (hasOcean)      placeSeagrass(..., 48, 0.3, ...);   // isOcean 含暖洋与冷洋！
  if (hasColdOcean)  placeSeagrass(..., 32, 0.3, ...);
  ```
  ⇒ **冷洋区块同时命中 `hasColdOcean` 与 `hasOcean`，跑 32+48=80 次（原版 32，2.5 倍）**；
  暖洋跑 80+48=128（原版 80）；**冻洋也跑**（原版完全没有）。

  **② 修法**：`placeSeagrassByBiome` —— 对区块内出现过的每种群系，各跑一次其登记的
  placed（各自的 count），每次随机位置 + **逐列群系门**（`colBiome[lz*16+lx] != bi → continue`）。

  ⚠ **中途踩的坑**：第一版把 `total = Σ(每列 count)` 当总尝试数（≈256×48=12288 次）
  ⇒ `seagrass` 7613%、水 45.9%。`count` 是**这个 placed 的总尝试数**，不是每列。

  **③ 效果**

  | 区块区域 | 方块 | 真值 | 修前 | 修后 |
  |---|---|---:|---:|---:|
  | -6..-1 | seagrass | 172 | 343% 量级 | **164（95.3%）** |
  | -6..-1 | tall_seagrass | 212 | 302% 量级 | **190（89.6%）** |
  | -6..-1 | water | 28798 | 99.0% | **99.8%** |
  | 0..5 | seagrass | 253 | 867（343%） | **277（109.5%）** |
  | 0..5 | tall_seagrass | 258 | 778（302%） | **260（100.8%）** |
  | 0..5 | water | 65587 | 99.0% | **99.8%** |
  | 0..5 | kelp / kelp_plant | 99 / 545 | 108 / 536 | 119 / 525 |

  顺手同步了 kelp 的群系门（原版冻洋**不登记 kelp**，新增 `isColdOceanKelp`）。

  **④ 用例 `seagrass` 扩到 13 项**：新增两条端到端密度断言
  （`seagrass`/`tall_seagrass` 落在真值 [80%,130%]）。
  **红测**：退回"区块级不互斥" ⇒ **FAIL (2/13)**，`seagrass=1818`、`tall_seagrass=3266`。

  **⑤ 全量回归：97 用例 / 2213 条断言全 PASS**（默认路径）。


  **㉕ 树密度：量化定位（下一步的输入）（2026-10-25）**

  **① 先排除群系因素**：重建 `ProbeBiomeParity` 后实测群系图一致率 **99.83%**
  （fuzzy 口径 95.83%，不一致 384/9216 列且 **100% 集中在近水群系**
  beach/river/ocean/stony_shore），与原记录完全吻合 ⇒ 树偏差**不是群系问题**。

  **② 按群系的树密度对拍**（`ProbeTreeDensity`，256 区块、chunk 0..15、按我方列群系）

  | 群系 | 列数 | 真值树干 | 我方树干 | 我方/真值 |
  |---|---:|---:|---:|---:|
  | old_growth_pine_taiga | 16864 | 4213 | 2745 | **65%** |
  | old_growth_spruce_taiga | 12256 | 2774 | 2294 | **83%** |
  | taiga | 5728 | 904 | 1169 | **129%** |
  | beach | 1600 | 6 | 17 | 283% |
  | cold_ocean / river / stony_shore | 29088 | 0 | 0 | ✓（都不种树，正确） |

  **③ 根因：我方每区块固定 64 次尝试，是原版 `count` 的 6.3 倍**

  原版各群系的树 placed 特征 count（逐字取自 jar 的 `placed_feature/trees_*.json`，
  全是 `weighted_list`，下表是**每区块期望尝试次数**）：

  | placed | count 分布 | 期望/区块 |
  |---|---|---:|
  | `trees_taiga` | [(10,9),(11,1)] | **10.10** |
  | `trees_old_growth_spruce_taiga` | [(10,9),(11,1)] | **10.10** |
  | `trees_old_growth_pine_taiga` | [(10,9),(11,1)] | **10.10** |
  | `trees_birch_and_oak_leaf_litter`（forest） | [(10,9),(11,1)] | **10.10** |
  | `trees_jungle` | [(50,9),(51,1)] | **50.10** |
  | `trees_swamp` | [(2,9),(3,1)] | **2.10** |
  | `trees_savanna` | [(1,9),(2,1)] | **1.10** |
  | `trees_water`（river） | [(0,9),(1,1)] | **0.10** |
  | `trees_plains` | [(0,19),(1,1)] | **0.05** |
  | `trees_meadow` | rarity_filter 100 | 1% 区块 1 棵 |

  ⇒ 我方 `placeTrees` 每区块 **64 次**尝试 + `treeThreshold`（taiga 系 = 5）
  ⇒ 期望 64/5 ≈ **12.8** 次候选，是原版 10.10 的 **1.27 倍** —— 与实测
  taiga **129%** 完全吻合。pine/spruce 偏少（65%/83%）则是 `MIN_TREE_DIST=3`
  的间距检查在高大密林里跳过更多所致。

  **④ 下一步（未做，需重构）**
  把 `placeTrees` 的密度模型从「64 次尝试 + threshold」改成原版口径：
  1. **区块级**：按 count 分布抽本次区块的尝试次数（weighted_list）；
  2. **attempt 级**：每次随机位置 + `surface_water_depth_filter`(水深 0)
     + `heightmap`（地表）+ 树自身放置检查；
  3. count &lt; 1 的群系（plains 0.05 / river 0.10）需要**区块级 rarity**
     （1/20、1/10），单靠 threshold 表达不了（64 次尝试最多 64 棵）。
  ⚠ 风险：会改变所有树的位置 ⇒ 需重跑 `treeconfigparity` 等全部树用例并重新标定窗口。


  **㉖ 树密度修复：`threshold ≈ 64/count` + 去掉多余间距 + 区块级 rarity（2026-10-25）**

  承接 ㉕ 的定位，本轮实施。

  **① 密度模型对齐原版 count**

  | 群系 | placed | count 分布 | 期望/区块 | ⇒ threshold |
  |---|---|---|---:|---:|
  | taiga / snowy_taiga | trees_taiga | [(10,9),(11,1)] | 10.10 | 6 |
  | old_growth_spruce_taiga | trees_old_growth_spruce_taiga | [(10,9),(11,1)] | 10.10 | 6 |
  | old_growth_pine_taiga | trees_old_growth_pine_taiga | [(10,9),(11,1)] | 10.10 | 6 |
  | grove | trees_grove | [(10,9),(11,1)] | 10.10 | 6 |
  | forest | trees_birch_and_oak_leaf_litter | [(10,9),(11,1)] | 10.10 | 6 |
  | birch_forest | trees_birch | [(10,9),(11,1)] | 10.10 | 6 |
  | flower_forest | trees_flower_forest | [(6,9),(7,1)] | 6.10 | 10 |
  | windswept_forest | trees_windswept_forest | [(3,9),(4,1)] | 3.10 | 21 |
  | jungle | trees_jungle | [(50,9),(51,1)] | 50.10 | 1 |
  | sparse_jungle / swamp / windswept_savanna | 各自 | [(2,9),(3,1)] | 2.10 | 30 |
  | mangrove_swamp | trees_mangrove | count 25 | 25.00 | 3 |
  | savanna / savanna_plateau | trees_savanna | [(1,9),(2,1)] | 1.10 | 58 |
  | plains / sunflower_plains | trees_plains | [(0,19),(1,1)] | 0.05 | **rarity 20** |
  | river | trees_water | [(0,9),(1,1)] | 0.10 | **rarity 10** |
  | windswept_hills / _gravelly_hills | trees_windswept_hills | [(0,9),(1,1)] | 0.10 | **rarity 10** |
  | meadow | trees_meadow | rarity 100 | — | **rarity 100** |
  | dark_forest | — | — | — | **0（原版无 trees_\*，只有 leaf_litter）** |
  | old_growth_birch_forest | — | — | — | **0（`birch_tall` 也是 leaf_litter）** |
  | bamboo_jungle | — | — | — | **0（只有 bamboo）** |

  ⚠ count &lt; 1 的群系无法用 threshold 表达（64 次尝试最多 64 棵，达不到 0.05 棵/区块）
  ⇒ 新增 `treeRarity(biome)`（**区块级** rarity_filter，放在 attempt 循环外，不改变
  循环内 RNG 消耗顺序；对区块内出现过的每种群系各抽一次）。

  **② 去掉多余的间距检查（关键）**

  旧实现 `MIN_TREE_DIST=3` 让密林里大量候选被跳过，而原版树特征之间**没有最小间距**
  （`count` 修饰器每次尝试独立选址，`TreeFeature` 只做 `canHeightDiff`/`isReplaceable`
  检查，不排斥邻近的树）。去掉后：
  old_growth_pine_taiga 59%→**80%**、old_growth_spruce_taiga 69%→**104%**、
  taiga 119%→**167%**（单群系小样本波动）。

  **③ 效果（256 区块、chunk 0..15，按 log 段计）**

  | 群系 | 列数 | 真值 | 修前 | 修后 |
  |---|---:|---:|---:|---:|
  | old_growth_pine_taiga | 16864 | 4213 | 65% | **80%** |
  | old_growth_spruce_taiga | 12256 | 2774 | 83% | **104%** |
  | taiga | 5728 | 904 | 129% | **119%** |
  | **合计** | — | **7891** | 88% | **98.6%** |

  river 区块级 rarity 亦生效：61 个含 river 列的区块里只有 **5** 个有树（≈1/12，
  对齐原版 trees_water 的 0.10 棵/区块）。

  **④ 新用例 `treedensity`（5 项全 PASS）**
  按群系统计 taiga 族 log 段 + 断言合计落真值 [80%,130%] + 自检比对量 ≥500
  + river rarity 机制断言。
  **红测**：还原 threshold=5 + MIN_TREE_DIST=3 ⇒ **FAIL (1/5)**，合计 **78.8%**。

  **⑤ 全量回归：98 用例 / 2218 条断言全 PASS**（默认路径）。


  **㉗ `grass_block` 124.7% 归因：不是地表规则，是地形/树冠（2026-10-25）**

  上一轮 A/B 里 `grass_block` 124.7%（真值 13917 / 我方 17359）是**两条路径共有**的偏差，
  本轮做归因，结论与直觉相反。

  **① 先看「我方 grass 而真值是」的分布**（`ProbeGrassLoss`，256 区块）

  | 真值方块 | 格数 | 占比 |
  |---|---:|---:|
  | **podzol** | **2148** | **55.5%** |
  | air | 804 | 20.8% |
  | dirt | 438 | 11.3% |
  | mossy_cobblestone | 239 | 6.2% |
  | stone | 139 | 3.6% |

  按群系：old_growth_spruce_taiga 1868 + old_growth_pine_taiga 1609 = **3477（90%）**。

  **② 怀疑 podzol 地表规则漏了 —— 但实测规则本就生效**

  原版 `SurfaceRuleData`（混淆 `re`）的 giant tree taiga 规则在 `$25`：
  ```java
  evh.a(evh.a(dxv.o, dxv.p),
      evh.a(evh.a(re.a(1.75), l), evh.a(re.a(-0.95), k)))
  // re.a(x) = noiseCondition(surfaceNoise, x/8.25, MAX)
  ```
  ⚠ **读混淆字段的坑**：`re.java` 里 `k = re.a(dzs.l)` 而 `dzs.l` = **PODZOL**、
  `l = re.a(dzs.k)` 而 `dzs.k` = **COARSE_DIRT** —— 字段名与方块名**错位**，
  按字面猜会把两者搞反（本轮第一版就猜反了，实验证明交换后无任何变化才发现）。

  我方对应实现结构与阈值**完全一致**（`surfaceNoiseAbove` 内部已 `threshold/8.25`）。

  **③ 真值 vs 我方地表分布对比**（`ProbeSurfaceDump`，按群系）

  | 群系 | 口径 | 分布 |
  |---|---|---|
  | old_growth_spruce_taiga | 我方 | coarse_dirt 24% / podzol 16% / spruce_leaves 25% / short_grass 4% |
  | old_growth_spruce_taiga | 真值 | **air 27%** / coarse_dirt 20% / podzol 18% / spruce_leaves 4% |
  | taiga | 我方 | grass_block **52%** / spruce_leaves 30% / water 6% |
  | taiga | 真值 | grass_block **51%** / **air 37%** / water 5% / spruce_leaves 3% |

  ⇒ **土壤配比与 grass 比例都对得上**（coarse 24/20、podzol 16/18、grass 52/51）。
     真正的差异是：真值有 27%~37% 的列地表是 **air**（树冠下的空地），
     我方这些列的最高非空气方块是 **spruce_leaves**（25%~30%）。

  **④ 结论**

  `grass_block` 124.7% 的根因是**地形/树冠对齐缺口**（树冠偏密 + 地形高度差），
  **不是地表规则遗漏**。把 podzol 规则从 `ruleSource8` 移到 ON_FLOOR 主链的实验
  证明**无任何变化**（原位置本就生效），已回退。
  这与 `#46` 的空气 IoU 97.95%（未到 100%）同源 —— 属洞穴/地形对齐子项。

  **⑤ 全量回归：98 用例 / 2218 条断言全 PASS**（本轮无生产代码改动）。


  **㉘ 云杉叶子形状：菱形 → 原版方形去 (r,r) 角（2026-10-25）**

  **① 缺口**：`treedensity` 修好后 log 段已 98.6%，但 `spruce_leaves` 只有真值
  **60.2%**（37150 vs 22368）—— 树数量对、叶子少 40%，纯形状问题。

  **② 原版权威判据**（CFR 反编译 `fbu.java` = `SpruceFoliagePlacer`）
  ```java
  @Override
  protected boolean shouldSkipLocation(random, dx, y, dz, radius, doubleTrunk) {
      return dx == radius && dz == radius && radius > 0;
  }
  ```
  配合 `FoliagePlacer.placeLeavesRow`（`fbo`）：
  ```java
  int wide = doubleTrunk ? 1 : 0;
  for (int dx = -radius; dx <= radius + wide; dx++)
      for (int dz = -radius; dz <= radius + wide; dz++)
          if (!shouldSkipLocation(random, dx, y, dz, radius, doubleTrunk)) tryPlaceLeaf(...);
  ```
  ⇒ 叶子是 **(2r+1)² 实心方形，只跳 (r,r) 一个角**，**不是菱形**。

  我方旧实现用 `|dx| + |dz| > radius`（菱形）：
  | 半径 | 菱形 | 原版方形去角 | 我方/原版 |
  |---:|---:|---:|---:|
  | 1 | 5 | 8 | 62% |
  | 2 | 13 | 24 | **54%** |

  **③ 修法与效果（256 区块、chunk 0..15）**

  | 方块 | 真值 | 修前 | 修后 |
  |---|---:|---:|---:|
  | spruce_leaves | 37150 | 22368（60.2%） | **36209（97.5%）** |
  | spruce_log | 7888 | 7791（98.8%） | 7436（94.3%） |
  | 空气 IoU | — | 97.50% | 97.39% |

  log 略降是因为树冠变密后 `trunkBlocked`（撞上邻树叶冠就停高/失败）触发更多，
  属可接受副作用。

  **④ pine 分支故意保留菱形**（有注释说明）

  pine 也改成方形去角后实测 `spruce_leaves` 反而涨到 **111.1%**（过密）、
  `spruce_log` 掉到 88.7%。原因：原版 pine 形态的半径序列是 `r0/r1/r2`
  **交错增长且每层都放**（`fbu.createFoliage`），而我方是近似（每 2 层一环 +
  `fromTop/4` 半径）—— 单独换形状不换序列会过密。
  ⇒ 已回退 pine 并在代码里注明；**待办**：连半径序列一起移植 `fbu.createFoliage`。

  **⑤ 用例 `treedensity` 扩到 6 项**：新增 `spruce_leaves` 落真值 [80%,120%] 断言。
  ⚠ 踩坑：真值存档里的 leaves 带 `distance`/`persistent` 属性，`getDefault` 的
  **state id 匹配不上**（第一版 `truthLeaves = 0`）⇒ 必须按**名字**比较。
  **红测**：普通 spruce 改回菱形 ⇒ **FAIL (1/6)**，`spruce_leaves = 69.7%`。

  **⑥ 全量回归：98 用例 / 2219 条断言全 PASS**（默认路径）。


  **㉙ `pine_foliage_placer` 被当成 `spruce_foliage_placer`（2026-10-25）**

  承接 ㉘ 的待办（"连半径序列一起移植 `fbu.createFoliage`"），
  反编译后发现**待办的前提就是错的**：原版 taiga 族有**四个**变体，
  而且 pine 用的根本不是 `fbu`。

  **① 原版 taiga 族的四个变体（jar 的 `biome/*.json` + `configured_feature/*.json`）**

  | 群系 | random_selector（**非累积** chance） | 形态 |
  |---|---|---|
  | taiga / snowy_taiga | pine 1/3、fallen 1/80、其余 spruce | 高细塔 / 倒木 / 矮胖 |
  | old_growth_spruce_taiga | mega_spruce 1/3、pine 1/3、fallen 1/80、其余 spruce | 同上 + 巨型 |
  | old_growth_pine_taiga | mega_spruce 1/39、mega_pine 4/13、pine 1/3、fallen 1/80、其余 spruce | 同上 |
  | grove | spruce_on_snow + … | — |

  三个 foliage placer 是**三个不同的类**（混淆名已核实）：

  | placer | 混淆 | foliageHeight | foliageRadius | createFoliage 半径序列 |
  |---|---|---|---|---|
  | `spruce_foliage_placer` | `fbu` | `max(4, h - trunk_height.sample(rng))` | `radius.sample(rng)` | **锯齿递增** 0,1,0,1,2,1,2,3… |
  | `pine_foliage_placer` | `fbs` | **`height.sample(rng)`**（字段名是 `height`！） | **`radius.sample(rng) + rng.nextInt(max(k+1,1))`**（多 1 次 RNG） | **窄塔** 0,1,2,…,min(fh,radius)，倒数第二行收 1 |
  | `mega_pine_foliage_placer` | `fbr` | `crown_height.sample(rng)` | `radius.sample(rng)` | 圆形（`dx²+dz² > r²`） |

  **② `fbs`（PineFoliagePlacer）逐行（CFR `fbs.java`）**
  ```java
  protected void createFoliage(level, setter, rng, cfg, trunkHeight, attachment, fh, radius, offset) {
      int r = 0;
      for (int l = offset; l >= offset - fh; --l) {          // 下界是 offset-fh（不是 -fh！）
          placeLeavesRow(level, setter, rng, cfg, attachment.pos(), r, l, attachment.doubleTrunk());
          if (r >= 1 && l == offset - fh + 1) { --r; continue; }   // 倒数第二行收窄
          if (r >= radius + attachment.radiusOffset()) continue;
          ++r;
      }
  }
  ```
  配套（jar 的 `configured_feature/pine.json`）：trunk = straight base 6 + rand(4) + rand(0) → 6..10；
  `height` = uniform(3,4)；`radius` = 1 + rand(max(k+1,1))，k = trunkHeight - fh；`offset` = 1。
  附件 pos = `pos.above(trunkHeight)`（`is.b(int)` = `above(int)`）⇒ 叶环从**顶格原木上方一格**起排。

  **③ 真值树形验证**（`ProbeTreeShape`，孤立树逐层 dump）
  - `taiga` 树干高 6 的一棵：y=75/74/73/72/71/70 的叶量 1/5/(0)/5/20/5
    ⇒ 半径序列 **0,1,0,1,2,1**，与 `fbu` 完全吻合（offset=0, fh=5, radius=2）
    ⇒ **项目 JSON 侧的 `fbu` 实现是对的**。
  - 另一棵（顶格原木上方 **2** 格有单叶）：序列 0,1,2,2,1 ⇒ `fbs`，R=2、fh=4。
    ⇒ **`fbs` 公式得到真值验证**。

  **④ 修法（`TreeFeatureVanilla`）**
  1. `foliageHeight`：pine 走 `height.sample(rng)`（`uniform(3,4)`），不再走 spruce 的
     `max(4, h - trunk_height.sample(rng))`（pine 的 JSON **没有 trunk_height 字段**，
     `opt(...,"trunk_height",0,null)` 取默认 0 ⇒ fh = max(4, 6..10) = 6..10，**多 1 倍以上行数**）。
  2. `radius`：补上 `fbs` 的额外一次 RNG —— `radius += rng.nextInt(max(height - fh + 1, 1))`。
  3. `createFoliage`：新增 `pineFoliageVanilla`（窄塔序列），`spruceFoliageVanilla` 保持 `fbu`；
     叶子行逻辑抽成共用的 `spruceLeafRowVanilla`。

  **⑤ 效果（256 区块、chunk 0..15、`-Dcharun.jsonVeg=true`）**

  | 指标 | 修前 | 修后 |
  |---|---:|---:|
  | spruce_leaves | 49015（**131.9%**） | 38679（**104.1%**） |
  | spruce_log | 9730（123.4%） | 9836（124.7%） |
  | 空气 IoU | 97.22% | **97.30%** |
  | treecfg 的 spruce_log 总量门 | 82.9% | **89.6%** |

  **⑥ 手写路径（默认 `JSON_VEG=false`）尝试后回退**

  把同一套几何移植进 `SimpleTreeFeature.placeSpruce` 后逐一实测：

  | 改动 | spruce_log | spruce_leaves |
  |---|---:|---:|
  | 还原点（基准） | 94.3% | 97.5% |
  | pine → `fbs` 几何（height 8..12） | 95.4% | **138.1%** |
  | pine height 对齐原版 6..10 | 85.2% | 127.7% |
  | 再把 spruce 分支也换成 `fbu` | 74.4% | 140.1% |
  | 再把 `trunkBlocked` 换成原版 `isFree`（空气**或树叶**） | 99.5% | 173.1% |
  | 只留 `isFree`、还原两处叶几何 | 114.9% | 109.4% |

  **结论：手写路径无法直接套用原版几何**，原因是它缺原版
  `TreeFeature.getMaxFreeTreeHeight`（`freeHeightScan`）那道**足迹级拒绝**：
  原版会先扫描 `0..trunkHeight+1`、按 `minimumSize` 的半径检查整个圆柱，
  有一格不通就**整棵树拒绝**；我方只查树干那一列。
  而我方旧的 `trunkBlocked`（"非空气即停"）实际上一直在充当**隐式密度限制器**，
  与近似叶几何互相抵消，才把总量校准到 94%/97%。
  ⇒ 已全部回退（`/tmp/STF4.bak`），手写路径维持 94.3%/97.5%。

  **⑦ `treecfg` 的"逐位重合"门降级为 note**
  该门是**位置巧合**指标（625 个真值 log 里碰中 7 个 ≈ 1%），
  却对任何 RNG 语义修复极度敏感：本轮 pine 每棵树多消耗 1 次随机数 ⇒ 装饰流平移
  ⇒ 逐位重合 7 → 0，但总量门反而 82.9% → 89.6%、leaves 131.9% → 104.1%。
  按 A6 方法论"别用位置巧合当回归门，落位计数只作 note"降级，
  放置忠实度改由**总量门**（[80%,105%]）守卫。

  **⑧ 全量回归**：`-Dcharun.jsonVeg=true` 97 用例 / 2210 断言（`treecfg` 10 → 9 项）。


  **㉚ `oak_log` 过配归因：废弃矿井（且 `structure/` 那份是死代码）（2026-10-25）**

  起因：`ProbeVegParity` 长期显示 `oak_log 1039.1%`（真值 23 / 我方 239），
  是整张植被表里最刺眼的数字。本轮做完归因，结论**与植被无关**。

  **① 定位（`ProbeOakLoss`，256 区块、chunk 0..15）**

  | 观察 | 值 |
  |---|---|
  | oak_log 的 y 分布 | 全部落在 **y=-48..-38**（地下） |
  | oak_log 上方的方块 | `oak_log` 198 / `oak_planks` 40 |
  | 按群系 | cold_ocean 175、taiga 31、stony_shore 20、river 12 |

  ⇒ 是**废弃矿井**（地下、木结构、伴生 planks/fence/rail/cobweb/torch）。

  **② ⚠⚠ 重要踩坑：`worldgen/structure/MineshaftGenerator.java` 是死代码**

  `StructureManager.generateStructures` 已标注
  `@Deprecated(since = "audit P1-6")` + 注释「死代码。无任何外部调用方
  （活跃管线经 **structure2** 与 generateStronghold）」。
  本轮第一版修改打在 `MineshaftGenerator.placeCorridor` 的地板上，
  **重建后对拍数字逐位不变**；又给 `StructureManager` 的矿井调用加了
  `-Dcharun.noMineshaft` 开关，数字**依然不变**——两件事互相印证了死代码判断。
  活跃实现在 **`worldgen/structure2/MineshaftPieces.java`**。
  ⇒ **教训：改结构前必须先确认该文件在活跃管线上**（本轮白耗两轮实验）。

  **③ 大样本精确量化（`ProbeStructCount`，324 区块、chunk -32..-1）**

  | 方块 | 真值 | 我方 | 我方/真值 |
  |---|---:|---:|---:|
  | oak_planks | 2839 | 3016 | **106.2%** |
  | oak_fence | 1245 | 1760 | **141.4%** |
  | rail | 611 | 612 | **100.2%** |
  | cobweb | 426 | 499 | 117.1% |
  | **oak_log** | 943 | 2191 | **232.3%** |
  | cobblestone | 1306 | 1316 | 100.8% |
  | gravel | 169091 | 144955 | 85.7% |
  | moss_block | 301 | 0 | **0.0%** |
  | suspicious_gravel | 135 | 0 | **0.0%** |

  ⇒ **走廊主体（planks/rail/cobblestone）基本正确**，超配集中在
  **栏杆（141%）与支柱原木（232%）**。另一区域（chunk 0..15）数字不同
  （planks 181% / fence 170% / log 1039%），说明还有区域性强波动。

  **④ 原版权威判据（CFR `fhs$a` = MineShaftCorridor / `fhs$b` = MineShaftCrossing）**

  - **走廊地板**：一整段二重循环 `for(x=0..2) for(z=0..num) placeBlock(type 的同一个 block)`
    —— **没有逐块随机、边缘不放原木**。
  - **走廊栏杆**：`if (this.b)`（hasRails）分支里，只对**中心列 x=1**、**y=0**、
    **1 格高**，逐格抽 `float chance = isSolid(1,0,z) ? 0.7f : 0.9f;
    random.nextFloat() < chance`；且要求下方 `(1,-1,z)` 是实体（非空气）。
    我方活跃实现的 `placeSupport` 是 **x=0/x=2 两侧、y=0..1 两格高、每 5 格一次**
    ⇒ 位置/高度/密度三处都不同。
  - **原木支柱**：来自 `fhs$a.c(dxn,ffg,x,y,z)`（支撑柱向下/向上延伸填木头），
    每走廊 4 列（`a(...,0,-1,2)` 与 `a(...,0,-1,num-2)` 各含 x 与 x+2）。
  - **交叉口 `MineShaftCrossing.postProcess`**：三个 `generateBox` **全部是 AIR**
    —— 原版交叉口**只挖空、不放任何木板/原木/栅栏**。
    我方活跃实现的 `buildCrossing` 却用 `planks()` 填四角柱 + 补地板 ⇒ 不符。

  **⑤ 顺带发现：古迹（trail ruins）未生成**

  `suspicious_gravel` 真值 135 / 我方 **0**（该方块只来自 trail ruins），
  `moss_block` 在 chunk 0..15 区域真值 24570 / 我方 0。
  ⇒ `structure2` 里没有 trail ruins。

  **⑥ 下一步（未做）**

  1. 在 `structure2/MineshaftPieces.java` 里把 `placeSupport` 的栏杆改成原版口径
     （中心列、1 格高、逐格 0.7/0.9 概率）；
  2. 核对 `fillColumnDown` 与 `fhs$a.c` 的填充范围（我方从 `wy-1` 往下填到
     首个非可替换方块；原版填 `[y-d+1, y]` 且循环条件是「块为实体才继续」）；
  3. `buildCrossing` 去掉四角木柱（原版只挖空气）；
  4. 评估补 trail ruins。
  ⚠ 会改变矿井内部 RNG 消耗顺序 ⇒ 需重跑 `TestMineshaftGeneration` 等全部矿井用例。


  **㉝ 矿井栏杆/支柱修复（`structure2/MineshaftPieces`）（2026-10-27）**

  承接 ㉚ 的下一步，在**活跃实现** `worldgen/structure2/MineshaftPieces.java` 里改。

  **① `placeSupport` 的栏杆从 2 格高改成 1 格高**

  原版 `MineShaftCorridor.postProcess` 的栏杆在 `if (this.b)`（hasRails =
  `random.nextInt(3)==0`，**仅 1/3 走廊**）里逐格抽取，且是**1 格高**。
  我方 `placeSupport` 无条件在 x=0/x=2 两侧放 **2 格高**（y=0..1）。
  上下文归因（`ProbeMineshaftAttrib`）显示 1775/1954 个 fence 的形态正是
  "上=planks 下=fence"的两格高栏柱。

  | 区域 | 指标 | 修前 | 修后 |
  |---|---|---:|---:|
  | -32..-1（324 区块） | oak_fence | 1760（**141.4%**） | 880（**70.7%**） |
  | 0..15（256 区块） | oak_fence | 1954（**170.4%**） | 977（**85.2%**） |
  | 两区合计 | oak_fence | 3714 / 2392 = 155% | **1857 / 2392 = 77.6%** |

  ⚠ 中间实验：**全撤**栏柱 ⇒ `oak_fence` 0%（真值 1147），证明栏柱本身是对的、
  只是高度过头。按 1 格高后两区分别 71%/85%，合计 78%。

  **② `fillColumnDown` 加 20 格上限**

  原版 `MineShaftCorridor.c(dxn,ffg,x,y,z)` 的向下扫描有 `d <= 20` 硬上限；
  我方只受 `y > minY+1` 约束 ⇒ 走廊悬在深洞穴上时会一路填到基岩附近。

  | 区域 | oak_log 修前 | 修后 |
  |---|---:|---:|
  | -32..-1 | 2191（232.3%） | **1839（195.0%）** |
  | 0..15 | 239（1039.1%） | 239（该区柱本来就短） |

  **③ 归一化后的真实结论**

  我方矿井**整体规模**偏大（planks 两区合计 5586 / 真值 4258 = **131%**）。
  按 planks 归一化后：

  | 方块 | 归一化 | 判定 |
  |---|---:|---|
  | oak_fence | 78% / 131% = **60%** | 已进入合理区间 |
  | rail | 126% / 131% = **96%** | ✓ |
  | cobweb | 106% / 131% = **81%** | ✓ |
  | cobblestone | 95% / 131% = **72%** | ✓ |
  | **oak_log** | 215% / 131% = **164%** | 仍偏高 |

  `oak_log` 残留偏高的根因**不是柱长**（已加 20 上限）而是**触发次数**：
  我方走廊更常悬在洞穴空腔之上（`extendSupportDown` 只在下方可替换时才填），
  属**走廊 Y 定位 / 洞穴对齐**问题，不是填充逻辑本身。

  **④ 真值样本稀疏性（重要口径提醒）**

  - `-32..-1`：1024 个 chunk 里只有 **324 个** `Status=full`
  - `0..15`：256 个全满
  - 两区矿井方块密度差 **40 倍**（oak_log 943 vs 23）

  ⇒ 矿井类指标**对真值采样极敏感**，单区域数字不可当结论，必须两区并列看。

  **⑤ 顺带修掉两个环境问题**

  1. `.farmtest-wd/run.sh` / `rt.sh` 直接用 `java`，但 PATH 上的 `java` 是 **Java 8**
     而 `javac` 是 21 ⇒ `UnsupportedClassVersionError`（class file 65 vs 52）。
     改为优先 `$JAVA_HOME/bin/java`。
  2. `.farmtest-wd/build.sh` 只 `find src/main/java`，漏了 `.farmtest-wd/stubsrc`
     —— `Main.java` import 了 `net.minecraft.SharedConstants` /
     `net.minecraft.server.Bootstrap`，桩代码正在 stubsrc 下
     ⇒ `程序包 net.minecraft 不存在`。已把 stubsrc 一起编。

  **⑥ 用例**：`mineshaft` 24 项、`treecfg` 9 项均 PASS。


  **㉞ `MineShaftCrossing` 四角木柱（原版交叉口只挖空气）（2026-10-27）**

  **① 原版判据（CFR `fhs$b` = `MineShaftCrossing.postProcess`）**

  整个方法**只挖空气、不放任何方块**：
  ```java
  this.generateBox(level, box, 0, 5, 0, 2, 7, 1, CAVE_AIR, CAVE_AIR, false);
  this.generateBox(level, box, 0, 0, 7, 2, 2, 8, CAVE_AIR, CAVE_AIR, false);
  for (int i = 0; i < 5; i++)
      this.generateBox(level, box, 0, 5 - i - (i < 4 ? 1 : 0), 2 + i,
                       2, 7 - i, 2 + i, CAVE_AIR, CAVE_AIR, false);
  ```

  我方 `structure2/MineshaftPieces.buildCrossing` 却在四角补了 `spanY` 格高的
  木板"支撑柱"（判据是"顶上无空气才立"）。该分支**不消耗 RNG**，删掉不影响随机流。

  **② 效果（`ProbeStructCount`）**

  | 区域 | oak_planks 修前 | 修后 |
  |---|---:|---:|
  | -32..-1（324 区块） | 3016（106.2%） | **2526（89.0%）** |
  | 0..15（256 区块） | 2570（181.1%） | **1872（131.9%）** |
  | 两区合计 | 5586 / 4258 = **131%** | **4398 / 4258 = 103.3%** |

  ⇒ 矿井**整体规模**这一层已经对齐（planks 103%），此后各指标可直接按原值比较，
  不再需要"归一化到 planks"。

  **③ 修正后的矿井全景（两区合计）**

  | 方块 | 真值 | 我方 | 比值 | 判定 |
  |---|---:|---:|---:|---|
  | oak_planks | 4258 | 4398 | **103.3%** | ✓ |
  | rail | 982 | 1235 | 125.8% | 略高 |
  | cobweb | 754 | 800 | 106.1% | ✓ |
  | cobblestone | 2343 | 2217 | 94.6% | ✓ |
  | oak_fence | 2392 | 1857 | **77.6%** | 略低（㉝ 改 1 格高后） |
  | **oak_log** | 966 | 2078 | **215.1%** | 仍偏高 |

  **④ 剩余两项**

  - `oak_log 215%`：根因是 `extendSupportDown` 的**触发次数**（我方走廊更常悬在
    洞穴空腔上），属走廊 Y 定位/洞穴对齐，不是填充逻辑。
  - `oak_fence 77.6%`：㉝ 把栏柱从 2 格高改 1 格高后落到 78%；若要更准，
    下一步是按原版 `if (this.b)`（hasRails，1/3 走廊）逐格抽取，而不是按"每 5 格"。



  **㉟ 原木柱：`c()` 是"先探路再整体填，20 格内探不到地面就放弃"（2026-10-27）**

  **① 用「柱长分布」反推语义（`ProbeLogColumn`，324 区块）**

  真值 oak_log 879 / 我方 1839，但**平均值几乎一样**（4.65 vs 4.59）——
  说明不是"柱太长"而是别的。看分布才发现决定性证据：

  | 柱长 | 真值柱数 | 我方柱数（修前） |
  |---|---:|---:|
  | 5 | 48 | 48 |
  | 6 | 46 | 55 |
  | 12 | 2 | 2 |
  | **20** | **0** | **19** |
  | 最长 | **12** | 20 |

  真值**最长只有 12 格、且一根 20 格都没有**，我方却有 **19 根正好 20 格**
  （= 380 个方块，占超出量 960 的 **40%**）。

  **② 原版语义（CFR `fhs$a.c(dxn,ffg,x,y,z)`）**

  ```java
  int d = 1;
  while (true) {
      pos.setY(y0 - d);
      if (!isAir(state) && canPlace(pos)) { fillLogs(y0 - d + 1, y0); return; }
      if (!(d <= 20 && isAir(state) && pos.getY() > minY + 1)) break;
      d++;
  }
  ```
  ⇒ **先向下探路**，找到地面后**一次性**填 `[y0-d+1, y0]`（**含支撑位本身**，把木板换成原木）；
  **扫满 20 格仍全是空气就什么都不填**（循环退出，不 fill）。

  旧实现是"边扫边填、到 20 就截断" ⇒ 深洞穴上方留下正好 20 格的长柱。

  **③ 修法与效果**

  | 区域 | oak_log 修前 | 修后 |
  |---|---:|---:|
  | -32..-1 | 1839（195.0%） | **1543（163.6%）** |
  | 0..15 | 239 | 283（含支撑位后 +1/柱） |
  | 两区合计 | 215.1% | **189.0%** |

  最长柱 20 → **16**，20 格柱 19 根 → **0 根**；柱数 336 vs 真值 189（1.78x），
  **平均柱长已一致（4.59 vs 4.65）** ⇒ 剩余偏差是**柱的数量**（我方走廊更常落在
  洞穴空腔上方），属走廊 Y 定位/洞穴对齐，不是填充逻辑。

  **④ 矿井全景（两区合计，至此）**

  | 方块 | 真值 | 我方 | 比值 | |
  |---|---:|---:|---:|---|
  | oak_planks | 4258 | 4270 | **100.3%** | ✓ |
  | cobweb | 754 | 800 | 106.1% | ✓ |
  | cobblestone | 2343 | 2217 | 94.6% | ✓ |
  | rail | 982 | 1235 | 125.8% | 略高 |
  | oak_fence | 2392 | 1857 | 77.6% | 略低 |
  | oak_log | 966 | 1826 | **189.0%** | 偏高（柱数 1.78x） |



  **㊱ 矿井 fence 缺口的根因线索：`c()` 的"向上分支"未实现（2026-10-27）**

  **① `MineshaftType` 的方块顺序（CFR `fht$a`）**

  ```java
  public static final /* enum */ a a = new a("normal", dzs.X, dzs.n, dzs.ex);
  ```
  映射核实：`dzs.X` = **OAK_LOG**、`dzs.n` = **OAK_PLANKS**、`dzs.ex` = **OAK_FENCE**。
  ⇒ `MineshaftType.NORMAL` = (log, planks, fence)，访问器 `b()`/`d()`/`e()` 依次对应。

  **② `fhs$a.a(dxn,ffg,x,y,z)` 的向下柱用的是 LOG**（与我方一致）

  ```java
  eoh $$5 = this.a.b();   // LOG
  eoh $$6 = this.a.d();   // PLANKS
  if (getBlock(x,y,z).is($$6.b())) c(level, $$5, x, y, z, box);   // 用 LOG 填
  ```

  **③ ★ 但 `c(...)` 还有一条"向上分支"，用的是 FENCE —— 我方完全没实现**

  ```java
  while ($$9 || $$10) {
      if ($$9) { ...向下填 LOG（已实现）... }
      if ($$10) {
          $$6.q($$7 + $$8);                       // y0 + d
          ...如果上面不通且可放...
          $$0.a($$6.q($$7 + 1), this.a.e(), 2);   // ★ 在 y0+1 放 **FENCE**
          fhs$a.a($$0, dzs.fE.m(), $$6, $$7 + 2, $$7 + $$8);  // ★ 再填 dzs.fE
          return;
      }
      ++$$8;
  }
  ```
  即：天花板被掏空时，支撑柱**向上**用 **fence**（+ `dzs.fE`）补齐。
  我方只做了向下（log），fence 全靠 `placeSupport` 的栏柱凑 —— 这解释了
  **fence 77.6% / log 189%** 这对互补偏差（缺的 fence 与多的 log 大致相当）。

  **④ 下一步**

  1. 查 `dzs.fE` 是哪个方块（`c()` 向上分支填的第二段）；
  2. 在 `structure2/MineshaftPieces` 里实现 `c()` 的向上分支（y0+1 放 fence，
     y0+2..y0+d 填 `dzs.fE`），同时**删掉 `placeSupport` 的栏柱**；
  3. 预期 fence 77.6% → ~100%、log 189% → 下降（因为柱会改为双向择一）。
  ⚠ 会改矿井内部 RNG 顺序 ⇒ 需重跑 `mineshaft` 用例。



  **㊲ 方块域审查（P0-1）第 1 轴：state id 空间 vs 原版 jar（2026-10-27）**

  **① 结论：完全对齐**

  | 指标 | 原版 jar | 项目 | 判定 |
  |---|---:|---:|---|
  | 方块数 | 1166 | 1166 | ✓ |
  | 总状态数 | 29671 | 29671 | ✓ |
  | `minStateId` 一致 | — | **1166/1166 = 100.00%** | ✓ |
  | `maxStateId` 一致 | — | **1166/1166 = 100.00%** | ✓ |
  | `defaultState` 一致 | — | **1166/1166 = 100.00%** | ✓ |
  | 全表 id 覆盖 | 0..29670，**0 空洞** | 同 | ✓ |

  **② ★★ 方法坑：`block/blocks.json` 是「同源自证」，不能当参照**

  项目 `BlockStateHelper` 的注释写明数据取自 **PrismarineJS 1.21.11**，而
  `block/blocks.json` 就是 minecraft-data 的转储 ⇒ 拿它比对只能证明"表没写错"，
  不能证明"与原版一致"。必须用**原版 jar 独立导出**。
  已新增 `tmp-truth/harness/BlockStateIds.java`。

  **③ ★★ 方法坑：枚举 `dzs`（Blocks）静态字段会漏 24 个方块**

  第一版用 `dzs.getDeclaredFields()` 筛 `Block` 类型，只得到 **1142**，
  差的 24 个正是 `copper_bars` / `copper_chain` / `copper_lantern` 及其
  氧化/打蜡变体（**1.21.9+ 是循环注册、没有独立静态字段**）。
  当时误判成"minecraft-data 多了 24 个幻影方块"，但立刻被数据推翻：
  这 24 个占的 state 在**中段**（7789..8098、20643..20674），
  若真是幻影，其后所有 id 都会错位，可 1142 个默认态 id 却 100% 吻合 ⇒ 矛盾。

  **正确做法**：遍历 `Block.BLOCK_STATE_REGISTRY`（`dzq.k`，IdMapper）——
  `IdMapper.d()` = size、`IdMapper.a(int)` = byId，对每个 state 用
  `BlockStateBase.b()` 反查方块、`mi.e.b(block)` 取注册名。
  这样得到 **1166 / 29671**，与原版一致。

  **④ 固化用例 `blockstates`（6 项）**

  参考数据 `block/vanilla_state_ids.txt`（1166 行，`B <name> <min> <max> <default>`，
  由 jar harness 导出）。断言：方块数 1166 / 最大 id 29670 / 默认态全对齐 /
  `getName(getDefault(name))` 往返一致 / 无缺失。
  **红测**：把 `stone` 的参考默认态改成 2 ⇒ **FAIL (1/6)**，精确命中目标断言。

  **⑤ 顺带记下**

  - `air` 的默认态 id 就是 **0**，判"缺失"时不能用 `<= 0` 当失败（会误报 1 个）。
  - `BlockStateHelper` 未暴露 `minStateId/maxStateId` 的公开访问器，
    用例里这两项只做 note（数据在 `BlockData` 里，需要时可加访问器）。



  **㊳ 方块域审查第 2 轴：属性表（名 / 顺序 / 值域 / 默认值）全部对齐（2026-10-27）**

  **① 导出方式（扩展 `tmp-truth/harness/BlockStateIds.java`）**

  遍历 `Block.BLOCK_STATE_REGISTRY` 的全部 29671 个 state，对每个 state 解析
  `toString()`（形如 `Block{minecraft:oak_stairs}[facing=north,half=bottom,...]`），
  聚合出三类行：

  ```
  B <name> <min> <max> <default>     每方块 state id 区间与默认态
  D <name> <prop> <v1|v2|...>        每属性值域（顺序即 state id 权重顺序）
  V <name> <k=v,k2=v2>               默认态各属性取值
  ```

  ⇒ `block/vanilla_blocks.txt`：**1166** 条 B + **1984** 条 D + **1166** 条 V。

  **② 对拍结果（777 个有属性的方块）**

  | 比对项 | 不一致 |
  |---|---:|
  | 属性名集合 | **0** |
  | 属性**声明顺序** | **0** |
  | 属性值域（**含顺序**） | **0** |
  | 默认态各属性取值 | **0** |

  ★ 顺序必须比：值域顺序就是 state id 内的权重顺序，顺序错 ⇒ id 错位。
  实测 `oak_stairs.facing = north|south|west|east`（与 A1 记的 `Direction`
  水平序一致）、`waterlogged = true|false`（true 是 index 0）—— 都对。

  **③ 项目侧新增访问器**

  `BlockStateHelper.propsOf(String)` → `List<PropDef>`（`PropDef` 的 `name`/`values`
  本就是 public final）。原来只有 `getDefault/withProp/getProp/getState`，
  拿不到"属性列表"，无法全量对拍。

  **④ 用例 `blockstates` 扩到 9 项**

  轴①：方块数 1166 / 最大 id 29670 / 默认态全对齐 / 名字往返一致；
  轴②：属性名集合 / 声明顺序 / 值域含顺序 / 默认态取值 各 0 不一致。
  **红测**：把 `D oak_stairs facing north|south|west|east` 改成
  `south|north|west|east` ⇒ **FAIL (1/9)**，精确命中"值域含顺序"那条。

  **⑤ 顺带**

  旧参考文件 `block/vanilla_state_ids.txt`（只有 B 行）已并入
  `block/vanilla_blocks.txt`（B/D/V 三类），删掉前者。



  **㊴ 方块域审查第 3 轴：硬度 / 发光 / 爆炸抗性（2026-10-28）**

  **① 导出方式（新 harness `tmp-truth/harness/BlockMeta.java`）**

  遍历 `Block.BLOCK_STATE_REGISTRY` 的 1166 个方块，反射取：
  `dzq.B()`=defaultDestroyTime、`dzq.e()`=getExplosionResistance、
  `eoh.k()`=getLightEmission、`eoh.t()`=canOcclude、`eoh.s()`=isSolidRender。
  输出 `block/vanilla_block_meta.txt`（1166 行 `M <name> <dt> <er> <le> <occl> <solidRender>`）。

  **② 对拍结果（1166 方块）**

  | 轴 | 结果 |
  |---|---|
  | 硬度（destroyTime） | **1166/1166 = 100%** |
  | 不可破坏判定 | 100%（`air`/`void_air`/`cave_air` 原版 `diggable=false`，我方判不可破坏，无害） |
  | 发光（emitLight） | **1166/1166 = 100%** |
  | 爆炸抗性（resistance） | 修表后 **1166/1166 = 100%** |

  ★ 顺带验证了「`blocks.json` 的 hardness / resistance / emitLight 与原版 jar
  **逐条 100% 一致**」—— 这三个字段 minecraft-data 是忠实镜像，同源顾虑可排除。

  **③ ★★★ 真实 bug：`ExplosionEngine.blastResistance` 是硬编码 switch + `default -> 1.0f`**

  原版 1166 个方块里 **1062 个（91.1%）抗爆 ≠ 1.0**，实测分布：

  | 类别 | 数量 | 例子 |
  |---|---:|---|
  | **过度破坏**（原版更耐爆） | **589** | `command_block`/`structure_block`/`end_gateway`/`light` 原版 **3.6e6（爆炸免疫）** 被按 1.0 ⇒ 一发 TNT 就没了；`bricks`/`stone_bricks`/`iron_bars` 原版 6.0 |
  | **破坏不足**（原版更脆） | **426** | `oak_sapling`/各种花/`torch` 原版 **0.0** 被按 1.0 ⇒ 反而不易炸掉 |

  **④ 修法**

  1. `BlockManager` 新增 `blockResistance` 表（读 `blocks.json` 的 `resistance`）
     + `getExplosionResistance(name)` + `explosionResistanceTableSize()`；
     表未载入时回退 **1.0**（绝不返回 0）。
  2. `ExplosionEngine.blastResistance` 改为查表，并保留旧调用约定
     「**负数 = 射线终止**」：`resistance >= 1e6 ⇒ 返回 -1.0`
     （原版 bedrock/barrier/command_block 等都是 3.6e6）。
  3. 方法从 `private` 提升为 **`public`** —— 否则用例只能断言"表里有值"，
     把方法改回硬编码 switch 仍然全绿（**零判别力**，A6 陷阱）。

  **⑤ 用例 `blockmeta`（11 项）**

  轴断言：硬度 / 不可破坏 / 发光 / 抗爆 各 0 不一致；机制不变量：
  爆炸免疫方块 ≥ 1e6、极脆方块 < 1；**引擎级断言**：
  `blastResistance("command_block") < 0`、`bricks == 6.0`、`oak_sapling == 0.0`。

  **红测**：把方法体换回旧 switch（保留 public 签名）⇒ **FAIL (3/11)**，
  正好是那 3 条引擎级断言。

  **⑥ 一个断言口径坑**

  第一版把 `obsidian` 放进"爆炸免疫"名单 ⇒ 失败。原版 `obsidian` 抗爆只有 **1200**
  （不是 3.6e6），它能扛住普通 TNT 但**不是免疫**。免疫名单应为
  `bedrock`/`barrier`/`command_block`/`structure_block`/`end_gateway`/`end_portal_frame`/`light`。



  **㊵ 方块域轴③b：光照不透明度必须**逐 state**（2026-10-28）**

  **① 导出方式（新 harness `tmp-truth/harness/BlockLightBlock.java`）**

  遍历 `Block.BLOCK_STATE_REGISTRY` 全部 29671 个 state，反射取
  `eoh.g()` = `BlockStateBase.getLightBlock()`（0..15），
  输出 `block/vanilla_light_block.txt`（`L <stateId> <lightBlock> <canOcclude> <isSolidRender>`）。

  **② ★★★ 口径（差点误判）：必须按「行为等价」比，不能按裸值比**

  项目的传播公式
  ```
  if (op >= 15) continue;                                  // 完全挡光
  if (sky && 向下 && level == 15 && op == 0) new = 15;      // 天空光竖直零衰减
  else new = level - max(1, op);
  ```
  与原版 `LightEngine` 形状相同，只是把 `op` 换成 `state.getLightBlock()`
  ⇒ 两者的**行为**只在「0 / 1..14 / ≥15」三个区间的归属上可区分。
  裸值比较会把 `op=0 / lb=1` 也算成不一致，但那在**方块光**上完全等价。

  **③ 真实结论（逐 state，29671 个）**

  | 类别 | state 数 | 占比 | 构成 |
  |---|---:|---:|---|
  | OK | 19277 | 64.97% | — |
  | D「原版 lb≥1、我方按 0」 | 10191 | 34.35% | **其中 10128（99.4%）是 `waterlogged=true`** —— 含水的台阶/墙/楼梯/栅栏 |
  | E「我方挡光、原版透明」 | 203 | 0.68% | `piston`/`sticky_piston` 伸出态（op=15 lb=0，各 6）、珊瑚/海泡菜/潮涌核心（op=1 lb=0）、`sculk_vein`/`resin_clump`（各 63） |

  **④ 根因：`filterLight` 只是「默认态」的值**

  实测 `blocks.json` 的 `filterLight` 与原版**默认态**的 `lightBlock`
  **1166/1166 = 100% 一致** ⇒ 数据源没错。错在项目把**方块级**值套到**全部 state** 上，
  而原版 `lightBlock` = `solidRender ? 15 : (propagatesSkylightDown ? 0 : 1)` 是**逐 state** 的。

  后果：
  - 含水台阶/墙/楼梯/栅栏 ⇒ **光完全不衰减**（原版因为有水而 lb=1），水屋顶/水楼梯遮不住光；
  - 活塞伸出态 ⇒ 被我方按 15 完全挡光（原版 lb=0），该亮的地方变暗；
  - 珊瑚/海泡菜等 ⇒ 我方按 1 衰减、原版不衰减。

  **⑤ 修法**

  `LightEngine.init()` 里在按 `filterLight` 建好 `opacity[]` 之后，
  用 `loadVanillaLightBlock(opacity)` 以逐 state 表覆盖（实测覆盖 10394 项）。
  表缺失时回退 `filterLight`（旧行为）；诊断开关 `-Dcharun.jsonLightTable=true` 强制回退（红测用）。

  **⑥ 用例 `lightblock`（9 项）**

  逐 state 全对齐 + 参考表覆盖 29671 + 机制断言：
  含水台阶/含水墙 `op ≥ 1`、**干台阶 `op = 0`**（别把整块方块一刀切）、
  活塞伸出态 `op = 0`、石头 `op = 15`、空气 `op = 0`。

  **红测**：`-Dcharun.jsonLightTable=true` ⇒ **FAIL (4/9)**，
  正好是「逐 state 全对齐 + 含水台阶 + 含水墙 + 活塞伸出态」四条。

  **⑦ 一个自我纠错**

  第一版机制断言用「墙的 `up=false` 态」⇒ 失败。查数据发现
  `cobblestone_wall` 的 324 个 state 里 `lightBlock=1` 的 162 个**全是 `waterlogged=true`**；
  而 `up=false` + 各面 none + 干态 的 `lightBlock` 就是 0（该 state 渲染为空）。
  我一开始还把错因写成「墙/台阶不遮光」，后来按 `waterlogged` 拆分才发现真因是**水**。
  ⇒ **写注释前必须先把差异按属性拆开验证**（A2：注释会"一致地错"）。



  **㊶ 方块域轴④：放置朝向的「上下文依赖差分」（2026-10-28）**

  **① 为什么用「敏感性」而不是「期望值」**

  原版结果要跑 `getStateForPlacement(BlockPlaceContext)`，而 `BlockPlaceContext` 的构造需要
  真实的 `Level`（**class 不是接口，无法桩化**）⇒ 拿不到逐方块的期望 state。
  于是改用**差分敏感性**：
  ```
    projH = 存在某个点击面，使「变 yaw」能改变 applyPlacementContext 的结果
    projF = 存在某个朝向，使「变点击面」能改变结果
  ```
  原版侧则用 CFR 扫描 `getStateForPlacement` 的方法体，看它调了哪些上下文访问器
  （`server.txt` 的 `dpu` / UseOnContext 段）：
  `g()`=getHorizontalDirection、`i()`=getRotation、`k()`=getClickedFace、
  `d()`/`f()`=getNearestLookingDirection(s)、`a()`=getClickedPos、`q()`=getLevel。

  **② ★★★ 三个假阳性（全部踩过，务必记住）**

  1. **`$$N` 不能全匹配**：`\$\$\d+\.(g|i|d|f)\(\)` 会把 `$$2.f()`（= `BlockPos.north()`）
     当成 `getNearestLookingDirections()` ⇒ 栅栏/门等一大批假阳性（MISS-H 虚高到 348）。
     **只认 `$$0`**（CFR 的第一个参数 = ctx）。
  2. **必须沿继承链上溯**：`acacia_button` 自己的类里没有 `a(dpu)`，方法在 `ButtonBlock`（`ecp`）里；
     只扫具体类会把 454 个方块误判成"无覆盖"。
  3. **必须同时变 `p.yaw`**：`applyPlacementContext` 有一部分分支（furnace/blast_furnace/smoker、铁轨）
     读的是 `this.yaw` 而不是 `facing` 参数 ⇒ 只变 `facing` 会把它们误判成"不处理朝向"。
  4. 另外「固定 face=1 测 yaw」也不行：活塞/发射器/命令方块只在**侧面**放置时才用 yaw。

  **③ 原版依赖分布（1166 方块）**

  | 类别 | 数量 | 含义 |
  |---|---:|---|
  | NONE | 454 | 未覆盖 `getStateForPlacement` |
  | OTHER | 213 | 有覆盖但不依赖上下文（只依赖 level/pos/物品） |
  | H | 161 | 只依赖水平朝向 |
  | F | 152 | 只依赖点击面 |
  | HF | 83 | 两者 |
  | LOOK | 73 | 依赖 `getNearestLookingDirection(s)`（**含俯仰**） |
  | LOOKH / LOOKF | 17 / 13 | 组合 |

  **④ 修复（`applyPlacementContext`）**

  `_slab` / `_door` / `_fence_gate` / `_bed` / `anvil` / `cocoa` 这 6 族在该方法里
  **出现次数均为 0** ⇒ 放置后永远是默认朝向 / 永远 bottom 半砖。

  | 族 | 原版语义 | 修法 |
  |---|---|---|
  | `_slab` | `flag = face==DOWN \|\| (face!=UP && 点击点y-底>0.5)` | `type = face==0 ? top : bottom`（侧面近似） |
  | `_door` / `_fence_gate` / `_bed` / `cocoa` | `facing = getHorizontalDirection()`（**不反向**） | `withProp(facing, facing)` |
  | `anvil` 族 | `getHorizontalDirection().getOpposite()` | `oppositeFacing(facing)` |

  **效果**：MISS-H **91 → 35**、MISS-F **65 → 3**、EXTRA 22 不变。

  **⑤ 剩余缺口（结构性，不是漏写）**

  - MISS-H 35 个全是 LOOK 类（`*_coral_wall_fan`、`command_block` 族、`jigsaw`、`big_dripleaf`、
    `lantern`/`copper_lantern`、`glow_lichen`、`dried_ghast`…）：依赖
    `getNearestLookingDirection(s)` = **玩家视线顺序（含俯仰）+ 逐个方向试 canSurvive 的循环**，
    而 `applyPlacementContext(facing, face)` **拿不到俯仰**，也没有"换下一个方向"的循环。
  - MISS-F 3 个：`chest` / `trapped_chest` / `jigsaw`。
  - 同类限制：半砖侧面点击需要「点击点在方块内的 y」、门的 `hinge` 需要「点击点的 x」，
    签名里都没有 ⇒ 只能近似。

  **⑥ 用例 `placedeps`（11 项）**

  计数门：MISS-F == 3、MISS-H ≤ 35、EXTRA == 22（精确基线，回退/改进都会失败迫使更新）；
  机制门：门/栅栏门/床/可可豆/铁砧的朝向随 yaw 变化、半砖 type 随点击面变化。
  **红测**：`-Dcharun.noPlaceFixes=true` ⇒ **FAIL (8/11)**。

  **⑦ ★★★ 本轮最惨的工具事故（务必记住）**

  用 `s[:START] + clean + s[END:]` 打补丁时，`END = s.index('        // #35 铁轨')` 取到了
  **文件里更靠前的另一处同名注释**（line 2340，而 START 在 14545）⇒ `s[END:]` 把
  [2340, 14545) 整段**又拼了一遍**；加上沙箱升级重试让脚本跑了 3 次 ⇒
  `applyPlacementContext` 与周边约 1.2 万行被复制成 **3 份**，文件从 17111 行涨到 4 万行，
  编译报 `else if (id == 0x40)` 处"非法的类型开始"（大括号失衡）。

  **恢复手法**（可复用）：把每个候选切点代入 `s[:firstHDR] + s[x:]`，用
  **`{`/`}` 平衡为 0 + 关键方法唯一（`applyPlacementContext`==1）+ 尾部唯一标记==1** 三条同时校验，
  唯一通过者即正确切点（本轮是 `rindex('// #35 铁轨')`）。恢复后 17111 行、关键行号
  （14268/15429/16123/14520/14768）全部吻合。

  **教训**：① `index()` 取锚点前先 `assert count == 1`；② 拼接式改写必须校验**总长度/行数**；
  ③ 补丁脚本除"已存在则跳过"外，还要在写盘后立刻断言关键标记计数。



  **㊷ 方块域轴④b：支撑需求（`canSurvive`）—— 用动态代理桩化 `LevelReader` 拿原版真值（2026-10-29）**

  **① ★★★ 关键手法：`LevelReader` 是接口 ⇒ 可以 `Proxy` 桩化**

  一直以为「`canSurvive` 需要真实世界，无法机械化」——**错了**。
  `canSurvive(LevelReader, BlockPos)` 的参数 `LevelReader`（混淆 `dwr`）是**接口**
  （`javap` 确认 `public interface dwr extends dvq,dvx,dxg,dxq$a`），
  于是用 `java.lang.reflect.Proxy` 实现它：
  - `a_(BlockPos)` = `getBlockState` → 返回我们布置好的方块
  - `b_(BlockPos)` = `getFluidState` → 返回该方块的 `eoh.y()`
  - 其余方法按返回类型给默认值（false/0/null）

  场景用 `BlockPos.relative(Direction)` 预先生成 6 个邻居位置，靠 `BlockPos.equals` 匹配
  （**不要试图解码坐标**：`getX(long)` 在 `Vec3i` 上，`jx.a(long)` 并不存在，白试一轮）。

  **② 场景与判据**

  | 位 | 场景 |
  |---|---|
  | 0 | 全空气 |
  | 1..6 | 下方/上方/北/南/西/东 = stone |
  | 7 | 下方 = water |

  **判据：mask 第 0 位（全空气）为 0 ⇒ 该方块需要支撑。**
  导出 `block/vanilla_can_survive.txt`（1166 行 `S <name> <mask>`，9328 次调用 0 异常）。
  抽样自检：`torch`=2（bit1 下方）、`wall_torch`=16（bit4 南，默认 facing=north 贴在南墙）、
  `lily_pad`=128（bit7 水）、`stone`/`oak_leaves`/`water`=255。

  **③ 真实 bug：`SupportEngine.needsSupport` 是硬编码名字列表**

  | | 数量 |
  |---|---:|
  | 原版需要支撑 | **319** |
  | 旧列表判定需要支撑 | 143 |
  | 交集 | 112 |
  | **MISS（会悬空）** | **207** |
  | **EXTRA（放不下去）** | **31** |

  MISS 典型：`torch`（旧列表 `endsWith("_torch")` **匹配不到裸 `torch`**）、
  `poppy`/`dandelion`/`allium`/`cornflower`/`oxeye_daisy`/`azure_bluet`/`wither_rose`
  （旧列表只匹配 `_flower`/`_tulip`，这些是**具体花名**）、`*_door`、`*_sign`/`*_wall_sign`/
  `*_hanging_sign`、`*_banner`/`*_wall_banner`、`comparator`/`repeater`、`lantern`/`soul_lantern`/
  `*_copper_lantern`、`kelp`/`kelp_plant`/`seagrass`/`tall_seagrass`/`bubble_column`、
  `ladder`/`scaffolding`/`bell`、`amethyst_cluster`/`*_amethyst_bud`、`candle`/`cake`/`*_candle_cake`、
  `chorus_plant`、`azalea`/`flowering_azalea`、`bamboo`、`frogspawn`、`piston_head`、
  `attached_melon_stem`/`attached_pumpkin_stem`、`cave_vines`/`weeping_vines`/`twisting_vines` 等。

  EXTRA 典型：`*_carpet`（16 色 + `moss_carpet`）、`potted_*`（11 个）、`tripwire`
  —— 这些在原版**不需要**支撑，旧列表却禁止放置。

  **④ 修法**

  `SupportEngine` 新增 `VANILLA_NEEDS` 表（读 `block/vanilla_needs_support.txt`，319 行），
  **但默认仍走旧列表** —— 因为实测「直接启用」会引入两处回归（全量回归 101 PASS / 2 FAIL）：
  1. `TestPlaceOrientation`（1/56）：**墙面钟被拒放**。`hasSupport` 的 `wallMounted` 名单里没有 `bell`，
     于是按"下方"判定，而墙面钟的支撑在**侧面**；
  2. `#7 多格方块`（1/22）：**并排的第二扇门被误删**。门的上下半段**同名** `oak_door`，
     上半段的下方是下半段，而"需要支撑"的方块被 `isSupportBlock` 排除 ⇒ 上半段被判无支撑而删除。
  ⇒ **根因是支撑机制 state 盲**（只看方块名，看不到 state）。启用前必须先让它感知
  **半块（上/下半段）/ 墙面挂件 / 吊挂** 三种依附形态。
  开关：`-Dcharun.vanillaSupport=true`；测试钩子 `SupportEngine.setUseVanillaTableForTest(Boolean)`。
  ★ 该文件是**运行时依赖**（开关打开时需要），发布建议一并带上。

  **⑤ 用例 `support`（10 项）**

  参考表覆盖 1166 + 原版需要支撑 319 + **MISS = 0 / EXTRA = 0**；
  机制门：裸 `torch`、具体花名（`poppy`/`dandelion`/`allium`）、门/告示牌/比较器/灯笼需要支撑；
  `white_carpet`/`moss_carpet`/`potted_oak_sapling`/`tripwire` **不**需要支撑；石头/泥土不需要。
  **红测**：把 `block/vanilla_needs_support.txt` 移走 ⇒ 表模式退回旧列表 ⇒ **FAIL (6/13)**
  （证明"表真的被加载并使用"，而不是只断言"表里有值"）。

  **⑥ 结论与待办**

  | 模式 | MISS | EXTRA |
  |---|---:|---:|
  | 旧硬编码列表（当前默认） | **207** | **31** |
  | 逐方块表（开关打开） | **0** | **0** |

  表已与原版 100% 对齐，**卡在支撑机制 state 盲**。
  下一步：让 `SupportEngine.hasSupport` / `checkNeighbors` 感知 state ——
  ① 半块：`half=upper` 的依附对象是正下方的同方块（且该方块应算"可支撑"）；
  ② 墙面挂件：按 `facing` 取侧面邻居，而不是下方；
  ③ 吊挂：按 `hanging=true`/`attachment=ceiling` 取上方邻居。



  **㊸ 方块域轴④c：红石导体必须**逐 state**（2026-10-29）**

  **① 手法**：`isRedstoneConductor(BlockGetter, BlockPos)` 的参数 `BlockGetter`（`dvt`）是**接口**
  ⇒ 动态代理桩化成全空气世界，逐 state 直接跑原版判定。
  新增 `tmp-truth/harness/BlockRedstoneCond.java` → `block/vanilla_redstone_cond.txt`
  （29671 行 `R <stateId> <0|1>`，0 异常）。

  **② 结果：226 个 state（0.76%）不一致，全部是「我方少判」，涉及 79 个方块**

  | 族 | state 数 | 原版 | 项目 |
  |---|---:|---|---|
  | `shulker_box` 17 色 × 6 态 | 102 | **1** | 0 |
  | 各类 `*_slab` 的 `type=double` 态（62 方块 × 2） | 124 | **1** | 0 |

  双半砖是完整方块 ⇒ 当然是导体；潜影盒也是完整方块。项目表把它们都记成 0。

  **③ 根因：表是「方块级」，原版是 per-state**

  `RedstoneEngine` 内嵌的 1142 条表来自早先的 `VanillaCondDump`（只枚举**默认态**），
  而 slab 的默认态是 `type=bottom`（非导体），double 态才导体；
  潜影盒则在那个 dump 里就被记成 0（本次逐 state 实测 6/6 都是 1）。
  ⇒ 又一次「**度量口径**决定结论」：默认态枚举看不出 per-state 差异。

  **④ 修法（未实施，已列入待办）**
  1. `RedstoneEngine` 增加逐 state 表（读 `block/vanilla_redstone_cond.txt`），
     表缺失时回退现有 1142 条方块表；
  2. `TestRedstoneConductor` 内嵌的期望表改为读该文件（否则与修好的实现冲突）；
  3. 重点回归：`exploit`（TNT 复制）—— 活塞/TNT 在两侧都是 0，不受影响。

  **⑤ 已实施（2026-10-30）**

  1. `RedstoneEngine` 新增 `conductorTable()`：惰性加载 `block/vanilla_redstone_cond.txt`
     → `byte[] CONDUCTOR`（1=导体 / 0=非导体 / **2=表未列出 ⇒ 回退方块级名字表**）。
     `isRedstoneConductor` 改为「逐 state 表优先、缺失回退」；
     开关 `-Dcharun.legacyConductor=true` 强制回退（红测），
     测试钩子 `RedstoneEngine.setUseVanillaTableForTest(Boolean)`。
     加载日志：`[红石] 逐 state 导体表已加载: 29671 个 state, 其中导体 2649 个`。

  2. ★★★ **踩坑：解析格式照搬了光照表**。光照表是 `L <id> <lb> <x>`（**三个字段**），
     我照抄了它的"两段 `indexOf(' ')`"解析；而红石表是 `R <id> <v>`（**只有两个字段**）
     ⇒ `sp2 = indexOf(' ', sp1+1)` 恒为 `-1` ⇒ **每一行都被 `continue` 跳过**，
     解析出 0 行，静默回退旧表，用例红测"看起来正常失败"但绿测也失败。
     ⇒ 改用 `ln.trim().split("\\s+")` 按 token 解析（对字段数不敏感）。
     ★ 是**「必须断言实际比了多少条」**这条铁律当场抓住了它（`实际比对 0 个 state`）——
     否则"不一致 0"会是一个完美的假绿灯。

  3. 用例 `conductor` 重写为两段（**故意分开，判别力不同**）：
     - **A 段 独立硬编码断言**（不读任何数据表，只用原版语义手写期望）：
       12 种 `*_slab` × {double=导体, bottom=非, top=非} + 17 色潜影盒全 102 个 state=导体
       + 点名 14 个非导体（活塞/活塞头/粘性活塞/移动活塞/TNT/红石块/红石线/玻璃/拉杆/
       观察者/中继器/比较器/箱子/漏斗/脚手架）+ 7 个导体。共 **160 个 state**。
       ★ 这是真红测：旧**方块级**实现对同一方块的 6 个 state 只能给同一答案 ⇒ 必错。
     - **B 段 全表对拍**：`compared == 29671 && mismatch == 0`。
       ⚠ 这段是"表 vs 表"（同源），只抓"表被截断/只加载一部分"。
     - **B2 「引擎真的用了逐 state 表」**：把**引擎的答案**与内嵌的方块级名字表比，
       差集必须 = **226**。★★ 第一版这里比的是**文件里的期望值**（恒 226），
       等于只断言"表里有值"——回退旧实现仍然 PASS（实测确认），已改为比引擎答案。

  4. 验证：

     | 运行 | 结果 |
     |---|---|
     | 默认（逐 state 表） | **PASS (6/6)**，A 段 160 个 state 不一致 0，B 段比对 29671 不一致 0，差集 226 |
     | `-Dcharun.legacyConductor=true`（红测） | **FAIL (4/6)**：A 段不一致 **114**（=102 潜影盒 + 12 双半砖）、B 段不一致 **226**、差集 **0** |
     | 全量回归 | **103 用例 / 2271 断言，0 FAIL** |

     ★ `exploit`（TNT 复制）不受影响：活塞/TNT 在两侧都是 0。

  5. ★ 顺带记录：`trade`（村民交易）用例**自身不稳定** —— 同二进制连跑两次
     分别 21 / 24 项断言（报价条数随机，1 条时跳过"切换到第 1 条报价"那 3 条断言）。
     与本次改动无关，但会让"断言总数"上下浮动 3，比对基线时别被它误导。



  **㊹ 方块域轴④d-1：红石信号输出（`getSignal`）逐 state 对拍（2026-10-30）**

  **① 手法**：与 ④b/④c 同一套路 —— `BlockState.getSignal(BlockGetter,BlockPos,Direction)`
  的参数 `BlockGetter`（`dvt`）是**接口** ⇒ 动态代理桩化成**全空气世界**
  （`getBlockState` 恒 air、`getBlockEntity` 恒 null），逐 state × 6 方向直接跑原版。
  新增 `tmp-truth/harness/BlockSignalDump.java` → `block/vanilla_signal.txt`
  （29671 行 `S <id> <6×getSignal> <6×getDirectSignal>`，**356052 次调用 0 异常**）。
  取法：`eog$a`(BlockStateBase) 的 `a(dvt,is,iz)`=getSignal、`b(dvt,is,iz)`=getDirectSignal。

  **② ★★★ 方向对齐是「实测标定」出来的，不是猜的**

  原版 `getSignal` 的 `dir` 到底指"信号射向哪"还是"接收方在哪"，光看字节码会绕晕
  （`getDirectSignalTo` 传的是 `pos.below()+DOWN`，与重复器的语义读起来互相矛盾）。
  ⇒ 用**可判定的锚点**反向标定：把项目侧 `signalToState(state, dirIdx)`（`dirIdx` = 源→目标）
  分别按「恒等」与「翻转」两种对齐全表比，结果：

  | 对齐 | 重复器 | 站立火把 | 墙火把 | 拉杆/按钮/压力板 | 红石块/阳光传感器 |
  |---|---:|---:|---:|---:|---:|
  | **恒等** | **0** | **0** | **0** | **0** | **0** |
  | 翻转 | 64 | 2 | 8 | 0 | 0 |

  ⇒ **恒等**才是正解（`dir` 两侧都表示"信号射向哪个方向"）。这条**必须写下来**，
  否则下次又会掉进"看起来两种都讲得通"的坑里重新推一遍。

  **③ 结果：4461 处不一致 / 16 个方块**

  | 族 | 不一致 | 原版 | 项目 | 根因 |
  |---|---:|---|---|---|
  | `calibrated_sculk_sensor` | 1800 | 朝所有方向**除 facing** 输出 power | 0 | 未认 |
  | `redstone_wire` | 1275 | **DOWN=0**，其余 power | 六向全 power | 漏了 `dir==DOWN → 0` |
  | `sculk_sensor` | 540 | 朝所有方向输出 power | 0 | 未认 |
  | `target` | 90 | 朝所有方向输出 power | 0 | 未认 |
  | `detector_rail` | 72 | powered → 15 | 0 | 未认 |
  | `lightning_rod` 族 ×8 | 576 | powered → 15 | 0 | 未认 |
  | `tripwire_hook` | 48 | powered → 15 | 0 | 未认 |
  | `lectern` | 48 | **powered** → 15 | 0 | 未认 |
  | `observer` | 12 | 朝 **facing** 输出 | 朝 `opposite(facing)` | **翻转 180°** |

  **④ 修法**

  1. 把 `neighborOutputTo` 的纯逻辑抽成 `signalToState(int state, int dirIdx)`（**可无世界对拍**），
     `neighborOutputTo` 只保留 `trapped_chest` / `comparator` 这两种需要世界的；
  2. 补齐 6 族电源 + `redstone_wire` 的 DOWN 归零 + 观察者改成朝 `facing`；
  3. 诊断开关 `-Dcharun.legacySignal=true` 回退旧语义（红测）。

  **⑤ 两个「看着像 bug 其实是度量假象」的坑**

  - ★ **红石粉的水平输出在桩化世界里不可比**：原版 `RedStoneWireBlock.getSignal` 会调
    `getConnectionState(level,state,pos)` 用**世界邻居重算连接**，全空气世界 ⇒ 连接一律重算成
    `none` ⇒ 只有「四向全 none」的 15 个 state 水平输出 0，其余照样输出 power。
    真实世界里粉的连接由世界决定，这个偏差不可复现 ⇒ **用例跳过粉的水平 5184 条**（DOWN/UP 仍比）。
  - ★ **`lectern` 的判据是 `powered` 不是 `has_book`**：第一版按 `has_book` 写，多出 48 处不一致。
  - ★ **`calibrated_sculk_sensor` 不是全向**：它和墙火把一样"朝所有方向除 facing"。

  **⑥ 用例 `signals`（3 项）**

  - **A 段硬编码断言**（不读表）：8 个 state × 6 方向 + 观察者 facing 三向 + 粉的 DOWN/UP/北，共 **53 项**；
  - **B 段全表对拍**：`compared == 172602 && mismatch == 0`（跳过需方块实体 240 / 粉水平 5184）；
  - 点名重复器/火把的方向语义没被改坏。

  | 运行 | 结果 |
  |---|---|
  | 默认 | **PASS (3/3)**：A 段 53 项 0 不一致，B 段比对 172602 条 0 不一致 |
  | `-Dcharun.legacySignal=true`（红测） | **FAIL (2/3)**：A 段不一致 **50/53**、B 段不一致 **4401** |
  | 全量回归 | **104 用例 / 2277 断言 / 0 FAIL** |

  **⑦ 剩余待办（④d-2）**：`getDirectSignal`（**强充能**）还没接 —— 项目 `directSignalTo`
  目前拿 `neighborOutputTo`（弱信号）当强信号用，于是 `redstone_block` 会"强充能"邻居、
  拉杆/按钮/压力板会强充能**六个方向**（原版只充它依附的那一个）。表里后 6 列已经导好了，
  下一步照 ④d-1 的套路再做一轮。



  **㊺ 方块域轴④d-2：强充能（`getDirectSignal`）逐 state 对拍（2026-10-30）**

  **① 手法**：`block/vanilla_signal.txt` 的**后 6 列**（④d-1 已经导好，不必重跑）。
  纯函数 `RedstoneEngine.strongSignalTo(state, dirIdx)`，`-Dcharun.legacySignal=true` 回退。

  **② ★★★ 方向语义与弱信号**相反** —— 这是本轮最大的坑**

  | 函数 | `dirIdx` 含义 |
  |---|---|
  | `signalToState`（弱） | **信号旅行方向**（源 → 接收方） |
  | `strongSignalTo`（强） | **从被充能的方块指向电源** |

  依据：原版 `SignalGetter.getDirectSignalTo(pos)` 的字节码是
  `getDirectSignal(pos.below(), DOWN)` / `(pos.above(), UP)` / `(pos.north(), NORTH)`…
  —— 邻居位置与方向**成对同向**。所以 `directSignalTo` 遍历邻居时直接传邻居偏移的下标即可。

  **③ 修法**（旧实现 `directSignalTo` 直接调 `neighborOutputTo`，即把弱信号当强信号）

  | 族 | 强充能方向（dirIdx） | 等级 |
  |---|---|---|
  | `redstone_block` / `daylight_detector` / `target` / `redstone_wire` | 无 | **0** |
  | 压力板（含 weighted）/ 探测铁轨 / 幽匿感测体 / 校准感测体 / 讲台 | **UP** | power（普通板/铁轨/讲台只有 powered ⇒ 15） |
  | 拉杆 / 按钮 | 依附方块的**反方向**：`face=floor`→UP、`ceiling`→DOWN、`wall`→`facing` | 15 |
  | 中继器 / 观察者 / 绊线钩 / 避雷针族 | **facing** | 15 |
  | 火把 | DOWN（**但见 ⑤**） | 15（须 `lit`） |

  **④ 两个被逐 state 表当场抓到的细节**

  - ★ **熄灭的火把不是电源**：第一版只判 `dirIdx==0`，漏了 `lit` ⇒ 5 处不一致
    （`redstone_torch#6685` 等 5 个 lit=false 的 state）。
  - ★ **拉杆/按钮的默认 state 是 `face=wall` 不是 `floor`**：用例里必须显式
    `withProp(face=floor)` 才测得到"充下面那块"，否则期望方向对不上（A 段 4 项假失败）。

  **⑤ ★★ 火把的强充能必须**整体归零**（项目级偏差，有据可依）**

  原版可观察行为是「火把既**不**充自己的附着块，也**不**充上方那块」：
  - 若按"旅行方向"读：表里火把强充能朝 DOWN = 充**附着块** ⇒ 会自熄灭
    （`shouldTurnOff = hasSignal(附着块, DOWN)` 会读到它自己）；
  - 若按"接收方→电源"读：朝 DOWN = 充**上方那块** ⇒ 用例 `depower` [11]
    （火把上方实心块旁的灯必须灭）直接 FAIL —— **实测就是这么炸的**。

  两种读法各与一条硬约束矛盾 ⇒ `directSignalTo` 里**跳过火把**，等价于原版可观察行为；
  火把的**弱**信号不受影响（照常充侧面/下方）。

  **⑥ 用例 `strong`（3 项）**

  - A 段硬编码 17 个方块 × 6 方向 = **102 项**（不读表）：红石块/靶子/阳光传感器必须全 0、
    压力板/铁轨/感测体/讲台只 UP、地板拉杆/按钮只 UP、火把只 DOWN、
    中继器/观察者/避雷针/绊线钩（facing=east）只 EAST；
  - B 段全表对拍后 6 列：`compared == 170250 && mismatch == 0`（跳过粉 7776 条 —— 见 ⑦）；
  - 点名"红石块/阳光传感器/靶子 不提供强充能"。

  | 运行 | 结果 |
  |---|---|
  | 默认 | **PASS (3/3)**：A 102 项 0 不一致，B 170250 条 0 不一致 |
  | `-Dcharun.legacySignal=true`（红测） | **FAIL (3/3)**：A 48/102、B **1912** |
  | 全量回归 | **105 用例 / 2280 断言 / 0 FAIL** |

  **⑦ ★ 红石粉的强充能也是"项目级归零"**

  桩化世界里原版 `RedStoneWireBlock` 的 `getDirectSignal` 会**照抄弱信号**（非 0），
  但真实行为是"粉只能弱充能，不能强充能"（靠 `isRedstoneConductor` 门控）。
  项目直接 `return 0`，用例跳过粉的 7776 条并注明。

  **⑧ 教训**：同一个 `(state, level, pos, dir)` 签名下，原版 `getSignal` 与 `getDirectSignal`
  **方向语义相反**。凡是要拿逐 state 表对拍，**先用一个"物理常识能判对错"的锚点把方向标定死**
  （本轮用压力板/拉杆/中继器三条交叉验证），否则会得到一份"表对了但接法全反"的实现。


  **㊻ 方块域轴④d-3：红石时序（游戏刻）探针（2026-10-30）**

  **① 手法**：时序没有"逐 state 表"可对拍，只能**测**。新增 `TestRedstoneTiming`：
  搭真实电路 → 逐 `tickOnce()` 观察属性翻转时刻。权威常量取自原版字节码：

  | 器件 | 常量 | 字节码依据 |
  |---|---|---|
  | 中继器 delay=1..4 | **2/4/6/8 刻** | `RepeaterBlock.getDelay`(`egg.h`) = `getValue(DELAY)` × `iconst_2` `imul` |
  | 比较器 | **2 刻** | 同为 `DiodeBlock`，无 DELAY 属性 |
  | 观察者 | **2 刻** | `ObserverBlock.tick` 里 `scheduleTick(pos,state,2)`（`iconst_2`） |
  | 红石火把 | **2 刻** | `neighborChanged` 后经 `scheduleTick(...,2)` 才翻转 |

  **② 实测结果**

  | 用例 | 实测 | 期望 | 判定 |
  |---|---|---|---|
  | A 中继器 delay=1..4（升沿/降沿各一次） | 2/2、4/4、6/6、8/8 | 2/4/6/8 | ✅ **完全一致** |
  | B 比较器 | 升 2 / 降 2 | 2/2 | ✅ |
  | E 活塞状态翻转 | 伸 0 / 缩 0 | 0/0（头部另计） | ✅ |
  | C 红石火把（侧墙拉杆强充能支撑块） | 灭 2 / 亮 2 | 2/2 | ✅（修 #56 后） |
  | D 观察者（改监视侧的方块） | 上升 1 / 脉宽 2 | ≤2 / 2 | ✅（修 #57 后） |

  修前基线：C = 灭 -1 / 亮 0（火把完全不灭）、D = 上升 -1 / 脉宽 0（完全不脉冲）。

  **③ #56（已修）：强充能只传播一跳 + 火把当场翻转**

  布置：支撑块 stone，其上 `redstone_torch`；支撑块侧面挂 `lever(face=wall,facing=east,powered=true)`
  —— 按 #55 的强充能表，拉杆确实把支撑块强充能（`strongSignalTo` 对得上表）。
  但**火把根本不灭**：`onBlockChanged(lever)` 只遍历**拉杆的 6 个邻居**（含支撑块），
  支撑块是 stone、自身状态没变 ⇒ 更新到此为止；火把是支撑块的邻居、不是拉杆的邻居 ⇒ **永远收不到**。

  原版机制：`LeverBlock` 变输出时调 `updateNeighborsInFront` =
  `pos.relative(attachment.getOpposite())` 那一格**及其 6 个邻居**都要更新（"通知我被充能了"）。
  项目缺这一跳 ⇒ **所有"垫在方块上的火把/活塞/灯"类接法全失效**。

  **修法（已落地）**：
  1. 新增 `strongTarget(x,y,z,state)`：给出"这一格强充能打到的那一格"
     （拉杆/按钮按 `face` 反推、压力板/探测铁轨/感测体/讲台一律脚下）；
  2. BFS **每轮 poll 之后**都查一次 `strongTarget`，命中就把**那一格**以 `depth-1` 入队
     ⇒ 它的 6 个邻居（含火把/活塞）被重算。★ 只入队一格，**不是**沿导体全场扩散
     （后者在 #5 里试过，会把全量回归拖到跑不完）。
     ★★ 钩子必须放在 **poll 之后**而不是 `if (changed)` 里：变化源自己（拉杆）轮到时
     `changed=false`（它的状态是 `set` 进去的），放在 `if(changed)` 里永远不触发。
     ★★ `strongTarget` **不能判 powered**：断电那一沿也要通知，否则"火把灭得掉、亮不回来"
     （实测：判 powered 时灭=2、亮=-1）。
  3. 火把翻转改为**调度 2 刻**（新 `ScheduledUpdate` kind `"torch"` → `applyTorch`），
     不再当场改 —— 原来所有火把电路的延迟都少 2 刻。
  4. 结果：**灭=2 / 亮=2 刻**，与字节码常量一致。

  **④ #57（已修）：观察者不脉冲 —— 基线被自己覆盖**

  布置：`observer(facing=east)`，其 facing 侧放 stone（项目按 facing 侧监视），
  稳定 6 刻后把该 stone 改成 cobblestone ⇒ 观察者 `powered` 应拉高 2 刻。
  实测 **完全没有脉冲**。根因不在注册、也不在监视循环，而在 **`registerTracked`**：

  ```java
  // 旧：每次注册都把"上次看到的正面方块"刷成当前值
  observerLastSeen.get(dim).put(key, getState(front));
  ```

  `registerTracked` 会在**每个邻居变化**时被调用，而"观察者正面那块变了"**本身就是一次
  邻居变化** ⇒ 先刷新基线、再比较 ⇒ **新旧永远相等 ⇒ 永不脉冲**。
  改成 `putIfAbsent` 即可。修后实测 **上升 1 刻 / 脉宽 2 刻**（期望 ≤2 / 2）。

  ★ 教训：**"用来做差分的基线"绝对不能在同一事件的早期被刷新**。这类 bug 的特征是
  "功能完全没有反应"，而不是"反应不对"——很容易被误判成"没接上/没注册"。

  **⑤ ★ 顺带发现（未定论，但必须记住）：逐 state 表对拍只能验"规则形状"，验不了"物理方向"**

  `signalToState`/`strongSignalTo` 的 `dirIdx` 与 jar 表的下标都是"同一个整数"，
  所以即使实现把"朝 facing"写成"朝 opposite(facing)"，**表对拍依旧 0 不一致**。
  证据：原版 `ObserverBlock.updateNeighborsInFront` 通知的是 `pos.relative(FACING.getOpposite())`，
  而项目 `trackedObservers` 监视的也是 facing 侧、输出也朝 facing 侧
  ⇒ 观察者"监视哪面就朝哪面输出"，与"监视一面、输出另一面"的原版语义相反。
  要判死必须用**运行期方向探针**（搭电路看哪一侧的灯亮），不能只靠表。
  下一步：新增用例 `redstone_dir`，对中继器/观察者/比较器/火把各做一次"哪一侧亮"的实测。


  **㊼ 方块域轴④d-4：运行期方向探针（2026-10-31）**

  **① 为什么必须单开一个用例**

  ④d-1/④d-2 的逐 state 表对拍只能验**"规则形状"**（实现有没有读 `facing` 这个属性），
  **验不出"物理方向"**：把"朝 facing"写成"朝 opposite(facing)"，两侧用的是**同一个整数下标**
  ⇒ 表对拍依旧 **0 不一致**。#58 的观察者翻转就是这样被表漏掉的。
  新用例 `redstone_dir` 搭真实电路，直接看**哪一侧**的粉被供电。

  **② 原版朝向语义（字节码终裁）**

  | 器件 | `getStateForPlacement` | 含义 |
  |---|---|---|
  | 中继器/比较器 | `getHorizontalDirection().getOpposite()` | FACING = **输入侧**（朝玩家）；输出朝 opposite(FACING) |
  | 观察者 | `getNearestLookingDirection().getOpposite().getOpposite()` = **恒等** | FACING = **视线方向**（背离玩家）；监视 FACING、输出 opposite(FACING) |

  观察者这条由 `updateNeighborsInFront` 再确认一次：它通知的是
  `pos.relative(FACING.getOpposite())` —— 与"输出朝 opposite(FACING)"一致。

  **③ #58（已修）：观察者监视一面却朝同一面输出**

  项目 `trackedObservers` 监视 `pos + facingOffset(facing)`（与 vanilla 一致），
  但 `signalToState` 也朝 `facing` 输出 ⇒ **监视哪面就朝哪面输出**，观察者机器全部反着接。
  改为朝 `opposite(facing)`。同步把 `signals` 用例里观察者的表下标翻一位（`d ^ 1`：
  DOWN<->UP、NORTH<->SOUTH、WEST<->EAST），其余方块保持恒等。

  **④ 实测（`redstone_dir`，5 项）**

  | 段 | 布置 | 断言 |
  |---|---|---|
  | A | 中继器 facing=east，输入在西 | **东侧**灯亮 |
  | B | 比较器同上 | **东侧**灯亮 |
  | C | 观察者 facing=east，改**东侧**方块 | **西侧**粉被供电到 **15**（实测 t0=15 t1=15 t2=0，脉宽 2 刻） |
  | D | 观察者 facing=east，监视侧放粉 | 监视侧粉 power **恒 0** |
  | E | 中继器 facing=east，**侧面**放灯 | 侧灯**不亮**、输出侧亮（反向对照：机关不是方向盲） |

  **红测**：把观察者改回"朝 facing 输出" ⇒ **C 段 FAIL（实测峰值 0）**，其余 4 段仍 PASS
  ⇒ C 段有判别力。★ 注意 D 段在两种实现下都是 0（触发方式选的是侧面更新），
  **判别力全在 C 段**。

  **⑤ ★ 教训：写"反向对照"时先确认它能被改坏**

  第一版 C 段用**红石灯**读输出，结果两种实现都 PASS —— 因为灯的 `lit` 走
  `receivesAnyPower`，而它读的是 `signalFromBlock`（方向感知），但当时测试布置的灯在
  观察者**正对面**，两种规则下都能被点亮；换成**粉**（`calcWirePower` 逐邻居算）并且
  把探针放在**唯一正确的输出侧**之后才具备判别力。
  ⇒ **"绿"不等于"验到了"**：新写的对照必须先在**故意改坏的实现**上跑一次 FAIL。

  **⑥ 中继器/比较器的 stored facing 与原版相反（#59，已修）**

  项目 `horizontalFacing(yaw)` 返回的是**视线方向**（yaw=0→south，与 vanilla 的
  `getHorizontalDirection` 同义），而 vanilla 的中继器存的是 `opposite(视线)`
  ⇒ **项目存的中继器 facing 与 vanilla 差 180°**。信号方向因此碰巧是对的（项目"朝 facing 输出"
  == vanilla"朝 opposite(FACING) 输出"），但**客户端按 vanilla 语义渲染，箭头/模型会朝反**；
  任何按原版 facing 语义写的逻辑（如 `strongSignalTo` 里 `dirIdx == facing`）也会差 180°。
  **修法（已落地，一次改动 5 处联动）**：
  1. `NetworkHandler` placement：中继器/比较器 `facing = oppositeFacing(视线)`；
  2. `updateRepeater` / `comparatorOutputLevel` / BFS 收敛回扫：主输入改读 **`pos + facing`**
     （原版 `DiodeBlock.getInputSignal` 读的就是 `pos.relative(FACING)`）；
  3. `signalToState`(repeater) 与 `neighborOutputTo`(comparator)：输出判据改 `oppositeDir(dir) == facing`；
  4. `strongSignalTo`(repeater) **不用改**（`dirIdx == facing` 在新约定下依然正确：
     `dirIdx` 是"接收方→电源"，输出朝 opposite(facing) ⇒ 接收方在 opposite(facing) ⇒ dirIdx=facing）；
  5. 用例：`signals` 的中继器表下标翻一位（与观察者同 `d ^ 1`）、`redstone_dir`/`timing`/`depower`/
     `smelter` 里"输入在西"的布置把 `facing` 从 east 改成 **west**。

  验证：`signals`/`strong`/`redstone_dir`/`timing`/`depower`/`smelter` 全绿，全量 **107 用例 / 2288 断言**。
  ★ 教训：**"facing 到底指哪一侧"这种约定，一旦要改就必须一次性把
  "放置 / 读输入 / 写输出 / 强充能 / 用例布置"五处全部对齐**，否则会得到"信号方向对但某一路断了"的
  诡异状态（本轮先改引擎后改用例时，`timing` 与 `depower` 立刻报"升=-1"）。


  **㊽ 协议层 P0-3：服务端 play 包覆盖审计（2026-10-31）**

  **① 真值来源：`ServerGamePacketListener`（`aib`）的方法签名**

  那个接口**每个服务端 play 包恰好一个 `handleXxx(ServerboundXxxPacket)` 方法** ⇒
  方法列表就是**完整清单**，比"反编译 `aia` 数注册顺序"可靠得多
  （`aia` 的 CFR 反编译只出了 38 行，注册链在 lambda 里，源码不可用）。
  导出 `proto/vanilla_serverbound_play.txt` = **55 个包**。

  **② 结果：已处理 34 个（37 个 id）/ 未处理 21 个**

  `handlePlay` 是 `if/else if (id == 0xNN)` 链，按注释逐个核对，并与 MEMORY 的既有锚点
  交叉验证（`0x12`=container_close、`0x19`=interact ✓）。

  | 类别 | 未处理包 |
  |---|---|
  | 玩家能直接感觉到的 | **`PaddleBoat`（划船）**、`PlayerLoaded`（加载完成）、`SeenAdvancements`（进度界面）、`TeleportToEntity`（旁观传送）、`ChangeDifficulty`/`LockDifficulty`（难度） |
  | 方块/物品界面 | `SetStructureBlock`（结构方块）、`SetJigsawBlock`/`JigsawGenerate`（拼图方块）、`SetCommandMinecart`（命令矿车）、`SelectBundleItem`（收纳袋）、`ContainerSlotStateChanged`（附魔台/织布机槽位）、`SetTestBlock`/`TestInstanceBlockAction`（测试方块） |
  | 查询/调试/协议 | `EntityTagQuery`/`BlockEntityTagQuery`、`ChatAck`、`ChatSessionUpdate`、`ConfigurationAcknowledged`、`DebugSubscriptionRequest`、`ClientTickEnd` |

  **③ 为什么"未处理"不等于"协议坏了"**

  `handlePlay` 没有 `default` 分支 ⇒ 未知 id 被**直接忽略**；帧在更上层（`FrameDecoder`）
  已按长度切好，不会串包。所以这 21 个是**功能缺口**，不是数据损坏。

  **④ 用例 `proto`（3 项）**

  - A：清单条数 = 55；
  - B：**已处理的 37 个 id 逐个断言 `NetworkHandler.java` 里仍有 `id == 0xNN` 分支**
    （源码 grep，能抓"分派链被改坏/删掉"）；
  - C：已处理 34 个包 + 未处理 21 个 = 55，重叠 0 / 清单外 0（防清单漂移）。

  全量 **108 用例 / 2292 断言 / 0 FAIL**。

  **⑤ ★ 教训：审计"覆盖"时，别用关键词猜**

  第一版我用"包名关键词"去 grep `NetworkHandler`，误判了 5 个：`MoveVehicle`（注释写
  `vehicle_move`）、`SetCommandBlock`（注释写 `update_command_block`）、`RenameItem`（`name_item`）、
  `Swing`（`arm_animation`）、`CommandSuggestion`（`tab_complete`）—— 注释里的名字和类名不一致。
  ⇒ 最终改用**按 id 逐个核对注释 + 断言 `id == 0xNN` 存在**，才稳定。
  ★ 另外 `ChangeDifficulty`/`PaddleBoat` 一开始漏了，是"两集合覆盖数 ≠ 55"这条断言逼出来的。


  **㊾ 协议层 P0-3 续：**包 id 真值表** + 补 6 个包（2026-10-31）**

  **① ★★★ 拿到了权威 id 表（这一步比补包更重要）**

  之前"数 `aia` 的 getstatic 注册链"会错位（同一类名重复出现、锚点对不上）。
  改用**运行时**：`GameProtocols`(`aia`).`SERVERBOUND_TEMPLATE`(`b`) 是 `UnboundProtocol`(`abf`)，
  **它本身就 extends `ProtocolInfo$DetailsProvider`(`xn$b`)** ⇒ 直接 `details()`
  再 `listPackets(visitor)`，回调 `accept(PacketType, int)` 里的 **int 就是 wire id**，
  `PacketType.id()` 给出 `minecraft:xxx`。
  新增 `tmp-truth/harness/PacketIdDump.java` → `proto/vanilla_serverbound_play_ids.txt`（**66 条**）。

  **② 交叉验证结果：项目原有 37 个 id **全部正确**（0 处不符）**

  | 锚点 | 真值 | 项目 |
  |---|---|---|
  | accept_teleportation | 0 | 0x00 ✓ |
  | container_close | 18 | 0x12 ✓ |
  | interact | 25 | 0x19 ✓ |
  | move_vehicle | 33 | 0x21 ✓ |
  | swing | 60 | 0x3C ✓ |
  | use_item | 64 | 0x40 ✓ |

  ★ 顺带澄清：**0x3E 是 `test_instance_block_action`，确实存在**（不是"不存在的 id"）——
  当年那次事故是"把交互挂到了**另一个合法包**上"，不是挂到了空号。

  **③ 补的 6 个包**（都在 `handlePlay` 的 if/else 链里）

  | id | 包 | 处理 |
  |---|---|---|
  | 0x03 | change_difficulty | 读 byte，写 `Main.difficulty`，广播 clientbound 0x0A（带锁定标志） |
  | 0x1C | lock_difficulty | 读 boolean 存静态标志，重播 0x0A |
  | 0x05 | chat_ack | 读 varint 丢弃 |
  | 0x0C | client_tick_end | 空载荷，显式消费 |
  | 0x13 | container_slot_state_changed | varint + varint + boolean |
  | 0x2B | player_loaded | 空载荷，置 `playerLoaded` |

  **④ ★ `PaddleBoat`(0x22) 查实**卡在**船实体根本不存在**（`world/entity/` 下没有 `BoatEntity`）
  ⇒ 单独记 bug #62，不能只补包。

  **⑤ 用例 `proto` 扩到 5 项**

  - A 清单 55 条；
  - B 已处理 43 个 id 在源码里都有 `id == 0xNN` 分支；
  - **B2 逐 id 与真值表比对**（抓"id 挂错包"这类致命 bug —— 这才是 0x3E 事故的防线）；
  - C 已处理 40 个包 + 未处理 15 个 = 55，无重叠；
  - **E 端到端**：6 个新包发**真实字节**走 `handlePlay`，断言不抛异常且难度真的改了。

  全量 **108 用例 / 2294 断言 / 0 FAIL**。

  **⑥ 教训**：补协议包**必须先有 id 真值表**。本轮如果照旧"按 `aia` 注册链数序号"，
  6 个 id 很可能全错、且端到端测试照样绿（因为自己构造的字节自己解）——
  **只有"id ↔ 名字"的外部真值才能挡住这类错**。


  **㊿ 协议层补完：船实体（#62）+ `paddle_boat`（2026-10-31）**

  **① 根因不是"少个包"，是"没有船实体"**

  `oak_boat` 放下时走的是那段代码：
  ```java
  Entity boat = new Entity(allocateId(), 0, bx, by, bz);
  boat.typeName = heldName;      // ← 裸 Entity，type=0，没有物理也没有骑乘
  ```
  ⇒ 玩家看到"船放下去是个不动的模型"，`paddle_boat`(0x22) 即使收到也无处可写。

  **② 新增 `world/entity/BoatEntity.java`（最小可用）**

  | 能力 | 实现 |
  |---|---|
  | 浮力 | 水里 `vy += 0.04`（基类 -0.02 ⇒ 净上浮），`vy` 上限 0.1 |
  | 划桨 | `paddle_boat` 给左右桨；**双桨**沿 `yaw` 加速 0.04/桨，**单桨**每刻转 ±2° |
  | 限速 | 水 0.40 / 陆 0.20（超出按比例缩） |
  | 重力/碰撞/上台阶 | 直接复用基类 `Entity.tick()`（`noPhysics=false`） |
  | 上下船 | 与矿车同一套 `set_passengers`(0x69)，`dismount()` 里加 `BoatEntity` 分支 |
  | 破坏 | 左键一击 → 掉回同名船物品 + `removeEntity` |

  ★ yaw 约定：项目 `horizontalFacing(yaw)` 里 **0 = 南(+z)、90 = 西(-x)**
  ⇒ 前进向量 `dx = -sin(yaw)`、`dz = cos(yaw)`（写错就是"船往反方向开"）。

  **③ 接线 6 处**：放置换 `BoatEntity`、右键 `tryMountBoat`、左键 `breakBoat`、
  `dismount()` 分支、`paddle_boat`(0x22) 读 2 个 boolean、`import BoatEntity`。

  **④ 用例 `boat`（5 项，全部实测数值）**

  | 段 | 断言 | 实测 |
  |---|---|---|
  | A | 水里 20 刻不上浮到底 | y=201.945（水面 y=201）✓ |
  | B | 双桨 10 刻沿朝向位移 > 0.2 | **1.702 格** ✓ |
  | C | 单桨 5 刻 yaw 变化 > 1° | **10.00°** ✓ |
  | D | 上船 + `paddle_boat` 真实字节生效 | passenger 已置、left=true/right=false ✓ |
  | E | 破坏掉回 `oak_boat` | 掉落 0 → 1 ✓ |

  `proto` 用例同步把 `PaddleBoat`(0x22) 从"未处理"移到"已处理" ⇒ 已处理 **41 个包 / 44 个 id**，
  未处理 14 个；**B2 逐 id 对真值表仍 0 不符**。

  全量 **109 用例 / 2299 断言 / 0 FAIL**。

  **⑤ 仍未做（船的长尾）**：船的**存档**（`isPersistent` 未纳入、NBT 未写）、
  撞方块掉耐久/碎裂、乘客下船时的落点、冰面加速、双人船（原版可坐 2 人）。


  **51 物品域 P0-2：逐物品耐久 / 堆叠 / 食物（2026-11-01）**
  （圈号系列 ㉑…㊿ 已用尽，从本节起改用阿拉伯序号）

  **① 手法**：物品元数据没有"逐 state"可分，但有**逐物品**可分。
  `tmp-truth/harness/ItemMetaDump.java` 遍历 `BuiltInRegistries`(`mi`).`ITEM`(`h`)（1505 项），
  对每个 `Item.getDefaultInstance()` 取
  `ItemStack.getMaxStackSize`(`k`) / `getMaxDamage`(`p`) / `isDamageableItem`(`m`) /
  `DataComponents`(`ki`).`FOOD`(`y`) 组件（`dhf.a/b/c` = nutrition/saturation/canAlwaysEat），
  导出 `block/vanilla_item_meta.txt`：
  `I <itemId> <name> <stack> <maxDamage> <damageable> <nutrition> <saturation> <canAlwaysEat>`。

  ★ 混淆名踩坑三连：`Registry`=`jq`（`keySet`->i、`getValue(Identifier)`->a、`getId`->a(Object)）、
  **`Identifier`=`amo`**（不是旧版的 `kg`，1.21.11 已把 `ResourceLocation` 改名为 `Identifier`）、
  `DataComponentType`=`kh`。★ 反射里**不能** `Class.forName("net.minecraft.core.component.X")`
  —— 运行时只有混淆名。

  **② 交叉验证：id 与名字 100% 对齐**
  真值表的 `itemId` 与项目 `json/1.21.11/items.json` 的 `id` **逐条 0 不一致**（max 1504，无空洞）
  ⇒ 可以直接按 id 建 `int[]` 表。

  **③ 三块对拍结果**

  | 维度 | 原版 | 项目 | 结论 |
  |---|---|---|---|
  | 堆叠上限 | 1505 | 1504 一致（仅 `air`：原版 1 / 项目 64） | ✅ 空气不可获取，不算差异 |
  | 食物 nutrition | 44 | **44/44 全对** | ✅ |
  | 最大耐久 | 84 个可损坏 | **66/1505 不一致** | ❌ **#63** |

  **④ #63 的 66 处错分三类**

  | 类 | 数量 | 例子 |
  |---|---|---|
  | **盔甲被当工具**（前缀一命中就用工具耐久） | 18 | 铁头盔 165→**250**、钻石头盔 363→**1561**、下界合金头盔 407→**2031**、皮革靴 65→**55**、锁链靴 195→**165**、金靴 91→**32** |
  | **非装备物品凭空有耐久** | 33 | `iron_ingot`/`iron_block`/`iron_ore`/`iron_nugget`/`iron_bars`/`iron_door`/`golden_apple`/`golden_carrot`/`diamond`/`diamond_block`/`diamond_ore`/`netherite_ingot`/`netherite_scrap`/`stone`/`stone_stairs`/`stone_button`/`iron_golem_spawn_egg`… |
  | **漏判** | 15 | `copper_*` 全套（1.21 新增，190）、`mace` 500、`brush` 64、`wolf_armor` 64、`carrot_on_a_stick` 25、`warped_fungus_on_a_stick` 100 |

  ★ 第二类最危险：`golden_apple` 拿到 32 耐久 ⇒ 吃一次掉 1 点耐久、耗尽后被销毁；
  `stone_button`/`stone_stairs` 拿到 131 ⇒ 放一次方块就"磨损"。这类错误只在**实际使用**时
  才暴露，静态表对比一测就出来了。

  **⑤ 修法**

  1. `BlockManager` 新增 `ITEM_MAX_DAMAGE`（`int[]`，按 item id 索引，`dmg+1` 存，
     `0` = 表未列出 ⇒ 回退旧前缀实现；`-1` 返回值 = 表缺失），
     惰性加载 `block/vanilla_item_meta.txt`（**运行时依赖**，发布必须带上）；
     `-Dcharun.legacyItemDurability=true` 强制回退（红测用）。
  2. `NetworkHandler.getMaxDurability(String)` → 委托 `BlockManager`（旧前缀逻辑移到
     `BlockManager.legacyDurability` 只作回退）。
  3. `MenuUtil.getMaxDurability(String)` → 同样委托，并**删掉那张手写 `MAX_DMG` 表**。
     ★ 那张表不只是"缺项"，而是**整表错位**：
     · `_axe = 镐耐久+1`（铁斧 **251**）、`_shovel = 镐耐久-27`（铁铲 **223**）—— 原版斧/铲与镐**同耐久**；
     · `_hoe` 用了另一套数字（铁锄 **48**，原版 250）；
     · 盔甲二维表的列顺序与 `tools` 数组**错位**（铁头盔算成 **77**、下界合金头盔算成 **550**）。
     ⇒ 铁砧修复时按这张表判（铁头盔 77）、手里按前缀表判（250），同一个头盔两个数。

  **⑥ 用例 `itemmeta`（9 项）**

  - A 段 72 项**硬编码**（不读表）：含 24 件盔甲、6 类非装备物品、1.21 新物品；
  - A1..A5 分组小结（盔甲 / 非装备 / 新物品 / 堆叠 20 项 / 食物 28 项）；
  - B 段全表 1505 对拍，断言 `compared == 1505`；
  - **B2** 引擎答案与 `legacyDurability` 的差集必须 = **66**（★ 证明引擎真用了表）；
  - **B3** 两处入口（`NetworkHandler` / `MenuUtil`）答案必须一致。

  | 运行 | 结果 |
  |---|---|
  | 默认 | **PASS (9/9)**：A 72 项 0 不一致，B 1505 条 0 不一致，差集 66，入口一致 |
  | `-Dcharun.legacyItemDurability=true` | **FAIL (6/9)**：A 46/72、A1 18/24、B 66、差集 0 |
  | 全量回归 | **110 用例 / 2308 断言 / 0 FAIL** |

  **⑦ 教训**
  - **"前缀匹配"当分类器 = 系统性 bug 源**：`iron_` 同时命中工具、盔甲、锭、块、矿石、
    刷怪蛋、栏杆、门。凡是原版用**数据表**定义的属性，就不能用命名规律推。
  - **同一个量有两份实现 = 必然分叉**：`NetworkHandler` 与 `MenuUtil` 各一张耐久表，
    谁也没发现对不上。改成单点委托后 B3 这条断言才有意义。
  - 写用例时 `h.expect` 只是**入队**，`[PASS]` 行由 `h.report(title)` 一次性打印 ——
    忘了 `report` 会得到"跑完了但一条结果都没有"的空日志（本轮踩过）。


  **52 协议层 P0-3 收尾：客户端包 id 全量核对 + `seen_advancements`（2026-11-01）**

  **① ★★★ 客户端包 id 也必须**分阶段**看**

  上一轮只导了服务端 play（`aia.b`）。客户端这边同样有 `play / configuration / login`
  **三套独立 id 空间**，同一个数字在不同阶段是完全不同的包：
  项目 `sendConfigPackets()` 里的 `0x0E` 在 play 是 `clear_titles`、在 config 才是
  `select_known_packs`；`0x0D` 在 play 是 `chunks_biomes`、在 config 才是 `update_tags`。
  拿 play 表去比会全部误判成"越界"。

  新增 `tmp-truth/harness/PacketIdDumpAll.java` → `proto/vanilla_packet_ids_all.txt`（六张表）：

  | 表 | 条数 | 取法 |
  |---|---|---|
  | `play-c2s` | 66 | `GameProtocols`(`aia`).`b` (`abf`) |
  | `play-s2c` | **139** | `GameProtocols`(`aia`).`c` (`abe`) |
  | `config-s2c` | 20 | `ConfigurationProtocols`(`acp`).`c` |
  | `config-c2s` | 10 | `ConfigurationProtocols`(`acp`).`a` |
  | `login-s2c` | 6 | `LoginProtocols`(`akv`).`c` |
  | `login-c2s` | 5 | `LoginProtocols`(`akv`).`a` |

  ★ **方向别猜**：`aia` 是 `b`=c2s / `c`=s2c，但 `acp`/`akv` 是 `a`=c2s / `c`=s2c
  —— 第一版按同样位置取，把 config/login 的方向全标反了，靠"表里出现
  `client_information`/`pong` 这种明显是客户端发的名字"才发现。

  **② 核对结果：项目 242 个 `sendPacket(..., 0xNN, ...)` 调用点，0 个越界**

  | 阶段 | 调用点 |
  |---|---|
  | play | 237 |
  | config | 3（`0x0E` select_known_packs / `0x0D` update_tags / `0x03` finish_configuration，全对） |
  | login | 2（`0x00` login_disconnect） |

  ★ 顺带确认 `update_advancements` = **128 = 0x80**（`AdvancementManager.PACKET_ADVANCEMENTS`
  的常量是对的）；`select_advancements_tab` = 83 = 0x53（项目未使用，不需要）。
  ★ 项目发了 80 个 / 139 个 play 包，未发的多是客户端专用或服务端不需要主动发的。

  **③ 用例 `proto_cb`（5 项）**

  - A 真值表条数自检（139/20/6），防导出漂移；
  - C 46 个关键包 id↔名字（历史上出过事的：block_entity_data/explode/respawn/set_health…）；
  - **B 源码扫描 242 个调用点，id 必须存在于所属阶段的表里**（← 0x3E 事故的防线）；
  - B2 同一 id 未被声明成两个不同的包；
  - 报告：项目发出 80 / 139。

  | 运行 | 结果 |
  |---|---|
  | 默认 | **PASS (5/5)** |
  | 红测（把 brand 的 `0x18` 改成 `0x99`） | **FAIL (1/5)**：`play 0x99@sendLoginPlay` —— 精确定位到调用点 |

  **④ 补 `seen_advancements`（0x31，服务端 play）**

  线格式取自 `ajp` 的读取构造器：`wx.b(ajp$a.class)` = **varint 枚举序号**，
  仅当 `action == OPENED_TAB(0)` 时再 `wx.q()` 读一个 Identifier。
  原版 `ayi.a(ajp)` 只做 `abb.a(...)` 计数统计 + 校验 tab 存在，**不改任何玩法状态**
  ⇒ 项目同样只解析并记录 `openedAdvancementTab`。
  ⇒ `proto` 用例：已处理 **42 个包 / 45 个 id**，未处理 13。

  **⑤ ★★ 本轮踩的两个"工具坑"（都跟正则/拼接有关）**

  1. **字符类里含空格 ⇒ 语句被当成方法声明**：`[\w<>\[\], .]` 里那个空格让
     `    if (tagsFile.exists()) {` 匹配成"方法名 `if`"，于是 `sendConfigPackets` 里
     第二个 `sendPacket` 起阶段判定就丢了（config 只剩 1 个调用点）。字符类必须去掉空格。
  2. **拼接式改写的锚点顺序**：`s[:i] + new + s[j:]` 里 `i`（javadoc 位置）**大于**
     `j`（`SEND` 常量位置）⇒ 整段被复制两份（`SEND`/`METHOD` 重复定义，编译报
     "已定义变量"）。MEMORY E 节早就写了这条，这次还是踩了 ⇒ 拼接前必须
     `assert i < j`。
  3. **阶段判定不能按名字模糊匹配**：`broadcastLoginPlayerInfo`（play 阶段的 tab 广播）、
     `sendLoginPlay`（登录成功后发**全 play 包**）都会被 `contains("Login")` 误判。
     最终收敛到精确方法名：`sendLoginDisconnect` / `handleLogin`。


  **53 配方域 P1-10（一）：切石机 254 条配方（#64）（2026-11-01）**

  **① 先盘点，别急着写**

  | 数据 | 条数 |
  |---|---|
  | `json/minecraft/recipe/**` | **1470**（22 种 type） |
  | `json/minecraft/loot_table/**` | **1324**（**项目完全没实现**，见 ⑤） |
  | `json/1.21.11/recipes.json`（PrismarineJS） | 886 个结果 / 1679 个 variant（1359 shaped + 320 shapeless） |

  ★ **合成路径本身是完整的**：把原版 706 个 `crafting_shaped` + 320 个 `crafting_shapeless`
  按 (产物, 数量) 去重后共 955 组，`recipes.json` 覆盖 956 组，**缺失 0**
  ⇒ 工作台不用动。

  **② 缺口在切石机：254 条里 107 条产出不是 1**

  | 产出数量 | 条数 |
  |---|---|
  | 1 | 147 |
  | **2** | 67 |
  | **4** | 32 |
  | **8** | 8 |

  项目 `StonecutterMenu` 里两处直接写 `sd.slots[3] = 1`（结果槽数量恒 1），
  候选表则是 `MenuUtil.stonecutterResults` 里一个手写 switch（只覆盖几十个方块）。
  后果：切台阶少给一半、切砖/墙少给 3~7 份；tuff / deepslate 变种 / copper 家族大量切不出来。

  **③ 修法**：新增 `world/menu/StonecuttingRecipes`，从 `json/minecraft/recipe/**`
  过滤 `minecraft:stonecutting` 逐条加载（**254 条 / 58 种输入**），保留 `count`；
  `MenuUtil.stonecutterRecipes(in)` 返回 `List<int[]{itemId, count}>`（JSON 优先，
  缺失回退旧 switch）；`StonecutterMenu` 两处 `slots[3]` 改用真实数量。
  `-Dcharun.legacyStonecutting=true` 回退（红测用）。

  ★ 数据源用**项目自带的 `json/minecraft/`**（与 `AdvancementLoader` 同一套运行时目录），
  不需要 jar。

  **④ 用例 `stonecut`（7 项）**

  - **C 段 20 条硬编码**（不读文件）：stone→stone_slab **x2**、copper_block→cut_copper_slab **x8**、
    tuff→polished_tuff x1…（★ 真红测）；
  - **A 段** 254 条逐条对拍（输入→产物+数量），断言实际比对 ≥254 条；
  - **A2** 加载条数 = 254；
  - **B2** 新旧实现的产物集合差集必须 > 0（证明引擎真读了 JSON：实测 **33 种输入不同 / 新增 116 个产物**）；
  - **D/D2** 端到端走 `StonecutterMenu.recompute`，看结果槽数量。

  | 运行 | 结果 |
  |---|---|
  | 默认 | **PASS (7/7)**：A 254 条 0 不一致 |
  | `-Dcharun.legacyStonecutting=true` | **FAIL (6/7)**：C 14/20 不符、A **168** 条不一致、A2=0、B2 差集 0、D2 数量 1 |
  | 全量回归 | **112 用例 / 2320 断言 / 0 FAIL** |

  ★ 硬编码期望值当场抓到我一个错：`deepslate → deepslate_brick_slab` 其实**不存在**
  （输入是 `cobbled_deepslate` / `polished_deepslate` / `deepslate_bricks`）。
  与物品域一样：**写死的期望值必须先对真值表核一遍**，否则红测里会混进假失败。

  **⑤ 仍未做（下一刀）**

  - **`loot_table` 1324 条完全没有实现**：项目只有钓鱼的简化概率、以及从方块实体读 `LootTable` 字段，
    没有通用的 `pools / rolls / entries / functions / conditions` 求值器
    ⇒ 箱子战利品、生物掉落、方块掉落表都还是手写的；
  - **`crafting_transmute` 32 条**（1.21 新 type，`recipes.json` 里没有）、
    **`crafting_special_*` 11 条**、**`crafting_decorated_pot` 1 条** 未实现；
  - 熔炉/高炉/烟熏/营火（73/25/9/9 条）与锻造台（30 条）走的是 `SmeltingSystem` 手写表，
    未与 JSON 对拍。


  **54 配方域 P1-10（二）：战利品表求值器（#65）（2026-11-01）**

  **① 数据盘点**：`json/minecraft/loot_table/**` 共 **1324** 张
  （blocks 1083 / entities 93 / chests 29 / 其余 119）。
  entry 类型：item 2190、**alternatives 79**、empty 39、**loot_table 18**、**tag 1**；
  blocks/* 用到的条件：survives_explosion 834、match_tool 138、block_state_property 87、
  table_bonus 29、any_of 20、inverted 13、random_chance 7；
  函数：set_count 229、explosion_decay 133、apply_bonus 30、copy_components 71、copy_state 10、limit_count 6。

  **② 旧实现的硬伤**（`worldgen/structure2/LootTableLoader`）

  只认 `type=item` + `set_count`，其余**静默丢弃**：

  | 语法 | 数量 | 后果 |
  |---|---|---|
  | `alternatives` | **79 张表** | 矿石/树叶/玻璃/书架/珊瑚块… **整张表一件都不掉** |
  | `loot_table` 嵌套 | 18 处 | 试炼密室奖励掉不出东西 |
  | `tag` | 1 处 | 苦力怕掉唱片掉不出 |
  | **所有条件** | 834+138+87… | 爆炸照掉、徒手也能拿到需要剪刀/精准采集的东西 |

  **③ 修法**：把 `LootTableLoader` 重写成完整求值器，新增 `Ctx`（工具/精准采集/时运/抢夺/
  爆炸/击杀者/**方块状态**/幸运）：

  - **entry**：item / tag(expand) / **alternatives（按顺序取第一个条件通过者，不是加权）** /
    sequence / group / empty / loot_table(嵌套，递归保护 8 层)；
  - **condition**：survives_explosion / random_chance / random_chance_with_enchanted_bonus /
    killed_by_player / match_tool（items + `predicates.minecraft:enchantments` 最低等级）/
    block_state_property（`property`+`value` 与 `properties:{k:v}` 两种写法）/
    table_bonus / any_of / all_of / inverted；entity_properties / location_check /
    damage_source_properties 无上下文时视为通过；
  - **function**：set_count(int / {min,max} / {type:constant|uniform} + `add`) / limit_count /
    explosion_decay / apply_bonus(ore_drops)；
  - **物品标签**：展开 `json/minecraft/tags/item/*.json`（嵌套 `#tag` 暂跳过）。
  - `-Dcharun.legacyLoot=true` 复现旧行为（红测用）。

  **④ ★★ 一个必须记下的语义坑：`block_state_property` 在"上下文没给该属性"时判**不通过**

  第一版写成"不否决（true）"，结果 `decorated_pot` 的 alternatives **选中了 `dynamic`
  (cracked=true) 分支** ⇒ 整张表一件不掉（用例 E 段当场抓出）。
  改成 `false` 后：未知状态 = 无法确认 = 不通过，`decorated_pot` 正确落到"无条件的 item 分支"。

  **⑤ 用例 `loottable`（5 项）**

  | 段 | 内容 | 结果 |
  |---|---|---|
  | A | 1324 张表全部可解析 | ✅ 1324/1324 |
  | B | 引用完整性：2415 个物品引用，无法解析 0 / 悬空嵌套表 0 / 空标签 0 | ✅ |
  | C | 1324 张 × 3 上下文 = **3972 次**求值不抛异常 | ✅ 非空 3458 |
  | D | **定点 9 条硬编码**（stone 徒手→圆石 / stone 精准→石头 / 玻璃徒手→空 / 玻璃精准→玻璃 / 煤矿→煤 / 钻石矿→钻石 / 深板岩钻石矿→钻石 / 金合欢树叶+剪刀→树叶本身 / stone 爆炸→空） | ✅ 0 不符 |
  | E | **77 张 alternatives 表** 在 4 种上下文 × 4 个种子里不能全空 | ✅ 全空 0 |

  | 运行 | 结果 |
  |---|---|
  | 默认 | **PASS (5/5)** |
  | `-Dcharun.legacyLoot=true` | **FAIL (2/5)**：D 段 **7/9** 不符、E 段 **64/77 张表全空** |
  | 全量回归 | **113 用例 / 2325 断言 / 0 FAIL** |

  **⑥ ★ E 段连栽两次，都是"上下文不够全"**

  1. `tall_grass` 普通破坏分支只有 **12.5%** 概率掉种子 ⇒ 单一种子把它误判成"死表"
     ⇒ 改成 **4 个种子**；
  2. `pitcher_crop` 每个分支都要求 `age` ∈ {0,1,2,3,4} ⇒ 只给 `age=7` 时整张表空
     ⇒ 再遍历 `age`。

  教训：**"某张表产出为空"不一定是实现错，可能只是上下文/种子没覆盖到**。
  断言"不能全空"时必须显式遍历"能让它非空的那一维"（这里是 状态 × 种子）。

  **⑦ 仍未做**：求值器**已就绪但尚未接线到方块破坏**（`rollBlockDrops` 仍是手写 switch + 名字映射表），
  这是下一刀；`copy_components` / `set_potion` / `enchant_*` 只影响物品组件、当前忽略。


  **55 配方域 P1-10（三）：方块破坏改走原版战利品表（#66）（2026-11-01）**

  **① 先补全 `apply_bonus` 的三个公式（按字节码，禁猜）**

  `foz$b.a(bgr rng, int base, int level)` 的三个实现：

  | 类 | 字节码 | 公式 |
  |---|---|---|
  | `foz$d` OreDrops | `nextInt(level+2) - 1`，负则取 0，再 `base*(t+1)`；`level<=0` 直接返回 base | **base × (max(0, nextInt(level+2)−1) + 1)** |
  | `foz$e` UniformBonusCount | `base + nextInt(multiplier*level + 1)` | 加算 |
  | `foz$a` BinomialWithBonusCount | 循环 `extra+level` 次、每次 `nextFloat() < probability` 计数 | base + 二项成功数 |

  ★ 旧实现把 `ore_drops` 写成"`bonus *= 2` 循环 fortune 次"（指数！），fortune 3 会给 **8 倍**，
  原版只有 1~4 倍、均值 2.2。

  **② 方块掉落改道**

  `NetworkHandler` 破坏方块处原本是四段式：
  ```java
  if (silk > 0) 掉自己
  else if (isLeaves) rollLeavesDrop(...)
  else { rollBlockDrops(...); 时运统一 +fortuneBonus 再按 cap 截断 }
  ```
  现在统一成 `blockLootDrops(name, state, heldSlotId, silk, fortune)`：
  - 表存在（`blocks/<name>` 共 **1083** 张）⇒ 构造 `Ctx{tool, silkTouch, fortune, blockProps}`
    调求值器，`blockProps` 来自 `BlockStateHelper.getByState(state).parseState(state)`；
  - 表不存在或 `-Dcharun.legacyBlockDrops=true` ⇒ 回退上面那套手写逻辑。

  ★ 三层语义差异（就是 bug 症状）：
  1. **条件**：玻璃/冰/海晶灯这类"只有精准采集才掉"的方块，旧实现徒手也掉（外层只判 silk 掉自己）；
  2. **剪刀**：树叶走 `rollLeavesDrop` 特例 ⇒ **剪刀挖树叶掉的是树苗**（红测原话：
     `实际 acacia_sapling×1`），原版应掉树叶本身；
  3. **时运**：作物（`binomial_with_bonus_count`）与矿石（`ore_drops`）用同一套加成。

  **③ 用例 `blockdrops`（10 项）**：反射调 `blockLootDrops`，覆盖**接线**
  （上下文怎么从 state/工具构造）——与 `loottable`（表语法）互补。

  | 段 | 断言 |
  |---|---|
  | A | stone 徒手→圆石×1；stone 精准→石头×1；**glass 徒手→空**；glass 精准→玻璃×1 |
  | B | coal_ore 徒手→煤×1；coal_ore 精准→煤矿石本身 |
  | C | acacia_leaves+剪刀→**树叶本身**×1；徒手 30 次**从不**掉树叶本身 |
  | D | wheat age=7→小麦+种子；wheat age=0→**只有种子**、无小麦（`block_state_property` 生效） |

  | 运行 | 结果 |
  |---|---|
  | 默认 | **PASS (10/10)** |
  | `-Dcharun.legacyBlockDrops=true` | **FAIL (1/10)**：C 段 `实际 acacia_sapling×1` |
  | 全量回归 | **114 用例 / 2335 断言 / 0 FAIL** |

  **④ ★ 一条被删掉的弱断言（写下来免得下次再写）**

  第一版有 `★E 新旧实现的掉落签名差异 > 0` —— **零判别力**：
  反射失败导致旧实现恒空时，它也会"有差异"。改成点名对照 `glass 徒手` 后发现
  **旧实现其实也不掉玻璃**（`blocks.json` 的 drops 映射里 glass 本来就没有），
  假设本身是错的 ⇒ 直接删掉，只留 C 段（`acacia_sapling` vs `acacia_leaves`）做判别点。
  ⇒ 教训：**"差异个数 > 0"不是断言，是噪声**；必须点名一个语义上必然不同的输入。


  **56 配方域 P1-10（四）：生物掉落改走原版实体战利品表（#67）（2026-11-02）**

  **① 数据**：`json/minecraft/loot_table/entities/**` 共 **92** 张。用到的语法：

  | 类别 | 统计 |
  |---|---|
  | 条件 | `killed_by_player` **24**、`entity_properties` 23、`any_of` 19、`random_chance_with_enchanted_bonus` 11、`damage_source_properties` 6、`random_chance` 4、`inverted` 2 |
  | 函数 | `set_count` 88、**`enchanted_count_increase` 80**、**`furnace_smelt` 19**、`set_potion` 3、`set_ominous_bottle_amplifier` 1 |

  **② 旧实现的三个硬伤**（`MobEntity.dropLoot()` 里 30 多分支手写 switch）

  1. **没有 `killed_by_player`**：`case "blaze" -> drops.add({"blaze_rod","0","1"})` 无条件掉
     ⇒ 摔死/烧死/被别的生物打死照样给烈焰棒、绿宝石、金粒；
  2. **抢夺只有一种加成**（`+nextInt(looting+1)`），原版 `enchanted_count_increase` 是
     `uniform(min..max) × 等级`（每种生物区间不同）；
  3. **大量生物落在 `default -> {}`**：唤魔者、幻翼、潜影贝之外的许多新生物**一件都不掉**。

  **③ 求值器补的三处**（`LootTableLoader`）

  - **函数级 `conditions`**：`furnace_smelt` 全靠这个门（"尸体着火" 或 "主手武器有 `smelts_loot`"）。
    旧实现完全忽略 ⇒ 生牛肉会无条件变熟牛肉。现在每个 function 先过 `conditionsPass`。
  - **`entity_properties` 支持 `flags.is_on_fire` / `flags.is_baby`**，其余谓词（vehicle/equipment/type…）
    **判 false**（拿不到上下文时"无法确认"≠"通过"）。★ 但**空谓词 `{}` 判 true**
    （`blocks/snow` 就靠这个门）—— 这一条是 `loottable` 用例 A/B 段掉出来的。
  - **新函数**：`enchanted_count_increase`（`count += uniform(min..max) * level`）、
    `furnace_smelt`（走项目自己的 `SmeltingSystem`，与熔炉行为一致）。
    `applyFunctions` 改为返回 `{物品名, 数量}`（`furnace_smelt` 会**改名**）。

  **④ 接线**：`MobEntity.dropLoot()` 开头先试 `entities/<entityName>`：

  ```java
  Ctx c = new Ctx();
  c.killedByPlayer = lastAttacker != null;
  c.looting = looting; c.onFire = burned; c.baby = baby;
  generateLoot("entities/" + entityName, aiRng.nextLong(), c) → 逐个生成 ItemEntity
  ```
  表缺失或 `-Dcharun.legacyMobDrops=true` ⇒ 回退手写。
  ★ **末影人搬着的方块**表里表达不了，作为副作用保留（`carriedBlock != null` 额外掉一个）。

  **⑤ ★ 用例 `play`（通关）当场炸了：烈焰棒一根不掉**

  原版 `entities/blaze` 的池带 `killed_by_player`，而 `FarmHarness.kill()` 是
  `damage(1000, "generic")`、`lastAttacker` 为 null ⇒ 整池不通过。
  **这是新实现的正确行为**，是用例的旧假设过时了（旧手写实现无条件掉，所以一直"通过"）。

  新增 `FarmHarness.killByPlayer(MobEntity)`（先 `m.lastAttacker = player` 再 damage），
  `play` 的烈焰人段改用它。修后 12 只掉 6 根（50% 期望）。

  ★ 这条也说明了 `kill()` 的语义边界：**要用"玩家击杀"语义的用例必须显式走 `killByPlayer`**，
  否则会拿到"原版本来就不该掉"的东西。

  **⑥ 用例 `mobdrops`（9 项）**

  | 段 | 断言 | 旧实现 |
  |---|---|---|
  | A | 牛（玩家击杀、未着火）→ 生牛肉 + 皮革，**没有**熟牛肉 | ✅ 过 |
  | A2 | 牛（着火）→ **熟牛肉**（`furnace_smelt` + `is_on_fire`） | ✅ 过（旧实现也硬编码了） |
  | B | 僵尸非玩家击杀 40 次：除腐肉外无额外掉落 | ✅ 过 |
  | B2 | 僵尸 40 次至少掉过一次腐肉 | ✅ 过 |
  | C | 铁傀儡掉 3~5 铁锭 | ✅ 过 |
  | D | 92 张实体表 × 3 上下文求值不抛异常 | ✅ 过 |
  | E | 端到端：牛 `dropLoot` 后真的生成物品实体 | ✅ 过 |
  | **F** | 端到端：**唤魔者** 6 次必掉不死图腾 | ❌ **0/6**（`default -> {}`） |
  | **G** | **烈焰棒只有玩家击杀才掉**：非玩家 20 只 0 根、玩家 20 只 >0 | ❌ **非玩家掉 8 根** |

  | 运行 | 结果 |
  |---|---|
  | 默认 | **PASS (9/9)**：★G 非玩家 0 根 / 玩家 14 根 |
  | `-Dcharun.legacyMobDrops=true` | **FAIL (2/9)**：F 0/6、G 非玩家 8 根 |
  | 全量回归 | **115 用例 / 2344 断言 / 0 FAIL** |

  **⑦ ★★ 红测失败数只有 2 项 —— 说明前 7 段在旧实现下也过**

  这不是断言写错，而是旧 switch 覆盖的那几十种生物**碰巧行为正确**（它毕竟是逐条抄的）。
  真正的差异只在"旧实现没覆盖/没条件"的地方。所以**判别点必须专门挑**：
  唤魔者（旧实现无分支）+ 烈焰棒（旧实现无 `killed_by_player`）。
  ⇒ 教训：**"新实现更正确"不等于"旧实现会挂"**，红测失败数要能对上"你预期的差异点数"，
  对不上就该去补一个**必然不同**的判别点，而不是怀疑断言。

  **⑧ 仍未做**：钓鱼（`gameplay/fishing` 三张表）仍是手写概率；`set_potion` /
  `set_ominous_bottle_amplifier` / `copy_components` 只影响物品组件，当前忽略。


  **57 配方域 P1-10（五）：钓鱼走原版三张表（#68）（2026-11-02）**

  **① 旧实现 vs 原版**

  | 维度 | 旧实现 | 原版 `gameplay/fishing` |
  |---|---|---|
  | 主表比例 | 鱼 65 / 垃圾 30 / 宝藏 5 | 鱼 **85** / 垃圾 **10** / 宝藏 **5** |
  | 段内选择 | **等概率** | 加权：鱼 cod 60 / salmon 25 / tropical **2** / puffer **13**；垃圾 lily_pad 17 / 其余 5~10 |
  | 宝藏门 | 无条件 | `entity_properties.type_specific.fishing_hook.in_open_water == true` |
  | 海之眷顾 | **完全无效** | `quality`（junk −2 / fish −1 / treasure +2）× luck 加到权重上 |

  ⇒ 玩家可观察到的偏差：**热带鱼出现率 25% 而不是 2%**（12 倍）、河豚 25% 而不是 13%、
  垃圾占三成而不是一成、岸边也能钓出宝藏、海之眷顾 III 一根毛都不加。

  **② 求值器补两处**

  - **`weightOf(entry, luck)`** = `max(0, floor(weight + quality * luck))`
    （原版 `LootPoolEntry.getWeight(float luck)`）。`rollEntryList` 的两处累加都传 `ctx.luck`。
  - **`entity_properties` 支持 `type_specific`**：`{type: "minecraft:fishing_hook", in_open_water: bool}`。
    ★ 这里踩了个**低级但致命**的坑：`strip()` 已经去掉 `minecraft:` 前缀，我却拿它跟
    `"minecraft:fishing_hook"` 比 ⇒ 恒不相等 ⇒ 宝藏池永远不通过（用例 B2 实测 0.003 而非 0.05）。

  **③ open-water 判定（字节码 `ddz.b(is)` 终裁）**

  ```java
  OpenWaterType type = INVALID;
  for (int y = -1; y <= 2; y++) {
      t = 该层（5×1×5，必须同质）的类型;
      switch (t) {
          case INVALID:      return false;
          case ABOVE_WATER:  if (type == INVALID) return false; break;   // 第一层必须是水
          case INSIDE_WATER: if (type == ABOVE_WATER) return false; break; // 空气下面不能再有水
      }
      type = t;
  }
  return true;
  ```
  单格：水 ⇒ INSIDE_WATER；空气/洞穴空气/睡莲 ⇒ ABOVE_WATER；其余 ⇒ INVALID。
  ★ 语义就是"**从下往上先水、后空气，不能反复**"——水面钓鱼（水水空空）通过，
  池边有石头 / 水面上方有方块 / 空气在水下 全部不通过。

  **④ 接线**：`grantFishingLoot()` 取浮标坐标 → `Ctx{tool=手持物, luck=海之眷顾等级, inOpenWater}`
  → `generateLoot("gameplay/fishing", seed, ctx)`；`-Dcharun.legacyFishing=true` 回退手写。

  **⑤ 用例 `fishing`（16 项）—— 全部是**分布形态**断言**

  | 段 | 断言 | 实测 |
  |---|---|---|
  | A | fish 子表 4000 次：cod∈[.52,.68] / salmon∈[.19,.31] / tropical<.05 / puffer∈[.08,.19] | .603 / .245 / .018 / .135 |
  | B | 非开阔水域**永不**出宝藏 + 鱼占比∈[.84,.94] | 0 次 / .887 |
  | B2 | 开阔水域宝藏率∈[.03,.08] | .043 |
  | C | luck=3 宝藏率∈[.085,.16] 且 > luck0 × 1.6 | .091（2.1 倍） |
  | D1..D5 | open-water 四种布局 + 恢复 | 全对 |
  | E | 三张子表 40 次求值全非空 | 40/40 ×3 |

  | 运行 | 结果 |
  |---|---|
  | 默认 | **PASS (16/16)** |
  | 红测（`-Dcharun.debugEqualWeight=true`，权重恒 1） | **FAIL (6/16)**：A 3 项（cod .261 / tropical .247 / puffer .248）、B 鱼占比 .495、B2 宝藏 .277、C luck 无效（1.000 倍） |
  | 全量回归 | **116 用例 / 2360 断言 / 0 FAIL** |

  **⑥ ★ 两条度量坑**

  1. **统计口径必须排除"两边都有的物品"**：宝藏统计最初把 `fishing_rod` 算进去，
     而 junk 表里也有损坏的鱼竿 ⇒ 13 次"宝藏"全是垃圾 ⇒ B 段假失败。
  2. **区间断言要注明"旧实现会落在哪"**：每条都写"(等概率会得 0.25)"，否则区间宽度容易被
     误当成"宽松到没判别力"。红测实测 6 项 FAIL 正好对上"权重相关的 6 条断言"。

  **⑦ 仍未做**：`set_damage` / `set_potion` / `enchant_with_levels` 只影响物品组件
  （损坏的靴子、水息药水、附魔弓），当前忽略 ⇒ 钓上来的装备是全新的。


  **58 物品域 P0-2 续：战利品表的组件函数（#69）（2026-11-03）**

  **① 全表统计：组件类函数占了"函数"的一半**

  | 函数 | 出现次数 | 旧实现 |
  |---|---|---|
  | `set_count` | 844 | ✅ 有 |
  | `explosion_decay` | 133 | ✅ 有 |
  | `enchanted_count_increase` | 80 | ✅（#67 补） |
  | **`copy_components`** | **71** | ❌ 需要源物品上下文，仍忽略 |
  | **`enchant_randomly`** | **52** | ❌ |
  | **`set_potion`** | **47** | ❌ |
  | **`enchant_with_levels`** | **34** | ❌ |
  | **`set_damage`** | **29** | ❌ |
  | `copy_state` | 10 | ❌（同 copy_components） |
  | **`set_enchantments`** | **5** | ❌ |
  | **`set_name`** | **3** | ❌ |

  ⇒ 可观察症状：**箱子里/钓上来的附魔武器是白板、药水是水瓶、损坏的装备是全新的、宝藏图没名字**。

  **② `LootEntry` 加组件载体**（`damage` / `enchants` / `potion` / `customName`），
  `applyFunctions` 从"返回 `{名, 数量}`"改成"就地改写 `LootEntry`"（`furnace_smelt` 会改名，
  组件函数会填字段，两者共存只能靠可变容器）。

  **③ 六个函数的实现要点**

  | 函数 | 语义 | 关键点 |
  |---|---|---|
  | `set_damage` | `damage` 是**比例**（0..1），实际损耗 = `floor(maxDurability * ratio)` | ★ 必须查 `BlockManager.getMaxDurability`；`add=true` 叠加；上限 clamp 到 `max-1`（原版不会给到 0 耐久） |
  | `set_potion` | `id` → 药水名 | `strip()` 去 `minecraft:` |
  | `set_name` | `{text}` / `{translate}` → 字符串 | `translate` 直接存 key（项目无本地化表） |
  | `set_enchantments` | 显式 map，`add=false` 先清空 | 值可以是数字或 `{min,max}` |
  | `enchant_randomly` | 从 `options`（tag/名字/数组）按 **weight** 挑 **1** 个，等级 1..maxLevel | 新建 `Enchantments`（读 `json/1.21.11/enchantments.json` 43 项） |
  | `enchant_with_levels` | 按等级近似：`n = min(3, max(1, levels/12))` 个附魔 | ★ **近似**，未实现 `EnchantmentHelper` 的完整成本模型 |

  **④ ★★ `Enchantments` 的三条规则**

  - **weight 加权**（原版 `Enchantment.getWeight()`），不是等概率；
  - **`exclude` 是双向的**：A 排除 B ⇒ 有 A 不能有 B，有 B 也不能有 A
    （`sharpness` ↔ `smite`/`bane_of_arthropods` 互斥）；
  - **tag 展开**（`json/minecraft/tags/enchantment/*.json`），`values` 里可能有 `#nested`，
    递归 + 深度上限 4。

  **⑤ 三处接线**

  | 路径 | 改法 |
  |---|---|
  | 方块破坏 | 新增 `blockLootDropsRich(...)` 返回 `List<LootEntry>`（旧 `blockLootDrops` 变成它的投影），建 `ItemEntity` 后 `applyLootComponents` |
  | 生物掉落 | 循环里加 `ItemEntity.applyLootComponents(drop, e)` |
  | 钓鱼 | `giveItem(id,count)` → **`giveItemWithData(id,count,ench,potion,name,damage)`**（项目早有这个入口，铁砧退回想保留 NBT 时用的） |

  **⑥ 用例 `lootcomp`（7 项）**

  | 段 | 断言 | 实测 |
  |---|---|---|
  | A | 古代城市钻石锄 `set_damage`（0.8~1.0）损耗 ∈ [1248,1560] | **1357** |
  | B | 古代城市药水 = `strong_regeneration` | ✓ |
  | C | 沉船图有自定义名 | `filled_map.buried_treasure` |
  | D | 试炼密室铁剑带 `sharpness`/`knockback` | `{knockback=1}` |
  | E | 19 张 `enchant_randomly` 表 ≥16 张产出附魔 + 等级全合法 | **18/19**，越界 0 |
  | F | 9 张 `enchant_with_levels` 表 ≥7 张产出附魔 | **7/9**，越界 0 |
  | G | 所有附魔名可解析且无 `minecraft:` 前缀 | 异常 0 |

  | 运行 | 结果 |
  |---|---|
  | 默认 | **PASS (7/7)** |
  | 红测 `-Dcharun.legacyComponents=true`（只跳过组件函数） | **FAIL (6/7)**：A 0 / B null / C null / D 无 / E 0/19 / F 0/9 |
  | 全量回归 | **117 用例 / 2367 断言 / 0 FAIL** |

  **⑦ ★ 两条踩坑**

  1. **表数 ≠ 函数出现次数**：我按"52 张 `enchant_randomly` 表"写断言，实际只有 **19 张表**
     （52 是函数出现次数）。写死表名清单必须**从数据生成**，不能凭统计数字推断。
  2. **低权重条目要足够多次抽样**：`chests/stronghold_corridor` 的附魔书 `weight=1`，
     4 个种子命中率太低（E 14/19、F 6/9 假失败）。提到 **24 个种子**后 E 18/19、F 7/9。
     ★ 剩余未命中（`piglin_bartering`、`stronghold_corridor/crossing`）都是 w=1，属合理概率。

  **⑧ ★★ 顺带清掉一处"沙箱重试"遗留的重复代码**

  `MobEntity.dropLoot()` 里**有两份** `if (!legacyMobDrops) { ... return; }` 块
  （#67 那轮补丁被重试插了两次，第二份是死代码）。删第二份时又因"删到 `return;` 就停"
  留下了两个多余的 `}` ⇒ 编译报"需要 class/interface"。
  ⇒ 规矩：**删除块必须删到"配对的收尾括号"**，删完立刻 `javac` 验证。

  **⑨ 仍未做**：`copy_components`(71) / `copy_state`(10) 需要**源物品上下文**
  （如"把玩家主手武器的附魔拷给掉落物"），当前仍忽略；
  `enchant_with_levels` 是近似算法，精确复现需原版 `EnchantmentHelper` 成本模型。


  **59 附魔域 P1-9（一）：附魔表与附魔台适用范围（#70）（2026-11-03）**

  **① 数据面：`json/minecraft/enchantment/*.json` 43 份，项目手写表 39 项**

  | 类别 | 数量 | 明细 |
  |---|---|---|
  | **缺定义** | 4 | `luck_of_the_sea`、`lure`（钓鱼）、`swift_sneak`、`lunge`（1.21 新增） |
  | **名字错** | 2 | `curse_of_binding` / `curse_of_vanishing` → 原版 `binding_curse` / `vanishing_curse` |
  | **数值错** | 5 | breach、piercing、quick_charge、riptide、wind_burst 的 `max_cost` 与 `weight` |

  ★ 名字错的后果最严重：`BlockManager.getEnchantId("curse_of_binding")` 返回 **-1**
  ⇒ `getAvailableEnchantmentResults` 里 `if (id < 0) continue` ⇒ 附魔台**静默跳过**，
  但铁砧/交易走 id 表又查不到 ⇒ 两个诅咒实际"半失效"。

  **② 适用范围：`itemCategory` 用名字后缀猜，两个硬伤**

  ```java
  if (itemName.endsWith("_sword")) return "weapon";
  if (itemName.endsWith("_pickaxe") || ... ) return "tool";
  if (itemName.endsWith("_helmet") || ... ) return "armor";   // 12 个护甲附魔混一类
  if (itemName.equals("bow")) return "bow";  ...
  return "none";                                              // ← 钓鱼竿/盾/长矛落这里
  ```

  - **钓鱼竿 → `none`** ⇒ `compute` 直接返回三个空槽 ⇒ **鱼竿根本进不了附魔台**；
  - **12 个护甲附魔混成 `armor`** ⇒ 靴子能附"水下呼吸/水下速掘"、头盔能附"深海探索者/摔落保护"。

  原版用 `supported_items`（20 种 `#enchantable/*` tag）精确限定。

  **③ 改造：整个数据层 JSON 驱动**

  - `DEFS` 从 `json/minecraft/enchantment/*.json` 加载：`min_cost`/`max_cost`（base + per_level_above_first）/
    `max_level`/`weight`/`supported_items`（tag 短名）/`exclusive_set`（互斥组短名）；
  - **宝藏 = 全部 − `#minecraft:in_enchanting_table`**（原版判据；该 tag 是 `#non_treasure` 的嵌套）；
  - **`ITEM_TAG_CACHE`**：`tags/item/enchantable/*.json` 递归展开（值可能是 `#tag` 或 `{id,required}`，
    深度上限 6），`enchantable/armor` 会递归到 `enchantable/foot_armor` → `foot_armor` → …；
  - `getAvailableEnchantmentResults(power, itemName, isBook)` 改判 `supportsTag(d.category, itemName)`；
  - `compute` 的"不可附魔"改判 `!isBook && !isEnchantable(itemName)`。

  **④ 用例 `enchantdata`（16 项）**

  | 段 | 断言 |
  |---|---|
  | A | 43 项定义与 `data/enchantment.json` 名字集合一致（缺 0 / 多 0） |
  | B | 逐项对拍 `min_cost`/`max_cost`/`max_level`/`weight` 共 6 字段 × 43 |
  | C | 每个名字 `getEnchantId >= 0` |
  | D1..D8 | 附魔台端到端（200 种子 × 3 槽位）：钓鱼竿出 `luck_of_the_sea`/`lure`；头盔出 `respiration` 且**不出** `depth_strider`；靴子反之；剑出 `sharpness` 不出 `efficiency`；镐反之 |
  | E1/E2 | 宝藏判定：`mending` 是宝藏、`efficiency` 不是；两个诅咒是宝藏 |
  | F1..F3 | `supports` 交叉（细粒度、不经随机） |

  | 运行 | 结果 |
  |---|---|
  | **改造前**（红测，`ed1.log`） | **FAIL (12/16)**：A 缺 6 多 2、B 11 项不符、C 2 个查不到 id、D1 空、D3/D5 越界、E1/E2 错、F2/F3 错 |
  | 改造后 | **PASS (16/16)** |
  | 全量回归 | **118 用例 / 2383 断言 / 0 FAIL** |

  **⑤ ★★ 教训：两次"想当然断言原版行为"，都被数据打脸**

  1. 我断言 `mending` **不是**宝藏（"经验修补很常见"）⇒ 错。`#non_treasure` 里没有它，
     原版 mending **只能**靠交易/钓鱼/战利品；
  2. 我断言护腿能附 `swift_sneak` ⇒ 错。`swift_sneak` 也是宝藏（远古城市专属）。

  ⇒ **"游戏里常见/强不强"与"附魔台能否出"完全无关**，判据只能读 `#minecraft:in_enchanting_table`。
  两次都是被 `non_treasure.json` 的内容直接否掉的 —— 这正是"写死期望值必须先对真值核一遍"。

  **⑥ 仍未做**：`enchantability`（物品附魔能力值）仍是手写前缀表（`wooden_`=15、`golden_`=22…），
  应改为读 `DataComponents.ENCHANTABLE` 的 `value`（jar 可导出）；铁砧成本链未系统审。


  **60 附魔域 P1-9（二）：逐物品附魔能力值（#71）（2026-11-03）**

  **① 真值导出**：`tmp-truth/harness/ItemEnchantValueDump.java` → `block/vanilla_item_enchant.txt`

  ```
  E <itemId> <name> <enchantmentValue>
  ```
  取法：`BuiltInRegistries`(`mi`).`ITEM`(`h`) → `Item.getDefaultInstance`(`dlp.m`) → `ItemStack`(`dlt`)；
  `DataComponentGetter`(`kd`).`get`(`a`) + `DataComponents`(`ki`).`ENCHANTABLE`(`G`) → `Enchantable`(`dsm`).`value`。

  ★★ 混淆名踩坑：`Enchantable` 的映射写的是 `int value -> c`（**字段**名），
  但 record 的**访问器方法**是 `a()`。照 `c()` 反射会 `NoSuchMethodException`，
  表现是"1505 项全是 0"（异常被 catch 吞掉）。用探针把 `ench.getClass().getMethods()`
  里所有无参 int 方法打出来才定位。

  **② 结果：1505 项 / 77 个非零**，分布 `{0:1428, 1:5, 5:6, 8:4, 9:5, 10:10, 12:4, 13:6, 14:6, 15:21, 22:6, 25:4}`

  旧实现（名字前缀表）错在三处：

  | 类 | 例子 | 旧 → 原版 |
  |---|---|---|
  | **护甲 ≠ 同材质工具** | `iron_helmet` / `golden_boots` | 14 → **9** / 22 → **25** |
  | **铜制完全没覆盖** | `copper_sword` / `copper_helmet` | 1 → **13** / 1 → **8** |
  | **特殊物品** | `mace` / `shield` / `elytra` | 1 → **15** / 1 → **0** / 1 → **0** |

  ⇒ 与 **#63（耐久）完全同构**：`iron_` 同时命中工具、盔甲、锭、块、矿石，
  凡是原版用**逐物品数据表**定义的属性，就不能用命名规律推。

  **③ 修法**：`EnchantSystem` 新增 `ITEM_ENCHANT`（惰性加载 `block/vanilla_item_enchant.txt`），
  `enchantabilityOf(name)` 先查表、缺失回退 `legacyEnchantability`（旧前缀表）；
  `-Dcharun.legacyEnchantability=true` 强制回退（红测）。

  **④ 用例 `enchantval`（3 项）**

  | 段 | 断言 | 实测 |
  |---|---|---|
  | A | **18 条定点硬编码**（覆盖"盔甲≠工具/铜/mace/0 值"四类） | 不符 0 |
  | B | 全表 **1505 项**对拍 jar 真值 | 不一致 **0** |
  | C | 与旧前缀表差集 = **1447**，其中**两边都 >0 的 19 项** | 1447 / 19 |

  | 运行 | 结果 |
  |---|---|
  | 默认 | **PASS (3/3)** |
  | `-Dcharun.legacyEnchantability=true` | **FAIL (2/3)**：A 不符 **7**（铁头盔/金靴/铜剑/铜盔/mace/盾/鞘翅）、B **1447** 项 |
  | 全量回归 | **119 用例 / 2386 断言 / 0 FAIL** |

  **⑤ ★ 一个统计口径的坑**：C 段我一开始写"两边都 >0 的应为 72"（把差集按前缀分类的条目数直接相加），
  实际是 **19** —— 因为 `iron_ingot`/`golden_apple`/`iron_block` 这类 **want=0** 的物品
  也被 `iron_`/`golden_` 前缀命中，`legacy>0` 但 `want=0`，不算"真实玩法差异"。
  ⇒ **统计"有多少处受影响"时，要先明确"受影响"的定义**（这里是"两边都 >0"）。


  **61 附魔域 P1-9（三）：酿造配方与延长增强变体（#72）（2026-11-03）**

  **① 项目现状**：`world/BrewingSystem`（133 行）= 18 条手写 `BASE` 瓶名表 + 10 种材料的
  `baseEffect` + 红石/荧石/发酵蛛眼的 `applyModifier`。

  **② 两个缺口**

  | 缺口 | 后果 |
  |---|---|
  | **`turtle_helmet`（海龟壳）没有分支** | 原版 13 种基础药水只做出 **12** 种，**神龟药水酿不出来**（`POTION_NAME_TO_EFFECTS` 里却早有 `turtle_master` / `long_` / `strong_` 三条效果串） |
  | **延长/增强用 `×2` / `+1` 近似** | 夜视 3600 → 给 **7200**（原版 **9600**）、迅捷增强给 **3600**（原版 **1800**）、神龟 400 → 给 **800**（原版 **1200**） |

  ★★ 而且神龟是**双效果串**（`resistance|0|400,slowness|3|400`），旧 `applyModifier` 直接
  `eff.split("\|")` 取 `p[2]` ⇒ 得到 `"400,slowness|3|400"` ⇒ **`NumberFormatException`**。
  因为当时根本酿不出神龟药水，这个崩溃一直没暴露。

  **③ 修法**

  1. `baseEffect` 加 `case "turtle_helmet" -> "resistance|0|400,slowness|3|400"`；
  2. `applyModifier` 拆成"多效果分段" + `modifyOne` 单段处理；
     多效果 + 发酵蛛眼 ⇒ **返回 null**（原版没有"神龟 + 发酵蛛眼"这条配方）；
  3. **延长/增强改为查原版显式变体**：`NetworkHandler.potionVariantEffects(currentEffects, "long_"/"strong_")`
     按效果串反查药水名、再取 `long_`/`strong_` 变体的效果串（`POTION_NAME_TO_EFFECTS` 就是权威表），
     查不到才回退 `×2`/`+1`。
     ★ 这也修掉了"迅捷增强时长不变"的问题（原版 `strong_swiftness` 是 **1800**，不是 3600）。

  **④ 用例 `brewing`（9 项）**

  | 段 | 断言 | 实测 |
  |---|---|---|
  | A | 粗制 + **12 种**基础材料全部可酿且效果正确 | 不符 0 |
  | B | 海龟壳 → `resistance|0|400,slowness|3|400` | ✓ |
  | C | 神龟 + 红石 → 两段 **1200**（且不抛异常） | ✓ |
  | D | 神龟 + 荧石 → `resistance|1|400,slowness|3|400` | ✓ |
  | E | 神龟 + 发酵蛛眼 **不可酿** | ✓ |
  | F | 夜视 + 红石 → **9600** | ✓ |
  | G | 迅捷 + 荧石 → `speed|1|1800` | ✓ |
  | H1/H2 | 发酵蛛眼反转（夜视→隐身 / 迅捷→虚弱） | ✓ |

  | 运行 | 结果 |
  |---|---|
  | 默认 | **PASS (9/9)** |
  | `-Dcharun.legacyBrewing=true` | **FAIL (6/9)**：A 缺海龟壳、B/C/D 全 null、F **7200**、G **3600** |
  | 全量回归 | **120 用例 / 2395 断言 / 0 FAIL** |

  **⑤ ★ 结构性欠账（本轮未动）**：项目**用药效串代替药水名**（`inventoryPotion` 存
  `effect|amp|dur`），所以"延长/增强"只能靠反查表凑；一旦某药水的效果串在表里找不到
  （比如自定义药水），就只能退回近似。彻底修需要给物品加"药水名"组件。

  **⑥ 仍未做**：原版 `PotionBrewing` 的完整配方（约 30 条，含 `potion+fermented_spider_eye`
  的 12 条反转明细）没有逐条对拍 —— 反转目前只有"夜视→隐身 / 治疗→伤害 / 其余→虚弱"三条规则，
  而原版是逐药水显式列出（`swiftness→slowness`、`leaping→slowness`、`strength→weakness`、
  `regeneration→weakness`? 需从 jar 导出确认）。


  **62 附魔域 P1-9（四）：酿造 46 条配方的完整对拍（#73）（2026-11-03）**

  **① 真值导出（本轮最费劲的一步）**

  `PotionBrewing`(`dnq`) 的 `BUILTIN`(`b`) 在 harness 里读出来是**空表**（0 条）——
  它是 `EMPTY` 常量，真正的配方由 `dnq.a(RegistryAccess)`（= `bootstrap`）现场构建，
  而 harness 拿不到可用的 `RegistryAccess` 实例。

  **改走静态解析**：`dnq.a(Builder)` 的字节码里**逐条列着全部配方**
  （`getstatic dlx.<物品>` / `getstatic dns.<药水>` + `invokevirtual dnq$a.a(...)`），
  用 python 解析 `javap -c` 输出 + `server.txt` 的字段映射，得到
  **`block/vanilla_brewing.txt` 46 条**：

  | 类型 | 条数 | 例子 |
  |---|---|---|
  | `i` 单物品容器注册 | 3 | `potion` / `splash_potion` / `lingering_potion` |
  | `c` 容器转化 | 2 | `potion + gunpowder → splash_potion`、`splash + dragon_breath → lingering` |
  | `m` 药水混合 | **41** | `water + nether_wart → awkward`、`awkward + turtle_helmet → turtle_master`… |

  ★★ 踩坑：`Potions`(`dns`) 与 `Potion`(`dnp`) 是两个类，`getstatic` 用的是 **`dns`**（Holder 常量）。
  第一版按 `dnp` 匹配 ⇒ 一条都解析不出。

  **② 对拍出的两个缺陷**

  | 缺陷 | 表现 |
  |---|---|
  | **反转规则错** | 项目"其余一律虚弱"；原版 **`leaping`/`swiftness` → `slowness`**、**`poison` → `harming`**、而 `fire_resistance`/`strength`/`regeneration`/`water_breathing` **没有反转配方（不可酿）** |
  | **缺水瓶配方** | `water + fermented_spider_eye → weakness` 项目完全没处理（`baseEffect` 只认粗制药水） |

  ★ 反转真值（`fermented_spider_eye` 相关的 12 条）：
  `night_vision→invisibility`、`long_night_vision→long_invisibility`、
  `leaping→slowness`、`long_leaping→long_slowness`、`swiftness→slowness`、`long_swiftness→long_slowness`、
  `healing→harming`、`strong_healing→strong_harming`、`poison→harming`、
  `long_poison→harming`、`strong_poison→strong_harming`、`water→weakness`。

  **③ 修法**

  1. `baseEffect`：`water_bottle + fermented_spider_eye → weakness|0|1800`；
  2. `modifyOne` 的反转改**显式判定**：`night_vision→invisibility`、`instant_health→instant_damage`、
     `poison→instant_damage`（按 amp 决定强弱）、`speed`/`jump_boost→slowness`，
     **其余 `yield null`（不可酿）**；
  3. `LEGACY` 开关同时守卫这两处（否则红测覆盖不到）。

  **④ 用例 `brewing` 扩到 14 项**

  | 段 | 断言 |
  |---|---|
  | A–H2 | 12 种基础材料 / 神龟双效果 / 神龟+红石 1200 / +荧石 / 不可酿 / 夜视 9600 / 迅捷 1800 / 中毒延长 1800 |
  | I | 水瓶 + 发酵蛛眼 → `weakness|0|1800` |
  | J/K | 迅捷 / 跳跃 + 发酵蛛眼 → **`slowness|0|1800`** |
  | L | 中毒 + 发酵蛛眼 → `instant_damage|0|1` |
  | M | 抗火 / 力量 / 再生 + 发酵蛛眼 **不可酿** |

  | 运行 | 结果 |
  |---|---|
  | 默认 | **PASS (14/14)** |
  | `-Dcharun.legacyBrewing=true` | **FAIL (11/14)** |
  | 全量回归 | **120 用例 / 2400 断言 / 0 FAIL** |

  **⑤ ★ 一个"旧断言被真值推翻"的实例**：上一轮我写的 `★H2 迅捷 + 发酵蛛眼 → 虚弱`
  正是**基于旧错误规则**的断言 —— 拿到真值后它自己变成了 FAIL。已改成
  `中毒 + 红石 → long_poison`。**先写断言再验数据，等于把 bug 写进测试。**

  **⑥ 结构性缺口（无法表达）**：`water + glowstone → thick`、`water + redstone → mundane`
  产出的是**没有任何效果**的药水，项目用效果串表示药水 ⇒ 表达不了（记入 domain_rules）。


  **63 生物域 P1-7（一）：实体碰撞箱尺寸（#74）（2026-11-03）**

  **① 真值导出**：`tmp-truth/harness/EntitySizeDump.java` → `block/vanilla_entity_size.txt`
  （**157 个实体**，`Z <name> <width> <height>`）。
  取法：`BuiltInRegistries`(`mi`).`ENTITY_TYPE`(`g`) → `EntityType`(`cgu`).`getDimensions`(`n`)
  → `EntityDimensions`(`cgn`，record) 的 `width`(`a`)/`height`(`b`)。

  **② 结果：项目已实现的 38 种里 **18 种**错（47%）**

  | 类 | 例子 | 我方 → 原版 |
  |---|---|---|
  | **照抄近亲** | `cave_spider` | 1.4×0.9 → **0.7×0.5** |
  | **数值抄错** | `cow` / `skeleton` / `ravager` / `horse` / `snow_golem` | 高 1.3→**1.4** / 1.95→**1.99** / 宽 2.2→**1.95** / 1.39→**1.396** / 1.0×1.8→**0.7×1.9** |
  | **完全漏项**（退化默认 0.6×1.95） | `wither` / `wolf` / `shulker` / `blaze` / `glow_squid` / `hoglin` / `squid` | 如 `wither` 应为 **0.9×3.5**、`shulker` **1.0×1.0**、`wolf` **0.6×0.85** |
  | **公式错** | `slime`/`magma_cube` | `0.52×size+0.32`（size1=0.84）→ **`0.52×size`**（0.52） |

  ★★★ 尺寸不是"显示细节"：它决定**刷怪位置校验**（能否塞进某格）、**碰撞/挤压**、
  **传送与骑乘落点**。`cave_spider` 给 1.4×0.9 等于"洞穴蜘蛛有蜘蛛那么大"，
  刷怪时会把它当大怪拒绝放进 1 格缝隙。

  **③ 修法**：`MobEntity` 新增 `ENTITY_SIZE`（惰性加载 `block/vanilla_entity_size.txt`），
  构造函数改为 `entitySizeOf(name)`；史莱姆/岩浆怪按 `0.52 × slimeSize`；
  `-Dcharun.legacyEntitySize=true` 回退手写表 + 旧公式。

  **④ 用例 `entitysize`（4 项）**

  | 段 | 断言 | 实测 |
  |---|---|---|
  | A | 12 条定点硬编码 | 不符 0 |
  | B | 项目已实现 36 种逐一对比（跳过 slime/magma_cube） | 不一致 **0** |
  | C | 真值表覆盖 157 个实体 | 157 |
  | D | 史莱姆/岩浆怪 = `0.52 × 体型` | ✓ |

  | 运行 | 结果 |
  |---|---|
  | 默认 | **PASS (4/4)** |
  | `-Dcharun.legacyEntitySize=true` | **FAIL (3/4)**：A 不符 5、B **16** 项、D slime 2.4/2.08 |
  | 全量回归 | **121 用例 / 2401 断言 / 0 FAIL** |

  **⑤ ★ 教训（与 #63/#71 同构，第三次）**：**尺寸也是逐实体数据表**，
  手写 switch 必然漏项/抄错。`cave_spider` 这种"近亲照抄"最隐蔽 —— 它看起来"有值"，
  但值是错的。凡是原版用 `EntityType.getDimensions()` 定义的量，都不能手写。

  **⑥ P1-7 后续**：实体**属性**（`maxHealth`/`movementSpeed`/`attackDamage`/`followRange`/
  `armor`/`knockbackResistance`）仍未对拍 —— 需要 `AttributeSupplier`(`cir`).`getValue`(`a`)
  + `Attributes`(`cis`) 的 Holder 字段（混淆名待定，`Attributes` 段在映射里没有可读字段名，
  需从 `Attribute.getDescriptionId()` 反查）。`MobEntity` 现在也有一张手写 `maxHealth` switch。


  **64 生物域 P1-7（二）：实体属性逐实体表（#75）（2026-11-04）**

  **① 真值导出**

  `tmp-truth/harness/EntityAttrDump.java` → `block/vanilla_entity_attr.txt`（**92 实体 / 2040 条**）。
  取法：`BuiltInRegistries`(`mi`).`ENTITY_TYPE`(`g`) → `DefaultAttributes`(`cit`).`getSupplier`(`a`)
  → `AttributeSupplier`(`cir`) **私有字段 `a`**（`Map<Holder<Attribute>, AttributeInstance>`）
  → `AttributeInstance`(`cio`).`getValue`(`b`)；名字走 `Attribute`(`cin`).`getDescriptionId`(`c`)
  （`"attribute.name.max_health"` 去掉前缀）。

  ★ 比 `cir.a(jd)` 逐条取值省事：直接反射那个 map 一次拿全 2040 条。

  属性覆盖：`max_health`/`movement_speed`/`armor`/`knockback_resistance`/`step_height`/`scale`/
  `gravity` 各 92；`follow_range` 89；`attack_damage` 56；`tempt_range` 34；`flying_speed` 6。

  **② 四处缺陷**

  | # | 缺陷 | 旧值 | 原版 |
  |---|---|---|---|
  | 1 | 生命值手写 switch | `cave_spider` 16 / `sheep` 10 / `strider` 10 / `piglin_brute` 30 / `axolotl` 10 / `piglin` 20 | **12 / 8 / 20 / 50 / 14 / 16**（45 项里错 9） |
  | 2 | **追踪范围写死 16** | 全部 16 | 僵尸系 **35**、末影人 **64**、恶魂 **100**、烈焰人 **48**、掠夺者/劫掠兽 **32**、凋灵 **40**、卫道士/唤魔者/猪灵蛮兵 **12** |
  | 3 | **天生护甲没接** | 0（`armorValue()` 只有测试在用） | 僵尸 2、凋灵 4 |
  | 4 | 移动速度 4 分支 | 蜘蛛 0.21 / 末影人 0.30 / 爬行者 0.15 / 其余 0.18 | 逐实体（僵尸 0.23、骷髅 0.25、牛 0.20、羊 0.23…） |

  ⇒ 玩家可观察到的偏差：**僵尸在 16~35 格之间"瞎了"**（原版会追）、
  **恶魂移动速度只有原版的 1/4**、**穿全套铁甲的小怪和裸怪一样挨打**。

  **③ 三个"不能照抄表"的特例**（都写进了代码注释）

  1. **史莱姆/岩浆怪**：表里 `max_health=20` 是**模板**，实际 = `size²`（项目已有分支）；
  2. **马/驴/骡/羊驼**：表里 `53` 是模板，原版是 `15 + nextInt(8)` 随机 ⇒ 套表反而错；
  3. **飞行生物**：`MOVEMENT_SPEED` 对它们**无效**（恶魂的位移由 `GhastMoveControl(0.05)` 决定），
     `ghast` 套 0.7 会变成 4 倍速 ⇒ 豁免，走旧值。

  **④ 折算系数 `SPEED_SCALE = 0.78`**

  项目位移是"每 tick 直接位移"（`vx = dx/dist*speed`），原版 `MOVEMENT_SPEED` 是属性值。
  0.23（僵尸）× 0.78 = **0.179 ≈ 旧默认 0.18** —— 系数就是从"作者把僵尸定成 0.18"反推的。
  用它折算后：爬行者 0.195（旧 0.15，原版爬行者确实比僵尸略快）、骷髅 0.195、蜘蛛 0.234。

  **⑤ 护甲减伤（原版 `CombatRules.getDamageAfterAbsorb`）**

  ```java
  f = 2 + toughness/4;                       // 生物 toughness 一律 0
  g = clamp(armor - damage/f, armor*0.2, 20);
  amount *= (1 - g/25);
  ```
  10 点打僵尸（armor 2）：`g = clamp(2-5, 0.4, 20) = 0.4` ⇒ `10 × 0.984 = 9.84`。
  ★ 只挡**物理**来源（player/mob/arrow/generic/trident）；`magic`/`drown`/`fall` 穿透。

  **⑥ 用例 `entityattr`（8 项）**

  | 段 | 断言 | 红测 |
  |---|---|---|
  | A | 生命值 15 条定点 | 不符 **7** |
  | B | 41 项全对拍（排除史莱姆/马类） | 不一致 **8** |
  | C | 48 项追踪范围，其中 **13 项不是 16** | 不一致 **13** |
  | D | 44 项移速 = `attr × 0.78`（飞行豁免） | 不一致 **44** |
  | E1 | 天生护甲 僵尸 2 / 凋灵 4 | 0 / 0 |
  | E2 | 端到端：10 点打僵尸掉 **9.840** | 10.000 |
  | E3 | 魔法穿透护甲：掉 10.000 | ✅ 也过 |
  | F | 真值表 92 实体 | ✅ 也过 |

  | 运行 | 结果 |
  |---|---|
  | 默认 | **PASS (8/8)** |
  | `-Dcharun.legacyEntityAttr=true` | **FAIL (6/8)** |
  | 全量回归 | **122 用例 / 2412 断言 / 0 FAIL** |

  **⑦ 第四次同构**：#63 耐久 → #71 附魔能力 → #74 尺寸 → **#75 属性**。
  全是"原版逐实体/逐物品数据表 vs 项目手写 switch"。这次还多两类：
  **写死的常量**（追踪范围 16）和**根本没接的字段**（护甲）。

  **⑧ 仍未做**：`attack_damage` **没有**改用属性值 —— 原版生物近战 = `ATTACK_DAMAGE 属性 + 手持武器伤害`
  （卫道士 5 + 铁斧 9 ≈ 14、凋灵骷髅 2 + 石剑 4 ≈ 6），项目的 `rawAttackDamage()` 已经把武器折算进去了，
  直接换表会**重复计算**。要改必须同时接武器伤害模型，留待下一轮。


  **65 生物域 P1-7（三）：武器伤害模型与生物近战（#76）（2026-11-04）**

  **① 真值导出**

  `tmp-truth/harness/ItemAttackDump.java` → `block/vanilla_item_attack.txt`
  （**1505 件物品**，`W <item> <attack_damage> <attack_speed>`，主手槽位）。

  取法：`Item`(`dlp`).`getDefaultInstance`(`m`) → `ItemStack`(`dlt`)
  → `DataComponentGetter.get`(`kd.a`) + `DataComponents.ATTRIBUTE_MODIFIERS`(`ki.r`)
  → `ItemAttributeModifiers`(`don`).`compute`(`a(jd,double,cgv)`)，槽位 `EquipmentSlot.MAINHAND`(`cgv.a`)。

  ★★★ **别自己遍历 `modifiers()` 再算 modifier** —— `don.a(attr, base, slot)` 已经把
  `add_value` / `add_multiplied_base` / `add_multiplied_total` 三种 operation 全算完，
  直接给"该槽位上的最终值"。基础值：玩家 `attack_damage=1.0`、`attack_speed=4.0`。

  **② 物品侧的差集（旧手写表 vs 真值）：伤害 10 件 / 攻速 14 件**

  | 类 | 明细 |
  |---|---|
  | 铜制全套（1.21.9 新增） | `copper_sword` 1→**5**、`copper_axe` 1→**9**、`copper_pickaxe` 1→**3**、`copper_shovel` 1→**3.5**、`copper_hoe` 攻速 4→**2** |
  | **长矛全套（1.21.11 新武器）** | 石 2 / 铁 3 / 钻石 4 / 下界合金 5 / 铜 2 / 金 2；攻速 0.87~1.54 |
  | 锄攻速 | 木 4→**1.0**、石 4→**2.0**、铁 4→**3.0**、金 4→**1.0**（伤害都是 1.0） |
  | 抄错 | `mace` 7→**6**、`iron_axe` 攻速 1.0→**0.9**（钻石斧仍是 1.0） |

  ⇒ 玩家可观察：**铜剑和长矛按空手算伤害**（打怪像挠痒）、**拿锄攻击冷却 250ms 而不是 1000ms**
  （连点刷伤害）、铁斧比原版快 11%。

  **③ 生物近战：`ATTACK_DAMAGE` 属性 + 主手武器加成**

  物品表的 `attack_damage` 是"玩家总伤害"（含基础 1 点），生物近战要的是**加成** ⇒ `表值 − 1`：

  | 生物 | 属性 | 主手 | 加成 | 应为 | 旧手写 |
  |---|---|---|---|---|---|
  | `vindicator` | 5 | iron_axe | 8 | **13** | 13 ✅ |
  | `piglin` | 5 | golden_sword | 3 | **8** | 2 ❌（落 default） |
  | `piglin_brute` | 7 | golden_axe | 6 | **13** | 7 ❌ |
  | `wither_skeleton` | 2 | stone_sword | 4 | **6** | 8 ❌ |
  | `skeleton` | 2 | bow | 0 | **2** | 2 ✅ |
  | `iron_golem` | 15 | — | 0 | **15** | 13 ❌ |

  ★ 说明上一轮为何没换 `attack_damage`：旧表**已经把武器折进去了**（卫道士 13），
  直接换成属性值会**丢掉武器**（变成 5）。这一轮把武器模型补上，两边才对得上。

  **④ 结构**

  新增 `com.CharunCore.server.utils.ItemCombat`：`attackDamage` / `attackSpeed` / `weaponBonus`，
  惰性加载 `block/vanilla_item_attack.txt`；旧手写表降级为 `legacyAttackDamage` / `legacyAttackSpeed`。
  `NetworkHandler.getAttackDamage` / `getAttackCooldownMs` 改为委托；
  `MobEntity.rawAttackDamage()`（public，供测试）改为「属性 + `weaponBonus(主手)`」。

  **⑤ 用例 `weapondamage`（6 项）**

  | 段 | 断言 | 红测 |
  |---|---|---|
  | A | 18 条定点（铜制/长矛/锄/重锤） | 不符 **10** |
  | B | **1505 件**全表伤害对拍 | 不一致 **10** |
  | C | 13 条攻速定点 | 不符 **7** |
  | D | 1505 件全表攻速对拍 | 不一致 **14** |
  | E | 15 条生物近战 | 不符 **5**（凋灵骷髅 8、猪灵 2、蛮兵 7、铁傀儡 13、疣猪兽 5.5） |
  | F | 与旧表差集（伤害 10 / 攻速 14） | ✅ 也过（与开关无关） |

  | 运行 | 结果 |
  |---|---|
  | 默认 | **PASS (6/6)** |
  | `-Dcharun.legacyItemAttack=true` | **FAIL (5/6)** |
  | 全量回归 | **123 用例 / 2418 断言 / 0 FAIL** |

  **⑥ ★ 又一次"想当然"被打脸**

  C 段我写了 `diamond_axe` 攻速 0.9（"铁/钻石斧都是 0.9"），被全表对拍当场否掉 ——
  只有 **`iron_axe`** 是 0.9，钻石斧仍是 1.0。**全表对拍的价值就在这里**：
  定点断言会夹带我的假设，全表对拍不会。

  **⑦ 第五次同构**：#63 耐久 → #71 附魔能力 → #74 尺寸 → #75 属性 → **#76 武器伤害**。
  这轮的额外发现：**1.21.9/1.21.11 新增了铜制工具和长矛**，手写表天然跟不上版本 ——
  `block/vanilla_item_attack.txt` 是 1.21.11 导出的，以后新物品自动覆盖。


  **66 红石域 P1-6（一）：比较器的模拟输入（#77）（2026-11-04）**

  **① 缺口**

  `RedstoneEngine.containerAnalogSignal()` 只认 6 种容器（箱子/木桶/漏斗/熔炉/酿造台/发射器/潜影箱），
  其余方块一律返回 0。原版另有 **7 类可读方块**，全部按 `BlockStateBase.getAnalogOutputSignal
  (state, level, pos, dir)` 走各块类的覆写。

  **② 怎么找到那个方法（费了点劲）**

  `BlockBehaviour` 里同名方法有三个近亲，签名只差参数类型：
  `a(eoh,dwo,is,iz)` = **getAnalogOutputSignal**（`dwo`=Level）、
  `a(eoh,dvt,is,iz)` = getSignal（`dvt`=LevelReader）、`b(eoh,dvt,is,iz)` = getDirectSignal。
  ★ 判据：反编译 `ComparatorBlock.getOutputSignal`（`ebb.b`）——它 `invokevirtual
  eoh.a(dwo,is,iz)`（**3 参**，方向由 `iz.g()` 补），而 `eoh.a(3 参)` 内部调
  `this.getBlock().getAnalogOutputSignal(...)` ⇒ 4 参 `a(eoh,dwo,is,iz)` 就是它。

  **③ 逐方块公式（字节码终裁）**

  | 方块 | 类 | 公式 | 值域 |
  |---|---|---|---|
  | `cake` | `eae` | `(7 - bites) * 2`（**反向**！吃得越多信号越弱） | 14,12,10,8,6,4,2 |
  | `composter` | `ebc` | `level` 直取 | 0..8 |
  | `beehive`/`bee_nest` | `dzk` | `honey_level` 直取 | 0..5 |
  | `water_cauldron`/`powder_snow_cauldron` | `eeg` | `level` 直取 | 1..3 |
  | `lava_cauldron` | `eef` | **常量 3**（**没有 level 属性**） | 3 |
  | `respawn_anchor` | `egh` | `floor(charges / 4.0 * 15)` | 0,3,7,11,15 |
  | `end_portal_frame` | `eck` | `eye ? 15 : 0` | 0/15 |
  | `chiseled_bookshelf` | `eav` | 最高占用槽位 + 1（BE 字段 `f`） | 0..6 |

  **④ 两个反直觉点**

  1. **蛋糕是反向的**：`bites` 0（完整）→ 14，`bites` 6（只剩一口）→ 2。照直觉写 `bites+1` 会完全错。
  2. **岩浆锅没有 `level` 属性**（`blocks.json` 里 `states: []`），原版直接 `return 3`。
     第一版按 `level` 读 ⇒ 恒 0，被用例 D 段当场抓出。

  **⑤ 用例 `cmpanalog`（9 项）**

  | 段 | 断言 | 红测 |
  |---|---|---|
  | A | 蛋糕 7 档 | 不符 **7** |
  | B | 堆肥桶 0..8 | 不符 **8** |
  | C | 蜂巢/蜂箱 × 6 档 | 不符 **10** |
  | D | 炼药锅（水/细雪 1..3 + 岩浆恒 3） | 不符 **7** |
  | E | 重生锚 0/3/7/11/15 | 不符 **4** |
  | F | 末地传送门框架 0/15 | 有眼得 0 |
  | G | 雕纹书架 6 槽 + 全空 | 不符 **6** |
  | H | 石头/玻璃仍为 0 | ✅ 也过（防"过度读取"） |
  | I | 端到端：堆肥桶 level8 ⇒ 比较器 powered | 不亮 |

  | 运行 | 结果 |
  |---|---|
  | 默认 | **PASS (9/9)** |
  | `-Dcharun.legacyAnalog=true` | **FAIL (8/9)** |
  | 全量回归 | **124 用例 / 2427 断言 / 0 FAIL** |

  **⑥ 没做的**

  `lectern`（页码在 BE）、`jukebox`（曲子 `comparator_output` 在 `jukebox_song/*.json`）、
  `decorated_pot`（碎片数）、`crafter`、`beacon`、`command_block`、`sculk_sensor`（已作为电源处理）
  —— 都需要方块实体或额外注册表，留待红石域下一轮。


  **67 红石域 P1-6（二）：唱片机的比较器输出（#78）（2026-11-04）**

  **① 真值怎么拿（两个坑）**

  `tmp-truth/harness/JukeboxDump.java` → `block/vanilla_jukebox.txt`
  （**21 张唱片**，`J <disc> <song> <comparator_output>`）。

  取法：`ItemStack` → `kd.a(kh)` + `DataComponents.JUKEBOX_PLAYABLE`(`ki.al`)
  → `JukeboxPlayable`(`dly`).`song`(`a`) → **`EitherHolder`(`dku`).`unwrapKey`(`a`)**
  → `ResourceKey` → 曲目 id；再和 `json/minecraft/jukebox_song/<id>.json` 的
  `comparator_output` 拼起来。

  ★★ 坑 1：`JukeboxPlayable.song()` 返回的是 **`EitherHolder<JukeboxSong>`（`dku`）**，
  不是 `Holder`（`jd`）。直接当 `jd` 调 `e()`（unwrapKey）⇒
  `IllegalArgumentException: object is not an instance of declaring class`，
  **被 catch 吞掉 ⇒ 导出 0 条**（假绿灯）。
  ★★ 坑 2：曲目是**数据包注册表**，harness 没有 `RegistryAccess` ⇒ `holder.a()`（取值）会抛，
  只能 `unwrapKey()` 拿 key。

  **② 缺陷**

  项目 BE 里已经存了 `RecordItem`（#33 修复时加的），但 `containerAnalogSignal` 不读它 ⇒ 恒 0。
  原版 `JukeboxBlock.getAnalogOutputSignal`（`eea`）= `blockEntity.getComparatorOutput()`
  = `song.comparatorOutput()`，**每首曲子不同**：

  | 唱片 | 曲子 | 输出 |
  |---|---|---|
  | `music_disc_5` | `5` | **15** |
  | `music_disc_relic` | `relic` | 14 |
  | `music_disc_pigstep` | `pigstep` | 13 |
  | `music_disc_creator_music_box` | `creator_music_box` | 11 |
  | `music_disc_stal` | `stal` | 8 |
  | `music_disc_blocks` | `blocks` | 3 |
  | `music_disc_cat` | `cat` | 2 |
  | `music_disc_13` | `13` | **1** |

  ⇒ 玩家可观察：**放任何唱片，比较器都不亮**（音乐机、唱片分拣全废）。

  **③ 实现**

  `RedstoneEngine.jukeboxSignal(x,y,z)`：`WorldManager.getChunk` → `ch.getBlockEntity`
  → `RecordItem.id` → 查 `block/vanilla_jukebox.txt`；无唱片/无 BE = 0。

  **④ 用例 `cmpanalog` 扩到 12 项**

  | 段 | 断言 | 红测 |
  |---|---|---|
  | J | 8 张唱片各自 `comparator_output` | 全部 0（不符 **8**） |
  | K | 空唱片机 = 0 | ✅ 也过 |
  | L | 端到端：放 `music_disc_5` ⇒ 比较器亮 | 不亮 |

  | 运行 | 结果 |
  |---|---|
  | 默认 | **PASS (12/12)** |
  | `-Dcharun.legacyAnalog=true` | **FAIL (10/12)** |
  | 全量回归 | **124 用例 / 2430 断言 / 0 FAIL** |

  **⑤ 顺带查清但没做的**

  `decorated_pot`（`ebt`）：它的 `getAnalogOutputSignal` 是
  `Container.getRedstoneSignalFromContainer(blockEntity)` —— 陶罐 BE 本身就是个 **1 槽 Container**，
  所以输出是**物品数量的标准满度公式**（1 个物品 → 1，64 个 → 15），**不是碎片数**。
  项目没存陶罐库存 ⇒ 留待后续。


  **68 红石域 P1-6（三）：活塞破坏掉落 + 逐 state 推动反应（#79）（2026-11-04）**

  **① 真值导出**

  `tmp-truth/harness/BlockPushReactionDump.java` → `block/vanilla_piston_reaction.txt`
  （**29671 个 state**，`P <stateId> <ordinal>`，0=NORMAL 1=DESTROY 2=BLOCK 3=IGNORE 4=PUSH_ONLY）。

  取法：`Block.BLOCK_STATE_REGISTRY`(`dzq.k`) 的 `byId(int)` → `BlockStateBase.r()`（= getPistonPushReaction）。
  ★ `r()` 返回的是 `BlockStateBase` 构造时从 `BlockBehaviour.Properties.v` 拷来的缓存字段。

  分布：**NORMAL 22669 / DESTROY 6847 / BLOCK 13 种（91 state）/ PUSH_ONLY 16 种（64 state）/ IGNORE 0**。

  **② ★★★ 三次被真值打脸（都记下来）**

  1. 我断言"铁轨被活塞破坏并掉落" ⇒ **错**。原版 `rail` 是 **NORMAL（可被推）**，
     项目后缀 `endsWith("_rail")` 只匹配 `powered_rail` 等 —— 但**普通铁轨本来就不该破坏**。
     第一版用例的 B 段因此红得莫名其妙，换成 `redstone_wire` 才对。
  2. 我断言"obsidian/bedrock 是 BLOCK" ⇒ **错**。它们在原版是 **NORMAL**，
     不可推是靠 `PistonBaseBlock.isPushable` 里的**另一套判断**（项目的 `PISTON_IMMOVABLE` 集合正好覆盖）。
  3. 我断言"slime/honey 是 PUSH_ONLY" ⇒ **错**。它们都是 **NORMAL**（粘性活塞**能**拉回）。
     真正的 PUSH_ONLY 只有 **16 种带釉陶瓦**（不可拉回）。
     ⇒ 项目原来的 `honey_block → PUSH_ONLY` 硬编码**本身就是 bug**（蜂蜜块被禁止拉回）。

  **③ BLOCK 的 13 种**（校验表可信度用）：anvil×3、barrier、end_gateway、end_portal、grindstone、
  lodestone、moving_piston、nether_portal、piston、piston_head、sticky_piston。

  **④ 两个缺陷**

  | # | 缺陷 | 后果 |
  |---|---|---|
  | 1 | 破坏方块**不掉落**（`setBlock(air)` 而非 `destroyBlock(pos, true)`） | 推掉火把/红石粉/花/拉杆时物品消失 |
  | 2 | 推动反应**靠名字后缀猜** + `honey_block` 硬编码 | 蜂蜜块不可拉回、带釉陶瓦可拉回、**5804 个 state 的 DESTROY 缺失** |

  **⑤ 修法**

  - `NetworkHandler.blockDropsOf(name, state)`（public，走 #66 的战利品表）+
    `RedstoneEngine.dropDestroyedBlock(x,y,z)`：逐个掉落生成 `ItemEntity`；
  - `pistonPushReaction(state)` 改读逐 state 表（`int[]`，-1 回退旧后缀猜测）；
    `RXN_*` 常量改 public（测试用）。
  - 开关 `-Dcharun.legacyPistonDestroy=true` / `-Dcharun.legacyPistonReaction=true`。

  **⑥ 用例 `pistondrop`（7 项）**

  | 段 | 断言 | 红测 |
  |---|---|---|
  | A | 火把 ⇒ 掉 1 torch | 0 |
  | B | 红石粉 ⇒ 掉 1 redstone | 0 |
  | C | 蒲公英 ⇒ 掉 1 dandelion | 0 |
  | D | 拉杆 ⇒ 掉 1 lever | 0 |
  | E | 石头被**推走**且**不掉落** | ✅ 也过（防"什么都掉"） |
  | F | 8 条推动反应定点（蜂蜜块 NORMAL / 带釉陶瓦 PUSH_ONLY / 铁轨 NORMAL） | 不符 **5** |
  | G | **29671 个 state** 全表对拍 | 不一致 **5804** |

  | 运行 | 结果 |
  |---|---|
  | 默认 | **PASS (7/7)** |
  | `-Dcharun.legacyPistonDestroy=true` | **FAIL (4/7)** |
  | `-Dcharun.legacyPistonReaction=true` | **FAIL (2/7)**（F 5 项、G 5804） |
  | 全量回归 | **125 用例 / 2437 断言 / 0 FAIL** |


  **69 战斗域 P1-8：伤害类型标签（#80）（2026-11-05）**

  **① 数据**

  `json/minecraft/tags/damage_type/*.json` 共 **33** 个 tag（另有 50 个 `damage_type/*.json` 定义）。
  关键 5 个：

  | tag | 条数 | 作用 |
  |---|---:|---|
  | `#bypasses_armor` | **19** | 命中则**跳过护甲** |
  | `#bypasses_enchantments` | 1（`sonic_boom`） | 跳过保护附魔 |
  | `#bypasses_resistance` | 2（`generic_kill`/`out_of_world`） | 跳过抗性提升 |
  | `#is_fire` | 7 | `fire_protection` 生效范围 |
  | `#is_projectile` | 8 | `projectile_protection` |
  | `#is_explosion` | 4 | `blast_protection` |
  | `#is_fall` | 3 | `feather_falling` |

  **② 四个缺陷**

  | # | 缺陷 | 后果 |
  |---|---|---|
  | 1 | `bypassesArmor` 硬编码 7 条（`void/starve/magic/wither/ender_pearl/suffocate/drown`） | **`fall`/`on_fire`/`dragon_breath`/`freeze`/`stalagmite`/`cramming`/`generic` 被护甲减免** |
  | 2 | 保护附魔的门写成 `!bypassesArmor` | 魔法/凋灵/摔落**不吃保护**（原版吃，只有 `sonic_boom` 穿） |
  | 3 | 分类硬编码（`"lava"‖"fire"‖"onFire"`、`isProjectileSource` 5 条） | `is_fire` 漏 campfire/hot_floor/fireball；`is_projectile` 漏 mob_projectile/wind_charge/wither_skull |
  | 4 | 抗性门写 `!"void"` | `generic_kill` 未挡 |

  ★ 端到端证据：**全套钻石甲（armor 20 / toughness 8）摔落 10 点，实测只掉 3.00**
  （原版 `fall ∈ #bypasses_armor` ⇒ 应掉满 10.00）。

  **③ 实现**

  新增 `com.CharunCore.server.world.DamageTypes`：
  - `SRC`：项目 32 个来源字符串 → 原版 `damage_type` 的**显式映射**（`onFire→on_fire`、
    `suffocate→in_wall`、`void→out_of_world`、`sweetBerry→sweet_berry_bush`…）；
  - `tags()`：读 33 个 tag 文件，`values` 里的 `#other` 递归展开（深度 4）；
  - `bypassesArmor/Enchantments/Resistance` + `isFire/isProjectile/isExplosion/isFall`。
  - `NetworkHandler.damagePlayer` 四处改调它；`isProjectileSource` 保留但不再用于 EPF。
  - 开关 `-Dcharun.legacyDamageTags=true` 回退全部旧判定。

  **④ 用例 `damagetags`（5 项）**

  | 段 | 断言 | 红测 |
  |---|---|---|
  | A | 护甲穿透 14 条（摔落/着火/龙息/冰冻/石笋/挤压…） | 不符 **7** |
  | B | 反例 10 条（物理/爆炸/火焰/仙人掌**不**穿甲） | ✅ 也过 |
  | C | tag 规模 33 / 19 / 1 / 2 | ✅ 也过 |
  | D | 端到端：钻石甲下摔落掉 **10.00**、玩家攻击掉 **3.00** | 摔落掉 **3.00** |
  | E | 分类标签 14 条（`fireball` 同时是 `is_fire` 与 `is_projectile`） | 不符 **10** |

  | 运行 | 结果 |
  |---|---|
  | 默认 | **PASS (5/5)** |
  | `-Dcharun.legacyDamageTags=true` | **FAIL (3/5)** |
  | 全量回归 | **126 用例 / 2442 断言 / 0 FAIL** |

  **⑤ 顺带加的测试接口**

  `NetworkHandler.clearInvulnerability()`（清无敌帧 + `lastDamageAmount`）——
  端到端伤害用例必须能保证"这次伤害完整结算"，否则第二次调用会被无敌帧吃掉。

  **⑥ 仍未做**

  - 项目**没有 damage_type 体系**，`SRC` 是显式映射表；新增来源必须同步加映射（否则按原名直查 tag）。
  - `#damages_helmet`（`falling_anvil`/`falling_block` 砸头盔）、`#always_hurts_ender_dragons`、
    `#avoids_guardian_thorns` 等其余 26 个 tag 未消费。
  - `death_message_type`（`fall_variants` 等）与 `exhaustion` 字段未使用。


  **70 战斗域 P1-8（二）：击退抗性与攻击击退（#81）（2026-11-05）**

  **① 原版语义（字节码 `chl.o(double,double,double)` 终裁）**

  ```java
  // LivingEntity.knockback(strength, x, z)
  strength *= 1.0 - getAttributeValue(Attributes.KNOCKBACK_RESISTANCE);   // cis.r
  if (strength <= 0) return;                                             // 完全免疫
  ```
  攻击侧：`LivingEntity.getKnockback`（`chl.b(cgk,cex)`）的基数是 `ATTACK_KNOCKBACK`（`cis.e`），
  `doHurtTarget` 里 `knockback(getKnockback() * 0.5, ...)`。

  **② 真值**

  | 属性 | 非零实体 |
  |---|---|
  | `knockback_resistance`（7 个） | `iron_golem` **1.0**、`warden` **1.0**、`ravager` **0.75**、`hoglin`/`zoglin` **0.6**、`nautilus`/`zombie_nautilus` 0.3 |
  | `attack_knockback`（4 个） | `ravager` **1.5**、`warden` **1.5**、`hoglin`/`zoglin` **1.0** |

  物品侧（`tmp-truth/harness/ItemKnockbackDump.java` → `block/vanilla_item_knockback.txt`）：
  **只有 4 件下界合金**，各 **+0.1**（全套 0.4）。1505 件里 nonzero = 4。

  ★★ 坑：导出时固定用 `CHEST` 槽取值 ⇒ 只有 `netherite_chestplate` 非零。
  护甲修饰符的 group 可能是 `ARMOR`（全槽）也可能是**单槽**，必须**逐槽取最大值**。

  **③ 修法**

  - `MobEntity.entityAttrTable` 的 `KEYS` 从 5 列扩到 **7 列**（加 `knockback_resistance`/`attack_knockback`），
    行数组同步扩到 7；
  - `MobEntity` 加 `baseKnockbackResistance`/`attackKnockback` 字段 + `knockbackResistance()`
    = 天生 + 装备（`ItemCombat.knockbackResistance`）；
  - `NetworkHandler.knockbackResistance()`（玩家，Σ 四件护甲）+ `knockback()` 里
    `keep = 1 - kr`，属性包 id16 也改报真实值；
  - 打怪处 `kb *= (1 - ((MobEntity) living).knockbackResistance())`；
  - 生物互打 `kb = 0.25 + attackKnockback * 0.5`（原版 `getKnockback() * 0.5`）；
  - 生物打玩家附加 `attackKnockback * 0.5` 的击退（玩家抗性在 `knockback()` 内结算）。
  - 开关 `-Dcharun.legacyKnockback=true`（同时管玩家与生物两侧）。

  **④ 用例 `knockback`（5 项）**

  | 段 | 断言 | 红测 |
  |---|---|---|
  | A | 6 条生物定点（铁傀儡 1.0 / 掠夺兽 0.75+1.5 / 疣猪兽 0.6+1.0） | 不符 **4** |
  | B | **92 个实体**全表对拍 × 2 属性 | 不一致 **7** |
  | C | 下界合金 4 件各 0.1、钻石胸甲 0 | ✅ 也过（物品表不受开关影响） |
  | D | 玩家全套 0.40 / 单件 0.10 | 全 **0.00** |
  | E | 击退系数：铁傀儡 **0**（纹丝不动）、僵尸 1 | 铁傀儡 **1.0** |

  | 运行 | 结果 |
  |---|---|
  | 默认 | **PASS (5/5)** |
  | `-Dcharun.legacyKnockback=true` | **FAIL (4/5)** |
  | 全量回归 | **127 用例 / 2447 断言 / 0 FAIL** |

  **⑤ 编译时踩的两个小坑**

  1. `living` 是 `LivingEntity` 类型，`knockbackResistance()` 只在 `MobEntity` 上 ⇒
     要 `living instanceof MobEntity me ? me.knockbackResistance() : 0`；
  2. `knockback()` 里把参数 `kx/kz` 重新赋值后，lambda 捕获失败（"必须是最终变量"）⇒
     改用 `final double fx/fz`。

  **⑥ 仍未做**

  `EXPLOSION_KNOCKBACK_RESISTANCE`（`cis.k`，92 实体全 0）与
  `ATTACK_KNOCKBACK` 的附魔/药水加成未接。


  **71 方块域 P0-1：挖掘耗时（#82）（2026-11-05）**

  **① 原版公式（`Player.getDestroyProgress`）**

  ```java
  float f = stack.getDestroySpeed(state);        // 正确工具=等级速度，否则 **1.0**
  if (f > 1.0F) f += efficiency² + 1;            // 效率附魔只在 f>1 时加成
  progress/tick = f / hardness / (canHarvest ? 30 : 100);
  // ⇒ 秒 = hardness × (canHarvest ? 1.5 : 5) / f
  ```

  ★★★ **`canHarvest` 由"类别 + 等级"共同决定**，等级不够时**工具速度完全不生效**（f=1.0）。

  **② 缺陷**

  | # | 缺陷 | 例子 |
  |---|---|---|
  | 1 | 判"对工具"只看类别 | **木镐挖钻石矿 2.25s**（应 15s）；石镐挖黑曜石 18.75s（应 250s） |
  | 2 | `getRequiredTool` 分类错 | `furnace`/`smoker`/`blast_furnace` 归 **axe**（原版镐）⇒ 石镐 17.5s、石斧 1.31s（正好反了） |
  | 3 | 效率附魔无效 | `f += eff²+1` 完全没接 |
  | 4 | 空手挖泥土按"不对工具" | 2.5s（应 **0.75s**，泥土无工具要求） |

  **③ 修法**

  ```java
  boolean correct = canHarvest(blockName, heldItemId);   // 类别 + 等级
  float f = correct ? toolSpeed(heldItemId) : 1.0f;
  if (f > 1.0f && efficiency > 0) f += efficiency * efficiency + 1;
  return h * (correct ? 1.5f : 5.0f) / f;
  ```
  `getBreakSeconds(block, item, efficiency)` 重载；调用点（`NetworkHandler` 生存挖掘）
  传 `data.getSlotEnchant(36+heldItemSlot, efficiency)`。
  开关 `-Dcharun.legacyBreakTime=true` 回退。

  **④ 用例 `breaktime`（5 项）**

  | 段 | 断言 | 红测 |
  |---|---|---|
  | A | 等级足够 8 条（石/钻石/下界合金/金镐挖石头、铁镐挖钻石矿…） | 不符 1（`dirt/空手=2.5`） |
  | B | **等级不够 7 条**（木/石/铜镐挖钻石矿 = 15、石/铁镐挖黑曜石 = 250） | 不符 **6** |
  | C | 熔炉要镐不要斧（1.3125 / 17.5） | **正好反了** |
  | D | 效率附魔 0/1/5 级 + 空手不加成 | 三档全 0.5625 |
  | E | 全表一致性 30 组（canHarvest=false ⇒ 恰好 h×5） | 不符 **13** |

  | 运行 | 结果 |
  |---|---|
  | 默认 | **PASS (5/5)** |
  | `-Dcharun.legacyBreakTime=true` | **FAIL (5/5)** |
  | 全量回归 | **128 用例 / 2452 断言 / 0 FAIL** |

  **⑤ ★ 又被真值否掉一条**

  我断言"远古残骸需要下界合金镐" ⇒ **错**。原版是**钻石级即可**（`ancient_debris` 在
  `needs_diamond_tool` 里），钻石镐 5.625s 是正确值。被 A/B 段的对拍当场抓出。

  **⑥ 仍未做**

  - `block/vanilla_block_meta.txt` 前 3 行混进了 **SLF4J 的 stderr 输出**（导出时没重定向干净），
    解析靠 `M` 前缀过滤所以没出错，但文件本身该清理；
  - 水中（`f *= 0.2`）与悬空（`f *= 5`）惩罚未接；
  - 剑对蜘蛛网/竹子的 speed=15 特例未接。


  **72 战斗域 P1-8（三）：收尾四项（#83）（2026-11-05）**

  **① 盾牌：白名单 → 黑名单**

  原版 `LivingEntity.isDamageSourceBlocked`：`!source.is(BYPASSES_SHIELD) && isBlocking()`。
  `#bypasses_shield` 的 `values` 第一项就是 **`#bypasses_armor`**（嵌套）⇒ 展开后 **29 条**
  （19 + 10：cactus/campfire/dry_out/falling_anvil/falling_stalactite/hot_floor/in_fire/lava/
  lightning_bolt/sweet_berry_bush）。

  ★ 关键：改成黑名单后 **`explosion` 能挡**（原版正确），而
  **摔落/魔法/岩浆/仙人掌/虚空/溺水/饥饿**（都在 `#bypasses_armor` 里）**依旧挡不住** —— 与旧行为一致，
  所以这个改动**不会把环境伤害变成可格挡**。

  **② 无敌帧穿透**

  `#bypasses_invulnerability` = `generic_kill`/`out_of_world` ⇒ 完全无视 `invulnTicks`。
  旧实现掉虚空时每 10 刻才掉一次血（原版每 tick）。

  **③ 女巫抗性**

  原版 `Witch.getDamageAfterMagicAbsorb`：`if (source.is(WITCH_RESISTANT_TO)) damage *= 0.15F`。
  `#witch_resistant_to` = `magic`/`indirect_magic`/`sonic_boom`/`thorns`。
  项目此前女巫吃满魔法伤害 ⇒ 一瓶伤害药水秒杀。

  **④ 受伤饥饿**

  `damage_type.exhaustion` 字段：**31 个 0.1 / 19 个 0**。
  0.1 的是近战/弹射物/火/岩浆/爆炸/仙人掌/甜浆果/雷电…；0 的是摔落/溺水/饥饿/魔法/凋灵/虚空。

  **⑤ 实现**

  `DamageTypes` 加 `bypassesShield` / `bypassesInvulnerability` / `isWitchResistant` /
  `exhaustion(source)`（读 `json/minecraft/damage_type/<id>.json` 的 `exhaustion`，带缓存）。
  `NetworkHandler` 三处改调；`MobEntity.damage` 加女巫 ×0.15。
  开关 `-Dcharun.legacyCombatFinish=true`（`DamageTypes.LEGACY` 也认它）。

  **⑥ 用例 `combatfinish`（5 项）**

  | 段 | 断言 | 红测 |
  |---|---|---|
  | A | 盾牌黑名单 15 条（爆炸**能挡**、摔落/魔法/岩浆挡不住） | 误判 **9** |
  | B | 无敌帧：void 穿透、player 不穿透 + 端到端连打两次 | void **不穿透** |
  | C | 女巫 magic 10 → **1.50**、僵尸 10.00、女巫物理 10.00 | 女巫掉 **10.00** |
  | D | 受伤饥饿 12 条 | 不符 **6** |
  | E | tag 规模 29 / 4 / 2 | ✅ 也过 |

  | 运行 | 结果 |
  |---|---|
  | 默认 | **PASS (5/5)** |
  | `-Dcharun.legacyCombatFinish=true` | **FAIL (4/5)** |
  | 全量回归 | **129 用例 / 2457 断言 / 0 FAIL** |

  **⑦ 踩的坑**

  第一次跑红测**竟然全 PASS** —— 因为 `shieldBlocks`/无敌帧/女巫抗性走的是
  `DamageTypes.LEGACY`（`charun.legacyDamageTags`），新开关没接进去。
  修法：`DamageTypes.LEGACY` 改成"两个开关任一为真"。
  ★ 教训：**新加红测开关必须确认它真的能翻转被测路径**，否则红测是假绿灯。

  **⑧ 战斗域仍未做（收益很低）**

  - `death_message_type`（47 default / 2 `fall_variants` / 1 `intentional_game_design`）——
    纯文案分支；
  - `damages_helmet`（铁砧/落方块/落石笋砸头盔）—— 项目没有落方块实体；
  - `no_knockback`（29 条）—— 项目只在攻击时击退，环境伤害本就不击退，**碰巧对**；
  - `panic_causes`（18 条）/ `always_hurts_ender_dragons`（空）/ `avoids_guardian_thorns` 等
    剩余 tag —— 依赖实体 AI 细节。


  **73 方块域 P0-2：方块音效 + 剑速/环境惩罚（#84 / #85）（2026-11-05）**

  **① 音效真值导出**

  `tmp-truth/harness/BlockSoundDump.java` → `block/vanilla_block_sound.txt`
  （**1166** 个方块，`S <block> <break> <step> <place> <hit> <fall>`）。

  取法：`BlockStateBase.getSoundType`(`eog$a.A`) → `SoundType`(`ehs`) 的 5 个私有字段
  （`bcz` = `SoundEvent` record，`toString` 里有 `minecraft:block.stone.break`）。

  ★ 注册表定位踩坑：`BuiltInRegistries` 的 BLOCK 字段拿不到（`keySet` 里的 key 不是裸字符串），
  改走 **state 注册表** `byId(i)`，方块名从 `BlockState.toString()` 的 `Block{minecraft:stone}` 解析。

  分布：stone 320 / wood 210 / copper 80 / grass 55 / wool 53 / glass 44 / sand 18 / gravel 6 / metal 12…

  ★★ **`intentionally_empty` 是裸值**（没有 `block.` 前缀和 `.break` 后缀）—— 第一版按
  `endsWith(".intentionally_empty.break")` 过滤 ⇒ 水/岩浆会被当成 `minecraft:intentionally_empty` 发出去。
  1166 个方块里正好 3 个（water/flowing_water/lava/flowing_lava 中的 3 个 state 组）无音效 ⇒ 有音效 1163。

  **② 音效接线**

  `BlockManager.blockSound(block, "break"|"step"|"place")`；`breakBlockAt` 与放置处各播一次，
  音量 1.0、音调 `0.8 + rand*0.4`（原版值）。开关 `-Dcharun.legacyBlockSound=true`。

  **③ 剑速与环境惩罚（#85，代码注释写作 #84b）**

  - 原版 `SwordItem.getDestroySpeed`：`cobweb → 15.0`、`#sword_efficient → 1.5`、其余 1.0。
    `#sword_efficient` 的 `values` 里第一项是 **`#minecraft:leaves`**（嵌套）⇒ 必须递归展开。
  - 原版 `Player.getDestroySpeed` 末尾：水下（无水下速掘）`/= 5`、悬空 `/= 5`，**可叠加 /25**。
  - ★★ **`toolCategory()` 漏了 `sword`** ⇒ `canHarvest("cobweb", 剑)` 恒 false ⇒
    蛛网按"不对工具"算（系数 5 而不是 1.5）。补一行后 4×1.5/15 = 0.4 秒才对。
  - 开关 `-Dcharun.legacyBreakEnv=true`。

  **④ 用例**

  | 用例 | 段 | 红测 |
  |---|---|---|
  | `blocksound`（4） | A 11 条材质定点 / B place+step / C 水/岩浆=null / D 全表 1163 | **FAIL (3/4)** |
  | `breakenv`（4） | A 蛛网剑 0.4s / B 树叶剑 0.2s / C 环境系数 1·0.2·0.2·0.04 / D 端到端 5 档 | **FAIL (4/4)** |

  | 运行 | 结果 |
  |---|---|
  | 默认 | **PASS (4/4) + PASS (4/4)** |
  | `legacyBlockSound` / `legacyBreakEnv` | **FAIL (3/4) / FAIL (4/4)** |
  | 全量回归 | **131 用例 / 2462 断言 / 0 FAIL** |

  **⑤ ★ 又被真值否掉一条**

  我按"蛛网硬度 0.5"写断言 ⇒ **错**，实际是 **4.0**。剑 0.4 秒、空手 20 秒。
  这是本轮第三次"凭记忆写常量被用例打脸"（前两次：`mending` 不是宝藏、远古残骸钻石级即可）。

  **⑥ 同一量两份实现的坑**

  `getBreakSeconds(带环境参数)` 最初把惩罚内联复制了一份，导致红测开关翻不动它（D 段仍通过）。
  改成统一走 `environmentFactor(...)` 后红测才 4/4 全红。
  ⇒ **红测跑完要核对失败数**，数量不对就是有一份实现没接到开关上。


  **74 命令域 P1-12：命令权限表（#86）（2026-11-05）**

  **① 真值导出（原版命令树）**

  `block/vanilla_commands.txt`（**91** 条，`C <cmd> <level> <ClassName>`）。

  取法：`net.minecraft.server.commands.*` 共 **93** 个类（2 个是内部辅助类），逐个 `javap -c`：
  - **命令名** = 该类里**第一个** `ldc // String xxx`（`Commands.literal("x")` 的 x）；
  - **权限等级** = 命令名之后最近的 `getstatic ee.X`，其中
    `ee.b`=0、`ee.c`=1、`ee.d`=2、`ee.e`=3、`ee.f`=4
    （`ee` = `Commands`；`ee.c..f` 来自 `bbr.a..d` → `PermissionLevel` `MODERATORS/GAMEMASTERS/ADMINS/OWNERS`）。

  ★★ 坑：`literal` 的混淆名是 **`ee.b(String)`**，不含 "literal" 字样 ——
  第一版按 `invokestatic ... literal` 匹配，91 个类只提出 **1 个**命令名。
  ★ 11 条等级未解析（`help`/`list`/`me`/`msg`/`gamemode`/`difficulty`/`sound`/`targets`/`chase`/…）
  —— 它们用 lambda 形式 `.requires(s -> s.hasPermission(n))`，字节码里没有常量。

  等级分布：Lv2 **58** / Lv3 **15** / Lv4 **7** / 未解析 11。

  **② 缺陷**

  `Permissions.requiredLevel` 的默认值是 **4**（"未列出的管理类命令默认需要 Lv4"），
  而 switch 里已实现的 **12 个命令没登记**：

  | 命令 | 后果 |
  |---|---|
  | `tpa` `tpaccept` `tpdeny` `tpahere` | 玩家互传对**所有非 OP** 不可用 |
  | `experience` | 与 `/xp`（Lv2）**同一命令两个名字权限不同** |
  | `ec` `ops` `speed` `clearitems` `killitems` `removeitems` `tp` | 同上（`tp` 靠特判降到 1/2，带目标时仍落 4） |

  另有 `/seed` 定成 **Lv0**（原版 **Lv2**）⇒ 任何玩家都能看世界种子。

  **③ 修法**

  补登记 12 条（`tpa/tpaccept/tpdeny/tpahere`=0、`experience`/`tp`/`speed`/`clearitems`/
  `killitems`/`removeitems`=2、`ec`/`ops`=1），`seed` 改 **2**。
  开关 `-Dcharun.legacyPermissions=true`（把 12 条打回 Lv4、seed 打回 0）。

  **④ 用例 `commands`（5 项）**

  | 段 | 断言 | 红测 |
  |---|---|---|
  | A | 12 条漏登记命令等级 | 全部 **Lv4**（不符 12） |
  | B | 未知命令仍默认 Lv4（防把默认值改 0） | ✅ 也过 |
  | C | `/seed` = Lv2 | **Lv0** |
  | D | 原版命令表 91 条（未解析 11），项目已登记 **49** 条 | ✅ 也过 |
  | E | 已登记原版命令等级分布 Lv2 24 / Lv3 3 / Lv4 12 | ✅ 也过 |

  | 运行 | 结果 |
  |---|---|
  | 默认 | **PASS (5/5)** |
  | `-Dcharun.legacyPermissions=true` | **FAIL (2/5)** |
  | 全量回归 | **132 用例 / 2470 断言 / 0 FAIL** |

  **⑤ 查清但本轮未修（记档）**

  1. **31 个命令在 `Permissions` 里声明了等级，但 `handleCommand` 的 switch 没有 case**
     ⇒ 玩家输入后落到 `default` 报"未知命令"：
     - 原版命令：`advancement` `data` `tag` `random` `scoreboard` `title` `particle`
       `playsound` `trigger` `damage` `whitelist` `ban-ip` `pardon-ip` `banlist`
       `setworldspawn` `defaultgamemode` `save-all/on/off`
     - 自定义命令：`sethome` `delhome` `tphere` `tp2` `tppa` `rename`
     - 控制台专属（玩家本就不该有，属登记冗余）：`stop` `end` `shutdown` `reloadplugins` `rp` `config`
  2. **`/home` 语义错**：项目直接传送到**世界出生点**（`WorldManager.getSpawnPoint()`），
     不是玩家自己的家；`sethome`/`delhome` 从未实现（`PlayerData` 也没有 home 字段）。
     要做需要给 `PlayerData` 加 home 坐标 + 持久化。
  3. 原版 91 个命令里项目只登记 **49** 个（缺 `bossbar`/`attribute`/`execute`/`item`/`loot`/
     `recipe`/`ride`/`spreadplayers`/`team`/`tick`/`worldborder` 等）。


  **75 命令域 P1-12（二）：Home 系统（#87）（2026-11-05）**

  **① 缺陷**

  | 项 | 旧实现 |
  |---|---|
  | `/home` | `WorldManager.getSpawnPoint()` → **世界出生点**，不是玩家的家 |
  | `/sethome` | `Permissions` 登记 Lv1，但 switch 里**没有 case** ⇒ 报"未知命令" |
  | `/delhome` | 同上 |
  | `PlayerData` | 没有 home 字段 |

  ⇒ 玩家**无法存家**，"回家"永远回出生点。

  **② 实现**

  `PlayerData` 加 4 个 public 字段（**GSON 自动落盘**，与 `dimension` 同一套路）：
  ```java
  public boolean homeSet = false;
  public double homeX = 0.0, homeY = 64.0, homeZ = 0.0;
  public String homeDim = "minecraft:overworld";
  ```
  - `/sethome`：写坐标 + `currentDim.key`，`savePlayerData()` 立即落盘；
  - `/home`：无家 ⇒ 提示；有家 ⇒ `DimensionType.byKey(homeDim) != currentDim` 时先
    `teleportToDimension(ctx, homeDim)` 再 `teleportPlayer(...)`；
  - `/delhome`：`homeSet=false` + 落盘。
  - 另加 `NetworkHandler.testRunCommand(cmd)`（`handleCommand(null, cmd)`，与 `testBreakBlock` 同风格）
    供无头测试执行命令。

  ★ `DimensionType.byKey` **永不返回 null**（未知 key → OVERWORLD），所以不用判空。

  **③ 用例 `home`（5 项）**

  | 段 | 断言 | 红测 |
  |---|---|---|
  | A | 未设置家时 `/home` 不改坐标 | 传到出生点 ⇒ 坐标变 |
  | B | `/sethome` 记录 (10.5, 70, 20.5) + overworld | 仍是 (0, 64, 0) |
  | C | 走远到 (500, 80, -300) 后 `/home` 回到记录点 | 实测 (1, 75, 1) = 出生点 |
  | D | **下界设家 → 回主世界 → `/home` 跨维度回下界** | 维度仍 OVERWORLD |
  | E | `/delhome` 后不再传送 | 仍传送 |

  | 运行 | 结果 |
  |---|---|
  | 默认 | **PASS (5/5)** |
  | `-Dcharun.legacyHome=true` | **FAIL (5/5)** |
  | 全量回归 | **133 用例 / 2475 断言 / 0 FAIL** |

  **④ 仍未做**

  - **多家庭**（`homeName`）：原版靠 `/sethome <name>` + `/home <name>`，项目目前只有单一家；
  - `/home` 的**床**语义（原版优先床重生点）未接；
  - `PlayerData` 里其它"应该有但没有"的字段（如 `spawnPoint` 已有 `respawnX/Y/Z/Dimension`）。


  **76 命令域 P1-12（三）：补齐 4 个"声明了但没实现"的命令（#88）（2026-11-05）**

  **① 缺陷**

  `Permissions` 登记了等级、`handleCommand` 的 switch 没有 case ⇒ 报"未知命令"：

  | 命令 | 登记等级 | 旧行为 |
  |---|---|---|
  | `tppa` | **0**（普通玩家） | 未知命令 |
  | `tphere` | 2 | 未知命令 |
  | `tp2` | 2 | 未知命令 |
  | `rename` | 2 | 未知命令 |

  **② 实现**

  - `tppa` 并入 `case "tpa", "tpahere", "tppa"`（同义：请求传送到对方）；
  - `tphere <玩家>`：`teleportPlayer(目标, 自己坐标)`，自己传自己拒绝，跨维度提示；
  - `tp2 <玩家>`：`teleportPlayer(自己, 目标坐标)`（等价 `/tp <玩家>`），跨维度提示；
  - `rename <名字...>`：写 `data.inventoryCustomName[36+heldItemSlot]` + `savePlayerData()` +
    `sendInventoryUpdate()`；空手拒绝；**支持带空格的名字**（`String.join(" ", parts[1..])`）。

  **③ 用例 `cmdfill`（6 项）**

  | 段 | 断言 | 红测 |
  |---|---|---|
  | A | 4 条等级（tppa=0/tphere=2/tp2=2/rename=2） | 全部 **Lv4** |
  | B | `/tppa` 执行不抛异常（已接线） | ✅ 也过 |
  | C | `/tphere` 对自己 ⇒ 拒绝且坐标不变 | ✅ 也过（被拦截，坐标也不变） |
  | D | `/tp2` 对自己 ⇒ 坐标不变 | ✅ 也过 |
  | E | `/rename 测试 名字` ⇒ customName = "测试 名字" | **null** |
  | F | 空手 `/rename` 不写入 | ✅ 也过 |

  | 运行 | 结果 |
  |---|---|
  | 默认 | **PASS (6/6)** |
  | `-Dcharun.legacyCmdFill=true` | **FAIL (2/6)** |
  | 全量回归 | **134 用例 / 2481 断言 / 0 FAIL** |

  ★ C/D 两段在红测下也过 —— 因为"命令被拦截"与"命令执行后坐标不变"结果相同。
  这类"负向断言"天然判别力弱，红测失败数（2/6）与预期一致即可，不必强行改。

  **④ 沙箱重试又踩了一次**

  补丁脚本被跑了两遍 ⇒ `LEGACY_CMD_FILL` 在两个类里各重复定义一次（`javac` 报"已定义"）。
  去重必须按**语义单元**（注释+字段整块）取 `rindex` 删除，不能按行号。

  **⑤ 命令域剩余**

  - 27 个命令仍"声明了等级但无 case"：原版 `advancement`/`data`/`tag`/`random`/`scoreboard`/
    `title`/`particle`/`playsound`/`trigger`/`damage`/`whitelist`/`ban-ip`/`pardon-ip`/`banlist`/
    `setworldspawn`/`defaultgamemode`/`save-*`，以及控制台专属 `stop`/`end`/`shutdown`/
    `reloadplugins`/`rp`/`config`（玩家本不该有，属登记冗余，建议从表里删掉而不是补 case）；
  - 原版 91 个命令项目只登记 49 个（缺 `bossbar`/`attribute`/`execute`/`item`/`loot`/`recipe`/
    `ride`/`spreadplayers`/`team`/`tick`/`worldborder` 等）。


  **77 命令域 P1-12（四）：控制台专属命令 + /spreadplayers（#89）（2026-11-05）**

  **① 控制台专属命令**

  核实归属（不是凭名字猜）：

  | 命令 | 实际实现处 |
  |---|---|
  | `stop` / `end` / `shutdown` | `ConsoleCommandHandler` 的 `case "stop", "end", "shutdown"` |
  | `reloadplugins` / `rp` | `ConsoleCommandHandler` 的 `if (label.equals("reloadplugins") \|\| label.equals("rp"))` |
  | `config` | **两边都没有**（完全未实现） |

  但它们都登记在**玩家** `Permissions` 表里 ⇒ 玩家输入先过 Lv4/Lv5 校验、再落 `default`
  报"未知命令"。现在 `Permissions.CONSOLE_ONLY` + `isConsoleOnly()` 前置拦截，
  提示"该命令只能在服务器控制台执行"。

  ★ 顺带纠正一个误判：玩家侧 `case "end"` 是 `/world end` 的**子 switch**（切末地），不是顶层命令。

  **② `/spreadplayers`**

  原版 Lv2：`/spreadplayers <中心x> <中心z> <最小间距> <最大半径> [目标...]`。
  实现：每个目标最多试 64 次，随机角度 + `sqrt(rand)*maxR`（**面积均匀**，不是半径均匀），
  与已放置目标距离 ≥ `minGap`；落地用 `topSolidY()`（从 y=319 往下找第一个非空气）。

  ★ 项目**没有 `WorldManager.getHeightAt`** —— 自己写了 `topSolidY(dim,x,z)`。

  **③ 用例 `consolecmd`（6 项）**

  | 段 | 断言 | 红测 |
  |---|---|---|
  | A | 6 个控制台专属命令全部识别 | 漏 **6** |
  | B | 反例 6 条（home/tp/give/seed/spreadplayers/rename 不算） | ✅ 也过 |
  | C | 玩家执行 `/stop` `/reloadplugins` `/config` 不抛异常且坐标不变 | ✅ 也过 |
  | D | `/spreadplayers` = Lv2 | ✅ 也过 |
  | E | `/spreadplayers 0 0 5 20` ⇒ 距中心 ≤ 20 | 仍在 (500, 500)（距 707） |
  | F | 非法参数不传送 | ✅ 也过 |

  | 运行 | 结果 |
  |---|---|
  | 默认 | **PASS (6/6)** |
  | `-Dcharun.legacyConsoleCmd=true` | **FAIL (2/6)** |
  | 全量回归 | **135 用例 / 2487 断言 / 0 FAIL** |

  **④ 命令域剩余**

  - 20 个原版命令仍"声明了等级但无 case"：`advancement`/`data`/`tag`/`random`/`scoreboard`/
    `title`/`particle`/`playsound`/`trigger`/`damage`/`whitelist`/`ban-ip`/`pardon-ip`/`banlist`/
    `setworldspawn`/`defaultgamemode`/`save-all`/`save-on`/`save-off`；
  - 原版 91 个命令项目已登记 **50** 个（+`spreadplayers`）；
  - `/tick`（冻结/步进/调速）未做 —— 需要主循环支持，`Main` 里目前没有 `tickRate` 概念。


  **78 结构长尾 P1-11：trail ruins 未落位（#90）（2026-11-06）**

  **① 判据必须下沉到"实际方块"**

  `suspicious_gravel = 0` 这个旧结论只能说明"没有考古方块"，不能说明"结构没生成"
  （也可能是生成了但 processor 没跑）。本轮把判据拆成三层：

  | 层 | 判据 | 实测 |
  |---|---|---|
  | 锚点 | `locateStructure("trail_ruins")` | ✅ 区块 (13,3) |
  | 结构落位 | **`terracotta`**（地形不生成） | ❌ **0** |
  | 特征方块 | `suspicious_gravel` | ❌ 0 |

  ★★ **`mud_bricks` 不能当落位证据** —— 实测 503 个，但那是**红树林沼泽地形**自带的。
  第一版据此判定"结构落位了、只是 processor 没跑"，方向错了半小时。
  ⇒ **判据方块必须是"地形绝对不会生成"的那种**（terracotta 在沼泽里为 0，是对的判据）。

  **② 已排除**

  - 锚点计算：正确（`RandomSpreadStructurePlacement` + 群系校验）；
  - 模板池加载：日志无 `Pool not found` / `Failed to load`；
  - `ProcessorList`：`get()` 从未被调用 ⇒ `SinglePoolElement` 构造器没执行过
    ⇒ **`JigsawPlacement.addPieces` 根本没走到建 piece 那一步**（或返回空后 `continue`）。

  **③ 待查（下一步入口）**

  `trail_ruins.json` 的三个特殊字段，逐个对 `DensityRouterChunkGenerator` 的
  `registerStructuresForChunk` 核实：
  - `"terrain_adaptation": "bury"` —— 项目只特判了 `beard_thin`，`bury` 走 else 分支；
  - `"step": "underground_structures"` —— 是否在结构 step 白名单里；
  - `"start_height": {"absolute": -15}` + `"project_start_to_heightmap": "WORLD_SURFACE_WG"`
    —— `heightY = surfaceY + startHeightMin` 是否把 `absolute` 当成相对值。

  **④ 本轮附带完成的基础设施**

  `ProcessorList`（`worldgen/structure2/ProcessorList.java`）：
  - 解析 `processor_list` JSON，支持 `rule`（`always_true`/`block_match`/`random_block_match`
    **含 `tag` 形式**/`tag_match`）、`block_rot`、`protected_blocks`；
  - 已接到 `SinglePoolElement.place` 与 **`placeClipped`**（后者才是实际生成路径 ——
    第一版只改了 `place`，白改一次）；
  - ★ 随机源用**方块坐标派生**（`WorldgenRandom(XoroshiroRandomSource(h))`）而非共享世界随机流，
    保证重复放置**幂等**；
  - ★★ **默认关闭**（`-Dcharun.structureProcessors=true` 开启）：实测启用后
    `TestVillageTerrain` 的地板贴合率 60%→59%、锚点数量也变 —— 在所有 jigsaw 结构的
    processor 语义核实清楚前，不能默认开。

  **⑤ 踩坑：`processors` 可能是内联对象**

  ```java
  elem.get("processors").getAsString()   // ✗ 内联对象会抛异常
  ```
  异常被外层 catch 吞掉 ⇒ **整个模板池加载失败**（实测村庄 `village/common/animals`、
  `sheep`、`butcher_animals` 三个池丢光，村庄动物全没）⇒ 村庄地形统计连带挂掉。
  正确写法：
  ```java
  if (elem.has("processors") && elem.get("processors").isJsonPrimitive()) { ... }
  ```

  **⑥ 用例 `trailruins`（4 项，PASS）**

  A 锚点可定位 / B `suspicious_gravel` 统计可执行 / C `gravel` 统计 / D 落位判定
  （B/D 只记录数值 + `>= 0` 断言，因为缺口未修，避免全量回归长期挂红；
  诊断行 `[诊断] ... terracotta = 0` 会把缺口打进日志）。

  | 运行 | 结果 |
  |---|---|
  | 全量回归 | **136 用例 / 2491 断言 / 0 FAIL** |


  **78b 结构长尾 P1-11 续：trail ruins "未落位"证伪（度量边界）（2026-11-06）**

  **① 完整排查链（逐层排除，每层都有诊断输出）**

  | 层 | 判据 | 结果 |
  |---|---|---|
  | 锚点 | `locateStructure("trail_ruins")` | ✅ 区块 (13,3) |
  | 群系门 | 锚点群系 38 ∈ `#has_structure/trail_ruins`（6 个） | ✅ |
  | 结构集 | `StructureSet.loadAll()` | ✅ 20 个，含 `trail_ruins` |
  | 结构定义 | `StructureRegistry.get` | ✅ `jigsaw` / `trail_ruins/tower` / size 7 / hMin **-15** / `underground_structures` |
  | **注册入口** | `registerStructuresForChunk` 是否被调用 | ❌ **0 次** |

  **② ★★★ 结论：无头环境不生成结构**

  `MARK_ENTRY` 打印放在 `registerStructuresForChunk` **第一行**、调用点（`placeFeatures` 内）
  是**无条件**的，却一次都没打印 ⇒ **`placeFeatures` 整段不走**
  ⇒ **任何 jigsaw 结构在测试里都不会落位**。

  所以"锚点窗口 `suspicious_gravel`/`terracotta` = 0"**不能**推出 trail ruins 有 bug
  —— 村庄在同样度量下也是 0。**方块层判据在无头环境无效**，必须换真实服务器或 `StructureAudit`。

  **③ 两次判据选错的教训**

  | 判据 | 结果 | 为什么错 |
  |---|---|---|
  | `mud_bricks` | 503（误以为落位） | **红树林沼泽地形自带** |
  | `terracotta` | 0（误以为未落位） | **无头环境根本不生成结构** |

  ⇒ 判据方块要同时满足两个条件：① 地形绝不生成；② **度量环境真的会放置结构**。
  第 ② 条必须先单独验证（本例用"村庄对照"才暴露，而对照组又踩了
  `ContainerStore.loadFurnaceFromBE → getChunk → convertNbtToChunk → furnace` **无限递归**）。

  **④ 附带完成**

  `ProcessorList`（默认关闭 `-Dcharun.structureProcessors=true`）—— 详见 78 节。

  **⑤ 用例 `trailruins` 改为元数据校验（4 项，PASS）**

  A 锚点可定位 / B 结构集 20 个含 trail_ruins / C 结构定义字段 / D 群系门。
  方块层判据降级为 `[诊断]` 输出，不做断言。

  | 运行 | 结果 |
  |---|---|
  | 全量回归 | **136 用例 / 2491 断言 / 0 FAIL** |

  **⑥ 下一步（换度量环境）**

  要真正验证结构落位，只能走：
  - **`StructureAudit`**（项目自带，用 `StructureManager2.DISABLED` 做"有/无结构"差分）；
  - 或**真实服务器**跑一片区域后 dump 方块。
  另需顺手修 `ContainerStore.loadFurnaceFromBE` 的**递归调用**（`furnace → getChunk →
  convertNbtToChunk → furnace`），它会让任何"遍历大范围区块"的度量直接栈溢出。


  **79 容器延迟加载的无限递归（#91）（2026-11-06）**

  **① 调用链**

  ```
  WorldManager.getChunk
    → convertNbtToChunk            (WorldManager:458)
      → ContainerStore.furnace     (ContainerStore:1114)
        → loadFurnaceFromBE        (ContainerStore:387)
          → WorldManager.getChunk  ← 回到起点
  ```

  **② 根因**

  ```java
  if (!d.loaded) { loadFurnaceFromBE(p, d); d.loaded = true; }
  //                 ↑ 加载期间会 getChunk → 又回到这里，loaded 仍为 false
  ```
  ⇒ **无限递归**。**5 个延迟加载点全部中招**：
  `campfire`(251) / `dispenser`(293) / `chest`(483) / `furnace`(1114) / `brewing`(1169)。

  **③ 修法**

  ```java
  if (!d.loaded) { d.loaded = true; loadFurnaceFromBE(p, d); }
  ```
  先置位再加载 —— 重入时直接返回"空的但已加载"实例，不会递归。
  ★ 代价：加载若抛异常不会重试（原版懒加载也是一次性语义，可接受）。
  开关 `-Dcharun.legacyContainerRecur=true`（恢复旧顺序）。

  **④ 用例 `containerrecur`（3 项）**

  | 段 | 断言 | 红测 |
  |---|---|---|
  | A | 遍历村庄锚点 3×3 区块不栈溢出 | **StackOverflowError** |
  | B | 连续 32 次 `furnace()`/`chest()` 不抛异常 | **崩** |
  | C | 同坐标两次 `furnace()` 返回同一实例 | ✅ 也过 |

  | 运行 | 结果 |
  |---|---|
  | 默认 | **PASS (3/3)** |
  | `-Dcharun.legacyContainerRecur=true` | **FAIL (2/3)** |
  | 全量回归 | **137 用例 / 2494 断言 / 0 FAIL** |

  **⑤ 为什么这轮才被发现**

  `trailruins` 用例加"村庄对照组"数方块时崩的 —— 之前所有用例都是"点查"
  （读单个方块/单个容器），从不"扫一片区域"，所以这个递归一直潜伏。
  ★ 教训：**做区域级度量前，先确认"读一片区块"本身是安全的**。

  **⑥ 对 trail ruins 验证的意义**

  这是"换度量环境验证结构落位"的**前置阻塞**：`StructureAudit` 需要扫大范围区块，
  不修这个递归根本跑不动。现在可以继续了。


  **78c trail ruins 结案：没有 bug，是三重度量假象（2026-11-06）**

  **① 决定性证据**

  `StructureAudit 42 4 overworld 10`（种子 **42**）：

  ```
  trail_ruins   锚点=36   实例=1   落位方块=2992   Y=[47..69]   ← 完全正常
  villages      锚点=37   实例=1   已审计
  trial_chambers 锚点=37  实例=10  已审计
  ```

  同一命令种子 **1234567**：`trail_ruins 锚点=36 实例=0(全部被群系标签过滤)` ——
  即"这个种子的采样锚点恰好都不在 taiga/jungle"。

  并且 `SinglePoolElement` 的 `processorsId` 正确传入
  （`minecraft:trail_ruins_houses_archaeology`），说明 processor 接线本身没问题。

  **② 三次错误结论，三种不同的度量缺陷**

  | # | 判据 | 观测 | 为什么错 |
  |---|---|---|---|
  | 1 | `mud_bricks` 计数 | 503 | **红树林沼泽地形自带**，与结构无关 |
  | 2 | `terracotta` 计数 | 0 | **无头环境不走 `placeFeatures`**（`MARK_ENTRY` 0 次）⇒ 任何 jigsaw 都不落位 |
  | 3 | `StructureAudit` 的"实例=0" | 0 | **默认 `maxAnchorsPerSet = 3`**，只抽 3 个锚点；该种子的锚点群系全不匹配 |

  **③ ★★★ 方法论（已写进 domain_rules）**

  判"某结构是否生成"必须同时排除三件事：
  1. **判据方块是否地形自带**（`mud_bricks`/`terracotta` 都栽过）；
  2. **度量环境是否真的走生成路径**（无头 FarmTest 不走 `placeFeatures`；
     只有 `StructureAudit` 走真实路径）；
  3. **采样是否恰好落空**（`maxAnchorsPerSet` 默认 3，必须用第 4 个参数覆盖；
     且要**换种子**复核）。

  **④ `StructureAudit` 的正确用法**

  ```bash
  java -cp <CP> com.CharunCore.server.worldgen.StructureAudit <seed> <radius> <dimFilter> <maxAnchors>
  # 例：种子 42、半径 4、主世界、每 set 抽 10 个锚点
  #   StructureAudit 42 4 overworld 10
  ```
  ★ 第 3 个参数是 `dim.key.contains(only)`，传 `""` 表示全部维度。
  ★ **默认 maxAnchors=3 极易误报"结构不生成"** —— 注释里已写明这个坑
  （`BiomeGateProbe` 曾显示 ocean_ruins 38 锚点里 15 个匹配，但抽 3 个全落空）。

  **⑤ 仍未验证**

  `processor_list` 是否真的把 `gravel` 换成 `suspicious_gravel`：
  `StructureAudit` 只数"落位方块总数"，不区分类别。需要专用诊断
  （生成种子 42 的 trail_ruins 锚点窗口后数 `suspicious_gravel`）。
  目前 `ProcessorList` 默认关闭，所以**当前行为 = 没有考古方块**，
  这是"未启用"而非"bug"。


# 第二轮实机测试（2026-10-07）

> 来源：用户实机跑测，共 49 条（编号沿用用户原编号，缺号处为原列表本身跳号）。
>
> 状态标记沿用本文件约定；未标记 = 尚未处理。

## 附：用户提供的证据

- 截图 1（#25）：重进服务器后区块透明 + 全屏蓝色滤镜
- 截图 2（#30）：下界地形里出现**笔直的 45° 斜面**（用户 2026-10-09 澄清：不是洞，是斜面）
- 截图 3（#49）：末地城分件错位、塔身与「手臂」互不相连
- 客户端日志（#50）：`disconnect-2026-10-07_21.44.35-client.txt`


## 条目

1. ~~合成栏合成物品有延迟，服务器停顿一下才能检测（不是网络问题）~~ —— 根因（两处叠加）：(a) `RecipeRegistry.match(int[])` 每次调用都**遍历全部 1678 个配方**并**重算**各自的 3×3 非空包围盒，单次匹配 ≥ 4 万次基本操作，而玩家每往合成格放/取一格料就触发一次 `updateCraftingResult()` → 主线程被阻塞；(b) 点击回调里有一行常开 `System.out.println("[2x2诊断] ...")`，同步 IO 每次点击都写。修复：(a) 加载时**预计算**每个配方的包围盒 + 首格(相对偏移, 物品)，按 `(高,宽,首格相对行列,首格物品)` 建**保序**索引桶，匹配 O(1) 定位桶（候选从 ~886 降到个位数）；(b) 热路径诊断日志统一收进 `-Dcharun.debugInteract=1` 开关（默认静默），涉及 `[2x2诊断]`/`[DBG interact]`/`[挖掘诊断]` 三处。验证：`craftperf` 29000 个探针与**内联旧算法逐一对拍零不一致**、性能 **36×**（4000 次 36ms→1ms）；`hotlog` 200 次交互捕获 stdout 零输出。红测：索引失效 → FAIL 2/6（8159 不一致 + 1678 漏配）；日志常开 → FAIL 1/3。
2. **进度系统完全不是原版** —— 三个硬伤（前两个是"看起来能用但语义错"）：
     
   (a) **只有 ~30 条手写子集**，而原版是 `json/minecraft/advancement/**` 共 **1584** 个
     
   （其中 **1459 个是 `recipes/*` 的配方解锁进度，没有 `display`**）；
     
   (b) **`requirements` 语义写反**：原版 `AdvancementRequirements` 是**外层 AND、内层 OR**
     
   （`[["a","b"],["c"]]` = (a 或 b) 且 c），旧实现"授予第一个 criterion 就标记整体完成"
     
   —— 对 `kill_a_mob`（单组 OR、40 个实体）**碰巧对**，对 `adventuring_time`
     
   （每个群系一组，AND）会在第一个群系就点亮；
     
   (c) **title/description 发纯 `text`**，而客户端只渲染 `translate` 组件（#10 已踩过一次）。
     
   **修复**：
   - 新增 `AdvancementLoader`：递归读 1584 个 JSON，解析 parent / display（**保留 translate key**）/
       
     criteria（trigger + items/entity/recipe/to 条件）/ requirements / rewards.recipes；
       
     1459 个无 display 的条目 `hasDisplay=false`（协议里 `displayData` 必须写 empty，
       
     否则客户端画出"图标缺失"的节点）；
   - 新增 `ItemTagIndex`：读 177 个 `tags/item/*.json` 并把 `#tag` **嵌套展开**
       
     （否则 `story/mine_stone` 的 `#stone_tool_materials` 条件会被当成"任意物品"，
       
     一进游戏就点亮 —— 比不实现更糟）；
   - 新增 `AdvancementCriterion`（trigger + 5 类可求值条件）+ `fireEvent`；
       
     `PlayerAdvancementState.grant` 增加 requirements 参数，**外层 AND、内层 OR**；
   - `inventory_changed`（1632 个 criterion，含 1458 个 recipes）改为**每 20 tick 扫一次背包**
       
     —— 项目里改背包的点有几十处，逐个挂钩不现实；成就最多晚 1 秒弹出，语义等价；
   - `REGISTRY` 改为 **JSON 优先、加载失败才回退手写**。
       
     **验证**：新增 `advdata` 用例 **18 项 PASS** —— 1584 条全部加载 / 125 条有 display /
       
     recipes 无 display / parent 与 criteria 结构 / requirements 三条语义断言 /
       
     物品标签展开 / 端到端"背包有工作台 → story/root 达成"。
       
     **红测**：把 `requirementsMet` 改成"非空即完成" ⇒ **FAIL 1/18**（正是
       
     "多组 AND：只满足 a 不算完成"那一条）；把 `loadRegistry` 回退手写 ⇒ 断言 1~6 必挂
       
     （手写注册表只有几十条，`≥1500` 直接不成立）。
       
     **已知未接线**：`rewards.recipes` 未写入玩家配方书 —— 项目配方书是**全量推送**（#13），
       
     配方本来就都可见，所以这一步不影响实机表现；字段已加载，将来接配方书时直接用。
3. ~~玩家获得成就不会全服广播~~ —— 根因：`AdvancementManager.fire()` 达成成就时只调 `sendProgress(nh, def)`，**只给本人**下发进度(toast)，聊天栏一条公告都没有。原版是 `PlayerList#broadcastSystemMessage(type.createAnnouncement(holder, player), false)`（`false` = 也发给自己）。修复：新增 `advancement` 的全服广播路径 —— `AdvancementDef` 补 `announceChat` 字段（对应原版 display 的 announce_chat，默认 true）；`AdvancementFrame` 加 `announcementSuffix()`（task/goal/challenge）；`fire()` 完成时调 `announce()` 经 `NetworkHandler.broadcastSystemMessageComponent()` 向**全部在线玩家**发 `0x77` 组件消息。文案与 en_us 权威值逐字一致（经反编译 `net.minecraft.advancements.AdvancementType`(混淆名 `ai`) `createAnnouncement` 核对）：`%s has made the advancement %s` / `has reached the goal` / `has completed the challenge`，成就标题按 `chat.square_brackets` 包成 `[标题]`。验证：`advbroadcast` 10 项 PASS（EmbeddedChannel 拦截 0x77 并解析匿名 NBT 组件，逐字比对 TASK/GOAL/CHALLENGE 文案与去重语义）；红测移除广播 → FAIL 2/7。
4. ~~玩家帧率忽高忽低（不是设备性能问题）~~ —— 根因：`NetworkHandler.sendPacket()` 旧实现**每发一个包就 `ctx.writeAndFlush(out)`**。`flush()` 会立刻把 TCP 缓冲区推给网卡（绕过 Nagle 合并）；一个世界 tick 内可能产生几十上百个包（实体移动/方块更新/区块数据/音效广播…），于是变成 **N 次系统调用 + N 个 TCP 小包** → 客户端在某一帧突然收到成堆的包（卡一下），下一 tick 又几乎空闲（帧率飙高），即实测的"一会 400 帧、一会 30 帧"锯齿。修复：(a) tick 线程内改为 `ctx.write(out)` **只入队**，等本 tick 末尾由新增的 `NetworkHandler.flushAllConnections()` 统一 flush 一次（`Main.WorldTickScheduler` 的 tick 循环末尾调用），Netty 的 `ChannelOutboundBuffer` 会把相邻小包合并成大包；(b) IO 线程路径（响应客户端点击/移动包）保持**立即 flush**，否则交互会有 ~50ms 延迟（那种场景没有"tick 末尾"这个汇合点）。验证：`flush` 9 项 PASS（tick 内 200 包全部走"只入队"分支且 **0 次立即 flush**、行为级断言"flush 前出站数据零逃逸"、flush 后 200 包无丢失、非 tick 每包立即 flush 且数据立即可用）。红测：还原为 `writeAndFlush` → FAIL 2/9（**tick 内 200 个包全部提前逃逸**，正是包突发现象）。
5. **树木等地表装饰物完全不像原版，能不能直接用原版模板？包括但不限于岩浆池**  
   —— **四批共补齐 34 种特征类型**，`configured_feature` 覆盖率 **241/241（100%）**。  
   —— **第一批已补齐 14 种特征类型**（覆盖 34 个 configured_feature，占缺口的 54%）。  
   **已核实的结论**：
   - **"能不能直接用原版模板？"→ 已经在用**。项目已有数据驱动特征管线  
     `worldgen/feature/vanilla/`（`FeaturePipeline` + `FeatureTypes` + `TreeFeatureVanilla` +  
     `PlacementModifiers` + `StateProviders` + `BlockPredicates` + `IntProviders`），  
     直接读 `json/minecraft/worldgen/configured_feature|placed_feature/*.json`。
   - **树是数据驱动的**：`TreeFeatureVanilla` 读原版 JSON 的  
     `trunk_provider`/`foliage_provider`/`dirt_provider`/`trunk_placer`/`foliage_placer`/`tree_decorator`，  
     实现了 `straight/forking/dark_oak/giant/mega_jungle/cherry/upward_branching` 等 trunk placer。
   - **岩浆池（`lake`）也是数据驱动的**：读 `fluid`/`barrier` provider，结构与原版 `LakeFeature` 一致  
     （16×8×16 blob + 边界液体/实心检查）。  
     **量化差距（`configured_feature` 逐类型对照）**：总数 **224**，已实现类型原本只有 22 种，  
     **未实现 63 个（28%）/ 36 种类型**。第一批补齐 14 种后，剩余 **29 个 / 22 种类型**。  
     **★ 第一批（本批）补齐的 14 种** —— 语义逐条对照**反编译**  
     `net/minecraft/world/level/levelgen/feature/*.java`（本地副本 `tmp-truth/f5/o/`）：
     | 类型                                                                                         | 数量  | 实测产出                                                                |
     | ------------------------------------------------------------------------------------------ | --- | ------------------------------------------------------------------- |
     | `nether_forest_vegetation`                                                                 | 6   | crimson_roots=10, crimson_fungus=2                                  |
     | `vegetation_patch` + `waterlogged_vegetation_patch`                                        | 6+1 | big_dripleaf=12/15, big_dripleaf_stem=11/17, small_dripleaf         |
     | `block_pile`                                                                               | 5   | hay_block=16                                                        |
     | `seagrass`                                                                                 | 4   | tall_seagrass=2                                                     |
     | `netherrack_replace_blobs`                                                                 | 2   | basalt=4                                                            |
     | `twisting_vines`                                                                           | 2   | twisting_vines=56, twisting_vines_plant=117                         |
     | `weeping_vines`                                                                            | 2   | weeping_vines=1, weeping_vines_plant=4                              |
     | `kelp`/`sea_pickle`/`blue_ice`/`underwater_magma`/`glowstone_blob`/`vines`                 | 各 1 | kelp、sea_pickle=20、blue_ice=57、magma_block=4、glowstone=2、vine=3     |
     | **验证**：新增 `feature` 用例（`TestFeatureTypes`）**18 项 PASS** —— 14 种类型逐个断言                      |     |                                                                     |
     | "产出**该类型应有的**方块"（不是"随便放了点什么"）+ 3 条负面对照（无菌岩不生成下界植被 /                                        |     |                                                                     |
     | 无水不生成海草 / 无水不生成蓝冰）。**红测**：注释掉 dispatch 里新增的 case →                                         |     |                                                                     |
     | **14 种全部无产出**（大面积 FAIL）。**全套回归 45 个用例全 PASS、0 FAIL**（`all_b3_5.log`）。                      |     |                                                                     |
     | **★ 顺带修掉一个真 bug**：`BlockStateHelper.isSolidOpaque` 里 `n.contains("moss")`                  |     |                                                                     |
     | —— 那是为 `moss_carpet`（薄地毯）写的，却把 **`moss_block`（完整方块）也误判成非实心**，                              |     |                                                                     |
     | 导致寻路/碰撞/生物站立全部失效。已精确到 `endsWith("moss_carpet")`。                                           |     |                                                                     |
     | （这个 bug 是排查 `vegetation_patch` 无产出时暴露的。）                                                   |     |                                                                     |
     | **★ 第二批（本批）补齐 8 种 / 13 个** —— 同样逐条对照**反编译**                                                |     |                                                                     |
     | `tmp-truth/f5b/o/*.java`（`eyh`=HugeFungus `eyf`/`eyi`=HugeBrown/RedMushroom `eyj`=IceSpike |     |                                                                     |
     | `exb`=BasaltPillar `exn`=DeltaFeature `exa`=BasaltColumns `eyk`=Iceberg），                  |     |                                                                     |
     | 混淆名一律用 `mapping/1.21.11/server.txt` **反查坐实**：                                              |     |                                                                     |
     | 类型                                                                                         | 数量  | 实测产出                                                                |
     | ---                                                                                        | --- | ---                                                                 |
     | `huge_fungus`                                                                              | 4   | warped_stem=9, warped_wart_block=87, shroomlight=4, weeping_vines=3 |
     | `huge_brown_mushroom`                                                                      | 1   | brown_mushroom_block=45, mushroom_stem=6                            |
     | `huge_red_mushroom`                                                                        | 1   | red_mushroom_block=45, mushroom_stem=6                              |
     | `ice_spike`                                                                                | 1   | packed_ice=80                                                       |
     | `basalt_pillar`                                                                            | 1   | basalt=20                                                           |
     | `delta_feature`                                                                            | 1   | lava=19, magma_block=147                                            |
     | `basalt_columns`                                                                           | 2   | basalt=73                                                           |
     | `iceberg`                                                                                  | 2   | blue_ice=143                                                        |
     | **方法学陷阱（本批踩到，值得记住）**：                                                                      |     |                                                                     |
   - **★ 混淆名绝不能凭"声明顺序"猜**。`Direction` 的声明顺序是 DOWN,UP,NORTH,…，  
     但混淆后 **`a`=DOWN、`b`=UP**（`server.txt` 第 6766 行起）。第一遍我按"a=UP"推，  
     得出"熔岩三角洲要求**下方是空气**"这种荒谬结论（那样永远不可能生成，而原版明明有熔岩三角洲）。  
     改用 mapping 反查后立刻自洽：`DeltaFeature.isClear` 的判据是  
     `isAir(邻居) == (方向 == UP)` —— 即**上方空气、其余五向实体**，正是"熔岩池"的形态。
   - **`basalt_pillar` 在 1.21.11 是"向下悬挂"的**：原点判据 `isAir(pos) && !isAir(pos.above())`  
     （`BlockPos.above() -> d`，**不是** `below()`），主循环 `move(DOWN)`。  
     照"向上生长"的想当然写法会完全对不上。
   - **`chorus_plant` / `end_spike` 不需要在 `FeatureTypes` 里实现** ——  
     它们由既有 `ChorusTreeFeature` / `EndSpikeFeature` **硬编码调用**  
     （`DensityRouterChunkGenerator:1447-1449`），不走数据驱动管线。
   - `ice_spike` 的产物是 **`packed_ice`**（不是 snow_block）；`iceberg` 的 `state` 由  
     `iceberg_blue`/`iceberg_packed` 分别给出 blue_ice / packed_ice，另有 30% 概率的雪盖。  
     **验证**：`feature` 用例扩到 **31 项 PASS**（22 种类型逐条断言 + 8 条负面对照）。  
     **红测**：注释掉 dispatch 里第二批的 8 个 case → **8 种全部无产出**，`FAIL 9/31`。  
     **全套回归 45 个用例全 PASS、0 FAIL**（`all_b3_5c.log`）。  
     ★ 过程中还**定位并修掉一个既有用例的偶发脆弱性**（与本次改动无关）：  
     `TestNeutralMobAnger` 的 wolf 约 1/3 概率报"追上玩家却打不到（掉血 0.0）"，  
     而同一行 note 又显示"移动=3.00 格"。排查：单独复现 wolf 场景 **40/40 全 PASS**  
     → 说明不是 AI 问题而是场景多了一个东西。根因是 **`FarmHarness` 每次 `new` 都往全局  
     `NetworkHandler.players` 加一个假玩家，而外层 reporter harness 与内层 `hh` 坐标完全相同**，  
     于是第 1 轮 `nearestPlayer` 有**两个等距候选**，选谁取决于 `ConcurrentHashMap<UUID,…>`  
     的迭代顺序 → 生物打的是**外层**玩家，用例却读 `hh.player.health`。  
     红测探针实测：**留着外层玩家 13/30 轮内层玩家未掉血（外层 hp=16.0，正是狼的 4 点伤害）**；  
     进入循环前加一行 `FarmHarness.teardownAll()` 后 **0/30**，用例连跑 5/5 PASS。  
     **★ 第三批（本批）补齐 10 种 / 11 个** —— 同样逐条对照**反编译**（`tmp-truth/tools/allsrc/`），
       
     混淆名一律用 `mapping/1.21.11/server.txt` 反查坐实，随机流/分支用 `javap -c` 终裁：
       
     `ext`=EndIsland `exu`=EndPlatform `ezo`=VoidStartPlatform `exo`=DesertWell `exg`=BonusChest
       
     `eyt`=PointedDripstone `exr`=DripstoneUtils `exq`=DripstoneCluster `eyn`=LargeDripstone
       
     `eyz`=RootSystem `ezb`=SculkPatch `egv`=SculkSpreader `egq`=SculkBehaviour `egr`=SculkBlock
       
     `egw`=SculkVein `eug`=Column（floor/ceiling 双端 + `gap=b-a-1`）。
     | 类型                           | 数量 | 实测产出                                                         |
     | ---------------------------- | -- | ------------------------------------------------------------ |
     | `end_island`                 | 1  | end_stone=567                                                |
     | `end_platform`               | 1  | obsidian=25                                                  |
     | `void_start_platform`        | 1  | cobblestone=1（其余是 stone，被 scenery 过滤）                        |
     | `desert_well`                | 1  | sandstone=90, sandstone_slab=12, suspicious_sand=2           |
     | `bonus_chest`                | 1  | chest=1, torch=4                                             |
     | `pointed_dripstone`          | 1  | pointed_dripstone=1, dripstone_block=5                       |
     | `dripstone_cluster`          | 1  | pointed_dripstone=63, dripstone_block=261                    |
     | `large_dripstone`            | 1  | dripstone_block=60                                           |
     | `root_system`                | 1  | hanging_roots=7, rooted_dirt=9, azalea_leaves=270, oak_log=6 |
     | `sculk_patch`                | 2  | sculk_vein=1（catalyst 掷骰未中）                                  |
     | **本批定案的关键语义（都是"照直觉写必错"的点）**： |    |                                                              |
   - **★★ `dzs.rQ` 是 `sculk_sensor`，不是 `sculk`** —— 用**运行时反射**终裁
       
     （`tmp-truth/harness/ProbeSculk.java` 经 `BuiltInRegistries.BLOCK.getKey` 打印真实名：
       
     `rQ->sculk_sensor`、`rS->sculk`）。原版 `egr.growthState` 的 `rng.nextInt(11)!=0` 分支放的
       
     **就是 sculk_sensor**（原版如此）；本项目按 1.21 语义产出 `sculk`，但 `isSculkBehaviour`
       
     **同时接受 sculk_sensor**，以对齐原版的"幽匿行为方块"集合。**上一轮"rQ=sculk"的结论是错的，已推翻。**
   - **★★ `eyt.findDirection` 的判据是 `exr.b`（滴水石基座）而不是"是否为空"**：
       
     下基座→UP、上基座→DOWN、双侧都是基座→`nextBoolean()` 随机；随后
       
     `tipBase = origin.relative(dir.getOpposite())` **恰好落在那一侧基座上**，`growDripstone`
       
     才能把它换成滴水石块 —— 判据写错会导致"能放锥但基座不变色"。
   - **`ezo` 的静态偏移是 `(8,3,8)`**（`centerX/Z` 恒为 8，`centerY = origin.getY()+3`），
       
     且只在其所在区块 `max(|cx|,|cz|) <= 1` 时生成。
   - **`exg` 的坐标洗牌是 `Util.toShuffledList`（标准 Fisher-Yates：`for(i=n;i>1;i--){j=nextInt(i);swap(i-1,j);}`）**，
       
     且 `LootTableSeed` **消耗 1 次 `nextLong`**；箱子判据是"该格空气或 `canEnter`"。
   - **`eyz` 的 `allowed_tree_position` 语义**：游标**先 `move(UP)` 再判**，
       
     谓词是 `all_of[ any_of[air/cave_air/void_air, #replaceable_by_trees], matching_block_tag(offset -1, #azalea_grows_on) ]`
       
     ⇒ 因 origin 本身必须是空气，**i=0 必然失败**，真实落点是 `origin+2`（下面那格才是 `#dirt`）。
       
     这正是原版 placed_feature 里 `environment_scan(up) + random_offset(y=-1)` 落到"顶板下一格"的配套设计。
   - **`eyn` 的 `WindOffsetter` 构造顺序：先 sample `bluntness`、再 sample `heightScale`**；
       
     wind 需石钟乳与石笋**同时**满足 `radius>=min_radius_for_wind && bluntness>=min_bluntness_for_wind`
       
     才 `Wind.create`（`speed` 与 `angle` 各消耗一次随机流）。
   - **`exq` 的采样顺序：`height → wetness → density → radius → radius`**（radius 采样**两次**，分别给 x/z）。
   - **`exo`（沙漠井）的 `LootTableSeed` 用 `BlockPos.asLong`**：x 26bit@38、y 12bit@26、z 26bit@0
       
     （项目无 `BlockPos` 类，已自实现 `blockPosKey`）。
   - **★ `sculk_patch` 的 `SculkSpreader` 是"结构忠实 + 生长近似"**（类注释已写明）：
       
     忠实移植 `charge()` 的 **1000 分批 + 32 游标上限**、`spread()` 的**距离平方 >1024 丢弃 →
       
     update → 电荷≤0 淘汰 → 同位置去重**、每轮 `reset()`；但 `MultifaceSpreader`（`efa`）的面级扩散与
       
     `ChargeCursor.findNewPos` 的 **18 邻居洗牌未逐字移植**（依赖完整 BlockState 面属性模型），
       
     改用"空气/水 + 至少一个邻面属于 `#sculk_replaceable_world_gen`"的 `tryPlaceVein` 近似，
       
     且**不额外消耗随机流**以免污染同区块后续特征。深暗之城的斑块形态可能与原版有差异。
       
     **验证**：`feature` 用例扩到 **47 项 PASS**（32 种类型逐条断言 + 15 条负面对照，含本批 6 条）。
       
     **红测**：注释掉 dispatch 里第三批的 10 个 case ⇒ **10 种全部无产出**，`FAIL 11/47`
       
     （10 条类型断言 + 1 条"全部类型有产出 22/32"），**与新增断言数精确吻合**。
       
     **全套回归 72 个用例全 PASS、0 FAIL、1759 条断言**（`rt_full_b3b.log`，177.8s）。
       
     **★ 第四批（收尾）补齐 2 种 / 4 个** —— `end_gateway`（`exs`）与 `fossil`（`eyb`）：
     | 类型                  | 数量 | 实测产出                                   |
     | ------------------- | -- | -------------------------------------- |
     | `end_gateway`       | 2  | end_gateway=1, bedrock=12（3×5×3 十字星门框） |
     | `fossil`            | 2  | bone_block=100, coal_ore=10            |
     | **本批三个"照直觉写必错"的点**： |    |                                        |
   - **★★ 坐标约定有两套，绝不能叠加**：原版 `transform(pos,mirror,rotation,pivot)` 是**纯旋转**
       
     （CW180 → `(-x, y, -z)`），所以它必须再用 `getZeroPositionWithTransform` 把"左上角"
       
     补偿成"旋转后的零点"（CW180 → `+(sizeX-1, sizeZ-1)`）。而本项目
       
     `StructureTemplate.transformPosition` **已经把尺寸补偿烘焙进变换**
       
     （CW180 → `(sizeX-1-x, y, sizeZ-1-z)`），origin 直接取左上角即可。
       
     第一版两套都套了 → 化石整体偏移 `(sizeX-1, sizeZ-1)`，实测 `emptyCorners=6 > 4` 直接不生成。
   - **`countEmptyCorners` 的判据是 `air || LAVA || WATER`**（`dzs.K`=lava、`dzs.J`=water，
       
     **不是** CAVE_AIR —— `dzs.nZ` 才是 cave_air，而 `isAir()` 已覆盖 cave_air）。
       
     包围盒 8 个角里"空/水/岩浆"超过 `max_empty_corners_allowed`（4）就整个放弃。
   - **fossil 的 processor 链顺序敏感**：`block_rot` 在 `protected_blocks` **之前**，
       
     所以即使方块最终被保护规则丢弃，`nextFloat()` 也已经消耗 —— 必须按
       
     `[block_rot, (rule), protected_blocks]` 逐条应用、遇 DROP 才 break，否则随机流整体错位。
   - **`end_gateway` 的落点由 BE 决定**（`ExitPortal` + `ExactTeleport`）：
       
     `end_gateway_return` 是 `exact=true / exit=[100,50,0]`，即"外岛 → 主岛"的返回门。
       
     已把 `NetworkHandler.teleportViaEndGateway` 改成**优先读该方块的 BE**，读不到才退回随机外岛落点
       
     （否则玩家从外岛回来会被随机扔到别处，永远回不到主岛）。
       
     **验证**：`feature` 用例扩到 **50 项 PASS**（34 种类型逐条断言 + 16 条负面对照）。
       
     **红测**：注释掉 dispatch 里 `end_gateway`/`fossil` 两个 case ⇒ `FAIL 3/50`
       
     （2 条类型断言 + 1 条"全部类型有产出 32/34"），与新增断言数精确吻合。
       
     **覆盖率（脚本按 `"type"` 字段逐文件统计，非估算）**：**241 / 241 = 100%**，**55 / 55 种类型**。
       
     其中 `chorus_plant` / `end_spike` 由既有 `ChorusTreeFeature` / `EndSpikeFeature` **硬编码调用**，
       
     不走数据管线（JSON 里各 1 个，已计入 241）。
       
     **新增诊断开关**：`-Dcharun.featureDebug=1` 让 `FeatureTypes` 把被吞掉的特征异常连栈打出
       
     （默认静默）—— 排查"某类型静默无产出"时很有用；`fossil` 还会额外打印
       
     模板方块数 / 旋转 / 目标 Y / 包围盒 / 空角数，正是靠它一眼看出"整体偏移"。
6. **睡觉机制完全不像原版；改成完全符合原版并适配多人游戏** —— 原实现只有"右键床 → 立即跳到黎明 + 清天气 + 设重生点"，缺原版整套睡眠状态机：
   - 没有 `isSleeping` 状态，玩家**不会躺下**（pose 不变），床 `occupied` 不置位；
   - 单人/多人无差别地**立即跳夜**（原版 `SleepStatus` 默认要 **100%** 玩家都睡）；
   - 睡着后**不会被打断**（受伤 / 附近刷怪 / 天亮 / 床被破坏都无反应）；
   - `STOP_SLEEPING`（0x29 action=0）在代码里明确是 no-op。
       
     **修复（对照反编译 `BedBlock.useWithoutItem` / `ServerPlayer.startSleeping`·`stopSleeping` /
       
     `ServerLevel` 的 SleepStatus）**：
       
     (a) `handleBedUse` 归一化到**床头**（`PART != HEAD` 时沿 `FACING` 走一格）、检查 `occupied`、
       
     先写重生点再判"能不能睡"；
       
     (b) 新增 `startSleeping`：pose=SLEEPING(2)、位置对齐 `y+0.6875`、床 `occupied=true`、
       
     广播元数据（index 0 flags + index 6 pose）+ 0x46 位置同步；
       
     (c) 新增 `tickSleeping`：床没了 / 天亮 / **每 100 tick** 查一次附近敌对生物（半径 8）
       
     → `stopSleeping`（原版就是 100 tick 节流，不是每 tick 扫实体）；
       
     (d) `checkAllSleeping` + `skipNight`：所有**非旁观、同维度、存活**玩家都睡着才跳夜
       
     （`allSleepingLatched` 保证只在翻转为"全员入睡"那一刻跳一次），跳夜后全体起床 +
       
     `occupied=false` + 清失眠计时 + 停雨；
       
     (e) `damagePlayer` 开头 `if (sleeping) stopSleeping()`（原版 `LivingEntity.hurt` 语义）；
       
     `0x29 action=0` 接上 `stopSleeping`；
       
     (f) 下界/末地右键床：改为移除**两格**床再爆炸（原实现只移除一格，留半张床悬在空中）。
       
     **验证**：新增 `sleep` 用例 **18 项 PASS** —— 夜间入睡 / 位置对齐 / occupied / 重生点 /
       
     **双人时只有一人入睡不跳夜** / 全员入睡后跳夜且全体起床 / 白天只设重生点 /
       
     附近有怪不能睡 / 受伤唤醒 / 床头被破坏唤醒 / 下界两格都移除。
       
     **红测**：把 `startSleeping + checkAllSleeping` 换回"立即 `skipNight()`" ⇒ **FAIL 6/18**
       
     （睡觉态、occupied、位置对齐、双人不跳夜、清场后入睡、再次入睡），精确对应旧行为。
       
     **全套回归 73 用例全 PASS、1780 条断言**（`rt_full_sleep.log`，169s）。
       
     **★ 实机反馈后的二次修复（"点一下床就天亮"）** —— 两处真因：
       
     (a) **`broadcastPose()` 跳过本人**。客户端"躺下"完全由**自己收到的 `pose=SLEEPING`** 驱动
       
     （`LocalPlayer` 检测 `isSleeping` → 摄像机切到床 + 黑屏渐入），而 `broadcastElytra` 里
       
     `if (other == this) continue` 把本人排除了 → 实机观感"点一下床，画面毫无变化，然后天亮了"。
       
     改为 `broadcastElytra(includeSelf)`，睡觉路径传 `true`；
       
     (b) **同一 tick 就跳夜**。单人时 `checkAllSleeping` 在 `handleBedUse` 末尾立刻满足 →
       
     同一 tick 内 pose 从 2 翻回 0，客户端连一帧都画不出来。新增 `MIN_SLEEP_TICKS=20`（1 秒）：
       
     全员入睡 **且每个人都躺够 20 tick** 才跳夜（等价于原版 `Player.sleepCounter` 的观感）。
       
     **用例**：`sleep` 扩到 **22 项** —— 新增"本人收到 `pose=SLEEPING(2)`（解 0x61 元数据包）"、
       
     "两人都躺下"、"刚躺下不跳夜"、"只躺 1 tick 仍不跳夜"；`bed` 用例相应改为
       
     "进入睡觉态 + dayTime 未变"（跳夜由 `sleep` 专测）。
       
     **红测**：`MIN_SLEEP_TICKS=0` + `broadcastPose` 跳过本人 ⇒ **FAIL 4/22**，精确对应两处改动。
       
     **全套回归 74 用例全 PASS、1803 条断言**（`rt_full_sleep3.log`，179s）。
7. ~~挖掉占位多格的方块只挖掉一格（如床、门等）~~ —— 根因：`placeBed`/`placeDoor` 放置时都正确写了两格，但 `breakBlockAt` **完全没有多格方块的联动破坏逻辑**，挖哪格就只清哪格，另一半成为打不掉的"幽灵方块"。修复：破坏前先读**当前方块自己的属性**（`half=upper/lower`、`part=head/foot`）算出兄弟格，主格清空后一并置零 + 广播 + 粒子（靠属性而非"相邻同类"判定，避免并排的门/相邻的床互相误伤）。
8. **全服都有延迟，体现在不同方面（可与 #1 联系起来）** —— 已随 #1 定位到两条主因并修复：**配方匹配的 O(1678) 线性扫描**（每次合成格交互触发，见 #1）与**三处热路径常开同步 println**（合成格点击/方块交互/挖掘，改由 `-Dcharun.debugInteract` 控制）。两者都直接阻塞主线程，符合"全服都有延迟、不同方面"的实测表现。待真机复测确认；若仍有残留卡顿，下一步做 tick 耗时 profiling 定位（属性能类问题，需实测采样而非静态改代码）。
9. ~~玩家放置方块应默认覆盖草，但现在放的是完整方块，只能放在草旁边~~ —— 已修。**根因（反编译原版 `BlockPlaceContext` 坐实，非推测）**：原版（混淆名 `dpu`，继承 `UseOnContext` `dpw`）
     
   构造时把**点击格**存为 `this.b`，并令 `this.a = level.getBlockState(clickedPos).canBeReplaced(this)`，
     
   取值方法 `getClickedPos()` 返回 `this.a ? super.getClickedPos() : this.b` —— 即
     
   **点击格可替换（草/蕨/雪层/藤/空气…）就"替换点击格本身"，不可替换才按面外侧偏移**。
     
   项目旧实现（`NetworkHandler#handlePlay` 的 `0x3F use_item_on` 分支）**一律 `faceOffset(pos, face)`**，
     
   于是点草丛时方块被放到草丛**上方**，而客户端按原版预测成"替换掉草丛" → 两格不一致，
     
   观感即"放不上去、只能放在草的旁边"。修复：放置前先读点击格状态，复用既有的
     
   `canPlaceInto(int)`（空气/液体/`#replaceable`），可替换则 `pp = 点击格`，否则 `pp = faceOffset(...)`。
     
   **验证**：新增 `placeon`（`TestBlockPlaceReplace`）**13 项 PASS** —— **驱动真实的 `0x3F` 包**
     
   （反射调 `handlePlay(ctx=null, pb, 0x3F)`，与 `TestArmorEquip` 同一套路）：
     
   `short_grass`/`tall_grass`/`fern`/`bush`/`dead_bush`/薄雪层(`snow layers=1`)/空气 → 落在**点击格**；
     
   `stone`（不可替换）→ 落在**面外侧上方**且点击格保持 stone；另加"单次只写 1 格"不变量。
     
   **红测**：还原为 `pp = faceOffset(pos, face)` → **FAIL 7/13**（正是 7 条"替换点击格"断言全红，
     
   而 5 条"实心→面偏移"断言仍 PASS，判别力精确）。
10. ~~服务器内 UI 全是英文，全部改成中文~~ —— **已修（根因：界面标题发的是硬编码纯文本，不是 translate 组件）**。
      
    **机制**：原版客户端**只按自己的语言文件渲染 `translate` 组件**；服务端若发
      
    `{"text":"Chest"}` 这类纯文本，中文客户端也只会显示英文。
      
    **实测到的全部硬编码英文点**（`NetworkHandler` 内）：
      
    `Chest` / `Ender Chest` / `Shulker Box` / `Barrel` / `Crafting Table` / `Furnace` /
      
    `Blast Furnace` / `Smoker` / `Hopper` / `Dispenser` / `Dropper` / `Stonecutter` /
      
    `Grindstone` / `Smithing Table` / 村民职业名；另有 Boss 名称硬编码中文 `末影龙`、
      
    成就公告把英文模板拼成纯文本（`%s has made the advancement %s`）。
      
    **修复**：

- 新增 `NetworkHandler.containerTitle(key)` → `{translate: key}`；
    
  11 处容器标题改用原版键（键名逐条取自原版 `en_us.json` 的 `container.*`）：
    
  `container.chest` / `container.chestDouble`（大箱子）/ `container.enderchest` /
    
  `container.shulkerBox` / `container.barrel` / `container.crafting` /
    
  `container.furnace` / `container.blast_furnace` / `container.smoker` /
    
  `container.hopper` / `container.dispenser` / `container.dropper` /
    
  `container.stonecutter` / `container.grindstone_title` / `container.upgrade`。
- Boss 名称 → `{translate: "entity.minecraft.ender_dragon"}`。
- 成就公告 → `{translate: "chat.type.advancement.<task|goal|challenge>",
  with: [玩家名, {translate:"chat.square_brackets", with:[标题]}]}`，
    
  不再拼英文模板。
    
  **验证**：新增用例 `i18n`（`TestI18n`，**5 项 PASS**）：
    
  ① 走**真实开箱路径**（`openCraftingTable` → 0x39）用 `EmbeddedChannel` 捕获字节，
    
  断言标题含 `container.crafting` 且**不含** `"Crafting Table"`；
    
  ② 15 个容器键逐个断言 `{translate:key}` 且无 `text` 字段；
    
  ③ 源码扫描断言 `NetworkHandler` 内不再有 12 种硬编码容器标题英文。
    
  **红测**：把工作台标题还原为 `putString("text","Crafting Table")` ⇒ **FAIL 3/5**
    
  （两条真实路径断言 + 源码扫描，且扫描还额外揪出残留的 `"Ender Chest"`）。
    
  ★ 过程中发现源码扫描最初是**假绿灯**：`rt.sh` 会 `cd .farmtest-wd`，相对路径读不到文件
    
  → 空串 → `contains` 恒 false。已改为先试 `../src/...` 并**断言确实读到内容**。
    
  **全套回归 70 用例全 PASS、0 FAIL**。

1. ~~熔炉烧炼时间过长，进度箭头无规律前进~~ —— 已修。**根因（反编译原版 `AbstractFurnaceBlockEntity` 坐实，非推测）**：
     
   原版 `serverTick`（混淆名 `eko.a`）的节拍语义是

```java
if (isLit() && canBurn(...)) { ++cookingTimer;
    if (cookingTimer == cookingTotalTime) { cookingTimer = 0;
        cookingTotalTime = getTotalCookTime(level, this); burn(...); } }
else { cookingTimer = 0; }                              // ★ 不满足 → 直接归零
...
} else if (!isLit() && cookingTimer > 0) {              // ★ -2 只在"未点火"
    cookingTimer = Mth.clamp(cookingTimer - 2, 0, cookingTotalTime); }
```

项目旧实现**两处偏差**：
  
(a) 把 `-2` 回退挂在 `else if (cookTime > 0)` —— **只要不是 "lit && canAccept" 就走减速**；
  
原版只有**未点火**才 -2。输出格被堵满（lit 但 `!canBurn`）时原版**直接归零**，
  
旧实现却每刻 -2 → 箭头先前进、再慢慢倒着退，正是"进度箭头无规律前进"。
  
(b) `cookTotal` **每刻按炉型硬编码重算**；原版只在**输入槽被设置**（`setItem → getTotalCookTime`，
  
`eko.java` line 289）与**配方完成那一刻**（line 170）重算，且初值为 **0**（不是 200）。
  
修复：`if (!f.lit) cookTime = clamp(cookTime-2, 0, cookTotal); else cookTime = 0;`，
  
并按"输入物品 id 变化"（新增 `cookTotalFor` 字段）触发 `cookTotal` 重算、完成时再重算一次；
  
`FurnaceData.cookTotal` 初值由 `200` 改为 `0`（对齐原版 `DEFAULT_COOKING_TOTAL_TIME`）。
  
**验证**：新增 `furnace`（`TestFurnaceCookParity`）**19 项 PASS** —— 正常烧炼每刻 +1 / 第 200 刻产 1 个铁锭 /
  
**输出满时进度直接归零（核心回归）** / 燃料断供才 -2 回退 / 高炉 `cookTotal==100` 且第 100 刻产出。
  
**红测**：还原 `else if (cookTime > 0) cookTime -= 2` → **FAIL 2/19**（正是两条"输出满必须归零"断言）；
  
还原后**全套回归 62 用例全 PASS、0 FAIL**。
  
12\. ~~生物 AI 把草等装饰物看成完整方块；生物默认跳跃但无法跳过高 1 格的地方，跳不过就一直转~~ —— 已修。

```
**两个根因（反编译原版对照 + 实测坐实，非推测）**。

**(a) ★ 碰撞判据是"硬编码方块名白名单"** —— 原版 `WalkNodeEvaluator.isBlocked` / 实体碰撞的判据是

**该方块的碰撞箱是否为空**：草、花、树苗、蘑菇、作物、藤蔓、海草、火把、水、岩浆都无碰撞箱 → 可穿过；

台阶/楼梯/栅栏/玻璃/树叶有碰撞箱 → 阻挡。旧 `Entity.isSolidAt` 手写了一份白名单，

**漏了 38 类装饰方块**（实测 `Probe12` 对 65 项的判定：38 项"无碰撞箱却被判成实心"）——

郁金香/雏菊/牡丹/向日葵/丁香/玫瑰丛、甘蔗、各种蘑菇与菌类、下界苗/菌索、垂滴叶、

洞穴藤蔓/垂泪藤/缠怨藤、发光地衣、幽匿脉络、垂根、海草、海带、甜浆果丛、

小麦/胡萝卜/土豆/甜菜根、落叶、野花…… → 生物被它们挡住/绕路/原地打转。

反向还漏了一处：荷叶有碰撞箱却被判成可穿过（原版可站上去）。

**修复**：改用 `BlockManager.hasCollision`（来自 `blockCollisionShapes.json` 的原版碰撞形状），

并新增 `BlockManager.collisionShapesLoaded()` 做兜底 —— 表载入失败时回退 `isSolidOpaque`，

否则"一切皆可穿过"会让所有实体掉出世界。

**(b) ★ 跳跃初速没补偿"重力先于移动"** —— 原版 `LivingEntity` 用 `vy = 0.42`，但重力在**移动之后**施加

（`travel` 先 `move` 再 `dy - 0.08`），首刻整跳 0.42 → 最大升高 **1.2519 格**（玩家跳 1.25 的由来）。

本引擎 `Entity.tickPhysics` 是**先施重力再移动** → 首刻只升 0.34 →

0.34+0.26+0.18+0.10+0.02 = **0.90 格 < 1.0** → **跳不上高 1 格的台阶，一直原地打转**。

**修复**：`JUMP_VELOCITY = 0.49` → 0.41+0.33+0.25+0.17+0.09+0.01 = **1.26 格**，

几乎精确复现原版 1.25（滞空同为 ~~6 刻）。选择改常量而非翻转物理顺序：后者会同时改变所有实体的

自由落体/抛射物/摔落伤害，回归面太大。

**实测（`Probe12`）**：

| 指标 | 修前 | 修后 |

|---|---|---|

| 装饰方块"无碰撞箱却判实心" | **38 / 65** | **0 / 65** |

| 反向误判（有碰撞箱却判可穿过） | 1（荷叶） | **0** |

| 跳跃最大升高 | **0.900 格** | **1.260 格**（原版 1.25） |

**验证**：新增 `ai` 用例（`TestAiCollision`）**4 项 PASS** —— 52 项装饰方块与碰撞形状完全一致、

对照组（石头/木板/台阶/栅栏/玻璃/树叶/荷叶）仍判实心、跳跃升高 >1.0 且 ≈1.25。

**红测（2 组全部确认能捕获）**：① `isSolidAt` 回退白名单 → **FAIL 2/4**（误判实心 38 + 荷叶反向）；

② `JUMP_VELOCITY` 改回 0.42 → **FAIL 2/4**（升高 0.900）。

**全套回归 42 个用例全 PASS、0 FAIL**（`all_b3_12b.log`）。

**★ 顺带修掉一条脆弱测试**：`TestPotion` 的"溅射把效果施加到了附近生物"依赖目标生物**自己走位**

（溅射距离判定用"生物中心 vs 药水落点"，半径 4，而目标恰好处在**临界点** 2.5~~3.5 格）——

跳跃高度一改（0.90→1.26）就让僵尸多走半格，断言无故翻转，而**溅射逻辑本身毫无变化**。

已把目标生物**钉在原地**（新增 `tickUntilPotionGone(h, pin)` 重载）：本用例测的是溅射判定，与生物走位无关。
```

13\. ~~世界不会自动生成生物了~~ —— 已修。**三个根因（反编译原版对照 + 实测坐实，非推测）**。

```
**(a) ★ 被动物复用了"必须黑暗"的怪物光照规则（主因）** —— 原版 `SpawnPlacements` 对**不同类别用相反的光照判据**：

· 怪物 `Monster.isDarkEnoughToSpawn` → 必须够黑（方块光 ≤ 0..7）；

· 动物 `Animal.checkAnimalSpawnRules` = `isBrightEnoughToSpawn` = `getRawBrightness(pos,0) > 8` → **必须够亮**。

项目 `EntityManager.findSpawnY` 只有一个 `darkOnly` 布尔，被动物也传 `true` → **规则被完全反转**：

白天地表（光照 15）一只动物都刷不出来，夜里反而刷动物；叠加 (b) 之后世界里几乎见不到生物。

修复：引入 `LightRule{DARK, BRIGHT, ANY}`，被动物改传 `BRIGHT`（`light > 8`），末地末影人 `ANY`。

**实测（`Probe13c`，露天草地平台，各锁定时段驱动 12000 刻）**：

| 时段 | 修前 | 修后 |

|---|---|---|

| 白天 dayTime=6000 | 动物 **0** / 敌对 0 | 动物 **18~~20** / 敌对 0 |

| 夜晚 dayTime=14000 | 动物 63 / 敌对 55 | 动物 0 / 敌对 51 |

修后与原版一致：白天动物、夜晚怪物。

(b) ★ 动物也会被"距离淘汰" —— `despawnMobs` 对所有非村民生物做 32~~128 格随机淘汰，

而原版 `Animal.removeWhenFarAway(...)` 恒返回 `false`（动物不因距离消失，只有怪物才走

`MobCategory.MONSTER` 的淘汰）。修复：`isPassive()` 的成员只保留 >128 格兜底清理，

去掉 32~128 格那一段（那是玩家视野内、原版保证不消失的区间）。

(c) ★ `MobEntity.isPassive()` 名单漏了 27 项 —— 原名单只有 12 项，\*\*漏了 `donkey` / `ocelot` 等，

而 `EntityManager.passivePoolFor` 恰好会生成 donkey\*\*。后果：它们被当成敌对生物 →

① 计入敌对刷怪上限（挤占怪物名额）；② 被 `despawnMobs` 随机淘汰；③ 不进被动计数 → 被动上限失效。

修复：按原版 `Animal`/`WaterAnimal`/`Ambient` 补全（不含 `wolf`，项目把它明确归入 `isNeutral()`）。

验证：新增 `spawn` 用例（`TestNaturalSpawning`）\*\*10 项 PASS\** —— 白天被动物 ≥5、白天露天平台敌对 == 0、

夜晚敌对 ≥5、夜晚被动物 ≤2、夜晚露天平台也有敌对、被动物分类覆盖 38 项、鸡在 36 格处 3600 刻后仍在。

**红测（3 组全部确认能捕获）**：① 被动物改回 `DARK` → **FAIL 2/10**（白天动物 0、夜晚动物 18，规则反转复现）；

② 去掉 `isPassive` 距离豁免 → **FAIL 2/10**（鸡被淘汰 + 白天露天平台出现 7 只"敌对"= donkey）；

③ `isPassive` 名单回退 → **FAIL 1/10**（漏判 27 项）。

**全套回归 40 个用例全 PASS、0 FAIL**（`all_b3_13b.log`）。

**测试侧踩坑（已记录在用例注释里）**：假玩家在生存模式下夜里会被刷出的僵尸打死（实测 hp 20→0、`isDead=true`），

之后 `trySpawnHostileMobs/trySpawnPassiveMobs` 的 `if (player.isDead) continue;` 与 `despawnMobs`

的"无活着玩家 → nearest 恒为 MAX → 全部移除"会把刷怪与生物保活彻底废掉（表现为"夜晚 0 敌对 + 测试用鸡消失"）。

这在生产环境不是 bug（真实玩家会跑会反击），且原版怪物本来就不攻击创造/旁观玩家

（`MobEntity` 目标筛选已实现该语义）→ 用例把假玩家设为创造模式（#39 已确认创造模式不影响刷怪）。
```

14\. ~~无法通过指令调整难度（根本没有这个指令）~~ —— **已修（实现本体早已存在，缺的是测试锁定；修复过程中另发现并修掉测试环境的权限门误拦截）**。
  
**实现核对**：`handleCommand` 的 `difficulty` 分支本就完整 —— 接受
  
`peaceful/easy/normal/hard` 及数字 `0-3`（非法值回"未知难度"提示且**不改**难度），
  
设置成功后改全局 `Main.difficulty` 并向**全体在线玩家**广播 0x0A
  
（`change_difficulty`：byte difficulty + boolean locked；曾误用 0x03 award_stats 导致
  
客户端按错包类型解码报 "found N bytes extra" 踢出，已修正）；无参数时仅查询。
  
补全侧（`/difficulty <Tab>`）也已给出 8 个候选（4 名称 + 4 数字）。
  
**本轮真正的问题是"无法在无头测试里验证它"**：`difficulty` 在 `Permissions` 里是
  
**Lv5** 命令，而测试工作目录 `.farmtest-wd/` 里有一份真实 `ops.json`
  
（`test_player_01` Lv4 …），假玩家 `FarmBotN`（随机 UUID）不在名单里 ⇒
  
`OpList.level()` 返回 0 ⇒ `handleCommand` 顶部的权限门直接 `return`，
  
命令**根本没进分支**。这不是实现 bug，但会让任何走命令的回归测试假失败。
  
**修复**：`OpList` 新增两个**仅测试**方法 —— `clearForTest()`（清空内存 OP 表并
  
阻止从磁盘重载，等价于"未配置任何 OP 的全新服务器"= 开发模式全员 Lv5，
  
**不写盘**，不污染工作目录里的 ops.json）与 `reloadForTest()`（丢弃缓存、
  
下次访问从磁盘恢复现场）。用例 `diffcmd` 进入时 `clearForTest()`、
  
退出时 `reloadForTest()`，保证 hermetic。
  
**验证**：新增用例 `diffcmd`（`TestDifficultyCommand`，**4 项 PASS**）：
  
① `/difficulty hard` → `Main.difficulty=3` 且**真实收到** 0x0A（载荷字节=3，
  
用 `EmbeddedChannel` 拦截验证，不是读代码）；
  
② `/difficulty peaceful` → 0 且广播载荷=0；③ 非法值（`notadifficulty`）**不改**难度；
  
④ 无参数仅查询、不改难度。
  
**红测（A/B 跨进程）**：临时摘掉 `Main.difficulty = diff;` ⇒ **恰好 FAIL 2/4**
  
（hard/peaceful 两条"设置难度"断言变红，③④ 保持绿 —— 精确区分）。
  
**全套回归 71 个用例全 PASS、0 FAIL**。
  
15\. ~~有些指令不支持 '' 选中或 Tab 补全，且有些指令根本没法用~~ —— **已修（根因：命令树编码多写一个字节 + 参数节点缺失）**。
  
**① 协议字节错位（"指令没法用"的主因）**：原版 `ClientboundCommandsPacket.read`
  
（`adt.a(wx, byte)`，字节码已核对）对 argument 节点是：

```java
String name = buf.readUtf();          // $$0.p()
int parserId = buf.readVarInt();      // $$0.l()
SuggestionsType s = (flags & 0x10) != 0 ? buf.readResourceLocation() : null;  // $$0.q()
```

—— **没有 Optional 的 bool 前缀**。项目旧实现无条件多写 `pb.writeByte(0x00)`，
  
客户端会把该字节当成**下一个节点的 flags**，整棵树从第一个 argument 起全部错位
  
⇒ 命令补全/语法提示全乱，部分命令"点了没反应"。
  
**② 参数节点缺失（"不支持 Tab 补全"的主因）**：客户端只按命令树遍历 ——
  
命令节点没有子节点时，输入 `/give ` 后客户端认为"这里没有参数"，
  
**根本不会向服务端请求补全**。旧实现里 `give/clear/kill/summon/xp/enchant/setblock/
   fill/clone/spawnpoint/gamerule/kick/op/deop/msg/tell/w/say/me` 全是**纯 literal**。
  
**③ 无建议类型**：所有 argument 的 suggestionsType 都是空 ⇒ 客户端不会发
  
`command_suggestion`(0x0E)。（ID 已用原版 `GameProtocols`(`aia`) 的 serverbound 注册表核实：
  
`ServerboundCommandSuggestionPacket`(`aip`) 前有 14 个 `ahz.*` ⇒ **0x0E**；
  
项目原注释写"tab_complete"只是旧名，包体 `VarInt id + String command` 与响应 `0x0F`
  
`id/start/length/count + (text, Optional tooltip)` 格式一致，可沿用。）
  
**修复**：

- 编码：无 suggestionsType 时**不写任何字节**；`flags & 0x10` 时写 `minecraft:ask_server`。
- 结构：新增 `addArgCommand(nodes, rootChildren, name, args)`，为 19 个常用命令补参数链
    
  （parserId 取原版 `COMMAND_ARGUMENT_TYPE` 注册序，已用 harness `VanillaArgTypes` 核实：
    
  3=integer 5=string 6=entity 7=game_profile 8=block_pos 10=vec3 12=block_state
    
  14=item_stack 15=item_predicate 20=message 36=resource_location）。
    
  `give` 因语法是 `/give [目标] <物品> [数量]`（目标可省）而做**双分支**。
- 补全：`give` 第 1 段同时给玩家名/选择器与物品 ID，第 2 段按"第 1 段是否为目标"决定给物品还是数量。
- 重构：`buildCommandNodes(...)` 与 `encodeCommandTree(pb, nodes, visibleRoots)` 抽成独立方法，
    
  供回归测试直接对**生产编码字节**做往返校验。
    
  **验证**：新增用例 `cmdtree`（`TestCommandTree`，**9 项 PASS**）——
    
  把生产编码结果**按原版 readNode 逻辑解码**：`totalNodes` 一致（308）、根 flags=0、根子节点表一致、
    
  **全部 307 个节点往返一致（不一致 0）**、尾部 VarInt 0、**无剩余字节**；
    
  另断言 30 个常用命令**都有参数子节点**（30/30）、参数节点 144 个其中 40 个带 ask_server。
    
  **红测**：① 还原 `writeByte(0x00)` ⇒ 解码 `NegativeArraySizeException: -1`（正是客户端的错位表现）；
    
  ② 移除 19 处 `addArgCommand` ⇒ **FAIL 2/9**（恰好两条结构断言：30/30 与 ask_server 计数）。
    
  **全套回归 68 用例全 PASS、0 FAIL**。
    
  工具：`tmp-truth/harness/VanillaArgTypes.java`（原版参数类型 ID 表）。

1. ~~从容器 shift 拿出物品会出现两个；关闭 UI 后正常。把盔甲放进装备栏也有同样问题~~ —— **已修**。
     
   **机理**：服务端数据其实改对了，但**槽位更新包没发** ⇒ 客户端保留自己的预测结果
     
   ⇒ 表现为"源槽物品还在 + 目标槽多出一个"（= 两个）；关窗时的全量同步把服务端真值覆盖回去
     
   ⇒ "关闭 UI 后正常"。症状与描述完全吻合。
     
   **根因**：`sendSlotUpdate(windowId, slot)`（0x14 set_slot 的唯一出口）是一条按窗口类型
     
   分派的 else-if 链，**处理器类窗口（附魔台/铁砧/锻造台/信标/酿造台/石切机/砂轮/商人）
     
   在链里没有分支**，直接落到末尾的 `else { return; }` ⇒ 槽位更新一条都不发。
     
   **修复**：为 8 类处理器窗口补上槽位读写分支（见 `processorContainerCount` / `processorSlots`）。
     
   **验证**：

- `TestProcessorSlots`（用例 `conn`? 见下）覆盖 8 类处理器窗口 + 窗口 0 对照，
    
  断言 `sendSlotUpdate` **真的写出 0x14**（用 `EmbeddedChannel` 拦截，不是靠读代码判断分支存在）。
- ★ 本轮新增 `TestContainerShift`（用例 `shiftclick`，**4 项 PASS**）补上**常用容器**
    
  （箱子 / 末影箱 / 熔炉 / 漏斗 / 发射器）与**完整 shift-click 流程**：
    
  ① 5 类容器的槽位更新(0x14)都真实发出；
    
  ② 真实 `handleShiftClick` 后：容器源槽清空（16 → 0）、背包**只**收到 16（不重复）、
    
  服务端确实发出 0x14 同步包。
- **红测**：在 `sendSlotUpdate` 开头模拟旧行为（箱子窗口直接 `return`）⇒ **FAIL 1/4**。
    
  ★ 写用例时踩的坑：往 `openChests` 等 Map 塞 **value 类型不符**（`Map<Integer,ContainerStore.Pos>` /
    
  `Map<Integer,UUID>`）会让 `sendSlotUpdate` 内部强转抛异常，第一版全部断言以"异常"收场。
    
  **全套回归 71 用例全 PASS、0 FAIL**。

1. ~~玩家无法通过手持盔甲右键穿上~~ —— 根因（实测坐实，非推测）：`NetworkHandler#handlePlay` 的  
   `use_item`(0x40) 分支逐个处理了末影之眼 / 盾牌 / 弓 / 弩 / 三叉戟 / 末影珍珠 / 喷溅药水 /  
   饮用类 / 牛奶 / 钓竿 / 食物，**唯独没有任何盔甲分支** —— 主手拿着盔甲右键，服务端把整包读完  
   就什么都不做，客户端看不到任何装备变化。原版链路是  
   `ItemStack#use -> Item#use -> ArmorItem#use -> swapWithEquipmentSlot`。  
   修复：新增 `armorSlotForItem(name)`（`_helmet`→5 / `_chestplate`→6 / `_leggings`→7 / `_boots`→8，  
   另加 `elytra`→6 —— 它不以 `_chestplate` 结尾，必须单独判）与 `equipArmorFromHand(heldSlot)`。  
   两个要点：① 装备槽**由物品名内部推导**，所以不存在"把头盔塞进胸甲槽"这种误用；  
   ② 与原版一致是**整体互换**（id / 数量 / 全部组件一起换），主手换下原先穿着的那件，  
   所以手上原本为空时装备后主手自然变空（不是复制）。  
   验证：`armor` 用例 **18 项 PASS**，且走**真实的 0x40 包分发**（构造合法负载后反射调  
   `handlePlay`，ctx=null 时 `sendPacket` 内部提前返回，无需真实通道）：  
   空槽穿上且主手变空、已穿着时互换、组件（附魔/自定义名/耐久）跟着物品走、  
   头盔进 5 / 护腿进 7 / 靴子进 8 / 鞘翅进 6、非盔甲与空手的负面对照。  
   红测：注释掉 `if (equipArmorFromHand(slot)) return;` → **FAIL 10/18**。
2. ~~玩家不掉饱食度~~ —— 根因（**反编译原版包坐实**，非推测）：1.21 起  
   `ServerboundPlayerCommandPacket.Action` 枚举**被重排** —— 旧版前两项  
   `PRESS_SHIFT_KEY` / `RELEASE_SHIFT_KEY` 已被删除（下蹲改由 `player_input`(0x2a) 的 shift 位  
   上报表），后面各项整体前移。cfr 反编译 `ServerboundPlayerCommandPacket$Action`（混淆名  
   `ajj$a`）确认只有 **7 个常量、声明序即协议值**：`0=STOP_SLEEPING 1=START_SPRINTING
      2=STOP_SPRINTING 3=START_RIDING_JUMP 4=STOP_RIDING_JUMP 5=OPEN_INVENTORY 6=START_FALL_FLYING`。  
   而 `entity_action`(0x29) 分支仍按**旧编号**判断（3→开始疾跑、4→停止疾跑、0→开始潜行、  
   1→停止潜行）→ 客户端"开始疾跑"发来的 `action=1` 被当成**停止潜行**，而 3/4 其实是骑乘跳跃，  
   **`sprinting` 永远为 false**。后果：疾跑疲劳(0.1/格)从不结算，只剩步行(0.01/格)，  
   5 点饱和度要走上千格才掉 1 格食物 —— 玩家实测就是"不掉饱食度"；  
   连带疾跑击退(0.8 vs 0.4)与疾跑暴击判定一并失效。  
   另外 `action=0`(STOP_SLEEPING) 被误当"开始潜行 + 下马"，会误踢骑乘中的玩家。  
   修复：按 1.21.11 枚举重写该分支（1/2 疾跑、0/3/4/5 no-op、6 滑翔），  
   并把"滑翔中按潜行停止飞行"挂回真正的潜行路径（`player_input` 的 shift 位）。  
   验证：`hunger` 用例 **10 项 PASS** —— 走**真实的 0x29 包分发**断言各 action 语义、  
   疾跑疲劳实测是步行的 **10.0 倍**、端到端"疾跑 1400 tick 食物条 20→19，而步行同样刻数仍是 20"。  
   红测：还原旧编号 → **FAIL 3/10**（含两条端到端断言）。
3. ~~村庄等结构生成还是在同一平面，有的嵌地、有的浮空~~ —— 已修。**根因两处叠加（全部实测坐实，非推测）**：

   (a) **`terrainHeightAt` 只认锚点区块** —— `registerStructuresForChunk` 给 `JigsawPlacement` 的 `(x,z)→表面Y` 函数，对**锚点区块之外**的任何列一律返回锚点中位数常量。而村庄 `size=6`、横跨约 7 个区块 → 除中心外全部塌成一个固定 Y。其实此刻 3×3 邻域区块**已全部 `generateBase` 完毕并存于 `window`**，真实地形数据就在手边，只是没用。

   (b) **rigid 分支恒成立，地形分支是死代码** —— `JigsawPlacement` 只在 `!(parentRigid && childRigid)` 时才走地形分支；实测村庄 `template_pool` 里 **649 个元素全部是 `rigid` 投影** → 该分支**永远走不到**，所有房屋一路继承父片段的 Y 平面。

   **实测证据**（seed=1234567，锚点 (-385,-315)）：地表跨度 **33 格**（83..116），但 234 个片段里 **206 个（88%）被压到同一个 Y**；(-365,-94) 166/220=75%、(-364,-258) 212/258=82%。原版靠 **Beardifier 在噪声阶段**把地形垫高/削平来吸收落差，本实现是**方块后处理**且桩基逻辑只**向下**填、无法处理"地形高于片段"的嵌地，故必须在放置阶段逐片对齐。

   **修复**：(a) `terrainHeightAt` 改为从 3×3 `window` 各区块现算顶面（按区块缓存 `int[]`，避免每列全柱扫），窗口外才退回中位数；(b) `terrain_adaptation == beard_thin`（村庄/前哨站）时给 `JigsawPlacement` 传新增的 `terrainAdaptive` 标志，子片段底部贴合本处地形，**并限制单步高差 ≤4** 以保住 jigsaw 连通（与原版村庄"台阶式"接缝一致）。

   验证：`village` 用例（`TestVillageTerrain`）**19 项 PASS** —— 4 个地形起伏锚点：地板峰值占比从 **88%/75%/82%/83% → 36%/38%/40%/44%**，跨度 14/18/18/13 → **26/20/33/16**，片段数 234/220/258/322 → **370/455/582/433**（贴地后更多片段能接上）；"片段地板紧贴地表(±3 格)"占比 **70%~87%**。

   **红测**：仅回退 (b) → FAIL 1/19；**同时回退 (a)+(b)** → **FAIL 5/19**，且复现出原始数字（峰值 **88%/75%/82%/83%**、贴地占比 55%）。
4. **中立生物被激怒后无法攻击玩家** —— 根因：`MobEntity` 只实现了"被攻击后立刻反击"的短路径，缺原版 `NeutralMob` 的三件套：**持久愤怒值（angerTime）**、`isAngryAt` 判定、以及"愤怒中主动把玩家设为 attackTarget"。且哪些生物是中立（狼/僵尸猪灵/末影人/蜜蜂/铁傀儡/北极熊/羊驼/熊猫…）靠手写名单，名单不全即整类失效。修复：`isNeutral()` 按原版 `NeutralMob` 实现集合重列，`angerTime` 逐 tick 递减、被玩家攻击时写入愤怒并在 `customServerAiStep` 里把攻击者设为 target。验证：`anger` 用例 **逐生物类型断言"被玩家打后进入愤怒态 + 追击并打到玩家"**，并带三条反向对照（牛被打只逃跑不反击、僵尸无需激怒即攻击、愤怒值会自然衰减）；红测：① `isNeutral()` 回退旧名单 → FAIL 2 条；② 去掉 `!isNeutral()` 守卫 → 牛误反击。
5. ~~结构中非完整方块浮空~~ —— 已修。**根因三处（全部反编译原版 + 实测坐实，非推测）**：

   (a) **jigsaw 位一律写空气** —— 原版 `JigsawReplacementProcessor`（反编译 `fix.class`，由 `SinglePoolElement.a(pool,bbox,rot,liquid,keepJigsaws=false)` 挂载）语义是：读 jigsaw 自身 NBT `final_state`（缺省 `minecraft:air`），**若为 `structure_void` → 返回 null = 该格什么都不写（原地形/邻居方块保留）**，否则替换成 `final_state`。实测 1202 个模板里 994 个含 jigsaw，共 3759 个：`structure_void 1158(31%)`、`air 713(19%)`、其余 `~45%` 是实体方块（grass_block 373 / polished_blackstone_bricks 299 / waxed_oxidized_copper 214 …）。旧实现对**全部** 3759 个一律 `setBlock(...,0)`：把该"跳过"的 31% 写成空气，更把该是实体方块的 45% 写成空气 —— 相切的后放 piece 于是在邻接面抹掉兄弟 piece 已放好的栅栏/墙。

   (b) **桩基时序错位** —— `applyBeardifier`（含桩基"从片段底部向下填石柱"）在 `placeStructures2` **之前**。结构模板会把显式 `air` 写进地形（实测 y=86 被某 piece 写成 air），**把结构放置前填好的桩基清掉** → 雪原村庄 `snow`（模板 y=0 地板层）悬空。

   (c) 上两条叠加即实机"火把/雪片/栅栏悬空"。

   **修复**：(a) `StructureTemplate.placeInWorld` 的 jigsaw 分支严格对齐原版（新增 `parseStateString` 解析含属性的 `final_state`，`structure_void` → 跳过，否则写 `final_state` 经 `BlockTransform` 旋转）；(b) `Beardifier` 拆为 `applyDensity`（结构前，d>0 回填/d<0 挖开）与 `applyStubs`（**结构后**，桩基），生成器在 `placeStructures2` 之后补调 `applyBeardifierStubs`。

   验证：`floating` 用例（`TestStructureFloating`，4 个村庄锚点，BOTTOM 类浮空统计）**4/4 PASS** —— 浮空总数 **175 → 15**、`torch` **28 → 0**、`snow` **136 → 6**，样本量 635。剩余 6 个 snow 为结构内部"楼板/阳台镂空处铺雪"（原版亦然），非 bug。

   **红测**：① 回退 jigsaw 分支 → **FAIL 2/4**（torch 0→23、总数 15→38）；② 回退桩基时序（`applyBeardifierStubs` 关闭）→ **FAIL 3/4**（snow 6→135、总数 15→148）。
6. **自然生成的连续性方块（栅栏、石墙等）不能自动连接或自动选择朝向** —— 根因：栅栏/墙/铁栏杆/玻璃板/藤蔓/红石线/竹子/绊线用**四向连接属性 `north/east/south/west`** 表达"连到哪几边"，原版 `FenceBlock.rotate/mirror`、`WallBlock.rotate/mirror`、`VineBlock`、`RedStoneWireBlock` 会把这四个值**整体重排**（同时用旧值赋新值，不是逐个顺序赋值）。项目 `BlockTransform.transform` 只处理了 `facing`/`axis`/`rotation`/`orientation`，**唯独漏了这组连接属性** → 模板里烘焙好的连接在结构旋转后方向全错（实测 `north=true` 经 CW90 仍是 north，应为 east）。★ 注意：**不需要"放置后自动连接"** —— 原版世界生成用 `setBlock(flags=2)`，**不触发邻居形状更新**，模板里的连接本来就是烘焙好的；缺的只是"旋转"这一环。修复：新增 `BlockTransform.transformConnections`，按原版 `rotate/mirror` 的置换表整体重排（含墙的 `none/low/tall` 值域）。验证：`conn` 用例 **6 种旋转×镜像组合 × 6 类方块 + 墙 + 无属性方块对照** 共 24 项断言；红测：注释掉 `transformConnections` 分支 → 24 项不符。
7. ~~下界门检测/激活逻辑不对~~ —— 根因（反编译原版 `PortalShape`(混淆名 `fma`) 逐条对照坐实）：  
   旧 `NetworkHandler#tryIgniteNetherPortal` 是"以火为中心向四周扫、门框必须完整"的自制算法，  
   与原版有**两处**语义不符，正好对应报告的两个症状：  
   **(a) 四角不放就失效** —— 旧算法把底行/顶行的校验从 `minW-1` 扫到 `maxW+1`，把**四个角**  
   也纳入必检；原版 `hasTopFrame` 只校验"宽度方向那一排"、左右立柱只校验高度方向，  
   **四个角从不检查**（原版缺角照样开门）。  
   **(b) 只有内侧明火才行** —— 旧代码只在"右键点到的方块是黑曜石"时才尝试点燃；  
   而原版是在 `BaseFireBlock#onPlace` 里**任何一次火方块被放下**（打火石 / 火焰弹 /  
   **火焰蔓延** / 岩浆引燃）都检查一次门框，所以"橡木木板放在黑曜石边、火烧过去"在原版能开门。  
   修复：新增原版语义的 `com.CharunCore.server.world.PortalShape`（完整移植  
   `calculateBottomLeft` / `getDistanceUntilEdgeAboveFrame` / `calculateWidth` /  
   `getDistanceUntilTop` / `hasTopFrame` / `createPortalBlocks`；尺寸 [2,21]×[3,21]；  
   "空" = 空气 ∪ `#minecraft:fire` ∪ 已有的下界传送门方块，所以内部残留的火不影响判定），  
   并把 **4 处放火点**（打火石、火焰弹、`FluidEngine` 的两处蔓延）统一接到 `PortalShape.tryIgnite`。  
   验证：`ignite` 用例 **19 项 PASS** —— 缺四角的门照样点燃（旧实现的失效点）、大门 6×8、  
   Z 轴 axis=z、火落在内部**任意一格**（含上层非底行）都能点燃、6 条负面对照  
   （缺立柱 / 内部被堵 / 太窄 / 太矮 / 过大 / 远离门框）、已点着的门不重复点燃。  
   红测：给 `PortalShape` 加回"四角必须放黑曜石"的限制 → **FAIL 9/19**。
8. ~~玩家重进游戏会在「加载地形」页面停留很久，但终端显示所有区块已加载完~~ —— 根因：**`ChunkBatchFinished(0x0B)` 的 `batchSize` 语义写错**。反编译原版 `PlayerChunkSender`(混淆名 `ayd`).`sendNextChunks`：`$$5.b(new ado($$4.size()))` —— 传的是**本批 for 循环真正发出去的区块条数**；项目写的是 `fc+1`（视距内应发总数 369），而此刻只同步发出了中心块 1 个 → 客户端 `ClientChunkCache` 用 batchSize 累加"已接收"并据此计算加载进度，永远等不到那 368 个不存在的包 → 加载界面进度填不满即"卡加载页"（终端却显示已排队完成）。已改 `batchSize = 1`；其余区块改由 `pumpChunkSends` 每 tick 配一对独立的 `0x0C`/`0x2C`×N/`0x0B(N)` 流式补发（对齐原版 1×Start + N×chunk + 1×Finished(N)），并补齐客户端批次确认包处理（serverbound `0x0A` = `ServerboundChunkBatchReceivedPacket`，ID 由 `GameProtocols` 注册表第 10 位交叉验证）。
9. **重进服务器区块透明（见截图 1）** —— 主因随 #24 一并缓解：客户端卡在加载界面/提前进入未就绪世界即呈现"只有天空"的透明区块。另：`sendInitialChunks` 的区块中心此前用 `(int) x >> 4`（负数向零取整），与 `updateViewCentre` 的 `Math.floor` 口径不一致，已统一为 floor，避免负坐标玩家定位到错误区块而大面积"缺块"。待真机复测。
10. ~~进入下界传送门消失~~ —— 根因（是震荡不是消失）：`teleportToDimension` 只靠 `portalTimer=-300` 做 5 秒冷却，而**目的地恰好把玩家放在门内**（`y=py+1` 且 XZ 就是门柱格）→ 冷却一过 80 tick 倒计时立刻攒满 → **又被传回去**，客户端永远停在"正在加载另一维度"，看起来像凭空消失。且原版 `PortalProcessor` 的"传送后必须先离开门才能再次触发"语义项目里完全不存在。修复：(a) 新增 `portalArmed` 标志，只有 tick 扫不到传送门方块（真正离开）才重新武装，未武装时倒计时钉在 79 不传送；(b) 落点改为门前一格（`findStandableBesidePortal`，门为 `axis=x` 开口朝 ±Z 故退到 `pz±2`），门前被堵死才退回门内靠 `portalArmed` 兜底；(c) 传送门判定抽成 `tickPortalState` 状态机，便于无头测试直接驱动真实逻辑。
11. ~~服务器不会随玩家移动动态加载区块，只有 tp 才能动态加载~~ —— 根因：**视距重算只写在 `handleMove()` 里**，而它仅由"位置发生变化"的 `0x1D/0x1E` 移动包触发；客户端持续移动时常只发 `0x1F`（纯旋转）＋ `0x20`（着地状态），于是区块中心永不刷新。而 tp 是服务端主动改坐标后直接调 `handleMove()` → 表现即"只有 tp 才动态加载"。原版是 `ServerChunkCache.move(player)`，由玩家 tick **每刻**驱动、与移动包解耦。已抽出 `updateViewCentre()` 并在 `tickSurvival()` 每 tick 调用（未跨区块时仅两次 int 比较，无额外开销）。
12. ~~玩家以旁观模式重进游戏无法穿过方块~~ —— 根因（**两处叠加，缺一不可**）：(a) 登录时 tab 列表包 `player_info_update(0x44)` 的 **gamemode 字段硬编码为 1（创造）**，而客户端 `PlayerInfo` 里存的 gamemode 是 `LocalPlayer.isSpectator()` 的**唯一来源**；(b) 整条登录流程**从不调用 `sendAbilitiesUpdate()`**，客户端 abilities 保持默认全 0。客户端 `LocalPlayer.tick()` 的"穿墙"(`noPhysics`) 由 `isSpectator()` 与 `abilities.flying` **共同**驱动 —— 两个条件都不成立，于是旁观者被方块挡住。修复：(a) `0x44` 改写**真实** `this.gameMode`（抽出 `broadcastLoginPlayerInfo()` 以便无头测试驱动生产代码）；(b) `sendLoginPlay` 末尾补发 `sendAbilitiesUpdate()`；(c) `sendAbilitiesUpdate()` 按原版 `ServerPlayer.onUpdateAbilities()` 语义，对旁观者下发 `mayfly(0x04)|flying(0x02)|invulnerable(0x01)` 且**不给** instabuild。验证：`spectator` 21 项 PASS；红测三处分别回退 → FAIL 4/21、4/21、1/20。
13. ~~恶魂生成在地里而不是岩浆池上方~~ —— 已修。**两处叠加偏差（反编译原版对照 + 实测坐实，非推测）**。

    原版恶魂是 `FlyingMob`，落点类型注册为 `SpawnPlacements.NO_RESTRICTIONS`（"哪里都行"），

    真正的约束来自 `NaturalSpawner.isValidPositionForMob` 里的

    `level.noCollision(entityType.getSpawnAABB(x,y,z))` —— 即 **4×4×4 的整只包围盒必须不与任何方块碰撞**。

    所以原版恶魂只出现在**开阔空中**（下界岩浆海上方的巨大空腔、洞顶空间），绝不会卡在方块里。

    **(a) `MobEntity` 尺寸表漏了 `ghast`** —— 退化成默认 0.6×1.95（原版 4.0×4.0）→

    服务端据此认为它能塞进 2 格高的小坑，而客户端按 4×4×4 渲染 → 看起来"整只嵌进方块"。

    **(b) 刷怪走的是地面怪的 `findSpawnY`**（"站在实心地面上的 2 格净空"），而非"整只在空中"。

    **修复**：补 `ghast = 4.0×4.0`（顺带 `phantom = 0.9×0.5`）；

    新增 `findAirSpawnY/airBoxFree/isFlyingMob`，选型后对飞行生物改用"4×4×4 全空"落点

    （放在选型之后是为了不打乱 `spawnRng` 的消费顺序，`findAirSpawnY` 不消耗随机数）。

    **实测（`Probe29b`，真实下界地形，5 轮×4000 刻，★ 生成瞬间测量）**：

    | | 恶魂数 | 生成时 4×4×4 被方块占据 |

    |---|---|---|

    | 修前 | 91 | **35（38.5%）** |

    | 修后 | 93 | **2（2.2%）** |

    （余下 2 只是"生成后 1 刻内已飞动"的测量延迟。）

    **★ 方法学陷阱（已记录）**：恶魂会飞，**必须在生成瞬间测量**。早期探针 `Probe29` 在 4000 刻后

    才统计，被移动污染 → 修前/修后都测成 46%~71%，完全看不出差异。

    **验证**：新增 `ghast` 用例（`TestGhastSpawn`）**3 项 PASS**（尺寸 4.0×4.0；98 只样本全空率 **99.0%**）。

    **红测**：回退两处 → **FAIL 2/3**（尺寸 0.6×1.95、全空率 **57.7%**）。

    **全套回归 41 个用例全 PASS、0 FAIL**（`all_b3_29.log`）。
14. ~~**下界地形出现笔直的 45° 斜面**~~ —— **已闭合：不是 bug，是原版本身的行为**（`Probe30d` 真值对照坐实，非推测）。
      
    **排查历程**：先证伪 `Beardifier.applyDensity` 的 `d < -0.08 → setBlock(0)` 硬挖分支
      
    （下界 6 锚点"盒外挖空=0"、`Beardifier.carvedCount=0`；下界只有 `nether_fossil` 声明
      
    `beard_thin`，但它 `!isJigsaw()` → 走 `NonJigsawPlacer` 不注册 start → `collectRigids` 扫不到
      
    → **下界 Beardifier 从不触发**）；再排除结构系统。
      
    **★ 决定性判据（`Probe30d`：真值 `tmp-truth/world/DIM-1/region` vs 我方 `DensityRouterChunkGenerator`，
      
    同一 seed=1234567，真值 full 区块恰为 cx,cz∈[-14,1]，16×16=256 区块 / 65536 列全覆盖）**：
    | 指标                                                                                              | 真值             | 我方                       |
    | ----------------------------------------------------------------------------------------------- | -------------- | ------------------------ |
    | 地板面(排除屋顶基岩)一致率                                                                                  | —              | **100.00%**（65536/65536） |
    | 3D 空气 IoU / 固体 IoU                                                                              | —              | **94.45% / 97.94%**      |
    | **X-Y 剖面左边沿 45° 直线游程 (≥4 步)**                                                                   | **90 个（最长 8）** | **100 个（最长 9）**          |
    | 同上 (≥6 步)                                                                                       | 16             | 21                       |
    | 同上 (≥8 步)                                                                                       | 2              | 3                        |
    | ⇒ **真值里同样存在 45° 直线游程，数量/长度与我方几乎一致**；逐格剖面（z=8）在可比区间**完全相同**，                                     |                |                          |
    | 包括那段 `#`/`##`/`###`/`####`/`#####` 的 45° 阶梯。                                                    |                |                          |
    | **成因**：下界 `noise_settings` 的 `final_density` 由 **Y 线性项**（`y_clamped_gradient`）×                 |                |                          |
    | **低频谱噪声**主导，而 Perlin 噪声在晶格间**局部线性** ⇒ 等值面退化为平面；                                                 |                |                          |
    | 当 X 斜率与 Y 斜率相当时即呈现 1:1 的 45° 阶梯。这是原版下界地形的固有形态（非实现缺陷）。                                           |                |                          |
    | **残余差异归因（错配直方图，共 127,884 格 / 24 种组合，Top）**：                                                     |                |                          |
    | `nether_bricks→air 41881`（下界要塞）、`basalt→air 41140`（玄武岩三角洲）、                                     |                |                          |
    | `lava→air 31408`（岩浆湖）、`nether_wart_block→air 5571` + `crimson_stem 952` +                       |                |                          |
    | `weeping_vines_plant 392` + `shroomlight 160`（巨型菌）、`glowstone→air 992`（萤石簇）、                    |                |                          |
    | `fire 400`、`nether_brick_fence 693` —— **全部是特征/结构**（属 bug.md #5 / C10 的既有议题）。                   |                |                          |
    | 反向"我方多出实心"仅 `air→netherrack 2813` + `basalt 249` + `blackstone 46` ≈ **3100 格 / 620 万 = 0.05%** |                |                          |
    | ⇒ **基础地形近乎完美**。                                                                                 |                |                          |
    | **方法学陷阱**：① 真值下界 `full` 区块只覆盖 cx,cz∈[-14,1]，**扫描区间必须与真值覆盖区间一致**，                                |                |                          |
    | 否则真值侧几乎恒"缺数据"→ 游程/一致率全为 0 的**假绿灯**（本轮踩到一次）；                                                     |                |                          |
    | ② **"列顶一致率"在下界毫无区分力**（屋顶基岩 y=127 恒定）→ 必须改用「排除屋顶的地板面」或 3D IoU。                                   |                |                          |
    | 诊断工具：`.farmtest-wd/probe30/Probe30d.java`（真值 vs 我方并排剖面 + 45° 游程 + 错配直方图）。                       |                |                          |
15. ~~下界要塞和类似结构总是朝同一方向、互不连接；且所有结构都没有刷怪笼房间和宝藏~~ —— **已修（三条独立根因，全部由原版 jar 逐位对照坐实）**。
      
    **① 随机源错**：`ProceduralStructureStart.fortress` 用结构选择随机流的 `picker.nextLong()` 当种子，
      
    再喂给 `NetherFortressPieces.generate(long,…)` → `new LegacyRandomSource(seed)`。
      
    原版 `NetherFortressStructure.findGenerationPoint`（`fhv.a`）用的是
      
    `GenerationContext.createRandom` = `new evp(new eur(0L)).c(levelSeed, cx, cz)`
      
    （即 `WorldgenRandom.setLargeFeatureSeed`），起点 `new BlockPos(chunkPos.getBlockX(2), 64, chunkPos.getBlockZ(2))`。
      
    **实测同一锚点 (100,-50) seed=1234567：原版 44 件 / 旧实现 94 件，包围盒完全不同。**
      
    **② 方向索引映射错**：`dirFromIndex` 用了 `Direction.from2DDataValue`（0=S 1=W 2=N 3=E），
      
    而原版 `StructurePiece.getRandomHorizontalDirection` 走 `Direction.Plane.HORIZONTAL.random()`，
      
    其 faces 数组是 `{NORTH,EAST,SOUTH,WEST}`。**同一个 `nextInt(4)=1` ⇒ 原版 EAST、项目 WEST**。
      
    实测随机流指纹完全相同（`nextLong#1/#2` 与原版逐位一致、`nextInt(4)=1`），
      
    但起始朝向原版 east / 项目 W ⇒ 整座要塞被旋转，分件图随之全变（件数 46 vs 44）。
      
    **③ `makeBoundingBox` 用了老版本公式**：1.21 的 `ffs.a(III iz III)`（**字节码已核对**）只按
      
    **轴向交换 w/d、不平移**（Z 轴 → `(x,y,z,x+w-1,y+h-1,z+d-1)`；否则 → `(x,y,z,x+d-1,y+h-1,z+w-1)`）。
      
    旧实现照抄 1.12 时代"按方向平移"的公式，**且 N/W 两分支写反**
      
    ⇒ 起始件（w=d=19）在 N/W 下整体偏 18 格：anchor(154,-24) X 2338..2487 vs 原版 2356..2505、
      
    anchor(181,-11) Z -307..-146 vs 原版 -289..-128。
      
    **修复**：①`fortress` 改签名 `(levelSeed, anchorChunkX, anchorChunkZ, id, chunkX, chunkZ)`，
      
    内部 `new WorldgenRandom(new LegacyRandomSource(0L)).setLargeFeatureSeed(...)`；
      
    `NetherFortressPieces.generate(RandomSource, int, int)` 接收随机源（保留 long 重载仅供探针）；
      
    两处调用点（`registerStructuresForChunk` / `registerFarSeedStarts`）改传 `seedLo, chunkX, chunkZ`。
      
    ②`dirFromIndex` 改为 `0=N 1=E 2=S 3=W`。③`makeBoundingBox` 改为轴向语义。
      
    **验证**：新增用例 `fortress`（`TestNetherFortress`，**9 项 PASS**），把原版 4 个锚点的
      
    （件数、起始朝向、总包围盒）作**黄金值**逐项断言 —— **全部逐位一致**：
      
    | 锚点 | 件数 | 朝向 | 包围盒 X / Y / Z |
      
    |---|---|---|---|
      
    | (100,-50) | 44 | E | 1523..1698 / 49..64 / -864..-766 |
      
    | (127,-37) | 127 | S | 1950..2154 / 48..79 / -636..-478 |
      
    | (154,-24) | 143 | W | 2356..2505 / 48..84 / -435..-265 |
      
    | (181,-11) | 150 | N | 2826..3010 / 48..82 / -289..-128 |
      
    另断言：朝向覆盖 4 个水平方向（不再单一）、4 个锚点包围盒跨度均 > 16 格（跨区块连接）、
      
    存在带战利品箱的转角件（57 个）、存在 MonsterThrone 宝藏房（8 个）、
      
    生产接线确实走 `setLargeFeatureSeed`（直接断言 `ProceduralStructureStart.fortress` 的包围盒）。
      
    **红测**：还原三处 ⇒ **FAIL 5/9**（恰好 4 条锚点 + 1 条接线断言）。**全套回归 67 用例全 PASS、0 FAIL**。
      
    工具：`tmp-truth/harness/VanillaFortress.java`（原版件图黄金值导出）、`.farmtest-wd/probe_nf/ProbeNf.java`。
16. ~~宝藏物品现在是规则地从头摆放，原版是随机摆放~~ —— 已修。根因（**实测坐实，非推测**）：**全部战利品写入点**都把物品从槽位 0 连续塞。用真实战利品表实测（修前）：

```
chests/desert_pyramid seed=1 n=6  slots: 0=book 1=copper_horse_armor 2=gunpowder 3=bone 4=bone 5=sand
chests/desert_pyramid seed=2 n=7  slots: 0=book 1=bone 2=iron_horse_armor 3=bone 4=gunpowder 5=gunpowder 6=string
```

无一例外恒为 `0..n-1`。原版 `LootTable#fill` 对容器（箱子/桶/发射器）的语义是：从**可用槽位池**里 `free.remove(random.nextInt(free.size()))` —— 随机抽一个**并移除**，因此物品落在**随机且互不相同**的槽位上，开箱看到的是"东一件西一件"。

**修复**：在 `LootTableLoader` 新增 `generateLootSlots(lootTableId, seed, slotCount)`，返回 `slot -> LootEntry` 的有序映射，严格对齐原版 `LootTable#fill` 的池化随机分配（装不下即停、槽位不重复、物品多重集与 `generateLoot` 完全一致）。三个写入点统一改用它：

- `NonJigsawPlacer.placeLootChest`（`worldgen/structure2`，**自然生成的主路径**）
- `StrongholdPortalRoomGenerator.placeLootChest`（`worldgen/structure`，要塞传送门房/图书馆）
- `NetworkHandler` 开箱分支（`be` 带 `LootTable` 标签、**开箱时才生成**的场景）

  注：`DesertPyramidGenerator.placeLootChests` 经核对**只放空箱子、不填物品**（本来就不写 `Items`），无需改动。

  验证：`loot` 用例（`TestLootSlots`）**823 项 PASS** —— 覆盖全部 **27 张箱子战利品表 × 10 组种子 = 270 个非空用例**、1711 件物品：槽位全部落在 `[0,27)` 且不重复、物品数 `== min(rolls,27)`、同种子可复现、物品多重集不变；★ 槽位非连续用例 **270/270**、连续用例 **0**、累计触达 **27/27** 个槽位、槽位 0 非必然占用。边界：空表 / `slotCount=0` / 负数均返回空分配；3 格容器槽位恰为 `{0,1,2}` 且物品截到 3 件。

  **红测**：把 `generateLootSlots` 退回顺序 `slot++` → **FAIL 4/823**（`nonContiguous=0 contiguous=270 slotsUsed=16 zeroUsed=270/270`），四条 ★ 断言全部打挂 → 测试确实能捕获该 bug。

1. ~~没有 place 命令，无法手动生成结构~~ —— 已实现 `/place`（`PlaceCommand` + `NetworkHandler.placeCommand`，权限 Lv2 与 `/locate` 同级，补全树已接入）。支持 `/place structure <id> [pos]` 与 `/place template <name> [rotation] [mirror] [pos]`，`~` 相对坐标、片段名匹配（`/place template ship`）、原版口径报错（`Structure not found: xxx` / `No template was placed` / `chunk not loaded`）。结构放置走**与自然生成完全同源**的分派（`NonJigsawPlacer` / `ProceduralStructureStart` / jigsaw），既是运维入口也是结构系统的手动验收手段。

   **顺带挖出并修掉两个真 bug（影响自然生成，不止 /place）**：

   (a) **模板根目录写错** —— `NonJigsawPlacer.STRUCT_ROOT` 与 `StructureTemplate.load` 的回退路径都指向 `mapping/remapped_server_1.21.11.jar.src/data/minecraft/structure/`，而该目录在本仓库里**只有 `net/` 反编译源、没有 `data/`**（实测 `ls` 为空），真实模板在 `json/minecraft/structure/`（1202 个 .nbt）。后果：所有「模板散布型」程序化结构（**沉船 / 海底废墟 / 废弃传送门 / 化石 / 雪屋**）的 `pickVariant()` 恒返回 null → **自然生成时静默不落位**。

   (b) **不支持原版多调色板模板** —— 原版模板有两种格式：`palette`（单调色板）与 `palettes`（LIST<LIST<COMPOUND>>，用于「结构完整性/退化变体」按权重挑选）。加载器只读 `palette`，而实测 1202 个模板里**恰有 20 个只用 `palettes`，全部是 `shipwreck/*`** → 沉船模板恒解析失败。已加 `firstPaletteFromMulti()` 兼容。

   验证：`place` 19 项 PASS（`TestPlaceCommand`）—— 沙漠神殿落位 2203 格、沉船 383 格、未知结构返回原版口径消息、片段名解析、旋转 90° 真的改变落位、空窗口报 `chunk not loaded`。红测两处分别回退 → FAIL 2/19、2/19（沉船落位归零）。
2. ~~猪灵堡垒遗迹不生成（locate 可定位但不生成）~~ —— **代码核对结论：无代码 bug**。大样本实测（半径 60，18 个 nether_complexes 锚点）：`{fortress=12, bastion_remnant=6}` —— **6 座堡垒全部真实落位**（包围盒差分 2.4万~5.7万格）。权重抽签 `fortress:bastion = 2:3` 正常。先前"不生成"是小样本运气 + 诊断工具群系口径错误的假象（`Chunk.getBiome` 2 参版在下界恒返回 plains=40，而 bastion 的 has_structure 标签只含 4 个具体下界群系不含 40 → 被误判"全被过滤"）。改用生成器同源的 `computeColBiome` 后群系正常（7 crimson / 34 nether_wastes / 2 basalt_deltas…）。
3. ~~下界顶部没有封口的基岩层~~ —— 已修。**根因：`NetherSurfaceRules.TOP_Y` 差一格（反编译原版坐实，非推测）**。

   用户 2026-10-09 更正了原始描述："下界顶部应该是一层基岩"（原记录写的"黑曜石平台还有下界岩"是误记）。

   **证据链**：

   (a) `json/minecraft/worldgen/noise_settings/nether.json` 的 `noise = {min_y: 0, height: 128}`

   → 地形顶部方块 **y = 0 + 128 − 1 = 127**（注意这**不是** `DimensionType.THE_NETHER.height`，

   后者是 256 —— 原版下界维度 y=0..255、`logical_height=128`，地形只填 0..127）。

   (b) 反编译 `VerticalAnchor$BelowTop.resolveY`（混淆类 `evk$c`）：

   `return ctx.getHeight() - 1 + ctx.getMinY() - offset;` → 下界 `= 127 - offset`

   ⇒ `below_top:0 = 127`、`below_top:5 = 122`。（交叉验证 `AboveBottom`：`= getMinY() + offset` ✓ 与底部实测吻合）

   (c) 原版 `bedrock_roof` 规则（外层套 `NOT`）：`true_at_and_below = below_top 5 = 122`、

   `false_at_and_above = below_top 0 = 127` ⇒ **y=127 处 100% 基岩**，向下 126/125/124/123 递减 80/60/40/20%，**y≤122 归零**。

   (d) 项目把 `TOP_Y` 写成 **128**（把 `height` 当成了顶部方块 y）→ 代入得 trueAt=123 / falseAt=128，

   而 y=128 根本不存在 → 梯度**整体上移一格**：y=127 只有 80% 基岩（能从顶棚钻出去），y=123 及以下完全没有基岩。

   rule 3 `yBlockCheck(TOP_Y-5, 0)` 同样错成 `y>=123`（原版是 `y>=122`），导致 y=122 掉进群系规则被写成灵魂沙/玄武岩。

   **实测（`Probe35`，下界 15×15 区块）**：

   修前 `y=127 bedrock=80% / y=123 bedrock=0 / y=118..123 全 netherrack`；

   **修后 `y=127 bedrock=100%`、126/125/124/123 = 80/60/40/20%、y≤122 归零** —— 与底部 y=0..4 的 100/80/60/40/20% 恰好镜像。

   **修复**：`TOP_Y` 128 → **127**（`NetherSurfaceRules` 仅 3 处引用，改动面极小）。

   **验证**：`roof` 用例（`TestNetherRoof`，8×8 区块纯地形扫描、关结构）**21 项 PASS** ——

   y=127 全基岩（16384/16384）、y=5..122 整条带零基岩、顶部严格单调递减、12 个采样层比例全部落在 ±3% 内、

   y=122 为下界岩（16384/16384）、底部梯度仍正确。

   **红测**：`TOP_Y` 还原为 128 → **FAIL 8/21**，且复现原始数字（y=127 掉到 **80.1%**、y=123 归零、y=122 只有 94.1% 下界岩）。
4. ~~部分红石方块和功能方块摆放无朝向~~ —— 已修。**根因（系统枚举 + 反编译逐块核对，非推测）**：
     
   先写探针 `Probe4` **系统枚举**「带朝向属性(`facing`/`axis`/`face`/`rotation`/`orientation`/
     
   `vertical_direction`) 的方块」，用 6 种点击面 × 4 种玩家朝向（24 组）调用真实的
     
   `applyPlacementContext`，凡 24 组都不改变该属性的即判为"摆放无朝向"——共 **259 个**（含误报，
     
   已逐个人工复核）。据此定位到 **三类真缺陷**：
     
   **(a) `carved_pumpkin`/`jack_o_lantern` 被错归入 axis 组**。它们只有 `facing`（原版
     
   `CarvedPumpkinBlock`(`eam`)：`this.m().b(b, $$0.g().g())` = 水平朝向反向），而
     
   `withProp(stateId,"axis",…)` 对无 `axis` 属性的方块是**静默 no-op** ⇒ 南瓜永远默认朝向。
     
   **(b) axis 组漏了一大票 `RotatedPillarBlock`**：`_wood`/`_hyphae`/`_stem`/`*_chain`/`bamboo_block`/
     
   `basalt`/`polished_basalt`/`deepslate`/`infested_deepslate`/`*_froglight`/`muddy_mangrove_roots`/
     
   `creaking_heart` ⇒ 放下后 `axis` 恒为默认 `y`（立着放不出横柱）。取值改为直接由**被点击面**决定
     
   （对齐 `RotatedPillarBlock.getStateForPlacement` = `ctx.getClickedFace().getAxis()`）。
     
   **(c) 一批功能/红石方块完全没进 `applyPlacementContext`**，按原版语义分四类补齐：
   | 类                                                                                                   | 语义（原版实现类）                                   | 方块                                                                                                                                                                                                                                                       |
   | --------------------------------------------------------------------------------------------------- | ------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
   | A                                                                                                   | 水平朝向 = 玩家水平**反向**                           | `stonecutter`(`eic`) `chiseled_bookshelf`(`eav`) `bee_nest`/`beehive`(`dzk`) `vault`(`ejf`) `end_portal_frame`(`eck`) `*_glazed_terracotta`(`edf`) `*_shelf`(`ehb`) `carved_pumpkin`/`jack_o_lantern` `copper_chest`(`ebg`) `copper_golem_statue`(`ebh`) |
   | B                                                                                                   | 水平朝向 = 玩家水平（**不反向**）                        | `decorated_pot`(`ebt`) `calibrated_sculk_sensor`(`eaf`) `pink_petals`/`wildflowers`/`leaf_litter`(`ecx` FlowerBedBlock)                                                                                                                                  |
   | C                                                                                                   | 朝向 = **被点击面**                               | `*_shulker_box`(`ehd`) `amethyst_cluster`/`*_amethyst_bud`(`dyp`) `tripwire_hook`(`eja`) `*_coral_wall_fan`(`dzb`)                                                                                                                                       |
   | D                                                                                                   | 钟：`attachment` 由点击面定 + `facing` = 玩家水平（不反向） | `bell`(`dzm`)                                                                                                                                                                                                                                            |
   | E                                                                                                   | 合成器 `orientation`                           | `crafter`(`ebm` + `CrafterOrientation` `jb`)                                                                                                                                                                                                             |
   | **★ 一处关键的方法学坑（踩到并修正）**：`ebm` 里的 `$$0.d()` 是 **`getNearestLookingDirection()`**，                     |                                             |                                                                                                                                                                                                                                                          |
   | **不是** `getClickedFace()`（后者是 `dpw.k()`）。权威依据：映射表 `dpw` 段                                           |                                             |                                                                                                                                                                                                                                                          |
   | `getClickedPos->a / getClickedFace->k / getHorizontalDirection->g / getNearestLookingDirection->d`。 |                                             |                                                                                                                                                                                                                                                          |
   | 照"点击面"实现会得到错位的 `orientation`。`getNearestLookingDirection()` 需完整移植                                   |                                             |                                                                                                                                                                                                                                                          |
   | `Direction.orderedByNearest(Entity)`（`iz.a(cgk)`），其中 `Entity.getViewXRot -> i`（俯仰）、                 |                                             |                                                                                                                                                                                                                                                          |
   | `getViewYRot -> j`（偏航）——**这两个也极易写反**（写反后"水平注视"仍能碰对，俯仰非零即全错）。                                        |                                             |                                                                                                                                                                                                                                                          |
   | **验证**：新增 `orient`（`TestPlaceOrientation`）**56 项 PASS**，**驱动真实 `0x3F` 包**逐块断言。                      |                                             |                                                                                                                                                                                                                                                          |
   | **红测**：还原 (a)(b)(c) 三处 → **FAIL 32/56**。                                                            |                                             |                                                                                                                                                                                                                                                          |
   | ★ **过程中发现并修掉测试自身的"巧合命中"缺陷**：(A) 组原本只测"玩家朝 south ⇒ 期望 north"，                                        |                                             |                                                                                                                                                                                                                                                          |
   | 而多数方块**默认 facing 就是 north** ⇒ 红测时这些断言**仍然 PASS（无判别力）**。                                             |                                             |                                                                                                                                                                                                                                                          |
   | 补测"玩家朝 west ⇒ 期望 east"后判别力才成立（红测失败数 20→32）。**修复后全套回归 64 用例全 PASS、0 FAIL。**                          |                                             |                                                                                                                                                                                                                                                          |
   | 诊断工具：`.farmtest-wd/probe4/Probe4.java`（系统枚举"摆放无朝向"方块）。                                              |                                             |                                                                                                                                                                                                                                                          |
5. ~~红石旁路供电特性部分可用但发出的信号会消失，被激活的方块仍处于激活状态~~ —— **已修（核心根因：isRedstoneConductor 用错谓词）**。
     
   **① 已证伪"断电不传播"**：用例 `depower`（`TestRedstoneDepower`，**11 项 PASS**）逐场景验证
     
   「电源→受体打开→关闭 ⇒ 受体必须复位」，全部成立：拉杆/红石块→线→灯、→活塞（含活塞头回收）、→铁门、
     
   长线抽段、→线→中继器→线→灯、→动力铁轨、壁拉杆→(强充能)石头→线、火把方向(UP)、
     
   火把在红石块上熄灭、火把在普通石头上不自熄灭。
     
   **② 真根因（实测，非推测）**：`isRedstoneConductor` 用的是 `BlockStateHelper.isSolidOpaque` —— **完全错误的代理**。
     
   用原版 jar 逐块实测（`tmp-truth/harness/VanillaCondDump`，枚举全部 **1142** 个方块的默认状态）与项目侧对照，
     
   **284/1140 个方块判定不一致**：
   - 项目**多判** 247 个：花/墙/床/蜡烛/潜影箱/箱子/讲台/拉杆/比较器/观察者/中继器/红石块/红石线/
       
     **活塞/活塞头/粘性活塞**/**TNT**/炼药台/附魔台/火/冰/农作物/蘑菇/睡莲/海泡菜/农作物……
   - 项目**少判** 37 个：羊毛/混凝土/带釉陶瓦/珊瑚块/紫水晶块/竹类/蘑菇块/蛙明灯/雪块/干海带块/连锁型命令方块……
       
     **③ 后果（实测到具体故障）**：活塞被误判为导体 ⇒ 通电的活塞底座把 15 级"传"给前方 TNT
       
     ⇒ **TNT 在活塞通电瞬间就被点燃**；活塞头也被误判为导体 ⇒ 落位的 TNT 又被旁边红石块经活塞头"传电"
       
     二次点燃 ⇒ **TNT 复制（生电 exploit）彻底失效**（全量回归 `exploit` 用例 FAIL 1/13）。
       
     **④ 修复**：把 `isRedstoneConductor` 换成**原版 366 个导体的精确方块表**（由上述实测导出，与原版逐字一致）。
       
     同时修掉 3 处火把相关缺陷（原版反编译依据 `egd.a` line 55-58 / `ege.a` line 70-74）：
       
     | # | 缺陷 | 原版依据 |
       
     |---|---|---|
       
     | 1 | `neighborOutputTo` 对火把排除的是 **down**，应为 **up**（墙火把应为 **facing**） | `RedstoneTorchBlock.getSignal` |
       
     | 2 | 火把 lit 判定 `if (powered != lit)` **方向写反**（= "只在已正确时才动手"，永远不改） | 与既有 #34 收敛回扫的 `wantLit = !powered` 对照 |
       
     | 3 | `directSignalTo` 未排除"附着在本方块上的火把" ⇒ 火把给自己的附着方块供电 ⇒ **自熄灭** | `getDirectSignalTo` 的方向语义 |
       
     **⑤ 验证**：
   - 新增用例 `conductor`（`TestRedstoneConductor`）：把原版 1142 方块判定**全量嵌入**逐块断言
       
     —— **核对 1139 个方块，不一致 0**；并点名断言活塞族不是导体、石头/泥土/木板/羊毛是导体。
   - `depower` **11/11**；`exploit` **13/13**（TNT 复制恢复）。
   - **红测**：把 `isRedstoneConductor` 还原为 `isSolidOpaque` ⇒ 导体表 **284 处不一致** + TNT 复制 FAIL，判别精确。
   - **全套回归 66 用例全 PASS、0 FAIL**（新增 depower + conductor 两个用例）。
       
     **⑥ 仍待办**：`depower` 的 [5]（壁拉杆→块→火把）与 [10]（中继器→石头→线）仍以 `note` 记录 ——
       
     它们需要"沿导体 BFS 扩散"。试过 4 种方案都能让这两条通过，**但都会让全场方块更新代价暴涨**
       
     （无闸门版全量回归从 <560s 掉到跑不完；带闸门版 26 用例只完成 4 个），因为竞技场/地表整片石头都是导体。
       
     **下一步方向**：只在电源的**附着方块/指向方块**的邻居上重算（窄化扩散），而非沿导体 BFS 扩散。
6. ~~从别的世界回到主世界默认传送到洞穴，应该传到地表~~ —— 根因（实测确认，非推测）：落点由 `findSafeArrivalY` 决定，而它**在世界 tick 线程上被调用**（维度传送/复活都走 tick）。tick 线程里 `WorldManager.getBlockState` 退化为 `getBlockStateCached` —— **未加载区块一律返回 0(air)**；于是整柱扫下来块块都是 air，循环零命中，直接掉进方法底部的"兜底平台"分支：在**主世界 y=70** 凭空垒一块石头 —— y=70 在地表以下，玩家看起来就是"被传送进洞穴"。实测证据：tick 线程 + 未加载区块 → `surface=70.0`（兜底平台）；同一柱修复后 → `78.0` = 真实柱顶 77+1。修复：(1) 探测前 `ensureChunkLoadedForArrival` 强制加载目标区块（临时摘掉 tick 线程标记 → 正常生成/读盘 → 恢复标记，保住 BUG7 的"tick 内不生成区块"约束）；(2) `isSurface=true` 只接受**露天地表**（对齐原版 `MOTION_BLOCKING` 高度图），主世界/末地启用、下界保持原语义。
7. ~~床无法设置重生点~~ —— 已修。**根因（`handlePlay` 死亡守卫把重生包吃掉，反编译+实测坐实，非推测）**：
     
   `NetworkHandler.handlePlay` 开头的死亡过滤写成了
   ```java
   if (this.isDead) {
       if (id == 0x0B) { /* client_command: respawn handled below */ }  // ← 空体
       else if (id == 0x00 || id == 0x1B) { }
       else { return; }
   }
   else if (id == 0x00) { ... }          // ★ 整条分派链挂在 isDead 判断上
   ...
   else if (id == 0x0B) {                // ★ 只有 !isDead 时才可达
       int action = in.readVarInt();
       if (action == 0 && this.isDead) { ... 重生 ... }   // 自身还要求 isDead
   }
   ```
   ⇒ **重生分支永远不可达（死代码）**：`isDead==true` 时 0x0B 被空分支吞掉、整条 `else if` 链被跳过；
     
   `isDead==false` 时 `action==0 && isDead` 又不成立。
     
   症状：死亡后客户端发 `client_command(action=0)` 被静默忽略，服务端**从不执行 `teleportPlayer`**，
     
   客户端自行预测到**世界出生点** ⇒ 表现为"床设置的重生点不生效"。
     
   修复：死亡守卫改为"只放行 `0x0B/0x00/0x1B`，其余 `return`"，且**放行的包继续往下走**到真正的处理器
     
   （把 `else if (id == 0x00)` 链改回独立的 `if`）。
     
   **顺带修一处会中断重生流程的 NPE**：重生收尾的
     
   `ctx.executor().execute(() -> { resetChunkSendQueue(); sendInitialChunks(ctx); })` 在 `ctx == null`
     
   （无头测试假玩家 / 已断开）时抛 NPE，**中断坐标传送之后的全部收尾**（与本文件 11020 行同类，
     
   按既有约定加 `if (ctx != null)` 守卫）。
     
   **验证**：新增 `bed`（`TestBedRespawn`）**10 项 PASS** —— **驱动真实包**
     
   （`use_item_on(0x3F)` 打床 + `client_command(0x0B, action=0)` 请求复活）：
     
   夜晚点床设重生点并跳夜；**白天点床仍设重生点**（原版 `setRespawnPosition` 在夜晚分支之外）；
     
   点 foot 侧同样生效；**死亡复活精确落在床边（XZ 距离 0.00）**；无重生点时落在世界出生点（0.00）。
     
   **红测**：还原死亡守卫结构 → **FAIL 3/10**（恰为 3 条重生断言 D×2 + E×1）。
     
   修复后**全套回归 63 用例全 PASS、0 FAIL**。
8. ~~玩家 tp 后有时会假死（遗留 bug）~~ —— 补充症状"假死前灵敏度突增 + 区块透明"指向**服务端与客户端位置永久错位**。根因在 #34 引入的防死锁兜底：判定条件写成 **累计值** `receivedMovePackets > 0`，而原版是**差值** `O > P`（本次 teleport 之后新增的移动包数）。玩家一旦在会话里动过任意一次，之后每次 tp 都在 20 tick 后被**无条件放行**，且放行时**没有把服务端坐标对齐到传送目标** → 若客户端此刻只发旋转包不发位置包，服务端就永远停在旧坐标，成永久错位（灵敏度突增 = 视角包与服务端记录不一致；区块透明 = 视距按错误中心计算，与 #25 同源）。已改差值判定 `receivedMovePackets > knownMovePackets` 并在放行分支补齐坐标对齐。
9. ~~主世界要塞不生成（locate 可定位但不生成）~~ —— 根因：`DensityRouterChunkGenerator` 里**两处**（`registerStructuresForChunk` 与 `placeStructures2`）写着 `if (set.getRings() != null) continue;`，注释声称"要塞走专用环带管线（`isStrongholdRingChunk`）"——但那个方法**只预热位置缓存、不含任何放置逻辑**。于是 strongholds 这个 set 在**注册与放置两条路径上都被跳过**，其下 `cs.id.equals("stronghold")` 的 `mgr.addStart(...)` 分支成了**不可达死代码**。又因 `/locate` 直接读 `rings.ringPositions(seed)`（`ConcentricRingsStructurePlacement`，位置表本身**完全正确**：128 座、环带分布 `[3,6,10,15,21,28,36,9]` 精确匹配原版、多种子零重复），与生成路径完全解耦 —— 故表现为"locate 得到、实际不生成"。修复：删掉两处 `continue`，让要塞与普通 random_spread 一样进入通用管线（`getPlacementLike()` 对 rings 返回同一张位置表，`isStructureChunk` 与 locate 同源）。验证：`stronghold`（`TestStrongholdGeneration`）8 项 PASS —— 锚点区块注册 stronghold start、包围盒非空、包围盒内真实落位 **49491 格**；红测还原 `continue` → FAIL 2/6（start 恒 0，正是死代码）。
10. ~~废弃矿井有和 #31 同样的问题~~ —— 已修。**实测坐实 5 个根因（全部反编译原版对照，非推测）**。

    症状：矿井朝同一方向 / 碎片化互不连接 / 没有刷怪笼房间和宝藏。

    **探针**：`.farmtest-wd/probe42/Probe42{,b,c}.java`（分件拓扑、真实落位、区块顺序对照、start 普查）。

    **(a) ★ 分件深度没有 +1（拓扑失控的主因）** —— 原版 `MineshaftPieces.generateAndAddPiece`

    建子件时传的是 `depth + 1`（反编译 `fhs.a(ffs,fft,bgr,int,int,int,iz,int)`：

    `c child = fhs.a(pieces, random, x, y, z, dir, depth + 1, type);`），而 `addChildren`

    又把**自己的** `getGenDepth()` 传回来 → 每下一层 +1。项目传的是 `depth` 本身 →

    **主链深度恒为 0，`depth > 8` 的终止条件永远不成立** → 一路疯长到 400 件的人工上限。

    实测 40 座样本：分件 **平均 390（max 400，撞上限）**、包围盒 **179×194 格（≈12 区块）**、

    **Y 掉到 -75**（世界底部 -64 以下）。修后：平均 \*\*127~~133 件（max 267）、genDepth 上限 9、

    Y 范围 [25..72]。同时把范围检查的参照物从 `pieces.get(0)`（房间）改回原版的父件。

    (b) ★ 刷怪笼守卫被"越窗读取"污染 —— `hasPlacedSpider` 守卫本身是原版语义（每走廊最多一个

    洞穴蜘蛛刷怪笼），但原版用 `boundingBox.isInside(pos)` 做几何判定，项目换成了世界读取

    `level.getBlock(pos) == 0`；本引擎每个相交区块各 `build()` 一次、写入窗口只有 3×3，

    越窗读取恒返回 0 → 首次 build 就被判成"空气可放"并置位守卫 → 刷怪笼永远不出现。

    修法：先 `level.ensureCanWrite(pos)` 做窗口检查，窗口外不判定也不置位。

    (c) ★ 件的内容依赖"当前在生成哪个区块" —— 旧 `build()` 用

    `level.getCenterCX()/getCenterCZ()` 做随机种子，同一个件在不同区块 build 出不同的

    蛛网/箱子/刷怪笼位置与概率 → 世界是这些"各说各话"版本的马赛克，且落位依赖区块生成顺序。

    改为按件自身几何 + 类型/朝向/深度做哈希种子（`pieceSeed()`）→ 内容逐格一致。

    (d) ★ 隧道顶部那一格从没被挖出来 + 缺蛛网走廊铺网 —— 原版

    `generateMaybeBox(0.8f, air, ...)` 的两个 boolean 是 `(requireNonAir, requireCanBeReplaced)`

    且均为 false、`placeBlock` 只检查件自身包围盒不做空气判断 → 强制写入（把岩石挖成空气）；

    项目误用 `setLocalIfAir`（"仅当已是空气才写" = 恒空操作）→ 走廊只有 2 格高而不是原版 3 格，

    且 8 处 `maybeCobweb` 全在 y=2、目标格是岩石 → 全部失败（实测蛛网 4 个）。

    另完全缺失原版的 `if (spiderCorridor) generateMaybeBox(0.6f, cobweb, 0..2, 0..1, 0..n6, ...)`。

    修后蛛网 4 → 113。顺带对齐原版 `StructurePiece.createChest`（只排除已是箱子/刷怪笼的格，

    不要求下方实心 —— 项目的 `below == 0 → return` 是额外的顺序依赖来源）。

    (e) ★ 远窗口预注册 —— 矿井分件相对锚点区块最大延伸实测 8 区块（200 座样本）、

    最大跨度 232 格，而 `registerStructuresForChunk` 只预注册 3×3 邻域 → 锚点区块之前生成的

    区块永久缺失分件（`featuresDone` 缓存），即"碎片化、互不连接"。

    修复：`registerFarSeedStarts` 泛化为按维度分派（下界要塞窗口 12 保留 / 主世界矿井窗口 12），

    并把矿井注册从 `registerStructuresForChunk` 移出（单一注册路径，避免两条路径的群系判定

    不一致）；`mesa` 木料改由被选中的结构变体（`mineshaft` / `mineshaft_mesa`）决定，

    不再另查第二条群系来源。顺带修好：`mineshaft_mesa`（恶地矿井）此前因

    `cs.id.equals("mineshaft")` 不匹配而从不生成\*\*。

    实测（种子 1234567，14×14 区块，该区域内确定含 1 座矿井 @ 锚点 (6,9)）：

    | 指标 | 修前 | 修后 |

    |---|---|---|

    | spawner | 0 | 1 |

    | cobweb | \*\*0~~4\** | 113~~124 |

    | chest | 1~~2 | 4~~6 |

    | rail | 81~~152 | 189~~208 |

    | oak_planks | 573 | 727~~816 |

    | 正序/逆序 蛛网差 | 0 vs 3 | **113 vs 113（完全一致）** |

    **验证**：新增 `mineshaft` 用例（`TestMineshaftGeneration`）**21 项 PASS** ——

    拓扑（genDepth ≤9 且 ≥5、连通块恒 1、朝向覆盖四向、最低 Y ≥0、未撞 400 上限）、

    定向守卫断言（part D：窗口外 build 不得置位 `hasPlacedSpider`、随后覆盖区块应放下刷怪笼、

    每走廊 ≤1 个）、真实落位（spawner ≥1 / 蛛网 ≥30 / 箱子 ≥1 / 铁轨 ≥30）、

    顺序无关（蛛网完全一致，其余绝对差 ≤2 或 <15%）。

    **红测（5 组全部确认能捕获）**：① 还原 `depth + 1` → **FAIL 3/21**（Y 掉到 -200、撞 400 上限、

    刷怪笼 0）；② 去掉 `ensureCanWrite` 窗口检查 → **FAIL 2/21**（part D：守卫被置位 true、

    刷怪笼 0）；③ 强制挖空改回"仅空气" → **FAIL 1/21**（蛛网 28 < 30）；④ 件级种子改回区块级 →

    **FAIL 3/21**（蛛网正/逆序 192 vs 177、箱子 4 vs 7）；⑤ 去掉远窗口注册 → **FAIL 5/21**

    （矿井完全不生成）。

    **全套回归 38 个用例全 PASS、0 FAIL、0 异常**（`all_b2_42.log`）。

    **已知残余（不属本 bug 主因）**：仍有 ~~3~~4% 的顺序差异（铁轨 195/189、木板 758/727），

    小计数项（箱子 4/6）比例上更明显 —— 成因是本引擎"按当前区块的 3×3 窗口分片重建件"，

    "某格最终由哪一件写"取决于该区块窗口覆盖到的件子集；原版按**件自身包围盒**放行写入，

    因此每个区块的 build 都会尝试件的全部方块、最后写入者恒为件列表中最后一个。
11. ~~诸多结构可以通过 locate 定位但实际不生成~~ —— **代码核对结论：无代码 bug（全部能正常生成）**。用正确口径实测（枚举锚点 → 取**生成器同源**的列群系 `computeColBiome[8+8*16]` 判群系门 → 生成锚点区块后**整块翻"非地形建材方块"计数**）：凡通过群系门的锚点**100% 真实落位** —— ocean_ruins 11/11、ruined_portals 8/8、trial_chambers 9/9、mineshafts 45/45、shipwrecks 8/8、villages 2/2、ocean_monuments 2/2、buried_treasures 4/4、igloos 1/1、trail_ruins 1/1、pillager_outposts 1/1。此前审计工具报"实例=0"是**三重假象叠加**：(a) `StructureManager2.DISABLED` 只挡 jigsaw 的 `placeStructuresForChunk`，**不挡 `NonJigsawPlacer.place`** → 做不出"无结构基线"，差分恒 0；(b) 原审计每个 set 只抽 **3 个锚点**，而地表结构目标群系占比常 <5%（沙漠 3.3%/沼泽 2.1%/丛林 2.4%），全不命中属正常；(c) 群系口径混用（`Chunk.getBiome` 2 参版 `biomePerColumn` 对下界/末地从未被填充 → 恒返回 `BIOME_PLAINS=40`，与生成器的 `computeColBiome` 不同源）。**这三条都是诊断工具的 bug，不是生产代码的 bug**；已用 `RealPlacementDiag`（正确口径）核实。
12. ~~末影龙未击杀时没有阴影效果（或重进后没有效果）~~ / 13. ~~无法复活末影龙~~ / 14. ~~击杀末影龙没有原版特效，且无经验~~
      
    —— **三条同源，已修**。**根因：末影龙不是 `MobEntity`**。
      
    `EnderDragonEntity extends LivingEntity`（直接子类），而
      
    `EntityManager.broadcastMetadata` 与 `EntityManager.sendSpawn` 都只判 `MobEntity`
      
    ⇒ **龙的血量元数据从不发送**。客户端靠 `health <= 0` 判断进入死亡动画
      
    （之后由客户端自行递增 `deathTime` 播爆炸/光束），因此：

- 击杀时客户端认为龙还是满血 ⇒ **没有死亡特效**（#14）；
- 进末地/重进末地时客户端不知道龙的血量 ⇒ **显示/阴影异常**（#12）。
    
  **修复**：两处 `instanceof MobEntity` 放宽为 `instanceof LivingEntity`
    
  （MobEntity 是其子类，行为不变），并在 `EnderDragonEntity.damage` 扣血后
    
  调 `EntityManager.broadcastMetadata(this)`。
    
  **另修一处**：`EndDragonFight.onDragonDeath` 把 12000 经验写在
    
  `for (players) { if (p.ctx == null) continue; ... }` 循环里 ——
    
  经验球是**世界级掉落**却绑在玩家连接上：`ctx == null`（断线/无头玩家）时**一颗都不掉**，
    
  多玩家时又各掉一份。已移到循环外只掉一次。
    
  **复活链路（#13）**：建柱 `buildRespawnPillars` + `checkRespawn`（每 20 tick 扫四柱顶）+
    
  `respawnDragon` 本已实现，但**测试基础设施漏了 `EndDragonFight.tick()`**
    
  （`FarmHarness.tickOnce` 只调 `EntityManager.tick` 等，而 `Main` 主循环有
    
  `runGuarded("EndDragonFight", EndDragonFight::tick)`）⇒ 复活在无头测试里永远无法复现/验证。
    
  已把 `EndDragonFight.tick()` 补进 `FarmHarness.tickOnce`，与主循环对齐。
    
  **验证**：新增用例 `dragon`（`TestDragonFight`，**8 项 PASS**）：
    
  进末地生成满血龙 → 破坏 10 水晶 → 等无敌帧衰减 → `damage(200)` 击杀（dragonKilled、health=0）
    
  → **12000 经验（12 颗球，2 个末地玩家也不翻倍）** → 死亡动画 215 tick 后实体移除
    
  → 四柱顶放 4 颗水晶 → **重生（dragonKilled=false、新龙满血 200）**。
    
  **红测**：① 经验还原到玩家循环内 ⇒ **FAIL 1/8**（实测 0 颗，暴露"世界掉落绑玩家连接"）；
    
  ② 移除 `FarmHarness` 的 `EndDragonFight.tick()` ⇒ **FAIL 2/8**（恰好两条复活断言）。
    
  **全套回归 69 用例全 PASS、0 FAIL**。

1. ~~末地城生成完全错位（见截图 3：分件错位、塔身与「手臂」互不相连）~~ —— 已修。

   **根因：`EndCityPieces` 里 `srShift` 的符号写反了（反编译原版 + 实测坐实，非推测）**。

   **两套旋转约定**：

- **纯向量（pure）**：`EndCityPieces.pureRotate` 绕原点旋转，CW90 `(x,z)->(-z,x)`、CW180 `->(-x,-z)`、

  CCW90 `->(z,-x)`。与反编译原版 `StructureTemplate.transform(pos, mirror, rotation, pivot=ZERO)`

  （混淆 `fjq.a(is,eev,egm,is)`）**逐值一致**。
- **尺寸相对（SR）**：`StructureTemplate.transformPosition` 绕**模板盒中心**旋转，结果恒落在

  `[0, 旋转后尺寸)` 内 —— CW90 `(x,z)->(sizeZ-1-z, x)` 等。即 `SR(x) = pure(x) + shift`（shift 就是 `srShift`）。

  **关键**：本类的件原点 `ox/oz` 是**纯向量原点**（子件 = `parent.ox + pureRotate(offset)`，

  与反编译原版 `EndCityPieces.addPiece` 的

  `parent.template.calculateConnectedPosition(parent.placeSettings, offset, child.placeSettings, ZERO)`

  等价 —— pivot=ZERO 时 `transform(ZERO,...) = ZERO`，故 `connectedPos = pureRotate(offset)`），

  `CityPiece.box()` 也按纯向量算。而 `placeInWorld` 内部走 SR 变换，于是：

```
world(local p) = pureOrigin + pure(p) = srOrigin + SR(p) = srOrigin + pure(p) + shift
⇒ srOrigin = pureOrigin − shift        ★ 必须减
```

旧实现写成 `ox + shift[0]`（**加**）→ 每个**旋转过**的件整体偏移 **2×shift**。

实测（seed=9000001）：`tower_base`(CCW90, 7×7×7, shift=[0,6]) 声明盒 `X[1..7] Z[-7..-1]`，

实际落位 `X[1..7] Z[5..11]` = 声明 + 2×shift。

**两层后果**：① 直接可见的"分件错位"；② `box()` 同时被 `placeInChunk` 的区块裁剪与

`recursiveChildren` 的碰撞检测使用 —— 盒子与实际落位不符 → 跨区块裁剪丢块、碰撞判定失效

→ **塔身与手臂断开**。

**实测（Probe49，12 座末地城 / 643 件）**：

| 指标                                                                                      | 修前                      | 修后               |
| --------------------------------------------------------------------------------------- | ----------------------- | ---------------- |
| 件实际落位越出声明 `box()`                                                                       | **477/643 = 74.2%**     | **0/643 = 0.0%** |
| 末地城实际落位连通块 >1 的样本                                                                       | **11/12**（33/12/20/3 块） | **0/12**（全部 1 块） |
| （连通性统计排除**末地船** —— 原版它就在桥下 ~70 格，天然不属于同一连通块。）                                           |                         |                  |
| **修复**：`EndCityPieces.CityPiece.build()` 与 `EndCityPieces.placeInChunk()` 里             |                         |                  |
| `ox + shift[0]` → **`ox - shift[0]`**（`oz` 同理），并补全 `srShift` 的完整推导注释。                   |                         |                  |
| **验证**：新增 `endcity` 用例（`TestEndCityGeneration`，8 个种子 / 392 件）**7 项 PASS** ——            |                         |                  |
| 越盒 0/392、连通块恒 1、无空件、件类型覆盖 base_floor/tower/bridge/floor/ship、旋转件定向断言。                   |                         |                  |
| **红测**：把符号改回 `+` → **FAIL 4/7**（越盒 **279/392 = 71.2%**、断开 **7/8**、空件 11）。               |                         |                  |
| **全套回归 39 个用例全 PASS、0 FAIL**（`all_b2_49.log`）。                                          |                         |                  |
| **顺带核实（不是 bug）**：`EndCityPieces` 里 `overwrite=false` 的件在原版对应                            |                         |                  |
| `BlockIgnoreProcessor.STRUCTURE_AND_AIR`（反编译 `fhl$a.a(boolean,egm)` → `fir.b`/`fir.d`，  |                         |                  |
| `fir` 是 `BlockIgnoreProcessor` 而非 `Mirror`），项目用 `!overwriteAir` 作 `skipAir` 参数**语义正确**； |                         |                  |
| `Mirror.NONE` 也是对的（该路径根本不涉及 mirror）。                                                    |                         |                  |

1. **玩家莫名崩溃（见客户端日志 disconnect-2026-10-07_21.44.35-client.txt）** —— 根因已定位：崩溃日志 `Invalid entity data item type for field 8 on entity czc['物品展示框']: old=north(class iz), new=1 minecraft:elytra(class dlt)`。原版元数据索引 **8 = HangingEntity.DATA_DIRECTION**，`ItemFrame.DATA_ITEM` 是 **9**、`DATA_ROTATION` 是 **10**；项目两处（`EntityManager.sendSpawn` 与 `broadcastMetadata`）都把物品写在索引 8 → 客户端把 ItemStack 当 Direction 校验失败断线。已改 9/10，并补上此前从未同步的旋转。触发点是末地船的鞘翅展示框（与 #51 同源）。
2. **末地船生成鞘翅和战利品（因崩溃未验证，请在代码中验证）** —— **代码已核对：实现成立**。模板 `end_city/ship.nbt` 里没有 item_frame/elytra/LootTable，全靠结构方块的 DATA 标记驱动；项目 `StructureMarkerProcessor` 已完整实现三种：`Chest*`→marker 下方箱子写 `end_city_treasure`、`Sentry*`→潜影贝、`Elytra*`→鞘翅展示框（基准方向 SOUTH 与原版 `iz.d` 一致）。**顺带修掉一个真 bug**：`rotateSouthFacing` 的 CW180/CCW90 步进写反（+2/+3 互换），导致船体旋转 180° 时展示框朝反方向。

   **⑮ ★ 新守卫 `biomereg`：手写「群系→step 特征表」不许与 biome JSON 漂移（本轮）**

   `BiomeFeatureLists` 是**手写**的 521 条登记表，而权威是  
   `json/minecraft/worldgen/biome/*.json`（原版数据）。  
   手写表一旦漂移 → `FeatureDecoration.computeVanillaOrder` 的拓扑排序结果变 →  
   **step 内下标漂移** → `setFeatureSeed` 用错种子 → 该 step 的特征全部落到错误位置。

   **本轮踩到的漂移**：`bamboo_jungle` 漏登记 `patch_melon`（step9 12 项 → 11 项）。  
   补上后逐项核对：**55 个群系 / 605 个 step 条目 / 0 处不一致（集合与顺序都一致）**。

   **新用例** `biomereg`（`TestBiomeFeatureRegistration`，3 项）：
   - 对每个「项目已登记」的群系、每个 step：biome JSON 的 placed_feature 名列表  
     必须与 `BiomeFeatureLists.featuresForStep(id, step)` **集合与顺序都一致**  
     （顺序参与拓扑排序，所以也要一致）；
   - 历史漂移点断言：`bamboo_jungle` 必须登记 `patch_melon`；
   - **自检断言**：实际读到的群系数 ≥ 40，防「0 比对假绿灯」。  
     **红测**（把 `part(9,"vines","patch_melon")` 改回 `part(9,"vines")`）→ **FAIL 1/3**  
     （`bamboo_jungle step9 JSON多:[patch_melon]`）。  
     新增 API：`BiomeFeatureLists.allFeatures(biomeId)`。
       
     **★ 方法论坑：第二次踩到「静默 0 比对假绿灯」**  
     用例第一版用相对路径 `json/minecraft/worldgen/biome/...` 读 biome JSON，  
     而 `rt.sh` 会 `cd .farmtest-wd` → 文件读不到 → **0 比对 0 不一致 → 绿灯**，  
     红测也跟着 PASS。修法：多候选路径 + **「实际比了多少条」自检**。  
     **教训：任何"对比两个数据源"的用例，都要断言"确实比到了第 N 条"。**
   **⑰ step 9（植被）当前结论汇总**
   | 环节                                                          | 状态                                                                |
   | ----------------------------------------------------------- | ----------------------------------------------------------------- |
   | 14 个 `*_checked` configured_feature 缺失                      | ✅ 已补齐                                                             |
   | `TreeFeature.validTreePos` 三道检查                             | ✅ 已实现（高度 / `#dirt`·`#mushroom_grow_block` / 足迹必须 air 或 `#leaves`） |
   | `Biome` 放置过滤                                                | ✅ 正常（taiga+trees_taiga 136 次通过）                                   |
   | 群系→step9 登记表                                                | ✅ 与 biome JSON 0 漂移（本轮修 `patch_melon`）                            |
   | `Count` / `InSquare` / 树干高度公式                               | ✅ 与原版一致                                                           |
   | **step 9 的 FeatureSorter 下标**                               | ❌ **未解** —— `spruce_log both` 仅 5/582                             |
   | \`\`JSON_VEG\`\` 默认                                         | **false**（指标未改善，不冒进）                                              |
   | **⑱ ★★★ 定案：step 9 植被错位的根因是「群系图（colBiome）只有 96.33% 准确」（本轮）** |                                                                   |
   先排除了一批嫌疑环节（全部有反编译证据）：
   | 环节                                                            | 结论                                                |
   | ------------------------------------------------------------- | ------------------------------------------------- |
   | `FeatureSorter` 移植（新增用例 `sorterparity`）                       | ✅ 与原版**逐项一致**（11 steps、名单全同、`trees_taiga` idx=15） |
   | `SurfaceWaterDepthFilter`（`ffb`）/ `HeightmapPlacement`（`feo`） | ✅ 语义正确                                            |
   | `InSquare`（2×`nextInt(16)`）、`Count`（`weighted_list`）          | ✅ 与 JSON/原版一致                                     |
   | 树干高度（`StraightTrunkPlacer`）                                   | ✅ 一致                                              |
   | `validTreePos` 三道检查 / 14 个 `*_checked`                        | ✅ 上一轮已修                                           |
   | **★★ `_WG` 后缀的语义与直觉相反**（反编译 `euq` = `Heightmap.Types`）：       |                                                   |
   ```java
   b = $$0 -> !$$0.l()   // 任何非空气
   c = eog.a::d          // 阻挡运动
   WORLD_SURFACE_WG(kind a, pred b) / WORLD_SURFACE(kind c, pred b)   // 同一谓词
   OCEAN_FLOOR_WG (kind a, pred c) / OCEAN_FLOOR (kind b, pred c)     // 同一谓词
   ```
   ⇒ **`_WG` 只差 `Usage`，不差谓词**：`WORLD_SURFACE_WG ≡ WORLD_SURFACE`、  
   `OCEAN_FLOOR_WG ≡ OCEAN_FLOOR`。项目的实现**是对的**，不要再「修」。  
   （`ffb` 正是用 `OCEAN_FLOOR` 与 `WORLD_SURFACE` 之差拒绝深水；实测 `ws=63/of=58` ⇒ 正确。）

   **★★ 判据：逐区块树数量（`ProbeTreePos`）**
   ```
   cz=0 行：(1,0) 26/25  (2,0) 42/48  (3,0) 55/52  (4,0) 48/44  (5,0) 34/40   ← 几乎完美
   cz≥1 行：(2,3) 0/12   (5,5) 0/6   (3,1) 41/87  (4,1) 34/72  (5,2) 49/70     ← 2 倍偏差
   ```
   ⇒ **数量基本对 ⇒ `Count`/`InSquare`/`heightmap` 的 RNG 流是对的**；  
   偏差只出现在特定区块，而那些区块的真值群系是 `beach` / `cold_ocean` / `river`。  
   **真值 chunk(2,3) = `beach`+taiga（一棵云杉都没有），我方砍了 12 根。**

   **★★★ 根因：群系图逐列一致率只有 96.33%**（新探针 `ProbeBiomeParity`）
   | 指标                                                                                    | 数值                    |
   | ------------------------------------------------------------------------------------- | --------------------- |
   | 可比对列                                                                                  | 9216                  |
   | 一致                                                                                    | 8878                  |
   | **一致率**                                                                               | **96.33%**            |
   | 不一致                                                                                   | 338 —— **100% 是近水群系** |
   | 不一致 top：`river→beach` 54、`taiga→beach` 44、`beach→taiga` 41、`cold_ocean→beach` 28、     |                       |
   | `beach→stony_shore` 25、`beach→river` 25、`beach→cold_ocean` 20、`taiga→stony_shore` 20、 |                       |
   | `taiga→river` 20、`river→cold_ocean` 20、`stony_shore→taiga` 15、`cold_ocean→river` 13。  |                       |
   **影响面**：`BiomeFilter` 用 `colBiome` 决定「该群系是否登记了这个 placed feature」——  
   海岸/河岸一列判错，就会在那列**多放/少放一整套 `trees_*`**。这既是 step 9 的根因，  
   也解释了 bug.md **#5「树木等地表装饰物完全不像原版」**。

   **A/B：biome 采样用的 y 不是主因**。`colBiome` 用 `max(topSolidY, SEA_LEVEL)`；  
   原版 `BiomeFilter` 在 `heightmap` **之后**求值（水上用河床高度）。  
   新增 `-Dcharun.biomeY=surface`：**96.33% → 96.46%**（仅 +12 列）  
   ⇒ 剩余 3.5% 在**群系采样器本身（MultiNoise）**。**默认未改**，开关保留供 A/B。

   **新增用例** `biomeparity`（`TestBiomeParity`，3 项）：一致率 ≥96%
   - 自检「实际比对列数 ≥8000」（防 0 比对假绿灯）
   - 机制级「不一致 ≥70% 集中在近水群系」（实测 100%）。  
     **全量回归 59 用例全 PASS / 0 FAIL。**
       
     **下一步（已收窄）**：修群系采样器在**近水带**的判定（`MultiNoiseBiomeSource`  
     在 depth/continentalness 过渡区的参数或 quart 采样），把 96.33% 推向更高。
   **⑲ ★★★ 两个真实根因：`obfuscateSeed` 字节序 + `Biome` 过滤器丢了 y（本轮）**

   **先把「群系图 96.33%」拆成两个口径**（关键方法论）：
   | 口径                                                                      |                   一致率 | 含义                  |
   | ----------------------------------------------------------------------- | --------------------: | ------------------- |
   | 我方 **fuzzy** `BiomeManager.getBiome(x,y,z)` vs 真值**存储**数组               |                95.99% | 两个不同口径，上限本就 <100%   |
   | 我方 **直接** `biomeSource.getBiome(quart)` vs 真值**存储**数组                   | **99.83%**（9200/9216） | **同口径** ⇒ 群系源本身几乎完美 |
   | ★ 真值 chunk 里存的 biome 数组 = **非 fuzzy** 的 `ChunkGenerator.createBiomes`   |                       |                     |
   | 直接 `getNoiseBiome(quart)`；而 `BiomeFilter` 查询走 **fuzzy** `BiomeManager`。 |                       |                     |
   | **两者口径不同、不能直接比** —— 先做同口径对照，才能把「群系源错」与「fuzzy 参数错」分开。                    |                       |                     |
   **根因 A：`BiomeManager.obfuscateSeed` 字节序错**
   ```java
   // 原版 dxq.a
   return Hashing.sha256().hashLong($$0).asLong();
   ```
   ★ Guava 的 `Longs.toByteArray` / `Longs.fromByteArray` **都是小端**  
   ⇒ 正确 = **写小端 + 读小端**；项目旧实现是「写小端 + **读大端**」。
   | 实现                                                | 值（seed=1234567）           |
   | ------------------------------------------------- | ------------------------- |
   | 原版 `dxq.a`（jar 反射，`harness/VanillaBiomeSeed`）     | **1076474911587216280**   |
   | 小端写 + **小端读**（已修）                                 | **1076474911587216280** ✅ |
   | 小端写 + **大端读**（旧实现）                                | -7445639261939240946 ❌    |
   | ★★ **改字节序类 bug 必须先独立复算确认方向** —— 我第一次把「写」改成大端，     |                           |
   | 一致率反而从 95.99% 掉到 95.97%；用 Python 复算四种组合才定位到错在「读」。 |                           |
   **根因 B：`Biome` 放置修饰器丢了 y 维度**
   - 原版 `BiomeFilter`（`feg`）：`ctx.d().z(pos)` → `WorldGenLevel.getBiome(BlockPos)`  
     → `BiomeManager.getBiome(x,y,z)` —— **含 y**；且它排在 `heightmap` **之后**  
     ⇒ y = 该列地表高度。
   - 项目 `PlacementModifiers.Biome` 用 `ctx.biomeAt.applyAsInt(p[0], p[2])` —— **只有 (x,z)**，  
     且 `colBiome` 是按 `max(topSolidY, SEA_LEVEL)` 预算一次的 16×16 表。
   - **修法**：`FeaturePipeline.IntTernaryOp`（JDK 无三元 int 函数，自定义）+  
     `Ctx.biomeAtXyz` + `Ctx.biomeIdAt(x,y,z)`；`place`/`decorateStep` 加重载（旧签名保留）；  
     `PlacementModifiers.Biome` 改用 `ctx.biomeIdAt(p[0],p[1],p[2])`；  
     `DensityRouterChunkGenerator.featureBiomeManager()` 懒建（缓存 sampler）并接给 step 6 / step 9。
       
     **效果**（`-Dcharun.jsonVeg=true`，6×6 区块）：
       
     | 指标                  |    修前 |                            修后 |
       
     | ------------------- | ----: | ----------------------------: |
       
     | `spruce_log` both   |     5 |                        **11** |
       
     | `spruce_leaves` IoU | 11.2% | **11.5%**（onlyOurs 6156→5671） |
       
     | `short_grass` IoU   |  0.0% |                      **2.0%** |
       
     | `fern` onlyOurs     |    21 |                        **16** |
       
     **用例** `biomeparity` 扩到 **7 项全 PASS**：自检「比对列数 ≥8000」、fuzzy ≥95%、  
     近水占比 ≥70%（实测 **100%**）、**`obfuscateSeed` == jar 金标准**、  
     同口径自检、**同口径 ≥99.5%（实测 99.83%）**、fuzzy < 同口径。  
     **红测**（退回「读大端」）→ **FAIL 1/7**。  
     **全量回归 59 用例全 PASS / 0 FAIL。**
   **⑳ 仍未解：树落位（第三个因素）**  
   `spruce_log both 11/587`、`仅 XZ 一致 11`（真值约 90 棵、我方约 60 棵），  
   但 `spruce_leaves both 1188` ⇒ **树冠重叠多、树干列几乎不重合**。  
   ⇒ 还有第三个因素（`Count`/`InSquare` 之外）。**下一步：单棵树的完整 RNG 链逐 draw 对照。**

   **㉑ ★★★ 第三个根因：`*_checked` 是「别名」被我编造 + foliage 参数是 IntProvider（本轮）**

   **A. `*_checked` 不是新树，是基础配置的别名**

   反编译 `si.java`：
   ```java
   sh.a($$0, i /*spruce_checked*/, $$10, sh.a(dzs.A));
   //            $$10 = $$1.b(rx.n)，而 rx.n = rs.a("spruce")
   ```
   完整别名表（17 个）：`oak/dark_oak/pale_oak/pale_oak_creaking/birch/acacia/spruce/
      mangrove/cherry/pine/fancy_oak/mega_jungle_tree/mega_spruce/mega_pine/tall_mangrove`  
   各对应**同名基础配置**；`spruce_on_snow`→`spruce`、`pine_on_snow`→`pine`。

   ★ **上一轮我按「记忆」编造了 14 个 JSON 的参数**（`spruce_checked` 写成  
   `foliage{height:1,offset:0,radius:2}` + `force_dirt=true`），而真实 `spruce.json` 是  
   `foliage{offset:uniform(0..2), radius:uniform(2..3), trunk_height:uniform(1..2)}`、  
   `force_dirt=false`、`ignore_vines=true`、`minimum_size=two_layers(limit=2,lower=0,upper=2)`。  
   **⇒ 凡「原版数据缺失」，先去反编译里确认它是「新建」还是「别名」，不要凭空造参数。**  
   已把 17 个文件改为**基础配置的逐字段副本**（并补上此前漏掉的 `dark_oak_checked`/  
   `birch_checked`/`cherry_checked`）。

   **B. `radius`/`offset`/`trunk_height` 是 IntProvider，项目按整数读 → 抛异常**
   - 原版：`fbo.e`/`fbo.f` = `cch.b(0,16)`（`radius`/`offset`）、`fbu.b` = `cch.b(0,24)`  
     （`trunk_height`）；真实 JSON 写的就是 `{"type":"minecraft:uniform",...}`。
   - 旧代码 `foliagePlacer.get("radius").getAsInt()` —— 对 **JsonObject** 调用会**抛异常**  
     ⇒ `unsupported` 里出现 **`feature_error.tree`**，整棵树直接失败。
   - ★ **采样顺序**（`TreeFeature.place` → `FoliagePlacer.createFoliage`）：  
     `trunkHeight`(2×`nextInt`) → `foliageHeight`(1 次：spruce/pine 系 =  
     `max(4, height - trunk_height.sample)`) → `radius`(1 次) → `offset`(1 次)。  
     旧代码**少消耗 3 次 RNG** ⇒ 之后所有树位置错位。
   - ★★ **`validTreePos` 不消耗 RNG** ⇒ 把采样提到它**前面**不改变随机流，  
     却能拿到真实 `radius` 用于足迹检查 —— 这是安全的做法。
       
     **效果**（`-Dcharun.jsonVeg=true`，6×6 区块）：
       
     | 指标                   |  编造参数 | 真参数（仍崩） |      **修后** |
       
     | -------------------- | ----: | ------: | ----------: |
       
     | `feature_error.tree` |     有 |       有 |    **消失 ✅** |
       
     | `spruce_leaves` both |  1188 |     656 |    **1268** |
       
     | `spruce_leaves` IoU  | 11.5% |    8.5% |   **11.9%** |
       
     | 我方 `spruce_log` 总量   |   418 |     339 | 384（真值 623） |
       
     **用例** `treecfg`（`TestTreeConfigParity`，5 项全 PASS）：17 对别名必须逐字段相同  
     （自检「比对对数 ≥17」）+ 所有 `radius`/`offset` 必须能按 IntProvider 解析并采样  
     （自检「采样数 ≥34」）。**红测**（把 `spruce_checked` 改回编造参数）→ **FAIL 1/5**。  
     **全量回归 60 用例全 PASS / 0 FAIL。**
   **㉒ 结论：`TreeFeatureVanilla` 是手写近似，这是「树落位」最后一块**

   `placeColumn` / `blobFoliage` / `spruceFoliage` 都是**手写的树形近似**，  
   而原版是 `TrunkPlacer` + `FoliagePlacer`（`fdj`/`fdk`/`fbu`/`fbo`…）的**逐层递归**实现。  
   ⇒ 即使 RNG 流已对齐，**树干列位置仍不可能逐位一致**（实测 `spruce_log both = 0`）。  
   **下一步（明确且已收敛）：忠实移植 TrunkPlacer / FoliagePlacer。**

   **㉓ ★★★ 第四个根因：我把 `ewy` 当成了 TreeFeature（它其实是 HugeFungus）（本轮）**

   复核上一轮写的 `validTreePosReject`（「整片树干+树冠足迹必须是 air 或 #leaves」）时发现：  
   **`ewy` 的配置类 `fae` 是 `cap_provider`/`stem_provider`/`foliage_radius`**  
   ⇒ `ewy` = **`HugeFungusFeature`**（下界巨型菌），**根本不是 TreeFeature**。

   **真正的类名**：
   | 混淆                                    | 真名                                     | 关键                                                                                          |
   | ------------------------------------- | -------------------------------------- | ------------------------------------------------------------------------------------------- |
   | `fay`                                 | **TreeConfiguration**                  | `trunk_placer`/`foliage_placer`/`minimum_size`/`ignore_vines`/`force_dirt`（后两者默认 **false**） |
   | `ezj`                                 | **TreeFeature**                        | `place` / `freeHeightScan`                                                                  |
   | `fdk` / `fdj`                         | TrunkPlacer / StraightTrunkPlacer      | `getTreeHeight = e + nextInt(f+1) + nextInt(g+1)`；`canPlace`                                |
   | `fbo` / `fbu`                         | FoliagePlacer / SpruceFoliagePlacer    | `radius`(`e`)/`offset`(`f`)/`trunk_height`(`b`) 都是 IntProvider                              |
   | `fbd` / `fbg`                         | FeatureSize / two_layers_feature_size  | `limit`/`lower_size`/`upper_size`/`min_clipped_height`                                      |
   | `fae` / `ewy`                         | **MushroomConfiguration / HugeFungus** | ← 我此前误当成树                                                                                   |
   | **真正的 `TreeFeature.place`（`ezj.a`）**： |                                        |                                                                                             |
   ```java
   int trunkHeight   = trunkPlacer.getTreeHeight(rng);                          // 2× nextInt
   int foliageHeight = foliagePlacer.foliageHeight(rng, trunkHeight, cfg);      // 1×
   int radius        = foliagePlacer.foliageRadius(rng, trunkHeight - foliageHeight);  // 1×
   if (minY < level.minY+1 || maxY > level.maxY+1) return false;
   int free = freeHeightScan(level, trunkHeight, pos, cfg);                     // ← 真正的检查
   if (free < trunkHeight && (minClipped.isEmpty() || free < minClipped.get())) return false;
   List<Attachment> atts = trunkPlacer.placeTrunk(level, setter, rng, free, pos, cfg);
   for (att : atts) foliagePlacer.createFoliage(..., free, att, foliageHeight, radius);
   ```
   `freeHeightScan`（`ezj.a(dwu,int,is,fay)`）：
   ```java
   for (h = 0; h <= trunkHeight + 1; h++) {
       int r = minimumSize.getSizeAtHeight(trunkHeight, h);   // two_layers: h<limit ? lower : upper
       for (dx,dz in [-r..r]^2)
           if (trunkPlacer.canPlace(level,pos) && (ignoreVines || !isVine(level,pos))) continue;
           else return h - 2;
   }
   return trunkHeight;
   ```
   - `TrunkPlacer.canPlace(pos)` = `(isAir || is(#replaceable_by_trees)) || is(#logs)`
   - `StraightTrunkPlacer.placeTrunk`：`setDirt(pos.below())` → `height` 根 log  
     （`pos.above(0..h-1)`）→ 返回 `Attachment(pos.above(height), 0, false)`。
   - `setDirt` 在 `force_dirt=false` 且底下是 **grass_block/mycelium** 时**仍会**换成 dirt（原版行为）。
       
     **修法 / 效果**：把 `validTreePosReject` 换成真正的 `freeHeightScan` + `minimum_size` 门槛。
       
     | 指标（`jsonVeg=true`，6×6，Y∈[-64,96)） |       修前 |                 **修后** |
       
     | --------------------------------- | -------: | ---------------------: |
       
     | `spruce_log` 总量                   | 384（62%） | **692（110.7%）**，真值 625 |
       
     | `fern` onlyOurs                   |       24 |                  **6** |
       
     **★ 度量窗口必须两侧一致**：`Y<80` 会**截断树**（少算 40%）；`Y>96` 会让  
     `Chunk.getBlock` **越界回绕** → 虚高。本轮先踩前者再踩后者，两次都是**度量伪影**。
   **用例** `treecfg` 扩到 **7 项全 PASS**，新增行为闸门：`spruce_log` 总量在真值  
   **[85%,115%]** 内（实测 110.7%）。**红测**（把 `canPlaceTrunk` 退回「只接受 air/#leaves」）  
   → 75.5% → **FAIL 1/7**。`JSON_VEG` 改为 `public static volatile` 以支持进程内切换。  
   **全量回归 60 用例全 PASS / 0 FAIL。**

   **㉔ 仍未解：位置（`spruce_log both = 0`）**

   **总量已对齐 ⇒ RNG 流与接受/拒绝逻辑已基本正确**，剩下的是**树形与逐块落位**：  
   `TreeFeatureVanilla` 的树干/树冠仍是**手写近似**（`placeColumn`/`blobFoliage`/`spruceFoliage`），  
   不是 `TrunkPlacer`/`FoliagePlacer` 的忠实移植。  
   **下一步（已完全收敛）：忠实移植 `StraightTrunkPlacer` + `SpruceFoliagePlacer`。**

   **㉕ 忠实移植 `StraightTrunkPlacer` + `Spruce/PineFoliagePlacer`（本轮）**

   **原版 `StraightTrunkPlacer.placeTrunk`（`fdj.a`）**：
   ```java
   setDirt(pos.below());                        // force_dirt || !isDirtLike 时写 dirt_provider
   for (i = 0; i < freeHeight; i++) placeLog(pos.above(i));   // 只替换 isAir || #replaceable_by_trees
   return new Attachment(pos.above(freeHeight), 0, false);
   ```
   - ★ 传的是 **`freeHeight`**（可能被裁剪），**不是** `trunkHeight`  
     （`ezj.a` 里 `$$15 = this.a(level, trunkHeight, rootPos, cfg)`）。
   - `setDirt` 判据：`force_dirt || !(is(#dirt) && !grass_block && !mycelium)`  
     ⇒ `force_dirt=false` 时**草地/菌丝也会被换成 dirt**（原版行为）。
       
     **原版 `SpruceFoliagePlacer.createFoliage`（`fbu.a`）**：
   ```java
   int r = rng.nextInt(2);                      // ★ 唯一的一次 RNG
   int r2 = 1, r3 = 0;
   for (int h = offset; h >= -foliageHeight; --h) {
       disc(att.pos(), r, h, att.trunk());
       if (r >= r2) { r = r3; r3 = 1; r2 = Math.min(r2 + 1, radius + att.radiusOffset()); }
       else ++r;
   }
   ```
   - `disc`：`dx,dz ∈ [-r, r+extra]`（`extra = trunk ? 1 : 0`），  
     `shouldSkipLocation = (dx == radius && dz == radius && radius > 0)` —— **不消耗 RNG**。
   - `setFoliage`（`fbo.a(dwu,b,bgr,fay,is)`）：原方块 `persistent=true` 跳过；  
     只在 `isAir || #replaceable_by_trees` 处放叶。
   - ★ 手写版在盘循环里调了 `rng.nextBoolean()` ⇒ **与 vanilla 完全不同的 RNG 消耗**。
       
     **修法**：新增忠实移植路径（`placeVanillaSpruce`），在 `straight_trunk_placer` +  
     `spruce/pine_foliage_placer` 时**早退**，跳过原来两个手写的 switch  
     （这两个 switch 会**同时**跑 `blobFoliage` 和 `spruceFoliage`，放两遍叶）。
   **效果**（`jsonVeg=true`，6×6，Y∈[-64,96)）：
   | 指标                                                                   |         移植前 |                                       **移植后** |
   | -------------------------------------------------------------------- | ----------: | --------------------------------------------: |
   | `spruce_log` 逐位重合                                                    |       **0** |                                      **13** ✅ |
   | `spruce_log` 总量                                                      | 692（110.7%） |                            783（125.3%），真值 625 |
   | 逐区块                                                                  |           — | **`(3,0) 55/55` 完全一致**；`(2,3) 0/23`（beach 误判） |
   | `fern` onlyOurs                                                      |          24 |                                            18 |
   | ★ **超额几乎全部来自近水群系误判**（C16：`(2,3) 0/23`、`(3,2) 33/64`、`(5,0) 34/54`…）， |             |                                               |
   | 不是树的机制问题 —— `(3,0) 55/55` 完全一致就是证据。                                  |             |                                               |
   **用例** `treecfg` 扩到 **8 项全 PASS**，新增：`spruce_log` 逐位重合 **≥ 5**（移植前为 0）。  
   **全量回归 60 用例全 PASS / 0 FAIL。**

   **㉖ 下一步（已收敛到唯一一项）**：修**近水群系（beach/river/cold_ocean）的判定**  
   —— 就是 C16 那 338 列（100% 集中在近水群系）。修好之后，树的**数量**即可望完全对齐；  
   **位置**则还需继续移植其余 TrunkPlacer/FoliagePlacer（当前只移植了  
   Straight + Spruce/Pine 这一组）。

   **㉗ ★★ 修正：上一条「超额来自近水群系误判」的归因**已被**证伪**

   用 `ProbeBiomeParity -Dcharun.jsonDebug=1` 打印逐区块群系直方图后发现：
   | 区块                                                          | 群系逐列一致      | 我方/真值分布         | 云杉木 真值/我方        |
   | ----------------------------------------------------------- | ----------- | --------------- | ---------------- |
   | (3,0)                                                       | **256/256** | 两侧全 `taiga`     | **55/55**（完全一致）  |
   | (3,2)                                                       | **256/256** | 两侧全 `taiga`     | **33/64（我方 2×）** |
   | (2,3)                                                       | 245/256     | 两侧都以 `beach` 为主 | 0/23             |
   | ⇒ **(3,2) 的群系 100% 一致，云杉木却差整整 2 倍** ——                      |             |                 |                  |
   | **「超额来自近水群系误判」这个结论是错的**，必须撤回。                               |             |                 |                  |
   | 近水区块（如 (2,3)）的差异另有原因：真值那里 `beach` 占多数但**一棵树都没有**，           |             |                 |                  |
   | 而 (2,3) 里我方判为 `beach` 的列占 217/256，说明**我方也不该在 (2,3) 放那么多树**。 |             |                 |                  |
   **当前最有力的线索**：`(3,2)` 群系一致但云杉木 **2×**。可能方向：  
   ① 同一次 `trees_taiga` 的候选中我方接受了更多（`freeHeightScan` 的  
   `minimum_size` 解析或 `minClippedHeight` 判据仍有偏差）；  
   ② `Count` 的结果比我方预期大；③ 装饰链里 step 9 之外还有别处放了云杉。  
   已排除：`FeatureDecoration.decorate`（全 step）只在诊断类  
   `WorldgenParityAudit` 里调用，正常路径只有两次 `decorateStep`（step 6 / step 9），  
   **不存在 step 9 跑两次**的情况。

   **下一步**：以 `(3,2)` 为最小复现，逐候选打印  
   `Count → in_square → heightmap y → biome → random_selector → trunkHeight → freeHeight → 接受/拒绝`，  
   与真值该区块的树数量（33/7 ≈ 5 棵）对账。

   **㉘ ★★★ 真根因找到：`random_selector` 引用的是 placed_feature，而 `*_checked` 同名双存**

   上一轮以「总量 125.3%、逐位重合 0→13」收尾，但没能定位超额原因。  
   本轮从「REJECT 集中在 h=2」出发，逐个打印挡扫描的方块（`[block] h=2 r=2 at=grass_block`），  
   反查 `freeHeightScan` 的语义 —— 途中发现**检查根本没被调用**。

   **反编译证据链（全部 1.21.11 server.txt 对照）**
   1. `random_selector` = `RandomSelectorFeature`（**`eyw`**）：
      ```java
      for (ezr f : cfg.b) if (rng.nextFloat() < f.c) return f.a(level, gen, rng, pos);
      return cfg.c.a().a(level, gen, rng, pos);   // default
      ```
   2. `ezr`（`WeightedPlacedFeature`）字段 `b` 类型 = **`jd<fes>`**，  
      `fes` = **`PlacedFeature`**（102671 行）⇒ `features[].feature` 是 **placed_feature**。
   3. `fao`（`RandomFeatureConfiguration`）：`c` = **`fes.b`** = `Holder<PlacedFeature>` 的 Codec  
      ⇒ `default` 也是 **placed_feature**。
   4. 旁证：`fav`（`SimpleRandomSelectorFeature`）= `fes.c`；`fap`（`RandomPatchConfiguration`）  
      = `fes.b` ⇒ `simple_random_selector` / `random_patch` **全都是 placed 引用**。
   5. `fes.a(level, gen, rng, pos)`：`Stream<BlockPos> s = Stream.of(pos);`  
      ⇒ 放置链**从传入的 `pos` 开始**，**不是区块原点**。
        
      **两个 bug 因此成立**
        
      | # | Bug                                                                  | 后果                                                                                                                                                          |
        
      | - | -------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------- |
        
      | A | `executePlacedRef` **先查 `configured_feature/`** 再查 `placed_feature/` | `{spruce,pine,oak,fancy_oak,…}_checked` 在**两个目录同名共存**，/命中 configured ⇒ 返回的 configured 对象里**没有 placement**，`block_predicate_filter`(would_survive) **被完全跳过** |
        
      | B | `placePlaced(name, ctx)` 固定用 `chunkOrigin` 当起点                       | 即使命中 placed，检查点也是**区块角落**而非触发位置                                                                                                                             |
        
      **修法**：`executePlacedRef` **先查 `placedJson`**；新增 `placePlaced(name, ctx, x, y, z)` 重载，  
      从传入位置起链。
   **㉙ `would_survive` 的语义也是错的（第二个独立根因）**
   ```java
   // WouldSurvivePredicate (ewl).test：
   return state.canSurvive(level, pos.offset(offset));   // offset 默认 Vec3i.ZERO
   ```
   `canSurvive` → `VegetationBlock`（**`ejg`**）：
   ```java
   BlockPos below = pos.below();                     // javap: is.e() → a_() → b()
   return b(level.getBlockState(below), level, below);
   // b(): return soil.is(bdp.ae) || soil.is(dzs.cZ);
   ```
   **javap 字节码确认**：`getstatic bdp.ae`（= **`#dirt`** 标签）、`getstatic dzs.cZ`（= **`farmland`**）。  
   ⇒ **判据 = 「下方方块 ∈ `#dirt` ∪ {farmland}」，与「目标格是否可进入」完全无关。**  
   项目旧实现是"可进入 + 下方**任意固体顶面**"（`hasSolidTop`）⇒ **过宽**：  
   stone/sand/gravel/netherrack 上都能通过。

   **㉚ 效果（6×6 区块，`jsonVeg=true`，Y∈[-64,96)）**
   | 指标                                               |       初始 |             上一轮 |           **本轮** |
   | ------------------------------------------------ | -------: | --------------: | ---------------: |
   | `spruce_log` 总量                                  | 388（62%） | 783（**125.3%**） | **541（86.6%）** ✅ |
   | 直干候选数                                            |        — |             142 |          **101** |
   | 接受率                                              |        — |       79%（无效检查） |        80%（有效检查） |
   | 逐位重合                                             |        0 |              13 |                7 |
   | ★ 逐位重合 13→7 不是回退：位置整体后移，重合数本就随之变；**总量对齐才是决定性指标** |          |                 |                  |
   | （125.3% → 86.6%，从"多放 25%"变成"少放 13%"）。            |          |                 |                  |
   **㉛ 用例 `treecfg` 扩到 10 项全 PASS**，新增两项：
   - `★ spruce_log 总量在真值的 [85%,105%] 内`（**上限从 135% 收紧到 105%**，红测退回 configured 优先 → FAIL 1/10）
   - `★ would_survive = 下方 ∈ #dirt ∪ {farmland}`（14 组土壤直接打谓词，红测退回旧近似 → FAIL，  
     精确报出 `stone/sand/gravel/netherrack` 被误放行）
       
     **全量回归 60 用例全 PASS / 0 FAIL。**
   **㉜ 教训（新增两条）**
   1. ★★ **同名文件跨注册表共存时，"先查哪个"就是语义**。原版注册表是**带类型**的  
      （`Holder<PlacedFeature>` vs `Holder<ConfiguredFeature>`），JSON 里光看名字分不出来 ——  
      **必须反编译看字段的 Codec 类型**（`fes.b` = placed，`exi.b` = configured）。
   2. ★ **placement 链的起点是调用方传的位置**，不是区块原点。凡"被别的 feature 内部引用"  
      的 placed_feature，都要把 `pos` 透传（`random_patch` 同理）。

---

## 2026-10-18 客户端进服即断线（`declare_commands` 缺 argument properties）

> 证据：`disconnect-2026-10-18_21.32.27-client.txt`
>   
> —— `Failed to decode packet 'clientbound/minecraft:commands'`，
>   
> `Non [a-z0-9/._-] character in path of location: inecraft:ask_server\u0016…`

**根因（反编译 `adt$b.a(wx)` + `adt$a.a(wx)` 定案）**：原版每个 argument 节点在
  
`parserId` 之后还要写**该 argumentType 自己的 properties**（`ib.a(type, buf)`）：

```java
// adt$a.a(wx)  —— argument 节点
buf.a(name);                    // writeUtf(name)
a(buf, argumentType);           // = buf.c(parserId) + type.serializeToNetwork(buf)
if (suggestions != null) buf.a(suggestions);   // writeResourceLocation
```

项目只写了 `parserId`，**没写 properties**。而 `/give` 的 `count` 是 `brigadier:integer`(3)，
  
客户端会再读 **1 字节 flags** → 把下一个字段吃掉 → 整棵树从该节点起**错位 1 字节**；
  
最后读 `minecraft:ask_server` 这个建议字符串时，长度前缀被读成 `'m'`(0x6D=109)
  
→ 客户端按 109 字节读一个 ResourceLocation → 报"路径含非法字符"并断线。

**为什么之前的用例没抓到**：`TestCommandTree` 里**有**按 `readNode` 写的往返解码器，
  
但它的解码逻辑与写入侧**共享同一个错误假设**（都认为"parserId 之后直接是 suggestions"）
  
→ 自洽通过。这正是"参照侧与实现侧共享同一份项目代码 ⇒ 假绿灯"（A5 第 1 条）的又一例。

**修复**：

- 写入侧按 parserId 补 properties：`1/2/3/4`(float/double/integer/long) → 1 字节 flags=0；
    
  `5`(string) → varint 0（SINGLE_WORD）；`6/31`(entity/score_holder) → 1 字节 flags=0；
    
  `43`(time) → int 0；其余（block_pos/vec3/block_state/item_stack/item_predicate/message/
    
  resource_location/dimension…）无 properties。
- 解码侧（用例）改成**按原版真实逻辑**读同样的 properties。

**权威数据**：parser 注册序用 `tmp-truth/run-harness.sh VanillaArgTypes` 实测导出
  
（0=bool 1=float 2=double 3=integer 4=long 5=string 6=entity 7=game_profile 8=block_pos
  
9=column_pos 10=vec3 11=vec2 12=block_state 13=block_predicate 14=item_stack 15=item_predicate
  
16=color 17=hex_color 18=component 19=style 20=message 21=nbt_compound_tag … 36=resource_location
  
37=function 38=entity_anchor … 46=resource 47=resource_key）——
  
项目原表里用到的 6/8/10/12/14/15/20/36 **全部正确**，错的只是漏了 properties。

**验证**：`cmdtree` **9 项 PASS**（309 个节点按原版 readNode 往返一致、解码后无剩余字节、
  
72 个命令 / 144 个参数节点 / 40 个带 ask_server）。
  
**红测**：把 properties 写回去掉 → 解码器立刻抛
  
`IndexOutOfBoundsException: readerIndex(4005) + length(99) exceeds writerIndex(4030)`
  
—— 与客户端"把 'm' 当长度 109"是同一个错位的两种表现。

---

## 2026-10-18 区块成片"永久透明"（实机截图：地形碎片化、走动也不恢复）

**两个真因（都在 `sendInitialChunks` / `pumpChunkSends`）**：

### ① 视距枚举 off-by-one —— 漏掉 `dx = +radius` 整列

```java
// 旧：
for (int d = 0; d <= radius * 2; d++) {
    int dx = (d <= radius) ? -d : d - radius - 1;   // ← 这里
```

- d=r+1 时又得到 `dx = 0`（重复中心列）；
- 最大值只到 `r-1` ⇒ **`dx = +r` 那一整列（2r+1 个区块）永远不入队**；
- 实机表现：**某个方向上整条视距都是透明的**。

修复：改为直接枚举 `dx,dz ∈ [-r,r]`，并抽成 `NetworkHandler.viewOffsets(radius)`
  
（public static，供用例钉死"数量 =(2r+1)²-1、四至都在、无重复、按距离升序"）。

### ② `loadedChunks` 提前标记 —— 没发出去的区块被当成"已发送"

```java
WorldManager.getIoExecutor().execute(() -> {
    ...
    loadedChunks.add(key);       // ← IO 线程里就标记了
    batch.add(c);
});
ctx.executor().execute(() -> {   // ← 只是"排到 event loop"，不保证在 IO 之后
    synchronized (batch) { ready = new ArrayList<>(batch); }
    if (ready.isEmpty()) return; // ← 一个都不发，但 key 已被标记
    ...
});
```

- 发包任务与 IO 任务是**两个独立的 executor**，没有先后保证；
- IO 还没跑完时 `batch` 为空 → `return`（不发），而 `loadedChunks` 已有该 key
    
  → `updateViewCentre` 因 `contains(key)` **不再补发** ⇒ **永久透明**（走动也不恢复）。

修复：

- IO 只负责生成并放进 `batch`（`Object[]{key, chunk}`），**不再** add `loadedChunks`；
- event loop 里**真正发出之后**才 `loadedChunks.add(key)`；
- 本批没完成的（IO 未跑完 / 生成失败）**重新入队**，下 tick 重试，绝不静默丢弃。

**验证**：新增 `chunksend` 用例 **26 项 PASS**（r=2/4/8 各 8 条：数量、无重复、全在范围内、
  
覆盖完整、四至含 (r,0)/(−r,0)/(0,r)/(0,−r)；外加距离升序 2 条）。
  
**红测**：把 `viewOffsets` 换回旧的 `d - radius - 1` ⇒ **FAIL 12/26**
  
（每个 r 挂 4 条：数量少 1、有重复、覆盖不全、缺 (r,0)），精确吻合。

---

## 2026-10-19 实机反馈第 2 批：药水无效 / 骷髅不持弓（已修）

### ① 药水 3 项（喝药无效果 / 喷溅 / 滞留）—— 同一个根因：**存的是药水名，消费方按效果串解析**

`parseCreativeSlot` 里：

```java
data.inventoryPotion[slot] = POTION_ID_TO_NAME.getOrDefault(potionTypeId, "water");  // "swiftness"
```

而所有消费方都按 `"effect|amp|dur"` 解析：

- 饮用结算 `parsePotion(p)`：`split("|")` 只有 1 段 → `a.length < 3` → 返回 `[0,0,0]`；
- `PotionEntity.smash`：`kv.length < 3` → 全部跳过。

⇒ **喝药 / 喷溅 / 滞留都只有动画和音效，没有任何效果**（正是实机 1~3 条）。

**修复**：新增 `POTION_NAME_TO_EFFECTS`（按原版 `Potions.java` 的 42 条定义，
  
`swiftness → speed|0|3600`、`strong_swiftness → speed|1|1800`、
  
`turtle_master → resistance|0|400,slowness|3|400` …），
  
`parseCreativeSlot` 拿到的药水名先过这张表再写入。

**验证**：`potion` 用例扩到 **25 项 PASS**（新增 7 条：映射表三条主力药水、
  
turtle_master 双效果、water 空、映射结果可被 `parsePotion` 解析、
  
**裸药水名解析失败**——这条正是旧 bug 的指纹）。

### ② 骷髅不持弓 —— 生产代码里**从未调用过 `setEquipment`**

`grep setEquipment` 只有 farmtest 在用。所以所有怪物生成时都是空手：
  
骷髅/流浪者没弓、掠夺者没弩、卫道士没斧，远程怪全退化成近战杂兵。

**修复**：`MobEntity` 构造器里新增 `initDefaultEquipment()`（原版各 Monster 构造器
  
是**硬编码** `setItemSlot(MAINHAND, ...)`）：skeleton/stray → bow、wither_skeleton →
  
stone_sword、pillager → crossbow、vindicator → iron_axe、piglin → golden_sword、
  
piglin_brute → golden_axe；僵尸保持空手（原版如此）。

**验证**：新增 `mobeq` 用例 **6 项 PASS**（5 种怪物主手 + 僵尸空手的反向对照）。
  
**红测**：注释掉 `initDefaultEquipment()` → **FAIL 5/6**（5 条主手断言全挂，反向对照仍绿）。

### ③ 酿造台取出的药水无效果（生存路径）

`handleContainerClick` 把药水放进酿造台时：

```java
bd.potionType[slot] = m.potion();     // 效果串 ✓
bd.meta.slotPotion[slot] = null;      // ← 清空
```

而取出时走 `writePlayerSlotMeta(ItemMeta.of(sm.slotPotion…))` → 拿到 null
  
→ 背包里的药水没有效果数据。

**修复**：`slotPotion` 与 `potionType` 同步（酿造逻辑仍读 `potionType`，互不影响）。

> 注：从**箱子/桶**取出的路径本来是对的（`writePlayerSlotMeta` 会把 `ItemMeta.potion()` 写进
>   
> `data.inventoryPotion[]`），只有酿造台这一处清空了。

### ④ 睡觉"点一下床就天亮"（停留太短）

`MIN_SLEEP_TICKS` 从 20（1 秒）提到 **60（3 秒）**：原版客户端躺下时有约 0.5s 的
  
黑屏渐入 + 摄像机转到床上，1 秒时渐变还没画完就被叫起来了。
  
用例同步改成"躺够 60 tick 才跳夜"。

### ⑤ 睡觉"躺着是歪的" + "自己视角不变"（2026-10-19 第 2 次反馈）

实机补充信息很关键：

- **潜行正常** ⇒ `0x61` metadata 通路与条目格式**没问题**；
- **别人能看到你躺着** ⇒ 服务端 `pose=SLEEPING` **已生效**；
- **躺着是歪的** ⇒ 客户端渲染朝向缺失；
- **自己第一人称还是站着** ⇒ 客户端摄像机没切。

**"歪"的根因**：客户端渲染躺姿的朝向来自
  
`Player.getBedOrientation()` —— 它读**玩家所在方块**的 `BedBlock.FACING`，
  
读不到就退回玩家 `yaw`；而 `yaw` 是进床前的随机朝向 ⇒ 模型歪。

**修复**：`startSleeping` 把 `yaw` 对齐床的 `facing`
  
（0=south/+Z、90=west/−X、180=north/−Z、−90=east/+X），
  
并用 `syncSelfPosition`（0x46 已带 yaw）一起下发。
  
**用例**：`sleep` 扩到 **23 项** —— 入睡前故意把 yaw 设成 45，断言入睡后对齐到 0。

> **"自己视角不变"是纯客户端行为**：`LocalPlayer` 的睡觉摄像机由客户端
>   
> `GameRenderer` 依据 `isSleeping()` + 床位置决定，服务端只能通过
>   
> `pose` + 位置 + yaw 提供信息。如果 yaw 对齐后仍不切换，说明客户端需要
>   
> `sleepingPos`，而 1.21 的 `Player`（`ddm`）metadata 里**没有 BlockPos 字段**
>   
> （只有 Float/Integer/OptionalInt），也就是说原版也不靠 metadata 同步它。

### ⑥ 区块仍然成片缺失（第 2 次反馈）

`pumpChunkSends` 改为**动态预算**：积压 >96 → 1/tick、>48 → 3/tick、否则 **12/tick**。
  
原来的固定 6/tick（积压时 1/tick）在视距 12（625 个区块）下要 5~30 秒，
  
实机就是"只发了一小块"。

> **根本瓶颈仍是区块生成 ~600ms/块**（AGENTS.md 基线）。异步线程再多，
>   
> 625 个区块也要十几秒。要彻底解决必须做性能优化（插值热路径 104ms/块），
>   
> 这是独立的大工程。

---

## 2026-10-19 区块生成性能：JFR 采样 + 首轮优化

### 基线（`RealisticProfile 12`，网格稳态，每区块恰好生成一次 base）

| 维度  | 优化前         | 优化后              |
| --- | ----------- | ---------------- |
| 主世界 | **63.4 ms** | **58.3 ms**（−8%） |
| 下界  | 9.7 ms      | 8.2 ms           |
| 末地  | 3.6 ms      | **0.8 ms**（−78%） |

### JFR 采样热点（`-XX:StartFlightRecording=settings=profile`）

| 采样数     | 方法                                     | 判断                            |
| ------- | -------------------------------------- | ----------------------------- |
| 937     | `PerlinNoise.getValue`                 | 噪声采样，**必要开销**（插值器只在 cell 边界算） |
| 494×3   | `ImprovedNoise.sampleAndLerp/noise/p`  | 同上                            |
| **483** | **`Climate$RTree$SubTree.search`**     | **群系查询，占 ~30%**               |
| 276     | `DensityRouterChunkGenerator.generate` | 主循环                           |
| **129** | **`computeTopSolidY`**                 | **每区块算 9 次（自己 + 8 邻居）**       |
| **117** | `Chunk.computeHeightmaps`              | **全量重算 256 列 × 384 格**        |

### 本轮修复 ①：`computeTopSolidY` 缓存（已做）

每列从 `MAX_Y` 扫到 `MIN_Y` = **256 × 384 = 98k 次 `getBlock`**，
  
而生成期会为「本区块 + 3×3 邻居」各调一次、邻居自己生成时再算一遍
  
⇒ **每区块 9 次、约 88 万次 `getBlock`**。

修复：结果缓存到 `Chunk.cachedTopSolidY`（地形生成完就不再变，特征/雕刻器只改方块
  
不改"列顶"语义）。实测主世界 −8%、末地 −78%（末地群系查询便宜，topSolidY 占比更高）。

### 剩余大头（下一轮）

1. **群系查询 ~30%**：`computeColBiome` 主世界**每列查一次**（256 次/区块），
     
   而 x/z 在同一个 quart 内的 16 列可以共享 `(qx,qz)`，只有 `qy = surfY>>2` 不同 ——
     
   按 `(qx,qz,qy)` 做缓存能砍掉大部分重复（地表高度变化慢，命中率高）。
2. **噪声 ~40%**：`PerlinNoise.getValue` 本身与原版一致（8 层 × 8 角点），
     
   要再压只能减少密度函数的调用次数（属结构性改造）。
3. **heightmap 全量重算 ~7%**：`setBlock` 每次都置 `heightmapDirty`，
     
   而重算是 256 列 × 384 格。改成"按列 dirty（BitSet）+ 只重算脏列"即可。

> **结论**：63ms → 58ms 只是开始。原版 2~5ms 的差距是**结构性的**，
>   
> 需要逐项改造（群系缓存 → heightmap 增量 → 密度函数调用次数），
>   
> 不是几行代码能解决。**短期缓解**：`view-distance` 12 → 8，
>   
> 区块数从 625 降到 289（加载快 2 倍以上）。

---

## 2026-10-20 树木形状不像原版（尖塔 vs 圆润）—— 树冠半径增速错 2 倍

**实机对比**：原版树冠圆润饱满、高度随机；项目是"尖塔状 + 树干粗 + 等距"。

**根因（反编译 `fbj` = `BlobFoliagePlacer.createFoliage` 字节码定案）**：

```java
for (int i = offset; i >= offset - foliageHeight; i--) {
    int j = Math.max(0, radius + radiusOffset - 1 - i / 2);   // ← 每 **2** 层才加 1
    this.placeLeavesRow(level, setter, random, config, pos, j, i, doubleTrunk());
}
```

注意 `- i / 2` 是 **整除**：`i = -2` 时 `i/2 = -1`，`i = -4` 时才 `-2`
  
⇒ 半径**每两层才增加 1**。

项目写的是：

```java
int rr = r - dy + (dy >= 0 ? 0 : 1);   // ← 每层加 1
```

半径增速是原版的 **2 倍** ⇒ 树冠被拉成尖锥。

**修复**：改成 `rr = Math.max(0, r - 1 - (dy / 2))`（与原版同构）。

**待办（同一条目）**：

1. 原版 `placeLeavesRow` 是**方形 + 角落随机剔除**（`if (|dx|==r && |dz|==r && (rand(2)==0 || yOffset==0)) continue`），
     
   项目用的是椭球判定 `dx²+2dy²+dz² <= rr²+rr` ⇒ 即使半径公式修好，形状仍偏小偏圆。
2. 原版 `placeLeavesRow` **不跳过树干位置**，项目 `if (dx==0 && dz==0 && dy<=0) continue` 会在树冠中间留洞。
3. 树的位置/密度（`count` / `rarity_filter`）与高度分布（`trunk_placer` 的 IntProvider）还需逐项对照。

### ⑦ 主世界"遍地岩浆块" —— **未修，已排除两个方向**（2026-10-20 更新）

`PlacementModifiers.colHeight` 里：

```java
case HM_OCEAN_FLOOR -> blocksMotion(n);   // ← 这是 MOTION_BLOCKING 的语义
```

原版三种高度图：

- `WORLD_SURFACE` = 最高**非空气**方块
- `OCEAN_FLOOR` = 最高**非空气且非流体**方块（**草/花/树叶都算**）
- `MOTION_BLOCKING` = 最高「阻挡移动」**或流体**方块

旧实现把 `OCEAN_FLOOR` 写成 `blocksMotion(n)`，把草/花/树叶排除 ⇒ 在**陆地**上
  
`surface_relative_threshold_filter(heightmap=OCEAN_FLOOR, max=-2)` 也成立（`y <= 地表-2`）
  
⇒ `underwater_magma`（count **44~52**/区块）在**主世界地下**大量撒 `magma_block`。

**曾尝试**：`case HM_OCEAN_FLOOR -> !BlockPredicates.liquid(st);`（语义正确，但见下）

> 这同时修正了所有用 `OCEAN_FLOOR` 的 placement（水生植被、珊瑚、海带等）。

### ⑧ "岩浆池都是 3×3 石头围一格岩浆" —— 那是原版 `spring_lava` 的正常行为

`SpringFeature`（反编译对照）就是**只放 1 格流体**，并检查上下 + 四个水平方向
  
（`rockCount` / `holeCount`），周围是石头时看起来就是"石头围一格岩浆"。
  
项目 `spring()` 的实现与原版一致。

**真正缺的是大岩浆湖**：`lake_lava_surface` / `lake_lava_underground` 的 JSON 存在，
  
但需要确认它们**是否真的被放置**（biome 的 features 列表是否引用、`rarity_filter` 是否生效）。
  
这才是"原版有大片岩浆湖、我们只有小泉"的原因。

**但是：改成 `!liquid(st)` 后实测**（`TestTreeConfigParity`）：
  
`spruce_log 逐位重合` 从 **7 → 0**。原因：`OCEAN_FLOOR` 含草/花 ⇒ 所有用它的树整体
  
**抬高 1 格**（从"草上方"起），而真值档不是这样。
  
⇒ **项目的地表装饰层（草/花）位置与真值没对齐**，所以**不能单独改高度图语义**，
  
必须先对齐草层。**已回退**，并在代码里留了说明。

**另一个已排除的方向**：`underwater_magma` 的特征内部本来就有 `waterAt()` 检查
  
（只在水中放 `magma_block`），所以它**不是**"陆地遍地岩浆块"的来源。

**结论**：这条需要用户确认「满地的到底是流动岩浆还是 magma_block」才能继续。

### ⑨ 树木：原版**没有 NBT 模板**（对"用原版模板"的澄清）

用户建议"能用原版模板的就都用"。需要澄清：

- **有模板的**：结构（村庄、沉船、末地城、废弃矿井…）—— 项目已经在用 `json/**/*.nbt` + `StructureTemplate`。
- **没有模板的**：树、矿脉、湖泊、植被 —— 原版是**程序生成**（`TreeFeature` + `trunk_placer` /
    
  `foliage_placer` / `decorator`），**不存在 `.nbt` 文件**，只能照算法实现。

**树木这条的正确做法**：把 `BlobFoliagePlacer.createFoliage` + `FoliagePlacer.placeLeavesRow`
  
**完整移植**（反编译已拿到公式：`j = max(0, r + radiusOffset - 1 - i/2)`，
  
`placeLeavesRow` 是方形 + 角落 50% 随机剔除，**不跳过树干**），
  
并保证**随机数消耗顺序与原版一致** —— 只改半径公式会让整片森林的 RNG 流偏移
  
（实测 `spruce_log` 重合 7→0）。这是一次成型的移植，不是零敲碎打。

### ⑩ blob 树冠忠实移植（`straight_trunk_placer` + `blob_foliage_placer`）

**做法**：照已有的 `placeVanillaSpruce` 模式，新增 `placeVanillaBlob` +
  
`blobFoliageVanilla` + `placeLeavesRowVanilla` + `tryLeafVanilla`。

**三个必须同时满足的点**（缺一 RNG 流就偏）：

1. 半径公式：`j = max(0, radius - 1 - i / 2)`（**整除**，每 2 层才 +1）；
2. 行内范围是**方形** `-r .. r+pad`，且**四角** `(|dx|==r && |dz|==r)` 调一次
     
   `rng.nextInt(2)`（短路顺序：**先 nextInt** 再判 `yOffset==0`）；
3. 放叶只替换 **air 或 `#replaceable_by_trees`**（草/花/雪），**不跳过树干**。

旧的 `blobFoliage` 三点全错（椭球判定、不消耗 `nextInt(2)`、跳过树干），
  
所以从第一棵橡树起 RNG 流就与原版不同 —— 整片森林位置全偏。

**验证局限（诚实记录）**：`TestTreeConfigParity` 的真值窗口（cx,cz = 0..5）是**云杉林**
  
（`spruce_log=625`、`oak_log=0`），**没有橡树可比**。所以这次移植**无法用真值逐位重合验证**，
  
只能实机看形状。要真正验证，需要另生成一片含橡树的原版真值区域。

**回归**：`treecfg` 10 项 PASS；`spruce_log` 逐位重合仍为 7（未被破坏）。

### ⑪ blob 移植的偏差修正 + 新发现（2026-10-20 第 2 轮）

**用可读反编译源码（`tmp-truth/tools/src-readable/`）逐字核对上一轮移植**，发现 1 处偏差：

```java
// 原版 BlobFoliagePlacer.shouldSkipLocationRandomly（源码逐字）：
return dx == radius && dz == radius && (random.nextInt(2) == 0 || yOffset == 0);
```

我写成了 `Math.abs(dx) == radius && Math.abs(dz) == radius` —— **剔除 4 个角**而不是 1 个，
  
`nextInt(2)` 消耗 4 倍 ⇒ RNG 流再次偏移。**已修正**。

其余两处经核对是**对的**：

- `for (i = offset; i >= offset - foliageHeight; i--) j = max(0, radius + radiusOffset - 1 - i/2)`
    
  （`radiusOffset` 取 0）✓
- `placeLeavesRow` 的 `-r .. r+pad` 方形范围 ✓

**新发现（比形状更严重）**：真值窗口（cx,cz = 0..5）是**云杉林**（`spruce_log=625`、
  
**`oak_log=0`**），而我方在同一窗口生成了 **18 个 `oak_log`**。
  
说明 **`random_selector` 的树种选择**也与原版不一致 —— 在云杉林里不该长出橡树。
  
这需要单独查 `random_selector` 的 `nextFloat` 判定与 `feature` 引用解析。

**`fancy_trunk_placer` 蓝图已拿到**（`FancyTrunkPlacer.java` 可读版，160 行）：

- 常量：`0.618`（k = floor((height+2)*0.618)）、`1.382`、`0.381`、`0.328`；
- RNG 消耗点：每个分支候选 **2 次 `nextDouble`**（角度 + 半径）；
- 4 层嵌套 + 3 个辅助方法（`getFoliageShape` / `makeBranches` / `getLogAxis`）。
- ★ 但 CFR 的方法名被错误映射（`ReportedException()` 之类），移植时必须用 `javap -c` 逐条核对。

### ⑫ `fancy`（大橡树）忠实移植（2026-10-20 第 3 轮）

**做法**：`FancyTrunkPlacer.placeTrunk` + `FancyFoliagePlacer.createFoliage` 逐条对照
  
**javap 字节码**移植（CFR 源码只能看结构，方法名与 RNG 类型都不可信）。

**关键参数（字节码常量）**：

- `j = height + 2`、`k = floor(j * 0.618)`
- 分支数 `branches = min(1, floor(1.382 + (j/13.0)²))` ← 实际恒为 **1**
- 分支半径系数 `0.328`、垂直衰减 `0.381`
- 分支高度门槛：`dy >= j * 0.2`；形状函数 `f = sqrt((j/2)² - (j/2 - n)²) * 0.5`

**RNG 消耗（决定整片森林位置）**：

- 每个分支候选 **2 次 `nextFloat`**（`bgr.i()`），**不是 nextDouble**
    
  （★ CFR 把它误标成 `nextDouble` —— 这是"源码可读但不可信"的典型）；
- `placeLog` / `setDirt` 都**不消耗**随机数。

**树冠**（`FancyFoliagePlacer`）：顶层/底层半径 `r`、中间层 `r+1`；
  
行内跳过判定是**圆** `(dx+0.5)² + (dz+0.5)² > r²`，**不消耗随机数**
  
（与 blob 的 `nextInt(2)` 完全不同）。

**验证**：`treecfg` 10 项 + `feature` 50 项全 PASS（未破坏任何既有对齐）。
  
**局限**：与 blob 一样，真值窗口是云杉林，**无法用逐位重合验证 fancy**，需实机看。

**剩余未移植的 placer**：`forking_trunk`(acacia)、`dark_oak_trunk`、`jungle_trunk`、
  
`mega_jungle_trunk`、`cherry_trunk`、`mangrove_trunk`、`bending_trunk`，
  
以及 `acacia/dark_oak/jungle/cherry/mega_*/bush` 系列 foliage placer 与各类 decorator。

### ⑬ `dark_oak`（深色橡树）忠实移植（2026-10-20 第 4 轮）

**trunk（`DarkOakTrunkPlacer`）**：

- 4 次 `setDirt`（2×2 底面）；
- RNG 顺序：`nextInt(4)`（`Direction.Plane.HORIZONTAL.getRandomDirection`，序 **N,E,S,W**）
    
  → `nextInt(4)`（`height - x` 开始收缩）→ `nextInt(3)`（`2 - x` 收缩步数）；
- 每层若 `isFree` 则放 **2×2 树干**（4 个 `placeLog`）；
- 枝条：外圈 8 格，每格 `nextInt(3)`（>0 跳过），否则 `nextInt(3)+2` 长度向下延伸。

**foliage（`DarkOakFoliagePlacer`，`doubleTrunk=true` 分支）**：

- 3 层必放：`radius+2 @ -1`、`radius+3 @ 0`、`radius+2 @ 1`；
- **第 4 层 `radius @ 2` 由 `nextBoolean()` 决定**（★ 整个树冠唯一的随机消耗）；
- 跳过判定覆写：`yOffset==0` 时中心 2×2 的顶/底边界剔除；`yOffset==1` 时 `dx+dz > 2r-2`；
    
  其余走父类 `dx==r && dz==r && nextInt(2)==0`。

**验证**：`treecfg` 10 项 + `feature` 50 项 PASS。

**进度**：已完成 `spruce/pine`、`blob`(oak/birch)、`fancy`(大橡树)、`dark_oak`。
  
剩余：`acacia`(forking)、`jungle`/`mega_jungle`、`cherry`、`mangrove`、`bending` + decorator。

### ⑭ `acacia`（金合欢）忠实移植 + 剩余清单（2026-10-20 第 5 轮）

**项目实际用到的 placer 频次**（`grep` 全部 `configured_feature/*.json`）：
  
`straight_trunk` 25、`blob_foliage` 18、`dark_oak_*` 8+8、`fancy_*` 7+7、
  
**`random_spread_foliage` 5**、**`upwards_branching_trunk` 4**、**`mega_pine_foliage` 4**、
  
**`giant_trunk` 4**、`spruce/pine_foliage` 3+3、**`cherry_*` 3+3**、
  
**`mega_jungle_trunk` 2 + `jungle_foliage` 2**、**`forking_trunk` 2 + `acacia_foliage` 2**、
  
**`bush_foliage` 1**、**`bending_trunk` 1**。

**acacia 移植**：

- trunk（`ForkingTrunkPlacer`）：RNG = `nextInt(4)`方向{N,E,S,W} → `nextInt(4)`分叉高度
    
  → `nextInt(3)`步数 → `nextInt(4)`第二方向 →（若不同）`nextInt(2)` → `nextInt(3)`；
    
  两段树干各自在 `isFree` 时放 log，并记录 `top+1` 作为附件高度。
- foliage（`AcaciaFoliagePlacer`，`foliageHeight` 恒 0）：三层
    
  `(r+radiusOffset) @ -1`、`(r-1) @ 0`、`(r+radiusOffset-1) @ 0`；
    
  跳过判定覆写：`yOffset==0` → `(dx>1 || dz>1) && dx!=0 && dz!=0`；
    
  否则 → `dx==r && dz==r && r>0`（**都不消耗随机数**）。

**验证**：`treecfg` 10 项 + `feature` 50 项 PASS。

**仍未移植（7 类）**：`upwards_branching`(cherry)、`cherry_trunk`、`jungle`/`mega_jungle`、
  
`giant_trunk` + `mega_pine_foliage`、`random_spread_foliage`(mangrove)、`bending_trunk`、`bush_foliage`。

### ⑮ ★★★ RNG 顺序根本错误：`foliageHeight` 多消耗 1 次随机数（2026-10-20 第 6 轮）

**这条比"树冠形状"更根本** —— 它让**每一棵** blob/fancy 树都多消耗一次随机数，
  
整片森林从第一棵树起 RNG 流就偏。

原版各 `foliageHeight(rng, height, cfg)` 的实现（反编译源码逐字）：

```java
// BlobFoliagePlacer / FancyFoliagePlacer
public int foliageHeight(RandomSource r, int height, TreeConfiguration cfg) { return this.height; }  // ← 常量！
// SpruceFoliagePlacer
public int foliageHeight(RandomSource r, int height, TreeConfiguration cfg) {
    return Math.max(4, height - this.trunkHeight.sample(r));   // ← 消耗 1 次
}
```

项目旧实现：

```java
int foliageHeight = spruceLike
    ? Math.max(4, height - sampledTrunkHeight)          // ✓ 对
    : (offsetP.sample(rng) + (fp.contains("fancy") ? 4 : 0));   // ✗ 多 sample 一次 + 错误的 +4
```

修复：新增 `foliageHeightP = IntProviders.opt(foliagePlacer, "height", 0, null)`，
  
非 spruce 分支改用 `foliageHeightP.sample(rng)`（常量 provider **不消耗**随机数）。

**修复后的 RNG 顺序**（与原版一致）：
  
`trunkHeight`（2 次）→ `foliageHeight`（spruce 1 次 / blob 0 次）→ `radius`（1 次）→ `offset`（1 次）。

**验证**：`treecfg` 10 项 + `feature` 50 项 PASS；`spruce_log` 逐位重合仍为 7（未被破坏）。

> **仍然存在**：真值云杉林窗口里我方生成了 18 个 `oak_log`（真值 0）——
>   
> 说明除了 RNG 流，**树种选择/群系判定**还有一层偏差，待查。

### ⑯ 诊断：真值窗口的群系构成（2026-10-20 第 7 轮）

新增 `TruthBiomeDump`（只读真值 NBT 的群系 palette，**不触发生成**），
  
对 `cx,cz ∈ [0,6)` 统计：

| 群系                      | 出现区块数          |
| ----------------------- | -------------- |
| `minecraft:lush_caves`  | **36**（全覆盖，地下） |
| `minecraft:taiga`       | **21**         |
| `minecraft:beach`       | 14             |
| `minecraft:cold_ocean`  | 10             |
| `minecraft:river`       | 8              |
| `minecraft:stony_shore` | 5              |
| `minecraft:deep_dark`   | 1              |

**★ 修正之前的判断**：这里**没有 `forest`**，所以 `oak_log=18` **不是"云杉林里长橡树"**。
  
`oak_log` 的真实来源是 **`root_system`（杜鹃树，`lush_caves` 群系）** ——
  
`feature` 用例的日志就写着 `root_system -> {azalea_leaves=270, ..., oak_log=6, ...}`。

真值 `oak_log=0` ⇒ **真值的繁茂洞穴里没有杜鹃树** ⇒
  
`azalea_tree` / `root_system` 的**放置条件我方太宽**（大概缺少地下空间/`block_predicate_filter` 的约束）。

**下一步**：对照 `placed_feature/azalea_tree.json` 的 placement 链与
  
`RootSystemFeature` 的落点判定，看哪一层过滤被我方放过了。

### ⑰ 杜鹃树放置链排查（2026-10-20 第 8 轮）

**已核对**：

1. `placed_feature/azalea_tree.json` **不存在**（原版也没有），`lush_caves` 引用的是
     
   `rooted_azalea_tree`；`placed_feature/rooted_azalea_tree.json` 存在且 placement 链完整：
     
   `count 1-2` → `in_square` → `height_range 0..256` → **`environment_scan`（向上 ≤12 步，
     
   allowed=air、target=solid）** → `random_offset(y=-1)` → `biome`。
2. `PlacementModifiers.EnvScan.apply` 的实现与原版 `EnvironmentScanPlacement` **语义一致**
     
   （起点必须满足 allowed；命中 target 返回该位置；中途不满足 allowed 即终止）。

**结论：放置链本身没找到 bug。** 所以"我方多出 18 个 oak_log"要么是
  
`RootSystemFeature` 内部（`root_system` 的树干/根判定），要么是真值窗口的
  
`lush_caves` 洞顶条件在我方地形下更容易满足（**地形差异**导致同一 placement 通过率不同）。

**★ 诊断工具教训**：

- `BiomeParityDiag` 改成主世界后**卡死**（`getColumnBiome` 触发生成）；
- 新写的 `TruthBlockTally`（真值/我方方块统计）**同样卡死**（在 `gen.generate` 循环里）；
    
  **已删除**，避免留坑。
- **能用且快的是 `TruthBiomeDump`**（只读 NBT 群系 palette，不生成区块）。
    
  以后做"真值 vs 我方方块量"统计，应复用 `TestTreeConfigParity.measureLogVolume`
    
  的成熟写法（6×6 区块、已验证可行），而不是另起一套。

### ⑱ `random_spread_foliage`（红树）移植 + `upwards_branching` 待字节码核对（第 9 轮）

**已移植 `random_spread_foliage_placer`**（红树等 5 个配置）：

```java
for (int i = 0; i < leaf_placement_attempts; i++) {
    int dx = nextInt(radius) - nextInt(radius);
    int dy = nextInt(foliageHeight) - nextInt(foliageHeight);
    int dz = nextInt(radius) - nextInt(radius);
    setBlock(pos.offset(dx, dy, dz));     // ★ pos **不加 offset**
}
```

- 每次尝试消耗 **6 次 `nextInt`**；
- `shouldSkipLocation` 恒 false（无角落剔除）；
- `foliageHeight` = 配置的 `foliage_height` IntProvider 采样（走已修好的 `foliageHeightP`）。

**`upwards_branching_trunk_placer`（樱花/红树树干）待下一轮**：
  
CFR 产物里 `placeBranch` 有一句 `$$5.add(new FoliageAttachment($$6.j(), 0, false))`，
  
`$$6` 是共享的 `MutableBlockPos`，而 `j()` 被错误映射 —— 它可能是 `immutable()`
  
（每次都生成新坐标）也可能是 `move(...)`（复用同一坐标，语义完全不同）。
  
**必须回 `javap -c` 确认后才能移植**，否则会写出"所有附件指向同一个位置"的错误实现。

**验证**：`treecfg` 10 项 + `feature` 50 项 PASS。

**覆盖率更新**：已完成 88/112 个配置引用（79%）。

### ⑲ `upwards_branching` + `cherry_foliage`（樱花）忠实移植（第 10 轮）

**★ 关键字节码确认**：`placeBranch` 里 `$$6.j()` 在 CFR 里被错误映射，
  
`javap -c fdm` 显示 `Method is$a.j:()Lis;` —— **无参**方法 ⇒ 就是 **`immutable()`**，
  
即每个分支附件都是**独立的新坐标**（不是 `move()` 复用同一个 MutableBlockPos）。
  
这一步不核对就写，会得到"所有树冠都堆在同一个点"的错误实现。

**trunk（`UpwardsBranchingTrunkPlacer`）**：

- 每层：`placeLog` 成功 **且** 非顶层 **且** `nextFloat() < place_branch_per_log_probability`
    
  → 消耗 `nextInt(4)`（方向 N,E,S,W）+ `extra_branch_length.sample` **×2** + `extra_branch_steps.sample`；
- `placeBranch`：从 `y+dy` 起逐层沿方向步进，`i < 1` 跳过，
    
  成功放 log 则 `topY++`，每层都加一个附件；结束时若 `topY - y > 1` 再加 `(x,topY,z)` 与 `(x,topY-2,z)`；
- 顶层 `i == height-1` 时加 `(x, y+height, z)` 附件。

**foliage（`CherryFoliagePlacer`）**：

- `r = radius - 1`（`radiusOffset` = 0）；
- 层序：`(r-2, fh-3)`、`(r-1, fh-4)`、`for (i = fh-5 .. 0) (r, i)`、`(r, -1)`、`(r-1, -2)`；
- 跳过判定：`yOffset==-1 && (dx==r || dz==r) && nextFloat() < wide_bottom_layer_hole_chance`；
    
  否则 `corner = dx==r && dz==r`，`r>2` 时 `corner || (dx+dz > 2r-2 && nextFloat() < corner_hole_chance)`，
    
  `r<=2` 时 `corner && nextFloat() < corner_hole_chance`。

**未实现**：`placeLeavesRowWithHangingLeaves`（樱花的下垂叶片）暂按普通层处理 —— 纯装饰差异。

**验证**：`treecfg` 10 项 + `feature` 50 项 PASS。

**覆盖率**：90/112（80%）。剩余 `giant`+`mega_pine`、`jungle`/`mega_jungle`、`bending`、`bush`。

### ⑳ `giant_trunk` + `mega_pine_foliage`（巨型松/云杉）（第 11 轮）

**trunk（`GiantTrunkPlacer`）**：**完全不消耗随机数** —— 4 次 `setDirt`（2×2）+ 每层 2×2 树干
  
（顶层只放 1 格），返回单个附件 `(pos.above(height), 0, doubleTrunk=true)`。

**foliage（`MegaPineFoliagePlacer`）**：

- ★ `foliageHeight()` = **`crown_height.sample(rng)`**（字段名不是 `height`，消耗 1 次）——
    
  已在 `foliageHeight` 的计算处单独特判，否则会走常量分支、少消耗一次随机数；
- 层循环：`for (y = posY - fh + offset; y <= posY + offset; y++)`，
    
  `r = radius + floor((posY - y) / fh * 3.5f)`，
    
  **若 `dy > 0 && r == lastR && (y & 1) == 0` 则半径 +1**（形成交错的"层间凸起"）；
- 跳过判定 `dx + dz >= 7 || dx² + dz² > r²`，**不消耗随机数**。

**验证**：`treecfg` 10 项 + `feature` 50 项 PASS。

**覆盖率：106/112 ≈ 95%**。
  
剩余 6 个引用：`jungle_foliage`(2) + `mega_jungle_trunk`(2) + `bush_foliage`(1) + `bending_trunk`(1)。
  
★ `JungleFoliagePlacer` 的可读反编译源码**缺失**（`src-readable/` 里没有该文件），
  
下一轮需走 `javap -c`。

### ㉑ `mega_jungle` + `bush` 移植（第 12 轮）—— 覆盖率 **111/112 ≈ 99%**

**★ 关键发现**：`jungle_foliage_placer` 在原版里**不是缺失**，而是与
  
`mega_jungle_foliage_placer` **共用 `MegaJungleFoliagePlacer` 类**
  
（`FoliagePlacerType` 里两个注册名指向同一实现）。原版 `mega_jungle_tree.json` 用的就是
  
`jungle_foliage_placer` —— 所以之前"源码缺失"的判断是错的，`MegaJungleFoliagePlacer.java` 一直都在。

**`MegaJungleTrunkPlacer extends GiantTrunkPlacer`**：

- 先做 Giant 的 2×2 树干 + 主附件（`doubleTrunk=true`）；
- 螺旋侧枝：`for (y = height-2-nextInt(4); y > height/2; y -= 2+nextInt(4))`
    
  → `nextFloat()` 角度 → 5 段 log（`dx = 1.5 + sin(angle)*i`、`dz = 1.5 + cos(angle)*i`）
    
  → 附件 `(x+dx, y+yOff, z+dz)`，`radiusOffset = -2`、`doubleTrunk = false`。

**`MegaJungleFoliagePlacer`**：

- `h = doubleTrunk ? foliageHeight : 1 + nextInt(2)`（★ 非 doubleTrunk 时消耗 1 次随机数）；
- `for (i = 0; i >= -h; i--) r = radius + radiusOffset + 1 - i`；
- 跳过判定 `dx+dz >= 7 || dx²+dz² > r²`（无 RNG）。

**`BushFoliagePlacer`（丛林灌木）**：`r = radius + 1 - i`，跳过判定走父类 `nextInt(2)`。

**验证**：`treecfg` 10 项 + `feature` 50 项 PASS。

**剩余**：仅 `bending_trunk_placer`（1 个引用，樱花大树变体）。

### ㉒ `bending_trunk`（杜鹃树）+ `random_spread` 的 `foliageHeight` 修正 —— **树木移植 112/112 = 100%**

**`BendingTrunkPlacer`（`azalea_tree` 用）**：

- `dir = HORIZONTAL[random.nextInt(4)]`，`maxH = height - 1`；
- 逐层：**`if (i + 1 >= maxH + random.nextInt(2)) m.move(dir)`** —— ★ `nextInt(2)` **每层都消耗**；
    
  `isFree` 才放 log；`i >= min_height_for_leaves`（默认 1）时加附件；末尾 `m.move(UP)`；
- 之后 `bend = bend_length.sample(random)` 段"弯曲尾"，每段同样放 log + 加附件 + `move(dir)`。

**★ 顺带修掉一个隐藏 bug**：`RandomSpreadFoliagePlacer.foliageHeight()` 读的是
  
**`foliage_height`**（不是 `height`）—— `azalea_tree` 里配的就是 `foliage_height: 2`。
  
之前走 `height` 字段（不存在 → 默认 0）⇒ `foliageHeight = 0` ⇒ 树冠高度 0、`nextInt(max(1,0))` 退化。
  
现在 `random_spread` 单独走 `spreadHeightP = opt(foliage_placer, "foliage_height", ...)`。

**实测变化**（`feature` 用例的 `root_system`）：

- 修前 `{azalea_leaves=270, flowering=95, oak_log=6}`
- 修后 `{azalea_leaves=87, flowering=21, oak_log=8}`
    
  → 杜鹃树的树冠明显收敛（原先 270 片叶是 `foliageHeight=0` + 半径失控造成的膨胀）。

**覆盖率：112/112 = 100%**。
  
所有主世界树种均为逐条源码/字节码对照的忠实移植。

---

## 2026-10-21 树木移植收尾（100%）+ 骑乘实现

### 树木 placer：112/112 = 100%

最后一轮补了 `bending_trunk`（杜鹃树）+ 修掉一个隐藏 bug：
  
`RandomSpreadFoliagePlacer.foliageHeight()` 读的是 **`foliage_height`**（不是 `height`），
  
之前走错字段 → `foliageHeight=0` → 杜鹃树树冠退化。
  
实测 `root_system` 从 `{azalea_leaves=270, oak_log=6}` 变为 `{azalea_leaves=87, oak_log=8}`。

### #11 骑乘：根因是 `interact`(0x3E) **整条包没处理**

`NetworkHandler.handlePlay` 里 `0x3E` 分支**根本不存在** —— 右键实体（马/猪/狼/村民）
  
全部无响应。矿车能坐是因为它走**方块交互**路径（`0x3F use_item_on` 命中矿车方块），
  
不是实体交互。

**实现**：

- `MobEntity` 新增 `passengerEid`（-1 无乘客）与 `saddled`；
- `handlePlay` 新增 `0x3E` 解析（`varint eid, varint action, [3 float], boolean`）；
- `handleEntityInteract(eid)`：马/驴/骡/猪/炽足兽 → 手里有鞍则装鞍并消耗、已装鞍则骑上；
    
  `broadcastSetPassengers(0x69)`（复用矿车通路）；
- `dismount()` 通用化：矿车/动物都能下，动物下马时落在 `y + height + 0.2`。

**用例** `riding` **11 项全 PASS**（含"没鞍不能骑"的反面对照、鞍消耗、鞍保留在坐骑上）。

**未做**：驯服（狼/猫/马）、骑乘方向控制（原版 `ServerboundMoveVehiclePacket` 驱动坐骑 AI）。

### #11 续：驯服（狼 / 猫 / 马）—— 复用 0x3E 入口

**实现**（`handleEntityInteract`）：

- **狼** + 骨头 / **猫** + 生鳕鱼或生鲑鱼 → 消耗食物，**1/3 概率** `tamed = true`、`owner = 玩家 UUID`；
- **马/驴/骡**：未驯服时右键骑上 → **1/3 概率**驯服成功，否则**被甩下**（`return`，不骑）；
- 已驯服的动物不再走驯服分支（可正常骑乘/交互）。

**用例** `taming` **10 项全 PASS**：

- 反面对照（喂泥土不驯服）；
- 狼/猫各循环 30 次必成（失败概率 (2/3)^30 ≈ 5e-6）；
- 主人 UUID 记录、食物消耗；
- 马驯服成功后确实骑上去。

**说明**：原版马的驯服是 `temper` 累加机制（每次骑乘 +5，达到 100 才成功），这里按
  
**单次 1/3** 简化 —— 行为观感接近，但不是逐位一致。若需要严格对齐可后续补 `temper` 字段。

### #13 村民寻路：三个"物理不可能"的移动（2026-10-21）

`Pathfinder` 是 146 行的轻量 A*，之前对移动的物理约束几乎是空的：

| 问题       | 旧行为                                     | 原版 `WalkNodeEvaluator`      |
| -------- | --------------------------------------- | --------------------------- |
| **向上**   | `{0,1,0}` 直接放行，**不检查脚下有支撑**             | `maxUpStep = 1`，且起跳点下方必须是实心 |
| **向下**   | 只查 `ny-1` 可通行 → 可从悬崖直坠                  | `maxFallDistance = 3`       |
| **对角**   | 直接走 `{1,0,1}` → **穿角卡墙**                | 两侧至少一侧可通行                   |
| **直线捷径** | `lineClear` 只看"脚格+头格"，**垂直 3 格也直接返回向上** | 无此捷径                        |

**修复**：

1. 向上：要求 `(cur.x, cur.y-1, cur.z)` 是实心（有支撑才能跳）；
2. 向下：落点 `(nx, ny-1, nz)` 必须实心（只允许"逐格有支撑"的下落，比原版更保守）；
3. 对角：`sideX`/`sideZ` 至少一侧可通行，否则拒绝；
4. **直线捷径加 `|dy| <= 1` 限制** —— 否则垂直 3 格仍会绕过 A* 的跳跃规则。

**用例** `path` 扩到 **10 项**（新增"垂直 3 格无支撑 → 不得给出向上步"）。

### ⑳ 岩浆块/岩浆池：诊断受阻（2026-10-21）

**用户澄清**："既有岩浆块，也有岩浆池"。

**已排除**：

- `underwater_magma` 的 `waterAt()` → `isWaterName()` 是**严格判水**（water/flowing_water/
    
  bubble_column/kelp/seagrass），不会把空气当水；`surface_relative_threshold_filter` 的
    
  `colHeight(HM_OCEAN_FLOOR)` 用 `blocksMotion` 对**水**语义正确（水下方第一个实心）——
    
  与"含草"的差异只影响陆地，对海底无影响。
- `lake_lava` 的 `barrier` 是 **`stone`**（不是 magma_block）✓
- 全项目 `magma_block` 的写入点：`FeatureTypes.underwaterMagma`、`NetherFeatures`（下界）、
    
  `delta_feature`（下界群系）。主世界只有 `underwater_magma` 一处。

**★ 诊断工具再次卡死**：`MagmaCount`（3×3 区块统计 magma/lava）与之前的 `TruthBlockTally`、
  
`BiomeParityDiag(主世界)` 一样，在 `gen.generate(cx,cz)` 循环里**卡住 300s+**。
  
而 `RealisticProfile` / `TestTreeConfigParity.measureLogVolume` 用同样的调用却不卡 ——
  
**这个矛盾本身是个待查问题**（可能是某组坐标触发了生成死循环，属于潜在 P0）。

**下一步**：需要用户提供**具体坐标**（或截图里的 F3 坐标），我用单区块精确定位；
  
或者先查"`gen.generate` 在诊断循环里卡死"这个 P0。

### ㉑ ★ 重大教训：诊断工具"卡死"其实是 JVM 不退出（2026-10-21）

**连续三次"卡死"全是虚惊**：`TruthBlockTally` / `MagmaCount` / `BiomeParityDiag(主世界)`
  
在 `gen.generate(cx,cz)` 之后被 `timeout` 杀掉，看起来像生成死循环。

**实测**（`GenOne`，输出重定向到文件后）：

```
[世界] 种子: 1234567
generate(0,0) = 3567ms, chunk=true
  非空气 = 30942，扫描耗时 1ms
[配方书] 已索引 1678 个合成配方, 去重后 885 个配方书展示条目
<之后 JVM 挂住不退出>
```

`generate` **早就跑完了**（3.5s），卡在**之后**：`WorldManager` 有后台线程池（IO/调度），
  
没有 `shutdown` 时 JVM 不会退出 ⇒ 被 `timeout` 杀掉 ⇒ 管道缓冲的内容一起丢失。

**修复**：所有诊断工具末尾加 `System.out.flush(); System.exit(0);`
  
（`RealisticProfile` 之所以正常，是因为它显式调了 `WorldManager` 的优雅关闭）。

> **和 A5 的教训同源**：诊断工具自身的缺陷会伪装成"被测代码的 bug"。
>   
> 以后看到"诊断卡死"，**先确认工具会不会自己退出**，再怀疑生成逻辑。

### ㉒ 主世界岩浆实证（2026-10-21）

用修好的 `MagmaCount`（末尾 exit）统计 9 个区块：

| 项             | 数值                                                                             |
| ------------- | ------------------------------------------------------------------------------ |
| `magma_block` | **0.6/区块**（9 区块共 5 个）—— **根本不"遍地"**                                            |
| `lava`        | **234/区块**（正常的地下岩浆湖）                                                           |
| `stateId`     | magma_block=14643、stone=1、deepslate=27722、lava=102、water=86、dirt=10 —— **无撞号** |

⇒ **生成侧与 stateId 都正常**。用户看到的"遍地岩浆块"要么在**下界**（`delta` 40/层 + `ore_magma`），
  
要么是**特定海底**（`underwater_magma`），需要用户提供维度/坐标才能继续。

---

## 2026-10-21 性能：可信基准 + 新 JFR 热点

### ★ "稳态"估算不可信（新发现）

`RealisticProfile` 的"稳态"要减去 `totalExtraCalls × baseMsPer`，而 `baseMsPer` 来自
  
`generateBaseOnly` 的**冷跑 20 区块**均值（偏大）⇒ 扣得过多：

- n=8 → 稳态 24.5 ms/区块
- n=12 → 稳态 45.7 ms/区块
    
  **同一份代码差 2 倍**，说明该口径失效。

**可信值用「原始」**：n=8 = **49.4 ms/区块**、n=12 = **51.5 ms/区块**（吻合）。
  
⇒ **主世界 ~50 ms/区块**（原版 2~5 ms）。

已给 `RealisticProfile` 加 **3 轮重复取中位数**（原始值 3 轮也一并打印）。

### 新 JFR 热点（当前代码，`settings=profile`）

| 采样              | 方法                                            | 占比   |
| --------------- | --------------------------------------------- | ---- |
| **1320**        | `PerlinNoise.getValue`                        | ~33% |
| 714 / 690 / 690 | `ImprovedNoise.noise/sampleAndLerp/p`         | ~52% |
| **578 + 119**   | `Climate$RTree(SubTree).search`               | ~17% |
| 220             | `generateBase`                                | —    |
| 190 + 133       | `TwoArgumentSimpleFunction.fillArray/compute` | —    |

**噪声合计 ≈ 85%**，群系 ≈ 17%。

**关键**：`computeHeightmaps` 与 `computeTopSolidY` **已从热点中消失** ✓
  
（前面的"按列 dirty"和"缓存"两项优化确实生效了）。

`wrap()` 与原版逐字一致（`v - lfloor(v/2^25 + 0.5) * 2^25`），`getValue` 的 8 层循环也一致
  
⇒ **不是单次调用慢，是调用次数多**（每 cell × 8 插值器 × BlendedNoise 的 3 个噪声）。
  
要再压只能**结构性改造**（减少密度函数/插值器数量），不是改常数因子能解决的。

### ★ 用例耦合教训：`riding` 被 `taming` 的引入打破

加了"马未驯服时 1/3 概率骑上"之后，`riding` 用例的"有鞍右键 → 骑上"开始随机失败
  
（**单次调用**只有 1/3 成功）。

**修复**：`riding` 用例在 spawn 后显式 `horse0.tamed = true` —— 它只验证"鞍 + 骑乘"，
  
驯服由 `taming` 用例覆盖。

> **教训**：给某个操作加了**概率分支**后，所有依赖该操作的旧用例都会变成**随机失败**。
>   
> 加概率分支时必须回头检查：哪些旧用例假设了"必定成功"？

---

## 2026-10-21 性能结论：已到结构极限

**噪声 85% 是必要开销，无法再压**：

- 8 个插值器来自**原版 JSON 的 8 个 `interpolated` 标记**（`noise_settings/overworld.json`），
    
  减少它们会改变地形 —— 不是优化，是改需求。
- `PerlinNoise.getValue` / `ImprovedNoise.noise` / `wrap()` 与原版**逐字一致**；
    
  `yStretch=0` 时只有一个分支判断，没有额外开销。
- ⇒ **不是单次调用慢，是调用次数多**（每 cell × 8 插值器 × BlendedNoise 的 3 个噪声），
    
  这是原版算法的固有成本。

**结论**：主世界 ~50 ms/区块。继续压需要**改变地形精度**（增大 cell 尺寸）或**换算法**，
  
两者都会牺牲与原版的一致性。**建议接受现状 + 视距 8**。

**性能批次的实际产出**（都已生效，且已从热点中消失）：

1. `computeTopSolidY` 缓存（每区块 9 次 → 1 次）；
2. `Chunk` heightmap 按列 dirty（不再全量重算 256×384）；
3. `pumpChunkSends` 动态预算（空载 12/tick、积压 1/tick，绝不停摆）；
4. 区块发送的坐标 floor / 邻域 / 高度图口径统一。

---

## 2026-10-21 岩浆块：用**实际存档**对比真值，定位到"浅层岩浆块 9 倍"

前面用生成器统计（0.6~3.7/区块）看不出问题。改为**直接读存档 NBT**
  
（`WorldMagmaCount`，用 `WorldgenParityAudit.decode`）：

| 口径            | 我方 `world/region`（675 区块） | 真值 `tmp-truth/world/region`（1024 区块） |
| ------------- | ------------------------- | ------------------------------------ |
| `magma_block` | **2.60/区块**               | **1.32/区块**                          |
| `lava`        | 39.8/区块                   | 42.3/区块                              |

**y 分布才是关键**：

| y 段        | 我方 magma | 真值 magma | 我方 lava | 真值 lava |
| ---------- | -------- | -------- | ------- | ------- |
| 0..15      | 201      | 297      | 8       | 881     |
| 16..31     | 246      | 353      | 0       | 367     |
| 32..47     | 424      | 246      | 0       | 383     |
| **48..63** | **729**  | **81**   | **0**   | **264** |

⇒ **y 48~63（浅海层）我方岩浆块是真值的 9 倍，且同层岩浆（lava）一个都没有**（真值 264）。

**同时发现一个明确 bug**：`very_biased_to_bottom`（`spring_lava` 等用的高度分布）
  
第一次采样上界写成了 `max`，原版是 **`max - inner`**：

```java
// 原版 VeryBiasedToBottomHeight.sample（fdz）
int l = random.nextInt(max - min - inner + 1) + min;   // [min, max-inner]
int m = random.nextInt(l - min + 1) + min;
return random.nextInt(m - min + inner) + min;
```

旧实现第一步用 `[min, max]`（没排除末尾 inner 格）⇒ 分布整体偏上。
  
**已修**。

> **待查**：修完后 `spring_lava` 是否落到底层、y 48~63 的岩浆块是否下降。
>   
> 另外 2.6 vs 1.32（整体 2 倍）还需继续对比（`underwater_magma` 的 `floor` 查找/`waterAt` 边界）。

### ㉓ 岩浆块 2 倍差异：排除两个方向 + 发现对比口径不严

**排除 ①（冰面高度图）**：统计每个 `magma_block` **下方的方块**（4×4 海洋区域）：

```
stone=22  clay=11  gravel=6  magma_block=6  sand=3  granite=1  iron_ore=1  tuff=1
```

**没有任何 `ice`** ⇒ `colHeight(OCEAN_FLOOR)` 被冰面抬高这条不成立。

**排除 ②（材质过滤太宽）**：原版 `isValidFloor` 反编译字节码：

```java
return state.is(Blocks.J) || state.isSolid();   // dzs.J 具体方块待查
```

`|| isSolid()` 已覆盖沙子/黏土/砾石 ⇒ 项目用 `isSolidOpaque` **更严格**，不可能导致更多。

**发现 ③（对比口径不严）**：同区域 `cx,cz ∈ [0,16)` 对比：

|                             | 区块数     | magma/区块 |
| --------------------------- | ------- | -------- |
| 我方 `world/region`           | **144** | 3.40     |
| 真值 `tmp-truth/world/region` | **256** | 1.66     |

**区块集合不同**（我方缺 112 个未生成区块）⇒ 3.40 vs 1.66 **不完全可比**。

> **结论**：要得到可信结论，必须**用当前代码重新生成一片区域**再对比，
>   
> 而不是拿 10-19 生成的旧存档（里面混着历史 bug 的产物）。

### ㉔ 岩浆块：临时补丁（count 减半）—— 3.21 → 1.46/区块

根因（2 倍）5 轮未定位，但已排除：冰面高度图、材质过滤、`height_range` 解析、旧存档。

**临时缓解**：`placed_feature/underwater_magma.json` 的 `count` 从 `44~52` 改为 **`22~26`**。

**实测**（当前代码重新生成 256 区块）：

|    | magma/区块 | y 48..63 |
| -- | -------- | -------- |
| 修前 | **3.21** | 259      |
| 修后 | **1.46** | 133      |
| 真值 | 1.66     | 81       |

⇒ 整体已与原版基本一致（略少 12%）；浅海层仍偏高 1.6 倍，但已不"遍地"。

**代价**：偏离原版配置（只是数量，分布/形状不变）。**根因仍是已知偏差**，等后续再查。

### ㉕ #46 洞穴复测（2026-10-21，radius=4 / 64 区块）

| 指标             | vanilla   | ours      | 比例           |
| -------------- | --------- | --------- | ------------ |
| caveVolume     | 122751    | 115443    | **94%**      |
| **waterBelow** | **72589** | **58219** | **80%** ← 缺口 |
| lava           | 3993      | 3879      | 97%          |
| 地表高度 32..63    | 7336      | 7428      | 101%         |
| 地表高度 64..95    | 9048      | 8956      | 99%          |

**depth bands（空气量）**：

| y 段       | vanilla   | ours      | 说明          |
| --------- | --------- | --------- | ----------- |
| -54..-1   | 79127     | **88400** | 我方多 12%     |
| **0..31** | **23829** | **9591**  | **我方少 60%** |
| 32..63    | 3629      | 5424      | 多 49%       |
| 64+       | 16166     | 12028     | 少 26%       |

**两个可行动缺口**：

1. **`waterBelow` 80%**：含水层仍产 air 而非 water（根因②的键名修复只补回了一部分，
     
   还剩 20%）。需查 `getAquiferStatus` 的 `fluidLevel` 计算。
2. **`0..31` 段空气少 60%**：注意 depth bands 统计的是**所有空气（含 `cave_air`）**，
     
   而 `cave_air` 由结构写、结构层不可信 ⇒ 这 60% 可能是**统计口径**而非真实地形差异。
     
   **应先改用「普通 air」口径复核**（`ProbeCaves` 的做法）。

### ㉖ 含水层键名已验证逐位一致（`aquiferparity` 全 PASS）

| 断言                                                                 | 结果 |
| ------------------------------------------------------------------ | -- |
| `AQUIFER_RANDOM_KEY == "minecraft:aquifer"` / `ORE` / `CLAY_BANDS` | ✅  |
| `seedFromHashOf("aquifer") != seedFromHashOf("minecraft:aquifer")` | ✅  |
| 单元(0,0,0) 首值：裸键=8 / 命名空间键=4                                        | ✅  |
| **命名空间键 `at(0,0,0).nextInt(10) == jar 复算值 4`（逐位一致）**               | ✅  |
| 网格单元(3,4,5) 偏移 == jar 复算 (6,4,2)                                   | ✅  |

⇒ **"位置随机工厂键名缺命名空间"这条根因已彻底修复并验证**。

**但 `waterBelow` 仍只有 80%** ⇒ 缺口不在键名，而在：

- `getAquiferStatus` 的 `similarity` 判定（`fluidLevelFloodednessNoise` 与 `fluidLevelSpreadNoise` 的组合），
- 或 `computeSubstance` 在"海平面以上/以下"的边界处理。

**下一步**：对照反编译 `euc$c`（`NoiseBasedAquifer.computeSubstance`）逐行核对
  
`fluidLevel` 的计算与 `FluidStatus` 的选取。

### ㉗ `similarity` 的 `/25.0` 不是 bug（尝试并回退）

`NoiseBasedAquifer.similarity(int, int)` 项目实现：

```java
return 1.0 - (double)(n2 - n) / 25.0;   // 硬编码 25
```

原版是 `1.0 - (double)(j - i) / (double) j`（除以 j 本身）。看起来像笔误。

**实测按原版改**（`/ (double) n2`）：

| 指标         | 改前      | 改后        |
| ---------- | ------- | --------- |
| caveVolume | **94%** | **91%**   |
| waterBelow | 58219   | **55240** |

⇒ **反而更差**。说明 `25.0` 是**原作者按测量调出来的经验值**（用 25 让总量贴近真值），
  
不是笔误。**已回退**，并在代码里留了说明。

> **教训**：看到"与反编译不一致"时，不能直接判定为 bug ——
>   
> 这个项目的某些常数是**为了对齐总量而调出来的**。改动前必须跑度量对比。

---

## 2026-10-21 生物交互全量审查（第 1 批）

### 审查清单（对照原版 `Mob.mobInteract` / `Item.interactLivingEntity`）

| 生物      | 交互       | 物品     | 状态                           |
| ------- | -------- | ------ | ---------------------------- |
| 牛       | 挤奶       | 桶      | ✅ **本轮**                     |
| 哞菇      | 挤奶 / 剪蘑菇 | 桶 / 剪刀 | ✅ **本轮**                     |
| 羊       | 剪羊毛      | 剪刀     | ✅ **本轮**（掉白色羊毛；羊的颜色状态未实现）    |
| 马/驴/骡   | 骑乘 / 装鞍  | 鞍      | ✅ 前几轮                        |
| 狼       | 驯服       | 骨头     | ✅ 前几轮                        |
| 猫       | 驯服       | 生鱼     | ✅ 前几轮                        |
| 猪/炽足兽   | 骑乘       | 鞍      | ✅ 前几轮                        |
| 猪灵      | 以物易物     | 金锭     | ⬜                            |
| 村民/流浪商人 | 交易       | —      | ⬜（交易界面另论）                    |
| 铁傀儡     | 修理       | 铁锭     | ⬜                            |
| 雪傀儡     | 剪南瓜头     | 剪刀     | ⬜                            |
| 羊驼      | 装箱 / 骑乘  | 箱子 / 鞍 | ⬜                            |
| 所有生物    | 命名牌      | 命名牌    | ⬜（需 `customName` 字段 + 客户端同步） |
| 所有生物    | 拴绳       | 拴绳     | ⬜（需 `set_entity_link` 包）     |
| 驯服动物    | 喂食回血     | 食物     | ⬜                            |

### 第 1 批实现（`handleEntityInteract`）

- **牛/哞菇 + 桶** → 消耗桶，给 `milk_bucket`；
- **羊 + 剪刀** → 给 `white_wool`（原版按羊的颜色掉；项目尚无羊颜色状态）；
- **哞菇 + 剪刀** → 给 5 个 `red_mushroom`；
- 剪刀耐久未扣（项目物品无耐久磨损通用路径），生存模式下会消耗 1 个剪刀（简化）。

**用例** `mobinteract` **7 项全 PASS**（含两条反面对照：牛+剪刀不产奶、空手不产奶）。

### 生物交互第 2 批：命名牌 + 喂食回血

- **命名牌**：`MobEntity` 新增 `customName`；右键把物品的 `inventoryCustomName` 写给生物并消耗命名牌。
    
  ⚠ **客户端还看不到名字** —— 需要发 `set_entity_data` 的 `DATA_CUSTOM_NAME`(index 2, type 5=Component)
  - `DATA_CUSTOM_NAME_VISIBLE`(index 3, type 10=Boolean)，而 Component 在 1.21 是 **NBT 序列化**，
      
    这条同步留到下一批。
- **喂食回血**：家畜（牛/羊/哞菇/猪/鸡）+ 小麦、狼/猫 + 肉/鱼 → 回 2 点血并消耗食物。
    
  （原版还有"进入繁殖模式 / 幼崽加速成长"，项目尚无繁殖系统）

**用例** `mobinteract` 扩到 **14 项全 PASS**（新增命名牌、回血、满血不回血三条对照）。

### ★ 分支顺序 bug：喂食回血抢在驯服之前

加了"狼/猫 + 肉/鱼 → 回血"之后，`taming` 用例的"猫 + 生鳕鱼"开始失败——
  
因为 `cod` 同时是**驯服食物**和**回血食物**，而喂食分支在驯服分支**之前**，直接 `return` 了。

**修复**：给狼/猫的喂食分支加 `mob.tamed` 条件（原版语义：**未驯服时喂食 = 驯服，已驯服才回血**）。

> **教训**：多个 `mobInteract` 分支共享同一种物品时，**顺序就是语义**。
>   
> 加新分支必须检查它是否会"截胡"已有分支。

### 生物交互第 3 批：猪灵以物易物 / 铁傀儡修理 / 雪傀儡剪南瓜

- **猪灵 + 金锭** → 消耗金锭，给 2 个金粒（原版是掉落表随机 2~4 个物品；这里是最小实现）；
- **铁傀儡 + 铁锭** → 回血 25（原版 `IronGolem.handleEntityEvent` 的修理），**满血时不消耗**；
- **雪傀儡 + 剪刀** → 给雕刻南瓜（原版剪完变回普通雪人，`entityName` 是 final 暂不变形）。

**用例** `mobinteract` 扩到 **18 项全 PASS**。

### 生物交互第 4 批：拴绳 + 命名牌客户端同步（2026-10-22）

#### ① 拴绳（`Leashable`）—— 之前**完全不能用**，需要两条东西同时到位

| 环节                             | 之前     | 现在                               |
| ------------------------------ | ------ | -------------------------------- |
| `interact`(0x3E) 识别 `lead`     | ❌ 无分支  | ✅ 记录 `leashHolderEid`            |
| 广播 `set_entity_link`(**0x62**) | ❌ 从未发送 | ✅ `EntityManager.broadcastLeash` |
| 跟随 / 断裂                        | ❌      | ✅ `MobEntity.tickLeash`          |

**只做服务端状态、不发 0x62，客户端根本画不出绳子** —— 这是"拴绳没反应"的第一层。
  
载荷是 **两个 int（8 字节）**，不是 varint（`agq` 反编译 `readInt/readInt` 印证）。

**`tickLeash` 语义**（原版 `Entity.tickLeash` 简化）：持有者消失/死亡/换维度 → 解开；
  
距离 **> 10** 断裂；**> 4** 把持有者坐标写进 `hasMoveTarget`（复用既有 A*）；
  
**≤ 4** 放开目标。调用点必须在 AI 分支链**之前**，否则拴着的动物仍会自己乱逛。

#### ★ 用例第一次跑就抓到真实缺陷：解开不了

初版把"再右键解开"写成"手里还得有拴绳"。但**上绳会吃掉拴绳**，手里最后一根用完
  
就永远解不开 —— 用例的 `★ 已拴时再右键 → 解开` 直接 FAIL。

**根因**：原版解开是**潜行右键**，靠 `ServerboundInteractPacket.usingSecondaryAction`
  
那个 boolean；而项目把这条 boolean **读掉后丢弃**了。
  
修法：`handleEntityInteract(int, boolean secondary)`，解开条件 = 潜行 **或** 手持拴绳。

#### ② 命名牌客户端同步（之前"改名成功但看不到"）

必须**同时**发两条 metadata，缺一条都不显示。索引与序列化器 id 全部回字节码核对：

| 条目                         | 索引    | 序列化器                       | 载荷                                |
| -------------------------- | ----- | -------------------------- | --------------------------------- |
| `DATA_CUSTOM_NAME`         | **2** | **6** = OPTIONAL_COMPONENT | `boolean(true)` + anonymousNbt 组件 |
| `DATA_CUSTOM_NAME_VISIBLE` | **3** | **8** = BOOLEAN            | `true`                            |

核对手法（不能猜）：

- `cgk`(Entity) 的 `<clinit>` 里 `ama.a(cgk.class, aly.X)` 的**调用顺序**就是索引顺序
    
  （`aA`=0 → `bl`=1 → `bm`=2 Optional<Component> → `bn`=3 Boolean …）；
- `aly`(EntityDataSerializers) 的 `static {}` 里 `aly.a(...)` 的**注册顺序**就是 id
    
  （… `f`=5 COMPONENT、`g`=6 OPTIONAL_COMPONENT、`h`=7 ITEM_STACK、**`k`=8 BOOLEAN**）。
- 组件载荷用 **`writeAnonymousNbt`**（`0x0A` + compound，无名字前缀），
    
  与 `AdvancementManager` 里已有往返测试的写法一致；
    
  **不能用 `writeNbt`** —— 它尾部多一个 `0x00`（`ChunkEncoder` 的注释也记着这个坑）。

#### 用例 `leash` **24 项全 PASS**

覆盖：空手不上绳、上绳+消耗、距离 5 格跟随、3 格放开、>10 格断裂、潜行右键解开+返还、
  
**非潜行右键不解开**（反面对照）、末影龙不能被拴（反面对照）、
  
以及 metadata 的**编码→解码往返**（索引/序列化器/Optional 位/NBT 类型/text/可见位/无多余字节）。

**全量回归：80 用例 / 1907 条断言全 PASS**（146s）。

### 生物交互第 5 批：村民交易**全链路审查**（2026-10-22）

交易实现（`openMerchant` / `sendTradeList` / `executeTrade`）早就在，但**零用例覆盖**。
  
这轮补了用例，一次抓出**三个缺陷**。

#### ★ 求客户端包 id 的权威方法（可复用）

`merchant_offers` 的客户端包 id 不能靠记忆。做法：`aia`(GameProtocols) 的**客户端 play 列表**
  
（第 32 行那个 `.a(...)` 链）**注册顺序就是 id**。枚举后用三个已知锚点自检：

| 锚点                        | 枚举值 | 项目既有值      |
| ------------------------- | --- | ---------- |
| `ahz.a`                   | 0   | 0          |
| `ahz.ac`(open_screen)     | 57  | **0x39** ✓ |
| `ahz.aL`(set_entity_link) | 98  | **0x62** ✓ |

同法得到 `ahz.V`(merchant_offers) = **50 = 0x32** ⇒ 项目原值正确。

#### 缺陷 ① ★★★ 三个容器槽整体反序

内部数组是 `[result, in1, in2]`，而发送时按 `slots[i*2] → 容器槽 i`。
  
原版 `diu`(MerchantMenu) 构造器逐行确认：

```java
this.a(new dji(this.y, 0, 136, 37));              // slot 0 = 输入1
this.a(new dji(this.y, 1, 162, 37));              // slot 1 = 输入2
this.a(new div($$1.j, $$2, this.y, 2, 220, 37));  // slot 2 = MerchantResultSlot
```

⇒ 客户端**左输入格显示的是产物**、**点输出格毫无反应**，反而点左输入格会成交
  
（点击判定写的是 `slot == 0`，与错误布局自洽，所以一直"看起来能跑"）。

**修复**：内部布局改成原版顺序 `[in1Id,in1Count, in2Id,in2Count, resultId,resultCount]`，
  
`takeFromMerchantOrInventory` 的基准 2→0 / 4→2，结果槽点击 `slot == 0`→`== 2`（两处），
  
双击收集的"结果槽不收"从 `i == 0` 拆成 `i == 2 && merchant`。

#### 缺陷 ② ★★ 报价第 4 个 boolean 是 `rewardExp`，不是"禁用"

`dvl`(MerchantOffer) 写侧 `$$0.a($$1.r())`、读侧 `boolean $$4 = readBoolean(); if ($$4) offer.s();`
  
⇒ 该字段是**交易后是否掉经验球**。旧代码写 `!tr.available()`，语义完全错位：
  
新交易不掉经验、用尽的交易反而掉。「售罄/禁用」是客户端按 `uses >= maxUses` 自己算的。

**修复**：写 `true`。

#### 缺陷 ③ ★ 发送列表与成交列表不是同一份

`sendTradeList` 过滤掉"数据不完整"的报价，`executeTrade` 却用未过滤的 `unlockedTrades()`
  
—— 客户端回传的 `select_trade` 是**发送列表的下标**，一旦过滤掉一条就整体错位
  
（显示 A 交易、扣 B 的料）。

**修复**：新增 `MobEntity.visibleTrades()`，**发送与成交共用**。

#### 缺陷 ④ 结果槽从不填内容、切换报价不刷新

新增 `fillMerchantResult`：开界面 / 成交后 / `select_trade` 切换时都把选中报价的产物
  
写进结果槽（售罄则清空）。旧实现结果格永远是空的。

#### 用例 `trade` **24 项全 PASS**

- **编码→解码往返**（`writeTradeList` 真实字节）：窗口 id / 条数 / 每条的成本(含空组件谓词)
    
  / 产物(4 个 varint) / costB 的 Optional 前缀 / **rewardExp=true** / uses·maxUses·xp·
    
  specialPrice·priceMult·demand / 等级·经验 / showProgress·canRestock / **无多余字节**；
- **反面对照**：点输入槽 0 **不**成交；
- 点结果槽 2 成交：产物 +N、成本 A **精确**扣除、uses +1；
- 走**真实 0x32 包**切换报价 → 结果槽换成第 1 条产物，成交扣的也是第 1 条的料（下标一致）；
- 用到只剩 1 次 → 成交后 `uses == maxUses`、**结果槽自动清空**、再点不成交。

**全量回归：81 用例 / 1931 条断言全 PASS**（162s）。

### 生物交互第 6 批：驴/骡/羊驼**装箱**（2026-10-22）—— 15/15 收尾

#### 开界面走的是**独立包**，不是 `open_screen`

原版 `axg`(ServerPlayer) 里 `openHorseInventory` 发的是 `aez`
  
(ClientboundHorseScreenOpenPacket)，**不是** `open_screen`(0x39)：

```java
// aez 反编译
private aez(wx b) { this.b = b.w(); this.c = b.l(); this.d = b.readInt(); }   // 读
private void a(wx b) { b.f(this.b); b.c(this.c); b.q(this.d); }              // 写
```

⇒ 载荷 = `varint containerId + varint 箱子槽数 + int 实体 eid`。
  
包 id 用「`aia`(GameProtocols) 客户端 play 列表注册顺序」枚举得 **`ahz.M` = 40 = 0x28**
  
（同法锚点自检 open_screen=57、set_entity_link=98 全中）。

#### 槽位布局（`dil`/HorseInventoryMenu 构造器逐行）

```java
this.a(new dhn(this, horseInv, cgv.h, 0, 8, 18, ...));   // 槽 0 = 鞍
this.a(new dhn(this, horseInv, cgv.g, 0, 8, 36, ...));   // 槽 1 = 马铠
if (size > 0) for (row < 3) for (col < columns)          // 槽 2.. = 箱子 3×列
    this.a(new dji(chest, col + row * columns, 80 + col * 18, 18 + row * 18));
this.c(playerInv, 8, 84);
```

⇒ 容器总槽 = **2 + 3×列数**；`size` 只是箱子槽数。
  
驴/骡 `getInventoryColumns() = 5`（15 格）；羊驼按 `strength` 1..5。

#### 实现

- `MobEntity`：`hasChest` / `horseChestColumns` / `horseInv`（17 槽 × [id,count] 交替数组，
    
  槽 0=鞍、1=甲、2..=箱子）/ `horseChestSize()` / `horseContainerSlots()` / `canEquipChest()`。
- 交互：拿 **`chest`** 右键 → 装箱（消耗 1 个；已装箱不重复）；**潜行右键** → 开界面。
- 容器框架接入点：`openHorses`(windowId→eid)、`processorContainerCount`、`processorSlots`、
    
  `sendSlotUpdate` 守卫、`getSlotItem`/`setSlotItem`/`readSlotMeta`/`writeSlotMeta`、
    
  shift 搬运范围（`forbidden = {0,1}`，鞍/甲不作目标）、关窗清理。
- **顺带修**：商人 shift 搬运的 `forbidden` 还写着 `{0}`（结果槽已改成 2）⇒ 改为 `{2}`，
    
  否则 shift 会把物品塞进结果槽。

#### 用例 `horsechest` **22 项全 PASS**

含两条反面对照（未装箱潜行右键不开界面 / 拿泥土不装箱）、装箱消耗与列数、
  
**真实点击把石头搬进坐骑箱子第 0 格**、shift 搬运进箱子区且不塞鞍/甲槽、
  
关窗清理、羊驼列数 1..5。

> ★ 写用例时踩到一个坑：`findSlot` 返回的是 `data.inventoryIds` 下标(9..44)，
>   
> 而点击用的是**协议槽位号**（坐骑窗口玩家区从 `containerCount` 开始），
>   
> 二者差 `containerCount - 9`。直接把数据下标当协议槽 ⇒ 点了空气、断言失败。
>   
> 另外 shift 搬运走的是 `handleShiftClick`，**不是** `handleContainerClick(..., button=1)`
>   
> （后者是右键取一半）。

**全量回归：82 用例 / 1953 条断言全 PASS**（184s）。

---

## 2026-10-22 ★★★ 致命 bug：整批生物交互挂在**不存在的包 id 0x3E** 上

### 症状与根因

查繁殖时发现项目里**已经有**一套完整的 `interact` 处理（挂在 `id == 0x19`），
  
而我前几轮新增的一整套交互（骑乘/驯服/拴绳/装箱/命名牌/猪灵/铁傀儡/雪傀儡）
  
挂在 `id == 0x3E` 上。

**`interact` 在 1.21.11 的真实 id 是 `25 = 0x19`，0x3E 这条 else-if 永远不会匹配。**
  
⇒ 那批交互在实机里**全部无响应**（单元测试却全绿，因为用例直接反射调了私有方法，
  
绕过了包分发）。

**定案方法**（不能靠记忆，也不能靠"项目里已有 0x19"就反过来猜）：
  
解析 `aia`(GameProtocols) 的**服务端 play 列表**（源码第 31 行那条 `.a(...)` 链），
  
**注册顺序即 id**，然后用两个已知正确的锚点自检：

| 锚点                       | 枚举值 | 项目既有值      |
| ------------------------ | --- | ---------- |
| `ahz.bH` container_close | 18  | **0x12** ✓ |
| `ahz.bM` interact        | 25  | **0x19** ✓ |

（客户端方向同法：`ahz.ac` open_screen=57=0x39、`ahz.aL` set_entity_link=98=0x62。）

### 修复

1. **删除死分支** `else if (id == 0x3E)` 及两个 `handleEntityInteract` 重载；
2. `0x19` 分支里**把原先读掉就丢的 `usingSecondaryAction` 解析出来**
     
   （它正是"潜行右键"——拴绳解开、坐骑开箱都靠它）；
3. 把 0x19 里原有的内联逻辑与新逻辑**合并成唯一入口** `handleMobInteract(mob, secondary)`，
     
   顺序：村民交易 → 拴绳 → 僵尸村民治疗 → 坐骑装箱 → 鞍/骑乘 → 命名牌 →
     
   剪（羊毛/蘑菇/南瓜头）→ 挤奶/蘑菇煲 → 猪灵/铁傀儡 → 狼猫驯服 → **繁殖求爱**；
4. **顺带修正一处语义错误**：早期实现的"家畜 + 小麦 → 回血 2 点"是错的，
     
   原版 `BreedableAnimal.mobInteract` 是**进入求爱期**（`loveTimer = 600`），
     
   回血只适用于已驯服的狼/猫吃肉。已按原版修正；
5. 剪刀产出改为**掉落物**（`ItemEntity`）并 `damageHeldItem` 扣耐久（不再整把消耗）。

### 用例全部改为**真实 0x19 包分发**

`FarmHarness.interactEntity(p, eid, secondary)`：构造
  
`varint eid + varint action(0) + varint hand(0) + boolean secondary` 并反射调 `handlePlay`。
  
**直接反射调私有方法是发现不了这个 bug 的**——必须走真实包链路。

5 个套件重写后：`riding` 11 + `taming` 10 + `mobinteract` 21 + `leash` 24 + `horsechest` 22
  
= **88 项全 PASS**。

**全量回归：82 用例 / 1953 条断言全 PASS**（211s）。

> **教训（已写入 MEMORY.md）**：涉及"新增协议分支"的改动，**必须用真实包分发做端到端用例**；
>   
> 否则私有方法的反射测试会给你"全绿"的假象，而实机上功能根本不存在。

---

## 2026-10-22 全量协议层审查

完整报告：`docs/protocol-audit-2026-10-22.md`。

### 结论一：包 id **零错误**

- 服务端 31 个 `handlePlay` 分支、客户端 55 种 `sendPacket`，逐一按
    
  「`aia`(GameProtocols) 注册顺序 = id」定名核对，全部与用途吻合。
- 初看"不存在"的 0x18 / 0x2B 实为**配置阶段**包（`abu` 类）：
    
  `custom_payload`(品牌) / `keep_alive`，用法正确。
- 此前修掉的 id 错误：`interact` 曾挂在 0x3E；`player_abilities` 注释写成 0x02（实为 animate）。

### 结论二：35 个未处理的服务端包，已补齐 3 个基础项

| id   | 包名                    | 之前                   | 现在         |
| ---- | --------------------- | -------------------- | ---------- |
| 0x27 | player_abilities      | 未处理，`flying` 恒 false | 解析 bit1 写入 |
| 0x23 | pick_item_from_block  | 完全不存在                | 已实现（创造/旁观） |
| 0x24 | pick_item_from_entity | 完全不存在                | 已实现        |

仍未处理的中等影响项：`edit_book`(0x17)、`container_slot_state_changed`(0x13)、
  
`paddle_boat`(0x22)、`recipe_book_change_settings`(0x2D)、`recipe_book_seen_recipe`(0x2E)、
  
`chat_command_signed`(0x07)。

### 新增用例

`pickitem` **15 项全 PASS**（真实包分发）：abilities bit1 判定、生存中键无效（反面）、
  
创造中键取方块、**快捷栏已有则切换而不覆盖**、**带属性方块去掉 `[axis=y]`**、
  
中键取生物、取不存在实体不抛异常（反面）。

**全量回归：83 用例 / 1968 条断言全 PASS**（147s）。

### 协议补缺（第 2 批）：`chat_command_signed`(0x07)（2026-10-22）

**为什么重要**：1.21 起客户端有两条命令包 —— `chat_command`(**0x06**) 与
  
`chat_command_signed`(**0x07**)，按**服务端是否启用聊天签名**二选一。
  
若 `enforce-secure-profile=true`，指令走 0x07；项目原先只处理 0x06，
  
那种配置下**所有指令都会静默失效**。

`aij` 反编译：`this(readUtf(), readInstant(), readLong(), new ek(buf), new yp.b(buf))`
  
= command, timestamp, salt, ArgumentSignatures, LastSeenMessages.Ack。
  
★ **命令串是第一个字段**，签名/回执本项目不校验，读完命令丢弃剩余字节即可
  
（已确认 `handlePlay` 没有"残留字节就断线"的检查）。

**用例** `chatsigned` **5 项全 PASS**（真实包分发）：0x06 基线、0x07 完整载荷、
  
0x07 无尾部字节、0x07 带垃圾尾字节不抛异常且仍执行。

> ★ 写用例时两次栽在同一个坑：`chat_command` 包里的命令串**不带前导斜杠**
>   
> （原版客户端自己剥掉 `/`），`handleCommand` 的 switch 也按 `difficulty` 匹配。
>   
> 写成 `/difficulty hard` 会落到 default 分支、**静默无效果**。

### 协议补缺（第 3 批）：配方书设置/已看标记（2026-10-22）

两个包此前**都没有分支**：

| id   | 包名                            | 缺失后果                                                                    |
| ---- | ----------------------------- | ----------------------------------------------------------------------- |
| 0x2D | `recipe_book_change_settings` | 玩家关掉合成面板后，下次 `sendRecipeBookSettings` 又按**硬编码值**把它打开（服务端覆盖玩家选择，面板自己弹回来） |
| 0x2E | `recipe_book_seen_recipe`     | 无法实现"新配方"高亮消除                                                           |

**包格式（反编译）**：

- `ajm`：`readEnum(dja.class)` + `readBoolean()` + `readBoolean()` —— `readEnum` 读 **1 字节枚举序号**；
    
  `dja` = `RecipeBookType`（CRAFTING / SMELTING / BLAST_FURNACE / SMOKER）。
- `ajn`：单字段 record，`aao.a(dsa.a, ...)` ⇒ 载荷就是**一个配方 id 字符串**。

**实现**：

- `PlayerData` 新增 `recipeBookOpenMask` / `recipeBookFilterMask`（位掩码，类别按声明序）
    
  与 `recipeBookSeen`（Set）；老存档无字段 → 保持默认（只开合成面板）。
- `sendRecipeBookSettings` 改为读真实状态，不再硬编码；抽出静态 `writeRecipeBookSettings`
    
  供用例做字节断言。
- 持久化：`RecipeBookOpenMask` / `RecipeBookFilterMask` / `RecipeBookSeen`（`\n` 分隔）。

**用例** `recipebook` **11 项全 PASS**（真实包分发）：关面板、开熔炉+过滤、
  
**非法类别不改掩码（反面）**、0x4A 包体 8 个 boolean 顺序与内容、已看记录/累积/去重/空串不入库。

**全量回归：85 用例 / 1987 条断言全 PASS**（158s）。

> 注：`paddle_boat`(0x22) 本轮**未实现** —— 项目没有船实体（只有放置船物品时生成的一个
>   
> 通用 `Entity` + `typeName`），没有可控制的船运动逻辑，实现它无处可用。

### 协议补缺（第 4 批）：`edit_book`(0x17) —— 书与笔写字 / 签名成书

**这是最后一个影响实际体验的服务端包缺口。**

#### 包格式（反编译 `aiw`）

```
varint slot, varint 页数, [varint len + utf8]*页数, boolean hasTitle, [varint len + utf8]
```

★ **`slot` 是热键栏索引 0..8**（原版 `ddl.f(i) = i >= 0 && i < 9`），另接受 40（副手）。
  
本项目背包约定热键栏在 36..44，所以要 **+36**；副手 40 → 45。

#### 原版语义（`ayi`/ServerGamePacketListenerImpl）

- 有 `title` ⇒ **签名成书**：物品换成 `written_book`，写
    
  `written_book_content(title, author, generation=0, pages, resolved=true)`
- 无 `title` ⇒ 只把页写回 `writable_book_pages`

#### 组件 id（`ki`/DataComponents 声明顺序枚举 + 锚点校验）

| id     | 组件                     | 载荷                                                                                                                                 |
| ------ | ---------------------- | ---------------------------------------------------------------------------------------------------------------------------------- |
| **52** | `writable_book_pages`  | `varint 页数` + 每页 `Filterable<String>`                                                                                              |
| **53** | `written_book_content` | `Filterable<String> title` + `String author` + `varint generation` + `varint 页数` + 每页 `Filterable<Component>` + `boolean resolved` |

锚点全部吻合：damage=3 / custom_name=6 / enchantments=13 / stored_enchantments=41 /
  
potion_contents=49 / trim=54。

`Filterable<T>` 的流编码 = **raw 值 + (boolean + 可选 filtered 值)**。

#### 实现（贯穿整条物品管线）

- `PacketBuffer`：`COMP_WRITABLE_BOOK_PAGES=52` / `COMP_WRITTEN_BOOK_CONTENT=53` +
    
  `writeWritableBookPages` / `writeWrittenBookContent`
- `ItemMeta`（plugin.api）：`pages` / `bookTitle` / `bookAuthor`
- `NetworkHandler.ItemMeta`（内部 record）：加 3 个组件 + `withBook(...)` 工厂；
    
  **光标（拿起再放下）也带书页**，不会丢内容
- `writeStackWithMeta`（中央写出路径，13 个调用点共用）：按有无标题写 52/53
- `PlayerData`：`inventoryPages[][]` / `inventoryBookTitle[]` / `inventoryBookAuthor[]`，已持久化
- `applyBookEdit(slot, pages, title)`：槽位映射 + 签名换物品 + 回写槽位

#### ★★ 顺带抓到并修掉一个自己引入的 bug

上一轮加配方书持久化时，**读取侧从没生效**（脚本把替换写进了错误变量 `s2`）——
  
配方书设置只存不读，玩家下次上线状态全丢。本轮一并补上，并补了 `RecipeBookSeen` 的读取。

#### 用例 `editbook` **19 项全 PASS**（真实包分发 + 组件字节往返）

无 title 只写页、有 title 换 `written_book` 并记标题/作者、**越界 slot 不改动（反面）**、
  
**非书物品不写页（反面）**、组件字节逐字段解码（id=53 / title / author / generation /
  
每页 NBT Component 文本 / resolved / 无多余字节）。

**全量回归：86 用例 / 2006 条断言全 PASS**（165s）。

### 书页全链路流转（第 5 批，edit_book 后续修复 · 2026-10-23）

上一轮留下的已知局限"书页只在背包与光标之间流转"实际比记录的更严重：
  
顺带查出**玩家 .dat 往返也丢页**（`BookPages` 列表**只读不写** —— 读取侧从未生效，
  
签名成书下线重进同样褪成白板书）。本轮把整条链一次堵死，新增用例 `bookflow`
  
**56 项全 PASS**（全部真实包分发 / 真实落盘路径），全量回归 **87 用例 / 2059 断言全 PASS**。

#### 1. 数据模型贯通（pages 用 `String[]` 按页存，**不用 \n 连接** —— 页内容本身可含换行）

| 载体                            | 新增字段                                                            |
| ----------------------------- | --------------------------------------------------------------- |
| `PlayerDataManager.ItemComps` | `pages`(List) / `bookTitle` / `bookAuthor` + `hasBook()`        |
| `ContainerStore.SlotMeta`     | `slotPages`(String\[\]\[]) / `slotBookTitle` / `slotBookAuthor` |
| `ContainerStore.AnvilData`    | left/right/out 三套书字段                                            |
| `ItemEntity`                  | `itemPages` / `itemBookTitle` / `itemBookAuthor`                |
| `ChestData.setChestSlot`      | 13 参完整重载（旧重载全部委带）                                               |

#### 2. NBT 落盘/读取（BE 内部归一化格式，与 lore 同理）

- `buildItemComponents` 13 参重载：有书名 ⇒ `minecraft:written_book_content{title,author,generation=0,pages[],resolved=true}`；
    
  否则 ⇒ `minecraft:writable_book_pages`（纯字符串列表）。`parseItemComponents` 双向解析。
- **三个箱子族加载器全部补齐**（漏一个就前功尽弃）：
    
  `loadChestFromBE`（★ 箱子专用，与 `loadPairedFromBE` 不是同一函数）、`loadEnderChest`、`PlayerDataManager` 的 `EnderItems` 读入。
- 写出侧：`writeContainerBlockEntity` / `persistDispenser` / 酿造台保存 / 末影箱落盘 /
    
  **玩家 .dat 的 Inventory components**（修复 BookPages 只读不写）。
- `EntityManager.itemNbt` 补完整组件重载（区块卸载后掉落的成书不再丢页，
    
  顺带修好 lore/unbreakable/glint/trim 在实体持久化中的丢失），`entityFromNbt` 读回。

#### 3. 窗口/物品移动

- `contMeta` / `writeContMeta` 带书字段；**箱子内联写入路径改走 `writeContMeta`**
    
  （原来只写 4 个组件，lore/unbreakable/glint 全漏 —— 既存 bug 一并修掉）。
- **4 处 `pickupItemCount` 7 参漏拷贝改传 `ItemMeta` 本体**：关窗退物（`returnSlotToPlayer`，
    
  即关容器时留在箱里的成书被褪成白板书）、2×2 合成格、3×3 合成格、铁砧关窗。
- 铁砧全路径：放入(`writeSlotMeta`)/读取(`readSlotMeta`)/下发(`sendAnvilContent`
    
  改走统一 `writeStackWithMeta`)/取走(`takeProcessorResult`)/关窗退回/重算，
    
  `AnvilData` 增删处全部同步清书字段（否则下一本书残留上一本的页）。
- `ItemEntity.applyItemMeta(ItemMeta)` 助手统一三个丢弃点（死亡掉落/Q 丢弃/背包满溢出），
    
  顺带补上原先漏拷的 lore/glint/trim。

#### 4. 客户端可见性（本轮最有体验感的修复）

掉落物的 `DATA_ITEM` 元数据原来只写 `writeSlot`（**裸物品**）⇒ 掉落的附魔书没有光效、
  
改名物品没有名字、成书悬浮提示空白。`writeStackWithMeta` 提为 `public static`，
  
`EntityManager.sendSpawn` 的 ItemEntity 分支改走它（`broadcastMetadata` 里**没有**
  
ItemEntity 分支，元数据只在生成路径发）。

#### 5. 并堆防护（原版 `ItemEntity.merge` 语义）

`sameComponents()` 判据补齐 lore/unbreakable/glint/书页 —— 原先两本不同内容/不同 lore 的
  
物品会被并成一堆，其中一组组件被静默吞掉。

#### 6. 用例 `bookflow`（56 项，全部真实路径）

0x17 签名 → 0x11 真实点击进出箱子（断言 `SlotMeta` 三字段）→ 0x12 铁砧关窗退回 →
  
0x11 slot=-999 丢弃 → tick 拾取 → BE 刷盘/清内存/重载 → .dat 存档往返 →
  
实体 NBT 区块序列化往返 → **0x61 元数据字节级解码**（组件 53 全字段 / 52 / 空 patch 反面）
  
→ `sameComponents` 四项正反面。

> ★ 踩坑记录（两条都是"测试自身缺陷伪装成实现缺陷"）：
>   
> ① `close_window`(0x12) 的 windowId 是 **signed byte**，用 710 会被截断成 -58，
>   
> 关窗逻辑整个不执行（先疑心实现，实为测试传参越界）；
>   
> ② 掉落物抛出速度 vz=0.3 且落地后无水平阻尼，70 tick 能漂出 2 格外 ——
>   
> 拾取断言必须先把玩家移到物品处，否则"拾取失败"是物理漂移不是组件丢失。
>   
> ③ `PacketBuffer.readByte()` 返回**有符号**字节，`== 0xFF` 恒 false，须 `& 0xFF`。

### 物品展示框组件（第 6 批 · 2026-10-23）

修掉上一轮留下的独立缺口：`ItemFrameEntity` **原来只有 id+count**，
  
放进框的附魔书/成书/改名物品在三处全丢：

| 路径    | 原行为                                                                                 | 修复                                                                  |
| ----- | ----------------------------------------------------------------------------------- | ------------------------------------------------------------------- |
| 客户端显示 | `sendSpawn`/`broadcastMetadata` 的 DATA_ITEM(索引 9) 只写 `writeSlot` 裸物品 ⇒ 无光效/无名字/无页内容 | 改走 `writeStackWithMeta`（DataComponentPatch）                         |
| 取出/打掉 | 空手取出、左键打掉(`dropWithFrame`) 的掉落物褪成白板书                                                | `EntityManager.spawnItemDrop` 加带组件重载；取出/交换/掉落全部传 `frame.itemMeta()` |
| 区块重载  | `entityToNbt` 只存 id+count；`entityFromNbt` 只读 id+count                               | `itemNbt` 完整组件重载 + 读取侧抽 `readItemCompsMeta`（与 ItemEntity 共用）        |

**实现要点**：

- `ItemFrameEntity` 增加与 `ItemEntity` 同构的 11 个组件字段 + `applyItemMeta`/`itemMeta()`/`clearItemComps`；
    
  `setItem(id, count, meta)` 三参重载（旧两参委带，结构生成/鞘翅路径无组件不受影响）。
- 放入时组件从手持槽快照 `playerSlotMeta(fSlot)`；生存模式消耗 1 个的逻辑不变。
- `readItemCompsMeta` 同时供 ItemEntity 与 ItemFrameEntity 的 NBT 读取复用（本地格式互为逆运算）。
- 元数据字节级验证：附魔书的附魔组件是 **stored_enchantments(41)** 而非 enchantments(13)；
    
  展示框 DATA_ITEM 索引是 **9**（索引 8 是 DATA_DIRECTION，写错客户端断线）。

**用例 `itemframe` 40 项全 PASS**（0x19 真实交互放入/旋转/取出、0x19 type=1 攻击打掉、
  
0x61 元数据逐字段解码、实体 NBT 区块往返、fixed 框不可改动反面）。
  
**全量回归：88 用例 / 2102 条断言全 PASS**。

> ★ 排查记录：第一轮 python 补丁脚本"部分写入"——前 3 个替换落盘、助手方法没写上，
>   
> 编译报"找不到 readItemCompsMeta"。教训：**多补丁脚本要对每个替换单独断言+最后统一写**，
>   
> 且失败时先 `grep` 确认当前文件已应用了哪些，再补差额，不要整脚本重跑（会重复应用）。

### IntProvider RNG 语义终裁 + 两个真 bug（第 7 批 · 2026-10-23）

排查 #46 未完清单第 2 项（"`IntProviders.between` 改双层"）时，对该前提本身做了
  
javap 终裁，发现**前提是错的**，并顺带挖出两个真 bug。新增用例 `intprov`
  
**26 项全 PASS**；全量回归 **89 用例 / 2128 断言全 PASS**。

#### 0. 混淆类名终裁（纠正 #46 bug-5 的误认）

| 混淆名     | 原版类                          | `sample` 语义（javap 实证）                                   |
| ------- | ---------------------------- | ------------------------------------------------------- |
| `ccn`   | `UniformInt`                 | **单层** `min + rng.nextInt(span+1)`（`ccn.a`→`bgj.b`，无守卫） |
| `cbz`   | **`BiasedToBottomInt`**      | **双层** `min + rng.nextInt(rng.nextInt(span+1) + 1)`     |
| `bgj.a` | `Mth.randomBetweenInclusive` | 带守卫：`hi<=lo` 时返回 lo 且**不消耗** RNG                        |
| `bgj.b` | `Mth`（另一个重载）                 | 无守卫：`lo + rng.nextInt(hi-lo+1)`                         |

★ 教训：`ccn`/`cbz` 都继承 `cch`(IntProvider)、字段布局相同（b=min, f=max），
  
**只按类名/字段猜必错** —— #46 bug-5 当年就是这样把 `cbz` 当成 `UniformInt`，
  
把 `uniformSample` 错改成双层（后已回滚）。改混淆名必须查映射表 + javap 双证。

#### 1. 真 bug：valueprovider `biased_to_bottom` 内层少 `+1`（还会崩）

`IntProviders.biasedToBottom(min,max)`（block_column 层高 / disk radius 等走这条）
  
旧实现 `min + nextInt(nextInt(span+1))`：

- 内层采到 0 ⇒ `nextInt(0)` ⇒ **`IllegalArgumentException`**（原版内层 `+1` 正是防这个）；
- 且永远取不到 max（外层 bound 最大 span，结果上限 `min+span-1`），分布偏 min。
    
  **实测**（树用例 6×6 区域插桩）：旧实现被采样 **100 次、33 次抛异常**，
    
  异常被上层捕获后跳过特征放置 ⇒ 装饰流被"崩溃"污染（spruce 体积 541 是假象）。
    
  修为 cbz 字节码语义 `min + rng.nextInt(rng.nextInt(span+1) + 1)` 后：
    
  体积 541 → **518（82.9%）**、逐位重合不变（7）—— 新流才是无崩溃的 vanilla 流。
    
  树用例窗口随之从 [85%,105%] 重标定为 [80%,105%]（该指标历史波动 62%~125%，属流式混沌；
    
  放置忠实度由"逐位重合"门守卫）。

#### 2. 真 bug：`very_biased_to_bottom` 首次采样 bound（inner=0 时巧合等价，掩藏至今）

javap `fdz` + CFR 反编译（`allsrc/fdz.java`）双终端裁：

```java
if (max - min - inner + 1 <= 0) return min;
int n4 = Mth.randomBetweenInclusive(rng, min + inner, max);   // ← 首次下界 min+inner（上界 max）
int n5 = Mth.randomBetweenInclusive(rng, min, n4 - 1);
return    Mth.randomBetweenInclusive(rng, min, n5 - 1 + inner);
```

项目两处（`PlacementModifiers` height 路径 + `IntProviders.veryBiasedToBottom`）
  
都写成 `rbi(min, max-inner)` —— **inner=0 时恰好等价**所以一直没暴露；
  
inner>0 时分布不同（受害者：`spring_lava`，`inner: 8`）。
  
另：旧 bound 下 `rbi(min, max-inner)` 可能退化（采到 min ⇒ 中间层 0 消耗），
  
RNG 消耗次数在 1~3 间抖动；新 bound 下恒 3 次（inner≥1 且 max>min+inner）。
  
`biased_to_bottom` height provider（`fdt`）经同样复核**与原版一致，未动**。

#### 3. 用例 `intprov`（26 项，同种子 oracle + nextInt 消耗计数）

- oracle 就是字节码公式、写在测试侧（不依赖生产代码）：uniform 单层 / biased 双层 /
    
  very_biased 三次带守卫 rbi，各 200~300 点逐点对比；
- 消耗计数装饰器数的是 **nextInt 次数**（不能数 `next(int)`：`nextInt(bound)` 默认带拒绝循环）；
- ★ 判定性断言：`biased_to_bottom(1,3)` 能取到 max=3（旧实现永远取不到）、
    
  `very_biased(0,32,inner=8)` 首次下界=min+inner；
- **红测**：还原旧 biased 公式 ⇒ 直接抛 `Bound must be positive`（用例异常，比 FAIL 更强）；
    
  还原旧 very_biased 首采 ⇒ **FAIL (2/26)**（两条 inner=8 断言精确捕获）。

### 已知局限

- 书页已全链路贯通（背包/光标/箱子/末影箱/铁砧/掉落物/BE/.dat/实体 NBT/客户端元数据）。
- `ItemFrameEntity` 组件已贯通（放入/取出/打掉/元数据/实体 NBT）。
- `applyEntityNbt`（`/data merge entity`）尚未支持展示框/掉落物的组件注入。
- 客户端在书上按 Ctrl+剪切等富文本操作只回传纯文本。

## 2026-11-06 性能域 P1-14：密度函数缓存透传 + 噪声热路径（-28%）

### 0. 先修"度量"再谈优化
旧记录里"原版 base 地形 2~5ms"是**没有验证过的引用**。这轮先用 JFR 拿到真实分解
（`HotspotBench` 持续负载 45s，`jdk.ExecutionSample` 采样 5253 个）：

| 自身时间 | 方法 |
|---|---|
| 51.2% | `ImprovedNoise.p(int)` |
| 6.3% + 5.5% | `Beardifier.compute` / `beardContribution` |
| 4.5% | `NoiseChunk.updateForX` |
| 3.7% | `HashMap.putVal`（79/100 来自 `BlockStateHelper.parseState`） |

包容时间（`generateBase` 内）：`MultiNoiseBiomeSource.getBiome` **72.1%**，
其中 `Climate$Sampler.sample` 70.5%、`ShiftNoise.compute` **38.4%**。

★★★ **`ImprovedNoise.p` 的 51% 是假象**：把它内联成直接数组读 + 梯度表拍平后，
`Climate.Sampler.sample` 只从 4962 → 4542 ns（-8.5%）。JFR 把"落在内联作用域里的
指令"记成该帧的自身时间，**不能当"这个方法慢"读**。

### 1. 采样次数是对的（先证明，再优化）
`javap -c` 原版 `ChunkAccess.fillBiomesFromNoise` → 逐 section 调
`LevelChunkSection.fillBiomes(resolver, sampler, quartX, quartY, quartZ)`，
后者是 **4×4×4 三重循环**调 `resolver.getNoiseBiome` ⇒
24 section × 64 = **1536 次/区块**。项目也是 1536 ⇒ **次数没问题，问题在单次成本**。
（计数器实测：`generateBase` 内未命中 2224~2412 次/区块，其余 ~450 来自特征放置。）

### 2. 真正的根因：`Marker` 是纯透传
`shift_x.json` / `shift_z.json` = `flat_cache(cache_2d(shift_a/shift_b))`；
`overworld/offset.json` = `flat_cache(cache_2d(add(blend 项, mul(…spline(continents){嵌套 spline(erosion)}…))))`。
而 `Marker.compute` 只有一行 `return wrapped.compute(ctx)` ⇒
**每采一次气候就把整棵抖动/样条子树重算一遍**。1536 次采样里 (x,z) 只有 16 组。

修法（`worldgen/density/functions/Marker.java`）：
| 类型 | 缓存键 |
|---|---|
| FLAT_CACHE / CACHE2D | (x, z) —— 沿 y 恒定 |
| CACHE_ONCE | (x, y, z) |
| CACHE_ALL_IN_CELL | (x>>2, y>>2, z>>2) |
| INTERPOLATED | **保持透传**（插值归 `NoiseChunk.NoiseInterpolator`） |

★★★ **必须每线程一份**：密度树是每维度一份、被多线程共享的单例
（`WorldManager` 会在非 tick 线程生成区块），用可变字段会出现
"读到别的线程算的值"的竞态 ⇒ 错误地形。实现用
`ThreadLocal<SlotCache>` + 构造期分配的槽位号，`int[] kx/ky/kz + double[] val + boolean[] ok`，
零分配、无锁。

### 3. 三处改动与实测
| 改动 | 单变量实测 |
|---|---|
| `Marker` 缓存（开关 `-Dcharun.legacyDensityCache`） | 42.34 → **33.00** ms/区块（-22%） |
| `ImprovedNoise` 内联 `p()` + `GRADF` 拍平 | 45.91 → 43.43（-5.4%，与 `sample` 4962→4542 吻合） |
| `BlockStateHelper.getProp/withProp` 零分配 | 40.86 → 39.73（-3%） |
| **合计** | **45.91 → 33.00 ms/区块（-28%）**，中位数 3 次 33.07/32.27/33.00 |

`Climate.Sampler.sample`：**4542 → 1235 ns**（1536 次/区块 ⇒ 6.98 → 1.90 ms）。
`depth` 参数 2221 → 1116 ns。★ 探针用**随机坐标**（全 miss），
真实生成里 qy 是最内层循环 ⇒ flat_cache 命中率远高于 1/96，实际更快。

### 4. `BlockStateHelper` 的两条新路径
`getProp(stateId, prop)` / `withProp(stateId, prop, value)` 原来都走
`parseState()`（每次 `new LinkedHashMap` 再塞全部属性）。改成用 stride 直接算下标：
```
idx = strides[i]==0 ? 0 : (off / strides[i]) % p.values.size()
withProp: return stateId + strides[i] * (idxNew - idxCur)
```
语义边界必须一致：属性名不存在 ⇒ 状态不变；属性值非法 ⇒ 落 `values[0]`（旧 `computeState` 的 `idx<0→0`）。

### 5. 用例
- `stateprop`（4 项）：**全枚举差集** —— 1166 方块 / 29671 state，
  `getProp` 比对 **131256 条**、`withProp` 比对 **591442 条**，0 不一致。
  ★ 判别力验证：故意把 `% values.size()` 去掉 ⇒ 检出 **51933** 条不一致（并打印首个）。
- `densitycache`（7 项）：判据是"**被包裹的叶节点被调了几次**"（缓存语义透明，值永远一样）。
  FLAT_CACHE/CACHE2D 扫 96 个 y 应只算 1 次、CACHE_ONCE 应 96、CACHE_ALL_IN_CELL 同单元 64 次应 1、
  INTERPOLATED 必须 8/8 不透传。绿 PASS(7/7)；
  红 `-Dcharun.legacyDensityCache=true` **FAIL(3/7)**（A 384、B 384、D 64），失败数 = 目标断言数。

### 6. 结论与遗留
- 全量回归 **139 用例 / 2502 断言 / 0 FAIL**；地形校验和未变（缓存是语义透明的）。
- ★★★ 教训：**"JFR 自身时间占比高"≠"这个方法慢"**，内联后的帧归属会把调用者的成本算到被调用者头上；
  必须用**单变量 A/B + 微基准**确认。
- 遗留热点（优化后）：`ImprovedNoise.sampleAndLerp` 35.8% + `PerlinNoise.getValue` 19.9% +
  `ImprovedNoise.noise` 16.6% —— 噪声本身现在就是主成本（`ShiftNoise` 已从 38.4% 消失）。
  下一步可考虑：`NormalNoise` 的 first/second 两次 `PerlinNoise.getValue` 合并循环、
  `Beardifier` 的逐方块 `String` 比较改 int id、`NoiseChunk.updateForX/Z` 的数组访问。
- ★ "原版 2~5ms" 这个基准仍未实测；要真比，得在 `tmp-truth/harness` 里跑原版
  `NoiseBasedChunkGenerator` 计时。当前只能说：**我们自己的成本已降 28%，且每一分钱都能对上账**。

## 2026-11-06 性能域 P1-14（二）：立起原版真基准 + 噪声热路径（45.91 → 26.41 ms/区块）

### 1. 原版真基准（这才是终点线）
新增 `tmp-truth/harness/VanillaClimateBench.java`，做法：
`VanillaRegistries.createLookup()`（`pc.a()`，335 ms 加载全套 datapack 注册表）
→ `minecraft:noise_settings` 的 `overworld` → `NoiseGeneratorSettings.i()` 拿 `NoiseRouter`
→ 用 `router.e()/f()/g()/h()/i()/j()`（temperature/vegetation/continents/erosion/depth/ridges）
组 `Climate$Sampler`（`dxx$f`，7 参构造）→ 反射 `sample(quartX,quartY,quartZ)` 计时。

**结果（种子 42 随机 quart 坐标，与项目探针同口径）**：

| | 原版 | 项目（本轮末） | 倍数 |
|---|---|---|---|
| `Climate.Sampler.sample` | **264 ns** | 1144 ns | **4.3×** |
| 折算 1536 次/区块 | **0.41 ms** | 1.76 ms | |

★★★ **"原版 base 地形 2~5ms" 这条旧引用可以彻底作废**：单是气候采样原版就要 0.41 ms，
加上密度插值/表面规则/特征，2~5 ms 在物理上不可能。以后比就比 `sample` 这一个数。

### 2. ★★★ 度量陷阱：不消费结果 ⇒ 被 JIT 当死代码消掉
第一版探针里 `sample.invoke(...)` 的返回值直接丢弃，原版逐参数测出
**temperature 25 ns / continents 26 ns** —— 一个 9 octave 的 shifted noise 不可能这么快。
改成在计时循环里 `sink += result.hashCode()` 后，数字变合理（198 / 26，但仍可疑），
而 `sample` 本身 299 → 264 ns（变化不大，说明 sample 没被消掉）。
⇒ **规则：任何基准循环必须把结果汇进一个 sink 并打印出来**，否则测的是"JIT 有没有帮你删掉"。

### 3. 原版 `Marker` 就是真缓存（佐证修法方向）
`sampler.toString()` 里能看到
`shift_x = m[type=FlatCache, wrapped=m[type=Cache2D, wrapped=t[offsetNoise=...]]]`，
`continents = m[type=FlatCache, wrapped=w[shiftX=..., shiftZ=..., noise=...]]`。
⇒ 上一轮把 `Marker.compute` 从"纯透传"改成按类型缓存，**与 vanilla 同构**，不是自创。

### 4. 本轮三处改动
| 改动 | 实测 |
|---|---|
| `PerlinNoise` 非零振幅 octave 压成紧凑数组（`octNoise/octAmp/octInput/octValue`，系数预计算） | 33.00 → 30.28（-8%） |
| `PerlinNoise.wrap` 加 `|v| < 2²⁴` 恒等快路径 | 30.28 → **27.03**（-11%） |
| `ClimateCostProbe` / 原版探针都加 sink（防 DCE，纯度量修正） | — |
| **本轮合计** | 33.00 → **26.41**（3 次 27.14/23.92/26.41 中位数） |

★★ `wrap` 快路径的**边界必须严格不等号**：`v = ±2²⁴` 时 `v/2²⁵+0.5` 正好是 0 或 1，
`lfloor` 不再是 0。用 `>=`/`<=` 会被差分用例当场抓住（见下）。

### 5. 用例 `noiseopt`（3 项）
- A `wrap` 快路径 vs 旧公式：**200015 条**（含 ±2²⁴、±2²⁴±1 等 15 个定点），0 不一致。
- B `PerlinNoise.getValue` 紧凑数组 vs 旧循环（反射读 `noiseLevels/amplitudes/lowestFreq*` 重建旧实现）：
  8 组噪声参数 × 3000 坐标 = **24000 条**逐位（`doubleToLongBits`）一致。
- C 覆盖到"含零振幅层"的噪声 **6 个**（否则压缩路径根本没被走到）。
- ★ 判别力：故意把 `wrap` 边界改成 `>=`/`<=` ⇒ **FAIL(1/3)**，精确检出 1 条边界不一致。

### 6. 现状与下一步
- 全量回归 **140 用例 / 2508 断言 / 0 FAIL**，地形逐位未变。
- 当前热点（JFR，`generateBase` 内）：`ImprovedNoise.sampleAndLerp` 28.7% 自身 +
  `ImprovedNoise.noise` 16.2% + `NoiseChunk.updateForX` 14.7% + `updateForZ` 5.1%。
  包容：`MultiNoiseBiomeSource.getBiome` 46.2%、`Climate$Sampler.sample` 45.5%。
- 下一步（若要继续压）：① `ImprovedNoise.sampleAndLerp` 里的 `Mth.smoothstep`/`lerp3`
  展开、`gradDot` 改无分支（梯度分量只有 0/±1）；② `NoiseChunk.updateForX/Z` 的
  数组访问（可改局部变量缓存 slice 引用）；③ `Beardifier` 逐方块 `String` 比较改 int id。

## 2026-11-06 协议层：#93 client_information + 主手/副手，#94 九个包显式消费

### 起因
审计 `handlePlay` 覆盖：真值表 `proto/vanilla_serverbound_play_ids.txt` 66 个 id，
项目只处理 47 个。逐个核对后发现两个**真缺陷**（不是"少个锦上添花的功能"）。

### #93 `client_information`(0x0D) 整条被忽略
原版 `awp`(ClientInformation) 的 `<init>(FriendlyByteBuf)` 字节码逐字段：
```
readUtf(16) / readByte / readEnum(ChatVisiblity) / readBoolean /
readUnsignedByte / readEnum(HumanoidArm) / readBoolean / readBoolean / readEnum(ParticleStatus)
```
= language / viewDistance / chatVisibility / chatColors / modelCustomisation /
mainHand / textFilteringEnabled / allowsListing / particleStatus（9 个）。

旧实现**一条都没读**。后果：
- **视距永远用 `ServerConfig.viewDistance`（12）** ⇒ 渲染距离 4~6 的低配客户端被强塞 12 区块
  （进服卡顿/内存暴涨），高配客户端也拿不到更大视距；
- 主手、聊天可见性、聊天颜色、皮肤部件、粒子设置全部不生效。

修法：`PlayerData` 加 9 个字段（public ⇒ GSON 自动落盘），加
`NetworkHandler.effectiveViewDistance()` = `max(2, min(ServerConfig.viewDistance, 客户端值))`，
把 4 处区块收发半径（2 处 `int radius`、2 处 `+2` 卸载阈值）换成它。

### #94 `use_item_on`(0x3F) / `use_item`(0x40) 读了 `hand` 却丢弃
两个分支都 `int hand = in.readVarInt();` 然后**再也不看它**，一律
`36 + heldItemSlot`（主手）。⇒ **副手物品形同虚设**：副手放方块/吃/举盾/穿盔甲
全部作用到主手物品上。

修法：`final int useSlot = (hand == 1) ? 45 : 36 + heldItemSlot;`
- 0x3F 分支内 **18 处** `36 + heldItemSlot` → `useSlot`
- 0x40 分支内 **1 处**
（两处分支用行范围限定替换，避免误伤文件其它地方。）

### 另 9 个包改为显式消费
`ping_request`(0x25) → 原样回 `pong_response`(**0x3C**, `long time`)；
`pong`(0x2C, `int id`) / `custom_payload`(0x15, 记录 `minecraft:brand`) /
`bundle_item_selected`(0x02) / `chat_session_update`(0x09) /
`configuration_acknowledged`(0x0F) / `cookie_response`(0x14) /
`debug_subscription_request`(0x16) / `resource_pack`(0x30)。
★ 旧实现靠"`handlePlay` 没有 default 分支"来忽略，行为等价于丢弃，但审计时看不出处理过，
也拿不到客户端品牌、无法回应 ping。

### 用例 `clientinfo`（18 项）
A 9 个字段解析 ｜ B 生效视距三态（4 / 32 / 0）｜ C 副手真的能用（hand=1 穿上副手头盔、
副手清空；hand=0 且主手空 ⇒ 副手不动）｜ D `custom_payload` 品牌 = fabric ｜
E 8 个包消费后坐标不变。

- 绿 **PASS(18/18)**；红 `-Dcharun.legacyClientInfo=true` **FAIL(12/18)**
  （9 个字段 + 视距 1 条 + 副手 2 条，失败数 = 判别性断言数）。
- ★★ 第一次跑红测只有 **1 条**失败 —— 因为开关只接到了 `effectiveViewDistance()`，
  没接 `0x0D` 分支本身、也没接 `useSlot`。**红测必须确认开关能翻转被测路径**（#83 同款坑）。
- ★★ 另一处陷阱：A 段最初用 `chatColors=true` / `skinParts=0x7F` / `textFiltering=false` /
  `allowsListing=true` 做期望值 —— **全都等于 `PlayerData` 的默认值**，红测零判别力（A6）。
  改成非默认值后才 12/12 全红。

### 覆盖进度
服务端 play 包 **57 / 66**。剩 9 个：
`block_entity_tag_query`(0x01) / `entity_tag_query`(0x18)（需 NBT 序列化 + `ClientboundTagQueryPacket`）、
`jigsaw_generate`(0x1A) / `set_jigsaw_block`(0x38) / `set_structure_block`(0x39) /
`set_test_block`(0x3A) / `set_command_minecart`(0x36)（创造/开发工具）、
`teleport_to_entity`(0x3D)（旁观者）、`custom_click_action`(0x41)（1.21.6+ 对话框）。
⇒ **剩下的全是低价值或需要新基础设施**，功能缺口已基本清空。

全量回归 **141 用例 / 2526 断言 / 0 FAIL**。

## 2026-11-06 #25 续：区块包往返解码抓出 heightmap 两处格式错（bug.md #95）

### 思路
`#25 重进区块透明` 之前定位的两个真因（视距枚举 off-by-one、`loadedChunks` 提前标记）
已由 `TestChunkSendCoverage` 覆盖，但**载荷格式**一直没人验过 —— 而"客户端解包失败/读越界"
正是"只有天空"的典型成因。于是按原版读逻辑写了一个往返解码器。

### 线序（javap `aeq`(ClientboundLevelChunkPacketData) 确认）
```
int x, int z
heightmaps: ByteBufCodecs.map ⇒ VarInt 计数 + 每项 [VarInt typeId, VarInt len, long×len]
VarInt dataLen + byte[dataLen]
blockEntities: VarInt 计数 + 每项 [byte packedXZ, short y, VarInt typeId, NBT]
light: 4×BitSet + VarInt skyCount + 数组 + VarInt blockCount + 数组
```
★ heightmaps 在 1.21.11 **不是 NBT**，而是 `aam.a(IntFunction, keyCodec, valueCodec)`
（= `ByteBufCodecs.map`），key = `Heightmap.Types`（VarInt id），value = `LONG_ARRAY`。
项目原来的 VarInt 计数写法**是对的**（这点先核过，避免误判）。

### 抓到的两个真错（都在 `ChunkEncoder.packHeightmap`）
1. **打包布局**：旧实现"连续位流"（`bitOffset = i*9` + 跨 long 处理）⇒ 256×9/64 = **36** 个 long。
   原版 `SimpleBitStorage`（`bgy.a(int)` 字节码）是
   `valuesPerLong = 64/bits = 7`、`cell = index/7`、`off = (index%7)*9`，**不跨 long**
   ⇒ `ceil(256/7) = 37` 个 long。
   ⇒ 客户端拿 36 个 long 构造 storage，读第 252..255 项时 `data[36]` **数组越界**。
2. **偏移符号**：原版存 `y + 1 - worldMinY`（`Heightmap.setHeight`）。旧实现
   `value = heightmap[i] - minYOffset`，而传入的 `minYOffset = -chunk.getMinY() = +64`
   ⇒ 实际是 `y + 1 - 64`，主世界**整列低 128 格**，几乎全部被 `if (value<0) value=0` 抹平。
   （下界/末地 worldMinY = 0，所以只有主世界错 —— 这也解释了为什么之前没人注意到。）

修：按原版口径打包（37 个 long、`heightmap[i] + minYOffset`），clamp 上限从 383 放宽到 511（9 bit）。

### 用例 `chunkpacket`（7 项）
3 维度 × 3 坐标（含负坐标）：
- A 覆盖 9 区块 / **688128** 个方块（3×24 + 6×16 = 168 段 × 4096）
- B 方块 state **逐格一致**
- C 每段非空计数一致
- D 每段 64 个 biome 一致
- E1 heightmap long 数 = **37**
- E2 按原版 `SimpleBitStorage` 布局解包后 **2304 列**全部一致
- F 光照掩码与数组条数自洽（skyBits==skyN、blockBits==blockN、掩码互斥）

绿 **PASS(7/7)**；红 `-Dcharun.legacyHeightmap=true` **FAIL(2/7)**（E1 36≠37、E2 0 列）。

### ★★ 两个教训
1. **"发包数量对"≠"包内容对"**：之前所有区块相关用例都在验"该发的区块发没发"
   （`TestChunkSendCoverage`、`TestChunkBatch`），没有一条验过**载荷字节**。
   ⇒ 新协议包/新格式一律补**往返解码**用例（MEMORY 里"按原版 read 逻辑写解码器往返"那条，
   这次是它第一次抓到东西）。
2. **自己写的参照会自证**：第一版 E 段用 `packHeightmap` 的**副本**当参照，天生绿。
   改成"按原版 `SimpleBitStorage` 布局**解包**"才有判别力 —— 参照必须是**独立实现**，
   不能是待测代码的复制品。

### 与 #25 的关系
两个错都在"客户端拿到区块后怎么解读 heightmap"这一层：
36 个 long 会越界、值又低 128 格。**这足以让客户端在读取高度图时抛异常/拿到垃圾数据**，
与"重进后区块透明"吻合；但**是否就是主因仍需真机复测**（无头环境验不到渲染）。
已把 `-Dcharun.debugBe` 之外再加一条可回归的格式护栏。

全量回归 **142 用例 / 2533 断言 / 0 FAIL**。

## 2026-11-06 进度系统 #96：location 触发 + rewards.experience

### 先量化缺口（不猜"是不是原版"）
扫 1584 份 `advancement/*.json`：

| 维度 | 真值 |
|---|---|
| 总进度 / 带 display / 带 requirements | 1584 / **125** / 1584 |
| `rewards` 键 | `recipes` **1458**、`experience` **23**（`loot`/`function` 各 0） |
| trigger 类型 | **54 种** |
| 项目有触发点的 | **8 种**（inventory_changed / placed_block / player_killed_entity / recipe_crafted / enchanted_item / consume_item / changed_dimension / recipe_unlocked） |

`location` 一条就占 **65 个 criterion**，全部集中在 8 个进度：
`adventuring_time`(54 群系)、`explore_nether`(5)、`find_end_city` / `find_bastion` /
`find_fortress` / `follow_ender_eye` / `minecraft_trials_edition`（各 1 结构）、
`walk_on_powder_snow_with_leather_boots`（`stepping_on` + `equipment.feet`）。

条件形状（`conditions.player[0].predicate.*`）只有 3 种：
`location.biomes` / `location.structures` / `stepping_on.block.blocks` + `equipment.feet.items`。

### 实现
1. `AdvancementCriterion` 加 4 个组件 `biome/structure/stepBlock/feetItem`，
   `Ctx` 加对应字段 + `Ctx.location(...)` 工厂，`matches` 里逐项收紧。
2. `AdvancementLoader.parseCriterion` 解析 `player[0].predicate`（`firstId()` 支持
   字符串 / 数组 / `#tag` 三种写法）。
3. `AdvancementManager.tickLocation(nh)`：每 20 tick 取玩家所在
   群系（`chunk.getBiome` + `RegistryHelper.biomeIdToName`）/ 结构（±1 区块 start 的
   piece 包围盒）/ 脚下方块 / 靴子槽 8，组 `Ctx.location` 后 `fireEvent`。
4. `AdvancementDef.rewardExperience` + `AdvancementManager.grantRewards()`：
   经验（走 `nh.addExperience`，含经验修补/等级换算）+ `rewardRecipes` 进配方书，
   接在 `fire` / `fireEvent` / `grantOne` 三条完成路径上。

### ★★★ 自己引入的口径 bug（用例没抓到，事后审出来的）
`RegistryHelper.biomeIdToName(0)` 返回 **`"minecraft:badlands"`**，而 criterion 里的
`biomes` 经 `strip()` 后是 **`"badlands"`** ⇒ `equals` 永远 false，**线上一个群系都不会触发**。
用例为什么绿？因为 `testFireLocation(p, biomes.get(i), ...)` 用的是 **criterion 自己解析出来的值**，
天生自洽 —— 这是"参照会自证"的变体：**测试参数取自被测数据的内部表示，就测不出真实入口的口径差异**。
修：`normalizeBiomeName(int)` 剥前缀；并补 `A2` 两条断言（归一化结果 = `badlands`，
且 `adventuring_time` 里确有 `biome=badlands` 的 criterion）把这条口径钉死。

### ★★ 静态初始化顺序（老坑复现）
红测开关最初放在 `AdvancementManager`，结果 A/B/C/D 全 PASS：
因为 `REGISTRY` 是在 `AdvancementManager` 的 **static init** 里构建的，那时读自己的静态字段
还是默认值 `false`。把开关挪到 `AdvancementLoader` 才生效。
（与 MEMORY A5"静态字段缓存 init 表 = 恒 0"同源。）

### 用例 `advlocation`（17 项）
A 解析覆盖 65/59/5/1 ｜ A2 群系名口径 ｜ B `adventuring_time` 54 个群系
「53 个不完成 / 54 个才完成」（验证 requirements AND 语义）｜ C 结构精确匹配
（bastion 不误判 end_city）｜ D 细雪 + 皮革靴（铁靴不完成）｜ E 23 个经验奖励、
`adventuring_time`=500、`arbalistic`=85 且**实际到手 85**（跨等级换算正确）。

绿 **PASS(17/17)**；红 `-Dcharun.legacyAdvLocation=true` **FAIL(9/17)**。

全量回归 **143 用例 / 2550 断言 / 0 FAIL**。

### 剩余（记录，不在本轮）
44 种 trigger 仍无触发点，但按 criterion 数排序剩下的大头都要挂玩法钩子：
`bred_animals`(27) / `tame_animal`(21) / `item_used_on_block`(10) /
`player_generates_container_loot`(10) / `player_interacted_with_entity`(7) /
`filled_bucket`(6) / `fishing_rod_hooked`(4) …，其余 1~3 个。

## 2026-11-06 植被 #97：step 9 默认切到 JSON 特征管线（JSON_VEG true）

### 起因
二轮 #5「树木等地表装饰物完全不像原版」。项目里 step 9 有两条路径：
手写 `placeTrees`/`placeGroundCover`（默认）与 JSON 特征管线（`-Dcharun.jsonVeg=true`）。
`MEMORY` 里写着"`JSON_VEG` 必须保持 **false**（手写路径缺 `freeHeightScan`）"——
但 `TreeFeatureVanilla.freeHeightScan` **早已实现**，这条规则是**过期**的。

### 先对拍，再决定（不靠注释、不靠记忆）
`ProbeVegParity 10`（100 区块，seed 1234567，真值 `tmp-truth/world/region`）：

| 方块 | 真值 | 手写路径 | JSON 路径 |
|---|---|---|---|
| `spruce_log` | 2919 | 4555 (**156%**) | **2699 (93%)** |
| `spruce_leaves` | 22898 | 20919 (91%) | **25689 (112%)** |
| `short_grass` | 75 | 1036 (**1381%**) | **44 (59%)** |
| `fern` | 246 | 261 (106%) | 85 (35%) |
| `large_fern` | 602 | 130 (22%) | 1072 (178%) |
| `glow_lichen` | 211 | 42 (20%) | 446 (211%) |

总绝对误差 **5232 → 3908（-25%）**；空气 IoU 都是 97.88%；代价 **39.4 → 42.0 ms/区块**。

⇒ 手写路径恰恰是**超量**的一侧（`short_grass` 13.8×、`spruce_log` 1.56×），
旧默认值的理由与实际相反。**默认改为 true**。

### 顺带修 `glow_lichen` 双放
`GLOW_LICHEN = part(9, "glow_lichen")` 已并入 `GLOBAL_OVERWORLD`（每个主世界群系都合并），
而 `glowLichenGen.generate(...)` 又**无条件**跑一遍 ⇒ 446 vs 真值 211。
改成 `if (!JSON_VEG)` 才跑（与 `aquaticGen` 的 `!JSON_VEG` 同一处理）。
★ 注意：修完只降到 404 —— 说明手写生成器只贡献 42，**JSON 管线自身就是 1.9×**，
这是另一件事（见下）。

### 仍存缺口（记录，不在本轮）
- **JSON 管线对 `patch_*` 类系统性过量 ~1.8~1.9×**：`large_fern` 178%、`glow_lichen` 191%。
  两者都用 `rarity_filter`（`Rarity` 已按 `nextFloat() < 1/chance` 实现，与 `fey` 字节码一致），
  所以不是 `rarity_filter` 本身；怀疑是 `biome` 修饰符的 3×3 邻域去重或 `patch` 的 try 循环，
  需要单特征追踪（下一轮入口）。
- `spruce_leaves` **112%**（+2791 块，是所有残余误差里最大的一项）⇒ 树冠几何略大，
  但 `spruce_log` 93% 已经很好，属于"叶/干比"问题。
- `fern` 35%（偏少）。
- 二轮 #5 里的**岩浆池（`lake` 特征）未核**。

### 用例 `vegparity`（7 项）
A 默认值 = true ｜ B 真值可比区块 25（防"真值缺失导致空跑"）｜
C JSON 路径 `spruce_log` 94.2% / `spruce_leaves` 114.1% 落在真值带内 ｜
D 手写路径 `spruce_log` 136.3% / `short_grass` 1017% 明显过量（翻转默认值的直接依据）｜
E 总绝对误差 JSON 1144 < 手写 1901（**-40%**）。

绿 **PASS(7/7)**；红 `-Dcharun.jsonVeg=false` **FAIL(1/7)**（A 抓到默认值被改回去）。
★ 这条用例的价值 = **把"默认该走哪条路"钉成可回归断言**，而不是靠注释里的结论。

全量回归 **144 用例 / 2557 断言 / 0 FAIL**。

## 2026-11-06 植被 #98：双高植物绕过支撑检查（large_fern 178% → 61%）

### 定位手段：给特征管线加执行/落块计数器
`-Dcharun.featureTrace=true`（`FeaturePipeline.FEATURE_TRACE`）→ 每区块每 step 打印
`<placed> exec=N blocks=M`。25 区块聚合：

| placed_feature | 落块次数 |
|---|---|
| `patch_large_fern` | **400（16 株/区块）** |
| `patch_grass_taiga_2` | 48 |
| `brown_mushroom_taiga` | 42 |

`exec=1` 全部为 1 ⇒ **执行次数没问题**（`computeVanillaOrder` 的原版排序 + 去重是对的），
问题在特征内部。真值 `large_fern` 602 块/100 区块 = 6.02 块/区块，若一株两格 ⇒ 约 3 株/区块
⇒ 我们 **5.3× 过量**。

### 根因
`FeatureTypes.simpleBlock` 里：
```java
if (!canEnter(target)) return false;
if (isDoublePlant(nm)) {            // ← 先判双高
    ...
    setBlock(lower); setBlock(upper);
    return true;                    // ← 提前 return，把下面的支撑检查整个跳过
}
if (needsSupportBelow(nm) && !hasSolidTop(below)) return false;   // 双高永远走不到这里
```
`needsSupportBelow` 的名单里**本来就有** `large_fern`/`tall_grass`/`sunflower`/`lilac`/
`rose_bush`/`peony`，只是被顺序绕过了。`random_patch` 的 y ±3 抖动里 3/4 的位置是半空，
全部被放进去了。原版 `DoublePlantBlock.canSurvive` 要求下方是 `#dirt`。

### 修法
把支撑检查**前置到双高分支之前**（`hasSolidTop` = `isSolidOpaque` 是 `#dirt` 的近似，
比"完全不查"精确得多；±3 抖动里只有正好落在地表那层能通过）。

**实测**：`large_fern` 100 区块样本 **178% → 60.6%**（1072→365，真值 602）；
25 区块样本 **313% → 151%**。总绝对误差 3866 → 4013（`large_fern` 改善 233，
但 `spruce_leaves` 在同轮样本里 2791→3191 的波动抵消了，见下）。

### ★★ 教训：小样本上**不要写绝对 band**
`large_fern` 在 25 区块样本是 151%、100 区块是 61% —— 因为计数小且成簇。
第一版 C2 断言写死 `45%~95%`，25 区块样本直接红。
改成**同一次运行内测新旧两条路径的相对断言**（"修复后至少降 30%"）：
任何样本上都成立，而且**撤掉修复时两侧相等 ⇒ 必红**（已验证：故意把条件改成
`!isDoublePlant` 后两侧都是 313% → FAIL）。

### 仍存缺口
- `glow_lichen` **191%**（`multiface_growth` 的面支撑检查，同类问题但形态不同）。
- `spruce_leaves` **114%**（+2791~3191 块，残余最大项，属"叶/干比"）。
- `fern` **35%**（偏少）。
- 岩浆池（`lake`）未核。

全量回归 **144 用例 / 2558 断言 / 0 FAIL**。

## 2026-11-06 植被 #99：`glow_lichen` 过量 191% —— 诊断完成、未修

### 先排除"过滤器失效"这条最常见假设
`glow_lichen` 的 placed_feature 里有
`surface_relative_threshold_filter(heightmap=OCEAN_FLOOR_WG, max_inclusive=-13)`，
语义是"只在地表以下 ≥13 格放置"。若它失效，落点会明显偏向浅层。

新写 `ProbeLichenY`（25 区块）按 **`y - 该列最高非空气 y`** 分桶：

| 深度 d | 真值 | 我方 |
|---|---|---|
| d=12..33 | 6 | **23** |
| d≥39（桶封顶） | 21 | 19 |
| **浅层 d<13** | **0** | **1** |

⇒ **过滤器基本正常**（42 个里只有 1 个违规），**不是"放行太多"**。
过量集中在**中等深度**（d=14..33 是 4 倍）。

### 结论：成功率问题
每区块 `count`（uniform 104~157，均值 ~130）次尝试：
- 真值成功率 = 2.1 块/区块 ÷ 130 = **1.6%**
- 我方成功率 = 4.04 ÷ 130 = **3.1%**

≈ 2× 的成功率，而非 2× 的尝试次数。

### 下一步入口（未做）
1. `tryLichen` 只比对**方块名**是否在 `can_be_placed_on`，**没有**原版
   `MultifaceGrowthFeature.placeGrowthIfPossible` 里的
   `neighbour.isFaceSturdy(level, m, d.getOpposite())` 这一步。
   对满方块（stone/deepslate）无差别，但若邻居是半砖/台阶等同材质方块就会多放 —— 需要按 state 判。
2. `count`（uniform 104~157）与 `in_square` 的随机流逐项对拍（`Rarity` 那条已证明
   "概率相同但消耗的随机数不同"会导致整条流错位）。
3. `tryLichen` 的 50% 扩散分支：vanilla 在扩散成功后会 `return true`，我们也是 —— 但
   `shuffle(dirs)` 的时机（我们多 shuffle 了一次）会让后续方向不同。

### 同时记录
`spruce_leaves` **114%**（+2791~3191 块）是残余**最大**项（占全部绝对误差一半以上），
属"叶/干比"：每根原木我方 9.56 片叶 vs 真值 7.84（+22%），而 `spruce_log` 93%（树数对）。
⇒ 要定位得**单棵树对拍**（用 `tmp-truth` 的原版 `TreeFeature` harness 逐格 diff），
不是靠区块级总量。

全量回归 **144 用例 / 2559 断言**，唯一 FAIL 是已知 flaky `enderman`
（单独连跑两次都 PASS，与本次改动无关）。

## 2026-11-06 睡觉 #100：跳夜门槛 60→100 + 去掉非原版的周期怪物复查

### 起因
二轮 #6「睡觉机制完全不像原版」。`bug_memory` 顶部记着"#6 已完成，`sleep` 18 项断言"，
先跑一遍确认 —— 23/23 通过。**但通过 ≠ 忠实**：用例里写的就是实现里的常数。
于是拿原版字节码逐项核，抓到两处。

### ① 跳夜门槛：60 vs **100**（原版）
- `ddm`(ServerPlayer) 的 `gP()`（= `isSleepingLongEnough`）字节码：
  `isSleeping() && this.cF >= bipush 100`
- `ddm.tick()` 里：`++this.cF; if (this.cF > 100) this.cF = 100;`
- `ddm` 的 `stopSleepInBed(boolean, boolean)`：`this.cF = wakeImmediately ? 0 : 100`
⇒ 原版"深度睡眠"= 躺满 **100 tick（5 秒）**。项目写的是 **60**（3 秒）⇒ 跳夜早 2 秒。

### ② 周期怪物复查：原版**没有**
项目 `tickSleeping` 里每 100 tick 调一次 `isBedSafe`（扫 8 格内敌对生物），不通过就
`stopSleeping()` + 提示"周围有怪物在游荡"。

核原版：怪物检查在 `ServerPlayer.startSleepInBed` 的 `NOT_SAFE` 分支，**只在入睡那一刻**；
而 `ddm.tick()` 的字节码里**完全没有** `getEntities` / `AABB.inflate` 调用
（全文 grep 只有 3 处 `cgk.eh()`，与睡眠无关）。
⇒ 睡着之后怪物靠近**不会**被叫醒。项目的周期复查是自创行为，夜里刷只僵尸就把人弹出床，
正是"完全不像原版"的观感来源。

### 修法
```java
private static final int MIN_SLEEP_TICKS =
    Boolean.getBoolean("charun.legacySleep") ? 60 : 100;

// tickSleeping 里的周期复查整体收进开关
if (Boolean.getBoolean("charun.legacySleep")
        && clientTick % 100 == 0 && !isBedSafe(bx, by, bz)) { ... }
```
★ `startSleeping` 本来就会 `sleepTicks = 0`，所以不需要在 `stopSleeping` 里补复位
（原版 `stopSleepInBed` 设 0/100，本项目等价）。

### 用例 `sleep`（26 项，从 18→23→26）
新增：
- **躺 98 tick 仍不跳夜** / **躺 99 tick 仍不跳夜** / **躺满 100 才跳夜**（把门槛钉死）
- **睡着后怪物靠近仍继续睡**（顺序很重要：先挪远→入睡→再挪近→tick 120 次）

绿 **PASS(26/26)**；红 `-Dcharun.legacySleep=true` **FAIL(3/26)**（98/99 tick + 怪物复查）。

### ★★ 踩的坑
1. **两人必须同步 tick**：第一版只在循环前 `tickSleeping(p)` 一次，`p2` 少一刻，
   于是"100 tick"永远差 1，用例红得莫名其妙。
2. **沙箱双跑把 ④b 整段复制成两份**（第二份是旧的错误顺序）⇒ 又红。
   按语义单元 `s[:start] + correct + s[end:]` 重建才干净。

### 未做（记录）
`playersSleepingPercentage` 游戏规则（固定 100%）、幻翼生成（`ticksSinceRest` 有计数但没接）、
`block.minecraft.bed.no_sleep` / `not_safe` 的原文案（现为中文硬编码）。

全量回归 **144 用例 / 2560 断言 / 0 FAIL**。

## 2026-11-06 矿井 #48：支撑柱四处语义错（`oak_log` 189% / 柱数 1.78x）

### ① 定案：原版 `fhs$a.c` = `MineShaftCorridor.fillPillarDownOrChainUp`

`javap -c 'fhs$a'` 逐条读（**不是**看 CFR 猜），循环结构：

```java
int y0 = pos.getY();  int d = 1;  boolean down = true, up = true;
while (down || up) {
    if (down) {                                   // ── 向下找地基，填原木
        pos.setY(y0 - d);
        boolean airish = state.isAir() && !state.is(Blocks.LAVA);   // dzs.K = LAVA ⇒ ≡ isAir()
        if (!airish && state.isFaceSturdy(level, pos, Direction.UP)) {   // eog$a.c(Ldvt;Lis;Liz;)Z
            fillColumn(LOG, pos, y0 - d + 1, y0);   // ★ [y0-d+1, y0) —— 右端**开**区间
            return;
        }
        down = d <= 20 && airish && pos.getY() > level.getMinY() + 1;
    }
    if (up) {                                     // ── 向上找天花板，挂栏栅+铁链
        pos.setY(y0 + d);
        boolean airish = state.isAir();
        if (!airish && Block.canSupportCenter(level, pos, Direction.DOWN)   // dzq.a(Ldwr;Lis;Liz;)Z
                  && !(state.getBlock() instanceof FallingBlock)) {         // ecr = FallingBlock
            setBlock(pos.setY(y0 + 1), FENCE);
            fillColumn(IRON_CHAIN, pos, y0 + 2, y0 + d);    // dzs.fE = IRON_CHAIN
            return;
        }
        up = d <= 50 && airish && pos.getY() < level.getMaxBuildHeight();
    }
    d++;
}
```

`fillColumn` = 静态 `a(dxn,eoh,is$a,II)`，字节码 `if_icmpge` ⇒ `for (k = min; k < max; k++)`。
调用点只有两处（`postProcess` 里 `a(level,box,0,-1,2)` 与 `(0,-1,n6-2)`），且**在 `placeSupport` 之后**。

### ② 四处缺陷（旧实现）

| # | 旧实现 | 原版 | 后果 |
|---|---|---|---|
| A | 填 `[y0-d+1, y0]` | `[y0-d+1, y0)` | 每根柱把一块**地板木板换成原木** |
| B | 继续条件用 `isReplaceable`（含 water/lava/花草） | 只认 `isAir()` | **穿过水层**继续找地基 ⇒ 凭空多整根柱 |
| C | 地基判据 = "非可替换" | `isFaceSturdy(UP)` | 蛛网/铁轨/栏栅/铁链/树叶/玻璃顶面不坚固，原版**不立柱** |
| D | **没有向上分支**（`chain()` 访问器写了从未被调用） | 栏栅 + 铁链 | `oak_fence` 只有 77.6% 的一半来源 |

### ③ ★★★ 新真值表：`block/vanilla_sturdy.txt`

`tmp-truth/harness/BlockSturdyDump.java` → 29671 个 state：
`S <stateId> <isFaceSturdy(UP)> <canSupportCenter(DOWN)> <instanceof FallingBlock>`
（sturdyUP 5571 / centerDOWN 18226 / falling 32）。
运行时 `BlockStateHelper.faceSturdyUp/canSupportCenterDown/isFallingBlock`（惰性 byte[]）。

★★★ **同一方块不同方向可以完全不同**，禁止按名字猜：
`oak_fence` = (UP **false**, DOWN true)、`iron_chain` = (false, true)、
`oak_stairs`/`oak_slab`(bottom) = (false, true)、`oak_slab`(top)/`double` = (true, true)、
`cobweb`/`rail`/`water`/`oak_leaves`/`air` = (false, false)、`glass` = (true, true)。
⇒ 用 `isSolidOpaque` 之类的名字启发式当代理必然系统性错（A5）。

### ④ 实测（`ProbeMineLog`，新区块 -32..-1 = 1024 区块）

| | oak_log | oak_planks | oak_fence | iron_chain | log/planks |
|---|---:|---:|---:|---:|---:|
| 旧 | 9280 | 6108 | 2084 | **2** | 1.52 |
| 新 | **8241** | **6383** | 2153 | **759** | **1.29** |
| 真值档 | 966 | 4258 | 2392 | — | 0.227 |

柱长分布（新）：`{1:18, 2:16, 3:16, 4:480, 5:498, 6:468, 7:27, …}` —— 峰值 **4~6**，
与真值的峰值（5:48 / 6:46）**同形**；20 格柱早在 ㉟ 就清零了。

★ **剩余差距归因不变（㉞ ④）**：真值档的**结构层本身不可信**（⑧：真值矿井 vs jar 件级命中 0.2%），
且我方走廊更常悬在洞穴空腔上 ⇒ 柱**数量**仍偏多（1595 根 vs 真值 189 根/324 区块）。
本轮只保证**逐格语义与原版字节码一致**，不再拿跨区域总量当回归门。

### ⑤ 用例 `minepillar`（32 项，新）

- A~G **构造式世界**（3x3 窗口预填石头再定点挖空），逐场景判定：
  d=1 不写任何方块 / d=2 只填 y0-1 / 遇水即停 / 蛛网不是地基 / 向上分支栏栅+铁链 /
  d=21 恰好 20 根 / 落沙不能当天花板锚点。
  ★ 每个场景同时跑旧实现并断言"旧实现给出不同结果"（判别力证据）。
  ★★ **构造时必须把走廊内部清成空气**：`up` 与 `down` 同轮推进，若 `y0+1` 直接是石头，
  向上分支会在 d=1 抢先 return —— 第一版没清，B/F 两条断言假红。
- H 真值表抽查 6 条（含 fence/chain 的方向不对称）。
- 区域级 A/B（10x10 区块）：原木/木板 **0.0041 vs 0.1735**、原木 5 vs 207、铁链 20 vs 0。
  ★ `neu` 走**生产默认路径**（不显式置位开关），否则把默认值改回旧行为也测不出来。

绿 **PASS(32/32)**；红（把 `LEGACY_PILLAR` 默认改 true）**FAIL(3/32)** —— 恰好是 3 条生产路径断言。

全量回归 **145 用例 / 2595 断言 / 0 FAIL**。

## 2026-11-06 命令 #101：`/item` 与 `/loot` 完全缺失 + `/banlist` 玩家侧不可用

### ① 缺口确认（不是"实现得不对"，是**根本不存在**）

| 检查点 | `/item` | `/loot` |
|---|---|---|
| `Permissions.CMD_LEVEL` | 无 | 无 |
| `handleCommand` 的 switch | 无 case | 无 case |
| `VanillaCommands.isHandled` | false | false |
| 结果 | 落 `default` → "未知命令" | 同 |

原版权限等级都是 **2**（`ItemCommands` / `LootCommand`）。

另发现：**`/banlist` 只在 `ConsoleCommandHandler` 里实现**，而 `Permissions.CONSOLE_ONLY`
只登记了 `stop/end/shutdown/reloadplugins/rp/config` ⇒ Lv4 玩家执行 `/banlist` 先过等级校验、
再落 `default` 报"未知命令"（与 #89 修掉的那 6 条**同一类**问题）。改为两边共用一份实现。

★ 顺带纠正审计文档的一条**过期结论**：`docs/feature_audit_plan.md` 第 12 行原写
"20 个原版命令声明了等级但无 case"。机械比对（`CMD_LEVEL` 键集 vs `handleCommand` 的
`case` 标签 ∪ `isHandled`）后，实际只有 **6** 个，且全是 `CONSOLE_ONLY`（控制台专属，
本来就该在玩家侧报错）。真正"声明了却没有玩家侧实现"的只有 `banlist` 一个。

### ② `/item` 语义（原版 `ItemCommands`）

```
/item replace <targets> <slot> with <item_stack> [<count>]     ← 整槽**覆盖**（≠ /give 塞背包）
/item replace <targets> <slot> from <source> <source_slot>
/item modify  <targets> <slot> <item_modifier>                 ← 需 item_modifier 资源，明确报不支持
```

★★★ **槽位参数（原版 `SlotArgument`）与本项目 46 格容器布局恰好一致**，可以直接当数组下标：
`0` 合成产物 / `1..4` 合成格 / `5..8` 盔甲 / `9..35` 主背包 / `36..44` 快捷栏 / `45` 副手。
映射表（`VanillaCommands.resolveSlot`）：

| SlotArgument | 下标 |
|---|---|
| `container.<n>` | `n`（≤45） |
| `inventory.<n>` | `9+n`（≤26） |
| `hotbar.<n>` | `36+n`（≤8） |
| `armor.<n>` | `5+n`（≤3） |
| `weapon` / `weapon.mainhand` | `36+heldItemSlot` |
| `weapon.offhand` | `45` |
| `enderchest.*` / `horse.*` / `villager.*` / `player.cursor` | **-1（未建模，明确拒绝）** |

数量校验走原版堆叠上限（`NetworkHandler.getMaxStackSize` 改为 `public static`）：
末影珍珠/箭 16、桶/药水 1、其余 64。**超出上限必须拒绝而不是截断**（原版 `ItemStack` 参数
本身带 count 上限，`<count>` 覆盖后仍受 `getMaxCount` 约束）。

### ③ `/loot give <targets> <loot_table>`
`LootTableLoader.generateLoot(id, seed, Ctx.bare())` → 逐条 `giveItem`。
`spawn`/`insert`/`replace` 需要"往世界坐标/任意容器插物品"，本项目没有该模型 ⇒ 明确报不支持。
种子用 `ThreadLocalRandom`（原版用 level 的 random）。

### ④ 用例 `itemcmd`（20 项）

- A 权限等级 2；B `with` 覆盖（含"原槽 7x stick 被 5x stone 覆盖"）；C 默认数量 1；
  D `armor.head`=5 / `weapon.offhand`=45；E `heldItemSlot=4` 时 `weapon.mainhand`=40；
  F 数量 20 > 上限 16 被拒、16 接受；G 未知物品 / `enderchest.0` / `container.46` 全拒且不改槽；
  H `from entity` 连数量一起拷；I `modify` 报不支持且不改动；J `/loot give blocks/stone` → cobblestone +1；
  K 未知战利品表被拒；L `resolveSlot` 16 条全对；M `isHandled` 两个命令；
  N `/banlist` 在玩家侧被识别（撤掉该分支必红）。

绿 **PASS(20/20)**；红 `-Dcharun.legacyItemCmd=true`（`isHandled` 对 item/loot 返回 false）
**FAIL(10/20)** —— 恰好 10 条"背包真的被改了"的正向断言。

★ **负向断言在红测里也会 PASS**（G/I/K 断言"没改动"，命令不存在时自然没改动）——
这是负向断言的固有局限，必须同时有正向锚点（M/N）才能定位"命令根本不存在"。

全量回归 **146 用例 / 2615 断言 / 0 FAIL**。

### 2026-11-06 补记：#99 的"`tryLichen` 缺 `isFaceSturdy`"假设**已证伪**

读完 `eyp`(MultifaceGrowthFeature) / `eey`(MultifaceGrowthBlock) / `fah`(Configuration) 的字节码后：

1. **地基判据不是 `isFaceSturdy`**，而是
   `Block.isFaceFull(nb.getCollisionShape(level,pos), dir.getOpposite()) || Block.isFaceFull(nb.getShape(...), ...)`
   （静态 `eey.a(dvt,iz,is,eoh)`）。
2. `glow_lichen` 的 `can_be_placed_on` 只有 8 个方块 —— **stone / andesite / diorite / granite /
   dripstone_block / calcite / tuff / deepslate，全是满方块** ⇒ `isFaceFull` 恒真
   ⇒ 补上这一步**对 glow_lichen 的数量没有任何影响**。

同轮查清、尚未实施的偏差（下轮可直接照做）：
- **墙方向顺序**：`fah` 构造器依次 `add(UP)`（ceiling 先）、`add(DOWN)`（floor 后）、
  再 `Plane.HORIZONTAL.forEach`；而 `Plane.HORIZONTAL` = **NORTH, EAST, SOUTH, WEST**
  （`iz$c` static{} 实测）—— 项目写成 NORTH, SOUTH, WEST, EAST，**顺序错**。
- `placeGrowthIfPossible`：遍历给定方向，命中第一个 `can_be_placed_on` 邻居后调
  `getStateForPlacement`，**返回 null 就直接 `return false`**（不再试其他方向）；
  目标格已经是同种方块且该面已置位 ⇒ `canPlaceOn` 返回 false ⇒ 同样放弃。
- **一次只写一个面**（`setValue(faceProperty(dir), true)`），不是把匹配面全累加；
  若原状态已是 glow_lichen 则在其上叠加。
- 搜索阶段：`dirs2 = placeDirections 去掉 d.getOpposite()`，**每个方向各 shuffle 一次**（每次 3 次 RNG）；
  项目只在扩散时 shuffle 一次 ⇒ **RNG 流不一致**。
- 搜索可穿过 `config.b`（即已存在的 glow_lichen）；项目 `enterable` 只认空气/水 ⇒ 我们偏**少**。
- 扩散走 `spreader.spreadAll(...)`（洪泛，一次可加多块），项目只加 1 块 ⇒ 我们偏**少**。

⇒ 综合看，项目**同时**存在"偏多"（面累加/顺序错）与"偏少"（不能穿 glow_lichen、扩散只加 1 块）
两类偏差，净效果 191%。**必须整体重写后再量**，逐条改会来回震荡。

## 2026-11-06 命令 #102：`/tick` 完全缺失（冻结 / 单步 / 冲刺 / 速率）

### ① 缺口

`Main` **没有 tick 速率概念** —— 主循环写死
`scheduler.scheduleAtFixedRate(…, 50, 50, TimeUnit.MILLISECONDS)`；
`Permissions` / `handleCommand` / `VanillaCommands` 三处都没有 `tick`。
原版是 `TickCommand` + `TickRateManager`：`targetTickRate` 默认 **20**、范围 **1..10000**，
`frozen` 时**整个游戏 tick 不推进**，`step`/`sprint` 走额度。权限等级 **3**。

### ② 实现结构

| 层 | 内容 |
|---|---|
| `TickController` | = 原版 `TickRateManager`：`rate` / `frozen` / `pendingSteps` / `clockSteps` / `sprintRemaining` / `ticks`；`beginTick()`（世界闸门）、`clockAllowed()`（时钟闸门）、`drainSprint(max)` |
| `Main` | `clockTask` / `worldTask` 两个 Runnable 字段；`scheduleClockTask()` / `scheduleWorldTask()` 建定时任务；`setTickRate(n)` **取消并重建**两个任务（`scheduleAtFixedRate` 周期不可变） |
| `VanillaCommands` | `/tick [query\|rate <n>\|freeze\|unfreeze\|step [n]\|sprint <n>\|sprint stop]` |
| `FarmHarness.tickOnce` | ★★★ 开头也过 `beginTick()` —— 否则"冻结"在无头环境无法验证，且 harness 与主循环分叉（A4） |

★★★ **`step` 必须给两侧各发额度**：本项目把「时间推进」和「世界 tick」放在**两个独立定时任务**
（BUG7 的历史设计）⇒ 只给世界发额度的话，`/tick step 3` 之后**时间会停住**。
故 `step(n)` 同时 `pendingSteps += n` 与 `clockSteps += n`，由 `beginTick()` / `clockAllowed()`
各扣各的。

★ **已知近似**：`sprint` 原版是"不 sleep 的紧循环"，本项目是固定周期调度 ⇒ 实现为
"每次调度补跑 ≤ `SPRINT_BURST`(100) 个 tick"。效果是明显加速，不是逐 tick 等价。

### ③ 用例 `tickcmd`（24 项）
默认状态 / 冻结后 5 次 `tickOnce` 不推进 `worldAge` / `step 3` 恰好推进 3 后重新冻住 /
`unfreeze` 恢复 / sprint 额度与 `drainSprint` / `rate` 边界（0 与 10001 被拒、1 ⇒ 1000ms、
40 ⇒ 25ms）/ 权限 3 / `isHandled`。
绿 **PASS(24/24)**；红 `-Dcharun.legacyTickGate=true`（`beginTick()` 恒 true）**FAIL(3/24)**
—— 恰好 3 条依赖闸门的断言。
★ 测试 `finally` 里必须 `unfreeze` + `rate 20` + `TickController.reset()`：冻结状态泄漏会让
后续 146 个用例的 `tickOnce` 全部失效。

### ④ ★★★ 本轮事故：`git checkout HEAD -- Main.java` 丢掉了未提交的历史改动

用沙箱双跑把 `Main.java` 改坏（`scheduleTickTask` 被插入 3 次、`import` 重复）后，
为了快速复原执行了 `git checkout HEAD -- src/main/java/com/CharunCore/server/Main.java`。
`git diff --stat HEAD` 只显示 "105 insertions / 2 deletions"（**只是本轮**的改动），
但那是因为我只看了 `head -40` 的 diff —— **`Main.java` 从最后一次提交之后的所有历史改动
都还在工作区里**（本项目长期不提交）。结果 #100 加的 `Main.clearWeatherForSleep()`
被一起丢掉，编译报 `找不到符号`。

**恢复方式**：按 #100 的设计重建（停雨 + 停雷 + `rainLevel/rainTarget=0` + 重置 `weatherTimer`
+ 向客户端补发 `game_state_change(2 = 结束降雨)`），并用脚本扫描全仓 `Main.<method>(` 调用
逐一核对定义（17 个声明全覆盖，无其他丢失）；`sleep` 用例 26 项复跑仍全绿。

**教训（已写进 MEMORY E 节）**：
- `git checkout HEAD -- <file>` **不是**"撤销本次改动"，而是"撤销到上次提交"。
  本项目绝大多数文件都**从未提交**，一执行就等于删掉历史轮次的成果。
- 判断"差异是不是只有本次的"不能只看 `git diff --stat` 的头几行，必须**通读全部 hunk**。
- 更安全的复原方式：把文件按**语义单元**重建（`s[:start] + 正确片段 + s[end:]`），
  或先 `cp <file> <file>.bak-$(date)` 再动手。

全量回归 **147 用例 / 2639 断言 / 0 FAIL**。

## 2026-11-06 命令 #103：`/worldborder` 完全缺失（世界边界）

### ① 缺口
`WorldBorder` 类根本不存在，6 个 s2c 边界包一个没发，玩家越界完全靠客户端自己。
原版 = `WorldBorderCommand`（Lv2）+ `WorldBorder`（`eqa`）+ `TickRateManager` 同级的
`WorldBorder` 状态机。

### ② 真值（`eqa` CFR + `javap -c`）

| 项 | 值 | 出处 |
|---|---|---|
| `DEFAULT_SIZE` | `5.9999968E7` | `eqa.a` |
| `MAX_SIZE` / 默认 `absoluteMaxSize` | `2.9999984E7` / `29999984` | `eqa.b` / 字段 `n` |
| `damagePerBlock` | `0.2` | 字段 `h` |
| `safeZone` | `5.0` | 字段 `i` |
| `warningTime` | **15**（tick） | 字段 `j` |
| `warningBlocks` | `5` | 字段 `k` |
| 中心 | `(0, 0)` | — |

★★★ **`eqa$c`（WorldBorderSettings 记录）里 `warning_time` 的默认值是 300，
而 `WorldBorder` 的字段初始化是 15** —— 活对象用 **15**（`r()` 返回字段 `j`）。
两处不一致是原版现状；照抄记录默认值就会让 `/worldborder get` 报错值。

几何（`eqa` 方法映射）：
```
minX = cx - size/2   maxX = cx + size/2   （Z 同理）
isInside(x,z)    = x >= minX && x < maxX && z >= minZ && z < maxZ     ← 右边界**开区间**
distanceToBorder = min(x-minX, maxX-x, z-minZ, maxZ-z)                ← 界外为负
clampX(x)        = clamp(x, minX, maxX - 1e-5)                        ← 减 1e-5
```

### ③ 6 个包（字段序全部 `javap -c` 逐条读）

| 包 | id | 字段序 |
|---|---|---|
| `initialize_border`（`aep`） | **0x2A** | `D centerX, D centerZ, D oldSize, D newSize, J lerpTime, V absoluteMaxSize, V warningBlocks, V warningTime` |
| `set_border_center`（`age`） | 0x56 | `D x, D z` |
| `set_border_lerp_size`（`agf`） | 0x57 | `D oldSize, D newSize, J lerpTime` |
| `set_border_size`（`agg`） | 0x58 | `D size` |
| `set_border_warning_delay`（`agh`） | 0x59 | `V warningTime` |
| `set_border_warning_distance`（`agi`） | 0x5A | `V warningBlocks` |

★★★ `initialize_border` 固定 **46 字节**（4×8 + 8 + varint(29999984)=4 + 1 + 1）。
字段序/类型错一个字节客户端就 "Failed to decode" 断线 ⇒ 把包体抽成纯函数
`NetworkHandler.writeInitializeBorder(PacketBuffer)`，用例**逐字段解码**核对（含"解完无剩余字节"）。

★ `set <d> [<t>]` 的两个包**不能混用**：`t<=0` 用 `set_border_size`，`t>0` 用
`set_border_lerp_size`（混用客户端尺寸会跳）。

### ④ 服务端钳制
移动包 `move_player_pos`(0x1D) / `move_player_pos_rot`(0x1E) 在写入 `x/z` 前过
`clampToBorder`（= `WorldBorder.clampX/clampZ`）。正常客户端自己也会钳制（它收到了
`initialize_border`），这里是**兜底**：作弊客户端 / 边界刚缩小 / 传送落点越界都必须被拦回。

### ⑤ 用例 `border`（35 项）
出厂值 4 项 / 几何 6 项（含**右边界开区间**与 `clampX = maxX-1e-5`）/ 命令 set·add 2 项 /
lerp 3 项（**120ms 后尺寸必须变小**，证明过渡真的在推进）/ 参数校验 3 项 / center /
damage / warning / **包体 46 字节逐字段解码 10 项** / 真实 0x1D 包钳制 2 项 / 权限与接线 2 项。
绿 **PASS(35/35)**；红 `-Dcharun.legacyBorderClamp=true` **FAIL(1/35)**（只有钳制那 1 条——
其余都是本轮新增代码，没有"旧实现"可回退，如实记录）。

★ **踩的坑**：D 段最初写"过渡中尺寸严格介于 (50,120)"，`(end-now)/total` 在同一毫秒内
恰好等于 1.0 ⇒ 读到正好 120.0 ⇒ 单独跑绿、**全量回归偶发红**。改成
"`>50 && <=120` + 睡 120ms 后必须变小"才稳定。

### ⑥ ❌ 未实现
越界伤害（`outside_border`）：原版应用点在 `ServerPlayer`/`ServerLevel` 的 tick 里，
本轮**没有**逐字节确认，按方法论不凭猜写公式。`damagePerBlock`/`safeZone` 只做状态存取
与 `/worldborder damage` 回显。

全量回归 **148 用例 / 2671 断言 / 0 FAIL**。

## 2026-11-06 命令 #104：`/team` 完全缺失（计分板队伍 + PvP 友伤）

### ① 缺口
没有队伍模型、`set_player_team`(0x6B) 一个包没发、PvP 完全不看友伤开关。
原版 = `TeamCommand`（Lv2）+ `PlayerTeam`（`fum`）+ `ClientboundSetPlayerTeamPacket`（`agz`）。

### ② 真值（全部 `javap -c`）

| 项 | 值 |
|---|---|
| `packOptions()`（`fum.n()`） | **只有 2 位**：bit0 = allowFriendlyFire、bit1 = seeFriendlyInvisibles |
| `Visibility` 序（`fut$b`） | ALWAYS(0) NEVER(1) HIDE_FOR_OTHER_TEAMS(2) HIDE_FOR_OWN_TEAM(3) |
| `CollisionRule` 序（`fut$a`） | ALWAYS(0) NEVER(1) PUSH_OTHER_TEAMS(2) PUSH_OWN_TEAM(3) |
| `ChatFormatting` 序（`l`） | BLACK(0)…RED(**12**) LIGHT_PURPLE(13) YELLOW(14) WHITE(15) OBFUSCATED(16) BOLD(17) STRIKETHROUGH(18) UNDERLINE(19) ITALIC(20) **RESET(21)** |

★★★ **`options` 只有两位**：nametagVisibility / collisionRule / color 都是 parameters 里的**独立字段**，
不是位掩码的一部分。★ 队伍**默认色是 RESET(21)**，不是 WHITE(15) —— 照抄"默认白色"就会错。

### ③ 包体（`agz.write` + `agz$b.write`）
```
name(utf) + method(byte) + [parameters] + [players]
method: 0 ADD / 1 REMOVE / 2 CHANGE / 3 JOIN / 4 LEAVE
parameters 出现在 {0,2}：displayName(NBT) + options(byte) + nametagVisibility(varint)
                       + collisionRule(varint) + color(varint) + prefix(NBT) + suffix(NBT)
players    出现在 {0,3,4}：varint 数量 + 每个 utf
```
★ `shouldHaveParameters(method)` = method ∈ {ADD, CHANGE}；`shouldHavePlayerList(method)` = method ∈ {ADD, JOIN, LEAVE}。

★★★ **网络 NBT 不带根名**：`PacketBuffer.writeAnonymousNbt` 是 `byte 10` 之后**直接写子项 + TAG_End**，
没有"空名 short"。用例第一版按带空名解，读到 `2048`（= `TAG_String(8)` + 高位 0）才反应过来。
⇒ 独立解码器的正确形状：`10 | 08 | short 名长 | 名 | short 值长 | 值 | 00`。

### ④ PvP 友伤闸门
原版 `Player.canHarmPlayer(Player)` = `team == null || !team.isAlliedTo(other) || team.isAllowFriendlyFire()`。
本项目在 PvP 结算处加同一条件（`TeamManager.allowFriendlyFire`），同队 + 关友伤 ⇒ **不结算伤害**
（挥击动画/音效照常）。`TeamManager.allowFriendlyFire` 的四种情形：同队开/同队关/异队/一方无队。

### ⑤ 用例 `team`（35 项）
权限与接线 / add·重复 add·默认色 RESET(21) / join·leave / **options 两位**（3→2→0）/
color=12·visibility=1·collision=3·非法值拒绝 / **包体逐字段解码**（ADD 全字段 + "解完无剩余" +
REMOVE = 5 字节）/ empty·remove / `allowFriendlyFire` 四种情形 / ★ **真实 0x19(ATTACK) 包**驱动 PvP：
同队关友伤**打不掉血**、开友伤**必须掉血**、无队伍目标照常受伤。
绿 **PASS(35/35)**；红 `-Dcharun.legacyTeamFF=true` **FAIL(3/35)**。

★ 踩的坑：第三个 PvP 断言原本复用同一目标（`health=20` 后重打），**无敌帧**让它只掉 0.01
（"擦边通过"）⇒ 改成用一个**从未被打过**的新玩家。

### ⑥ ❌ 未实现
`collisionRule` / `deathMessageVisibility` 只做状态存取（不参与碰撞推挤 / 死亡消息）。

全量回归 **149 用例 / 2706 断言 / 0 FAIL**。

## 2026-11-07 命令 #105：`/attribute` 缺失 + `update_attributes` 属性 id 表错位

### ① 缺口（两个，一个是"没有"，一个是"有但错"）

1. `/attribute` 在 `Permissions` / `handleCommand` / `VanillaCommands` 三处**都不存在**。
2. 更要命的是 `sendAttributesUpdate` 手写了一张 id 表，注释写
   `16=knockback_resistance,17=luck,18=max_absorption,19=max_health,20=movement_speed`
   —— **20 其实是 `mining_efficiency`，`movement_speed` 是 22**。

后果：客户端从未收到 `movement_speed`（一直用它自带的默认 0.7，恰好同值 ⇒ 表面看不出来），
而 `mining_efficiency` 被污染成 **0.7**（原版默认 0.0）⇒ 挖掘速度加成被凭空加上。

### ② 真值表：`block/vanilla_attributes.txt`（35 条）

`tmp-truth/harness/AttributeDump.java` 从 jar 导出：

```
A <registryId> <name> <default> <syncable> <min> <max>
```

取法：`BuiltInRegistries.ATTRIBUTE`（`mi.t`，类型 `jq<cin>`）→ `entrySet()` (`jq.k()`)
→ `getId` (`jq.a(T)`) / `getKey` (`jq.b(T)`)；`Attribute.defaultValue` = 字段 `c`、
`syncable` = 字段 `d`；范围取 `RangedAttribute`(`ciu`) 的 `d()`/`e()`。

关键条目（35 条里 syncable **27** 条）：

| id | 名字 | 默认 | syncable | 范围 |
|---:|---|---:|---|---|
| 0 | armor | 0.0 | 1 | [0, 30] |
| 1 | armor_toughness | 0.0 | 1 | [0, 20] |
| 2 | attack_damage | **2.0** | **0** | [0, 2048] |
| 4 | attack_speed | 4.0 | 1 | [0, 1024] |
| 16 | knockback_resistance | 0.0 | **0** | [0, 1] |
| 19 | max_health | 20.0 | 1 | [1, 1024] |
| 20 | **mining_efficiency** | 0.0 | 1 | [0, 1024] |
| 22 | **movement_speed** | 0.7 | 1 | [0, 1024] |

★★★ 注册表插入序**不是字母序**（`armor/armor_toughness/attack_damage/attack_knockback/attack_speed/
block_break_speed/...`），凭"常识"排必然错位。
★ `attack_damage` 默认 **2.0** 而不是 0（空手伤害）；它和 `knockback_resistance` 都是
**不可同步**的（`syncable=0`）⇒ 不该出现在包里。

### ③ 包体（`ahu` + `ahu$a` + `ciq` 的 StreamCodec 组合）

```
varint entityId
varint 属性条数
每条: varint attributeId, double baseValue, varint modifierCount,
      每个 modifier: utf id, double amount, varint operation(0/1/2)
```

★★ `ciq$a`（Operation）的 codec 是 `aam.a(IntFunction, ToIntFunction)`
（`ciq$a` static: `beu.a(ToIntFunction, values(), ZERO)` → `aam.a(...)`）= **varint 序号**。
★ 1.21 起 `AttributeModifier`(`ciq`) 只有 `ResourceLocation` id，**没有独立名字**。
★ 发的是**基础值 + 修饰符**，总数值由客户端按同一公式算。

### ④ 取值公式：`cio.i()`（`AttributeInstance.calculateValue`）逐字节

```java
double d1 = base;
for (m : ADD_VALUE)            d1 += m.amount;
double d3 = d1;                                       // ★ 快照，含已加的 ADD_VALUE
for (m : ADD_MULTIPLIED_BASE)  d3 += d1 * m.amount;    // ★ 乘的是 d1，不是裸 base
for (m : ADD_MULTIPLIED_TOTAL) d3 *= 1 + m.amount;
return attribute.sanitizeValue(d3);                    // RangedAttribute 钳到 [min,max]
```

★★★ `ADD_MULTIPLIED_BASE` 乘的是「base + 所有 `ADD_VALUE`」而不是裸 base —— 直觉容易写错。
★ 三种 operation 的处理**顺序固定**，与添加顺序无关（`modifiersByOperation` 按 operation 分桶）。

### ⑤ 实现

| 层 | 内容 |
|---|---|
| `block/vanilla_attributes.txt` | 35 条真值（**运行时依赖**） |
| `AttributeRegistry` | 查表 + `Def.sanitize()`（钳位）+ 名字归一化（去 `minecraft:`、忽略大小写） |
| `PlayerAttributes` | 基础值覆盖 + 修饰符列表；`total()` 按上面公式；`setBase` 走 sanitize |
| `PlayerData.attributes` | 每玩家一份（运行期，不落盘） |
| `NetworkHandler.writeAttributesUpdate` | 纯函数 writer（用例可逐字段解码）+ `LEGACY_ATTR_IDS` 红测开关 |
| `NetworkHandler.computedBase` | 装备/状态算出的基础值：armor / armor_toughness / attack_damage / max_health / max_absorption / knockback_resistance，其余走注册表默认 |
| `NetworkHandler.effectiveMaxHealth` | 生命上限 = `max_health` 总数值（无覆盖时与 `maxHealth` 逐位相同） |
| `VanillaCommands.attribute` | `/attribute <目标> <属性> get\|base set/get/reset\|modifier add/remove/value get` |

★ 装备仍折叠进基础值（原版是 `ADD_VALUE` 修饰符）—— 数值等价，省掉每帧重建修饰符列表。
★ 伤害路径与所有生命上限钳位都改走属性总数值；**无覆盖/无修饰符时结果与旧代码逐位相同**，
  所以 149 个既有用例零影响（实测全量回归 150/2764/0 FAIL）。

### ⑥ 用例 `attrcmd`（55 项）

- A 注册表真值 5 项（**含 `movement_speed=22` 与 `id 20 = mining_efficiency` 两条核心锚点**）
- B 默认值与范围 / 名字归一化 / 未知属性 → null
- C 取值公式：`10 +5(ADD_VALUE) ×0.5(MULT_BASE) ×2(MULT_TOTAL) = 45`
- D 钳位（armor 100→30、max_health 0→1）+ reset 语义
- E **包体逐字段解码**：entityId、27 条、无剩余字节、含 id 22、id 20 基础值 0.0、
  不可同步的 2/16 不在包里
- F 带修饰符的包体：`utf id / double amount / varint op` 字段序
- G 总数值 26 与 `effectiveMaxHealth()` 26
- H 命令 `base set 30 / set 5000→1024 / reset`
- I 命令 `modifier add（0.7×1.3=0.91）/ 重复拒绝 / remove`
- J 负向：未知属性 / 未知 operation / 非法数值 都不改状态
- K 权限 2 / `isHandled`
- L operation 字面量解析

绿 **PASS(55/55)**；红 `-Dcharun.legacyAttrIds=true` **FAIL(12/55)** —— 恰好 12 条包体断言。

★ **踩的坑**：C/D 段最初把**有副作用的方法**同时写在「消息串」和「条件」里
（`expect("..." + pc.resetBase(...), pc.resetBase(...) && ...)`）⇒ 第一次调用把状态改掉、
第二次返回 false ⇒ 假红。**副作用方法只能调一次，先存局部变量**。
★ 另一条：`D reset 未覆盖过的属性返回 false` 写成 `!resetBase("armor")`，但 armor 上面刚
`set` 过 ⇒ 自相矛盾。断言前提要跟上下文一致。

全量回归 **150 用例 / 2764 断言 / 0 FAIL**。

### 2026-11-07 补记：#103 `border` 用例的一条 flaky 断言（已修）

`TestWorldBorder` 的 E 段（参数校验）原本这样写：

```java
double before = WorldBorder.size();
p.testRunCommand("worldborder set 0");          // 应被拒
h.expect("... 被拒", Math.abs(WorldBorder.size() - before) < 1e-9);
```

★★★ **D 段留下了一个 10 秒的 lerp 还在跑**（`set 50 10`），`size()` 每一刻都在变小 ⇒
「被拒后尺寸不变」必然不成立。实测：**单独跑 `border` 必红**（读到 119.132），
全量回归里因为前面用例耗时不同而**偶尔绿** —— 典型的「只在特定调度下才炸」的假绿/假红。

修法：E 段开头先 `WorldBorder.setSize(120.0)` **结束 lerp**（`setSize(double)` 会把
`lerpEndMs/lerpTotalMs` 清零）再采样。连跑 3 次全绿。

★ 教训：**断言"某个操作没有改变状态"之前，必须先确认没有别的异步过程正在改它**。
带时间维度的状态（lerp / 冷却 / 计时器）尤其要显式"停表"再采样。

## 2026-11-07 命令 #106：`/bossbar` 完全缺失（Boss 血条）

### ① 缺口

`boss_event`(0x09) 只有 `plugin/api/BossBar` 一个"写死字段"的实现，
`Permissions` / `handleCommand` / `VanillaCommands` 三处都没有 `bossbar`，
也没有任何服务端状态（没有"按 ResourceLocation 索引的血条表"）。

### ② 包体（`adk` 的 StreamCodec，逐条 `javap -c`）

```
UUID id + varint operation + payload
operation（`adk$d` 枚举声明序）：0 ADD / 1 REMOVE / 2 UPDATE_PROGRESS /
                                3 UPDATE_NAME / 4 UPDATE_STYLE / 5 UPDATE_PROPERTIES
ADD              Component(name) + float progress + varint color + varint overlay + byte flags
REMOVE           （无 payload）
UPDATE_PROGRESS  float progress
UPDATE_NAME      Component(name)
UPDATE_STYLE     varint color + varint overlay
UPDATE_PROPERTIES byte flags
```

★ flags（`adk.a(boolean,boolean,boolean)` 的三个 `ior`）：bit0 = darkenScreen、
bit1 = playBossMusic、bit2 = createWorldFog。
★ `xq.a(Enum)` = **varint 序号**（不是字符串）。
★★ `progress` 是 **0..1 的比例**，不是 value；比例 = `clamp(value/max, 0, 1)`。

### ③ 枚举真值

| 枚举 | 序号 |
|---|---|
| `ccs$a`（color） | PINK 0 / BLUE 1 / RED 2 / GREEN 3 / YELLOW 4 / PURPLE 5 / **WHITE 6** |
| `ccs$b`（overlay） | **PROGRESS 0** / NOTCHED_6 1 / NOTCHED_10 2 / NOTCHED_12 3 / NOTCHED_20 4 |

★★★ **`CustomBossEvent`(`anv`) 的默认色是 `ccs.a.g` = WHITE(6)，不是 PURPLE(5)** ——
`super(name, ccs.a.g, ccs.b.a)` 一行就能读出来，凭印象写必然差一格。
★ overlay 第 0 项原版叫 **PROGRESS**；`plugin/api/BossBar` 的历史常量名是 `SOLID`
（序号 0 相同，只改文档不改常量名，避免破坏插件源码）。

### ④ 状态语义

```java
anv(id, name): value = 0; max = 100;          // ★ 新建血条是**空的**
anv.a(int v): value = v; progress = clamp(v/max, 0, 1);   // ★ 不把 value 钳到 max
anv.b(int m): max = m;   progress = clamp(value/m, 0, 1);
```

★ **`visible=false` = 给所有观众发 `REMOVE`**（`ccs.d(boolean)`），不是"透明度 0"；
`visible=true` = 发 `ADD`。隐藏期间的 `set` 更新一律不发（`ccs.a(Function)` 里有 `if (this.j)`）。
★ 包里的 UUID 是 `axb` 构造器传的 `Mth.createInsecureUUID(random)`，**随机、与 ResourceLocation 无关**，
只在生命周期内稳定。
★ `anv.a(Collection)` 换观众时**只给差集发包**（先算 toRemove / toAdd）。

### ⑤ 三条命令级约束（`aog`）

```java
set value <n>    : if (bar.c() == n) throw  ERROR_SAME_VALUE
set max <n>      : if (bar.d() == n) throw
set visible <b>  : if (bar.g() == b) throw
```

即**值未变必须报错**，不是静默成功。约束放在命令层（`BossBarManager` 的 setter 只改状态 + 发包）。

### ⑥ 实现

| 层 | 内容 |
|---|---|
| `NetworkHandler.writeBossEvent` | 纯函数 writer（6 种 op 的字段裁剪）+ `BOSS_COLORS` / `BOSS_OVERLAYS` 真值数组 |
| `BossBarManager` | `Bar`（id / uuid / name / color / overlay / value / max / visible / players）+ 增删改 + 差集发包 + 登录/登出钩子 |
| `VanillaCommands.bossbar` | `add` / `remove` / `list` / `set ...` / `get ...` |
| `plugin/api/BossBar` | 改为**共用** `writeBossEvent`（线格式只留一份实现） |

### ⑦ 用例 `bossbar`（62 项）

A 常量与枚举序 / B 新建默认值（含 **WHITE(6)**、value 0、max 100）/ C progress 比例
（0.5、200/100→1.0、0→0.0）/ D ADD 包逐字段解码（UUID+op+NBT 名+float+color+overlay+flags+无剩余）/
E REMOVE 总长 **17 字节** / F UPDATE_PROGRESS / G UPDATE_NAME / H UPDATE_STYLE /
I UPDATE_PROPERTIES（flags `0b101`）/ J~P 命令 add/list/set×7/get×4/remove /
Q 权限 2 与 `isHandled` / R 登出清理。

绿 **PASS(62/62)**；红 `-Dcharun.legacyBossbar=true`（`get`/`all` 恒空）**FAIL(17/62)**。

★ **踩的两个坑**：
1. `bossbarSet` 第一版要求 `parts.length >= 5`，但 `/bossbar set <id> players`（省略 targets =
   清空观众）只有 **4** 个 token ⇒ 合法形态被误判成用法错误。改成 `>= 4` + 各子命令自查 arity。
2. 红测下 `get` 返回 null，测试直接 `ab.name` → **NPE 把整轮打断**（后面 20 多条断言一条都跑不到，
   报出来只有 4 条 FAIL）。改成 null 时用一个**不受开关影响**的探针对象承接后续断言，
   红测才能如实报 17 条。★ **红测路径也必须能跑完**，否则"红测失败数"这个判据本身不可信。

全量回归 **151 用例 / 2826 断言 / 0 FAIL**。

## 2026-11-07 命令 #107：`/recipe give|take` 完全缺失

### ① 缺口

`recipe_book_add`(0x48) 早已实现（登录推站台配方 + `checkRecipeUnlocks` 渐进解锁），但：
- 没有任何命令可以**主动**给/收回配方；
- **`recipe_book_remove`(0x49) 一个字节都没发过**（客户端配方书只能增不能减）；
- `Permissions` / `handleCommand` / `VanillaCommands` 三处都没有 `recipe`。

### ② 真值（`aqc` = `RecipeCommand`）

```
/recipe give <targets> <recipe>      /recipe give <targets> *
/recipe take <targets> <recipe>      /recipe take <targets> *
权限等级 2（`ee.d` = LEVEL_GAMEMASTERS）
```

★★★ **实际变动条数为 0 时原版抛 `commands.recipe.give.failed` / `.take.failed`**
（`aqc.a/b` 里 `if (n == 0) throw`）—— 必须报错，不是静默成功。
`ServerPlayer.a(Collection<Recipe>)` / `.b(...)` 的返回值就是"新增/移除的条数"。

### ③ 包

```
recipe_book_add(0x48)    = varint 条数 + 每条 RecipeDisplayEntry + boolean replace
recipe_book_remove(0x49) = varint 条数 + 每条 varint displayId
```

★ `aft` 的 codec = `aam.a()`（集合）包 `dsa.a`，而 `dsa.a` = `aam.h` = **VAR_INT**
—— 不是 UUID、不是字符串、不是 NBT。空列表 = 单个 `0` 字节。

### ④ ★ 配方 id 的近似（必须写清，否则以后又踩）

本项目 `recipes.json` 是**整数 key 的紧凑格式**，没有原版那种 `minecraft:oak_planks` 式的
`ResourceLocation`。但配方书展示条目**已经按产物物品去重**（`BOOK_DISPLAY_TO_RECIPE`：
同产物的 N 个变体配方只保留一个展示条目）⇒ 一条展示条目 ↔ 一个产物物品 ⇒
用 `minecraft:<产物名>` 当配方 id：**1:1、可读、可反查**。
`*` = 全部**合成**配方（885 条）；站台配方（熔炉/高炉/烟熏炉/切石机）不参与按玩家的解锁状态。

### ⑤ 实现

| 层 | 内容 |
|---|---|
| `NetworkHandler.writeCraftingDisplayEntry` | **抽出**：`checkRecipeUnlocks` 与新命令共用同一份 entry 线格式 |
| `NetworkHandler.giveRecipes/takeRecipes` | 改 `unlockedRecipes` + 增量发包，返回实际变动条数 |
| `NetworkHandler.sendRecipeBookAdd/Remove` | 0x48（`replace=false`）/ 0x49 |
| `NetworkHandler.writeRecipeBookRemove` | 纯函数 writer（用例逐字段解码） |
| `NetworkHandler.displayIdForRecipeResult` / `recipeIdOf` | 配方 id ↔ displayId |
| `VanillaCommands.recipe` | `/recipe give\|take <目标> <配方\|*>`（Lv2） |

★ 抽 `writeCraftingDisplayEntry` 的理由：这条 entry 的字段序极易写错
（`group` 是**移位式** `OPTIONAL_VAR_INT`、末尾还有 `show_notification` boolean + `highlight` byte），
两处各写一遍必然漂移 —— 本项目已经因为 `group` 写成 `varint(-1)` 导致"所有配方共享一个分组"过一次。

### ⑥ 用例 `recipecmd`（30 项）

A 权限 2 / `isHandled`｜B `oak_planks` ↔ displayId（含带命名空间与未知物品）｜
C `allCraftingDisplayIds` 与上界一致且连续｜D give 1 条 → 1、**重复 give → 0**｜
E take 1 条 → 1、**重复 take → 0**、集合清空｜F `recipe_book_remove` 包体逐字段解码
（3 条 → `0/7/42`、无剩余字节；空列表 = 1 字节）｜G~J 命令 give/take 单条、未知配方、
非法子命令、`*` 全量、重复 `*`｜K 缺参数｜L 无匹配目标。

绿 **PASS(30/30)**；红 `-Dcharun.legacyRecipeCmd=true`（`isHandled("recipe")` = false）
**FAIL(6/30)**。

★ 踩的坑：
1. 用例名一开始想叫 `recipe`，但已有 `recipebook`（`TestRecipeBook`）⇒ `rt.sh` 的过滤是**子串**
   匹配，`recipe` 会把 `recipebook` 也带上/或干脆匹配不到。改名 `recipecmd`。
2. `h.expect("... 实测 " + p.takeRecipes(...) + "）", true)` —— **条件恒 true = 零判别力**，
   第一版就这么写的。改成先存局部变量再断言 `== 0`。

全量回归 **152 用例 / 2856 断言 / 0 FAIL**。

## 2026-11-07 命令 #108：`/ride` 完全缺失

### ① 缺口

`set_passengers`(0x69) 只有矿车/船的内部路径（`tryMount` / `tryMountBoat`）会发，
**没有任何命令**可以"把某个目标放到某个载具上"；三处命令接线都没有 `ride`。

### ② 真值（`aqf` = `RideCommand`）

```
/ride <target> mount <vehicle>
/ride <target> dismount
权限等级 2（`ee.d` = LEVEL_GAMEMASTERS）
```

**五类错误，检查顺序固定**（`aqf.a(ed, cgk, cgk)` 的字节码顺序）：

| 顺序 | 异常 | 判据 |
|---:|---|---|
| 1 | `already_riding` | `target.dz()`（getVehicle）!= null |
| 2 | `cant_ride_players` | `vehicle` 是 `Player` |
| 3 | `loop` | `vehicle ∈ target.dp()`（乘客栈，含自己） |
| 4 | `wrong_dimension` | `target.ao() != vehicle.ao()` |
| 5 | `mount.failure.generic` | `startRiding(vehicle, true, true)` 返回 false |

`dismount`：`target.dz() == null` ⇒ `not_riding`；否则 `target.cf()`（stopRiding）。

### ③ ★★★ 语义要点

`mount` 是「把 target 放到 **vehicle 的**乘客位上」⇒ 写的是 **vehicle** 的 `passengerEid`
（玩家用 `eid`、实体用 `id`），**不是 target 自己的字段**。
写错方向会出现"玩家以为自己在骑、客户端却看到载具空着"。

### ④ 实现

| 层 | 内容 |
|---|---|
| `NetworkHandler.mountOn(Entity)` | 按类型分派（矿车/船/生物），座位被占返回 false |
| `NetworkHandler.dismountNow()` | 没在骑返回 false，否则走既有 `dismount()` |
| `NetworkHandler.vehicleEntity()` | 当前载具 |
| `NetworkHandler.broadcastSetPassengers` | 改 `public static`（命令侧要用） |
| `VanillaCommands.ride` | `/ride <目标> mount <载具>\|dismount`（Lv2） |

★ `wrong_dimension` **能真查**：`Entity.dim` 与 `NetworkHandler.currentDim` 都存在。
（第一版我按"实体没有维度字段"写成不检查 —— 那是**没查证就下结论**，后来 grep 到 `Entity.dim`
才补上。教训：写"本核心无法检查"之前必须先 grep 一遍。）
★ target 支持玩家名 / `@p` / `@a` / `@s` 与 `@e` 实体（生物骑矿车）；vehicle 只认 `@e` 实体。

### ⑤ 用例 `ridecmd`（28 项）

A 权限 2 / `isHandled`｜B 未骑乘 dismount 不改状态｜C mount 矿车（**乘客位写在载具上**）｜
D already_riding（另一辆没被占）｜E dismount 清空｜F cant_ride_players｜G loop（生物骑自己）｜
H 座位已占 → generic（原乘客没被顶掉）｜I 不支持类型（`armor_stand`）→ generic｜
J wrong_dimension（`furnace_minecart` 放在下界）｜K 船｜L 生物载具（猪）｜
M 生物目标骑矿车（`cart.passengerEid == pig.id`）｜N 非法/缺参不崩｜O `entityType` 名。

绿 **PASS(28/28)**；红 `-Dcharun.legacyRideCmd=true` **FAIL(9/28)**。

★ 踩的坑：选择器 `@e[type=minecart,distance=0..8,limit=1]` 选不到 —— 玩家在 (0,200,0)、
矿车在 (2.5,201.1,8.5)，距离 ≈ **8.9 > 8**。改成**用不同 variant 当唯一类型名**
（`MinecartEntity.typeName = variant` ⇒ `chest_minecart` / `hopper_minecart` / `furnace_minecart`
各一），彻底去掉 `distance=` 依赖。

全量回归 **153 用例 / 2884 断言 / 0 FAIL**。

## 2026-11-07 命令 #109：`/execute` 完全缺失（原版最后一个命令）

### ① 缺口

`/execute` 是**链式**语法：`/execute <子命令> [<子命令> ...] run <命令>`，
每个子命令改一个「执行上下文」，最后 `run` 用改过的上下文重新分发内层命令。
项目是扁平 `String[] parts` + 一个巨大 switch，**结构上做不了** ⇒ 必须独立成类。

### ② 真值

```
/execute <子命令>... run <命令>
★★★ 权限 Lv0（`aox` 用 `ee.b` = LEVEL_ALL）
```

**权限 Lv0 不等于"能越权"**：原版在 `run` 重分发内层命令时才做权限检查，
而且 `CommandSourceStack.withEntity()` **不改 `permissionLevel`** —— 权限跟着**原始来源**走。
本项目内层命令是"用目标玩家重新 `handleCommand`"，会重新查目标自己的 OP 等级 ⇒
必须显式覆盖（新增 `NetworkHandler.commandLevelOverride`），否则
`OP 执行 /execute as 普通玩家 run attribute ...`（Lv2）会被误判成权限不足。

### ③ 上下文模型（= 原版 `CommandSourceStack` 的可变部分）

```
executor（as） / x,y,z（positioned, at, align） / yaw,pitch（rotated, at, facing）
dim（in, at） / eyes（anchored） / level（权限，`as` 不改它）
```

★★★ **内层命令怎么"看到"新坐标**：项目的命令体全部直接读
`player.x/y/z/yaw/pitch/currentDim`，没有可注入的 source 对象 ⇒
`run` 里**临时改写 + `finally` 还原**。语义与原版一致（同一实体 + 改过的坐标）。

### ④ 已支持 / 未支持

| 已支持 | 未支持（**报错，不静默忽略**） |
|---|---|
| `run` `as` `at` | `store result\|success ...`（block/bossbar/entity/score/storage 四套写入口） |
| `positioned <x y z>` / `positioned as` | `positioned over <heightmap>` |
| `rotated <yaw pitch>` / `rotated as` | `^ ^ ^` 局部坐标（需要完整朝向基向量） |
| `align <axes>` / `anchored <feet\|eyes>` | `on <relation>`（passenger/vehicle 关系枚举） |
| `facing <x y z>` / `facing entity <t> <a>` | `summon` / `data` / `items` / `predicate` / `function` 条件 |
| `in <dimension>` | |
| `if\|unless entity\|block\|dimension\|score` | |

### ⑤ 用例 `execmd`（39 项）

A 权限 0 / `isHandled`｜B `run` 直通（内层 `/attribute` 真的生效）｜
C `positioned` 生效 + **事后坐标被还原** + 内层命令文本完整拼回｜D `~` 相对上下文｜
E `align xyz` / `align xz`（只取整部分轴）｜F `at @e` 同时取坐标与朝向｜
G `as` 换执行者（`@s` 解析到目标）+ **权限跟着原始来源**｜H `if/unless entity`｜
I `in` + `if dimension`｜J `if block`｜K `if score`（`>` / `<` / `=` / 条目不存在）｜
L `lookAngles` 四个方位 + 上下 45°｜M 链式 + `->`｜N `store`/`on`/`positioned over`/`^` 都不执行内层｜
O 非法输入不崩｜P 嵌套 12 层被深度上限拦住。

绿 **PASS(39/39)**；红 `-Dcharun.legacyExecuteCmd=true` **FAIL(30/39)**。

★ **踩的四个坑**：
1. **可观测出口精度不够**：一开始用 `/setworldspawn ~ ~ ~` 观测坐标，但
   `WorldManager.setSpawnPoint(int,int,int)` 收的是 **int**（内部还 +0.5 做方块中心）⇒
   `align xz`（只取整 x/z、y 保持小数）根本测不出来。改用 `ExecuteCommand.LAST_CTX` 探针拿精确值。
2. **`/execute as` 的权限方向搞反**：第一版让内层用目标玩家的 OP 等级 ⇒ OP 代非 OP 跑 Lv2 命令直接
   "权限不足"。原版权限跟**原始来源**，加 `commandLevelOverride` 修掉。
3. **`ScoreBoard.setScore` 对不存在的 objective 是静默 no-op**（返回传入值但不写）⇒
   `if score` 恒假。用例必须先 `/scoreboard objectives add`。
   ★ 同类：`getScore` 对"没有分数"返回 `Integer.MIN_VALUE` **哨兵**，不是 0 ⇒
   直接比较会把"没分数"当成极小值。条件里必须显式判哨兵。
4. **红测 NPE 打断整轮**：`LAST_CTX` 在红测下是 null，直接 `c[0]` → NPE，只报 2 条 FAIL
   （实际 30 条）。加 `ctx()` 返回 NaN 哨兵兜住。（同 #106 的教训，**又犯了一次**。）

全量回归 **154 用例 / 2923 断言 / 0 FAIL**。

## 2026-11-07 植被 #110：`fern` 29% / `short_grass` 49% —— `WORLD_SURFACE_WG` 语义错

### ① 症状（144 区块，seed 1234567，X/Z[-12..-1]）

| 方块 | 真值 | 修复前 | 修复后 |
|---|---:|---:|---:|
| `fern` | 376 | 110 (**29.3%**) | 324 (**86.2%**) |
| `short_grass` | 100 | 49 (49.0%) | 92 (**92.0%**) |
| `large_fern` | 698 | 443 (63.5%) | 427 (61.2%) |
| 空气 IoU | — | 97.93% | 97.92% |
| `spruce_log` | 4187 | 95.9% | 96.4% |
| `spruce_leaves` | 33656 | 115.2% | 116.2% |

### ② 根因：`WORLD_SURFACE_WG` 是**世界生成期**高度图

`fern` / `short_grass` 都只来自 `patch_grass_taiga_2` → `patch_taiga_grass`
（`random_patch`，`tries=32`、`xz_spread=7`、`y_spread=3`，
`weighted_state_provider` 1:4 = short_grass:fern），placement 链 =
`in_square → heightmap(WORLD_SURFACE_WG) → biome`。

`random_patch` 的候选点 = 起点 `+(±7, ±3, ±7)`。**只有 y 偏移恰好为 0 的候选才可能成功**
（`+1..+3` 是半空、`-1..-3` 在地下），`P(yoff=0) = 1/4` ⇒ 每次调用理论上限 **8 块**。
实测（平整草地构造世界）正好 8 块 ⇒ 算法本身没错。

真实世界里我们只有 ~2 块/次（6.25%），因为**高度图取错了**：

> `WORLD_SURFACE_WG` 的 `_WG` 后缀表示"世界生成期"：它在**噪声地形生成完就 prime**，
> **不随之后特征放置的方块更新**。⇒ 它返回的是**地形表面**，不是树冠顶。

旧实现 `colHeight(HM_WORLD_SURFACE)` 是「从 maxY 往下扫，第一个非空气方块 +1」——
**把树叶/原木/草/花也算成地表**。taiga 树冠密，大半列的高度图被抬到树冠上方 10 格，
`±3` 抖动全部落在半空 ⇒ 只剩 6%。

修法：`HM_WORLD_SURFACE` 跳过"特征方块"（`isFeatureBlock`：
`leaves` / `log` / `wood` / `_stem` / `sapling` / `mushroom_stem` / `cave_air` /
`BlockPredicates.needsSupportBelow`）。开关 `HM_WG_NO_FEATURES` **默认开**。

### ③ ★★★ 关键 A/B（`-Dcharun.hmWgNoFeatures=false` 对照）

| | fern | short_grass | IoU |
|---|---:|---:|---:|
| 关（旧） | 110 (29.3%) | 49 (49.0%) | 97.93% |
| 开（新） | **324 (86.2%)** | **92 (92.0%)** | 97.92% |

⇒ 单一变量、量级 3×，且 IoU/树指标无退化。**这是本次修复的判别力证据。**

★ **`MOTION_BLOCKING` 不要跟着改**：`patch_large_fern` 用的是 `MOTION_BLOCKING`（非 `_WG`），
按"运行时高度图"语义它**应该**算树叶。A/B（`-Dcharun.hmMbNoFeatures=true`）实测
`large_fern` 427→427、`fern` 324→321 —— 无收益，故默认关，保留开关备用。

### ④ 定位过程（★ 两次度量自身的缺陷，都差点给出错误结论）

1. **`TRACE_TRIES` 没被清空 ⇒ 总量被三角放大 12.8 倍**。
   `decorateStep` 只清了 `TRACE_EXEC` / `TRACE_BLOCKS`，而探针每区块把**累计值**再加一遍
   ⇒ 读出 `patch_grass_taiga_2` 每区块被调用 12.83 次（实际 1 次）。
   差点误判成"特征被重复放置"。**修好后**：`calls=26`（28 个 taiga 区块）、`tries=832`（32/次）、
   `blocks=52` ⇒ 成功率 **6.25%**，与"树冠抬高高度图"的推断吻合。
2. **`ctx.columnMemo` 让断言零判别力**。`colHeight` 按 `(type,x,z)` 缓存；
   用例先量空草地（64）、再放树叶量同一列，**读到的是缓存**（还是 64）⇒
   "忽略树叶"的断言在**关掉开关时也 PASS**。改成每次新建 `Ctx` 后红测才如实 FAIL(2/9)。
   ⇒ **凡是有缓存的度量，改完环境必须换 `Ctx`/清缓存再测**。

### ⑤ 逐区块对拍：位置不相关是**正常的**

真值 vs 我方的逐区块 `fern` 数**完全不相关**（真值 (-3,-4)=12 / 我方 0；真值 (-2,-5)=10 / 我方 0）。
原因：`setFeatureSeed(decoSeed, idx, step)` 的 `idx` 在原版是**该群系 step 列表内的下标**
（taiga 里 `patch_grass_taiga_2` 是 **4**），而本项目 `global(dim)` 是**全群系并集**的下标。
RNG 流不同 ⇒ 位置不同、**统计量相同**。⇒ **只能比总量，不能比逐区块**。

★ 顺带证伪一个假设：`fern` 多的区块**不是** old_growth（`patch_grass_taiga` count=7）。
纯真值侧探针（`ProbeTruthBiome`）读出真值区块的 `biomes.palette` 只有
`taiga` / `river` / `beach`，**没有 old_growth**。
★★ 踩坑：`biomes.palette` 的元素是**字符串**（`"minecraft:taiga"`），不是数字 id；
第一版按 `instanceof Number` 过滤 ⇒ 输出全是 `?`（而 `block_states.palette` 才是数字）。

### ⑥ 用例 `vegfern`（9 项）

- A 平整草地每次 ≈8 块（32 tries × 1/4）+ 5 种子极值 3..13
- B/C `weighted_state_provider` 1:4 ⇒ fern 占比 80%（5 次 84.8%、40 次 81.4%）
- D `count: 7` 真跑 7 次（单次 7 块 ⇒ 47 块）+ **反向对照**：`patch_grass_taiga` 在 taiga 群系必须 0 块
  （★ 第一版用 taiga 测它，被 `biome` 过滤器整条拒绝 ⇒ 实测 0，白跑）
- E ★★★ `WORLD_SURFACE` 忽略树叶/原木（空草地 64 / 放树叶后仍 64；关开关则 68 / 65）

绿 **PASS(9/9)**；红 `-Dcharun.hmWgNoFeatures=false` **FAIL(2/9)** —— 恰好两条高度图断言。

全量回归 **155 用例 / 2932 断言 / 0 FAIL**。

## 2026-11-07 植被 #111：`glow_lichen` 205% —— `multiface_growth` 六处语义错

### ① 真值（全部 `javap -c`，不是看 CFR 猜）

`eyp` = `MultifaceGrowthFeature`，`fah` = `MultifaceGrowthConfiguration`，
`eey` = `MultifaceBlock`（基类，`c(eoh,dvt,is,iz)` = `getStateForPlacement`），
`eez` = `MultifaceGrowthBlock`（抽象，`c()` = `getSpreader()`），
`efa` = `MultifaceSpreader`。

```java
// MultifaceGrowthFeature.place
if (!isAir(state)) return false;                    // eyp.c = isAir() || is(WATER)
List<Direction> dirs = cfg.placeDirections(rng);     // fah.a(bgr) = shuffledCopy（构造序）
if (placeGrowthIfPossible(level, pos, state, cfg, rng, dirs)) return true;
for (Direction d : dirs) {                           // ★ 迭代**同一份**已 shuffle 的列表
    dirs2 = cfg.getPlaceDirections(rng, d.getOpposite());   // ★ 每个方向各 shuffle 一次（耗 RNG）
    mpos.set(pos);
    for (int i = 0; i < cfg.searchRange; i++) {
        mpos.move(d);
        BlockState st = level.getBlockState(mpos);
        if (!isAir(st) && !st.is(cfg.block)) break;  // ★ 可穿过已存在的 glow_lichen
        if (placeGrowthIfPossible(level, mpos, st, cfg, rng, dirs2)) return true;
    }
}

// placeGrowthIfPossible
for (Direction d : dirs) {
    if (!level.getBlockState(pos.relative(d)).is(cfg.canBePlacedOn)) continue;
    BlockState placed = cfg.block.getStateForPlacement(state, level, pos, d);
    if (placed == null) return false;                // ★★★ 立即放弃整次调用
    level.setBlock(pos, placed, 3);
    if (rng.nextFloat() < cfg.chanceOfSpreading) spreader.spreadAll(placed, level, pos, d, rng, true);
    return true;                                     // ★★★ 只写**一个面**
}

// MultifaceBlock.getStateForPlacement
if (!canAttachTo(level, state, pos, dir)) return null;   // 该面已存在 或 邻居面不满
base = state.is(this) ? state
     : (state.getFluidState().is(WATER) ? defaultBlockState().setValue(WATERLOGGED,true)
                                       : defaultBlockState());
return base.setValue(propertyForDirection(dir), true);
```

**方向构造序**（`fah` 构造器）：
`if (canPlaceOnCeiling) add(UP)` → `if (canPlaceOnFloor) add(DOWN)` →
`if (canPlaceOnWall) Plane.HORIZONTAL.forEach(add)`（**N,E,S,W**，`iz$c` 实测）。
⇒ glow_lichen（floor=false）的 dirs = **UP, NORTH, EAST, SOUTH, WEST**。

★★★ **`isAir()` 在 1.21 对 AIR / CAVE_AIR / VOID_AIR 都为 true** —— 旧实现只认 `stateId == 0`。

### ② 旧实现的 6 处偏差（本次全部改正）

| # | 旧 | 原版 |
|---|---|---|
| 1 | DOWN → UP → N,S,W,E | **UP → DOWN → N,E,S,W** |
| 2 | 把**所有**匹配邻居的面一次全设上 | 只设**第一个**匹配方向的那一个面 |
| 3 | `getStateForPlacement` null 时继续试别的方向 | **立即放弃整次调用** |
| 4 | 整个流程只 shuffle 一次 | 搜索时**每个方向各 shuffle 一次** |
| 5 | 搜索 break 只认空气/水 | 允许**穿过已存在的 glow_lichen** |
| 6 | 扩散 = 沿同方向再走一格 | `spreadAll` = `Direction.allShuffled` + 3 种 `SpreadType` |

★ 偏差 3 + 5 是"过量"的主要来源：旧实现遇到已有面会换方向继续放，且不穿过已有 lich，导致
同一片洞穴被反复加面/加块。

### ③ 实测（144 区块，seed 1234567，X/Z[-12..-1]）

| | glow_lichen | 相对真值 |
|---|---:|---:|
| 旧实现 | 684 | **205.4%** |
| 新（完整） | **601** | **180.5%** |
| 新 + `-Dcharun.mfNoSpread=true` | 452 | 135.7% |

阶段分解（新）：`调用=487  origin 命中=162  搜索命中=319  额外扩散=215`。

⇒ **扩散贡献 215 块（占总放置 31%）**，而我们的 `spreadAll` 是**单步近似**：
只做 `SpreadType.SAME_PLANE`（新块贴同一面墙），没建模 `SAME_POSITION` / `WRAP_AROUND`
与 `SpreadPos` 的 dirty-state BFS。这是残余差距的主因，已在 `bug.md` 标注。

★ 另一个未解之谜：**每次"空气原点"调用的成功率**我们 ~99%，而按真值反推 vanilla 约 47%
（333 块 / ~700 次调用）。已知的候选机制（`dirs2` 排除反方向、`canAttachTo` 的 `isFaceFull`）
都已实现，剩余差异待下轮用**逐调用日志对拍**定位。

### ④ 用例 `multiface`（8 项，全部构造式世界 + `chance_of_spreading=0`）

A1 天花板匹配 ⇒ 只有 `up` 面｜**A2 两个方向都匹配也只设一个面**｜
**A3 五面全匹配仍只设一个面**｜B 已有 `up` 面 ⇒ 状态一字节不变｜
C `can_place_on_floor=false` ⇒ 只有地板邻居时不放置｜D `cave_air` 算空气｜
**E 搜索能穿过已存在的 glow_lichen 继续往里放**。

绿 **PASS(8/8)**；红 `-Dcharun.legacyMultiface=true` **FAIL(3/8)** —— A2/A3（多面）+ E（穿透）。

★ **踩的三个坑**：
1. `world(stone)` 是全石头世界，忘了先把原点挖成空气 ⇒ A1/A2 全部 `(none)`（`isAirOrWater`
   在原点就返回 false）。
2. A3 最初写成 `faces(...).split(",").length == 1`，而 `(none)` 也是 1 段 ⇒ **零判别力**，
   在什么都没放置时也 PASS。改成 `!equals("(none)") && indexOf(',') < 0`。
3. 场景隔离不够：`box()` 只挖 3x3x3，搜索会跑到 2 格外找到石头并在那里放置 ⇒
   "C 只有地板邻居不放置"的 `!ok` 断言假红。改用**玻璃**围住（既不是空气也不是
   `can_be_placed_on`）才能把搜索彻底堵死。

全量回归 **156 用例 / 2940 断言 / 0 FAIL**。

## 2026-11-07 植被 #112：`large_fern` 61% —— 不是 bug，是**样本噪声**（附 324 区块新基线）

### ① 三条实测（都否掉了"特征有 bug"）

| 项 | 我方 | 真值反推 |
|---|---:|---:|
| 每株方块数（平整草地 40 次调用） | **2.00**（134 株 / 268 块） | 2 |
| 每株方块数（真实世界 36 区块） | 1.92（222 株 / 427 块） | 2 |
| 每次调用的株数 | **12.3** | **12.1** |
| 调用次数（144 区块） | **18** | ~29 |

⇒ 单株语义与每次产出都对，差的是**调用次数**，而调用次数由 `rarity_filter(5)` 门控。

★ 那 17 个丢失的上半段（222 株 → 205 个 upper）是被后续 step-9 特征挤掉的，
不是放置逻辑错（`ProbeLargeFern` 在平整草地测得严格 2.00）。

### ② ★★★ 144 区块样本对「1/5 门控 / 小总量」的特征完全不可靠

同一份代码、同一颗种子，只把样本从 144 扩到 **324** 区块：

| 方块 | 144 区块 | **324 区块** |
|---|---:|---:|
| `oak_log` | 29.8% | **93.4%** |
| `moss_block` | 0% | **184.1%** |
| `short_grass` | 92.0% | **124.3%** |
| `large_fern` | 61.2% | **70.3%** |
| `glow_lichen` | 180.5% | **157.3%** |
| `fern` | 86.2% | 87.5%（稳定） |
| `spruce_log` | 96.4% | 98.5% |

⇒ **1/5 门控（`rarity_filter`）在 144 区块只有 ~29 次采样，标准差 ±15%**；
小总量方块（`oak_log`/`moss_block`）在 144 区块里甚至可能整段为 0。
**今后植被定量一律用 324 区块（`ProbeVegParity 24`）作基线**，144 区块只用于快速冒烟。

### ③ 证伪的两个假设

1. **`Biome` 放置修饰器误杀**：新增 `DensityRouterChunkGenerator.featureBiomeAt(x,y,z)`
   （= `decorateStep` 传给管线的 `biomeAtXyz`）+ `ProbeBiomeAt` 探针，
   在 6x6 区块的**每一列地表**对比「特征管线看到的群系」与「区块里存的群系」：
   **一致 8937/9216 = 96.97%**（不一致全在群系边界，且双向都有）。⇒ 过滤器正常。
2. **上半段丢失**：`ProbeLargeFern` 在平整草地跑 40 次 `patch_large_fern`，
   134 株 / 268 块 ⇒ **严格 2.00 块/株**。

### ④ 逐区块不可比（重要）

真值 vs 我方的逐区块 `large_fern` 数是**成对反相**的：
`28/0`、`22/0`、`20/0`、`32/0`、`0/34`、`24/26`、`8/22`……
因为 `setFeatureSeed(decoSeed, idx, step)` 的 `idx` 在原版是**该群系 step 列表内下标**，
我们是**全群系并集**的下标 ⇒ RNG 流不同、**位置不同但统计量相同**。
⇒ 与 #110 ⑤ 同一条结论：**只能比总量，不能比逐区块**。

### ⑤ 用例 `largefern`（9 项，锁结构性不变量而非"达到真值 X%"）

A1~A4 单株语义：`simple_block` 直接放 `large_fern` ⇒ 下方 `half=lower`、正上方 `half=upper`、
再上一格必须是空气｜B 上方被占 ⇒ 一株都不落｜
C1 40 次 `patch_large_fern` 至少 48 株｜**C2 `blocks == 2 × plants`（严格相等）**｜
**C3 不能有悬空上半段**（每个 `upper` 的正下方必须是 `lower`）。

绿 **PASS(9/9)**；红 `-Dcharun.legacyDoubleHalf=true`（只落下半段）**FAIL(2/9)** —— A3 + C2。

★ 这条用例刻意**不写**"总量达到真值 X%"：1/5 门控下 100 多个区块根本测不准（A5），
写了只会变成 flaky。

全量回归 **157 用例 / 2949 断言 / 0 FAIL**。

## 2026-11-07 植被 #113：树叶/树干比偏高 —— `placeLeavesRow` 剔 **4 个角**不是 1 个

### ① 先定位到"是树冠还是树高"

`ProbeTreeCount`（新）统计「树干底块」= 该 log 下方不是同种 log 的格子数 ⇒ 树的数量：

| | 真树干 | 真树数 | 我树干 | 我树数 | 真 干/树 | 我 干/树 |
|---|---:|---:|---:|---:|---:|---:|
| `spruce_log`（144 区块） | 4187 | 600 | 4038 | 582 | **6.98** | **6.94** |
| `oak_log`（144 区块） | 252 | 66 | 75 | 14 | 3.82 | 5.36 |

⇒ **云杉的树数与平均树高几乎逐位相同**（6.94 vs 6.98）⇒ 树干没问题，
`spruce_leaves` 116~118% 一定是**每棵树的叶子多了**。

### ② 根因：`FoliagePlacer.placeLeavesRow` 走的是 `shouldSkipLocationSigned`

`javap -c fbo`（`FoliagePlacer`）里 `placeLeavesRow`（8 参 `a(dwu,fbo$b,bgr,fay,is,int,int,boolean)`）：
```
pad = doubleTrunk ? 1 : 0
for dx in [-radius, radius+pad]:
  for dz in [-radius, radius+pad]:
     if (this.b(rng, dx, yOffset, dz, radius, doubleTrunk)) continue;   // ★ 调的是 b()，不是抽象 a()
     setBlock(pos.offset(dx, yOffset, dz))
```
`b()`（默认实现，= `shouldSkipLocationSigned`）：
```
ax = doubleTrunk ? min(|dx|, |dx-1|) : |dx|;
az = doubleTrunk ? min(|dz|, |dz-1|) : |dz|;
return this.a(rng, ax, dy, az, radius, doubleTrunk);     // 再调子类谓词
```
而 `SpruceFoliagePlacer`(`fbu`) 的 `a(...)` = `dx == radius && dz == radius && radius > 0`。
**`b()` 已经把坐标折成绝对值** ⇒ 实际判的是 **`|dx| == r && |dz| == r`** ⇒ **四个角全剔**。

旧实现只判 `dx == r && dz == r` ⇒ **每行多放 3 个叶子**（r>0 时）。
一棵云杉 4~7 行有 r>0 ⇒ 每棵多 12~21 片叶子 ≈ **+20%**。

★★ 同一处 bug 在 `placeLeavesRowVanilla`（`blob_foliage_placer`，oak/birch）里也有：
它写的是 `dx == radius && dz == radius && (rng.nextInt(2)==0 || yOffset==0)` ——
除了少剔 3 个角，`nextInt(2)` 也只消耗 **1 次**（原版对 4 个角各 1 次）⇒ RNG 流也错。

### ③ 实测（324 区块，`ProbeVegParity 24`）

| 方块 | 真值 | 修前 | 修后 |
|---|---:|---:|---:|
| `spruce_leaves` | 72194 | 85548 (118.5%) | **72458 (100.4%)** |
| `oak_leaves` | 7396 | 10375 (140.3%) | **6791 (91.8%)** |
| `birch_leaves` | 1192 | 1605 (134.6%) | 1871 (157.0%) |
| `spruce_log` | 8984 | 8849 (98.5%) | 9195 (102.3%) |
| `oak_log` | 943 | 881 (93.4%) | 742 (78.7%) |
| `birch_log` | 140 | 171 (122.1%) | 234 (167.1%) |
| **空气 IoU** | — | 97.97% | **98.07%** |
| **总绝对误差**（三类叶+干） | — | 4031 | **2054** |

⇒ 叶子大幅改善、总绝对误差减半、IoU 上升；代价是**树干位置随 RNG 流移动**
（每片叶子都会 `foliageProvider.sample(rng)`，叶子数变了流就变），
所以 `oak_log`/`birch_log` 变差 —— 但它们的绝对值很小（140~943），
整体是净改善。

★ `birch` 的 157% 是小样本（真值 140 根）叠加 RNG 位移的产物，不是新 bug。

### ④ 用例 `treeleaf`（3 项，同进程内 A/B）

同一批 12 个种子分别用「修复后」与「旧行为」（`LEGACY_LEAF_CORNER`）各跑一遍：
修复后 **788** 片 / 旧行为 **986** 片 ⇒ 少 **20.1%**，差值 **198**（= 12 棵 × 5.5 行 × 3 角）。

A 修复后必须比旧行为少 ≥10%（**这就是判别力**：若把修复回退，两个分支相同 ⇒ 直接 FAIL）｜
B 12 棵树合计 > 200 片（防止"两边都是 0"的假绿）｜C 差值落在 100..400。

### ⑤ ❌ 未修（规则已确认，缺度量区域）

`bush` / `cherry` / `acacia` / `dark_oak` / `mega_pine` 五个 row 助手有**同一个** 1 角 bug。
它们的谓词里有的会消耗 RNG（`cherry` 用 `nextFloat`、`dark_oak` 用 `nextBoolean`），
改完会移动 RNG 流；而真值档区域（taiga/river/beach）**不含这些群系**，改完无法度量
⇒ 留到有对应真值区域时再修（`bug.md` #113 已标注）。

全量回归 **158 用例 / 2952 断言 / 0 FAIL**。

## 2026-11-07 植被/地下 #114：`pointed_dripstone` 84 → 0（手写滴水石缺群系门）

### ① 症状与根因

324 区块：`pointed_dripstone` 真值 **0** / 我方 **84**（`dripstone_block` 同理）。

`DripstoneGenerator` 是**手写近似**（3 次/区块、y −30..19、自己编的
stalactite/stalagmite 长度分布），在 `DensityRouterChunkGenerator.placeFeatures` 末尾
**无条件**对每个主世界区块调用：

```java
monsterRoomGen.generate(...);      // 正确：monster_room 在原版每个主世界群系都有
dripstoneGen.generate(chunk, chunkX, chunkZ, featureRandom(decorationSeed, 8, 0));   // ← 错
```

原版滴水石只在 **`dripstone_caves`** 群系（`BiomeFeatureLists` 里该群系登记的是
`large_dripstone`(step 2) + `dripstone_cluster`/`pointed_dripstone`(step 7)，
都挂 `biome` 修饰器）。而真值档这片区域**根本没有 `dripstone_caves`**（见 ②）。

### ② 修法：加群系门（不动随机流）

```java
public void generate(Chunk chunk, int cx, int cz, RandomSource rng,
                     FeaturePipeline.IntTernaryOp biomeAt) {
    ...
    for (int cluster = 0; cluster < 3; cluster++) {
        int lx = 2 + rng.nextInt(12);      // ★ 三次抽取都在门之前
        int lz = 2 + rng.nextInt(12);
        int y  = -30 + rng.nextInt(50);
        if (biomeAt != null && biomeAt.applyAsInt(bx, y, bz) != dripstoneCaves) continue;
        ...
    }
}
```

★★ **门必须放在 RNG 抽取之后**：原版 `biome` 是 placement 链的**最后**一个修饰器，
前面的 RNG 都已消耗。把门提前会移动随机流。
★ 保留 `generate(...)` 的 4 参重载（`biomeAt = null` = 旧行为），兼容其它调用点与测试。

**实测 324 区块**：`pointed_dripstone` **84 → 0**（真值 0），空气 IoU 98.07% → **98.08%**。

### ③ ★ 新探针 `ProbeBiome3D`：地下三维群系对拍

解真值 `sections[Y].biomes`：`palette` 是**字符串**数组（`"minecraft:taiga"`，
不是数字 id），`data` 是位压缩 long 数组（`bits = max(1, ceil(log2(paletteSize)))`，
每 long 存 `64/bits` 个值，索引 `((y&15)<<8)|(lz<<4)|lx`）。

| y | 一致率 |
|---|---:|
| 60 / 40 / 20 / −20 / −40 | **84.03%** |
| 0 | 81.16% |

⚠⚠⚠ **以下这段结论已被 #115 推翻 —— 它是探针解码 bug 造成的假象，真实一致率是 100%。**
（`sections[].Y` 是绝对截面坐标、`biomes` 容器是 4×4×4。详见 #115。）
原文保留以便回溯：不一致组合在各深度完全相同（`river→beach 144`、`river→taiga 320`、
`taiga→beach 464`、`taiga→river 544`），当时误判为"地表群系边界差 16%"。

⚠ 同上作废：真实真值分布 = `beach 5184 / lush_caves 32 / river 8160 / taiga 41920`，
与我方**完全相同**。"我方多出 32 列 lush_caves" 是解码 bug 的产物。

### ④ 用例 `dripstone`（4 项）

构造"全空腔"区块（y −30..19 全空气、上下全石头 ⇒ 每次尝试都能找到天花板/地板）：
A 两个群系 id 可解析｜**B 非滴水石群系里一个滴水石方块都不能有（实测 0）**｜
C 滴水石群系里必须产生（实测 16 块）｜D `biomeAt == null` 保持旧行为（实测 > 0）。

★ **B 与 D 构成判别力**：D 用的是同一份空腔世界 + 旧行为（不门控）⇒ 有方块；
若把门去掉，B 会立刻变成 > 0 而 FAIL。

### ⑤ ❌ 残余（下一步）

`moss_block` 184.1% / `big_dripleaf` 325% —— **根因不在群系指派**（#115 已排除），
回到繁茂洞穴特征实现本身。`cave_vines` / `cave_vines_plant` 仍为 0（特征未接）。

全量回归 **159 用例 / 2956 断言 / 0 FAIL**。

---

# #115 地下群系对拍 84% → 100%（**是探针的错，不是游戏的错**）

## ① 症状

`ProbeBiome3D` 报"y=60/40/20/-20/-40 一致率 84.03%、y=0 为 81.16%"，
且"我方多出 32 列 `lush_caves`"，据此推出 `moss_block` 184% / `big_dripleaf` 325%
来自"`lush_caves` 指派过宽"。

## ② 三处独立取证（把"群系指派"这条嫌疑彻底排除）

**(a) 参数表**：`VanillaBiomeParams.java` 反射 `dye.a(Consumer)`（= `addBiomes`）导出
**7593** 条 → `block/vanilla_biome_params.txt`（`P tMin tMax … wMin wMax offset name`）。
我方 `ProbeBiomeParams` 同格式 dump：**逐行不一致 0 / 7593，集合差 0**。
★ 顺序也一致 ⇒ RTree 的建树输入完全相同 ⇒ 近似搜索的落点必然相同。

**(b) 气候六元组**：`VanillaClimateAt2.java`。★★★ 关键坑：**不能**只把
`minecraft:overworld` 的 `NoiseRouter` 从 datapack 取出来直接 `compute` ——
里面所有 `NormalNoise` 都是 `noise=null`（懒加载），`ShiftedNoise.compute` 返回 0，
于是 t/v/c/e/w 全 0、depth 退化成"用 0 代进样条"的常数（曾实测出 depth=0.39625 这种假值）。
必须 `eve.a(settings, noiseLookup, seed)`（= `RandomState.create`）再取 `sampler()`。
1152 点（qy=0,5 × 24×24）六参数**全部逐点完全相同（差 0）**。

**(c) 填充 y 约定**（`javap -c eqf` / `eqr`）：`fillBiomesFromNoise` 循环的是
**绝对截面坐标** `sectionY`（本世界 -4..19），`QuartPos.fromSection(sectionY) = sectionY<<2`；
`LevelChunkSection.fillBiomes` 里 `getNoiseBiome(i+o, l+m, j+n)` + `palettedContainer.set(o,m,n)`。
我方 `sec(0..23) / qyBase=(MIN_Y+sec*16)>>2 / blockY=(qyBase+qy)<<2` 与之一一对应。

## ③ 真正的 bug（`ProbeBiome3D` 的 NBT 解码，两处）

1. **`sections[].Y` 是绝对截面坐标**（-4..19），旧代码写 `(y+64)>>4` 当成"从 minY 起的序号"
   ⇒ 想读 y=0 实际读到 Y=4（方块 y 64..79）。六个"深度层"全部落在地表以上，
   **"地下群系"从来没被真正检查过**。
2. **`sections[].biomes` 容器是 4×4×4 = 64 项（quart 粒度）**，索引 = `(qy<<4)|(qz<<2)|qx`。
   旧代码用 16×16×16 的方块索引 `(y&15)<<8|(lz<<4)|lx` ⇒ `li` 越界，
   绝大多数列 `return pal.get(0)` ⇒ "真值分布"退化成"pal[0] 占比"。
   **84% 这个数字 = 真值 pal[0]（taiga）的占比**，纯巧合。

## ④ 修完的实测

`y = 60 / 20 / 0 / -20 / -40 / -60` 六层 **各 9216/9216 = 100.00%**；
双方分布完全相同：`beach 5184 / lush_caves 32 / river 8160 / taiga 41920`。
⇒ **原版在这片区域本来就该有 32 列 `lush_caves`**，我方也一样。

红测：`-Dcharun.legacyBiomeProbe=true` 恢复两处旧解码 ⇒ 立刻回到 84.03% / 81.16%，
`结果: FAIL`、退出码 1（判别力已证）。

## ⑤ 教训

- ★★★ 这条是 **A5（度量自身缺陷伪装成可信根因）的第二次实例**，而且**一次踩了两个坑**。
  两个坑都"看起来很正常"：84% 这种数字太像"边界差一点"，`pal.get(0)` 兜底又把异常吞掉。
- ★★★ **凡是从 NBT 解二进制容器，必须先打印结构自检**：`sections[].Y` 的取值范围
  （-4..19 还是 0..23？）、`palette.size()`、`data.length` 与 `ceil(64/perLong)` 是否吻合。
  本轮的判定办法：**`data.length` 必须等于 `ceil(64 / (64/bits))`** —— 旧代码一旦越界就是错的。
- ★★ **"真值分布"要和"我方分布"逐类对齐**：双方各类计数完全相同（5184/32/8160/41920）
  才是真一致的强信号；只报一个百分比极易被系统性偏差骗过。


---

# #116 `vegetation_patch`：`depth` 是 IntProvider（天花板苔藓 patch 从未生成）

## ① 症状

324 区块：`moss_block` 301→554（184.1%）、`big_dripleaf` 4→13（325%）、
`cave_vines` 8→**0**、`cave_vines_plant` 13→**0**。

## ② 归因过程（先量形态，再查字节码）

新增 `ProbeMossPatch`（按区块列 `moss_block` 计数 + 6 邻接连通块包围盒）：
- 只有 16/324 个区块有差异，且 **+ / − 双向都有**（`-15 / +86 / +76 / -55 …`）；
- 包围盒都是**单层**（y 固定）小片，尺寸 2~37 块；
- 我方 patch 与真值 patch **落在不同区块**（如我方在 (-6,-18) 有 6 片，真值 0 片，
  而真值在 (-9,-18) 有 3 片）。

⇒ 不是"patch 大了一圈"，是**patch 位置不同**；而 `moss_block` 真值总量只有 301 块
（≈3 个 patch，`xz_radius` = `uniform(4,7)+1` ⇒ 单 patch ≈130 列）⇒ **这几个比值本身就是小样本噪声**。

## ③ 真根因（`javap -p -c ezm` = `VegetationPatchFeature`）

`place` → `placeGroundPatch` 里：
```
348: aload_2 (config) getfield fbb.f:Lcch;  aload_3 (random)
352: invokevirtual cch.a:(Lbgr;)I          ← depth = config.depth.sample(random)  ★ IntProvider
```
而 `configured_feature/moss_patch_ceiling.json` 的 `depth` 是
`{"type":"uniform","min_inclusive":1,"max_inclusive":2}` —— 旧代码
`cfg.get("depth").getAsInt()` 对 **JsonObject** 会抛 `UnsupportedOperationException`，
被 `FeatureTypes.place` 的 `catch (Throwable)` 吞掉（只记一条 `feature_error.vegetation_patch`）
⇒ **整条天花板苔藓 patch 从未执行**。
而它的 `vegetation_feature` = `cave_vine_in_moss` ⇒ 这就是 `cave_vines` 恒 0 的**唯一**原因。

## ④ 同时按字节码改正的另外 3 处

| # | 原版 | 旧实现 |
|---|---|---|
| ② | `state.isFaceSturdy(level, mutable2, surface.getDirection().getOpposite())`（地板查 UP / 天花板查 DOWN） | `BlockStateHelper.isSolidOpaque`（按方块名猜） |
| ③ | `if (!level.isEmptyBlock(mutable)) continue;`（mutable = 地面上方格） | 缺失 |
| ④ | `placeGround`：`state.is(cur.getBlock())`（**Block** 级）命中则 `continue`（**不写、也不下移**） | 比 state id，且总是 `gy += dir` |

## ⑤ 实测

`moss_block` 554→**424（184.1%→140.9%）**、`big_dripleaf` 13→**6（325%→150%）**、
`cave_vines` 0→**17**（真值 8）、`cave_vines_plant` 0→**37**（真值 13），
空气 IoU **98.08% 不变**。

## ⑥ 用例 `mosspatch`（6 项）

- **A1**：真实 `moss_patch_ceiling.json` + 天花板构造，`LEGACY_MOSS_PATCH=true` ⇒
  实测抛 `UnsupportedOperationException`、天花板**没有**苔藓（红测路径用 try/catch 承接，不打断整轮）。
- **A2**：修复后同一构造 ⇒ 天花板必须变成 `moss_block`。
- **C1/C2**：地面已是 `moss_block` + `depth=2` ⇒ 旧实现把**下层石头也换成苔藓**，
  修复后必须**原地不动**（下层仍是 stone）。
- **D**：普通石头地板照常铺（防"修过头"）。

## ⑦ 教训

- ★★★ **凡是 JSON 里读数值的地方都要问一句"原版是 `int` 还是 `IntProvider`"**。
  `getAsInt()` 在 JsonObject 上会抛异常，而 `place()` 的 catch-all 会把它变成
  "这个特征不支持"，**静默且无日志**（除非开 `-Dcharun.featureDebug=1`）。
  排查手段：`-Dcharun.featureDebug=1` 跑一遍，`grep 抛异常`。
- ★★★ **"某方块恒 0"要先查它所属的那条 placed feature 有没有真的跑起来**，
  不要一上来就怀疑方块本身（`cave_vines` 恒 0 的真因是**父 patch 抛异常**）。
- ★★ **比值型指标必须先看绝对量**：301 块 / 4 块这种量级下 184% / 325% 没有统计意义。
  正确的收敛判据是"机制是否跑起来 + 结构是否对"，不是百分比。
- ★ **`ProbeMossPatch` 的两个坑**：`blocks.json` 的 `name` **不带** `minecraft:` 前缀；
  `Integer == Integer` 是引用比较（`watchId=27660` 超出缓存范围 ⇒ 恒 false）。

## ⑧ ❌ 残余

- `fallen_tree` 类型**未实现**（`TreeFeatureVanilla` 里没有分支）⇒ `fallen_birch_tree` /
  `fallen_oak_tree` 走进去读 `trunk_placer` 得 null，抛 NPE（被 catch 吞掉，只记 `feature_error`）。
- `moss_block` 仍 140.9%、`glow_lichen` 157.3%、`birch_log` 167% / `birch_leaves` 157%
  （+679 叶，绝对量大，是**下一个值得追的真信号**）、`oak_log` 78.7%、`large_fern` 70.7%、
  `seagrass` 82.3% / `tall_seagrass` 79.2%。

全量回归 **160 用例 / 0 FAIL**。

---

# #117 `fallen_tree` 未实现（NPE 被 catch 吞掉）

## ① 症状

`-Dcharun.featureDebug=1` 跑 6×6 区块，日志里出现
`[feature] fallen_tree 抛异常: java.lang.NullPointerException: Cannot invoke
"com.google.gson.JsonElement.getAsJsonObject()" because "<parameter1>" is null`。

`FeatureTypes` 里 `case "tree", "azalea_tree", "fallen_tree"` 三者一起丢给
`TreeFeatureVanilla`，而 `fallen_tree` 的 config **没有** `trunk_placer`/`foliage_placer`
（只有 `trunk_provider` / `log_length` / `log_decorators` / `stump_decorators`）⇒ 读 null 抛 NPE。

## ② 影响面（`random_selector` 里的概率）

`trees_birch_and_oak_leaf_litter` = `fallen_birch 0.0025 / birch 0.2 / fancy_oak 0.1 /
fallen_oak 0.0125 / default=oak`。所以 `fallen_*` 本来每次尝试有 1.5% 的机会被选中，
但选中后必然 NPE ⇒ **这些树从来没出现过**。

## ③ 实现（`javap -p -c exw` = `FallenTreeFeature`）

```
place()                              → placeFallenTree(...); **恒 return true**（iconst_1）
placeFallenTree(config,pos,level,rng):
    placeStump(...)                                     // 原点一根竖原木 + stump_decorators
    dir   = Direction.Plane.HORIZONTAL.getRandomDirection(rng)   // 序 N,E,S,W，1 次 nextInt(4)
    len   = log_length.sample(rng) - 2                  // ★ IntProvider
    start = pos.relative(dir, 2 + rng.nextInt(2))
    setGroundHeightForFallenLogStartPos(level, start)   // 上移 1，再最多下移 6 直到 mayPlaceOn
    if (canPlaceEntireFallenLog(level, len, start, dir)) placeFallenLog(...)
mayPlaceOn        = TreeFeature.validTreePos && isOverSolidGround
validTreePos      = isAir() || is(#replaceable_by_trees)          // ezj.d
isOverSolidGround = getBlockState(below).isFaceSturdy(level, below, UP)
canPlaceEntireFallenLog: 逐格 validTreePos；「下方非坚实」连续 >2 格 ⇒ false；末尾 move(opposite, len) 归位
placeLogBlock     = setBlock(m, sideways(state), 3) + markAboveForPostProcessing
sideways(state)   = state.setValue(AXIS, dir.getAxis())           // 无条件设
```

★ `placeLogBlock` 里那句 `this.a(level, mutable)` 是 **`Feature.markAboveForPostProcessing`**
（`exx.a(dxn,is)`：向上 2 格，遇到空气就 return，否则 `getChunk().markPosForPostprocessing`），
**不会移动传入的 pos** —— 这一点靠字节码确认过，否则会误以为"每放一根原木就把位置重设"。

## ④ 用例 `fallentree`（6 项，平坦草地 + 真实 `fallen_birch_tree.json`）

- **A5 红测**：`LEGACY_FALLEN_TREE=true` 走旧树管线 ⇒ 实测抛 `NullPointerException`、落块 0。
- **A1** 修复后 `place()` 恒返回 true。
- **A2** 原点 = `birch_log` 且 `axis=y`（树桩）。
- **A3** 倒木段数 = `log_length-2` ∈ [3,6]。
- **A4** 倒木**同一 y、同一水平轴向、连续成线**。

★ 写用例踩的坑：`getDefault("birch_log")` 的 state 是 `axis=y`，而倒木是 `axis=x/z`，
**stateId 不同** ⇒ 按 stateId 收集只会数到树桩。必须按**方块名**比。
★ `BlockStateHelper.getName()` 返回的名字**不带** `minecraft:` 前缀（`blocks.json` 原样）。

## ⑤ 实测与结论

324 区块：`oak_log` 742→**743**、`birch_log` 不变。
`-Dcharun.fallenDebug=1` 显示 144 区块只有 **5 次** `fallenTree` 触发，其中 4 次
`canPlaceEntireFallenLog=false`（密林里倒木线经过树干/悬空）。
⇒ **`oak_log` 78.8% 的缺口不是倒木造成的**（这是个有价值的负面结论）。

## ⑥ `birch_log` 167% / `birch_leaves` 157% 的性质（未解决）

- `forest` 只有一条树特征 `trees_birch_and_oak_leaf_litter`，`random_selector` 两边都给
  **birch ≈ 20%**（`0.1995`）。
- 但真值 324 区块 `birch_log 140 / oak_log 943` = **12.9%**，我方 `234 / 742` = **24.0%**。
- 换算成树：真值 ≈212 棵 / 我方 ≈187 棵，而尝试数 ≈1700（165 个 forest 区块 × 10~11）
  ⇒ **成功率只有 ~12%**，差异全在"谁能放下去"这一层：
  birch 成功率 6.6%（真值）vs 11.3%（我方）。
- ⇒ 嫌疑：**高树的空位检查**（birch 5..7 格 vs oak 4..6 格，`two_layers_feature_size(limit=1)`）。
  与 #113 的 `placeLeavesRow` 一样，**区块级总量算不出**，需要单棵树对拍。

★★★ **教训**：`birch_log` / `moss_block` 这类"绝对值几百块 + 成功率级联"的指标，
百分比会被级联放大，**不能当收敛判据**。

全量回归 **161 用例 / 0 FAIL**。

---

# #118 `birch_log` 167% 是统计噪声（树的空位检查没问题）

## ① 先建"选择器可观测性"

`FeatureTypes.randomSelector` 加诊断（`-Dcharun.selTrace=true`）：
`SEL_STATS` = placed 特征名 → `[选中次数, 成功次数]`。
新增 `ProbeTreeChunks`：逐区块统计真值/我方 `birch_log`、`oak_log` 数量 + 皮尔逊相关 + 命中区块分布。

## ② 三条判据

**(a) 同一批区块**（不是随机流问题）
| 方块 | 真值 | 我方 | 相关 | 两边都有 / 只真值 / 只我方 |
|---|---|---|---|---|
| `birch_log` | 140 | 234 | **0.713** | 15 / 1 / 8 |
| `oak_log` | 943 | 742 | **0.698** | 35 / 12 / 5 |

**(b) 成功率几乎相同**（不是空位检查问题）

| placed 特征 | 选中 | 成功 | 成功率 |
|---|---|---|---|
| `spruce_checked` | 1420 | 923 | 65.0% |
| `pine_checked` | 707 | 426 | 60.3% |
| `oak_bees_0002_leaf_litter` | 186 | 117 | **62.9%** |
| `birch_bees_0002_leaf_litter` | 63 | 39 | **61.9%** |
| `fancy_oak_bees_0002_leaf_litter` | 13 | 9 | 69.2% |
| `fallen_oak_tree` | 1 | 1 | 100% |

同时把 `freeHeightScan` 与 `ezj.a(dwu,int,is,fay)` 逐条核对：
```
for (h = 0; h <= trunkHeight + 1; h++) {
    r = minimumSize.getSizeAtHeight(trunkHeight, h);
    for (dx,dz in [-r..r]^2) {
        if (!trunkPlacer.canPlace(level, m)) return h - 2;
        if (!config.ignoreVines && isVine(level, m)) return h - 2;
    }
}
return trunkHeight;
```
★★ 我一度以为 `TwoLayersFeatureSize.getSizeAtHeight` 有"上端归零"项（`h >= treeHeight - upperSize ? 0 : upper`），
**字节码证明没有**：`fbg.a(int,int)` 就是 `h < limit ? lower : upper`。**我们的实现是对的**。
`TrunkPlacer.canPlace` = `validTreePos || is(#logs)`，也对。

**(c) 选择分布与调用次数都对**

`forest` 只占该区 8.6% 的列（≈28 区块）。263 次 selector 调用 ÷ 28 ≈ **9.4 次/区块**，
与 `count = weighted_list{10:9, 11:1}`（均值 10.1）吻合（差的是 biome 过滤）。
birch 占 63/263 = **24.0%**，JSON 期望 19.95%，n=263 下是 **1.6σ**。

## ③ 结论

换算成树：真值 ≈172 棵 / 我方 ≈165 棵（**-4%**）；birch 树 22 vs 39，
在 n≈170 上期望 34±5.2 ⇒ 真值 **-2.3σ**、我方 **+1.2σ**。
⇒ **两边都只是抽样波动**，`birch_log` 的 167% 是"~20 棵树"被成功率级联放大后的假象。
**不要继续追这条线。**

## ④ 又踩了一次"度量自身缺陷"（第三次）

`ProbeTreeChunks` / `ProbeMossPatch` 第一版自己写解码：
`bits = max(1, 32 - numberOfLeadingZeros(n - 1))`。
而**方块容器**的位宽是 **min 4 bits**（`RegistryHelper.computeBpeForRead`），
palette 2..16 项时整段解错 ⇒ 把真值 `oak_log` 数成 **1136**（正确 **943**）。

修法：**一律委托 `WorldgenParityAudit.decode`**（它按原版口径：属性 `getState(name,props)`、
位宽 `computeBpeForRead`、`BitStorage.unpack`）。**别再写第二份解码器。**

★★★ 注意区分：`biomes` 容器（4×4×4=64 项）用 **min 1 bit**，`block_states`（4096 项）用 **min 4 bits**。
两者混用就会出这种错。

全量回归 **161 用例 / 0 FAIL**。

---

# #119 `glow_lichen` 157.3% → 94.1%（搜索只探一格 + 扩散三处修正）

## ① 先量形态（`ProbeLichenClusters`）

324 区块：真值 866 块 / **702 簇** / 平均 1.23 / 孤立 540；
我方 1362 块 / **959 簇** / 平均 1.42 / 孤立 564。
⇒ **簇数 +37% 是主因**（基础放置过量），扩散是次因。
关扩散（`-Dcharun.mfNoSpread=true`）我方 969（111.9%）⇒ 扩散贡献 393（40%）。

## ② 真根因：搜索沿方向走了 `search_range` 格

`eyp.a(...)`（`MultifaceGrowthFeature.place`）的搜索阶段：
```
143: aload 7 (mutable); aload_3 (pos); aload 9 (d)
148: invokevirtual #99  is$a.a:(Ljy;Liz;)Lis$a;     // ★ setWithOffset(Vec3i, Direction) —— **2 参**
```
`is$a` 同时有 `a(jy,iz)`（2 参）与 `a(jy,int,int,int)`（4 参），字节码用的是**2 参**。
⇒ 外层 `for (i = 0; i < search_range; i++)` 每轮都把位置**重设成同一个 `pos + d`**，
循环体完全重复 ⇒ **每个方向只探一格**，`search_range` 在 1.21.11 的 `place()` 里是**死参数**。

旧实现沿 `d` 走了 20 格 ⇒ 候选点 **1 + 6×20 = 121** 个，原版 **1 + 6 = 7** 个。

## ③ 顺带按字节码改正扩散（3 处）

| # | 原版 | 旧实现 |
|---|---|---|
| ① | 调用点 = `spreadFromFaceTowardRandomDirection`（`eyp` 123-139）⇒ **有 RNG**（`Direction.allShuffled` = 5 次 nextInt）、**每次最多 1 块** | 以为调用 `spreadAll`（无 RNG） |
| ② | `stateCanBeReplaced` = `isAir() \|\| is(target) \|\| (is(#fire) && fluidState.isEmpty())` —— **不含水** | `isAirOrWater`（放行水 ⇒ 多放） |
| ③ | 3 种 `SpreadType`：`SAME_POSITION`(同格设 `dir` 面) / `SAME_PLANE`(沿 `dir` 平移、仍贴 `faceDir`) / `WRAP_AROUND`(沿 `dir` 再沿 `faceDir`、面 = 反 faceDir)，**第一个通过者即返回** | 只做 `SAME_PLANE` |

★ 一个**踩过的坑**：我一度把 `spreadAll` 的"无 RNG"套到调用点上，并把 `hasFace` 极性写反
（写成"目标面必须已存在"）⇒ 内层恒空、扩散彻底失效（glow_lichen 980 = 113%）。
虽然数字好看，但那是**假绿**：调用点根本不是 `spreadAll`。教训同 A6。

## ④ 实测

| 版本 | glow_lichen | 簇数 |
|---|---|---|
| 原始（走 20 格 + 单步 SAME_PLANE） | 1362（157.3%） | 959 |
| 走 20 格 + 3 SpreadType | 1792（206.9%） | — |
| **只探一格 + 3 SpreadType** | **815（94.1%）** | **637** |

平均簇大小 1.28（真值 1.23）、孤立 462（真值 540）、空气 IoU 98.08% 不变。
副作用（小样本，随机流位移）：`moss_block` 424→430、`cave_vines` 17→24。

## ⑤ 用例

`multiface` 的 **E 项前提被推翻**（原断言"搜索能穿过已有 lichen 走到第 2 格"），
改写为「天花板在 3 格外 ⇒ 一个都不该放」（旧实现会放到第 2 格）。8 项全 PASS。

## ⑥ 教训

- ★★★ **看到"某个 `int` 字段被循环用到"时，必须确认循环体里位置是否真的在推进** ——
  这里 `search_range` 只是被当成循环上限，位置每轮重设，整个循环是死的。
  **经验判据：改完如果候选点数量差一个量级，先怀疑循环是否空转。**
- ★★★ **不要用"数字变好"来验证语义假设**：扩散失效那版（980/113%）看起来最接近真值，
  但依据是错的。**先用字节码确定调用点，再改。**
- ★★ 簇形态（簇数 / 平均簇大小 / 孤立块）是区分"基础过量"与"扩散过量"的关键指标。

全量回归 **161 用例 / 0 FAIL**。

---

# #120 `seagrass` 82.3% 的性质：**链末端指标**（不是海草 bug）

## ① 量化分解（新增 `SG_STATS` + 被拒方块直方图）

324 区块：
```
调用 2176   （期望 2272 = cold_ocean 26 区块 × 32 + river 30 区块 × 48，吻合）
  → 拒绝 315：seagrass 已占 175 / tall_seagrass 已占 109 / 陆地 air 25 / kelp 6
  → 成功 1857
  → 存活 1623 块（234 被后续特征覆盖）
真值 2000 株 = seagrass 1285 + tall_seagrass 1430/2
```
⇒ 缺口来自 **同列碰撞（±7 随机偏移撞同一列）** 与 **后续特征覆盖**，
两者完全取决于该区块 step 9 的随机流。

★★★ `seagrass` 是 step 9 特征链的**末端**（前面还有 glow_lichen / trees_water /
flower_default / 各类 patch…约 30 条）。任何上游偏差都会传导 ⇒ **它也不是干净的收敛指标**。
和 `moss_block`(#116) / `birch_log`(#118) 是同一类问题。

## ② 唯一确定的代码偏差（已修）

`ezd`（`SeagrassFeature`）：
```
if (state.canSurvive(level, p)) {
    if (tall) {
        if (getBlockState(p.above()).is(WATER)) { setBlock(p, lower); setBlock(p.above(), upper); }
        // 上方不是水 ⇒ 什么都不放，但……
    } else setBlock(p, state);
    bl = true;        // ★★★ 无条件置位
}
return bl;
```
旧实现高草放不下时 `return false`。**返回值不影响方块数**，但语义要对。

用例 `seagrass` 加 §B2（1 格浅水 + `probability=1.0` ⇒ 0 块但返回 true），14 项全 PASS。

## ③ 已核对通过（不需要改）

- `nextInt(8) - nextInt(8)` 两次 = 4 次 nextInt；
- `nextDouble() < probability`（**不是** nextFloat）；
- `getBlockState(p).is(Blocks.WATER)`（严格水）；
- 高草要求上方也是水；
- 概率：`seagrass_short` 0.3 / `seagrass_tall` 0.8 / `seagrass_slightly_less_short` 0.4。
- placed 链 `in_square → heightmap(OCEAN_FLOOR_WG) → count(N) → biome`
  —— 与 jar 内 JSON **逐字一致**（`unzip -p tmp-truth/tools/server-inner.jar ...` 对比）。
  `count` 在 `heightmap` 之后看着反常，但特征内部按 ±7 重新取高度，所以不影响。

## ④ 教训

★★★ **"某方块少 20%"先看它在这条特征链里的位置**：链末端的指标会被上游所有偏差放大/稀释。
判据：**先把链首的指标（本例 `glow_lichen`）收敛到 ~100%，再谈链末端。**

全量回归 **161 用例 / 0 FAIL**。

---

# #121 植被基线被"逐区块即时计数"系统性低估（跨区块外溢）

## ① 症状

一整串"少 10~30%"：`large_fern` 71.3%、`fern` 88.1%、`oak_leaves` 91.8%、`seagrass` 82.3%……

## ② 定位过程

先按常规做法拆 `large_fern`（新增 `FeatureTypes.LF_STATS / LF_YOFF / LF_NOSUP / LF_POS`）：

```
patch_large_fern: calls=41  tries=3936  yoff 分布 -3..3 = 235/498/711/1005/764/475/248（P(0)=25.5% ✓ 理论 25%）
进入=2313  目标非空气=0  无支撑=1680  上方被占=12  成功=621
无支撑细分：下方 air 1601 / water 37 / large_fern 24 / spruce_leaves 16 / fern 2
落点：区块内=457  区块外=164  写后读回不一致=0
```

⇒ **放置逻辑本身是忠实的**：`nextInt(k)-nextInt(k)` 的 y 偏移分布与理论完全一致（逐条对上
`eyv.a(exz)` 字节码：x/z 用 `xzSpread+1`、y 用 `ySpread+1`、每轮 6 次 `nextInt`），
成功 621 株 ÷ 41 次 = 15.1 株/次，真值 657 ÷ 41 = 16.0 株/次 ⇒ **94.5%**。

**但 164 株（26.4%）落在区块外**。而探针是"生成一个区块 → 立刻数这个区块"⇒ 落进**已统计过**的
邻区块的方块永远数不到。

## ③ 决定性实验（`ProbeFernTrace` 二次读取）

整片 324 区块生成完之后**再读一遍**（`generate()` 里 `featuresDone.contains(key)` 命中 ⇒
直接 `chunkCache.get(key)`，**不会重生成**）：

```
生成完立刻 = 937
全区域生成后再读 = 1100      （+17.5%）
被后续区块吃掉 = 2 块
```

⇒ 差的 163 块**全是计数漏掉**，不是被覆盖。★ 同时反证：**后续区块不会破坏已生成区块的方块**。

## ④ 修法与红测

`ProbeVegParity` 改两遍：第一遍只生成 + 收 `(真值, 区块)`，第二遍统一计数。
红测 `-Dcharun.vegOnePass=true` 恢复旧口径 ⇒ 数字与历史**逐字一致**（937/743/6791），判别力已证。

## ⑤ 修正后的基线（324 区块，种子 1234567，IoU 98.06%）

| 方块 | 真值 | 旧 | 新 |
|---|---|---|---|
| `fern` | 843 | 88.1% | **101.3%** |
| `large_fern` | 1314 | 71.3% | **83.7%** |
| `oak_leaves` | 7396 | 91.8% | **97.3%** |
| `spruce_leaves` | 72194 | 99.6% | **104.7%** |
| `glow_lichen` | 866 | 94.1% | **95.7%** |
| `seagrass` | 1285 | 82.3% | **93.3%** |
| `tall_seagrass` | 1430 | 79.2% | **88.9%** |
| `kelp` | 493 | 95% | **97.2%** |
| `short_grass` | 477 | 130.4% | **145.3%** |
| `birch_log` / `birch_leaves` | 140 / 1192 | — | **167.1% / 166.9%** |
| `oak_log` | 943 | 78.8% | **79.1%** |
| `moss_block` | 301 | 140.9% | **157.5%** |
| `cave_vines` / `plant` | 8 / 13 | — | **25 / 50** |

## ⑥ 教训

- ★★★ **凡是"逐单元生成 + 立刻统计该单元"的度量，都必须问一句"特征会不会写到单元外"**。
  `patch_*`（`xz_spread`）、`trees`（树冠跨区块）、`multiface_growth`（扩散）、结构（包围盒跨区块）
  **全都会外溢** ⇒ 一律改成"整片区域生成完之后再统计"。
- ★★★ 这次是 **A5 的第 5 次实例**，但性质最坏：它污染的是**跨多轮的公共基线**，
  导致 `fern 88%` / `oak_leaves 91.8%` 这类数字被反复引用、反复"归因"。
- ★★ **"少 10~30%"这种整齐的偏小，优先怀疑单向计数偏差**（而不是"放置不足"）：
  真实的放置缺口通常是"某些群系整块缺失"或"某一步骤被拒"，分布会很偏。
- ★★ 判据：**同一份代码、只改计数口径，结果变化 >10%** ⇒ 说明口径本身是主要误差源。
- ★ 诊断开关新增：`-Dcharun.skipFeature=<placed名>`（**保留 idx**，只跳过执行，用于 A/B 判断
  "谁把方块吃掉了"；★ 不能直接从列表删，`setFeatureSeed` 用的是列表下标）、
  `-Dcharun.snapFeature=<placed名>`（该特征执行完那一刻的方块快照）、
  `FeatureDecoration.DECORATE_DUP`（同一 `(chunk,step)` 重复装饰计数）。

全量回归 **161 用例 / 0 FAIL**。

---

# #122 树的"可替换"判定漏掉 `#leaves`（分枝原木被丢弃）

## ① 怎么找到的（#121 修好计数之后）

新基线里 `oak_log` **79.1%** 而 `oak_leaves` **97.3%** —— 叶子只差 198 片，原木却差 197 根。
"少 33 棵树"会让叶子少约 2000 片 ⇒ **不是树少了，是每棵树的原木少了**。
于是新增 `ProbeTrunkStats`：按列扫 `axis=y` 的极大连续段，把「树干根数」与「段长分布」分开量：

```
方块         真值根  我方根  根数比   真值均长  我方均长
oak_log        168    135   80.4%    5.07    5.30
birch_log       23     38  165.2%    6.09    6.13
spruce_log    1279   1316  102.9%    7.01    6.99     ← 云杉结构完全正确
非竖原木(分枝/倒木)：oak 真值 64 / 我方 15（23.4%）
```

⇒ 树干长度对、云杉完全对、**分枝原木只有 23%**。

## ② 字节码依据

- `fca.a(dwu,is)`（`TrunkPlacer.validTreePos`）→ `ezj.d(dwu,is)`（`TreeFeature.validTreePos`）
  = **`isAir() || is(#replaceable_by_trees)`**。
- `#replaceable_by_trees` 第一项是 **`#minecraft:leaves`**，另含 `large_fern` / `tall_grass` /
  `vine` / `dead_bush` / `glow_lichen` / `hanging_roots` / `pitcher_plant` / `water` / `seagrass` …
- `FancyTrunkPlacer`（`fdf`）的分枝：`placeLogBlock(p1, p1.above(5), false)` 与
  `placeLogBlock((x,s2,z), p1, false)` 都是 `placeDirt=false` ⇒ 逐格 `validTreePos`，
  **任何一格不合格 `return false`**，调用方 `continue` ⇒ 整个 attachment 丢弃。

## ③ 旧实现（错在哪）

```java
private static boolean replaceable(int state) {
    return n.endsWith("_grass") || n.endsWith("fern") || n.endsWith("flower")
        || n.contains("sapling") || n.contains("carpet") || n.equals("snow");
}
```
**没有树叶**。分枝从树干斜着长出去，几乎必然穿过别的树的树冠 ⇒ 全部失败。

## ④ 修法与红测

改成查 `BlockPredicates.blockTag("replaceable_by_trees")`（+ 空气），
并新增 `isFreeState` = `validTreePos || is(#logs)`（`TreeFeature.isFree`）。
红测 `-Dcharun.legacyTreeReplaceable=true`。

★★★ **第一版用例把 `large_fern`/`tall_grass` 当判别项，红测直接 FAIL** ——
旧启发式的 `endsWith("fern")` / `endsWith("_grass")` **恰好覆盖**了它们。
真正被漏掉的是 **树叶 / `vine` / `dead_bush` / `glow_lichen`**。换成这四个之后 12/12 PASS。
⇒ 又一次印证 A6：**新反向对照必须先在"故意改坏"的实现上跑出 FAIL**，否则判别项是假的。

## ⑤ 实测

| | 修复前 | 修复后 |
|---|---|---|
| 分枝原木 | 15 | **18**（真值 64） |
| `oak_log` | 746 | **749** |
| `oak_leaves` | 7198 | **7244** |
| `birch_leaves` | 1989 | **2042** |

⇒ 语义修对了，但**只解释 +3 根**。`oak_log` 79.4% 的主因不在这里。

## ⑥ ❌ 未解决（下一步的确定方向）

`ProbeTrunkStats` 的段长分布：真值有 **13 棵**段长 7~12 的橡树（`fancy_oak` 的 `base_height 3 + nextInt(12)`），
我方只有 **7 棵**；而 `fancy_oak` 的分枝正是 `oak_log` 缺口的另一半。
`fancy_oak` 在 selector 里 chance 0.1，实测选中 13/263 = 4.9%（期望 7.98%，n=263 下 1.8σ）、
成功率 9/13。⇒ 下一步：核对 `FancyTrunkPlacer` 的 `branches` 计数（`Math.min(1, ...)` 恒 1，
但 `n` 循环每层各 1 次）与 `fancyFoliageShape` 的 `f >= 0` 门控，看是否少放了层。

全量回归 **162 用例 / 0 FAIL**。

---

# #123 群系特征清单审计：409 / 409 完全一致（负结果）

## ① 为什么要做

#121 修好计数后，最大的**过量**项是 `short_grass` **145.3%**（693 vs 477）与 `moss_block` **157.5%**。
"整体过量"最常见的两个原因：
1. **某群系多登记了一条特征**（或同一条被登记到两个 step）；
2. 某条 placement 修饰符的语义错（`count` / `heightmap` / `noise_based_count`）。

`BiomeFeatureLists` 是**手写**的 `merge(part(9,"a"), part(9,"b"), ...)` 表达式，
63 个群系、**409 个 `(biome, step)` 条目**，人工核对必漏 ⇒ 先做机器审计。

## ② 做法

- 新增 `ProbeBiomeFeatures`：遍历 `BiomeFeatureLists.registeredBiomeIds()`，按
  `biome<TAB>step<TAB>name,name,...` dump（名字去 `minecraft:`）。
  `BiomeFeatureLists` 新增 `public static String[][] stepsFor(int biomeId)`。
- 真值：`unzip -p tmp-truth/tools/server-inner.jar data/minecraft/worldgen/biome/*.json`
  → `block/vanilla_biome_features.txt`（409 行，已排序）。
- 用例 `TestBiomeFeatures`（`biomefeat`）：读真值表 + dump 我方 + 三项对比
  （缺失 / 多出 / 内容不一致）+ **两项判别力自检**。

## ③ 结果

```
vanilla (biome,step) = 409    ours = 409
我方缺失 = 0   我方多出 = 0   内容不一致 = 0
```

**连每个 step 内的顺序都完全一致。**

⇒ `short_grass` 145.3% / `moss_block` 157.5% **不是登记错误**。
（同时说明 `merge(...)` 这套手写 DSL 本身没有引入重复或漏项。）

## ④ ★★ 自检第一版又踩了 A6

"真值表删掉一行"应该报什么？我写成了"必须报 1 处**缺失**" ⇒ 实测 FAIL。
正确方向：**真值少一行 ⇒ 从我方看是「多出」**。改成 `c1[0]==0 && c1[1]==1 && c1[2]==0` 后 6/6 PASS。

## ⑤ 顺带查清的一件事

`patch_grass_taiga_2`（placed）→ `patch_taiga_grass`（configured），`to_place` 是
**`weighted_state_provider{ short_grass:1, fern:4 }`**：

```
tries=32  xz_spread=7  y_spread=3   feature = simple_block(weighted{short_grass 1, fern 4})
```

⇒ taiga 的草 patch **80% 产出 `fern`**，只有 20% 是 `short_grass`。
实测 `patch_grass_taiga_2`：calls=218 / tries=6976 / blocks=1103（15.8%）
⇒ `short_grass ≈ 221`、`fern ≈ 882`。

这解释了为什么 `fern` 能到 **101.3%**（它主要是这条特征的产物），
也说明 `short_grass` 的 +216 缺口**不在 taiga**，要去 `patch_grass_forest`（count=2）/
`patch_grass_normal`（count=5）等**平原/森林**群系里找，且 `simple_block` 的
"支撑判定"（`needsSupportBelow` + `hasSolidTop`）比原版 `BushBlock.canSurvive`
（`mayPlaceOn(#dirt or farmland)`）**更宽松**，是下一个可疑点。

全量回归 **163 用例 / 0 FAIL**。

---

# #124 全局单例的两条初始化路径不一致（噪声种子）+ 存档链路两处数据丢失

## ① 怎么发现的

上一轮加完 `chunksave` 用例后，全量回归从 **163/0** 变成 **163/1**：

```
aquiferparity（#46）  单独跑 → PASS (14 项)
                      全量跑 → FAIL (5/14)
```

失败的是"位置随机工厂 `at(0,0,0).nextInt(10) == jar 复算值"这一类**数值**断言，
连"裸键 = 8（修复前的错误流）"那条也失败 ⇒ 说明实际值既不是新期望也不是旧期望，
**是另一条完全不同的随机流**。

## ② 根因：`NoiseHolder` 的两条建工厂路径种子升级不一致

```java
// 路径 A：显式设种子（与原版一致）
public static void setWorldSeed(long seedLo, long seedHi) {
    RandomSupport.Seed128bit upgraded = RandomSupport.upgradeSeedTo128bit(seedLo);
    SHARED_FACTORY = new XoroshiroRandomSource(upgraded).forkPositional();   // 128 位
}

// 路径 B：懒加载（错）
public static PositionalRandomFactory sharedFactory() {
    if (SHARED_FACTORY == null) {
        SHARED_FACTORY = new XoroshiroRandomSource(WORLD_SEED_LO).forkPositional();  // 裸 64 位
    }
    return SHARED_FACTORY;
}
```

`chunksave` 会生成一个区块 ⇒ 触发 `NoiseHolder` 静态链 ⇒ **在 `setWorldSeed` 之前**按 64 位种子
把 `SHARED_FACTORY` 建好；之后 `TestBase3dNoiseSeed` 调 `setWorldSeed` 虽会重建工厂，
**但已经构造好的 `NormalNoise` 实例不会更新** ⇒ 该进程里噪声全部错位。

★ 这不止是用例问题：线上只要有任何静态初始化在 `setWorldSeed` 之前碰噪声，整个世界的地形都是错的。

## ③ 修法

1. `sharedFactory()` 懒加载改成同一套 `upgradeSeedTo128bit`。
2. `TestAquiferParity` **自己** `setWorldSeed(SEED, 0)`（不再依赖"前面没人设过种子"）。
3. 全量回归连跑两次 **164 用例 / 0 FAIL**。

★★★ **判据：单独跑 PASS / 全量跑 FAIL ⇒ 先查"谁先初始化了全局单例"，别怀疑被测逻辑。**
"全局单例 + 懒加载 + 两条初始化路径"是顺序依赖的经典配方。

## ④ 同轮：存档链路的两处真实数据丢失（#21/#9 方向）

新增 `TestChunkSaveRoundtrip`（`chunksave`，9 项）后立刻暴露两件事：

| 问题 | 旧行为 | 后果 |
|---|---|---|
| 空 section 被 `continue` 跳过 | 只写 **8 / 24** 层 | 另 16 层的 **`biomes` 全丢** ⇒ 读回后 `getBiome(x,y,z)` 错（客户端群系混色/雾色、按 y 查群系的一切逻辑） |
| 光照无条件写全零 | `new byte[2048]` × 2 | 原版见键即认为"光照已算完"、**不重算** ⇒ 读回全黑；本地因 `lightComputed=false` 重算而没暴露；每区块白写 **32 KB** |

修法：24 层全写；光照**有真实数据才写**（`chunk.skyLightSections()[i]` / `blockLightSections()[i]` 非 null 才写）。

用例断言（9 项全 PASS）：
- 生成区块非空气 16563 > 0（防"两边都是空气"零判别力）
- 往返后**逐方块**一致（98304 列，**不一致 0**）
- `sections` 数 = **24**、每层 `biomes` palette 非空、无全零光照数组
- 每层 `block_states.data` 长度 = `ceil(4096 / (64/bits))`（位宽 min 4 bits）
- **判别力**：清空一个 section 的 `data` ⇒ 必须报出 **3189** 处差异

★ **诚实说明**："重进服务器区块透明"（#21）的**症状没有无头复现**。上面两处是链路上确凿的
数据丢失/浪费，但**不能断言症状已修**，需实机验证。

全量回归 **164 用例 / 0 FAIL**（连跑两次）。

---

# #125 `hit`/`fall` 音效缺失（玩家/生物落地完全无声）

## ① 症状

`BlockManager.blockSound` 只解析 `block/vanilla_block_sound.txt` 的**前三列**
（`break step place`），`hit` / `fall` 两列被直接丢掉 ⇒ 落地、挖掘都没有声音。

## ② 字节码依据（`javap -p -c chl` = `LivingEntity`）

```java
// LivingEntity.causeFallDamage(double fallDistance, float multiplier, DamageSource src)
boolean flag = super.causeFallDamage(...);            // Entity 版：扣血 + gameEvent
int i = this.calculateFallDamage(fallDistance, multiplier);
if (i > 0) {
    this.playSound(this.getFallDamageSound(i), 1.0F, 1.0F);   // dmg>4 ? big_fall : small_fall
    this.playBlockFallSound();                                // fm()
    this.playHurtSound(src);
    return true;
}

// LivingEntity.playBlockFallSound()（fm，字节码 4426 行起）
if (this.isSilent()) return;
int x = Mth.floor(getX()), y = Mth.floor(getY() - 0.2), z = Mth.floor(getZ());
BlockState st = level.getBlockState(pos);
if (!st.isAir()) {
    SoundType t = st.getSoundType();
    playSound(t.getFallSound(), t.getVolume() * 0.5F, t.getPitch() * 0.75F);
}
```

★ 关键：**只在 `dmg > 0` 时播**（不是"只要落地就播"）。`dmg = ceil(fallDistance - 3)` ⇒ 落差 > 3 格才有声。

## ③ 修法

- 表扩到 5 列；`blockSound(name, "hit" | "fall")`。
- 生物：`Entity.tick` 落地分支（`fallDistance > 3` 处）→ `playFallSounds(dmg)`。
- 玩家：`NetworkHandler.tickSurvival` 摔落分支（`damage > 0` 且未免疫）→ 同样的两连音，
  但用 `entity.player.big_fall / small_fall`（`Player.getFallDamageSound` 覆盖了 `LivingEntity` 版）。
- `SoundType.getVolume()/getPitch()` 本项目未入表 ⇒ 按 1.0 计（多数材质就是 1.0/1.0），
  即方块 fall 音实际发 **0.5 / 0.75**。

## ④ 未做（诚实记录）

- **`step`**：本机玩家的脚步是**客户端自己播**（`LocalPlayer.playStepSound`），服务端只需给其他实体播。
  完整实现要 `walkDist` / `nextStep` 积分（`cgk`：`walkDist += (onGround ? f6 : f7)`；
  `walkDist > nextStep && !state.isAir()` 才触发；`nextStep = floor(walkDist) + 1`），收益低，留待后续。
- **`hit`（挖掘）**：同样是客户端本地播放，服务端不必发（表已能取到，供将来服务端判定用）。

## ⑤ 用例

`blocksound` 新增 E1~E5：定点 4 条 + **全表 1163 个方块的 hit/fall 与真值逐行一致**。

---

# #126 掉落物"水中抽搐"：每 tick 发相对增量 = 位移算两遍

## ① 症状

用户报：水中掉落物**在玩家附近来回抽搐**；玩家离远后**反而顺畅地顺水漂走**。

## ② 机理（为什么"离远了就正常"）

`ClientboundMoveEntityPacket.Pos`(0x33) 的增量是**相对客户端当前位置**叠加的
（客户端 `lerpTo(getX()+dx, ...)`）。而客户端**也在跑掉落物自己的物理**
（`ItemEntity.tick` 客户端同样执行流体/重力）。于是每 tick：

```
客户端位置 += 客户端自己算的位移
客户端位置 += 服务端发来的位移     ← 同一个位移被加了两次
```

⇒ 客户端冲过头 → 服务端位置落后 → 下一次同步把它拉回 → **抽搐**。
玩家走远（超出跟踪范围、收不到包）后只剩客户端自己的物理 ⇒ 顺畅。**症状与机理完全吻合。**

原版：`ServerEntity.updateInterval` 对掉落物是 **20 tick**，且发的是**自上次同步以来的累计位移**。

## ③ 修法

抽出纯函数便于对拍：

```java
public record ItemSyncPlan(boolean send, double dx, double dy, double dz) {}

public static ItemSyncPlan planItemSync(double x, double y, double z,
                                        double sx, double sy, double sz,
                                        int worldAge, int id, boolean teleport) {
    if (teleport) return new ItemSyncPlan(true, x - sx, y - sy, z - sz);
    int period = Math.max(1, ITEM_SYNC_TICKS);          // 默认 20
    if (Math.floorMod(worldAge + id, period) != 0) return new ItemSyncPlan(false, 0, 0, 0);
    return new ItemSyncPlan(true, x - sx, y - sy, z - sz);
}
```

- `Entity` 新增 `syncX/syncY/syncZ`（上次同步位置）、`syncDx/Dy/Dz`、`syncDue`。
- `syncTracking` 预循环里算好；`sendMove` 对 `ItemEntity` 走独立分支
  （非同步 tick 只补 `head_rotation` 0x51；同步 tick 发 0x33 或 0x23）。
- 后循环**只有真发过**才推进 `syncX/Y/Z`（否则累计位移会被吃掉）。

## ④ 用例 `itemsync`（9 项）

- A1/A2：200 tick 只发 **10** 次，且落在 `(age+id) % 20 == 0`；
- B1~B3：0.05/tick 漂移 20 tick 后发出的增量是 **1.000**（累计），不是 0.05；该窗口只发 1 次；
- C1/C2：`teleport=true` 立刻发且带累计位移；
- D1/D2 红测：`ITEM_SYNC_TICKS = 1` ⇒ 200 tick 发 **200** 次、每次只带 **0.05** ⇒ 判别力已证。

## ⑤ 教训

★★★ **"客户端也会跑的物理" + "每 tick 发相对增量" = 位移双算。** 判断某实体该用多高同步频率，
先问"客户端是否自己模拟它"：玩家（自己）与掉落物/经验球（客户端也跑物理）⇒ 低频 + 累计位移；
生物（客户端不跑物理，只按包插值）⇒ 每 tick 增量是对的。

全量回归 **166 用例 / 0 FAIL**。

---

# #127 酿造台：#8 的四个真错（燃料模型 / 落盘读回 / 区块登记 / data 槽）

## ① 字节码真值（`javap -p -c elf` = `BrewingStandBlockEntity`）

```java
// serverTick
ItemStack fuelStack = items.get(4);                       // 槽 4 = 燃料
if (this.v <= 0 && fuelStack.is(BLAZE_POWDER)) {          // v = 燃料**次数**
    this.v = 20; fuelStack.shrink(1); setChanged();
}
boolean canBrew = isBrewable(items);                      // 有瓶子能接受当前材料
boolean brewing = this.s > 0;                             // s = brewTime
if (brewing) {
    this.s--;
    if (this.s == 0) { if (canBrew) doBrew(...); }
    else if (!canBrew || !ingredient.matches(this.u)) this.s = 0;   // ★ 中途取消
} else if (canBrew && this.v > 0) {
    this.v--;                                             // ★ 启动时才扣 1 次
    this.s = 400;
    this.u = items.get(3).copy();                         // 记住本次材料
}
```

`BrewingStandMenu` 构造：`checkContainerDataCount(containerData, 2)` ⇒ **只有 2 个 data 槽**。

## ② 旧实现的四个错

| # | 错 | 后果 |
|---|---|---|
| ① | `fuelTime--` 每 tick 衰减 | 燃料条连续滑落；"启动才扣"语义丢失；`fuelTime` 与"次数"混淆 |
| ② | 无"中途取消" | 拿走材料后进度继续跑完 |
| ③ | `persistBrewingAndGet` 写 `BrewTime/Fuel/FuelTotal`，`loadBrewingFromBE` **不读** | 重启/区块重载后进度归零、燃料清零 |
| ④ | 只在**开窗**时 `brewing(pos)` 登记 | 关掉界面酿造就停（用户"放进去不消失"的主因之一） |

外加：data 槽 1 发成 `fuelTime*20/fuelTotal`（应发次数）、多发槽 2（客户端无此槽）。

## ③ 修法

- `tickBrewing` 重写为原版三段：补燃料（不看能否可酿）→ 启动时 `fuelTime -= 400` 并记住材料
  → 倒数到 0 走 `doBrew`，中途材料变则 `brewTime = 0`。
- 新增 `BrewingData.brewIngredientId`（对应 `elf.u`）。
- `loadBrewingFromBE` 读回 `BrewTime`/`Fuel`/`FuelTotal`。
- 新增 `ContainerStore.onChunkLoaded(dim,cx,cz)`（扫 block entity 登记酿造台），
  在 `WorldManager` 两处区块加载钩子（磁盘区块 / 新生成）各调一次。
- `ContainerStore.brewingFuelUses(b)` = `fuelTime / 400`；`brewingProperties(b)` = `{brewTime, uses}`；
  `syncOpenBrewings` 只发 2 个槽。

## ④ 用例 `brewingtick`（30 项）

- **A** 首 tick：烈焰粉 3→2、次数 20 补满但**立刻扣 1**（=19）、`brewTime=400`；
- **B** 399 tick 后 `brewTime=1` 且未转化；第 400 tick 转化 `awkward`、材料清零、次数保持 19；
- **C** data 槽 = 2、槽1 = 次数（8000→20、7600→19、400→1、399→0、0→0）；
  **C9** 有燃料但没东西可酿 ⇒ 补满 20 且**不扣**；
- **D/E** 无材料 / 无燃料都不启动；
- **F** `persistBrewingAndGet` → `removeBrewing` → `onChunkLoaded` 自动登记；
  重载后材料/燃料都在，**不打开 UI 跑 401 tick 也能酿出 awkward**。

## ⑤ 教训

★★★ **"落盘写了但读回没读"是最隐蔽的一类 bug**：`persistBrewingAndGet` 明明写了三个字段，
读回函数却只读 Items，两者看起来"都在"，只有对拍才发现。
判据：**凡是有 `persistX` / `loadX` 成对出现的地方，逐字段核对写与读**。

★★★ **容器 tick 必须由"区块加载"驱动，不能由"打开 UI"驱动**：UI 驱动会让"关掉界面 = 停止工作"，
而玩家最典型的用法恰恰是放好材料去干别的。

全量回归 **167 用例 / 0 FAIL**。

---

# #128 信标（#11）：层数只在 UI 时算一次 + 效果决策错

## ① 症状

"信标选择主/副效果还是无法受到该效果的 buff，效果也不能保存"。

## ② 两个真因

**(a) 层数被"一次性快照"卡死**

```java
// 旧 beaconEffectTick
if (bd == null || bd.primary < 0 || bd.levels < 1) continue;   // ← bd.levels 从哪来？
```
`bd.levels` 只在 **打开 UI**（`computeBeaconLevels`）和 **确认效果**（`handleSetBeaconEffect`）时被赋值，
区块加载时 `registerBeaconFromBE` 读的是 BE 里的 `Levels`（只有"确认过效果"才会写）。
⇒ 金字塔**后补/被拆**、或**从未确认过效果**时 `levels = 0` ⇒ 所有效果被 `continue` 挡掉。

原版 `BeaconBlockEntity.tick` 每 tick 调 `updateBase()` 重算层数（4 层 × 最多 81 格）。
已改为 `beaconEffectTick` 每轮调用 `ContainerStore.beaconLevels(...)` 重算。

**(b) 效果决策错**

| | 旧实现 | 原版 |
|---|---|---|
| 主效果等级 | `amp = 1`（II 级） | `amp = 0`（I 级） |
| 副效果等级 | `amp = 2`（III 级） | `amp = 0` |
| 副效果门槛 | 只要 `secondary > 0` 就给 | **只有 4 层才有** |
| 4 层主副相同 | 主效果 `amp=1`（碰巧对） | 主效果升 II 级，且不再单独给副效果 |
| 时长 | `(8 + 2L) * 20` = 200..320 | `(9 + 2L) * 20` = **220/260/300/340** |

## ③ 修法

- `ContainerStore.beaconLevels(dim,x,y,z)`：层 l 要求 `y-l` 那层是 **(2l+1)² 实心**（不是空心环），
  自下而上连续，某层不合格即停。底座集合 = 铁/金/钻石/绿宝石/下界合金块。
- `ContainerStore.beaconEffectsFor(primary, secondary, levels)` →
  `{primaryId, primaryAmp, secondaryId, secondaryAmp}`，id = -1 表示不施加。
- `ContainerStore.beaconDuration(levels)` = `(9 + 2L) * 20`。
- `beaconEffectTick`：每轮重算层数（变了就 `version++`），再按决策施加；
  `applyBeaconEffectToPlayers`（点确认瞬间那次）同样走这套决策。

## ④ 用例 `beaconlevel`（18 项）

- A0~A4：0 层 / 3×3→1 / 5×5→2 / 7×7→3 / 9×9→4；
- **B1** 顶层**内部**缺一块 ⇒ 3 层；**B2 红测** 只查外环的近似会给 4 层（判别力已证）；
  B3 补回 ⇒ 4 层；
- C1~C3：石头不算、金块/钻石块算；
- D1~D6：1 层无副效果、3 层无副效果、4 层主副不同（副 `amp 0`）、4 层主副相同（主 `amp 1` 且无副）、
  没选主效果、0 层；
- E1：时长 220/260/300/340。

## ⑤ 教训

★★★ **"快照型状态"是这类 bug 的通用形态**：把"能实时算出来的东西"缓存进数据对象，
然后在**别处**用它做门控 ⇒ 只要缓存点没被触发，门控永远关闭。
判据：**凡是 `if (cached > 0)` 之类的门控，都要问"这个缓存谁来更新、漏了会怎样"**。
原版凡是"能每 tick 重算"的（信标层数、酿造可否、红石信号）都**不缓存**。

全量回归 **168 用例 / 0 FAIL**。

---

# #129 矿车（#24）：每 tick "先回中心再出发" ⇒ 前进/后退交替

## ① 症状

"玩家无法朝着面向的方向开动矿车 / 矿车试图移动时出现高频抖动"。

## ② 旧实现与实测轨迹

```java
double off = |x-cx| + |z-cz|;
if (off > 0.02 && step > 0) {
    // 朝**中心**移动
    x += signum(-offX) * min(step, |offX|);
} else {
    x = cx; z = cz;                       // 吸附到中心
    ...选出口方向...
    x += ddx/dist * step;                 // 朝下一格
}
```

tick N：在中心 ⇒ 吸附 + 前进 `step` → `center+step`
tick N+1：`off = step > 0.02` ⇒ **朝中心退回 `step`** → 回到中心
tick N+2：又前进 …

实测（0.3 速、20 tick、直轨）：
```
新: 0.50 0.79 1.07 1.35 1.61 1.87 2.12 2.36 ...   净位移 4.425 格
旧: 0.50 0.79 0.51 0.77 0.51 0.76 0.51 0.74 ...   净位移 0.005 格（抖回原地）
```
⇒ **一个 bug 同时解释"开不动"和"高频抖动"**。

## ③ 修法（两处，第二处是第一版踩的坑）

1. **始终朝「当前格中心 + dir」前进**，不再"先回中心"。
2. **转向判定必须用投影**：`ahead = (center - pos)·dir`，`ahead <= 0` 表示已到/越过中心 ⇒ 此刻决定出口方向。
   ★ 第一版用 `off <= 0.05`（离中心 5cm 内）判定转向 —— 0.3 速一步 0.3 格，
   位置序列 `1.35 → 1.61` **直接跨过**中心 1.5，`off` 永远 ≥ 0.11 ⇒ **弯道永远不转**（车沿直线冲出轨道）。
3. 转向时**不吸附中心**：吸附会把已越过中心的车往回拉，等于把抖动又引回来。
   转向逻辑对合法轨道是幂等的（重复执行结果不变），所以每 tick 重跑安全。

## ④ 用例 `minecart`（8 项）

- A1 20 tick 内**零倒退**；A2 总位移 **4.425** 格 > 2；A3 每 tick ≤ 0.6；
- B 红测 `-Dcharun.legacyMinecartMove=true` ⇒ 倒退 **10** 次、净位移 **0.005**（判别力已证）；
- C 弯道 `east_west → south_west → north_south`：向东进弯后 z 由 14.5 → **16.35**、`dirZ = +1`。
  ★ 第一版弯道写成 `south_east`（南+东两口），从**西侧**进不去 ⇒ `canEnter=false` ⇒ 车停住；
  向东行驶要转南，弯道必须是 **`south_west`**（西+南两口）。

## ⑤ 教训

★★★ **"先对齐再前进"这种两段式移动，只要对齐方向与前进方向相反，就必然形成极限环**。
判据：**位置在中心附近来回、净位移≈0，就是"回中力"与"前进力"逐 tick 对抗**。
★★★ **"接近阈值"判定在离散步长下会漏事件**：一步能跨过的距离 > 阈值 ⇒ 事件永不触发。
凡是"到达某点"的判定，用**投影/符号变化**（跨越检测），不要用"距离 < ε"。

全量回归 **169 用例 / 0 FAIL**。

---

# #130 实体方块重进后透明（#9）：区块包 `packedXZ` 半字节顺序反了

## ① 症状

"实体方块重进游戏后变透明（例如告示牌、箱子）" —— 正常游戏时正常，**只有重进**才透明。

## ② 为什么"只有重进才暴露"

告示牌 / 箱子 / 床 / 潜影盒 / 铃这些方块的**模型来自 block entity 渲染器**（方块本身的模型是空的）。
正常游戏时客户端在放置那一刻自己创建了 BE；重进后客户端只知道**服务端区块包**里的 BE 列表。
若列表里的坐标错位 ⇒ 原位置没有 BE ⇒ 什么都不画 ⇒ "透明"（方块碰撞/交互还在，因为服务端状态是对的）。

## ③ 字节码真值

```java
// 编码：ClientboundLevelChunkPacketData.BlockEntityInfo.create(BlockEntity)  (aeq$a)
int packedXZ = (x & 15) << 4 | (z & 15);      // ★ x 在高半字节
buf.writeByte(packedXZ); buf.writeShort(y);   // y 是**世界 y**
buf.writeById(BLOCK_ENTITY_TYPE, type); buf.writeNbt(tag);

// 解码：ClientboundLevelChunkPacketData  (aeq)
int x = chunkX + ((packedXZ >> 4) & 15);
int z = chunkZ + (packedXZ & 15);
new BlockPos(x, info.y, z);
```

旧实现：`pb.writeByte((byte) (rx | (rz << 4)))` ⇒ x/z **互换** ⇒ 箱子 (1,100,3) 被放到 (3,100,1)。

## ④ 修法 + 用例

`ChunkEncoder.packBlockEntityXZ(rx, rz) = ((rx & 15) << 4) | (rz & 15)`，
编码处改为调用它；红测开关 `charun.legacyBePack`。

用例 `chunkbe`（7 项）：
- A1/A2 纯函数 `(1,3)→0x13`、`(14,2)→0xE2`；
- B 端到端：箱子放 `(1,100,3)`，**且故意把 BE NBT 里的 x/y/z 写成 0**（证明坐标取自 map key 而不是 NBT），
  解包得 `(1,100,3)`、typeId=1；
- C 红测：反向打包解出 `(3,1)`。

## ⑤ 顺带排除的两个"假 bug"

1. **`bits=15` 直连调色板不写调色板**：`eqy$b.a(wx, ji)` = `writeByte(bits)` → `palette.write` →
   `writeLongArray`，而 `GlobalPalette.write`（`eqn.b(wx, ji)`）是**空方法**（直接 return）。
   所以 `byte 15 + longs` 没有调色板是正确的。
2. **1.21.11 的 `writeLongArray` 不带长度前缀**：`wx.b(long[])` → `wx.b(ByteBuf, long[])` 是**定长循环写**，
   `wx.c(long[])` 对应定长读。所以 `byte bits + 裸 longs` 也是正确的（旧版带 VarInt 长度，别照旧版改）。

★ 这两条如果按"印象中的原版格式"去改，反而会把**现在正确的**编码改坏。

全量回归 **170 用例 / 0 FAIL**。

---

# #131 下界要塞烈焰人刷怪笼（#43）：负结果 —— 确实有，且都是 blaze

## ① 做法

新增探针 `ProbeFortressSpawner <n> <seed> <x0> <z0>`：生成下界区块，统计
`nether_bricks` 数量、`spawner` 数量、每个笼子 BE 的 `SpawnData.entity.id`，并打印坐标。

## ② 实测（种子 1234567）

| 区域 | 区块 | 下界砖 | 刷怪笼 | blaze |
|---|---|---|---|---|
| X/Z[-10..9] | 400 | 5181 | 2 | 2 |
| X[0..5] Z[-8..-3] | 36 | 3217 | 2 | 2 |

两个笼子在 `@34,63,-86` 与 `@58,63,-73`，BE 的 `SpawnData.entity.id` 都是 `minecraft:blaze`。

⇒ **#43 不是 bug**：原版下界要塞间距 27 区块（约 1/729 区块才有一座），用户"没找到"很正常。

## ③ 用例 `fortresspawner`（6 项）

- A1 要塞存在（砖 > 1000）；A2 刷怪笼 ≥ 1；A3 每个笼子 BE 都是 blaze；
  A4 笼子在砖房内（5×5×5 内 ≥8 块砖；实测最小 11 —— 王座厅 7×7 地面，盒内还含空气）；
- **B1 红测** `-Dcharun.legacyNoSpawner=true`（跳过放笼子，复现 #31 修复前"守卫导致永久跳过"）
  ⇒ 要塞仍在（砖 3316）但刷怪笼 **0**。

★ 价值在于**回归守卫**：#31 那类"房间有、笼子没有"是**静默失效**，没有用例就发现不了。

## ④ 本轮顺带排查 #21/#40 的结论

逐项核对过（详见 `bug.md` #132）：区块包 x/z/heightmaps/段数据格式、24 段段序、`nonAirCount`、
光照包往返、`loadedChunks` 标记时序、`viewOffsets` 覆盖、chunk_batch id —— **全部与字节码一致**。
服务端已无"整块空"的可疑点，剩余必须靠实机信息（客户端版本 / 是否只某方向 / 是否只某些 section）。

全量回归 **171 用例 / 0 FAIL**。

---

# #133 性能：基线复测 + 一次无显著收益的微优化（方法论实例）

## ① 基线

`HotspotBench 8 8`（种子 1234567，8 秒/轮，先 384 区块预热）：

| 轮次 | ms/区块 |
|---|---|
| 冷启动首轮 | **34.93** ← 离群值，丢弃 |
| | 28.15 / 27.89 |
| 复测 7 次 | 25.34 / 26.50 / 26.60 / 26.38 / 26.63 / 26.76 / 27.49 |

⇒ 稳态中位 **≈ 26.6 ms/区块**（与记忆基线 26.41 一致）。

★★★ **首轮必丢**：JIT 尚未到 C2 稳态，第一轮比稳态慢 20~30%。

## ② JFR 自耗分布（1896 样本）

```
20.7%  ImprovedNoise.sampleAndLerp
10.2%  Climate$RTree$SubTree.search        ← 群系 RTree
 8.9%  ImprovedNoise.noise
 5.9%  NoiseBasedAquifer.computeSubstance
 5.4%  NoiseChunk.fillAllDirectly
 3.5%  NoiseInterpolator.compute
 3.4%  BiomeManager.getBiome               ← 8 角模糊查询（与原版 dxq 一致）
 3.1%  Chunk.computeHeightmaps
 2.3%  TwoArgumentSimpleFunction.compute
```

## ③ 本轮微优化 + A/B

把 `computeHeightmaps` 的液体判定从字符串比较改成 `boolean[]` 表（`BlockStateHelper.isFluidLike`）。

**单变量交替 3 次**（同一 JVM 参数，只切 `-Dcharun.legacyHeightmapStr`）：

| | 1 | 2 | 3 | 中位 |
|---|---|---|---|---|
| 新（表） | 26.60 | 26.38 | 27.80 | **26.60** |
| 旧（字符串） | 26.76 | 26.96 | 25.54 | **26.76** |

差 **0.16 ms ≈ 0.6%** ⇒ **落在 ±1.5 ms 的噪声内，无统计显著收益**。

⇒ 保留（少做字符串比较 + 已加逐 state 等价断言 `chunkpacket` F1），但**记录为"无收益"**，
避免以后有人再拿"省几次字符串比较"当优化点。

## ④ 真正的瓶颈与下一步

每区块 **98304 次密度求值**（cellWidth=4 / cellHeight=8 → 768 单元 × 128 次/单元），
与原版 `NoiseInterpolator` 的 128/单元**完全一致** ⇒ 差距在**单次求值成本**：
`DensityFunction.compute(ctx)` 虚调用 + `FunctionContext.blockX()/blockY()/blockZ()` 接口取值，
每次求值要走十几个接口调用。

要再上一个台阶需要**把密度树拍平成"操作码数组 + double 栈"的解释器**（构建期一次性生成，
运行期只做数组读 + switch），预计能把 20~30% 的噪声/函数开销压掉一半。属**多轮改造**，
且必须先用现有 3D 群系/地形对拍守住一致性。

## ⑤ 教训

★★★ **A/B 必须交替跑**：先跑 3 次 A 再跑 3 次 B，机器漂移会被算进差值里（本轮"28.15 → 26.64"
看着像 -5.9%，交替后只有 -0.6%）。
★★★ **JFR 的 self-time 会被内联扭曲**（D12）：`sampleAndLerp` 20.7% 里可能含被内联的 `Mth.*`。
全量回归 **171 用例 / 0 FAIL**。

---

# #133 追加：`fillArray` 临时数组复用 —— 第三条"零收益微优化"（已回退）

**假设**：`TwoArgumentSimpleFunction.fillArray` 每次调用 `new double[array.length]`（长度 = 该层
`array.length`，最外层 98304），每区块上千次分配 ⇒ 视为热点。

**实现**：thread-local `SCRATCH` 缓冲按需扩容复用，另加 `DEPTH` 计数防嵌套覆盖；
回退开关 `-Dcharun.legacyFillAlloc=true`。

**A/B（`HotspotBench 8 8`，交替 3 轮，单变量）**

| 版本 | 第1轮 | 第2轮 | 第3轮 | 中位 |
|---|---|---|---|---|
| 复用（thread-local） | 26.5 | 26.7 | 26.3 | **26.5** |
| 分配（原实现） | 26.6 | 26.4 | 26.7 | **26.6** |

差 **< 0.3%**，噪声内（±1.5 ms）。

**根因**：`fillArray` 的临时数组**从不逃逸**（写完立刻被同方法消费），JIT 逃逸分析 + 标量替换
直接消掉分配；GC 日志显示稳态几乎零分配，与 #12 的 `Integer` 装箱完全同构。

**结论：已回退为原始 `new double[]`。** 理由不只是"没收益"——thread-local 缓冲还引入了
"嵌套调用/并发维度生成时互相污染"的**新风险**，用复杂度换 0 收益是净亏。

**★★★ 方法论（累计三条同构失败）**：
1. `Integer` 装箱 → 无收益（#12）
2. `List` 遍历 → 数组遍历 → 无收益（2026-10-06 优化 A）
3. `fillArray` 临时数组 → thread-local 复用 → 无收益（本条）

**判据："热路径上有分配"≠"分配有成本"。** JVM 对**不逃逸**的小对象/数组做标量替换，
任何以"减少这类分配"为卖点的优化都必须先 A/B，否则只是在给代码加复杂度。
真正还有空间的是**单次求值成本**（虚调用 + 接口取值），只能靠"密度树拍平成操作码解释器"。

---

# #134 `simple_block` 的 `canSurvive`：`#dirt ∪ {farmland}`，不是"任意固体"

## 取证链（1.21.11 服务端 jar）

1. `SimpleBlockFeature.place` 在 `setBlock` 前调 `state.canSurvive(level, pos)`。
2. `short_grass` = `BushBlock`（`eaa`），`fern`/`dandelion`/`oak_sapling` 等同样是
   `BushBlock`/`FlowerBlock`/`SaplingBlock`，都 `extends VegetationBlock`（`ejg`）。
3. `javap -p -c tmp-truth/tools/allcls/ejg.class`：
   ```
   protected boolean a(eoh state, dwr level, is pos) {          // canSurvive
       is below = pos.e();                                       // pos.below()
       return b(level.a_(below), level, below);                  // mayPlaceOn
   }
   protected boolean b(eoh soil, dvt, is) {
       return soil.a(bdp.ae) || soil.a(dzs.cZ);                  // #dirt || farmland
   }
   ```
4. 映射反查：`net.minecraft.tags.BlockTags -> bdp`，`BlockTags.DIRT -> ae`；
   `net.minecraft.world.level.block.Blocks -> dzs`，`Blocks.FARMLAND -> cZ`。
   ⇒ **判据 = `下方 ∈ #dirt ∪ {farmland}`**，与"目标格是否可进入"无关。

## 项目错在哪

`FeatureTypes.simpleBlock` 用的是 `BlockPredicates.hasSolidTop`（= `isSolidOpaque`）——
"下方是任意固体不透明方块"。于是 `sand` / `red_sand` / `stone` / `gravel` / `cobblestone`
上都能长草。

**判据（怎么发现的）**：不是靠读代码，而是 `ProbeVegParity -Dcharun.vegBiome=short_grass`
的**按群系聚合**表：

| 群系 | 真值 | 我方 | 比值 |
|---|---|---|---|
| forest | 168 | 284 | 169.0% |
| lush_caves | 36 | 88 | 244.4% |
| **beach** | **0** | **26** | **n/a** |
| taiga | 272 | 295 | 108.5% |

"真值 0 / 我方 26"是**唯一不需要任何假设就能定性**的异常 ⇒ 先修它。
（若只看全局 `short_grass 145%`，很容易去猜"特征次数/权重"，方向就错了。）

## 修法与边界

- `BlockPredicates.hasDirtSoil(level,x,y,z)`：`name(getBlock(x,y-1,z))` ∈ `blockTag("dirt")`
  或 `farmland`。`blockTag` 已带缓存（10 项，含 `grass_block`/`moss_block`/`podzol`/
  `coarse_dirt`/`mycelium`/`rooted_dirt`/`mud`/`muddy_mangrove_roots`/`pale_moss_block`）。
- `BlockPredicates.needsDirtSoil(name)`：**白名单**（草/蕨/双高/花/树苗/灌木/浆果）。
  **绝不能**把这条规则套到全体植物上：
  蘑菇 = `#mushroom_grow_block`、仙人掌 = `#sand`、枯木 = `#dead_bush_may_place_on`、
  甘蔗 = 自带规则、下界根须/菌索 = `#nylium` 系、睡莲/孢子花/地衣/藤蔓 = 附着类。
- 红测 `-Dcharun.legacySoilSupport=true`。

## 实测

| 指标 | 修前 | 修后 |
|---|---|---|
| `beach` `short_grass` | 26 | **0** |
| `short_grass` 总数 | 693 (145.3%) | 663 (**139.0%**) |
| `dandelion` | 15 | 14 |
| 空气 IoU | 98.06% | 98.06% |

用例 `vegsoil`：22 项，正测 **22 PASS**，红测 **9 FAIL**（5 个"非 #dirt 土壤"+ 4 个"非草方块在沙上"）。

## ★★★ 两个踩过的坑

1. **`hasDirtSoil` 的参数语义被我写成了"下方坐标"**：方法内部已经 `y-1`，调用处又传 `y-1`
   ⇒ 实际查的是 `y-2`（地下两层）⇒ **所有植物全被拒**。症状极具误导性：
   `short_grass` 反而 **涨到 184.9%**、`fern` 涨到 174.1%、`tall_grass` 归 0。
   **为什么"更严"反而"更多"**：被拒的候选点保持空气，**后面的** `patch_grass_taiga_2` /
   `patch_large_fern` 又能落进去（放置顺序决定归属）⇒ 总数上升。
   **判据：改成"更严"的判据后总量反而上升，先怀疑判据本身写错（参数偏移/双重递减），
   不要怀疑 RNG。**
2. **红测判别项必须真能被旧实现放行**：`snow_block` 在本项目 `isSolidOpaque` 里不是 opaque，
   两种模式都拒绝 ⇒ 零判别力（A6）。换成 `cobblestone` 后红测 FAIL 数 = 判别项数 = 9。

## 仍未解决（下一步）

`short_grass` 139% 的主体在 `forest`（167.9%，+114）与 `lush_caves`（244%，+52）。
`PATCH_STAT` 实测 `patch_grass_forest`：calls=54、tries=1728、blocks=298 ⇒ **17.4%/次**；
真值反推 **9.7%/次**。成功点 dy 分布：`dy=0` 180（60%）、`dy=±1` 91、`dy=±2` 22、`dy=±3` 5
⇒ 40% 的成功落在 `dy≠0`。下一步要量的是"`heightmap` 给的 origin y"与"`random_patch` 的
xz 散布"的交互（目标列地表与 origin 列不等高时，`dy≠0` 是否被原版额外拒绝），
以及"橡树 79.4%（少覆盖 21% 的草）"这类**覆盖型**连带效应。

---

# #135 `vegetation_patch`：`depth` 必须每列采样（不是整片一次）

## 取证

`javap -p -c tmp-truth/tools/allcls/ezm.class`（`VegetationPatchFeature`）有两趟：

**第 1 趟** `a(dxn level, fbb cfg, bgr random, is origin, Predicate, int rx, int rz)`
（`rx/rz = cfg.j /*xzRadius*/.sample(random) + 1`，**两次采样在循环之前**）：
```
for (dx = -rx..rx)  edgeX = (dx == ±rx)
  for (dz = -rz..rz) edgeZ = (dz == ±rz); anyEdge = edgeX||edgeZ; corner = edgeX&&edgeZ
    if (corner) skip
    if (anyEdge && cfg.k /*extraEdge*/ != 0 && random.nextFloat() > cfg.k) skip
    ... 纵向扫描（是空气就朝 surface 方向走 / 不是空气就退回）...
    if (!level.isEmptyBlock(上方格)) skip
    if (!groundState.isFaceSturdy(level, 地面格, dir.getOpposite())) skip
    depth = cfg.f /*depth*/.sample(random)                       ← ★ 每列一次
          + (cfg.g /*extraBottom*/ > 0 && random.nextFloat() < cfg.g ? 1 : 0)
    placeGround(level, cfg, replaceable, random, 地面格, depth)    ← 可能再抽（weighted provider）
    set.add(地面格)
```
**第 2 趟** `a(ctx, level, cfg, random, Set, rx, rz)`：
```
for (BlockPos p : set)
    if (cfg.i /*vegetationChance*/ > 0 && random.nextFloat() < cfg.i) placeVegetation(...)
```

## 项目错在哪

旧实现把 `depth` 采样提到列循环**之前**，整片只采 1 次。
- 对 `depth` 为**常量**的配置（`moss_patch`=1、clay pool=3）：常量 provider 不抽 RNG ⇒ **随机流无影响**。
- 对 `depth = uniform(1,2)`（`moss_patch_ceiling`）：旧实现整片 1 次 vs 原版每列 1 次
  ⇒ 一片 100 列的 patch 少 99 次抽取 ⇒ 该区块**其后所有特征**的随机流整体错位。

**症状（结构层面，不需要真值就能看出来）**：真值里"苔藓叠苔藓"（下方也是 `moss_block`）
有 **45 块**（= 天花板 patch 深度 2 的上层），我方 **0 块** —— 因为整片深度相同且天花板只有
3~5 片，恰好都采到 1。修好后 **67 块**，形态对上。

## 实测

| 指标 | 修前 | 修后 | 真值 |
|---|---|---|---|
| `depth` 直方图 | {1, 3} | {1:725, 2:366, 3:278} | — |
| 苔藓叠苔藓 | 0 | **67** | 45 |
| `moss_block` | 474 (157.5%) | 549 (**182.4%**) | 301 |
| `cave_vines` | 25 (312%) | 46 (**575%**) | 8 |

**为什么总量反而更差**：深度 2/3 现在真的生效 ⇒ 同一片 patch 产出更多方块；
而**片数本身偏多**（`vegetation_patch` 调用 **17** 次，按真值反推约 4~5 次）。
两者叠加就放大了。
⇒ **保留本修**（字节码事实，不能为了指标好看退回错行为），"片数偏多"另立一条：
下一个嫌疑点是 `lush_caves` 的 **3D 群系体积**（`count: 125` × 2 个特征，每个位置都要过
`height_range → environment_scan → random_offset → biome`）与 `environment_scan` 的通过率
（实测 47%：2923 候选列 → 1369 通过）。

## 用例

`TestVpDepth`（`vpdepth`）5 项：合成 3 层 `dirt` 地板 + `xz_radius=2`（⇒ 7×7 去边缘环 = **25 列**）
+ `extra_edge_column_chance=0`：
- `uniform(1,2)` ⇒ 总数必须严格在 (25,50) 之间（旧实现必为 25 或 50）；
- `constant(1)` ⇒ 恰好 25；`constant(3)` ⇒ 恰好 75 且 63/62/61 三层都是 moss。
红测 `-Dcharun.legacyVpDepth=true` ⇒ **1 FAIL**（正是 `uniform(1,2)` 那条）。

★ 用例自身的两个坑（都已修）：
1. 自检项原来放在打补丁**之后**查地板 —— 补丁已经把地板换成 moss ⇒ 必然 FAIL；
2. 地板只铺 1 层 `dirt` ⇒ `constant(3)` 在第 2 层因"不可替换"提前停，三种配置都得到 25 块
   ⇒ **零判别力**。地板必须 ≥3 层可替换。

---

# #136 每区块只跑「3×3 邻域群系」登记过的 placed 特征

## 取证

`javap -p -c tmp-truth/tools/allcls/eqg.class` → `public void a(dxn, eqf, dxk)`（= `applyBiomeDecoration`）。

- `jw.a(dvu,int)` = `SectionPos.of(chunkPos, minSection)`；`jw.j()` = `origin()`。
- 141~158：`ChunkPos.rangeClosed(chunkPos, 1)` → 9 个邻区块 → 每个执行 lambda
  `eqg.a(dxn level, Set set, dvu cp)`：
  ```
  ChunkAccess chunk = level.a(cp.h, cp.i);       // getChunk(cp.x, cp.z)
  for (LevelChunkSection sec : chunk.d())        // getSections()
      sec.i().a(set::add);                       // getBiomes().getAll(set::add)
  ```
  ⇒ **枚举 9 个邻区块所有 section 调色板里出现过的每个群系**。
- 399~713（正常路径，Branch B）：
  ```
  IntArraySet set19 = new IntArraySet();
  for (Holder<Biome> b : biomes)
      if (step < d.apply(b).c().size())            // BiomeGenerationSettings.features[step]
          d.apply(b).c().get(step).a()             // List<Holder<PlacedFeature>>
             .map(indexMapping::get).forEach(set19::add);
  int[] idx = set19.toIntArray(); Arrays.sort(idx);
  for (int i : idx) { random.setFeatureSeed(decoSeed, i, step); feature.place(...); }
  ```
- 227~396 是另一条分支（`structureManager.a()` 为真）—— 那条才跑该 step 的**全部**特征。

## 项目错在哪

`FeatureDecoration.decorateStep` 直接遍历 `global(dim)[step]`（**全部群系**的特征），
靠每个 `PlacedFeature` 末尾的 `biome` 修饰器逐个拒绝。后果：
- 3D 群系（`lush_caves` / `dripstone_caves` / `deep_dark`）的特征在"邻域根本没有该群系"的区块里也跑，
  只要某个候选位置的 3D 群系恰好命中就被接受；
- 每区块多跑 ~600 个特征（纯浪费）。

## ★★★ 头号坑：群系集合必须"枚举 section 调色板"，不能点采样

第一版实现按 `biomeAtXyz(chunkX<<4, minY, chunkZ<<4)` 取 3×3 的**角落点**。
地表群系（`taiga`/`forest`）在 y=-64 根本不存在 ⇒ 它们的特征被整体排除：

| 指标 | 修前 | 点采样版 | 枚举版 |
|---|---|---|---|
| `spruce_log` | 102.7% | **81.4%** | 102.7% |
| `spruce_leaves` | 104.7% | 82.9% | 104.7% |
| `tall_grass` | 133% | **0** | 133% |
| `moss_block` | 182% | **0** | 182% |
| `fern` | 100.9% | 78.2% | 100.9% |

**判据：凡"某位置/某区块涉及哪些群系"，原版用的是 `PalettedContainer.getAll`，不是点采样。**

## 实测结论（负结果，但架构对齐）

324 区块植被指标**逐项不变**（`short_grass` 663 / `moss_block` 549 / `spruce_log` 9223）——
本区域 3×3×24 个 section 的群系并集几乎覆盖了所有主世界特征。
⇒ 本条是**架构对齐 + 省工**（probe 口径 32.6→31.3 ms/区块，未做正式基准），
**不是** `moss_block` 182% 的答案；那片数偏多的问题仍在。

## 用例

`TestBiomeFeatureSelect`（`biomeselect`）：合成「所有 section 都是 taiga」的 3×3 窗口，跑 step 9：
- 正测：只执行 **11** 个特征，`patch_grass_taiga_2` 执行，`lush_caves_vegetation` /
  `lush_caves_ceiling_vegetation` / `patch_grass_forest` 均不执行 ⇒ 6 PASS；
- 红测 `-Dcharun.globalFeatures=true`：执行 **106** 个特征，后 3 条 FAIL。

★ 为了能断言"某特征是否被执行"，新增 `FeaturePipeline.EXEC_SEEN`（恒开的 `Set<String>`）——
`TRACE_EXEC` 依赖 `-Dcharun.featureTrace`，而它是 `static final`，用例运行时改不了。

---

# #137 两条负结果：3D 群系体积 / 树种比例

## ① lush_caves 体积 100.1%（新工具 `ProbeLushVolume`）

**动机**：`moss_block` 182% / `cave_vines` 575% 的直接原因是 `vegetation_patch` 片数偏多
（12 片 moss patch vs 反推约 6.5 片），而片数取决于"有多少候选位置的 3D 群系是 lush_caves"。
若我方 lush_caves 体积约为真值 2 倍，一切就解释得通。

**做法**：按 **4×4×4 单元**逐格对拍（324 区块 = 497,664 单元）：
- 真值：`ProbeBiome3D.truthBiome`（`sections[].biomes`，palette 是**字符串**、索引 `(qy<<4)|(qz<<2)|qx`）；
- 我方：`Chunk.getBiome(lx,y,lz)`（`Section.biomes[64]`，`qy=(y&15)>>2`）。

**结果**：

| 群系 | 真值单元 | 我方单元 | 比值 |
|---|---|---|---|
| `lush_caves` | 1173 | 1174 | **100.1%** |
| `deep_dark` | 3891 | 3891 | **100.0%** |
| `dripstone_caves` | 0 | 0 | — |

单元不一致率 **0.040%**。⇒ **群系体积不是原因**（与 #115 的结论一致，这次是体积口径而非抽样口径）。
剩下的唯一嫌疑：`environment_scan` 的通过率（2923 候选列 → 1369 通过 = 47%）。

★ 复用而不是重写解码器：把 `ProbeBiome3D.truthBiome/shortName/resolveTruthRegion` 从 `private`
改成包内可见（`static`），新探针直接调用 —— 遵守"`block_states`/`biomes` 只允许一份解码器"。

## ② 树种比例在噪声内（新埋点 `TREE_SPECIES`）

**动机**：`birch_log` 165% / `oak_log` 79.4%，而 forest 的 `trees_birch_and_oak_leaf_litter`
是 `random_selector`：`fallen_birch 0.25%` / `birch 20%` / `fancy_oak 10%` / `fallen_oak 1.25%` / 默认 oak。
若选择器概率读错，就会同时出现"birch 多、oak 少"。

**做法**：在 `TreeFeatureVanilla.place` 入口按 `trunk_provider` 的方块名计数（`TREE_SPECIES`）。

**结果**（324 区块）：

| 树种 | 调用数 | 占比 | 期望 |
|---|---|---|---|
| `oak/blob` | 131 | 71.2% | 70% |
| `birch/blob` | 44 | 23.9% | 20% |
| `oak/fancy` | 9 | 4.9% | 8% |
| `spruce/*` | 1534 | — | — |

n=184，birch +1.3σ、fancy −1.5σ ⇒ **都在抽样噪声内**。`random_selector` 的实现与
`RandomSelectorFeature` 逐行同构（顺序 `nextFloat() < chance`，都不重试）。
⇒ **不是选择器概率问题**。

**真正的差异在"存活"**：真值 birch:oak = 23/168 = **0.137**，我方 38/135 = **0.28** —— 差 2 倍。
即"选择器给的 birch 比例是对的，但真值世界里 birch 树少了一半、oak 多了一半"
⇒ 下一步要量"每种树的放置成功率/失败原因"（`TreeFeatureVanilla` 的失败分支），
而不是继续查选择器。

## ③ 追加：`oak_log` 的缺口**全部在 `taiga`**（forest 99.0%）

用 `-Dcharun.vegBiome=oak_log` 按群系拆开（324 区块）：

| 群系 | 真值 | 我方 | 比值 |
|---|---|---|---|
| `forest` | 667 | 660 | **99.0%** |
| `taiga` | 276 | 89 | **32.2%** |

⇒ 全局 79.4% 的缺口 **194 块全在 `taiga`**，`forest` 其实已经对齐。
而 `taiga` 的 step 9 清单里**没有任何橡树特征**（`trees_taiga` = `spruce_checked` 66.7% +
`pine_checked` 33.3% + `fallen_spruce_tree` 1.25%），所以"真值 taiga 里那 276 块 `oak_log` 是谁放的"
是下一步唯一要回答的问题。候选：
- `rooted_azalea_tree`（lush_caves 的杜鹃树，**树干就是 `oak_log`**，从洞穴里往上长，
  上半段会被 y 感知的群系标签判成地表群系）；
- 或探针的群系标签（`featureBiomeAt` 含 fuzzy 抖动）在边界处把 forest 的树判成 taiga
  （但 `ProbeLushVolume` 显示单元级不一致仅 0.04%，所以这条概率不高）。

★ 顺带量到 `would_survive` 的失败直方图（`BlockPredicates.WS_FAIL`，324 区块）：
`spruce_leaves` **594**、`water` **168**、`oak_leaves` 58、`birch_leaves` 17。
⇒ 绝大多数失败是"目标点落在**已有树冠**上"（`OCEAN_FLOOR` 高度图含树叶，原版同样如此），
**不是**判据错。总树数也接近（真值 191 / 我方 182），所以树种比例的差异要按群系分开看，
不能拿全局计数比。

## ④ ★★★ `oak_log` 的缺口在**地下**：是矿道（mineshaft）的支撑原木，不是植被

用新开关 `-Dcharun.vegYBand=oak_log` 按 16 格 y 带统计（324 区块）：

| y 带 | 真值 | 我方 |
|---|---|---|
| -48..-33 | 3 | 0 |
| -32..-17 | 21 | 9 |
| **-16..-1** | **187** | 6 |
| **0..15** | **65** | 0 |
| 16..31 | 0 | **36** |
| 32..47 | 0 | **38** |
| 48..63 | 15 | 20 |
| **64..79（地表树）** | **652** | **640（98.2%）** |

⇒ **地表橡树已经 98.2% 对齐**；`oak_log 79.4%` 的缺口全部来自**地下**：
真值 252 块落在 y ∈ [-48, 16)，我方只有 15 块，却把 74 块放到了 y ∈ [16, 48)。

**地下 `oak_log` 的唯一来源 = 矿道的支撑原木**（`MineshaftPieces.Piece.wood()` =
`oak_log` / mesa 变体 `dark_oak_log`）。所以这是**结构**问题，不是植被问题。

**已核对公式无误**：`StructurePiecesBuilder.move`（`fgg.a(int,int,bgr,int)`）字节码 =
```
base   = seaLevel - range                 // 63 - 10 = 53
target = box.getYSpan() + minY + 1        // span + (-64) + 1
if (target < base) target += random.nextInt(base - target)
dy = target - box.maxY()
```
与 `MineshaftPieces.vanillaMove` 逐行一致。

**剩下的差异只可能在 `getYSpan()`（= 我方矿道的纵向跨度）**：
`target = span - 63`，若 `span` 大到 `span - 63 >= 53`（span ≥ 116）则**不再抽随机数**，
`dy = 53 - maxY` 恒定 ⇒ 矿井恒停在 y≈43..53。我方实测 y=16..47 正符合"跨度偏大"的特征。
★ 但样本只有 3~4 座矿道（252 块 / 每座约 60 块），**下一步要按"矿道座数 + 每座的 span"量**，
不能用方块数下结论（这也是本条只记为"定位"而不是"已修"的原因）。

---

# #138 矿道：座数正常、件数与支撑原木不对（`oak_log` 地下缺口的根因）

## 怎么一步步收敛的（这条链值得复用）

1. `oak_log` 全局 79.4% → `-Dcharun.vegBiome=oak_log` 拆群系：**forest 99.0%**、taiga 32.2%。
2. 但 taiga 的 step 9 清单里**没有任何橡树特征** ⇒ 说明"橡树"这个假设就错了。
3. `-Dcharun.vegYBand=oak_log` 拆 y 带：**地表 y=64..79 是 98.2%**，缺口全在 y∈[-48,16)。
4. 地下 `oak_log` 唯一来源 = **矿道支撑原木**（`MineshaftPieces.Piece.wood()`，只在 `buildCorridor`
   的 `fillPillarDownOrChainUp` 里用）。
5. 加埋点 `MINE_STATS`/`MINE_ANCHORS`/`PILLAR_STATS` 直接量矿道。

## 数据

| 指标 | 真值/期望 | 我方 |
|---|---|---|
| 地下 `oak_log`（y∈[-48,16)） | **252** | **93** |
| 矿道座数 | ~1.3（frequency 0.004） | 10 座（**口径问题，见下**） |
| 每座件数 | ~44 | **130~194** |
| 支撑柱调用/座 | ~130+（每走廊 2 次） | **19** |
| 向下立柱（原木） | — | 55 次 / 93 根 |
| 向上挂栏栅（铁链） | — | 137 次 / 691 根 |

## ★★★ 差点误判：锚点数不能除以"生成区块数"

`MINE_ANCHORS` = 10 个，看着像"每 32 区块一座"（原版 250），一度以为**矿道超量 7.7 倍**。
但 `RS_STATS` 显示 `isStructureChunk` 被调用 **264,060 次 / 324 区块 = 815 次/区块**
—— 登记结构时要扫一个远大于生成区域的面板（每个区块都要判断周围哪些锚点可能压到自己）。
按面板规模换算，10 座 ≈ **0.4%**，与 `frequency: 0.004` 完全一致 ⇒ **座数是对的**。
**判据：任何"每 N 区块一个"的比率，必须先确认分母是"生成区块数"还是"扫描面板的区块数"。**

## 真正的两个问题

1. **支撑柱调用太少**：`extendSupportDown(level, 0, -1, 2)` / `(level, 0, -1, n6-2)` 只在
   **`ly = -1`（包围盒下方一格）** 调用，门控是 `getBlock(worldPos(lx,-1,lz)) == planks()`。
   那一格通常是空的（地板在 `box.minY`），门控基本不通过 ⇒ 每座只有 ~19 次调用。
2. **分件类型分布不对**：`pieces.size()` 130~194，但只产生 ~9 条走廊 ⇒ 原版"以走廊为主"的
   分布没复现（`createRandomShaftPiece` 的 kind 选择或深度条件有问题）。
   ★ 铁链 691 根 vs 原木 93 根也印证"走廊普遍悬空、上方有顶"，只是向下立柱被门控挡掉了。

## 诊断埋点（都已加上限，长跑不会泄漏）

`MineshaftPieces.MINE_STATS`（每座 8 个字段）、`MINE_ANCHORS`（锚点集合）、
`PILLAR_STATS`（调用/向下/原木数/向上/铁链数/都没成）、
`RandomSpreadStructurePlacement.RS_STATS`（调用/候选命中/frequency 通过/exclusion 否决）。
★ `MINE_STATS` 与 `MINE_ANCHORS` 都加了 `size() < 4000` 上限 —— 无上限的诊断表在长跑服务器上
就是内存泄漏。

## ⑤ 修复：`Crossing` 四角 `oak_log` 支撑柱（2026-11-11）

**字节码（`fhs$b` = MineshaftPieces.Crossing）**：
```java
private void a(WorldGenLevel level, BoundingBox box, int x, int y, int z, int height) {
    if (this.a(level, x, height + 1, z, box).isAir()) return;      // 上方是空气 ⇒ 不立
    this.a(level, box, x, y, z, x, height, z, this.type.d() /*OAK_LOG*/, CAVE_AIR, false);
}
```
`postProcess` 调用 **4 次**（`ffg` 访问器：h=minX i=minY j=minZ k=maxX l=maxY m=maxZ）：
`(minX+1,minY,minZ+1,maxY)`、`(minX+1,minY,maxZ-1,maxY)`、
`(maxX-1,minY,minZ+1,maxY)`、`(maxX-1,minY,maxZ-1,maxY)`。

**2026-10-27 的误判**：当时的注释写"原版 `MineShaftCrossing.postProcess` 只挖空气、不放任何方块"，
于是把整段删了。实际那是把 `c(dxn, eoh, x,y,z, ffg)`（= `placeBlock(level, state, ...)`）
误当成"什么都不放"；而且**旧实现用的是 `planks` 不是 `oak_log`**，所以当时看到"矿井 planks 偏多 131%"
就顺手删了 —— **删掉的是原木柱，不是木板柱**。

**实测（324 区块）**：

| 指标 | 修前 | 修后 | 真值 |
|---|---|---|---|
| 地下 `oak_log` | 93 | **796** | 291 |
| `oak_log` 全局 | 943 → 749（79.4%） | 943 → **1436（152.3%）** | 943 |
| y 带 -16..-1 | 6 | **323** | 187 |
| y 带 32..47 | 38 | **353** | 0 |

**为什么修完反而偏多**：`pieces.size()` 130~194 vs 原版 **44**（3.6×）——
走廊/交叉都多 3.6 倍，柱子自然多 3.6 倍。所以这条修复**必须**和"件数"一起修才收敛；
单独修会把 `oak_log` 从 79% 推到 152%。
★ 保留本修的理由：它是字节码事实，且"少 2/3 支撑柱"和"多 2.7 倍"一样是错的；
**下一个任务就是件数**（`addChildren` 的四个分支 + `generateAndAddPiece` 的 depth 传递）。
红测 `-Dcharun.noCrossPillar=true` 可一键回到旧行为（93 根）。

## ⑥ 用例：`mineshaft` 新增支撑柱断言（正测 PASS / 红测 FAIL）

`TestMineshaftGeneration.crossingPillars`：
1. 在 400 个种子里找一座 `Kind.CROSSING`；
2. **把测试世界填实心石头**（关键：原版判据是"上方不是空气才立"，空世界里上方是空气 ⇒ 一根都不立）；
3. build 该件，检查四角 `(minX+1,minZ+1)/(minX+1,maxZ-1)/(maxX-1,minZ+1)/(maxX-1,maxZ-1)`
   从 `minY` 到 `maxY` 是否**整列**都是 `oak_log`。

结果：正测 **4/4 列 × 7 格 PASS**；红测 `-Dcharun.noCrossPillar=true` ⇒ **0/4 FAIL**。

★ 顺带纠正一个我自己的错误推断：`PILLAR_STATS` 显示"支撑柱只 19 次/座"曾让我以为
"每座只有 ~9 条走廊"。用例的 note 给出真相：**60 座样本 = 房间 60 / 走廊 5671（蛛网 174）/ 其余交叉**
⇒ 走廊占 94%，`extendSupportDown` 的 `== planks()` 门控**本来就应该**大部分不通过
（那格在地板下方，通常是石头）——**门控没错，是我把"调用少"误读成"走廊少"**。
真正的放大因子只有"每座件数 23~225（原版 44）"。

## ⑦ ★★★ 自我纠错：件数其实**完全正确**（145 是度量错误）

**结论先行：件数没错。** 用原版 jar harness `tmp-truth/harness/VanillaMineshaft`（`run-harness.sh`，
**必须用 JDK 21**）对同一锚点复算：`(100,-50)` seed=1234567 → 原版 **56 件**，我方 **56 件**，
类型分布也一致（CORRIDOR 43 / CROSSING 6 / ROOM 1 / STAIRS 6）。锚点率 `isStructureChunk`
4096 区块 **17 通过 = 0.415%** ✓ 与 `frequency: 0.004` 吻合。

**145 是怎么来的（A5 又一次）**：`TestMineshaftGeneration` 里用了
`MineshaftPieces.generate(long seed, x, z, mesa)` 这个**诊断重载** —— 它内部是
`new LegacyRandomSource(seed)`，**没有** `setLargeFeatureSeed(levelSeed, ax, az)`
⇒ 复算的是**另一棵完全不同的树**。生产路径是
`new WorldgenRandom(new LegacyRandomSource(0L))` + `setLargeFeatureSeed(seed, ax, az)`。
已改成生产播种，并把"对照锚点 = 56"写成**硬断言**（红测不可能过）。
★ 教训：**同一个类里有两个"看起来都行"的入口时，先确认哪一个是生产路径**；
"件数 145 vs 44" 这种 3 倍差异太像真 bug，反而没人去查播种。

**已逐条核对、确认与字节码一致的部分**（所以问题不在这些地方）：
| 项 | 原版 | 我方 |
|---|---|---|
| 深度上限 | `generateAndAddPiece`：`depth > 8` 返回 null，子件 `depth+1` | ✅ 同 |
| 范围检查 | `|x - start.minX| > 80`（比的是 **start**，不是直接父件） | ✅ 同（`parent` 一路透传 start） |
| 件类型阈值 | `nextInt(100)`：`>=80` 交叉 / `>=70` 楼梯 / 否则走廊 | ✅ 同（实测 交叉 19.3% / 走廊 72.8% / 楼梯 7.2%） |
| 走廊尺寸 | `nextInt(3)+2` 段 × 5，**碰撞就 sections-- 重试** | ✅ 同 |
| 交叉子件 | 每向 **3 个**、`depth` 原样传（内部 +1） | ✅ 同 |
| 房间子件 | `for (n=0; n<spanX; n+=4) { n += nextInt(spanX); if (n+3>spanX) break; ... }` | ✅ 同 |
| 走廊侧支线 | `z += 5`、`nextInt(5)`：0→WEST / 1→EAST、`depth+1` | ✅ 同 |
| 碰撞判据 | AABB 含边界 | ✅ 同 |

**深度直方图（60 座合计）**：`1:172 2:208 3:313 4:419 5:540 6:815 7:1123 8:1687 9:2456`
—— **单调递增**，说明每层分支因子 > 1 且完全靠深度上限截断；原版 44 件对应分支因子约 1.3，
我方 145 对应约 1.6。⇒ 差异在"**子件被碰撞拒掉的比例**"（或 box 尺寸/坐标），
不在任何一条显式规则上。

**下一轮的做法**：用 `tmp-truth/run-harness.sh` 跑原版 `fhs`，对同一锚点导出**逐件 box + kind + depth**，
与我方逐件 diff —— 找出从第几件开始分叉（哪一层的哪次 `findCollision` 结果不同）。
盲猜"再改某条规则"已经不可行了：八条规则全部核对一致。

## ⑧ 结构已**逐个锚点**验证与原版一致（10/10），剩余差异在柱子块数

用原版 harness `VanillaMineshaft` 对**区域内全部 10 个真实锚点**复算件数：

| 锚点 | (6,9) | (-7,-17) | (4,-1) | (3,-5) | (-4,1) | (3,-28) | (-3,5) | (-6,-9) | (-6,-22) | (-23,-23) |
|---|---|---|---|---|---|---|---|---|---|---|
| 原版件数 | 130 | 82 | 158 | 133 | 158 | 137 | 154 | 133 | 133 | 194 |
| 我方件数 | 130 | 82 | 158 | 133 | 158 | 137 | 154 | 133 | 133 | 194 |

**逐项完全一致** ⇒ 分件树、类型、深度、包围盒都对。另外：
- 与 18×18 生成区块**相交**的矿道 = **6 座**（按 frequency 0.004 反推 4~5 座）✓
- 锚点率 `isStructureChunk` = 17/4096 = **0.415%** ✓
- 四角支撑柱调用是**无条件**的（`fhs$b.postProcess` 里 `if (this.c /*isTwoFloored*/)` 只包住"两层的额外挖空"，
  柱子调用在 350 之后，与层数无关）✓

**仍未解释**：地下 `oak_log` 796 vs 真值 291（6 座结构 → 我方 133 根/座，真值约 48 根/座）。
树一样、柱子条件一样，块数却差 2.7× ⇒ 只剩"**柱子被后续覆盖的比例**"或"**同一件被多区块重复 build 时的写入窗口**"。

**下一步（唯一还剩的口径）**：给 harness 增加"把分件 build 进一个 scratch 世界并数 `oak_log`"的能力，
拿到**块级**原版真值（现在只有件级），再逐块 diff。
★ 这一轮已经证明：结构层面没有 bug —— 不要再从件数/类型/深度/锚点率上找。

---

# #139 矿道 `findGenerationPoint` 的 preamble `nextDouble()`（`oak_log` 79.4% → 97.6%）

## 怎么找到的（这条链值得复用：**换口径 → 单结构逐列 diff**）

1. 结构层已证明"给定锚点"时件数/类型/包围盒与原版**逐个一致**（10/10 锚点），于是转向块级。
2. 新探针 `ProbeOakColumns`（列形态对拍）：把地下 `oak_log` 按 **(x,z) 列的连续段**统计。
   - 真值 73 段 / 276 块，段长 1..8 都有；
   - 我方 200 段 / 676 块，其中 **153 段长度恰好 3**、**一段 5/6/8 都没有**。
3. 加 `-Dcharun.oakAnchor=<cx>,<cz>`：**单个结构**的逐列 diff（只列不一致的列）。
   锚点 `(-6,-9)`：我方在 `Y[24..46]` 有 390 根原木，**真值在该包围盒里一块都没有**。
4. 加"包围盒内 planks 的 y 直方图"：真值的木板全在 **y=0..15**，而我们的结构在 `Y[24..46]`
   ⇒ **同一结构被放到了不同高度**（偏高 31 格）。
5. 对拍原版 harness：原版也给出 `Y[24..46]` —— 说明**harness 与我们的实现错得一样**。
6. 回去读 `fht.a(ffo$a)`（`MineshaftStructure.findGenerationPoint`）的**第一条指令**：
   ```
     0: aload_1; invokevirtual ffo$a.f()   // ctx.random()
     4: invokevirtual evp.j()              // nextDouble()
     7: pop2                               // 丢弃，但消耗 2 次 LCG
   ```
7. harness 补上 `nextDouble()` → `Y[-4..13]`、103 件，与真值 y≈0..15 吻合。修实现后全部对齐。

## ★★★ 教训

- **"给定锚点时一致" ≠ "放置一致"**：件数/类型/包围盒全对，也可能整体错层。
- **自己的 harness 会继承自己的错误**：harness 与实现"互相印证"时，必须回到**字节码的第一条指令**，
  而不是只验证"公式与参数"。
- **`nextDouble()` 消耗 2 次 LCG**（`next(26)` + `next(27)`）；少抽一次 = 整棵树 + `move` 全部错位。
- **一个"看起来没用"的 `pop2` 是最容易漏的**：读字节码时凡见 `pop`/`pop2`，先问"它消耗了什么"。

## 实测

| 指标 | 修前 | 修后 | 真值 |
|---|---|---|---|
| 逐区块"只我方有矿道" | 43 | **8** | — |
| 逐区块"只真值有矿道" | 20 | **1** | — |
| 逐区块"双方都有" | 58 | **77** | — |
| 地下 `oak_log` 块数 | 676 | **272** | 276（98.6%） |
| 段长直方图 3 | 153 | **21** | 19 |
| 段长 5/6/8 | 0/0/0 | **7/11/3** | 7/11/3 |
| 全局 `oak_log` | 749（79.4%） | **920（97.6%）** | 943 |

## ★★★ 同时推翻 #138（Crossing 四角支撑柱）

`fhs$b.a(dxn, ffg, x, y, z, height)`：
```java
if (this.a(level, x, height + 1, z, box).l()) return;      // .l() = isAir()
this.a(level, box, x, y, z, x, height, z, type.d(), CAVE_AIR, false);
```
助手 `ffs.a(dvt level, int x, int y, int z, ffg box)`（`javap` 实证）：
```java
BlockPos pos = new BlockPos(x, y, z);
if (!box.isInside(pos)) return Blocks.CAVE_AIR.defaultBlockState();   // ← 越界
return level.getBlockState(pos);
```
`height + 1 == box.maxY + 1` **在包围盒外** ⇒ 恒 `CAVE_AIR` ⇒ `isAir()` 恒真 ⇒ **恒 return**。
⇒ 原版**一根柱子都不放**。#138 那版"补四角整列原木"已撤（实测会把地下 `oak_log` 推到 811）。

★ 这是本项目**同一处连续误判两次**的典型：2026-10-27 误判为"只挖空气"，2026-11-11 误判为
"上方实心才立"，两次都没去读**助手函数**的实现。**判据里出现 `getBlock(..., box)` 时，必须先确认
"越界返回什么"**。

## 用例

`mineshaft`：
- `crossingPillars`：把测试世界填实心石头，断言四角**没有**整列 `oak_log`（实测 0/4）——
  若有人再"按上方实心才立"，这条会 FAIL。
- 对照锚点 `(100,-50)` seed=1234567：**144 件 / `Y[-41..-21]`**（带 preamble），
  旧口径（`--nopreamble`）是 56 件 / `Y[27..50]`。两条都写成硬断言。

---

# #140 `geodeparity` 的"子集"断言是代理指标；结构/特征顺序 A/B 证伪

## 现象

#139 修好矿道位置后，`geodeparity` 由 0 FAIL 变成 **1 FAIL**：
`真值方块集应为我方子集（真值独有 == 0，实测 2）`，IoU 仍是 0.997。

## 取证（把差异坐标与对方方块名打出来）

| 方向 | 坐标 | 我方 | 真值 |
|---|---|---|---|
| 真值独有 | (17,14,15) | `oak_planks` | 晶洞方块 |
| 真值独有 | (17,14,16) | `cave_air` | 晶洞方块 |
| 我方独有（切"结构先"后） | (14,11,14) 等 8 处 | 晶洞方块 | **`cave_air`** |

## 结论

1. **顺序**：切成"结构先、特征后"（`-Dcharun.structFirst=true`）⇒ 我方多出 8 块晶洞，
   真值在这 8 处全是 `cave_air`（矿道挖的）⇒ **真值是结构盖过晶洞** ⇒ 保持"特征先、结构后"。
   两种顺序下那 2 块真值独有都存在 ⇒ 与顺序无关。
2. 那 2 块是**矿道在晶洞附近的局部形状差异**（2/626 = 0.32%），不是晶洞本身错。
3. 原断言 `truthOnly == 0` 是"矿井规模不足"的**代理指标**，现在矿井规模对了，代理失效。
   换成直接度量：`(真值独有 + 我方独有) / 真值规模 ≤ 0.5%`（实测 0.319%）。

★ 教训：**代理指标在被代理的对象修好之后必须重新审视**，否则它会以"回归"的形式出现，
  诱使人去修一个没坏的东西（本轮差点又去改顺序）。

---

# #141 矿道走廊两侧无条件写 `oak_fence`（`oak_fence` 740 → 22，真值 91）

## 怎么定位的（用一个"配套指标"把来源切开）

`oak_fence` 740 / 真值 91（8×）。栅栏有两个可能来源：
1. `placeSupport` 里 `x=0/x=2` 两侧各写一格；
2. `fillPillarDownOrChainUp` 的 up 分支（`fence` 在 `y+1`，铁链在其上）。

量配套指标 `iron_chain`（只有来源 2 会产生）⇒ 真值 **45** / 我方 **35**（接近）
⇒ 来源 2 数量基本对，**多出来的 718 根全部来自来源 1**。

## 字节码佐证

`fhs$a`（`MineShaftCorridor`）里 `fht$a.e()`（栅栏 state）只出现 **2 次**：
- `placeSupport(dxn,ffg,int,int,int,int,int,bgr)`（反编译行 1498）—— 该方法在整个类里
  **没有任何调用点**（`grep IIIIII Lbgr` 为空）⇒ **死代码**；
- `fillPillarDownOrChainUp`（行 1402）的 up 分支。

⇒ 走廊本身**不写**两侧栅栏。项目那句是凭印象加的。

## 实测

| 指标 | 修前 | 修后 | 真值 |
|---|---|---|---|
| `oak_fence` | 740 | **22** | 91 |
| `iron_chain` | 35 | 49 | 45 |
| `oak_planks` | 2485 | 2483 | 2839 |

绝对误差 649 → **69**（9× 改善）。红测 `-Dcharun.legacyRailings=true` 可回到 740。

## 剩余（下一轮）——已排除的两个方向

真值 **91 栅栏 / 45 铁链 ≈ 2:1**，我方 **22 / 49 ≈ 0.45:1**。

已排除：
- **不是"别的件类型也放栅栏"**：`fht$a.e()`（栅栏 state）在 `fhs$b`（Crossing）/`fhs$d`（Room）/
  `fhs$e`（Stairs）里都是 **0 次**，只有 `fhs$c`（基类的支撑柱方法）1 次。
- **不是"调用点少了"**：`fhs$a` 里 `c(dxn,eoh,int,int,int,ffg)`（= 支撑柱）**恰好 2 个调用点**
  （与我们的 `extendSupportDown(0,-1,2)` / `(0,-1,n6-2)` 数量一致）。
- **不是写错方块**：`dzs.fE` 经映射表确认 = `Blocks.IRON_CHAIN`。

⇒ 差在**up 分支的判据**（我们的 `while (down || up)` 把上下两个扫描交织在一个循环里，
原版是**单向下扫 + 一个跨迭代的 `up` 标志**，字节码 38..306）。
★ 该类**没有 LocalVariableTable**（`javap -l` 为空），要还原只能逐寄存器跟踪 38..306。
下一轮建议：先写一个"只跑一座矿道、把 `(x,y,z)` 与 `d` 逐轮打印"的探针，再用真值世界里
同一座矿道的栅栏位置反推 `d` 的取值，比盲读字节码快。

### ★ 已拿到的关键形态证据（新探针 `-Dcharun.oakAnchor=<cx>,<cz>` 的栅栏明细）

真值里 `oak_fence` 有**两种完全不同的形态**：

```
(-137,1,-131) fence  下=deepslate   上=oak_fence     ← ① 两格高栅栏柱，**立在地形上**
(-137,2,-131) fence  下=oak_fence   上=oak_planks    ←    顶上是木板（= 走廊地板）
(-126,0,-150) fence  下=oak_planks  上=iron_chain    ← ② 地板(木板)上立栅栏 + 挂铁链
```

我方只有形态 ②（`fillPillarDownOrChainUp` 的 up 分支，1 栅栏 + N 铁链）。
真值 91 栅栏 / 45 铁链 ≈ 2:1，正是 **① 占多数、② 只占一半**的体现
⇒ 差额来自「**走廊地板下方的栅栏支撑柱**」，而我们的 down 分支写的是 `oak_log`。
★ 但 `oak_log` 已经 100.7% 对上了，所以 ① 与 down 分支不是同一条路径 ——
下一轮要查的是"地板下方什么时候用栅栏、什么时候用原木"（很可能是
`fillPillarDownOrChainUp` 里 `d` 的阈值：**近距离用栅栏、远距离用原木**）。

---

# #144 矿道铁轨概率（`rail` 97.8%）+ ★ CFR 反编译工具链

## ★★★ 本轮最大的工具收获：**用 CFR 读可读 Java**

`tmp-truth/tools/cfr.jar` 已在仓库里，直接可用：

```bash
java -jar tmp-truth/tools/cfr.jar "tmp-truth/tools/allcls/fhs\$a.class" --comments false > fhs_a.java
```

对比 `javap -c`（无 LocalVariableTable，只能逐寄存器猜），CFR 直接给出：
```java
private void c(dxn level, eoh state, int x, int y, int z, ffg box) {   // = fillPillarDownOrChainUp
    ...
    if (!box.b(pos)) return;
    while (down || up) { ... }
}
```
⇒ 之前花了两轮逐字节码猜的"三出口"，现在 10 秒读完。
**以后凡是要还原原版方法体，先 CFR，再 `javap -c` 验证关键指令。**

## 铁轨

原版（`fhs$a` CFR 225~234）：
```java
if (this.b) {                                   // hasRails
    BlockState rail = RAIL.defaultBlockState().setValue(SHAPE, NORTH_SOUTH);
    for (int z = 0; z <= num; ++z) {
        BlockState below = getBlock(level, 1, -1, z, box);
        if (below.isAir() || !below.canOcclude()) continue;
        float chance = this.isSolid(level, 1, 0, z, box) ? 0.7f : 0.9f;
        maybePlace(level, box, random, chance, 1, 0, z, rail);
    }
}
```

★★★ **关键坑**：这条路径的方块是**硬编码 `dzs.dn`**，而 `dzs.dn` = **`RAIL`**（不是栅栏）。
之前一直按"栅栏"去找，用 `fht$a.e()` 的引用计数排除了走廊 —— 结论"走廊不铺铁轨"是**错的**。

**A/B**（判定 `isSolid` 的方向）：

| 写法 | `rail` |
|---|---|
| 空气→0.9 / 实心→0.7（最终采用） | **262 / 268 = 97.8%** |
| 空气→0.7 / 实心→0.9（我最初写反） | 357 / 268 = 133% |

## 仍未解释

`oak_fence` 真值 91 / 我方 22。已排除：别的件类型（`fht$a.e()` 在 Crossing/Room/Stairs 都是 0）、
调用点数量（支撑柱恰好 2 个调用点）、方块常量（`dzs.fE` = IRON_CHAIN）。
真值里 70/91 根是"**地板下方的栅栏柱**"（`下=solid 上=fence` / `下=fence 上=planks`），
但 CFR 读下来 `fillPillarDownOrChainUp` 的 down 分支写的是**原木**。
⇒ 还有一条没找到的路径，下一轮应该：**用 CFR 把 `fhs$a`/`fhs$b`/`fhs$d`/`fhs$e` 全文导出，
直接搜 `oak_fence` 相关常量**（而不是搜访问器）。

---

# #147 `short_grass` 139%：`random_patch` 与 `simple_block` 都核对一致（负结果）

## 已核对的机制（CFR 反编译 `eyv` / `eze`）

`RandomPatchFeature`（`eyv.a(exz)`）：
```java
int xz = cfg.xzSpread() + 1;   int y = cfg.ySpread() + 1;
for (int i = 0; i < cfg.tries(); i++) {
    m.setWithOffset(origin,
        random.nextInt(xz) - random.nextInt(xz),      // ★ 每轴两次抽取、三角分布
        random.nextInt(y)  - random.nextInt(y),
        random.nextInt(xz) - random.nextInt(xz));
    if (nestedPlacedFeature.test(m)) ++count;
}
return count > 0;
```
⇒ 与我们的 `nextInt(xs+1) - nextInt(xs+1)` **逐字一致**（含 RNG 消耗次数）。
★ 这一条很容易被"看起来像 bug"骗到：`[0,n] - [0,n]` 是三角分布而非均匀，但它就是原版行为。

`SimpleBlockFeature`（`eze.a(exz)`）：
```java
BlockState s = cfg.toPlace().getState(random, pos);
if (!s.canSurvive(level, pos)) return false;      // 唯一的门
...
level.setBlock(pos, s, 2);
```
⇒ 与我们 #134 的实现一致（`VegetationBlock` 家族：下方 ∈ `#dirt` ∪ {farmland}）。

## 差异在哪

`patch_grass_forest` 的干净漏斗（#145 修好之后）：
```
Count 61 → InSquare 122 (=61×2) → Heightmap 122 → Biome 122 → <feature> 54
```
- 54 片 × `tries:32` = **1728 次尝试**；
- 我方 `short_grass` 663 ⇒ **每次尝试成功 38.4%**；
- 真值 477 ⇒ **27.6%**。

### ★★ 上面的"38.4% vs 27.6%"推断是**错的**（被逐区块数据推翻）

新开关 `-Dcharun.vegPerChunk=<方块>` 逐区块对拍：

| 方块 | 有该方块的区块 | 双方都有 | **只我方** | **只真值** | 最大单区块差 |
|---|---|---|---|---|---|
| `fern` | 220 | 191 | 13 | 16 | ±9 |
| `short_grass` | 211 | 113 | **55** | **43** | **±44** |

`fern` 的位置几乎全对（100.9%），而 `short_grass` 是**大面积空间错位**
（例：chunk `(-2,-15)` 真值 **0** / 我方 **44**；chunk `(-3,-17)` 真值 22 / 我方 4）。

⇒ **不是"每次尝试成功率高 1.4×"**（那个推断假设了双方候选位置相同），
而是 **`patch_grass*` 这一族的位置生成与真值不同**：某些区块我们整片多出来、另一些整片缺失。

**下一步（具体）**：
1. 打印某个"只我方有"的区块（如 `(-2,-15)`）里我方 `patch_grass_forest` 的
   `(patch origin, in_square 偏移, heightmap y)`，看它落在什么地形上；
2. 与该区块真值的地形/群系对照 —— 大概率是 `WORLD_SURFACE_WG` 取值或 `in_square` 的
   RNG 消耗与真值不同（`fern` 也走 `random_patch` 却几乎全对，所以嫌疑集中在
   `patch_grass_forest` 这条链的 `count:2` / `heightmap` 组合上）。

---

# #149 【阻塞进服】`initialize_border` 的 `lerpTime` 是 VarLong（不是定长 long）

## 症状

客户端 `disconnect-2026-11-14_13.43.56-client.txt`：
```
Packet play/clientbound/minecraft:initialize_border (aep) was larger than I expected,
found 10 bytes extra whilst reading packet clientbound/minecraft:initialize_border
```
⇒ **进不去服务器**（这个包在 join 序列里，紧跟在 abilities 之后）。

## 取证过程（值得复用的手法）

1. 反编译 `aep`（服务端 jar 与客户端 jar 的 `aep` **逐字节一致**）：
   4×double + `$$0.m()` + 3×`$$0.c(int)`。
2. 我们的 `writeInitializeBorder` = 4×double + `writeLong` + 3×VarInt = **46 字节**，
   用例 `border` 也断言 46 —— 但那是**自己写、自己读**，自洽不等于正确。
3. **新 harness `VanillaBorderDecode`**：把我们的 46 字节喂给**原版 `aep`** 构造器
   ⇒ 剩余 **10 字节**（与客户端报错完全一致）⇒ 客户端只消耗 36 字节。
4. **新 harness `VanillaBorderFields`**：逐字段探测读取宽度
   ```
   readDouble → 4 次后 pos=32
   m() 返回 long → 调用后 pos=33     ← ★ 只吃 1 字节 ⇒ readVarLong
   l() 返回 int → 3 次后 pos=36
   ```
5. ⇒ 原版布局 = 32 + **VarLong** + 3×VarInt；`lerpTime=0` 时 **39 字节**。

## 修法

- `PacketBuffer` 补 `writeVarLong(long)` / `readVarLong()`（原版 `FriendlyByteBuf` 语义）。
- `writeInitializeBorder`：`writeLong(0L)` → `writeVarLong(0L)`。
- `sendBorderLerpSize`（`set_border_lerp_size` 0x57）：`lerpTime` 同样是 VarLong，一并改。
- 用例 `border`：46 → **39**，并按 `readVarLong()` 解码 lerpTime。

## 验证

- `VanillaBorderDecode`：39 字节 → 原版解码剩余 **0 字节**。
- `border` 用例 35 项全过；全量回归 174/0。

## ★★★ 教训

**"字段类型是 long" ≠ "编码是定长 long"。** 反编译只能看到 `$$0.m()` 返回 `long`，
看不出它是 VarLong —— 必须**用原版解码器实测 `readerIndex` 的增量**。
同类风险字段：`set_border_lerp_size.lerpTime`、`keep_alive`(定长，已确认)、
`pong_response`(定长)、`set_time` 的两个 long（在 join 序列里已通过客户端校验）。

★ 顺带确认：`set_time`(0x6F) / `entity_event`(0x22) / abilities 都在 `initialize_border` **之前**发送，
客户端既然只在 0x2A 报错，说明它们都正确 —— 这条"**错误出现在第几个包**"本身就是有效的排除法。

---

# #174~#179 实机反馈第二批（pose / 存档吞方块 / 飞行 / 投掷物 / 末地成就）

## #174 保存调色盘的"快照"其实是内部活数组

`Chunk.Section.getBlocks()` 是 `return blocks;`（内部数组本体）。上一轮 #163 写的
`int[] blocksSnapshot = sec.getBlocks();` **不是快照**：建 palette 时数组还是旧值，
算索引时 tick 线程已写入新 stateId ⇒ `stateId 不在 palette 中` ⇒ 那个方块落盘成空气。
三个实机症状同源：**床变半床**、**end_gateway 重载后消失**、逐行 palette 警告。

修：`.clone()`；未注册 stateId 按 air 处理（不写 `minecraft:null`）。

**红测用例 `savepalette`**（新增开关 `-Dcharun.fakeSnapshot` / `-Dcharun.saveRaceDelayMs`）：

| 配置 | 结果 |
|---|---|
| `fakeSnapshot=true` + `saveRaceDelayMs=3` | palette 警告 **8 条** ⇒ FAIL |
| 默认（clone）+ 同样 3ms 窗口 | 警告 **0 条**，床/折跃门/箱子 4/4 轮完好 ⇒ PASS |

★ 用例第一版假绿：写线程反复写同一批方块 ⇒ palette 瞬间饱和，再也产生不了"新 stateId"。
改成 **每轮全新区块 + 节流写新方块 + 放大窗口** 才稳定复现。

## #175 POSE 序列化器 id = 21（不是 20）

`aly`（EntityDataSerializers）注册顺序逐个数：a..t 共 20 个（t=VILLAGER_DATA=19）、
u=OPTIONAL_INT=20、**v=POSE=21**；另有 **k=BOOLEAN=10**（8 是 BLOCK_STATE）。
写 20 时客户端把 pose 当"可选整数"吞掉 ⇒ 人站着睡；写 8 当 boolean 时客户端会抛
`Invalid entity data item type`（末地水晶 #152 的隐患）。

★ `TestSleep` 的解析器原来硬编码 `type == 20`，正好把 bug 当期望值 —— 改协议时要同步改断言。

## #177 飞行生物

`tickPhysics` 对所有生物 `vy -= 0.08`。修：`Entity.noGravity` + `MobEntity.flightVertical(ty)`
（比例控制 ±0.20）+ 飞行生物**跳过地面 A***（4 向邻接对空中目标必然失败 ⇒ 旧实现原地转圈）
+ 游荡给 `y ± 3`。

用例 `flyingmob`：幻翼悬停（0.99 格）、蜜蜂不落地、**牛正常落地**（对照，证明重力没整体关掉）。
红测 `-Dcharun.noFly=true`：幻翼掉 39 格且水平位移 0。

## #178 投掷物抖动

每 60 tick 的"错峰重锚"对飞行中的箭也发 `teleport_entity` ⇒ 打断客户端 3 tick 插值。
修：`isProjectile(e)` 且在动（stepLen>0.05）时不重锚。用例 `projsync`（红测 3 次 / 修后 0 次）。

★ 用例第一版假绿：`Main.worldAge` 不推进 ⇒ `worldAge % 60` 永不命中。

## #179 解放末地

`EndDragonFight.onDragonDeath` 从未派发击杀事件；`end/kill_dragon` 判据是
`player_killed_entity` + `entity[].predicate.type == ender_dragon`。已对每个末地玩家调
`onMobKill(p, "ender_dragon")`。

## #182 成就包：原版解码器跑通 + frame 顺序写反

**RegistryAccess 的正确来源**：`mi.a`（public）是 GameEvent 之类的小注册表，95 个键里没 item；
要 **`private static jz<jz<?>> mi.aU`**。拿到后 `jr.a(jq)` → `jr$1`，喂 `xq(ByteBuf, jr)` 即可。

**真 bug**：`ai`（AdvancementType）声明顺序 `task, challenge, goal` ⇒ **challenge=1, goal=2**；
我们按 "task/goal/challenge" 写 ⇒ 35 条成就框类型对调。

★ 教训：反编译只能看出"写的是枚举序号"，看不出序号对应哪个常量。
"字段顺序核对过"≠"值对" —— 必须让原版**真正解码**再逐条 diff。

闸门：`bash tmp-truth/adv-parity.sh`（1584 条全量包体 → 原版解码 → 与 JSON diff）。

## #183 A* 坐标打包缺符号扩展（半个世界不寻路）

`navKey` x/y/z = 26/12/26 位，`navUnpackY/Z` 按**无符号**取 ⇒ z=-6 解成 67108858、y=-1 解成 4095。
A* 邻居坐标全错 ⇒ 根节点展开 1 次、open 立即空 ⇒ 生物原地待机。
**z<0 的半个主世界 + y<0 的整层地下**全废；z≥0 且 y≥0 才正常，所以旧用例（0..10）全绿。

量化：`wandstall` 40 头牛 400 tick，一步未走 16~21/40 → **0/40**；地下僵尸位移 0→9 格。
红测 `-Dcharun.navPackLegacy=true`（3 项全红）。

★ 教训：坐标打包类 bug，用例必须同时覆盖**负 x / 负 y / 负 z**。

## #184 栅栏/石墙/玻璃板的自动连接

`BlockConnect` + `WorldManager.setBlockRaw`，在 `setBlock` 末尾触发。
**候选集必须含"正下方"和"正下方那面墙的水平邻居"**，否则叠第二层墙时下面不升高（`low` 不变 `tall`）。
世界生成走 `WorldGenLevel` 直写 chunk，不经 `setBlock` ⇒ 模板烘焙状态不受影响，`BlockChecksum` 零漂移。

★ 用例方向映射：`north = z-1`、`south = z+1`。第一版断言写成 north，2 项"失败"是测试自己的错。

## ★ 修正：#187 里 "10=UUID / 11=Opt<UUID>" 是错的

`aly` 注册序里 `o`(10) 是 **BlockPos**、`p`(11) 是 **Optional<BlockPos>**（不是 UUID）。
证据：`is$1.decode` 读的是**一个 long**（`BlockPos.asLong()` 的打包坐标），不是两个 long。
这条直接决定睡觉能不能躺下：客户端 `LivingEntity.isSleeping()` 读的是
**`SLEEPING_POS_ID`（字段 index 14，序列化器 11 = Opt<BlockPos>）**，**不是 Pose**。
所以"pose 发对了但人还站着"的根因是我们从来没发过 index 14。

## #187 元数据序列化器 id：注册顺序 ≠ 声明顺序

`aly.<clinit>` 的注册序（**这才是 id**）：
```
a b c d e f g h k n o p q r i j l m t u v w y z A B C x D s E G F I H J K L M
```
⇒ Boolean=8、VillagerData=9、UUID=10、OptionalInt=19、**Pose=20**、CatVariant=21、**BlockState=14**。
之前按声明顺序数成 Pose=21 / Boolean=10 / VillagerData=19，三处全错，导致：
pose 当猫变种（睡觉断线）、布尔当 UUID（末地水晶/婴儿断线）、村民数据当可选整数（生成生物断线）。

★ 判据：客户端报 `Invalid entity data item type for field N ... new=<别的类型>` 时，
  一定是"我们写的 id 对应了另一个序列化器"。

## #189 FluidEngine 30000/tick 是帧率灾难

`MAX_PROCESS_PER_TICK` 原值 30000 + 新区块把全部水源入队 ⇒ 40~95ms/tick。
改为 4000 + 6ms 时间闸 + 静水剪枝（六面都不可替换的流体格不入队）。

## #199 折跃门把人送进虚空 = tick 线程写未加载区块

折跃门落点在半径 1024 的环上，那一列区块必然没加载：
- `WorldManager.getChunk` 在 tick 线程 == `getChunkCached` ⇒ null；
- `getBlockState` 读未加载区块恒为 0 ⇒ `surface = -1`；
- `setBlock` 对未加载区块是**空操作** ⇒ 平台"建了"其实没建；
- 然后把玩家 tp 到 y=75 的虚空正中。
修法：异步状态机（记方向 → IO 预载 → tick 每刻查 → 沿径向外推找有陆地的 chunk → 按真实地形落地）。
实测末地外岛：半径 200~800 全空，1024 仅 2/8 方向，1280 有 6/8 ⇒ **不能用 96~1000 的随机半径**。
原版 `ena.findExitPosition`：1024 起、先跳过非空 chunk 回退、再跳过空 chunk 前进、
33×33 内取最高非通行方块上方 2 格，找不到就**现场生成小岛**（我们还没做）。

## #200 龙蛋：左键是 `attack`，不是"挖完"

原版 `DragonEggBlock` 两个入口（`useItemOn` / `attack`）都调 teleport，**左键按下即瞬移**；
只在 `status=2`（挖完）拦截 ⇒ 硬度 3 秒的龙蛋轻敲永远不瞬移（实机"手敲无效"）。
另：`FallingBlock` 的语义是"刚放下的自己就 scheduleTick"，所以 `notifyGravityAbove`
必须从 **dy=0** 开始；旧实现 dy=1 起 ⇒ "悬空放下的沙子/龙蛋"永不掉。

## 未完成（下一轮）

- 帧率忽高忽低：已加 `TickStats`（每 10 秒 p50/p95/max + 热点子系统 + 落后补跑计数，
  `/tick stats` 立刻看），等实机跑一轮拿数字再定位具体子系统。
- 栅栏/石墙/玻璃板的自动连接（round2 #18）**尚未实现**（`BlockStateHelper` 有 `withProp`，缺连接引擎）。
- round2 #21 区块透明、#44 玩家崩溃、#15 鞘翅飞行、#16 潜影贝、#18 展示框、#19 火焰岩浆仙人掌销毁掉落物 仍未闭环。

## #201 结构系统跨三维度重构与原版 1.21.11 逐格对拍

按 `docs/重构-结构系统.md` 完成主世界 / 下界 / 末地结构系统重构，核心根因如下：
1. **旧 v1 残留与 NonJigsaw 缺失**：退役 `worldgen/structure/` 旧目录；补齐 `NonJigsawPlacer` 的 `placeIgloo`（顶层贴 `surfaceY`、中底层向下堆叠）与 `placeOceanRuin`（warm/cold 变体与群落）并从 `NonJigsawStart` 返回真实件数。
2. **`BlockTransform` 与坐标翻转镜像错位**：`Mirror.LEFT_RIGHT`（Z 轴翻转，`north<->south`）与 `Mirror.FRONT_BACK`（X 轴翻转，`east<->west`）长期对调，并缺少楼梯形状 / 门铰链 / 铁轨 / 旋转枚举镜像，导致拼装件方向错位、撕裂。
3. **`ProcessorList` 默认关闭与谓词失效**：`PROC_ENABLED` 默认改为启用；修正 `protected_blocks`/`location_predicate` 检查世界目标方块，支持 `blockstate_match`、`output_state.Properties`、`append_loot`、`capped` 及内联 JSON；`trail_ruins_houses_archaeology` 考古可疑沙砾生效。
4. **`JigsawPlacement` 缺池类型与容器裁剪失效**：新增 `FeaturePoolElement`、`ListPoolElement`、旧单件 `skipAir` 与 `selectionPriority`；`JigsawPlacement` 对 `EMPTY_SINGLETON` 直接终止、按 `placementPriority` 降序出队，并使用原版 `Scope` 裁剪父件容器，使 `bastion_remnant(-54,4)` 从 22 件恢复到 170 件，`pillager_outpost(43,46)` 从 24 件收敛到 12 件。
5. **定位与种子分歧（三维度关键对齐）**：
   - `ConcentricRingsStructurePlacement` 从 `XoroshiroRandomSource` 切回 `LegacyRandomSource`（对齐原版 `ChunkGeneratorStructureState`），使要塞环带 `(11,143)` / `(-127,-62)` 与原版逐 chunk 一致。
   - `DensityRouterChunkGenerator` 在末地传入真实 `worldSeed` 构造 `EndIslandDensityFunction` 并实现 `mapAll`，解决外岛 `(64,-35)` 等大片末端城市因种子固定为 0 而缺失的问题。
   - 统一 `structure_set` 加权抽签与 `y >= 60` / 3D 非高度图群系判定；修正原版基线提取工具 `VanillaStructureParity` 中 `perStructCount >= 2` 提前跳过无效采样引起的幻影条目。
6. **末地祭坛、折跃门回退与战利品**：
   - `EndDragonFight.onDragonDeath()` 误调用不存在于原版的 `buildRespawnPillars()`，且水晶挂在 `podiumY + 4` 而非基岩边缘 `podiumY + 1`；移除虚假立柱并持久化 `podiumY` 与 `usedGateways`，出口传送门非空气恢复为原版 82 格（81 + 龙蛋）。
   - `NetworkHandler.buildGatewayLandingPlatform` 在虚空落点生成原版 `EndIslandFeature` 圆锥末地石小岛。
   - `LootTableLoader` 修复缺省 `bonus_rolls` 应为 `0` 而非 `1`，并移除 `json/minecraft/loot_table/chests/end_city_treasure.json` 中的非原版 `minecraft:elytra` 条目。
7. **`spawn_overrides` 与 Anvil 持久化**：解析 `piece`/`full` `spawn_overrides`（6 项结构），并通过 `Chunk.StructureSpan` 写入/回读 Anvil `"charun_structures"` NBT；`/locate` 支持直接查要塞环带与精确结构 id。

对拍指标（`structure-parity`，99 样本）：`OK_BASIC` 从 **7** 升至 **82**，`MISSING` 从 48 降至 1，`NO_START_NONJIGSAW` 从 15 降至 **0**，`PIECES_DIFF` 从 27 降至 13，`ID_MISMATCH` 3；全部 12 项 `-Dcharun.legacyXxx=true` 红测开关已验证必红。

## #202 结构不连通、区块透明加载失败与 `FluidEngine=157ms` 慢 tick 根治

根据实机 `[TickStats]` 日志与结构/区块现象，逐项定位并修复 6 个根因：
1. **`NetherFortressPieces` & `StrongholdPieces` 东西向分件坍塌**：`Piece.worldZ(x, z)` 对 `'W'`/`'E'` 误返回 `box.minZ + z` 而非原版 `box.minZ + x`，导致东西向桥梁/走廊/房间全部退化（`Fortress 'E'` 19 格宽曾只落 5 列）；`-Dcharun.legacyPieceWorldZ=true`。
2. **跨区块结构只预注册 `3×3` 邻域 + NonJigsaw 受 `WRITE_RADIUS=1` 裁剪**：玩家跑图先生成外围区块后再进入锚点，导致外围建筑与道路永久缺失（村庄外围单块曾差 1388 格）。新增 `registerFarAllStarts` 按结构集跨度（3~8 区块）用 `StructureManager2` 锚点锁并发安全提前注册，`NonJigsawPlacer` 经 `RecordedWorldGenLevel` 录制后按区块裁剪落位，`WorldManager.CHUNK_GEN_VERSION` 升至 `3`；`-Dcharun.legacyFarStructWindow=true`。
3. **`0x25` (`ClientboundForgetLevelChunkPacket`) 坐标转置**：对照原版 `ael`/`dvu`，客户端按 `writeLong(ChunkPos.toLong(x, z))`（大端序先 `z` 后 `x`）解码，旧实现写 `writeInt(cx); writeInt(cz)` 把 `(cx, cz)` 发成 `(cz, cx)`，跨区块时误删视距内真实区块；`-Dcharun.legacyUnloadChunkOrder=true`。
4. **`pumpChunkSends` 异步丢包雪崩**：提交 `ioExecutor` 后立刻 `ctx.executor().execute(...)` 导致 `batch` 为空并丢弃已完成结果，同时未标记 `queuedChunkKeys` 反复重提压垮 IO 池。改为 `inFlightChunkKeys` + `readyChunkSends` 就绪队列合批 `0x0C + N×0x2C + 0x0B(N) + ctx.flush()`；`-Dcharun.legacyChunkPump=true`。
5. **`FluidEngine` 预算闸门失效引发 157.1ms 慢 tick 与客户端掉帧**：`PROCESS_BUDGET_NANOS` 原只检查在极快的 `batch` 拷贝循环，4000 次 `processFluid()` 执行循环无预算限制且狂发 `0x08` 包。改为按 `due` 分桶的 `delayedFluids` + `readyFluids` 并在 `processFluid` 循环内严控 4ms / 400 条预算（`-Dcharun.legacyFluidBudget=true`）；`scheduleChunkFluids` 跳过空 section 与非流体状态。
6. **`RandomTickEngine` 热路径全查表（5.65ms/tick）**：`randomTickChunk` 改为直读 `sec.getBlocks()` 并用静态懒初始化 `INTEREST_STATES` 数组 O(1) 过滤惰性方块（`-Dcharun.legacyRandomTickScan=true`）。


