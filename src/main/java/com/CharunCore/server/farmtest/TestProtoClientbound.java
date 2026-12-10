package com.CharunCore.server.farmtest;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * #61 配套：**客户端（s2c）play / configuration / login 包 id 全量核对**。
 *
 * <p>权威数据：原版 jar 实测（{@code tmp-truth/harness/PacketIdDumpAll.java}）→
 * {@code proto/vanilla_packet_ids_all.txt}，六张表：
 * {@code play-c2s 66 / play-s2c 139 / config-c2s 10 / config-s2c 20 / login-c2s 5 / login-s2c 6}。
 *
 * <p>★★★ 为什么必须**分阶段**：play / configuration / login 各有**独立 id 空间**，
 * 同一个数字在不同阶段是完全不同的包。项目 `sendConfigPackets()` 用的就是配置阶段的 id
 * （0x0E = select_known_packs、0x0D = update_tags、0x03 = finish_configuration），
 * 拿 play 表去比会全部误判成"越界"。
 *
 * <p>判据（B 段，核心）：
 * <ol>
 *   <li><b>每个 `sendPacket(..., 0xNN, ...)` 的 id 必须存在于它所在阶段的表里</b> ——
 *       这正是历史上"整套生物交互挂在 0x3E"那类事故的防线（0x3E 在 play-c2s 是合法包，
 *       但那是**反方向**；挂错阶段/挂错包都会在这里露出来）。</li>
 *   <li><b>同一阶段同一 id 不能被当成两个不同的包</b> —— 扫描调用点附近的注释声明的包名，
 *       若一个 id 对应两个不同的声明名，说明有一处写错了。</li>
 * </ol>
 */
public final class TestProtoClientbound {

    /** 关键包的 id ↔ 名字（取自 jar 真值表；这些是历史上出过事或影响面最大的）。 */
    private static final Object[][] KEY = {
            {0x06, "block_entity_data"}, {0x08, "block_update"}, {0x0B, "chunk_batch_finished"},
            {0x0C, "chunk_batch_start"}, {0x2C, "level_chunk_with_light"}, {0x2F, "light_update"},
            {0x24, "explode"}, {0x23, "entity_position_sync"}, {0x33, "move_entity_pos"},
            {0x34, "move_entity_pos_rot"}, {0x35, "move_minecart_along_track"},
            {0x50, "respawn"}, {0x30, "login"}, {0x66, "set_health"}, {0x67, "set_held_slot"},
            {0x65, "set_experience"}, {0x64, "set_equipment"}, {0x63, "set_entity_motion"},
            {0x62, "set_entity_link"}, {0x61, "set_entity_data"}, {0x69, "set_passengers"},
            {0x28, "mount_screen_open"}, {0x32, "merchant_offers"}, {0x39, "open_screen"},
            {0x3A, "open_sign_editor"}, {0x3E, "player_abilities"}, {0x42, "player_combat_kill"},
            {0x48, "recipe_book_add"}, {0x4A, "recipe_book_settings"}, {0x83, "update_recipes"},
            {0x80, "update_advancements"}, {0x53, "select_advancements_tab"},
            {0x77, "system_chat"}, {0x7A, "take_item_entity"}, {0x81, "update_attributes"},
            {0x82, "update_mob_effect"}, {0x5C, "set_chunk_cache_center"}, {0x5E, "set_cursor_item"},
            {0x09, "boss_event"}, {0x12, "container_set_content"}, {0x13, "container_set_data"},
            {0x14, "container_set_slot"}, {0x0D, "chunks_biomes"}, {0x0E, "clear_titles"},
            {0x2B, "keep_alive"}, {0x18, "custom_payload"},
    };

    /** 配置阶段的关键包（项目在 `sendConfigPackets` 里发这三个）。 */
    private static final Object[][] KEY_CONFIG = {
            {0x03, "finish_configuration"}, {0x0D, "update_tags"}, {0x0E, "select_known_packs"},
    };

    private TestProtoClientbound() {}

    public static void run() {
        FarmHarness.section("#61 客户端包 id（play / config / login 分阶段）全量核对");
        FarmHarness h = new FarmHarness(com.CharunCore.server.world.DimensionType.OVERWORLD, 0, 200, 0);

        // ── A 真值表自检（防导出漂移）──
        Map<String, Map<Integer, String>> truth = loadTruth();
        int playS2c = truth.getOrDefault("play-s2c", Map.of()).size();
        int configS2c = truth.getOrDefault("config-s2c", Map.of()).size();
        int loginS2c = truth.getOrDefault("login-s2c", Map.of()).size();
        h.expect("★A 真值表条数：play-s2c " + playS2c + "（139）/ config-s2c " + configS2c
                        + "（20）/ login-s2c " + loginS2c + "（6）",
                playS2c == 139 && configS2c == 20 && loginS2c == 6);

        // ── C 关键包 id ↔ 名字（真值表自身一致性，抓"表导出错列/错位"）──
        int cBad = 0;
        StringBuilder cMsg = new StringBuilder();
        for (Object[] row : KEY) {
            int id = (Integer) row[0];
            String want = (String) row[1];
            String got = truth.getOrDefault("play-s2c", Map.of()).get(id);
            if (!want.equals(got)) {
                cBad++;
                if (cMsg.length() < 240) cMsg.append(String.format("0x%02X 期望=%s 实际=%s; ", id, want, got));
            }
        }
        h.expect("★C play-s2c 关键包 " + KEY.length + " 个 id↔名字核对（不符 " + cBad
                + (cBad > 0 ? "：" + cMsg : "") + "）", cBad == 0);

        int c2Bad = 0;
        for (Object[] row : KEY_CONFIG) {
            int id = (Integer) row[0];
            String want = (String) row[1];
            if (!want.equals(truth.getOrDefault("config-s2c", Map.of()).get(id))) c2Bad++;
        }
        h.expect("★C2 config-s2c 关键包 " + KEY_CONFIG.length + " 个（不符 " + c2Bad + "）", c2Bad == 0);

        // ── B 源码扫描：每个 sendPacket 的 id 必须在所在阶段的表里 ──
        List<String[]> sites = scanSendSites();
        int outOfPhase = 0;
        int configSites = 0, loginSites = 0, playSites = 0;
        StringBuilder bMsg = new StringBuilder();
        Map<String, Map<Integer, String>> declared = new HashMap<>();
        for (String[] s : sites) {
            String phase = s[0];
            int id = Integer.parseInt(s[1]);
            String declName = s[4];
            if ("config".equals(phase)) configSites++;
            else if ("login".equals(phase)) loginSites++;
            else playSites++;
            String tableKey = phase + "-s2c";
            if (!truth.getOrDefault(tableKey, Map.of()).containsKey(id)) {
                outOfPhase++;
                if (bMsg.length() < 300) bMsg.append(String.format("%s 0x%02X@%s; ", phase, id, s[3]));
            }
            if (declName != null) {
                declared.computeIfAbsent(tableKey, k -> new LinkedHashMap<>())
                        .merge(id, declName, (a, b) -> a.equals(b) ? a : a + "|" + b);
            }
        }
        h.expect("★B 源码扫描 " + sites.size() + " 个 sendPacket 调用点（play " + playSites
                        + " / config " + configSites + " / login " + loginSites
                        + "），id 不在所属阶段的 " + outOfPhase + (outOfPhase > 0 ? "：" + bMsg : ""),
                sites.size() >= 200 && outOfPhase == 0);

        // ── B2 同一阶段同一 id 不能被声明成两个不同的包 ──
        int clash = 0;
        StringBuilder clashMsg = new StringBuilder();
        for (Map.Entry<String, Map<Integer, String>> e : declared.entrySet()) {
            for (Map.Entry<Integer, String> ie : e.getValue().entrySet()) {
                if (ie.getValue().contains("|")) {
                    clash++;
                    if (clashMsg.length() < 240) {
                        clashMsg.append(e.getKey()).append(" 0x")
                                .append(String.format("%02X", ie.getKey())).append('=')
                                .append(ie.getValue()).append("; ");
                    }
                }
            }
        }
        h.expect("★B2 同一 id 未被声明成两个不同的包（冲突 " + clash + (clash > 0 ? "：" + clashMsg : "") + "）",
                clash == 0);

        // ── D 覆盖统计（信息性）──
        java.util.Set<Integer> used = new java.util.TreeSet<>();
        for (String[] s : sites) if ("play".equals(s[0])) used.add(Integer.parseInt(s[1]));
        // 常量式调用（如 AdvancementManager.PACKET_ADVANCEMENTS）不在扫描范围内，手工补记
        used.add(0x80);
        h.note("[报告] 项目发出的客户端 play 包 " + used.size() + " 个 / 原版 " + playS2c
                + " 个；配置阶段 " + configSites + " 个调用点 / 原版 " + configS2c + " 个包");

        h.report("#61 客户端包 id 核对");
        FarmHarness.teardownAll();
    }

    /** 读 `proto/vanilla_packet_ids_all.txt` → phase → (id → name)。 */
    private static Map<String, Map<Integer, String>> loadTruth() {
        Map<String, Map<Integer, String>> m = new LinkedHashMap<>();
        File f = new File("proto/vanilla_packet_ids_all.txt");
        if (!f.isFile()) f = new File("../proto/vanilla_packet_ids_all.txt");
        if (!f.isFile()) return m;
        try {
            for (String ln : Files.readAllLines(f.toPath(), StandardCharsets.UTF_8)) {
                String[] p = ln.trim().split("\\s+");
                if (p.length != 4 || !"P".equals(p[0])) continue;
                m.computeIfAbsent(p[1], k -> new TreeMap<>())
                        .put(Integer.parseInt(p[2]), p[3].replace("minecraft:", ""));
            }
        } catch (Exception ignored) { }
        return m;
    }

    private static final Pattern SEND = Pattern.compile("sendPacket\\([^,]+, (0x[0-9A-Fa-f]+)");
    /**
     * 方法声明行。★ 两个必须踩过的坑（都导致阶段判定退化）：
     * <ol>
     *   <li>字符类里**不能含空格**：`[\w<>\[\], .]` 含空格后，`    if (x.y()) {` 会被匹配成
     *       方法名 `if`（空格先被吃掉、再把 `if` 当名字），于是 `sendConfigPackets` 里的
     *       第二个 `sendPacket` 起阶段就丢了 ⇒ config 只剩 1 个调用点。</li>
     *   <li>调用行 `        sendPacket(ctx, 0x0E, pb -> {` 也会被旧正则匹配成方法名 `sendPacket`。</li>
     * </ol>
     */
    private static final Pattern METHOD = Pattern.compile(
            "^    (?:(?:public|private|protected)\\s+)?(?:(?:static|final|synchronized|abstract)\\s+)*"
                    + "(?:[\\w<>\\[\\],.]+\\s+)+(\\w+)\\s*\\(");
    private static final java.util.Set<String> KEYWORDS = java.util.Set.of(
            "if", "for", "while", "switch", "catch", "return", "new", "else", "do", "try", "synchronized");

    private static final Pattern DECL = Pattern.compile(
            "([a-z][a-z0-9_]{3,})\\s*(?:=|→|->)\\s*0x[0-9A-Fa-f]+");

    /** 返回 {phase, idDec, file:line, method, declaredName|null}。 */
    private static List<String[]> scanSendSites() {
        List<String[]> out = new ArrayList<>();
        File root = new File("../src/main/java");
        if (!root.isDirectory()) root = new File("src/main/java");
        if (!root.isDirectory()) return out;
        walk(root, out);
        return out;
    }

    private static void walk(File dir, List<String[]> out) {
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (f.isDirectory()) { walk(f, out); continue; }
            if (!f.getName().endsWith(".java")) continue;
            List<String> lines;
            try {
                lines = Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
            } catch (Exception e) {
                continue;
            }
            String method = "";
            for (int i = 0; i < lines.size(); i++) {
                String l = lines.get(i);
                Matcher mm = METHOD.matcher(l);
                if (mm.find() && !l.contains("=") && !l.contains("sendPacket(")
                        && !KEYWORDS.contains(mm.group(1))) {
                    method = mm.group(1);
                }
                Matcher sm = SEND.matcher(l);
                while (sm.find()) {
                    String phase = "play";
                    if (method.contains("Config")) phase = "config";
                    // ★★ 登录阶段的判定必须**精确到方法名**，三种"看着像"的都会误判：
                    //   · `broadcastLoginPlayerInfo` —— play 阶段的 tab 列表广播（0x44）；
                    //   · `sendLoginPlay` —— **登录成功之后**的方法，里面发的全是 play 包
                    //     （0x30 join_game / 0x18 brand / 0x2B keep_alive…），不是 login 包；
                    //   · `handleLogin` —— 服务端收包，只可能在出错时发 login_disconnect。
                    else if (method.equals("sendLoginDisconnect") || method.equals("handleLogin")) {
                        phase = "login";
                    }
                    String declName = null;
                    for (int k = Math.max(0, i - 2); k <= i && declName == null; k++) {
                        Matcher dm = DECL.matcher(lines.get(k));
                        if (dm.find()) declName = dm.group(1);
                    }
                    // ★ `Integer.parseInt(s, 16)` 不认 "0x" 前缀 ⇒ 必须手动去掉
                    out.add(new String[]{phase, String.valueOf(Integer.parseInt(sm.group(1).substring(2), 16)),
                            f.getName() + ":" + (i + 1), method, declName});
                }
            }
        }
    }
}
