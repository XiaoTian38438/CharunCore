package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;

import java.lang.reflect.Field;

/**
 * 临时探针：验证 VanillaCarvers 的 static final 方块常量是否在 BlockStateHelper.init()
 * 之前求值（曾导致 cave_air/ lava / dirt 全变成 0，即 stateId 0 的普通空气）。
 */
public final class ProbeCarverState {

    public static void main(String[] args) throws Exception {
        System.out.println("=== init 前===");
        System.out.println("getDefault(cave_air) = " + BlockStateHelper.getDefault("cave_air"));
        System.out.println("getDefault(lava)     = " + BlockStateHelper.getDefault("lava"));
        System.out.println("getDefault(dirt)    = " + BlockStateHelper.getDefault("dirt"));
        System.out.println("getName(0)          = " + BlockStateHelper.getName(0));

        BlockStateHelper.init();

        System.out.println("=== init 后 ===");
        System.out.println("getDefault(cave_air) = " + BlockStateHelper.getDefault("cave_air"));
        System.out.println("getDefault(lava)     = " + BlockStateHelper.getDefault("lava"));
        System.out.println("getDefault(dirt)    = " + BlockStateHelper.getDefault("dirt"));
        System.out.println("getName(0)          = " + BlockStateHelper.getName(0));

        // 强制加载 VanillaCarvers, 然后读它的 static final 常量
        Class<?> vc = Class.forName(
            "com.CharunCore.server.worldgen.feature.vanilla.VanillaCarvers");
        System.out.println("=== VanillaCarvers 常量 (类已初始化) ===");
        for (String f : new String[]{"AIR", "LAVA", "DIRT"}) {
            Field fd = vc.getDeclaredField(f);
            fd.setAccessible(true);
            int v = fd.getInt(null);
            System.out.println(f + " = " + v + "   -> \"" + BlockStateHelper.getName(v) + "\"");
        }
        System.out.flush();
        System.exit(0);
    }

    private ProbeCarverState() {}
}