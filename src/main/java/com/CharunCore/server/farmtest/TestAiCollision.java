package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.entity.Entity;
import com.CharunCore.server.world.entity.MobEntity;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * #12：生物 AI 把草等装饰物看成完整方块；生物默认跳跃但无法跳过高 1 格的地方。
 *
 * <h2>根因一：碰撞判据是"硬编码方块名白名单"（反编译原版对照 + 实测坐实）</h2>
 * 原版 {@code WalkNodeEvaluator.isBlocked} / 实体碰撞的判据是
 * <b>该方块的碰撞箱是否为空</b>：草、花、树苗、蘑菇、作物、藤蔓、海草、火把、水、岩浆
 * 都无碰撞箱 → 可穿过；台阶/楼梯/栅栏/玻璃/树叶有碰撞箱 → 阻挡。
 * <p>旧 {@code Entity.isSolidAt} 手写了一份白名单，**漏了 38 类装饰方块**
 * （实测 {@code Probe12}：65 项里 38 项"无碰撞箱却被判成实心"）——
 * 郁金香/雏菊/牡丹/向日葵/丁香/玫瑰丛、甘蔗、各种蘑菇与菌类、下界苗/菌索、垂滴叶、
 * 洞穴藤蔓/垂泪藤/缠怨藤、发光地衣、幽匿脉络、垂根、海草、海带、甜浆果丛、
 * 小麦/胡萝卜/土豆/甜菜根、落叶、野花…… → 生物被它们挡住/绕路/原地打转。
 * 反向还漏了一处：荷叶有碰撞箱却被判成可穿过。
 * <p>修复：改用 {@code BlockManager.hasCollision}（来自 {@code blockCollisionShapes.json}
 * 的原版碰撞形状），并以 {@code collisionShapesLoaded()} 做兜底
 * （表载入失败时回退 {@code isSolidOpaque}，否则一切皆可穿过会让实体掉出世界）。
 *
 * <h2>根因二：跳跃初速没补偿"重力先于移动"</h2>
 * 原版 {@code LivingEntity} 用 {@code vy = 0.42}，但重力在**移动之后**施加
 * （{@code travel} 先 move 再 {@code dy - 0.08}），首刻整跳 0.42 → 最大升高 **1.2519 格**。
 * 本引擎 {@code Entity.tickPhysics} 是**先施重力再移动** → 首刻只升 0.34 →
 * 0.34+0.26+0.18+0.10+0.02 = **0.90 格 < 1.0** → 跳不上 1 格台阶，一直原地打转。
 * <p>修复：取 {@code JUMP_VELOCITY = 0.49} → 0.41+0.33+0.25+0.17+0.09+0.01 = **1.26 格**，
 * 几乎精确复现原版 1.25（滞空同为 ~6 刻）。选择改常量而非翻转物理顺序：后者会同时改变
 * 所有实体的自由落体/抛射物/摔落伤害，回归面太大。
 *
 * <h2>本用例断言</h2>
 * <ol>
 *   <li>★ 65 项装饰方块的 {@code isSolidAt} 必须与 {@code hasCollision} 完全一致（误判 0 项）；</li>
 *   <li>★ 对照组（stone/木板/台阶/栅栏/玻璃/树叶）仍必须判为实心；</li>
 *   <li>★ 跳跃最大升高 &gt;1.0 格（实测 1.26；旧实现 0.90）。</li>
 * </ol>
 * 红测：① 回退 {@code isSolidAt} 到白名单 → 断言 1 打挂（38 项）；② 把 {@code JUMP_VELOCITY}
 * 改回 0.42 → 断言 3 打挂（0.90）。
 */
public final class TestAiCollision {

    /** 装饰方块（应当"无碰撞箱 → 可穿过"）。 */
    private static final String[] DECORATION = {
        "short_grass", "tall_grass", "fern", "large_fern", "dead_bush",
        "dandelion", "poppy", "blue_orchid", "allium", "cornflower",
        "oxeye_daisy", "azure_bluet", "red_tulip", "orange_tulip", "white_tulip",
        "pink_tulip", "lily_of_the_valley", "wither_rose", "torchflower",
        "sunflower", "lilac", "rose_bush", "peony", "pink_petals",
        "sugar_cane", "brown_mushroom", "red_mushroom", "crimson_fungus", "warped_fungus",
        "nether_sprouts", "warped_roots", "crimson_roots", "small_dripleaf",
        "cave_vines", "weeping_vines", "twisting_vines", "glow_lichen", "sculk_vein",
        "hanging_roots", "seagrass", "kelp", "sweet_berry_bush",
        "wheat", "carrots", "potatoes", "beetroots", "torch", "redstone_torch",
        "snow", "vine", "leaf_litter", "wildflowers",
    };

    /** 对照组（有碰撞箱 → 必须判为实心）。 */
    private static final String[] SOLID_CONTROL = {
        "stone", "oak_planks", "oak_slab", "oak_fence", "glass", "oak_leaves",
        "lily_pad", "bamboo", "lantern", "grass_block", "dirt", "sand",
    };

    /** 入口保持无受检异常（FarmTestMain 用 {@code Runnable} 调用）。 */
    public static void run() {
        try {
            runInner();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static void runInner() throws Exception {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        h.buildArena(6, 12, "stone");
        FarmHarness.section("#12 生物 AI 碰撞判据 + 跳跃高度");

        Method isSolid = Entity.class.getDeclaredMethod("isSolidAt",
            double.class, double.class, double.class);
        isSolid.setAccessible(true);
        MobEntity probe = h.spawnMob("zombie", 0, 201, 0);

        // ── 1. 装饰方块必须与碰撞形状数据一致 ────────────────────────────
        List<String> wrongSolid = new ArrayList<>();   // 无碰撞箱却判实心
        List<String> wrongFree = new ArrayList<>();    // 有碰撞箱却判可穿过
        for (String n : DECORATION) {
            h.rawSet(3, 201, 0, h.stateOf(n));
            boolean solid = (boolean) isSolid.invoke(probe, 3.5, 201.0, 0.5);
            boolean hasColl = BlockManager.hasCollision(n);
            // 无碰撞箱却判成实心 = 会把生物挡住（#12 的症状）
            if (!hasColl && solid) wrongSolid.add(n);
            // 有碰撞箱却判成可穿过 = 反向漏判
            if (hasColl && !solid) wrongFree.add(n);
        }
        h.note("装饰方块 " + DECORATION.length + " 项：误判实心 " + wrongSolid.size()
            + "，误判可穿过 " + wrongFree.size());
        h.expect("★ 装饰方块判定与碰撞形状完全一致（误判实心 " + wrongSolid.size()
            + ": " + wrongSolid + "；误判可穿过 " + wrongFree + "）",
            wrongSolid.isEmpty() && wrongFree.isEmpty());

        // ── 2. 对照组仍必须是实心（防"一刀切放行"） ──────────────────────
        List<String> bad = new ArrayList<>();
        for (String n : SOLID_CONTROL) {
            h.rawSet(3, 201, 0, h.stateOf(n));
            boolean solid = (boolean) isSolid.invoke(probe, 3.5, 201.0, 0.5);
            if (!solid) bad.add(n);
        }
        h.expect("★ 对照组（石头/木板/台阶/栅栏/玻璃/树叶/荷叶…）仍判为实心（异常 " + bad + "）",
            bad.isEmpty());

        // ── 3. 跳跃最大升高 ──────────────────────────────────────────────
        Field jf = MobEntity.class.getDeclaredField("JUMP_VELOCITY");
        jf.setAccessible(true);
        double jumpV = jf.getDouble(null);
        h.note("生产跳跃初速 JUMP_VELOCITY = " + jumpV);

        h.rawFill(-4, 200, -4, 4, 200, 4, "stone");
        h.rawFill(-4, 201, -4, 4, 212, 4, "air");
        MobEntity jumper = h.spawnMob("zombie", 0, 201, 0);
        jumper.vx = 0; jumper.vz = 0; jumper.vy = 0; jumper.onGround = true;
        for (int i = 0; i < 5; i++) jumper.tickPhysics();     // 落稳
        double y0 = jumper.y;
        jumper.vy = jumpV;
        jumper.onGround = false;
        double maxY = y0;
        for (int i = 0; i < 40; i++) {
            jumper.tickPhysics();
            maxY = Math.max(maxY, jumper.y);
        }
        double rise = maxY - y0;
        h.note(String.format("起跳 y=%.3f 最高 y=%.3f 最大升高=%.3f 格", y0, maxY, rise));
        h.expect(String.format("★ 跳跃最大升高 >1.0 格（旧实现 0.90；实测 %.3f）", rise), rise > 1.0);
        h.expect(String.format("★ 跳跃高度接近原版 1.25 格（实测 %.3f，容差 ±0.15）", rise),
            Math.abs(rise - 1.2519) < 0.15);

        h.report("#12 生物 AI 碰撞与跳跃");
    }

    private TestAiCollision() {}
}
