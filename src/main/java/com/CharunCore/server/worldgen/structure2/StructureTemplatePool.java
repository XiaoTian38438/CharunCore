package com.CharunCore.server.worldgen.structure2;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.CharunCore.server.world.gen.RandomSource;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class StructureTemplatePool {

    public static final StructureTemplatePool EMPTY = new StructureTemplatePool(
        Collections.emptyList(), "empty", StructurePoolElement.EMPTY_SINGLETON);

    private final List<StructurePoolElement> templates;
    private final String fallbackPoolId;
    private final StructurePoolElement fallbackElement;

    public StructureTemplatePool(List<StructurePoolElement> templates, String fallbackPoolId,
                                   StructurePoolElement fallbackElement) {
        this.templates = templates;
        this.fallbackPoolId = fallbackPoolId;
        this.fallbackElement = fallbackElement;
    }

    public int size() { return templates.size(); }

    private int cachedMaxHeight = -1;

    /** 原版 StructureTemplatePool.getMaxSize(manager)：池内非空元素的最大 Y 跨度。 */
    public int getMaxSize(StructureTemplateManager manager) {
        if (cachedMaxHeight >= 0) return cachedMaxHeight;
        int max = 0;
        for (StructurePoolElement el : templates) {
            if (el == StructurePoolElement.EMPTY_SINGLETON) continue;
            BoundingBox bb = el.getBoundingBox(manager, 0, 0, 0, Rotation.NONE);
            if (bb != null && bb.getSpanY() > max) max = bb.getSpanY();
        }
        cachedMaxHeight = max;
        return max;
    }

    public List<StructurePoolElement> getTemplates() { return templates; }

    public String getFallbackPoolId() { return fallbackPoolId; }

    public StructurePoolElement getRandomTemplate(RandomSource random) {
        if (templates.isEmpty()) return null;
        return templates.get(random.nextInt(templates.size()));
    }

    public List<StructurePoolElement> getShuffledTemplates(RandomSource random) {
        List<StructurePoolElement> shuffled = new ArrayList<>(templates);
        Collections.shuffle(shuffled, new java.util.Random(random.nextLong()));
        return shuffled;
    }

    private static final String POOL_DIR = "json/minecraft/worldgen/template_pool/";
    private static final Map<String, StructureTemplatePool> cache = new HashMap<>();
    private static StructureTemplateManager templateManager;

    public static void setTemplateManager(StructureTemplateManager mgr) {
        templateManager = mgr;
    }

    public static StructureTemplatePool get(String poolId) {
        if (poolId == null) return EMPTY;
        poolId = stripMinecraft(poolId);
        if (cache.containsKey(poolId)) return cache.get(poolId);
        StructureTemplatePool loaded = load(poolId);
        cache.put(poolId, loaded);
        return loaded;
    }

    private static String stripMinecraft(String s) {
        return s.startsWith("minecraft:") ? s.substring(10) : s;
    }

    private static StructureTemplatePool load(String poolId) {
        String path = POOL_DIR + poolId + ".json";
        File file = new File(path);
        if (!file.exists()) {
            System.err.println("[structure2] Pool not found: " + path);
            return EMPTY;
        }
        try (FileInputStream fis = new FileInputStream(file);
             InputStreamReader reader = new InputStreamReader(fis, StandardCharsets.UTF_8)) {
            JsonObject json = JsonParser.parseReader(reader).getAsJsonObject();
            JsonArray elements = json.getAsJsonArray("elements");
            String fallback = json.has("fallback") ? json.get("fallback").getAsString() : "minecraft:empty";
            fallback = stripMinecraft(fallback);

            List<StructurePoolElement> templates = new ArrayList<>();
            for (JsonElement entryElem : elements) {
                JsonObject entry = entryElem.getAsJsonObject();
                int weight = entry.get("weight").getAsInt();
                JsonObject elem = entry.getAsJsonObject("element");
                StructurePoolElement element = parseElement(elem);

                for (int w = 0; w < weight; w++) {
                    templates.add(element);
                }
            }
            return new StructureTemplatePool(templates, fallback, StructurePoolElement.EMPTY_SINGLETON);
        } catch (Exception e) {
            System.err.println("[structure2] Failed to load pool " + poolId + ": " + e.getMessage());
            return EMPTY;
        }
    }

    private static final boolean LEGACY_POOL_ELEMENTS =
            Boolean.getBoolean("charun.legacyPoolElements");

    private static StructurePoolElement parseElement(JsonObject elem) {
        if (elem == null || !elem.has("element_type")) return StructurePoolElement.EMPTY_SINGLETON;
        String type = stripMinecraft(elem.get("element_type").getAsString());
        String projectionStr = elem.has("projection") ? elem.get("projection").getAsString() : "rigid";
        Projection projection = Projection.fromString(projectionStr);
        return switch (type) {
            case "empty_pool_element" -> StructurePoolElement.EMPTY_SINGLETON;
            case "single_pool_element", "legacy_single_pool_element" -> {
                String location = stripMinecraft(elem.get("location").getAsString());
                boolean isLegacy = type.equals("legacy_single_pool_element");
                JsonElement procEl = elem.get("processors");
                if (procEl != null && !procEl.isJsonNull()) {
                    if (procEl.isJsonPrimitive()) {
                        yield new SinglePoolElement(location, projection, procEl.getAsString(), isLegacy);
                    }
                    if (!LEGACY_POOL_ELEMENTS) {
                        yield new SinglePoolElement(location, projection, ProcessorList.fromJson(procEl), isLegacy);
                    }
                }
                yield new SinglePoolElement(location, projection, (String) null, isLegacy);
            }
            case "feature_pool_element" -> {
                if (LEGACY_POOL_ELEMENTS || !elem.has("feature")) yield StructurePoolElement.EMPTY_SINGLETON;
                String featureId = stripMinecraft(elem.get("feature").getAsString());
                yield new FeaturePoolElement(featureId, projection);
            }
            case "list_pool_element" -> {
                if (LEGACY_POOL_ELEMENTS || !elem.has("elements") || !elem.get("elements").isJsonArray()) {
                    yield StructurePoolElement.EMPTY_SINGLETON;
                }
                List<StructurePoolElement> children = new ArrayList<>();
                for (JsonElement ce : elem.getAsJsonArray("elements")) {
                    if (ce.isJsonObject()) children.add(parseElement(ce.getAsJsonObject()));
                }
                yield children.isEmpty() ? StructurePoolElement.EMPTY_SINGLETON : new ListPoolElement(children, projection);
            }
            default -> StructurePoolElement.EMPTY_SINGLETON;
        };
    }
}
