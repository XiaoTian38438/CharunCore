package com.example.infoboard;

import com.CharunCore.server.plugin.Bukkit;
import com.CharunCore.server.plugin.Plugin;
import com.CharunCore.server.plugin.api.Objective;
import com.CharunCore.server.plugin.api.Player;
import com.CharunCore.server.plugin.api.Scoreboard;
import com.CharunCore.server.plugin.api.Team;
import com.CharunCore.server.plugin.event.EventHandler;
import com.CharunCore.server.plugin.event.EventListener;
import com.CharunCore.server.plugin.event.events.PlayerJoinEvent;
import com.CharunCore.server.plugin.event.events.PlayerQuitEvent;
import com.CharunCore.server.plugin.scheduler.PluginRunnable;

/**
 * 示例: 侧边栏信息板 + 队伍前缀 (使用 PluginRunnable + Bukkit 门面)。
 */
public class InfoBoardPlugin extends Plugin implements EventListener {

    private Scoreboard board;
    private Objective side;
    private Team adminTeam;

    @Override
    public void onEnable() {
        board = Bukkit.createScoreboard();
        side = board.createObjective("info", "§b§lCharunCore");
        adminTeam = board.createTeam("admin", "管理组");
        adminTeam.setColorCode('c');
        adminTeam.setPrefix("§c[管理] ");

        new PluginRunnable() {
            @Override public void run() {
                int online = getServer().getOnlineCount();
                long time = getServer().getDayTime();
                String clock = String.format("%02d:%02d", (time / 1000 + 6) % 24, (time % 1000) * 60 / 1000);
                side.setDisplayName("§b§lCharunCore");
                side.setScore("§e在线: §f" + online, 100);
                side.setScore("§e时间: §f" + clock, 90);
                side.setScore("§e天气: §f" + (getServer().isRaining() ? "雨天" : "晴天"), 80);
            }
        }.runTaskTimer(this, 20L, 20L);

        registerEvents(this, this);
        getLogger().info("InfoBoard 已启用");
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = Player.wrap(e.getPlayer());
        board.addViewer(p);
        side.display(p, Objective.SLOT_SIDEBAR);
        if (p.isOp()) adminTeam.addEntry(p.getName());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        side.removeScore(e.getPlayer().username);
    }
}
