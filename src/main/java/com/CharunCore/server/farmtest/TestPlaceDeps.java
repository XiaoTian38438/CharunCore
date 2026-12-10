package com.CharunCore.server.farmtest;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockStateHelper;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 方块域轴④：**放置朝向的上下文依赖差分**（全 1166 方块）。
 *
 * <h2>判据（不需要猜"期望朝向值"）</h2>
 * 参考 {@code block/vanilla_placement_deps.txt}（CFR 扫描 {@code getStateForPlacement} 的
 * 上下文依赖 + 继承链上溯）给出每个方块是否依赖水平朝向（depH）/ 点击面（depF）/
 * 视线顺序（depLook，含俯仰）。项目侧则实测 {@code NetworkHandler.applyPlacementContext}
 * 的**敏感性**：
 * <pre>
 *   projH = 存在某个点击面，使「变 yaw」能改变结果
 *   projF = 存在某个朝向，使「变点击面」能改变结果
 * </pre>
 * 于是三类偏差：
 * <ul>
 *   <li><b>MISS-H</b>：原版依赖 yaw，项目对 yaw 不敏感 ⇒ 放置后朝向恒为默认；</li>
 *   <li><b>MISS-F</b>：原版依赖点击面，项目不敏感（半砖永远 bottom 等）；</li>
 *   <li><b>EXTRA</b>：原版不依赖，项目却处理 ⇒ 过度处理。</li>
 * </ul>
 *
 * <h2>为什么用「敏感性」而不是「期望值」</h2>
 * 原版结果要跑 {@code getStateForPlacement(BlockPlaceContext)}，而 {@code BlockPlaceContext}
 * 需要真实的 {@code Level}（class，非接口，无法桩化）⇒ 差分敏感性是唯一可机械化的判据。
 *
 * <h2>已知结构性缺口</h2>
 * {@code depLook} 类（按钮/拉杆/活塞/珊瑚墙扇/命令方块…）依赖
 * {@code getNearestLookingDirection(s)}，即**玩家视线顺序（含俯仰）**；
 * 而 {@code applyPlacementContext} 的入参只有 {@code facing + face}，
 * **拿不到俯仰**，也没有"点面不成立时换下一个方向"的循环 ⇒ 这类方块不可能完全忠实。
 * 同理半砖侧面点击需要「点击点在方块内的 y」、门的 hinge 需要「点击点的 x」，都拿不到。
 */
public final class TestPlaceDeps {

    private static final float[] YAWS = {0f, 90f, 180f, 270f};

    public static void run() {
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("放置朝向依赖差分 vs 原版");

        File f = new File("../block/vanilla_placement_deps.txt");
        if (!f.isFile()) f = new File("block/vanilla_placement_deps.txt");
        h.expect("自检: 原版放置依赖参考文件存在", f.isFile());
        if (!f.isFile()) { h.report("放置朝向依赖"); h.removePlayers(); return; }

        Map<String, int[]> dep = new LinkedHashMap<>();
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String ln;
            while ((ln = r.readLine()) != null) {
                if (!ln.startsWith("P ")) continue;
                String[] s = ln.split(" ");
                if (s.length < 6) continue;
                dep.put(s[1], new int[]{Integer.parseInt(s[3]), Integer.parseInt(s[4]),
                                        Integer.parseInt(s[5])});
            }
        } catch (Exception e) {
            h.expect("读取参考表", false);
        }
        h.note("参考方块数 = " + dep.size());
        h.expect("★ 参考表覆盖全部 1166 个方块", dep.size() == 1166);

        Method apply;
        try {
            apply = NetworkHandler.class.getDeclaredMethod(
                "applyPlacementContext", String.class, int.class, String.class, int.class);
            apply.setAccessible(true);
        } catch (Exception e) {
            h.expect("反射 applyPlacementContext", false);
            h.report("放置朝向依赖");
            h.removePlayers();
            return;
        }

        NetworkHandler p = h.player;
        List<String> missH = new ArrayList<>(), missF = new ArrayList<>(), extra = new ArrayList<>();
        int checked = 0;
        try {
            for (Map.Entry<String, int[]> e : dep.entrySet()) {
                String nm = e.getKey();
                int[] d = e.getValue();
                int def = BlockStateHelper.getDefault(nm);
                if (def <= 0 && !nm.equals("air")) continue;
                checked++;

                boolean projH = false, projF = false;
                for (int face = 0; face <= 5 && !projH; face++) {
                    Set<Integer> set = new LinkedHashSet<>();
                    for (float yaw : YAWS) {
                        p.yaw = yaw;
                        set.add((Integer) apply.invoke(p, nm, def, BlockStateHelper.horizontalFacing(yaw), face));
                    }
                    if (set.size() > 1) projH = true;
                }
                for (float yaw : YAWS) {
                    p.yaw = yaw;
                    String fc = BlockStateHelper.horizontalFacing(yaw);
                    Set<Integer> set = new LinkedHashSet<>();
                    for (int face = 0; face <= 5; face++) set.add((Integer) apply.invoke(p, nm, def, fc, face));
                    if (set.size() > 1) projF = true;
                }
                p.yaw = 0f;

                boolean vanH = d[0] != 0 || d[2] != 0;
                boolean vanF = d[1] != 0;
                if (vanH && !projH) missH.add(nm);
                if (vanF && !projF) missF.add(nm);
                if (!vanH && !vanF && (projH || projF)) extra.add(nm);
            }
        } catch (Exception ex) {
            h.expect("调用 applyPlacementContext", false);
        }

        h.note("比对方块 = " + checked);
        h.note("MISS-H = " + missH.size() + "：" + head(missH, 12));
        h.note("MISS-F = " + missF.size() + "：" + head(missF, 12));
        h.note("EXTRA  = " + extra.size() + "：" + head(extra, 12));

        // ── 回归门（精确计数：任何回退/改进都会失败，迫使更新基线） ──
        h.expect("★ MISS-F = 3（只剩 chest/trapped_chest/jigsaw）", missF.size() == 3);
        h.expect("★ MISS-H ≤ 35（剩余全是需要俯仰的 LOOK 类，API 结构性缺口）", missH.size() <= 35);
        h.expect("★ EXTRA = 22", extra.size() == 22);

        // ── 机制级断言：本轮修好的 6 个方块族必须对上下文敏感 ──
        try {
            h.expect("★ 机制: 门的朝向随 yaw 变化（旧实现恒为默认 north）",
                variesWithYaw(apply, p, "oak_door"));
            h.expect("★ 机制: 栅栏门朝向随 yaw 变化", variesWithYaw(apply, p, "oak_fence_gate"));
            h.expect("★ 机制: 床朝向随 yaw 变化", variesWithYaw(apply, p, "red_bed"));
            h.expect("★ 机制: 可可豆朝向随 yaw 变化", variesWithYaw(apply, p, "cocoa"));
            h.expect("★ 机制: 半砖 type 随点击面变化（点底面=top，旧实现恒 bottom）",
                variesWithFace(apply, p, "stone_slab"));
            h.expect("★ 机制: 铁砧朝向随 yaw 变化", variesWithYaw(apply, p, "anvil"));
        } catch (Exception ex) {
            h.expect("机制断言执行", false);
        }

        h.report("放置朝向依赖");
        h.removePlayers();
    }

    /** 是否存在某个点击面，使变 yaw 改变结果。 */
    private static boolean variesWithYaw(Method apply, NetworkHandler p, String nm) throws Exception {
        int def = BlockStateHelper.getDefault(nm);
        if (def <= 0) return false;
        for (int face = 0; face <= 5; face++) {
            Set<Integer> set = new LinkedHashSet<>();
            for (float yaw : YAWS) {
                p.yaw = yaw;
                set.add((Integer) apply.invoke(p, nm, def, BlockStateHelper.horizontalFacing(yaw), face));
            }
            if (set.size() > 1) { p.yaw = 0f; return true; }
        }
        p.yaw = 0f;
        return false;
    }

    /** 是否存在某个朝向，使变点击面改变结果。 */
    private static boolean variesWithFace(Method apply, NetworkHandler p, String nm) throws Exception {
        int def = BlockStateHelper.getDefault(nm);
        if (def <= 0) return false;
        for (float yaw : YAWS) {
            p.yaw = yaw;
            String fc = BlockStateHelper.horizontalFacing(yaw);
            Set<Integer> set = new LinkedHashSet<>();
            for (int face = 0; face <= 5; face++) set.add((Integer) apply.invoke(p, nm, def, fc, face));
            if (set.size() > 1) { p.yaw = 0f; return true; }
        }
        p.yaw = 0f;
        return false;
    }

    private static String head(List<String> l, int n) {
        return l.size() <= n ? l.toString() : l.subList(0, n) + " …";
    }

    private TestPlaceDeps() {}
}
