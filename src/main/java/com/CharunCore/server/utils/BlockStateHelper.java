package com.CharunCore.server.utils;

import com.google.gson.*;
import java.io.FileReader;
import java.util.*;

/**
 * 从 blocks.json 动态加载方块属性，提供 stateId ↔ 属性 互转。
 *
 * bool 顺序：PrismarineJS 1.21.11 中 bool = ["true","false"]（true=index 0）
 * 验证：grass_block snowy=false → defaultState=9 = minStateId(8)+1 ✓
 */
public class BlockStateHelper {

    public static class PropDef {
        public final String name;
        public final List<String> values;
        PropDef(String n, List<String> v) { name = n; values = v; }
    }

    public static class BlockData {
        public final String name;
        public final int minStateId, maxStateId, defaultStateId;
        public final int blockId;
        public final List<PropDef> props;
        final int[] strides;

        BlockData(String n, int min, int max, int def, int bid, List<PropDef> p) {
            name = n; minStateId = min; maxStateId = max; defaultStateId = def; blockId = bid; props = p;
            strides = new int[p.size()];
            int s = 1;
            for (int i = p.size() - 1; i >= 0; i--) { strides[i] = s; s *= p.get(i).values.size(); }
        }

        /**
         * 缺省属性表(取自该方块的 defaultState)。惰性计算: 构造时 props/strides 刚赋值,
         * 直接在构造器里算容易与子类初始化顺序打架。
         */
        private volatile Map<String, String> defaultProps = null;

        private Map<String, String> defaultProps() {
            Map<String, String> d = defaultProps;
            if (d == null) {
                Map<String, String> m = new java.util.HashMap<>();
                if (!props.isEmpty()) {
                    int off = defaultStateId - minStateId;
                    for (int i = 0; i < props.size(); i++) {
                        PropDef p = props.get(i);
                        int idx = strides[i] == 0 ? 0 : (off / strides[i]) % p.values.size();
                        m.put(p.name, p.values.get(idx));
                    }
                }
                defaultProps = d = m;
            }
            return d;
        }

        /**
         * 由"部分属性"计算 stateId。未指定的属性必须回落到【该方块的原版默认状态值】,
         * 而不是"属性表的最后一个值" —— 布尔属性表里 true 在前、false 在后, 于是
         * 只给 facing 求 hopper 的 state 会得到 enabled=false: 玩家放下的每一个漏斗
         * 都是禁用的(红石锁死), 生电的物流/分类机/超熔全部停摆。同时 redstone_torch
         * 的 lit、墙的 up、珊瑚/海泡菜的 waterlogged 等 84 个布尔属性、以及 facing/
         * axis/age/level/power 等 841 个枚举与整数属性都受影响。
         */
        public int computeState(Map<String, String> pm) {
            int off = 0;
            Map<String, String> dflt = props.isEmpty() ? null : defaultProps();
            for (int i = 0; i < props.size(); i++) {
                PropDef p = props.get(i);
                String v = pm.get(p.name);
                if (v == null && dflt != null) v = dflt.get(p.name);
                if (v == null) v = p.values.get(0);
                int idx = p.values.indexOf(v); if (idx < 0) idx = 0;
                off += strides[i] * idx;
            }
            return minStateId + off;
        }

        public Map<String, String> parseState(int stateId) {
            int off = stateId - minStateId;
            Map<String, String> m = new LinkedHashMap<>();
            for (int i = 0; i < props.size(); i++) {
                PropDef p = props.get(i);
                int idx = strides[i] == 0 ? 0 : (off / strides[i]) % p.values.size();
                m.put(p.name, p.values.get(idx));
            }
            return m;
        }

        /**
         * 【P1-14 性能】按单个属性读取，**不建 Map**。
         *
         * <p>★★ 旧实现 {@code getProp} 走 {@code parseState}：每次调用都
         * {@code new LinkedHashMap<>()} 再塞进全部属性。而结构模板放置是**逐方块**调它
         * （{@code BlockTransform.transform} / {@code JigsawBlockInfo.getOrientation}），
         * JFR 采样显示 {@code parseState} 一条链占掉 base 生成的约 **5%**
         * （{@code HashMap.putVal} 79 个样本 + {@code LinkedHashMap.newNode} 3.4% 分配）。
         * 这里直接用 stride 算出目标属性下标，零分配。
         */
        public String getProp(int stateId, String prop) {
            int off = stateId - minStateId;
            for (int i = 0; i < props.size(); i++) {
                PropDef p = props.get(i);
                if (p.name.equals(prop)) {
                    int idx = strides[i] == 0 ? 0 : (off / strides[i]) % p.values.size();
                    return p.values.get(idx);
                }
            }
            return null;
        }

        /**
         * 【P1-14 性能】只改动目标属性的 stride 偏移，**不建 Map、不重算全表**。
         *
         * <p>语义与旧实现 {@code parseState → put → computeState} 完全一致：
         * 属性名不存在 ⇒ 状态不变；属性值非法 ⇒ 落到 {@code values[0]}（旧实现
         * {@code computeState} 里 {@code idx<0 → 0} 的同一行为）。
         */
        public int withProp(int stateId, String prop, String value) {
            int off = stateId - minStateId;
            for (int i = 0; i < props.size(); i++) {
                PropDef p = props.get(i);
                if (!p.name.equals(prop)) continue;
                int idx = p.values.indexOf(value);
                if (idx < 0) idx = 0;
                int cur = strides[i] == 0 ? 0 : (off / strides[i]) % p.values.size();
                return stateId + strides[i] * (idx - cur);
            }
            return stateId;
        }
    }

    private static final Map<String, BlockData> byName = new HashMap<>();

    /**
     * 【性能】stateId -> BlockData 的**直接数组**索引（O(1)、无装箱）。
     *
     * <p>原 {@link #getByState(int)} 走 {@code byMin.floorEntry(stateId)}：TreeMap 的
     * O(log n) 树查找 + `Integer` 装箱。而 {@code getByState}/{@code getName} 有 ~293 处调用，
     * 其中区块生成的 {@code computeTopSolidY} 会**逐列**调用 —— JFR 显示
     * {@code TreeMap.getFloorEntry} 独占约 3.1% 的区块生成时间。
     *
     * <p>方块 stateId 是连续密集区间（每个方块占用 [minStateId, maxStateId]），
     * 故可直接建一张长度 = maxStateId+1 的查找表，命中即 O(1)。
     */
    private static volatile BlockData[] byStateArr = new BlockData[0];

    /** 【性能】stateId -> 是否为"装饰方块"（树叶/原木/草/花…），供地形顶面判定避免热循环里做 String 匹配。 */
    private static volatile boolean[] decorationArr = new boolean[0];

    private static boolean isDecorationName(String n) {
        return n.contains("leaves") || n.contains("_log") || n.contains("_wood")
            || n.equals("vine") || n.contains("sapling")
            || (n.contains("_grass") && !n.contains("block"))
            || n.contains("flower") || n.contains("fern");
    }

    /** 该 stateId 是否为装饰方块（树叶/原木/草/花等，不算地形顶面）。越界/未知一律 false。 */
    public static boolean isDecoration(int stateId) {
        boolean[] a = decorationArr;
        return stateId >= 0 && stateId < a.length && a[stateId];
    }

    public static void init() {
        try {
            JsonArray arr = JsonParser.parseReader(new FileReader("block/blocks.json")).getAsJsonArray();
            for (JsonElement el : arr) {
                JsonObject o = el.getAsJsonObject();
                String name = o.get("name").getAsString();
                int min = o.get("minStateId").getAsInt(), max = o.get("maxStateId").getAsInt();
                int def = o.get("defaultState").getAsInt();
                List<PropDef> props = new ArrayList<>();
                if (o.has("states")) {
                    for (JsonElement se : o.getAsJsonArray("states")) {
                        JsonObject sp = se.getAsJsonObject();
                        String pn = sp.get("name").getAsString(), pt = sp.get("type").getAsString();
                        List<String> vals;
                        if ("bool".equals(pt)) {
                            vals = List.of("true", "false"); // true=0, false=1 (verified from data)
                        } else if (sp.has("values")) {
                            vals = new ArrayList<>();
                            for (JsonElement v : sp.getAsJsonArray("values")) vals.add(v.getAsString());
                        } else {
                            int n = sp.get("num_values").getAsInt(); vals = new ArrayList<>();
                            for (int i = 0; i < n; i++) vals.add(String.valueOf(i));
                        }
                        props.add(new PropDef(pn, vals));
                    }
                }
                int bid = o.has("id") ? o.get("id").getAsInt() : 0;
                BlockData bd = new BlockData(name, min, max, def, bid, props);
                byName.put(name, bd);
            }
            // 【性能】构建 O(1) 查找表：stateId -> BlockData / 装饰标记
            int maxState = 0;
            for (BlockData bd : byName.values()) if (bd.maxStateId > maxState) maxState = bd.maxStateId;
            BlockData[] sArr = new BlockData[maxState + 1];
            boolean[] dArr = new boolean[maxState + 1];
            for (BlockData bd : byName.values()) {
                String n = bd.name.startsWith("minecraft:") ? bd.name.substring(10) : bd.name;
                boolean deco = isDecorationName(n);
                int hi = Math.min(bd.maxStateId, maxState);
                for (int s = bd.minStateId; s <= hi; s++) { sArr[s] = bd; dArr[s] = deco; }
            }
            byStateArr = sArr;
            decorationArr = dArr;
            System.out.println("[数据] BlockStateHelper 已加载 " + byName.size() + " 个方块 (stateId 表 "
                + (maxState + 1) + " 项)");
        } catch (Exception e) { System.err.println("[错误] BlockStateHelper: " + e.getMessage()); }
    }

    public static BlockData getByState(int stateId) {
        BlockData[] a = byStateArr;
        if (stateId < 0 || stateId >= a.length) return null;
        return a[stateId];
    }

    /**
     * 该方块的属性表（属性名 → 值域，**按原版声明顺序**）。
     *
     * <p>审查用（`blockstates` 用例）：与从原版 jar 导出的属性表逐条对拍。
     * 注意 `values` 的**顺序即 state id 内的权重顺序**，顺序错 = id 错位，
     * 所以比对时必须连顺序一起比。
     *
     * @return 属性列表；{@code null} 表示方块名未知
     */
    public static List<PropDef> propsOf(String name) {
        BlockData d = byName.get(name);
        return d == null ? null : d.props;
    }

    public static int withProp(int stateId, String prop, String value) {
        BlockData bd = getByState(stateId);
        if (bd == null) return stateId;
        return bd.withProp(stateId, prop, value);
    }

    public static int toggleBool(int stateId, String prop) {
        String cur = getProp(stateId, prop);
        return withProp(stateId, prop, "true".equals(cur) ? "false" : "true");
    }

    public static String getProp(int stateId, String prop) {
        BlockData bd = getByState(stateId);
        return bd == null ? null : bd.getProp(stateId, prop);
    }

    /**
     * 【性能】"非固体水面"判定表（water / lava / bubble_column）。
     *
     * <p>`Chunk.computeHeightmaps` 每列都要判断"这格算不算 WORLD_SURFACE"，
     * 旧写法是 `getName(state).equals("water") || ...` —— 每列 1~3 次字符串比较。
     * 改成按 stateId 预计算的 boolean 表，命中后只是一次数组读。
     */
    private static volatile boolean[] FLUID_LIKE = null;

    /** 是否"液体类"（水/岩浆/气泡柱）——用于 WORLD_SURFACE 高度图跳过。 */
    public static boolean isFluidLike(int stateId) {
        boolean[] t = FLUID_LIKE;
        if (t == null) {
            t = buildFluidLike();
            FLUID_LIKE = t;
        }
        return stateId >= 0 && stateId < t.length && t[stateId];
    }

    private static boolean[] buildFluidLike() {
        BlockData[] arr = byStateArr;
        int n = arr.length;
        boolean[] t = new boolean[n];
        for (int i = 0; i < n; i++) {
            BlockData bd = arr[i];
            if (bd == null || bd.name == null) continue;
            String nm = bd.name;
            t[i] = nm.equals("water") || nm.equals("lava") || nm.equals("bubble_column");
        }
        return t;
    }

    public static String getName(int stateId) {
        BlockData bd = getByState(stateId); return bd != null ? bd.name : "air";
    }

    /** 方块注册 id（用于 block_event 包第 4 字段 ByteBufCodecs.registry(Registries.BLOCK)）。
     *  与服务端下发注册表编号一致（block/blocks.json 的 id 字段）。 */
    public static int getBlockNumericId(int stateId) {
        BlockData bd = getByState(stateId);
        return bd != null ? bd.blockId : 0;
    }

    /** 近似实心判定（用于窒息/防卡墙/寻路）：仅完整方块视为实心。
     *  空气/液体/非完整方块(台阶/楼梯/活板门/栅栏/玻璃/树叶/地毯等)视为可穿过。 */
    public static boolean isSolidOpaque(int stateId) {
        if (stateId == 0) return false;
        String n = getName(stateId);
        if (n == null) return false;
        if (n.startsWith("minecraft:")) n = n.substring(10);
        if (n.contains("water") || n.contains("lava") || n.contains("air")) return false;
        if (n.contains("grass") && !n.contains("block")) return false;
        if (n.contains("flower") || n.contains("sapling") || n.contains("torch")
                || n.contains("sign") || n.contains("banner") || n.contains("rail")
                || n.contains("carpet") || n.contains("snow") || n.contains("vine")
                || n.contains("fern") || n.contains("mushroom") || n.contains("button")
                || n.contains("pressure_plate") || n.contains("_door") || n.contains("ladder")) return false;
        // 非完整方块: 这些不会让玩家窒息(原版行为), 也都可穿过/可放置。
        if (n.contains("slab") || n.contains("stairs") || n.contains("trapdoor")
                || n.contains("fence") || n.contains("wall") && n.contains("wall_")
                || n.contains("pane") || n.contains("glass") || n.contains("leaves")
                || n.contains("hedge") || n.contains("iron_bars") || n.contains("chain")
                || n.contains("coral") || n.contains("kelp") || n.contains("bamboo")
                || n.contains("cake") || n.contains("lantern") || n.contains("end_rod")
                || n.contains("conduit") || n.contains("scaffolding") || n.contains("hopper")
                || n.contains("grindstone") || n.contains("bell") || n.contains("amethyst")
                || n.contains("soul") && n.contains("torch") || n.contains("light")
                // 【#5 修复】原为 `n.contains("moss")` —— 那是为 moss_carpet(薄地毯)写的，
                // 却把 **moss_block（完整方块）也误判成非实心**：寻路/碰撞/生物站立全部失效。
                // 精确到 *_moss_carpet（moss_carpet / pale_moss_carpet）。
                || n.endsWith("_carpet") || n.contains("azalea") || n.endsWith("moss_carpet")
                || n.contains("composter") || n.contains("sweet_berry") || n.contains("nether_sprout")) return false;
        return true;
    }

    // ── 【#48】逐 state 坚固性表（原版 `block/vanilla_sturdy.txt`）────────────────
    //
    // ★★★ 这两个谓词**必须逐 state 查表**，不能用 `isSolidOpaque` 之类按方块名猜的近似
    //   谓词（A5「近似谓词当代理 = 系统性 bug 源」）。反例（原版实测）：
    //     `oak_fence`      isFaceSturdy(UP)=**false**  canSupportCenter(DOWN)=**true**
    //     `iron_chain`     isFaceSturdy(UP)=**false**  canSupportCenter(DOWN)=**true**
    //     `oak_stairs`     isFaceSturdy(UP)=false      canSupportCenter(DOWN)=true
    //     `oak_slab`(底)   isFaceSturdy(UP)=false      canSupportCenter(DOWN)=true
    //     `oak_slab`(顶)   isFaceSturdy(UP)=**true**   canSupportCenter(DOWN)=true
    //     `oak_leaves`/`cobweb`/`rail`/`water`/`air`   两者皆 false
    //   —— 同一个方块在不同方向上完全不同，按名字猜必然错。
    //
    // 位 0 = `state.isFaceSturdy(level, pos, UP)`      （`eog$a.c(Ldvt;Lis;Liz;)Z`）
    // 位 1 = `Block.canSupportCenter(level, pos, DOWN)`（`dzq.a(Ldwr;Lis;Liz;)Z`）
    // 位 2 = `block instanceof FallingBlock`（`ecr`）
    private static volatile byte[] STURDY = null;

    private static byte[] sturdyTable() {
        byte[] t = STURDY;
        if (t != null) return t;
        int[] tmp = new int[30000];
        int maxId = 0, rows = 0;
        java.io.File f = new java.io.File("block/vanilla_sturdy.txt");
        if (!f.isFile()) f = new java.io.File("../block/vanilla_sturdy.txt");
        if (f.isFile()) {
            try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(
                    java.nio.file.Files.newInputStream(f.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8))) {
                String ln;
                while ((ln = r.readLine()) != null) {
                    if (!ln.startsWith("S ")) continue;
                    String[] q = ln.trim().split("\\s+");
                    if (q.length < 5) continue;
                    int id = Integer.parseInt(q[1]);
                    if (id < 0 || id >= tmp.length) continue;
                    int v = 0;
                    if ("1".equals(q[2])) v |= 1;
                    if ("1".equals(q[3])) v |= 2;
                    if ("1".equals(q[4])) v |= 4;
                    tmp[id] = v;
                    if (id > maxId) maxId = id;
                    rows++;
                }
            } catch (Exception e) {
                System.err.println("[警告] 无法加载 vanilla_sturdy.txt: " + e.getMessage());
            }
        }
        byte[] arr = new byte[maxId + 1];
        for (int i = 0; i <= maxId; i++) arr[i] = (byte) tmp[i];
        STURDY = t = arr;
        if (rows > 0) System.out.println("[数据] 方块坚固性表 " + rows + " 项");
        return t;
    }

    /** 原版 `state.isFaceSturdy(level, pos, Direction.UP)`：该方块**顶面**能否作为地基。 */
    public static boolean faceSturdyUp(int stateId) {
        byte[] a = sturdyTable();
        return stateId >= 0 && stateId < a.length && (a[stateId] & 1) != 0;
    }

    /** 原版 `Block.canSupportCenter(level, pos, Direction.DOWN)`：该方块**底面**能否挂东西。 */
    public static boolean canSupportCenterDown(int stateId) {
        byte[] a = sturdyTable();
        return stateId >= 0 && stateId < a.length && (a[stateId] & 2) != 0;
    }

    /** 原版 `block instanceof FallingBlock`（沙/砂砾/混凝土粉末）。 */
    public static boolean isFallingBlock(int stateId) {
        byte[] a = sturdyTable();
        return stateId >= 0 && stateId < a.length && (a[stateId] & 4) != 0;
    }

    public static int getDefault(String name) {
        BlockData bd = byName.get(name); return bd != null ? bd.defaultStateId : 0;
    }

    /** 原版 Material.isReplaceable: 草/花/雪层/蘑菇/蕨/苔藓/根土等可被方块替换。
     *  火/火把/红石粉/压力板等非完整方块不可替换(原版行为), 防止"火焰堆叠/隔空放"。 */
    public static boolean isReplaceable(String n) {
        if (n == null) return false;
        if (n.startsWith("minecraft:")) n = n.substring(10);
        if (n.endsWith("_grass") && !n.equals("grass_block")) return true; // 草丛
        if (n.contains("tall_grass") || n.contains("fern") || n.contains("bush")) return true;
        if (n.endsWith("flower") || n.contains("_tulip") || n.contains("dandelion")
            || n.contains("poppy") || n.contains("blue_orchid") || n.contains("allium")
            || n.contains("azure_bluet") || n.contains("oxeye_daisy") || n.contains("cornflower")
            || n.contains("lily_of_the_valley") || n.contains("wither_rose")
            || n.contains("suspicious") ) return true;
        if (n.equals("snow") || n.contains("_sapling") || n.equals("vine")
            || n.equals("moss_carpet") || n.equals("nether_sprouts")
            || n.equals("weeping_vines") || n.equals("twisting_vines")
            || n.equals("dead_bush") || n.equals("mushroom") ) return true;
        return false;
    }

    public static int getState(String name, Map<String, String> props) {
        BlockData bd = byName.get(name); if (bd == null) return 0;
        return bd.computeState(props);
    }

    /**
     * 玩家 yaw → 水平朝向字符串
     * Minecraft yaw: 0=south, 90=west, 180=north, 270=east
     */
    public static String horizontalFacing(float yaw) {
        yaw = ((yaw % 360) + 360) % 360;
        if (yaw >= 315 || yaw < 45) return "south";
        if (yaw < 135) return "west";
        if (yaw < 225) return "north";
        return "east";
    }

    /** 朝向 → 偏移量 [dx, dz] */
    public static int[] facingOffset(String facing) {
        return switch (facing) {
            case "north" -> new int[]{0, -1};
            case "south" -> new int[]{0, +1};
            case "east"  -> new int[]{+1, 0};
            case "west"  -> new int[]{-1, 0};
            default      -> new int[]{0, 0};
        };
    }

    /** 判断方块是否可交互（门/拉杆/按钮/床/活板门） */
    public static boolean isInteractable(int stateId) {
        String n = getName(stateId);
        return n.endsWith("_door") || n.endsWith("_trapdoor") || n.equals("lever")
            || n.endsWith("_button") || n.endsWith("_bed")
            || n.equals("bell") || n.equals("crafting_table")
            || n.equals("chest") || n.endsWith("_chest") || n.equals("ender_chest") || n.endsWith("_gate")
            || n.equals("furnace") || n.equals("blast_furnace") || n.equals("smoker")
            || n.equals("brewing_stand") || n.equals("anvil")
            || n.equals("enchanting_table") || n.equals("grindstone")
            || n.equals("stonecutter") || n.equals("loom")
            || n.equals("cartography_table") || n.equals("smithing_table")
            || n.equals("hopper") || n.equals("dispenser") || n.equals("dropper")
            || n.equals("shulker_box") || n.endsWith("_shulker_box")
            || n.equals("barrel") || n.equals("chiseled_bookshelf")
            || n.equals("lectern") || n.equals("beacon")
            // 右键调音/调档/切模式(原版可交互):
            || n.equals("note_block") || n.equals("repeater") || n.equals("comparator")
            || n.equals("daylight_detector") || n.equals("jukebox")
            // #20 营火: 右键放食物烤/取出熟食(原版可交互, 曾缺失导致右键走放置逻辑无反应)。
            || n.equals("campfire") || n.equals("soul_campfire")
            || n.endsWith("_sign") || n.endsWith("_wall_sign")
            || n.equals("sign") || n.equals("wall_sign")
            // #29 命令方块: 右键打开编辑器 UI(仅 OP/创造可编辑, 原版 CommandBlockEditMenu)。
            || n.equals("command_block") || n.equals("chain_command_block") || n.equals("repeating_command_block");
    }
}
