package com.storytimeproductions.eden.listeners;

import com.storytimeproductions.eden.Eden;
import com.storytimeproductions.eden.items.EdenItem;
import com.storytimeproductions.eden.items.ItemRegistry;
import com.storytimeproductions.eden.puzzle.PuzzleManager;
import com.storytimeproductions.eden.sound.SoundEngine;
import java.util.List;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

/**
 * Allows adventure-mode players to break specific blocks configured in config.yml. The break is
 * per-player: the real block is never removed from the world. Instead, a fake {@link
 * org.bukkit.entity.Player#sendBlockChange} packet is sent to show air to only that player. Other
 * players continue to see the block intact. On relog, the fake break is re-applied for any block
 * the player has already used.
 */
public class AdventureBreakListener implements Listener {

  private final Eden plugin;

  public AdventureBreakListener(Eden plugin) {
    this.plugin = plugin;
  }

  @EventHandler(priority = EventPriority.HIGHEST)
  public void onBlockBreak(BlockBreakEvent event) {
    Player player = event.getPlayer();
    if (player.getGameMode() != GameMode.ADVENTURE) return;

    Block block = event.getBlock();
    BreakableBlockConfig cfg = findBreakable(block.getLocation());
    if (cfg == null) {
      // Cancel any block break not in the breakable-blocks config. The shovel's CanDestroy
      // tag allows initiating a dig on any gravel in adventure mode — we restrict it to the
      // one configured location.
      event.setCancelled(true);
      return;
    }

    // Always cancel — we never modify the real world block.
    event.setCancelled(true);

    PuzzleManager pm = plugin.getPuzzleManager();
    if (cfg.oneShot() && isHidden(player, pm, cfg)) {
      // Block visually reappeared (e.g. chunk resync) — re-hide it silently.
      sendFakeAir(player, block.getLocation());
      return;
    }

    // If this block requires a specific tool, verify the player is holding it.
    if (cfg.requiresTool() != null) {
      EdenItem required;
      try {
        required = EdenItem.valueOf(cfg.requiresTool());
      } catch (IllegalArgumentException e) {
        required = null;
      }
      if (required == null
          || plugin.getItemRegistry().identify(player.getInventory().getItemInMainHand())
              != required) {
        player.sendMessage(
            net.kyori.adventure.text.Component.text("  You need something to dig with.")
                .color(net.kyori.adventure.text.format.NamedTextColor.GRAY));
        return;
      }
    }

    // Send per-player fake break (next tick so it overrides Bukkit's cancel correction).
    Location breakLoc = block.getLocation();
    plugin.getServer().getScheduler().runTask(plugin, () -> sendFakeAir(player, breakLoc));

    plugin.getSoundEngine().playFor(player, cfg.sound(), 1.0f, 0.95f);

    if (cfg.givesItem() != null
        && !plugin.getPuzzleManager().hasReceivedItem(player, cfg.givesItem())) {
      ItemRegistry reg = plugin.getItemRegistry();
      try {
        EdenItem item = EdenItem.valueOf(cfg.givesItem());
        plugin.getPuzzleManager().markItemGiven(player, cfg.givesItem());
        player.getInventory().addItem(reg.create(item));
        player.sendMessage(
            net.kyori.adventure.text.Component.text("  [Found: " + item.getDisplayName() + "]")
                .color(net.kyori.adventure.text.format.NamedTextColor.GRAY));
        plugin.getSoundEngine().playFor(player, SoundEngine.INTERACT_PICKUP, 0.7f, 1.2f);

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
        plugin.getLogger().warning("Invalid gives-item for breakable block " + cfg.id());
      }
    }

    if (cfg.oneShot()) {
      pm.markBreakableUsed(player, cfg.id());
    }

    // Consume the required tool — it had one use left, so remove it.
    if (cfg.requiresTool() != null) {
      org.bukkit.inventory.ItemStack held = player.getInventory().getItemInMainHand();
      if (plugin.getItemRegistry().identify(held) != null) {
        player.getInventory().setItemInMainHand(null);
        player.playSound(
            player.getLocation(), Sound.ENTITY_ITEM_BREAK, SoundCategory.PLAYERS, 1.0f, 1.0f);
      }
    }
  }

  @EventHandler
  public void onPlayerJoin(PlayerJoinEvent event) {
    resyncBlocksForPlayer(event.getPlayer());
  }

  @EventHandler
  public void onPlayerRespawn(PlayerRespawnEvent event) {
    resyncBlocksForPlayer(event.getPlayer());
  }

  private void resyncBlocksForPlayer(Player player) {
    // Send block states at multiple intervals so chunk data (which can arrive late)
    // doesn't win the race and leave the player seeing the wrong block.
    for (long delay : new long[] {20L, 40L, 80L}) {
      plugin
          .getServer()
          .getScheduler()
          .runTaskLater(
              plugin,
              () -> {
                if (player.isOnline()) {
                  applyBreakableStates(player);
                  applyResetBlocks(player);
                  plugin.getActivationPanel().resyncDoorFor(player);
                }
              },
              delay);
    }
  }

  /**
   * Sends the correct per-player block state for every breakable block. If the block is considered
   * hidden for this player (used once, or the linked item has been received), fake AIR is sent;
   * otherwise the configured material is re-asserted so Paper's real-block correction never wins.
   */
  public void applyBreakableStates(Player player) {
    ConfigurationSection section = plugin.getConfig().getConfigurationSection("breakable-blocks");
    if (section == null) return;

    PuzzleManager pm = plugin.getPuzzleManager();
    for (String id : section.getKeys(false)) {
      ConfigurationSection entry = section.getConfigurationSection(id);
      if (entry == null) continue;

      List<?> loc = entry.getList("location");
      if (loc == null || loc.size() < 3) continue;

      String worldName =
          entry.getString("world", plugin.getConfig().getString("settings.lobby-world", "lobby"));
      World world = plugin.getServer().getWorld(worldName);
      if (world == null) continue;

      double x = ((Number) loc.get(0)).doubleValue();
      double y = ((Number) loc.get(1)).doubleValue();
      double z = ((Number) loc.get(2)).doubleValue();
      Location blockLoc = new Location(world, x, y, z);

      boolean hidden =
          pm.hasUsedBreakable(player, id)
              || (entry.getString("hidden-when-received") != null
                  && pm.hasReceivedItem(player, entry.getString("hidden-when-received")));

      if (hidden) {
        sendFakeAir(player, blockLoc);
      } else {
        String blockName = entry.getString("block", "");
        try {
          player.sendBlockChange(blockLoc, Material.valueOf(blockName).createBlockData());
        } catch (IllegalArgumentException ignored) {
        }
      }
    }
  }

  /**
   * Sends fake block-change packets for every block in every reset-block region, making them appear
   * as their configured material regardless of actual world state. Call on join and after a reset.
   */
  public void applyResetBlocks(Player player) {
    ConfigurationSection section = plugin.getConfig().getConfigurationSection("reset-blocks");
    if (section == null) return;

    for (String id : section.getKeys(false)) {
      ConfigurationSection entry = section.getConfigurationSection(id);
      if (entry == null) continue;

      String blockName = entry.getString("material", "");
      Material material;
      try {
        material = Material.valueOf(blockName);
      } catch (IllegalArgumentException e) {
        continue;
      }

      String worldName =
          entry.getString("world", plugin.getConfig().getString("settings.lobby-world", "lobby"));
      World world = plugin.getServer().getWorld(worldName);
      if (world == null) continue;

      List<?> from = entry.getList("from");
      List<?> to = entry.getList("to");
      if (from == null || from.size() < 3 || to == null || to.size() < 3) continue;

      int x1 = ((Number) from.get(0)).intValue(), x2 = ((Number) to.get(0)).intValue();
      int y1 = ((Number) from.get(1)).intValue(), y2 = ((Number) to.get(1)).intValue();
      int z1 = ((Number) from.get(2)).intValue(), z2 = ((Number) to.get(2)).intValue();

      for (int x = Math.min(x1, x2); x <= Math.max(x1, x2); x++) {
        for (int y = Math.min(y1, y2); y <= Math.max(y1, y2); y++) {
          for (int z = Math.min(z1, z2); z <= Math.max(z1, z2); z++) {
            player.sendBlockChange(new Location(world, x, y, z), material.createBlockData());
          }
        }
      }
    }
  }

  /**
   * Sends the configured block material back to {@code player} for every breakable block. Call
   * after a progress reset so the player can interact with the blocks again.
   */
  public void restoreRealBlocks(Player player) {
    ConfigurationSection section = plugin.getConfig().getConfigurationSection("breakable-blocks");
    if (section == null) return;

    for (String id : section.getKeys(false)) {
      ConfigurationSection entry = section.getConfigurationSection(id);
      if (entry == null) continue;

      List<?> loc = entry.getList("location");
      if (loc == null || loc.size() < 3) continue;

      String blockName = entry.getString("block", "");
      Material material;
      try {
        material = Material.valueOf(blockName);
      } catch (IllegalArgumentException e) {
        continue;
      }

      String worldName =
          entry.getString("world", plugin.getConfig().getString("settings.lobby-world", "lobby"));
      World world = plugin.getServer().getWorld(worldName);
      if (world == null) continue;

      double x = ((Number) loc.get(0)).doubleValue();
      double y = ((Number) loc.get(1)).doubleValue();
      double z = ((Number) loc.get(2)).doubleValue();
      player.sendBlockChange(new Location(world, x, y, z), material.createBlockData());
    }
  }

  /**
   * @deprecated Use {@link #applyBreakableStates(Player)} on join instead.
   */
  @Deprecated
  public void restoreFakeBreaks(Player player) {
    applyBreakableStates(player);
  }

  private void sendFakeAir(Player player, Location loc) {
    player.sendBlockChange(loc, Material.AIR.createBlockData());
  }

  private BreakableBlockConfig findBreakable(Location location) {
    ConfigurationSection section = plugin.getConfig().getConfigurationSection("breakable-blocks");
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

      String block = entry.getString("block", "");
      if (!location.getBlock().getType().name().equals(block)) continue;

      return new BreakableBlockConfig(
          id,
          entry.getString("gives-item"),
          entry.getString("sound", SoundEngine.INTERACT_DIG),
          entry.getBoolean("one-shot", true),
          entry.getString("requires-tool"),
          entry.getString("hidden-when-received"));
    }
    return null;
  }

  private boolean isHidden(Player player, PuzzleManager pm, BreakableBlockConfig cfg) {
    if (pm.hasUsedBreakable(player, cfg.id())) return true;
    return cfg.hiddenWhenReceived() != null && pm.hasReceivedItem(player, cfg.hiddenWhenReceived());
  }

  private record BreakableBlockConfig(
      String id,
      String givesItem,
      String sound,
      boolean oneShot,
      String requiresTool,
      String hiddenWhenReceived) {}
}
