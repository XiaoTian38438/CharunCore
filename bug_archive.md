# Bug 归档（#1..#159 + 第二轮 45 条）

> 从 `bug.md` 拆出来的历史条目，**内容未做任何删改**，只为让主文件保持可读。
> 编号与 `bug_memory.md` 一致，需要溯源时仍按这里查。

## 主列表（#1..#159）

1. **有op权限的玩家进入不同维度后无法通过按F3+F4切换模式了，显示你没有权限打开游戏模式切换器，需要重进游戏**
2. ~~FPS抖动剧烈，一会有400帧，一会掉到30帧，不停波动，波动剧烈~~
3. ~~铁砧修复耐久不正确/可拿出两件~~
4. ~~带nbt数据的物品无法在物品栏保存（附魔书/药水等物品）~~
5. ~~熔炉/烟熏炉/高炉无火焰和进度、左侧无配方~~
6. ~~铁砧无法用附魔书附魔~~
7. **重进游戏后两面都有文字的告示牌只显示最后编辑的一面的文字**
8. **酿造台无法酿造，没有酿造的动效，ui也没有进度效果，放进去的东西也没有消失，还留在格子里的，烈焰粉也没变成能量**
9. **实体方块重进游戏后变透明（例如告示牌、箱子）**
10. ~~刷怪笼放蛋后刷怪笼里面没有出现生物预览且无生物旋转，但是刷怪功能正常~~
11. **信标选择主/副效果还是无法受到该效果的buff，效果也不能保存**
12. ~~铁砧无法合并附魔~~
13. ~~切石机只能切台阶，中间的样式选择没有任何东西~~
14. ~~锻造台崩溃 + 饰纹不显示~~
15. ~~结构规模太小（试炼密室等）~~
16. ~~红石粉能连下方不能连上方（视觉）~~
17. ~~该生成结构的地方没有结构（下界堡垒/末地城等）~~
18. **水中掉落物来回抽搐，玩家离远了，然后就正常的顺着水飘走了，顺便完善一下掉落物捡拾规则，更像原版的规则一点**
19. ~~命令方块可以被激活，但是无法调成循环或者连锁~~
20. ~~服务器的下界地形和原版的下界地形还不是很像，要求地形和生物群系和原版至少达到95%的相似度~~
21. ~~末地地形同上#20~~
22. ~~唱片机取出不停歌~~
23. ~~动力铁轨只激活一根~~
24. **玩家无法朝着面向的方向开动矿车/矿车试图移动时出现高频抖动**
25. ~~末影龙倒着飞~~
26. ~~附魔台点击不生效~~
27. **末地要塞完全不像原版，结构照搬原版实现**
28. ~~流体行为极其诡异一会流动一会收回~~
29. ~~末地末影人无限刷新~~
30. ~~铁砧重命名丢失/不能再改名~~
31. ~~末地主岛祭坛火把东西南北反向~~
32. ~~还有很多方块放置无朝向，例如告示牌~~
33. ~~末地外岛不生成紫颂果~~
34. 假死状态 bug，抽搐依然存在，不过tick感觉没问题，补充线索：只有在玩家自己看来是在抽搐，别的玩家正常看到玩家模型，也看不到抽搐，甚至可以互动，一切正常，但是那个假死的玩家就是不能动，假死的玩家会不停重复假死前那一刻的动作，例如假死前在挥拳，那么假死时也在一直挥拳，如果受到攻击，那么会一直显示受到攻击的动画，但是并没有扣血。（用户确认现极少复现，本轮忽略）
35. **生存模式的背包合成栏放入物品输出端没有预览**
36. ~~任何模式无法使用右拖动物品键将物品分发到合成栏的格子里，创造模式无法使用中间将物品以一组复制到合成栏的格子里，就算分发了等退出背包页后直接归零~~
37. ~~增加检测到周围（上下方）没有完整方块支撑，非完整方块直接变成掉落物，并且禁止堆叠放置~~
38. ~~用装饰模板装饰过的盔甲带上身后变成普通盔甲但显示装饰盔甲，重进游戏后装饰盔甲全部变成普通盔甲~~
39. ~~锻造台放入一组（多个）物品但只合成一个，锻造后会吞掉所有物品，应该只消耗一个~~
40. **光照bug：火把依旧只亮一格**
41. ~~附魔台无法通过摆放书架升级附魔等级~~
42. ~~附魔的工具和普通工具貌似没有差别~~
43. **下界要塞我没找到烈焰人刷怪笼**
44. **村庄，房屋完全没有随着地形起伏，全在同一高度，很多悬空，也有很多嵌在地里了,很多地表被截断但是房屋却悬空，看图片。**
45. ~~客户端连接后帧率非常低~~
46. **洞穴系统完全不像原版，要做到和原版至少95%的相似度**

47. ~~废弃矿井方块配比与原版不符（栏杆是 2 格高、支柱向下填充无上限、交叉口多放四角木柱）~~
48. ~~废弃矿井原木柱数量仍偏多（我方 189%）~~（支撑柱 4 处语义错：填充区间含 y0 / 向下穿过水 / 地基判据不是 `isFaceSturdy(UP)` / 缺向上"栏栅+铁链"分支；见 `bug_memory` 2026-11-06）

49. ~~爆炸抗性是硬编码 switch + 默认 1.0，与原版 91% 的方块不符（command_block/end_gateway/light 原版爆炸免疫却被炸掉，树苗/花反而不易炸掉）~~

50. ~~光照不透明度用了方块级 filterLight（默认态值），含水台阶/墙/楼梯不衰减光、活塞伸出态反而完全挡光~~

51. ~~门/栅栏门/床/可可豆/铁砧放置后朝向恒为默认值；半砖放置后恒为 bottom（点天花板也放不出 top 半砖）~~

52. ~~支撑需求判定用硬编码名字列表：漏 207 个（torch/各种花/门/告示牌/比较器/灯笼/海带等会悬空），又多了 31 个（地毯/花盆/绊线放不下去）。已改为逐方块表（与原版 canSurvive 100% 对齐）+ state 感知支撑判定（上半段/墙面/吊挂），默认启用~~

53. ~~红石导体判定是方块级而非逐 state：双半砖（`type=double`）与潜影盒被漏判为导体（226 个 state / 79 个方块）~~

54. ~~红石信号源逐 state 与原版不符：观察者朝反方向输出；红石粉朝下方输出；探测铁轨/绊线钩/避雷针/靶子/幽匿感测体/讲台这 6 族电源完全没认（4461 处不一致）~~

55. ~~强充能（getDirectSignal）把弱信号当强信号用：红石块/阳光传感器/靶子会"强充能"邻居，拉杆/按钮/压力板强充能六个方向（原版只充依附的那一个），旁路供电范围整体偏大~~

56. ~~强充能只传播一跳：拉杆把方块强充能后没有再通知那个方块的邻居，于是"垫在方块上的红石火把/活塞"收不到电；且火把当场翻转而不是延迟 2 刻~~
57. ~~观察者监视侧变化不触发脉冲（把方块放在观察者面前再改它，观察者完全没有输出）~~

58. ~~观察者"监视哪面就朝哪面输出"（原版是监视一面、输出另一面）⇒ 所有观察者机器反着接~~
59. ~~中继器/比较器存放的 facing 与原版相反（原版 `DiodeBlock.getStateForPlacement` = `getHorizontalDirection().getOpposite()`，项目存的是视线方向）⇒ 客户端渲染的箭头/模型朝反~~

60. ~~服务端 play 包缺 21 个（共 55 个）~~（已补 6 个：`ChangeDifficulty` `LockDifficulty` `ChatAck` `ClientTickEnd` `ContainerSlotStateChanged` `PlayerLoaded`；剩 15 个见 #61）

61. **协议层剩余 9 个服务端 play 包未处理**（真值 id 见 `proto/vanilla_serverbound_play_ids.txt`；已从 19 降到 9，见 #93/#94）：`BlockEntityTagQuery`(0x01)/`EntityTagQuery`(0x18)（需 NBT 序列化 + `ClientboundTagQueryPacket`）、`JigsawGenerate`(0x1A)/`SetJigsawBlock`(0x38)/`SetStructureBlock`(0x39)/`SetTestBlock`(0x3A)/`SetCommandMinecart`(0x36)（创造/开发工具）、`TeleportToEntity`(0x3D)（需旁观者模式）、`CustomClickAction`(0x41)（1.21.6+ 对话框）。★ 已补：`SelectBundleItem`/`ChatSessionUpdate`/`ConfigurationAcknowledged`/`DebugSubscriptionRequest`/`ClientInformation`/`CustomPayload`/`PingRequest`/`Pong`/`ResourcePack`
62. ~~没有船实体（`BoatEntity`）：`oak_boat` 等物品放下后没有任何载具，划船/坐船全部不可用~~（已补最小可用船：浮力/双桨前进/单桨转向/上下船/`paddle_boat` 0x22/破坏掉回物品）

63. ~~物品最大耐久用**名字前缀猜**，66/1505 个物品错：① 盔甲被当成同材质工具（铁头盔 165→250、钻石头盔 363→1561、下界合金头盔 407→2031、皮革靴 65→55、锁链靴 195→165 共 18 件）；② 33 个非装备物品被凭空赋耐久（`iron_ingot`/`iron_block`/`iron_ore`/`golden_apple`/`diamond_block`/`netherite_scrap`/`stone_button`/`stone_stairs`… 用一次就掉耐久甚至消失）；③ 15 个物品漏判（`copper_*` 工具 190、`mace` 500、`brush` 64、`wolf_armor` 64、`carrot_on_a_stick` 25、`warped_fungus_on_a_stick` 100）。且 `NetworkHandler` 与 `MenuUtil` 各有一张**互相矛盾**的表（铁砧按 250 判、手里按 165 判）~~

64. ~~切石机产出数量恒为 1（原版 254 条配方里 107 条是 2/4/8 个）⇒ 切台阶少给一半、切砖/墙少给 3~7 份；且候选表是手写 switch，tuff / deepslate 变种 / copper 家族等大量方块切不出东西~~

65. ~~战利品表求值器只认 `type=item` + `set_count`：**77 张带 `alternatives` 的表（矿石/树叶/玻璃/书架/珊瑚块…）整张表一件都不掉**（实测旧实现 64/77 全空），嵌套 `loot_table`(18)/`tag`(1) 也丢；且**所有条件被忽略**——爆炸也照掉、徒手也能拿到需要剪刀或精准采集才掉的东西~~

66. ~~方块破坏掉落走手写的"名字映射 + switch 特例"，没有条件概念：树叶用剪刀挖掉的是**树苗**而不是树叶本身、精准采集靠外层粗暴判断、时运对所有方块统一"加 fortuneBonus 再按 cap 截断"（原版每个表公式不同：`ore_drops` 乘算 / `uniform_bonus_count` 加算 / `binomial_with_bonus_count` 二项）~~（已改走 `blocks/*` 原版战利品表，1083 张）

67. ~~生物死亡掉落是 `MobEntity.dropLoot()` 里一张 30 多分支的**手写 switch**：① 没有 `killed_by_player` 概念 —— 摔死/烧死/被别的生物打死照样掉烈焰棒/绿宝石/金粒这类玩家专属物；② 抢夺只有 `+nextInt(looting+1)` 一种加成，而原版 `enchanted_count_increase` 是 `uniform(min..max) × 等级`；③ 唤魔者/幻翼等大量生物落在 `default -> {}` 上**一件都不掉**（唤魔者连不死图腾都不给）~~（已改走 `entities/*` 原版战利品表，93 张）

68. ~~钓鱼掉落是手写的"三段概率 + 段内等概率"：鱼 65%/垃圾 30%/宝藏 5%，段内四等分 ⇒ 河豚 25%（原版 13%）、热带鱼 25%（原版 **2%**）、宝藏无条件 5%（原版要求浮标周围 5×4×5 全是水且"先水后空气"）；且**海之眷顾附魔完全无效**（原版靠 `quality` 每级把宝藏 +2、垃圾 −2）~~（已改走 `gameplay/fishing` 三张表）

69. ~~战利品表的**组件函数**全部被丢弃（`set_damage` 29 / `set_potion` 47 / `enchant_randomly` 52 / `enchant_with_levels` 34 / `set_enchantments` 5 / `set_name` 3）：箱子里/钓上来的**附魔武器是白板、药水是水瓶、损坏的装备是全新的、宝藏图没有名字**~~（已实现并在方块掉落/生物掉落/钓鱼三处接线）

70. ~~附魔表是一张 **39 项手写表**（原版 43）：① **缺 4 个**（`luck_of_the_sea` / `lure` / `swift_sneak` / `lunge`）；② **2 个名字写错**（`curse_of_binding`/`curse_of_vanishing`，原版 `binding_curse`/`vanishing_curse`）⇒ `getEnchantId` 返回 -1 ⇒ 附魔台给出无效附魔；③ **5 处数值抄错**（breach/piercing/quick_charge/riptide/wind_burst 的 `max_cost` 与 `weight`）；④ 适用范围用**名字后缀猜**（`itemCategory`）⇒ **钓鱼竿返回 `none`（附魔台给不了鱼竿附魔）**、12 个护甲附魔混成 `armor`（**靴子能附"水下呼吸"、头盔能附"深海探索者"**）；⑤ 宝藏清单手写且漏 `swift_sneak`~~（已改为 `json/minecraft/enchantment/*.json` + `#in_enchanting_table` + `enchantable/*` item tag 全量驱动）

71. ~~物品附魔能力值用**名字前缀猜**（`iron_`=14、`golden_`=22…）：**铁护甲 9 却给 14、金护甲 25 却给 22**（与 #63 的耐久表同一类"护甲≠工具"错误）；**铜制工具/护甲完全没覆盖**（工具 13 / 护甲 8，旧实现回落 1）；`mace` 15 给 1；`shield`/`elytra` 应为 0 却给 1 ⇒ 附魔台 `power` 随机上界整体偏移~~（已改为逐物品表 `block/vanilla_item_enchant.txt`，1505 项）

72. ~~酿造两处错：① **海龟壳配方完全没接线** ⇒ 原版 13 种基础药水只做出 12 种，**神龟药水根本酿不出来**（而 `POTION_NAME_TO_EFFECTS` 里早写好了它的双效果串）；② **红石/荧石用 `×2`/`+1` 近似**，原版是逐药水显式时长 —— 夜视 3600 应延长到 **9600**（给 7200）、迅捷增强应 **1800**（给 3600）、神龟 400 应 **1200**（给 800）；且神龟是双效果串（`resistance|0|400,slowness|3|400`），旧 `p[2]` 解析会抛 `NumberFormatException`~~

73. ~~发酵蛛眼反转规则错 + 缺水瓶配方：项目只有"夜视→隐身 / 治疗→伤害 / 其余→**虚弱**"三条，而原版是**逐药水显式**（`block/vanilla_brewing.txt` 46 条）：**跳跃/迅捷 → 缓慢**（不是虚弱）、**中毒 → 伤害**（不是虚弱）、**抗火/力量/再生 原版没有反转配方（不可酿）**却都能酿成虚弱；另缺 `水瓶 + 发酵蛛眼 → 虚弱`~~

74. ~~实体碰撞箱尺寸手写表在**已实现的 38 种里错了 18 种**：`cave_spider` 照抄 spider（1.4×0.9，原版 **0.7×0.5**）、`cow` 高 1.3（**1.4**）、`skeleton` 1.95（**1.99**）、`ravager` 宽 2.2（**1.95**）、`horse` 1.39（**1.396**）、`snow_golem` 1.0×1.8（**0.7×1.9**），`wither`/`wolf`/`shulker`/`blaze`/`glow_squid`/`hoglin`/`squid` **完全漏项**退化成默认 0.6×1.95；史莱姆/岩浆怪公式 `0.52×size+0.32` 偏大 60%（原版 `0.52×size`）⇒ 刷怪位置校验、碰撞挤压、传送/骑乘落点全部偏移~~（已改为逐实体表 `block/vanilla_entity_size.txt`）

75. ~~实体属性也是手写表：① 生命值在已实现的 45 项里错 **9 项**（`cave_spider` 16→**12**、`sheep` 10→**8**、`strider` 10→**20**、`piglin_brute` 30→**50**、`axolotl` 10→**14**、`piglin` 20→**16**）；② **追踪范围写死 16**（僵尸/尸壳/溺尸 原版 **35**、末影人 **64**、恶魂 **100**、烈焰人 **48**、掠夺者 **32**）；③ **天生护甲完全没接**（僵尸 2、凋灵 4，`armorValue()` 只有测试在用）⇒ 生物挨打不减伤；④ 移动速度只有 4 个分支（默认 0.18）⇒ 骷髅/僵尸/牛/羊一个速度，恶魂按 0.18 走（原版 0.7）~~（已改为逐实体表 `block/vanilla_entity_attr.txt`，92 实体 / 2040 条）

76. ~~武器伤害/攻速是手写 switch（原版是 `ATTRIBUTE_MODIFIERS` 逐物品数据，1505 件）：① **铜制全套缺失**（`copper_sword` 按空手 1 点算，原版 **5.0**；`copper_axe` 1→**9**）；② **长矛（spear）全套缺失**（1.21.11 新武器：石 2 / 铁 3 / 钻石 4 / 下界合金 5）；③ **锄攻速全错**（一律 250ms，原版木锄 1.0⇒1000ms、铁锄 3.0⇒333ms）；④ `mace` 伤害 7.0（原版 **6.0**）、**铁斧攻速 1.0**（原版 **0.9**⇒1111ms）；⑤ **生物近战没有武器模型**：猪灵落 default 2（应 5+金剑 3=**8**）、猪灵蛮兵 7（应 7+金斧 6=**13**）、凋灵骷髅 8（应 2+石剑 4=**6**）、铁傀儡 13（应 **15**）~~（物品侧已走 `block/vanilla_item_attack.txt`，生物侧改为「属性 + 主手武器加成」）

77. ~~比较器的**模拟输入**只认 6 种容器（箱子/木桶/漏斗/熔炉/酿造台/发射器），其余 7 类"可读方块"一律返回 **0** ⇒ 比较器永远不亮：`cake`（应 `(7-bites)*2` = 14/12/10/8/6/4/2）、`composter`（level 0..8）、`beehive`/`bee_nest`（honey_level 0..5）、`water_cauldron`/`powder_snow_cauldron`（level 1..3）、`lava_cauldron`（恒 **3**）、`respawn_anchor`（`floor(charges/4*15)` = 0/3/7/11/15）、`end_portal_frame`（eye ? 15 : 0）、`chiseled_bookshelf`（最高占用槽 + 1）~~（已按字节码逐方块实现）

78. ~~唱片机的比较器输出恒为 0：原版是**曲子的 `comparator_output`**（1..15，`music_disc_5`→15、`relic`→14、`13`→1…），不是"有唱片就 15"也不是 0。项目 BE 里明明存了 `RecordItem`，但比较器从不读它 ⇒ 音乐机/唱片检测电路全废~~（已按 `block/vanilla_jukebox.txt`（21 张唱片）接线）

79. ~~活塞两处：① **破坏方块不掉落** —— 原版 `moveBlocks` 对 `PushReaction.DESTROY` 的方块走`level.destroyBlock(pos, true)`（`true` = 掉落），项目只 `setBlock(air)` ⇒ 推掉火把/红石粉/花/拉杆时物品凭空消失（生存模式丢资源，而"推掉再捡"是很多机器的原料来源）；② **推动反应靠名字后缀猜** —— 项目只认 `_rail`/`_torch` 等几十个后缀 + 硬编码 `honey_block→PUSH_ONLY`，而原版是逐 state 数据（29671 个 state：DESTROY **6847** / PUSH_ONLY **16 种带釉陶瓦** / BLOCK 13）。实际偏差：**蜂蜜块被禁止拉回**（原版可拉）、**带釉陶瓦能被拉回**（原版不能）、**5804 个 state 的 DESTROY 判定缺失**（树苗/作物/藤蔓等全被推走而不是破坏）~~（已按 `block/vanilla_piston_reaction.txt` 接线 + 破坏时掉落）

80. ~~伤害减免链用**7 个硬编码来源**代替原版标签：① `#bypasses_armor` 原版 **19** 条，项目只认 7 条 ⇒ **摔落/着火/龙息/石笋/冰冻/挤压/`generic` 全部被护甲减免**（穿全套钻石甲从 30 格摔下来只掉三成血）；② 保护附魔的门错写成"穿甲就跳过" ⇒ **魔法/凋灵/摔落不吃保护**（原版是吃的，只有 `sonic_boom` 才穿）；③ 分类靠字符串硬编码 ⇒ `fire_protection` 漏了 `campfire`/`hot_floor`/`fireball`，`is_projectile` 漏了 `mob_projectile`/`wind_charge`/`wither_skull`；④ `#bypasses_resistance` 只挡了 `void`~~（已改走 `json/minecraft/tags/damage_type/*.json`，33 个 tag）

81. ~~击退相关的两个属性一个都没接：① **`KNOCKBACK_RESISTANCE` 完全不存在**（属性包 id16 恒写 0，`LivingEntity.knockback` 的 `strength *= 1 - 属性值` 从没生效）⇒ **空手能把铁傀儡/监守者（原版 1.0，纹丝不动）打退 3 格**、掠夺兽（0.75）、疣猪兽/僵尸疣猪兽（0.6）也照退，**下界合金护甲每件 +0.1（全套 0.4）完全无效**；② **`ATTACK_KNOCKBACK` 没接** —— 生物互打击退固定 `0.25`，而原版掠夺兽/监守者是 1.5、疣猪兽/僵尸疣猪兽 1.0（`getKnockback() * 0.5`）~~（已按 `block/vanilla_entity_attr.txt` + `block/vanilla_item_knockback.txt` 接线）

82. ~~挖掘耗时判"对工具"只看**类别**不看**等级**（`tool.equals(getRequiredTool(blockName))`，而 `canHarvest()` 里早就有 `heldTier >= requiredTier` 却没用上）：① **木镐挖钻石矿**按"对工具"算 ⇒ **2.25 秒**（原版等级不够，`f` 退回 1.0、系数 1.5→5，应 **15 秒**，差 6.7 倍）；② **石镐挖黑曜石 18.75 秒**（应 **250**）、铁镐 12.5（应 250）；③ `getRequiredTool` 把 **`furnace`/`smoker`/`blast_furnace` 归成 axe**（原版要镐）⇒ 石镐挖熔炉 17.5 秒（应 1.31）、石斧反而 1.31 秒；④ **效率附魔对挖掘速度完全无效**（原版 `if (f>1) f += eff²+1`）；⑤ 空手挖泥土按"不对工具"算 2.5 秒（应 **0.75**）~~（已改用 `canHarvest` 判等级 + 接效率附魔）

83. ~~战斗域收尾四项：① **盾牌是 7 条白名单**（`player/mob/arrow/trident/projectile/fireball/firework`），而原版是黑名单 `#bypasses_shield`（含嵌套 `#bypasses_armor`，展开 **29** 条）⇒ **爆炸挡不住**（原版能挡）；② **无敌帧没有穿透概念** ⇒ 掉虚空时每 10 刻才掉一次血（原版 `#bypasses_invulnerability` 的 `generic_kill`/`out_of_world` 每 tick 都掉）；③ **女巫没有魔法抗性** ⇒ 一瓶伤害药水能秒掉女巫（原版 `#witch_resistant_to` × **0.15**）；④ **受伤不消耗饥饿**（原版 `Player.hurt` 里 `causeFoodExhaustion(damageType.exhaustion())`，50 个类型中 **31 个是 0.1**）~~（已全部按 tag + json 接线）

84. ~~方块**破坏/放置完全没有音效**（全项目只有 `RedstoneEngine` 一处硬编码 `block.stone.place`）—— 原版是逐方块 `SoundType`（1166 个方块 / 139 种材质）：石头"咚"、木头"笃"、草"沙沙"、玻璃"哗啦"、羊毛"噗"。挖方块全程静音~~（已按 `block/vanilla_block_sound.txt` 接线，破坏/放置都播）

85. ~~挖掘的两处细节：① **剑对蛛网/树叶没有特殊速度** —— 原版 `SwordItem.getDestroySpeed` 是蛛网 **15.0**、`#sword_efficient`（树叶/藤蔓/南瓜/西瓜/可可…）**1.5**，项目一律按 1.0 ⇒ 剑砍蛛网 4 秒（原版 **0.4 秒**，慢 10 倍）；且 `toolCategory()` **不认剑** ⇒ `canHarvest("cobweb", 剑)` 恒 false，蛛网按"不对工具"算 5 倍；② **没有水下/悬空惩罚** —— 原版 `f /= 5`（水下无水下速掘）、`f /= 5`（悬空），可叠加 /25，项目在水下和悬空挖方块速度不变~~（已接 `#sword_efficient` tag + `environmentFactor`）

86. ~~命令权限表漏登记：`Permissions.requiredLevel` 对**未登记**命令一律返回 **Lv4**，而 `handleCommand` 的 switch 里已经实现、却没登记的有 **12 个** ⇒ **`/tpa` `/tpaccept` `/tpdeny` `/tpahere` 普通玩家完全用不了**（玩家互传是生存服基础功能）；**`/experience` 要 Lv4 而 `/xp` 只要 Lv2**（同一命令两个名字权限不同）；`/ec` `/ops` `/speed` `/clearitems` `/killitems` `/removeitems` `/tp` 同理。另 **`/seed` 定成 Lv0**（原版 Lv2）⇒ 任何玩家都能看世界种子~~（已补登记 12 条 + seed 改 Lv2）

87. ~~`/home` **传送到世界出生点**，不是玩家自己的家；`sethome`/`delhome` 在 `Permissions` 里登记了等级（Lv1）却**从未实现**，`PlayerData` 也没有 home 字段 ⇒ 玩家没法存家，"回家"永远是回出生点~~（已加 `homeSet/homeX/Y/Z/homeDim` 字段 + 三个命令，跨维度也能回去）

88. ~~四个自定义命令在 `Permissions` 里登记了等级、`handleCommand` 却**没有 case** ⇒ 输入报"未知命令"：`/tppa`（**Lv0，普通玩家命令**）、`/tphere`、`/tp2`、`/rename`~~（已补齐：`tppa` 并入 `tpa` 分支；`tphere` 把目标拉到自己身边；`tp2` 传送到目标；`rename` 改手持物名，支持空格）

89. ~~两类命令接线问题：① **控制台专属命令混在玩家权限表里** —— `stop`/`end`/`shutdown`/`reloadplugins`/`rp` 只在 `ConsoleCommandHandler` 实现、`config` 两边都没实现，却都登记在玩家 `Permissions` 里（Lv4/Lv5）⇒ 玩家输入会先过等级校验、再落 `default` 报"未知命令"（既误导又浪费一次校验）；② **`/spreadplayers` 完全没实现**（原版 Lv2 的常用管理命令）~~（已加 `Permissions.isConsoleOnly()` 前置拦截 + 实现 `/spreadplayers`）



90. **trail ruins 没有 bug（双重度量假象，已用 `StructureAudit` 证伪）**。最终证据：**种子 42** 下 `trail_ruins 锚点=36 实例=1 落位方块=2992 Y=[47..69]`，`SinglePoolElement` 的 `processorsId` 也正确传入（`minecraft:trail_ruins_houses_archaeology`）。之前三次错误结论各自的原因：① 数 `mud_bricks`（503）→ 那是**红树林沼泽地形自带**；② 数 `terracotta`（0）→ **无头测试环境不走 `placeFeatures`**（`MARK_ENTRY` 计数 0），任何 jigsaw 结构都不落位；③ `StructureAudit` 报"实例=0"→ 它默认 `maxAnchorsPerSet = 3`（只抽 3 个锚点），**种子 1234567 的采样锚点群系全不匹配**（trail_ruins 只在 taiga/jungle 等 6 个群系）。★★★ 教训：**"结构不生成"这类结论必须同时排除"度量环境不生成"和"采样恰好落空"**。附带补了 `ProcessorList`（`processor_list` 解析，默认关闭 `-Dcharun.structureProcessors=true`）



91. ~~`ContainerStore` 延迟加载**无限递归**：`WorldManager.getChunk` → `convertNbtToChunk` → `ContainerStore.furnace` → `loadFurnaceFromBE` → `WorldManager.getChunk` → …；根因是 `loaded` 标记在**加载之后**才置位，重入时仍为 `false`。任何"遍历一片区域"的度量都会 `StackOverflowError`（实测在村庄锚点窗口数方块时崩）。**5 个延迟加载点全部中招**：campfire / dispenser / chest / furnace / brewing~~（已改成"先置 `loaded` 再加载"）
92. ~~**性能：密度函数的 5 种缓存标记是纯透传** ⇒ `shift_x`/`shift_z`（= `flat_cache(cache_2d(shift_a))`）与 `overworld/offset`（= `flat_cache(cache_2d(... 大陆性/侵蚀度样条 ...))`）**每次气候采样都整棵重算**。JFR 实测 `generateBase` 的 **38.4%** 在 `ShiftNoise.compute`、**72.1%** 在 `MultiNoiseBiomeSource.getBiome`；一个区块 1536 次气候采样里 (x,z) 只有 16 组。修：`Marker.compute` 按类型实现 (x,z)/(x,y,z)/(x>>2,y>>2,z>>2) 键的**每线程**缓存（共享单例 ⇒ 不能用可变字段）。实测 `Climate.Sampler.sample` **4962 → 1144 ns**。同轮另修四处：`ImprovedNoise` 热路径消除 14 次 `p()` 调用 + 梯度表拍平（-5.4%）、`BlockStateHelper.getProp/withProp` 去掉每次新建 `LinkedHashMap`（-3%，`parseState` 曾占 5%）、`PerlinNoise` 把非零振幅 octave 压成紧凑数组（-10%）、`PerlinNoise.wrap` 加 `|v| < 2²⁴` 恒等快路径（-11%）。**总体 45.91 → 26.41 ms/区块（-42%）**（3 次 27.14/23.92/26.41 取中位数）。★★★ **并首次立起原版真基准**：vanilla `Climate.Sampler.sample` = **264 ns**（1536 次/区块 → 0.41 ms），我们 1144 ns ⇒ **仍慢 4.3×**；原版 `m[type=FlatCache]` 的 `toString` 证明它的 `Marker` 就是真缓存（与本修法同构）。★★★ **度量陷阱**：计时循环里不消费结果时，JIT 逃逸分析会把整条计算当死代码消掉（原版逐参数一度测出 26 ns 的假象）⇒ 必须 `sink += result.hashCode()`~~

93. ~~**`client_information`(0x0D) 整条被忽略**：客户端渲染距离、主手、聊天可见性、聊天颜色、皮肤部件、文本过滤、允许列出、粒子状态**全部不生效**。视距永远用 `ServerConfig.viewDistance` ⇒ 低配客户端（渲染 4~6 区块）被强塞 12 区块。修：按原版 `awp`(ClientInformation) 字节码顺序解析 9 个字段存进 `PlayerData`，并加 `effectiveViewDistance()` = `min(服务端, 客户端)`，替换 4 处区块收发半径。用例 `clientinfo` 18 项（红测 12/18 FAIL）~~
94. ~~**`use_item_on`(0x3F) / `use_item`(0x40) 读了 `hand` 却直接丢弃**：永远用主手槽 `36+heldSlot` ⇒ **副手物品形同虚设**（副手放方块/吃食物/举盾/穿盔甲全部作用到主手物品上）。修：`useSlot = (hand==1) ? 45 : 36+heldSlot`，替换 0x3F 分支 18 处 + 0x40 分支 1 处。同轮把 9 个"静默落空"的包改为**显式消费**（`ping_request`→回 `pong_response`、`custom_payload` 记录 `minecraft:brand`、`bundle_item_selected`/`chat_session_update`/`configuration_acknowledged`/`cookie_response`/`debug_subscription_request`/`resource_pack`/`pong`）⇒ 服务端 play 包覆盖 **57/66**，剩 9 个全是创造/旁观/NBT 查询类~~

95. ~~**区块包 heightmap 编码有两处格式错**（`ChunkEncoder.packHeightmap`，由往返解码用例 `chunkpacket` 抓出）：① 打包布局用了"连续位流"（`bitOffset = i*9`，还会跨 long）⇒ **36 个 long**，而原版 `SimpleBitStorage` 是「每 long 放 `64/bits = 7` 个值、**不跨 long**」⇒ `ceil(256/7) = **37**`；客户端拿 36 个 long 去读第 252..255 项会 `data[36]` **越界**。② 偏移符号写反：原版存 `y+1 - worldMinY`，旧实现写成 `heightmap[i] - (-worldMinY)` ⇒ 主世界（worldMinY = -64）**整列低 128 格**，绝大多数被 clamp 成 0。修：按原版口径打包（37 个 long）+ `heightmap[i] + minYOffset`，clamp 上限放宽到 9 bit 的 511。用例 `chunkpacket` 7 项（3 维度 × 3 坐标，含负坐标；688128 个方块 state + 2304 列 heightmap + biome/非空计数/光照自洽全部逐项比对，红测 2/7 FAIL）~~

96. ~~**进度系统两处真缺口**：① `location` 触发器**没有触发点**（原版 65 个 criterion / 8 个进度：`adventuring_time` 54 个群系、`explore_nether` 5 个、`find_end_city`/`find_bastion`/`find_fortress`/`follow_ender_eye`/`minecraft_trials_edition` 各 1 个结构、`walk_on_powder_snow_with_leather_boots` 的 stepping_on+equipment）⇒ 这些进度**永远不可能完成**；② `rewards.experience` **连解析都没有** ⇒ **23 个带经验奖励的进度**（`adventuring_time` 500、`kill_all_mobs` 100、`hero_of_the_village` 100 …）达成后一点经验都不给。修：criterion 加 4 个条件字段（biome/structure/stepBlock/feetItem）+ `Ctx.location()` + `AdvancementManager.tickLocation()`（每 20 tick，取玩家所在群系/结构包围盒/脚下方块/靴子槽 8）；`AdvancementDef.rewardExperience` + `grantRewards()`（经验 + 配方解锁）接在三条完成路径上。★★★ 顺带修掉自己引入的口径 bug：`RegistryHelper.biomeIdToName` 返回带 `minecraft:` 前缀而 criterion 存裸名 ⇒ 真实路径永远匹配不上（用例拿 criterion 自己的值去 fire，天生自洽所以没抓到）。用例 `advlocation` 17 项（红测 9/17 FAIL）~~

97. ~~**step 9 植被默认走了"手写路径"，而它比 JSON 特征管线差一大截**：100 区块对拍真值（`ProbeVegParity 10`，seed 1234567）——`spruce_log` 手写 **156%** / JSON **93%**、`spruce_leaves` 91% / **112%**、`short_grass` **1381%** / 59%；总绝对误差 **5232 → 3908（-25%）**，空气 IoU 都是 97.88%，代价 +2.6ms/区块。旧默认 false 的理由（"手写路径缺 `freeHeightScan`，套原版叶几何会超量"）**已失效**——`TreeFeatureVanilla.freeHeightScan` 早已实现，且实测手写路径恰恰是**超量**的一侧。修：`JSON_VEG` 默认改 **true**；顺带修 `glow_lichen` 双放（`GLOBAL_OVERWORLD` 的 `part(9,"glow_lichen")` 已在 JSON 步骤里，手写 `glowLichenGen` 又跑一遍 ⇒ 446 vs 真值 211）。用例 `vegparity` 7 项（红测把默认值改回 false ⇒ 1/7 FAIL）~~。★ 仍存缺口（不在本轮）：`spruce_leaves` 114%（树冠略大）、`large_fern` 178%、`glow_lichen` 191%（JSON 管线对 `patch_*` 类系统性过量 ~1.8×）、`fern` 35%

98. ~~**`simple_block` 的双高植物分支绕过了支撑检查**：`large_fern` / `tall_grass` / `sunflower` / `lilac` / `rose_bush` / `peony` 走的是"先判双高 → 落上下两格 → `return true`"，而 `needsSupportBelow` 的检查排在**它后面** ⇒ 双高植物**从不检查下方是否有支撑**，只要目标格和上方是空气就落。`random_patch` 的 y ±3 抖动里 3/4 的位置是半空，全部命中：实测 `patch_large_fern` **16 株/区块**（真值约 3 株）、`large_fern` 方块数 **178%**（100 区块样本）。修：把支撑检查**前置到双高分支之前**（原版 `DoublePlantBlock.canSurvive` 同样要求下方 `#dirt`）⇒ 100 区块样本 `large_fern` **178% → 60.6%**，25 区块样本 **313% → 151%**。开关 `-Dcharun.legacyDoublePlant`；用例 `vegparity` C2（相对断言"至少降 30%"，撤掉修复时两侧都 313% ⇒ FAIL）~~

99. **`glow_lichen` 过量 191%**（JSON 管线，100 区块对拍真值 211 vs 我方 404；25 区块 27 vs 42）。**已诊断、未修**：新写 `ProbeLichenY` 按"相对地表深度"分桶，结论是**过滤器正常**（`surface_relative_threshold_filter(OCEAN_FLOOR_WG, max=-13)` 的浅层 d<13 违规只有 1/42），过量集中在中等深度（d=14..33：真值 6 / 我方 23）⇒ 是**成功率**问题（130 次尝试/区块，真值成功率 1.6% / 我方 3.1%），不是过滤器放行太多。可疑点：`tryLichen` 只按方块名比对 `can_be_placed_on`，**没有**原版 `neighbour.isFaceSturdy(level, m, d.getOpposite())` 这一步；`count`（uniform 104~157）与 `in_square` 待逐项对拍。用例 `vegparity` C3 已把它钉成回归带（上界 250%）

100. ~~**睡觉两处与原版不符**：① 跳夜门槛 `MIN_SLEEP_TICKS = 60`，原版是 **100**（`ServerPlayer.isSleepingLongEnough` = `isSleeping() && sleepCounter >= 100`，`ddm.gP()` 字节码 `bipush 100`；`ddm.tick()` 里 `++sleepCounter; if (>100) = 100`）⇒ 旧实现跳夜比原版**早 2 秒**（3s vs 5s），实机观感"刚躺下天就亮"。② **每 100 tick 复查"周围有怪物"**，而原版只在**入睡那一刻**查（`startSleepInBed` 的 NOT_SAFE 分支）——`ddm.tick()` 的字节码里**完全没有** `getEntities`/`AABB.inflate` 调用 ⇒ 夜里刷出只僵尸就把玩家弹出床是非原版行为。修：门槛改 100、去掉周期复查（开关 `-Dcharun.legacySleep` 复现旧行为）。用例 `sleep` 26 项（新增"98/99 tick 不跳、100 才跳"与"睡着后怪物靠近仍继续睡"，红测 3/26 FAIL）~~
101. ~~**`/item` 与 `/loot` 两个原版命令完全缺失**（`Permissions` 没登记、`handleCommand` 没有 case、`VanillaCommands.isHandled` 也 false ⇒ 落 `default` 报"未知命令"）；另 `/banlist` 只在 `ConsoleCommandHandler` 里实现，Lv4 玩家执行同样报未知命令。已补：`/item replace <目标> <槽位> with <物品> [数量]` / `from entity <来源> <槽位>`（整槽覆盖，槽位按原版 `SlotArgument` 映射到 46 格容器，数量受原版堆叠上限约束）、`/loot give <目标> <战利品表>`（掉落直接进背包）、`/banlist [ips|players]` 玩家侧共用。`/item modify` 与 `/loot spawn|insert|replace` 明确报不支持。用例 `itemcmd` 20 项（红测 `-Dcharun.legacyItemCmd=true` ⇒ 10/20 FAIL）~~
102. ~~**`/tick` 命令完全缺失**（`Main` 连"tick 速率"概念都没有：主循环写死 `scheduleAtFixedRate(…, 50, 50, MS)`，`Permissions`/`handleCommand`/`VanillaCommands` 三处都没有 `tick`）⇒ 管理员无法冻结/单步/加速服务器。已补 `TickController`（= 原版 `TickRateManager`：`rate` 1..10000、`frozen`、`step` 额度、`sprint` 额度）+ `Main.scheduleClockTask`/`scheduleWorldTask` 两道闸门 + `Main.setTickRate`（取消并重建定时任务，因为周期不可变）+ `/tick [query|rate|freeze|unfreeze|step|sprint|sprint stop]`（Lv3）。★★★ `FarmHarness.tickOnce` 也过同一道闸门，否则"冻结"在无头环境无法验证。★ `sprint` 是"每次调度补跑 ≤100 tick"的**已知近似**（固定周期调度做不到原版的不 sleep 紧循环）。用例 `tickcmd` 24 项（红测 `-Dcharun.legacyTickGate=true` ⇒ 3/24 FAIL）~~
103. ~~**`/worldborder` 完全缺失**（`WorldBorder` 类都不存在，6 个 s2c 包一个没发；玩家越界只能靠客户端自己）~~。已补：`WorldBorder`（= 原版 `eqa`：`DEFAULT_SIZE=5.9999968E7`、`MAX_SIZE=2.9999984E7`、`damagePerBlock=0.2`、`safeZone=5.0`、`warningTime=**15**`、`warningBlocks=5`、`absoluteMaxSize=29999984`；`isInside` 右边界**开区间**、`clampX = maxX - 1e-5`）+ 6 个包（`initialize_border` 0x2A / `set_border_center` 0x56 / `set_border_lerp_size` 0x57 / `set_border_size` 0x58 / `set_border_warning_delay` 0x59 / `set_border_warning_distance` 0x5A，字段序全部 `javap -c` 逐条读）+ 登录下发 + 移动包**服务端钳制**兜底 + `/worldborder [get|set|add|center|damage|warning]`（Lv2）。★ 原版 `eqa$c` 记录里 `warning_time` 默认 300、`WorldBorder` 字段初始化是 15 —— 活对象用 15。❌ **越界伤害未实现**（应用点未逐字节确认，不凭猜写公式）。用例 `border` 35 项（红测 `-Dcharun.legacyBorderClamp=true` ⇒ 1/35 FAIL）
104. ~~**`/team` 完全缺失**（没有队伍模型、一个 `set_player_team` 包都没发、PvP 完全不看友伤开关）~~。已补：`TeamManager`（= 原版 `PlayerTeam`：`packOptions()` **只有 2 位** bit0=allowFriendlyFire / bit1=seeFriendlyInvisibles，nametag/collision/color 都是**独立字段**；`Visibility` ALWAYS/NEVER/HIDE_FOR_OTHER_TEAMS/HIDE_FOR_OWN_TEAM、`CollisionRule` ALWAYS/NEVER/PUSH_OTHER_TEAMS/PUSH_OWN_TEAM、`ChatFormatting` 序号 RED=12 / **默认 RESET=21**）+ `set_player_team`(0x6B) 的 5 种 method（0 ADD/1 REMOVE/2 CHANGE/3 JOIN/4 LEAVE，parameters 只在 {0,2}、players 只在 {0,3,4}）+ 登录下发 + `/team add|remove|empty|join|leave|list|modify`（Lv2）+ **PvP 友伤闸门**（同队且 `friendlyFire=false` 不结算伤害）。❌ `collisionRule`/`deathMessageVisibility` 只做状态存取（不参与碰撞/死亡消息）。用例 `team` 35 项（红测 `-Dcharun.legacyTeamFF=true` ⇒ 3/35 FAIL）
105. ~~**`/attribute` 完全缺失，且 `update_attributes`(0x81) 的属性 id 表是错的**（手写 id 表把 `movement_speed` 记成 **20** —— 实际 **20 = `mining_efficiency`**、**22 = `movement_speed`**；后果：客户端从未收到 `movement_speed`，而 `mining_efficiency` 被污染成 0.7。`/attribute` 在 `Permissions`/`handleCommand`/`VanillaCommands` 三处都不存在）~~。已补：新增真值表 `block/vanilla_attributes.txt`（35 条，`tmp-truth/harness/AttributeDump.java` 从 jar 导出，含 `id/name/default/syncable/min/max`）+ `AttributeRegistry`（查表 + `sanitizeValue` 钳位）+ `PlayerAttributes`（= 原版 `AttributeInstance`：基础值覆盖 + 修饰符，取值公式逐字节照 `cio.i()`：`ADD_VALUE` 先加、`ADD_MULTIPLIED_BASE` **乘的是 base+ADD_VALUE**、`ADD_MULTIPLIED_TOTAL` 最后整体乘）+ `update_attributes` 改发**全部 27 个 syncable 属性**（基础值 + 修饰符，字段序 `varint id, double base, varint modCount, [utf id, double amount, varint op]`）+ `/attribute <目标> <属性> get|base set/get/reset|modifier add/remove/value get`（Lv2，修饰符 id 缺命名空间补 `minecraft:`）。★ 伤害路径与 `effectiveMaxHealth()` 都改走属性总数值（无覆盖时与旧值**逐位相同**）。用例 `attrcmd` 55 项（红测 `-Dcharun.legacyAttrIds=true` ⇒ 12/55 FAIL）
106. ~~**`/bossbar` 完全缺失**（`boss_event`(0x09) 只有插件侧一个写死实现，没有命令、没有状态管理、`Permissions`/`handleCommand`/`VanillaCommands` 三处都没有 `bossbar`）~~。已补：`BossBarManager`（= 原版 `CustomBossEvent`(`anv`) + `BossEvent`(`ccs`)：`ResourceLocation` id + 随机 UUID + 观众集合 + `value/max`，`progress = clamp(value/max,0,1)`）+ `NetworkHandler.writeBossEvent` 纯函数 writer（6 种 operation：0 ADD / 1 REMOVE / 2 UPDATE_PROGRESS / 3 UPDATE_NAME / 4 UPDATE_STYLE / 5 UPDATE_PROPERTIES，字段序全部 `javap -c` 逐条读）+ `/bossbar add|remove|list|set <id> name/color/style/value/max/visible/players|get <id> value/max/visible/players`（Lv2）+ 插件侧 `plugin/api/BossBar` 改为**共用同一个 writer**（线格式只留一份实现）。★★★ 默认色是 **WHITE(6)** 不是 PURPLE(5)；新建血条 **value=0**（空的）；`visible=false` = 发 REMOVE（不是透明）；`set value/max/visible` **值未变必须报错**。用例 `bossbar` 62 项（红测 `-Dcharun.legacyBossbar=true` ⇒ 17/62 FAIL）
107. ~~**`/recipe give|take` 完全缺失**（`recipe_book_add`(0x48) 只在登录/渐进解锁时被动发，没有命令、没有"收回配方"的能力，`recipe_book_remove`(0x49) **一个字节都没发过**）~~。已补：`NetworkHandler.giveRecipes/takeRecipes`（= 原版 `ServerPlayer.a/b(Collection<Recipe>)`，返回**实际变动条数**）+ `sendRecipeBookAdd/Remove` + 纯函数 writer `writeRecipeBookRemove`（`varint 条数` + 每条 `varint displayId`）+ `/recipe give|take <目标> <配方|*>`（Lv2）。★★★ **实际变动 0 条必须报错**（原版 `aqc` 里 `if (n == 0) throw failed`），不是静默成功。★ 把 `checkRecipeUnlocks` 里那段 entry 写入抽成 `writeCraftingDisplayEntry`，让 `/recipe give` 与渐进解锁**共用同一份线格式**。★ 本项目 `recipes.json` 是整数 key、没有原版 ResourceLocation，但配方书条目已按**产物物品去重** ⇒ 用 `minecraft:<产物名>` 当配方 id（1:1、可读），`*` = 全部 885 条合成配方。用例 `recipecmd` 30 项（红测 `-Dcharun.legacyRecipeCmd=true` ⇒ 6/30 FAIL）
108. ~~**`/ride` 完全缺失**（`set_passengers`(0x69) 只有矿车/船的内部路径会发，没有任何命令可以"把某个目标放到某个载具上"；`Permissions`/`handleCommand`/`VanillaCommands` 三处都没有 `ride`）~~。已补：`NetworkHandler.mountOn/dismountNow/vehicleEntity` + `broadcastSetPassengers` 改 `public static` + `/ride <目标> mount <载具>|dismount`（Lv2）。★★★ `mount` 写的是**载具的** `passengerEid`（玩家用 `eid`、实体用 `id`），不是目标自己的字段。★ 五类错误按原版顺序检查：`already_riding` → `cant_ride_players` → `loop` → `wrong_dimension`（实体有 `dim`、玩家有 `currentDim`，**能真查**）→ `mount.failure.generic`（类型不支持/已被占用）。★ target 支持玩家名/@p/@a/@s 与 `@e` 实体（生物骑矿车），vehicle 只认 `@e`。用例 `ridecmd` 28 项（红测 `-Dcharun.legacyRideCmd=true` ⇒ 9/28 FAIL）
109. ~~**`/execute` 完全缺失**（原版最后一个没做的命令；链式语法 `execute <子命令>... run <命令>` 在扁平 switch 里做不了）~~。已补：独立 `ExecuteCommand`（上下文 = 执行者/坐标/朝向/维度/锚点）+ 支持 `run` / `as` / `at` / `positioned <x y z>` / `positioned as` / `rotated <yaw pitch>` / `rotated as` / `align <axes>` / `anchored <feet|eyes>` / `facing <x y z>` / `facing entity <t> <feet|eyes>` / `in <dimension>` / `if|unless entity|block|dimension|score`。★★★ **权限是 Lv0**（`aox` 用 `ee.b` = LEVEL_ALL）—— 权限校验发生在 `run` 重分发内层命令时，且**跟着原始来源走**（新增 `NetworkHandler.commandLevelOverride`，否则 OP 代非 OP 执行 Lv2 命令会被误判权限不足）。★ `run` 里**临时改写 `player.x/y/z/yaw/pitch/currentDim` 并 finally 还原**（项目命令体直接读这些字段，没有可注入的 source 对象）。★ `facing` 的角度抽成纯函数 `lookAngles` 以便断言。❌ 明确未实现并**报错不静默**：`store`（result/success 写回）、`on <relation>`、`positioned over`、`^ ^ ^` 局部坐标、`summon/data/items/predicate/function` 条件。用例 `execmd` 39 项（红测 `-Dcharun.legacyExecuteCmd=true` ⇒ 30/39 FAIL）
110. ~~**`fern` 只有真值 29%、`short_grass` 49%**（taiga；144 区块实测）~~。**根因：`WORLD_SURFACE_WG` 高度图语义错** —— 它是**世界生成期**的高度图（噪声地形生成完就 prime），**不包含之后由特征放上去的方块**（树叶/原木/草/花）。旧实现按「整列最高的非空气方块」现算 ⇒ 树冠把高度图抬到 10 格以上，`patch_grass_taiga_2`（`random_patch` tries=32，y_spread=3）的 ±3 抖动**全部落在半空**，每次调用只剩 ~6% 成功率（理论上限 = P(yoff=0) = 25%）。修法：`PlacementModifiers.colHeight(HM_WORLD_SURFACE)` 跳过「特征方块」（`HM_WG_NO_FEATURES`，默认开；`-Dcharun.hmWgNoFeatures=false` 可回退做 A/B）。**实测 144 区块**：`fern` 110(29.3%) → **324(86.2%)**、`short_grass` 49(49.0%) → **92(92.0%)**，空气 IoU 97.93%→97.92%（无退化），`spruce_log` 95.9%→96.4%。❌ 残余：`large_fern` 61.2%（`MOTION_BLOCKING` 不含 `_WG`，A/B 证明改它无益，另因）、`glow_lichen` 205%、`oak_log` 29.8% / `moss_block` 0% / `cave_vines` 0%（繁茂洞穴特征未接）。用例 `vegfern` 9 项（红测 `-Dcharun.hmWgNoFeatures=false` ⇒ 2/9 FAIL）
111. ~~**`glow_lichen` 205%**（144 区块实测）~~。**根因：`multiface_growth` 有 6 处与原版字节码不符** —— ① 方向顺序（原版构造器 = **UP(ceiling) → DOWN(floor) → HORIZONTAL(N,E,S,W)**，旧实现 DOWN→UP→N,S,W,E）；② 旧实现把**所有**匹配的邻居面一次性全设上（原版只设**第一个**匹配方向的那一个面）；③ `getStateForPlacement` 返回 null（该面已存在）时原版**立即放弃整次调用**，旧实现继续试别的方向；④ 搜索时**每个方向各 shuffle 一次**（`getPlaceDirections(rng, opposite)`），旧实现只 shuffle 一次；⑤ 搜索的 break 条件原版允许**穿过已存在的 glow_lichen**；⑥ 扩散应为 `spreadAll`（`Direction.allShuffled` + 3 种 `SpreadType`），旧实现是"沿同一方向再走一格"。另 ★★ **`isAir()` 在 1.21 含 `CAVE_AIR`/`VOID_AIR`**（旧实现只认 state id 0）。已按字节码重写 `multifaceGrowth/placeGrowth/growthStateForPlacement/spreadAll`。实测 144 区块 `glow_lichen` 684 → **601（205.4%→180.5%）**；关掉扩散（`-Dcharun.mfNoSpread=true`）为 **452（135.7%）** ⇒ 扩散贡献 172 块（`spreadAll` 仍是单步近似，vanilla 的 `SpreadType`/`SpreadPos` 未建模，是残余主因）。用例 `multiface` 8 项（红测 `-Dcharun.legacyMultiface=true` ⇒ 3/8 FAIL：A2/A3 多面、E 穿透）
112. ~~**`large_fern` 只有真值 61%**~~（**结论：不是特征 bug，是样本噪声 + RNG 下标差异**）。三条实测：① **每株恰好落 2 块**（平整草地 40 次调用 134 株 / 268 块 = 2.00，真实世界 222 株 / 427 块 = 1.92，差的 17 个上半段是被后续特征挤掉的）；② **每次调用的株数也对**（真实世界 12.3 株/次，按真值反推 12.1）；③ 差的是**调用次数**——`rarity_filter(5)` 把特征限制成 1/5 区块，**144 区块样本只有 ~29 次调用，标准差 ±15%**，扩到 324 区块后 `large_fern` 从 61.2% 收敛到 **70.3%**。另 `setFeatureSeed` 的 `idx` 与原版不同（我们用全群系并集下标，原版用群系内下标）⇒ **逐区块分布完全不可比**（真值 28/0、我方 0/34 成对出现）。★ 顺带证伪两个假设：(a) `Biome` 过滤器误杀 —— 新增 `DensityRouterChunkGenerator.featureBiomeAt` + `ProbeBiomeAt` 实测**地表列 96.97% 一致**；(b) 上半段丢失 —— `ProbeLargeFern` 实测 2.00 块/株。★★★ **同时纠正一个更重要的度量错误**：324 区块（vs 144）下 `oak_log` 29.8%→**93.4%**、`moss_block` 0%→**184.1%**、`short_grass` 92%→**124.3%**、`glow_lichen` 180.5%→**157.3%** ⇒ **144 区块样本对 1/5 门控/小总量的特征完全不可靠**。用例 `largefern` 9 项（红测 `-Dcharun.legacyDoubleHalf=true` ⇒ 2/9 FAIL：A3 上半段、C2 每株 2 块）
113. ~~**树叶/树干比偏高**（324 区块：`spruce_leaves` 118.5% / `oak_leaves` 140.3% / `birch_leaves` 134.6%，而树干 93~98%）~~。**根因：`FoliagePlacer.placeLeavesRow` 的角落剔除规则错了** —— 原版 `placeLeavesRow`（`fbo.a`，8 参）走 **`shouldSkipLocationSigned`**（`fbo.b`），它先把坐标折成 `abs(dx)` / `abs(dz)`（`doubleTrunk` 时折成 `min(|dx|,|dx-1|)`）**再**调子类谓词 ⇒ 子类里那句 `dx == radius && dz == radius` 实际判的是 **`|dx| == r && |dz| == r`**，即 **四个角全剔**。旧实现只判 `dx == r && dz == r`（只剔 1 个角）⇒ **每行多放 3 个叶子**。已修 `spruceLeafRowVanilla`（`spruce`/`pine`，谓词不耗 RNG）与 `placeLeavesRowVanilla`（`blob`，oak/birch）。**实测 324 区块**：`spruce_leaves` 85548→**72458（118.5%→100.4%）**、`oak_leaves` 10375→**6791（140.3%→91.8%）**、空气 IoU 97.97%→**98.07%**、总绝对误差 4031→**2054**。★ 每片叶子都会 `foliageProvider.sample(rng)` ⇒ 叶子数变了 RNG 流也跟着变（`spruce_log` 98.5%→102.3%、`oak_log` 93.4%→78.7%）。❌ **未修**：`bush` / `cherry` / `acacia` / `dark_oak` / `mega_pine` 五个 row 助手有**同一个** 1 角 bug（规则已确认，但真值档区域不含这些群系，改完无法度量，留待有对应区域时再修）。用例 `treeleaf` 3 项
114. ~~**`pointed_dripstone` 真值 0 / 我方 84**~~。**根因：`DripstoneGenerator`（手写近似）在每个主世界区块无条件调用**（3 次/区块、y -30..19），而原版滴水石只出现在 `dripstone_caves` 群系（placed 列表 = `large_dripstone`(step 2) + `dripstone_cluster`/`pointed_dripstone`(step 7)，都挂 `biome` 修饰器）。已给 `generate(...)` 加 `biomeAt(x,y,z)` 群系门（`lx`/`lz`/`y` 三次 RNG 抽取在门判定**之前** ⇒ 只改"放不放"、不动随机流；`biomeAt == null` 保留旧行为）。**实测 324 区块 `pointed_dripstone` 84 → 0**（真值 0），空气 IoU 98.07%→**98.08%**。★ 同时新增 `ProbeBiome3D` 做**地下三维群系对拍**。⚠ **该探针当时有两个解码 bug，见 #115；"84.03% / y=0 多出 32 列 `lush_caves`" 的结论已作废**（真实一致率 **100%**）。用例 `dripstone` 4 项

115. ~~**地下群系对拍只有 84%、y=0 多出 32 列 `lush_caves`（连带 `moss_block` 184% / `big_dripleaf` 325%）**~~ → **结论：全部是探针自身的度量缺陷，游戏代码没有这个问题**。三处独立取证把"群系指派"这条嫌疑彻底排除：
  (a) **参数表逐行一致**：新增 `tmp-truth/harness/VanillaBiomeParams.java` 反射调 `OverworldBiomeBuilder.addBiomes(Consumer)` 导出全部 **7593** 条 `(ParameterPoint, ResourceKey<Biome>)` → `block/vanilla_biome_params.txt`；我方 `ProbeBiomeParams` 同格式 dump 后 **逐行不一致 0 / 7593、集合差 0**（顺序也一致 ⇒ RTree 结构必然一致）。
  (b) **气候六元组逐点一致**：新增 `VanillaClimateAt2.java`（`RandomState.create(settings, noiseLookup, seed)` → `sampler()`，★★★ 只取 `NoiseRouter` 直接 compute 是错的：`NormalNoise` 懒加载为 `null`，六个参数会全 0 / depth 退化成常数）。1152 点（qy=0,5 × 24×24）**temperature/humidity/continentalness/erosion/depth/weirdness 全部 100% 完全相同**（差 0）。
  (c) **`fillBiomesFromNoise` 的 y 约定核对字节码**：`eqf.a(dxr,dxx$f)` → 循环 `sectionY`（绝对截面 -4..19）→ `jo.d(sectionY)`（`<<2`）= quart y，`eqr.a` 里 `getNoiseBiome(i+o, l+m, j+n)`、`palettedContainer.set(o,m,n)`。我方 `sec/qyBase/blockY` 三段与之一致。
  **真正的 bug 在 `ProbeBiome3D` 的 NBT 解码**：① `sections[].Y` 是**绝对截面坐标**（本世界 -4..19），旧代码按"从 minY 起的序号"取 `(y+64)>>4` ⇒ 想读 y=0 实际读了 Y=4（方块 y 64..79），六个"深度层"全部错位到地表以上；② `sections[].biomes` 容器是 **4×4×4 = 64 项（quart 粒度）**，索引应为 `(qy<<4)|(qz<<2)|qx`，旧代码用了 16×16×16 的方块索引 `(y&15)<<8|(lz<<4)|lx` ⇒ 绝大多数列越界落到 `pal.get(0)`，"真值分布"退化成"pal[0] 占比"（这正是 84% 这个数字的来源）。
  **修完后实测**：y=60/20/0/-20/-40/-60 六层 **各 9216/9216 = 100.00% 一致**，双方分布完全相同（beach 5184 / lush_caves 32 / river 8160 / taiga 41920）⇒ **我方 3D 群系与原版逐列一致，且原版在这片区域本来就该有 32 列 `lush_caves`**。
  ★★ 红测：`-Dcharun.legacyBiomeProbe=true` 恢复两处旧解码 ⇒ 立刻回到 84.03% / 81.16% 且 `结果: FAIL`（判别力已证）。用例 `ProbeBiome3D`（PASS/FAIL + 退出码）。
  ❌ 因此 `moss_block` 184% / `big_dripleaf` 325% 的根因**不在群系指派**，回到"繁茂洞穴特征实现"本身（未处理）。

116. ~~**`moss_block` 184% / `big_dripleaf` 325% / `cave_vines` 0**~~ → **根因：`vegetation_patch` 的 `depth` 是 `IntProvider`，`moss_patch_ceiling` 用 `uniform(1,2)`，旧代码 `cfg.get("depth").getAsInt()` 直接抛 `UnsupportedOperationException`，被 `FeatureTypes.place` 的 catch 吞掉 ⇒ 整条天花板苔藓 patch 从未生成**（连带它的 `vegetation_feature` = `cave_vine_in_moss` 也从未跑，这就是 `cave_vines`/`cave_vines_plant` 恒 0 的原因）。
  **字节码依据**（`javap -p -c ezm` = `VegetationPatchFeature`）：`fbb.f.a(random)`（`cch.a(Lbgr;)I`）= `depth.sample(random)`；非恒定 provider **每列消耗 1 次 RNG**。另外按字节码改正 3 处：
  ② 地基判据是 `state.isFaceSturdy(level, mutable2, surface.getDirection().getOpposite())` —— 地板 patch 查 **UP**、天花板 patch 查 **DOWN**（旧实现用 `isSolidOpaque` 按方块名猜）；
  ③ 补上缺失的 `if (!level.isEmptyBlock(地面上方格)) continue;`；
  ④ `placeGround` 比的是 **Block**（`state.is(cur.getBlock())`）且命中时 **continue（不写、也不下移）**，旧实现比 state 且总是 `gy += dir`。
  **实测 324 区块**：`moss_block` 554→**424（184.1%→140.9%）**、`big_dripleaf` 13→**6（325%→150%）**、`cave_vines` 0→**17**（真值 8）、`cave_vines_plant` 0→**37**（真值 13）；空气 IoU 98.08% 不变。
  ★★ 说明：`moss_block`/`big_dripleaf`/`cave_vines` 的绝对值只有 **301 / 4 / 8**（324 区块），≈ 3 个 patch ⇒ 这几个比值**本质上是小样本噪声**，不能当作收敛指标（与本轮 `ProbeMossPatch` 的连通块包围盒证据一致：我方 patch 与真值 patch 落在不同区块）。
  ★★★ 顺带纠正 #115 的一个过度断言：群系对拍在 **324 区块**上是 **99.94~99.96%**（82944 列/层里差 48 列），不是 100%；36 区块那次恰好全中。
  用例 `mosspatch` 6 项（红测 `FeatureTypes.LEGACY_MOSS_PATCH=true` ⇒ A1/C1 行为翻转）

117. ~~**`fallen_tree` 类型未实现**~~（`fallen_birch_tree` 0.25% / `fallen_oak_tree` 1.25% / `fallen_spruce_tree` 等**从来没生效过**）。旧代码把 `fallen_tree` 也丢给 `TreeFeatureVanilla`，那里读 `trunk_placer` 得 null ⇒ **NPE**，被 `FeatureTypes.place` 的 catch 吞掉（只记 `feature_error.fallen_tree`）。
  **已按 `javap -p -c exw`（`FallenTreeFeature`）完整实现** `FeatureTypes.fallenTree`：`placeStump`(原点竖原木) → `dir = Plane.HORIZONTAL.getRandomDirection(rng)`（序 N,E,S,W）→ `len = log_length.sample(rng) - 2` → `start = pos.relative(dir, 2+nextInt(2))` → `setGroundHeightForFallenLogStartPos`（上移 1、再最多下移 6 找可放置面）→ `canPlaceEntireFallenLog`（逐格 `validTreePos`；「下方非坚实」连续 >2 格即失败）→ `placeFallenLog`（每格 `setValue(AXIS, dir.getAxis())`）。★ 原版 `place()` **恒返回 true**。
  实测 324 区块：`oak_log` 742→**743**、`birch_log` 不变 ⇒ **倒木极少触发**（`-Dcharun.fallenDebug=1` 实测 144 区块仅 5 次触发、其中 4 次 `canPlaceEntireFallenLog=false`），因此 **`oak_log` 78.8% 的缺口不是倒木造成的**。
  用例 `fallentree` 6 项（红测 `LEGACY_FALLEN_TREE=true` ⇒ 实测抛 `NullPointerException`、落块 0）
  ★ 附带结论：`birch_log` 167% / `birch_leaves` 157% **不是干净指标** —— `random_selector` 两边都给 birch ≈20%，而真值有效占比只有 11~13%（我方 24%），说明差异在**密林里的成功率级联**（~88% 的树尝试失败），birch 成功率 6.6%(真值) vs 11.3%(我方) ⇒ 嫌疑指向**高树的空位检查**，未解决。

118. ~~**`birch_log` 167% / `birch_leaves` 157%（+679 叶）**~~ → **结论：统计噪声，不是 bug**。新增 `-Dcharun.selTrace=true`（`FeatureTypes.SEL_STATS`：按被选中的 placed 特征统计「选中次数 / 成功次数」）+ `ProbeTreeChunks`（逐区块计数 + 皮尔逊相关）：
  (a) **同一批区块**：`birch_log` 相关 **0.713**（15 区块两边都有 / 1 只有真值 / 8 只有我方）、`oak_log` 相关 **0.698**（35 / 12 / 5）⇒ 不是随机流/位置问题。
  (b) **成功率几乎相同**：`oak_bees_0002_leaf_litter` 选中 186 成功 117（**62.9%**）、`birch_bees_0002_leaf_litter` 选中 63 成功 39（**61.9%**）、`fancy_oak` 13/9、`fallen_oak` 1/1 ⇒ **空位检查没问题**（`freeHeightScan` 已逐条与 `ezj.a(dwu,int,is,fay)` 核对一致，`TwoLayersFeatureSize.getSizeAtHeight` 实测就是 `h<limit?lower:upper`，**没有**上端归零项）。
  (c) **选择分布也对**：`forest` 只有 8.6% 的列（≈28 区块），263 次 selector 调用 ÷ 28 ≈ **9.4 次/区块**，与 `count` = `weighted_list{10:9,11:1}` 吻合；birch 占 63/263 = **24.0%**（JSON 期望 19.95%，n=263 下 1.6σ）。
  (d) 换算成树：真值 ≈172 棵 / 我方 ≈165 棵（**-4%**），birch 树 22 vs 39；在 n≈170 上期望 34±5.2 ⇒ 真值 -2.3σ、我方 +1.2σ ⇒ **两边都在噪声内**。
  ⇒ `birch_log` 的 167% 是「~20 棵树的抽样波动」被"成功率级联"放大后的结果，**不该继续追**。
  ★★★ 顺带修掉一个**重复踩的度量坑**：`ProbeTreeChunks` / `ProbeMossPatch` 第一版自己写了 `bits = max(1, ceil(log2(n)))` 解 `block_states` —— 而方块容器位宽是 **min 4 bits**（`RegistryHelper.computeBpeForRead`），palette 2..16 项时整段解错（把真值 `oak_log` 数成 1136，正确 943）。已全部改为**委托 `WorldgenParityAudit.decode`**。这是"诊断自身缺陷"的**第三次**实例（#115 两次 + 本次）。

119. ~~**`glow_lichen` 157.3%（+496 块，最大绝对误差）**~~。**根因：`multiface_growth` 的搜索阶段沿方向走了 `search_range`(=20) 格，而原版每轮都把位置重设成 `pos+d`** —— `eyp.a(...)` 里那句是 `mutable.setWithOffset(pos, d)`（**2 参**，`is$a.a(Ljy;Liz;)`），外层 `for (i < search_range)` 的循环体每轮都重设成同一个 `pos+d` ⇒ **等价于每个方向只探一格**，`search_range` 在 1.21.11 的 `place()` 里是**死参数**。旧实现候选点 1+6×20=**121** 个 vs 原版 1+6=**7** 个 ⇒ 基础放置 +37%（簇数 **960 vs 702**）。
  同时按字节码改正扩散：① 调用点是 `spreadFromFaceTowardRandomDirection`（`eyp` 123-139）——**有 RNG**（`Direction.allShuffled` 5 次 nextInt）、每次最多 1 块；② 目标判据是 `DefaultSpreaderConfig.stateCanBeReplaced` = `isAir() || is(target) || (is(#fire) && fluidState.isEmpty())`，**不含水**（旧实现用 `isAirOrWater` 放行水）；③ 补上 3 种 `SpreadType`（`SAME_POSITION` 同格设面 / `SAME_PLANE` 沿 `dir` 平移 / `WRAP_AROUND` 绕角），**第一个通过者即返回**。
  **实测 324 区块**：`glow_lichen` 1362 → **815（157.3% → 94.1%）**；簇数 960 → **637**（真值 702）、平均簇大小 **1.28**（真值 1.23）、孤立块 462（真值 540）。空气 IoU 98.08% 不变。
  ★★ 用例 `multiface` 的 E 项前提被推翻（原断言"搜索能穿过已有 lichen 走到第 2 格"），已改写为「天花板在 3 格外 ⇒ 一个都不该放」。
  ★ 副作用（小样本）：`moss_block` 424→430、`cave_vines` 17→24（真值 8/13），是随机流位移所致。

120. **`seagrass` 82.3% / `tall_seagrass` 79.2%** —— 查清性质，**不是海草专属 bug**，且修正一处返回值语义。
  **量化分解**（新增 `FeatureTypes.SG_STATS` + 被拒方块直方图，`-Dcharun.sgDebug`）：324 区块
  **调用 2176**（按 `seagrass_cold` 32 / `seagrass_river` 48 × 对应区块数算出的期望 2272，吻合）
  → **拒绝 315**（其中 **seagrass 已占 175 + tall_seagrass 已占 109 = 284**，即 ±7 随机偏移撞同一列；
  陆地 air 25；kelp 6）→ **成功 1857** → **存活 1623 块**（234 被后续特征覆盖）。
  真值 2000 株（`seagrass` 1285 + `tall_seagrass` 1430/2）。
  ⇒ 缺口来自**同列碰撞 + 后续覆盖**，两者都完全取决于该区块 step 9 的随机流；
  而 `seagrass` 位于 step 9 特征链的**末端**（前面还有 glow_lichen / trees_water / 各类 patch…约 30 条），
  任何上游偏差都会传导过来。**它同样不是干净的收敛指标。**
  ✅ 修正：`ezd`（`SeagrassFeature`）里 `bl = true` 在 `if (canSurvive)` 块中**无条件置位** ——
  即使高草因为上方不是水而没放成，`place()` 仍返回 **true**；旧实现 `return false`。
  用例 `seagrass` 加 §B2（1 格浅水 + `probability=1.0` ⇒ 0 块但返回 true），**14 项全 PASS**。
  ★ 另核对通过（无需改）：`nextInt(8)-nextInt(8)` 两次（4 次 nextInt）、`nextDouble() < probability`、
  `getBlockState(p).is(Blocks.WATER)`、高草要求上方也是水、`seagrass_short` 0.3 / `tall` 0.8 / `slightly_less_short` 0.4。
  ★ `seagrass_*` 的 placed 链是 `in_square → heightmap(OCEAN_FLOOR_WG) → count(N) → biome`
  （已与 jar 内 JSON 逐字对比确认），`count` 在 `heightmap` **之后**，但特征内部会按 ±7 重新取高度，所以不影响。

121. **`ProbeVegParity` 的"逐区块即时计数"系统性低估所有植被方块（跨区块外溢）** —— **第 5 次"度量自身缺陷"，而且污染了跨多轮的基线**。
  **症状**：`large_fern` 71.3%、`fern` 88.1%、`oak_leaves` 91.8%、`seagrass` 82.3% …… 一整串"少 10~30%"。
  **真因**：`patch_*` 的 `xz_spread=7` 会把方块放到**邻区块**（实测 `patch_large_fern` 成功 621 株，其中 **164 株（26.4%）落在区块外**）。
  探针的写法是"生成一个区块 → 立刻数这个区块的方块"，于是**落进已经统计过的邻区块**的那些方块永远数不到
  （只有落进尚未统计的邻区块才会计入）⇒ 单向低估。
  **证据（`ProbeFernTrace` 二次读取）**：同一片 324 区块，生成完立刻数 = **937**；整片区域生成完**再读一遍**
  （`featuresDone` 命中 ⇒ 直接返回缓存，不重生成）= **1100**；只有 **2 块**被后续区块吃掉
  ⇒ 差的 163 块全是**计数漏掉**，不是被覆盖。
  **修法**：`ProbeVegParity` 改成两遍 —— 先收集 `(真值, 区块)`，整片区域生成完之后统一计数。
  **红测**：`-Dcharun.vegOnePass=true` 恢复旧口径 ⇒ 立刻回到 `large_fern` 937/71.3%、`fern` 743/88.1%、
  `oak_leaves` 6791/91.8%（与历史数字逐字一致，判别力已证）。
  **修正后的 324 区块基线**（种子 1234567，X/Z −18..−1，空气 IoU 98.06%）：
  | 方块 | 真值 | 旧口径 | **新口径** |
  |---|---|---|---|
  | `fern` | 843 | 743 (88.1%) | **854 (101.3%)** |
  | `large_fern` | 1314 | 937 (71.3%) | **1100 (83.7%)** |
  | `oak_leaves` | 7396 | 6791 (91.8%) | **7198 (97.3%)** |
  | `spruce_leaves` | 72194 | 71922 (99.6%) | **75599 (104.7%)** |
  | `glow_lichen` | 866 | 815 (94.1%) | **829 (95.7%)** |
  | `seagrass` | 1285 | — | **1199 (93.3%)** |
  | `tall_seagrass` | 1430 | — | **1271 (88.9%)** |
  | `kelp` | 493 | — | **479 (97.2%)** |
  | `short_grass` | 477 | 622 (130.4%) | **693 (145.3%)** |
  | `birch_log` | 140 | 234 | **234 (167.1%)** |
  | `birch_leaves` | 1192 | — | **1989 (166.9%)** |
  | `oak_log` | 943 | 742 | **746 (79.1%)** |
  | `moss_block` | 301 | 424 | **474 (157.5%)** |
  | `cave_vines` / `cave_vines_plant` | 8 / 13 | 17 / 37 | **25 / 50** |
  ⇒ 多数指标**大幅改善**（`fern` 到 101.3%、`oak_leaves` 97.3%），但 `short_grass`/`spruce_leaves`/`moss_block`/`birch`
  **反而更高**（说明它们是"真的过量"，以前被低估掩盖了）。
  ★ 顺带确认：**后续区块不会破坏已生成区块的方块**（二次读取只少 2 块），跨区块写入是安全的。

122. **`TreeFeatureVanilla.replaceable()` 按方块名后缀猜，漏掉 `#minecraft:leaves`** ⇒ `FancyTrunkPlacer` 的分枝原木几乎全被丢弃。
  **字节码依据**：`fca.a(dwu,is)`（`TrunkPlacer.validTreePos`）直接转发 `ezj.d(dwu,is)`
  （`TreeFeature.validTreePos`）= **`isAir() || is(#replaceable_by_trees)`**；
  而 `#replaceable_by_trees` 的**第一项就是 `#minecraft:leaves`**
  （`unzip -p tmp-truth/tools/server-inner.jar data/minecraft/tags/block/replaceable_by_trees.json`），
  另外还含 `large_fern` / `tall_grass` / `vine` / `dead_bush` / `glow_lichen` / `hanging_roots` / `pitcher_plant` …
  `FancyTrunkPlacer` 的分枝（`fdf.a(..., placeDirt=false)`）逐格检查 `validTreePos`，
  **任何一格不合格就 `return false`** ⇒ 整个 attachment 被 `continue` 丢弃（连带最多 6 根原木 + 一顶树冠）。
  旧实现：`n.endsWith("_grass") || n.endsWith("fern") || n.endsWith("flower") || n.contains("sapling")
  || n.contains("carpet") || n.equals("snow")` —— **不含树叶**、不含 `vine`/`dead_bush`/`glow_lichen`。
  **实测（324 区块，种子 1234567，`ProbeTrunkStats` 按 `axis!=y` 数非竖原木）**：
  真值 **64** 条分枝原木，修复前 **15**、修复后 **18** ⇒ 本条只解释 +3，**剩余缺口另有原因**。
  整体：`oak_log` 746→**749**、`oak_leaves` 7198→**7244**、`birch_leaves` 1989→**2042**，空气 IoU 98.06% 不变。
  **用例 `treerepl` 12 项**：红测 `LEGACY_TREE_REPLACEABLE=true` ⇒ 树叶/vine/dead_bush/glow_lichen 四项翻转成 false。
  ★★ 第一版把 `large_fern`/`tall_grass` 当判别项 ⇒ 红测直接 FAIL —— 旧启发式的 `endsWith("fern")`/`endsWith("_grass")`
  **恰好覆盖**了它们。这正是 A6「新反向对照必须先在故意改坏的实现上跑出 FAIL」要抓的。
  ❌ **未解决**：`oak_log` 仍 79.4%。`ProbeTrunkStats` 给出根因方向：
  `spruce_log` **102.9% 且均长 6.99 vs 7.01**（结构完全正确）、`birch_log` **165.2%**、
  `oak_log` **80.4%**；树干段长分布显示真值有 **13 棵**段长 7~12 的高橡树（= `fancy_oak`），我方只有 **7 棵**
  ⇒ **fancy_oak 数量偏少**，而它的分枝是 `oak_log` 缺口的另一半来源。

123. **群系特征清单审计：409 / 409 条与原版完全一致**（负结果，但排除了"过量来自登记错误"这条最大的嫌疑）。
  **做法**：`BiomeFeatureLists` 是手写的 `merge(part(9,"a"), ...)` 表达式，60+ 群系、409 个 `(biome, step)` 条目，
  人工核对必漏。新增 `ProbeBiomeFeatures` 把每个群系每个 step 的 placed 列表 dump 成
  `biome<TAB>step<TAB>name,...`；真值由 jar 导出为 `block/vanilla_biome_features.txt`（409 行，已排序）。
  **结果**：`vanilla (biome,step)=409 / ours=409`，**缺失 0、多出 0、内容不一致 0**（连**顺序**都一致）。
  用例 `biomefeat` 6 项（含两项判别力自检：真值表删一行 ⇒ 必须报 1 处**多出**；塞一条假特征 ⇒ 必须报 1 处内容不一致）。
  ★★ 自检第一版把"删一行"的断言写成"报 1 处**缺失**" ⇒ 直接 FAIL —— 方向反了（真值少一行，从我方看是多出）。又一次 A6。
  ⇒ **`short_grass` 145.3% / `moss_block` 157.5% 不是登记错误**，只能来自 placement 链或 `simple_block` 语义。
  **顺带查清**：`patch_grass_taiga_2`（placed）→ `patch_taiga_grass`（configured），其 `to_place` 是
  **`weighted_state_provider{short_grass:1, fern:4}`** ⇒ taiga 的草 patch 有 **80% 产出的是 `fern`**
  （这解释了为什么 `fern` 能到 101.3% 而 taiga 的 short_grass 只贡献约 221 块）。
  实测 `patch_grass_taiga_2`：calls=218 tries=6976 blocks=1103（15.8%）⇒ short_grass ≈ 221、fern ≈ 882。

124. **`NoiseHolder.sharedFactory()` 的懒加载路径漏了种子升级 ⇒ 噪声体系可能整体用错种子（顺序依赖）**。
  **症状**：`aquiferparity`（#46）**单独跑 PASS、全量跑 FAIL**（5/14）。这是典型的"全局单例 + 顺序依赖"。
  **根因**：`NoiseHolder` 有两条建 `SHARED_FACTORY` 的路径，**种子升级不一致**：
  - `setWorldSeed(seedLo, seedHi)` → `RandomSupport.upgradeSeedTo128bit(seedLo)` → **128 位**（与原版一致）；
  - `sharedFactory()` 的懒加载 → `new XoroshiroRandomSource(WORLD_SEED_LO)` → **裸 64 位**。
  只要有任何代码在 `setWorldSeed` **之前**碰过噪声（无头用例先跑一次区块生成、或某个注册表静态初始化
  触发 `NoiseHolder`），`SHARED_FACTORY` 就按 64 位种子建好；之后 `setWorldSeed` 虽然会重建工厂，
  **但已经建好的 `NormalNoise` 实例不会更新** ⇒ 该进程里噪声全部错位。
  **修法**：懒加载路径改成与 `setWorldSeed` 同一套 `upgradeSeedTo128bit`；
  同时让 `TestAquiferParity` **自己** `setWorldSeed(SEED, 0)`（不再依赖"前面没人设过种子"）。
  **验证**：全量回归连跑两次 **164 用例 / 0 FAIL**（此前 163/1，且失败只在全量时出现）。
  ★★★ 教训：**全局单例 + 懒加载 + 两条初始化路径** = 顺序依赖的经典配方。
  判据：**单独跑 PASS / 全量跑 FAIL** 时，先找"谁先初始化了单例"，而不是怀疑被测逻辑。

  **同轮附带修掉（#21/#9 存档链路的两个真实数据丢失）**：
  - `RegistryHelper.createAnvilNbtFromChunk` 旧实现 `if (!hasBlocks) continue;` **只写有方块的 section**
    （实测 **8 / 24**）⇒ 另外 16 层的 **`biomes` 全部丢失**（读回后 `getBiome(x,y,z)` 在这些高度上错，
    影响客户端群系混色/雾色与一切按 y 查群系的逻辑）。原版是 **24 层全写**。已改为全写。
  - 同一函数无条件写 `BlockLight`/`SkyLight` 为 **`new byte[2048]` 全零** ⇒ 原版看到这两个键存在就认为
    "光照已计算完毕"、**不会重算** ⇒ 读回整片黑暗；本项目读回时不读它们（`lightComputed=false` 重算）所以
    本地没暴露，但每区块白写 **32 KB**，且给原版客户端/工具/未来加载器埋雷。已改为**有真实数据才写**。
  - 新增用例 `chunksave`（`TestChunkSaveRoundtrip`，9 项）：生成 → 序列化 → 落盘 → 读回 → **逐方块比较**
    （98304 列、**不一致 0**）+ section 数=24 + 每层 biomes palette 非空 + 不写全零光照 + 位宽自检
    + **判别力**（清空一个 section 的 data ⇒ 必须报出 3189 处差异）。
  ★ **诚实说明**：用户报的"重进服务器区块透明"（#21）**症状未能无头复现**，上述两处是链路上确凿的
    数据丢失/浪费，但**不能断言症状已修**；需实机验证。

125. **`hit` / `fall` 方块音效从未入表，玩家与生物**落地完全无声**。`BlockManager.blockSound` 只解析 `vanilla_block_sound.txt` 的前三列（break/step/place），`hit`/`fall` 两列直接丢弃。
  **已修**：表扩到 5 列，`blockSound(name,"hit"/"fall")` 可用（用例 `blocksound` 新增 E1~E5：全表 **1163** 个方块的 hit/fall 与真值**逐行一致**）。
  并按 `javap -p -c chl`（`LivingEntity`）补上**落地音**：
  - `LivingEntity.causeFallDamage(dmg)` 在 `dmg > 0` 时依次播
    `getFallDamageSound(dmg)`（`dmg > 4 ? generic.big_fall : generic.small_fall`，音量/音高 1.0）
    → `playBlockFallSound()`（`fm()` 字节码确认：`floor(y-0.2)` 那格、非空气、音量 **×0.5**、音高 **×0.75**）
    → 受伤音。玩家版用 `entity.player.big_fall/small_fall`（`Player.getFallDamageSound`）。
  - 生物在 `Entity.tick` 落地分支、玩家在 `tickSurvival` 摔落分支各接一次。
  ★ 未做：**`step`**（脚步）—— 原版脚步对**本机玩家**是客户端自己播的（`LocalPlayer.playStepSound`），
  服务端只需给**其他实体**播；需要 `walkDist`/`nextStep` 的完整积分（`cgk` 里 `walkDist += (onGround?f6:f7)`、
  `walkDist > nextStep && !state.isAir()` 才触发、`nextStep = floor(walkDist)+1`），收益低、留待后续。
  ★ `hit`（挖掘）同理是客户端本地播放，服务端不必发。

126. **【#18】掉落物位置同步：每 tick 发 `rel_entity_move(0x33)` ⇒ 客户端位移被算两遍 ⇒ "水中掉落物来回抽搐"**。
  **机理**：`rel_entity_move` 的增量是相对**客户端当前位置**叠加的，而客户端**同时还在跑掉落物自己的
  流体/重力物理**（`ItemEntity.tick` 客户端也跑）。每 tick 发一次 = 每 tick 把位移加两遍 ⇒ 客户端冲过头
  → 下一次同步又拉回 ⇒ 抽搐。玩家离远后收不到包，客户端单独模拟 ⇒ 反而顺畅（与用户描述完全吻合）。
  原版 `ServerEntity.updateInterval` 对掉落物是 **20 tick**，且发的是**自上次同步以来的累计位移**。
  **已修**：新增纯函数 `EntityManager.planItemSync(...)`（周期 `charun.itemSyncTicks`，默认 20；
  `(worldAge + id) % 20 == 0` 才发；传送时立即发），`sendMove` 对 `ItemEntity` 走独立分支：
  非同步 tick 只补 `head_rotation`，同步 tick 发**累计位移**，并推进 `Entity.syncX/Y/Z`。
  用例 `itemsync` 9 项（含红测：`ITEM_SYNC_TICKS=1` ⇒ 200 tick 发 200 次、每次只带 0.05 单 tick 位移）。

127. **【#8】酿造台：燃料模型 / 进度落盘 / 区块登记 / data 槽 四处错**（用户报"无法酿造、没动效、UI 没进度、东西不消失、烈焰粉不变能量"）。
  按 `javap -p -c elf`（`BrewingStandBlockEntity`）逐条对齐：
  - **燃料是"次数"不是"剩余 tick"**：`v <= 0 && slot4.is(blaze_powder)` → `v = 20`、扣 1 个；
    **启动时才 `v--`**（同一个 tick 里先置 20 再扣 1 ⇒ 启动瞬间显示 19）；`s = 400` 倒数。
    旧实现每 tick `fuelTime--` ⇒ 燃料条连续滑落（应一格一格掉），且"启动才扣"的语义丢了。
  - **中途换材料要取消**：`if (!canBrew || !ingredient.matches(remembered)) s = 0`（旧实现没有）。
  - **进度/燃料落盘了却没读回**：`persistBrewingAndGet` 写 `BrewTime`/`Fuel`/`FuelTotal`，
    `loadBrewingFromBE` **一个都没取** ⇒ 重启或区块重载后进度归零、燃料清零。
  - **只在打开 UI 时才登记 tick**（`brewing(pos)` 由开窗触发）⇒ **关掉界面酿造就停了**。
    新增 `ContainerStore.onChunkLoaded`：区块加载时扫 block entity，把 `brewing_stand` 登记进 tick 表
    （原版 `serverTick` 由区块驱动）。
  - **客户端 data 槽只有 2 个**（`checkContainerDataCount(containerData, 2)`）：0 = `brewTime`、
    1 = 燃料**次数**(0..20)。旧实现把槽1 发成 `fuelTime*20/fuelTotal`（连续衰减）且多发了槽 2（无效写）。
  **用例 `brewingtick` 30 项**（A 燃料/启动、B 400 tick 转化+材料消耗、C data 槽与次数刻度、
  C9 没东西可酿时补满不扣、D/E 无材料/无燃料不启动、F 区块加载自动登记 + 不打开 UI 也能酿完）。

128. **【#11】信标选了效果却吃不到 buff / 效果不保存** —— 两个真因，都在"层数"与"效果决策"上。
  - **层数只在"打开 UI / 确认效果"时算一次**，`beaconEffectTick` 直接读 BE 里的 `Levels`。
    金字塔后补、被拆、或**从未确认过效果**（BE 无 `Levels`）时层数恒 0 ⇒
    `if (levels < 1) continue;` 把所有效果挡掉。原版 `BeaconBlockEntity.tick` → `updateBase`
    是**每 tick 从世界重算**的。已改为每轮重算（`ContainerStore.beaconLevels`）。
  - **效果决策错**：旧实现主效果一律 `amp=1`、副效果 `amp=2`，且副效果不看层数。
    原版：主效果 `amp 0`；**副效果只有 4 层才有**；4 层且主副**同一种** ⇒ 主效果升 II 级（`amp 1`）；
    时长 `(9 + 2L) * 20` = 220/260/300/340。已抽成纯函数 `ContainerStore.beaconEffectsFor`。
  **"不保存"**：`registerBeaconFromBE` 在区块加载时读回 `Primary`/`Secondary`（已有），
  配合"每轮重算层数"，重启后无需打开 UI 也能继续生效。
  **用例 `beaconlevel` 18 项**：0~4 层逐层加底座、**顶层内部缺一块 ⇒ 掉层**（红测：只查外环的近似会给 4 层）、
  非底座方块不算、效果决策 D1~D6（1 层无副效果 / 3 层无副效果 / 4 层主副不同 / 4 层主副相同升 II 级 /
  没选主效果 / 0 层）、时长 E1。

129. **【#24】矿车"开不动 / 试图移动时高频抖动" —— 沿轨移动每 tick 先把车吸回格中心再出发，于是前进与后退交替**。
  **旧实现**（`tickOnRail`）：`if (离中心 > 0.02) 朝中心移动 else { x=cx; 朝下一格移动 step }`。
  于是 tick N 从中心前进 `step` 到 `center+step`；tick N+1 又"朝中心"退回 `step` ——
  **在中心附近来回抖、永远出不了这一格**。实测轨迹（0.3 速，20 tick）：
  `0.50 → 0.79 → 0.51 → 0.77 → 0.51 → 0.76 …`，**净位移 0.005 格**。一个 bug 同时造成"开不动"和"抖动"。
  **修法**：始终朝「当前格中心 + `dir`」前进；"是否该转向"用 **投影** `(中心-位置)·dir <= 0` 判定
  （不能用"离中心 < 0.05" —— 0.3 速会**跨过**中心 `1.35 → 1.61`，永远满足不了 ⇒ 弯道永不转，第一版就踩了）。
  转向时**不吸附**中心（吸附会把已越过中心的车往回拉）。
  修后轨迹 `0.50 → 0.79 → 1.07 → 1.35 → 1.61 → 1.87 → 2.12 → 2.36 …`，20 tick **4.425 格**、零倒退。
  **用例 `minecart` 8 项**：A1 零倒退 / A2 总位移 / A3 每 tick ≤ 0.6；B 红测（`charun.legacyMinecartMove`
  恢复旧逻辑 ⇒ 倒退 10 次、净位移 0.005）；C 弯道 `east_west → south_west → north_south` 转向成功
  （★ 第一版把弯道写成 `south_east`，那是"南+东"两口，从西侧进不去 ⇒ 车被"前方无轨"停住）。

130. **【#9】实体方块重进游戏后变透明（告示牌/箱子/床）—— 区块包 BE 列表的 `packedXZ` 半字节反了**。
  原版 `ClientboundLevelChunkPacketData.BlockEntityInfo.create(BlockEntity)`（`javap -c aeq$a`）：
  `packedXZ = (x & 15) << 4 | (z & 15)` —— **x 在高半字节**；客户端 `aeq.a(...)` 解包为
  `x = chunkX + ((packed >> 4) & 15)`、`z = chunkZ + (packed & 15)`。
  旧实现写成 `x | (z << 4)` ⇒ 每个 BE 被放到 **(z, x)** ⇒ 告示牌/箱子/床这些**靠 block entity 渲染**的方块
  在原位置没有 BE ⇒ **重进后"变透明"**（正常游戏时客户端自己知道 BE，所以只有重进才暴露）。
  **修法**：新增 `ChunkEncoder.packBlockEntityXZ(rx, rz) = ((rx & 15) << 4) | (rz & 15)`。
  **用例 `chunkbe` 7 项**：A 纯函数 `(1,3)→0x13`、`(14,2)→0xE2`；B 端到端把箱子放 `(1,100,3)`
  （并故意把 BE NBT 里的 x/y/z 写成 0）⇒ 解包得到 `(1,100,3)`、typeId=1；
  C 红测 `-Dcharun.legacyBePack=true` ⇒ 解出 `(3,1)`（原位置没 BE = 透明）⇒ 判别力已证。
  ★ 同时核实了一处"看似 bug 其实不是"：`PalettedContainer` 的 `bits=15` 直连调色板 **不写调色板**
  （`GlobalPalette.write` 是空方法），且 1.21.11 的 `FriendlyByteBuf.writeLongArray` **不带 VarInt 长度前缀**
  （`wx.b(long[])` → 定长写）⇒ 我们 `byte bits + longs` 的格式是对的，不要"修"。

131. ~~**#43「下界要塞没找到烈焰人刷怪笼」**~~ → **负结果：要塞里确实有，而且都是烈焰人**。
  新增探针 `ProbeFortressSpawner`（扫下界区块，统计下界砖/刷怪笼数 + 每个笼子的 `SpawnData.entity.id`）。
  种子 1234567、区域 400 区块（X/Z[-10..9]）：下界砖 **5181**、刷怪笼 **2**（blaze 2 / 其它 0）。
  定位到的小区域 X[0..5] Z[-8..-3]（**36 区块**）就含一座要塞：砖 **3217**、刷怪笼 **2**
  （@34,63,-86 与 @58,63,-73，都是 `minecraft:blaze`）⇒ 用户"没找到"是因为要塞稀疏
  （原版间距 27 区块，约 1/729 区块）。
  **用例 `fortresspawner` 6 项**：A1 要塞存在 / A2 刷怪笼 ≥1 / A3 每个笼子 BE 都是 blaze /
  A4 笼子在砖房内（5×5×5 内 ≥8 块砖）/ **B1 红测** `-Dcharun.legacyNoSpawner=true`（复现 #31 修复前的
  "守卫导致永久跳过"）⇒ 要塞仍在（砖 3316）但刷怪笼 **0**。
  ★ 这条用例的价值是**回归守卫**：#31 那类"房间有、笼子没有"是静默失效，只有用例能盯住。

132. **#21「重进服务器区块透明」/ #40「火把只亮一格」本轮排查结论（未定位，需实机）**。
  逐项核对过并排除：
  - 区块包 x/z 用 `writeInt`（本项目/该版本格式）、heightmaps = `VarInt 计数 + (VarInt type, VarInt len, longs)`、
    段数据 = `short nonAir + byte bits + [调色板] + 裸 longs`（`bits=15` 时**无调色板**、
    且 1.21.11 的 `writeLongArray` **无长度前缀**）—— 全部与 `javap` 一致；
  - `Chunk.write` 写满 `sectionCount`(24) 段，段序自下而上；`nonAirCount` 由 `Section.setBlock` 维护，
    磁盘反序列化走 `chunk.setBlock`（不会漏计）；
  - 光照：0x2F 负载用独立解码器逐方块比对 **98304 格 0 差异**（`lightpacket`），掩码位 = section+1；
  - 区块发送：`loadedChunks` 只在**真正 send 之后**标记、生成失败会重新入队、`viewOffsets` 覆盖 (2r+1)²-1、
    中心区块同步发送（`chunksend` 用例）；
  - 0x0B/0x0C chunk_batch_finished/start id 与真值一致（11/12）。
  ⇒ 服务端链路已无"整块空"的可疑点，**下一步必须靠实机截图/日志**（客户端版本、是否只某方向、
  是否只某些 section）。

133. **性能基线复测 + 一次"无统计显著收益"的微优化（#12 方法论实例）**。
  **基线**：`HotspotBench 8 8`（种子 1234567，8 秒/轮）多次实测 **26.4~26.8 ms/区块**（中位 **26.6**）——
  与记忆里的 26.41 一致。★ 首次跑出 34.93 是**冷启动离群值**，必须丢弃。
  **JFR 自耗分布**（`jdk.ExecutionSample`，1896 样本，`jfr print` 按栈顶帧聚合）：
  | 占比 | 帧 |
  |---|---|
  | **20.7%** | `ImprovedNoise.sampleAndLerp` |
  | **10.2%** | `Climate$RTree$SubTree.search`（群系 RTree） |
  | 8.9% | `ImprovedNoise.noise` |
  | 5.9% | `NoiseBasedAquifer.computeSubstance` |
  | 5.4% | `NoiseChunk.fillAllDirectly` |
  | 3.5% | `NoiseInterpolator.compute` |
  | 3.4% | `BiomeManager.getBiome`（8 角模糊查询，**与原版 `dxq` 一致**，不是 bug） |
  | 3.1% | `Chunk.computeHeightmaps` |
  | 2.3% | `TwoArgumentSimpleFunction.compute` |
  **本轮改动**：`Chunk.computeHeightmaps` 的 WORLD_SURFACE 判定由
  `getName(s).equals("water")||lava||bubble_column`（每列 1~3 次字符串比较）改为
  `BlockStateHelper.isFluidLike(stateId)` 预计算表。
  **A/B 结果（单变量交替 3 次）**：新 **26.60 / 26.38 / 27.80**（中位 26.60）vs 旧 **26.76 / 26.96 / 25.54**
  （中位 26.76）⇒ 差 **0.16 ms ≈ 0.6%**，**落在噪声内（±1.5 ms），无统计显著收益**。
  ⇒ 结论：这条微优化**不改性能**（保留仅因为少做字符串比较、且已加等价性断言 `chunkpacket` F1），
  **不要再从这类"省几次字符串比较"的地方找收益**。
  **真正的瓶颈**：每区块 **98304 次密度函数求值**（4×8×4 单元 × 768 单元，与原版
  `NoiseInterpolator` 的 128/单元完全一致）⇒ 与原版**同量**，差距在**单次求值成本**
  （`DensityFunction.compute` 虚调用 + `FunctionContext` 接口取值）。要再上一个台阶需要
  **把密度树拍平成"操作码 + double 栈"的解释器**（或代码生成），属多轮改造。

  **追加验证（同一批次的第二条微优化，已回退）**：假设"`TwoArgumentSimpleFunction.fillArray` 每次
  `new double[array.length]` 的临时数组是热点" ⇒ 改成 thread-local `SCRATCH` 缓冲复用（加
  `-Dcharun.legacyFillAlloc` 回退开关）。**A/B 交替 3 轮：复用 26.5 / 26.7 / 26.3，分配 26.6 / 26.4 / 26.7
  ⇒ 差 < 0.3%，噪声内**。原因同 #12 的 `Integer` 装箱：临时数组**从不逃逸**，JIT 标量替换直接消掉分配。
  ⇒ **已回退为原始 `new double[]`**（少一个 thread-local 状态，避免并发/嵌套调用时互相污染）。
  ★★ 方法论：`fillArray` 的临时数组分配 = **第三条"看起来必然有收益、实测为零"的微优化**（前两条：
  `Integer` 装箱、`List`→数组）。**"热路径上有分配"不等于"分配有成本"，先做 A/B 再动手。**

134. **`simple_block` 的"可存活"判定用"任意固体顶面"近似，比原版 `canSurvive` 宽 ⇒ 沙滩上也长草**
    （`beach` 群系 `short_grass` 真值 **0** 株 / 我方 **26** 株）。
    **根因（字节码）**：原版 `SimpleBlockFeature` 落块前调 `state.canSurvive(level,pos)`；
    `short_grass`/`fern`/`tall_grass`/花/树苗全是 `VegetationBlock`（`ejg`）家族，其 `mayPlaceOn`（`ejg.b`）=
    `soil.is(bdp.ae /* #dirt */) || soil.is(dzs.cZ /* farmland */)` ⇒ **下方 ∈ `#dirt` ∪ {farmland}**。
    项目原来用 `BlockPredicates.hasSolidTop`（`isSolidOpaque`）⇒ 沙/石/砂砾上都放行。
    **修法**：新增 `BlockPredicates.hasDirtSoil` + `needsDirtSoil`（只登记 VegetationBlock 家族，
    **不碰**蘑菇/仙人掌/枯木/甘蔗/下界根须——它们各有自己的 `canSurvive`），`simpleBlock` 优先走这条。
    红测 `-Dcharun.legacySoilSupport=true`。
    **实测（324 区块，seed 1234567）**：`beach` **26 → 0**、`short_grass` 693→663（145.3%→**139.0%**）、
    `dandelion` 15→14、`poppy` 21→21、`fern`/`large_fern`/`tall_grass` 不变；空气 IoU 98.06% 不变。
    用例 `vegsoil`（22 项，红测 **9 FAIL**，与 9 个判别项一一对应）。
    **★ 未解决（转入下一条）**：`short_grass` 仍 139%，其中 `forest` 群系 **167.9%**（+114）、
    `lush_caves` **244%**（+52）、`taiga` 107.7%。成功率实测 `patch_grass_forest` 17.4% vs
    真值反推 **9.7%**，且成功点里 40% 落在 `dy≠0`（`dy=0` 只占 60%）⇒ 下一步查
    "origin y（`heightmap`）与 `random_patch` 散布"的交互，以及"我们的橡树少 21% ⇒ 少覆盖草"的连带效应。

135. **`vegetation_patch` 的 `depth` 整片只采一次（应**每列**采一次）⇒ 该区块后续特征随机流整体错位**。
    **取证（`ezm` 字节码）**：原版把工作分两趟 ——
    第 1 趟（列循环）里 `depth = config.f.sample(random)` + `extraBottomBlockChance` 再掷一次，
    紧接 `placeGround`；第 2 趟遍历 `Set<BlockPos>` 按 `vegetationChance` 放植被。
    ⇒ **N 列就消耗 N 次 depth 采样**。项目旧实现整片只采 1 次 ⇒ 每片少 N-1 次抽取。
    ★ 对 `depth` 是**常量**的 `moss_patch`/clay pool **不影响随机流**（常量 provider 不抽），
    只影响 `moss_patch_ceiling`（`uniform(1,2)`）及其后所有特征 —— 实测正是天花板苔藓
    从未出现"苔藓叠苔藓"（真值 45 块 / 我方 0 块）。
    **修法**：provider 在循环外解析、`sample()` 放进列循环；红测 `-Dcharun.legacyVpDepth=true`。
    **实测（324 区块）**：`depth` 直方图 {1,2,3} 全部出现（旧：只有 1 与 3）；
    苔藓叠苔藓 **0 → 67**（真值 45，形态对上）。
    ★★★ **但总量指标变差了**：`moss_block` 474→549（157.5%→**182.4%**）、
    `cave_vines` 25→46（312%→**575%**）。原因是"深度 2/3 现在真的生效"⇒ 同一片 patch 产出更多方块，
    而**片数本身已经偏多**（`vegetation_patch` 实测调用 17 次，按真值反推约 4~5 次）。
    ⇒ 本条只修"每列采样"这一层，**片数偏多另立**（下一个嫌疑点：`lush_caves` 的 3D 群系体积
    / `environment_scan` 的通过率）。保留本修正是因为它是字节码事实，不能为了指标好看退回错的行为。
    用例 `vpdepth`（5 项；红测 **1 FAIL**，正是 `uniform(1,2)` 那条判别项）。

136. **每个区块跑了「全部群系的所有 placed 特征」，而原版只跑「本区块 3×3 邻域出现过的群系」登记的那些**。
    **取证（`eqg.a(dxn, eqf, dxk)` = ChunkGenerator.applyBiomeDecoration）**：正常路径（字节码 399~713）是
    ① `ChunkPos.rangeClosed(chunkPos, 1)` 取 9 个邻区块，对每个区块
    `for (LevelChunkSection sec : chunk.getSections()) sec.getBiomes().getAll(set::add)`
    —— **枚举所有 section 调色板里出现过的群系**（不是点采样！）；
    ② 每个群系取 `BiomeGenerationSettings.features[step]`，经 `FeatureSorter.StepFeatureData.indexMapping`
    映射成**全局下标**塞进 `IntArraySet`；③ `Arrays.sort` 后按下标升序逐个 `setFeatureSeed(seed,index,step)` + place。
    ⇒ 没被邻域群系登记的特征**根本不跑**（连 RNG 都不抽）。
    项目旧实现跑全量，靠末尾 `biome` 修饰器逐个拒绝 ⇒ 3D 群系（`lush_caves`/`dripstone_caves`/`deep_dark`）
    的特征在"邻域根本没有该群系"的区块里也跑。
    **修法**：`FeatureDecoration.collectNearBiomes` 枚举 3×3 邻域所有 section 的群系 → 并集每 step 的特征名
    → 按全局下标升序执行；红测 `-Dcharun.globalFeatures=true`。
    ★★★ **第一次实现用了"minY 角落点采样"**：地表群系（taiga/forest）在 y=-64 根本不存在
    ⇒ `spruce_log` 102.7%→**81.4%**、`spruce_leaves` 104.7%→82.9%、`tall_grass`→**0**、`moss_block`→**0**。
    **判据：点采样 vs 枚举调色板，是这类"群系集合"实现的头号坑。**
    **实测（324 区块）**：植被各指标**逐项不变**（`short_grass` 663 / `moss_block` 549 / `spruce_log` 9223）
    —— 因为 3×3×24 个 section 的群系并集在本区域几乎覆盖了所有主世界特征。⇒ 本条是**架构对齐 + 少量省工**
    （probe 口径 32.6→31.3 ms/区块，未做正式基准），**不是** moss 过量那一项的答案。
    用例 `biomeselect`（6 项；正测只执行 **11** 个特征，红测 **106** 个 + 3 FAIL）。

137. **两条"负结果"：`lush_caves` 的 3D 群系体积、以及树种的随机选择比例，都与真值一致**
    （把 `moss_block` 182% 与 `oak_log` 79.4% 的嫌疑范围各缩小一层）。
    **① 3D 群系体积**（新工具 `ProbeLushVolume`，4×4×4 单元粒度，解码委托 `ProbeBiome3D.truthBiome`）：
    324 区块 497,664 个单元，**单元不一致 0.040%**；`lush_caves` 真值 **1173** / 我方 **1174（100.1%）**、
    `deep_dark` **3891 / 3891（100.0%）**。
    ⇒ `vegetation_patch` 片数偏多（12 vs 反推约 6.5）**不是**"群系体积大"造成的，
    剩下的嫌疑只有 `environment_scan` 的通过率（2923 候选列 → 1369 通过，47%）。
    **② 树种比例**（新埋点 `TreeFeatureVanilla.TREE_SPECIES`，按 `trunk_provider` 方块名计数）：
    324 区块共 184 棵树 —— `oak/blob` **131**、`birch/blob` **44**、`oak/fancy` **9**、`spruce` 1534。
    forest 的 `trees_birch_and_oak_leaf_litter` 期望概率是 birch **20%**、fancy **8%**、默认 oak **70%**；
    我方实测 birch **23.9%**、fancy **4.9%**、oak **71.2%** —— **都在 n=184 的抽样噪声内（各 <1.5σ）**。
    ⇒ `birch_log` 165% / `oak_log` 79.4% **不是**"选择器概率错"。
    **③ 关键修正（新开关 `-Dcharun.vegYBand=<方块>`）**：`oak_log` 按 y 带拆开后，**地表已对齐** ——
    y=64..79 真值 **652** / 我方 **640（98.2%）**；缺口全在**地下**：真值 y∈[-48,16) 有 **252** 块，
    我方只有 15 块，却把 74 块放到 y∈[16,48)。
    地下 `oak_log` 的唯一来源是**矿道支撑原木**（`MineshaftPieces.Piece.wood()`）⇒ `oak_log 79.4%`
    是**结构**问题（矿道纵向位置/数量），不是树种、不是选择器、也不是地表植被。
    已核对 `StructurePiecesBuilder.move`（`fgg.a(int,int,bgr,int)`）字节码与 `MineshaftPieces.vanillaMove`
    逐行一致；剩余嫌疑是 `getYSpan()` 偏大（span ≥ 116 时 `target ≥ base` 不再抽随机数 ⇒ 恒停在 y≈43..53）。
    ★ 样本仅 3~4 座矿道 ⇒ 下一步必须按"座数 + 每座 span"量，不能用方块数下结论。

138. **矿道（mineshaft）：件数与走廊数严重失衡，支撑原木只有真值的 1/3**（`oak_log 79.4%` 的根因）。
    **背景**：#137 已证明 `oak_log` 的地表部分 98.2% 对齐，缺口全在地下，而地下 `oak_log` 的唯一来源
    就是矿道的支撑原木（`MineshaftPieces.Piece.wood()`）。
    **实测（324 区块，新埋点 `MINE_STATS` / `MINE_ANCHORS` / `PILLAR_STATS`）**：
    - 矿道**座数正常**：`MINE_ANCHORS` 10 个；但 `isStructureChunk` 被调用 **264,060 次 / 324 区块
      = 815 次/区块** —— 登记结构时要扫一个远大于生成区域的面板，所以"10 座 / 324 区块 = 2.8%"
      是**错的口径**；按扫描面板换算约 **0.4%**，与 `frequency: 0.004` 一致。★ 这是本轮差点误判的地方。
    - **每座矿道的件数 130~194**（原版约 **44**），但支撑柱调用只有 **19 次/座**（192/10）。
    - 支撑柱结局：**向下立柱 55 次（原木 93 根）**、**向上挂栏栅 137 次（铁链 691 根）**、都没成 0。
      即真值 **252 根**地下原木 vs 我方 **93 根**（37%），而铁链大量超量。
    - 铁链主导说明"走廊下方普遍是空气、上方有天花板"，与"走廊悬在洞穴上方"一致；
      但**原木柱明显不足**。
    ~~**已修（2026-11-11）**~~ **【已被 #139 推翻，2026-11-13】本条结论错误，代码已撤除。**
    原版 `Crossing` 四角**确实不放**原木柱 —— 判据 `getBlock(x, maxY+1, z, box)` 越界返回 `CAVE_AIR`
    ⇒ `isAir()` 恒真 ⇒ 恒 `return`。详见 #139。以下保留原始推理过程作为"误判样本"。
    字节码 `fhs$b`（Crossing）私有方法 `a(dxn,ffg,x,y,z,height)`：
    `if (this.a(level, x, height+1, z, box).isAir()) return;` 然后
    `generateBox(level, box, x, y, z, x, height, z, cfg.d() /*oak_log*/, CAVE_AIR, false)`；
    `postProcess` 调用 **4 次**，坐标是 (minX+1,minY,minZ+1,maxY) / (minX+1,minY,maxZ-1,maxY) /
    (maxX-1,minY,minZ+1,maxY) / (maxX-1,minY,maxZ-1,maxY) ⇒ 四角各一整列 `oak_log`。
    ★ 2026-10-27 那次"原版只挖空气、不放任何方块"是**误判**（当时旧实现用的是 `planks`，
    所以看到"木板偏多"就把整段删了）。删掉后地下 `oak_log` 只剩走廊那点立柱。
    **实测**：地下 `oak_log` **93 → 796**（真值 291），全局 79.4% → **152.3%**；
    y 带 -16..-1 从 6 → 323、32..47 从 38 → 353。红测 `-Dcharun.noCrossPillar=true`。
    **★ 现在反而偏多**：`oak_log` 152% 是**既有的"每座件数 130~194 vs 原版 44"**（3.6×）放大出来的
    —— 走廊/交叉各多 3.6 倍，柱子自然多 3.6 倍。**下一个修点 = 件数**（`addChildren` 四个分支
    与 `generateAndAddPiece` 的 depth 传递，按 `fhs$a/$b/$d/$e` 字节码逐条核对）。

139. **矿道：`findGenerationPoint` 开头那次被丢弃的 `nextDouble()` 漏了 ⇒ 整棵树与 `move` 随机流错位**
    （`oak_log` 79.4% → **97.6%** 的根因；同时推翻 #138）。
    **取证（`fht.a(ffo$a)` = `MineshaftStructure.findGenerationPoint`）**：**第一条指令**就是
    ```
      0: aload_1; invokevirtual ffo$a.f()   // ctx.random()
      4: invokevirtual evp.j()              // nextDouble()
      7: pop2                               // 丢弃，但消耗 2 次 LCG 抽取
    ```
    ⇒ 房间、分件树、`StructurePiecesBuilder.move` 全部在这 2 次抽取**之后**才跑。
    项目旧实现（以及我上一轮写的 jar harness）都漏了这一步。
    **症状（不需要真值就能看出来）**：同一锚点 `(-6,-9)` seed=1234567 ——
    我方包围盒 `Y[24..46]`、133 件；原版 harness 补上 preamble 后 `Y[-4..13]`、103 件；
    而真值世界里该结构的木板全在 **y=0..15**。整片区域 `oak_log` 因此偏高约 31 格
    （`-Dcharun.vegYBand=oak_log`：真值 y∈[-16,16) 有 252 块，我方 15 块却把 74 块放到 y∈[16,48)）。
    **修法**：`ProceduralStructureStart.mineshaft` 在生成分件前 `rng.nextDouble()`；
    红测 `-Dcharun.noMinePreamble=true`。
    **实测（324 区块）**：
    - 逐区块矿道存在性：**只我方有 43 → 8**、**只真值有 20 → 1**、双方都有 58 → **77**；
    - 地下 `oak_log` 段长直方图逐项吻合（1:13/13、2:7/9、3:19/21、4:8/8、5:7/7、6:11/11、7:5/3、8:3/3），
      总块数 **272 / 真值 276（98.6%）**；
    - 全局 `oak_log` 943/920 = **97.6%**（修前 749/943 = 79.4%）。
    ★★★ **同时推翻 #138**：`Crossing` 四角的 `oak_log` 支撑柱**原版一根都不放**。
    判据 `if (getBlock(level, x, height+1, z, box).isAir()) return;` 里的助手
    `ffs.a(dvt,int,int,int,ffg)` 是 `if (!box.isInside(pos)) return Blocks.CAVE_AIR.defaultBlockState();`
    ⇒ `height+1 == maxY+1` **在包围盒外** ⇒ 恒 `CAVE_AIR` ⇒ `isAir()` 恒真 ⇒ 恒 return。
    #138 那版"补四角整列原木"实测把地下 `oak_log` 从 93 推到 811（真值 276），已撤除。
    **剩余（本轮未解决）**：`oak_fence` 740 vs 真值 91（走廊栏杆密度）、`oak_planks` 2483 vs 2839。

140. **`geodeparity` 的"真值 ⊆ 我方"断言是代理指标（已换掉）；"结构/特征顺序"经 A/B 证伪**
    **背景**：#139 把矿道位置修对后，`geodeparity` 出现 **1 FAIL**：`真值方块集应为我方子集（真值独有 == 0，实测 2）`。
    **取证（新埋点：把"真值独有 / 我方独有"的坐标 + 对方在该处的方块名打出来）**：
    - 真值独有 2 块：`(17,14,15)` 我方 `oak_planks`、`(17,14,16)` 我方 `cave_air` —— **矿道走廊穿过晶洞**；
    - 把顺序切成"结构先、特征后"（`-Dcharun.structFirst=true`）后，我方**多出 8 块**晶洞方块，
      而真值在这 8 个位置全是 `cave_air`（矿道挖的空气）⇒ **真值里是结构盖过晶洞**。
    - 那 2 块在**两种顺序下都存在** ⇒ 与顺序无关，是矿道在晶洞附近的局部形状差异。
    ⇒ **顺序保持"特征先、结构后"**（与真值一致），并保留 `-Dcharun.structFirst` 作对照
      （实测 IoU 0.997 → 0.984，更差）。
    **断言改法**：`truthOnly == 0` 只是"矿井规模不足"的代理指标，不是晶洞性质；
    换成**直接度量差异率**：`(真值独有 + 我方独有) / 真值规模 ≤ 0.5%`（实测 **0.319%**），
    并把两侧明细打在 note 里。IoU 断言（≥0.90，实测 **0.997**）保持不变。

141. **矿道走廊：`x=0/x=2` 两侧**无条件**写 `oak_fence` ⇒ `oak_fence` 740 / 真值 91（8×）**。
    **取证（新指标 `iron_chain`）**：真值 `iron_chain` **45** / 我方 **35**（接近）⇒
    "向上挂栏栅"这条路径（`fillPillarDownOrChainUp` 的 up 分支：`fence` 在 `y+1`、铁链在其上）
    **数量本来是对的**；多出来的栅栏全部来自 `placeSupport` 里那句无条件的
    `for (p : {worldPos(0,0,z), worldPos(2,0,z)}) setBlock(p, oak_fence)`。
    ★ 另外核对：原版 `fhs$a` 里 `fht$a.e()`（栅栏 state）**只出现两次** —— 一次在
    `placeSupport`（`a(dxn,ffg,int,int,int,int,int,bgr)`，**全类无调用点 = 死代码**），
    一次在 `fillPillarDownOrChainUp` 的 up 分支。⇒ 走廊本身**不写**两侧栅栏。
    **修法**：把两侧栅栏放到 `-Dcharun.legacyRailings` 后面（默认关）。
    **实测（324 区块）**：`oak_fence` **740 → 22**（真值 91，绝对误差 649 → **69**）、
    `iron_chain` 35 → 49（真值 45）、`oak_planks` 2485 → 2483（真值 2839）。
    **剩余**：还差 69 根 —— 真值 91 栅栏 / 45 铁链（≈2:1），我方 22 栅栏 / 49 铁链（≈0.45:1）
    ⇒ 原版还有一条"**只放栅栏、不放铁链**"的分支（`fillPillarDownOrChainUp` 的第三个出口，字节码 300+），
    下一轮按 `fhs$a` 300~380 逐条核对。

144. **矿道铁轨：概率恒 0.7，原版是 `isSolid(1,0,z) ? 0.7 : 0.9`**（`rail` 97.8%）。
    **取证（CFR 反编译 `fhs$a`，第 225~234 行）**：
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
    ★ 关键：这条路径的方块是**硬编码的 `dzs.dn` = `RAIL`**（不是 `fht$a.e()` 栅栏），
    所以之前"grep 栅栏访问器"完全看不到它 —— 一度误以为走廊不铺铁轨。
    项目旧实现恒用 `0.7f` ⇒ 铁轨偏少。
    **判据方向**：`isSolid` 的语义经 A/B 确定为"**该格是实心**"（实心→0.7、空气→0.9）。
    反过来写（空气→0.9）实测 `rail` **357/268 = 133%**，这样写 **262/268 = 97.8%**。
    **实测（324 区块）**：`rail` 真值 268 / 我方 **262（97.8%）**。
    **仍存疑**：原版把铁轨 shape **硬编码 `NORTH_SOUTH`**，而走廊盒子确实会按朝向旋转
    （`fhs$a.a(fft,bgr,int,int,int,iz)` 有 4 个 switch 分支）——这是原版自身的行为，暂按原样保留。

145. **诊断缺陷：`OP_CALLS` 漏斗被**嵌套特征**污染，同名条目混了不同层的数据**（已修）。
    **现象**：`patch_grass_forest` 同时出现 `#1:InSquare 122` 和 `#1:<feature> 917` ——
    一个"第 1 步"不可能既放行 122 又执行 917 次。
    **根因**：`OP_CALLS` 的键是 `ctx.topPlaced + "#" + i + ":" + 修饰器名`，而
    `vegetation_patch` / `random_patch` / `random_selector` 调 `executePlacedRef` 时会
    **改写 `ctx.topPlaced` 成内层特征名**、`i` 又从 0 开始 ⇒ 内层 `simple_block` 的 917 次
    被记到父特征名下。
    **修法**：加 `ThreadLocal` 嵌套深度，只在**顶层（深度 0）**记账。
    **修后（干净漏斗）**：
    ```
    patch_grass_forest#0:Count      61 → #1:InSquare 122 → #2:Heightmap 122 → #3:Biome 122
    ```
    ★ 这是 A5「度量自身的缺陷伪装成可信根因」的**第三次**（前两次：#45 静态字段缓存、#121 逐区块即时计数）。
    **判据：漏斗里出现"后一步的计数大于前一步"或"同一 index 出现两个不同的修饰器名"，
    先怀疑嵌套污染，不要怀疑被测代码。**

146. **`moss_block` 182% 的真因是**每片体积**偏大，不是片数**（推翻"片数偏多 2 倍"的旧推断）。
    **做法（新探针 `ProbeMossClusters`）**：把 `moss_block` 按**六连通**聚成片，直接数片数与体积。
    **实测（324 区块，y∈[-64,64)）**：
    | | 块数 | 片数 | 平均片体积 | 最大片 |
    |---|---|---|---|---|
    | 真值 | 301 | **72** | **4.2** | **108** |
    | 我方 | 491 | **83（+15%）** | **5.9（+40%）** | **169（+56%）** |
    体积直方图：真值 `1=45 2=7 3=3 4=6 6=1 8=1 9=3 11=3 13=1 14=1 108=1`；
    我方 `1=41 2=11 3=5 4=7 5=3 6=2 8=4 9=3 14=1 15=1 20=1 21=1 30=2 169=1`。
    ★★ **这里必须修正一个措辞**：83/72 是**最终方块被"覆盖切割"后的连通碎片数**，**不是 patch 数**
    （我们实测 `vegetation_patch` 只调用了 **17** 次，真值也不会是 72 次）。所以只能说
    "**我方苔藓在略多、但明显更大的连通块里**"，不能说"片数只多 15%"。
    能确定的结论是：**主要差异在"每块体积 +40%"**，而不是"块数"。
    ★ 旧结论"片数偏多 2 倍"是用总量÷单片体积反推的，反推假设了单片体积相同 ⇒ 把体积差算进了片数。
    **超额 190 块的拆分**：约 **46 块**来自多出的 11 片（11×4.2），约 **122 块**来自每片体积 +1.7
    （72×1.7），剩下是最大的那片（169 vs 108，+61）。
    **下一步方向**：查 `vegetation_patch` 的 `depth` / `xz_radius` 采样（`depth` 直方图
    {1:725, 2:366, 3:278}，2 层及以上占 47%，而"苔藓叠苔藓"真值 45 / 我方 67 = 1.5×
    ⇒ 天花板 patch 的 `uniform(1,2)` 分布可能被采得过多次）。
    ★ 教训：**"片数"这种量必须直接数，不能从总量反推** —— 反推会把另一个维度的误差算进来。

    **六处机制已用 CFR 逐条核对（全部与反编译源码一致，所以别再往这些地方找）**：
    | 项 | 原版 | 我方 |
    |---|---|---|
    | `xz_radius` 采样次数 | **2 次**（rx、rz 各一次） | ✅ 2 次 |
    | `extra_edge_column_chance == 0` | **短路，不抽 RNG** | ✅ 短路 |
    | `depth` 采样 | **每列一次**（+`extra_bottom` 再掷一次） | ✅（#135 已修） |
    | 同方块判定 | 比 **Block**（非 state），命中 `continue` **且不下移** | ✅ |
    | 两段扫描 | `isAir` 朝 surface 走 / 反向退回 | ✅ `airAt` = 名字含 "air" |
    | `depth: 1` 是**裸整数** | 常量 provider | ✅ `parseIntProvider` 支持裸数字 |
    ⇒ 剩下的 1.8× 只能出在**输入侧**（多少个候选位置/多少次 patch 被接受），
    这需要在**原版**里插桩才能测，不是读代码能解决的。

148. **`short_grass` 超量按来源拆开：`lush_caves_vegetation` 占 **152/674（23%）**
    —— 与 `moss_block` 182% 同源，不是 `patch_grass*` 的位置问题**。
    **新诊断 `-Dcharun.vegChunkAt=cx,cz`**：在 `simple_block` 的写入点打印
    `[sb] <方块> @(x,y,z) by <顶层 placed 特征>` ⇒ 直接回答"这个方块是谁放的"。
    **实测（324 区块，我方 674 块 ≈ 全部 663）**：
    | 来源 | 我方 `short_grass` |
    |---|---|
    | `patch_grass_forest` | 298 |
    | `patch_grass_taiga_2` | 222 |
    | **`lush_caves_vegetation`** | **152** |
    | `patch_grass_badlands` | 2 |
    **关键证据**：chunk `(-2,-15)` 我方 44 块草 / 真值 0 —— 其中 **43 块来自 `lush_caves_vegetation`**
    （该区块是针叶林，`patch_grass_taiga_2` 只放了 2 块）。⇒ 逐区块的大偏差有一部分根本不是
    "`patch_grass` 位置错位"，而是**繁茂洞穴的苔藓植被**（`moss_vegetation` 的加权表里有 `short_grass`）。
    **修正上一轮（#147）的结论**：`short_grass` 139% 是**两个独立问题叠加**：
    ① 繁茂洞穴簇（`moss_block` 182% / `cave_vines` / `short_grass` 152 块）—— 同一个根因；
    ② `patch_grass_forest` / `patch_grass_taiga_2` 的位置错位（只我方 55 / 只真值 43 区块）。
    **工具注意**：`-Dcharun.vegChunkAt=ALL` 会打印每一次放置，实测跑 18 分钟仍未完成（已中止）；
    排查时**必须指定单个区块**。

149. **【阻塞进服】`initialize_border` 的 `lerpTime` 是 **VarLong**，我们写成了定长 long ⇒ 客户端断线**
    **症状**：客户端 `disconnect-*.txt`：`Packet play/clientbound/minecraft:initialize_border (aep)
    was larger than I expected, found 10 bytes extra` —— 进不去服务器。
    **取证（新 harness `tmp-truth/harness/VanillaBorderDecode` + `VanillaBorderFields`）**：
    用**原版 `aep`** 解码我们写出的 46 字节包体 ⇒ 剩余 **10 字节**（与客户端报错一致）；
    再逐字段探测原版读取宽度：
    ```
    readDouble 返回 double：4 次后 pos=32
    m() 返回 long：调用后 pos=**33**   ← 只吃 1 字节 ⇒ 是 readVarLong，不是 readLong
    l() 返回 int：3 次后 pos=36
    ```
    ⇒ 原版布局 = 4×double(32) + **VarLong** lerpTime + 3×VarInt。
    `lerpTime=0` 时 **39 字节**；我们写定长 long（8 字节）⇒ 46 字节 ⇒ 多 10 字节（客户端读到 36 就停）。
    **修法**：`PacketBuffer` 补 `writeVarLong/readVarLong`；
    `writeInitializeBorder` 与 `sendBorderLerpSize`（`set_border_lerp_size` 的 lerpTime 同样是 VarLong）
    改用 VarLong。用例 `border` 的断言 46 → **39**，并按 VarLong 解码。
    **验证**：harness 复算「39 字节 → 原版解码剩余 **0** 字节」；`border` 用例 35 项全过。
    ★★★ **教训**：**"字段是 long" ≠ "编码是定长 long"**。反编译只能看到 `$$0.m()` 返回 `long`，
    看不出它是 VarLong；必须**用原版解码器实测 pos 增量**。
    ★ 附带教训：`TestWorldBorder` 原来"自己写、自己读"断言 46 字节 —— **自洽不等于正确**。
    
152. **【崩溃】末地水晶 `set_entity_data` 类型错（进下界/末地必断线）**
    客户端：`Invalid entity data item type for field 9 on entity cyb['末地水晶']:
    old=true(class Boolean), new=1.0(class Float)`。
    **根因**：原版 `EndCrystal` 继承 `Entity`（索引 8 = beam_target，**9 = show_bottom, BOOLEAN**），
    而本项目 `EndCrystalEntity extends LivingEntity` ⇒ 落进"给 LivingEntity 写 `index 9 = float(health)`"
    的分支。两处（`broadcastMetadata` / `sendSpawn`）都要单独分支。
    **修法**：新增 `writeEndCrystalMetadata`（索引 9 + 类型 8 + boolean），两处前置分支。

153. **成就"放一个侦测器解锁一堆"：`placed_block` 判据的方块条件从未解析**
    `AdvancementManager.onBlockPlace` 用 `Ctx.none()` 触发 `placed_block`，而 15 条该判据
    全部指定了具体方块（`pitcher_crop`/`wheat`/`melon_stem`/`creaking_heart`…）⇒ 放任何方块都满足。
    **修法**：`AdvancementCriterion` 增加 `blocks` 条件（解析 `conditions.block` 与
    `conditions.location[].block` / `.predicate.block.blocks`，支持 `#tag`），
    `Ctx` 增加 `block` 字段，触发时传方块名。
    ★ 上一轮只把空谓词改成 `false` 不够 —— 真正误发的是**条件根本没解析**这一类。

154. **【全局卡顿/延迟】`flushAllConnections()` 在生产代码里从未被调用**
    `sendPacket` 在 tick 线程上只 `write()` 入队（#4 的批量优化），靠 tick 末尾统一 flush，
    但**没有任何生产调用点**（只有 `TestFlushBatching` 调）⇒ 实体移动/方块更新/音效/区块数据
    全滞留在 Netty 出站缓冲，等下一次 IO 线程路径的包顺带 flush。
    实机表现：**所有交互都有延迟、生物移动一卡一卡、区块不跟着玩家加载**。
    **修法**：`Main.worldTask` 的 `finally` 里调用一次 `flushAllConnections()`。

155. **【村庄箱子没有战利品】结构箱子的 `LootTable` 被丢弃**
    模板里 62 个容器带 `LootTable`、战利品表本身也能产出（每表 2~5 格，`ProbeLootChests` 实测）。
    但 `ContainerStore` 两条载入路径只读 `Items`；而 `NetworkHandler` 开箱时那段"生成战利品"
    把结果写进**局部数组**后立刻被 `chestData` 覆盖（丢弃），还顺手把 BE 的 `LootTable` 删掉
    ⇒ 空箱且永远补不回来。
    **修法**：`ContainerStore.lootFromBE` 在**容器数据首次载入**时按 `LootTable` + `LootTableSeed`
    生成（漏斗/比较器/开箱共用一条路径）；删除 `NetworkHandler` 里那段被丢弃的生成代码。
    新增探针 `ProbeLootChests`（模板容器 + 战利品表产出）。

156. **种子可以种在任何方块上**：`wheat_seeds` 经 `getDefaultStateForItem` 映射成 `wheat` 后
    直接 `setBlock`，**完全不检查下方**。
    **修法**：放置前加 `cropSoilOk`（原版 `canSurvive`）：作物只认 `farmland`、下界疣认
    `soul_sand/soul_soil`、仙人掌认 `sand/red_sand`、甜浆果/竹子认 `#dirt` 家族。

157. **开箱子没声音**：`block_event`(action=1) 只负责箱盖动画，**不带声音**；
    原版在 `startOpen/stopOpen` 里另行 `playSound`。
    **修法**：`sendChestBlockEvent` 里按容器类型补 `block.chest/barrel/shulker_box/ender_chest.open|close`。

158. **无法敲钟**：`handleBlockInteraction` 里**没有 `bell` 分支**。
    **修法**：`ringBell` —— 已在响则忽略、置 `powered=true` 并广播、播 `block.bell.use`（音量 2.0）、
    50 tick 后复位（`ServerScheduler.runTaskLater`）。

159. **生物 AI：无目标转圈 / 攻击转圈 / 不寻路 / 不逃跑**（本轮已实现 A* 寻路，待实机验证）
    根因：旧实现只有"朝目标直线冲 + 撞墙就跳"（逃跑/游荡连跳都没有），只要目标与生物之间
    有任何遮挡，生物就一边对着目标一边撞墙 ⇒ 客户端看到的就是转圈。
    **修法**：`MobEntity` 内置 A*（4 邻接 + 台阶/下落，700 节点上限），接入
    追击玩家 / 生物互敌 / 低血逃跑 / 村民恐慌 / 随机游荡五条路径；游荡改为"选可达点再走过去"。
    用例 `mobnav`：带缺口的墙能绕过去（横向偏离 2.98 格）、完全封死会放弃且零漂移。

## 第二轮（45 条）

1. ~~合成栏合成物品有延迟，服务器停顿一下才能检测（不是网络问题）~~
2. ~~进度系统完全不是原版~~（#2 已完成 JSON 加载 1584 条 / requirements 语义 / 标签展开 / 广播；#96 又补 location 触发 + 经验奖励）
3. ~~玩家获得成就不会全服广播~~
4. ~~玩家帧率忽高忽低（不是设备性能问题）~~
5. **树木等地表装饰物完全不像原版，能不能直接用原版模板？包括但不限于岩浆池** —— **#97 已把 step 9 切到 JSON 特征管线**（`spruce_log` 156%→94%、`short_grass` 1381%→59%，总绝对误差 -40%）；剩余：`spruce_leaves` 114%、`glow_lichen` 191%、`fern` 35%、**岩浆池（`lake`）未核**（`large_fern` 已由 #98 从 178% 压到 61%）
6. **睡觉机制完全不像原版；改成完全符合原版并适配多人游戏** —— **#100 修了两处**（跳夜门槛 60→**100**；去掉非原版的"每 100 tick 复查怪物"）。`sleep` 用例 26 项覆盖：入夜门/怪物门/重生点/pose/床 occupied/全员入睡/跳夜/受伤起床/床被破坏/下界爆炸。❌ 未做：`playersSleepingPercentage` 游戏规则（固定 100%）、幻翼（`ticksSinceRest` 有计数但未接生成）、`block.minecraft.bed.no_sleep`/`not_safe` 的原文案（现为中文硬编码）
7. ~~挖掉占位多格的方块只挖掉一格（如床、门等）~~
8. **全服都有延迟，体现在不同方面（可与 #1 联系起来）**
9. ~~玩家放置方块应默认覆盖草，但现在放的是完整方块，只能放在草旁边~~
10. ~~服务器内 UI 全是英文，全部改成中文~~
11. ~~熔炉烧炼时间过长，进度箭头无规律前进~~
12. ~~从容器 shift 拿出物品会出现两个；关闭 UI 后正常。把盔甲放进装备栏也有同样问题~~
13. ~~玩家无法通过手持盔甲右键穿上~~
14. ~~玩家不掉饱食度~~
15. ~~村庄等结构生成还是在同一平面，有的嵌地、有的浮空~~
16. **中立生物被激怒后无法攻击玩家**
17. ~~结构中非完整方块浮空~~
18. **自然生成的连续性方块（栅栏、石墙等）不能自动连接或自动选择朝向**
19. ~~下界门检测/激活逻辑不对~~
20. ~~玩家重进游戏会在「加载地形」页面停留很久，但终端显示所有区块已加载完~~
21. **重进服务器区块透明（见截图 1）**
22. ~~进入下界传送门消失~~
23. ~~服务器不会随玩家移动动态加载区块，只有 tp 才能动态加载~~
24. ~~玩家以旁观模式重进游戏无法穿过方块~~
25. ~~恶魂生成在地里而不是岩浆池上方~~
26. ~~**下界地形出现笔直的 45° 斜面**~~
27. ~~下界要塞和类似结构总是朝同一方向、互不连接；且所有结构都没有刷怪笼房间和宝藏~~
28. ~~宝藏物品现在是规则地从头摆放，原版是随机摆放~~
29. ~~没有 place 命令，无法手动生成结构~~
30. ~~猪灵堡垒遗迹不生成（locate 可定位但不生成）~~
31. ~~下界顶部没有封口的基岩层~~
32. ~~部分红石方块和功能方块摆放无朝向~~
33. ~~红石旁路供电特性部分可用但发出的信号会消失，被激活的方块仍处于激活状态~~
34. ~~从别的世界回到主世界默认传送到洞穴，应该传到地表~~
35. ~~床无法设置重生点~~
36. ~~玩家 tp 后有时会假死（遗留 bug）~~
37. ~~主世界要塞不生成（locate 可定位但不生成）~~
38. ~~废弃矿井有和 #31 同样的问题~~
39. ~~诸多结构可以通过 locate 定位但实际不生成~~
40. ~~末影龙未击杀时没有阴影效果（或重进后没有效果）~~
41. ~~无法复活末影龙~~
42. ~~击杀末影龙没有原版特效，且无经验~~
43. ~~末地城生成完全错位（见截图 3：分件错位、塔身与「手臂」互不相连）~~
44. **玩家莫名崩溃（见客户端日志 disconnect-2026-10-07_21.44.35-client.txt）**
45. **末地船生成鞘翅和战利品（因崩溃未验证，请在代码中验证）**
