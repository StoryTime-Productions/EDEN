package com.storytimeproductions.eden.listeners;

import com.storytimeproductions.eden.Eden;
import com.storytimeproductions.eden.items.EdenItem;
import com.storytimeproductions.eden.items.ItemRegistry;
import com.storytimeproductions.eden.sound.SoundEngine;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;

/**
 * Allows adventure-mode players to "loot" specific chests configured in config.yml. On
 * right-clicking a configured chest, the player receives the configured EDEN item once (guarded by
 * PuzzleManager's given-items tracking). The chest inventory is never opened — the item is given
 * directly to the player, consistent with the breakable-block UX.
 *
 * <p>We cancel {@link PlayerInteractEvent} to prevent the chest GUI from opening. Paper sends a
 * BlockUpdate for the face-adjacent block on cancellation, so we immediately re-send all fake block
 * states ({@link AdventureBreakListener#applyBreakableStates}) on the next tick to override it.
 */
public class LootChestListener implements Listener {

  private final Eden plugin;
  // Guards against the same player triggering onInteract twice in the same tick.
  private final Set<UUID> cooldown = new HashSet<>();

  public LootChestListener(Eden plugin) {
    this.plugin = plugin;
  }

  @EventHandler(priority = EventPriority.HIGH)
  public void onInteract(PlayerInteractEvent event) {
    if (event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
    if (event.getHand() != EquipmentSlot.HAND) return;

    Player player = event.getPlayer();
    if (player.getGameMode() != GameMode.ADVENTURE) return;

    Block block = event.getClickedBlock();
    if (block == null) return;
    if (block.getType() != Material.CHEST && block.getType() != Material.TRAPPED_CHEST) return;

    LootChestConfig cfg = findChest(block.getLocation());
    if (cfg == null) return;

    // Prevent the chest GUI from opening.
    event.setCancelled(true);

    // Guard against Paper firing the event twice in the same tick for one right-click
    if (!cooldown.add(player.getUniqueId())) return;

    // Paper sends a BlockUpdate for the face-adjacent block when an interact is cancelled.
    // Re-send all fake block states next tick so any overwritten fake-AIR is restored.
    plugin
        .getServer()
        .getScheduler()
        .runTask(
            plugin,
            () -> {
              cooldown.remove(player.getUniqueId());
              if (player.isOnline()) {
                plugin.getAdventureBreakListener().applyBreakableStates(player);
                plugin.getAdventureBreakListener().applyResetBlocks(player);
              }
            });

    if (plugin.getPuzzleManager().hasReceivedItem(player, cfg.givesItem())) {
      player.sendMessage(
          net.kyori.adventure.text.Component.text("  Already found everything here.")
              .color(net.kyori.adventure.text.format.NamedTextColor.GRAY));
      return;
    }

    ItemRegistry reg = plugin.getItemRegistry();
    try {
      EdenItem item = EdenItem.valueOf(cfg.givesItem());
      plugin.getPuzzleManager().markItemGiven(player, cfg.givesItem());
      player.getInventory().addItem(reg.create(item));
      player.sendMessage(
          net.kyori.adventure.text.Component.text("  [Found: " + item.getDisplayName() + "]")
              .color(net.kyori.adventure.text.format.NamedTextColor.GRAY));
      plugin.getSoundEngine().playFor(player, cfg.sound(), 0.9f, 1.0f);
      plugin.getSoundEngine().playFor(player, SoundEngine.INTERACT_PICKUP, 0.7f, 1.2f);

      // Mark clue if this item is a clue symbol
      String clueId =
          switch (item) {
            case VOSS_LEAF -> "voss";
            case REYES_FLAME -> "reyes";
            case PARK_WAVE -> "park";
            default -> null;
          };
      if (clueId != null) {
        plugin.getPuzzleManager().markClueFound(player, clueId);
        plugin.getBunkerRevealManager().checkAndReveal(player);
      }
    } catch (IllegalArgumentException e) {
      plugin.getLogger().warning("Invalid gives-item for loot chest " + cfg.id());
    }
  }

  private LootChestConfig findChest(Location location) {
    ConfigurationSection section = plugin.getConfig().getConfigurationSection("loot-chests");
    if (section == null) return null;

    for (String id : section.getKeys(false)) {
      ConfigurationSection entry = section.getConfigurationSection(id);
      if (entry == null) continue;

      List<?> loc = entry.getList("location");
      if (loc == null || loc.size() < 3) continue;
      String world =
          entry.getString("world", plugin.getConfig().getString("settings.lobby-world", "lobby"));

      double x = ((Number) loc.get(0)).doubleValue();
      double y = ((Number) loc.get(1)).doubleValue();
      double z = ((Number) loc.get(2)).doubleValue();

      if (location.getWorld() == null) continue;
      if (!location.getWorld().getName().equals(world)) continue;
      if (Math.abs(location.getX() - x) > 0.5) continue;
      if (Math.abs(location.getY() - y) > 0.5) continue;
      if (Math.abs(location.getZ() - z) > 0.5) continue;

      return new LootChestConfig(
          id, entry.getString("gives-item"), entry.getString("sound", SoundEngine.INTERACT_DOGTAG));
    }
    return null;
  }

  private record LootChestConfig(String id, String givesItem, String sound) {}
}
