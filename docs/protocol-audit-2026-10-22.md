# 全量协议层审查报告（2026-10-22）

> 方法：不靠记忆、不靠猜测，全部以 `tmp-truth` 反编译产物为唯一依据。
> 核心手法见文末「可复用手法」。

## 一、包 id 全面核对（结论：**零错误**）

### 1.1 服务端 play 包：31 个分支全部正确

`handlePlay` 里 31 个 `id == 0x??` 分支，逐一按协议注册顺序定名后与项目注释比对：

| id | 原版包名 | 项目注释 | 结论 |
|---|---|---|---|
| 0x00 | accept_teleportation | — | ✓ |
| 0x04 | change_game_mode | change_game_mode | ✓ |
| 0x06 | chat_command | Chat Command | ✓ |
| 0x08 | chat | — | ✓ |
| 0x0A | chunk_batch_received | — | ✓ |
| 0x0B | client_command | Client Command | ✓ |
| 0x0E | command_suggestion | tab_complete | ✓ |
| 0x10 | container_button_click | 同名 | ✓ |
| 0x11 | container_click | 同名 | ✓ |
| 0x12 | container_close | close_window | ✓ |
| 0x19 | **interact** | Interact | ✓（已从错误的 0x3E 改回） |
| 0x1D/1E/1F/0x20 | move_player_pos / _rot / _rot / status_only | 同名 | ✓ |
| 0x21 | move_vehicle | vehicle_move | ✓ |
| 0x26 | place_recipe | 同名 | ✓ |
| 0x28 | player_action | — | ✓ |
| 0x29 | player_command | — | ✓ |
| 0x2A | player_input | #36 player_input | ✓ |
| 0x2F | rename_item | NAME_ITEM | ✓ |
| 0x32 | select_trade | 同名 | ✓ |
| 0x33 | set_beacon | set_beacon_effect | ✓ |
| 0x34 | set_carried_item | held_item_slot | ✓ |
| 0x35 | set_command_block | update_command_block | ✓ |
| 0x37 | set_creative_mode_slot | set_creative_slot | ✓ |
| 0x3B | sign_update | 同名 | ✓ |
| 0x3C | swing | arm_animation | ✓ |
| 0x3F | use_item_on | 同名 | ✓ |
| 0x40 | use_item | 同名 | ✓ |

### 1.2 客户端 play 包：55 种全部正确

逐一核对 `sendPacket(ctx, 0x??)` 的 55 个 id，全部能定名且与用途吻合。
其中 2 个初看"不存在"的实为**配置阶段**包，用法正确：

| id | 阶段 | 原版包名 | 项目用途 |
|---|---|---|---|
| 0x18 | configuration | custom_payload | 下发 `minecraft:brand` |
| 0x2B | configuration | keep_alive | 下发 `writeLong(now)` |

### 1.3 本轮之前修掉的 id 错误

- `interact` 曾被挂在 **0x3E**（该 id 不存在）⇒ 整批生物交互在实机无响应。已改为 0x19。
- `player_abilities` 的注释曾写成"abilities 0x02"（0x02 实为 `animate`），且分支根本不存在。

## 二、未处理的服务端包（66 - 31 = 35 个）及影响评估

### 已在本轮补齐（3 个，影响基础体验）

| id | 包名 | 之前的状态 | 现在 |
|---|---|---|---|
| 0x27 | player_abilities | **未处理**，`flying` 永远 false | 解析 bit1 写入 `flying` |
| 0x23 | pick_item_from_block | **完全不存在**，创造中键毫无反应 | 已实现（创造/旁观） |
| 0x24 | pick_item_from_entity | **完全不存在** | 已实现（刷怪蛋/同名物品） |

### 仍未处理，按影响面排序

**中等影响（建议下一轮）**

| id | 包名 | 缺失后果 |
|---|---|---|
| 0x17 | edit_book | 书与笔无法写字（成书/签名也没有） |
| 0x13 | container_slot_state_changed | 1.21.5+ 新增， bundle 槽状态不同步 |
| 0x22 | paddle_boat | 划船时客户端不停上报，服务端无响应（船仍能动，但服务端状态不更新） |
| 0x2D | recipe_book_change_settings | 配方书"是否显示未解锁"设置不同步 |
| 0x2E | recipe_book_seen_recipe | 配方书"已看过"标记不同步 |
| 0x07 | chat_command_signed | 1.21 聊天签名变体；若客户端启用签名，命令可能收不到 |

**低影响（可暂缓）**

| id | 包名 | 说明 |
|---|---|---|
| 0x05 / 0x09 | chat_ack / chat_session_update | 聊天签名回执，无签名时可忽略 |
| 0x2B | player_loaded | 客户端确认区块加载完，仅影响"等待客户端"优化 |
| 0x0C | client_tick_end | 性能度量用 |
| 0x01 / 0x18 | block_entity_tag_query / entity_tag_query | F3 调试数据查询 |
| 0x02 | bundle_item_selected | bundle 循环选择 |
| 0x03 / 0x1C | change_difficulty / lock_difficulty | 选项界面 |
| 0x23 已补 | — | — |
| 0x1A / 0x38 / 0x39 / 0x3A | jigsaw_generate / set_jigsaw_block / set_structure_block / set_test_block | 仅命令/调试 |
| 0x36 | set_command_minecart | 命令矿车 |
| 0x3D | teleport_to_entity | `/ride` 类命令 |
| 0x3E | test_instance_block_action | 测试框架 |
| 0x16 | debug_subscription_request | 数据监视器 |
| 0x31 | seen_advancements | 进度"已看过"同步 |
| 0x0F / 0x14 / 0x15 / 0x30 / 0x41 / 0x0D / 0x25 / 0x2C | 配置阶段相关 | 登录/配置流程 |

## 三、本轮新增用例

`pickitem` —— **15 项全 PASS**，全部走真实包分发：

- `player_abilities`：flags bit1 判定（含 0xFF 不误判）
- 中键取方块：生存无效（反面）、创造放入手持格、**快捷栏已有则切换而不覆盖**、
  **带属性方块去掉 `[axis=y]` 后缀**
- 中键取生物：放入手持格、手持槽不变；取不存在的实体不抛异常（反面）

## 四、可复用手法（已写入 MEMORY.md）

1. **包 id 权威求法**：`aia`(GameProtocols) 的服务端列表（第 31 行）/ 客户端列表（第 32 行），
   **注册顺序即 id**；用已知锚点自检：
   服务端 `container_close`=18=0x12、`interact`=25=0x19；
   客户端 `open_screen`=57=0x39、`set_entity_link`=98=0x62。
2. **字段名解析**：`ahz` 类里 `ahz.a("name")`(客户端) / `ahz.b("name")`(服务端)；
   `abu` 类是**配置阶段**的包类型（custom_payload / keep_alive 在这里）。
3. **新增协议分支必须用真实包分发做端到端用例**（`handlePlay(ctx=null, pb, id)`），
   反射调私有方法会给"全绿"假象。
