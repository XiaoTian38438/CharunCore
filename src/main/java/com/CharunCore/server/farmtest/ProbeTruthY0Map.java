package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * #46 临时探针：用方块代号打印真值 y=10..17 的水平切片，直接看清结构形态。
 *
 * <p>动因：真值 y=0..15 有 499 格 cave_air + 286 air，而我方为 0。
 * 已确认该带同时含晶洞分层（smooth_basalt/calcite/amethyst_block）与
 * 矿井方块（oak_planks/oak_fence/cobweb），但原版矿井 Y 基准是 seaLevel(63)，
 * 与 y=0..15 对不上 —— 所以这一带的 cave_air 到底出自什么，必须**看形态**而非推测。
 */
public final class ProbeTruthY0Map {

    static final String TRUTH = "tmp-truth/world";

    public static void main(String[] args) {
        BlockStateHelper.init();
        int cx = args.length > 0 ? Integer.parseInt(args[0]) : 0;
        int cz = args.length > 1 ? Integer.parseInt(args[1]) : 0;

        File region = new File(TRUTH + "/region");
        NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
        if (tn == null) {
            System.out.println("区块加载失败");
            System.exit(1);
        }
        Map<Integer, int[]> truth = decode(tn);

        Map<Character, String> legend = new LinkedHashMap<>();
        for (int y = 10; y <= 17; y++) {
            int[] sec = truth.get(y >> 4);
            if (sec == null) continue;
            System.out.println("--- y=" + y + " ---");
            for (int lz = 0; lz < 16; lz++) {
                StringBuilder sb = new StringBuilder();
                for (int lx = 0; lx < 16; lx++) {
                    String n = name(sec[((y & 15) << 8) | (lz << 4) | lx]);
                    char c = code(n);
                    legend.putIfAbsent(c, n);
                    sb.append(c);
                }
                System.out.println(sb);
            }
        }
        System.out.println("--- 图例 ---");
        legend.forEach((k, v) -> System.out.println("  " + k + " = " + v));
        System.out.flush();
        System.exit(0);
    }

    private static char code(String n) {
        switch (n) {
            case "cave_air": return '.';
            case "air": return ',';
            case "stone": return '#';
            case "deepslate": return 'd';
            case "andesite": return 'a';
            case "diorite": return 'o';
            case "granite": return 'g';
            case "dirt": return 'D';
            case "gravel": return 'G';
            case "smooth_basalt": return 'B';
            case "calcite": return 'C';
            case "amethyst_block": return 'A';
            case "budding_amethyst": return 'U';
            case "small_amethyst_bud": return 'u';
            case "medium_amethyst_bud": return 'v';
            case "large_amethyst_bud": return 'w';
            case "amethyst_cluster": return 'x';
            case "oak_planks": return 'P';
            case "oak_fence": return 'F';
            case "oak_log": return 'L';
            case "cobweb": return 'W';
            case "cobblestone": return 'S';
            case "mossy_cobblestone": return 'M';
            case "spawner": return 'Z';
            case "water": return '~';
            case "lava": return '!';
            case "tuff": return 't';
            case "clay": return 'y';
            case "bedrock": return '=';
            default: return '?';
        }
    }

    private static String name(int st) {
        if (st == 0) return "air";
        String n = BlockStateHelper.getName(st);
        if (n == null) return "?" + st;
        return n.startsWith("minecraft:") ? n.substring(10) : n;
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

    private ProbeTruthY0Map() {
    }
}