package com.CharunCore.server.farmtest;

import com.CharunCore.server.Main;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.WorldManager;
import com.CharunCore.server.world.entity.Entity;
import com.CharunCore.server.world.entity.EntityManager;
import com.CharunCore.server.world.entity.MobEntity;

import java.util.HashSet;
import java.util.Set;

/**
 * #29：恶魂生成在地里而不是岩浆池上方。
 *
 * <h2>根因（反编译原版对照 + 实测坐实，非推测）</h2>
 * 原版恶魂是 {@code FlyingMob}，落点类型注册为
 * {@code SpawnPlacements.NO_RESTRICTIONS}（"哪里都行"），真正的约束来自
 * {@code NaturalSpawner.isValidPositionForMob} 里的
 * {@code level.noCollision(entityType.getSpawnAABB(x,y,z))} ——
 * 即 <b>4x4x4 的整只包围盒必须不与任何方块碰撞</b>。所以原版恶魂只出现在开阔空中
 * （下界岩浆海上方的巨大空腔、洞顶空间），绝不会卡在方块里。
 *
 * <p>项目有两处叠加偏差：
 * <ol>
 *   <li>{@code MobEntity} 的尺寸表**漏了 {@code ghast}**，退化成默认 0.6x1.95 ——
 *       服务端据此认为它能塞进 2 格高的小坑，而客户端按原版 4x4x4 渲染；</li>
 *   <li>刷怪走的是**地面怪**的 {@code findSpawnY}（"站在实心地面上的 2 格净空"）。</li>
 * </ol>
 * 两者叠加 → 恶魂被放进洞里 → 实机表现为"生成在地里而不是岩浆池上方"。
 *
 * <h2>实测（{@code Probe29b}，真实下界地形，5 轮 x 4000 刻，**生成瞬间**测量）</h2>
 * <pre>
 *   修前：91 只恶魂，35 只（38.5%）生成时 4x4x4 被方块占据
 *   修后：93 只恶魂， 2 只（ 2.2%）                    ← 余下 2 只为"生成后 1 刻内已飞动"的测量延迟
 * </pre>
 * 注意：恶魂会飞，**必须在生成瞬间测量** —— 4000 刻后再测会被移动污染
 * （早期版本 {@code Probe29} 就是这么量错的，修前/修后都测成 46%~71%）。
 *
 * <h2>本用例断言</h2>
 * <ol>
 *   <li>★ 恶魂尺寸为原版 4.0 x 4.0；</li>
 *   <li>★ 真实下界地形上刷出的恶魂，**生成瞬间** 4x4x4 全空率 ≥90%（修前 61.5%）；</li>
 *   <li>样本量 ≥30（否则统计无意义）。</li>
 * </ol>
 * 红测：回退飞行落点分支 + 去掉 ghast 尺寸 → 断言 1、2 打挂（实测全空率 61.5%）。
 */
public final class TestGhastSpawn {

    /** 分轮数 x 每轮刻数（下界地形较便宜）。 */
    private static final int ROUNDS = 5;
    private static final int TICKS_PER_ROUND = 4000;

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.THE_NETHER, 0, 64, 0);
        FarmHarness.section("#29 恶魂生成落点");

        // ── 1. 尺寸（确定性断言） ─────────────────────────────────────────
        MobEntity probe = new MobEntity(EntityManager.allocateId(), "ghast", 0, 0, 0);
        h.expect("★ 恶魂尺寸为原版 4.0 x 4.0（实测 " + probe.width + " x " + probe.height + "）",
            Math.abs(probe.width - 4.0) < 1e-6 && Math.abs(probe.height - 4.0) < 1e-6);

        // ── 2. 真实下界地形上刷怪，生成瞬间测量 ───────────────────────────
        // 不铺平台 —— 用真实下界地形（有顶有壁的小空腔正是"卡在地里"的场景）。
        h.forceLoadRegion(-3, 3, -3, 3);
        h.naturalSpawning(true);
        Main.difficulty = 2;
        Main.dayTime = 6000;
        h.player.gameMode = 1;   // 见 TestNaturalSpawning：避免假玩家被怪打死导致刷怪停摆

        Set<Integer> seen = new HashSet<>();
        int free = 0, embedded = 0, sampleMinY = Integer.MAX_VALUE, sampleMaxY = Integer.MIN_VALUE;

        for (int round = 0; round < ROUNDS; round++) {
            h.clearEntities();
            seen.clear();
            for (int i = 0; i < TICKS_PER_ROUND; i++) {
                h.tickOnce();
                for (Entity e : EntityManager.getAllEntities()) {
                    if (!(e instanceof MobEntity m) || e.dim != DimensionType.THE_NETHER) continue;
                    if (!"ghast".equals(m.entityName)) continue;
                    if (!seen.add(e.id)) continue;          // 只在"刚出现"那一 tick 测量
                    sampleMinY = Math.min(sampleMinY, (int) m.y);
                    sampleMaxY = Math.max(sampleMaxY, (int) m.y);
                    if (free4x4x4(m)) free++; else embedded++;
                }
            }
        }
        h.naturalSpawning(false);

        int total = free + embedded;
        double ratio = total == 0 ? 0 : (double) free / total;
        h.note("生成瞬间采样 " + total + " 只恶魂，y ∈ [" + sampleMinY + ".." + sampleMaxY
            + "]；4x4x4 全空 " + free + "，被方块占据 " + embedded
            + String.format("（全空率 %.1f%%）", ratio * 100));
        h.expect("样本量 ≥30（实测 " + total + "）", total >= 30);
        h.expect("★ 恶魂生成瞬间 4x4x4 全空率 ≥90%（原版 noCollision 保证；修前 61.5%，实测 "
                + String.format("%.1f%%", ratio * 100) + "）",
            ratio >= 0.90);

        h.report("#29 恶魂生成落点");
    }

    /** 以恶魂脚底为中心，检查 4x4x4（宽 4、高 4）是否全为空气 —— 原版 getSpawnAABB 的 noCollision 等价物。 */
    private static boolean free4x4x4(MobEntity m) {
        int x0 = (int) Math.floor(m.x - 2.0);
        int z0 = (int) Math.floor(m.z - 2.0);
        int y0 = (int) Math.floor(m.y);
        for (int dx = 0; dx < 4; dx++)
            for (int dz = 0; dz < 4; dz++)
                for (int dy = 0; dy < 4; dy++)
                    if (WorldManager.getBlockState(DimensionType.THE_NETHER, x0 + dx, y0 + dy, z0 + dz) != 0)
                        return false;
        return true;
    }

    private TestGhastSpawn() {}
}
