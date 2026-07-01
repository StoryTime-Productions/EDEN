package com.storytimeproductions.eden.npc;

import org.bukkit.Location;

/** Immutable data model for a configured StoryTime NPC. */
public record EdenNpc(
    String id, Location location, String displayName, String nameColor, String clickSound) {}
