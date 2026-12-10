package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.worldgen.structure2.RandomSpreadStructurePlacement;
import com.CharunCore.server.worldgen.structure2.StructureSet;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtType;

import java.io.File;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 真值档矿井结构层溯源：直接读真值区块 NBT 的 {@code structures}(引用) 与
 * {@code structure_starts}(起点全量)，与 project 的 isStructureChunk(jar 验证过) 对照。
 *
 * <p>目的：判定"真值档结构层不可信"（2026-10-13 ⑧ 的块级间接结论）是否成立——
 * 若真值引用的矿井起点 chunk 与 jar 算法的 17 锚点不一致，即直接证据。
 */
public final class ProbeTruthStructStarts {

    public static void main(String[] args) {
        BlockStateHelper.init();
        int r = args.length > 0 ? Integer.parseInt(args[0]) : 32;
        File region = new File("tmp-truth/world/region");

        // ── 1) 收集真值 full 区块的 mineshaft 结构引用(起点 chunk) ──
        Set<Long> truthRefs = new HashSet<>();
        Set<Long> truthStarts = new HashSet<>();
        int full = 0, notFull = 0, missing = 0;
        NbtMap sample = null;
        for (int cx = -r; cx < r; cx++) {
            for (int cz = -r; cz < r; cz++) {
                NbtMap tn = AnvilManager.loadChunkNbt(region, cx, cz);
                if (tn == null) { missing++; continue; }
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) { notFull++; continue; }
                full++;
                NbtMap structs = tn.getCompound("structures");
                NbtMap refs = structs.getCompound("References");
                if (!refs.isEmpty()) {
                    // ★ 1.21 格式: References.<id> = long[] , 每个 long = (z<<32)|(x&0xFFFFFFFF)
                    // ★ cloudburstmc 把 long 列表解成 long[]; getList(LONG) 对 long[] 返回**空列表**(非 null)
                    Object raw = refs.get("minecraft:mineshaft");
                    if (raw instanceof long[] la) {
                        for (long v : la) truthRefs.add(key((int) (v & 0xFFFFFFFFL), (int) (v >> 32)));
                    } else if (raw instanceof java.util.List<?> lst) {
                        for (Object o : lst) {
                            if (o instanceof Long v) truthRefs.add(key((int) (v & 0xFFFFFFFFL), (int) (v >> 32)));
                        }
                    }
                }
                NbtMap starts = structs.getCompound("starts");
                if (!starts.isEmpty()) {
                    NbtMap ms = starts.getCompound("minecraft:mineshaft");
                    if (!ms.isEmpty()) {
                        truthStarts.add(key(cx, cz));
                        if (sample == null) sample = ms;
                    }
                }
            }
        }

        // ── 2) project isStructureChunk(jar 验证过的 17 锚点) ──
        StructureSet msSet = StructureSet.get("mineshafts");
        RandomSpreadStructurePlacement pl = msSet == null ? null : msSet.getPlacement();
        Set<Long> ours = new HashSet<>();
        if (pl != null) {
            for (int cx = -r; cx < r; cx++) {
                for (int cz = -r; cz < r; cz++) {
                    if (pl.isStructureChunk(1234567L, cx, cz)) ours.add(key(cx, cz));
                }
            }
        }

        // ── 0) 样本 dump: full 区块的 structures / structure_starts 原样 ──
        for (int[] c : new int[][]{{0,0},{6,9},{-3,5},{-4,1}}) {
            NbtMap tn = AnvilManager.loadChunkNbt(region, c[0], c[1]);
            if (tn == null) { System.out.println("[样本 " + c[0] + "," + c[1] + "] 缺失"); continue; }
            System.out.println("[样本 " + c[0] + "," + c[1] + "] Status=" + tn.get("Status")
                + " 顶层keys=" + new java.util.TreeSet<>(tn.keySet()));
            NbtMap st = tn.getCompound("structures");
            System.out.println("   structures keys=" + new java.util.TreeSet<>(st.keySet()));
            for (String k : st.keySet()) {
                Object v = st.get(k);
                System.out.println("   structures[" + k + "] 完整内容:");
                System.out.println("     " + (v instanceof NbtMap m ? m.toString().replace("\n", " ") : String.valueOf(v)));
            }
        }

        System.out.println("=== 真值档矿井结构层溯源 (区域 " + 2 * r + "x" + 2 * r + ", seed=1234567) ===");
        System.out.println("full=" + full + " 非full=" + notFull + " 缺失=" + missing);
        System.out.println("真值 structures 引用到的矿井起点数 = " + truthRefs.size());
        System.out.println("真值 structure_starts 里存有矿井起点的 chunk 数 = " + truthStarts.size());
        System.out.println("project isStructureChunk 起点数 = " + ours.size());

        Set<Long> both = new HashSet<>(truthRefs); both.retainAll(ours);
        Set<Long> onlyT = new HashSet<>(truthRefs); onlyT.removeAll(ours);
        Set<Long> onlyO = new HashSet<>(ours); onlyO.removeAll(truthRefs);
        System.out.println("起点对照(引用 vs isStructureChunk): 交集=" + both.size()
            + " 仅真值=" + onlyT.size() + " 仅我方=" + onlyO.size());
        if (!onlyT.isEmpty()) {
            StringBuilder sb = new StringBuilder("仅真值: ");
            for (long k : onlyT) sb.append('(').append(unkeyX(k)).append(',').append(unkeyZ(k)).append(')');
            System.out.println(sb);
        }
        if (!onlyO.isEmpty()) {
            StringBuilder sb = new StringBuilder("仅我方: ");
            for (long k : onlyO) {
                int ox = unkeyX(k), oz = unkeyZ(k);
                sb.append('(').append(ox).append(',').append(oz).append(')');
                NbtMap tn = AnvilManager.loadChunkNbt(region, ox, oz);
                String status = tn == null ? "缺失" : String.valueOf(tn.get("Status"));
                sb.append('[').append(status == null ? "?" : status.replace("minecraft:", "")).append(']');
            }
            System.out.println(sb);
        }

        // ── 3) structure_starts 样本 dump(看 pieces 数据在不在) ──
        if (sample != null) {
            System.out.println("=== structure_starts.mineshaft 样本 ===");
            System.out.println("keys: " + new java.util.TreeSet<>(sample.keySet()));
            Object pieces = sample.get("Children");
            if (pieces == null) pieces = sample.get("Pieces");
            if (pieces == null) pieces = sample.get("pieces");
            System.out.println("pieces 字段: " + (pieces == null ? "(无)" : pieces.getClass().getSimpleName()));
            if (pieces instanceof org.cloudburstmc.nbt.NbtList list) {
                System.out.println("pieces 数量 = " + list.size());
                for (int i = 0; i < Math.min(3, list.size()); i++) {
                    Object o = list.get(i);
                    if (o instanceof NbtMap pm) {
                        System.out.println("  piece[" + i + "] keys: " + new java.util.TreeSet<>(pm.keySet()));
                        NbtMap bb = pm.getCompound("BB");
                        if (!bb.isEmpty()) {
                            System.out.println("    BB keys: " + new java.util.TreeSet<>(bb.keySet()));
                        }
                        System.out.println("    id=" + pm.getString("id", "?"));
                    }
                }
            }
        }
        System.out.flush();
        System.exit(0);
    }

    private static long key(int x, int z) { return ((long) x << 32) | (z & 0xFFFFFFFFL); }
    private static int unkeyX(long k) { return (int) (k >> 32); }
    private static int unkeyZ(long k) { return (int) k; }

    private ProbeTruthStructStarts() {}
}
