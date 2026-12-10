package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.gen.LegacyRandomSource;
import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.worldgen.structure2.MineshaftPieces;
import com.CharunCore.server.worldgen.structure2.RandomSpreadStructurePlacement;
import com.CharunCore.server.worldgen.structure2.StructureSet;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtType;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 决定性实验：真值档存档里的矿井**分件数据**（structures.starts.Children，
 * 含每件 id + 精确包围盒）vs 项目 {@link MineshaftPieces#generate} 的逐件对拍。
 *
 * <p>mineparity 只证明了"我方 == jar 算法"；本探针回答"真值档 == jar 算法吗"——
 * 若真值分件与我方（=jar）系统性不一致，即"真值档结构层不可信"的直接证据。
 */
public final class ProbeTruthPieces {

    record TP(String id, int x0, int y0, int z0, int x1, int y1, int z1) {}

    public static void main(String[] args) {
        BlockStateHelper.init();
        long seed = 1234567L;
        int r = args.length > 0 ? Integer.parseInt(args[0]) : 32;
        File region = new File("tmp-truth/world/region");

        StructureSet msSet = StructureSet.get("mineshafts");
        RandomSpreadStructurePlacement pl = msSet.getPlacement();
        if (pl == null) { System.out.println("无 mineshaft placement"); System.exit(1); }

        System.out.println("=== 真值分件 vs 项目生成 (seed=" + seed + ") ===");
        int compared = 0, countMatch = 0, fullMatch = 0;
        for (int ax = -r; ax < r; ax++) {
            for (int az = -r; az < r; az++) {
                if (!pl.isStructureChunk(seed, ax, az)) continue;
                NbtMap tn = AnvilManager.loadChunkNbt(region, ax, az);
                if (tn == null) continue;
                Object st = tn.get("Status");
                if (st == null || !st.toString().endsWith("full")) continue;
                NbtMap starts = tn.getCompound("structures").getCompound("starts");
                NbtMap ms = starts.getCompound("minecraft:mineshaft");
                if (ms.isEmpty()) continue;

                List<TP> truth = new ArrayList<>();
                for (Object o : ms.getList("Children", NbtType.COMPOUND)) {
                    if (!(o instanceof NbtMap pm)) continue;
                    // ★ cloudburstmc 把 BB 解成 int[](不是 List<Integer>), getList(BB,INT) 会返回空
                    Object bbObj = pm.get("BB");
                    int[] bb = bbObj instanceof int[] a ? a : null;
                    if (bb == null || bb.length < 6) continue;
                    truth.add(new TP(pm.getString("id", "?"),
                        bb[0], bb[1], bb[2], bb[3], bb[4], bb[5]));
                }

                WorldgenRandom rng = new WorldgenRandom(new LegacyRandomSource(0L));
                rng.setLargeFeatureSeed(seed, ax, az);
                List<MineshaftPieces.Piece> ours =
                    MineshaftPieces.generate(rng, (ax << 4) + 2, (az << 4) + 2, false);

                compared++;
                boolean sameCount = truth.size() == ours.size();
                if (sameCount) countMatch++;
                // 逐件 id+BB 全等?
                boolean same = sameCount;
                if (same) {
                    for (int i = 0; i < ours.size(); i++) {
                        MineshaftPieces.Piece op = ours.get(i);
                        TP tp = truth.get(i);
                        String oid = switch (op.kind) {
                            case CORRIDOR -> "minecraft:mscorridor";
                            case CROSSING -> "minecraft:mscrossing";
                            case ROOM -> "minecraft:msroom";
                            case STAIRS -> "minecraft:msstairs";
                        };
                        if (!oid.equals(tp.id) || op.box.minX != tp.x0 || op.box.minY != tp.y0
                            || op.box.minZ != tp.z0 || op.box.maxX != tp.x1
                            || op.box.maxY != tp.y1 || op.box.maxZ != tp.z1) { same = false; break; }
                    }
                }
                if (same) fullMatch++;

                int tMinY = Integer.MAX_VALUE, tMaxY = Integer.MIN_VALUE;
                int oMinY = Integer.MAX_VALUE, oMaxY = Integer.MIN_VALUE;
                for (TP tp : truth) { tMinY = Math.min(tMinY, tp.y0); tMaxY = Math.max(tMaxY, tp.y1); }
                for (MineshaftPieces.Piece op : ours) { oMinY = Math.min(oMinY, op.box.minY); oMaxY = Math.max(oMaxY, op.box.maxY); }
                // XZ 并集
                long tMinX = Long.MAX_VALUE, tMaxX = Long.MIN_VALUE, tMinZ = Long.MAX_VALUE, tMaxZ = Long.MIN_VALUE;
                for (TP tp : truth) {
                    tMinX = Math.min(tMinX, tp.x0); tMaxX = Math.max(tMaxX, tp.x1);
                    tMinZ = Math.min(tMinZ, tp.z0); tMaxZ = Math.max(tMaxZ, tp.z1);
                }
                // 首件(房间)对照: 定位分歧起点(Y=move步 / XZ=播种)
                String roomCmp = "";
                if (!truth.isEmpty() && !ours.isEmpty()) {
                    TP tr = truth.get(0);
                    MineshaftPieces.Piece or = ours.get(0);
                    roomCmp = String.format(" | 房间 真值[%d,%d,%d..%d,%d,%d] 我方[%d,%d,%d..%d,%d,%d] %s",
                        tr.x0, tr.y0, tr.z0, tr.x1, tr.y1, tr.z1,
                        or.box.minX, or.box.minY, or.box.minZ, or.box.maxX, or.box.maxY, or.box.maxZ,
                        (tr.x0 == or.box.minX && tr.z0 == or.box.minZ) ? "XZ同" : "XZ异");
                }
                System.out.printf("(%d,%d) 件数 真值=%d 我方=%d %s | Y 真值[%d..%d] 我方[%d..%d] | XZ 真值[%d..%d]x[%d..%d] | %s%s%n",
                    ax, az, truth.size(), ours.size(), sameCount ? "" : "≠",
                    tMinY, tMaxY, oMinY, oMaxY,
                    tMinX, tMaxX, tMinZ, tMaxZ, same ? "逐件一致" : "分叉", roomCmp);
            }
        }
        System.out.println("=== 汇总: 可比锚点=" + compared + " 件数一致=" + countMatch + " 逐件全等=" + fullMatch + " ===");
        System.out.flush();
        System.exit(0);
    }

    private ProbeTruthPieces() {}
}
