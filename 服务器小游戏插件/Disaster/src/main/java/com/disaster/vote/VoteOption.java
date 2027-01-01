package com.disaster.vote;

import org.bukkit.Material;

import java.util.List;

public record VoteOption(String id, String display, Material material, List<String> lore) {
}
