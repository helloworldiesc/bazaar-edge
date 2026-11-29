package dev.bazaaredge.game;

import net.minecraft.world.item.ItemStack;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Item pictures for bazaar products, remembered from wherever the item has been seen (bazaar menus, your orders,
 * your inventory). The API has no pictures; the game does, so the mod keeps the ones it comes across.
 */
public final class Icons {
    private Icons() {}

    private static final Map<String, ItemStack> BY_ID = new ConcurrentHashMap<>();

    public static void remember(String id, ItemStack stack) {
        if (id == null || stack == null || stack.isEmpty()) return;
        BY_ID.putIfAbsent(id, stack.copyWithCount(1));
    }

    public static ItemStack get(String id) { return id == null ? null : BY_ID.get(id); }
}
