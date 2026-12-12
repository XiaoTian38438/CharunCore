package com.CharunCore.server.world;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.entity.EntityManager;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;

import java.io.FileReader;
import java.io.FileWriter;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 玩家统计系统 (原版 minecraft:custom / mined / crafted / used / killed / picked_up / dropped / broken)。
 * 持久化到 world/stats/<uuid>.json, 与原版存档格式一致: { "stat.<category>.<key>": <int> }。
 * 埋点位置: NetworkHandler 挖矿/放置/合成/击杀/拾取处调用对应 add 方法。
 */
public final class StatisticsManager {

    private static final Map<UUID, Map<String, Long>> STORE = new ConcurrentHashMap<>();
    private static final Gson GSON = new Gson();
    private static final Type MAP_TYPE = new TypeToken<Map<String, Long>>() {}.getType();

    private StatisticsManager() {}

    private static Map<String, Long> forPlayer(UUID uuid) {
        return STORE.computeIfAbsent(uuid, k -> {
            Map<String, Long> m = new ConcurrentHashMap<>();
            load(uuid, m);
            return m;
        });
    }

    /** 增加一项统计 (线程安全)。category: mined/crafted/used/killed/picked_up/dropped/broken/custom。 */
    public static void add(NetworkHandler player, String category, String key, long amount) {
        if (player == null || player.data == null || key == null) return;
        add(player.uuid, category, key, amount);
    }

    public static void add(UUID uuid, String category, String key, long amount) {
        if (uuid == null || category == null || key == null) return;
        String stat = "minecraft:" + category + ":" + key;
        forPlayer(uuid).merge(stat, amount, Long::sum);
    }

    public static long get(UUID uuid, String category, String key) {
        if (uuid == null) return 0;
        String stat = "minecraft:" + category + ":" + key;
        return forPlayer(uuid).getOrDefault(stat, 0L);
    }

    public static Map<String, Long> snapshot(UUID uuid) {
        Map<String, Long> src = forPlayer(uuid);
        Map<String, Long> dst = new java.util.TreeMap<>();
        dst.putAll(src);
        return dst;
    }

    /** 玩家进服时预加载统计 (避免首次埋点竞态)。 */
    public static void preload(UUID uuid) { forPlayer(uuid); }

    /** 周期落盘 (由 WorldManager 自动保存调用)。 */
    public static void saveAll() {
        for (Map.Entry<UUID, Map<String, Long>> e : STORE.entrySet()) {
            save(e.getKey(), e.getValue());
        }
    }

    /** 原版 Custom Stat 注册表顺序 (0..76，对应 minecraft:custom 类别)。 */
    private static final String[] CUSTOM_STAT_NAMES = {
        "leave_game", "play_time", "total_world_time", "time_since_death", "time_since_rest",
        "sneak_time", "walk_one_cm", "crouch_one_cm", "sprint_one_cm", "walk_on_water_one_cm",
        "fall_one_cm", "climb_one_cm", "fly_one_cm", "walk_under_water_one_cm", "minecart_one_cm",
        "boat_one_cm", "pig_one_cm", "happy_ghast_one_cm", "horse_one_cm", "aviate_one_cm",
        "swim_one_cm", "strider_one_cm", "nautilus_one_cm", "jump", "drop",
        "damage_dealt", "damage_dealt_absorbed", "damage_dealt_resisted", "damage_taken", "damage_blocked_by_shield",
        "damage_absorbed", "damage_resisted", "deaths", "mob_kills", "animals_bred",
        "player_kills", "fish_caught", "talked_to_villager", "traded_with_villager", "eat_cake_slice",
        "fill_cauldron", "use_cauldron", "clean_armor", "clean_banner", "clean_shulker_box",
        "interact_with_brewingstand", "interact_with_beacon", "inspect_dropper", "inspect_hopper", "inspect_dispenser",
        "play_noteblock", "tune_noteblock", "pot_flower", "trigger_trapped_chest", "open_enderchest",
        "enchant_item", "play_record", "interact_with_furnace", "interact_with_crafting_table", "open_chest",
        "sleep_in_bed", "open_shulker_box", "open_barrel", "interact_with_blast_furnace", "interact_with_smoker",
        "interact_with_lectern", "interact_with_campfire", "interact_with_cartography_table", "interact_with_loom", "interact_with_stonecutter",
        "bell_ring", "raid_trigger", "raid_win", "interact_with_anvil", "interact_with_grindstone",
        "target_hit", "interact_with_smithing_table"
    };
    private static final Map<String, Integer> CUSTOM_STAT_IDS = new HashMap<>();
    static {
        for (int i = 0; i < CUSTOM_STAT_NAMES.length; i++) {
            CUSTOM_STAT_IDS.put(CUSTOM_STAT_NAMES[i], i);
        }
    }

    public static int customStatId(String key) {
        Integer id = CUSTOM_STAT_IDS.get(key);
        return id != null ? id : -1;
    }

    /** 编码单个玩家的所有已记录统计项，供 0x03 award_stats 下发，也可供测试调用。 */
    public static List<int[]> encodeStatsEntries(UUID uuid) {
        List<int[]> out = new ArrayList<>();
        if (uuid == null) return out;
        Map<String, Long> map = forPlayer(uuid);
        for (Map.Entry<String, Long> e : map.entrySet()) {
            long rawVal = e.getValue() != null ? e.getValue() : 0L;
            int val = (int) Math.min(Integer.MAX_VALUE, Math.max(0L, rawVal));
            if (val <= 0) continue;
            String statKey = e.getKey(); // 格式: minecraft:<cat>:<key>
            if (!statKey.startsWith("minecraft:")) continue;
            String rest = statKey.substring(10);
            int colon = rest.indexOf(':');
            if (colon <= 0) continue;
            String cat = rest.substring(0, colon);
            String key = rest.substring(colon + 1);
            int catId;
            int statId = -1;
            switch (cat) {
                case "mined" -> {
                    catId = 0;
                    int defSt = BlockStateHelper.getDefault(key);
                    if (defSt > 0 || "air".equals(key)) statId = BlockStateHelper.getBlockNumericId(defSt);
                }
                case "crafted" -> { catId = 1; statId = BlockManager.getItemIdByName(key); }
                case "used" -> { catId = 2; statId = BlockManager.getItemIdByName(key); }
                case "broken" -> { catId = 3; statId = BlockManager.getItemIdByName(key); }
                case "picked_up" -> { catId = 4; statId = BlockManager.getItemIdByName(key); }
                case "dropped" -> { catId = 5; statId = BlockManager.getItemIdByName(key); }
                case "killed" -> { catId = 6; statId = EntityManager.entityTypeId(key); }
                case "killed_by" -> { catId = 7; statId = EntityManager.entityTypeId(key); }
                case "custom" -> { catId = 8; statId = customStatId(key); }
                default -> { continue; }
            }
            if (catId < 6 && (catId == 0 ? statId <= 0 : statId <= 0)) {
                if (!(catId == 0 && "air".equals(key))) continue;
            }
            if (statId < 0) continue;
            out.add(new int[]{catId, statId, val});
        }
        return out;
    }

    /** 向客户端下发 Play 0x03 (award_stats / packet_statistics) 响应统计页面请求。 */
    public static void sendStatsPacket(NetworkHandler player) {
        if (player == null || player.ctx == null) return;
        List<int[]> entries = encodeStatsEntries(player.uuid);
        player.sendPacket(player.ctx, 0x03, pb -> {
            pb.writeVarInt(entries.size());
            for (int[] row : entries) {
                pb.writeVarInt(row[0]);
                pb.writeVarInt(row[1]);
                pb.writeVarInt(row[2]);
            }
        });
    }

    private static void save(UUID uuid, Map<String, Long> stats) {
        try {
            Path dir = Paths.get("world", "stats");
            Files.createDirectories(dir);
            Path file = dir.resolve(uuid + ".json");
            JsonObject root = new JsonObject();
            for (Map.Entry<String, Long> e : stats.entrySet()) {
                root.addProperty(e.getKey(), e.getValue());
            }
            try (FileWriter w = new FileWriter(file.toFile())) {
                GSON.toJson(root, w);
            }
        } catch (Exception ignored) {}
    }

    private static void load(UUID uuid, Map<String, Long> out) {
        try {
            Path file = Paths.get("world", "stats", uuid + ".json");
            if (!Files.exists(file)) return;
            try (FileReader r = new FileReader(file.toFile())) {
                JsonObject root = JsonParser.parseReader(r).getAsJsonObject();
                for (Map.Entry<String, com.google.gson.JsonElement> e : root.entrySet()) {
                    out.put(e.getKey(), e.getValue().getAsLong());
                }
            }
        } catch (Exception ignored) {}
    }
}
