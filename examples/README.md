# CharunCore 示例插件 (Paper API 对标版)

共 6 个完整可编译打包的示例插件，演示 CharunCore 插件系统的完整能力。

| 示例 | 演示内容 |
|---|---|
| `EssentialsGUI` | `getCommand().setExecutor()`、`Inventory` 容器菜单、`ItemMeta`、`PersistentDataContainer`、`Bukkit.getWorld()` |
| `InfoBoard` | `Scoreboard` / `Objective` / `Team`、`PluginRunnable` 定时任务、`Bukkit` 门面 |
| `Guard` | 事件优先级/取消（防爆/防火/出生点保护）、`YamlConfiguration`、权限子节点 `children`、`TabCompleter` |
| `CharunEconomy` | **`ServicesManager` 服务注册** (`EconomyService`)、`OfflinePlayer` + PDC 余额持久化、击杀奖励、多命令权限与补全 |
| `SkyShop` | **`depend` 依赖排序** + **`ServicesManager` 跨插件消费服务** (`EconomyService`)、动态商店 GUI、配置化商品表 |
| `MechanicsPlus` | **熔炉燃料/烧炼事件** (`FurnaceBurnEvent`/`FurnaceSmeltEvent`)、作物生长、落叶、潜行切手冲刺、`Messenger` 通道、`Location/Block/Vector` |

## 一键编译打包全部示例插件

```bash
# 前提: 主核心已编译到 target/classes
bash examples/build-examples.sh
```

生成的 `.jar` 位于 `examples/dist/` 目录。将需要的 `.jar` 复制到服务器 `plugins/` 目录后，重启服务器或控制台执行 `/reloadplugins` 即可生效。

## 命令与演示用法

- **EssentialsGUI**: `/menu`（`/telemenu`）打开传送菜单，`/sethome` / `/home` 个人主页
- **InfoBoard**: 进服自动显示侧边栏信息板，OP 头顶自动挂 `[管理]` 前缀
- **Guard**: 默认全服防爆 + 防火蔓延 + 出生点 32 格保护，`/guard radius <n> | explosions | firespread`
- **CharunEconomy**: `/balance`（`/bal`）、`/pay <玩家> <金额>`、`/eco <give|take|set> <玩家> <金额>`，击杀生物获得金币奖励
- **SkyShop**: 依赖 `CharunEconomy`，`/shop`（`/market`）打开商店或 `/shop buy <物品>`，`/sell` 出售主手物品换取金币
- **MechanicsPlus**: `/mech <furnace|dash|decay|scan>` 切换增强特性，潜行状态按 `F` 切手可向前风行冲刺

## API 文档

完整接口参考见 [PLUGIN_API.md](../docs/PLUGIN_API.md)。
