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
import java.util.TreeMap;

/**
 * 方块域轴④：**放置朝向的上下文依赖差分**。
 *
 * <p>参考 {@code block/vanilla_placement_deps.txt}（CFR 源码扫描 + 继承链上溯）给出每个方块
 * 的原版 {@code getStateForPlacement} 依赖哪类上下文：
 * {@code NONE / H / F / HF / LOOK / LOOKH / LOOKF / LOOKHF / OTHER}。
 *
 * <p>项目侧不猜"期望朝向值"，而是实测 {@code NetworkHandler.applyPlacementContext} 的**变化性**：
 * 固定 clicked face、变玩家水平朝向 ⇒ 结果是否变化（= 是否处理水平朝向）；
 * 固定朝向、变 clicked face ⇒ 结果是否变化（= 是否处理点击面）。
 *
 * <p>这样得到的判据不依赖我对方块语义的理解：
 * <ul>
 *   <li><b>MISS</b>：原版依赖 H/LOOK，项目对朝向完全不敏感 ⇒ 该方块放置后朝向永远是默认值；</li>
 *   <li><b>EXTRA</b>：原版 NONE/OTHER，项目却对朝向/点击面敏感 ⇒ 过度处理。</li>
 * </ul>
 *
 * <p>⚠ LOOK 类（按钮/拉杆/活塞/活板门/避雷针…）依赖 {@code getNearestLookingDirection(s)}，
 * 即**玩家视线顺序（含俯仰）**；而 {@code applyPlacementContext} 的入参只有
 * {@code facing + face}，**结构上拿不到俯仰** ⇒ 这类方块不可能完全忠实，只能近似。
 */
public final class ProbePlaceDeps {

    /** 4 个 yaw，覆盖南北东西（yaw=0 ⇒ south）。 */
    private static final float[] YAWS = {0f, 90f, 180f, 270f};

    public static void main(String[] args) throws Exception {
        BlockStateHelper.init();
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        NetworkHandler p = h.player;

        Method apply = NetworkHandler.class.getDeclaredMethod(
            "applyPlacementContext", String.class, int.class, String.class, int.class);
        apply.setAccessible(true);

        File f = new File("block/vanilla_placement_deps.txt");
        if (!f.isFile()) f = new File("../block/vanilla_placement_deps.txt");
        Map<String, int[]> dep = new LinkedHashMap<>();   // name -> {depH, depF, depLook}
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String ln;
            while ((ln = r.readLine()) != null) {
                if (!ln.startsWith("P ")) continue;
                String[] s = ln.split(" ");
                if (s.length < 6) continue;
                dep.put(s[1], new int[]{Integer.parseInt(s[3]), Integer.parseInt(s[4]), Integer.parseInt(s[5])});
            }
        }
        System.out.println("=== 放置朝向依赖差分（参考 " + dep.size() + " 方块） ===");

        int checked = 0;
        List<String> missH = new ArrayList<>(), missF = new ArrayList<>(), extra = new ArrayList<>();
        Map<String, Integer> missHByCat = new TreeMap<>();

        for (Map.Entry<String, int[]> e : dep.entrySet()) {
            String nm = e.getKey();
            int[] d = e.getValue();
            int def = BlockStateHelper.getDefault(nm);
            if (def <= 0 && !nm.equals("air")) continue;
            checked++;

            // 项目侧敏感性：
            //   projH = **存在某个点击面**，使「变 yaw」能改变结果
            //   projF = **存在某个朝向**，使「变点击面」能改变结果
            // ★ 不能固定 face=1 测 yaw：活塞/发射器/命令方块这类只在**侧面**放置时才用 yaw，
            //   固定顶面会把它们误判成"不处理朝向"。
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

            boolean vanH = d[0] != 0 || d[2] != 0;   // 依赖水平朝向 或 视线顺序（都需 yaw）
            boolean vanF = d[1] != 0;                 // 依赖点击面

            if (vanH && !projH) {
                missH.add(nm);
                missHByCat.merge((d[2] != 0 ? "LOOK" : "") + (d[0] != 0 ? "H" : ""), 1, Integer::sum);
            }
            if (vanF && !projF) missF.add(nm);
            if (!vanH && !vanF && (projH || projF)) extra.add(nm);
        }

        System.out.println("比对方块 = " + checked);
        System.out.println("★ MISS-H（原版依赖水平朝向，项目对朝向不敏感） = " + missH.size());
        System.out.println("   按原版类别: " + missHByCat);
        System.out.println("   前 20: " + head(missH, 20));
        System.out.println("★ MISS-F（原版依赖点击面，项目对点击面不敏感） = " + missF.size());
        System.out.println("   前 20: " + head(missF, 20));
        System.out.println("★ EXTRA（原版不依赖，项目却处理） = " + extra.size());
        System.out.println("   前 20: " + head(extra, 20));
        System.out.flush();
        System.exit(0);
    }

    private static String head(List<String> l, int n) {
        return l.size() <= n ? l.toString() : l.subList(0, n) + " …";
    }

    private ProbePlaceDeps() {}
}
