package com.l413.legendary;

import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

final class LegendaryTrackerMenu implements Listener, CommandExecutor {
    private final LegendaryPlugin plugin;
    private final PhysicalStashManager physicalStashes;
    private final Map<UUID, Inventory> openMenus = new HashMap<>();

    LegendaryTrackerMenu(LegendaryPlugin plugin, PhysicalStashManager physicalStashes) {
        this.plugin = plugin;
        this.physicalStashes = physicalStashes;
        Bukkit.getScheduler().runTaskTimer(plugin, this::refresh, 20L, 20L);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("Only players can use this command.", NamedTextColor.RED));
            return true;
        }
        if (args.length != 0) return false;
        int count = plugin.getRegistry().getAll().size();
        Inventory menu = Bukkit.createInventory(null, Math.max(9, ((count + 8) / 9) * 9),
                Component.text("Legendary Tracker", NamedTextColor.GOLD));
        render(menu, statuses());
        openMenus.put(player.getUniqueId(), menu);
        player.openInventory(menu);
        return true;
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (openMenus.get(event.getWhoClicked().getUniqueId()) == event.getView().getTopInventory()) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (openMenus.get(event.getWhoClicked().getUniqueId()) == event.getView().getTopInventory()) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        if (openMenus.get(event.getPlayer().getUniqueId()) == event.getInventory()) {
            openMenus.remove(event.getPlayer().getUniqueId());
        }
    }

    private void refresh() {
        if (openMenus.isEmpty()) return;
        Map<String, String> statuses = statuses();
        openMenus.values().forEach(menu -> render(menu, statuses));
    }

    private Map<String, String> statuses() {
        Map<String, String> stored = new HashMap<>(physicalStashes.legendaryDisplays());
        plugin.getStashManager().getActiveStashDisplays().forEach(stored::putIfAbsent);
        Map<String, String> holders = new HashMap<>();
        Set<String> ground = new HashSet<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            for (String id : plugin.getLegendaryIdsInInventory(player)) {
                holders.putIfAbsent(id, player.getName());
            }
        }
        for (World world : Bukkit.getWorlds()) {
            for (Item item : world.getEntitiesByClass(Item.class)) {
                String id = plugin.getLegendaryId(item.getItemStack());
                if (id != null && item.isValid()) ground.add(id);
            }
        }
        Map<String, String> statuses = new HashMap<>();
        for (LegendaryItem item : plugin.getRegistry().getAll()) {
            String id = item.id();
            boolean crafted = plugin.isCrafted(id);
            boolean dropped = ground.contains(id) || plugin.getStashManager().getGroundLocation(id) != null;
            String owner = crafted && !stored.containsKey(id) && !holders.containsKey(id) && !dropped
                    ? lastOwner(id) : null;
            statuses.put(id, LegendaryHolderStatus.resolve(crafted, stored.get(id), holders.get(id), dropped, owner));
        }
        return statuses;
    }

    private String lastOwner(String id) {
        String owner = plugin.getConfig().getString("owners." + id);
        if (owner == null) return null;
        try {
            String name = Bukkit.getOfflinePlayer(UUID.fromString(owner)).getName();
            return name;
        } catch (IllegalArgumentException exception) {
            plugin.getLogger().warning("Invalid Legendary owner for " + id + ": " + owner);
            return null;
        }
    }

    private void render(Inventory menu, Map<String, String> statuses) {
        int slot = 0;
        for (LegendaryItem definition : plugin.getRegistry().getAll()) {
            ItemStack icon = new ItemStack(definition.baseMaterial());
            ItemMeta meta = icon.getItemMeta();
            meta.displayName(Component.text(definition.displayName(), NamedTextColor.GOLD)
                    .decoration(TextDecoration.ITALIC, false));
            meta.lore(List.of(Component.text(statuses.get(definition.id()), NamedTextColor.GRAY)
                    .decoration(TextDecoration.ITALIC, false)));
            icon.setItemMeta(meta);
            NamespacedKey model = definition.resourceModelKey() == null
                    ? null : NamespacedKey.fromString(definition.resourceModelKey());
            if (model != null) icon.setData(DataComponentTypes.ITEM_MODEL, model);
            menu.setItem(slot++, icon);
        }
    }

    void shutdown() {
        for (UUID id : List.copyOf(openMenus.keySet())) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) player.closeInventory();
        }
        openMenus.clear();
    }
}
