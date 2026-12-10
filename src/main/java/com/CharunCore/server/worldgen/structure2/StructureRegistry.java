package com.CharunCore.server.worldgen.structure2;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

public class StructureRegistry {

    public static final class SpawnEntry {
        public final String type;
        public final int weight;
        public final int minCount;
        public final int maxCount;

        public SpawnEntry(String type, int weight, int minCount, int maxCount) {
            this.type = type;
            this.weight = Math.max(1, weight);
            this.minCount = Math.max(1, minCount);
            this.maxCount = Math.max(this.minCount, maxCount);
        }
    }

    public static final class SpawnOverride {
        public final boolean pieceBoundingBox;
        public final java.util.List<SpawnEntry> spawns;

        public SpawnOverride(boolean pieceBoundingBox, java.util.List<SpawnEntry> spawns) {
            this.pieceBoundingBox = pieceBoundingBox;
            this.spawns = spawns == null ? java.util.List.of() : java.util.List.copyOf(spawns);
        }
    }

    public static class ConfiguredStructure {
        public final String id;
        public final String type;
        public final String startPool;
        public final int size;
        public final String step;
        public final String biomesTag;
        public final String terrainAdaptation;
        public final String startHeightType;
        public final int startHeightMin;
        public final int startHeightMax;
        public final boolean projectStartToHeightmap;
        public final String projectStartToHeightmapType;
        public final String liquidSettings;
        public final int paddingBottom;
        public final int paddingTop;
        /** 拼图结构最大展开半径(原版 max_distance_from_center); 默认 80, 试炼密室需 116。 */
        public final int maxDistance;
        /** Bug15: pool_aliases(每个 start 决议一次), 试炼密室刷怪内容池等依赖。 */
        public final java.util.List<PoolAliases.Alias> poolAliases;
        /** G1: 原版 spawn_overrides (monster/creature/...)。 */
        public final Map<String, SpawnOverride> spawnOverrides;
        public final boolean useExpansionHack;

        public ConfiguredStructure(String id, String type, String startPool, int size,
                                    String step, String biomesTag, String terrainAdaptation,
                                    String startHeightType, int startHeightMin, int startHeightMax,
                                    boolean projectStartToHeightmap, int maxDistance) {
            this(id, type, startPool, size, step, biomesTag, terrainAdaptation,
                    startHeightType, startHeightMin, startHeightMax,
                    projectStartToHeightmap, maxDistance, java.util.List.of());
        }

        public ConfiguredStructure(String id, String type, String startPool, int size,
                                    String step, String biomesTag, String terrainAdaptation,
                                    String startHeightType, int startHeightMin, int startHeightMax,
                                    boolean projectStartToHeightmap, int maxDistance,
                                    java.util.List<PoolAliases.Alias> poolAliases) {
            this(id, type, startPool, size, step, biomesTag, terrainAdaptation,
                    startHeightType, startHeightMin, startHeightMax,
                    projectStartToHeightmap, null, "apply_waterlogging", 0, 0,
                    maxDistance, poolAliases, Map.of(), false);
        }

        public ConfiguredStructure(String id, String type, String startPool, int size,
                                    String step, String biomesTag, String terrainAdaptation,
                                    String startHeightType, int startHeightMin, int startHeightMax,
                                    boolean projectStartToHeightmap,
                                    String projectStartToHeightmapType,
                                    String liquidSettings, int paddingBottom, int paddingTop,
                                    int maxDistance,
                                    java.util.List<PoolAliases.Alias> poolAliases,
                                    Map<String, SpawnOverride> spawnOverrides) {
            this(id, type, startPool, size, step, biomesTag, terrainAdaptation,
                    startHeightType, startHeightMin, startHeightMax,
                    projectStartToHeightmap, projectStartToHeightmapType, liquidSettings,
                    paddingBottom, paddingTop, maxDistance, poolAliases, spawnOverrides, false);
        }

        public ConfiguredStructure(String id, String type, String startPool, int size,
                                    String step, String biomesTag, String terrainAdaptation,
                                    String startHeightType, int startHeightMin, int startHeightMax,
                                    boolean projectStartToHeightmap,
                                    String projectStartToHeightmapType,
                                    String liquidSettings, int paddingBottom, int paddingTop,
                                    int maxDistance,
                                    java.util.List<PoolAliases.Alias> poolAliases,
                                    Map<String, SpawnOverride> spawnOverrides,
                                    boolean useExpansionHack) {
            this.id = id;
            this.type = type;
            this.startPool = startPool;
            this.size = size;
            this.step = step;
            this.biomesTag = biomesTag;
            this.terrainAdaptation = terrainAdaptation;
            this.startHeightType = startHeightType;
            this.startHeightMin = startHeightMin;
            this.startHeightMax = startHeightMax;
            this.projectStartToHeightmap = projectStartToHeightmap;
            this.projectStartToHeightmapType = projectStartToHeightmapType;
            this.liquidSettings = liquidSettings;
            this.paddingBottom = paddingBottom;
            this.paddingTop = paddingTop;
            this.maxDistance = maxDistance;
            this.poolAliases = poolAliases;
            this.spawnOverrides = spawnOverrides == null ? Map.of() : java.util.Collections.unmodifiableMap(spawnOverrides);
            this.useExpansionHack = useExpansionHack;
        }

        public boolean isJigsaw() {
            return "jigsaw".equals(type);
        }
    }

    private static final String STRUCTURE_DIR = "json/minecraft/worldgen/structure/";
    private static final Map<String, ConfiguredStructure> registry = new HashMap<>();

    public static ConfiguredStructure get(String id) {
        if (id == null) return null;
        id = id.startsWith("minecraft:") ? id.substring(10) : id;
        if (registry.containsKey(id)) return registry.get(id);
        ConfiguredStructure loaded = load(id);
        registry.put(id, loaded);
        return loaded;
    }

    public static Map<String, ConfiguredStructure> loadAll() {
        File dir = new File(STRUCTURE_DIR);
        if (!dir.exists() || !dir.isDirectory()) return registry;
        File[] files = dir.listFiles((d, name) -> name.endsWith(".json"));
        if (files == null) return registry;
        for (File f : files) {
            String id = f.getName().replace(".json", "");
            get(id);
        }
        return registry;
    }

    private static int parseHeightAnchor(JsonObject anchor, int minY) {
        if (anchor == null) return 0;
        if (anchor.has("absolute")) return anchor.get("absolute").getAsInt();
        if (anchor.has("above_bottom")) return minY + anchor.get("above_bottom").getAsInt();
        if (anchor.has("below_top")) return 320 - 1 - anchor.get("below_top").getAsInt();
        return 0;
    }

    private static ConfiguredStructure load(String id) {
        String path = STRUCTURE_DIR + id + ".json";
        File file = new File(path);
        if (!file.exists()) return null;
        try (FileInputStream fis = new FileInputStream(file);
             InputStreamReader reader = new InputStreamReader(fis, StandardCharsets.UTF_8)) {
            JsonObject json = JsonParser.parseReader(reader).getAsJsonObject();
            String type = json.has("type") ? json.get("type").getAsString() : "";
            type = type.startsWith("minecraft:") ? type.substring(10) : type;
            String startPool = json.has("start_pool") ? json.get("start_pool").getAsString() : null;
            if (startPool != null) startPool = startPool.startsWith("minecraft:") ? startPool.substring(10) : startPool;
            int size = json.has("size") ? json.get("size").getAsInt() : 6;
            String step = json.has("step") ? json.get("step").getAsString() : "surface_structures";
            String biomes = json.has("biomes") ? json.get("biomes").getAsString() : "";
            if (biomes.startsWith("#minecraft:has_structure/")) {
                biomes = biomes.substring("#minecraft:has_structure/".length());
            }
            String terrainAdaptation = json.has("terrain_adaptation")
                ? json.get("terrain_adaptation").getAsString().replace("minecraft:", "") : "none";

            String startHeightType = "absolute";
            int startHeightMin = 0;
            int startHeightMax = 0;
            if (json.has("start_height")) {
                JsonObject sh = json.getAsJsonObject("start_height");
                String sht = sh.has("type") ? sh.get("type").getAsString() : "absolute";
                sht = sht.startsWith("minecraft:") ? sht.substring(10) : sht;
                startHeightType = sht;
                int minY = -64;
                if (sht.equals("uniform")) {
                    startHeightMin = parseHeightAnchor(sh.getAsJsonObject("min_inclusive"), minY);
                    startHeightMax = parseHeightAnchor(sh.getAsJsonObject("max_inclusive"), minY);
                } else {
                    startHeightMin = parseHeightAnchor(sh, minY);
                    startHeightMax = startHeightMin;
                }
            }

            boolean projectStartToHeightmap = json.has("project_start_to_heightmap");
            String projectHeightmapType = projectStartToHeightmap
                ? json.get("project_start_to_heightmap").getAsString() : null;
            String liquidSettings = json.has("liquid_settings")
                ? json.get("liquid_settings").getAsString().replace("minecraft:", "") : "apply_waterlogging";
            int paddingBottom = 0, paddingTop = 0;
            if (json.has("dimension_padding")) {
                JsonElement dp = json.get("dimension_padding");
                if (dp.isJsonPrimitive()) {
                    paddingBottom = paddingTop = dp.getAsInt();
                } else if (dp.isJsonObject()) {
                    JsonObject dpo = dp.getAsJsonObject();
                    paddingBottom = dpo.has("bottom") ? dpo.get("bottom").getAsInt() : 0;
                    paddingTop = dpo.has("top") ? dpo.get("top").getAsInt() : 0;
                }
            }

            // 原版 max_distance_from_center: 试炼密室=116, 其余默认 80
            int maxDistance = json.has("max_distance_from_center")
                ? json.get("max_distance_from_center").getAsInt() : 80;

            Map<String, SpawnOverride> spawnOverrides = new HashMap<>();
            if (json.has("spawn_overrides") && json.get("spawn_overrides").isJsonObject()) {
                JsonObject soObj = json.getAsJsonObject("spawn_overrides");
                for (Map.Entry<String, JsonElement> en : soObj.entrySet()) {
                    if (!en.getValue().isJsonObject()) continue;
                    JsonObject catObj = en.getValue().getAsJsonObject();
                    String bbType = catObj.has("bounding_box") ? catObj.get("bounding_box").getAsString() : "full";
                    boolean pieceBox = "piece".equalsIgnoreCase(bbType);
                    java.util.List<SpawnEntry> list = new java.util.ArrayList<>();
                    if (catObj.has("spawns") && catObj.get("spawns").isJsonArray()) {
                        for (JsonElement spEl : catObj.getAsJsonArray("spawns")) {
                            if (!spEl.isJsonObject()) continue;
                            JsonObject spObj = spEl.getAsJsonObject();
                            String et = spObj.has("type") ? spObj.get("type").getAsString().replace("minecraft:", "") : "";
                            int w = spObj.has("weight") ? spObj.get("weight").getAsInt() : 1;
                            int mn = spObj.has("minCount") ? spObj.get("minCount").getAsInt() : 1;
                            int mx = spObj.has("maxCount") ? spObj.get("maxCount").getAsInt() : mn;
                            if (!et.isEmpty()) list.add(new SpawnEntry(et, w, mn, mx));
                        }
                    }
                    spawnOverrides.put(en.getKey().toLowerCase(), new SpawnOverride(pieceBox, list));
                }
            }

            boolean useExpansionHack = json.has("use_expansion_hack") && json.get("use_expansion_hack").getAsBoolean();
            return new ConfiguredStructure(id, type, startPool, size, step, biomes,
                terrainAdaptation, startHeightType, startHeightMin, startHeightMax,
                projectStartToHeightmap, projectHeightmapType, liquidSettings,
                paddingBottom, paddingTop, maxDistance,
                PoolAliases.parse(json.has("pool_aliases") && json.get("pool_aliases").isJsonArray()
                    ? json.getAsJsonArray("pool_aliases") : null),
                spawnOverrides, useExpansionHack);
        } catch (Exception e) {
            System.err.println("[structure2] Failed to load structure " + id + ": " + e.getMessage());
            return null;
        }
    }
}
