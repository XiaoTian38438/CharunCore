package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 方块域轴④c：**红石导体（isRedstoneConductor）逐 state 对拍**。
 *
 * <p>参考 {@code block/vanilla_redstone_cond.txt}（原版 jar 导出，见
 * {@code tmp-truth/harness/BlockRedstoneCond.java}）：`R <stateId> <0|1>`。
 * 手法：`isRedstoneConductor(BlockGetter, BlockPos)` 的参数 `BlockGetter`（`dvt`）是**接口**
 * ⇒ 动态代理桩化成全空气世界，逐 state 直接跑原版判定。
 *
 * <p>为什么逐 state：旧的 `VanillaCondDump` 只枚举了 1142 个方块的**默认态**，
 * 而原版是 per-state（活塞伸出态、双半砖、含水台阶…都可能不同）。
 */
public final class ProbeRedstoneCond {

    public static void main(String[] args) throws Exception {
        BlockStateHelper.init();

        File f = new File("block/vanilla_redstone_cond.txt");
        if (!f.isFile()) f = new File("../block/vanilla_redstone_cond.txt");
        Map<Integer, Integer> van = new LinkedHashMap<>();
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String ln;
            while ((ln = r.readLine()) != null) {
                if (!ln.startsWith("R ")) continue;
                String[] p = ln.split(" ");
                if (p.length < 3) continue;
                int v = Integer.parseInt(p[2]);
                if (v >= 0) van.put(Integer.parseInt(p[1]), v);
            }
        }
        System.out.println("=== 红石导体逐 state 对拍（参考 " + van.size() + " 个 state） ===");

        Method isCond = Class.forName("com.CharunCore.server.world.RedstoneEngine")
            .getDeclaredMethod("isRedstoneConductor", int.class);
        isCond.setAccessible(true);

        int bad = 0, checked = 0, over = 0, under = 0;
        Map<String, int[]> byBlock = new TreeMap<>();   // name -> {不一致, 总数}
        Map<String, String> ex = new TreeMap<>();
        for (Map.Entry<Integer, Integer> e : van.entrySet()) {
            int id = e.getKey();
            String nm = BlockStateHelper.getName(id);
            if (nm == null) continue;
            checked++;
            boolean ours = (Boolean) isCond.invoke(null, id);
            int want = e.getValue();
            int[] cnt = byBlock.computeIfAbsent(nm, k -> new int[2]);
            cnt[1]++;
            if ((ours ? 1 : 0) != want) {
                bad++;
                cnt[0]++;
                if (want == 1) under++; else over++;
                if (!ex.containsKey(nm)) ex.put(nm, "state " + id + " 原版=" + want + " 我方=" + (ours ? 1 : 0));
            }
        }
        System.out.println("比对 state 数 = " + checked);
        System.out.println("不一致 = " + bad + String.format("（%.2f%%）", 100.0 * bad / Math.max(1, checked))
            + "  其中 我方多判=" + over + "  我方少判=" + under);

        List<Map.Entry<String, int[]>> bads = new ArrayList<>();
        for (Map.Entry<String, int[]> e : byBlock.entrySet()) if (e.getValue()[0] > 0) bads.add(e);
        bads.sort((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]));
        System.out.println("受影响方块数 = " + bads.size());
        for (int i = 0; i < Math.min(20, bads.size()); i++) {
            Map.Entry<String, int[]> e = bads.get(i);
            System.out.println("   " + e.getKey() + " : " + e.getValue()[0] + "/" + e.getValue()[1]
                + "   " + ex.get(e.getKey()));
        }
        System.out.flush();
        System.exit(0);
    }

    private ProbeRedstoneCond() {}
}
