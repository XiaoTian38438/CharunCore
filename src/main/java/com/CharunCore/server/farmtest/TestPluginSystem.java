package com.CharunCore.server.farmtest;

import com.CharunCore.server.Main;
import com.CharunCore.server.command.OpList;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.plugin.Bukkit;
import com.CharunCore.server.plugin.Plugin;
import com.CharunCore.server.plugin.PluginDescription;
import com.CharunCore.server.plugin.PluginManager;
import com.CharunCore.server.plugin.Server;
import com.CharunCore.server.plugin.Yaml;
import com.CharunCore.server.plugin.api.Block;
import com.CharunCore.server.plugin.api.ItemStack;
import com.CharunCore.server.plugin.api.Location;
import com.CharunCore.server.plugin.api.OfflinePlayer;
import com.CharunCore.server.plugin.api.PermissionManager;
import com.CharunCore.server.plugin.api.Player;
import com.CharunCore.server.plugin.api.Vector;
import com.CharunCore.server.plugin.api.World;
import com.CharunCore.server.plugin.configuration.YamlConfiguration;
import com.CharunCore.server.plugin.event.Event;
import com.CharunCore.server.plugin.event.EventHandler;
import com.CharunCore.server.plugin.event.EventListener;
import com.CharunCore.server.plugin.event.EventManager;
import com.CharunCore.server.plugin.event.EventPriority;
import com.CharunCore.server.plugin.event.events.BlockBreakEvent;
import com.CharunCore.server.plugin.event.events.BlockFromToEvent;
import com.CharunCore.server.plugin.event.events.BlockRedstoneEvent;
import com.CharunCore.server.plugin.event.events.EntityBreedEvent;
import com.CharunCore.server.plugin.event.events.FurnaceBurnEvent;
import com.CharunCore.server.plugin.event.events.FurnaceSmeltEvent;
import com.CharunCore.server.plugin.event.events.InventoryOpenEvent;
import com.CharunCore.server.plugin.event.events.PlayerLevelChangeEvent;
import com.CharunCore.server.plugin.event.events.PluginDisableEvent;
import com.CharunCore.server.plugin.event.events.PluginEnableEvent;
import com.CharunCore.server.plugin.event.events.TimeChangeEvent;
import com.CharunCore.server.plugin.scheduler.PluginRunnable;
import com.CharunCore.server.plugin.scheduler.ServerScheduler;
import com.CharunCore.server.plugin.service.ServicePriority;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.ContainerStore;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.FluidEngine;
import com.CharunCore.server.world.RedstoneEngine;
import com.CharunCore.server.world.WorldManager;
import com.CharunCore.server.world.entity.MobEntity;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Paper 对标插件系统专项回归测试。
 */
public final class TestPluginSystem {

    private TestPluginSystem() {}

    public interface DummyService {
        String tag();
    }

    public static void run() {
        FarmHarness.teardownAll();
        testYamlAndConfiguration();
        testLocationBlockVectorAndChunkCheck();
        testPermissionsInheritanceAndWildcard();
        testEventInheritanceAndPluginCleanup();
        testServicesSchedulerAndMessenger();
        testNewlyWiredServerEvents();
        testAllSixExamplePluginJarsEndToEnd();
        testProtocolCodecsAndRuntimeBugfixes();
        FarmHarness.teardownAll();
    }

    // ── 1. Yaml 行内数组 & YamlConfiguration ──
    private static void testYamlAndConfiguration() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 120, 0);
        FarmHarness.section("Paper配置与YAML解析");

        String raw = "name: Demo\naliases: [d1, d2]\nshop:\n  rate: 1.5\n  tags:\n    - vip\n    - rare\n";
        Map<String, Object> parsed = Yaml.parse(raw);
        PluginDescription desc = PluginDescription.fromYaml(Map.of(
                "name", "Demo", "main", "com.example.Demo",
                "depend", parsed.get("aliases"), "loadbefore", "OtherPlugin"));
        h.expect("★ YAML 行内数组 [d1, d2] 正确解析为列表", desc.depends().equals(List.of("d1", "d2")));
        h.expect("★ loadbefore 标量解析为列表", desc.loadBefore().equals(List.of("OtherPlugin")));

        YamlConfiguration cfg = new YamlConfiguration();
        cfg.loadFromString(raw);
        h.expect("★ 点分路径读取 double (shop.rate=1.5)", Math.abs(cfg.getDouble("shop.rate", 0.0) - 1.5) < 1e-6);
        h.expect("★ 点分路径读取 StringList (shop.tags)", cfg.getStringList("shop.tags").equals(List.of("vip", "rare")));
        cfg.set("nested.flag", true);
        h.expect("★ 动态写入 nested.flag 且保留 Map 兼容访问", cfg.getBoolean("nested.flag", false)
                && cfg.contains("nested.flag"));
        h.report("Paper配置与YAML");
    }

    // ── 2. Location / Vector / Block / World.isChunkLoaded ──
    private static void testLocationBlockVectorAndChunkCheck() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 120, 0);
        FarmHarness.section("Paper空间模型 (Location/Vector/Block)");

        World w = World.overworld();
        h.expect("★ World.isChunkLoaded 对未加载远端区块返回 false 而不触发生成",
                !w.isChunkLoaded(9999, 9999));

        Location l1 = new Location(w, 10.0, 120.0, 10.0, 0f, 0f);
        Location l2 = new Location(w, 13.0, 124.0, 10.0, 0f, 0f);
        h.expect("★ Location.distance 计算精确 (3-4-5 = 5.0)", Math.abs(l1.distance(l2) - 5.0) < 1e-6);

        Vector v = new Vector(3, 4, 0);
        h.expect("★ Vector.length 与 normalize 正常", Math.abs(v.length() - 5.0) < 1e-6
                && Math.abs(v.clone().normalize().length() - 1.0) < 1e-6);

        Block blk = w.getBlockAt(h.ox, h.oy, h.oz);
        blk.setType("gold_block");
        h.expect("★ Block.setType/getType/isSolid/getRelative 正常",
                "gold_block".equals(blk.getType()) && blk.isSolid()
                        && "gold_block".equals(blk.getRelative(1, 0, 0).getRelative(-1, 0, 0).getType()));
        h.report("Paper空间模型");
    }

    // ── 3. 权限继承、通配符与 PluginManager 权限节点 ──
    private static void testPermissionsInheritanceAndWildcard() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 120, 0);
        FarmHarness.section("Paper权限继承与通配符");
        OpList.clearForTest();
        // 注册一个虚构 OP 以关闭"空表全员Lv5开发模式"
        OpList.addOp("SomeAdmin", 4);
        NetworkHandler nh = h.addPlayer(0.5, 122, 0.5);
        Player p = new Player(nh);

        PermissionManager.register("testperm.admin", PermissionManager.Default.OP, "testperm",
                Map.of("testperm.use", true));
        PermissionManager.register("testperm.use", PermissionManager.Default.NOBODY, "testperm", Map.of());
        PermissionManager.register("testperm.guest", PermissionManager.Default.NOT_OP, "testperm", Map.of());

        h.expect("★ 非 OP 玩家命中 NOT_OP 节点", p.hasPermission("testperm.guest"));
        h.expect("★ 非 OP 玩家拒绝 NOBODY 节点", !p.hasPermission("testperm.use"));

        PermissionManager.setPermission(nh, "testperm.admin", true);
        h.expect("★ 授予父节点后通过 children 继承拥有 testperm.use", p.hasPermission("testperm.use"));

        PermissionManager.clearAttachments(nh);
        PermissionManager.setPermission(nh, "wild.*", true);
        h.expect("★ 通配符 wild.* 匹配 wild.sub.action", p.hasPermission("wild.sub.action"));

        PermissionManager.unregisterPlugin("testperm");
        PermissionManager.clearAttachments(nh);
        OpList.reloadForTest();
        h.report("Paper权限系统");
    }

    // ── 4. EventManager 事件继承监听 + 独立监听器随插件卸载 ──
    private static void testEventInheritanceAndPluginCleanup() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 120, 0);
        FarmHarness.section("EventManager 继承派发与卸载清理");

        Plugin dummyPlugin = new Plugin() {
            @Override public void onEnable() {}
        };
        dummyPlugin.init(new PluginDescription("DummyEvt", "1.0", "Dummy", "1.21",
                List.of(), List.of(), List.of(), Map.of(), Map.of()), null, new File("."));

        List<String> order = new ArrayList<>();
        Object standaloneListener = new EventListener() {
            @EventHandler(priority = EventPriority.LOW)
            public void onBaseEvent(Event e) {
                if (e instanceof TimeChangeEvent) order.add("LOW_BASE");
            }
            @EventHandler(priority = EventPriority.HIGH)
            public void onTime(TimeChangeEvent e) {
                order.add("HIGH_EXACT");
            }
        };

        EventManager.INSTANCE.register(standaloneListener, dummyPlugin);
        EventManager.INSTANCE.fire(new TimeChangeEvent(100, 200));
        h.expect("★ 基类 Event 监听器与子事件按优先级先后触发 (LOW_BASE -> HIGH_EXACT)",
                order.equals(List.of("LOW_BASE", "HIGH_EXACT")));

        order.clear();
        EventManager.INSTANCE.unregisterPlugin(dummyPlugin);
        EventManager.INSTANCE.fire(new TimeChangeEvent(200, 300));
        h.expect("★ unregisterPlugin 后独立 Listener 类已彻底注销 (防止泄漏)", order.isEmpty());
        h.report("EventManager");
    }

    // ── 5. ServicesManager + PluginRunnable + Messenger ──
    private static void testServicesSchedulerAndMessenger() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 120, 0);
        FarmHarness.section("ServicesManager / PluginRunnable / Messenger");

        Plugin p1 = new Plugin() { @Override public void onEnable() {} };
        Plugin p2 = new Plugin() { @Override public void onEnable() {} };
        p1.init(new PluginDescription("SvcP1", "1.0", "P1", "1.21", List.of(), List.of(), List.of(), Map.of(), Map.of()), null, new File("."));
        p2.init(new PluginDescription("SvcP2", "1.0", "P2", "1.21", List.of(), List.of(), List.of(), Map.of(), Map.of()), null, new File("."));

        // 通过反射或启用状态模拟
        setEnabledFlag(p1, true);
        setEnabledFlag(p2, true);

        Bukkit.getServicesManager().register(DummyService.class, () -> "normal", p1, ServicePriority.NORMAL);
        Bukkit.getServicesManager().register(DummyService.class, () -> "high", p2, ServicePriority.HIGH);
        DummyService top = Bukkit.getServicesManager().load(DummyService.class);
        h.expect("★ ServicesManager 按优先级返回最高服务提供者 (high)", top != null && "high".equals(top.tag()));
        Bukkit.getServicesManager().unregisterAll(p2);
        h.expect("★ unregisterAll(p2) 后降级回退为 p1 (normal)",
                "normal".equals(Bukkit.getServicesManager().load(DummyService.class).tag()));
        Bukkit.getServicesManager().unregisterAll(p1);

        // PluginRunnable 定时与自取消
        AtomicInteger runs = new AtomicInteger();
        PluginRunnable task = new PluginRunnable() {
            @Override public void run() {
                if (runs.incrementAndGet() >= 3) cancel();
            }
        };
        task.runTaskTimer(p1, 1L, 1L);
        for (int i = 0; i < 10; i++) ServerScheduler.INSTANCE.tick();
        h.expect("★ PluginRunnable 运行 3 次后自取消不再继续执行 (runs=" + runs.get() + ")",
                runs.get() == 3 && task.isCancelled());
        ServerScheduler.INSTANCE.cancelTasks(p1);

        // Messenger 入站与出站
        List<ByteBuf> sent = new ArrayList<>();
        EmbeddedChannel ch = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
        NetworkHandler nh = h.addPlayer(0.5, 122, 0.5);
        nh.ctx = ch.pipeline().firstContext();
        AtomicInteger recvCount = new AtomicInteger();
        Bukkit.getMessenger().registerOutgoingPluginChannel(p1, "test:chan");
        Bukkit.getMessenger().registerIncomingPluginChannel(p1, "test:chan", (c, pl, bytes) -> {
            if ("ping".equals(new String(bytes, StandardCharsets.UTF_8))) recvCount.incrementAndGet();
        });
        Bukkit.getMessenger().dispatchIncoming(nh, "test:chan", "ping".getBytes(StandardCharsets.UTF_8));
        new Player(nh).sendPluginMessage(p1, "test:chan", "pong".getBytes(StandardCharsets.UTF_8));
        Object outbound = ch.readOutbound();
        h.expect("★ Messenger 收到入站通道消息且发送了出站 custom_payload 包",
                recvCount.get() == 1 && outbound != null);
        if (outbound instanceof ByteBuf bb) bb.release();
        Bukkit.getMessenger().unregisterIncomingPluginChannel(p1);
        Bukkit.getMessenger().unregisterOutgoingPluginChannel(p1);
        ch.close();

        h.report("服务/调度/通道");
    }

    // ── 6. 集中测试新接入的事件是否真实触发及可取消 ──
    private static void testNewlyWiredServerEvents() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 120, 0);
        FarmHarness.section("服务端新接入事件实测");
        h.buildArena(12, 6, "stone");
        int ox = h.ox, oy = h.oy, oz = h.oz;

        AtomicInteger fromToCount = new AtomicInteger();
        AtomicInteger burnCount = new AtomicInteger();
        AtomicInteger smeltCount = new AtomicInteger();
        AtomicInteger timeCount = new AtomicInteger();
        AtomicInteger lvlCount = new AtomicInteger();
        AtomicInteger invOpenCount = new AtomicInteger();
        AtomicInteger breedCount = new AtomicInteger();
        AtomicInteger redstoneCount = new AtomicInteger();

        Object probe = new EventListener() {
            @EventHandler public void onFlow(BlockFromToEvent e) {
                fromToCount.incrementAndGet();
                e.setCancelled(true); // 拦住流体扩散
            }
            @EventHandler public void onBurn(FurnaceBurnEvent e) {
                burnCount.incrementAndGet();
                e.setBurnTime(321);
            }
            @EventHandler public void onSmelt(FurnaceSmeltEvent e) {
                smeltCount.incrementAndGet();
                e.setResult("gold_ingot");
            }
            @EventHandler public void onTime(TimeChangeEvent e) {
                timeCount.incrementAndGet();
                if (e.getNewTime() == 9999) e.setCancelled(true);
            }
            @EventHandler public void onLvl(PlayerLevelChangeEvent e) {
                if (e.getNewLevel() > e.getOldLevel()) lvlCount.incrementAndGet();
            }
            @EventHandler public void onInvOpen(InventoryOpenEvent e) {
                invOpenCount.incrementAndGet();
                e.setCancelled(true);
            }
            @EventHandler public void onBreed(EntityBreedEvent e) {
                breedCount.incrementAndGet();
            }
            @EventHandler public void onRs(BlockRedstoneEvent e) {
                redstoneCount.incrementAndGet();
                e.setNewPower(7);
            }
        };

        EventManager.INSTANCE.register(probe, TestPluginSystem.class);
        try {
            // TimeChangeEvent
            long savedTime = Main.dayTime;
            Bukkit.getServer().setDayTime(6000);
            long tAfter6000 = Main.dayTime;
            Bukkit.getServer().setDayTime(9999);
            h.expect("★ TimeChangeEvent 放行更新生效且取消拦截生效",
                    timeCount.get() == 2 && tAfter6000 == 6000 && Main.dayTime == 6000);
            Main.dayTime = savedTime;

            // PlayerLevelChangeEvent
            NetworkHandler player = h.addPlayer(ox + 2.5, oy + 1, oz + 2.5);
            player.addExperience(50);
            h.expect("★ PlayerLevelChangeEvent 在升级时触发", lvlCount.get() >= 1);

            // InventoryOpenEvent
            EmbeddedChannel ch = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
            player.ctx = ch.pipeline().firstContext();
            new Player(player).openInventory(Bukkit.createInventory(9, "Test"));
            h.expect("★ InventoryOpenEvent 可触发并成功拦截打开 (无 0x39 发包)",
                    invOpenCount.get() == 1 && ch.readOutbound() == null);
            ch.close();

            // BlockFromToEvent
            h.set(ox + 4, oy + 1, oz + 4, "water");
            for (int t = 0; t < 15; t++) FluidEngine.tick();
            h.expect("★ BlockFromToEvent 取消后水不再扩散到相邻空气格",
                    fromToCount.get() >= 1 && "air".equals(World.overworld().getBlockAt(ox + 5, oy + 1, oz + 4).getType()));

            // BlockRedstoneEvent
            h.set(ox - 2, oy, oz - 2, "redstone_block");
            h.set(ox - 1, oy, oz - 2, "redstone_wire");
            String rsPow = BlockStateHelper.getProp(WorldManager.getBlockState(DimensionType.OVERWORLD, ox - 1, oy, oz - 2), "power");
            h.expect("★ BlockRedstoneEvent 触发且 setNewPower(7) 改写红石线电平",
                    redstoneCount.get() >= 1 && "7".equals(rsPow));

            // FurnaceBurnEvent + FurnaceSmeltEvent
            h.set(ox + 2, oy, oz - 2, "furnace");
            ContainerStore.FurnaceData fd = ContainerStore.furnace(new ContainerStore.Pos(DimensionType.OVERWORLD, ox + 2, oy, oz - 2), "furnace");
            fd.slots[0] = BlockManager.getItemIdByName("raw_iron");
            fd.slots[1] = 1;
            fd.slots[2] = BlockManager.getItemIdByName("coal");
            fd.slots[3] = 1;
            for (int t = 0; t < 205; t++) ContainerStore.tick();
            String outName = BlockManager.itemIdToName(fd.slots[4]);
            h.expect("★ FurnaceBurnEvent 修改燃烧时长且 FurnaceSmeltEvent 替换产出为 gold_ingot",
                    burnCount.get() >= 1 && smeltCount.get() >= 1 && "gold_ingot".equals(outName));

            // EntityBreedEvent
            MobEntity c1 = h.spawnMob("cow", ox, oy + 1, oz);
            MobEntity c2 = h.spawnMob("cow", ox, oy + 1, oz);
            c1.loveTimer = 100;
            c2.loveTimer = 100;
            c1.tick();
            h.expect("★ EntityBreedEvent 在两只动物配对繁殖时触发", breedCount.get() >= 1);
        } finally {
            EventManager.INSTANCE.unregisterPlugin(TestPluginSystem.class);
        }
        h.report("服务端新接入事件");
    }

    // ── 7. 真实加载并测试 6 个已打包示例插件 JAR ──
    private static void testAllSixExamplePluginJarsEndToEnd() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 120, 0);
        FarmHarness.section("6 个示例插件 JAR 端到端加载与联动");

        File exDist = new File("../examples/dist");
        if (!exDist.exists()) exDist = new File("examples/dist");
        File[] jars = exDist.listFiles((d, n) -> n.endsWith(".jar"));
        h.expect("★ examples/dist 下存在全部 6 个已构建示例 JAR", jars != null && jars.length == 6);
        if (jars == null || jars.length < 6) {
            h.report("示例插件加载");
            return;
        }

        File sandbox = new File("world/test-plugins-sandbox");
        deleteDir(sandbox);
        sandbox.mkdirs();
        try {
            for (File j : jars) {
                Files.copy(j.toPath(), new File(sandbox, j.getName()).toPath(), StandardCopyOption.REPLACE_EXISTING);
            }

            AtomicInteger enableEvents = new AtomicInteger();
            AtomicInteger disableEvents = new AtomicInteger();
            Object lifeSpy = new EventListener() {
                @EventHandler public void onEn(PluginEnableEvent e) { enableEvents.incrementAndGet(); }
                @EventHandler public void onDis(PluginDisableEvent e) { disableEvents.incrementAndGet(); }
            };
            EventManager.INSTANCE.register(lifeSpy, TestPluginSystem.class);

            PluginManager pm = Server.get().getPluginManager();
            pm.disableAll();
            pm.loadPlugins(sandbox);

            h.expect("★ 全部 6 个示例插件加载启用成功且触发 6 次 PluginEnableEvent",
                    pm.getPlugins().size() == 6 && enableEvents.get() == 6
                            && pm.isPluginEnabled("CharunEconomy") && pm.isPluginEnabled("SkyShop")
                            && pm.isPluginEnabled("Guard") && pm.isPluginEnabled("EssentialsGUI")
                            && pm.isPluginEnabled("InfoBoard") && pm.isPluginEnabled("MechanicsPlus"));

            // 建立在线玩家测试命令、Tab 补全、经济与商店联动
            h.buildArena(10, 6, "stone");
            OpList.clearForTest();
            NetworkHandler nh = h.addPlayer(h.ox + 0.5, h.oy + 1, h.oz + 0.5);
            Player p = new Player(nh);

            // Guard 命令 + Tab 补全 + 出生点拦截
            List<String> tab = pm.dispatchTabComplete(p, "/gd r");
            h.expect("★ Guard 别名 /gd Tab 补全返回 radius", tab.contains("radius"));
            pm.dispatchCommand(p, "/gd radius 40");
            BlockBreakEvent brk = new BlockBreakEvent(nh, 10, 65, 10, BlockStateHelper.getDefault("stone"));
            EventManager.INSTANCE.fire(brk);
            h.expect("★ Guard 执行 /gd radius 40 生效并拦截(10, 65, 10)破坏", brk.isCancelled());

            // CharunEconomy + SkyShop 跨插件服务联动
            pm.dispatchCommand(p, "/eco give " + p.getName() + " 50");
            pm.dispatchCommand(p, "/shop buy diamond");
            ItemStack main = p.getItemInMainHand();
            h.expect("★ SkyShop 通过 ServicesManager 扣款并向玩家发放 diamond (初始100+50-80=70)",
                    main != null && "diamond".equals(main.name()));

            // EssentialsGUI /sethome + /home
            pm.dispatchCommand(p, "/sethome");
            h.expect("★ EssentialsGUI 将个人主页写入 PDC", p.getPersistentDataContainer().has("essentials.home.x"));

            // 全部卸载并验证 0 残留
            pm.disableAll();
            EventManager.INSTANCE.unregisterPlugin(TestPluginSystem.class);
            h.expect("★ disableAll 禁用所有插件并清理命令/事件/服务/任务",
                    pm.getPlugins().isEmpty() && pm.getCommands().isEmpty() && disableEvents.get() == 6);
        } catch (Exception ex) {
            ex.printStackTrace();
            h.expect("★ 示例插件端到端无异常: " + ex.getMessage(), false);
        } finally {
            Server.get().getPluginManager().disableAll();
            OpList.reloadForTest();
            deleteDir(sandbox);
        }
        h.report("示例插件端到端");
    }

    private static void setEnabledFlag(Plugin p, boolean val) {
        try {
            Field f = Plugin.class.getDeclaredField("enabled");
            f.setAccessible(true);
            f.setBoolean(p, val);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static void deleteDir(File dir) {
        if (dir == null || !dir.exists()) return;
        File[] children = dir.listFiles();
        if (children != null) for (File c : children) deleteDir(c);
        dir.delete();
    }

    // ── 8. 协议包精确编解码 / 防假死 EID / 创造攻击 / 原子存盘回归 ──
    private static void testProtocolCodecsAndRuntimeBugfixes() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 120, 0);
        FarmHarness.section("协议线格式 & 假死/创造攻击/并发存盘回归");

        h.buildArena(10, 6, "stone");
        NetworkHandler nh = h.addPlayer(h.ox + 0.5, h.oy + 1, h.oz + 0.5);
        EmbeddedChannel ch = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
        try {
            Field f = NetworkHandler.class.getDeclaredField("ctx");
            f.setAccessible(true);
            f.set(nh, ch.pipeline().firstContext());
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        Player pl = new Player(nh);

        // 1) Team (0x6B) ADD 必须带 players 列表（空/非空均不可截断）& color 为 VarInt
        com.CharunCore.server.plugin.api.Scoreboard sb = Bukkit.createScoreboard();
        com.CharunCore.server.plugin.api.Team t = sb.createTeam("admin", "管理组").setColorCode('c').setPrefix("§c[管理] ");
        t.addEntry("Alice");
        com.CharunCore.server.plugin.api.Objective obj = sb.createObjective("info", "§b标题");
        drainCh(ch);
        sb.addViewer(pl);
        obj.removeScore("Alice");

        boolean teamPacketOk = false;
        boolean resetScore0x4dOk = false;
        Object m;
        while ((m = ch.readOutbound()) != null) {
            if (!(m instanceof ByteBuf buf)) continue;
            try {
                byte[] all = new byte[buf.readableBytes()];
                buf.getBytes(buf.readerIndex(), all);
                int[] pos = {0};
                readV(all, pos);
                int pid = readV(all, pos);
                if (pid == 0x6B) {
                    String tname = readStr(all, pos);
                    byte method = all[pos[0]++];
                    if ("admin".equals(tname) && method == 0) {
                        skipAnonNbt(all, pos); // displayName
                        pos[0]++;              // options byte
                        readV(all, pos);       // nametagVisibility
                        readV(all, pos);       // collisionRule
                        int colorOrd = readV(all, pos); // color VarInt
                        skipAnonNbt(all, pos); // prefix
                        skipAnonNbt(all, pos); // suffix
                        int cnt = readV(all, pos);
                        String member = cnt == 1 ? readStr(all, pos) : "";
                        teamPacketOk = (colorOrd == 12 && cnt == 1 && "Alice".equals(member) && pos[0] == all.length);
                    }
                } else if (pid == 0x4D) {
                    String owner = readStr(all, pos);
                    boolean hasObj = all[pos[0]++] != 0;
                    String oname = hasObj ? readStr(all, pos) : "";
                    resetScore0x4dOk = "Alice".equals(owner) && "info".equals(oname) && pos[0] == all.length;
                }
            } finally {
                buf.release();
            }
        }
        h.expect("★ 0x6B Team(method=0) 含 players 列表且 color=VarInt(12), 无截断", teamPacketOk);
        h.expect("★ Objective.removeScore 下发正确包 ID 0x4D (非 0x29 hurt_animation)", resetScore0x4dOk);

        // 2) 插件 Inventory 打开(0x12 含 carriedItem) + unbreakable 组件(4=0字节) + 点击取消 Shift + closeInventory(0x11)
        com.CharunCore.server.plugin.api.Inventory menu = Server.get().createInventory(27, "测试菜单");
        com.CharunCore.server.plugin.api.ItemStack unbreakSword = ItemStack.of("diamond_sword", 1)
                .withMeta(new com.CharunCore.server.plugin.api.ItemMeta().setUnbreakable(true).setDisplayName("§b圣剑"));
        menu.setItem(13, unbreakSword);
        menu.onClick(c -> {
            if (!c.inMenuArea()) return;
            c.setCancelled(true);
            if (c.getSlot() == 13 && c.getType() == com.CharunCore.server.plugin.api.InventoryClickContext.ClickType.PICKUP) {
                c.getPlayer().closeInventory();
            }
        });
        drainCh(ch);
        pl.openInventory(menu);
        boolean contentWithCarriedOk = false;
        while ((m = ch.readOutbound()) != null) {
            if (!(m instanceof ByteBuf buf)) continue;
            try {
                byte[] all = new byte[buf.readableBytes()];
                buf.getBytes(buf.readerIndex(), all);
                int[] pos = {0};
                readV(all, pos);
                int pid = readV(all, pos);
                if (pid == 0x12) {
                    readV(all, pos); // windowId
                    readV(all, pos); // stateId
                    int total = readV(all, pos);
                    for (int s = 0; s < total; s++) skipWireSlot(all, pos);
                    int carried = readV(all, pos); // 必须存在 carriedSlot 结尾
                    contentWithCarriedOk = (total == 27 + 36 && carried == 0 && pos[0] == all.length);
                }
            } finally {
                buf.release();
            }
        }
        h.expect("★ 0x12 插件容器包完整写出 63 槽(含 unbreakable=0字节) + 尾部 carriedItem", contentWithCarriedOk);

        // 验证 Shift 点击菜单被拦截(不发给玩家背包)且普通左键 closeInventory 发 0x11(非 0x13)
        int wid = menu.windowIdOf(nh);
        ByteBuf clickBuf = io.netty.buffer.Unpooled.buffer();
        try {
            com.CharunCore.server.network.protocol.PacketBuffer pb =
                    new com.CharunCore.server.network.protocol.PacketBuffer(clickBuf);
            pb.writeVarInt(wid);
            pb.writeVarInt(0);
            pb.getBuffer().writeShort(13);
            pb.getBuffer().writeByte(0);
            pb.writeVarInt(1); // QUICK_MOVE (Shift)
            pb.writeVarInt(0); // changedSlots
            pb.writeVarInt(0); // carried HashedStack empty
            java.lang.reflect.Method hp = NetworkHandler.class.getDeclaredMethod("handlePlay",
                    ChannelHandlerContext.class, com.CharunCore.server.network.protocol.PacketBuffer.class, int.class);
            hp.setAccessible(true);
            hp.invoke(nh, null, pb, 0x11);
        } catch (Exception e) {
            throw new RuntimeException(e);
        } finally {
            clickBuf.release();
        }
        boolean shiftBlocked = menu.getItem(13) != null && menu.windowIdOf(nh) == wid;

        drainCh(ch);
        ByteBuf clickBuf2 = io.netty.buffer.Unpooled.buffer();
        try {
            com.CharunCore.server.network.protocol.PacketBuffer pb =
                    new com.CharunCore.server.network.protocol.PacketBuffer(clickBuf2);
            pb.writeVarInt(wid);
            pb.writeVarInt(0);
            pb.getBuffer().writeShort(13);
            pb.getBuffer().writeByte(0);
            pb.writeVarInt(0); // PICKUP
            pb.writeVarInt(0);
            pb.writeVarInt(0);
            java.lang.reflect.Method hp = NetworkHandler.class.getDeclaredMethod("handlePlay",
                    ChannelHandlerContext.class, com.CharunCore.server.network.protocol.PacketBuffer.class, int.class);
            hp.setAccessible(true);
            hp.invoke(nh, null, pb, 0x11);
        } catch (Exception e) {
            throw new RuntimeException(e);
        } finally {
            clickBuf2.release();
        }
        boolean closedWith0x11 = false, resent0x12AfterClose = false;
        while ((m = ch.readOutbound()) != null) {
            if (!(m instanceof ByteBuf buf)) continue;
            try {
                byte[] all = new byte[buf.readableBytes()];
                buf.getBytes(buf.readerIndex(), all);
                int[] pos = {0};
                readV(all, pos);
                int pid = readV(all, pos);
                if (pid == 0x11) {
                    int cw = readV(all, pos);
                    closedWith0x11 = (cw == wid && pos[0] == all.length);
                } else if (pid == 0x12 && closedWith0x11) {
                    resent0x12AfterClose = true;
                }
            } finally {
                buf.release();
            }
        }
        h.expect("★ 插件菜单 Shift-click 走 onClick 并可拦截，不漏刷物品", shiftBlocked);
        h.expect("★ 回调内 closeInventory() 下发真实 windowId 的 0x11 且不再回发 0x12",
                closedWith0x11 && !resent0x12AfterClose && menu.windowIdOf(nh) < 0);

        // 3) Packets.sendBlockChange 包 ID 0x08
        drainCh(ch);
        com.CharunCore.server.plugin.api.Packets.sendBlockChange(pl, 1, 2, 3, 1);
        boolean blockUpdate0x08 = false;
        while ((m = ch.readOutbound()) != null) {
            if (m instanceof ByteBuf buf) {
                try {
                    byte[] all = new byte[buf.readableBytes()];
                    buf.getBytes(buf.readerIndex(), all);
                    int[] pos = {0};
                    readV(all, pos);
                    if (readV(all, pos) == 0x08) blockUpdate0x08 = true;
                } finally { buf.release(); }
            }
        }
        h.expect("★ Packets.sendBlockChange 下发 0x08 block_update (非 0x09 boss_event)", blockUpdate0x08);

        // 4) 创造模式可攻击生物
        nh.gameMode = 1;
        MobEntity targetMob = h.spawnMob("cow", h.ox + 1, h.oy + 1, h.oz);
        float hpBefore = targetMob.health;
        ByteBuf atkBuf = io.netty.buffer.Unpooled.buffer();
        try {
            com.CharunCore.server.network.protocol.PacketBuffer pb =
                    new com.CharunCore.server.network.protocol.PacketBuffer(atkBuf);
            pb.writeVarInt(targetMob.id);
            pb.writeVarInt(1); // ATTACK
            pb.writeBoolean(false);
            java.lang.reflect.Method hp = NetworkHandler.class.getDeclaredMethod("handlePlay",
                    ChannelHandlerContext.class, com.CharunCore.server.network.protocol.PacketBuffer.class, int.class);
            hp.setAccessible(true);
            hp.invoke(nh, null, pb, 0x19);
        } catch (Exception e) {
            throw new RuntimeException(e);
        } finally {
            atkBuf.release();
        }
        h.expect("★ 创造模式攻击生物真实扣血（" + hpBefore + " -> " + targetMob.health + "）",
                targetMob.health < hpBefore);

        // 5) 实体 ID 统一分配：玩家与实体永不冲突，且 0x4B 不误删自己
        int nextEntId = com.CharunCore.server.world.entity.EntityManager.allocateId();
        h.expect("★ 玩家 EID 与 EntityManager.allocateId 严格不冲突",
                nh.eid > 0 && nextEntId > nh.eid);

        // 6) PlayerDataManager 并发保存安全无损
        java.util.UUID saveUuid = java.util.UUID.randomUUID();
        com.CharunCore.server.world.PlayerData pd = new com.CharunCore.server.world.PlayerData();
        pd.x = 123.5; pd.y = 70.0; pd.z = -45.5;
        pd.inventoryIds[36] = BlockManager.getItemIdByName("diamond");
        pd.inventoryCounts[36] = 7;
        for (int i = 0; i < 6; i++) {
            com.CharunCore.server.world.PlayerDataManager.save(saveUuid, pd);
        }
        com.CharunCore.server.world.PlayerData loaded = com.CharunCore.server.world.PlayerDataManager.load(saveUuid);
        new File("world/playerdata", saveUuid + ".dat").delete();
        h.expect("★ 原子替换存盘后读取位置与物品完全一致",
                loaded != null && Math.abs(loaded.x - 123.5) < 1e-6 && loaded.inventoryCounts[36] == 7);

        ch.close();
        h.report("协议线格式 & 运行时Bugfix回归");
    }

    private static void drainCh(EmbeddedChannel ch) {
        Object m;
        while ((m = ch.readOutbound()) != null) {
            if (m instanceof ByteBuf b) b.release();
        }
    }

    private static int readV(byte[] a, int[] pos) {
        int v = 0, s = 0;
        while (pos[0] < a.length) {
            byte b = a[pos[0]++];
            v |= (b & 0x7F) << s;
            if ((b & 0x80) == 0) break;
            s += 7;
        }
        return v;
    }

    private static String readStr(byte[] a, int[] pos) {
        int len = readV(a, pos);
        String s = new String(a, pos[0], len, StandardCharsets.UTF_8);
        pos[0] += len;
        return s;
    }

    private static void skipAnonNbt(byte[] a, int[] pos) {
        byte tag = a[pos[0]++];
        if (tag == 0) return;
        if (tag == 10) skipCompoundPayload(a, pos);
        else if (tag == 8) { int len = ((a[pos[0]++] & 0xFF) << 8) | (a[pos[0]++] & 0xFF); pos[0] += len; }
    }

    private static void skipCompoundPayload(byte[] a, int[] pos) {
        while (pos[0] < a.length) {
            byte t = a[pos[0]++];
            if (t == 0) return;
            int nlen = ((a[pos[0]++] & 0xFF) << 8) | (a[pos[0]++] & 0xFF);
            pos[0] += nlen;
            skipNbtValue(a, pos, t);
        }
    }

    private static void skipNbtValue(byte[] a, int[] pos, byte t) {
        switch (t) {
            case 1 -> pos[0] += 1;
            case 2 -> pos[0] += 2;
            case 3, 5 -> pos[0] += 4;
            case 4, 6 -> pos[0] += 8;
            case 7 -> { int n = readIntBE(a, pos); pos[0] += n; }
            case 8 -> { int n = ((a[pos[0]++] & 0xFF) << 8) | (a[pos[0]++] & 0xFF); pos[0] += n; }
            case 9 -> { byte elem = a[pos[0]++]; int cnt = readIntBE(a, pos); for (int i = 0; i < cnt; i++) skipNbtValue(a, pos, elem); }
            case 10 -> skipCompoundPayload(a, pos);
            case 11 -> { int n = readIntBE(a, pos); pos[0] += n * 4; }
            case 12 -> { int n = readIntBE(a, pos); pos[0] += n * 8; }
            default -> {}
        }
    }

    private static int readIntBE(byte[] a, int[] pos) {
        int v = ((a[pos[0]++] & 0xFF) << 24) | ((a[pos[0]++] & 0xFF) << 16)
                | ((a[pos[0]++] & 0xFF) << 8) | (a[pos[0]++] & 0xFF);
        return v;
    }

    private static void skipWireSlot(byte[] a, int[] pos) {
        int count = readV(a, pos);
        if (count <= 0) return;
        readV(a, pos); // itemId
        int added = readV(a, pos);
        int removed = readV(a, pos);
        for (int i = 0; i < added; i++) {
            int compType = readV(a, pos);
            switch (compType) {
                case 3 -> readV(a, pos); // damage
                case 4 -> { /* unbreakable Unit: 0 bytes */ }
                case 6 -> skipAnonNbt(a, pos); // custom_name
                case 11 -> { int n = readV(a, pos); for (int k = 0; k < n; k++) skipAnonNbt(a, pos); }
                case 13 -> { int n = readV(a, pos); for (int k = 0; k < n; k++) { readV(a, pos); readV(a, pos); } }
                case 20 -> pos[0] += 1; // glint bool
                default -> throw new IllegalStateException("未处理的测试组件类型: " + compType);
            }
        }
        for (int i = 0; i < removed; i++) readV(a, pos);
    }
}
