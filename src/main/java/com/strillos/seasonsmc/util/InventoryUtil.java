package com.strillos.seasonsmc.util;

import org.bukkit.inventory.ItemStack;

import java.util.Base64;

public final class InventoryUtil {

    private InventoryUtil() {}

    public static String serialize(ItemStack item) {
        if (item == null || item.getType().isAir()) return null;
        return Base64.getEncoder().encodeToString(item.serializeAsBytes());
    }

    public static ItemStack deserialize(String data) {
        if (data == null || data.isEmpty()) return null;
        try {
            return ItemStack.deserializeBytes(Base64.getDecoder().decode(data));
        } catch (Exception e) {
            return null;
        }
    }
}
