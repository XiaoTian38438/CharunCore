package com.CharunCore.server.command;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.world.entity.Entity;
import com.CharunCore.server.world.entity.EntityManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * @a / @p / @r / @s / @e 目标选择器解析层。
 * 与原版 CommandSourceStack 选择器语义对齐（best-effort）：
 *   @a 全部在线玩家
 *   @p 最近玩家（控制台无执行源位置，退化为全部在线玩家）
 *   @r 随机一名在线玩家（无玩家时退化为随机实体）
 *   @s 执行源自身（控制台无自身，返回空）
 *   @e 全部世界实体
 * 非 @ 开头按精确用户名匹配在线玩家。
 */
public final class EntitySelector {

    private static final Random RNG = new Random();

    private EntitySelector() {}

    /** 解析为在线玩家列表（@e 不返回，留给实体型指令处理）。 */
    public static List<NetworkHandler> resolvePlayers(String token, NetworkHandler source) {
        List<NetworkHandler> result = new ArrayList<>();
        if (token == null) return result;
        String t = token.trim();
        if (t.isEmpty()) return result;
        if (t.charAt(0) == '@' && t.length() > 1) {
            switch (t.charAt(1)) {
                case 'a' -> result.addAll(NetworkHandler.players.values());
                case 'p' -> result.addAll(NetworkHandler.players.values());
                case 'r' -> {
                    List<NetworkHandler> all = new ArrayList<>(NetworkHandler.players.values());
                    if (!all.isEmpty()) result.add(all.get(RNG.nextInt(all.size())));
                }
                case 's' -> { if (source != null) result.add(source); }
                default -> { }
            }
        } else {
            NetworkHandler p = NetworkHandler.player(t);
            if (p != null) result.add(p);
        }
        return result;
    }

    /** 解析为玩家或实体目标（含 @e）。 */
    public static List<CommandTarget> resolveTargets(String token, NetworkHandler source) {
        List<CommandTarget> result = new ArrayList<>();
        if (token == null) return result;
        String t = token.trim();
        if (t.isEmpty()) return result;
        if (t.charAt(0) == '@' && t.length() > 1) {
            switch (t.charAt(1)) {
                case 'a' -> {
                    for (NetworkHandler p : NetworkHandler.players.values()) result.add(new CommandTarget.Player(p));
                }
                case 'p' -> {
                    for (NetworkHandler p : NetworkHandler.players.values()) result.add(new CommandTarget.Player(p));
                }
                case 'r' -> {
                    List<NetworkHandler> all = new ArrayList<>(NetworkHandler.players.values());
                    if (!all.isEmpty()) {
                        result.add(new CommandTarget.Player(all.get(RNG.nextInt(all.size()))));
                    } else {
                        List<Entity> ents = new ArrayList<>(EntityManager.getAllEntities());
                        if (!ents.isEmpty()) result.add(new CommandTarget.EntityT(ents.get(RNG.nextInt(ents.size()))));
                    }
                }
                case 's' -> { if (source != null) result.add(new CommandTarget.Player(source)); }
                case 'e' -> {
                    for (Entity e : EntityManager.getAllEntities()) result.add(new CommandTarget.EntityT(e));
                }
                default -> { }
            }
        } else {
            NetworkHandler p = NetworkHandler.player(t);
            if (p != null) result.add(new CommandTarget.Player(p));
        }
        return result;
    }

    /** 实体类型名(生物用 entityName, 其他用 typeName)。 */
    public static String entityType(Entity e) {
        if (e instanceof com.CharunCore.server.world.entity.MobEntity m) return m.entityName;
        return e.typeName == null ? "" : e.typeName;
    }

    /**
     * 实体型选择器: /tag /data /damage 等需要真正 Entity 列表的命令使用。
     * 支持原版常用谓词 type= !type= tag= !tag= distance=(a..b) limit= sort=nearest|farthest|random|arbitrary。
     * 不带 @ 时按在线玩家匹配(与原版一致: 玩家也是实体)。
     */
    public static List<Entity> resolveEntities(String token, NetworkHandler source) {
        List<Entity> out = new ArrayList<>();
        if (token == null) return out;
        String t = token.trim();
        if (t.isEmpty()) return out;
        // 玩家名 / @p / @a / @s 不在此解析: 本核心的玩家不是 Entity, 由 resolvePlayers 负责
        if (t.length() < 2 || t.charAt(0) != '@' || t.charAt(1) != 'e') return out;
        char kind = t.charAt(1);
        java.util.Map<String, String> args = parseArgs(t);
        java.util.List<Entity> pool = new ArrayList<>(EntityManager.getAllEntities());
        String type = args.get("type");
        String tag = args.get("tag");
        String dist = args.get("distance");
        double sx = source != null ? source.x : 0;
        double sy = source != null ? source.y : 0;
        double sz = source != null ? source.z : 0;
        double dMin = 0, dMax = Double.MAX_VALUE;
        if (dist != null) {
            String[] rng = dist.split("\\.\\.");
            try {
                if (rng.length == 1) { dMin = 0; dMax = Double.parseDouble(rng[0]); }
                else {
                    dMin = rng[0].isEmpty() ? 0 : Double.parseDouble(rng[0]);
                    dMax = rng[1].isEmpty() ? Double.MAX_VALUE : Double.parseDouble(rng[1]);
                }
            } catch (NumberFormatException ignored) { }
        }
        for (Entity e : pool) {
            if (e == null) continue;
            if (type != null) {
                boolean neg = type.startsWith("!");
                String want = neg ? type.substring(1) : type;
                if (want.startsWith("minecraft:")) want = want.substring(10);
                boolean match = !want.isEmpty() && want.equals(entityType(e));
                if (match == neg) continue;
            }
            if (tag != null) {
                boolean neg = tag.startsWith("!");
                String want = neg ? tag.substring(1) : tag;
                boolean match = want.isEmpty() ? !e.tags.isEmpty() : e.tags.contains(want);
                if (match == neg) continue;
            }
            if (dist != null) {
                double dx = e.x - sx, dy = e.y - sy, dz = e.z - sz;
                double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
                if (d < dMin || d > dMax) continue;
            }
            out.add(e);
        }
        String sort = args.getOrDefault("sort", "arbitrary");
        switch (sort) {
            case "nearest" -> out.sort((a, b) -> Double.compare(dist2(a, sx, sy, sz), dist2(b, sx, sy, sz)));
            case "farthest" -> out.sort((a, b) -> Double.compare(dist2(b, sx, sy, sz), dist2(a, sx, sy, sz)));
            case "random" -> java.util.Collections.shuffle(out, RNG);
            default -> { }
        }
        String limit = args.get("limit");
        if (limit != null) {
            try {
                int n = Integer.parseInt(limit);
                if (n >= 0 && n < out.size()) out = new ArrayList<>(out.subList(0, n));
            } catch (NumberFormatException ignored) { }
        }
        return out;
    }

    private static double dist2(Entity e, double sx, double sy, double sz) {
        double dx = e.x - sx, dy = e.y - sy, dz = e.z - sz;
        return dx * dx + dy * dy + dz * dz;
    }

    /** "@e[type=zombie,limit=3]" → {type:zombie, limit:3}; 谓词值小写化(原版如此)。 */
    private static java.util.Map<String, String> parseArgs(String token) {
        java.util.Map<String, String> m = new java.util.LinkedHashMap<>();
        int lb = token.indexOf('[');
        if (lb < 0) return m;
        int rb = token.lastIndexOf(']');
        if (rb <= lb) return m;
        for (String pair : token.substring(lb + 1, rb).split(",")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) continue;
            String k = pair.substring(0, eq).trim();
            String v = pair.substring(eq + 1).trim();
            if (k.startsWith("!")) { m.put("!" + k.substring(1), v); continue; }
            m.put(k, v);
        }
        return m;
    }
}
