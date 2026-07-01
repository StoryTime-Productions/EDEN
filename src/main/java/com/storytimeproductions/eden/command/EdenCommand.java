package com.storytimeproductions.eden.command;

import com.storytimeproductions.eden.Eden;
import com.storytimeproductions.eden.puzzle.CompassManager;
import com.storytimeproductions.eden.puzzle.PuzzleManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

/** Admin command for reloading EDEN, repositioning NPCs, and inspecting puzzle state. */
public class EdenCommand implements CommandExecutor {

  private final Eden plugin;

  public EdenCommand(Eden plugin) {
    this.plugin = plugin;
  }

  @Override
  public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
    if (!sender.hasPermission("eden.admin")) {
      sender.sendMessage(Component.text("No permission.").color(NamedTextColor.RED));
      return true;
    }

    if (sender instanceof Player playerSender) {
      String lobbyWorld =
          plugin
              .getConfig()
              .getString(
                  "settings.lobby-world",
                  plugin.getConfig().getString("portal-trigger.world", "lobby"));
      if (!playerSender.getWorld().getName().equals(lobbyWorld)) {
        sender.sendMessage(
            Component.text("[EDEN] This command can only be used in the lobby world.")
                .color(NamedTextColor.RED));
        return true;
      }
    }

    if (args.length == 0) {
      sendHelp(sender);
      return true;
    }

    return switch (args[0].toLowerCase()) {
      case "reload" -> handleReload(sender);
      case "setnpc" -> handleSetNpc(sender, args);
      case "setcompass" -> handleSetCompass(sender, args);
      case "setbunker" -> handleSetBunker(sender);
      case "setchest" -> handleSetChest(sender, args);
      case "spawnnpcs" -> handleSpawnNpcs(sender);
      case "puzzle" -> handlePuzzle(sender, args);
      case "reset" -> handleReset(sender, args);
      case "solve" -> handleSolve(sender, args);
      case "zone" -> handleZone(sender);
      case "spawndisplay" -> handleSpawnDisplay(sender);
      default -> {
        sendHelp(sender);
        yield true;
      }
    };
  }

  private boolean handleReload(CommandSender sender) {
    plugin.reloadConfig();
    plugin.getNpcManager().despawnAll();
    plugin.getNpcManager().loadNpcs();
    plugin.getNpcManager().spawnAll();
    plugin.getActivationPanel().reload();
    plugin.getCompassManager().reload();
    plugin.getBunkerRevealManager().reload();
    plugin.getCorridorDisplayManager().reload();
    sender.sendMessage(Component.text("[EDEN] Reloaded.").color(NamedTextColor.GREEN));
    return true;
  }

  private boolean handleSetNpc(CommandSender sender, String[] args) {
    if (!(sender instanceof Player player)) {
      sender.sendMessage(Component.text("Must be a player.").color(NamedTextColor.RED));
      return true;
    }
    if (args.length < 2) {
      sender.sendMessage(Component.text("Usage: /eden setnpc <id>").color(NamedTextColor.RED));
      return true;
    }
    String npcId = args[1].toLowerCase();
    if (plugin.getConfig().getConfigurationSection("npcs." + npcId) == null) {
      player.sendMessage(Component.text("[EDEN] Unknown NPC: " + npcId).color(NamedTextColor.RED));
      return true;
    }

    var loc = player.getLocation();
    plugin.getConfig().set("npcs." + npcId + ".x", loc.getX());
    plugin.getConfig().set("npcs." + npcId + ".y", loc.getY());
    plugin.getConfig().set("npcs." + npcId + ".z", loc.getZ());
    plugin.getConfig().set("npcs." + npcId + ".yaw", (double) loc.getYaw());
    plugin.getConfig().set("npcs." + npcId + ".world", loc.getWorld().getName());
    plugin.saveConfig();

    player.sendMessage(
        Component.text("[EDEN] Set position for NPC '" + npcId + "'.").color(NamedTextColor.GREEN));
    return true;
  }

  private boolean handleSetCompass(CommandSender sender, String[] args) {
    if (!(sender instanceof Player player)) {
      sender.sendMessage(Component.text("Must be a player.").color(NamedTextColor.RED));
      return true;
    }
    if (args.length < 2) {
      sender.sendMessage(
          Component.text("Usage: /eden setcompass <target-id>").color(NamedTextColor.RED));
      listCompassTargets(player);
      return true;
    }

    String targetId = args[1].toLowerCase();
    CompassManager cm = plugin.getCompassManager();
    if (!cm.setTargetPosition(targetId, player.getLocation())) {
      player.sendMessage(
          Component.text("[EDEN] Unknown compass target: " + targetId).color(NamedTextColor.RED));
      listCompassTargets(player);
      return true;
    }

    player.sendMessage(
        Component.text("[EDEN] Compass target '" + targetId + "' set to your position.")
            .color(NamedTextColor.GREEN));
    return true;
  }

  private void listCompassTargets(Player player) {
    player.sendMessage(Component.text("  Available targets:").color(NamedTextColor.GRAY));
    for (var t : plugin.getCompassManager().getTargets()) {
      player.sendMessage(
          Component.text("    " + t.id() + " — " + t.label()).color(NamedTextColor.GRAY));
    }
  }

  private boolean handleSetBunker(CommandSender sender) {
    if (!(sender instanceof Player player)) {
      sender.sendMessage(Component.text("Must be a player.").color(NamedTextColor.RED));
      return true;
    }
    if (!plugin.getBunkerRevealManager().setLocation(player.getLocation())) {
      player.sendMessage(
          Component.text("[EDEN] bunker-entrance section missing from config.")
              .color(NamedTextColor.RED));
      return true;
    }
    player.sendMessage(
        Component.text("[EDEN] Bunker entrance trapdoor set to your block position.")
            .color(NamedTextColor.GREEN));
    return true;
  }

  private boolean handleSetChest(CommandSender sender, String[] args) {
    if (!(sender instanceof Player player)) {
      sender.sendMessage(Component.text("Must be a player.").color(NamedTextColor.RED));
      return true;
    }
    if (args.length < 2) {
      sender.sendMessage(Component.text("Usage: /eden setchest <id>").color(NamedTextColor.RED));
      listChestIds(player);
      return true;
    }

    String id = args[1].toLowerCase();
    String base = "loot-chests." + id;
    if (!plugin.getConfig().isConfigurationSection(base)) {
      player.sendMessage(
          Component.text("[EDEN] Unknown loot chest: " + id).color(NamedTextColor.RED));
      listChestIds(player);
      return true;
    }

    Location loc = player.getTargetBlock(null, 5).getLocation();
    plugin
        .getConfig()
        .set(
            base + ".location",
            java.util.List.of(
                loc.getBlockX() + 0.5, (double) loc.getBlockY(), loc.getBlockZ() + 0.5));
    plugin.getConfig().set(base + ".world", player.getWorld().getName());
    plugin.saveConfig();

    player.sendMessage(
        Component.text("[EDEN] Loot chest '" + id + "' set to targeted block position.")
            .color(NamedTextColor.GREEN));
    return true;
  }

  private void listChestIds(Player player) {
    player.sendMessage(Component.text("  Available chest ids:").color(NamedTextColor.GRAY));
    org.bukkit.configuration.ConfigurationSection section =
        plugin.getConfig().getConfigurationSection("loot-chests");
    if (section == null) return;
    for (String id : section.getKeys(false)) {
      player.sendMessage(Component.text("    " + id).color(NamedTextColor.GRAY));
    }
  }

  private boolean handleSpawnNpcs(CommandSender sender) {
    plugin.getNpcManager().despawnAll();
    plugin.getNpcManager().loadNpcs();
    plugin.getNpcManager().spawnAll();
    sender.sendMessage(
        Component.text("[EDEN] NPCs respawned for all online players.")
            .color(NamedTextColor.GREEN));
    return true;
  }

  private boolean handlePuzzle(CommandSender sender, String[] args) {
    if (args.length < 2) {
      sender.sendMessage(Component.text("Usage: /eden puzzle <player>").color(NamedTextColor.RED));
      return true;
    }
    Player target = plugin.getServer().getPlayerExact(args[1]);
    if (target == null) {
      sender.sendMessage(
          Component.text("[EDEN] Player not found: " + args[1]).color(NamedTextColor.RED));
      return true;
    }

    PuzzleManager pm = plugin.getPuzzleManager();
    sender.sendMessage(
        Component.text("── EDEN Puzzle: " + target.getName() + " ──").color(NamedTextColor.GOLD));
    sender.sendMessage(
        Component.text("  Found clues: " + pm.clueCount(target) + "/3")
            .color(NamedTextColor.YELLOW));
    sender.sendMessage(
        Component.text("  Voss: " + pm.hasClue(target, "voss")).color(NamedTextColor.GRAY));
    sender.sendMessage(
        Component.text("  Reyes: " + pm.hasClue(target, "reyes")).color(NamedTextColor.GRAY));
    sender.sendMessage(
        Component.text("  Park: " + pm.hasClue(target, "park")).color(NamedTextColor.GRAY));
    sender.sendMessage(
        Component.text("  Panel solved: " + pm.isPanelSolved(target)).color(NamedTextColor.YELLOW));
    sender.sendMessage(
        Component.text("  Portal unlocked: " + pm.isPortalUnlocked(target))
            .color(NamedTextColor.YELLOW));
    return true;
  }

  private boolean handleReset(CommandSender sender, String[] args) {
    if (args.length < 2) {
      sender.sendMessage(Component.text("Usage: /eden reset <player>").color(NamedTextColor.RED));
      return true;
    }

    @SuppressWarnings("deprecation")
    org.bukkit.OfflinePlayer offline = plugin.getServer().getOfflinePlayer(args[1]);
    if (!offline.hasPlayedBefore() && !offline.isOnline()) {
      sender.sendMessage(
          Component.text("[EDEN] Player not found: " + args[1]).color(NamedTextColor.RED));
      return true;
    }

    plugin.getPuzzleManager().resetPlayer(offline.getUniqueId());

    Player online = offline.getPlayer();
    if (online != null) {
      // Strip all EDEN items from inventory
      org.bukkit.NamespacedKey stweaksItemKey =
          new org.bukkit.NamespacedKey("stweaks", "stweaks_item");
      for (int i = 0; i < online.getInventory().getSize(); i++) {
        ItemStack stack = online.getInventory().getItem(i);
        if (stack == null) continue;
        if (plugin.getItemRegistry().identify(stack) != null) {
          online.getInventory().setItem(i, null);
        } else if (stack.hasItemMeta()
            && stack
                .getItemMeta()
                .getPersistentDataContainer()
                .has(stweaksItemKey, org.bukkit.persistence.PersistentDataType.STRING)) {
          online.getInventory().setItem(i, null);
        }
      }
      // Reset any item in the cursor slot too
      ItemStack cursor = online.getItemOnCursor();
      if (cursor != null && plugin.getItemRegistry().identify(cursor) != null) {
        online.setItemOnCursor(null);
      }
      // Close the bunker trapdoor visually
      plugin.getBunkerRevealManager().closeFor(online);
      // Close the activation-panel iron door and re-apply cinematic
      plugin.getActivationPanel().closeDoorFor(online);
      plugin.getCorridorDisplayManager().hideFor(online);
      plugin.getCinematicManager().applyCinematic(online);
      // Restore all block states for this player (breakable blocks + reset-block regions)
      plugin.getAdventureBreakListener().restoreRealBlocks(online);
      plugin.getAdventureBreakListener().applyResetBlocks(online);
      online.sendMessage(
          Component.text("  Your EDEN progress has been reset.").color(NamedTextColor.GRAY));
    }

    sender.sendMessage(
        Component.text(
                "[EDEN] Reset progress for "
                    + offline.getName()
                    + (online == null ? " (offline — inventory not cleared)" : "")
                    + ".")
            .color(NamedTextColor.GREEN));
    return true;
  }

  private boolean handleSolve(CommandSender sender, String[] args) {
    if (args.length < 2) {
      sender.sendMessage(Component.text("Usage: /eden solve <player>").color(NamedTextColor.RED));
      return true;
    }

    Player target = plugin.getServer().getPlayerExact(args[1]);
    if (target == null) {
      sender.sendMessage(
          Component.text("[EDEN] Player must be online: " + args[1]).color(NamedTextColor.RED));
      return true;
    }

    PuzzleManager pm = plugin.getPuzzleManager();

    // Mark full puzzle completion
    pm.markClueFound(target, "voss");
    pm.markClueFound(target, "reyes");
    pm.markClueFound(target, "park");
    for (com.storytimeproductions.eden.items.EdenItem item :
        com.storytimeproductions.eden.items.EdenItem.values()) {
      pm.markItemGiven(target, item.name());
    }
    pm.completeExchange(target, "cj_flame");
    pm.markBreakableUsed(target, "truck-rubble");
    pm.markPanelSolved(target);
    pm.unlockPortal(target);

    // Remove cinematic
    plugin.getCinematicManager().removeCinematic(target);
    plugin.getCinematicManager().removeStEdenPack(target);

    // Strip EDEN and STweaks items from inventory
    NamespacedKey stweaksItemKey = new NamespacedKey("stweaks", "stweaks_item");
    for (int i = 0; i < target.getInventory().getSize(); i++) {
      ItemStack stack = target.getInventory().getItem(i);
      if (stack == null) continue;
      if (plugin.getItemRegistry().identify(stack) != null) {
        target.getInventory().setItem(i, null);
      } else if (stack.hasItemMeta()
          && stack
              .getItemMeta()
              .getPersistentDataContainer()
              .has(stweaksItemKey, PersistentDataType.STRING)) {
        target.getInventory().setItem(i, null);
      }
    }
    ItemStack cursor = target.getItemOnCursor();
    if (cursor != null && plugin.getItemRegistry().identify(cursor) != null) {
      target.setItemOnCursor(null);
    }

    // Give StoryTime Guide (slot 3) and Threshold Key (slot 5)
    target.getInventory().setItem(3, createGuideBook(stweaksItemKey));
    target.getInventory().setItem(5, createThresholdKey(stweaksItemKey));

    // Sync visual state
    plugin.getAdventureBreakListener().applyBreakableStates(target);
    plugin.getActivationPanel().resyncDoorFor(target);
    plugin.getBunkerRevealManager().syncStateFor(target);
    plugin.getCorridorDisplayManager().showFor(target);

    // Restore full visibility with other players
    for (Player other : plugin.getServer().getOnlinePlayers()) {
      if (other.equals(target)) continue;
      target.showPlayer(plugin, other);
      other.showPlayer(plugin, target);
    }

    target.sendMessage(
        Component.text("  Your EDEN progress has been set to solved.").color(NamedTextColor.GRAY));
    sender.sendMessage(
        Component.text("[EDEN] Solved progress for " + target.getName() + ".")
            .color(NamedTextColor.GREEN));
    return true;
  }

  private ItemStack createGuideBook(NamespacedKey itemKey) {
    ItemStack stack = new ItemStack(Material.BOOK);
    ItemMeta meta = stack.getItemMeta();
    meta.displayName(
        Component.text("StoryTime Guide")
            .color(NamedTextColor.WHITE)
            .decoration(TextDecoration.ITALIC, false));
    meta.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, "GUIDE_BOOK");
    stack.setItemMeta(meta);
    return stack;
  }

  private ItemStack createThresholdKey(NamespacedKey itemKey) {
    ItemStack stack = new ItemStack(Material.CLOCK);
    ItemMeta meta = stack.getItemMeta();
    meta.displayName(
        Component.text("Threshold Key")
            .color(NamedTextColor.WHITE)
            .decoration(TextDecoration.ITALIC, false));
    meta.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, "THRESHOLD_KEY");
    stack.setItemMeta(meta);
    return stack;
  }

  private boolean handleZone(CommandSender sender) {
    if (!(sender instanceof Player player)) {
      sender.sendMessage(Component.text("Must be a player.").color(NamedTextColor.RED));
      return true;
    }
    var loc = player.getLocation();
    String zone = plugin.getZoneAmbientListener().detectZonePublic(loc);
    sender.sendMessage(
        Component.text(
                String.format(
                    "[EDEN] Zone: %s  |  x=%.1f y=%.1f z=%.1f",
                    zone == null ? "none" : zone, loc.getX(), loc.getY(), loc.getZ()))
            .color(NamedTextColor.AQUA));
    return true;
  }

  private boolean handleSpawnDisplay(CommandSender sender) {
    if (!(sender instanceof Player player)) {
      sender.sendMessage(Component.text("Must be a player.").color(NamedTextColor.RED));
      return true;
    }

    ItemStack held = player.getInventory().getItemInMainHand();
    if (held.getType().isAir()) {
      player.sendMessage(
          Component.text("[EDEN] Hold an item to use as the display.").color(NamedTextColor.RED));
      return true;
    }

    Location loc = player.getLocation().add(0, 1.5, 0);
    plugin.getCorridorDisplayManager().setDisplay(loc, held);

    player.sendMessage(
        Component.text("[EDEN] Corridor display saved and spawned.").color(NamedTextColor.GREEN));
    return true;
  }

  private void sendHelp(CommandSender sender) {
    sender.sendMessage(Component.text("── EDEN Commands ──").color(NamedTextColor.GOLD));
    sender.sendMessage(
        Component.text("  /eden reload")
            .color(NamedTextColor.YELLOW)
            .append(
                Component.text(" — reload config and respawn NPCs").color(NamedTextColor.GRAY)));
    sender.sendMessage(
        Component.text("  /eden setnpc <id>")
            .color(NamedTextColor.YELLOW)
            .append(
                Component.text(" — set NPC position to your location").color(NamedTextColor.GRAY)));
    sender.sendMessage(
        Component.text("  /eden setcompass <id>")
            .color(NamedTextColor.YELLOW)
            .append(
                Component.text(" — set compass target position to your location")
                    .color(NamedTextColor.GRAY)));
    sender.sendMessage(
        Component.text("  /eden setbunker")
            .color(NamedTextColor.YELLOW)
            .append(
                Component.text(" — set bunker entrance trapdoor to your block position")
                    .color(NamedTextColor.GRAY)));
    sender.sendMessage(
        Component.text("  /eden setchest <id>")
            .color(NamedTextColor.YELLOW)
            .append(
                Component.text(" — set loot chest location to your targeted block")
                    .color(NamedTextColor.GRAY)));
    sender.sendMessage(
        Component.text("  /eden spawnnpcs")
            .color(NamedTextColor.YELLOW)
            .append(Component.text(" — force-respawn all NPCs").color(NamedTextColor.GRAY)));
    sender.sendMessage(
        Component.text("  /eden puzzle <player>")
            .color(NamedTextColor.YELLOW)
            .append(
                Component.text(" — inspect a player's puzzle progress")
                    .color(NamedTextColor.GRAY)));
    sender.sendMessage(
        Component.text("  /eden reset <player>")
            .color(NamedTextColor.YELLOW)
            .append(
                Component.text(" — reset a player's puzzle progress and EDEN items")
                    .color(NamedTextColor.GRAY)));
    sender.sendMessage(
        Component.text("  /eden solve <player>")
            .color(NamedTextColor.YELLOW)
            .append(
                Component.text(" — skip a player to solved state with guide and key")
                    .color(NamedTextColor.GRAY)));
    sender.sendMessage(
        Component.text("  /eden zone")
            .color(NamedTextColor.YELLOW)
            .append(
                Component.text(" — show your current ambient zone").color(NamedTextColor.GRAY)));
    sender.sendMessage(
        Component.text("  /eden spawndisplay")
            .color(NamedTextColor.YELLOW)
            .append(
                Component.text(" — spawn rotating/bobbing display of held item")
                    .color(NamedTextColor.GRAY)));
  }
}
