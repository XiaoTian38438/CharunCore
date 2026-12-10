package com.CharunCore.server.farmtest;

import com.CharunCore.server.command.OpList;
import com.CharunCore.server.command.Permissions;
import com.CharunCore.server.command.VanillaCommands;
import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.network.protocol.PacketBuffer;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.AttributeRegistry;
import com.CharunCore.server.world.DimensionType;
import com.CharunCore.server.world.PlayerAttributes;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * #105：`/attribute` 完全缺失 **且** `update_attributes`(0x81) 的属性 id 表是错的。
 *
 * <h2>真值（`block/vanilla_attributes.txt`，由 `tmp-truth/harness/AttributeDump.java` 导出）</h2>
 * <pre>
 *   A &lt;registryId&gt; &lt;name&gt; &lt;default&gt; &lt;syncable&gt; &lt;min&gt; &lt;max&gt;
 * </pre>
 * 共 **35** 条。★★★ 旧代码手写的 id 表把 `movement_speed` 记成 **20** ——
 * 实际 **20 = mining_efficiency**、**22 = movement_speed**。后果：
 * <ul>
 *   <li>客户端从未收到 `movement_speed`（一直用客户端自带默认 **0.1** ⇒ 速度正常）</li>
 *   <li>`mining_efficiency` 被污染成 **0.7**（原版默认 0.0）⇒ 挖掘速度加成被凭空加上</li>
 * </ul>
 *
 * <h2>包体（`ahu` + `ahu$a` + `ciq` 的 StreamCodec 组合）</h2>
 * <pre>
 *   varint entityId
 *   varint 属性条数
 *   每条: varint attributeId, double baseValue, varint modifierCount,
 *         每个 modifier: utf id, double amount, varint operation(0/1/2)
 * </pre>
 * ★ 发的是**基础值 + 修饰符**，总数值由客户端按同一公式算。
 * ★ `ciq$a`（Operation）的 codec 是 `aam.a(IntFunction, ToIntFunction)` = **varint 序号**。
 *
 * <h2>取值公式（`cio.i()` 逐字节）</h2>
 * <pre>
 *   d1 = base;  for ADD_VALUE: d1 += amount;
 *   d3 = d1;    for ADD_MULTIPLIED_BASE: d3 += d1 * amount;   ← 乘的是 d1，不是裸 base
 *               for ADD_MULTIPLIED_TOTAL: d3 *= 1 + amount;
 *   return sanitize(d3);                                       ← RangedAttribute 钳位
 * </pre>
 *
 * <h2>红测</h2>
 * `-Dcharun.legacyAttrIds=true` ⇒ 包体退回旧的手写 id 表（20 = 0.7），id 相关断言全红。
 */
public final class TestAttributeCmd {

    public static void run() {
        BlockStateHelper.init();
        FarmHarness h = new FarmHarness(DimensionType.OVERWORLD, 0, 200, 0);
        FarmHarness.section("#105 玩家属性（/attribute）");

        NetworkHandler p = h.player();
        OpList.addOp(p.username, 4);
        p.data.attributes.clear();

        try {
            // ── A 注册表真值：这是 #105 的核心回归锚点 ──
            h.expect("A 属性表共 35 条（实测 " + AttributeRegistry.size() + "）",
                AttributeRegistry.size() == 35);
            h.expect("A ★ armor=0 / armor_toughness=1 / attack_damage=2（实测 "
                + AttributeRegistry.id("armor") + "/" + AttributeRegistry.id("armor_toughness")
                + "/" + AttributeRegistry.id("attack_damage") + "）",
                AttributeRegistry.id("armor") == 0
                    && AttributeRegistry.id("armor_toughness") == 1
                    && AttributeRegistry.id("attack_damage") == 2);
            h.expect("A ★★ movement_speed=22（旧代码记成 20）实测 "
                + AttributeRegistry.id("movement_speed"), AttributeRegistry.id("movement_speed") == 22);
            h.expect("A ★★ id 20 是 mining_efficiency（旧代码当成 movement_speed）实测 "
                + (AttributeRegistry.byId(20) == null ? "null" : AttributeRegistry.byId(20).name),
                AttributeRegistry.byId(20) != null
                    && AttributeRegistry.byId(20).name.equals("mining_efficiency"));
            h.expect("A ★ mining_efficiency 默认 0.0（旧代码发了 0.7）实测 "
                + AttributeRegistry.defaultValue("mining_efficiency"),
                AttributeRegistry.defaultValue("mining_efficiency") == 0.0);

            // ── B 默认值与钳位范围 ──
            h.expect("B max_health 默认 20 / 范围 [1,1024]（实测 " + AttributeRegistry.defaultValue("max_health")
                + " [" + AttributeRegistry.byName("max_health").min + ","
                + AttributeRegistry.byName("max_health").max + "]）",
                AttributeRegistry.defaultValue("max_health") == 20.0
                    && AttributeRegistry.byName("max_health").min == 1.0
                    && AttributeRegistry.byName("max_health").max == 1024.0);
            h.expect("B armor 范围 [0,30]（实测 " + AttributeRegistry.byName("armor").min
                + "," + AttributeRegistry.byName("armor").max + "）",
                AttributeRegistry.byName("armor").min == 0.0
                    && AttributeRegistry.byName("armor").max == 30.0);
            h.expect("B attack_damage 默认 2.0（不是 0）实测 "
                + AttributeRegistry.defaultValue("attack_damage"),
                AttributeRegistry.defaultValue("attack_damage") == 2.0);
            h.expect("B 名字归一化：`minecraft:max_health` == `max_health`",
                AttributeRegistry.byName("minecraft:max_health") == AttributeRegistry.byName("max_health"));
            h.expect("B 未知属性返回 null", AttributeRegistry.byName("no_such_attr") == null);

            // ── C 取值公式：multiplied_base 乘的是「base + ADD_VALUE」而不是裸 base ──
            PlayerAttributes pa = new PlayerAttributes();
            pa.setBase("max_health", 10.0);
            pa.addModifier("max_health", "minecraft:t_add", 5.0, PlayerAttributes.OP_ADD_VALUE);
            pa.addModifier("max_health", "minecraft:t_mulb", 0.5, PlayerAttributes.OP_ADD_MULTIPLIED_BASE);
            pa.addModifier("max_health", "minecraft:t_mult", 1.0, PlayerAttributes.OP_ADD_MULTIPLIED_TOTAL);
            // d1 = 10 + 5 = 15；d3 = 15 + 15*0.5 = 22.5；再 *= 2 = 45
            double total = pa.total("max_health", Double.NaN);
            h.expect("C ★ 公式 10 +5(ADD_VALUE) ×0.5(MULT_BASE) ×2(MULT_TOTAL) = 45（实测 " + total + "）",
                Math.abs(total - 45.0) < 1e-9);
            h.expect("C 修饰符数 3（实测 " + pa.modifiers("max_health").size() + "）",
                pa.modifiers("max_health").size() == 3);
            h.expect("C modifierValue(t_mulb)=0.5（实测 "
                + pa.modifierValue("max_health", "minecraft:t_mulb") + "）",
                pa.modifierValue("max_health", "minecraft:t_mulb") == 0.5);
            h.expect("C 不存在的修饰符 → NaN",
                Double.isNaN(pa.modifierValue("max_health", "minecraft:nope")));
            h.expect("C 重复 id 拒绝添加", !pa.addModifier("max_health", "minecraft:t_add", 1.0,
                PlayerAttributes.OP_ADD_VALUE));
            // ★ 副作用方法**只能调一次**：消息串里先调一遍会把状态改掉，条件里再调就是第二次。
            boolean removedMulb = pa.removeModifier("max_health", "minecraft:t_mulb");
            double afterRemove = pa.total("max_health", Double.NaN);
            h.expect("C remove 成功且值回落到 30（15×2，实测 " + afterRemove + "）",
                removedMulb && Math.abs(afterRemove - 30.0) < 1e-9);
            h.expect("C 移除不存在的修饰符返回 false",
                !pa.removeModifier("max_health", "minecraft:nope"));

            // ── D 钳位：setBase 走 sanitizeValue ──
            PlayerAttributes pc = new PlayerAttributes();
            h.expect("D armor base set 100 → 钳到 30（实测 " + pc.setBase("armor", 100.0) + "）",
                pc.setBase("armor", 100.0) == 30.0);
            h.expect("D max_health base set 0 → 钳到 1（实测 " + pc.setBase("max_health", 0.0) + "）",
                pc.setBase("max_health", 0.0) == 1.0);
            boolean resetOk = pc.resetBase("max_health");
            double afterReset = pc.total("max_health", Double.NaN);
            h.expect("D resetBase 返回 true 后回落默认（实测 " + afterReset + "）",
                resetOk && afterReset == 20.0);
            // ★ armor 上面刚 set 过 ⇒ reset 必须返回 true（第一版写成 `!resetBase("armor")` 是自相矛盾）
            boolean resetArmor = pc.resetBase("armor");
            boolean resetAgain = pc.resetBase("armor");
            h.expect("D 已覆盖的属性 reset 返回 true，再 reset 返回 false（实测 "
                + resetArmor + " / " + resetAgain + "）", resetArmor && !resetAgain);

            // ── E 包体解码：id 集合必须与注册表一致 ──
            p.data.attributes.clear();
            PacketBuffer pb = new PacketBuffer(io.netty.buffer.Unpooled.buffer());
            NetworkHandler.writeAttributesUpdate(pb, p.eid, p.data.attributes,
                p::attributeComputedBase);
            int eid = pb.readVarInt();
            int count = pb.readVarInt();
            h.expect("E ★ entityId 回读 == " + p.eid + "（实测 " + eid + "）", eid == p.eid);
            h.expect("E ★ 属性条数 = 可同步属性数 27（实测 " + count + "）", count == 27);

            Map<Integer, double[]> got = new LinkedHashMap<>();
            boolean shapeOk = true;
            for (int i = 0; i < count; i++) {
                int id = pb.readVarInt();
                double base = pb.readDouble();
                int modCount = pb.readVarInt();
                if (modCount != 0) shapeOk = false;
                got.put(id, new double[]{base, modCount});
            }
            h.expect("E 无修饰符时每条 modifierCount 都是 0", shapeOk);
            h.expect("E ★ 解完正好无剩余字节（实测剩 " + pb.getBuffer().readableBytes() + "）",
                pb.getBuffer().readableBytes() == 0);

            h.expect("E ★★ 包含 id 22 = movement_speed（旧代码从未发过）", got.containsKey(22));
            // ★★★【#150】玩家的 movement_speed 默认是 **0.1**（`Player.createAttributes()`），
            //   属性注册表里的 0.7 是给生物用的。曾下发 0.7 ⇒ 移动 7 倍、FOV 变广、帧率崩。
            h.expect("E ★★ movement_speed 基础值 0.1（玩家默认；注册表默认 0.7 是给生物的）（实测 "
                + (got.containsKey(22) ? got.get(22)[0] : -1) + "）",
                got.containsKey(22) && Math.abs(got.get(22)[0] - 0.1) < 1e-9);
            h.expect("E ★★ id 20 = mining_efficiency 基础值 0.0（旧代码发的是 0.7，实测 "
                + (got.containsKey(20) ? got.get(20)[0] : -1) + "）",
                got.containsKey(20) && got.get(20)[0] == 0.0);
            h.expect("E ★ max_health(id 19) 基础值 20（实测 "
                + (got.containsKey(19) ? got.get(19)[0] : -1) + "）",
                got.containsKey(19) && got.get(19)[0] == 20.0);
            h.expect("E ★ attack_speed(id 4) 基础值 4.0（实测 "
                + (got.containsKey(4) ? got.get(4)[0] : -1) + "）",
                got.containsKey(4) && got.get(4)[0] == 4.0);
            // 不可同步的属性（attack_damage=2 / knockback_resistance=16 / luck 可同步…）不得出现
            h.expect("E ★ 不可同步的 attack_damage(2) 不在包里", !got.containsKey(2));
            h.expect("E ★ 不可同步的 knockback_resistance(16) 不在包里", !got.containsKey(16));

            // ── F 带修饰符的包体：字段序 id/amount/operation ──
            p.data.attributes.clear();
            p.data.attributes.addModifier("max_health", "minecraft:boost", 6.0,
                PlayerAttributes.OP_ADD_VALUE);
            PacketBuffer pb2 = new PacketBuffer(io.netty.buffer.Unpooled.buffer());
            NetworkHandler.writeAttributesUpdate(pb2, p.eid, p.data.attributes,
                p::attributeComputedBase);
            pb2.readVarInt();
            int c2 = pb2.readVarInt();
            String modId = null;
            double modAmount = Double.NaN;
            int modOp = -1;
            double mhBase = Double.NaN;
            for (int i = 0; i < c2; i++) {
                int id = pb2.readVarInt();
                double base = pb2.readDouble();
                int mc = pb2.readVarInt();
                if (id == 19) mhBase = base;
                for (int k = 0; k < mc; k++) {
                    modId = pb2.readString();
                    modAmount = pb2.readDouble();
                    modOp = pb2.readVarInt();
                }
            }
            h.expect("F ★ 修饰符 id = minecraft:boost（实测 " + modId + "）",
                "minecraft:boost".equals(modId));
            h.expect("F ★ 修饰符 amount = 6.0（实测 " + modAmount + "）", modAmount == 6.0);
            h.expect("F ★ 修饰符 operation = 0（add_value，实测 " + modOp + "）", modOp == 0);
            h.expect("F ★ 基础值仍是 20（修饰符不折进 base，实测 " + mhBase + "）", mhBase == 20.0);
            h.expect("F 解完正好无剩余字节（实测剩 " + pb2.getBuffer().readableBytes() + "）",
                pb2.getBuffer().readableBytes() == 0);

            // ── G 总数值与生命上限 ──
            h.expect("G ★ 加 +6 后总数值 26（实测 " + p.attributeTotal("max_health") + "）",
                Math.abs(p.attributeTotal("max_health") - 26.0) < 1e-9);
            h.expect("G ★ effectiveMaxHealth() 跟着变成 26（实测 " + p.effectiveMaxHealth() + "）",
                Math.abs(p.effectiveMaxHealth() - 26.0) < 1e-6);

            // ── H 命令：base set / get / reset ──
            p.data.attributes.clear();
            p.testRunCommand("attribute " + p.username + " max_health base set 30");
            h.expect("H ★ /attribute base set 30 ⇒ 基础值 30（实测 "
                + p.data.attributes.base("max_health", Double.NaN) + "）",
                p.data.attributes.base("max_health", Double.NaN) == 30.0);
            h.expect("H ★ effectiveMaxHealth() = 30（实测 " + p.effectiveMaxHealth() + "）",
                Math.abs(p.effectiveMaxHealth() - 30.0) < 1e-6);
            p.testRunCommand("attribute " + p.username + " max_health base set 5000");
            h.expect("H ★ base set 5000 被钳到 1024（实测 "
                + p.data.attributes.base("max_health", Double.NaN) + "）",
                p.data.attributes.base("max_health", Double.NaN) == 1024.0);
            p.testRunCommand("attribute " + p.username + " max_health base reset");
            h.expect("H ★ base reset ⇒ 回落 20（实测 "
                + p.data.attributes.base("max_health", Double.NaN) + "）",
                p.data.attributes.base("max_health", Double.NaN) == 20.0);

            // ── I 命令：modifier add / remove / value ──
            p.data.attributes.clear();
            p.testRunCommand("attribute " + p.username + " movement_speed modifier add "
                + "test:fast 0.3 add_multiplied_base");
            h.expect("I ★ modifier add 生效（实测 "
                + p.data.attributes.modifiers("movement_speed").size() + " 条）",
                p.data.attributes.modifiers("movement_speed").size() == 1);
            h.expect("I ★ 带命名空间的 id 原样保留（实测 " + idOf(p, "movement_speed") + "）",
                "test:fast".equals(idOf(p, "movement_speed")));
            // ★【#150】玩家 movement_speed 基值是 **0.1**（注册表默认 0.7 是给生物的）
            h.expect("I ★ 总数值 = 0.1 + 0.1*0.3 = 0.13（实测 "
                + p.attributeTotal("movement_speed") + "）",
                Math.abs(p.attributeTotal("movement_speed") - 0.13) < 1e-9);
            p.testRunCommand("attribute " + p.username + " movement_speed modifier add "
                + "test:fast 1.0 add_value");
            h.expect("I 重复 id 被拒，条数仍为 1（实测 "
                + p.data.attributes.modifiers("movement_speed").size() + "）",
                p.data.attributes.modifiers("movement_speed").size() == 1);
            p.testRunCommand("attribute " + p.username + " movement_speed modifier remove test:fast");
            h.expect("I ★ modifier remove 生效（实测 "
                + p.data.attributes.modifiers("movement_speed").size() + " 条）",
                p.data.attributes.modifiers("movement_speed").isEmpty());

            // ── J 命令负向：未知属性 / 未知 operation / 非法数值 ──
            p.testRunCommand("attribute " + p.username + " no_such_attr get");
            h.expect("J ★ 未知属性不产生覆盖",
                !p.data.attributes.hasBaseOverride("no_such_attr"));
            p.data.attributes.clear();
            p.testRunCommand("attribute " + p.username + " max_health modifier add "
                + "test:x 1.0 no_such_op");
            h.expect("J ★ 未知 operation 不添加修饰符（实测 "
                + p.data.attributes.modifiers("max_health").size() + "）",
                p.data.attributes.modifiers("max_health").isEmpty());
            p.testRunCommand("attribute " + p.username + " max_health base set abc");
            h.expect("J ★ 非法数值不产生覆盖", !p.data.attributes.hasBaseOverride("max_health"));

            // ── K 权限与接线 ──
            h.expect("K ★ /attribute 权限等级 2（实测 " + Permissions.requiredLevel("attribute") + "）",
                Permissions.requiredLevel("attribute") == 2);
            h.expect("K ★ /attribute 已被 isHandled 识别", VanillaCommands.isHandled("attribute"));

            // ── L operation 字面量解析 ──
            h.expect("L add_value=0 / add_multiplied_base=1 / add_multiplied_total=2",
                PlayerAttributes.parseOp("add_value") == 0
                    && PlayerAttributes.parseOp("add_multiplied_base") == 1
                    && PlayerAttributes.parseOp("add_multiplied_total") == 2);
            h.expect("L 未知 operation 返回 -1", PlayerAttributes.parseOp("bogus") == -1);

            p.data.attributes.clear();
        } finally {
            p.data.attributes.clear();
        }
        h.report("#105 玩家属性（/attribute）");
    }

    /** 取某属性上第一个修饰符的 id（测试辅助）。 */
    private static String idOf(NetworkHandler p, String attr) {
        var l = p.data.attributes.modifiers(attr);
        return l.isEmpty() ? null : l.get(0).id;
    }

    private TestAttributeCmd() {}
}
