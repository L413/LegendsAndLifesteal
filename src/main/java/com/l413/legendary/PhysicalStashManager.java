package com.l413.legendary;

import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.entity.ItemDespawnEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryPickupItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

final class PhysicalStashManager implements Listener, CommandExecutor {
    private static final long BREACH_MILLIS = 180_000L;
    private final LegendaryPlugin plugin;
    private final File file;
    private final NamespacedKey kindKey;
    private final NamespacedKey ownerKey;
    private final NamespacedKey tokenKey;
    private final NamespacedKey cloakKey;
    private final Map<UUID, Stash> stashes = new HashMap<>();
    private final Map<UUID, List<String>> pendingNotifications = new HashMap<>();
    private final Set<BlockPlaceEvent> stagedPlacements = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
    private long lastTick;
    private final long runtimeStart;
    private boolean storageHealthy = true;

    record Target(String id, Location location, String status) {}

    static final class StashHolder implements InventoryHolder {
        private final UUID owner;
        private Inventory inventory;

        private StashHolder(UUID owner) {
            this.owner = owner;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private static final class Stash {
        private final UUID owner;
        private final String ownerName;
        private final UUID token;
        private final Inventory inventory;
        private Location placed;
        private UUID carrier;
        private Location lastCarrierLocation;
        private long breachUntil;

        private Stash(UUID owner, String ownerName, UUID token, Inventory inventory) {
            this.owner = owner;
            this.ownerName = ownerName;
            this.token = token;
            this.inventory = inventory;
        }
    }

    PhysicalStashManager(LegendaryPlugin plugin) {
        this.plugin = plugin;
        file = new File(plugin.getDataFolder(), "physical-stashes.yml");
        kindKey = new NamespacedKey(plugin, "stash_item");
        ownerKey = new NamespacedKey(plugin, "stash_owner");
        tokenKey = new NamespacedKey(plugin, "stash_token");
        cloakKey = new NamespacedKey(plugin, "stash_cloak_seconds");
        runtimeStart = System.currentTimeMillis();
        lastTick = runtimeStart;
        load();
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
    }

    void registerRecipes() {
        register("stash_chest", createItem("stash_chest", "Stash Chest", Material.ENDER_CHEST), recipe -> {
            recipe.shape("EDE", "DCD", "EDE");
            recipe.setIngredient('E', Material.ECHO_SHARD);
            recipe.setIngredient('D', Material.DIAMOND);
            recipe.setIngredient('C', Material.ENDER_CHEST);
        });
        register("breach_key", createItem("breach_key", "Breach Key", Material.TRIPWIRE_HOOK), recipe -> {
            recipe.shape("ENE", "NTN", "ENE");
            recipe.setIngredient('E', Material.ECHO_SHARD);
            recipe.setIngredient('N', Material.NETHERITE_INGOT);
            recipe.setIngredient('T', Material.TRIPWIRE_HOOK);
        });
    }

    private void register(String id, ItemStack result, Consumer<ShapedRecipe> fallback) {
        NamespacedKey key = new NamespacedKey(plugin, "craft_" + id);
        Bukkit.removeRecipe(key);
        LegendaryRegistry.registerConfiguredRecipe(plugin, key, result, id, fallback);
    }

    private ItemStack createItem(String kind, String name, Material material) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.text(name, NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
        meta.getPersistentDataContainer().set(kindKey, PersistentDataType.STRING, kind);
        item.setItemMeta(meta);
        if (kind.equals("stash_chest")) item.setData(DataComponentTypes.MAX_STACK_SIZE, 1);
        return item;
    }

    private ItemStack chestItem(Stash stash) {
        ItemStack item = createItem("stash_chest", "Stash Chest", Material.ENDER_CHEST);
        ItemMeta meta = item.getItemMeta();
        meta.getPersistentDataContainer().set(ownerKey, PersistentDataType.STRING, stash.owner.toString());
        meta.getPersistentDataContainer().set(tokenKey, PersistentDataType.STRING, stash.token.toString());
        meta.lore(List.of(Component.text("Owner: " + stash.ownerName, NamedTextColor.GRAY)
                .decoration(TextDecoration.ITALIC, false)));
        item.setItemMeta(meta);
        return item;
    }

    private String itemKind(ItemStack item) {
        return item == null || !item.hasItemMeta() ? null
                : item.getItemMeta().getPersistentDataContainer().get(kindKey, PersistentDataType.STRING);
    }

    private Stash tokenStash(ItemStack item) {
        if (!"stash_chest".equals(itemKind(item))) return null;
        var pdc = item.getItemMeta().getPersistentDataContainer();
        String owner = pdc.get(ownerKey, PersistentDataType.STRING);
        String token = pdc.get(tokenKey, PersistentDataType.STRING);
        if (owner == null || token == null) return null;
        try {
            Stash stash = stashes.get(UUID.fromString(owner));
            return stash != null && stash.token.toString().equals(token) ? stash : null;
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private Inventory newInventory(UUID owner) {
        StashHolder holder = new StashHolder(owner);
        holder.inventory = Bukkit.createInventory(holder, 54, Component.text("Stash Chest"));
        return holder.inventory;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (!"stash_chest".equals(itemKind(event.getCurrentItem()))) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (event.isShiftClick() || !event.isLeftClick() || player.getInventory().firstEmpty() < 0) {
            player.sendMessage(Component.text("Left-click to craft one Stash Chest with an empty inventory slot.", NamedTextColor.RED));
            return;
        }
        if (stashes.containsKey(player.getUniqueId())) {
            player.sendMessage(Component.text("You already have a Stash Chest.", NamedTextColor.RED));
            return;
        }
        for (ItemStack ingredient : event.getInventory().getMatrix()) {
            if (plugin.getLegendaryId(ingredient) != null || "stash_chest".equals(itemKind(ingredient))) {
                player.sendMessage(Component.text("Special items cannot be used to craft a Stash Chest.", NamedTextColor.RED));
                return;
            }
        }
        Stash stash = new Stash(player.getUniqueId(), player.getName(), UUID.randomUUID(), newInventory(player.getUniqueId()));
        stashes.put(stash.owner, stash);
        if (!save()) {
            stashes.remove(stash.owner);
            player.sendMessage(Component.text("Could not save your Stash Chest; crafting was cancelled.", NamedTextColor.RED));
            return;
        }
        ItemStack[] matrix = event.getInventory().getMatrix();
        List<ItemStack> remainders = new ArrayList<>();
        for (int i = 0; i < matrix.length; i++) {
            ItemStack ingredient = matrix[i];
            if (ingredient != null && !ingredient.getType().isAir()) {
                Material remaining = ingredient.getType().getCraftingRemainingItem();
                if (ingredient.getAmount() == 1) {
                    matrix[i] = remaining == null || remaining.isAir() ? null : new ItemStack(remaining);
                } else {
                    ingredient.setAmount(ingredient.getAmount() - 1);
                    if (remaining != null && !remaining.isAir()) remainders.add(new ItemStack(remaining));
                }
            }
        }
        event.getInventory().setMatrix(matrix);
        player.getInventory().addItem(chestItem(stash));
        for (ItemStack remainder : remainders) {
            player.getInventory().addItem(remainder).values()
                    .forEach(item -> player.getWorld().dropItemNaturally(player.getLocation(), item));
        }
        player.sendMessage(Component.text("Your owner-bound Stash Chest has been crafted.", NamedTextColor.GREEN));
    }

    @EventHandler(ignoreCancelled = true)
    public void onAutoCraft(CrafterCraftEvent event) {
        if ("stash_chest".equals(itemKind(event.getResult()))) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        ItemStack item = event.getItemInHand();
        if (!"stash_chest".equals(itemKind(item))) return;
        Stash stash = tokenStash(item);
        if (stash == null || !stash.owner.equals(event.getPlayer().getUniqueId()) || stash.placed != null) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(Component.text("Only the owner can place their unplaced Stash Chest.", NamedTextColor.RED));
            return;
        }

        stash.placed = event.getBlockPlaced().getLocation();
        stash.carrier = null;
        stash.lastCarrierLocation = null;
        if (!save()) {
            stash.placed = null;
            event.setCancelled(true);
            event.getPlayer().sendMessage(Component.text("Could not save the chest location; placement cancelled.", NamedTextColor.RED));
        } else {
            stagedPlacements.add(event);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void afterPlace(BlockPlaceEvent event) {
        if (!stagedPlacements.remove(event)) return;
        Stash stash = tokenStash(event.getItemInHand());
        if (stash == null || stash.placed == null || !stash.placed.equals(event.getBlockPlaced().getLocation())) return;
        if (event.isCancelled()) {
            stash.placed = null;
            save();
        } else if (event.getPlayer().getGameMode() == GameMode.CREATIVE) {
            ItemStack item = event.getHand() == EquipmentSlot.HAND
                    ? event.getPlayer().getInventory().getItemInMainHand()
                    : event.getPlayer().getInventory().getItemInOffHand();
            if (tokenStash(item) == stash) {
                item.setAmount(item.getAmount() - 1);
                if (event.getHand() == EquipmentSlot.HAND) event.getPlayer().getInventory().setItemInMainHand(item);
                else event.getPlayer().getInventory().setItemInOffHand(item);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getClickedBlock() == null) return;
        Stash stash = at(event.getClickedBlock());
        if (stash == null) return;
        event.setCancelled(true);
        if (event.getHand() != EquipmentSlot.HAND) return;
        Player player = event.getPlayer();
        if (stash.breachUntil > 0) {
            player.sendMessage(Component.text("This Stash Chest is being breached.", NamedTextColor.RED));
        } else if (stash.owner.equals(player.getUniqueId())) {
            open(player, stash);
        } else if ("breach_key".equals(itemKind(player.getInventory().getItemInMainHand()))) {
            startBreach(player, stash, EquipmentSlot.HAND);
        } else if ("breach_key".equals(itemKind(player.getInventory().getItemInOffHand()))) {
            startBreach(player, stash, EquipmentSlot.OFF_HAND);
        } else {
            player.sendMessage(Component.text("Only the owner can open this Stash Chest.", NamedTextColor.RED));
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("Only players can use this command.", NamedTextColor.RED));
            return true;
        }
        if (args.length != 0) return false;
        if (plugin.getServerEvents().isBloodMoonActive()) {
            player.sendMessage(Component.text("/stash is disabled during a Blood Moon.", NamedTextColor.RED));
            return true;
        }
        long combat = player.getPersistentDataContainer().getOrDefault(plugin.getCombatTagKey(), PersistentDataType.LONG, 0L);
        long duration = Math.max(0, plugin.getConfig().getLong("legendary.stash-combat-tag-seconds", 20)) * 1000L;
        if (System.currentTimeMillis() - combat < duration) {
            player.sendMessage(Component.text("/stash is disabled while combat-tagged.", NamedTextColor.RED));
            return true;
        }
        Stash stash = stashes.get(player.getUniqueId());
        if (stash == null || stash.placed == null) {
            player.sendMessage(Component.text("Place your Stash Chest before using /stash.", NamedTextColor.RED));
        } else if (stash.breachUntil > 0) {
            player.sendMessage(Component.text("Your Stash Chest is being breached.", NamedTextColor.RED));
        } else if (stash.placed.getBlock().getType() != Material.ENDER_CHEST) {
            player.sendMessage(Component.text("Your Stash Chest block is missing; contact an administrator.", NamedTextColor.RED));
            plugin.getLogger().severe("Stash Chest block missing for " + stash.owner + " at " + stash.placed);
        } else {
            open(player, stash);
        }
        return true;
    }

    private void open(Player player, Stash stash) {
        if (!storageHealthy) {
            player.sendMessage(Component.text("Stash storage is unavailable; contact an administrator.", NamedTextColor.RED));
            return;
        }
        player.openInventory(stash.inventory);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Stash stash = at(event.getBlock());
        if (stash == null) return;
        event.setCancelled(true);
        if (stash.breachUntil > 0) {
            event.getPlayer().sendMessage(Component.text("A Stash Chest cannot be broken during a breach.", NamedTextColor.RED));
            return;
        }
        closeViewers(stash);
        Location previous = stash.placed;
        stash.placed = null;
        if (!save()) {
            stash.placed = previous;
            event.getPlayer().sendMessage(Component.text("Could not save the stash; the chest was not broken.", NamedTextColor.RED));
            return;
        }
        event.getBlock().setType(Material.AIR, false);
        event.getBlock().getWorld().dropItemNaturally(previous.clone().add(0.5, 0.5, 0.5), chestItem(stash));
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityExplosion(EntityExplodeEvent event) {
        event.blockList().removeIf(block -> at(block) != null);
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityChangeBlock(EntityChangeBlockEvent event) {
        if (at(event.getBlock()) != null) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplosion(BlockExplodeEvent event) {
        event.blockList().removeIf(block -> at(block) != null);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        if (event.getBlocks().stream().anyMatch(block -> at(block) != null)) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        if (event.getBlocks().stream().anyMatch(block -> at(block) != null)) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onInventoryMove(InventoryMoveItemEvent event) {
        if (event.getSource().getHolder() instanceof StashHolder
                || event.getDestination().getHolder() instanceof StashHolder
                || (event.getSource().getLocation() != null && at(event.getSource().getLocation().getBlock()) != null)
                || (event.getDestination().getLocation() != null && at(event.getDestination().getLocation().getBlock()) != null)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof StashHolder holder)) return;
        Stash stash = stashes.get(holder.owner);
        if (!storageHealthy || stash == null || stash.breachUntil > 0 || !event.getWhoClicked().getUniqueId().equals(holder.owner)) {
            event.setCancelled(true);
            return;
        }
        if ("stash_chest".equals(itemKind(event.getCursor()))
                || (event.isShiftClick() && "stash_chest".equals(itemKind(event.getCurrentItem())))
                || (event.getClick() == ClickType.SWAP_OFFHAND
                    && "stash_chest".equals(itemKind(event.getWhoClicked().getInventory().getItemInOffHand())))
                || (event.getHotbarButton() >= 0 && "stash_chest".equals(itemKind(
                        event.getWhoClicked().getInventory().getItem(event.getHotbarButton()))))) {
            event.setCancelled(true);
            event.getWhoClicked().sendMessage(Component.text("Stash Chests cannot be stored inside a stash.", NamedTextColor.RED));
            return;
        }
        Bukkit.getScheduler().runTask(plugin, this::save);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDrag(InventoryDragEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof StashHolder holder)) return;
        Stash stash = stashes.get(holder.owner);
        if (!storageHealthy || stash == null || stash.breachUntil > 0 || !event.getWhoClicked().getUniqueId().equals(holder.owner)
                || "stash_chest".equals(itemKind(event.getOldCursor()))) {
            event.setCancelled(true);
            return;
        }
        Bukkit.getScheduler().runTask(plugin, this::save);
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        if (event.getInventory().getHolder() instanceof StashHolder) save();
    }

    private Stash at(Block block) {
        Location location = block.getLocation();
        for (Stash stash : stashes.values()) {
            if (stash.placed != null && stash.placed.equals(location)) return stash;
        }
        return null;
    }

    private void closeViewers(Stash stash) {
        for (var viewer : new ArrayList<>(stash.inventory.getViewers())) viewer.closeInventory();
    }

    @EventHandler(ignoreCancelled = true)
    public void onItemSpawn(ItemSpawnEvent event) {
        if (tokenStash(event.getEntity().getItemStack()) != null) {
            event.getEntity().setInvulnerable(true);
            event.getEntity().setUnlimitedLifetime(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onItemDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Item item && tokenStash(item.getItemStack()) != null) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onItemDespawn(ItemDespawnEvent event) {
        if (tokenStash(event.getEntity().getItemStack()) != null) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onNonPlayerPickup(EntityPickupItemEvent event) {
        if (!(event.getEntity() instanceof Player) && tokenStash(event.getItem().getItemStack()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInventoryPickup(InventoryPickupItemEvent event) {
        if (tokenStash(event.getItem().getItemStack()) != null) event.setCancelled(true);
    }

    @EventHandler
    public void onItemRemoved(EntityRemoveEvent event) {
        if (event.getCause() != EntityRemoveEvent.Cause.OUT_OF_WORLD || !(event.getEntity() instanceof Item item)) return;
        Stash stash = tokenStash(item.getItemStack());
        if (stash == null || stash.placed != null) return;
        Location destination = item.getWorld().getSpawnLocation();
        ItemStack stack = item.getItemStack().clone();
        Bukkit.getScheduler().runTask(plugin, () -> destination.getWorld().dropItemNaturally(destination, stack));
    }

    private void startBreach(Player attacker, Stash stash, EquipmentSlot hand) {
        stash.breachUntil = System.currentTimeMillis() + BREACH_MILLIS;
        if (!save()) {
            stash.breachUntil = 0;
            attacker.sendMessage(Component.text("Could not save the breach; your key was not consumed.", NamedTextColor.RED));
            return;
        }
        closeViewers(stash);
        ItemStack key = hand == EquipmentSlot.HAND
                ? attacker.getInventory().getItemInMainHand() : attacker.getInventory().getItemInOffHand();
        key.setAmount(key.getAmount() - 1);
        if (hand == EquipmentSlot.HAND) attacker.getInventory().setItemInMainHand(key);
        else attacker.getInventory().setItemInOffHand(key);
        String coordinates = coordinates(stash.placed);
        Bukkit.broadcast(Component.text("Stash breach at " + coordinates + "!", NamedTextColor.RED));
        Player owner = Bukkit.getPlayer(stash.owner);
        if (owner != null) {
            owner.showTitle(Title.title(Component.text("STASH BREACH!", NamedTextColor.RED),
                    Component.text("Your stash is under attack at " + coordinates, NamedTextColor.GOLD)));
            owner.playSound(owner.getLocation(), Sound.ENTITY_WITHER_SPAWN, 1.0f, 0.8f);
            owner.sendMessage(Component.text("Your Stash Chest is being breached at " + coordinates + ".", NamedTextColor.RED));
        } else {
            notifyOwner(stash.owner, "Your Stash Chest was breached at " + coordinates + ".");
            save();
        }
    }

    private void tick() {
        long now = System.currentTimeMillis();
        long elapsed = Math.max(0, (now - lastTick) / 1000L);
        if (elapsed == 0) return;
        long intervalStart = lastTick;
        lastTick += elapsed * 1000L;
        long carriedElapsed = Math.max(0L, (now - Math.max(intervalStart, runtimeStart)) / 1000L);
        updateCarriers();
        List<Component> alarms = new ArrayList<>();
        for (Stash stash : new ArrayList<>(stashes.values())) {
            long stashElapsed = stash.breachUntil > 0
                    ? Math.max(0L, (Math.min(now, stash.breachUntil) - intervalStart) / 1000L)
                    : elapsed;
            for (int slot = 0; slot < stash.inventory.getSize(); slot++) {
                ItemStack item = stash.inventory.getItem(slot);
                String id = plugin.getLegendaryId(item);
                if (id == null) continue;
                long previous = cloak(item);
                long next = CloakPool.advance(previous, stashElapsed, cloakLimit(), true);
                setCloak(item, next);
                stash.inventory.setItem(slot, item);
                if (previous > 0 && next == 0) {
                    notifyCloakExpired(stash, id);
                    plugin.refreshTracker();
                }
            }
            if (stash.breachUntil > 0) {
                if (now >= stash.breachUntil) finishBreach(stash);
                else {
                    long seconds = (stash.breachUntil - now + 999L) / 1000L;
                    alarms.add(Component.text("Stash Breach at " + coordinates(stash.placed) + " - "
                            + String.format("%02d:%02d", seconds / 60, seconds % 60) + " remaining", NamedTextColor.RED));
                }
            }
        }
        if (!alarms.isEmpty()) {
            Component alarm = alarms.get((int) ((now / 1000L) % alarms.size()));
            for (Player player : Bukkit.getOnlinePlayers()) player.sendActionBar(alarm);
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            Inventory inventory = player.getInventory();
            for (int slot = 0; slot < inventory.getSize(); slot++) {
                ItemStack item = inventory.getItem(slot);
                if (plugin.getLegendaryId(item) != null) {
                    setCloak(item, CloakPool.advance(cloak(item), carriedElapsed, cloakLimit(), false));
                    inventory.setItem(slot, item);
                }
            }
            ItemStack cursor = player.getOpenInventory().getCursor();
            if (plugin.getLegendaryId(cursor) != null) {
                setCloak(cursor, CloakPool.advance(cloak(cursor), carriedElapsed, cloakLimit(), false));
                player.getOpenInventory().setCursor(cursor);
            }
        }
        if ((!stashes.isEmpty() || !pendingNotifications.isEmpty()) && !save()) {
            for (Stash stash : stashes.values()) closeViewers(stash);
        }
    }

    private void updateCarriers() {
        if (stashes.values().stream().noneMatch(stash -> stash.placed == null)) return;
        Set<UUID> found = new HashSet<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            for (ItemStack item : player.getInventory().getContents()) updateCarrier(item, player, found);
            updateCarrier(player.getOpenInventory().getCursor(), player, found);
        }
        for (World world : Bukkit.getWorlds()) {
            for (Item item : world.getEntitiesByClass(Item.class)) {
                Stash stash = tokenStash(item.getItemStack());
                if (stash != null && stash.placed == null && found.add(stash.owner)) {
                    stash.carrier = null;
                    stash.lastCarrierLocation = item.getLocation();
                }
            }
        }
        for (Stash stash : stashes.values()) {
            if (stash.placed == null && !found.contains(stash.owner)
                    && (stash.carrier == null || Bukkit.getPlayer(stash.carrier) != null)) {
                stash.carrier = null;
                stash.lastCarrierLocation = null;
            }
        }
    }

    private void updateCarrier(ItemStack item, Player player, Set<UUID> found) {
        Stash stash = tokenStash(item);
        if (stash != null && stash.placed == null && found.add(stash.owner)) {
            stash.carrier = player.getUniqueId();
            stash.lastCarrierLocation = player.getLocation();
        }
    }

    private void finishBreach(Stash stash) {
        Location location = stash.placed;
        if (location == null || location.getWorld() == null) {
            plugin.getLogger().severe("Cannot finish breach for " + stash.owner + ": chest world is unavailable.");
            return;
        }
        closeViewers(stash);
        ItemStack[] contents = stash.inventory.getContents();
        stash.inventory.clear();
        stashes.remove(stash.owner);
        if (!save()) {
            stashes.put(stash.owner, stash);
            stash.inventory.setContents(contents);
            return;
        }
        Block block = location.getBlock();
        if (block.getType() == Material.ENDER_CHEST) block.setType(Material.AIR, false);
        else plugin.getLogger().warning("Breached stash block was missing for " + stash.owner + " at " + location);
        Location drop = location.clone().add(0.5, 0.5, 0.5);
        for (ItemStack item : contents) {
            if (item != null && !item.getType().isAir()) location.getWorld().dropItemNaturally(drop, item);
        }
        location.getWorld().playSound(drop, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 3.0f, 0.7f);
        location.getWorld().playSound(drop, Sound.BLOCK_GLASS_BREAK, 3.0f, 0.5f);
        Bukkit.broadcast(Component.text("Stash breach completed at " + coordinates(location) + ".", NamedTextColor.RED));
    }

    private long cloakLimit() {
        Object value = plugin.getConfig().get("legendary.stash-cloak-minutes");
        if (!(value instanceof Number number) || number.longValue() < 0
                || number.longValue() > Long.MAX_VALUE / 60L) {
            plugin.warnConfigOnce("legendary.stash-cloak-minutes", "Expected a non-negative number of minutes; using 960.");
            return 960L * 60L;
        }
        return number.longValue() * 60L;
    }

    private long cloak(ItemStack item) {
        Long seconds = item.getItemMeta().getPersistentDataContainer().get(cloakKey, PersistentDataType.LONG);
        return seconds == null ? cloakLimit() : Math.max(0L, Math.min(cloakLimit(), seconds));
    }

    private void setCloak(ItemStack item, long seconds) {
        ItemMeta meta = item.getItemMeta();
        meta.getPersistentDataContainer().set(cloakKey, PersistentDataType.LONG, seconds);
        item.setItemMeta(meta);
    }

    private void notifyCloakExpired(Stash stash, String id) {
        UUID owner = stash.owner;
        String configuredOwner = plugin.getConfig().getString("owners." + id);
        if (configuredOwner != null) {
            try {
                owner = UUID.fromString(configuredOwner);
            } catch (IllegalArgumentException exception) {
                plugin.getLogger().warning("Invalid Legendary owner for " + id + ": " + configuredOwner);
            }
        }
        LegendaryItem definition = plugin.getRegistry().getById(id);
        notifyOwner(owner, "Your " + (definition == null ? id : definition.displayName()) + "'s stash cloak has expired.");
    }

    private void notifyOwner(UUID owner, String message) {
        Player player = Bukkit.getPlayer(owner);
        if (player != null) player.sendMessage(Component.text(message, NamedTextColor.RED));
        else pendingNotifications.computeIfAbsent(owner, ignored -> new ArrayList<>()).add(message);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        List<String> messages = pendingNotifications.remove(event.getPlayer().getUniqueId());
        if (messages != null) {
            for (String message : messages) event.getPlayer().sendMessage(Component.text(message, NamedTextColor.RED));
            save();
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        updateCarriers();
        save();
    }

    List<Target> targets() {
        List<Target> targets = new ArrayList<>();
        for (Stash stash : stashes.values()) {
            for (ItemStack item : stash.inventory.getContents()) {
                String id = plugin.getLegendaryId(item);
                if (id == null) continue;
                long remaining = cloak(item);
                if (remaining > 0) {
                    targets.add(new Target(id, null, String.format("Hidden (%02d:%02d:%02d)",
                            remaining / 3600, remaining / 60 % 60, remaining % 60)));
                } else {
                    Location location = stash.placed == null ? stash.lastCarrierLocation : stash.placed;
                    String status = location == null ? "Stash location unknown"
                            : (stash.placed == null ? "Carried at " : "Stashed at ") + coordinates(location);
                    targets.add(new Target(id, location, status));
                }
            }
        }
        return targets;
    }

    boolean containsLegendary(String id) {
        for (Stash stash : stashes.values()) {
            for (ItemStack item : stash.inventory.getContents()) {
                if (id.equals(plugin.getLegendaryId(item))) return true;
            }
        }
        return false;
    }

    void removeLegendaries(Set<String> ids) {
        for (Stash stash : stashes.values()) {
            for (int slot = 0; slot < stash.inventory.getSize(); slot++) {
                ItemStack item = stash.inventory.getItem(slot);
                String id = plugin.getLegendaryId(item);
                if (id != null && ids.contains(id)) stash.inventory.setItem(slot, null);
            }
        }
        save();
    }

    private String coordinates(Location location) {
        return location.getBlockX() + ", " + location.getBlockY() + ", " + location.getBlockZ();
    }

    private void load() {
        if (!file.exists()) return;
        YamlConfiguration data = new YamlConfiguration();
        try {
            data.load(file);
            ConfigurationSection section = data.getConfigurationSection("stashes");
            if (section != null) {
                for (String key : section.getKeys(false)) {
                    ConfigurationSection entry = section.getConfigurationSection(key);
                    UUID owner = UUID.fromString(key);
                    UUID token = UUID.fromString(entry.getString("token"));
                    Stash stash = new Stash(owner, entry.getString("owner-name", key), token, newInventory(owner));
                    stash.placed = readLocation(entry.getConfigurationSection("placed"));
                    stash.lastCarrierLocation = readLocation(entry.getConfigurationSection("carrier-location"));
                    String carrier = entry.getString("carrier");
                    if (carrier != null) stash.carrier = UUID.fromString(carrier);
                    stash.breachUntil = entry.getLong("breach-until");
                    ConfigurationSection contents = entry.getConfigurationSection("contents");
                    if (contents != null) {
                        for (String slot : contents.getKeys(false)) {
                            int index = Integer.parseInt(slot);
                            ItemStack item = ItemStack.deserializeBytes(Base64.getDecoder().decode(contents.getString(slot)));
                            stash.inventory.setItem(index, item);
                        }
                    }
                    stashes.put(owner, stash);
                }
            }
            ConfigurationSection messages = data.getConfigurationSection("notifications");
            if (messages != null) {
                for (String key : messages.getKeys(false)) pendingNotifications.put(UUID.fromString(key), messages.getStringList(key));
            }
            lastTick = data.getLong("last-tick", System.currentTimeMillis());
        } catch (IOException | org.bukkit.configuration.InvalidConfigurationException | IllegalArgumentException exception) {
            throw new IllegalStateException("Cannot load physical-stashes.yml; refusing to discard stash data.", exception);
        }
    }

    private Location readLocation(ConfigurationSection section) {
        if (section == null) return null;
        String worldName = section.getString("world");
        World world = worldName == null ? null : Bukkit.getWorld(worldName);
        if (world == null) throw new IllegalStateException("Stash world is unavailable: " + worldName);
        return new Location(world, section.getDouble("x"), section.getDouble("y"), section.getDouble("z"));
    }

    private void writeLocation(YamlConfiguration data, String path, Location location) {
        if (location == null) return;
        data.set(path + ".world", location.getWorld().getName());
        data.set(path + ".x", location.getX());
        data.set(path + ".y", location.getY());
        data.set(path + ".z", location.getZ());
    }

    private boolean save() {
        YamlConfiguration data = new YamlConfiguration();
        data.set("last-tick", lastTick);
        for (Stash stash : stashes.values()) {
            String path = "stashes." + stash.owner;
            data.set(path + ".owner-name", stash.ownerName);
            data.set(path + ".token", stash.token.toString());
            data.set(path + ".carrier", stash.carrier == null ? null : stash.carrier.toString());
            data.set(path + ".breach-until", stash.breachUntil);
            writeLocation(data, path + ".placed", stash.placed);
            writeLocation(data, path + ".carrier-location", stash.lastCarrierLocation);
            for (int slot = 0; slot < stash.inventory.getSize(); slot++) {
                ItemStack item = stash.inventory.getItem(slot);
                if (item != null && !item.getType().isAir()) {
                    data.set(path + ".contents." + slot, Base64.getEncoder().encodeToString(item.serializeAsBytes()));
                }
            }
        }
        pendingNotifications.forEach((owner, messages) -> data.set("notifications." + owner, messages));
        File temporary = new File(file.getParentFile(), file.getName() + ".tmp");
        try {
            Files.createDirectories(file.getParentFile().toPath());
            data.save(temporary);
            try {
                Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException exception) {
                plugin.getLogger().warning("Atomic stash saves are unavailable; using a non-atomic replacement.");
                Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            if (!storageHealthy) {
                storageHealthy = true;
                Bukkit.broadcast(Component.text("Stash storage is available again.", NamedTextColor.GREEN));
            }
            return true;
        } catch (IOException exception) {
            plugin.getLogger().severe("Could not save physical stashes: " + exception.getMessage());
            if (storageHealthy) {
                storageHealthy = false;
                Bukkit.broadcast(Component.text("Stash storage could not be saved; stash access has been disabled.", NamedTextColor.RED));
            }
            return false;
        }
    }

    void shutdown() {
        for (Stash stash : stashes.values()) closeViewers(stash);
        save();
    }
}
