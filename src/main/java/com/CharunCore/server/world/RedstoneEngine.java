package com.CharunCore.server.world;

import com.CharunCore.server.Main;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.entity.ArrowEntity;
import com.CharunCore.server.world.entity.EnderPearlEntity;
import com.CharunCore.server.world.entity.Entity;
import com.CharunCore.server.world.entity.EntityManager;
import com.CharunCore.server.world.entity.ItemEntity;
import com.CharunCore.server.world.entity.MobEntity;
import com.CharunCore.server.world.chunk.Chunk;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * 最基础红石引擎：
 *   拉杆 → 邻居更新 → 红石线传播 → 红石灯/红石火把
 *
 * 只处理：lever / redstone_wire / redstone_lamp / redstone_torch
 * 不处理：comparator / observer / piston / scheduled tick
 */
public class RedstoneEngine {

    // 线程安全的 TNT 爆炸调度器，避免使用 java.util.Timer 导致的内存泄漏
    private static final ScheduledExecutorService tntScheduler = Executors.newScheduledThreadPool(2);
    // 跟踪活跃的 TNT 爆炸定时任务，用于取消
    private static final ConcurrentHashMap<String, java.util.concurrent.ScheduledFuture<?>> activeTntTasks = new ConcurrentHashMap<>();

    // ── 维度上下文：红石引擎的方块读写与广播都按"当前处理维度"进行 ──
    // 用 ThreadLocal + 入口设置/恢复，内部私有方法零签名改动；TNT 调度线程须先捕获维度
    private static final ThreadLocal<DimensionType> CTX_DIM =
            ThreadLocal.withInitial(() -> DimensionType.OVERWORLD);

    private static DimensionType ctxDim() { return CTX_DIM.get(); }

    // 重入保护：onBlockChangedInner 内部 putState 会回调 setBlock->onBlockChanged，
    // 若已在更新中则直接返回，避免活塞/红石线自激导致的无限递归(StackOverflow)。
    private static final ThreadLocal<Boolean> IN_UPDATE =
            ThreadLocal.withInitial(() -> Boolean.FALSE);

    private static int getState(int x, int y, int z) {
        return WorldManager.getBlockState(CTX_DIM.get(), x, y, z);
    }

    private static void putState(int x, int y, int z, int s) {
        WorldManager.setBlock(CTX_DIM.get(), x, y, z, s);
    }

    /** 在指定维度上下文中执行 op，执行完恢复原维度（防跨调用泄漏） */
    private static void withDim(DimensionType dim, Runnable op) {
        DimensionType prev = CTX_DIM.get();
        CTX_DIM.set(dim);
        try { op.run(); }
        finally { CTX_DIM.set(prev); }
    }

    /** 方块改变时调用此方法触发邻居更新（默认主世界） */
    public static void onBlockChanged(int x, int y, int z) {
        onBlockChanged(DimensionType.OVERWORLD, x, y, z);
    }

    /** #34 区块加载后重评估红石: 扫描区块内红石灯/红石线并触发 onBlockChanged,
     *  使持久化的 lit/power 状态按当前信号源重新计算(曾只读回旧状态, 信号源已变
     *  但灯仍亮 -> "重进游戏红石灯还是不会熄灭")。 */
    public static void onChunkLoaded(DimensionType dim, int chunkX, int chunkZ) {
        Chunk c = WorldManager.getChunkCached(dim, chunkX, chunkZ);
        if (c == null) return;
        for (int sx = 0; sx < 16; sx++) {
            for (int sz = 0; sz < 16; sz++) {
                for (int y = dim.minY; y < dim.minY + dim.height; y++) {
                    int st = c.getBlock(sx, y, sz);
                    if (st == 0) continue;
                    String n = BlockStateHelper.getName(st);
                    if (n.equals("redstone_lamp") || n.equals("redstone_wire")
                            || n.equals("lever") || n.endsWith("_button")
                            || n.equals("redstone_torch") || n.equals("redstone_wall_torch")
                            || n.equals("repeater") || n.equals("comparator")
                            || n.equals("observer") || n.equals("pressure_plate")
                            || n.startsWith("weighted_pressure_plate")) {
                        onBlockChanged(dim, chunkX * 16 + sx, y, chunkZ * 16 + sz);
                    }
                }
            }
        }
    }

    /** 维度感知入口：在指定维度上下文中执行红石更新 */
    public static void onBlockChanged(DimensionType dim, int x, int y, int z) {
        if (IN_UPDATE.get()) return;
        withDim(dim, () -> {
            IN_UPDATE.set(Boolean.TRUE);
            try { onBlockChangedInner(x, y, z); }
            finally { IN_UPDATE.set(Boolean.FALSE); }
        });
    }

    private static void onBlockChangedInner(int x, int y, int z) {
        // 【核心修复】：使用 visited set 防止 BFS 重新访问已处理的位置
        // 避免红石线改变→再次触发 onBlockChanged→无限回调
        java.util.Set<Long> visited = new java.util.HashSet<>();
        // 本批涉及的红石线集合: BFS 后做多轮收敛重算(单次通过不保证 power 收敛,
        // 拆电源后长线衰减不彻底会残留"微弱信号"且落盘后重进仍在)。
        java.util.Set<Long> wirePositions = new java.util.HashSet<>();
        // #23 修复: 铁轨链也参与收敛重算。BFS 单次通过可能先处理链上轨、后处理相邻电源
        // (红石线), 导致轨读到旧 power -> 整链算成 false 只激活源相邻 1 根。收敛轮保证电源就绪后再定。
        java.util.Set<Long> railPositions = new java.util.HashSet<>();
        // #19 修复: 本批待执行的命令方块坐标集合(脉冲上升沿 / 重复方块供电时)。
        java.util.List<int[]> pendingCommandBlocks = new java.util.ArrayList<>();

        // 先更新该位置自身（如果是红石线，计算 power + 形状）
        int selfState = getState(x, y, z);
        if ("redstone_wire".equals(BlockStateHelper.getName(selfState))) {
            wirePositions.add(posKey(x, y, z));
            int newState = selfState;
            int power = calcWirePower(x, y, z);
            String curP = BlockStateHelper.getProp(selfState, "power");
            if (curP != null && !curP.equals(String.valueOf(power))) {
                newState = BlockStateHelper.withProp(newState, "power", String.valueOf(power));
            }
            for (String dir : new String[]{"north","south","east","west"}) {
                String conn = calcWireConnection(x, y, z, dir);
                String cur  = BlockStateHelper.getProp(newState, dir);
                if (!conn.equals(cur)) {
                    newState = BlockStateHelper.withProp(newState, dir, conn);
                }
            }
            if (newState != selfState) {
                putState(x, y, z, newState);
                NetworkHandler.broadcastBlockChange(ctxDim(), x, y, z, newState);
                // 红石粉 power/shape 变化不发破坏粒子(原版行为); 曾发 level_event 2001 导致每次激活都冒破坏粒子。
            }
        }

        // 阳光传感器：注册为需周期刷新器件，并按当前昼夜立即写入 power 属性
        if ("daylight_detector".equals(BlockStateHelper.getName(selfState))) {
            registerTracked(ctxDim(), x, y, z, "daylight_detector");
            int sig = daylightSignal(selfState);
            String curP = BlockStateHelper.getProp(selfState, "power");
            if (curP == null || !curP.equals(String.valueOf(sig))) {
                int ns = BlockStateHelper.withProp(selfState, "power", String.valueOf(sig));
                putState(x, y, z, ns);
                NetworkHandler.broadcastBlockChange(ctxDim(), x, y, z, ns);
            }
        }

        // 放置观察者/压力板时必须把"自身"登记进周期扫描集合。此前只有作为 BFS 邻居时才会
        // registerTracked, 于是新放的观察者不在集合内, 第一次正面变化只被当作基线记录,
        // 脉冲被整体漏掉(农场里"观察者放下去没反应"的根因)。
        String selfName = BlockStateHelper.getName(selfState);
        if ("observer".equals(selfName)
                || (selfName != null && selfName.endsWith("_pressure_plate"))) {
            registerTracked(ctxDim(), x, y, z, selfName);
        }

        // BFS 传播 (visited 去重防环; 深度上限 256 覆盖长红石线)
        Deque<int[]> queue = new ArrayDeque<>();
        queue.add(new int[]{x, y, z, 256});
        visited.add(posKey(x, y, z));

        while (!queue.isEmpty()) {
            int[] cur = queue.poll();
            int cx = cur[0], cy = cur[1], cz = cur[2], depth = cur[3];
            if (depth <= 0) continue;

            // ★★★【#56 修复】强充能要传**两跳**（原版 `updateNeighborsInFront`）：
            //   拉杆/按钮/压力板把某格强充能后，**那一格自己的邻居**也要重算
            //   ——"垫在方块上的火把/活塞/灯"才收得到电。
            //   旧实现只遍历变化源自己的 6 邻居；被充能的那格是石头、状态没变 ⇒ BFS 到此为止
            //   ⇒ 这类接法**全部失效**（用例 `timing` C 段实测火把根本不灭）。
            //   ★ 只对"依附关系明确"的族做、只把**那一格**入队（深度-1），
            //     不是"沿导体全场扩散"——后者在 #5 里试过会把全量回归拖到跑不完。
            {
                int[] tgt = strongTarget(cx, cy, cz, getState(cx, cy, cz));
                if (tgt != null) {
                    long tKey = posKey(tgt[0], tgt[1], tgt[2]);
                    if (visited.add(tKey)) queue.add(new int[]{tgt[0], tgt[1], tgt[2], depth - 1});
                }
            }

            // 【生电 F5】变化源自身也要重新评估一次。
            // 原实现只评估 6 个邻居 -> 刚放下的比较器/中继器/红石火把自身从不计算初始状态,
            // 于是"贴着满箱子的比较器放下去不输出"、"中继器放下去要等旁边变一次才工作"。
            // 原版 Block 放置后会对自己触发一次 neighborChanged, 语义等价。
            boolean origin = (cx == x && cy == y && cz == z);
            int[][] neighbors = origin
                ? new int[][]{{cx,cy,cz},
                              {cx+1,cy,cz},{cx-1,cy,cz},
                              {cx,cy+1,cz},{cx,cy-1,cz},
                              {cx,cy,cz+1},{cx,cy,cz-1}}
                : new int[][]{{cx+1,cy,cz},{cx-1,cy,cz},
                              {cx,cy+1,cz},{cx,cy-1,cz},
                              {cx,cy,cz+1},{cx,cy,cz-1}};

            for (int[] nb : neighbors) {
                int ns = getState(nb[0], nb[1], nb[2]);
                String name = BlockStateHelper.getName(ns);
                boolean changed = false;
                int newState = ns;

                if ("redstone_wire".equals(name)) {
                    // 收集线位置供 BFS 后收敛重算
                    wirePositions.add(posKey(nb[0], nb[1], nb[2]));
                    // 计算该wire应有的功率
                    int power = calcWirePower(nb[0], nb[1], nb[2]);
                    String cur_p = BlockStateHelper.getProp(ns, "power");
                    if (cur_p != null && !cur_p.equals(String.valueOf(power))) {
                        newState = BlockStateHelper.withProp(ns, "power", String.valueOf(power));
                        changed = true;
                    }
                    // 【新增】同步更新邻居红石线的形状
                    for (String dir : new String[]{"north","south","east","west"}) {
                        String conn = calcWireConnection(nb[0], nb[1], nb[2], dir);
                        String curConn = BlockStateHelper.getProp(newState, dir);
                        if (!conn.equals(curConn)) {
                            newState = BlockStateHelper.withProp(newState, dir, conn);
                            changed = true;
                        }
                    }
                } else if ("redstone_lamp".equals(name)) {
                    boolean shouldLit = receivesAnyPower(nb[0], nb[1], nb[2]);
                    String litStr = BlockStateHelper.getProp(ns, "lit");
                    boolean curLit = "true".equals(litStr);
                    if (curLit != shouldLit) {
                        newState = BlockStateHelper.withProp(ns, "lit", shouldLit ? "true" : "false");
                        changed = true;
                    }

                // ── 【新增】扩展红石受体 ─────────────────────────────────────
                } else if ("tnt".equals(name)) {
                    if (receivesAnyPower(nb[0], nb[1], nb[2])) {
                        primeTnt(ctxDim(), nb[0], nb[1], nb[2], 80);
                        continue;
                    }
                } else if ("powered_rail".equals(name) || "activator_rail".equals(name)) {
                    // #23 修复: 用链感知判定整条铁轨链是否被供电(而非仅直接电源),
                    // 否则 BFS 会把 propagateRailPower 激活的链上轨重新算回 false。
                    boolean powered = railChainPowered(nb[0], nb[1], nb[2], name);
                    String curP = BlockStateHelper.getProp(ns, "powered");
                    if ((powered && !"true".equals(curP)) || (!powered && "true".equals(curP))) {
                        newState = BlockStateHelper.withProp(ns, "powered", powered ? "true" : "false");
                        changed = true;
                    }
                    railPositions.add(posKey(nb[0], nb[1], nb[2]));
                } else if (name.endsWith("_door")) {
                    boolean powered = receivesAnyPower(nb[0], nb[1], nb[2]);
                    String curPowered = BlockStateHelper.getProp(ns, "powered");
                    if ((powered && !"true".equals(curPowered)) || (!powered && "true".equals(curPowered))) {
                        newState = BlockStateHelper.withProp(ns, "powered", powered ? "true" : "false");
                        newState = BlockStateHelper.withProp(newState, "open", powered ? "true" : "false");
                        changed = true;
                        // 同步门的另一半
                        String half = BlockStateHelper.getProp(ns, "half");
                        int otherY = "lower".equals(half) ? nb[1] + 1 : nb[1] - 1;
                        int otherState = getState(nb[0], otherY, nb[2]);
                        if (otherState != 0 && BlockStateHelper.getName(otherState).endsWith("_door")) {
                            int otherNew = BlockStateHelper.withProp(otherState, "powered", powered ? "true" : "false");
                            otherNew = BlockStateHelper.withProp(otherNew, "open", powered ? "true" : "false");
                            putState(nb[0], otherY, nb[2], otherNew);
                            NetworkHandler.broadcastBlockChange(ctxDim(), nb[0], otherY, nb[2], otherNew);
                        }
                    }
                } else if (name.endsWith("_trapdoor")) {
                    boolean powered = receivesAnyPower(nb[0], nb[1], nb[2]);
                    String curPowered = BlockStateHelper.getProp(ns, "powered");
                    if ((powered && !"true".equals(curPowered)) || (!powered && "true".equals(curPowered))) {
                        newState = BlockStateHelper.withProp(ns, "powered", powered ? "true" : "false");
                        newState = BlockStateHelper.withProp(newState, "open", powered ? "true" : "false");
                        changed = true;
                    }
                } else if ("note_block".equals(name)) {
                    boolean powered = receivesAnyPower(nb[0], nb[1], nb[2]);
                    String curP = BlockStateHelper.getProp(ns, "powered");
                    boolean wasPowered = "true".equals(curP);
                    if ((powered && !wasPowered)) {
                        // 上升沿：发出对应 instrument + note 的声音 (P8-#9)
                        playNote(nb[0], nb[1], nb[2], ns);
                    }
                    if ((powered && !wasPowered) || (!powered && wasPowered)) {
                        newState = BlockStateHelper.withProp(ns, "powered", powered ? "true" : "false");
                        changed = true;
                    }
                } else if ("dispenser".equals(name) || "dropper".equals(name)) {
                    boolean powered = receivesAnyPowerQC(nb[0], nb[1], nb[2]);
                    String curP = BlockStateHelper.getProp(ns, "triggered");
                    if ((powered && !"true".equals(curP)) || (!powered && "true".equals(curP))) {
                        newState = BlockStateHelper.withProp(ns, "triggered", powered ? "true" : "false");
                        changed = true;
                        // 上升沿: 延迟 2 tick 触发发射(原版 MinersPiston... 即 DispenserBlock
                        // 的延迟是 2 游戏刻)。立即触发会让"观察者→发射器"这类脉冲时序与原版不一致。
                        if (powered && !"true".equals(curP)) {
                            scheduledUpdates.add(new ScheduledUpdate(ctxDim(),
                                posKey(nb[0], nb[1], nb[2]), nb[0], nb[1], nb[2],
                                com.CharunCore.server.Main.worldAge + 2, "dispenser",
                                "dropper".equals(name)));
                        }
                    }
                } else if ("hopper".equals(name)) {
                    boolean powered = receivesAnyPower(nb[0], nb[1], nb[2]);
                    boolean curEnabled = !"false".equals(BlockStateHelper.getProp(ns, "enabled"));
                    boolean newEnabled = !powered;
                    if (newEnabled != curEnabled) {
                        newState = BlockStateHelper.withProp(ns, "enabled", newEnabled ? "true" : "false");
                        changed = true;
                    }
                } else if ("piston".equals(name) || "sticky_piston".equals(name)) {
                    boolean powered = receivesAnyPowerQC(nb[0], nb[1], nb[2]);
                    String curP = BlockStateHelper.getProp(ns, "extended");
                    boolean wasExtended = "true".equals(curP);
                    if (powered && !wasExtended) {
                        // 障碍顶住时 extendPiston 返回 false → 不置 extended, 活塞保持收缩
                        if (extendPiston(nb[0], nb[1], nb[2], ns, name.equals("sticky_piston"))) {
                            newState = BlockStateHelper.withProp(ns, "extended", "true");
                            changed = true;
                        }
                    } else if (!powered && wasExtended) {
                        newState = BlockStateHelper.withProp(ns, "extended", "false");
                        changed = true;
                        // 缩回：移除 piston_head
                        retractPiston(nb[0], nb[1], nb[2], ns);
                    }
                } else if (name.startsWith("redstone_torch") || name.startsWith("redstone_wall_torch")) {
                    // 红石火把反转：附着方块通电则熄灭，断电则点亮（实现 NOT 逻辑）
                    // ★【#5 修复】旧条件 `if (powered != lit)` **方向写反**：
                    //   powered=true, lit=true（该灭却不灭）⇒ `true != true` = false ⇒ 不更新，
                    //   即"只在已经正确时才动手"，等于永远不改（红石块上的火把根本不灭）。
                    //   正确写法与下方 #34 收敛回扫一致：wantLit = !powered。
                    // ★★【#56 修复】原版火把**不当场翻转**：`neighborChanged` 之后由
                    //   `scheduleTick(pos, this, 2)` 在 **2 游戏刻**后才翻（这也是"火把延迟"
                    //   这个红石基本常数的来源）。旧实现当场改 ⇒ 所有火把电路的延迟少 2 刻，
                    //   时钟周期/脉冲宽度全错。改为调度，翻转动作交给 applyTorch。
                    boolean powered = torchSupportPowered(nb[0], nb[1], nb[2], ns);
                    boolean wantLit = !powered;
                    boolean lit = "true".equals(BlockStateHelper.getProp(ns, "lit"));
                    if (wantLit != lit) {
                        long tkey = posKey(nb[0], nb[1], nb[2]);
                        scheduledUpdates.add(new ScheduledUpdate(ctxDim(), tkey,
                                nb[0], nb[1], nb[2], Main.worldAge + 2, "torch", wantLit));
                    }
                } else if (name.equals("redstone_block")) {
                    // 红石块是恒定电源, 自身不变化, 由 calcWirePower/receivesAnyPower 提供 15 信号
                } else if (name.equals("comparator")) {
                    int cs = updateComparatorState(nb[0], nb[1], nb[2], ns);
                    if (cs != -1) {
                        // 原版: 比较器有 1 tick (2 游戏刻) 延迟
                        boolean wantLit = "true".equals(BlockStateHelper.getProp(cs, "powered"));
                        long due = Main.worldAge + 2L;
                        long ckey = posKey(nb[0], nb[1], nb[2]);
                        scheduledUpdates.add(new ScheduledUpdate(ctxDim(), ckey,
                            nb[0], nb[1], nb[2], due, "comparator", wantLit));
                    }
                } else if (name.equals("repeater")) {
                    updateRepeater(nb[0], nb[1], nb[2], ns);
                } else if (name.equals("observer")) {
                    registerTracked(ctxDim(), nb[0], nb[1], nb[2], name);
                } else if (name.equals("pressure_plate") || name.startsWith("weighted_pressure_plate") || name.endsWith("_pressure_plate")) {
                    registerTracked(ctxDim(), nb[0], nb[1], nb[2], name);
                } else if ("daylight_detector".equals(name)) {
                    registerTracked(ctxDim(), nb[0], nb[1], nb[2], name);
                } else if ("command_block".equals(name) || "chain_command_block".equals(name)
                        || "repeating_command_block".equals(name)) {
                    // #19 修复: 命令方块被红石激活时执行其命令。原无任何执行路径 ->
                    // 红石信号不触发。脉冲方块(impulse)在上升沿执行; 重复方块(repeating)每 tick
                    // 供电时执行(tick 中处理); 连锁方块(chain)在同一次激活波中被相邻已执行方块触发。
                    boolean powered = receivesAnyPower(nb[0], nb[1], nb[2]);
                    String curP = BlockStateHelper.getProp(ns, "powered");
                    boolean wasPowered = "true".equals(curP);
                    if (powered != wasPowered) {
                        newState = BlockStateHelper.withProp(ns, "powered", powered ? "true" : "false");
                        changed = true;
                    }
                    long cbKey = posKey(nb[0], nb[1], nb[2]);
                    // Bug19: "始终激活"(auto) 的循环方块无红石也每刻执行(原版 Always Active)。
                    ContainerStore.CommandBlockData cbData = ContainerStore.peekCommandBlock(
                        new ContainerStore.Pos(ctxDim(), nb[0], nb[1], nb[2]));
                    boolean alwaysActive = cbData != null && cbData.auto;
                    // 重复方块供电或始终激活 -> 加入 tick 跟踪; 否则移除。
                    if ("repeating_command_block".equals(name)) {
                        if (powered || alwaysActive) trackedCommandBlocks.get(ctxDim()).add(cbKey);
                        else trackedCommandBlocks.get(ctxDim()).remove(cbKey);
                    }
                    // 记录待执行: 脉冲方块上升沿; 重复方块供电/始终激活时(每 tick 由 tick 处理, 这里首 tick 也触发)。
                    if (powered && !wasPowered && "command_block".equals(name)) {
                        pendingCommandBlocks.add(new int[]{nb[0], nb[1], nb[2]});
                    } else if ("repeating_command_block".equals(name) && (powered || alwaysActive)) {
                        pendingCommandBlocks.add(new int[]{nb[0], nb[1], nb[2]});
                    }
                }

                if (changed) {
                    putState(nb[0], nb[1], nb[2], newState);
                    NetworkHandler.broadcastBlockChange(ctxDim(), nb[0], nb[1], nb[2], newState);
                    long nbKey = posKey(nb[0], nb[1], nb[2]);
                    if (visited.add(nbKey)) {
                        queue.add(new int[]{nb[0], nb[1], nb[2], depth - 1});
                    }
                }

                // 【#5 待办】导体 BFS 扩散已回退：见 bug.md #5 的说明。
                // 实测：任何形式的"沿导体扩散"都会让全场方块更新的代价显著上升
                // （全量回归从 <560s 掉到跑不完 / 26 用例只完成 4 个），
                // 因为竞技场与地表整片石头都是导体。需要先做"按变化源定向"的窄化
                // （例如只在电源的**附着方块/指向方块**的邻居上重算）才能安全启用。
            }

            // #16 修复: 红石粉上/下台阶连接时, BFS 只访问 6 邻居, 台阶对角处的线(1 格上/下 + 1 格水平)
            // 永远进不了队列 -> "视觉连上了(形状属性正确)但功率不传播/不激活"。这里把与当前线
            // 呈阶梯对角连接的红石线也加入 BFS, 使其功率被重算。
            if ("redstone_wire".equals(BlockStateHelper.getName(getState(cx, cy, cz)))) {
                int[][] diag = {
                    {1,0,0,-1},{-1,0,0,-1},{0,0,1,-1},{0,0,-1,-1},
                    {1,0,0,1},{-1,0,0,1},{0,0,1,1},{0,0,-1,1}
                };
                for (int[] dg : diag) {
                    int hx = cx + dg[0], hz = cz + dg[2];
                    int vy = cy + dg[3];
                    int vSide = getState(hx, cy, hz);
                    String vsName = BlockStateHelper.getName(vSide);
                    boolean pass = dg[3] < 0
                        ? (vSide == 0 || "air".equals(vsName) || BlockStateHelper.isReplaceable(vsName))
                        : (vSide != 0 && !"air".equals(vsName));
                    if (!pass) continue;
                    int vState = getState(hx, vy, hz);
                    if (!"redstone_wire".equals(BlockStateHelper.getName(vState))) continue;
                    long dk = posKey(hx, vy, hz);
                    if (visited.add(dk)) {
                        wirePositions.add(dk);
                        queue.add(new int[]{hx, vy, hz, depth - 1});
                    }
                }
            }
        }

        // 红石线网络收敛: BFS 单次通过不保证 power 收敛(A 先算时读到邻居 B 旧值, B 再降但 A 不重算),
        // 拆电源后长线残留偏高的"微弱信号"且随区块落盘。反复重算涉及线直到稳定(原版同样迭代收敛)。
        if (!wirePositions.isEmpty()) {
            for (int round = 0; round < 32; round++) {
                boolean anyChange = false;
                for (Long wk : wirePositions) {
                    int wx = keyX(wk), wy = keyY(wk), wz = keyZ(wk);
                    int ws = getState(wx, wy, wz);
                    if (!"redstone_wire".equals(BlockStateHelper.getName(ws))) continue;
                    int pw = calcWirePower(wx, wy, wz);
                    String cp = BlockStateHelper.getProp(ws, "power");
                    if (cp != null && !cp.equals(String.valueOf(pw))) {
                        int ns2 = BlockStateHelper.withProp(ws, "power", String.valueOf(pw));
                        putState(wx, wy, wz, ns2);
                        NetworkHandler.broadcastBlockChange(ctxDim(), wx, wy, wz, ns2);
                        anyChange = true;
                    }
                }
                if (!anyChange) break;
            }
            // #23 修复: 铁轨链收敛。与红石线同理, 单轮 BFS 可能让链上轨读到未就绪的电源 power,
            // 整链被算 false。反复重算所有链上轨直到稳定(原版铁轨链最长 8+1+8=17 格)。
            for (int round = 0; round < 32; round++) {
                boolean anyRailChange = false;
                for (Long rk : java.util.List.copyOf(railPositions)) {
                    int rx = keyX(rk), ry = keyY(rk), rz = keyZ(rk);
                    int rs = getState(rx, ry, rz);
                    String rn = BlockStateHelper.getName(rs);
                    if (!"powered_rail".equals(rn) && !"activator_rail".equals(rn)) continue;
                    boolean powered = railChainPowered(rx, ry, rz, rn);
                    String curP = BlockStateHelper.getProp(rs, "powered");
                    boolean curTrue = "true".equals(curP);
                    if (powered != curTrue) {
                        int nsR = BlockStateHelper.withProp(rs, "powered", powered ? "true" : "false");
                        putState(rx, ry, rz, nsR);
                        NetworkHandler.broadcastBlockChange(ctxDim(), rx, ry, rz, nsR);
                        anyRailChange = true;
                    }
                }
                if (!anyRailChange) break;
            }
            // #34 修复: 收敛后线 power 已降, 但 BFS 早前处理灯时读到旧值(灯保持亮);
            // 重新检查所有线相邻的红石灯/火把/活塞等受体, 否则"信号消失灯不灭"。
            java.util.Set<Long> lampChecked = new java.util.HashSet<>();
            for (Long wk : wirePositions) {
                int wx = keyX(wk), wy = keyY(wk), wz = keyZ(wk);
                int[][] lampNb = {
                    {wx+1,wy,wz},{wx-1,wy,wz},{wx,wy+1,wz},{wx,wy-1,wz},
                    {wx,wy,wz+1},{wx,wy,wz-1}
                };
                for (int[] lb : lampNb) {
                    long lk = posKey(lb[0], lb[1], lb[2]);
                    if (!lampChecked.add(lk)) continue;
                    int ls = getState(lb[0], lb[1], lb[2]);
                    String ln = BlockStateHelper.getName(ls);
                    if (ln == null) continue;
                    if ("redstone_lamp".equals(ln)) {
                        boolean shouldLit = receivesAnyPower(lb[0], lb[1], lb[2]);
                        String curLit = BlockStateHelper.getProp(ls, "lit");
                        if (!String.valueOf(shouldLit).equals(curLit)) {
                            int ns3 = BlockStateHelper.withProp(ls, "lit", String.valueOf(shouldLit));
                            putState(lb[0], lb[1], lb[2], ns3);
                            NetworkHandler.broadcastBlockChange(ctxDim(), lb[0], lb[1], lb[2], ns3);
                            onBlockChanged(ctxDim(), lb[0], lb[1], lb[2]);
                        }
                    } else if (ln.startsWith("redstone_torch")) {
                        boolean powered = torchSupportPowered(lb[0], lb[1], lb[2], ls);
                        String curLit2 = BlockStateHelper.getProp(ls, "lit");
                        if (!String.valueOf(!powered).equals(curLit2)) {
                            int ns4 = BlockStateHelper.withProp(ls, "lit", String.valueOf(!powered));
                            putState(lb[0], lb[1], lb[2], ns4);
                            NetworkHandler.broadcastBlockChange(ctxDim(), lb[0], lb[1], lb[2], ns4);
                            onBlockChanged(ctxDim(), lb[0], lb[1], lb[2]);
                        }
                    } else if ("repeater".equals(ln)) {
                        // #21 修复: 收敛后输入线 power 已降, 但 BFS 期间 updateRepeater 读到旧值
                        // 没有调度熄灭 -> "信号消失时离信号最近的中继器仍一直释放信号, 打掉才恢复"。
                        // 在此按收敛后的输入重估, 需要变化时立即调度 applyRepeater。
                        String facing = BlockStateHelper.getProp(ls, "facing");
                        int[] back = facingOffset(facing);
                        int in = inputLevelAt(lb[0] + back[0], lb[1] + back[1], lb[2] + back[2]);   // #59: facing=输入侧
                        boolean wantLit = in > 0;
                        boolean lit = "true".equals(BlockStateHelper.getProp(ls, "powered"));
                        boolean locked = isRepeaterLocked(lb[0], lb[1], lb[2], ls);
                        if (!locked && wantLit != lit) {
                            int delay = 1;
                            String ds = BlockStateHelper.getProp(ls, "delay");
                            if (ds != null) { try { delay = Integer.parseInt(ds); } catch (Exception ignored) {} }
                            if (delay < 1) delay = 1;
                            if (delay > 4) delay = 4;
                            long due = Main.worldAge + delay * 2L;
                            scheduledUpdates.add(new ScheduledUpdate(ctxDim(), lk, lb[0], lb[1], lb[2], due, "repeater", wantLit));
                        }
                    } else if ("comparator".equals(ln)) {
                        int cs = updateComparatorState(lb[0], lb[1], lb[2], ls);
                        if (cs != -1) {
                            boolean wantLit = "true".equals(BlockStateHelper.getProp(cs, "powered"));
                            long due = Main.worldAge + 2L;
                            scheduledUpdates.add(new ScheduledUpdate(ctxDim(), lk, lb[0], lb[1], lb[2], due, "comparator", wantLit));
                        }
                    }
                }
            }
        }
        // #19 修复: 执行本批待触发的命令方块(脉冲上升沿 / 重复方块供电)。先执行脉冲/重复,
        // 再以"相邻有方块刚执行"为条件执行连锁方块(最多两轮, 链式传播)。
        if (!pendingCommandBlocks.isEmpty()) {
            java.util.List<int[]> executedThisPass = new java.util.ArrayList<>();
            for (int[] p : pendingCommandBlocks) {
                if (executeCommandBlock(p[0], p[1], p[2])) executedThisPass.add(p);
            }
            // 连锁方块: 供电且相邻(沿 facing 方向)有方块刚执行则触发。
            for (int pass = 0; pass < 2; pass++) {
                java.util.List<int[]> chainNext = new java.util.ArrayList<>();
                // 遍历本批已执行方块周围的 chain 类型
                for (int[] ep : executedThisPass) {
                    // 检查 ep 周围的 chain 方块
                    int[][] around = {{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
                    for (int[] d : around) {
                        int cx = ep[0] + d[0], cy = ep[1] + d[1], cz = ep[2] + d[2];
                        int cs = getState(cx, cy, cz);
                        if (!"chain_command_block".equals(BlockStateHelper.getName(cs))) continue;
                        if (!"true".equals(BlockStateHelper.getProp(cs, "powered"))) continue;
                        if (executeCommandBlock(cx, cy, cz)) chainNext.add(new int[]{cx, cy, cz});
                    }
                }
                if (chainNext.isEmpty()) break;
                executedThisPass = chainNext;
            }
        }
    }

    /** #19 执行单个命令方块的命令(以控制台身份)。返回是否成功执行(命令非空)。 */
    private static boolean executeCommandBlock(int x, int y, int z) {
        try {
            ContainerStore.Pos p = new ContainerStore.Pos(ctxDim(), x, y, z);
            ContainerStore.CommandBlockData cbd = ContainerStore.peekCommandBlock(p);
            String cmd = cbd != null ? cbd.command : null;
            if (cmd == null || cmd.isBlank()) {
                // 重启后内存无 CommandBlockData -> 从区块 BE 的 Command 回读(原直接放弃 -> 无法激活)。
                com.CharunCore.server.world.chunk.Chunk ch =
                    WorldManager.getChunk(ctxDim(), x >> 4, z >> 4);
                if (ch != null) {
                    org.cloudburstmc.nbt.NbtMap be = ch.getBlockEntity(x & 15, y, z & 15);
                    if (be != null && be.containsKey("Command")) {
                        cmd = be.getString("Command", "");
                        if (!cmd.isBlank()) {
                            ContainerStore.CommandBlockData loaded = ContainerStore.commandBlock(p);
                            loaded.command = cmd;
                            String cbName = BlockStateHelper.getName(getState(x, y, z));
                            loaded.mode = "chain_command_block".equals(cbName) ? 1
                                : "repeating_command_block".equals(cbName) ? 2 : 0;
                            cbd = loaded;
                        }
                    }
                }
            }
            if (cbd == null || cmd == null || cmd.isBlank()) return false;
            com.CharunCore.server.plugin.Server.get().dispatchCommand(cmd);
            if (cbd.trackOutput) cbd.lastOutput = "[OK] " + cmd;
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 曾用 propagateRailPower 单独把链上轨置 powered=true, 但 BFS 随后用 receivesAnyPower(仅直接电源)
     * 把它们重新算回 false -> 一个红石信号只激活 1 根铁轨。现改为链感知判定: 去源后整链一起熄灭。
     */
    private static boolean railChainPowered(int x, int y, int z, String railName) {
        if (receivesAnyPower(x, y, z)) return true;
        // Bug23: 按"形状"连接传播(原版 RailState 连接语义, 含斜坡升降),
        // 单侧最长 8 格(8+源+8=17)。曾只沿 4 水平方向扫同层 -> 斜坡链断开。
        for (int[] d : railConnectedDirs(x, y, z)) {
            int px = x, py = y, pz = z;
            int dx = d[0], dy = d[1], dz = d[2];
            for (int i = 0; i < 8; i++) {
                px += dx; py += dy; pz += dz;
                int s = getState(px, py, pz);
                if (!railName.equals(BlockStateHelper.getName(s))) break;
                if (receivesAnyPower(px, py, pz)) return true;
                int[] nd = railForwardDir(px, py, pz, dx, dy, dz);
                dx = nd[0]; dy = nd[1]; dz = nd[2];
            }
        }
        return false;
    }

    /** 由铁轨 shape 属性给出两个延伸方向的 (dx,dy,dz)。未知形状按直线处理。 */
    private static int[][] railConnectedDirs(int x, int y, int z) {
        String shape = BlockStateHelper.getProp(getState(x, y, z), "shape");
        if (shape == null) return new int[][]{{1,0,0},{-1,0,0}};
        return switch (shape) {
            case "north_south"      -> new int[][]{{0,0,-1},{0,0,1}};
            case "east_west"        -> new int[][]{{1,0,0},{-1,0,0}};
            case "ascending_north"  -> new int[][]{{0,1,-1},{0,0,1}}; // 北端高一级
            case "ascending_south"  -> new int[][]{{0,0,-1},{0,1,1}};
            case "ascending_east"   -> new int[][]{{1,1,0},{-1,0,0}};
            case "ascending_west"   -> new int[][]{{1,0,0},{-1,1,0}};
            default                 -> new int[][]{{1,0,0},{-1,0,0}};
        };
    }

    /** 沿来向进入 (x,y,z) 的轨后, 取该轨另一端的延伸方向。 */
    private static int[] railForwardDir(int x, int y, int z, int fdx, int fdy, int fdz) {
        for (int[] d : railConnectedDirs(x, y, z)) {
            if (d[0] == -fdx && d[1] == -fdy && d[2] == -fdz) continue;
            return d;
        }
        return new int[]{fdx, fdy, fdz};
    }

    /**
     * 计算 (x,y,z) 处红石线应有的功率。
     * 取所有邻居朝本方块输出的信号等级；红石线之间衰减 1。 (P8-#1 统一走方向性输出)
     * #24 修复: 除 6 直接邻居外, 还须检查经"水平邻居空气格下方"连接的下降线, 以及经
     * "水平邻居实体方块上方"连接的爬升线 —— 否则垂直布置的红石粉"连上了也不激活"
     * (B 在 (1,y-1) 经空气格 (1,y) 与 A 相连, 但 B 不是 A 的直接邻居)。
     */
    private static int calcWirePower(int x, int y, int z) {
        int max = 0;
        int[][] neighbors = {
                {x+1,y,z},{x-1,y,z},{x,y,z+1},{x,y,z-1}, {x,y+1,z}, {x,y-1,z}
        };
        for (int[] nb : neighbors) {
            // ★ #5: 导体感知版 —— 邻接的"被强充能实心方块"要给线供 15（原版 getBestNeighborSignal）
            int lvl = signalFromBlock(nb[0], nb[1], nb[2], x, y, z);
            if (lvl <= 0) continue;
            String nn = BlockStateHelper.getName(getState(nb[0], nb[1], nb[2]));
            if ("redstone_wire".equals(nn)) lvl = lvl - 1; // 线到线衰减；被充能方块不衰减
            max = Math.max(max, lvl);
        }
        // 下降连接: 水平邻居是空气, 其下方有红石线(本线经该格连接到低一格的线)。
        // 爬升连接: 水平邻居是实体方块, 其上方有红石线(本线经该格连接到高一格的线)。
        int[][] diag = {
                {1,0,0,-1},{-1,0,0,-1},{0,0,1,-1},{0,0,-1,-1},
                {1,0,0,1},{-1,0,0,1},{0,0,1,1},{0,0,-1,1}
        };
        for (int[] d : diag) {
            int hx = x + d[0], hy = y, hz = z + d[2];
            int vy = y + d[3];
            int vState = getState(hx, vy, hz);
            String vn = BlockStateHelper.getName(vState);
            if (!"redstone_wire".equals(vn)) continue;
            int vSide = getState(hx, y, hz);
            String vsName = BlockStateHelper.getName(vSide);
            boolean pass = d[3] < 0
                ? (vSide == 0 || "air".equals(vsName) || BlockStateHelper.isReplaceable(vsName))
                : (vSide != 0 && !"air".equals(vsName)); // 爬升需实体方块垫脚
            if (!pass) continue;
            int lvl = neighborOutputTo(hx, vy, hz, x, y, z);
            if (lvl <= 0) continue;
            lvl = lvl - 1; // 线到线衰减
            max = Math.max(max, lvl);
        }
        return Math.max(0, max);
    }

    /** 该物品名是否有同名可放置方块(且不是流体/火这类不能被发射器放出的东西)。 */
    private static boolean dispenserIsBlockItem(String itemName) {
        if (itemName == null) return false;
        switch (itemName) {
            case "water", "lava", "fire", "air", "cave_air", "void_air":
                return false;
            default: { }
        }
        return BlockStateHelper.getDefault(itemName) != 0;
    }

    /** 目标位置是否可被放置(空气或可替换方块, 如草/雪片/水)。 */
    private static boolean dispenserPlaceableAt(DimensionType dim, int x, int y, int z) {
        int st = WorldManager.getBlockStateCached(dim, x, y, z);
        if (st == 0) return true;
        String n = BlockStateHelper.getName(st);
        return n != null && BlockStateHelper.isReplaceable(n);
    }

    /** 发射器放下方块: 写区块 + 广播 + 红石重评。 */
    private static void placeFromDispenser(DimensionType dim, int x, int y, int z, String itemName) {
        int state = BlockStateHelper.getDefault(itemName);
        if (state == 0) return;
        WorldManager.setBlock(dim, x, y, z, state);
        NetworkHandler.broadcastBlockChange(dim, x, y, z, state);
        onBlockChanged(dim, x, y, z);
        NetworkHandler.broadcastSoundAt(dim, x + 0.5, y + 0.5, z + 0.5,
            "minecraft:block.stone.place", 1.0f, 1.0f);
    }

    /** 抛出一个物品实体(原版发射器对"不能发射的东西"的行为)。 */
    private static void spawnDispensedItem(DimensionType dim, int bx, int by, int bz,
                                           double px, double py, double pz, int itemId,
                                           double dx, double dy, double dz) {
        ItemEntity drop = new ItemEntity(EntityManager.allocateId(), px, py, pz, itemId, 1);
        drop.dim = dim;
        drop.vx = dx * 0.3;
        drop.vy = dy * 0.3 + 0.12;
        drop.vz = dz * 0.3;
        drop.pickupDelay = 10;
        EntityManager.addEntity(drop);
    }


    private static final java.util.Random DISPENSE_RNG = new java.util.Random();

    /**
     * 发射器/投掷器触发：从 9 槽中取一个非空物品执行对应行为。
     * 在 server 主线程执行（红石更新可能在调度线程），避免跨线程改世界。
     */
    private static void dispenseFrom(DimensionType dim, int x, int y, int z, boolean isDropper) {
        try {
            ContainerStore.Pos p = new ContainerStore.Pos(dim, x, y, z);
            ContainerStore.DispenserData d = ContainerStore.dispenser(p);
            // 原版从非空槽中等概率随机取一件; 曾固定取第一个非空槽
            // -> 混料投掷器永远只清空 0 号槽, 分拣线行为完全不对。
            java.util.List<Integer> filled = new java.util.ArrayList<>();
            for (int i = 0; i < 9; i++) {
                if (d.slots[i * 2] > 0 && d.slots[i * 2 + 1] > 0) filled.add(i);
            }
            if (filled.isEmpty()) return;
            int slot = filled.get(DISPENSE_RNG.nextInt(filled.size()));
            int itemId = d.slots[slot * 2];
            String itemName = BlockManager.itemIdToName(itemId);
            if (itemName == null) return;

            // 朝向与前方输出位置
            int st = WorldManager.getBlockState(dim, x, y, z);
            String facing = BlockStateHelper.getProp(st, "facing");
            double dx, dy, dz;
            switch (facing) {
                case "up"    -> { dx = 0;  dy = 1;  dz = 0; }
                case "down"  -> { dx = 0;  dy = -1; dz = 0; }
                case "north" -> { dx = 0;  dy = 0;  dz = -1; }
                case "south" -> { dx = 0;  dy = 0;  dz = 1; }
                case "east"  -> { dx = 1;  dy = 0;  dz = 0; }
                case "west"  -> { dx = -1; dy = 0;  dz = 0; }
                default      -> { dx = 0;  dy = 0;  dz = 0; }
            }
            double px = x + 0.5 + dx * 0.7;
            double py = y + 0.5 + dy * 0.7;
            double pz = z + 0.5 + dz * 0.7;

            // 投掷器: 前方是容器时直接注入 —— 自动分拣器/熔炉供料线的核心机制, 此前完全缺失
            // (投掷器只会往地上丢物品实体)。朝向向量为 0 时必须跳过, 否则会注入自身。
            if (isDropper && (dx != 0 || dy != 0 || dz != 0)) {
                ContainerStore.Pos tgt = new ContainerStore.Pos(dim,
                    x + (int) Math.round(dx), y + (int) Math.round(dy), z + (int) Math.round(dz));
                if (ContainerStore.canAcceptAt(tgt, itemId)
                        && ContainerStore.insertOneAt(tgt, itemId, d.meta, slot)) {
                    d.slots[slot * 2 + 1]--;
                    if (d.slots[slot * 2 + 1] <= 0) {
                        d.slots[slot * 2] = 0; d.slots[slot * 2 + 1] = 0; d.meta.clear(slot);
                    }
                    d.version++;
                    ContainerStore.persistDispenser(p);
                    NetworkHandler.broadcastContainerUpdate(tgt);
                    return;
                }
            }

            // 取出一个
            d.slots[slot * 2 + 1]--;
            if (d.slots[slot * 2 + 1] <= 0) { d.slots[slot * 2] = 0; d.slots[slot * 2 + 1] = 0; }
            d.version++;
            ContainerStore.persistDispenser(p);

            if (itemName.equals("arrow")) {
                ArrowEntity arrow = new ArrowEntity(EntityManager.allocateId(), px, py, pz,
                    dx * 1.2, dy * 1.2 + 0.1, dz * 1.2, (NetworkHandler) null);
                arrow.dim = dim;
                EntityManager.addEntity(arrow);
            } else if (itemName.equals("ender_pearl")) {
                EnderPearlEntity pearl = new EnderPearlEntity(EntityManager.allocateId(), px, py, pz,
                    dx * 1.2, dy * 1.2 + 0.1, dz * 1.2, null);
                pearl.dim = dim;
                EntityManager.addEntity(pearl);
            } else if (itemName.endsWith("_spawn_egg")) {
                String mob = itemName.substring(0, itemName.length() - "_spawn_egg".length());
                MobEntity m = new MobEntity(EntityManager.allocateId(), mob, px, py, pz);
                m.dim = dim;
                EntityManager.addEntity(m);
            } else if (itemName.equals("water_bucket") || itemName.equals("lava_bucket")) {
                int fx = x + (int) Math.round(dx), fy = y + (int) Math.round(dy), fz = z + (int) Math.round(dz);
                boolean isWater = itemName.equals("water_bucket");
                // 原版: 水/岩浆桶先灭火(前方是火则浇掉并退还桶), 否则才放流体
                if (isWater && "fire".equals(
                        BlockStateHelper.getName(WorldManager.getBlockState(dim, fx, fy, fz)))) {
                    WorldManager.setBlock(dim, fx, fy, fz, 0);
                    NetworkHandler.broadcastBlockChange(dim, fx, fy, fz, 0);
                    for (int[] n : new int[][]{{1,0,0},{-1,0,0},{0,0,1},{0,0,-1},{0,1,0}}) {
                        int nx = fx + n[0], ny = fy + n[1], nz = fz + n[2];
                        if ("fire".equals(BlockStateHelper.getName(
                                WorldManager.getBlockStateCached(dim, nx, ny, nz)))) {
                            WorldManager.setBlock(dim, nx, ny, nz, 0);
                            NetworkHandler.broadcastBlockChange(dim, nx, ny, nz, 0);
                        }
                    }
                    addItemToDispenser(d, BlockManager.getItemIdByName("bucket"), 1);
                } else {
                    String fluid = isWater ? "water" : "lava";
                    int fstate = BlockStateHelper.getDefault(fluid);
                    if (fstate > 0) {
                        WorldManager.setBlock(dim, fx, fy, fz, fstate);
                        NetworkHandler.broadcastBlockChange(dim, fx, fy, fz, fstate);
                    }
                    addItemToDispenser(d, BlockManager.getItemIdByName("bucket"), 1);
                }
                if (isWater) {
                    NetworkHandler.broadcastSoundAt(dim, fx + 0.5, fy + 0.5, fz + 0.5,
                        "minecraft:entity.generic.extinguish_fire", 1.0f, 1.0f);
                }
            } else if (!isDropper && itemName.equals("bone_meal")) {
                // 骨粉催熟: 自动树场/作物机的核心, 此前发射器完全没有这条分支
                int fx = x + (int) Math.round(dx), fy = y + (int) Math.round(dy), fz = z + (int) Math.round(dz);
                com.CharunCore.server.world.RandomTickEngine.applyBoneMeal(dim, fx, fy, fz);
            } else if (!isDropper && itemName.endsWith("_sapling")) {
                int fx = x + (int) Math.round(dx), fy = y + (int) Math.round(dy), fz = z + (int) Math.round(dz);
                if (dispenserPlaceableAt(dim, fx, fy, fz)) {
                    placeFromDispenser(dim, fx, fy, fz, itemName);
                }
            } else if (!isDropper && dispenserIsBlockItem(itemName)) {
                // 放置方块(自动铺路/刷石机补位/玻璃器等); 仅当目标是空气或可替换方块
                int fx = x + (int) Math.round(dx), fy = y + (int) Math.round(dy), fz = z + (int) Math.round(dz);
                if (dispenserPlaceableAt(dim, fx, fy, fz) && !itemName.contains("_bucket")
                        && !itemName.contains("_boat") && !itemName.contains("_minecart")) {
                    placeFromDispenser(dim, fx, fy, fz, itemName);
                } else {
                    spawnDispensedItem(dim, x, y, z, px, py, pz, itemId, dx, dy, dz);
                }
            } else {
                // 通用：朝向前方以一定初速抛出物品实体 (投掷器偏向下落)
                ItemEntity drop = new ItemEntity(EntityManager.allocateId(), px, py, pz, itemId, 1);
                drop.dim = dim;
                drop.vx = dx * 0.3;
                drop.vy = dy * 0.3 + (isDropper ? -0.05 : 0.12);
                drop.vz = dz * 0.3;
                drop.pickupDelay = 10;
                EntityManager.addEntity(drop);
            }
            // 发射音效
            for (NetworkHandler h : NetworkHandler.players.values()) {
                if (h.ctx == null || h.currentDim != dim) continue;
                h.sendSoundAt(isDropper ? "minecraft:block.dropper.dispense"
                    : "minecraft:block.dispenser.dispense", x + 0.5, y + 0.5, z + 0.5, 1.0f, 1.0f);
            }
        } catch (Exception ex) {
            System.err.println("[红石] 发射器触发异常 @ " + x + "," + y + "," + z + ": " + ex);
        }
    }

    /** 把物品放回发射器 (优先堆叠同类, 否则放进首个空槽)。 */
    private static void addItemToDispenser(ContainerStore.DispenserData d, int id, int count) {
        for (int i = 0; i < 9; i++) {
            if (d.slots[i * 2] == id && d.slots[i * 2 + 1] > 0 && d.slots[i * 2 + 1] < 64) {
                d.slots[i * 2 + 1] = Math.min(64, d.slots[i * 2 + 1] + count);
                d.version++;
                return;
            }
        }
        for (int i = 0; i < 9; i++) {
            if (d.slots[i * 2] == 0) {
                d.slots[i * 2] = id;
                d.slots[i * 2 + 1] = count;
                d.version++;
                return;
            }
        }
    }

    /**
     * 判断 (x,y,z) 是否收到任何红石信号（功率 ≥ 1）。
     * 统一按方向性输出判定：只有朝向本方块供强电的器件才会驱动它。 (P8-#1)
     */
    /**
     * 【生电 F11】准连接性 (Quasi-Connectivity / BUD)。
     *
     * <p>原版 {@code PistonBaseBlock.getNeighborSignal} 除了检查自身 6 邻居, 还会检查
     * <b>正上方那一格</b>的所有邻居信号; {@code DispenserBlock.neighborChanged} 同样是
     * {@code hasNeighborSignal(pos) || hasNeighborSignal(pos.above())}。
     *
     * <p>这正是 BUD 开关、无延迟活塞、以及大量"上方放红石块就能驱动"的机器的基础 ——
     * 没有 QC, 这些机器全部失效(玩家把红石块放在活塞上方, 活塞纹丝不动)。
     * 注意 QC 只作用于活塞/粘性活塞/发射器/投掷器, 不是所有红石元件。
     */
    private static boolean receivesAnyPowerQC(int x, int y, int z) {
        return receivesAnyPower(x, y, z) || receivesAnyPower(x, y + 1, z);
    }

    private static boolean receivesAnyPower(int x, int y, int z) {
        int[][] neighbors = {
                {x+1,y,z},{x-1,y,z},{x,y,z+1},{x,y,z-1}, {x,y+1,z}, {x,y-1,z}
        };
        for (int[] nb : neighbors) {
            // ★ #5: 用导体感知版 —— 邻居若是"被强充能的实心方块"，本身也要算电源
            if (signalFromBlock(nb[0], nb[1], nb[2], x, y, z) > 0) return true;
        }
        return false;
    }

    /** 由源方块指向目标方块的方向字符串 (north/south/east/west/up/down) */
    private static String dirFromTo(int sx, int sy, int sz, int tx, int ty, int tz) {
        int dx = tx - sx, dy = ty - sy, dz = tz - sz;
        if (dx == 1) return "east";
        if (dx == -1) return "west";
        if (dz == 1) return "south";
        if (dz == -1) return "north";
        if (dy == 1) return "up";
        if (dy == -1) return "down";
        return "down";
    }

    /** 方向下标 → 名字，**顺序固定为 Direction 声明序** DOWN,UP,NORTH,SOUTH,WEST,EAST。 */
    static final String[] DIR_NAMES = {"down", "up", "north", "south", "west", "east"};

    private static int dirIndex(String dir) {
        return switch (dir) {
            case "down" -> 0;
            case "up" -> 1;
            case "north" -> 2;
            case "south" -> 3;
            case "west" -> 4;
            case "east" -> 5;
            default -> 0;
        };
    }

    /**
     * **强充能**（原版 `BlockState.getDirectSignal`）—— 纯函数，`dirIdx` 的含义与
     * {@link #signalToState} **不同**，务必看清：
     *
     * <p>★★★ `dirIdx` = **从"被充能的方块"指向"电源"** 的方向（不是信号旅行方向）。
     * 依据：原版 `SignalGetter.getDirectSignalTo(pos)` 的字节码是
     * `getDirectSignal(pos.below(), DOWN)` / `(pos.above(), UP)` / `(pos.north(), NORTH)` …
     * —— 邻居位置与方向**成对同向**，即"电源在接收方的哪个方向"。
     * 物理校验：压力板/探测铁轨/幽匿感测体/讲台的强充能方向都是 **UP**（= 电源在接收方上方
     * ⇒ 充的是**它下面**的方块）✓；拉杆 `face=floor` 也是 UP（充它依附的方块）✓；
     * 中继器/观察者/绊线钩/避雷针是 **facing**（= 电源在接收方 facing 侧）。
     *
     * <p>★ 与 {@link #signalToState}（弱信号，`dirIdx` = 旅行方向）**恰好相反**，
     * 这是原版两个方法的真实差异，不是笔误；两者的全表对拍见用例 `signals` / `strong`。
     */
    static int strongSignalTo(int st, int dirIdx) {
        String n = BlockStateHelper.getName(st);
        if (n == null) return 0;
        if (LEGACY_SIGNAL) {
            // 旧实现：直接把**弱信号**当强信号用（#54 之前的行为，红测基线）
            int w = signalToStateLegacy(st, DIR_NAMES[dirIdx & 7], dirIdx);
            return w < 0 ? 0 : w;
        }
        switch (n) {
            // ── 只提供弱信号、**不**强充能的电源 ──
            case "redstone_block":      // 红石块只是弱电源
            case "daylight_detector":   // 阳光传感器同理
            case "target":              // 靶子同理
            case "redstone_wire":       // ★ 粉不提供强充能（原版靠 isRedstoneConductor 门控）
            case "trapped_chest":
            case "comparator":
                return 0;
            // ── 强充能"它下面那块"（dirIdx == UP）──
            case "detector_rail":
            case "lectern":
                return (dirIdx == 1 && "true".equals(BlockStateHelper.getProp(st, "powered"))) ? 15 : 0;
            case "sculk_sensor":
            case "calibrated_sculk_sensor":
                return dirIdx == 1 ? numProp(st, "power") : 0;
            case "redstone_torch":
            case "redstone_wall_torch":
                // 只有 lit 的火把才是电源；熄灭态原版返回 0（曾漏判，逐 state 表当场抓到）
                return (dirIdx == 0 && "true".equals(BlockStateHelper.getProp(st, "lit"))) ? 15 : 0;
            // ── 强充能 facing 侧 ──
            case "repeater":
            case "observer":
            case "tripwire_hook":
                return ("true".equals(BlockStateHelper.getProp(st, "powered"))
                        && DIR_NAMES[dirIdx & 7].equals(BlockStateHelper.getProp(st, "facing"))) ? 15 : 0;
            default:
                if (n.endsWith("lightning_rod")) {
                    return ("true".equals(BlockStateHelper.getProp(st, "powered"))
                            && DIR_NAMES[dirIdx & 7].equals(BlockStateHelper.getProp(st, "facing"))) ? 15 : 0;
                }
                // ── 拉杆 / 按钮：强充能它依附的那个方块 ──
                if (n.equals("lever") || n.endsWith("_button")) {
                    if (!"true".equals(BlockStateHelper.getProp(st, "powered"))) return 0;
                    // dirIdx = 从"被充能方块"指向"电源" ⇒ 地板拉杆充下面那块 ⇒ dirIdx = UP
                    String face = BlockStateHelper.getProp(st, "face");
                    String toward;                                 // 被充能方块相对拉杆的方向
                    if ("floor".equals(face)) toward = "up";
                    else if ("ceiling".equals(face)) toward = "down";
                    else toward = BlockStateHelper.getProp(st, "facing");
                    return dirIdx == dirIndex(toward) ? 15 : 0;
                }
                // ── 压力板（含 weighted）：强充能它下面那块，等级 = power（普通板只有 powered）──
                if (n.endsWith("_pressure_plate")) {
                    if (dirIdx != 1) return 0;
                    String pw = BlockStateHelper.getProp(st, "power");
                    if (pw != null) return numProp(st, "power");
                    return "true".equals(BlockStateHelper.getProp(st, "powered")) ? 15 : 0;
                }
                return 0;
        }
    }

    /** 读一个整数属性；缺失/非法返回 0。 */
    private static int numProp(int st, String name) {
        String v = BlockStateHelper.getProp(st, name);
        if (v == null) return 0;
        try { return Integer.parseInt(v); } catch (Exception ignored) { return 0; }
    }

    /**
     * 计算位于 (sx,sy,sz) 的方块朝 (tx,ty,tz) 方向输出的信号等级 (0..15)。
     * 方向性器件（repeater/comparator/observer/按钮/压力板）仅在 facing 指向目标时输出。
     *
     * <p>★ 纯逻辑已抽到 {@link #signalToState(int,int)}（可无世界对拍，见用例 `signals`）；
     * 这里只保留**需要方块实体/世界**的两种电源。
     */
    private static int neighborOutputTo(int sx, int sy, int sz, int tx, int ty, int tz) {
        int st = getState(sx, sy, sz);
        String n = BlockStateHelper.getName(st);
        if (st == 0 || "air".equals(n)) return 0;
        if ("trapped_chest".equals(n)) {
            return ContainerStore.trappedChestSignal(new ContainerStore.Pos(ctxDim(), sx, sy, sz));
        }
        String dir = dirFromTo(sx, sy, sz, tx, ty, tz);
        if ("comparator".equals(n)) {
            // #14 比较器模拟输出: 沿红石线传播 0-15 分级信号（需要读邻居与方块实体）
            if (!"true".equals(BlockStateHelper.getProp(st, "powered"))) return 0;
            // ★【#59】facing = 输入侧 ⇒ 输出朝 opposite(facing)
            return oppositeDir(dir).equals(BlockStateHelper.getProp(st, "facing"))
                    ? comparatorOutputLevel(sx, sy, sz, st) : 0;
        }
        int v = signalToState(st, dirIndex(dir));
        return v < 0 ? 0 : v;
    }

    /**
     * **纯函数**：某 state 朝第 {@code dirIdx} 个方向（{@link #DIR_NAMES} 序）输出的信号等级。
     *
     * <p>返回 {@code -1} 表示"需要方块实体/世界"（`trapped_chest` / `comparator`），调用方自己处理。
     * 抽出来的唯一目的是**能逐 state 与原版对拍**（`block/vanilla_signal.txt`，
     * 由 `tmp-truth/harness/BlockSignalDump.java` 用桩化 `BlockGetter` 导出）。
     */
    /** 诊断开关：`-Dcharun.legacySignal=true` 回退 #54 之前的信号输出语义（红测用）。 */
    private static final boolean LEGACY_SIGNAL = Boolean.getBoolean("charun.legacySignal");

    static int signalToState(int st, int dirIdx) {
        String n = BlockStateHelper.getName(st);
        if (n == null) return 0;
        String dir = DIR_NAMES[dirIdx & 7];
        if (LEGACY_SIGNAL) return signalToStateLegacy(st, dir, dirIdx);
        switch (n) {
            case "redstone_wire": {
                // ★★★【#54】原版 RedStoneWireBlock.getSignal = `dir == DOWN ? 0 : power`
                //   —— 红石粉**不朝下方输出**（否则粉下面的方块被"供电"，粉下方的活塞/灯全被点亮）。
                //   向下的粉→粉传导是靠**下面那根粉读上方**（`getSignal(upper, UP)`）实现的，
                //   不依赖这一侧的输出，所以这里归零不影响垂直传导。
                if (dirIdx == 0) return 0;
                String p = BlockStateHelper.getProp(st, "power");
                return p != null ? Integer.parseInt(p) : 0;
            }
            case "redstone_block":
                return 15;
            case "daylight_detector":
                // 阳光传感器：朝所有方向输出其 power 属性值（弱电源，等级随昼夜变化）
                return Integer.parseInt(BlockStateHelper.getProp(st, "power") != null ? BlockStateHelper.getProp(st, "power") : "0");
            case "lever":
                return "true".equals(BlockStateHelper.getProp(st, "powered")) ? 15 : 0;
            // ★★★【#54】以下 6 族在原版都是"通电即 15 级、朝所有方向"的电源，
            //   旧实现完全没认它们 ⇒ 逐 state 对拍 4461 处不一致（详见 bug_memory ㊹）。
            case "tripwire_hook":                    // 绊线钩：powered → 15
            case "detector_rail":                    // 探测铁轨：powered → 15
                return "true".equals(BlockStateHelper.getProp(st, "powered")) ? 15 : 0;
            case "target":                           // 靶子：按命中位置分级
            case "sculk_sensor":                     // 幽匿感测体：power 即等级
                return numProp(st, "power");
            case "calibrated_sculk_sensor":           // 校准感测体：朝所有方向**除 facing**
                return dir.equals(BlockStateHelper.getProp(st, "facing")) ? 0 : numProp(st, "power");
            case "lectern":                          // 讲台：**powered** 才是电源（has_book 不算）
                return "true".equals(BlockStateHelper.getProp(st, "powered")) ? 15 : 0;
            case "redstone_torch", "redstone_wall_torch":
                if (!"true".equals(BlockStateHelper.getProp(st, "lit"))) return 0;
                // ★【#5 修复】旧实现排除的是 **down**，方向写反了。
                //   反编译权威：RedstoneTorchBlock.getSignal(`egd.a`, line 55-58)
                //     = `lit && dir != UP ? 15 : 0`      ← 排除 **UP**（背向附着方块的一侧）
                //   RedStoneWallTorchBlock.getSignal(`ege.a`, line 70-74)
                //     = `lit && facing != dir ? 15 : 0`  ← 排除 **facing**（同样是背向附着面）
                //   语义一致：火把不朝"背对附着方块"的方向输出（否则会给自己的附着方块供 15，
                //   又被 shouldTurnOff 读到 ⇒ 自我熄灭）。
                if (n.equals("redstone_torch")) {
                    return "up".equals(dir) ? 0 : 15;
                }
                return dir.equals(BlockStateHelper.getProp(st, "facing")) ? 0 : 15;
            case "trapped_chest":
            case "comparator":
                return -1;                                  // 需要世界/方块实体
            case "observer":
                // ★★★【#58 修复】观察者**监视一面、输出另一面**。
                //   原版 `ObserverBlock.getStateForPlacement` = `getNearestLookingDirection().getOpposite().getOpposite()`
                //   = 恒等 ⇒ FACING = **视线方向**（背离玩家）；`updateNeighborsInFront` 通知的是
                //   `pos.relative(FACING.getOpposite())` ⇒ **输出朝 opposite(FACING)**。
                //   项目 `trackedObservers` 监视的也是 facing 侧（与 vanilla 一致），但输出也朝 facing
                //   ⇒ "监视哪面就朝哪面输出"，观察者机器全部反着接（用例 `redstone_dir` 实测）。
                //   ★ 逐 state 表对拍**验不出这种翻转**（写反 180° 仍 0 不一致，见表的下标约定），
                //     只能靠运行期探针判死。
                return ("true".equals(BlockStateHelper.getProp(st, "powered"))
                        && oppositeDir(dir).equals(BlockStateHelper.getProp(st, "facing"))) ? 15 : 0;
            case "repeater":
                // ★【#59】facing = 输入侧 ⇒ 输出朝 opposite(facing)（原版 getSignal = `FACING == d`，
                //   d 是"接收方→电源"，等价于输出朝 opposite(FACING)）
                return ("true".equals(BlockStateHelper.getProp(st, "powered"))
                        && oppositeDir(dir).equals(BlockStateHelper.getProp(st, "facing"))) ? 15 : 0;
            default:
                // 避雷针族（含 exposed_/weathered_/oxidized_/waxed_*）：通电 → 15 级，朝所有方向
                if (n.endsWith("lightning_rod")) {
                    return "true".equals(BlockStateHelper.getProp(st, "powered")) ? 15 : 0;
                }
                if (n.endsWith("_button")) {
                    return "true".equals(BlockStateHelper.getProp(st, "powered")) ? 15 : 0;
                }
                if (n.endsWith("_pressure_plate")) {
                    // 扫描器把所有压力板(含 stone/oak/light_weighted/heavy_weighted)的
                    // 0-15 分级信号统一写进 power 属性。曾用 startsWith("weighted_pressure_plate")
                    // 判断 —— 真实方块名是 light_weighted_pressure_plate 这种前缀式命名,
                    // startsWith 永不匹配, 于是 weighted 板回落到读"powered"(从未被写)恒为 0,
                    // 压力板作为农场实体/物品计数器完全失效。
                    String pw = BlockStateHelper.getProp(st, "power");
                    if (pw != null) {
                        try { return Integer.parseInt(pw); } catch (Exception ignored) { return 0; }
                    }
                    return "true".equals(BlockStateHelper.getProp(st, "powered")) ? 15 : 0;
                }
                return 0;
        }
    }

    /**
     * 计算阳光传感器(daylight_detector)应输出的红石信号等级(0..15)。
     * 忠实复刻原版 DaylightDetectorBlock.updateSignalStrength：
     *   i = skyBrightness - skyDarken;  (本服 skyBrightness = 15 - skyDarken, 故 i = 15 - 2*skyDarken)
     *   inverted 时 i = 15 - i; 否则 i = round(i * cos(sunAngle)) 做昼夜平滑;
     *   末地/下界无天光 → 输出 0。
     */
    private static int daylightSignal(int state) {
        if (!ctxDim().hasSkylight) return 0;
        long dayTime = Main.dayTime; // 0=黎明, 6000=正午, 12000=黄昏, 18000=午夜
        // 原版 Level.getSkyDarken()：getTimeOfDay = (dayTime + 6000) % 24000 / 24000
        float f = ((dayTime + 6000L) % 24000L) / 24000.0f;
        if (f < 0) f += 1.0f;
        float f1 = 1.0f - (float)(Math.cos(f * (float) Math.PI * 2.0f) * 2.0f + 0.5f);
        f1 = Math.max(0.0f, Math.min(1.0f, f1));
        f1 = 1.0f - f1;
        int skyDarken = (int) Math.floor(f1 * 11.0f);
        int i = 15 - 2 * skyDarken;
        if (i < 0) i = 0;
        boolean inverted = "true".equals(BlockStateHelper.getProp(state, "inverted"));
        if (inverted) {
            i = 15 - i;
        } else {
            // 原版 SUN_ANGLE 平滑：把太阳角度反射到 [0, PI]，绕回余弦(≥0 用于白天)
            double ang = (f - 0.5) * 2.0 * Math.PI;
            if (ang < 0) ang = -ang;
            if (ang > Math.PI) ang = 2.0 * Math.PI - ang;
            i = (int) Math.round(i * Math.cos(ang));
        }
        return Math.max(0, Math.min(15, i));
    }

    // ── 红石线形状计算 ─────────────────────────────────────────────────────

    /** 更新 (x,y,z) 处红石线的 north/south/east/west 属性并广播 */
    private static void updateWireShape(int x, int y, int z) {
        int stateId = getState(x, y, z);
        if (!"redstone_wire".equals(BlockStateHelper.getName(stateId))) return;

        int newState = stateId;
        boolean changed = false;
        for (String dir : new String[]{"north","south","east","west"}) {
            String conn = calcWireConnection(x, y, z, dir);
            String cur  = BlockStateHelper.getProp(newState, dir);
            if (!conn.equals(cur)) {
                newState = BlockStateHelper.withProp(newState, dir, conn);
                changed = true;
            }
        }
        if (changed) {
            putState(x, y, z, newState);
            NetworkHandler.broadcastBlockChange(ctxDim(), x, y, z, newState);
        }
    }

    /** 计算单个方向的连接状态：side / up / none */
    private static String calcWireConnection(int x, int y, int z, String dir) {
        int dx = 0, dz = 0;
        switch (dir) {
            case "north" -> dz = -1;
            case "south" -> dz =  1;
            case "east"  -> dx =  1;
            case "west"  -> dx = -1;
        }

        int sideId = getState(x + dx, y, z + dz);
        if (isRedstoneConnectable(sideId)) {
            // 原版: 同层可连且对角上方也是线 -> 显示爬升臂 "up"
            int diagUp = getState(x + dx, y + 1, z + dz);
            if ("redstone_wire".equals(BlockStateHelper.getName(diagUp))) return "up";
            return "side";
        }

        // 水平邻居不可连(含空气): 检查对角上方是否有红石线(爬升)。
        // Bug16 修复: 曾错误地要求水平邻居非空气(sideId != 0)才检查爬升,
        // 且在末尾用非法属性值 "down"(该枚举只有 up/side/none)并误查自身正上/正下方,
        // 导致上线向下的连接显示不出来("只连下不连上")。
        // 原版规则: 同层不可连但对角上方(x±1,y+1,z±1)是红石线时该方向 = "up"。
        int upDiag = getState(x + dx, y + 1, z + dz);
        if ("redstone_wire".equals(BlockStateHelper.getName(upDiag))) return "up";

        // 水平邻居是空气，检查下方是否有红石线（下降）
        if (sideId == 0) {
            int downId = getState(x + dx, y - 1, z + dz);
            if (isRedstoneConnectable(downId)) return "side";
        }

        // 转角连接 (corner connection, 轻微)：水平邻居本身不可连，但其垂直于 dir 的两个相邻同高位置
        // 有红石线，则本线经该邻居转角相连 (P8-#12 best-effort)
        int[] p1, p2;
        if (dir.equals("north") || dir.equals("south")) {
            p1 = new int[]{1, 0, 0}; p2 = new int[]{-1, 0, 0};
        } else {
            p1 = new int[]{0, 0, 1}; p2 = new int[]{0, 0, -1};
        }
        if (isRedstoneConnectable(getState(x + dx + p1[0], y, z + dz + p1[2]))
                || isRedstoneConnectable(getState(x + dx + p2[0], y, z + dz + p2[2]))) {
            return "side";
        }

        return "none";
    }

    /** 判断某方块是否可与红石线建立视觉/电气连接 */
    private static boolean isRedstoneConnectable(int stateId) {
        String n = BlockStateHelper.getName(stateId);
        if (stateId == 0 || "air".equals(n)) return false;
        return n.equals("redstone_wire")
            || n.equals("lever") || n.endsWith("_button")
            || n.startsWith("redstone_torch") || n.startsWith("redstone_wall_torch")
            || n.equals("redstone_lamp") || n.equals("tnt")
            || n.equals("powered_rail") || n.equals("activator_rail") || n.equals("detector_rail")
            || n.equals("note_block") || n.endsWith("_door") || n.endsWith("_trapdoor")
            || n.equals("dispenser") || n.equals("dropper")
            || n.equals("piston") || n.equals("sticky_piston")
            || n.equals("redstone_block")
            || n.equals("comparator") || n.equals("repeater") || n.equals("observer")
            || n.equals("pressure_plate") || n.startsWith("weighted_pressure_plate")
            || n.endsWith("_pressure_plate")
            || n.equals("command_block") || n.equals("chain_command_block")
            || n.equals("repeating_command_block");
    }

    // ── 真实活塞推动 (C8bis)：移植自 vanilla PistonStructureResolver ─────────
    private static final int MAX_PUSH_DEPTH = 12;
    private static final int PISTON_MIN_Y = -64;
    private static final int PISTON_MAX_Y = 319;
    public static final int RXN_NORMAL = 0, RXN_BLOCK = 1, RXN_DESTROY = 2, RXN_PUSH_ONLY = 3;
    private static final int[][] PISTON_ALL_DIRS = {
        {1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}
    };
    private static final java.util.Set<String> PISTON_IMMOVABLE = java.util.Set.of(
        "bedrock","obsidian","crying_obsidian","respawn_anchor","reinforced_deepslate",
        "end_portal_frame","end_portal","end_gateway");
    private static final java.util.Set<String> PISTON_BLOCKENTITY = java.util.Set.of(
        "chest","trapped_chest","ender_chest","barrel","furnace","blast_furnace","smoker",
        "hopper","dispenser","dropper","brewing_stand","shulker_box","sign","hanging_sign",
        "lectern","enchanting_table","bed","bell","campfire","beacon","spawner","mob_spawner",
        "command_block","jukebox","skull","structure_block","conduit","chiseled_bookshelf",
        "end_portal","end_gateway");

    private record PistonResult(java.util.List<int[]> push, java.util.List<int[]> destroy) {}

    /**
     * 【生电 F10】活塞"伸头那一刻"捕获的待移动方块(位置 + 方块状态)。
     *
     * <p>原版 {@code PistonBaseBlock.triggerEvent} 在活塞开始伸出的同一刻调用
     * {@code moveBlocks}: 它把每个被推方块替换成 MOVING_PISTON 并<b>记下当时的方块状态</b>,
     * 2 游戏刻后才由 {@code PistonMovingBlockEntity.tick} 落到目标格。
     *
     * <p>本引擎原来是"2 刻后重新读取方块再移动" —— 这会让所有依赖该时序的生电特性失效:
     *  · TNT 复制: 伸头瞬间捕获 TNT, 期间 TNT 被点燃变成实体(方块位变空气), 2 刻后仍把
     *    捕获的 TNT 放到目标格 -> 一份变两份。
     *  · 刷沙/刷铁轨: 同理(捕获后沙子/铁轨被触发下落/掉落, 目标格照样生成一份)。
     * 曾"2 刻后重读" -> 读到空气, 直接跳过, 这些机器一台都做不出来。
     */
    private record PendingPiston(PistonResult res, int[] states) {}

    private static final java.util.Map<Long, PendingPiston> pendingPistons =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static boolean pistonIsBlockEntity(String n) {
        if (n == null) return false;
        if (n.endsWith("_chest") || n.endsWith("_barrel") || n.endsWith("_shulker_box")
                || n.endsWith("_banner") || n.endsWith("_spawner")) return true;
        return PISTON_BLOCKENTITY.contains(n);
    }

    private static boolean pistonIsSticky(int state) {
        String n = BlockStateHelper.getName(state);
        return "slime_block".equals(n) || "honey_block".equals(n);
    }

    private static boolean pistonCanStick(int a, int b) {
        String na = BlockStateHelper.getName(a);
        String nb = BlockStateHelper.getName(b);
        boolean aHoney = "honey_block".equals(na);
        boolean aSlime = "slime_block".equals(na);
        boolean bHoney = "honey_block".equals(nb);
        boolean bSlime = "slime_block".equals(nb);
        if (aHoney && bSlime) return false;
        if (aSlime && bHoney) return false;
        return pistonIsSticky(a) || pistonIsSticky(b);
    }

    private static boolean pistonSameAxis(int[] d, int[] dir) {
        return (d[0]==dir[0]&&d[1]==dir[1]&&d[2]==dir[2])
            || (d[0]==-dir[0]&&d[1]==-dir[1]&&d[2]==-dir[2]);
    }

    private static boolean pistonIsAttachable(String n) {
        if (n.endsWith("_torch") || n.endsWith("_button") || n.endsWith("_rail")
                || n.endsWith("_carpet") || n.endsWith("_pressure_plate") || n.endsWith("_sign")
                || n.endsWith("_hanging_sign") || n.endsWith("_candle")) return true;
        switch (n) {
            case "redstone_wire","lever","tripwire","tripwire_hook","snow","vine","ladder",
                 "lantern","end_rod","torch","soul_torch","cobweb","cake","flower_pot","bamboo",
                 "cactus","sugar_cane","kelp","dead_bush","tall_grass","fern","dandelion","poppy",
                 "blue_orchid","allium","azure_bluet","red_tulip","orange_tulip","white_tulip",
                 "pink_tulip","oxeye_daisy","cornflower","lily_of_the_valley","wither_rose",
                 "sunflower","lilac","rose_bush","peony","red_mushroom","brown_mushroom",
                 "sea_pickle","grass","bamboo_sapling","twisting_vines","weeping_vines",
                 "crimson_roots","warped_roots","nether_sprouts","pointed_dripstone","azalea",
                 "flowering_azalea","spore_blossom","big_dripleaf","small_dripleaf","mangrove_propagule":
                return true;
            default:
                return false;
        }
    }

    // MARK_PISTON_RX
    // ★★★【#79】原版 `PushReaction` 是**逐 state 数据**（`BlockStateBase.getPistonPushReaction`，
    //   字节码 `eoh.r()`），29671 个 state 里 DESTROY **6847** / PUSH_ONLY **64** / BLOCK **91**。
    //   项目此前用**名字后缀**猜（`endsWith("_rail")` 等）：
    //   · 普通 `rail` 不匹配 `_rail` ⇒ 被**推走**（原版 DESTROY：破坏并掉落）
    //   · `PUSH_ONLY` 只有 `honey_block` 一个硬编码特例 ⇒ **`slime_block` 能被粘性活塞拉回**（原版不能）
    //   · 6847 个 DESTROY state 里项目只认了几十个
    private static final boolean LEGACY_PISTON_RX = Boolean.getBoolean("charun.legacyPistonReaction");
    /** stateId → 项目常量（RXN_*）；-1 = 表里没有（回退后缀猜测）。 */
    private static int[] PISTON_RX = null;

    private static int[] pistonReactionTable() {
        if (PISTON_RX != null) return PISTON_RX;
        int[] t = new int[30000];
        java.util.Arrays.fill(t, -1);
        java.io.File f = new java.io.File("block/vanilla_piston_reaction.txt");
        if (!f.isFile()) f = new java.io.File("../block/vanilla_piston_reaction.txt");
        if (!f.isFile()) {
            PISTON_RX = t;
            return PISTON_RX;
        }
        int rows = 0;
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(
                java.nio.file.Files.newInputStream(f.toPath()),
                java.nio.charset.StandardCharsets.UTF_8))) {
            String ln;
            while ((ln = r.readLine()) != null) {
                String[] q = ln.trim().split("\\s+");
                if (q.length != 3 || !"P".equals(q[0])) continue;
                try {
                    int id = Integer.parseInt(q[1]);
                    int ord = Integer.parseInt(q[2]);   // 0 NORMAL 1 DESTROY 2 BLOCK 3 IGNORE 4 PUSH_ONLY
                    if (id < 0 || id >= t.length) continue;
                    t[id] = switch (ord) {
                        case 1 -> RXN_DESTROY;
                        case 2 -> RXN_BLOCK;
                        case 3 -> RXN_BLOCK;      // IGNORE：原版 0 个 state 用到，按不可推处理
                        case 4 -> RXN_PUSH_ONLY;
                        default -> RXN_NORMAL;
                    };
                    rows++;
                } catch (NumberFormatException ignored) { }
            }
        } catch (Exception e) {
            System.err.println("[警告] 无法加载 vanilla_piston_reaction.txt: " + e.getMessage());
            java.util.Arrays.fill(t, -1);
        }
        PISTON_RX = t;
        if (rows > 0) System.out.println("[数据] 活塞推动反应表 " + rows + " 项");
        return PISTON_RX;
    }

    /** 【#79】逐 state 的推动反应（原版 `PushReaction`），缺失才回退后缀猜测。 */
    public static int pistonPushReaction(int state) {
        if (!LEGACY_PISTON_RX) {
            int[] t = pistonReactionTable();
            if (state >= 0 && state < t.length && t[state] >= 0) return t[state];
        }
        return legacyPistonPushReaction(state);
    }

    /** 旧的名字后缀猜测（仅回退用）。 */
    private static int legacyPistonPushReaction(int state) {
        String n = BlockStateHelper.getName(state);
        if (n == null) return RXN_NORMAL;
        if ("honey_block".equals(n)) return RXN_PUSH_ONLY; // P8-#4: 蜂蜜块不可被拉回
        if (pistonIsAttachable(n)) return RXN_DESTROY;
        return RXN_NORMAL;
    }

    private static boolean pistonIsPushable(int state, int[] pushDir, boolean checkType, int[] pistonDir) {
        String n = BlockStateHelper.getName(state);
        if (state == 0 || "air".equals(n)) return true;
        if ("piston_head".equals(n)) return false;
        if (PISTON_IMMOVABLE.contains(n)) return false;
        if (n.equals("piston") || n.equals("sticky_piston")) {
            if ("true".equals(BlockStateHelper.getProp(state, "extended"))) return false;
        } else {
            if ("bedrock".equals(n) || "reinforced_deepslate".equals(n)) return false;
            int rxn = pistonPushReaction(state);
            if (rxn == RXN_BLOCK) return false;
            if (rxn == RXN_DESTROY) return checkType;
            if (rxn == RXN_PUSH_ONLY) return java.util.Arrays.equals(pushDir, pistonDir);
        }
        // 原版: 带方块实体的方块对活塞 IMMOVABLE(箱子/熔炉/漏斗/刷怪笼/潜影箱/床/告示牌…)。
        // PISTON_BLOCKENTITY 集合此前是死代码, 注释还写着"带方块实体的方块默认可推",
        // 于是活塞能推着整只箱子跑并搬迁移其库存 —— 既非原版, 又和按坐标寻址的
        // ContainerStore 抢状态, 是内容丢失/复制的温床。
        if (pistonIsBlockEntity(n)) return false;
        return true;
    }

    private static boolean pistonContains(java.util.List<int[]> list, int[] p) {
        for (int[] e : list) if (e[0]==p[0]&&e[1]==p[1]&&e[2]==p[2]) return true;
        return false;
    }

    private static int pistonIndexOf(java.util.List<int[]> list, int[] p) {
        for (int i=0;i<list.size();i++){ int[] e=list.get(i); if (e[0]==p[0]&&e[1]==p[1]&&e[2]==p[2]) return i; }
        return -1;
    }

    private static PistonResult resolvePiston(int px,int py,int pz, int[] dir, boolean extending) {
        java.util.List<int[]> toPush = new java.util.ArrayList<>();
        java.util.List<int[]> toDestroy = new java.util.ArrayList<>();
        int[] pushDir;
        int[] startPos;
        if (extending) {
            pushDir = dir;
            startPos = new int[]{px+dir[0], py+dir[1], pz+dir[2]};
        } else {
            pushDir = new int[]{-dir[0], -dir[1], -dir[2]};
            startPos = new int[]{px+dir[0]*2, py+dir[1]*2, pz+dir[2]*2};
        }
        int startState = getState(startPos[0],startPos[1],startPos[2]);
        if (!pistonIsPushable(startState, pushDir, false, dir)) {
            if (extending && pistonPushReaction(startState) == RXN_DESTROY) {
                toDestroy.add(startPos);
            }
            return new PistonResult(java.util.List.of(), toDestroy);
        }
        if (!pistonAddBlockLine(startPos, pushDir, dir, px,py,pz, toPush, toDestroy)) {
            return new PistonResult(java.util.List.of(), java.util.List.of());
        }
        for (int i=0;i<toPush.size();i++) {
            int[] bp = toPush.get(i);
            if (pistonIsSticky(getState(bp[0],bp[1],bp[2]))
                    && !pistonAddBranching(bp, pushDir, dir, px,py,pz, toPush, toDestroy)) {
                return new PistonResult(java.util.List.of(), java.util.List.of());
            }
        }
        return new PistonResult(toPush, toDestroy);
    }

    private static boolean pistonAddBlockLine(int[] blockPos, int[] pushDir, int[] pistonDir,
            int px,int py,int pz, java.util.List<int[]> toPush, java.util.List<int[]> toDestroy) {
        int state = getState(blockPos[0],blockPos[1],blockPos[2]);
        if (state == 0 || "air".equals(BlockStateHelper.getName(state))) return true;
        if (!pistonIsPushable(state, pushDir, false, pistonDir)) return true;
        if (blockPos[0]==px && blockPos[1]==py && blockPos[2]==pz) return true;
        if (pistonContains(toPush, blockPos)) return true;
        int n2 = 1;
        if (n2 + toPush.size() > MAX_PUSH_DEPTH) return false;
        while (pistonIsSticky(state)) {
            int[] backPos = new int[]{blockPos[0]-pushDir[0]*n2, blockPos[1]-pushDir[1]*n2, blockPos[2]-pushDir[2]*n2};
            int backState = state;
            state = getState(backPos[0],backPos[1],backPos[2]);
            int[] opp = new int[]{-pushDir[0],-pushDir[1],-pushDir[2]};
            if (state==0 || "air".equals(BlockStateHelper.getName(state))
                    || !pistonCanStick(backState, state)
                    || !pistonIsPushable(state, opp, false, opp)
                    || (backPos[0]==px&&backPos[1]==py&&backPos[2]==pz)) break;
            if (++n2 + toPush.size() > MAX_PUSH_DEPTH) return false;
        }
        int n3 = 0;
        for (int n = n2 - 1; n >= 0; --n) {
            toPush.add(new int[]{blockPos[0]-pushDir[0]*n, blockPos[1]-pushDir[1]*n, blockPos[2]-pushDir[2]*n});
            ++n3;
        }
        int n = 1;
        while (true) {
            int[] frontPos = new int[]{blockPos[0]+pushDir[0]*n, blockPos[1]+pushDir[1]*n, blockPos[2]+pushDir[2]*n};
            int idx = pistonIndexOf(toPush, frontPos);
            if (idx > -1) {
                pistonReorderAtCollision(n3, idx, toPush);
                for (int i=0;i<=idx+n3;++i) {
                    int[] bp4 = toPush.get(i);
                    if (pistonIsSticky(getState(bp4[0],bp4[1],bp4[2]))
                            && !pistonAddBranching(bp4, pushDir, pistonDir, px,py,pz, toPush, toDestroy)) {
                        return false;
                    }
                }
                return true;
            }
            int frontState = getState(frontPos[0],frontPos[1],frontPos[2]);
            if (frontState==0 || "air".equals(BlockStateHelper.getName(frontState))) return true;
            if (!pistonIsPushable(frontState, pushDir, true, pushDir)
                    || (frontPos[0]==px&&frontPos[1]==py&&frontPos[2]==pz)) return false;
            if (pistonPushReaction(frontState) == RXN_DESTROY) {
                toDestroy.add(frontPos);
                return true;
            }
            if (toPush.size() >= MAX_PUSH_DEPTH) return false;
            toPush.add(frontPos);
            ++n3; ++n;
        }
    }

    private static void pistonReorderAtCollision(int n, int idx, java.util.List<int[]> toPush) {
        java.util.List<int[]> a = new java.util.ArrayList<>(toPush.subList(0, idx));
        java.util.List<int[]> b = new java.util.ArrayList<>(toPush.subList(toPush.size()-n, toPush.size()));
        java.util.List<int[]> c = new java.util.ArrayList<>(toPush.subList(idx, toPush.size()-n));
        toPush.clear();
        toPush.addAll(a); toPush.addAll(b); toPush.addAll(c);
    }

    private static boolean pistonAddBranching(int[] blockPos, int[] pushDir, int[] pistonDir,
            int px,int py,int pz, java.util.List<int[]> toPush, java.util.List<int[]> toDestroy) {
        int state = getState(blockPos[0],blockPos[1],blockPos[2]);
        for (int[] d : PISTON_ALL_DIRS) {
            if (pistonSameAxis(d, pushDir)) continue;
            int[] nb = new int[]{blockPos[0]+d[0], blockPos[1]+d[1], blockPos[2]+d[2]};
            int nbState = getState(nb[0],nb[1],nb[2]);
            if (!pistonCanStick(nbState, state)) continue;
            if (pistonAddBlockLine(nb, d, pistonDir, px,py,pz, toPush, toDestroy)) continue;
            return false;
        }
        return true;
    }

    private static void pistonApplyMove(PistonResult res, int[] moveDir, boolean extending,
            int hx,int hy,int hz, int headState) {
        pistonApplyMove(res, moveDir, extending, hx, hy, hz, headState, null);
    }

    /**
     * @param captured 伸头瞬间捕获的方块状态(可为 null = 现场重读)。
     *   使用捕获状态时, 源格只有在"仍等于捕获状态"时才清空 —— 若源格已变成空气/别的方块
     *   (TNT 被点燃、沙子开始下落、铁轨掉落), 就<b>只落位不清源</b>, 这正是复制的语义。
     */
    private static void pistonApplyMove(PistonResult res, int[] moveDir, boolean extending,
            int hx,int hy,int hz, int headState, int[] captured) {
        for (int[] p : res.push()) {
            int ny = p[1] + moveDir[1];
            if (ny < PISTON_MIN_Y || ny > PISTON_MAX_Y) return;
        }
        for (int[] p : res.destroy()) {
            // MARK_PISTON_DROP
            // ★★★【#79】原版 `PistonBaseBlock.moveBlocks` 对 `PushReaction.DESTROY` 的方块走
            //   `level.destroyBlock(pos, true)` —— **true 就是"掉落物品"**。
            //   项目此前只 `setBlock(air)` ⇒ 活塞推掉火把/铁轨/花/雪/拉杆时物品**凭空消失**，
            //   生存模式等于丢资源，而"推掉再捡"恰恰是很多红石机器的原料来源。
            if (!LEGACY_PISTON_DESTROY) dropDestroyedBlock(p[0], p[1], p[2]);
            putState(p[0],p[1],p[2],0);
            NetworkHandler.broadcastBlockChange(ctxDim(), p[0],p[1],p[2],0);
        }
        int n = res.push().size();
        int[] states = new int[n];
        for (int i=0;i<n;i++){
            int[] p=res.push().get(i);
            states[i] = (captured != null && i < captured.length) ? captured[i] : getState(p[0],p[1],p[2]);
        }
        for (int i=0;i<n;i++){
            int[] p=res.push().get(i);
            // 捕获模式下: 源格已被改动(如 TNT 被点燃 -> 空气)就不清源, 只把捕获状态落到目标格
            if (captured != null && getState(p[0],p[1],p[2]) != captured[i]) continue;
            putState(p[0],p[1],p[2],0);
            NetworkHandler.broadcastBlockChange(ctxDim(), p[0],p[1],p[2],0);
        }
        for (int i=0;i<n;i++){ int[] p=res.push().get(i); int nx=p[0]+moveDir[0],ny=p[1]+moveDir[1],nz=p[2]+moveDir[2]; putState(nx,ny,nz,states[i]); NetworkHandler.broadcastBlockChange(ctxDim(), nx,ny,nz,states[i]); }
        if (extending) {
            putState(hx,hy,hz,headState);
            NetworkHandler.broadcastBlockChange(ctxDim(), hx,hy,hz,headState);
        }
        // P8-#5: 推动带方块实体的容器时，一并迁移其 ContainerStore 数据，避免物品遗留在旧坐标
        for (int i=0;i<n;i++){
            int[] p = res.push().get(i);
            int nx=p[0]+moveDir[0], ny=p[1]+moveDir[1], nz=p[2]+moveDir[2];
            String nm = BlockStateHelper.getName(states[i]);
            if (nm != null && (nm.equals("chest") || nm.equals("trapped_chest") || nm.equals("barrel")
                    || nm.equals("hopper") || nm.equals("furnace") || nm.equals("blast_furnace")
                    || nm.equals("smoker") || nm.equals("brewing_stand"))) {
                ContainerStore.moveContainerData(
                        new ContainerStore.Pos(ctxDim(), p[0], p[1], p[2]),
                        new ContainerStore.Pos(ctxDim(), nx, ny, nz));
            }
        }
    }

    /** 【#79 红测开关】复现旧行为：活塞破坏方块不掉落。 */
    private static final boolean LEGACY_PISTON_DESTROY =
            Boolean.getBoolean("charun.legacyPistonDestroy");

    /** 原版 `level.destroyBlock(pos, true)`：被活塞破坏的方块掉落成物品（无工具/精准采集/时运）。 */
    private static void dropDestroyedBlock(int x, int y, int z) {
        int st = getState(x, y, z);
        String n = BlockStateHelper.getName(st);
        if (n == null || "air".equals(n)) return;
        for (int[] d : NetworkHandler.blockDropsOf(n, st)) {
            int itemId = d[0], cnt = d[1];
            if (itemId <= 0 || cnt <= 0) continue;
            ItemEntity ie = new ItemEntity(EntityManager.allocateId(),
                    x + 0.5, y + 0.5, z + 0.5, itemId, cnt);
            ie.dim = CTX_DIM.get();
            EntityManager.addEntity(ie);
        }
    }

    private static int[] pistonOffset(String facing) {
        return switch (facing) {
            case "north" -> new int[]{0,0,-1};
            case "south" -> new int[]{0,0,1};
            case "east"  -> new int[]{1,0,0};
            case "west"  -> new int[]{-1,0,0};
            case "up"    -> new int[]{0,1,0};
            case "down"  -> new int[]{0,-1,0};
            default      -> new int[]{0,0,-1};
        };
    }

    /** @return 是否成功伸出（前方障碍顶住时返回 false, 调用方不应置 extended=true） */
    private static boolean extendPiston(int x, int y, int z, int pistonState, boolean sticky) {
        String facing = BlockStateHelper.getProp(pistonState, "facing");
        if (facing == null) facing = "north";
        int[] off = pistonOffset(facing);
        int hx = x+off[0], hy=y+off[1], hz=z+off[2];
        int headState = BlockStateHelper.getDefault("piston_head");
        headState = BlockStateHelper.withProp(headState, "facing", facing);
        headState = BlockStateHelper.withProp(headState, "type", sticky ? "sticky" : "normal");
        headState = BlockStateHelper.withProp(headState, "short", "false");
        PistonResult res = resolvePiston(x,y,z, off, true);
        // 原版: 前方有不可推动/不可破坏的障碍时活塞不伸头
        int frontState = getState(hx,hy,hz);
        String frontName = BlockStateHelper.getName(frontState);
        if (frontState != 0 && !"air".equals(frontName)
                && !"piston_head".equals(frontName)
                && res.push().isEmpty() && res.destroy().isEmpty()
                && pistonPushReaction(frontState) != RXN_DESTROY) {
            return false; // 障碍顶住, 不伸头
        }
        // #17 修复: 先播伸头动画(block_event action=0) + 音效, 2 游戏刻后再真正移动方块并放置活塞头。
        // 曾先 pistonApplyMove 立即放头 -> 客户端看到"直接变"没有伸头动画。
        NetworkHandler.broadcastBlockEvent(ctxDim(), x, y, z, (byte) 0, (byte) 0);
        NetworkHandler.broadcastSoundAt(ctxDim(), x, y, z, "minecraft:block.piston.extend", 0.5f, 0.7f);
        long key = posKey(x, y, z);
        // 【生电 F10】此刻就捕获被推方块的状态(原版 moveBlocks 语义), 2 刻后照搬落位。
        int pn = res.push().size();
        int[] captured = new int[pn];
        for (int i = 0; i < pn; i++) {
            int[] p = res.push().get(i);
            captured[i] = getState(p[0], p[1], p[2]);
        }
        pendingPistons.put(key, new PendingPiston(res, captured));
        scheduledUpdates.add(new ScheduledUpdate(ctxDim(), key, x, y, z, Main.worldAge + 2, "piston", true));
        return true;
    }

    private static void retractPiston(int x, int y, int z, int pistonState) {
        String facing = BlockStateHelper.getProp(pistonState, "facing");
        if (facing == null) facing = "north";
        boolean sticky = "sticky_piston".equals(BlockStateHelper.getName(pistonState));
        int[] off = pistonOffset(facing);
        // #17 修复: 先播缩回动画(block_event action=1) + 音效, 2 游戏刻后再移除活塞头并粘性拉回。
        // 曾立即移除头 -> 客户端"直接变"没有缩回动画。
        NetworkHandler.broadcastBlockEvent(ctxDim(), x, y, z, (byte) 1, (byte) 1);
        NetworkHandler.broadcastSoundAt(ctxDim(), x, y, z, "minecraft:block.piston.contract", 0.5f, 0.7f);
        long key = posKey(x, y, z);
        scheduledUpdates.add(new ScheduledUpdate(ctxDim(), key, x, y, z, Main.worldAge + 2, "piston", false));
    }

    /** 活塞动画结束后真正移动方块/放置/移除活塞头(原版 PistonBaseBlock.tick)。 */
    private static void applyPiston(int x, int y, int z, boolean extending) {
        int ps = getState(x, y, z);
        String n = BlockStateHelper.getName(ps);
        if (!"piston".equals(n) && !"sticky_piston".equals(n)) return;
        String facing = BlockStateHelper.getProp(ps, "facing");
        if (facing == null) facing = "north";
        boolean sticky = "sticky_piston".equals(n);
        int[] off = pistonOffset(facing);
        int hx = x+off[0], hy=y+off[1], hz=z+off[2];
        if (extending) {
            long pkey = posKey(x, y, z);
            // 【生电 F13】原版活塞在收到上升沿的<b>那一刻</b>就调用 moveBlocks "提交"了这次推动
            // (PistonBaseBlock.triggerEvent -> moveBlocks 立即把方块换成 MOVING_PISTON),
            // 因此 1 刻脉冲(最短脉冲)同样能把方块推出去, 之后即使信号立刻消失, 推动也已生效,
            // 缩回是独立的一次事件。
            // 曾在这里检查"信号是否还在", 信号一消失就取消 -> 1 刻脉冲推不动任何东西,
            // 而几乎所有生电机器的触发脉冲都是 1 刻。
            int headState = BlockStateHelper.getDefault("piston_head");
            headState = BlockStateHelper.withProp(headState, "facing", facing);
            headState = BlockStateHelper.withProp(headState, "type", sticky ? "sticky" : "normal");
            headState = BlockStateHelper.withProp(headState, "short", "false");
            // 【生电 F10】优先用伸头时捕获的快照(原版 MOVING_PISTON 语义), 拿不到再重算
            PendingPiston pp = pendingPistons.remove(pkey);
            if (pp != null) {
                pistonApplyMove(pp.res(), off, true, hx,hy,hz, headState, pp.states());
            } else {
                PistonResult res = resolvePiston(x,y,z, off, true);
                pistonApplyMove(res, off, true, hx,hy,hz, headState, null);
            }
        } else {
            int front = getState(hx,hy,hz);
            if ("piston_head".equals(BlockStateHelper.getName(front))) {
                putState(hx,hy,hz,0);
                NetworkHandler.broadcastBlockChange(ctxDim(), hx,hy,hz,0);
            }
            // 原版: 只有粘性活塞缩回才拉回前方方块; 普通活塞缩回不拉方块
            if (sticky) {
                int beyond = getState(x+off[0]*2, y+off[1]*2, z+off[2]*2);
                if (beyond != 0 && !"air".equals(BlockStateHelper.getName(beyond))
                        && pistonIsPushable(beyond, new int[]{-off[0],-off[1],-off[2]}, false, off)) {
                    PistonResult res = resolvePiston(x,y,z, off, false);
                    pistonApplyMove(res, new int[]{-off[0],-off[1],-off[2]}, false, hx,hy,hz, 0);
                }
            }
        }
    }

    // ── 高级红石器件 (repeater / comparator / observer / pressure_plate) ──────

    private static final java.util.Queue<ScheduledUpdate> scheduledUpdates =
            new java.util.concurrent.ConcurrentLinkedQueue<>();
    // 观察者/压力板/上次状态按维度分层，避免主世界与下界同坐标互踩
    private static final java.util.Map<DimensionType, java.util.Set<Long>> trackedObservers =
            new java.util.EnumMap<>(DimensionType.class);
    private static final java.util.Map<DimensionType, java.util.Set<Long>> trackedPlates =
            new java.util.EnumMap<>(DimensionType.class);
    private static final java.util.Map<DimensionType, java.util.Map<Long, Integer>> observerLastSeen =
            new java.util.EnumMap<>(DimensionType.class);
    // #19 修复: 重复命令方块(供电时每 tick 执行)按维度跟踪。
    private static final java.util.Map<DimensionType, java.util.Set<Long>> trackedCommandBlocks =
            new java.util.EnumMap<>(DimensionType.class);
    static {
        for (DimensionType d : DimensionType.values()) {
            trackedObservers.put(d, java.util.concurrent.ConcurrentHashMap.newKeySet());
            trackedPlates.put(d, java.util.concurrent.ConcurrentHashMap.newKeySet());
            observerLastSeen.put(d, new java.util.concurrent.ConcurrentHashMap<>());
            trackedCommandBlocks.put(d, java.util.concurrent.ConcurrentHashMap.newKeySet());
        }
    }
    private static final java.util.Map<DimensionType, java.util.Set<Long>> trackedDaylight =
            new java.util.EnumMap<>(DimensionType.class);
    static {
        for (DimensionType d : DimensionType.values()) {
            trackedObservers.put(d, java.util.concurrent.ConcurrentHashMap.newKeySet());
            trackedPlates.put(d, java.util.concurrent.ConcurrentHashMap.newKeySet());
            observerLastSeen.put(d, new java.util.concurrent.ConcurrentHashMap<>());
            trackedDaylight.put(d, java.util.concurrent.ConcurrentHashMap.newKeySet());
        }
    }

    private static final class ScheduledUpdate {
        final DimensionType dim; final long key; final int x, y, z; final long due; final String kind; final boolean value;
        ScheduledUpdate(DimensionType dim, long key, int x, int y, int z, long due, String kind, boolean value) {
            this.dim = dim; this.key = key; this.x = x; this.y = y; this.z = z;
            this.due = due; this.kind = kind; this.value = value;
        }
    }

    /** 某方块是否为红石电源（提供信号） */
    private static boolean providesPower(int state) {
        String n = BlockStateHelper.getName(state);
        if (n == null) return false;
        if (n.equals("redstone_block")) return true;
        if (n.equals("lever") && "true".equals(BlockStateHelper.getProp(state, "powered"))) return true;
        if ((n.equals("redstone_torch") || n.equals("redstone_wall_torch")) && "true".equals(BlockStateHelper.getProp(state, "lit"))) return true;
        if (n.equals("redstone_wire")) {
            String p = BlockStateHelper.getProp(state, "power");
            return p != null && Integer.parseInt(p) > 0;
        }
        if (n.endsWith("_button") && "true".equals(BlockStateHelper.getProp(state, "powered"))) return true;
        if (n.endsWith("_pressure_plate")) {
            // 分级信号写在 power 上, 不能只认 powered
            String pw = BlockStateHelper.getProp(state, "power");
            int lvl = 0;
            if (pw != null) { try { lvl = Integer.parseInt(pw); } catch (Exception ignored) { } }
            return lvl > 0 || "true".equals(BlockStateHelper.getProp(state, "powered"));
        }
        if (n.equals("repeater") && "true".equals(BlockStateHelper.getProp(state, "powered"))) return true;
        if (n.equals("comparator") && "true".equals(BlockStateHelper.getProp(state, "powered"))) return true;
        // 观察者背面朝向由 neighborOutputTo 精确判定, 这里只承认它处于输出状态
        if (n.equals("observer") && "true".equals(BlockStateHelper.getProp(state, "powered"))) return true;
        // 阳光传感器: 夜间 power=0, 曾无条件 return true -> 晚上仍持续给邻近线路供电
        if (n.equals("daylight_detector")) {
            String pw = BlockStateHelper.getProp(state, "power");
            if (pw == null) return false;
            try { return Integer.parseInt(pw) > 0; } catch (Exception ignored) { return false; }
        }
        return false;
    }

    // ══════════════════════════════════════════════════════════════════════
    // #5 修复：红石「旁路供电」（经方块间接供电 / 强充能）
    //
    // 原版权威依据（逐项反编译 + 实测）：
    //   · SignalGetter(`dxg`) 是红石信号的唯一入口：
    //       getSignal(pos,dir)      `a(is,iz)` = getBlockState(pos).getSignal(level,pos,dir)
    //       hasSignal(pos,dir)      `b(is,iz)` = getSignal(pos,dir) > 0
    //       ★ getSignal(导体感知版)  `c(is,iz)`:
    //             i = state.getSignal(level, pos, dir)
    //             return state.isRedstoneConductor(level,pos) ? max(i, getDirectSignalTo(pos)) : i
    //       getDirectSignalTo(pos)  `d_(is)` = 6 个邻居朝 pos 发出的弱信号最大值
    //       hasNeighborSignal(pos)  `I(is)`  / getBestNeighborSignal(pos) `J(is)`
    //   · BlockStateBase.isRedstoneConductor(BlockGetter,BlockPos) -> d
    //       ★ 实测（tmp-truth/harness/VanillaRedstoneCond）：
    //         STONE=true、GLASS=false、OAK_SLAB=false、REDSTONE_BLOCK=false、LEVER=false
    //         ⇒ 只有「完整实心遮挡方块」传导红石。
    //   · RedstoneTorchBlock(`egd`) 熄灭判据（line 62-64）：
    //       shouldTurnOff = level.hasSignal(pos.below(), DOWN)   ← ★ 火把**附着方块**带信号则灭
    //         等价于 hasSignal(attachment, dirToTorch)，是**导体感知**的。
    //   · ★ 红石粉(redstone_wire)不算强充能源：原版 dust 只能弱充能，不能强充能方块
    //     （RedStoneWireBlock.getDirectSignal 仅朝 UP 输出；生电常识"粉不能直接充能方块"）。
    //
    // 旧实现只有 providesPower(支撑方块) —— 只认"支撑方块本身就是电源"，
    // 完全不知道"方块被充能"这回事 ⇒ 拉杆装到方块上、中继器指向方块、火把垫在方块下
    // 都点不亮/灭不掉对面的东西，即 #5 报的"旁路供电部分可用"。
    // ══════════════════════════════════════════════════════════════════════

    /**
     * 原版 {@code BlockBehaviour.isRedstoneConductor} 的**精确方块表**。
     *
     * <p>★【#5 修复 / exploit 回归】旧实现用 {@code isSolidOpaque} 当代理 —— **完全不对**：
     * 用原版 jar 逐块实测（{@code tmp-truth/harness/VanillaCondDump}，1142 个方块全枚举）
     * 与项目侧 {@code isSolidOpaque} 对照，**284/1140 个方块判定不一致**：
     * <ul>
     *   <li>项目**多判** 247 个：花/墙/床/蜡烛/潜影盒/箱子/讲台/拉杆/比较器/观察者/中继器/
     *       <b>活塞/活塞头/粘性活塞</b>/<b>TNT</b>/<b>红石块</b>/<b>红石线</b>/炼药台/附魔台/
     *       洞穴蜘蛛网/火/冰/农作物/蘑菇/甘蔗/睡莲/海泡菜/避雷针式悬挂物……</li>
     *   <li>项目**少判** 37 个：羊毛/混凝土/带釉陶瓦/珊瑚块/紫水晶块/竹类/蘑菇块/
     *       蛙明灯/雪块/干海带块/连锁型命令方块……</li>
     * </ul>
     * <p>后果（实测）：活塞被当作导体 ⇒ 通电的活塞底座把 15 级"传"给前方 TNT ⇒
     * <b>TNT 在活塞通电瞬间就被点燃</b>；活塞头也被当作导体 ⇒ 落位的 TNT 又被旁边的
     * 红石块经活塞头"传电"二次点燃 ⇒ **TNT 复制（生电 exploit）彻底失效**。
     * <p>下表由上述实测导出（366 个导体），与原版逐字一致。
     */
    private static final java.util.Set<String> REDSTONE_CONDUCTORS = java.util.Set.of(
            "acacia_log", "acacia_planks", "acacia_wood", "amethyst_block", "ancient_debris", "andesite",
            "bamboo_block", "bamboo_mosaic", "bamboo_planks", "barrel", "barrier", "basalt",
            "bedrock", "bee_nest", "beehive", "birch_log", "birch_planks", "birch_wood",
            "black_concrete", "black_concrete_powder", "black_glazed_terracotta", "black_terracotta", "black_wool", "blackstone",
            "blast_furnace", "blue_concrete", "blue_concrete_powder", "blue_glazed_terracotta", "blue_ice", "blue_terracotta",
            "blue_wool", "bone_block", "bookshelf", "brain_coral_block", "bricks", "brown_concrete",
            "brown_concrete_powder", "brown_glazed_terracotta", "brown_mushroom_block", "brown_terracotta", "brown_wool", "bubble_coral_block",
            "budding_amethyst", "calcite", "cartography_table", "carved_pumpkin", "chain_command_block", "cherry_log",
            "cherry_planks", "cherry_wood", "chiseled_bookshelf", "chiseled_copper", "chiseled_deepslate", "chiseled_nether_bricks",
            "chiseled_polished_blackstone", "chiseled_quartz_block", "chiseled_red_sandstone", "chiseled_resin_bricks", "chiseled_sandstone", "chiseled_stone_bricks",
            "chiseled_tuff", "chiseled_tuff_bricks", "clay", "coal_block", "coal_ore", "coarse_dirt",
            "cobbled_deepslate", "cobblestone", "command_block", "copper_block", "copper_ore", "cracked_deepslate_bricks",
            "cracked_deepslate_tiles", "cracked_nether_bricks", "cracked_polished_blackstone_bricks", "cracked_stone_bricks", "crafter", "crafting_table",
            "creaking_heart", "crimson_hyphae", "crimson_nylium", "crimson_planks", "crimson_stem", "crying_obsidian",
            "cut_copper", "cut_red_sandstone", "cut_sandstone", "cyan_concrete", "cyan_concrete_powder", "cyan_glazed_terracotta",
            "cyan_terracotta", "cyan_wool", "dark_oak_log", "dark_oak_planks", "dark_oak_wood", "dark_prismarine",
            "dead_brain_coral_block", "dead_bubble_coral_block", "dead_fire_coral_block", "dead_horn_coral_block", "dead_tube_coral_block", "deepslate",
            "deepslate_bricks", "deepslate_coal_ore", "deepslate_copper_ore", "deepslate_diamond_ore", "deepslate_emerald_ore", "deepslate_gold_ore",
            "deepslate_iron_ore", "deepslate_lapis_ore", "deepslate_redstone_ore", "deepslate_tiles", "diamond_block", "diamond_ore",
            "diorite", "dirt", "dispenser", "dried_kelp_block", "dripstone_block", "dropper",
            "emerald_block", "emerald_ore", "end_stone", "end_stone_bricks", "exposed_chiseled_copper", "exposed_copper",
            "exposed_cut_copper", "fire_coral_block", "fletching_table", "furnace", "gilded_blackstone", "gold_block",
            "gold_ore", "granite", "grass_block", "gravel", "gray_concrete", "gray_concrete_powder",
            "gray_glazed_terracotta", "gray_terracotta", "gray_wool", "green_concrete", "green_concrete_powder", "green_glazed_terracotta",
            "green_terracotta", "green_wool", "hay_block", "honeycomb_block", "horn_coral_block", "infested_chiseled_stone_bricks",
            "infested_cobblestone", "infested_cracked_stone_bricks", "infested_deepslate", "infested_mossy_stone_bricks", "infested_stone", "infested_stone_bricks",
            "iron_block", "iron_ore", "jack_o_lantern", "jigsaw", "jukebox", "jungle_log",
            "jungle_planks", "jungle_wood", "lapis_block", "lapis_ore", "light_blue_concrete", "light_blue_concrete_powder",
            "light_blue_glazed_terracotta", "light_blue_terracotta", "light_blue_wool", "light_gray_concrete", "light_gray_concrete_powder", "light_gray_glazed_terracotta",
            "light_gray_terracotta", "light_gray_wool", "lime_concrete", "lime_concrete_powder", "lime_glazed_terracotta", "lime_terracotta",
            "lime_wool", "lodestone", "loom", "magenta_concrete", "magenta_concrete_powder", "magenta_glazed_terracotta",
            "magenta_terracotta", "magenta_wool", "magma_block", "mangrove_log", "mangrove_planks", "mangrove_roots",
            "mangrove_wood", "melon", "moss_block", "mossy_cobblestone", "mossy_stone_bricks", "mud",
            "mud_bricks", "muddy_mangrove_roots", "mushroom_stem", "mycelium", "nether_bricks", "nether_gold_ore",
            "nether_quartz_ore", "nether_wart_block", "netherite_block", "netherrack", "note_block", "oak_log",
            "oak_planks", "oak_wood", "obsidian", "ochre_froglight", "orange_concrete", "orange_concrete_powder",
            "orange_glazed_terracotta", "orange_terracotta", "orange_wool", "oxidized_chiseled_copper", "oxidized_copper", "oxidized_cut_copper",
            "packed_ice", "packed_mud", "pale_moss_block", "pale_oak_log", "pale_oak_planks", "pale_oak_wood",
            "pearlescent_froglight", "pink_concrete", "pink_concrete_powder", "pink_glazed_terracotta", "pink_terracotta", "pink_wool",
            "podzol", "polished_andesite", "polished_basalt", "polished_blackstone", "polished_blackstone_bricks", "polished_deepslate",
            "polished_diorite", "polished_granite", "polished_tuff", "prismarine", "prismarine_bricks", "pumpkin",
            "purple_concrete", "purple_concrete_powder", "purple_glazed_terracotta", "purple_terracotta", "purple_wool", "purpur_block",
            "purpur_pillar", "quartz_block", "quartz_bricks", "quartz_pillar", "raw_copper_block", "raw_gold_block",
            "raw_iron_block", "red_concrete", "red_concrete_powder", "red_glazed_terracotta", "red_mushroom_block", "red_nether_bricks",
            "red_sand", "red_sandstone", "red_terracotta", "red_wool", "redstone_lamp", "redstone_ore",
            "reinforced_deepslate", "repeating_command_block", "resin_block", "resin_bricks", "respawn_anchor", "rooted_dirt",
            "sand", "sandstone", "sculk", "sculk_catalyst", "shroomlight", "slime_block",
            "smithing_table", "smoker", "smooth_basalt", "smooth_quartz", "smooth_red_sandstone", "smooth_sandstone",
            "smooth_stone", "snow_block", "soul_sand", "soul_soil", "spawner", "sponge",
            "spruce_log", "spruce_planks", "spruce_wood", "stone", "stone_bricks", "stripped_acacia_log",
            "stripped_acacia_wood", "stripped_bamboo_block", "stripped_birch_log", "stripped_birch_wood", "stripped_cherry_log", "stripped_cherry_wood",
            "stripped_crimson_hyphae", "stripped_crimson_stem", "stripped_dark_oak_log", "stripped_dark_oak_wood", "stripped_jungle_log", "stripped_jungle_wood",
            "stripped_mangrove_log", "stripped_mangrove_wood", "stripped_oak_log", "stripped_oak_wood", "stripped_pale_oak_log", "stripped_pale_oak_wood",
            "stripped_spruce_log", "stripped_spruce_wood", "stripped_warped_hyphae", "stripped_warped_stem", "structure_block", "suspicious_gravel",
            "suspicious_sand", "target", "terracotta", "test_block", "test_instance_block", "trial_spawner",
            "tube_coral_block", "tuff", "tuff_bricks", "vault", "verdant_froglight", "warped_hyphae",
            "warped_nylium", "warped_planks", "warped_stem", "warped_wart_block", "waxed_chiseled_copper", "waxed_copper_block",
            "waxed_cut_copper", "waxed_exposed_chiseled_copper", "waxed_exposed_copper", "waxed_exposed_cut_copper", "waxed_oxidized_chiseled_copper", "waxed_oxidized_copper",
            "waxed_oxidized_cut_copper", "waxed_weathered_chiseled_copper", "waxed_weathered_copper", "waxed_weathered_cut_copper", "weathered_chiseled_copper", "weathered_copper",
            "weathered_cut_copper", "wet_sponge", "white_concrete", "white_concrete_powder", "white_glazed_terracotta", "white_terracotta",
            "white_wool", "yellow_concrete", "yellow_concrete_powder", "yellow_glazed_terracotta", "yellow_terracotta", "yellow_wool"
    );

    // ══════════════════════════════════════════════════════════════════════
    // ★★★【2026-10-30 修复 #53】原版的 isRedstoneConductor 是**逐 state** 的
    //
    //   上面那张 REDSTONE_CONDUCTORS 是**方块级**表（源自只枚举默认态的旧 dump），
    //   对 29671 个 state 全枚举实测（`tmp-truth/harness/BlockRedstoneCond.java`，
    //   手法同光照：`BlockGetter`(`dvt`) 是**接口** ⇒ 动态代理桩化后直接跑原版
    //   `BlockStateBase.isRedstoneConductor(BlockGetter,BlockPos)`）：
    //     · 我方**少判 226 个 state（0.76%）/ 79 个方块**，多判 0 个：
    //         - `shulker_box` 17 色 × 6 朝向 = **102 个 state** 全是导体
    //           （方块级表只看了默认态…默认态也是导体，故实际是表里整族缺失）；
    //         - 62 种 `*_slab` 的 `type=double` = **124 个 state** 是导体
    //           （`type=top/bottom` 不是）⇒ 双半砖能传电、单半砖不能。
    //   方块级表无法表达"同方块不同 state"这件事，只能逐 state 查。
    //   ⇒ 加载 jar 导出的逐 state 表（格式 `R <stateId> <0|1>`，共 29671 行）；
    //     表缺失时回退上面的方块级表（旧行为）。诊断开关 `-Dcharun.legacyConductor=true`
    //     强制回退（红测用），测试钩子 `setUseVanillaTableForTest`。
    // ══════════════════════════════════════════════════════════════════════

    /** 逐 state 导体表：1=导体 / 0=非导体 / 2=表未列出（回退方块级）。null=未加载。 */
    private static volatile byte[] CONDUCTOR = null;

    /** null = 跟随系统属性；非 null = 测试钩子强制指定。 */
    private static volatile Boolean USE_VANILLA_TABLE = null;

    /** 测试钩子：强制启用/停用逐 state 导体表（null = 恢复跟随系统属性）。 */
    public static void setUseVanillaTableForTest(Boolean v) {
        USE_VANILLA_TABLE = v;
    }

    private static byte[] conductorTable() {
        byte[] t = CONDUCTOR;
        if (t != null) return t;
        boolean legacy = USE_VANILLA_TABLE != null
                ? !USE_VANILLA_TABLE
                : Boolean.getBoolean("charun.legacyConductor");
        if (legacy) {
            System.out.println("[红石] 逐 state 导体表已按开关停用（-Dcharun.legacyConductor）");
            CONDUCTOR = new byte[0];           // 空表 ⇒ 全部回退方块级表
            return CONDUCTOR;
        }
        java.io.File f = new java.io.File("block/vanilla_redstone_cond.txt");
        if (!f.isFile()) {
            System.err.println("[红石] 未找到 block/vanilla_redstone_cond.txt（cwd="
                    + System.getProperty("user.dir") + "），回退方块级导体表");
            CONDUCTOR = new byte[0];
            return CONDUCTOR;
        }
        int[] ids = new int[4096];
        byte[] vals = new byte[4096];
        int n = 0, max = -1;
        try (java.io.BufferedReader r = new java.io.BufferedReader(
                new java.io.InputStreamReader(new java.io.FileInputStream(f),
                    java.nio.charset.StandardCharsets.UTF_8))) {
            String ln;
            while ((ln = r.readLine()) != null) {
                // 格式 `R <stateId> <0|1>` —— ★ 只有两个空格，不能照搬光照表
                // `L <id> <lb> <x>` 的"两段 indexOf"解析（会因缺第三个空格全部跳过）。
                String[] p = ln.trim().split("\\s+");
                if (p.length < 3 || !"R".equals(p[0])) continue;
                int id, v;
                try {
                    id = Integer.parseInt(p[1]);
                    v = Integer.parseInt(p[2]);
                } catch (NumberFormatException nfe) {
                    continue;
                }
                if (id < 0) continue;
                if (n == ids.length) {
                    ids = java.util.Arrays.copyOf(ids, n * 2);
                    vals = java.util.Arrays.copyOf(vals, n * 2);
                }
                ids[n] = id;
                vals[n] = (byte) (v != 0 ? 1 : 0);
                n++;
                if (id > max) max = id;
            }
        } catch (Exception e) {
            System.err.println("[红石] 逐 state 导体表加载失败: " + e.getMessage());
            CONDUCTOR = new byte[0];
            return CONDUCTOR;
        }
        if (max < 0) {
            System.err.println("[红石] 逐 state 导体表解析出 0 行，回退方块级导体表");
            CONDUCTOR = new byte[0];
            return CONDUCTOR;
        }
        byte[] table = new byte[max + 1];
        java.util.Arrays.fill(table, (byte) 2);
        int ones = 0;
        for (int k = 0; k < n; k++) {
            if (ids[k] < table.length) {
                table[ids[k]] = vals[k];
                if (vals[k] == 1) ones++;
            }
        }
        System.out.println("[红石] 逐 state 导体表已加载: " + n + " 个 state, 其中导体 " + ones + " 个");
        CONDUCTOR = table;
        return table;
    }

    /**
     * #54 之前的信号输出语义（**红测基线**，`-Dcharun.legacySignal=true` 启用）：
     * 粉朝所有方向（含 DOWN）、观察者朝 facing 的反方向、没有 lightning_rod / tripwire_hook /
     * detector_rail / target / sculk_sensor / lectern 这 6 族电源。
     */
    private static int signalToStateLegacy(int st, String dir, int dirIdx) {
        String n = BlockStateHelper.getName(st);
        if (n == null) return 0;
        switch (n) {
            case "redstone_wire": {
                String p = BlockStateHelper.getProp(st, "power");
                return p != null ? Integer.parseInt(p) : 0;
            }
            case "redstone_block":
                return 15;
            case "daylight_detector":
                return numProp(st, "power");
            case "lever":
                return "true".equals(BlockStateHelper.getProp(st, "powered")) ? 15 : 0;
            case "redstone_torch", "redstone_wall_torch":
                if (!"true".equals(BlockStateHelper.getProp(st, "lit"))) return 0;
                if (n.equals("redstone_torch")) return "up".equals(dir) ? 0 : 15;
                return dir.equals(BlockStateHelper.getProp(st, "facing")) ? 0 : 15;
            case "trapped_chest":
            case "comparator":
                return -1;
            case "observer":
                return ("true".equals(BlockStateHelper.getProp(st, "powered"))
                        && oppositeDir(dir).equals(BlockStateHelper.getProp(st, "facing"))) ? 15 : 0;
            case "repeater":
                return ("true".equals(BlockStateHelper.getProp(st, "powered"))
                        && dir.equals(BlockStateHelper.getProp(st, "facing"))) ? 15 : 0;
            default:
                if (n.endsWith("_button")) {
                    return "true".equals(BlockStateHelper.getProp(st, "powered")) ? 15 : 0;
                }
                if (n.endsWith("_pressure_plate")) {
                    String pw = BlockStateHelper.getProp(st, "power");
                    if (pw != null) {
                        try { return Integer.parseInt(pw); } catch (Exception ignored) { return 0; }
                    }
                    return "true".equals(BlockStateHelper.getProp(st, "powered")) ? 15 : 0;
                }
                return 0;
        }
    }

    /** 原版 BlockBehaviour.isRedstoneConductor：逐 state 表优先，缺失回退方块级表。 */
    private static boolean isRedstoneConductor(int state) {
        if (state <= 0) return false;
        byte[] t = conductorTable();
        int v = state < t.length ? t[state] : 2;
        if (v != 2) return v == 1;
        String n = BlockStateHelper.getName(state);
        if (n == null) return false;
        int i = n.indexOf(':');
        if (i >= 0) n = n.substring(i + 1);
        return REDSTONE_CONDUCTORS.contains(n);
    }

    /**
     * 原版 SignalGetter.getDirectSignalTo(pos)：方块 pos 被"强充能"的等级
     * = 其 6 个邻居朝 pos 发出的弱信号最大值（仅当 pos 是导体时才有意义）。
     * ★ 排除 redstone_wire：原版 dust 不能强充能方块。
     */
    /**
     * 【#56】某方块**强充能打到的那一格**（原版 `updateNeighborsInFront` 里的
     * `pos.relative(dir.getOpposite())`）。没有/不明确返回 {@code null}。
     *
     * <p>只覆盖"依附关系由 state 唯一决定"的族；中继器/观察者/比较器/绊线钩/避雷针的
     * 输出侧还存在"facing 到底指输入还是输出"的未定论（见 bug_memory ㊻ ⑤），
     * 先不纳入，避免把方向问题混进传播修复里。
     */
    private static int[] strongTarget(int x, int y, int z, int state) {
        String n = BlockStateHelper.getName(state);
        if (n == null) return null;
        if (n.equals("lever") || n.endsWith("_button")) {
            // ★ 不判 powered：**断电那一沿也要通知**（否则火把灭得掉、亮不回来）。
            String face = BlockStateHelper.getProp(state, "face");
            String toward = "floor".equals(face) ? "up"
                    : "ceiling".equals(face) ? "down"
                    : BlockStateHelper.getProp(state, "facing");
            int[] t = facingOffset(oppositeDir(toward));
            return new int[]{x + t[0], y + t[1], z + t[2]};
        }
        // 压力板 / 探测铁轨 / 幽匿感测体 / 讲台：强充能"脚下那块"（原版一律 UP）
        if (n.endsWith("_pressure_plate") || n.equals("detector_rail")
                || n.equals("sculk_sensor") || n.equals("calibrated_sculk_sensor")
                || n.equals("lectern")) {
            return new int[]{x, y - 1, z};
        }
        return null;
    }

    /** 6 个邻居的相对偏移，**下标顺序 = DIR_NAMES**（DOWN,UP,NORTH,SOUTH,WEST,EAST）。 */
    private static final int[][] NEIGHBOR_OFF = {
            {0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}
    };

    /**
     * 原版 `SignalGetter.getDirectSignalTo(pos)`：(bx,by,bz) 被**强充能**的等级。
     *
     * <p>★★★【#55 修复】旧实现把 `neighborOutputTo`（**弱**信号）当强信号用 ⇒
     * 每个电源都能强充能 6 个方向：`redstone_block` 会"强充能"邻居（原版是 0！）、
     * 拉杆/按钮/压力板会强充能六向（原版只充**依附的那一个**）。
     * 现在改查逐 state 的 {@link #strongSignalTo}（`dirIdx` = 从本方块指向电源）。
     */
    private static int directSignalTo(int bx, int by, int bz) {
        if (!isRedstoneConductor(getState(bx, by, bz))) return 0;
        int max = 0;
        for (int d = 0; d < 6; d++) {
            int[] off = NEIGHBOR_OFF[d];
            int nx = bx + off[0], ny = by + off[1], nz = bz + off[2];
            int st = getState(nx, ny, nz);
            if (st == 0) continue;
            String pn = BlockStateHelper.getName(st);
            if ("redstone_wire".equals(pn)) continue;  // ★ 粉不提供强充能
            // ★★【#5 保留 + #55 加强】火把的**强充能一律不参与**：
            //   原版可观察行为是"火把既不充自己的附着块，也不充上方那块"
            //   （用例 `depower` [11]：火把上方实心块旁的灯必须灭；否则火把还会自熄灭）。
            //   而逐 state 表里火把的强充能只有一个方向，两种方向读法各与其中一条矛盾
            //   ⇒ 直接归零，等价于原版可观察行为。火把的**弱**信号不受影响（照常充侧面/下方）。
            if (pn != null && (pn.equals("redstone_torch") || pn.equals("redstone_wall_torch"))) {
                continue;
            }
            int v = strongSignalTo(st, d);
            if (v > max) max = v;
        }
        return max;
    }

    /**
     * 原版 SignalGetter.getSignal(导体感知版 `c`)：
     *   max(方块自身弱信号, 若是导体则 getDirectSignalTo(它))。
     * 这是所有"某方块给目标供多少电"的唯一正确入口。
     */
    private static int signalFromBlock(int sx, int sy, int sz, int tx, int ty, int tz) {
        int own = neighborOutputTo(sx, sy, sz, tx, ty, tz);
        int strong = directSignalTo(sx, sy, sz);
        return Math.max(own, strong);
    }

    /** 原版 hasSignal：某方块朝目标发出的信号 > 0（导体感知）。 */
    private static boolean hasSignalFrom(int sx, int sy, int sz, int tx, int ty, int tz) {
        return signalFromBlock(sx, sy, sz, tx, ty, tz) > 0;
    }

    /** 火把的附着方块坐标：落地火把=正下方；墙火把=其 facing 所指的那一格（附着在墙上）。 */
    private static int[] torchAttachment(int x, int y, int z, int state) {
        String name = BlockStateHelper.getName(state);
        if ("redstone_torch".equals(name)) return new int[]{x, y - 1, z};
        String f = BlockStateHelper.getProp(state, "facing");
        if ("north".equals(f)) return new int[]{x, y, z - 1};
        if ("south".equals(f)) return new int[]{x, y, z + 1};
        if ("west".equals(f))  return new int[]{x - 1, y, z};
        if ("east".equals(f))  return new int[]{x + 1, y, z};
        return new int[]{x, y - 1, z};
    }

    /**
     * 红石火把是否被其**附着方块**通电（用于反转）。
     * 原版：`shouldTurnOff = level.hasSignal(attachment, dirToTorch)`（导体感知）。
     * 旧实现仅 `providesPower(附着方块)`，只认"附着方块本身就是电源"，
     * 于是【拉杆装到方块上 → 方块被充能 → 方块上的火把该灭却不灭】。
     */
    private static boolean torchSupportPowered(int x, int y, int z, int state) {
        int[] sup = torchAttachment(x, y, z, state);
        return hasSignalFrom(sup[0], sup[1], sup[2], x, y, z);
    }

    private static int[] facingOffset(String facing) {
        return switch (facing) {
            case "north" -> new int[]{0, 0, -1};
            case "south" -> new int[]{0, 0, 1};
            case "east"  -> new int[]{1, 0, 0};
            case "west"  -> new int[]{-1, 0, 0};
            case "up"    -> new int[]{0, 1, 0};
            case "down"  -> new int[]{0, -1, 0};
            default      -> new int[]{0, 0, 0};
        };
    }

    private static String oppositeDir(String dir) {
        return switch (dir) {
            case "north" -> "south";
            case "south" -> "north";
            case "east" -> "west";
            case "west" -> "east";
            case "up" -> "down";
            case "down" -> "up";
            default -> dir;
        };
    }

    /** 从某方块接收的输入信号等级 (0..15) */
    private static int inputLevelAt(int x, int y, int z) {
        int s = getState(x, y, z);
        if (s == 0) return 0;
        String n = BlockStateHelper.getName(s);
        if ("redstone_wire".equals(n)) {
            String p = BlockStateHelper.getProp(s, "power");
            return p != null ? Integer.parseInt(p) : 0;
        }
        // #14 比较器链: 背面是另一台比较器(其 facing 朝向本方)时读其模拟输出(深度受限防循环)。
        if ("comparator".equals(n)) {
            Integer depth = COMPARATOR_DEPTH.get();
            int d = depth == null ? 0 : depth;
            if (d >= 8) return 0;
            COMPARATOR_DEPTH.set(d + 1);
            try {
                return comparatorOutputLevel(x, y, z, s);
            } finally {
                COMPARATOR_DEPTH.set(d);
            }
        }
        return providesPower(s) ? 15 : 0;
    }

    private static final ThreadLocal<Integer> COMPARATOR_DEPTH = new ThreadLocal<>();

    /**
     * 比较器当前模拟输出强度 (0-15)。lit=false 时输出 0。
     * 纯计算无副作用, 供 updateComparatorState 与 neighborOutputTo(线→电源读数)复用。
     */
    private static int comparatorOutputLevel(int x, int y, int z, int state) {
        String facing = BlockStateHelper.getProp(state, "facing");
        int[] back = facingOffset(facing);
        int[] left = facingOffset(switch (facing) {
            case "north" -> "west"; case "west" -> "south"; case "south" -> "east"; default -> "north";
        });
        int[] right = facingOffset(switch (facing) {
            case "north" -> "east"; case "east" -> "south"; case "south" -> "west"; default -> "north";
        });
        // ★【#59】facing = 输入侧 ⇒ 主输入读 `pos + facing`（与中继器同一约定）
        int backIn = inputLevelAt(x + back[0], y + back[1], z + back[2]);
        // P8-#6: 背后方块有模拟输出信号时（容器），取填充等级
        int backAnalog = containerAnalogSignal(x + back[0], y + back[1], z + back[2]);
        backIn = Math.max(backIn, backAnalog);
        int sideMax = Math.max(
                inputLevelAt(x + left[0], y + left[1], z + left[2]),
                inputLevelAt(x + right[0], y + right[1], z + right[2]));
        boolean subtract = "subtract".equals(BlockStateHelper.getProp(state, "mode"));
        return subtract ? Math.max(0, backIn - sideMax) : (backIn >= sideMax ? backIn : 0);
    }

    /** 计算比较器应输出状态; 无变化返回 -1 */
    private static int updateComparatorState(int x, int y, int z, int state) {
        int out = comparatorOutputLevel(x, y, z, state);
        boolean lit = out > 0;
        boolean curLit = "true".equals(BlockStateHelper.getProp(state, "powered"));
        if (lit == curLit) return -1;
        return BlockStateHelper.withProp(state, "powered", lit ? "true" : "false");
    }

    /** 中继器: 输入变化后延迟 DELAY*2 游戏刻 再改变输出；实现侧向锁定 (P8-#7) */
    private static void updateRepeater(int x, int y, int z, int state) {
        String facing = BlockStateHelper.getProp(state, "facing");
        int[] back = facingOffset(facing);
        // ★【#59】原版语义：facing = **输入侧**（`DiodeBlock.getInputSignal` 读 `pos.relative(FACING)`），
        //   输出朝 opposite(facing)。项目此前存的是"输出侧"（= 原版的 opposite），
        //   与客户端渲染约定差 180°。已统一到原版约定，所以输入改读 `pos + facing`。
        int in = inputLevelAt(x + back[0], y + back[1], z + back[2]);
        boolean wantLit = in > 0;
        boolean lit = "true".equals(BlockStateHelper.getProp(state, "powered"));

        // 锁定：侧边（左/右）有信号注入本中继器时，保持当前输出不变
        boolean locked = isRepeaterLocked(x, y, z, state);
        String curLocked = BlockStateHelper.getProp(state, "locked");
        if (locked != "true".equals(curLocked)) {
            int nl = BlockStateHelper.withProp(state, "locked", locked ? "true" : "false");
            putState(x, y, z, nl);
            NetworkHandler.broadcastBlockChange(ctxDim(), x, y, z, nl);
        }
        if (locked) return;

        if (wantLit != lit) {
            int delay = 1;
            String ds = BlockStateHelper.getProp(state, "delay");
            if (ds != null) { try { delay = Integer.parseInt(ds); } catch (Exception ignored) {} }
            if (delay < 1) delay = 1;
            if (delay > 4) delay = 4;
            long due = Main.worldAge + delay * 2L; // 1 红石刻 = 2 游戏刻
            long key = posKey(x, y, z);
            scheduledUpdates.add(new ScheduledUpdate(ctxDim(), key, x, y, z, due, "repeater", wantLit));
        }
    }

    /** 判断中继器是否被侧向信号锁定 (P8-#7) */
    private static boolean isRepeaterLocked(int x, int y, int z, int state) {
        String facing = BlockStateHelper.getProp(state, "facing");
        int[] left = facingOffset(switch (facing) {
            case "north" -> "west"; case "west" -> "south"; case "south" -> "east"; default -> "north";
        });
        int[] right = facingOffset(switch (facing) {
            case "north" -> "east"; case "east" -> "south"; case "south" -> "west"; default -> "north";
        });
        int lx = x + left[0], ly = y + left[1], lz = z + left[2];
        int rx = x + right[0], ry = y + right[1], rz = z + right[2];
        return neighborOutputTo(lx, ly, lz, x, y, z) > 0
                || neighborOutputTo(rx, ry, rz, x, y, z) > 0;
    }

    private static void applyComparator(int x, int y, int z, boolean lit) {
        int state = getState(x, y, z);
        if (!"comparator".equals(BlockStateHelper.getName(state))) return;
        boolean cur = "true".equals(BlockStateHelper.getProp(state, "powered"));
        if (cur == lit) return;
        int ns = BlockStateHelper.withProp(state, "powered", lit ? "true" : "false");
        putState(x, y, z, ns);
        NetworkHandler.broadcastBlockChange(ctxDim(), x, y, z, ns);
        onBlockChanged(ctxDim(), x, y, z);
    }

    /** #56：红石火把延迟 2 刻后按调度翻转。 */
    private static void applyTorch(int x, int y, int z, boolean wantLit) {
        int state = getState(x, y, z);
        String n = BlockStateHelper.getName(state);
        if (!n.startsWith("redstone_torch") && !n.startsWith("redstone_wall_torch")) return;
        boolean cur = "true".equals(BlockStateHelper.getProp(state, "lit"));
        if (cur == wantLit) return;
        int ns = BlockStateHelper.withProp(state, "lit", wantLit ? "true" : "false");
        putState(x, y, z, ns);
        NetworkHandler.broadcastBlockChange(ctxDim(), x, y, z, ns);
        onBlockChanged(ctxDim(), x, y, z);
    }

    private static void applyRepeater(int x, int y, int z, boolean lit) {
        int state = getState(x, y, z);
        if (!"repeater".equals(BlockStateHelper.getName(state))) return;
        boolean cur = "true".equals(BlockStateHelper.getProp(state, "powered"));
        if (cur == lit) return;
        int ns = BlockStateHelper.withProp(state, "powered", lit ? "true" : "false");
        putState(x, y, z, ns);
        NetworkHandler.broadcastBlockChange(ctxDim(), x, y, z, ns);
        onBlockChanged(ctxDim(), x, y, z);
    }

    private static void applyObserverOff(int x, int y, int z) {
        int state = getState(x, y, z);
        if (!"observer".equals(BlockStateHelper.getName(state))) return;
        if (!"true".equals(BlockStateHelper.getProp(state, "powered"))) return;
        int ns = BlockStateHelper.withProp(state, "powered", "false");
        putState(x, y, z, ns);
        NetworkHandler.broadcastBlockChange(ctxDim(), x, y, z, ns);
        onBlockChanged(ctxDim(), x, y, z);
    }

    /** 触发相邻红石重新求值（陷阱箱信号变化时调用，默认主世界） */
    public static void updateNeighborsAt(int x, int y, int z) {
        updateNeighborsAt(DimensionType.OVERWORLD, x, y, z);
    }

    /** 维度感知入口：在指定维度上下文中触发相邻红石重新求值 */
    public static void updateNeighborsAt(DimensionType dim, int x, int y, int z) {
        withDim(dim, () -> {
            int[][] n = {{x+1,y,z},{x-1,y,z},{x,y+1,z},{x,y-1,z},{x,y,z+1},{x,y,z-1}};
            for (int[] nb : n) onBlockChanged(ctxDim(), nb[0], nb[1], nb[2]);
        });
    }

    // ── 比较器容器模拟信号 (P8-#6) ───────────────────────────────────────────
    /** 【#77 红测开关】只认容器，特殊方块一律 0（复现旧行为）。 */
    private static final boolean LEGACY_ANALOG = Boolean.getBoolean("charun.legacyAnalog");

    public static int containerAnalogSignal(int x, int y, int z) {
        int st = getState(x, y, z);
        String n = BlockStateHelper.getName(st);
        if (n == null) return 0;
        // MARK_ANALOG_SPECIAL
        // ★★★【#77】比较器的**模拟输入**只认 6 种容器 ⇒ 原版另有 7 类"可读方块"一律返回 0。
        //   公式全部按字节码终裁（`BlockStateBase.getAnalogOutputSignal(state, level, pos, dir)`，
        //   各块类覆写 `protected int a(eoh, dwo, is, iz)`）：
        //   · cake（`eae`）：`(7 - bites) * 2`  ⇒ 0~6 口 → 14,12,10,8,6,4,2
        //   · composter（`ebc`）：`level` 直取 ⇒ 0~8
        //   · beehive / bee_nest（`dzk`）：`honey_level` 直取 ⇒ 0~5
        //   · *_cauldron（`eeg` LayeredCauldron）：`level` 直取 ⇒ 1~3
        //   · respawn_anchor（`egh`）：`floor(charges / 4.0 * 15)` ⇒ 0,3,7,11,15
        //   · end_portal_frame（`eck`）：`eye ? 15 : 0`
        //   · chiseled_bookshelf（`eav`）：最高占用槽位 + 1 ⇒ 0~6
        //   ★ 注意 cake 是**反向**的（吃得越多信号越弱），别照直觉写成 bites+1。
        if (!LEGACY_ANALOG) switch (n) {
            case "cake": {
                int b = numProp(st, "bites");
                return Math.max(0, (7 - Math.min(6, Math.max(0, b))) * 2);
            }
            case "composter":
                return numProp(st, "level");
            case "beehive", "bee_nest":
                return numProp(st, "honey_level");
            case "water_cauldron", "powder_snow_cauldron":
                return numProp(st, "level");
            // ★ 岩浆锅**没有 level 属性**（永远是满的），`eef` 直接 `return 3`。
            case "lava_cauldron":
                return 3;
            case "respawn_anchor": {
                int c = numProp(st, "charges");
                return (int) Math.floor(c / 4.0 * 15.0);
            }
            case "end_portal_frame":
                return "true".equals(BlockStateHelper.getProp(st, "eye")) ? 15 : 0;
            case "chiseled_bookshelf": {
                for (int i = 5; i >= 0; i--) {
                    if ("true".equals(BlockStateHelper.getProp(st, "slot_" + i + "_occupied"))) {
                        return i + 1;
                    }
                }
                return 0;
            }
            // MARK_JUKEBOX
            // 唱片机（`eea` JukeboxBlock）：`blockEntity.getComparatorOutput()` = **曲子的
            // `comparator_output`**（1..15），不是"有唱片就 15"。
            // 项目已把唱片写进 BE 的 `RecordItem`，这里读它 → 查 `block/vanilla_jukebox.txt`。
            case "jukebox":
                return jukeboxSignal(x, y, z);
            default:
                break;
        }
        ContainerStore.Pos p = new ContainerStore.Pos(ctxDim(), x, y, z);
        if (n.equals("chest") || n.equals("trapped_chest") || n.equals("barrel")) {
            return fillSignal(ContainerStore.chest(p).slots, 27);
        }
        if (n.equals("hopper")) {
            return fillSignal(ContainerStore.hopper(p).slots, 5);
        }
        if (n.equals("furnace") || n.equals("blast_furnace") || n.equals("smoker")) {
            return fillSignal(ContainerStore.furnace(p, n).slots, 3);
        }
        if (n.equals("brewing_stand")) {
            return fillSignal(ContainerStore.brewing(p).slots, 5);
        }
        // 潜影箱/发射器/投掷器满度: 分拣线与充能检测要用(此前一律返回 0)
        if (n.endsWith("_shulker_box")) {
            return fillSignal(ContainerStore.chest(p).slots, 27);
        }
        if (n.equals("dispenser") || n.equals("dropper")) {
            return fillSignal(ContainerStore.dispenser(p).slots, 9);
        }
        return 0;
    }

    /**
     * 原版容器满度信号: floor(Σ(count_i/maxStack_i) / slotCount * 14) + (非空 ? 1 : 0)。
     * 按堆叠数折算而非按占用槽位 —— 单槽 32/64 的箱子读数为 8 而不是按槽位算出的 15/2。
     */
    /** 【#78】唱片 → 曲子 `comparator_output`（`block/vanilla_jukebox.txt`，21 张）。 */
    private static java.util.Map<String, Integer> JUKEBOX_SIGNAL = null;

    private static java.util.Map<String, Integer> jukeboxTable() {
        if (JUKEBOX_SIGNAL != null) return JUKEBOX_SIGNAL;
        java.util.Map<String, Integer> m = new java.util.HashMap<>();
        java.io.File f = new java.io.File("block/vanilla_jukebox.txt");
        if (!f.isFile()) f = new java.io.File("../block/vanilla_jukebox.txt");
        if (!f.isFile()) {
            JUKEBOX_SIGNAL = m;
            return JUKEBOX_SIGNAL;
        }
        int rows = 0;
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(
                java.nio.file.Files.newInputStream(f.toPath()),
                java.nio.charset.StandardCharsets.UTF_8))) {
            String ln;
            while ((ln = r.readLine()) != null) {
                String[] q = ln.trim().split("\\s+");
                if (q.length != 4 || !"J".equals(q[0])) continue;
                try {
                    m.put(q[1], Integer.parseInt(q[3]));
                    rows++;
                } catch (NumberFormatException ignored) { }
            }
        } catch (Exception e) {
            System.err.println("[警告] 无法加载 vanilla_jukebox.txt: " + e.getMessage());
            m.clear();
        }
        JUKEBOX_SIGNAL = m;
        if (rows > 0) System.out.println("[数据] 唱片机曲目表 " + rows + " 项");
        return JUKEBOX_SIGNAL;
    }

    /** 唱片机的模拟输出：读 BE 的 `RecordItem` → 曲子 `comparator_output`；无唱片 = 0。 */
    private static int jukeboxSignal(int x, int y, int z) {
        Chunk ch = WorldManager.getChunk(CTX_DIM.get(), x >> 4, z >> 4);
        if (ch == null) return 0;
        org.cloudburstmc.nbt.NbtMap be = ch.getBlockEntity(x & 15, y, z & 15);
        if (be == null || !be.containsKey("RecordItem")) return 0;
        Object rec = be.get("RecordItem");
        if (!(rec instanceof org.cloudburstmc.nbt.NbtMap item)) return 0;
        if (!item.containsKey("id")) return 0;
        String id = String.valueOf(item.get("id"));
        if (id.startsWith("minecraft:")) id = id.substring("minecraft:".length());
        Integer v = jukeboxTable().get(id);
        return v != null ? v : 0;
    }

    private static int fillSignal(int[] slots, int count) {
        float fraction = 0.0f;
        boolean nonEmpty = false;
        for (int i = 0; i < count; i++) {
            int id = slots[2 * i], cnt = slots[2 * i + 1];
            if (id <= 0 || cnt <= 0) continue;
            nonEmpty = true;
            int maxStack = com.CharunCore.server.utils.BlockManager.getStackSize(id);
            if (maxStack <= 0) maxStack = 64;
            fraction += Math.min(1.0f, (float) cnt / maxStack);
        }
        if (!nonEmpty) return 0;
        return Math.min(15, (int) (fraction / count * 14.0f) + 1);
    }

    // ── 音符盒 (P8-#9) ───────────────────────────────────────────────────────
    private static void playNote(int x, int y, int z, int state) {
        String noteStr = BlockStateHelper.getProp(state, "note");
        int note = 0;
        if (noteStr != null) { try { note = Integer.parseInt(noteStr); } catch (Exception ignored) {} }
        if (note < 0) note = 0;
        if (note > 24) note = 24;
        // #32 修复: 客户端对 note_block 的 block_event(0x07) 播粒子, 但声音依赖服务端 sound 包
        // (实测 block_event 只有动效无声音)。双通道: block_event(粒子) + level_sound_event(0x73 声音)。
        NetworkHandler.broadcastBlockEvent(ctxDim(), x, y, z, (byte) 0, (byte) 0);
        String instrument = noteInstrument(x, y, z);
        String sound = "minecraft:block.note_block." + instrument;
        float pitch = (float) Math.pow(2.0, (note - 12) / 12.0);
        for (NetworkHandler p : NetworkHandler.players.values()) {
            if (p.ctx != null && p.ctx.channel().isActive()
                    && p.currentDim == ctxDim()) {
                p.sendSoundAt(sound, x + 0.5, y + 0.5, z + 0.5, 3.0f, pitch);
            }
        }
    }

    /** 玩家右键音符盒调音时发声（维度由调用方上下文决定）。 */
    public static void playNoteManual(DimensionType dim,
                                      int x, int y, int z, int state) {
        withDim(dim, () -> playNote(x, y, z, state));
    }

    /** 依据下方（或上方可穿透乐器块）方块决定音符盒乐器，近似原版映射 */
    private static String noteInstrument(int x, int y, int z) {
        int below = getState(x, y - 1, z);
        String bn = BlockStateHelper.getName(below);
        if (bn != null) {
            if (bn.contains("glass") || bn.equals("sea_lantern") || bn.equals("beacon")) return "hat";
            if (bn.equals("sand") || bn.equals("gravel") || bn.contains("concrete_powder")) return "snare";
            if (bn.contains("wood") || bn.contains("planks") || bn.contains("log") || bn.equals("note_block")) return "bass";
            if (bn.contains("stone") || bn.equals("cobblestone") || bn.equals("obsidian") || bn.equals("bedrock")) return "basedrum";
            if (bn.equals("clay") || bn.contains("terracotta")) return "flute";
            if (bn.equals("gold_block")) return "bell";
            if (bn.equals("ice") || bn.equals("packed_ice") || bn.equals("blue_ice")) return "chime";
            if (bn.equals("bone_block")) return "xylophone";
            if (bn.equals("iron_block")) return "iron_xylophone";
            if (bn.equals("soul_sand")) return "cow_bell";
            if (bn.equals("pumpkin") || bn.equals("melon")) return "didgeridoo";
            if (bn.equals("emerald_block")) return "bit";
            if (bn.equals("hay_block")) return "banjo";
            if (bn.equals("glowstone")) return "pling";
        }
        return "harp";
    }

    // ── TNT 爆炸 (P8-#15 best-effort)：按抗性近似、生成掉落物、对实体造成伤害 ──
    /** 激活 TNT: 移除方块并生成"点燃的 TNT"实体(带 FUSE 元数据, 客户端渲染闪烁),
     *  引信走游戏刻(EntityManager.tick), 到时经 ExplosionEngine 爆炸(连锁/水下规则生效)。 */
    public static void primeTnt(DimensionType dim, int x, int y, int z, int fuseTicks) {
        int state = WorldManager.getBlockState(dim, x, y, z);
        if (!"tnt".equals(BlockStateHelper.getName(state))) return;
        putDimState(dim, x, y, z, 0);
        NetworkHandler.broadcastBlockChange(dim, x, y, z, 0);
        Entity tnt =
                new Entity(
                        EntityManager.allocateId(), 0, x + 0.5, y, z + 0.5);
        tnt.typeName = "tnt";
        tnt.dim = dim;
        tnt.tntFuse = Math.max(10, fuseTicks);
        tnt.vx = (java.util.concurrent.ThreadLocalRandom.current().nextDouble() - 0.5) * 0.1;
        tnt.vy = 0.2;
        tnt.vz = (java.util.concurrent.ThreadLocalRandom.current().nextDouble() - 0.5) * 0.1;
        EntityManager.addEntity(tnt);
        for (NetworkHandler p : NetworkHandler.players.values()) {
            if (p.ctx == null || p.currentDim != dim) continue;
            p.sendSoundAt("minecraft:entity.tnt.primed", x + 0.5, y + 0.5, z + 0.5, 1.0f, 1.0f);
        }
    }

    private static void putDimState(DimensionType dim, int x, int y, int z, int state) {
        WorldManager.setBlock(dim, x, y, z, state);
    }

    private static void detonate(int tx, int ty, int tz) {
        putState(tx, ty, tz, 0);
        NetworkHandler.broadcastBlockChange(ctxDim(), tx, ty, tz, 0);
        int r = 3; // 近似原版 TNT 半径
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -r; dy <= r; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    if (dist > r + 0.5) continue;
                    int ex = tx + dx, ey = ty + dy, ez = tz + dz;
                    int s = getState(ex, ey, ez);
                    String en = BlockStateHelper.getName(s);
                    if (s == 0 || "air".equals(en)) continue;
                    // 不可破坏集合（近似原版爆炸抗性）
                    if ("bedrock".equals(en) || "obsidian".equals(en) || "end_portal".equals(en)
                            || "end_gateway".equals(en) || "reinforced_deepslate".equals(en)
                            || "crying_obsidian".equals(en)) continue;
                    // 外圈按距离概率破坏，近似抗性衰减
                    if (dist > 1.5 && Math.random() > (r + 1 - dist) / (r + 1)) continue;
                    putState(ex, ey, ez, 0);
                    NetworkHandler.broadcastBlockChange(ctxDim(), ex, ey, ez, 0);
                }
            }
        }
        // 对范围内实体造成伤害与击退 (best-effort)
        for (Entity e : EntityManager.getAllEntities()) {
            double d = Math.sqrt((e.x - tx) * (e.x - tx) + (e.y - ty) * (e.y - ty) + (e.z - tz) * (e.z - tz));
            if (d > r + 1) continue;
            float dmg = (float) (r + 1 - d);
            if (dmg > 0) {
                e.health -= dmg;
                EntityManager.broadcastEntityHurt(e);
                if (e.health <= 0) EntityManager.removeEntity(e.id);
            }
        }
    }

    /** 注册需 tick 扫描的器件 (观察者/压力板) */
    /** 坐标 key: 原版 BlockPos 编码 (x 26位高, z 26位中, y 12位低)。修复旧编码 x<<32|z32|y16 的位冲突(z 高16位被 y 覆盖)。 */
    private static long posKey(int x, int y, int z) {
        return ((long) x & 0x3FFFFFFL) << 38 | ((long) z & 0x3FFFFFFL) << 12 | ((long) y & 0xFFFL);
    }

    private static int keyX(long key) { return (int) (key >> 38); }
    private static int keyZ(long key) { return (int) ((key << 26) >> 38); }
    private static int keyY(long key) { return (int) ((key << 52) >> 52); }

    /** 注册观察者/压力板（默认主世界） */
    public static void registerTracked(int x, int y, int z, String name) {
        registerTracked(DimensionType.OVERWORLD, x, y, z, name);
    }

    /** 维度感知入口：注册观察者/压力板到指定维度集合 */
    public static void registerTracked(DimensionType dim, int x, int y, int z, String name) {
        long key = posKey(x, y, z);
        if (name.equals("observer")) {
            trackedObservers.get(dim).add(key);
            // 以"当前正面方块"作为基线: 放置观察者本身不该发脉冲(原版如此),
            // 但之后正面任何状态变化都必须立刻产生脉冲。
            // ★★★【#57 修复】基线必须 **putIfAbsent**，不能每次注册都覆盖：
            //   `registerTracked` 会在**每个邻居变化**时被调用，而"观察者正面的方块变了"
            //   恰恰也是一次邻居变化 ⇒ 旧实现先把基线刷成新值，监视循环随后比较"新旧相等"
            //   ⇒ **永远检测不到变化、观察者完全不输出**（用例 `timing` D 段实测）。
            String facing = BlockStateHelper.getProp(getState(x, y, z), "facing");
            int[] off = facingOffset(facing);
            observerLastSeen.get(dim).putIfAbsent(key, getState(x + off[0], y + off[1], z + off[2]));
        }
        else if (name.endsWith("_pressure_plate")) trackedPlates.get(dim).add(key);
        else if (name.equals("daylight_detector")) trackedDaylight.get(dim).add(key);
    }

    /** 主循环每 tick 调用: 处理定时更新 + 观察者/压力板扫描（各维度独立处理） */
    public static void tick() {
        try {
            long now = Main.worldAge; // P8-#10: 基于游戏 tick 计数，而非墙钟
            for (DimensionType dim : DimensionType.values()) {
                withDim(dim, () -> {
                    java.util.List<ScheduledUpdate> due = new java.util.ArrayList<>();
                    for (ScheduledUpdate u : scheduledUpdates) {
                        if (u.dim == dim && u.due <= now) due.add(u);
                    }
                    for (ScheduledUpdate u : due) {
                        if (scheduledUpdates.remove(u)) {
                            if ("repeater".equals(u.kind)) applyRepeater(u.x, u.y, u.z, u.value);
                            else if ("observer_off".equals(u.kind)) applyObserverOff(u.x, u.y, u.z);
                            else if ("torch".equals(u.kind)) applyTorch(u.x, u.y, u.z, u.value);
                            else if ("comparator".equals(u.kind)) applyComparator(u.x, u.y, u.z, u.value);
                            else if ("piston".equals(u.kind)) applyPiston(u.x, u.y, u.z, u.value);
                            else if ("dispenser".equals(u.kind))
                                dispenseFrom(u.dim, u.x, u.y, u.z, u.value);
                        }
                    }

                    for (long key : trackedObservers.get(dim)) {
                        int x = keyX(key);
                        int z = keyZ(key);
                        int y = keyY(key);
                        int state = getState(x, y, z);
                        if (!"observer".equals(BlockStateHelper.getName(state))) { trackedObservers.get(dim).remove(key); observerLastSeen.get(dim).remove(key); continue; }
                        String facing = BlockStateHelper.getProp(state, "facing");
                        int[] off = facingOffset(facing);
                        int frontState = getState(x + off[0], y + off[1], z + off[2]);
                        Integer last = observerLastSeen.get(dim).get(key);
                        if (last == null) { observerLastSeen.get(dim).put(key, frontState); continue; }
                        if (last != frontState) {
                            observerLastSeen.get(dim).put(key, frontState);
                            int ns = BlockStateHelper.withProp(state, "powered", "true");
                            putState(x, y, z, ns);
                            NetworkHandler.broadcastBlockChange(ctxDim(), x, y, z, ns);
                            onBlockChanged(ctxDim(), x, y, z);
                            // P8-#8: 精确 1 红石刻(2 游戏刻) 脉冲，基于游戏 tick
                            scheduledUpdates.add(new ScheduledUpdate(dim, key, x, y, z, now + 2, "observer_off", false));
                        }
                    }

                    for (long key : trackedPlates.get(dim)) {
                        int x = keyX(key);
                        int z = keyZ(key);
                        int y = keyY(key);
                        int state = getState(x, y, z);
                        String n = BlockStateHelper.getName(state);
                        if (n == null || (!n.equals("pressure_plate") && !n.startsWith("weighted_pressure_plate") && !n.endsWith("_pressure_plate"))) {
                            trackedPlates.get(dim).remove(key); continue;
                        }
                        // #31: 轻质/重质压力板按实体数量输出分级信号(原版 WeightedPressurePlateBlock):
                        // 轻质 maxWeight=15, 重质=150; signal = ceil(min(count,max)/max * 15)。
                        // 曾只做二值 -> 轻质板放几个物品/掉落物信号始终 15, 且普通压力板受影响。
                        int signal;
                        if (n.startsWith("light_weighted_pressure_plate")) {
                            signal = weightedPlateSignal(dim, x, y, z, 15);
                        } else if (n.startsWith("heavy_weighted_pressure_plate")) {
                            signal = weightedPlateSignal(dim, x, y, z, 150);
                        } else {
                            signal = entityOnPlate(dim, x, y, z) ? 15 : 0;
                        }
                        String curPower = BlockStateHelper.getProp(state, "power");
                        int cur = 0;
                        if (curPower != null) { try { cur = Integer.parseInt(curPower); } catch (Exception ignored) {} }
                        if (signal != cur) {
                            int ns = BlockStateHelper.withProp(state, "power", String.valueOf(signal));
                            putState(x, y, z, ns);
                            NetworkHandler.broadcastBlockChange(ctxDim(), x, y, z, ns);
                            onBlockChanged(ctxDim(), x, y, z);
                        }
                    }

                    // #19 修复: 重复命令方块(repeating_command_block)供电时每 tick 执行其命令。
                    for (long key : new java.util.ArrayList<>(trackedCommandBlocks.get(dim))) {
                        int x = keyX(key), y = keyY(key), z = keyZ(key);
                        int state = getState(x, y, z);
                        String n = BlockStateHelper.getName(state);
                        if (!"repeating_command_block".equals(n)) { trackedCommandBlocks.get(dim).remove(key); continue; }
                        if (!"true".equals(BlockStateHelper.getProp(state, "powered"))) {
                            trackedCommandBlocks.get(dim).remove(key); continue;
                        }
                        executeCommandBlock(x, y, z);
                    }

                    // 阳光传感器：每 20 游戏刻(=1 秒)按昼夜重算输出，变化时刷新并触发相邻红石重求值
                    if (now % 20 == 0) {
                        for (long key : trackedDaylight.get(dim)) {
                            int x = keyX(key), y = keyY(key), z = keyZ(key);
                            int state = getState(x, y, z);
                            String n = BlockStateHelper.getName(state);
                            if (n == null || !n.equals("daylight_detector")) { trackedDaylight.get(dim).remove(key); continue; }
                            int sig = daylightSignal(state);
                            String curP = BlockStateHelper.getProp(state, "power");
                            int cur = 0;
                            if (curP != null) { try { cur = Integer.parseInt(curP); } catch (Exception ignored) {} }
                            if (sig != cur) {
                                int ns = BlockStateHelper.withProp(state, "power", String.valueOf(sig));
                                putState(x, y, z, ns);
                                NetworkHandler.broadcastBlockChange(ctxDim(), x, y, z, ns);
                                onBlockChangedInner(x, y, z);
                            }
                        }
                    }
                });
            }
        } catch (Exception e) {
            // 红石 tick 异常不得影响主循环
        }
    }

    private static boolean entityOnPlate(DimensionType dim, int x, int y, int z) {
        // 玩家 (P8-#13)
        for (NetworkHandler p : NetworkHandler.players.values()) {
            if (p.ctx == null || p.isDead || p.currentDim != dim) continue;
            int px = (int) Math.floor(p.x);
            int py = (int) Math.floor(p.y);
            int pz = (int) Math.floor(p.z);
            if (px == x && pz == z && (py == y || py == y - 1)) return true;
        }
        // 生物 / 物品实体 (P8-#13 best-effort)
        for (Entity e : EntityManager.getAllEntities()) {
            if (e.dim != dim) continue;
            int ex = (int) Math.floor(e.x);
            int ey = (int) Math.floor(e.y);
            int ez = (int) Math.floor(e.z);
            if (ex == x && ez == z && (ey == y || ey == y - 1 || ey == y - 2)) return true;
        }
        return false;
    }

    /** #31 轻质/重质压力板: 统计板上实体数量(玩家+生物+掉落物), 按 maxWeight 映射为 0-15 信号。 */
    private static int weightedPlateSignal(DimensionType dim, int x, int y, int z, int maxWeight) {
        int count = 0;
        for (NetworkHandler p : NetworkHandler.players.values()) {
            if (p.ctx == null || p.isDead || p.currentDim != dim) continue;
            int px = (int) Math.floor(p.x);
            int py = (int) Math.floor(p.y);
            int pz = (int) Math.floor(p.z);
            // #31 修复: 仅板面正上方(实体脚部在板 y 或 y-1), 排除 y-2(板下实体误触发)。
            if (px == x && pz == z && (py == y || py == y - 1)) count++;
        }
        for (Entity e : EntityManager.getAllEntities()) {
            if (e.dim != dim) continue;
            // 排除玩家(上面已计), 仅计生物/掉落物
            if (e instanceof com.CharunCore.server.world.entity.MobEntity) {
                int ex = (int) Math.floor(e.x);
                int ey = (int) Math.floor(e.y);
                int ez = (int) Math.floor(e.z);
                if (ex == x && ez == z && (ey == y || ey == y - 1)) count++;
            } else if (e instanceof com.CharunCore.server.world.entity.ItemEntity) {
                // 掉落物: 允许 y 略低于板面(物品沉入板内半格), 但排除 y-2(板下方误触发)
                int ex = (int) Math.floor(e.x);
                int ey = (int) Math.floor(e.y);
                int ez = (int) Math.floor(e.z);
                if (ex == x && ez == z && (ey == y || ey == y - 1)) count++;
            }
        }
        if (count <= 0) return 0;
        int capped = Math.min(count, maxWeight);
        // 原版: ceil(capped/maxWeight * 15)
        return (capped * 15 + maxWeight - 1) / maxWeight;
    }
}
