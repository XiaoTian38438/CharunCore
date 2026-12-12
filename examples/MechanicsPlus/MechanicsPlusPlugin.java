package com.example.mechanics;

import com.CharunCore.server.plugin.Bukkit;
import com.CharunCore.server.plugin.Plugin;
import com.CharunCore.server.plugin.api.Block;
import com.CharunCore.server.plugin.api.Player;
import com.CharunCore.server.plugin.api.Vector;
import com.CharunCore.server.plugin.event.EventHandler;
import com.CharunCore.server.plugin.event.EventListener;
import com.CharunCore.server.plugin.event.events.BlockGrowEvent;
import com.CharunCore.server.plugin.event.events.FurnaceBurnEvent;
import com.CharunCore.server.plugin.event.events.FurnaceSmeltEvent;
import com.CharunCore.server.plugin.event.events.LeavesDecayEvent;
import com.CharunCore.server.plugin.event.events.PlayerSwapHandItemsEvent;
import com.CharunCore.server.plugin.event.events.PlayerToggleSneakEvent;
import com.CharunCore.server.plugin.scheduler.PluginRunnable;
import com.CharunCore.server.utils.BlockStateHelper;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 示例: 世界机制增强插件。
 * 演示新接入事件 (FurnaceBurn/FurnaceSmelt/BlockGrow/LeavesDecay/Sneak/SwapHand)、
 * Block/Location/Vector 操作、Messenger 插件通道与 PluginRunnable。
 */
public class MechanicsPlusPlugin extends Plugin implements EventListener {

    private static final String CHANNEL = "charun:mech";
    private boolean fastFurnace = true;
    private boolean dashBoost = true;
    private boolean preventLeavesDecay = false;
    private final Set<UUID> sneakingPlayers = ConcurrentHashMap.newKeySet();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        reloadConfig();
        fastFurnace = getConfig().getBoolean("fast-furnace", true);
        dashBoost = getConfig().getBoolean("sneak-swap-dash", true);
        preventLeavesDecay = getConfig().getBoolean("prevent-leaves-decay", false);

        registerEvents(this, this);

        Bukkit.getMessenger().registerOutgoingPluginChannel(this, CHANNEL);
        Bukkit.getMessenger().registerIncomingPluginChannel(this, CHANNEL, (ch, player, bytes) -> {
            String msg = new String(bytes, StandardCharsets.UTF_8);
            player.sendActionBar("§b[Mech] 收到客户端通道回执: " + msg);
        });

        var mechCmd = getCommand("mech");
        mechCmd.setExecutor((sender, label, args) -> {
            if (args.length >= 1 && "furnace".equalsIgnoreCase(args[0])) {
                fastFurnace = !fastFurnace;
                getConfig().set("fast-furnace", fastFurnace);
                saveConfig();
                sender.sendMessage("§a超级熔炉燃料翻倍: " + (fastFurnace ? "开" : "关"));
                return true;
            }
            if (args.length >= 1 && "dash".equalsIgnoreCase(args[0])) {
                dashBoost = !dashBoost;
                getConfig().set("sneak-swap-dash", dashBoost);
                saveConfig();
                sender.sendMessage("§a潜行切手冲刺: " + (dashBoost ? "开" : "关"));
                return true;
            }
            if (args.length >= 1 && "decay".equalsIgnoreCase(args[0])) {
                preventLeavesDecay = !preventLeavesDecay;
                getConfig().set("prevent-leaves-decay", preventLeavesDecay);
                saveConfig();
                sender.sendMessage("§a禁止树叶枯萎: " + (preventLeavesDecay ? "开" : "关"));
                return true;
            }
            if (args.length >= 1 && "scan".equalsIgnoreCase(args[0]) && sender instanceof Player p) {
                Block feet = p.getLocation().getBlock().getRelative(0, -1, 0);
                p.sendMessage("§e脚下方块: §f" + feet.getType()
                        + " §7(光照=" + feet.getRelative(0, 1, 0).getLightLevel() + ")");
                return true;
            }
            return false;
        });
        mechCmd.setTabCompleter((s, c, a, args) ->
                args.length == 1 ? List.of("furnace", "dash", "decay", "scan") : List.of());

        new PluginRunnable() {
            @Override public void run() {
                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (sneakingPlayers.contains(p.getUniqueId())) {
                        p.spawnParticle("flame", p.getX(), p.getY() + 0.2, p.getZ(), 2, 0.2, 0.1, 0.2, 0.01);
                    }
                }
            }
        }.runTaskTimer(this, 20L, 10L);

        getLogger().info("MechanicsPlus 已启用");
    }

    @EventHandler
    public void onBurn(FurnaceBurnEvent e) {
        if (fastFurnace) {
            e.setBurnTime(e.getBurnTime() * 2);
        }
    }

    @EventHandler
    public void onSmelt(FurnaceSmeltEvent e) {
        if ("raw_iron".equals(e.getSource())) {
            e.getX(); // 演示可扩展产出拦截或替换逻辑
        }
    }

    @EventHandler
    public void onGrow(BlockGrowEvent e) {
        String name = BlockStateHelper.getName(e.getNewStateId());
        if ("wheat".equals(name)) {
            String ageStr = BlockStateHelper.getProp(e.getNewStateId(), "age");
            if ("1".equals(ageStr)) {
                e.setNewStateId(BlockStateHelper.withProp(e.getNewStateId(), "age", "3"));
            }
        }
    }

    @EventHandler
    public void onLeavesDecay(LeavesDecayEvent e) {
        if (preventLeavesDecay) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onSneak(PlayerToggleSneakEvent e) {
        Player p = Player.wrap(e.getPlayer());
        if (p == null) return;
        if (e.isSneaking()) sneakingPlayers.add(p.getUniqueId());
        else sneakingPlayers.remove(p.getUniqueId());
    }

    @EventHandler
    public void onSwapHand(PlayerSwapHandItemsEvent e) {
        Player p = Player.wrap(e.getPlayer());
        if (p == null || !dashBoost || !p.isSneaking()) return;
        e.setCancelled(true);
        Vector dir = p.getDirection().normalize().multiply(1.1);
        p.setVelocity(dir.getX(), Math.max(0.35, dir.getY() + 0.25), dir.getZ());
        p.sendActionBar("§b⚡ 潜行冲刺!");
        p.playSound("minecraft:entity.breeze.wind_burst", 0.7f, 1.2f);
        p.sendPluginMessage(this, CHANNEL, "dash".getBytes(StandardCharsets.UTF_8));
    }
}
