package com.storytimeproductions.eden.npc;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.storytimeproductions.eden.Eden;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPipeline;
import io.papermc.paper.profile.MutablePropertyMap;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundAnimatePacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundRotateHeadPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

/**
 * Spawns fake-player NPCs using client-only entity packets.
 *
 * <p>No server-side ArmorStand. Each NPC is assigned a stable, per-session fake entity ID that the
 * server never registers. Each client receives NMS packets that spawn a {@code PLAYER} entity at
 * the NPC's location. A Netty {@link ChannelDuplexHandler} injected into each player's pipeline
 * intercepts {@link ServerboundInteractPacket} and routes right-clicks to dialogue.
 *
 * <p>Skin textures are loaded from {@code skin-value}/{@code skin-signature} in config.yml and
 * injected via {@link MutablePropertyMap} so the property map is guaranteed mutable.
 */
public class NpcManager implements Listener {

  private final Eden plugin;
  private final List<EdenNpc> npcs = new ArrayList<>();

  // npc id → fake client-side entity id
  private final Map<String, Integer> npcEntityIds = new HashMap<>();

  // fake entity id → npc id (for click routing)
  private final Map<Integer, String> fakeEntityToNpcId = new HashMap<>();

  // skinName → {value, signature}
  private final Map<String, String[]> skinCache = new HashMap<>();

  // Fake entity IDs start far above any realistic server entity ID
  private static final AtomicInteger FAKE_ID_COUNTER = new AtomicInteger(100_000_000);

  // Head-rotation task — runs every 3 ticks
  private BukkitTask facingTask = null;

  // Cached private FriendlyByteBuf constructor for ClientboundRotateHeadPacket
  private static final Constructor<ClientboundRotateHeadPacket> ROTATE_HEAD_CTOR;

  static {
    Constructor<ClientboundRotateHeadPacket> ctor = null;
    try {
      ctor = ClientboundRotateHeadPacket.class.getDeclaredConstructor(FriendlyByteBuf.class);
      ctor.setAccessible(true);
    } catch (Exception e) {
      // will be null; head rotation won't work
    }
    ROTATE_HEAD_CTOR = ctor;
  }

  // Cached private FriendlyByteBuf constructor for ClientboundAnimatePacket
  private static final Constructor<ClientboundAnimatePacket> ANIMATE_CTOR;

  static {
    Constructor<ClientboundAnimatePacket> ctor = null;
    try {
      ctor = ClientboundAnimatePacket.class.getDeclaredConstructor(FriendlyByteBuf.class);
      ctor.setAccessible(true);
    } catch (Exception e) {
      // will be null; arm-swing animation won't work
    }
    ANIMATE_CTOR = ctor;
  }

  // Cached reflected accessor for Entity.DATA_POSE (protected field — accessed via reflection)
  @SuppressWarnings("unchecked")
  private static final net.minecraft.network.syncher.EntityDataAccessor<Pose> DATA_POSE_ACCESSOR;

  static {
    net.minecraft.network.syncher.EntityDataAccessor<Pose> acc = null;
    try {
      java.lang.reflect.Field f =
          net.minecraft.world.entity.Entity.class.getDeclaredField("DATA_POSE");
      f.setAccessible(true);
      acc = (net.minecraft.network.syncher.EntityDataAccessor<Pose>) f.get(null);
    } catch (Exception e) {
      // will be null; crouch animation won't work
    }
    DATA_POSE_ACCESSOR = acc;
  }

  // Per-NPC-per-player speaking animation state; keyed by "npcId:playerUUID"
  private final Map<String, BukkitTask> speakingTasks = new HashMap<>();
  private final Map<String, Integer> speakingPhase = new HashMap<>();
  private final Map<String, Boolean> npcCrouching = new HashMap<>();
  private static final Random RNG = new Random();

  public NpcManager(Eden plugin) {
    this.plugin = plugin;
    loadNpcs();
  }

  // ─── Config loading ───────────────────────────────────────────────────────

  public void loadNpcs() {
    npcs.clear();
    npcEntityIds.clear();
    fakeEntityToNpcId.clear();
    for (BukkitTask t : speakingTasks.values()) t.cancel();
    speakingTasks.clear();
    speakingPhase.clear();
    npcCrouching.clear();

    cleanupLegacyArmorStands();

    ConfigurationSection npcSection = plugin.getConfig().getConfigurationSection("npcs");
    if (npcSection == null) return;

    for (String id : npcSection.getKeys(false)) {
      ConfigurationSection cfg = npcSection.getConfigurationSection(id);
      if (cfg == null) continue;

      String worldName =
          cfg.getString("world", plugin.getConfig().getString("settings.lobby-world", "lobby"));
      double x = cfg.getDouble("x", 0);
      double y = cfg.getDouble("y", 64);
      double z = cfg.getDouble("z", 0);
      float yaw = (float) cfg.getDouble("yaw", 0);

      org.bukkit.World w = plugin.getServer().getWorld(worldName);
      if (w == null) {
        plugin.getLogger().warning("NPC '" + id + "' references unknown world: " + worldName);
        continue;
      }

      String skinName = cfg.getString("skin-name", id);
      String skinValue = cfg.getString("skin-value");
      String skinSignature = cfg.getString("skin-signature");

      if (skinValue != null && skinSignature != null) {
        skinCache.put(skinName, new String[] {skinValue, skinSignature});
      } else {
        fetchSkinAsync(skinName);
      }

      int fakeId = FAKE_ID_COUNTER.incrementAndGet();
      npcEntityIds.put(id, fakeId);
      fakeEntityToNpcId.put(fakeId, id);

      npcs.add(
          new EdenNpc(
              id,
              new Location(w, x, y, z, yaw, 0f),
              cfg.getString("display-name", id),
              cfg.getString("name-color", "GOLD"),
              cfg.getString("click-sound", "")));
    }

    // (Re)start the head-rotation task
    if (facingTask != null) facingTask.cancel();
    facingTask = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tickFacing, 2L, 3L);
  }

  private void cleanupLegacyArmorStands() {
    String lobbyWorldName = plugin.getConfig().getString("settings.lobby-world", "lobby");
    org.bukkit.World lobby = plugin.getServer().getWorld(lobbyWorldName);
    if (lobby == null) return;
    lobby.getEntities().stream()
        .filter(
            e ->
                e.getType() == EntityType.ARMOR_STAND
                    && e.isInvisible()
                    && !e.hasGravity()
                    && e.isPersistent())
        .forEach(Entity::remove);
  }

  // ─── Spawn / Despawn ─────────────────────────────────────────────────────

  public void spawnAll() {
    npcs.forEach(this::spawnNpc);
  }

  public void despawnAll() {
    if (facingTask != null) {
      facingTask.cancel();
      facingTask = null;
    }
    for (BukkitTask t : speakingTasks.values()) t.cancel();
    speakingTasks.clear();
    speakingPhase.clear();
    npcCrouching.clear();
    for (EdenNpc npc : npcs) {
      Integer fakeId = npcEntityIds.get(npc.id());
      if (fakeId == null) continue;
      for (Player viewer : plugin.getServer().getOnlinePlayers()) {
        ((CraftPlayer) viewer)
            .getHandle()
            .connection
            .send(new ClientboundRemoveEntitiesPacket(fakeId));
      }
    }
    npcEntityIds.clear();
    fakeEntityToNpcId.clear();
  }

  private void spawnNpc(EdenNpc npc) {
    for (Player viewer : plugin.getServer().getOnlinePlayers()) {
      sendAppearance(viewer, npc);
    }
  }

  // ─── Client-side appearance via NMS ──────────────────────────────────────

  private void sendAppearance(Player viewer, EdenNpc npc) {
    Integer fakeId = npcEntityIds.get(npc.id());
    if (fakeId == null) return;

    String skinName = plugin.getConfig().getString("npcs." + npc.id() + ".skin-name", npc.id());
    String[] skin = skinCache.get(skinName);

    UUID npcUuid =
        UUID.nameUUIDFromBytes(("eden_npc_" + npc.id()).getBytes(StandardCharsets.UTF_8));

    // Use the capitalized display name as the profile username. STweaks no longer uses
    // name-string scoreboard entries (team membership is UUID-based), so NPC display
    // names cannot collide with player score keys.
    GameProfile profile = buildProfile(npcUuid, npc.displayName(), skin);

    net.minecraft.server.level.ServerPlayer nmsViewer = ((CraftPlayer) viewer).getHandle();
    Location loc = npc.location();

    TextColor nameColor = resolveColor(npc.nameColor());
    net.minecraft.network.chat.Component nmsName =
        net.minecraft.network.chat.Component.literal(npc.displayName())
            .withStyle(
                s -> s.withColor(net.minecraft.network.chat.TextColor.fromRgb(nameColor.value())));

    // 1 — Register fake profile in tab list (client loads the skin from properties here)
    var entry =
        new ClientboundPlayerInfoUpdatePacket.Entry(
            npcUuid,
            profile,
            false,
            0,
            net.minecraft.world.level.GameType.SURVIVAL,
            nmsName,
            true,
            0,
            null);

    nmsViewer.connection.send(
        new ClientboundPlayerInfoUpdatePacket(
            EnumSet.of(
                ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER,
                ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LISTED),
            List.of(entry)));

    // 2 — Spawn the NPC as a PLAYER entity with a client-only entity ID
    float yaw = loc.getYaw();
    nmsViewer.connection.send(
        new ClientboundAddEntityPacket(
            fakeId,
            npcUuid,
            loc.getX(),
            loc.getY(),
            loc.getZ(),
            0f,
            yaw,
            net.minecraft.world.entity.EntityType.PLAYER,
            0,
            Vec3.ZERO,
            (double) yaw));

    // 3 — Enable all outer skin layers (hat, jacket, sleeves, pants).
    // Avatar.DATA_PLAYER_MODE_CUSTOMISATION is at index 16 in MC 26.1 (Avatar is the new
    // intermediate class between LivingEntity and Player).
    var skinLayerValue =
        new SynchedEntityData.DataValue<>(
            Avatar.DATA_PLAYER_MODE_CUSTOMISATION.id(),
            Avatar.DATA_PLAYER_MODE_CUSTOMISATION.serializer(),
            (byte) 0x7F);
    nmsViewer.connection.send(new ClientboundSetEntityDataPacket(fakeId, List.of(skinLayerValue)));

    // 4 — Remove fake profile from tab list after client has loaded skin texture
    plugin
        .getServer()
        .getScheduler()
        .runTaskLater(
            plugin,
            () ->
                nmsViewer.connection.send(new ClientboundPlayerInfoRemovePacket(List.of(npcUuid))),
            40L);
  }

  // ─── Head rotation ────────────────────────────────────────────────────────

  /** Sends head and body yaw update packets to all viewers so NPCs face them. */
  private void tickFacing() {
    for (Player viewer : plugin.getServer().getOnlinePlayers()) {
      net.minecraft.server.level.ServerPlayer nmsViewer = ((CraftPlayer) viewer).getHandle();
      Location viewerLoc = viewer.getLocation();

      for (EdenNpc npc : npcs) {
        Integer fakeId = npcEntityIds.get(npc.id());
        if (fakeId == null) continue;

        Location npcLoc = npc.location();
        double dx = viewerLoc.getX() - npcLoc.getX();
        double dz = viewerLoc.getZ() - npcLoc.getZ();
        float yawDeg = (float) Math.toDegrees(Math.atan2(-dx, dz));
        byte pitchPacked = (byte) 0;

        // While speaking: vertical head nod only for the player who initiated dialogue.
        Integer phase = speakingPhase.get(npc.id() + ":" + viewer.getUniqueId());
        if (phase != null) {
          float pitchDeg = (float) (Math.sin(phase * Math.PI / 8.0) * 8.0);
          pitchDeg += (RNG.nextFloat() - 0.5f) * 3f;
          pitchPacked = packAngle(pitchDeg);
        }

        byte packed = packAngle(yawDeg);

        // Body rotation
        nmsViewer.connection.send(
            new ClientboundMoveEntityPacket.Rot(fakeId, packed, pitchPacked, true));

        // Head rotation (uses private FriendlyByteBuf constructor)
        ClientboundRotateHeadPacket headPkt = newRotateHeadPacket(fakeId, packed);
        if (headPkt != null) nmsViewer.connection.send(headPkt);
      }
    }
  }

  private ClientboundRotateHeadPacket newRotateHeadPacket(int entityId, byte headYaw) {
    if (ROTATE_HEAD_CTOR == null) return null;
    var raw = Unpooled.buffer(5);
    var buf = new FriendlyByteBuf(raw);
    try {
      buf.writeVarInt(entityId);
      buf.writeByte(headYaw);
      return ROTATE_HEAD_CTOR.newInstance(buf);
    } catch (Exception e) {
      return null;
    } finally {
      raw.release();
    }
  }

  private static byte packAngle(float degrees) {
    return (byte) Math.floor(degrees * 256.0 / 360.0);
  }

  // ─── Bukkit event listeners ──────────────────────────────────────────────

  @EventHandler
  public void onPlayerJoin(PlayerJoinEvent event) {
    plugin
        .getServer()
        .getScheduler()
        .runTaskLater(
            plugin,
            () -> {
              Player viewer = event.getPlayer();
              injectChannelHandler(viewer);
              String lobbyWorld = plugin.getConfig().getString("settings.lobby-world", "lobby");
              if (viewer.getWorld().getName().equals(lobbyWorld)) {
                for (EdenNpc npc : npcs) {
                  sendAppearance(viewer, npc);
                }
              }
              plugin.getBunkerRevealManager().checkAndReveal(viewer);
            },
            20L);
  }

  @EventHandler
  public void onPlayerChangedWorld(PlayerChangedWorldEvent event) {
    Player viewer = event.getPlayer();
    String lobbyWorld =
        plugin
            .getConfig()
            .getString(
                "settings.lobby-world",
                plugin.getConfig().getString("portal-trigger.world", "lobby"));
    if (!viewer.getWorld().getName().equals(lobbyWorld)) {
      return;
    }
    plugin
        .getServer()
        .getScheduler()
        .runTaskLater(
            plugin,
            () -> {
              if (!viewer.isOnline()) return;
              for (EdenNpc npc : npcs) {
                sendAppearance(viewer, npc);
              }
            },
            20L);
  }

  @EventHandler
  public void onPlayerQuit(PlayerQuitEvent event) {
    removeChannelHandler(event.getPlayer());
  }

  // ─── Netty packet interception ───────────────────────────────────────────

  private static final String HANDLER_KEY = "eden_npc_interact";

  private void injectChannelHandler(Player player) {
    try {
      ChannelPipeline pipeline =
          ((CraftPlayer) player).getHandle().connection.connection.channel.pipeline();
      if (pipeline.get(HANDLER_KEY) != null) return;
      pipeline.addBefore(
          "packet_handler",
          HANDLER_KEY,
          new ChannelDuplexHandler() {
            @Override
            public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
              if (msg instanceof ServerboundInteractPacket pkt) {
                onInteractPacket(player, pkt);
              }
              super.channelRead(ctx, msg);
            }
          });
    } catch (Exception e) {
      plugin.getLogger().warning("Could not inject NPC interact handler: " + e.getMessage());
    }
  }

  private void removeChannelHandler(Player player) {
    try {
      ChannelPipeline pipeline =
          ((CraftPlayer) player).getHandle().connection.connection.channel.pipeline();
      if (pipeline.get(HANDLER_KEY) != null) pipeline.remove(HANDLER_KEY);
    } catch (Exception ignored) {
    }
  }

  private void onInteractPacket(Player player, ServerboundInteractPacket pkt) {
    // ServerboundInteractPacket is a Java Record in 1.21.4 with public accessors.
    // hand() == null means ATTACK; non-null means INTERACT or INTERACT_AT.
    if (pkt.hand() == null) return;
    int entityId = pkt.entityId();
    if (!fakeEntityToNpcId.containsKey(entityId)) return;

    String npcId = fakeEntityToNpcId.get(entityId);
    plugin
        .getServer()
        .getScheduler()
        .runTask(
            plugin,
            () -> {
              EdenNpc npc = getNpcById(npcId);
              if (npc == null) return;
              if (!npc.clickSound().isEmpty()) {
                plugin.getSoundEngine().playFor(player, npc.clickSound());
              }
              plugin.getDialogueManager().trigger(player, npc);
            });
  }

  // ─── Skin fetching via Mojang API ────────────────────────────────────────

  private void fetchSkinAsync(String skinName) {
    if (skinCache.containsKey(skinName)) return;
    plugin
        .getServer()
        .getScheduler()
        .runTaskAsynchronously(
            plugin,
            () -> {
              try {
                String rawUuid = resolveUsernameToRawUuid(skinName);
                if (rawUuid == null) {
                  plugin.getLogger().warning("Mojang API: no profile for '" + skinName + "'");
                  return;
                }
                String uuid =
                    rawUuid.replaceFirst(
                        "(\\w{8})(\\w{4})(\\w{4})(\\w{4})(\\w{12})", "$1-$2-$3-$4-$5");

                String profileJson = fetchProfileJson(uuid);
                if (profileJson == null) return;

                String value = extractJsonString(profileJson, "value");
                String signature = extractJsonString(profileJson, "signature");
                if (value != null && signature != null) {
                  skinCache.put(skinName, new String[] {value, signature});
                  plugin.getLogger().info("Cached skin for '" + skinName + "'");
                  plugin
                      .getServer()
                      .getScheduler()
                      .runTask(
                          plugin,
                          () ->
                              npcs.stream()
                                  .filter(
                                      n ->
                                          skinName.equals(
                                              plugin
                                                  .getConfig()
                                                  .getString(
                                                      "npcs." + n.id() + ".skin-name", n.id())))
                                  .forEach(this::spawnNpc));
                }
              } catch (Exception e) {
                plugin
                    .getLogger()
                    .warning("Could not fetch skin for '" + skinName + "': " + e.getMessage());
              }
            });
  }

  private String resolveUsernameToRawUuid(String username) throws IOException {
    HttpURLConnection conn =
        (HttpURLConnection)
            URI.create("https://api.mojang.com/users/profiles/minecraft/" + username)
                .toURL()
                .openConnection();
    conn.setConnectTimeout(5_000);
    conn.setReadTimeout(5_000);
    if (conn.getResponseCode() != 200) return null;
    return extractJsonString(
        new String(conn.getInputStream().readAllBytes(), StandardCharsets.UTF_8), "id");
  }

  private String fetchProfileJson(String uuid) throws IOException {
    HttpURLConnection conn =
        (HttpURLConnection)
            URI.create(
                    "https://sessionserver.mojang.com/session/minecraft/profile/"
                        + uuid
                        + "?unsigned=false")
                .toURL()
                .openConnection();
    conn.setConnectTimeout(5_000);
    conn.setReadTimeout(5_000);
    if (conn.getResponseCode() != 200) return null;
    return new String(conn.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
  }

  private String extractJsonString(String json, String key) {
    String search = "\"" + key + "\":\"";
    int start = json.indexOf(search);
    if (start < 0) return null;
    start += search.length();
    int end = json.indexOf("\"", start);
    return end < 0 ? null : json.substring(start, end);
  }

  // ─── Speaking animation ──────────────────────────────────────────────────

  /**
   * Starts a speaking animation for the given NPC lasting {@code durationTicks} ticks. Every tick:
   * the phase counter advances (used by tickFacing for head wobble). Every 8–16 ticks: arm swing.
   * Every 20–45 ticks: crouch toggle.
   */
  public void startSpeakingAnimation(EdenNpc npc, long durationTicks, Player initiator) {
    String npcId = npc.id();
    String key = npcId + ":" + initiator.getUniqueId();

    BukkitTask existing = speakingTasks.remove(key);
    if (existing != null) existing.cancel();

    speakingPhase.put(key, 0);
    npcCrouching.put(key, false);

    Integer fakeId = npcEntityIds.get(npcId);
    if (fakeId == null) return;

    final long[] elapsed = {0};
    final int[] nextArm = {RNG.nextInt(8) + 8};
    final int[] nextCrouch = {RNG.nextInt(20) + 25};

    BukkitTask task =
        plugin
            .getServer()
            .getScheduler()
            .runTaskTimer(
                plugin,
                () -> {
                  elapsed[0]++;
                  if (elapsed[0] >= durationTicks) {
                    stopSpeakingAnimation(npcId, initiator.getUniqueId());
                    return;
                  }

                  speakingPhase.merge(key, 1, Integer::sum);

                  Player target = plugin.getServer().getPlayer(initiator.getUniqueId());
                  if (target == null || !target.isOnline()) return;

                  if (--nextArm[0] <= 0) {
                    sendAnimate(target, fakeId, 0); // SWING_MAIN_HAND
                    nextArm[0] = RNG.nextInt(8) + 8;
                  }

                  if (--nextCrouch[0] <= 0) {
                    boolean crouching = !npcCrouching.getOrDefault(key, false);
                    npcCrouching.put(key, crouching);
                    sendPose(target, fakeId, crouching);
                    // Hold crouch for 8–18 ticks; stand for 20–45 ticks
                    nextCrouch[0] = crouching ? RNG.nextInt(10) + 8 : RNG.nextInt(25) + 20;
                  }
                },
                1L,
                1L);

    speakingTasks.put(key, task);
  }

  private void stopSpeakingAnimation(String npcId, UUID playerId) {
    String key = npcId + ":" + playerId;
    BukkitTask task = speakingTasks.remove(key);
    if (task != null && !task.isCancelled()) task.cancel();
    speakingPhase.remove(key);
    if (Boolean.TRUE.equals(npcCrouching.remove(key))) {
      Integer fakeId = npcEntityIds.get(npcId);
      if (fakeId != null) {
        Player target = plugin.getServer().getPlayer(playerId);
        if (target != null) sendPose(target, fakeId, false);
      }
    }
  }

  private void sendAnimate(Player player, int fakeId, int action) {
    ClientboundAnimatePacket pkt = newAnimatePacket(fakeId, action);
    if (pkt == null) return;
    ((CraftPlayer) player).getHandle().connection.send(pkt);
  }

  private ClientboundAnimatePacket newAnimatePacket(int entityId, int action) {
    if (ANIMATE_CTOR == null) return null;
    var raw = Unpooled.buffer(5);
    var buf = new FriendlyByteBuf(raw);
    try {
      buf.writeVarInt(entityId);
      buf.writeByte(action);
      return ANIMATE_CTOR.newInstance(buf);
    } catch (Exception e) {
      return null;
    } finally {
      raw.release();
    }
  }

  private void sendPose(Player player, int fakeId, boolean crouching) {
    if (DATA_POSE_ACCESSOR == null) return;
    var poseValue =
        new SynchedEntityData.DataValue<>(
            DATA_POSE_ACCESSOR.id(),
            DATA_POSE_ACCESSOR.serializer(),
            crouching ? Pose.CROUCHING : Pose.STANDING);
    var pkt = new ClientboundSetEntityDataPacket(fakeId, List.of(poseValue));
    ((CraftPlayer) player).getHandle().connection.send(pkt);
  }

  // ─── Profile builder ─────────────────────────────────────────────────────

  /**
   * Builds a {@link GameProfile} with the NPC's skin texture injected via {@link
   * MutablePropertyMap}. In Paper 26.1's authlib, the default {@code PropertyMap} is immutable;
   * creating the profile with a {@link MutablePropertyMap} from the start avoids any {@code
   * UnsupportedOperationException}.
   */
  private GameProfile buildProfile(UUID uuid, String name, String[] skin) {
    MutablePropertyMap props = new MutablePropertyMap();

    if (skin != null && skin.length >= 2) {
      props.put("textures", new Property("textures", skin[0], skin[1]));
    }

    return new GameProfile(uuid, name, props);
  }

  // ─── Per-player name tag updates ─────────────────────────────────────────

  /**
   * Updates the nameplate text above {@code npc}'s head for {@code viewer} only. ADD_PLAYER is
   * required because the spawn packet never sets a display name — UPDATE_DISPLAY_NAME alone has
   * nothing to update. Pass {@code scheduleRemoval=false} at dialogue start so the name persists;
   * pass {@code true} at dialogue end to clean up the tab list entry after restoration.
   */
  public void setNpcNameTagForPlayer(
      Player viewer, EdenNpc npc, String displayName, boolean scheduleRemoval) {
    UUID npcUuid =
        UUID.nameUUIDFromBytes(("eden_npc_" + npc.id()).getBytes(StandardCharsets.UTF_8));

    String skinName = plugin.getConfig().getString("npcs." + npc.id() + ".skin-name", npc.id());
    String[] skin = skinCache.get(skinName);
    GameProfile profile = buildProfile(npcUuid, npc.displayName(), skin);

    TextColor nameColor = resolveColor(npc.nameColor());
    net.minecraft.network.chat.Component nmsName =
        net.minecraft.network.chat.Component.literal(displayName)
            .withStyle(
                s -> s.withColor(net.minecraft.network.chat.TextColor.fromRgb(nameColor.value())));

    net.minecraft.server.level.ServerPlayer nmsViewer = ((CraftPlayer) viewer).getHandle();

    var entry =
        new ClientboundPlayerInfoUpdatePacket.Entry(
            npcUuid,
            profile,
            false,
            0,
            net.minecraft.world.level.GameType.SURVIVAL,
            nmsName,
            false,
            0,
            null);

    nmsViewer.connection.send(
        new ClientboundPlayerInfoUpdatePacket(
            EnumSet.of(
                ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER,
                ClientboundPlayerInfoUpdatePacket.Action.UPDATE_DISPLAY_NAME),
            List.of(entry)));

    if (scheduleRemoval) {
      plugin
          .getServer()
          .getScheduler()
          .runTaskLater(
              plugin,
              () ->
                  nmsViewer.connection.send(
                      new ClientboundPlayerInfoRemovePacket(List.of(npcUuid))),
              40L);
    }
  }

  // ─── Highlight / glow ────────────────────────────────────────────────────

  /**
   * Sends a glow-flag entity-data packet to a single viewer for the named NPC. Index 0 is the
   * entity shared-flags byte; bit 0x40 is the glowing flag. This only affects the given viewer —
   * each player sees their own independent glow state.
   */
  public void highlightNpc(Player viewer, String npcId, boolean glow) {
    Integer fakeId = npcEntityIds.get(npcId);
    if (fakeId == null) return;
    byte flags = glow ? (byte) 0x40 : (byte) 0x00;
    var dataValue = new SynchedEntityData.DataValue<>(0, EntityDataSerializers.BYTE, flags);
    ((CraftPlayer) viewer)
        .getHandle()
        .connection
        .send(new ClientboundSetEntityDataPacket(fakeId, List.of(dataValue)));
  }

  // ─── Helpers ─────────────────────────────────────────────────────────────

  public EdenNpc getNpcById(String id) {
    return npcs.stream().filter(n -> n.id().equals(id)).findFirst().orElse(null);
  }

  public List<EdenNpc> getNpcs() {
    return npcs;
  }

  private TextColor resolveColor(String name) {
    NamedTextColor color = NamedTextColor.NAMES.value(name.toLowerCase().replace('_', '-'));
    return color != null ? color : NamedTextColor.GOLD;
  }
}
