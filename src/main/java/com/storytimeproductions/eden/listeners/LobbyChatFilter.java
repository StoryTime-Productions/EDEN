package com.storytimeproductions.eden.listeners;

import com.storytimeproductions.eden.Eden;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

/**
 * Silences global chat for players actively solving the EDEN puzzle. Unsolved lobby players are
 * removed from the viewer set of every chat message so only NPC dialogue reaches them. If an
 * unsolved lobby player tries to send chat, the message is cancelled and they receive a quiet
 * notice.
 */
public class LobbyChatFilter implements Listener {

  private final Eden plugin;

  public LobbyChatFilter(Eden plugin) {
    this.plugin = plugin;
  }

  @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
  public void onChat(AsyncChatEvent event) {
    Player sender = event.getPlayer();

    if (isLocked(sender)) {
      event.setCancelled(true);
      sender.sendMessage(
          Component.text("Chat is unavailable while solving the EDEN puzzle.")
              .color(NamedTextColor.GRAY));
      return;
    }

    event.viewers().removeIf(viewer -> viewer instanceof Player p && isLocked(p));
  }

  private boolean isLocked(Player player) {
    if (player.isOp()) return false;
    String lobby =
        plugin
            .getConfig()
            .getString(
                "settings.lobby-world",
                plugin.getConfig().getString("portal-trigger.world", "lobby"));
    return player.getWorld().getName().equals(lobby)
        && !plugin.getPuzzleManager().isPortalUnlocked(player);
  }
}
