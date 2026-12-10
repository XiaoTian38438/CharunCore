package com.CharunCore.server.world.entity;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.utils.BlockManager;
import com.CharunCore.server.utils.BlockStateHelper;
import com.CharunCore.server.world.WorldManager;

/**
 * 物品展示框（原版 item_frame, 实体 id 73）。装饰实体：
 * - 挂在方块侧面/顶面/底面, 不参与物理/碰撞；
 * - 内含一个物品（原版末地船鞘翅即展示框挂鞘翅）；
 * - 左键打掉掉落内含物品, 右键放入/交换物品。
 *
 * 朝向数据（data 字段, 对应 0x01 spawn entity 的 data）：
 * 0=down 1=up 2=north 3=south 4=west 5=east
 */
public class ItemFrameEntity extends Entity {

    public int itemId = 0;
    public int itemCount = 0;
    /** 展示框朝向: 2=north 3=south 4=west 5=east 0=down 1=up */
    public int facing = 3;
    /** 旋转 (0-7, 原版 item frame rotation) */
    public int frameRotation = 0;
    public boolean fixed = false;

    // ── 内含物品的完整组件(与 ItemEntity 同构) ──────────────────────
    // 原来只有 id+count: 放进框的附魔书没有光效、改名物品没有名字、
    // 成书连页内容都不发给客户端; 且实体 NBT 持久化同样只存 id+count,
    // 区块重载后全部变白板(末地船挂鞘翅不受影响 —— 鞘翅无组件)。
    public int itemDamage = 0;
    public java.util.Map<Integer, Integer> itemEnchants = null;
    public String itemPotion = null;
    public String itemCustomName = null;
    public int trimMaterial = -1;
    public int trimPattern = -1;
    public String itemLore = null;
    public boolean itemUnbreakable = false;
    public int itemGlint = 0;
    /** 书页: 每页一个字符串(不拼接); 成书另有 itemBookTitle/itemBookAuthor。 */
    public String[] itemPages = null;
    public String itemBookTitle = null;
    public String itemBookAuthor = null;

    public ItemFrameEntity(int id, double x, double y, double z, int facing) {
        super(id, 73, x, y, z);
        this.facing = facing;
        this.typeName = "item_frame";
        this.noPhysics = true;
        this.width = 0.25;
        this.height = 0.25;
        // 朝向 -> yaw/pitch (客户端朝向显示)
        switch (facing) {
            case 2 -> { this.yaw = 180.0f; }            // north
            case 3 -> { this.yaw = 0.0f; }              // south
            case 4 -> { this.yaw = 90.0f; }             // west
            case 5 -> { this.yaw = -90.0f; }            // east
            case 0 -> { this.yaw = 0.0f; this.pitch = 90.0f; }  // down (挂在天花板, 框朝下)
            case 1 -> { this.yaw = 0.0f; this.pitch = -90.0f; } // up (放在地面, 框朝上)
            default -> { this.yaw = 0.0f; }
        }
    }

    public void setItem(int itemId, int count) {
        setItem(itemId, count, null);
    }

    /** 放入物品并携带完整组件(右键放入/结构生成共用)。 */
    public void setItem(int itemId, int count, NetworkHandler.ItemMeta meta) {
        this.itemId = itemId;
        this.itemCount = count;
        if (itemId <= 0 || count <= 0 || meta == null) {
            clearItemComps();
        } else {
            applyItemMeta(meta);
        }
        syncItemMetadata();
    }

    /** 把内部 ItemMeta 的全部组件拷到框内物品上。 */
    public void applyItemMeta(NetworkHandler.ItemMeta m) {
        if (m == null || m.isEmpty()) { clearItemComps(); return; }
        itemDamage = m.damage();
        itemEnchants = m.enchants().isEmpty() ? null : new java.util.HashMap<>(m.enchants());
        itemPotion = m.potion();
        itemCustomName = m.customName();
        trimMaterial = m.trimMaterial();
        trimPattern = m.trimPattern();
        itemLore = m.lore();
        itemUnbreakable = m.unbreakable();
        itemGlint = m.glint();
        itemPages = m.pages() == null ? null : m.pages().toArray(new String[0]);
        itemBookTitle = m.bookTitle();
        itemBookAuthor = m.bookAuthor();
    }

    /** 框内物品 → 内部 ItemMeta(元数据下发/掉落/落盘共用)。 */
    public NetworkHandler.ItemMeta itemMeta() {
        NetworkHandler.ItemMeta m = NetworkHandler.ItemMeta.of(
            itemEnchants, itemPotion, itemCustomName, itemDamage,
            trimMaterial, trimPattern, itemLore, itemUnbreakable, itemGlint);
        return (itemPages != null || itemBookTitle != null)
            ? m.withBook(itemPages == null ? null : java.util.Arrays.asList(itemPages),
                itemBookTitle, itemBookAuthor)
            : m;
    }

    private void clearItemComps() {
        itemDamage = 0; itemEnchants = null; itemPotion = null; itemCustomName = null;
        trimMaterial = -1; trimPattern = -1; itemLore = null;
        itemUnbreakable = false; itemGlint = 0;
        itemPages = null; itemBookTitle = null; itemBookAuthor = null;
    }

    /** 向跟踪玩家广播 Item 元数据 (0x61, index 9, Slot —— 索引 8 是 DATA_DIRECTION)。 */
    public void syncItemMetadata() {
        EntityManager.broadcastMetadata(this);
    }

    @Override
    public void tick() {
        // 展示框: 仅当挂载面被破坏时掉落 (由 block 破坏逻辑处理), 自身不移动
        if (itemId > 0) return;
    }

    /** 打掉展示框: 掉落内含物品(带完整组件) + 框自身 */
    public void dropWithFrame() {
        if (itemId > 0) {
            EntityManager.spawnItemDrop(x, y, z, itemId, itemCount, itemMeta());
        }
        EntityManager.spawnItemDrop(x, y, z, BlockManager.getItemIdByName("item_frame"), 1);
        remove();
    }

    public void remove() {
        EntityManager.removeEntity(id);
    }

    /** 挂载面方块是否仍然存在 */
    public boolean attachedBlockExists() {
        int bx = (int) Math.floor(x), by = (int) Math.floor(y), bz = (int) Math.floor(z);
        switch (facing) {
            case 2 -> bz += 1;  // north: 挂在北侧
            case 3 -> bz -= 1;  // south: 挂在南侧
            case 4 -> bx += 1;  // west
            case 5 -> bx -= 1;  // east
            case 0 -> by += 1;  // down: 挂在上方
            case 1 -> by -= 1;  // up: 挂在下方
            default -> {}
        }
        int state = WorldManager.getBlockState(dim, bx, by, bz);
        String n = BlockStateHelper.getName(state);
        return state != 0 && n != null && !n.equals("air") && !n.equals("cave_air");
    }
}
