package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.gen.LegacyRandomSource;
import com.CharunCore.server.world.gen.WorldgenRandom;
import com.CharunCore.server.worldgen.structure2.MineshaftPieces;
import com.CharunCore.server.worldgen.structure2.RandomSpreadStructurePlacement;
import com.CharunCore.server.worldgen.structure2.StructureSet;

import java.util.List;

/**
 * #46 续 7：废弃矿井分件树与原版**逐件对齐**的机制级回归。
 *
 * <h2>本轮定案的三个根因（都有字节码/实测证据）</h2>
 * <ol>
 *   <li><b>结构随机源的播种方式错了</b>：原版
 *       {@code ChunkGenerator.createStructures}（{@code eqg.a(dxk,jw,eqf,eqh,dvu,jr,eve,fjr,amt,jd)}
 *       字节码 190-224）为每个锚点建
 *       {@code WorldgenRandom r = new evp(new eur(0L)); r.c(levelSeed, cx, cz);}
 *       （{@code GenerationContext.createRandom} 同样如此）。
 *       项目旧实现用「结构选择随机流的 {@code picker.nextLong()}」当种子。
 *       实测锚点 (-4,1)：原版 <b>158 件</b> / 旧实现 <b>57 件</b>。</li>
 *   <li><b>{@code parent} 没有一路透传</b>：原版 {@code fhs.a(ffs,fft,bgr,...)} 里
 *       {@code parent} 始终是**最初**那个（房间），而它只用于
 *       {@code |x - parent.minX| > 80} 这个范围闸门 —— 该闸门命中就 {@code return null}、
 *       <b>跳过 {@code nextInt(100)}</b>，所以传错 parent 会让随机流错位。
 *       实测锚点 (-3,5)：第 75 件起分叉，件数 115 vs 原版 154。</li>
 *   <li><b>包围盒跨度少 +1</b>：原版 {@code BoundingBox.getXSpan()/getYSpan()/getZSpan()}
 *       （{@code ffg.d()/e()/f()} 字节码均为 {@code max - min + 1}）。
 *       项目 {@code spanX/spanY/spanZ} 漏了 {@code +1}，使
 *       {@code addRoomChildren} 的循环上界与 {@code nextInt(span)} 取值范围偏小 1。</li>
 * </ol>
 * 另外房间起点应为 {@code chunkPos.getBlockX(2)} = {@code ax*16 + 2}（原为 {@code +4}）。
 *
 * <h2>断言策略</h2>
 * 用**原版 jar 内真实 {@code fhs} 复算出的参考值**当基准（件数 / 包围盒 / 类型分布），
 * 这是最强的机制级信号 —— 一棵 158 件的随机树逐件一致，不可能靠巧合。
 */
public final class TestMineshaftParity {

    private static final long SEED = 1234567L;

    /** 原版参考值（由 tmp-truth/harness/VanillaMineshaft 用 jar 内真实 fhs 复算）。 */
    private record Ref(int ax, int az, int pieces, int minX, int maxX, int minY, int maxY, int minZ, int maxZ,
                       int corridor, int crossing, int room, int stairs) {}

    private static final Ref[] REFS = {
        // 锚点     件数  X0     X1    Y0    Y1   Z0    Z1   corr cross room stair
        new Ref(-4,  1, 158, -110,   -1, -14,    6,  -68,  100, 110, 36, 1, 11),
        new Ref(-3,  5, 154, -114,   29,  33,   52,   11,  172, 110, 30, 1, 13),
        new Ref( 6,  9, 130,   23,  185, -46,  -27,   79,  188,  91, 25, 1, 13),
        new Ref(-7,-17,  82, -155,  -32, -23,    3, -320, -176,  58, 14, 1,  9),
    };

    public static void run() {
        BlockStateHelper.init();
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#46 矿井分件树与原版逐件对齐");

        // ── 1. 锚点集：LEGACY_TYPE_3 复刻 ──
        StructureSet ms = StructureSet.get("mineshafts");
        h.expect("机制级：mineshafts structure_set 可加载", ms != null && ms.getPlacement() != null);
        if (ms == null || ms.getPlacement() == null) { h.report("#46 矿井分件树"); return; }
        RandomSpreadStructurePlacement p = ms.getPlacement();
        int anchors = 0;
        StringBuilder got = new StringBuilder();
        for (int x = -32; x < 32; x++) {
            for (int z = -32; z < 32; z++) {
                if (p.isStructureChunk(SEED, x, z)) { anchors++; got.append('(').append(x).append(',').append(z).append(')'); }
            }
        }
        // 原版 fgl.b（LEGACY_TYPE_3）在 [-32..31]² 的通过集（VanillaFreq3 复算）
        String expected = "(-23,-23)(-7,-17)(-6,-22)(-6,-9)(-4,1)(-3,5)(-3,28)(3,-28)(3,-5)(4,-32)(4,-1)(6,9)(6,22)(7,17)(18,-18)(23,23)(24,-20)";
        h.note("锚点数 = " + anchors + "（原版 17）");
        h.expect("机制级：LEGACY_TYPE_3 锚点集与原版逐一致（17 个）", anchors == 17);
        h.expect("机制级：锚点集内容与原版逐一致", got.toString().equals(expected));
        if (!got.toString().equals(expected)) h.note("  我方 = " + got);

        // ── 2. 分件树逐件对齐 ──
        for (Ref r : REFS) {
            WorldgenRandom rng = new WorldgenRandom(new LegacyRandomSource(0L));
            rng.setLargeFeatureSeed(SEED, r.ax, r.az);
            List<MineshaftPieces.Piece> mp =
                MineshaftPieces.generate(rng, (r.ax << 4) + 2, (r.az << 4) + 2, false);
            int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
            int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
            int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
            int corr = 0, cross = 0, room = 0, stair = 0;
            for (MineshaftPieces.Piece pc : mp) {
                minX = Math.min(minX, pc.box.minX); maxX = Math.max(maxX, pc.box.maxX);
                minY = Math.min(minY, pc.box.minY); maxY = Math.max(maxY, pc.box.maxY);
                minZ = Math.min(minZ, pc.box.minZ); maxZ = Math.max(maxZ, pc.box.maxZ);
                switch (pc.kind) {
                    case CORRIDOR -> corr++;
                    case CROSSING -> cross++;
                    case ROOM -> room++;
                    case STAIRS -> stair++;
                }
            }
            String tag = "锚点(" + r.ax + "," + r.az + ")";
            h.expect(tag + " 件数 == 原版 " + r.pieces + "（实测 " + mp.size() + "）", mp.size() == r.pieces);
            h.expect(tag + " 包围盒 X[" + r.minX + ".." + r.maxX + "] Y[" + r.minY + ".." + r.maxY
                + "] Z[" + r.minZ + ".." + r.maxZ + "]（实测 X[" + minX + ".." + maxX + "] Y[" + minY
                + ".." + maxY + "] Z[" + minZ + ".." + maxZ + "]）",
                minX == r.minX && maxX == r.maxX && minY == r.minY && maxY == r.maxY
                    && minZ == r.minZ && maxZ == r.maxZ);
            h.expect(tag + " 类型分布 CORRIDOR=" + r.corridor + " CROSSING=" + r.crossing
                + " ROOM=" + r.room + " STAIRS=" + r.stairs + "（实测 "
                + corr + "/" + cross + "/" + room + "/" + stair + "）",
                corr == r.corridor && cross == r.crossing && room == r.room && stair == r.stairs);
        }

        // ── 3. 房间起点必须是 chunkPos.getBlockX(2) ──
        WorldgenRandom rng2 = new WorldgenRandom(new LegacyRandomSource(0L));
        rng2.setLargeFeatureSeed(SEED, -4, 1);
        List<MineshaftPieces.Piece> mp2 = MineshaftPieces.generate(rng2, (-4 << 4) + 2, (1 << 4) + 2, false);
        h.expect("机制级：房间起点 = ax*16+2（原版 chunkPos.getBlockX(2)）",
            mp2.get(0).box.minX == (-4 << 4) + 2 && mp2.get(0).box.minZ == (1 << 4) + 2);

        h.report("#46 矿井分件树与原版逐件对齐");
    }

    private TestMineshaftParity() {}
}
