package com.CharunCore.server.world;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;

/** Bug37: 非完整方块支撑系统 —— 放置校验 + 邻居更新(挖掉支撑后依附方块变掉落物)。 */
public final class SupportEngine {
    private SupportEngine() {}

    /** 诊断开关：`-Dcharun.debugSupport=true` 打印每次支撑判定导致的删除。 */
    private static final boolean DEBUG = Boolean.getBoolean("charun.debugSupport");

    private static final ThreadLocal<Integer> DEPTH = ThreadLocal.withInitial(() -> 0);

    /**
     * 原版 {@code canSurvive} 在「全空气」场景下为 false 的方块集合
     * （= 需要支撑的方块），由原版 jar 导出：
     * {@code block/vanilla_needs_support.txt}（见 {@code tmp-truth/harness/VanillaCanSurvive.java}，
     * 手法是用动态代理桩化 {@code LevelReader} 接口，直接跑原版 {@code canSurvive}）。
     *
     * <p>★★★【2026-10-29 修复】旧实现是**硬编码名字列表**（约 50 条模式），实测
     * 原版需要支撑的方块有 **319** 个，旧列表只覆盖 143 个 ⇒ **MISS 207**（会悬空）：
     * `torch`（`endsWith("_torch")` 匹配不到裸 `torch`）、`poppy`/`dandelion`/`allium`/
     * `cornflower`/`oxeye_daisy`/`wilted_rose` 等**具体花名**、`*_door`、`*_sign`/`*_banner`/
     * `*_hanging_sign`、`comparator`/`repeater`、`lantern`、`kelp`/`seagrass`/`bubble_column`、
     * `ladder`/`scaffolding`/`bell`、`amethyst_cluster`/`*_amethyst_bud`、`candle`/`cake`、
     * `chorus_plant`、`azalea`、`bamboo`、`frogspawn`、`piston_head` 等；
     * 另外 **EXTRA 31**（过度限制、放不下去）：`*_carpet`、`potted_*`、`tripwire`
     * —— 这些在原版**不需要**支撑。
     * ⇒ 表存在时以表为准；表缺失回退旧列表。
     * 诊断开关 `-Dcharun.jsonSupport=true` 强制回退（红测用）。
     */
    private static volatile java.util.Set<String> VANILLA_NEEDS = null;

    /** null = 跟随 `-Dcharun.vanillaSupport`；非 null = 测试钩子强制指定。 */
    private static volatile Boolean USE_VANILLA_TABLE = null;

    /** 测试钩子：强制启用/停用逐方块支撑表（null = 恢复跟随系统属性）。 */
    public static void setUseVanillaTableForTest(Boolean v) {
        USE_VANILLA_TABLE = v;
    }

    private static java.util.Set<String> vanillaNeeds() {
        java.util.Set<String> s = VANILLA_NEEDS;
        if (s != null) return s;
        java.util.Set<String> set = new java.util.HashSet<>();
        java.io.File f = new java.io.File("block/vanilla_needs_support.txt");
        if (f.isFile()) {
            try (java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(new java.io.FileInputStream(f),
                        java.nio.charset.StandardCharsets.UTF_8))) {
                String ln;
                while ((ln = r.readLine()) != null) {
                    ln = ln.trim();
                    if (ln.isEmpty() || ln.startsWith("#")) continue;
                    set.add(ln);
                }
            } catch (Exception e) {
                System.err.println("[支撑] 需要支撑表加载失败: " + e.getMessage());
            }
        }
        VANILLA_NEEDS = set;
        return set;
    }

    /** 该方块是否需要支撑（原版 canSurvive）。表缺失时回退到旧的名字列表。 */
    public static boolean needsSupport(String name) {
        if (name == null) return false;
        if (name.startsWith("minecraft:")) name = name.substring(10);
        // ★★★【2026-10-29】**默认仍走旧列表**：逐方块表已就绪（319 个，与原版 canSurvive 100% 对齐），
        //   但本引擎的支撑机制是**state 盲的** —— 只看方块名，看不到 state：
        //     · 门的上下半段同名（`oak_door`）：上半段的下方是下半段，而"需要支撑"的方块被
        //       `isSupportBlock` 排除 ⇒ 上半段被 `checkNeighbors` 误删（实测 #7 用例失败）；
        //     · 钟/告示牌/灯笼是**墙面/吊挂**挂件，支撑在侧面或上方，而 `hasSupport` 的
        //       `wallMounted` 名单里没有它们 ⇒ 墙面钟被拒放（实测 #4 用例失败）。
        //   ⇒ 表本身已验证正确（用例 `support` 在开关打开时 MISS=0/EXTRA=0），
        //     但**启用前必须先把支撑机制改成 state 感知**（半块/墙面/吊挂三种依附）。
        //   默认**启用**逐方块表；`-Dcharun.legacySupport=true` 可回退旧列表（红测/诊断用）。
        if (USE_VANILLA_TABLE != null ? USE_VANILLA_TABLE : !Boolean.getBoolean("charun.legacySupport")) {
            java.util.Set<String> table = vanillaNeeds();
            if (!table.isEmpty()) return table.contains(name);
        }
        return needsSupportLegacy(name);
    }

    /** 旧的名字列表（仅在 `block/vanilla_needs_support.txt` 缺失时使用）。 */
    private static boolean needsSupportLegacy(String name) {
        if (name.endsWith("_torch") || name.equals("redstone_wire")
                || name.endsWith("_pressure_plate") || name.equals("pressure_plate")
                || name.equals("rail") || name.equals("powered_rail")
                || name.equals("activator_rail") || name.equals("detector_rail")
                || name.endsWith("_button") || name.equals("lever")
                || name.endsWith("_sapling") || name.endsWith("_flower")
                || name.endsWith("_eyeblossom") || name.endsWith("_bush")
                || name.endsWith("_dry_grass") || name.equals("leaf_litter")
                || name.equals("short_grass") || name.equals("tall_grass")
                || name.equals("fern") || name.equals("large_fern")
                || name.equals("dead_bush") || name.equals("vine")
                || name.equals("glow_lichen") || name.equals("sculk_vein")
                || name.equals("fire") || name.equals("soul_fire")
                || name.equals("red_mushroom") || name.equals("brown_mushroom")
                || name.endsWith("_candle")
                || name.equals("nether_wart") || name.equals("wheat") || name.equals("carrots")
                || name.equals("potatoes") || name.equals("beetroots")
                || name.equals("melon_stem") || name.equals("pumpkin_stem")
                || name.equals("torchflower_crop") || name.equals("pitcher_crop")
                || name.equals("sugar_cane") || name.equals("cactus")
                || name.equals("sea_pickle") || name.equals("lily_pad")
                || name.equals("snow") || name.equals("tripwire") || name.equals("tripwire_hook")
                || name.equals("pointed_dripstone") || name.equals("small_dripleaf")
                || name.equals("mangrove_propagule") || name.equals("spore_blossom")
                || name.equals("pink_petals") || name.equals("cocoa")
                || name.endsWith("_carpet") || name.equals("moss_carpet")) {
            return true;
        }
        return false;
    }

    /** 某方块是否可为依附方块提供支撑(近似原版 FaceAttachedHorizontalDirectionalBlock 判定)。 */
    public static boolean isSupportBlock(int state) {
        if (state == 0) return false;
        String n = BlockStateHelper.getName(state);
        if (n == null) return false;
        if (n.startsWith("minecraft:")) n = n.substring(10);
        if (BlockStateHelper.isReplaceable(n)) return false;
        if (n.equals("water") || n.equals("lava") || n.equals("air")
                || n.equals("cave_air") || n.equals("void_air")) return false;
        if (needsSupport(n)) return false;
        if (n.contains("sign") || n.contains("banner") || n.contains("head") || n.contains("skull")
                || n.contains("ladder") || n.contains("kelp") || n.contains("seagrass")
                || n.contains("dripstone") || n.equals("scaffolding")) return false;
        return true;
    }

    /**
     * ★★★【2026-10-29】**state 感知**的支撑判定。
     *
     * <p>原版 {@code canSurvive} 是按 **state** 判的，而旧实现只看方块名 ⇒ 两类硬伤：
     * <ol>
     *   <li><b>半块/双高的上半段</b>（门、双高植物、告示牌…）：上半段与下半段**同名**，
     *       它的依附对象是正下方的**同方块**，而"需要支撑"的方块被 {@link #isSupportBlock}
     *       排除 ⇒ 上半段被判无支撑而删除（实测 #7 用例：并排的第二扇门被误删）；</li>
     *   <li><b>墙面/吊挂挂件</b>（钟、告示牌、灯笼、墙火把…）：支撑在**侧面**或**上方**，
     *       旧实现按"下方"判定 ⇒ 墙面钟被拒放（实测 #4 用例）。</li>
     * </ol>
     *
     * <p>判据顺序（与原版实现类一一对应）：
     * <pre>
     *   ① half=upper                ⇒ 正下方必须是**同方块**（或普通支撑块）   [DoorBlock/TallPlantBlock/DoublePlantBlock]
     *   ② hanging=true / attachment=ceiling ⇒ 上方必须可支撑                [LanternBlock/HangingSignBlock]
     *   ③ attachment=wall / face=wall / 名字含 _wall_ ⇒ facing 的**反方向**邻居可支撑
     *                                                                      [FaceAttachedHorizontalDirectionalBlock]
     *   ④ 其余                       ⇒ 下方必须可支撑                        [默认]
     * </pre>
     * 特例：`lily_pad` 的下方必须是水/冰（原版语义）；`pointed_dripstone`/`spore_blossom` 看上方。
     *
     * @param stateId 待判定方块的 state（0 = 未知，回退到按名字的旧判定）
     */
    public static boolean hasSupportState(DimensionType dim, int x, int y, int z, int stateId) {
        if (stateId == 0) return true;                       // 未知状态：不做判定，避免误删
        String name = BlockStateHelper.getName(stateId);
        if (name == null) return true;
        if (name.startsWith("minecraft:")) name = name.substring(10);

        // 特例：睡莲看下方是不是水/冰
        if (name.equals("lily_pad")) {
            String below = BlockStateHelper.getName(WorldManager.getBlockState(dim, x, y - 1, z));
            return "water".equals(below) || "ice".equals(below) || "frosted_ice".equals(below);
        }
        // ① 上半段：依附正下方的同方块
        String half = BlockStateHelper.getProp(stateId, "half");
        if ("upper".equals(half)) {
            int belowState = WorldManager.getBlockState(dim, x, y - 1, z);
            if (belowState != 0 && name.equals(BlockStateHelper.getName(belowState))) return true;
            return isSupportBlock(belowState);
        }
        // ② 吊挂
        String hanging = BlockStateHelper.getProp(stateId, "hanging");
        String attach = BlockStateHelper.getProp(stateId, "attachment");
        if ("true".equals(hanging) || "ceiling".equals(attach)) {
            return isSupportBlock(WorldManager.getBlockState(dim, x, y + 1, z));
        }
        // ③ 墙面挂件：facing 的**反方向**邻居
        // ★ 注意 attachment 的值是 `floor/ceiling/single_wall/double_wall`，
        //   所以不能写 `"wall".equals(attach)`（永远 false ⇒ 钟仍被按"下方"判定而拒放）。
        boolean wallMounted = attach != null && attach.endsWith("wall")
                || "wall".equals(BlockStateHelper.getProp(stateId, "face"))
                || name.contains("_wall_")
                || name.equals("ladder") || name.equals("tripwire_hook") || name.equals("piston_head");
        if (wallMounted) {
            String facing = BlockStateHelper.getProp(stateId, "facing");
            if (facing != null) {
                // ★ 钟的 `facing` 指向**墙内**（BellBlock 用 `clickedFace.getOpposite()`），
                //   与墙火把/告示牌相反 ⇒ 支撑在 `facing` 方向而不是反方向。
                boolean towardFacing = name.equals("bell");
                int[] d = switch (facing) {
                    case "north" -> new int[]{0, 0, towardFacing ? -1 : 1};    // 支撑在反方向
                    case "south" -> new int[]{0, 0, towardFacing ? 1 : -1};
                    case "west" -> new int[]{towardFacing ? -1 : 1, 0, 0};
                    case "east" -> new int[]{towardFacing ? 1 : -1, 0, 0};
                    case "up" -> new int[]{0, towardFacing ? 1 : -1, 0};
                    case "down" -> new int[]{0, towardFacing ? -1 : 1, 0};
                    default -> null;
                };
                if (d != null) {
                    return isSupportBlock(WorldManager.getBlockState(dim, x + d[0], y + d[1], z + d[2]));
                }
            }
            // 无 facing（藤蔓/发光地衣/幽匿脉络）：任一侧或下方可支撑
            return isSupportBlock(WorldManager.getBlockState(dim, x - 1, y, z))
                || isSupportBlock(WorldManager.getBlockState(dim, x + 1, y, z))
                || isSupportBlock(WorldManager.getBlockState(dim, x, y, z - 1))
                || isSupportBlock(WorldManager.getBlockState(dim, x, y, z + 1))
                || isSupportBlock(WorldManager.getBlockState(dim, x, y - 1, z));
        }
        // ④ 默认：下方
        return isSupportBlock(WorldManager.getBlockState(dim, x, y - 1, z));
    }

    /** (x,y,z) 处的依附方块当前是否仍有支撑（按名字的旧判定；state 未知时用）。 */
    public static boolean hasSupport(DimensionType dim, int x, int y, int z, String name) {
        boolean wallMounted = name.endsWith("_torch") || name.endsWith("_button")
                || name.equals("lever") || name.contains("_wall_")
                || name.equals("ladder") || name.equals("vine")
                || name.equals("glow_lichen") || name.equals("sculk_vein")
                || name.equals("tripwire_hook") || name.equals("piston_head");
        if (name.equals("pointed_dripstone") || name.equals("spore_blossom")) {
            int above = WorldManager.getBlockState(dim, x, y + 1, z);
            return isSupportBlock(above);
        }
        if (wallMounted) {
            return isSupportBlock(WorldManager.getBlockState(dim, x - 1, y, z))
                || isSupportBlock(WorldManager.getBlockState(dim, x + 1, y, z))
                || isSupportBlock(WorldManager.getBlockState(dim, x, y, z - 1))
                || isSupportBlock(WorldManager.getBlockState(dim, x, y, z + 1))
                || isSupportBlock(WorldManager.getBlockState(dim, x, y - 1, z));
        }
        int below = WorldManager.getBlockState(dim, x, y - 1, z);
        return isSupportBlock(below);
    }

    /** 方块变化后检查 6 邻居: 依附方块失去支撑 -> 破碎为掉落物(原版 neighborChanged/canSurvive)。
     *  由 WorldManager.setBlock 在运行时(非世界生成)路径调用。 */
    public static void checkNeighbors(DimensionType dim, int x, int y, int z) {
        if (DEPTH.get() > 0) return;
        DEPTH.set(1);
        try {
            int[][] dirs = {{0, 1, 0}, {0, -1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};
            for (int[] d : dirs) {
                int nx = x + d[0], ny = y + d[1], nz = z + d[2];
                int st = WorldManager.getBlockState(dim, nx, ny, nz);
                if (st == 0) continue;
                String n = BlockStateHelper.getName(st);
                if (!needsSupport(n)) continue;
                if (hasSupportState(dim, nx, ny, nz, st)) continue;
                if (DEBUG) {
                    String half = BlockStateHelper.getProp(st, "half");
                    String belowName = BlockStateHelper.getName(
                        WorldManager.getBlockState(dim, nx, ny - 1, nz));
                    System.out.println("[支撑] 删除 " + n + " at (" + nx + "," + ny + "," + nz
                        + ") half=" + half + " 下方=" + belowName
                        + " | 触发点 (" + x + "," + y + "," + z + ")");
                }
                int dropId = BlockManager.getItemIdByName(n);
                WorldManager.setBlock(dim, nx, ny, nz, 0);
                NetworkHandler.broadcastBlockChange(dim, nx, ny, nz, 0);
                if (dropId > 0) {
                    com.CharunCore.server.world.entity.ItemEntity drop =
                        new com.CharunCore.server.world.entity.ItemEntity(
                            com.CharunCore.server.world.entity.EntityManager.allocateId(),
                            nx + 0.5, ny + 0.3, nz + 0.5, dropId, 1);
                    drop.dim = dim;
                    drop.pickupDelay = 10;
                    com.CharunCore.server.world.entity.EntityManager.addEntity(drop);
                }
                NetworkHandler.broadcastSoundAt(dim, nx + 0.5, ny + 0.5, nz + 0.5,
                        "minecraft:block.stone.break", 0.7f, 1.0f);
            }
        } catch (Exception e) {
            System.err.println("[Support] 邻居支撑检查异常: " + e);
        } finally {
            DEPTH.set(0);
        }
    }
}
