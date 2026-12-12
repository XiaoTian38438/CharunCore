package com.example.economy;

import com.CharunCore.server.network.NetworkHandler;
import com.CharunCore.server.plugin.Bukkit;
import com.CharunCore.server.plugin.Plugin;
import com.CharunCore.server.plugin.api.OfflinePlayer;
import com.CharunCore.server.plugin.api.PersistentDataContainer;
import com.CharunCore.server.plugin.api.Player;
import com.CharunCore.server.plugin.event.EventHandler;
import com.CharunCore.server.plugin.event.EventListener;
import com.CharunCore.server.plugin.event.EventPriority;
import com.CharunCore.server.plugin.event.events.EntityDamageByEntityEvent;
import com.CharunCore.server.plugin.event.events.EntityDeathEvent;
import com.CharunCore.server.plugin.event.events.PlayerJoinEvent;
import com.CharunCore.server.plugin.service.ServicePriority;
import com.CharunCore.server.world.entity.MobEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 示例: 经济系统插件。
 * 演示 ServicesManager 服务注册、OfflinePlayer + PDC 持久化、YamlConfiguration 配置、
 * 多命令权限绑定与 TabCompleter、击杀怪物掉金币联动。
 */
public class EconomyPlugin extends Plugin implements EconomyService, EventListener {

    private static final String KEY_BALANCE = "economy.balance";

    private double startingBalance = 100.0;
    private double mobKillReward = 15.0;
    private String currency = "金币";
    private final Map<Integer, UUID> lastAttacker = new ConcurrentHashMap<>();

    @Override
    public void onLoad() {
        Bukkit.getServicesManager().register(EconomyService.class, this, this, ServicePriority.NORMAL);
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        reloadConfig();
        startingBalance = getConfig().getDouble("starting-balance", 100.0);
        mobKillReward = getConfig().getDouble("mob-kill-reward", 15.0);
        currency = getConfig().getString("currency-name", "金币");

        registerEvents(this, this);

        var balCmd = getCommand("balance");
        balCmd.setExecutor((sender, label, args) -> {
            OfflinePlayer target;
            if (args.length == 0) {
                if (!(sender instanceof Player p)) {
                    sender.sendMessage("用法: /balance <玩家名>");
                    return true;
                }
                target = OfflinePlayer.of(p.getUniqueId());
            } else {
                target = Bukkit.getOfflinePlayer(args[0]);
            }
            if (target == null) {
                sender.sendMessage("§c未找到玩家");
                return true;
            }
            sender.sendMessage("§e" + target.getName() + " 的余额: §6" + format(getBalance(target.getUniqueId())));
            return true;
        });
        balCmd.setTabCompleter((s, c, a, args) -> args.length == 1 ? onlineNames() : List.of());

        var payCmd = getCommand("pay");
        payCmd.setExecutor((sender, label, args) -> {
            if (!(sender instanceof Player p)) {
                sender.sendMessage("仅玩家可使用 /pay");
                return true;
            }
            if (args.length < 2) return false;
            Player target = Bukkit.getPlayer(args[0]);
            if (target == null) {
                p.sendMessage("§c玩家不在线: " + args[0]);
                return true;
            }
            if (target.getUniqueId().equals(p.getUniqueId())) {
                p.sendMessage("§c不能给自己转账");
                return true;
            }
            double amt;
            try { amt = Double.parseDouble(args[1]); } catch (NumberFormatException e) { return false; }
            if (amt <= 0 || !withdraw(p.getUniqueId(), amt)) {
                p.sendMessage("§c余额不足或金额非法");
                return true;
            }
            deposit(target.getUniqueId(), amt);
            p.sendMessage("§a成功向 §e" + target.getName() + " §a转账 §6" + format(amt));
            target.sendMessage("§a收到来自 §e" + p.getName() + " §a的转账 §6" + format(amt));
            return true;
        });
        payCmd.setTabCompleter((s, c, a, args) -> {
            if (args.length == 1) return onlineNames();
            if (args.length == 2) return List.of("10", "50", "100");
            return List.of();
        });

        var ecoCmd = getCommand("eco");
        ecoCmd.setExecutor((sender, label, args) -> {
            if (args.length < 3) return false;
            String op = args[0].toLowerCase();
            OfflinePlayer target = Bukkit.getOfflinePlayer(args[1]);
            if (target == null) {
                sender.sendMessage("§c玩家不存在");
                return true;
            }
            double amt;
            try { amt = Double.parseDouble(args[2]); } catch (NumberFormatException e) { return false; }
            switch (op) {
                case "give" -> {
                    deposit(target.getUniqueId(), amt);
                    sender.sendMessage("§a已给予 " + target.getName() + " " + format(amt));
                }
                case "take" -> {
                    withdraw(target.getUniqueId(), amt);
                    sender.sendMessage("§a已扣除 " + target.getName() + " " + format(amt));
                }
                case "set" -> {
                    setBalance(target.getUniqueId(), amt);
                    sender.sendMessage("§a已设置 " + target.getName() + " 余额为 " + format(amt));
                }
                default -> { return false; }
            }
            return true;
        });
        ecoCmd.setTabCompleter((s, c, a, args) -> {
            if (args.length == 1) return List.of("give", "take", "set");
            if (args.length == 2) return onlineNames();
            if (args.length == 3) return List.of("100", "500", "1000");
            return List.of();
        });

        getLogger().info("CharunEconomy 已启用, 注册了 EconomyService (起始余额=" + format(startingBalance) + ")");
    }

    private List<String> onlineNames() {
        List<String> out = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) out.add(p.getName());
        return out;
    }

    // ── EconomyService 实现 ─────────────────────────────────────────

    @Override public String currencyName() { return currency; }

    @Override public String format(double amount) {
        return String.format("%.2f %s", amount, currency);
    }

    @Override
    public double getBalance(UUID uuid) {
        if (uuid == null) return 0.0;
        OfflinePlayer op = Bukkit.getOfflinePlayer(uuid);
        PersistentDataContainer pdc = op.getPersistentDataContainer();
        if (!pdc.has(KEY_BALANCE)) return startingBalance;
        return pdc.getDouble(KEY_BALANCE, startingBalance);
    }

    @Override
    public double getBalance(String playerName) {
        OfflinePlayer op = Bukkit.getOfflinePlayer(playerName);
        return op == null ? 0.0 : getBalance(op.getUniqueId());
    }

    @Override
    public boolean has(UUID uuid, double amount) {
        return amount >= 0 && getBalance(uuid) >= amount;
    }

    @Override
    public boolean withdraw(UUID uuid, double amount) {
        if (amount < 0 || !has(uuid, amount)) return false;
        setBalance(uuid, getBalance(uuid) - amount);
        return true;
    }

    @Override
    public boolean deposit(UUID uuid, double amount) {
        if (amount < 0) return false;
        setBalance(uuid, getBalance(uuid) + amount);
        return true;
    }

    @Override
    public void setBalance(UUID uuid, double amount) {
        if (uuid == null) return;
        OfflinePlayer op = Bukkit.getOfflinePlayer(uuid);
        op.getPersistentDataContainer().setDouble(KEY_BALANCE, Math.max(0.0, amount));
        if (!op.isOnline()) op.saveData();
    }

    // ── 事件联动 ──────────────────────────────────────────────────

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = Player.wrap(e.getPlayer());
        if (p != null && !p.getPersistentDataContainer().has(KEY_BALANCE)) {
            setBalance(p.getUniqueId(), startingBalance);
            p.sendMessage("§a初始账户已开通, 当前余额: §6" + format(startingBalance));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamageByEntity(EntityDamageByEntityEvent e) {
        if (e.getEntity() instanceof MobEntity mob && e.getDamager() instanceof NetworkHandler killer) {
            lastAttacker.put(mob.id, killer.uuid);
        }
    }

    @EventHandler
    public void onMobDeath(EntityDeathEvent e) {
        if (e.getEntity() instanceof MobEntity mob) {
            UUID killerId = lastAttacker.remove(mob.id);
            if (killerId == null) return;
            Player p = Bukkit.getPlayer(killerId);
            if (p != null && mobKillReward > 0) {
                deposit(p.getUniqueId(), mobKillReward);
                p.sendActionBar("§6+ " + format(mobKillReward) + " §7(击杀 " + mob.entityName + ")");
            }
        }
    }
}
