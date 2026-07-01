package com.storytimeproductions.eden.dialogue;

import com.storytimeproductions.eden.Eden;
import com.storytimeproductions.eden.items.EdenItem;
import com.storytimeproductions.eden.items.ItemRegistry;
import com.storytimeproductions.eden.npc.EdenNpc;
import com.storytimeproductions.eden.puzzle.PuzzleManager;
import com.storytimeproductions.eden.sound.SoundEngine;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * Loads NPC dialogue from config and handles per-player dialogue delivery. Lines are sent one at a
 * time with configurable delays to simulate natural conversation pacing.
 */
public class DialogueManager {

  private static final Random RNG = new Random();

  private final Eden plugin;
  private final Set<UUID> activeDialogue = new HashSet<>();

  public DialogueManager(Eden plugin) {
    this.plugin = plugin;
  }

  /**
   * Trigger an NPC interaction for a player. Checks for available item exchanges first, then
   * advances the NPC's dialogue stage.
   */
  public void trigger(Player player, EdenNpc npc) {
    if (activeDialogue.contains(player.getUniqueId())) return;
    if (plugin.getPuzzleManager().isPanelSolved(player)) return;

    PuzzleManager pm = plugin.getPuzzleManager();
    ItemRegistry reg = plugin.getItemRegistry();
    ConfigurationSection npcCfg = plugin.getConfig().getConfigurationSection("npcs." + npc.id());
    if (npcCfg == null) return;

    // Check exchanges first
    List<?> exchanges = npcCfg.getList("exchanges");
    if (exchanges != null) {
      for (Object obj : exchanges) {
        if (!(obj instanceof java.util.Map<?, ?> map)) continue;
        String exchangeId = (String) map.get("id");
        if (pm.hasCompletedExchange(player, exchangeId)) continue;

        if (isExchangeAvailable(player, map, pm)) {
          handleExchange(player, npc, map, exchangeId);
          return;
        }
      }
    }

    // Play dialogue stage
    List<?> stages = npcCfg.getList("stages");
    if (stages == null || stages.isEmpty()) return;

    int currentStage = pm.getNpcStage(player, npc.id());
    Object stageObj = stages.get(Math.min(currentStage, stages.size() - 1));
    if (!(stageObj instanceof java.util.Map<?, ?> stage)) return;

    List<DialogueLine> allLines = parseLines(stage);
    List<DialogueLine> lines =
        Boolean.TRUE.equals(stage.get("random")) && !allLines.isEmpty()
            ? List.of(allLines.get(RNG.nextInt(allLines.size())))
            : allLines;
    String givesItem = (String) stage.get("gives-item");
    int delay = stage.get("line-delay-ticks") instanceof Integer i ? i : 70;

    // Only show the indicator when there are multiple stages to navigate.
    String stageLabel =
        stages.size() > 1
            ? "[" + (Math.min(currentStage, stages.size() - 1) + 1) + "/" + stages.size() + "]"
            : null;

    playDialogue(
        player,
        npc,
        lines,
        delay,
        stageLabel,
        () -> {
          if (givesItem != null) giveItem(player, givesItem, reg);
          pm.advanceNpcStage(player, npc.id(), stages.size());
        });
  }

  private boolean isExchangeAvailable(Player player, java.util.Map<?, ?> map, PuzzleManager pm) {
    String requiresItem = (String) map.get("requires-item");
    String triggerCondition = (String) map.get("trigger-condition");

    if (requiresItem != null) {
      try {
        EdenItem required = EdenItem.valueOf(requiresItem);
        return plugin.getItemRegistry().isHolding(player, required);
      } catch (IllegalArgumentException e) {
        return false;
      }
    }

    if ("has-any-clue".equals(triggerCondition)) {
      return plugin.getPuzzleManager().clueCount(player) >= 1;
    }
    if ("has-two-clues".equals(triggerCondition)) {
      return plugin.getPuzzleManager().clueCount(player) >= 2;
    }
    return false;
  }

  private void handleExchange(
      Player player, EdenNpc npc, java.util.Map<?, ?> map, String exchangeId) {
    String givesItem = (String) map.get("gives-item");
    String requiresItem = (String) map.get("requires-item");
    List<DialogueLine> lines = parseLines(map);
    int delay = map.get("line-delay-ticks") instanceof Integer i ? i : 70;

    playDialogue(
        player,
        npc,
        lines,
        delay,
        null,
        () -> {
          if (requiresItem != null) removeRequiredItem(player, requiresItem);
          if (givesItem != null) giveItem(player, givesItem, plugin.getItemRegistry());
          plugin.getPuzzleManager().completeExchange(player, exchangeId);
        });
  }

  private void removeRequiredItem(Player player, String itemKey) {
    try {
      EdenItem type = EdenItem.valueOf(itemKey);
      for (int i = 0; i < player.getInventory().getSize(); i++) {
        ItemStack stack = player.getInventory().getItem(i);
        if (plugin.getItemRegistry().identify(stack) == type) {
          player.getInventory().setItem(i, null);
          return;
        }
      }
    } catch (IllegalArgumentException e) {
      plugin.getLogger().warning("Unknown EdenItem in exchange requires-item: " + itemKey);
    }
  }

  /** Delivers dialogue lines to a player with per-line delays and runs a callback on completion. */
  public void playDialogue(
      Player player,
      EdenNpc npc,
      List<DialogueLine> lines,
      int baseDelay,
      String stageLabel,
      Runnable onComplete) {
    activeDialogue.add(player.getUniqueId());
    plugin.getNpcManager().setNpcNameTagForPlayer(player, npc, npc.displayName() + " 💬", false);
    sendDivider(player, npc, stageLabel);

    // Pre-compute a natural delay for each line so timing varies with content.
    long[] delays = new long[lines.size()];
    for (int i = 0; i < lines.size(); i++) {
      delays[i] = naturalDelay(lines.get(i).text(), baseDelay);
    }

    long totalTicks = 0;
    for (long d : delays) totalTicks += d;
    plugin.getNpcManager().startSpeakingAnimation(npc, 2L + totalTicks + 20L, player);

    long cursor = 2L;
    for (int i = 0; i < lines.size(); i++) {
      final String text = lines.get(i).text();
      final long sendAt = cursor;
      plugin
          .getServer()
          .getScheduler()
          .runTaskLater(
              plugin,
              () -> {
                if (!player.isOnline()) return;
                player.sendMessage(
                    Component.text("  ").append(Component.text(text).color(NamedTextColor.WHITE)));
                player.sendMessage(Component.empty());
              },
              sendAt);
      cursor += delays[i];
    }

    final long completionTick = cursor;
    plugin
        .getServer()
        .getScheduler()
        .runTaskLater(
            plugin,
            () -> {
              activeDialogue.remove(player.getUniqueId());
              if (player.isOnline()) {
                plugin.getNpcManager().setNpcNameTagForPlayer(player, npc, npc.displayName(), true);
                if (onComplete != null) onComplete.run();
              }
            },
            completionTick);
  }

  /**
   * Returns a tick delay for showing the next line after {@code text}, scaled by punctuation and
   * length so pauses feel grammatically motivated rather than uniform.
   */
  private long naturalDelay(String text, int base) {
    String t = text.trim();

    // Punctuation bonus — mirrors natural speech pauses
    int bonus;
    if (t.endsWith("...")) {
      bonus = 22; // trailing off — longest pause
    } else if (t.endsWith("?") || t.endsWith("!")) {
      bonus = 12; // emphasis beat
    } else if (t.endsWith(".")) {
      bonus = 10; // sentence end
    } else if (t.endsWith(",")) {
      bonus = -6; // breath only, keep moving
    } else {
      bonus = 0;
    }

    // Longer lines need more reading time (~1 tick per 10 chars beyond 40)
    int extra = Math.max(0, (t.length() - 40) / 10);

    // ±15 % random variance so consecutive lines never feel metronomic
    double variance = 0.85 + RNG.nextDouble() * 0.30;

    return Math.max(25L, Math.round((base + bonus + extra) * variance));
  }

  private void sendDivider(Player player, EdenNpc npc, String stageLabel) {
    TextColor nameColor = resolveColor(npc.nameColor());
    player.sendMessage(Component.empty());
    Component header =
        Component.text("  ✦ ")
            .color(nameColor)
            .append(Component.text(npc.displayName()).color(nameColor));
    if (stageLabel != null) {
      header =
          header
              .append(Component.text("  ").color(nameColor))
              .append(Component.text(stageLabel).color(NamedTextColor.GRAY));
    }
    player.sendMessage(header);
  }

  private List<DialogueLine> parseLines(java.util.Map<?, ?> stage) {
    Object raw = stage.get("lines");
    List<DialogueLine> result = new ArrayList<>();
    if (raw instanceof List<?> list) {
      for (Object o : list) {
        if (o instanceof String s) result.add(new DialogueLine(s));
      }
    }
    return result;
  }

  private void giveItem(Player player, String itemKey, ItemRegistry reg) {
    if (plugin.getPuzzleManager().hasReceivedItem(player, itemKey)) return;
    try {
      EdenItem type = EdenItem.valueOf(itemKey);
      plugin.getPuzzleManager().markItemGiven(player, itemKey);
      player.getInventory().addItem(reg.create(type));
      plugin.getSoundEngine().playFor(player, SoundEngine.INTERACT_PICKUP);
      player.sendMessage(
          Component.text("  [")
              .color(NamedTextColor.DARK_GRAY)
              .append(Component.text("Received: ").color(NamedTextColor.GRAY))
              .append(Component.text(type.getDisplayName()).color(NamedTextColor.WHITE))
              .append(Component.text("]").color(NamedTextColor.DARK_GRAY)));

      String clueId = clueIdForItem(type);
      if (clueId != null) {
        plugin.getPuzzleManager().markClueFound(player, clueId);
        plugin.getBunkerRevealManager().checkAndReveal(player);
      }
    } catch (IllegalArgumentException e) {
      plugin.getLogger().warning("Unknown EdenItem in dialogue config: " + itemKey);
    }
  }

  private static String clueIdForItem(EdenItem type) {
    return switch (type) {
      case VOSS_LEAF -> "voss";
      case REYES_FLAME -> "reyes";
      case PARK_WAVE -> "park";
      default -> null;
    };
  }

  private TextColor resolveColor(String name) {
    NamedTextColor color = NamedTextColor.NAMES.value(name.toLowerCase().replace('_', '-'));
    return color != null ? color : NamedTextColor.GOLD;
  }

  public boolean isInDialogue(UUID uuid) {
    return activeDialogue.contains(uuid);
  }
}
