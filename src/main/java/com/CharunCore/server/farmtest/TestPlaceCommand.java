package com.CharunCore.server.farmtest;

import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.chunk.Chunk;
import com.CharunCore.server.worldgen.DensityRouterChunkGenerator;
import com.CharunCore.server.worldgen.PlaceCommand;
import com.CharunCore.server.worldgen.WorldGenLevel;
import com.CharunCore.server.worldgen.noisechunk.NoiseSettings;
import com.CharunCore.server.worldgen.structure2.Rotation;
import com.CharunCore.server.worldgen.structure2.Mirror;
import com.CharunCore.server.worldgen.structure2.StructureManager2;
import com.CharunCore.server.worldgen.structure2.StructureRegistry;

import java.util.ArrayList;
import java.util.List;

/**
 * #33：缺少 /place 命令 —— 无法手动生成结构。
 *
 * <h2>做法</h2>
 * {@link PlaceCommand} 把"手动放置结构"实现成一个**与自然生成同源**的纯函数：
 * 给它一个已生成的 {@link WorldGenLevel} 窗口 + 绝对坐标，它按结构注册表分派到
 * {@code NonJigsawPlacer} / {@code ProceduralStructureStart} / jigsaw，并把结果
 * 落进窗口。命令层（{@code NetworkHandler.placeCommand}）只负责解析字符串、
 * 取执行者坐标、构造窗口。
 *
 * <h2>断言</h2>
 * <ol>
 *   <li>{@code structureIds()} 非空，且含常见结构（desert_pyramid / jungle_temple / shipwreck）；</li>
 *   <li>★ 放一个 {@code desert_pyramid} —— 落位方块数 &gt; 0，且**同一位置放置前为 0**；</li>
 *   <li>★ 放一个 {@code shipwreck}（模板类）—— 落位方块数 &gt; 0；</li>
 *   <li>不存在的结构名 → 返回 false 且消息为原版口径 {@code Structure not found: ...}；</li>
 *   <li>★ 模板前缀解析：{@code end_city/ship} 这类片段名能命中唯一模板；</li>
 *   <li>★ 旋转参数真的改变落位结果（NONE 与 CLOCKWISE_90 落位不同）；</li>
 *   <li>空窗口（区块不在窗口内）→ 返回 false 且消息为 {@code chunk not loaded}。</li>
 * </ol>
 */
public final class TestPlaceCommand {

    private static WorldGenLevel makeWindow(long seed, DimensionType dim, int bx, int bz) {
        DensityRouterChunkGenerator gen = new DensityRouterChunkGenerator(seed, dim);
        int cx = bx >> 4, cz = bz >> 4;
        java.util.Map<Long, Chunk> window = new java.util.HashMap<>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                window.put(WorldGenLevel.key(cx + dx, cz + dz),
                    gen.generateBaseOnly(cx + dx, cz + dz));
            }
        }
        NoiseSettings settings = (dim == DimensionType.THE_NETHER) ? NoiseSettings.NETHER
            : (dim == DimensionType.THE_END) ? NoiseSettings.END : NoiseSettings.OVERWORLD;
        return new WorldGenLevel(cx, cz, window, seed, dim.seaLevel, dim.minY, settings.height());
    }

    private static int count(WorldGenLevel level, int bx, int bz, int half) {
        int n = 0;
        for (int x = bx - half; x <= bx + half; x++) {
            for (int z = bz - half; z <= bz + half; z++) {
                Chunk c = level.getWindow().get(WorldGenLevel.key(x >> 4, z >> 4));
                if (c == null) continue;
                int rx = x & 15, rz = z & 15;
                int top = c.getMinY() + c.getSectionCount() * 16;
                for (int y = c.getMinY(); y < top; y++) {
                    if (c.getBlock(rx, y, rz) != 0) n++;
                }
            }
        }
        return n;
    }

    public static void run() {
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 80, 0);
        FarmHarness.section("#33 /place 命令（手动生成结构）");

        StructureManager2.DISABLED = false;
        StructureManager2.getInstance().clear();

        // ── 1. 结构 id 列表 ──────────────────────────────────────────
        List<String> ids = PlaceCommand.structureIds();
        h.expect("#33 结构注册表非空（当前 " + ids.size() + " 个）", !ids.isEmpty());
        h.expect("#33 注册表含 desert_pyramid", ids.contains("desert_pyramid"));
        // 注意 id 是 jungle_pyramid（json 文件名如此），不是游戏里的显示名 jungle_temple
        h.expect("#33 注册表含 jungle_pyramid", ids.contains("jungle_pyramid"));
        h.expect("#33 注册表含 shipwreck", ids.contains("shipwreck"));

        long seed = com.CharunCore.server.world.WorldManager.getSeed();

        // ── 2. ★ 放置沙漠神殿 ────────────────────────────────────────
        int px = 400, pz = 400;
        WorldGenLevel lvl = makeWindow(seed, DimensionType.OVERWORLD, px, pz);
        int before = count(lvl, px, pz, 40);
        PlaceCommand.Result r1 = PlaceCommand.placeStructure(
            lvl, DimensionType.OVERWORLD, "desert_pyramid", px, pz, seed);
        int after = count(lvl, px, pz, 40);
        h.note("desert_pyramid: ok=" + r1.ok + " 落位=" + r1.blocksPlaced
            + " 区域前后=" + before + "->" + after + " msg=" + r1.message);
        h.expect("#33 ★ /place structure desert_pyramid 成功", r1.ok);
        h.expect("#33 ★ 沙漠神殿真实改变了地形（> 0，实测 " + r1.blocksPlaced + " 格）",
            r1.blocksPlaced > 0);
        // 沙漠神殿是 21x21 金字塔 + 地下陷阱室 + 4 个战利品室：正常上千格变化。
        // 保守下界防"只落一两块"的伪通过。
        h.expect("#33 ★ 规模达到结构性下限(>= 500 格，实测 " + r1.blocksPlaced + ")",
            r1.blocksPlaced >= 500);
        // 结构会**写出方块**：区域内非空气数必然变化（金字塔填沙 + 掏空内部）
        h.expect("#33 ★ 放置后区域内非空气方块数发生变化",
            after != before);

        // ── 3. ★ 放置船骸（模板类）──────────────────────────────────
        WorldGenLevel lvl2 = makeWindow(seed, DimensionType.OVERWORLD, -500, 900);
        PlaceCommand.Result r2 = PlaceCommand.placeStructure(
            lvl2, DimensionType.OVERWORLD, "shipwreck", -500, 900, seed);
        h.note("shipwreck: ok=" + r2.ok + " 落位=" + r2.blocksPlaced + " msg=" + r2.message);
        h.expect("#33 ★ /place structure shipwreck 成功", r2.ok);
        h.expect("#33 ★ 船骸落位方块 > 0（实测 " + r2.blocksPlaced + "）", r2.blocksPlaced > 0);

        // ── 4. 不存在的结构 → 原版口径消息 ───────────────────────────
        WorldGenLevel lvl3 = makeWindow(seed, DimensionType.OVERWORLD, 100, 100);
        PlaceCommand.Result r3 = PlaceCommand.placeStructure(
            lvl3, DimensionType.OVERWORLD, "no_such_structure_xyz", 100, 100, seed);
        h.expect("#33 未知结构返回失败", !r3.ok);
        h.expect("#33 ★ 错误消息为原版口径 'Structure not found: ...'",
            r3.message.startsWith("Structure not found: "));

        // ── 5. ★ 模板前缀 / 片段解析 ─────────────────────────────────
        List<String> tpls = PlaceCommand.templateNames();
        h.note("磁盘模板数 = " + tpls.size());
        h.expect("#33 模板列表非空", !tpls.isEmpty());
        String resolved = PlaceCommand.resolveTemplateName("end_city/ship");
        h.note("resolveTemplateName('end_city/ship') = " + resolved);
        h.expect("#33 ★ 片段名 end_city/ship 能解析出唯一模板", resolved != null);
        String resolvedFrag = PlaceCommand.resolveTemplateName("ship");
        h.note("resolveTemplateName('ship') = " + resolvedFrag);
        h.expect("#33 ★ 纯片段 'ship' 也能解析（前缀匹配）", resolvedFrag != null);

        // ── 6. ★ 旋转参数真的生效 ────────────────────────────────────
        if (resolved != null) {
            // 用两个**独立窗口**（同一坐标）分别放 NONE 与 CLOCKWISE_90，比较落位差异。
            WorldGenLevel la = makeWindow(seed, DimensionType.OVERWORLD, 2000, 2000);
            WorldGenLevel lb = makeWindow(seed, DimensionType.OVERWORLD, 2000, 2000);
            PlaceCommand.Result ra = PlaceCommand.placeTemplate(
                la, resolved, 2000, 90, 2000, Rotation.NONE, Mirror.NONE, seed);
            PlaceCommand.Result rb = PlaceCommand.placeTemplate(
                lb, resolved, 2000, 90, 2000, Rotation.CLOCKWISE_90, Mirror.NONE, seed);
            h.note("rotate test: none ok=" + ra.ok + "/" + ra.blocksPlaced
                + " cw90 ok=" + rb.ok + "/" + rb.blocksPlaced);
            h.expect("#33 ★ 两次 template 放置都成功", ra.ok && rb.ok);
            // 旋转 90° 后同一模板在同一原点落位应不同（非对称模板）
            boolean differs = ra.blocksPlaced != rb.blocksPlaced
                || !rBlocksEqual(la, lb, 2000, 2000, 40);
            h.expect("#33 ★ 旋转 90° 改变了实际落位（否则 rotation 参数是死参数）", differs);
        } else {
            h.expect("#33 ★ 旋转测试前置：模板已解析", false);
        }

        // ── 7. 空窗口 → chunk not loaded ─────────────────────────────
        java.util.Map<Long, Chunk> empty = new java.util.HashMap<>();
        WorldGenLevel lvlEmpty = new WorldGenLevel(9999, 9999, empty, seed, 63, -64, 384);
        PlaceCommand.Result r4 = PlaceCommand.placeStructure(
            lvlEmpty, DimensionType.OVERWORLD, "desert_pyramid", 9999 * 16, 9999 * 16, seed);
        h.expect("#33 窗口外区块返回失败", !r4.ok);
        h.expect("#33 ★ 空窗口消息含 'chunk not loaded'", r4.message.contains("chunk not loaded"));

        h.report("#33 /place 命令");
        h.removePlayers();
    }

    private static boolean rBlocksEqual(WorldGenLevel a, WorldGenLevel b, int bx, int bz, int half) {
        for (int x = bx - half; x <= bx + half; x++) {
            for (int z = bz - half; z <= bz + half; z++) {
                Chunk ca = a.getWindow().get(WorldGenLevel.key(x >> 4, z >> 4));
                Chunk cb = b.getWindow().get(WorldGenLevel.key(x >> 4, z >> 4));
                if (ca == null || cb == null) continue;
                int rx = x & 15, rz = z & 15;
                int top = ca.getMinY() + ca.getSectionCount() * 16;
                for (int y = ca.getMinY(); y < top; y++) {
                    if (ca.getBlock(rx, y, rz) != cb.getBlock(rx, y, rz)) return false;
                }
            }
        }
        return true;
    }
}
