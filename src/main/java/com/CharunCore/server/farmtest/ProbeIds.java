package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;

/** 快速核对若干方块的 default state id 是否为 0（0 = 注册表里没有 ⇒ setBlock 变空气）。 */
public final class ProbeIds {
    public static void main(String[] args) {
        BlockStateHelper.init();
        String[] names = {"short_grass", "tall_grass", "fern", "large_fern", "grass",
            "dandelion", "poppy", "oxeye_daisy", "cornflower", "azure_bluet",
            "sugar_cane", "seagrass", "tall_seagrass", "kelp", "kelp_plant"};
        for (String n : names) {
            int id = BlockStateHelper.getDefault(n);
            System.out.println(n + " -> " + id + "  name=" + BlockStateHelper.getName(id));
        }
        System.out.flush();
        System.exit(0);
    }
    private ProbeIds() {}
}
