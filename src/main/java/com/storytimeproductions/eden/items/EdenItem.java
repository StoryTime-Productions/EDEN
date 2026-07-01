package com.storytimeproductions.eden.items;

import org.bukkit.Material;

/** All custom items managed by the EDEN engine. */
public enum EdenItem {

  // Compass — given by Niravanaaa; lodestone updated by CompassManager to track story progress
  EDEN_COMPASS(Material.COMPASS, "EDEN Compass"),

  // Lore books — given freely by NPCs
  STORYTIME_ARCHIVE(Material.WRITTEN_BOOK, "StoryTime Archive"),

  // Symbol items — core puzzle pieces
  VOSS_LEAF(Material.AZALEA, "Dr. Voss's Seed"),
  REYES_DOGTAG(Material.GOLD_NUGGET, "Cpl. Reyes's Dog Tag"),
  REYES_FLAME(Material.FIRE_CHARGE, "Reyes's Flame"),
  PARK_WAVE(Material.WATER_BUCKET, "Lt. Park's Signal"),

  // Utility items — exploration aids from NPCs
  EDEN_SCAFFOLDING(Material.SCAFFOLDING, "TheyCallMeSu's Scaffolding"),
  EDEN_SHOVEL(Material.WOODEN_SHOVEL, "Camp Shovel"),
  EDEN_PICKAXE(Material.WOODEN_PICKAXE, "TheyCallMeSu's Pickaxe");

  private final Material material;
  private final String displayName;

  EdenItem(Material material, String displayName) {
    this.material = material;
    this.displayName = displayName;
  }

  public Material getMaterial() {
    return material;
  }

  public String getDisplayName() {
    return displayName;
  }
}
