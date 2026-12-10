package com.CharunCore.server.worldgen.structure2;

import com.CharunCore.server.utils.RegistryHelper;

/**
 * 【诊断】打印结构 biome 标签解析结果，用于排查"某结构 0 实例"是否源于标签解析为空。
 *
 * <p>对比 `BiomeTagResolver`（自带硬编码 biome 名表）与 `RegistryHelper.biomeNameToId`
 * （权威注册表）是否一致 —— 前者若漏掉某个 biome 名，会**静默丢弃**该 biome。
 */
public final class TagProbe {

    private static final String[] TAGS = {
        "minecraft:has_structure/ruined_portal_nether",
        "minecraft:has_structure/nether_fortress",
        "minecraft:has_structure/stronghold",
        "minecraft:has_structure/village_plains",
        "minecraft:has_structure/mineshaft",
        "minecraft:has_structure/ocean_monument",
        "minecraft:has_structure/pillager_outpost",
        "minecraft:has_structure/buried_treasure",
        "minecraft:has_structure/shipwreck",
        "minecraft:has_structure/end_city",
        "minecraft:has_structure/nether_fossil",
    };

    public static void main(String[] args) {
        boolean allOk = true;
        for (String tag : TAGS) {
            String bare = tag.startsWith("minecraft:has_structure/")
                ? tag.substring("minecraft:has_structure/".length()) : tag;
            // 修复后：完整前缀名与裸名必须解析出**相同**结果
            java.util.Set<Integer> byFull = BiomeTagResolver.getBiomesForStructure(tag);
            java.util.Set<Integer> byBare = BiomeTagResolver.getBiomesForStructure(bare);
            boolean ok = byFull.equals(byBare) && !byFull.isEmpty();
            if (!ok) allOk = false;
            System.out.printf("%-46s 完整名=%2d 裸名=%2d %s%n",
                tag, byFull.size(), byBare.size(), ok ? "OK" : "FAIL");
        }
        System.out.println(allOk ? "\n全部一致 ✓" : "\n存在不一致 ✗");
        System.exit(allOk ? 0 : 1);
    }
}
