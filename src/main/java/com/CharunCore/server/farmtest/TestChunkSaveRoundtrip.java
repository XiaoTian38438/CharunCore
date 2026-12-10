package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.utils.RegistryHelper;
import com.CharunCore.server.world.AnvilManager;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.WorldgenParityAudit;
import org.cloudburstmc.nbt.NbtMap;

import java.io.File;
import java.util.Map;

/**
 * #21：区块**存档往返**（生成 → `createAnvilNbtFromChunk` → 落盘 → 读回 → 解码）必须逐方块一致。
 *
 * <h2>为什么需要这个用例</h2>
 * 用户报「重进服务器区块透明」（#21）与「实体方块重进游戏后变透明」（#9）。
 * 这两个症状的共同前提是：**存盘/读盘链路丢数据**。而这条链路此前**没有任何用例覆盖** ——
 * 所有探针都是"直接读原版真值档"，从没验证过"我们自己写出去的 NBT 能不能原样读回来"。
 *
 * <h2>判据</h2>
 * <ol>
 *   <li>往返后**逐方块**相同（非空气数量也必须相同）；</li>
 *   <li>非空气数量 > 0（防"两边都是空气所以相等"的零判别力）；</li>
 *   <li>`sections[].Y` 必须覆盖 −4..19（24 个），且每个 section 的 `block_states.data`
 *       长度 = `ceil(4096 / (64/bits))`（位宽 min 4 bits）。</li>
 * </ol>
 *
 * <h2>判别力</h2>
 * 把读回的 NBT 里第一个 section 的 `block_states` **清空**（只剩 palette）⇒ 比较器必须报出差异。
 */
public final class TestChunkSaveRoundtrip {

    private static final int CX = 7, CZ = -5;

    public static void run() {
        BlockStateHelper.init();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#21 区块存档往返（save → load → decode）");

        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(20261108L, DimensionType.OVERWORLD);
        Chunk c = gen.generate(CX, CZ);

        // ① 原始方块的指纹
        int[][] before = snapshot(c);
        int nonAirBefore = countNonAir(before);
        h.expect("生成区块非空气 > 0（否则往返相等无意义，实测 " + nonAirBefore + "）", nonAirBefore > 0);

        // ② 序列化 → 落盘 → 读回
        File dir = new File(".farmtest-wd/tmpregion");
        // 清掉上次残留（同一个 (cx,cz) 会被覆盖，但 region 文件可能是别的种子的）
        File mca = new File(dir, "r." + (CX >> 5) + "." + (CZ >> 5) + ".mca");
        if (mca.exists() && !mca.delete()) {
            h.note("旧 region 文件删不掉，可能读到脏数据：" + mca.getAbsolutePath());
        }
        NbtMap nbt = RegistryHelper.createAnvilNbtFromChunk(c);
        h.expect("序列化结果非 null 且含 sections", nbt != null && nbt.containsKey("sections"));
        AnvilManager.saveChunkNbt(dir, CX, CZ, nbt);

        NbtMap back = AnvilManager.loadChunkNbt(dir, CX, CZ);
        h.expect("读回 NBT 非 null", back != null);
        if (back == null) { h.report("#21 区块存档往返"); return; }

        // ③ 解码并逐方块比较
        Map<Integer, int[]> secs = decode(back);
        h.expect("解出 section 数 = 24（实测 " + secs.size() + "）", secs.size() == 24);

        int[] diff = compare(before, secs);
        h.note("逐方块比较：总列 " + (16 * 16 * 384) + "，不一致 " + diff[0]
            + "（真值有/我方空=" + diff[1] + "，真值空/我方有=" + diff[2] + "）");
        h.expect("往返后逐方块完全一致（不一致 = " + diff[0] + "）", diff[0] == 0);

        // ④ 位宽自检：每个 section 的 data 长度必须 = ceil(4096 / (64/bits))
        int badLen = checkSectionDataLength(back);
        h.expect("每个 section 的 block_states.data 长度合法（异常 " + badLen + " 个）", badLen == 0);

        // ⑤ ★ 每个 section 都必须有非空 `biomes` palette。
        //   旧实现 `if (!hasBlocks) continue;` 只写有方块的 8 层 ⇒ 另 16 层 biomes 全丢。
        int noBiome = countSectionsWithoutBiomes(back);
        h.expect("24 个 section 全部带非空 biomes palette（缺失 " + noBiome + " 个）", noBiome == 0);

        // ⑥ ★ 未计算光照时**不得**写全零的 BlockLight/SkyLight。
        //   旧实现无条件写 `new byte[2048]` 全零 ⇒ 原版读回会认为"光照已算完"、不重算 ⇒ 全黑。
        int zeroLight = countZeroLightArrays(back);
        h.expect("未计算光照时不写 BlockLight/SkyLight（写了全零的 " + zeroLight + " 个）",
            zeroLight == 0);


        // ⑤ 判别力：把读回的 NBT 清空第一个 section 的 block_states.data ⇒ 必须报差异
        NbtMap broken = breakFirstSection(back);
        if (broken != null) {
            Map<Integer, int[]> bsecs = decode(broken);
            int[] bd = compare(before, bsecs);
            h.expect("★ 判别力：清空一个 section 的 data ⇒ 必须报出差异（实测 " + bd[0] + "）",
                bd[0] > 0);
        } else {
            h.expect("★ 判别力：能构造出被破坏的 NBT", false);
        }

        h.report("#21 区块存档往返");
    }

    /** 把区块 16x16x384 的方块状态拍平成 `[sectionIndex][4096]`。 */
    private static int[][] snapshot(Chunk c) {
        int[][] out = new int[24][4096];
        for (int sec = 0; sec < 24; sec++) {
            int baseY = -64 + sec * 16;
            for (int ly = 0; ly < 16; ly++) {
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        out[sec][(ly << 8) | (lz << 4) | lx] = c.getBlock(lx, baseY + ly, lz);
                    }
                }
            }
        }
        return out;
    }

    private static int countNonAir(int[][] snap) {
        int n = 0;
        for (int[] s : snap) for (int v : s) if (v != 0) n++;
        return n;
    }

    /** @return {@code [不一致总数, 真值有/我方空, 真值空/我方有]} */
    private static int[] compare(int[][] before, Map<Integer, int[]> secs) {
        int bad = 0, tOnly = 0, oOnly = 0;
        for (int sec = 0; sec < 24; sec++) {
            int absSecY = -4 + sec;                  // ★ sections[].Y 是绝对截面坐标
            int[] got = secs.get(absSecY);
            int[] want = before[sec];
            for (int i = 0; i < 4096; i++) {
                int g = got == null ? 0 : got[i];
                if (g == want[i]) continue;
                bad++;
                if (want[i] != 0 && g == 0) tOnly++;
                else if (want[i] == 0 && g != 0) oOnly++;
            }
        }
        return new int[]{bad, tOnly, oOnly};
    }

    /** 统计"没有非空 biomes palette"的 section 数。 */
    private static int countSectionsWithoutBiomes(NbtMap nbt) {
        int bad = 0;
        try {
            Object listObj = nbt.get("sections");
            if (!(listObj instanceof java.util.List<?> list)) return -1;
            for (Object o : list) {
                if (!(o instanceof NbtMap sec)) { bad++; continue; }
                Object bio = sec.get("biomes");
                if (!(bio instanceof NbtMap bm)) { bad++; continue; }
                Object pal = bm.get("palette");
                if (!(pal instanceof java.util.List<?> pl) || pl.isEmpty()) bad++;
            }
        } catch (Throwable t) {
            return -1;
        }
        return bad;
    }

    /** 统计"BlockLight/SkyLight 存在但全是 0"的 section 数。 */
    private static int countZeroLightArrays(NbtMap nbt) {
        int bad = 0;
        try {
            Object listObj = nbt.get("sections");
            if (!(listObj instanceof java.util.List<?> list)) return -1;
            for (Object o : list) {
                if (!(o instanceof NbtMap sec)) continue;
                for (String key : new String[]{"BlockLight", "SkyLight"}) {
                    Object arr = sec.get(key);
                    if (!(arr instanceof byte[] b)) continue;
                    boolean allZero = true;
                    for (byte v : b) if (v != 0) { allZero = false; break; }
                    if (allZero) bad++;
                }
            }
        } catch (Throwable t) {
            return -1;
        }
        return bad;
    }

    /** 每个 section 的 `block_states.data` 长度必须 = ceil(4096 / (64 / bits))，bits ≥ 4。 */
    @SuppressWarnings("unchecked")
    private static int checkSectionDataLength(NbtMap nbt) {
        int bad = 0;
        try {
            Object listObj = nbt.get("sections");
            if (!(listObj instanceof java.util.List<?> list)) return -1;
            for (Object o : list) {
                if (!(o instanceof NbtMap sec)) { bad++; continue; }
                Object bs = sec.get("block_states");
                if (!(bs instanceof NbtMap states)) { bad++; continue; }
                Object palObj = states.get("palette");
                int palSize = (palObj instanceof java.util.List<?> pl) ? pl.size() : 0;
                Object dataObj = states.get("data");
                int dataLen = (dataObj instanceof long[] da) ? da.length
                    : (dataObj instanceof java.util.List<?> dl) ? dl.size() : 0;
                int bits = Math.max(4, 32 - Integer.numberOfLeadingZeros(Math.max(1, palSize - 1)));
                int perLong = 64 / bits;
                int need = (4096 + perLong - 1) / perLong;
                // 单值 palette（palSize<=1）原版不写 data
                if (palSize <= 1) { if (dataLen != 0) bad++; continue; }
                if (dataLen != need) bad++;
            }
        } catch (Throwable t) {
            return -1;
        }
        return bad;
    }

    /** 构造一份被破坏的 NBT：第一个 section 的 `block_states.data` 清空。 */
    @SuppressWarnings("unchecked")
    private static NbtMap breakFirstSection(NbtMap nbt) {
        try {
            Object listObj = nbt.get("sections");
            if (!(listObj instanceof java.util.List<?> list) || list.isEmpty()) return null;
            java.util.List<NbtMap> out = new java.util.ArrayList<>();
            boolean done = false;
            for (Object o : list) {
                if (!done && o instanceof NbtMap sec && sec.get("block_states") instanceof NbtMap bs) {
                    org.cloudburstmc.nbt.NbtMapBuilder sb = org.cloudburstmc.nbt.NbtMap.builder();
                    sb.putAll(sec);
                    org.cloudburstmc.nbt.NbtMapBuilder bb = org.cloudburstmc.nbt.NbtMap.builder();
                    bb.putAll(bs);
                    bb.remove("data");
                    sb.putCompound("block_states", bb.build());
                    out.add(sb.build());
                    done = true;
                } else if (o instanceof NbtMap m) {
                    out.add(m);
                }
            }
            if (!done) return null;
            org.cloudburstmc.nbt.NbtMapBuilder root = org.cloudburstmc.nbt.NbtMap.builder();
            root.putAll(nbt);
            root.putList("sections", org.cloudburstmc.nbt.NbtType.COMPOUND, out);
            return root.build();
        } catch (Throwable t) {
            return null;
        }
    }

    static Map<Integer, int[]> decode(NbtMap chunk) {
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

    private TestChunkSaveRoundtrip() {}
}
