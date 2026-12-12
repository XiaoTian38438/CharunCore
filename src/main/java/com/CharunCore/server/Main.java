package com.CharunCore.server;

import com.CharunCore.server.console.ConsoleCommandHandler;
import com.CharunCore.server.plugin.Server;
import com.CharunCore.server.plugin.event.EventManager;
import com.CharunCore.server.plugin.event.events.WeatherChangeEvent;
import com.CharunCore.server.plugin.scheduler.ServerScheduler;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.*;
import com.CharunCore.server.world.entity.EndDragonFight;
import com.CharunCore.server.world.entity.EntityManager;
import com.CharunCore.server.world.light.LightEngine;
import com.CharunCore.server.network.MinecraftFrameDecoder;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockStateHelper;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;

import java.io.File;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public class Main {

    public static volatile long worldAge = 0;
    public static volatile long dayTime  = 6000;
    public static volatile boolean isRaining = false;
    public static volatile boolean isThundering = false;
    /** 当前动画化降雨强度(0..1), 每 tick 向 rainTarget 平滑过渡, 实现雨起/停的渐变 */
    public static volatile double rainLevel = 0.0;
    public static volatile double rainTarget = 0.0;
    public static int difficulty = 1;
    public static final String SERVER_NAME = "CharunCore MC Server 1.21.11";
    public static volatile io.netty.channel.Channel serverChannel = null;
    public static volatile boolean RUNNING = true;
    private static int weatherTimer = 600 + (int)(Math.random() * 1200);
    private static int tickCount = 0;

    private static final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "WorldScheduler");
                t.setDaemon(true);
                return t;
            });

    /* #102-TICK */
    /** 【#102】时钟 tick 体（时间/天气）。 */
    private static volatile Runnable clockTask = null;
    /** 【#102】世界 tick 体（`/tick sprint` 要在一次调度里补跑多次，故提到字段）。 */
    private static volatile Runnable worldTask = null;
    /** 【#102】`/tick rate` 要能取消并重建定时任务（周期不可变）。 */
    private static volatile ScheduledFuture<?> clockFuture = null;
    private static volatile ScheduledFuture<?> worldFuture = null;
    /** 上一次世界 tick 的实际开始时刻（纳秒），用于统计"调度器落后多少"。 */
    private static volatile long lastWorldStartNanos;
    private static ScheduledExecutorService worldTickScheduler = null;
    /** 实际生效的周期（毫秒）；与 {@link TickController#periodMs()} 同步。 */
    private static volatile long tickPeriodMs = TickController.periodMs();

    private static io.netty.channel.EventLoopGroup bossGroup;
    private static io.netty.channel.EventLoopGroup workerGroup;

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();

        ServerConfig.load();
        difficulty = ServerConfig.difficulty;
        System.out.println("[配置] 端口=" + ServerConfig.serverPort
                + " online-mode=" + ServerConfig.onlineMode
                + " uuid-fix=" + ServerConfig.uuidFix
                + " 压缩阈值=" + ServerConfig.compressionThreshold
                + " 视距=" + ServerConfig.viewDistance
                + " MOTD=" + ServerConfig.motd);

        BlockStateHelper.init();
        BlockManager.init();
        LightEngine.init();
        PlayerDataManager.init();

        System.out.println(">>> NMS Registry 已加载");

        new File("world/region").mkdirs();
        new File("players").mkdirs();

        // 注册 JVM 关闭钩子，确保优雅关闭
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            System.out.println("[系统] 正在关闭服务器...");
            scheduler.shutdown();
            try {
                if (!scheduler.awaitTermination(5, TimeUnit.SECONDS)) {
                    scheduler.shutdownNow();
                }
            } catch (InterruptedException e) {
                scheduler.shutdownNow();
            }
            System.out.println("[系统] 服务器已关闭");
        }));

        clockTask = () -> {
            try {
            worldAge += 1;
            dayTime   = (dayTime + 1) % 24000;
            tickCount++;
            EventManager.INSTANCE.fire(new com.CharunCore.server.plugin.event.events.ServerTickEvent(tickCount, dayTime));

            weatherTimer--;
            if (weatherTimer <= 0) {
                boolean nextRaining = !isRaining;
                boolean nextThundering = nextRaining && Math.random() < 0.3;
                var weatherEvent = EventManager.INSTANCE.fire(
                        new WeatherChangeEvent(nextRaining, nextThundering));
                if (!weatherEvent.isCancelled()) {
                    boolean thunderChanged = isThundering != nextThundering;
                    isRaining = nextRaining;
                    isThundering = nextThundering;
                    rainTarget = nextRaining ? 1.0 : 0.0;
                    if (thunderChanged) {
                        EventManager.INSTANCE.fire(new com.CharunCore.server.plugin.event.events.ThunderChangeEvent(nextThundering));
                    }
                    weatherTimer = nextRaining
                            ? 12000 + (int)(Math.random() * 12000)
                            : 12000 + (int)(Math.random() * 156000);
                } else {
                    weatherTimer = 600 + (int)(Math.random() * 1200);
                }
                for (NetworkHandler player : NetworkHandler.players.values()) {
                    if (player.ctx != null && player.ctx.channel().isActive()) {
                        player.sendPacket(player.ctx, 0x26, pb -> {
                            pb.writeByte((byte) (isRaining ? 1 : 2));
                            pb.writeFloat(0.0f);
                        });
                    }
                }
            }

            // 平滑降雨过渡: 每 tick 把 rainLevel 朝 rainTarget 线性逼近(约 8 秒完成),
            // 并广播 game_state_change reason 7(rain_level), 客户端据此做渐变渲染。
            if (Math.abs(rainLevel - rainTarget) > 0.002) {
                double step = 1.0 / 160.0; // 0.05s/tick * 160tick ≈ 8s
                if (rainLevel < rainTarget) rainLevel = Math.min(rainTarget, rainLevel + step);
                else rainLevel = Math.max(rainTarget, rainLevel - step);
                final float lvl = (float) rainLevel;
                for (NetworkHandler player : NetworkHandler.players.values()) {
                    if (player.ctx != null && player.ctx.channel().isActive()) {
                        player.sendPacket(player.ctx, 0x26, pb -> {
                            pb.writeByte((byte) 7);
                            pb.writeFloat(lvl);
                        });
                    }
                }
            }

            // BUG7: 服务器时钟(上面 worldAge/dayTime 推进 + 天气 lerp)独立成 50ms 节拍,
            // 绝不依赖下面的"重型世界 tick"。这样即使某次世界 tick 偶发较长(例如仍在
            // 处理玩家附近区块生成), 服务器时间也始终以正确速率推进, 不会出现"时间停滞/TPS≈0"。

            // 时间节拍与游戏 tick 解耦: 每 20 个时钟节拍(=1 游戏秒)向客户端广播一次时间包。
            if ((tickCount % 20) == 0) {
                for (NetworkHandler player : NetworkHandler.players.values()) {
                    if (player.ctx != null && player.ctx.channel().isActive()) {
                        player.sendPacket(player.ctx, 0x6F, pb -> {
                            pb.writeLong(worldAge);
                            pb.writeLong(dayTime);
                            pb.writeBoolean(true);
                        });
                    }
                }
            }
            } catch (Throwable t) {
                // Bug34: 时钟线程同样不允许被异常杀死(曾无任何 try -> 一次异常时间永久冻结)。
                System.err.println("[Tick] 时钟线程本刻异常(已隔离): " + t);
                t.printStackTrace();
            }
        };
        scheduleClockTask();

        // BUG7: 重型世界 tick 单独一个 50ms 节拍(WorldTickScheduler), 与时钟节拍分离。
        // 其自身可被 scheduleAtFixedRate 的背压机制"跳过/合并", 不会反过来冻结服务器时间。
        worldTickScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "WorldTickScheduler");
                t.setDaemon(true);
                return t;
            });
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            worldTickScheduler.shutdown();
            try {
                if (!worldTickScheduler.awaitTermination(5, TimeUnit.SECONDS))
                    worldTickScheduler.shutdownNow();
            } catch (InterruptedException e) { worldTickScheduler.shutdownNow(); }
        }));

        worldTask = () -> {
            TickStats.beginTick();
            // BUG7 彻底修复：本线程(WorldTickScheduler)在做任何区块读写时都禁止触发同步生成
            // (WorldManager 通过 isTickThread() 退化为缓存只读)。这保证世界 tick 无论何时都
            // 不会因"生成新区块"而卡死, TPS 与服务器时间不再冻结。
            WorldManager.markTickThread();
            try {
                // Bug34: 每个子系统独立 try/catch。scheduleAtFixedRate 的任务一旦抛出未捕获
                // 异常会被静默永久取消 —— 曾一处异常即杀死整个世界 tick(流体不流/实体不广播/
                // 容器不走), 且毒数据存盘后重启也复现(症状即"假死后遗症, 重启无效删档才好")。
                runGuarded("EntityManager", EntityManager::tick);
                runGuarded("SpawnerSystem", SpawnerSystem::tick);
                runGuarded("TrialAndSculk", TrialAndSculkSystem::tick);
                runGuarded("EndDragonFight", EndDragonFight::tick);
                runGuarded("FluidEngine", FluidEngine::tick);
                runGuarded("ContainerStore", ContainerStore::tick);
                runGuarded("RedstoneEngine", RedstoneEngine::tick);
                runGuarded("RandomTickEngine", RandomTickEngine::tick);
                runGuarded("LightEngine", com.CharunCore.server.world.light.LightEngine::tick);
                runGuarded("BeaconEffects", NetworkHandler::beaconEffectTick);
                runGuarded("ServerScheduler", () -> ServerScheduler.INSTANCE.tick());
                for (NetworkHandler player : NetworkHandler.players.values()) {
                    if (player.ctx != null && player.ctx.channel().isActive()) {
                        NetworkHandler p = player;
                        runGuarded("tickSurvival(" + p.username + ")", p::tickSurvival);
                    }
                }
            } finally {
                // ★★★【#154】tick 末尾必须统一 flush 一次！
                //   `sendPacket` 在 tick 线程上只 `write()` 入队（见 NetworkHandler 里 #4 的注释），
                //   靠本方法把整 tick 的包合并成一次 flush。但**这个方法在生产代码里从未被调用**
                //   （只有 TestFlushBatching 调）⇒ 世界 tick 产生的包（实体移动、方块更新、音效、
                //   区块数据）全部滞留在 Netty 出站缓冲里，要等下一次「IO 线程路径的包」顺带 flush
                //   才出去 ⇒ 实机表现为：**所有交互都有延迟、生物移动一卡一卡、区块不跟着玩家加载**。
                try {
                    com.CharunCore.server.network.NetworkHandler.flushAllConnections();
                } catch (Throwable t) {
                    runGuarded("flushAllConnections", () -> { throw t; });
                }
                WorldManager.unmarkTickThread();
                TickStats.endTick();
            }
        };
        scheduleWorldTask();

        System.out.println("[系统] 时间线程已启动");

        // 插件加载 (在注册表/配方等初始化完成后)
        try {
            Server.get().getPluginManager().loadPlugins(new File("plugins"));
        } catch (Throwable t) {
            System.err.println("[插件] 加载异常: " + t);
        }
        Runtime.getRuntime().addShutdownHook(new Thread(() ->
                Server.get().getPluginManager().disableAll()));

        // 启动服务器终端指令读取线程 (控制台可输入 /指令)
        startConsoleReader();

        bossGroup = new NioEventLoopGroup(1);
        workerGroup = new NioEventLoopGroup();
        ServerBootstrap b = new ServerBootstrap();
        b.group(bossGroup, workerGroup)
                .channel(NioServerSocketChannel.class)
                .childHandler(new ChannelInitializer<SocketChannel>() {
                    @Override
                    protected void initChannel(SocketChannel ch) {
                        ch.pipeline().addLast(new MinecraftFrameDecoder(), new NetworkHandler());
                    }
                });
        try {
            serverChannel = b.bind(ServerConfig.serverPort).sync().channel();
        } catch (Exception e) {
            System.err.println("[错误] 无法绑定端口 " + ServerConfig.serverPort + ": " + e.getMessage());
            stopServer();
            return;
        }
        System.out.println("[系统] 服务器已启动, 监听端口 " + ServerConfig.serverPort);
        serverChannel.closeFuture().sync();
        RUNNING = false;
        System.out.println("[系统] 服务器已停止");
    }

    /** Bug34: 单个 tick 子系统的异常隔离 — 捕获并记录, 绝不让异常逃出杀掉整个周期任务。 */
    private static void runGuarded(String name, Runnable r) {
        long t0 = System.nanoTime();
        try {
            r.run();
        } catch (Throwable t) {
            System.err.println("[Tick] 子系统 " + name + " 本刻异常(已隔离, tick 继续): " + t);
            t.printStackTrace();
        } finally {
            // "帧率忽高忽低"要能定位到具体子系统，否则只能靠猜。
            TickStats.section(name, System.nanoTime() - t0);
        }
    }

    /** 读取 System.in 的守护线程, 把每一行交给 ConsoleCommandHandler 执行。 */
    private static void startConsoleReader() {
        Thread t = new Thread(() -> {
            try (java.io.BufferedReader br = new java.io.BufferedReader(
                    new java.io.InputStreamReader(System.in, java.nio.charset.StandardCharsets.UTF_8))) {
                System.out.println("[控制台] 已就绪, 输入 /help 查看可用指令 (也可省略前缀 /)");
                String line;
                while (RUNNING && (line = br.readLine()) != null) {
                    String trimmed = line.trim();
                    if (trimmed.isEmpty()) continue;
                    try {
                        ConsoleCommandHandler.execute(trimmed);
                    } catch (Throwable err) {
                        // 控制台指令异常不得杀死读取线程(曾 /tp 触发生成异常 -> 控制台线程死亡)
                        System.err.println("[控制台] 指令执行异常: " + err);
                        err.printStackTrace();
                    }
                }
            } catch (java.io.IOException e) {
                System.out.println("[控制台] 输入读取结束: " + e.getMessage());
            }
        });
        t.setName("ConsoleReader");
        t.setDaemon(true);
        t.start();
    }

    // ── 【#102】`/tick` 支撑 ────────────────────────────────────────────────

    /** 建/重建时钟定时任务。 */
    private static void scheduleClockTask() {
        ScheduledFuture<?> f = clockFuture;
        if (f != null) f.cancel(false);
        clockFuture = scheduler.scheduleAtFixedRate(() -> {
            // ★ 冻结闸门（时钟侧额度由 clockAllowed 单独扣，见 TickController）
            if (!TickController.clockAllowed()) return;
            Runnable body = clockTask;
            if (body != null) body.run();
        }, 0, tickPeriodMs, TimeUnit.MILLISECONDS);
    }

    /** 建/重建世界 tick 定时任务。 */
    private static void scheduleWorldTask() {
        ScheduledExecutorService ex = worldTickScheduler;
        if (ex == null) return;
        ScheduledFuture<?> f = worldFuture;
        if (f != null) f.cancel(false);
        worldFuture = ex.scheduleAtFixedRate(() -> {
            // ★★★ 冻结闸门：原版 frozen 时整个游戏 tick 都不推进（时间/天气/实体全停）。
            long now = System.nanoTime();
            if (lastWorldStartNanos != 0) {
                TickStats.noteBehind(now - lastWorldStartNanos - (long) (tickPeriodMs * 1_000_000L));
            }
            lastWorldStartNanos = now;
            if (!TickController.beginTick()) return;
            Runnable body = worldTask;
            if (body == null) return;
            body.run();
            // `/tick sprint`：一次调度里补跑若干 tick（见 TickController 的"已知近似"说明）。
            for (int i = 0, n = TickController.drainSprint(TickController.SPRINT_BURST); i < n; i++) {
                body.run();
            }
        }, 0, tickPeriodMs, TimeUnit.MILLISECONDS);
    }

    /**
     * 【#102】`/tick rate <n>`：设置目标 tick 速率并重建两个定时任务。
     *
     * @return false = 超出原版范围 1..10000
     */
    public static boolean setTickRate(int rate) {
        if (!TickController.setRate(rate)) return false;
        tickPeriodMs = TickController.periodMs();
        TickStats.setPeriodMs(tickPeriodMs);
        scheduleClockTask();
        scheduleWorldTask();
        return true;
    }

    /** 当前主循环周期（毫秒）。 */
    public static long tickPeriodMs() { return tickPeriodMs; }

    /**
     * 【#100】睡觉跳夜时清天气（`/time set day` 后原版也会让雨尽快停）。
     *
     * <p>★ 本轮（#102）恢复 `Main.java` 时该方法被误删，按 #100 的设计重建：
     * 停雨 + 停雷 + 降雨强度归零 + 重置天气计时 + 向客户端补发 `game_state_change(2 = 结束降雨)`。
     */
    public static void clearWeatherForSleep() {
        boolean changed = isRaining || isThundering || rainTarget != 0.0;
        isRaining = false;
        isThundering = false;
        rainTarget = 0.0;
        rainLevel = 0.0;
        weatherTimer = 12000 + (int) (Math.random() * 156000);
        if (!changed) return;
        for (NetworkHandler player : NetworkHandler.players.values()) {
            if (player.ctx != null && player.ctx.channel().isActive()) {
                player.sendPacket(player.ctx, 0x26, pb -> {
                    pb.writeByte((byte) 2);   // 2 = end rain
                    pb.writeFloat(0.0f);
                });
            }
        }
    }

    /** 由控制台 /stop 调用：先刷盘玩家数据与全部脏区块，再关闭监听通道与线程池并退出。 */
    public static void stopServer() {
        System.out.println("[系统] 正在停止服务器...");
        RUNNING = false;
        try { NetworkHandler.saveAllOnlinePlayers(); } catch (Throwable ignored) {}
        try { WorldManager.saveAllLoadedChunks(); } catch (Throwable ignored) {}
        if (serverChannel != null) {
            try { serverChannel.close().sync(); } catch (Exception ignored) {}
            serverChannel = null;
        }
        if (bossGroup != null) bossGroup.shutdownGracefully();
        if (workerGroup != null) workerGroup.shutdownGracefully();
        scheduler.shutdownNow();
        new Thread(() -> {
            try { Thread.sleep(400); } catch (InterruptedException ignored) {}
            System.exit(0);
        }, "ShutdownExit").start();
    }
}
