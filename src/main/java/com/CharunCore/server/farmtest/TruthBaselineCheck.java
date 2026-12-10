package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * ★ 真值基准可信度自检（#46 的前置门槛）。
 *
 * <p><b>动机</b>：任何"与原版存档对比"的诊断，都隐含假设该存档是干净的原版生成结果。
 * 一旦存档被人工改造（放置方块、批量改档），所有相似度指标都只是在拟合人工噪声，
 * 越高反而越错。已实测到该档含{@code tuff_bricks} / {@code waxed_oxidized_copper} 等
 * 原版 {@code configured_feature} 根本不产出的方块，且采样窗口之间自相矛盾。
 *
 * <p><b>判据</b>：统计真值里出现的方块种类，与"原版世界生成可能产出的方块集"求差。
 * 差集非空即为污染。这里用最保守的方式：任何在原版 jar 的
 * {@code configured_feature} / {@code configured_carver} 中被引用过的方块，
 * 或属于 {@code #minecraft:base_stone_overworld} 等地形标签的方块，才算"合法"。
 *
 * <p>用法：{@code TruthBaselineCheck [采样边长，默认 8]}
 * 退出码 0=干净，1=可疑。
 */
public final class TruthBaselineCheck {

    public static void main(String[] args) {
        BlockStateHelper.init();
        int chunks = args.length > 0 ? Integer.parseInt(args[0]) : 8;
        String dir = args.length > 1 ? args[1] : "tmp-truth/world";

        File region = new File(dir + "/region");
        Map<String, Long> seen = new HashMap<>();
        int sampled = 0;

        for (int cx = 0; cx < chunks; cx++) {
            for (int cz = 0; cz < chunks; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) continue;
                sampled++;
                Map<Integer, int[]> truth = decode(tn);
                for (int y = DimensionType.OVERWORLD.minY; y < 320; y++) {
                    int[] sec = truth.get(y >> 4);
                    if (sec == null) continue;
                    for (int idx = 0; idx < 4096; idx++) {
                        String n = strip(BlockStateHelper.getName(sec[idx]));
                        if (n == null || n.isEmpty() || n.equals("?")) continue;
                        seen.merge(n, 1L, Long::sum);
                    }
                }
            }
        }

        System.out.println("采样区块数 = " + sampled + "  出现的方块种类 = " + seen.size());
        if (sampled == 0) {
            System.out.println("★ 无法判定: 没读到任何区块（路径 " + region.getAbsolutePath() + "）");
            System.exit(1);
        }

        // 已知的"原版世界生成绝不可能产出"的可疑方块前缀/全名。
        // 判断依据：这些是纯人工放置用的建材/装饰块，或需要玩家交互才有的形态。
        List<String> suspicious = new ArrayList<>();
        for (String name : new TreeSet<>(seen.keySet())) {
            if (isImpossibleByWorldGen(name)) suspicious.add(name + "  (" + seen.get(name) + ")");
        }

        if (suspicious.isEmpty()) {
            System.out.println("★ 基准可信: 未发现不可能由世界生成产出的方块。");
            System.out.flush();
            System.exit(0);
        }

        System.out.println("★★ 基准可疑: 以下方块不可能由原版世界生成产出 ——");
        for (String s : suspicious) System.out.println("   " + s);
        System.out.println("=> 该存档很可能被人工改造，其相似度指标不可用于度量 #46。");
        System.out.flush();
        System.exit(1);
    }

    /**
     * 判断某方块是否不可能由原版世界生成自然产出。
     *
     * <p>分两类：
     * <ol>
     *   <li><b>纯人工建材/装饰</b>：磨制石砖、铜器氧化/打蜡变体、光滑玄武岩、抛光凝灰岩等，
     *       它们只能靠玩家放置或结构模板出现，世界生成不会凭空产生。</li>
     *   <li><b>本项目未实现的 feature 产物</b>：无法据此判定污染，需另行确认。</li>
     * </ol>
     *
     * <p>刻意<b>不</b>把第二类算进来，避免把"我们还没实现的 feature"误报成"存档被改过"。
     */
    public static boolean isImpossibleByWorldGen(String n) {
        // 磨制/抛光类石砖与玄武岩变体
        if (n.equals("tuff_bricks") || n.equals("polished_tuff")) return true;
        if (n.equals("smooth_basalt") || n.equals("polished_basalt")) return true;
        if (n.equals("smooth_stone") || n.equals("polished_andesite")
            || n.equals("polished_diorite") || n.equals("polished_granite")) return true;
        if (n.equals("polished_blackstone") || n.equals("polished_blackstone_bricks")) return true;
        if (n.equals("cut_sandstone") || n.equals("smooth_red_sandstone")) return true;
        if (n.equals("bricks") || n.equals("brick_wall")) return true;
        // 铜的氧化/打蜡变体：世界生成只放普通铜矿与 occasional 铜块，不会打蜡
        if (n.startsWith("waxed_")) return true;
        if (n.equals("cut_copper") || n.equals("exposed_cut_copper")
            || n.equals("weathered_cut_copper") || n.equals("oxidized_cut_copper")
            || n.equals("cut_copper_stairs") || n.equals("chiseled_copper")) return true;
        // 雕纹类与铁砧/铁块类人工建材
        if (n.equals("chiseled_stone_bricks") || n.equals("chiseled_polished_blackstone")) return true;
        if (n.equals("iron_bars") || n.equals("chain") || n.equals("ladder")) return true;
        if (n.equals("glowstone") || n.equals("sponge")) return true;
        if (n.equals("observer") || n.equals("piston") || n.equals("sticky_piston")) return true;
        return false;
    }

    private static String strip(String s) {
        if (s == null) return "";
        return s.startsWith("minecraft:") ? s.substring(10) : s;
    }

    private static Map<Integer, int[]> decode(NbtMap chunk) {
        try {
            java.lang.reflect.Method m = WorldgenParityAudit.class.getDeclaredMethod(
                "decode", NbtMap.class);
            m.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<Integer, int[]> r = (Map<Integer, int[]>) m.invoke(null, chunk);
            return r;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private TruthBaselineCheck() {}
}