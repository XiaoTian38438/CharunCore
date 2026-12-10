package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.SupportEngine;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * 方块域轴④b：**支撑需求（canSurvive）对拍**。
 *
 * <p>参考 {@code block/vanilla_can_survive.txt}（原版 jar 导出，见
 * {@code tmp-truth/harness/VanillaCanSurvive.java}）：{@code S <name> <mask>}，
 * mask 第 i 位 = 在第 i 个场景下原版 {@code canSurvive} 为 true。场景：
 * <pre>
 *   0 全空气  1 下方 stone  2 上方 stone  3 北 stone
 *   4 南 stone  5 西 stone  6 东 stone  7 下方 water
 * </pre>
 * <b>判据：mask 第 0 位（全空气）为 0 ⇒ 该方块需要支撑</b>。
 *
 * <p>项目侧对应 {@code SupportEngine.needsSupport(name)}（硬编码名字列表）。
 *
 * <p>★ 手法：`canSurvive` 的参数 `LevelReader`（混淆 `dwr`）是**接口**，
 * 用 {@code java.lang.reflect.Proxy} 桩化后即可在无真实世界的情况下拿原版真值。
 */
public final class ProbeSupport {

    public static void main(String[] args) throws Exception {
        com.CharunCore.server.utils.BlockStateHelper.init();

        File f = new File("block/vanilla_can_survive.txt");
        if (!f.isFile()) f = new File("../block/vanilla_can_survive.txt");
        Map<String, Integer> mask = new LinkedHashMap<>();
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String ln;
            while ((ln = r.readLine()) != null) {
                if (!ln.startsWith("S ")) continue;
                String[] p = ln.split(" ");
                if (p.length < 3) continue;
                mask.put(p[1], Integer.parseInt(p[2]));
            }
        }
        System.out.println("=== 支撑需求对拍（参考 " + mask.size() + " 方块） ===");

        List<String> miss = new ArrayList<>(), extra = new ArrayList<>();
        int vanNeed = 0, ourNeed = 0, both = 0;
        for (Map.Entry<String, Integer> e : mask.entrySet()) {
            String nm = e.getKey();
            boolean vanNeeds = (e.getValue() & 1) == 0;
            boolean ourNeeds = SupportEngine.needsSupport(nm);
            if (vanNeeds) vanNeed++;
            if (ourNeeds) ourNeed++;
            if (vanNeeds && ourNeeds) both++;
            if (vanNeeds && !ourNeeds) miss.add(nm);
            if (!vanNeeds && ourNeeds) extra.add(nm);
        }
        System.out.println("原版需要支撑 = " + vanNeed + "   项目判定需要支撑 = " + ourNeed
            + "   交集 = " + both);
        System.out.println("★ MISS（原版需要支撑、项目不判 ⇒ **会悬空**） = " + miss.size());
        System.out.println("   全部: " + miss);
        System.out.println("★ EXTRA（原版不需要、项目判需要 ⇒ 放不下去） = " + extra.size());
        System.out.println("   全部: " + extra);
        System.out.flush();
        System.exit(0);
    }

    private ProbeSupport() {}
}
