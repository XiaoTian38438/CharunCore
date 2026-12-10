package com.CharunCore.server.worldgen.structure2;

import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.worldgen.WorldGenLevel;
import org.cloudburstmc.nbt.NBTInputStream;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtType;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.List;

public class StructureTemplate {

    private static final String TEMPLATE_DIR = "json/minecraft/structure/";

    public final int sizeX, sizeY, sizeZ;
    private final int[] paletteStateIds;
    private final List<StructureBlockInfo> blocks;
    private volatile List<JigsawBlockInfo> jigsaws;   // 【#168】并发下安全发布
    /** 模板顶层 entities 列表(村民/铁傀儡/牛羊/掠夺者等), 放置时按旋转/镜像变换收集。 */
    private final List<TemplateEntity> entities = new ArrayList<>();

    /** 实体条目: blockPos 为模板相对坐标(整数格), entityName 为 nbt.id 去掉 minecraft: 前缀。
     *  equipment 为 6 槽物品 id [mainhand, offhand, feet, legs, chest, head], 0=空。
     *  Bug38: 旧实现只保留坐标与名字, 盔甲/手持物在此被整体丢弃。 */
    public record TemplateEntity(int bx, int by, int bz, String entityName, int[] equipment) {
        public boolean hasEquipment() {
            if (equipment == null) return false;
            for (int id : equipment) if (id > 0) return true;
            return false;
        }
    }

    public StructureTemplate(int sizeX, int sizeY, int sizeZ,
                              int[] paletteStateIds, List<StructureBlockInfo> blocks) {
        this.sizeX = sizeX; this.sizeY = sizeY; this.sizeZ = sizeZ;
        this.paletteStateIds = paletteStateIds;
        this.blocks = blocks;
    }

    public List<TemplateEntity> getEntities() { return entities; }

    public List<StructureBlockInfo> blocks() { return blocks; }

    /**
     * ★★★【#168】jigsaw 列表**必须安全懒初始化**。
     *
     * <p>区块是多线程并发生成的，而模板是**全局共享缓存**：线程 A 执行到
     * `jigsaws = new ArrayList<>()` 后开始往里 add，线程 B 此时看到非 null，
     * 直接 `for (JigsawBlockInfo j : jigsaws)` ⇒ **ConcurrentModificationException**
     * （实机 `/tp` 到村庄/ trail ruins 附近必崩，整个区块生成失败、
     * 结构一个方块都不落位 —— 这也是"村庄测不了/要塞不完整"的直接原因）。
     *
     * <p>修法：双重检查 + 同步块内构建，最后 `List.copyOf` **一次性安全发布**不可变列表。
     */
    public List<JigsawBlockInfo> getJigsaws() {
        List<JigsawBlockInfo> ready = jigsaws;
        if (ready != null) return ready;
        synchronized (this) {
            if (jigsaws != null) return jigsaws;
            jigsaws = buildJigsaws();
            return jigsaws;
        }
    }

    private List<JigsawBlockInfo> buildJigsaws() {
        List<JigsawBlockInfo> jigsaws = new ArrayList<>();
        for (StructureBlockInfo info : blocks) {
            String blockName = BlockStateHelper.getName(info.blockStateId());
            if (blockName != null && blockName.equals("jigsaw")) {
                NbtMap nbt = info.nbt();
                String pool = nbt != null ? nbt.getString("pool") : null;
                String name = nbt != null ? nbt.getString("name") : null;
                String target = nbt != null ? nbt.getString("target") : null;
                String joint = nbt != null ? nbt.getString("joint") : null;
                boolean rollable = "rollable".equals(joint);
                int placementPriority = nbt != null ? nbt.getInt("placement_priority") : 0;
                int selectionPriority = nbt != null ? nbt.getInt("selection_priority") : 0;
                if (pool != null) pool = stripMinecraft(pool);
                if (name != null) name = stripMinecraft(name);
                if (target != null) target = stripMinecraft(target);
                jigsaws.add(new JigsawBlockInfo(info.x(), info.y(), info.z(), info.blockStateId(),
                    info.nbt(), pool, name, target, rollable, placementPriority, selectionPriority));
            }
        }
        return java.util.List.copyOf(jigsaws);
    }

    private static String stripMinecraft(String s) {
        return s.startsWith("minecraft:") ? s.substring(10) : s;
    }

    public BoundingBox getBoundingBox(int originX, int originY, int originZ, Rotation rotation) {
        int[] rotated = rotatedSize(rotation);
        return new BoundingBox(originX, originY, originZ,
            originX + rotated[0] - 1, originY + rotated[1] - 1, originZ + rotated[2] - 1);
    }

    public int[] rotatedSize(Rotation rotation) {
        if (rotation == Rotation.CLOCKWISE_90 || rotation == Rotation.COUNTERCLOCKWISE_90) {
            return new int[]{sizeZ, sizeY, sizeX};
        }
        return new int[]{sizeX, sizeY, sizeZ};
    }

    public void placeInWorld(WorldGenLevel level, int originX, int originY, int originZ,
                              Rotation rotation, Mirror mirror) {
        placeInWorld(level, originX, originY, originZ, rotation, mirror, false);
    }

    /** skipAir=true 时不覆盖目标处空气（原版 BlockIgnoreProcessor.STRUCTURE_AND_AIR 语义）。 */
    public void placeInWorld(WorldGenLevel level, int originX, int originY, int originZ,
                              Rotation rotation, Mirror mirror, boolean skipAir) {
        placeInWorld(level, originX, originY, originZ, rotation, mirror, skipAir,
            Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE);
    }

    /**
     * 带**区块裁剪**的放置。
     *
     * <p>原版 `StructurePiece.placeInChunk` 只放置落在**当前区块**内的那部分方块
     * （`BoundingBox.intersect`），因此跨区块结构是"每个区块各放自己的一块"，
     * 每块方块恰好被写一次。
     *
     * <p>本引擎原来对每个相交区块都重放**整个** piece，且 `WorldGenLevel.ensureCanWrite`
     * 只允许 3x3 窗口写入（越界静默丢弃），于是：
     * <ul>
     *   <li>同一方块被反复写入（幂等，无害）；</li>
     *   <li>但**纯 jigsaw 连接板**的 jigsaw 分支会无条件 `setBlock(...,0)`，
     *       反复放置会把兄弟 piece 已写好的实心方块清成空气
     *       （pillager_outpost: plate 的 jigsaw 与 cage/tent 实心方块重叠 9 处，
     *       实测 31 个 piece 里 13 个被清空）。</li>
     * </ul>
     *
     * <p>改为按当前区块裁剪后，每块方块只由"拥有它的那个区块"写一次：
     * 既不重复覆盖，也不丢块（原先若靠"每个 piece 只放一次"来去重，
     * 会因为 3x3 窗口限制而丢掉跨窗口的部分）。
     *
     * @param clipMinX/clipMaxX/clipMinZ/clipMaxZ 裁剪范围（绝对坐标，闭区间）。
     *        传 {@code Integer.MIN_VALUE / MAX_VALUE} 表示不裁剪。
     */
    public void placeInWorld(WorldGenLevel level, int originX, int originY, int originZ,
                              Rotation rotation, Mirror mirror, boolean skipAir,
                              int clipMinX, int clipMaxX, int clipMinZ, int clipMaxZ) {
        placeInWorld(level, originX, originY, originZ, rotation, mirror, skipAir,
                clipMinX, clipMaxX, clipMinZ, clipMaxZ, null);
    }

    /**
     * 【#90】带 **`processor_list`** 的放置。
     *
     * <p>★★★ 项目此前完全不应用 `processors` —— `template_pool` 里 element 的
     * `"processors": "minecraft:xxx"` 被忽略。trail ruins 的考古方块
     * （`suspicious_gravel`）正是靠处理器从 `#trail_ruins_replaceable` 替换出来的
     * ⇒ 处理器不生效时**整座遗迹 0 个考古点**。
     *
     * <p>★ 随机源用**方块坐标派生的局部随机**（而非共享世界随机流）：
     * 结构可能被重复放置（区块重生成 / 跨区块裁剪），坐标派生能保证**幂等**
     * —— 同一格每次得到同样结果，不会因为放置次数不同而漂移。
     */
    public void placeInWorld(WorldGenLevel level, int originX, int originY, int originZ,
                              Rotation rotation, Mirror mirror, boolean skipAir,
                              int clipMinX, int clipMaxX, int clipMinZ, int clipMaxZ,
                              ProcessorList procs) {
        ProcessorList.Context procCtx = (procs != null && !procs.isEmpty()) ? procs.newContext() : null;
        for (StructureBlockInfo info : blocks) {
            if (skipAir && info.blockStateId() == 0) continue;
            String blockName = BlockStateHelper.getName(info.blockStateId());
            if (skipAir && blockName != null
                && (blockName.equals("air") || blockName.endsWith(":air"))) continue;

            int[] pos = transformPosition(info.x(), info.y(), info.z(), rotation, mirror);
            int worldX = originX + pos[0];
            int worldY = originY + pos[1];
            int worldZ = originZ + pos[2];

            // 【区块裁剪】只写落在当前区块范围内的方块（原版 StructurePiece.placeInChunk 语义）
            if (worldX < clipMinX || worldX > clipMaxX
                || worldZ < clipMinZ || worldZ > clipMaxZ) continue;

            // 【原版语义】structure_block 数据标记方块不放置, 记录到 level 延迟处理
            // (Chest→下方箱子战利品 / Sentry→潜影贝 / Elytra→鞘翅展示框, 由
            //  StructureMarkerProcessor 在生成完成后统一处理)。
            if (blockName != null && blockName.equals("structure_block")) {
                if (info.nbt() != null && info.nbt().containsKey("metadata")
                    && !info.nbt().getString("metadata").isEmpty()) {
                    level.addDataMarker(worldX, worldY, worldZ,
                        info.nbt().getString("metadata"), rotation, mirror);
                }
                continue;
            }
            // 【Bug21/Bug49 定稿】jigsaw 位严格对齐原版 JigsawReplacementProcessor
            // (反编译 fix.class, 由 SinglePoolElement.a(...) 在 keepJigsaws=false 时挂载):
            //   1) 读自身 NBT final_state(缺省 minecraft:air);
            //   2) final_state == structure_void -> 返回 null = **跳过该格, 原地形/邻居方块原样保留**;
            //      这是原版"结构门口/通道不堵、又不误伤邻居"的关键语义 —— 实测 1202 个模板里
            //      3759 个 jigsaw 中有 1158 个(31%)是 structure_void。
            //   3) 否则把 jigsaw 位替换成 final_state(默认 air)。
            // 旧实现无条件 setBlock(...,0): 把本该"跳过"的 31% 写成了空气,
            // 还抹掉了兄弟 piece(相切 piece)已放好的支撑方块 -> 其上火把/雪片/栅栏浮空(#21)。
            if (blockName != null && blockName.equals("jigsaw")) {
                String finalState = info.nbt() != null ? info.nbt().getString("final_state") : "";
                if (finalState == null || finalState.isEmpty()) finalState = "minecraft:air";
                if (finalState.equals("minecraft:structure_void")
                    || finalState.equals("structure_void")) {
                    continue;   // ★ 原版返回 null: 该格不写任何东西
                }
                int fsId = parseStateString(finalState);
                if (fsId == 0) {
                    if (!finalState.equals("minecraft:air") && !finalState.equals("air")) continue;
                    level.setBlock(worldX, worldY, worldZ, 0);
                } else {
                    level.setBlock(worldX, worldY, worldZ,
                        BlockTransform.transform(fsId, rotation, mirror));
                }
                continue;
            }
            if (blockName != null && blockName.equals("structure_void")) continue;

            int stateId = BlockTransform.transform(info.blockStateId(), rotation, mirror);
            if (stateId == 0 && blockName != null && !blockName.equals("air")) continue;
            if (worldY < -64 || worldY > 319) continue;
            // MARK_PROC
            // 【G4】processor_list：`protected_blocks` 与 location_predicate 必须检查**目标世界已有方块**
            if (procs != null && !procs.isEmpty()) {
                int existingState = level.getBlock(worldX, worldY, worldZ);
                String existingName = existingState == 0 ? "air" : BlockStateHelper.getName(existingState);
                if (procs.isWorldBlockProtected(existingName)) continue;
                String tn = BlockStateHelper.getName(stateId);
                long h = worldX * 3129871L ^ worldZ * 116129781L ^ worldY * 31L;
                h = h * h * 42317861L + h * 11L;
                com.CharunCore.server.world.gen.RandomSource prng =
                        new com.CharunCore.server.world.gen.WorldgenRandom(
                                new com.CharunCore.server.world.gen.XoroshiroRandomSource(h));
                int replaced = procs.apply(tn, stateId, existingName, prng, procCtx);
                if (replaced == ProcessorList.DROP) continue;
                stateId = replaced;
            }
            level.setBlock(worldX, worldY, worldZ, stateId);
            String placedName = BlockStateHelper.getName(stateId);
            if (procCtx != null && procCtx.pendingLootTable != null && placedName != null) {
                org.cloudburstmc.nbt.NbtMap beNbt = org.cloudburstmc.nbt.NbtMap.builder()
                    .putString("id", "minecraft:brushable_block")
                    .putInt("x", worldX).putInt("y", worldY).putInt("z", worldZ)
                    .putString("LootTable", procCtx.pendingLootTable)
                    .putLong("LootTableSeed", (worldX * 341873128712L) ^ (worldZ * 132897987541L) ^ worldY)
                    .build();
                level.setBlockEntity(worldX, worldY, worldZ, beNbt);
            } else if (info.nbt() != null && !info.nbt().isEmpty() && isBlockEntityBlock(blockName)) {
                org.cloudburstmc.nbt.NbtMapBuilder beBuilder = org.cloudburstmc.nbt.NbtMap.builder();
                beBuilder.putString("id", "minecraft:" + blockName);
                beBuilder.putInt("x", worldX);
                beBuilder.putInt("y", worldY);
                beBuilder.putInt("z", worldZ);
                for (String key : info.nbt().keySet()) {
                    if (key.equals("id") || key.equals("x") || key.equals("y") || key.equals("z")) continue;
                    Object val = info.nbt().get(key);
                    if (val instanceof String || val instanceof Integer || val instanceof Long
                        || val instanceof Byte || val instanceof Short || val instanceof Float
                        || val instanceof Double || val instanceof org.cloudburstmc.nbt.NbtMap
                        || val instanceof org.cloudburstmc.nbt.NbtList
                        || val instanceof int[] || val instanceof long[] || val instanceof byte[]) {
                        beBuilder.put(key, val);
                    }
                }
                level.setBlockEntity(worldX, worldY, worldZ, beBuilder.build());
            }
        }

        // 结构自带生物: 模板 entities 列表随 piece 一起变换收集(村民/铁傀儡/动物/掠夺者等),
        // 由 WorldGenLevel 汇总、区块生成完成后统一 flush 到 EntityManager。
        // 同样按区块裁剪, 否则跨区块结构会重复刷出同一只生物。
        for (TemplateEntity te : entities) {
            int[] p = transformPosition(te.bx(), te.by(), te.bz(), rotation, mirror);
            int wx = originX + p[0];
            int wz = originZ + p[2];
            if (wx < clipMinX || wx > clipMaxX || wz < clipMinZ || wz > clipMaxZ) continue;
            level.addPendingEntity(wx + 0.5, originY + p[1], wz + 0.5, te.entityName(),
                    te.equipment());
        }
    }

    /** 收集到的数据标记方块（structure_block, 含 metadata）。 */
    public record DataMarker(int x, int y, int z, String metadata,
                             Rotation rotation, Mirror mirror) {}

    // 方块实体名称白名单（1.21）。无法访问方块注册表时作为回退判断。
    // 用后缀 + 精确名双重覆盖，补齐旧名单遗漏的 BE（smoker/blast_furnace/sculk_catalyst/
    // sculk_sensor/trial_spawner/vault/crafter/decorated_pot/smithing_table 等）。
    private static final java.util.Set<String> BLOCK_ENTITY_NAMES = java.util.Set.of(
        "spawner", "mob_spawner", "sign", "hanging_sign", "lectern", "brewing_stand",
        "furnace", "blast_furnace", "smoker", "dispenser", "dropper", "hopper", "beacon",
        "bed", "bell", "campfire", "soul_campfire", "command_block", "chain_command_block",
        "repeating_command_block", "enchanting_table", "end_portal", "end_gateway", "jigsaw",
        "jukebox", "skull", "structure_block", "conduit", "chiseled_bookshelf",
        "trial_spawner", "vault", "sculk_catalyst", "sculk_sensor", "calibrated_sculk_sensor",
        "smithing_table", "crafter", "decorated_pot", "daylight_detector", "note_block",
        "piston", "sticky_piston");

    private static boolean isBlockEntityBlock(String name) {
        if (name == null) return false;
        // 颜色/变体后缀：*_chest(含 ender_chest/trapped_chest)、*_barrel、*_shulker_box、
        // *_banner(含 wall_banner)、*_bed(含各色床)、*_campfire(含 soul_campfire)
        if (name.endsWith("chest") || name.endsWith("barrel") || name.endsWith("shulker_box")
            || name.endsWith("banner") || name.endsWith("bed") || name.endsWith("campfire")) {
            return true;
        }
        return BLOCK_ENTITY_NAMES.contains(name);
    }

    public int[] transformPosition(int x, int y, int z, Rotation rotation, Mirror mirror) {
        int mx = x, mz = z;
        if (!Boolean.getBoolean("charun.legacyBlockTransform")) {
            // Vanilla StructureTemplate.transform (fjq.a):
            //   LEFT_RIGHT 翻转 Z (north<->south), FRONT_BACK 翻转 X (east<->west)
            if (mirror == Mirror.LEFT_RIGHT) {
                mz = sizeZ - 1 - z;
            } else if (mirror == Mirror.FRONT_BACK) {
                mx = sizeX - 1 - x;
            }
        } else {
            if (mirror == Mirror.LEFT_RIGHT) {
                mx = sizeX - 1 - x;
            } else if (mirror == Mirror.FRONT_BACK) {
                mz = sizeZ - 1 - z;
            }
        }
        switch (rotation) {
            case CLOCKWISE_90:
                return new int[]{sizeZ - 1 - mz, y, mx};
            case CLOCKWISE_180:
                return new int[]{sizeX - 1 - mx, y, sizeZ - 1 - mz};
            case COUNTERCLOCKWISE_90:
                return new int[]{mz, y, sizeX - 1 - mx};
            default:
                return new int[]{mx, y, mz};
        }
    }

    /**
     * 从原版 `palettes`（LIST&lt;LIST&lt;COMPOUND&gt;&gt;）里取第一个调色板。
     *
     * <p>cloudburstmc 的 NBT 库把嵌套 LIST 读成 {@code NbtList<NbtList<NbtMap>>}，
     * 而 {@code NbtMap.getList(key, type)} 只接受一层类型 —— 因此这里直接取原始值再转型。
     *
     * @return 第一个调色板的条目列表；结构不合预期时返回 null
     */
    @SuppressWarnings("unchecked")
    private static List<NbtMap> firstPaletteFromMulti(NbtMap template) {
        Object raw = template.get("palettes");
        if (!(raw instanceof org.cloudburstmc.nbt.NbtList<?>)) return null;
        org.cloudburstmc.nbt.NbtList<?> outer = (org.cloudburstmc.nbt.NbtList<?>) raw;
        if (outer.size() == 0) return null;
        Object first = outer.get(0);
        if (first instanceof org.cloudburstmc.nbt.NbtList<?>) {
            org.cloudburstmc.nbt.NbtList<?> inner = (org.cloudburstmc.nbt.NbtList<?>) first;
            List<NbtMap> out = new ArrayList<>();
            for (Object o : inner) {
                if (o instanceof NbtMap) out.add((NbtMap) o);
            }
            return out;
        }
        if (first instanceof NbtMap) {
            List<NbtMap> out = new ArrayList<>();
            out.add((NbtMap) first);
            return out;
        }
        return null;
    }

    public static StructureTemplate load(String path) {
        // 【修复 #33】单一权威目录：json/minecraft/structure/。
        // 曾经的二次回退指向 "mapping/remapped_server_1.21.11.jar.src/data/minecraft/structure/"
        // —— 该目录在本仓库里只有 net/ 反编译源，**没有 data/**，回退永远落空（纯死代码）。
        // 保留一个"环境变量覆盖"入口，便于把模板放到自定义目录时不必改代码。
        String dir = System.getProperty("charun.structure.dir", TEMPLATE_DIR);
        String fullPath = dir + path + ".nbt";
        File file = new File(fullPath);
        if (!file.exists()) return null;

        NbtMap template;
        try (FileInputStream fis = new FileInputStream(file);
             java.util.zip.GZIPInputStream gz = new java.util.zip.GZIPInputStream(fis);
             NBTInputStream nbtIn = new NBTInputStream(new DataInputStream(gz))) {
            template = (NbtMap) nbtIn.readTag();
        } catch (Exception e) {
            return null;
        }

        List<Integer> sizeList = template.getList("size", NbtType.INT);
        if (sizeList == null || sizeList.size() < 3) return null;
        int sizeX = sizeList.get(0), sizeY = sizeList.get(1), sizeZ = sizeList.get(2);

        // 【修复 #33】支持原版两种模板调色板格式：
        //   - `palette`  : 单个调色板（LIST<COMPOUND>）
        //   - `palettes` : **多调色板列表**（LIST<LIST<COMPOUND>>），原版 StructureTemplate 用
        //                  "结构完整性 / 退化变体" 按权重随机挑一个调色板。
        // 实测本仓库 1202 个模板里有 **20 个只用 `palettes`**（全部是 shipwreck/*），
        // 旧加载器只读 `palette` → 这些模板恒返回 null → **所有沉船（含自然生成）都不落位**。
        // 这里用第一个调色板（原版默认权重下第 0 个通常是"完整"变体），保证模板可用。
        List<NbtMap> paletteList = template.getList("palette", NbtType.COMPOUND);
        if (paletteList == null || paletteList.isEmpty()) {
            // 退化到多调色板格式
            paletteList = firstPaletteFromMulti(template);
        }
        if (paletteList == null || paletteList.isEmpty()) return null;

        int[] stateIds = new int[paletteList.size()];
        for (int i = 0; i < paletteList.size(); i++) {
            NbtMap pEntry = paletteList.get(i);
            String blockName = pEntry.getString("Name");
            if (blockName == null) { stateIds[i] = 0; continue; }
            blockName = blockName.replace("minecraft:", "");
            NbtMap props = pEntry.getCompound("Properties");
            if (props != null && !props.isEmpty()) {
                stateIds[i] = resolveWithProps(blockName, props);
            } else {
                stateIds[i] = BlockStateHelper.getDefault(blockName);
            }
        }

        List<NbtMap> blocksList = template.getList("blocks", NbtType.COMPOUND);
        if (blocksList == null) return new StructureTemplate(sizeX, sizeY, sizeZ, stateIds, new ArrayList<>());

        List<StructureBlockInfo> blocks = new ArrayList<>();
        for (NbtMap blockEntry : blocksList) {
            List<Integer> pos = blockEntry.getList("pos", NbtType.INT);
            if (pos == null || pos.size() < 3) continue;
            int stateIdx = blockEntry.getInt("state");
            NbtMap nbt = blockEntry.getCompound("nbt");
            int stateId = stateIdx < stateIds.length ? stateIds[stateIdx] : 0;
            blocks.add(new StructureBlockInfo(pos.get(0), pos.get(1), pos.get(2), stateId, nbt));
        }

        blocks.sort((a, b) -> {
            int c = Integer.compare(a.y(), b.y());
            if (c != 0) return c;
            c = Integer.compare(a.x(), b.x());
            return c != 0 ? c : Integer.compare(a.z(), b.z());
        });

        StructureTemplate tpl = new StructureTemplate(sizeX, sizeY, sizeZ, stateIds, blocks);

        List<NbtMap> entityList = template.getList("entities", NbtType.COMPOUND);
        if (entityList != null) {
            for (NbtMap entry : entityList) {
                NbtMap entNbt = entry.getCompound("nbt");
                String id = entNbt != null ? entNbt.getString("id") : null;
                List<Integer> bp = entry.getList("blockPos", NbtType.INT);
                if (id == null || id.isEmpty() || bp == null || bp.size() < 3) continue;
                String name = id.startsWith("minecraft:") ? id.substring(10) : id;
                tpl.entities.add(new TemplateEntity(bp.get(0), bp.get(1), bp.get(2), name,
                        readEquipment(entNbt)));
            }
        }
        return tpl;
    }

    /**
     * Bug38: 读取模板实体的装备(HandItems + ArmorItems)。
     *
     * <p>已用 1202 个原版结构模板实测确认键名(而非凭记忆):
     * <ul>
     *   <li>{@code HandItems} —— 2 槽 [mainhand, offhand]，出现 63 次；</li>
     *   <li>{@code ArmorItems} —— 4 槽 [feet, legs, chest, head]，出现 63 次；</li>
     *   <li>{@code Equipment} —— <b>0 次</b>，不是原版键名(旧文档写错)。</li>
     * </ul>
     * 槽位序号已对照反编译的原版 {@code EquipmentSlot}(混淆名 {@code cgv}):
     * {@code a=mainhand,b=offhand,c=feet,d=legs,e=chest,f=head},
     * 与 ArmorItems 的索引顺序一致(index 3 = iron_helmet, 实测吻合)。
     *
     * <p>盔甲在原版 NBT 里是空槽占位 {@code {id:"minecraft:empty"}}, 必须过滤,
     * 否则空槽会被当成物品下发。
     *
     * @return 长度 6 的数组 [mainhand, offhand, feet, legs, chest, head]，空槽为 0
     */
    private static int[] readEquipment(NbtMap entNbt) {
        int[] eq = new int[6];
        if (entNbt == null) return eq;
        // HandItems: [0]=mainhand -> 槽0, [1]=offhand -> 槽1
        List<NbtMap> hand = entNbt.getList("HandItems", NbtType.COMPOUND);
        if (hand != null) {
            if (hand.size() > 0) eq[0] = itemIdOf(hand.get(0));
            if (hand.size() > 1) eq[1] = itemIdOf(hand.get(1));
        }
        // ArmorItems: [0]=feet [1]=legs [2]=chest [3]=head -> 槽2..5
        List<NbtMap> armor = entNbt.getList("ArmorItems", NbtType.COMPOUND);
        if (armor != null) {
            for (int i = 0; i < 4 && i < armor.size(); i++) {
                eq[2 + i] = itemIdOf(armor.get(i));
            }
        }
        return eq;
    }

    /** 模板物品 NBT -> 物品 id；空槽/未知物品返回 0。 */
    private static int itemIdOf(NbtMap item) {
        if (item == null || item.isEmpty()) return 0;
        String in = item.getString("id");
        if (in == null || in.isEmpty() || "minecraft:empty".equals(in)
                || "empty".equals(in)) return 0;
        if (in.startsWith("minecraft:")) in = in.substring(10);
        int iid = com.CharunCore.server.utils.BlockManager.getItemIdByName(in);
        return Math.max(0, iid);
    }

    private static int resolveWithProps(String name, NbtMap props) {
        int base = BlockStateHelper.getDefault(name);
        if (base == 0) return 0;
        java.util.Map<String, String> propMap = new java.util.HashMap<>();
        for (String key : props.keySet()) {
            propMap.put(key, props.getString(key));
        }
        return BlockStateHelper.getState(name, propMap);
    }

    /**
     * 解析原版方块状态字符串（如 {@code minecraft:cobblestone_stairs[facing=east,half=bottom]}）
     * → stateId。未知方块返回 0。
     *
     * <p>用于 jigsaw 的 {@code final_state} NBT（原版 JigsawReplacementProcessor 用
     * {@code BlockStateParser} 解析该字符串）。属性集合**不必**完整 —— 缺失属性回落该方块默认值。
     */
    static int parseStateString(String s) {
        if (s == null || s.isEmpty()) return 0;
        String name = s.trim();
        java.util.Map<String, String> props = new java.util.HashMap<>();
        int lb = name.indexOf('[');
        if (lb >= 0) {
            int rb = name.lastIndexOf(']');
            String inner = rb > lb ? name.substring(lb + 1, rb) : name.substring(lb + 1);
            name = name.substring(0, lb).trim();
            for (String pair : inner.split(",")) {
                int eq = pair.indexOf('=');
                if (eq <= 0) continue;
                String k = pair.substring(0, eq).trim();
                String v = pair.substring(eq + 1).trim();
                if (!k.isEmpty()) props.put(k, v);
            }
        }
        if (name.startsWith("minecraft:")) name = name.substring(10);
        if (name.isEmpty()) return 0;
        if (props.isEmpty()) return BlockStateHelper.getDefault(name);
        return BlockStateHelper.getState(name, props);
    }
}
