package com.example.guard;

import com.CharunCore.server.plugin.Plugin;
import com.CharunCore.server.plugin.api.ItemMeta;
import com.CharunCore.server.plugin.api.ItemStack;
import com.CharunCore.server.plugin.api.Player;
import com.CharunCore.server.plugin.event.EventHandler;
import com.CharunCore.server.plugin.event.EventListener;
import com.CharunCore.server.plugin.event.EventPriority;
import com.CharunCore.server.plugin.event.events.BlockBreakEvent;
import com.CharunCore.server.plugin.event.events.BlockBurnEvent;
import com.CharunCore.server.plugin.event.events.EntityExplodeEvent;
import com.CharunCore.server.plugin.event.events.PlayerJoinEvent;

import java.util.List;

/**
 * 示例: 服务器保护 (对标 Paper YamlConfiguration + 权限节点 + getCommand + TabCompleter)。
 */
public class GuardPlugin extends Plugin implements EventListener {

    private int spawnRadius = 32;
    private boolean noExplosions = true;
    private boolean noFireSpread = true;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        reloadConfig();
        spawnRadius = getConfig().getInt("spawn-radius", 32);
        noExplosions = getConfig().getBoolean("no-explosions", true);
        noFireSpread = getConfig().getBoolean("no-fire-spread", true);

        registerEvents(this, this);

        var cmd = getCommand("guard");
        cmd.setExecutor((s, label, args) -> {
            if (args.length >= 2 && args[0].equalsIgnoreCase("radius")) {
                try {
                    spawnRadius = Math.max(0, Integer.parseInt(args[1]));
                    getConfig().set("spawn-radius", spawnRadius);
                    saveConfig();
                    s.sendMessage("§a出生点保护区半径: " + spawnRadius);
                    return true;
                } catch (NumberFormatException ignored) {}
            }
            if (args.length >= 1 && args[0].equalsIgnoreCase("explosions")) {
                noExplosions = !noExplosions;
                getConfig().set("no-explosions", noExplosions);
                saveConfig();
                s.sendMessage("§a防爆: " + (noExplosions ? "开" : "关"));
                return true;
            }
            if (args.length >= 1 && args[0].equalsIgnoreCase("firespread")) {
                noFireSpread = !noFireSpread;
                getConfig().set("no-fire-spread", noFireSpread);
                saveConfig();
                s.sendMessage("§a防火蔓延: " + (noFireSpread ? "开" : "关"));
                return true;
            }
            return false;
        });
        cmd.setTabCompleter((s, c, alias, args) -> {
            if (args.length == 1) return List.of("radius", "explosions", "firespread");
            if (args.length == 2 && "radius".equalsIgnoreCase(args[0])) return List.of("16", "32", "64", "128");
            return List.of();
        });

        getLogger().info("Guard 已启用 (radius=" + spawnRadius + ")");
    }

    private boolean inSpawnArea(int x, int z) {
        return Math.abs(x) <= spawnRadius && Math.abs(z) <= spawnRadius;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (inSpawnArea(e.getX(), e.getZ())) {
            Player p = Player.wrap(e.getPlayer());
            if (p != null && (p.hasPermission("guard.bypass") || p.isOp())) {
                ItemStack held = p.getItemInMainHand();
                if (!held.isEmpty() && "golden_axe".equals(held.name())) return;
            }
            e.setCancelled(true);
            if (p != null) p.sendActionBar("§c出生点保护区, 无法破坏");
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        if (noExplosions) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBurn(BlockBurnEvent e) {
        if (noFireSpread || inSpawnArea(e.getX(), e.getZ())) e.setCancelled(true);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = Player.wrap(e.getPlayer());
        if (p != null && p.hasPermission("guard.admin") && !p.getPersistentDataContainer().getBoolean("guard.wand", false)) {
            p.getPersistentDataContainer().setBoolean("guard.wand", true);
            p.giveItem(ItemStack.of("golden_axe", 1).withMeta(
                    new ItemMeta()
                            .setDisplayName("§a保护魔杖")
                            .addLoreLine("§7在出生点保护区手持可破坏方块")));
        }
    }
}
