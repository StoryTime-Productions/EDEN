package com.storytimeproductions.eden.sound;

import com.storytimeproductions.eden.Eden;
import org.bukkit.Location;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;

/**
 * Wrapper for playing custom sounds defined in the StoryTime resource pack. All sound keys use the
 * {@code storytime:} namespace. Volume and pitch defaults can be tuned here centrally.
 */
public class SoundEngine {

  private final Eden plugin;

  // Resource pack sound keys — must match the storytime sounds.json entries
  public static final String AMBIENT_INNER = "storytime:ambient.inner";
  public static final String AMBIENT_OUTER = "storytime:ambient.outer";
  public static final String AMBIENT_BORDER = "storytime:ambient.border";
  public static final String AMBIENT_BUNKER = "storytime:ambient.bunker";
  public static final String AMBIENT_CORRIDOR = "storytime:ambient.corridor";
  public static final String AMBIENT_PORTAL = "storytime:ambient.portal";

  public static final String INTERACT_PICKUP = "storytime:interaction.pickup";
  public static final String INTERACT_DOGTAG = "storytime:interaction.dogtag";
  public static final String INTERACT_BOOK = "storytime:interaction.book";
  public static final String INTERACT_DIG = "storytime:interaction.dig";
  public static final String INTERACT_MEMORY = "storytime:interaction.memory";

  public static final String PUZZLE_TONE_LEAF = "storytime:puzzle.tone.leaf";
  public static final String PUZZLE_TONE_WAVE = "storytime:puzzle.tone.wave";
  public static final String PUZZLE_TONE_FLAME = "storytime:puzzle.tone.flame";
  public static final String PUZZLE_FAIL = "storytime:puzzle.fail";
  public static final String PUZZLE_SUCCESS = "storytime:puzzle.success";
  public static final String PUZZLE_DOOR_OPEN = "storytime:puzzle.door_open";

  public static final String PORTAL_ENTER = "storytime:portal.enter";
  public static final String ORIN_WHISPER = "storytime:npc.orin.whisper";
  public static final String NPC_PROJECTRAMEN_CLICK =
      "storytime:npc.projectramen.skinniest_jackson";

  public SoundEngine(Eden plugin) {
    this.plugin = plugin;
  }

  /** Play a custom sound only to a single player at their location. */
  public void playFor(Player player, String soundKey, float volume, float pitch) {
    player.playSound(player.getLocation(), soundKey, SoundCategory.AMBIENT, volume, pitch);
  }

  /** Play a custom sound to a single player at their location with default volume/pitch. */
  public void playFor(Player player, String soundKey) {
    playFor(player, soundKey, 1.0f, 1.0f);
  }

  /** Broadcast a custom sound to all players who can hear it at the given location. */
  public void playAt(Location location, String soundKey, float volume, float pitch) {
    location.getWorld().playSound(location, soundKey, SoundCategory.AMBIENT, volume, pitch);
  }

  /** Play a custom sound at a location with default volume/pitch. */
  public void playAt(Location location, String soundKey) {
    playAt(location, soundKey, 1.0f, 1.0f);
  }

  /** Stop a sound for a player. */
  public void stop(Player player, String soundKey) {
    player.stopSound(soundKey, SoundCategory.AMBIENT);
  }
}
