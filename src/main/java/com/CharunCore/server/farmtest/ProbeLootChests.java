package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.worldgen.structure2.StructureBlockInfo;
import com.CharunCore.server.worldgen.structure2.StructureTemplate;
import com.CharunCore.server.worldgen.structure2.StructureTemplateManager;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 【#155】战利品箱子探针：把每个结构模板里的**容器方块**列出来，
 * 并检查它的方块实体 NBT 里有没有 `LootTable`。
 *
 * <p>动因：实机"村庄箱子里没有战利品"。容器内容由 `LootTable` 决定，
 * 而 `LootTable` 只存在于模板的 `blocks[].nbt` 里。所以只要回答两个问题：
 * <ol>
 *   <li>模板里到底有几个容器方块？</li>
 *   <li>它们的 `nbt` 里有 `LootTable` 吗（还是加载器把它丢了）？</li>
 * </ol>
 *
 * <p>用法：`java ... ProbeLootChests [模板id前缀]`
 */
public final class ProbeLootChests {

    private static final String[] CONTAINERS = {
        "chest", "trapped_chest", "barrel", "shulker_box", "dispenser", "dropper",
        "hopper", "furnace", "blast_furnace", "smoker", "brewing_stand", "lectern",
    };

    public static void main(String[] args) {
        BlockStateHelper.init();
        String prefix = args.length > 0 ? args[0] : "village";

        List<String> ids = new ArrayList<>();
        collect(new File("json/minecraft/structure"), "json/minecraft/structure/", ids);
        int shown = 0, withLoot = 0, noLoot = 0, noNbt = 0;
        java.util.Set<String> lootIds = new java.util.TreeSet<>();
        for (String id : ids) {
            if (!id.contains(prefix)) continue;
            StructureTemplate tpl;
            try {
                tpl = StructureTemplateManager.getInstance().getOrCreate(id);
            } catch (Throwable e) {
                System.out.println("  [加载失败] " + id + " : " + e);
                continue;
            }
            if (tpl == null) continue;
            for (StructureBlockInfo info : tpl.blocks()) {
                String name = BlockStateHelper.getName(info.blockStateId());
                if (name == null) continue;
                if (name.startsWith("minecraft:")) name = name.substring(10);
                boolean container = false;
                for (String c : CONTAINERS) if (name.endsWith(c)) { container = true; break; }
                if (!container) continue;
                String loot = null;
                if (info.nbt() == null) noNbt++;
                else if (info.nbt().containsKey("LootTable")) loot = info.nbt().getString("LootTable");
                else noLoot++;
                if (loot != null) { withLoot++; lootIds.add(loot); }
                if (shown++ < 40) {
                    System.out.printf("  %-52s (%d,%d,%d) %-14s nbt=%s loot=%s%n",
                        id, info.x(), info.y(), info.z(), name,
                        info.nbt() == null ? "null" : (info.nbt().isEmpty() ? "empty" : "有"), loot);
                }
            }
        }
        System.out.println("---- 汇总：容器 " + shown + " 个；带 LootTable " + withLoot
            + "，nbt 存在但无 LootTable " + noLoot + "，nbt 为 null " + noNbt);

        // ★ 第二问：这些 LootTable 能不能真的产出物品？（生成器本身是否有问题）
        System.out.println("---- 战利品表生成测试 ----");
        for (String id : lootIds) {
            String bare = id.startsWith("minecraft:") ? id.substring(10) : id;
            try {
                java.util.Map<Integer, com.CharunCore.server.worldgen.structure2.LootTableLoader.LootEntry> m =
                    com.CharunCore.server.worldgen.structure2.LootTableLoader
                        .generateLootSlots(bare, 12345L, 27);
                System.out.printf("  %-46s 产出 %d 格 %s%n", bare, m.size(), m.isEmpty() ? "★空" : "");
            } catch (Throwable e) {
                System.out.println("  " + bare + " 异常: " + e);
            }
        }
    }

    private static void collect(File dir, String base, List<String> out) {
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (f.isDirectory()) { collect(f, base, out); continue; }
            String p = f.getPath().replace('\\', '/');
            int i = p.indexOf(base);
            if (i < 0) continue;
            String id = p.substring(i + base.length());
            if (id.endsWith(".nbt")) id = id.substring(0, id.length() - 4);
            out.add("minecraft:" + id);
        }
    }
}
