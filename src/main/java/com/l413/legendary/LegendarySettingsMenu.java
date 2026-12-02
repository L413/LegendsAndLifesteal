package com.l413.legendary;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class LegendarySettingsMenu implements Listener {
    private static final String CONFIG_ROOT = "legendary.";
    private static final List<String> LOGOUT_BEHAVIORS = List.of("inventory", "drop");

    private final LegendaryPlugin plugin;
    private final Map<UUID, Inventory> openMenus = new java.util.HashMap<>();

    public LegendarySettingsMenu(LegendaryPlugin plugin) {
        this.plugin = plugin;
        plugin.getConfig().addDefault(CONFIG_ROOT + "logout-behavior", "inventory");
        plugin.getConfig().addDefault(CONFIG_ROOT + "overload-rule", "armor_tool");
        plugin.saveConfig();
    }

    public void openSettings(Player player) {
        if (!player.isOp()) {
            player.sendMessage(Component.text("Only operators can change Legendary settings.", NamedTextColor.RED));
            return;
        }
        Inventory menu = Bukkit.createInventory(null, 27, Component.text("Legendary Settings", NamedTextColor.GOLD));
        updateMenu(menu);
        openMenus.put(player.getUniqueId(), menu);
        player.openInventory(menu);
    }

    @EventHandler
    public void onMenuClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)
                || openMenus.get(player.getUniqueId()) != event.getView().getTopInventory()) {
            return;
        }
        event.setCancelled(true);
        if (!player.isOp()) {
            player.closeInventory();
            return;
        }

        switch (event.getRawSlot()) {
            case 11 -> cycleLogoutBehavior();
            case 20 -> cycleOverloadRule();
            default -> {
                return;
            }
        }
        updateMenu(event.getView().getTopInventory());
    }

    @EventHandler
    public void onMenuClose(InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player player
                && openMenus.get(player.getUniqueId()) == event.getInventory()) {
            openMenus.remove(player.getUniqueId());
        }
    }

    private void updateMenu(Inventory menu) {
        menu.clear();
        menu.setItem(11, menuItem(
                Material.CHEST,
                "Logout behavior: " + getLogoutBehavior(),
                switch (getLogoutBehavior()) {
                    case "drop" -> "Drop legendary items at the logout location.";
                    default -> "Keep items in inventory while offline.";
                },
                "Click to cycle behavior"
        ));
        menu.setItem(20, menuItem(
                Material.IRON_CHESTPLATE,
                "Carry rule: " + (getOverloadRule().equals("armor_tool") ? "one armor + one tool" : "one overall"),
                getOverloadRule().equals("armor_tool")
                        ? "Allows one legendary armor and one legendary tool anywhere in your inventory."
                        : "Allows one legendary item total.",
                "Click to switch rule"
        ));
    }

    private ItemStack menuItem(Material material, String name, String... details) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.text(name, NamedTextColor.AQUA));
        meta.lore(java.util.Arrays.stream(details)
                .map(detail -> Component.text(detail, NamedTextColor.GRAY))
                .toList());
        item.setItemMeta(meta);
        return item;
    }

    private String getLogoutBehavior() {
        String behavior = plugin.getConfig().getString(CONFIG_ROOT + "logout-behavior", "inventory");
        return LOGOUT_BEHAVIORS.contains(behavior) ? behavior : "inventory";
    }

    private void cycleLogoutBehavior() {
        int current = LOGOUT_BEHAVIORS.indexOf(getLogoutBehavior());
        plugin.getConfig().set(CONFIG_ROOT + "logout-behavior", LOGOUT_BEHAVIORS.get((current + 1) % LOGOUT_BEHAVIORS.size()));
        plugin.saveConfig();
    }

    private String getOverloadRule() {
        return "one".equalsIgnoreCase(plugin.getConfig().getString(CONFIG_ROOT + "overload-rule", "armor_tool"))
                ? "one"
                : "armor_tool";
    }

    private void cycleOverloadRule() {
        plugin.getConfig().set(
                CONFIG_ROOT + "overload-rule",
                getOverloadRule().equals("armor_tool") ? "one" : "armor_tool"
        );
        plugin.saveConfig();
    }
}
