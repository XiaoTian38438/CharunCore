package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.entity.MobEntity;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * #74 回归：**实体碰撞箱尺寸**（原版 `EntityType.getDimensions()`）。
 *
 * <p>★★★ 尺寸不是"显示细节"：它决定服务端能否把生物塞进某格（刷怪位置校验）、
 * 实体能否通过 1 格高的缝隙、碰撞与挤压判定、以及骑乘/传送的落点。
 * 项目在 `MobEntity` 构造函数里手写了一张 `switch` 表，漏项就退化成默认 `0.6 × 1.8`。
 *
 * <p>真值：`block/vanilla_entity_size.txt`（jar 导出，157 个实体）。
 */
public final class TestEntitySize {

    /** 项目 `MobEntity` 已实现的生物（构造函数 switch 里出现过的名字）。 */
    private static final String[] IMPLEMENTED = {
            "blaze", "cat", "cave_spider", "chicken", "cow", "creeper", "enderman", "ghast",
            "glow_squid", "hoglin", "horse", "iron_golem", "llama", "magma_cube", "phantom",
            "pig", "piglin", "piglin_brute", "pillager", "rabbit", "ravager", "sheep", "shulker",
            "skeleton", "slime", "snow_golem", "spider", "squid", "strider", "villager",
            "vindicator", "witch", "wither", "wither_skeleton", "wolf", "zoglin", "zombie",
            "zombified_piglin",
    };

    public static void run() {
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        h.section("#74 实体碰撞箱尺寸");

        // ── A 定点硬编码（覆盖"手写表已知错的"与"漏项退化默认"两类）──
        Object[][] fixed = {
                {"zombie", 0.6, 1.95}, {"skeleton", 0.6, 1.99},
                {"cow", 0.9, 1.4}, {"ravager", 1.95, 2.2},
                {"chicken", 0.4, 0.7}, {"spider", 1.4, 0.9},
                {"enderman", 0.6, 2.9}, {"creeper", 0.6, 1.7},
                {"ghast", 4.0, 4.0}, {"iron_golem", 1.4, 2.7},
                {"wither", 0.9, 3.5}, {"wolf", 0.6, 0.85},
        };
        int bad = 0;
        StringBuilder bm = new StringBuilder();
        for (Object[] row : fixed) {
            String n = (String) row[0];
            double w = (Double) row[1], hh = (Double) row[2];
            MobEntity m = new MobEntity(0, n, 0, 200, 0);
            if (Math.abs(m.width - w) > 1e-6 || Math.abs(m.height - hh) > 1e-6) {
                bad++;
                if (bm.length() < 260) bm.append(n).append(" 我方").append(fmt(m.width))
                        .append("x").append(fmt(m.height)).append(" 原版")
                        .append(fmt(w)).append("x").append(fmt(hh)).append("; ");
            }
        }
        h.expect("★A 定点 " + fixed.length + " 种实体尺寸（不符 " + bad + (bad > 0 ? "：" + bm : "") + "）",
                bad == 0);

        // ── B 项目已实现的 38 种逐一对比 ──
        Map<String, double[]> truth = readTruth();
        int cmp = 0, mismatch = 0;
        StringBuilder mm = new StringBuilder();
        for (String n : IMPLEMENTED) {
            // 史莱姆/岩浆怪的尺寸随**体型**变化（`0.52 × size`），真值表存的是 size1，
            // 单独在 ★D 段按 `0.52 × slimeSize` 断言。
            if ("slime".equals(n) || "magma_cube".equals(n)) continue;
            double[] t = truth.get(n);
            if (t == null) continue;
            cmp++;
            MobEntity m = new MobEntity(0, n, 0, 200, 0);
            if (Math.abs(m.width - t[0]) > 1e-6 || Math.abs(m.height - t[1]) > 1e-6) {
                mismatch++;
                if (mm.length() < 400) mm.append(n).append(" 我方").append(fmt(m.width))
                        .append("x").append(fmt(m.height)).append(" 原版")
                        .append(fmt(t[0])).append("x").append(fmt(t[1])).append("; ");
            }
        }
        h.expect("★B 已实现 " + cmp + " 种实体逐一对比尺寸（不一致 " + mismatch
                        + (mismatch > 0 ? "：" + mm : "") + "）",
                cmp >= 35 && mismatch == 0);

        // ── D 史莱姆/岩浆怪：尺寸 = 0.52 × 体型（原版 `SlimeEntity.getDimensions`）──
        int slimeBad = 0;
        StringBuilder sb = new StringBuilder();
        for (String n : new String[]{"slime", "magma_cube"}) {
            MobEntity m = new MobEntity(0, n, 0, 200, 0);
            double want = 0.52 * m.slimeSize;
            if (Math.abs(m.width - want) > 1e-6 || Math.abs(m.height - want) > 1e-6) {
                slimeBad++;
                sb.append(n).append(" size=").append(m.slimeSize).append(" 我方")
                        .append(fmt(m.width)).append(" 应为").append(fmt(want)).append("; ");
            }
        }
        h.expect("★D 史莱姆/岩浆怪尺寸 = 0.52 × 体型（旧公式 `0.52*size+0.32` 会偏大 60%）"
                + (slimeBad > 0 ? "：" + sb : ""), slimeBad == 0);

        // ── C 真值表本身规模自检（防导出漂移）──
        h.expect("★C 真值表覆盖 157 个实体（实测 " + truth.size() + "）", truth.size() == 157);

        h.report("#74 实体碰撞箱尺寸");
        FarmHarness.teardownAll();
    }

    private static Map<String, double[]> readTruth() {
        Map<String, double[]> out = new HashMap<>();
        File f = new File("block/vanilla_entity_size.txt");
        if (!f.isFile()) f = new File("../block/vanilla_entity_size.txt");
        if (!f.isFile()) return out;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                Files.newInputStream(f.toPath()), StandardCharsets.UTF_8))) {
            String ln;
            while ((ln = r.readLine()) != null) {
                String[] p = ln.trim().split("\\s+");
                if (p.length != 4 || !"Z".equals(p[0])) continue;
                try {
                    out.put(p[1], new double[]{Double.parseDouble(p[2]), Double.parseDouble(p[3])});
                } catch (NumberFormatException ignored) { }
            }
        } catch (Exception ignored) { }
        return out;
    }

    private static String fmt(double v) {
        return String.format("%.3f", v);
    }

    private TestEntitySize() {}
}
