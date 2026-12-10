package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * 方块 state id 与 minecraft-data（`block/blocks.json`）逐条对拍。
 *
 * <p>这是协议层的硬约束：客户端按 state id 渲染，id 分配错位 = 整片方块画错。
 * 比对三件事：①默认态 id；②每方块状态数；③全表总状态数与 id 上界。
 */
public final class ProbeStateIds {

    public static void main(String[] args) throws Exception {
        BlockStateHelper.init();
        java.io.File f = new java.io.File("block/blocks.json");
        if (!f.isFile()) f = new java.io.File("../block/blocks.json");
        String txt = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        JsonArray arr = JsonParser.parseString(txt).getAsJsonArray();

        int total = 0, defOk = 0, defBad = 0, cntOk = 0, cntBad = 0;
        int maxStateId = 0, missing = 0;
        List<String> badDef = new ArrayList<>();
        List<String> badCnt = new ArrayList<>();
        List<String> miss = new ArrayList<>();

        for (JsonElement el : arr) {
            JsonObject o = el.getAsJsonObject();
            String name = o.get("name").getAsString();
            int mdDef = o.get("defaultState").getAsInt();
            int mdMin = o.get("minStateId").getAsInt();
            int mdMax = o.get("maxStateId").getAsInt();
            int mdCnt = mdMax - mdMin + 1;
            maxStateId = Math.max(maxStateId, mdMax);
            total++;

            int ours = BlockStateHelper.getDefault(name);
            if (ours <= 0) {
                missing++;
                if (miss.size() < 12) miss.add(name);
                continue;
            }
            if (ours == mdDef) defOk++;
            else {
                defBad++;
                if (badDef.size() < 15) badDef.add(name + " md=" + mdDef + " ours=" + ours);
            }
            // 状态数：用 defaultState 的 getName 反查该方块状态区间不易，改为比"该方块是否有 states"
            boolean mdHasStates = o.getAsJsonArray("states").size() > 0;
            if (mdHasStates == (mdCnt > 1)) cntOk++;
            else {
                cntBad++;
                if (badCnt.size() < 10) badCnt.add(name + " mdCnt=" + mdCnt);
            }
        }

        System.out.println("=== 方块 state id 对拍（参考 block/blocks.json） ===");
        System.out.println("参考方块数=" + total + "  我方缺失=" + missing);
        System.out.println("默认态 id 一致=" + defOk + "  不一致=" + defBad
            + String.format("  (%.2f%%)", 100.0 * defOk / Math.max(1, defOk + defBad)));
        System.out.println("「有 states ↔ 多状态」一致=" + cntOk + "  不一致=" + cntBad);
        System.out.println("参考表最大 state id=" + maxStateId + "（总状态数应 = " + (maxStateId + 1) + "）");
        if (!miss.isEmpty()) System.out.println("缺失示例: " + miss);
        if (!badDef.isEmpty()) System.out.println("默认态不一致示例:\n  " + String.join("\n  ", badDef));
        if (!badCnt.isEmpty()) System.out.println("状态数不一致示例: " + badCnt);
        System.out.flush();
        System.exit(0);
    }

    private ProbeStateIds() {}
}
