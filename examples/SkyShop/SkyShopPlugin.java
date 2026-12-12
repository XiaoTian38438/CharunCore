package com.example.skyshop;

import com.CharunCore.server.plugin.Bukkit;
import com.CharunCore.server.plugin.Plugin;
import com.CharunCore.server.plugin.api.Inventory;
import com.CharunCore.server.plugin.api.ItemMeta;
import com.CharunCore.server.plugin.api.ItemStack;
import com.CharunCore.server.plugin.api.Player;
import com.CharunCore.server.plugin.configuration.YamlConfiguration;
import com.example.economy.EconomyService;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 示例: 系统商店 GUI 插件。
 * 演示 depend 硬依赖排序、通过 ServicesManager 解耦消费 EconomyService、
 * YamlConfiguration 读取嵌套商品目录、Inventory 动态购物界面。
 */
public class SkyShopPlugin extends Plugin {

    public record ShopItem(int slot, String material, int amount, double buyPrice, double sellPrice, String display) {}

    private EconomyService economy;
    private final Map<Integer, ShopItem> catalog = new LinkedHashMap<>();

    @Override
    public void onEnable() {
        economy = Bukkit.getServicesManager().load(EconomyService.class);
        if (economy == null) {
            getLogger().severe("未找到 EconomyService! 请确保 CharunEconomy 已启用");
            getPluginManager().disablePlugin(this);
            return;
        }

        saveDefaultConfig();
        reloadConfig();
        loadCatalog();

        var shopCmd = getCommand("shop");
        shopCmd.setExecutor((sender, label, args) -> {
            if (!(sender instanceof Player p)) {
                sender.sendMessage("仅玩家可打开商店界面");
                return true;
            }
            if (args.length >= 2 && "buy".equalsIgnoreCase(args[0])) {
                return handleBuyByName(p, args[1]);
            }
            openShopGui(p);
            return true;
        });
        shopCmd.setTabCompleter((s, c, a, args) -> {
            if (args.length == 1) return List.of("buy");
            if (args.length == 2 && "buy".equalsIgnoreCase(args[0])) {
                return catalog.values().stream().map(ShopItem::material).toList();
            }
            return List.of();
        });

        getCommand("sell").setExecutor((sender, label, args) -> {
            if (!(sender instanceof Player p)) {
                sender.sendMessage("仅玩家可使用 /sell");
                return true;
            }
            ItemStack held = p.getItemInMainHand();
            if (held.isEmpty()) {
                p.sendMessage("§c主手上没有物品");
                return true;
            }
            ShopItem entry = findByMaterial(held.name());
            if (entry == null || entry.sellPrice() <= 0) {
                p.sendMessage("§c商店当前不收购 " + held.name());
                return true;
            }
            double total = entry.sellPrice() * held.count();
            economy.deposit(p.getUniqueId(), total);
            p.setItemInMainHand(new ItemStack(0, 0));
            p.sendMessage("§a成功出售 §e" + held.count() + "x " + entry.display()
                    + " §a收入 §6" + economy.format(total));
            return true;
        });

        getLogger().info("SkyShop 已启用 (已挂接服务: " + economy.getClass().getSimpleName()
                + ", 商品数=" + catalog.size() + ")");
    }

    private void loadCatalog() {
        catalog.clear();
        YamlConfiguration itemsSec = getConfig().getConfigurationSection("items");
        if (itemsSec != null) {
            for (String key : itemsSec.getKeys(false)) {
                YamlConfiguration sec = itemsSec.getConfigurationSection(key);
                if (sec == null) continue;
                int slot = sec.getInt("slot", 10);
                String mat = sec.getString("material", key);
                int amount = Math.max(1, sec.getInt("amount", 1));
                double buy = sec.getDouble("buy", 50.0);
                double sell = sec.getDouble("sell", 10.0);
                String display = sec.getString("display", mat);
                catalog.put(slot, new ShopItem(slot, mat, amount, buy, sell, display));
            }
        }
        if (catalog.isEmpty()) {
            catalog.put(11, new ShopItem(11, "diamond", 1, 80.0, 20.0, "§b钻石"));
            catalog.put(13, new ShopItem(13, "iron_ingot", 8, 40.0, 4.0, "§f铁锭"));
            catalog.put(15, new ShopItem(15, "cooked_beef", 16, 24.0, 1.0, "§6熟牛排"));
        }
    }

    private ShopItem findByMaterial(String mat) {
        for (ShopItem s : catalog.values()) {
            if (s.material().equalsIgnoreCase(mat)) return s;
        }
        return null;
    }

    private boolean handleBuyByName(Player p, String mat) {
        ShopItem item = findByMaterial(mat);
        if (item == null) {
            p.sendMessage("§c商店没有售卖: " + mat);
            return true;
        }
        buyEntry(p, item);
        return true;
    }

    private void buyEntry(Player p, ShopItem item) {
        if (!economy.withdraw(p.getUniqueId(), item.buyPrice())) {
            p.sendMessage("§c余额不足! 需要 §6" + economy.format(item.buyPrice()));
            return;
        }
        p.giveItem(ItemStack.of(item.material(), item.amount()));
        p.sendMessage("§a购买成功: §e" + item.amount() + "x " + item.display()
                + " §7(剩余 §6" + economy.format(economy.getBalance(p.getUniqueId())) + "§7)");
    }

    private void openShopGui(Player p) {
        Inventory gui = getServer().createInventory(27, "§2§l系统商店 §7(余额: "
                + economy.format(economy.getBalance(p.getUniqueId())) + ")");
        gui.fill(Inventory.decor("black_stained_glass_pane", " "));

        for (ShopItem item : catalog.values()) {
            ItemStack icon = ItemStack.of(item.material(), item.amount());
            if (icon == null) continue;
            gui.setItem(item.slot(), icon.withMeta(new ItemMeta()
                    .setDisplayName(item.display())
                    .addLoreLine("§7购买 " + item.amount() + " 个: §6" + economy.format(item.buyPrice()))
                    .addLoreLine("§7单价回收: §e" + economy.format(item.sellPrice()))
                    .addLoreLine("§a▶ 点击购买")));
        }

        gui.onClick(ctx -> {
            if (!ctx.inMenuArea()) return;
            ctx.setCancelled(true);
            ShopItem clicked = catalog.get(ctx.getSlot());
            if (clicked != null) {
                buyEntry(ctx.getPlayer(), clicked);
                ctx.getPlayer().closeInventory();
            }
        });

        p.openInventory(gui);
    }
}
