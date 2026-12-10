package com.CharunCore.server.farmtest;

import com.CharunCore.server.utils.BlockStateHelper;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * 方块属性表对拍：属性名**及顺序** / 值域**及顺序** / 默认态取值。
 *
 * <p>参考：`block/vanilla_blocks.txt`（原版 jar 导出，见 `tmp-truth/harness/BlockStateIds.java`）。
 * 值域顺序 = state id 内的权重顺序，顺序错 ⇒ id 错位，所以必须连顺序比。
 */
public final class ProbeBlockProps {

    public static void main(String[] args) throws Exception {
        BlockStateHelper.init();
        File f = new File("block/vanilla_blocks.txt");
        if (!f.isFile()) f = new File("../block/vanilla_blocks.txt");

        Map<String, List<String[]>> props = new LinkedHashMap<>();   // name -> [propName, v1|v2...]
        Map<String, String> defaults = new LinkedHashMap<>();
        int blocks = 0;
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String ln;
            while ((ln = r.readLine()) != null) {
                if (ln.startsWith("B ")) blocks++;
                else if (ln.startsWith("D ")) {
                    String[] p = ln.split(" ", 4);
                    if (p.length < 4) continue;
                    props.computeIfAbsent(p[1], k -> new ArrayList<>()).add(new String[]{p[2], p[3]});
                } else if (ln.startsWith("V ")) {
                    String[] p = ln.split(" ", 3);
                    defaults.put(p[1], p.length > 2 ? p[2] : "");
                }
            }
        }
        System.out.println("=== 方块属性表对拍（参考 " + blocks + " 方块 / " + props.size() + " 有属性） ===");

        int nameBad = 0, orderBad = 0, domainBad = 0, defBad = 0, checked = 0;
        List<String> exName = new ArrayList<>(), exOrder = new ArrayList<>(),
                     exDom = new ArrayList<>(), exDef = new ArrayList<>();

        for (Map.Entry<String, List<String[]>> e : props.entrySet()) {
            String nm = e.getKey();
            List<BlockStateHelper.PropDef> ours = BlockStateHelper.propsOf(nm);
            if (ours == null) { nameBad++; if (exName.size() < 10) exName.add(nm); continue; }
            checked++;
            List<String[]> md = e.getValue();
            // ① 属性名集合
            Set<String> mdNames = new LinkedHashSet<>();
            for (String[] p : md) mdNames.add(p[0]);
            Set<String> ourNames = new LinkedHashSet<>();
            for (BlockStateHelper.PropDef p : ours) ourNames.add(p.name);
            if (!mdNames.equals(ourNames)) {
                nameBad++;
                if (exName.size() < 10) exName.add(nm + " md=" + mdNames + " ours=" + ourNames);
                continue;
            }
            // ② 顺序 + ③ 值域（含顺序）
            for (int i = 0; i < md.size(); i++) {
                String mdProp = md.get(i)[0];
                if (!ours.get(i).name.equals(mdProp)) {
                    orderBad++;
                    if (exOrder.size() < 10) exOrder.add(nm + " pos" + i + " md=" + mdProp + " ours=" + ours.get(i).name);
                    break;
                }
                List<String> mdVals = Arrays.asList(md.get(i)[1].split("[|]"));
                if (!mdVals.equals(ours.get(i).values)) {
                    domainBad++;
                    if (exDom.size() < 12) exDom.add(nm + "." + mdProp + " md=" + mdVals + " ours=" + ours.get(i).values);
                }
            }
            // ④ 默认态取值
            String mdDef = defaults.get(nm);
            if (mdDef != null && !mdDef.isEmpty()) {
                int def = BlockStateHelper.getDefault(nm);
                for (String kv : mdDef.split(",")) {
                    int eq = kv.indexOf('=');
                    if (eq <= 0) continue;
                    String k = kv.substring(0, eq).trim(), v = kv.substring(eq + 1).trim();
                    String oursV = BlockStateHelper.getProp(def, k);
                    if (!v.equals(oursV)) {
                        defBad++;
                        if (exDef.size() < 12) exDef.add(nm + "." + k + " md=" + v + " ours=" + oursV);
                    }
                }
            }
        }

        System.out.println("比对方块数 = " + checked);
        System.out.println("属性名集合不一致 = " + nameBad);
        System.out.println("属性**顺序**不一致 = " + orderBad);
        System.out.println("值域（含顺序）不一致 = " + domainBad);
        System.out.println("默认态取值不一致 = " + defBad);
        if (!exName.isEmpty()) System.out.println("  名例: " + exName);
        if (!exOrder.isEmpty()) System.out.println("  序例: " + exOrder);
        if (!exDom.isEmpty()) System.out.println("  域例: " + exDom);
        if (!exDef.isEmpty()) System.out.println("  默认例: " + exDef);
        System.out.flush();
        System.exit(0);
    }

    private ProbeBlockProps() {}
}
