package com.storytimeproductions.eden;

import com.storytimeproductions.eden.command.EdenCommand;
import com.storytimeproductions.eden.dialogue.DialogueManager;
import com.storytimeproductions.eden.items.ItemRegistry;
import com.storytimeproductions.eden.listeners.AdventureBreakListener;
import com.storytimeproductions.eden.listeners.LobbyChatFilter;
import com.storytimeproductions.eden.listeners.LobbyInventoryGuard;
import com.storytimeproductions.eden.listeners.LobbyVisibilityListener;
import com.storytimeproductions.eden.listeners.LootChestListener;
import com.storytimeproductions.eden.listeners.PanelInteractListener;
import com.storytimeproductions.eden.listeners.ZoneAmbientListener;
import com.storytimeproductions.eden.npc.NpcManager;
import com.storytimeproductions.eden.puzzle.ActivationPanel;
import com.storytimeproductions.eden.puzzle.BunkerRevealManager;
import com.storytimeproductions.eden.puzzle.CinematicManager;
import com.storytimeproductions.eden.puzzle.CompassManager;
import com.storytimeproductions.eden.puzzle.CorridorDisplayManager;
import com.storytimeproductions.eden.puzzle.PortalEntryManager;
import com.storytimeproductions.eden.puzzle.PuzzleManager;
import com.storytimeproductions.eden.sound.SoundEngine;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import org.bukkit.GameRules;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * EDEN — Lobby Narrative Engine for The Threshold. Manages fake player NPCs, NPC dialogue, custom
 * item creation, per-player puzzle state, the activation panel, adventure-mode block breaking, and
 * zone-based ambient sound.
 */
public final class Eden extends JavaPlugin {

  private static Eden instance;

  private SoundEngine soundEngine;
  private ItemRegistry itemRegistry;
  private PuzzleManager puzzleManager;
  private DialogueManager dialogueManager;
  private NpcManager npcManager;
  private ActivationPanel activationPanel;
  private CompassManager compassManager;
  private BunkerRevealManager bunkerRevealManager;
  private CinematicManager cinematicManager;
  private PortalEntryManager portalEntryManager;
  private AdventureBreakListener adventureBreakListener;
  private ZoneAmbientListener zoneAmbientListener;
  private CorridorDisplayManager corridorDisplayManager;

  @Override
  public void onEnable() {
    instance = this;
    saveDefaultConfig();

    soundEngine = new SoundEngine(this);
    itemRegistry = new ItemRegistry(this);
    puzzleManager = new PuzzleManager(this);
    dialogueManager = new DialogueManager(this);
    activationPanel = new ActivationPanel(this);
    getServer().getPluginManager().registerEvents(activationPanel, this);
    compassManager = new CompassManager(this);
    compassManager.startUpdateTask();
    getServer().getPluginManager().registerEvents(compassManager, this);
    bunkerRevealManager = new BunkerRevealManager(this);
    getServer().getPluginManager().registerEvents(bunkerRevealManager, this);
    cinematicManager = new CinematicManager(this);

    // NpcManager registers its own ProtocolLib listener and Bukkit join/quit listeners
    npcManager = new NpcManager(this);
    getServer().getPluginManager().registerEvents(npcManager, this);
    getServer().getPluginManager().registerEvents(cinematicManager, this);
    portalEntryManager = new PortalEntryManager(this);
    getServer().getPluginManager().registerEvents(portalEntryManager, this);

    adventureBreakListener = new AdventureBreakListener(this);
    getServer().getPluginManager().registerEvents(adventureBreakListener, this);
    getServer().getPluginManager().registerEvents(new LootChestListener(this), this);
    getServer().getPluginManager().registerEvents(new PanelInteractListener(this), this);
    getServer().getPluginManager().registerEvents(new LobbyVisibilityListener(this), this);
    getServer().getPluginManager().registerEvents(new LobbyInventoryGuard(this), this);
    getServer().getPluginManager().registerEvents(new LobbyChatFilter(this), this);
    zoneAmbientListener = new ZoneAmbientListener(this);
    getServer().getPluginManager().registerEvents(zoneAmbientListener, this);
    corridorDisplayManager = new CorridorDisplayManager(this);
    getServer().getPluginManager().registerEvents(corridorDisplayManager, this);

    getCommand("eden").setExecutor(new EdenCommand(this));

    // Enforce keepInventory on the lobby world so players never lose items on death
    String lobbyWorldName =
        getConfig()
            .getString(
                "settings.lobby-world", getConfig().getString("portal-trigger.world", "lobby"));
    World lobbyWorld = getServer().getWorld(lobbyWorldName);
    if (lobbyWorld != null) {
      lobbyWorld.setGameRule(GameRules.KEEP_INVENTORY, true);
    }

    // Spawn NPCs for any players already online (e.g., after a reload)
    getServer().getScheduler().runTaskLater(this, () -> npcManager.spawnAll(), 40L);

    getLogger().info("");
    getLogger().info("  ███████╗██████╗ ███████╗███╗  ██╗");
    getLogger().info("  ██╔════╝██╔══██╗██╔════╝████╗ ██║");
    getLogger().info("  █████╗  ██║  ██║█████╗  ██╔██╗██║");
    getLogger().info("  ██╔══╝  ██║  ██║██╔══╝  ██║╚████║");
    getLogger().info("  ███████╗██████╔╝███████╗██║ ╚███║");
    getLogger().info("  ╚══════╝╚═════╝ ╚══════╝╚═╝  ╚══╝");
    getLogger().info("  Engine online.");
    getLogger().info("");
  }

  /**
   * Merges the bundled default config.yml into the live config on every startup, so edits to source
   * config propagate without redeploying the config manually.
   *
   * <p>Position fields ({@code x}, {@code y}, {@code z}, {@code yaw}, {@code world}, {@code skin},
   * {@code skin-value}, {@code skin-signature}) that already exist in the live config are never
   * overwritten — they were set via in-game commands and represent real world positions.
   *
   * <p>Dialogue sections ({@code stages}, {@code exchanges}) are always overwritten so NPC text
   * changes propagate.
   */
  public void syncConfigFromDefaults() {
    var stream = getResource("config.yml");
    if (stream == null) return;
    var defaults =
        YamlConfiguration.loadConfiguration(new InputStreamReader(stream, StandardCharsets.UTF_8));
    mergeSection(defaults, getConfig());
  }

  private static final Set<String> PRESERVE_IF_PRESENT =
      Set.of(
          "x",
          "y",
          "z",
          "yaw",
          "world",
          "location",
          "skin",
          "skin-value",
          "skin-signature",
          "min-x",
          "max-x",
          "min-y",
          "max-y",
          "min-z",
          "max-z",
          "ambient-sound",
          "ambient-volume",
          "ambient-pitch",
          "ambient-duration-ticks");

  private void mergeSection(ConfigurationSection src, ConfigurationSection dst) {
    for (String key : src.getKeys(false)) {
      if (src.isConfigurationSection(key)) {
        ConfigurationSection srcChild = src.getConfigurationSection(key);
        ConfigurationSection dstChild =
            dst.isConfigurationSection(key)
                ? dst.getConfigurationSection(key)
                : dst.createSection(key);
        mergeSection(srcChild, dstChild);
      } else {
        // Preserve in-game-set positional/skin fields if already present
        if (PRESERVE_IF_PRESENT.contains(key) && dst.contains(key)) continue;
        dst.set(key, src.get(key));
      }
    }
  }

  /**
   * @deprecated Use {@link #syncConfigFromDefaults()} — kept for callers on reload path.
   */
  @Deprecated
  public void syncDialogueFromDefaults() {
    syncConfigFromDefaults();
  }

  @Override
  public void onDisable() {
    if (npcManager != null) npcManager.despawnAll();
    if (puzzleManager != null) puzzleManager.saveAll();
    getLogger().info("EDEN offline.");
  }

  public static Eden get() {
    return instance;
  }

  public SoundEngine getSoundEngine() {
    return soundEngine;
  }

  public ItemRegistry getItemRegistry() {
    return itemRegistry;
  }

  public PuzzleManager getPuzzleManager() {
    return puzzleManager;
  }

  public DialogueManager getDialogueManager() {
    return dialogueManager;
  }

  public NpcManager getNpcManager() {
    return npcManager;
  }

  public ActivationPanel getActivationPanel() {
    return activationPanel;
  }

  public CompassManager getCompassManager() {
    return compassManager;
  }

  public BunkerRevealManager getBunkerRevealManager() {
    return bunkerRevealManager;
  }

  public CinematicManager getCinematicManager() {
    return cinematicManager;
  }

  public PortalEntryManager getPortalEntryManager() {
    return portalEntryManager;
  }

  public AdventureBreakListener getAdventureBreakListener() {
    return adventureBreakListener;
  }

  public ZoneAmbientListener getZoneAmbientListener() {
    return zoneAmbientListener;
  }

  public CorridorDisplayManager getCorridorDisplayManager() {
    return corridorDisplayManager;
  }
}
