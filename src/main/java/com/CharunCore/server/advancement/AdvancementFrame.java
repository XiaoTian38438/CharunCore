package com.CharunCore.server.advancement;

/**
 * 成就框类型 (AdvancementType)。对应协议包 0x80 (advancements) 中 displayData.frameType:
 *   0 = task (普通), 1 = challenge (挑战), 2 = goal (目标)。
 * 客户端据此决定 toast 弹出时的边框外观与音效。
 *
 * <p><b>★ 顺序是原版枚举的声明顺序，不是"语义顺序"。</b>
 * 协议按 <b>ordinal</b> 写（{@code ai} → {@code xq.a(Enum)}），原版 {@code ai} 的声明顺序是
 * {@code task, challenge, goal} —— 所以 <b>challenge=1、goal=2</b>。
 * 老代码按 "task, goal, challenge" 排，把 goal 和 challenge 写反了：
 * 35 个成就的框类型在客户端是错的（挑战画成目标、目标画成挑战），
 * toast 边框与音效随之错，成就界面看起来"渲染不对"。
 */
public enum AdvancementFrame {
    TASK(0),
    CHALLENGE(1),
    GOAL(2);

    public final int id;

    AdvancementFrame(int id) {
        this.id = id;
    }

    /** 红测开关：恢复旧的 "goal=1 / challenge=2" 映射。 */
    private static final boolean LEGACY_ID =
        Boolean.getBoolean("charun.legacyFrame");

    /** 协议里实际写的值（红测时回退旧映射）。 */
    public int wireId() {
        if (!LEGACY_ID) return id;
        return switch (this) {
            case TASK -> 0;
            case GOAL -> 1;
            case CHALLENGE -> 2;
        };
    }

    /**
     * #3: 全服广播用的翻译键后缀，取自反编译原版
     * {@code net.minecraft.advancements.AdvancementType#createAnnouncement}
     * （混淆名 {@code ai}，方法 {@code a(ac, axg)}）：
     * <pre>
     *   yh.a("chat.type.advancement." + this.e, player.getDisplayName(), title)
     * </pre>
     * 其中 {@code e} 即本方法返回值。对应 en_us 文案：
     * <ul>
     *   <li>{@code task}      → {@code %s has made the advancement %s}</li>
     *   <li>{@code goal}      → {@code %s has reached the goal %s}</li>
     *   <li>{@code challenge} → {@code %s has completed the challenge %s}</li>
     * </ul>
     */
    public String announcementSuffix() {
        return switch (this) {
            case TASK -> "task";
            case GOAL -> "goal";
            case CHALLENGE -> "challenge";
        };
    }
}
