package com.l413.legendary;

import com.destroystokyo.paper.ParticleBuilder;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.entity.Trident;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.configuration.file.YamlConfiguration;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

public class LegendaryPlugin extends JavaPlugin implements Listener {
    private NamespacedKey itemKey;
    private NamespacedKey shurikenProjectileKey;
    private NamespacedKey combatTagKey;
    private LegendaryRegistry registry;
    private LifestealManager lifestealManager;
    private LegendarySettingsMenu legendarySettingsMenu;
    private StashManager stashManager;
    private PhysicalStashManager physicalStashes;
    private ServerEvents serverEvents;
    private AstralArmorManager astralArmor;
    private CharmManager charmManager;
    private LegendaryListener legendaryListener;
    private LegendaryTrackerMenu trackerMenu;
    private final Map<String, Long> ownershipAnnouncementCooldowns = new HashMap<>();
    private final Set<String> configWarnings = new HashSet<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        mergePackagedConfigDefaults();
        this.itemKey = new NamespacedKey(this, "legendary_id");
        this.shurikenProjectileKey = new NamespacedKey(this, "shuriken_projectile");
        this.combatTagKey = new NamespacedKey(this, "last_player_combat_damage");
        this.registry = new LegendaryRegistry(this);
        this.lifestealManager = new LifestealManager(this);
        this.legendarySettingsMenu = new LegendarySettingsMenu(this);
        this.stashManager = new StashManager(this);
        this.serverEvents = new ServerEvents(this, lifestealManager);
        this.physicalStashes = new PhysicalStashManager(this);
        this.physicalStashes.registerRecipes();
        this.astralArmor = new AstralArmorManager(this);
        this.charmManager = new CharmManager(this);
        this.charmManager.registerRecipes();
        this.lifestealManager.registerHeartRecipe();

        this.legendaryListener = new LegendaryListener(this);
        Bukkit.getPluginManager().registerEvents(this.legendaryListener, this);
        Bukkit.getPluginManager().registerEvents(new LegendaryStorageListener(this), this);
        Bukkit.getPluginManager().registerEvents(this.stashManager, this);
        Bukkit.getPluginManager().registerEvents(this.physicalStashes, this);
        Bukkit.getPluginManager().registerEvents(this.serverEvents, this);
        Bukkit.getPluginManager().registerEvents(this.astralArmor, this);
        Bukkit.getPluginManager().registerEvents(this.charmManager, this);
        Bukkit.getPluginManager().registerEvents(this.lifestealManager, this);
        Bukkit.getPluginManager().registerEvents(this.legendarySettingsMenu, this);
        trackerMenu = new LegendaryTrackerMenu(this, physicalStashes);
        Bukkit.getPluginManager().registerEvents(trackerMenu, this);
        Objects.requireNonNull(getCommand("tracker")).setExecutor(trackerMenu);
        Bukkit.getPluginManager().registerEvents(this, this);

        registerCommands();
        refreshAllLoadedLegendaryItems();
        physicalStashes.refreshStoredItems();
        removeOldTrackerDisplays();

        Bukkit.getScheduler().runTaskTimer(this, this::applyLegendaryOverloadPenalty, 20L, 20L);
        Bukkit.getScheduler().runTaskTimer(this, this.astralArmor::tick, 1L, 1L);
        Bukkit.getScheduler().runTaskTimer(this, this.charmManager::tick, 1L, 20L);
        Bukkit.getScheduler().runTaskTimer(this, this::refreshOnlineSpecialItems, 20L, 20L);

        getLogger().info("Legends and Lifesteal enabled with " + registry.getAll().size() + " legendary item(s).");
    }

    @Override
    public void onDisable() {
        if (trackerMenu != null) {
            trackerMenu.shutdown();
        }
        if (physicalStashes != null) {
            physicalStashes.shutdown();
        }
        if (charmManager != null) {
            charmManager.shutdown();
        }
        if (legendaryListener != null) {
            legendaryListener.shutdown();
        }
        if (astralArmor != null) {
            astralArmor.shutdown();
        }
        if (serverEvents != null) {
            serverEvents.shutdown();
        }
        if (stashManager != null) {
            stashManager.shutdown();
        }
    }

    @EventHandler
    public void onLegendaryOwnerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        if (!"drop".equalsIgnoreCase(getConfig().getString("legendary.logout-behavior", "inventory"))) {
            return;
        }
        for (int slot = 0; slot < player.getInventory().getSize(); slot++) {
            ItemStack item = player.getInventory().getItem(slot);
            if (getLegendaryId(item) != null) {
                player.getWorld().dropItemNaturally(player.getLocation(), item.clone());
                player.getInventory().setItem(slot, null);
            }
        }
    }

    @EventHandler
    public void onLegendaryOwnerJoin(PlayerJoinEvent event) {
        refreshPlayerLegendaryItems(event.getPlayer());
    }

    @EventHandler
    public void onLegendaryChunkLoad(ChunkLoadEvent event) {
        refreshLoadedChunk(event.getChunk());
    }

    private void removeOldTrackerDisplays() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            var board = player.getScoreboard();
            var objective = board.getObjective("legendary_track");
            if (objective != null) objective.unregister();
            for (String name : List.of("legendary_gold", "legendary_cyan", "legendary_white",
                    "legendary_green", "legendary_blue", "legendary_dark_aqua",
                    "legendary_purple", "legendary_lime")) {
                var team = board.getTeam(name);
                if (team != null) team.unregister();
            }
        }
    }

    private void registerCommands() {
        if (getCommand("charm") != null) {
            getCommand("charm").setExecutor(charmManager);
        }
        if (getCommand("stash") != null) {
            getCommand("stash").setExecutor(physicalStashes);
        }
        if (getCommand("unstash") != null) {
            getCommand("unstash").setExecutor(stashManager);
        }
        this.registerCommand("lifesteal", new BasicCommand() {
            @Override
            public void execute(CommandSourceStack source, String[] args) {
                if (!source.getSender().isOp()) {
                    source.getSender().sendMessage(Component.text("You must be an operator to use this command.", NamedTextColor.RED));
                    return;
                }
                String subcommand = args.length == 0 ? "settings" : args[0].toLowerCase();
                switch (subcommand) {
                    case "settings" -> {
                        if (source.getSender() instanceof Player player) {
                            lifestealManager.openSettings(player);
                        } else {
                            source.getSender().sendMessage(Component.text("Only players can open the Lifesteal settings.", NamedTextColor.RED));
                        }
                    }

                    case "give", "giveheart" -> {
                        if (args.length != 1 || !(source.getSender() instanceof Player player)) {
                            source.getSender().sendMessage(Component.text("Usage: /lifesteal give", NamedTextColor.RED));
                            return;
                        }
                        lifestealManager.giveHeart(player);
                    }
                    case "set", "sethearts" -> setHeartsCommand(source, args);
                    default -> source.getSender().sendMessage(Component.text(
                            "Usage: /lifesteal <settings|give|set>",
                            NamedTextColor.YELLOW
                    ));
                }
            }

            @Override
            public Collection<String> suggest(CommandSourceStack source, String[] args) {
                if (args.length <= 1) {
                    return List.of("settings", "give", "set");
                }
                if (args.length == 2 && ("set".equalsIgnoreCase(args[0]) || "sethearts".equalsIgnoreCase(args[0]))) {
                    return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
                }
                return List.of();
            }
        });

        this.registerCommand("extract", new BasicCommand() {
            @Override
            public void execute(CommandSourceStack source, String[] args) {
                if (!(source.getSender() instanceof Player player)) {
                    source.getSender().sendMessage(Component.text("Only players can extract hearts.", NamedTextColor.RED));
                    return;
                }
                if (args.length != 1) {
                    player.sendMessage(Component.text("Usage: /extract <items>", NamedTextColor.RED));
                    return;
                }
                try {
                    lifestealManager.extractHearts(player, Integer.parseInt(args[0]));
                } catch (NumberFormatException exception) {
                    player.sendMessage(Component.text("Enter a positive whole number of items.", NamedTextColor.RED));
                }
            }

            @Override
            public Collection<String> suggest(CommandSourceStack source, String[] args) {
                return args.length <= 1 ? List.of("1", "2", "4") : List.of();
            }
        });

        this.registerCommand("legendary", new BasicCommand() {
            @Override
            public void execute(CommandSourceStack source, String[] args) {
                if (args.length > 0 && args[0].equalsIgnoreCase("event")) {
                    if (!source.getSender().hasPermission("legendary.admin")) {
                        source.getSender().sendMessage(Component.text("You do not have permission to manage events.", NamedTextColor.RED));
                    } else {
                        serverEvents.command(source.getSender(), args);
                    }
                    return;
                }
                if (!source.getSender().isOp()) {
                    source.getSender().sendMessage(Component.text("You must be an operator to use this command.", NamedTextColor.RED));
                    return;
                }
                if (args.length == 0) {
                    source.getSender().sendMessage(Component.text(
                            "Usage: /legendary <give|destroyall|settings|reload|event>",
                            NamedTextColor.YELLOW
                    ));
                    return;
                }
                switch (args[0].toLowerCase()) {
                    case "settings" -> {
                        if (source.getSender() instanceof Player player) {
                            legendarySettingsMenu.openSettings(player);
                        } else {
                            source.getSender().sendMessage(Component.text("Only players can open Legendary settings.", NamedTextColor.RED));
                        }
                    }
                    case "give" -> giveLegendaryCommand(source, args);
                    case "destroyall" -> {
                        int destroyed = destroyAllLegendaries();
                        source.getSender().sendMessage(Component.text(
                                "Destroyed all legendary items and released " + destroyed + " item type(s).",
                                NamedTextColor.GREEN
                        ));
                    }
                    case "reload" -> {
                        reloadPluginConfiguration();
                        source.getSender().sendMessage(Component.text(
                                "Legends and Lifesteal configuration and recipes reloaded.",
                                NamedTextColor.GREEN
                        ));
                    }
                    default -> source.getSender().sendMessage(Component.text(
                            "Usage: /legendary <give|destroyall|settings|reload|event>",
                            NamedTextColor.YELLOW
                    ));
                }
            }

            @Override
            public Collection<String> suggest(CommandSourceStack source, String[] args) {
                if (args.length <= 1) {
                    if (!source.getSender().isOp()) {
                        return source.getSender().hasPermission("legendary.admin") ? List.of("event") : List.of();
                    }
                    return List.of("give", "destroyall", "settings", "reload", "event");
                }
                if ("event".equalsIgnoreCase(args[0]) && source.getSender().hasPermission("legendary.admin")) {
                    if (args.length == 2) return List.of("bloodmoon", "supplydrop");
                    if (args.length == 3 && (args[1].equalsIgnoreCase("bloodmoon") || args[1].equalsIgnoreCase("supplydrop"))) {
                        return List.of("start", "stop");
                    }
                }
                if (args.length == 2 && "give".equalsIgnoreCase(args[0])) {
                    return giveItemIds();
                }
                return List.of();
            }
        });
    }

    private void mergePackagedConfigDefaults() {
        try (InputStream resource = Objects.requireNonNull(getResource("config.yml"), "Packaged config.yml is missing.")) {
            YamlConfiguration defaults = YamlConfiguration.loadConfiguration(
                    new InputStreamReader(resource, StandardCharsets.UTF_8)
            );
            String heartUnitsVersionPath = "lifesteal.heart-units-version";
            if (!getConfig().contains(heartUnitsVersionPath, true)) {
                // Unversioned configurations used full-heart values.
                getConfig().set(heartUnitsVersionPath, 1);
            }
            String armorVersionPath = "legendary.armor-balance-version";
            if (!getConfig().contains(armorVersionPath, true)) {
                String healthPath = "item-stats.items.astral_chestplate.max-health-bonus";
                if (getConfig().contains(healthPath, true) && getConfig().getDouble(healthPath) == 2.0) {
                    getConfig().set(healthPath, 4.0);
                }
                String speedPath = "effects.astral_leggings.speed.amplifier";
                if (getConfig().contains(speedPath, true) && getConfig().getInt(speedPath) == 0) {
                    getConfig().set(speedPath, 1);
                }
                getConfig().set(armorVersionPath, 1);
            }
            String leggingsSpeedVersionPath = "legendary.leggings-speed-version";
            if (!getConfig().contains(leggingsSpeedVersionPath, true)) {
                String speedPath = "effects.astral_leggings.speed.amplifier";
                if (getConfig().contains(speedPath, true) && getConfig().getInt(speedPath) == 1) {
                    getConfig().set(speedPath, 0);
                }
                getConfig().set(leggingsSpeedVersionPath, 1);
            }
            String moonSpawnVersionPath = "legendary.blood-moon-spawn-version";
            if (!getConfig().contains(moonSpawnVersionPath, true)) {
                String chancePath = "events.blood-moon.crazy-mob-chance";
                if (getConfig().contains(chancePath, true) && getConfig().getDouble(chancePath) == 0.02) {
                    getConfig().set(chancePath, 0.05);
                }
                getConfig().set(moonSpawnVersionPath, 1);
            }
            String rideVersionPath = "legendary.shuriken-ride-version";
            if (!getConfig().contains(rideVersionPath, true)) {
                String ridePath = "abilities.storm_shuriken.ride.";
                if (getConfig().contains(ridePath + "cooldown-seconds", true)
                        && getConfig().getDouble(ridePath + "cooldown-seconds") == 8.0) {
                    getConfig().set(ridePath + "cooldown-seconds", 20);
                }
                if (getConfig().contains(ridePath + "duration-seconds", true)
                        && getConfig().getDouble(ridePath + "duration-seconds") == 3.0) {
                    getConfig().set(ridePath + "duration-seconds", 2.0);
                }
                if (getConfig().contains(ridePath + "speed", true)
                        && getConfig().getDouble(ridePath + "speed") == 1.8) {
                    getConfig().set(ridePath + "speed", 1.0);
                }
                getConfig().set(rideVersionPath, 1);
            }
            String repairVersionPath = "legendary.heart-repair-version";
            if (!getConfig().contains(repairVersionPath, true)) {
                String repairPath = "item-stats.heart-repair-fraction";
                if (getConfig().contains(repairPath, true) && getConfig().getDouble(repairPath) == 0.33) {
                    getConfig().set(repairPath, 1.0);
                }
                getConfig().set(repairVersionPath, 1);
            }
            getConfig().setDefaults(defaults);
            getConfig().options().copyDefaults(true);
            saveConfig();
        } catch (IOException exception) {
            throw new IllegalStateException("Could not load packaged config.yml defaults.", exception);
        }
    }

    public void reloadPluginConfiguration() {
        astralArmor.clearEffects();
        reloadConfig();
        configWarnings.clear();
        mergePackagedConfigDefaults();
        registry.reloadRecipes();
        lifestealManager.registerHeartRecipe();
        charmManager.registerRecipes();
        physicalStashes.registerRecipes();
        refreshAllLoadedLegendaryItems();
        astralArmor.tick();
    }

    private void refreshAllLoadedLegendaryItems() {
        for (World world : Bukkit.getWorlds()) {
            for (Chunk chunk : world.getLoadedChunks()) {
                refreshLoadedChunk(chunk);
            }
        }
    }

    private void refreshLoadedChunk(Chunk chunk) {
        for (BlockState state : chunk.getTileEntities()) {
            if (state instanceof Container container) {
                refreshInventory(container.getInventory());
            }
        }
        for (Entity entity : chunk.getEntities()) {
            if (entity instanceof Player player) {
                refreshPlayerLegendaryItems(player);
            } else if (entity instanceof Item item) {
                ItemStack stack = refreshLoadedItem(item.getItemStack());
                item.setItemStack(stack);
            } else if (entity instanceof Trident trident) {
                ItemStack stack = refreshLoadedItem(trident.getItemStack());
                trident.setItemStack(stack);
            } else if (entity instanceof Snowball snowball
                    && snowball.getPersistentDataContainer().has(shurikenProjectileKey, PersistentDataType.BYTE)) {
                ItemStack stack = refreshLoadedItem(snowball.getItem());
                snowball.setItem(stack);
            } else if (entity instanceof ItemFrame itemFrame) {
                ItemStack stack = refreshLoadedItem(itemFrame.getItem());
                itemFrame.setItem(stack);
            } else if (entity instanceof ArmorStand armorStand && armorStand.getEquipment() != null) {
                ItemStack[] equipment = armorStand.getEquipment().getArmorContents();
                for (int slot = 0; slot < equipment.length; slot++) {
                    equipment[slot] = refreshLoadedItem(equipment[slot]);
                }
                armorStand.getEquipment().setArmorContents(equipment);
                ItemStack hand = refreshLoadedItem(armorStand.getEquipment().getItemInMainHand());
                armorStand.getEquipment().setItemInMainHand(hand);
                ItemStack offhand = refreshLoadedItem(armorStand.getEquipment().getItemInOffHand());
                armorStand.getEquipment().setItemInOffHand(offhand);
            } else if (entity instanceof InventoryHolder holder) {
                refreshInventory(holder.getInventory());
            }
        }
    }

    private void refreshPlayerLegendaryItems(Player player) {
        refreshInventory(player.getInventory());
        refreshInventory(player.getEnderChest());
        charmManager.refreshEquippedModel(player);
        ItemStack cursor = player.getOpenInventory().getCursor();
        boolean heartChanged = lifestealManager.refreshHeartLore(cursor);
        ItemStack updated = refreshSpecialItem(cursor);
        if (heartChanged || updated != null) {
            player.getOpenInventory().setCursor(updated == null ? cursor : updated);
        }
    }

    private void refreshInventory(Inventory inventory) {
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (getLegendaryId(stack) != null || lifestealManager.isHeart(stack)) {
                refreshLegendaryStack(stack);
                inventory.setItem(slot, stack);
            } else {
                ItemStack updated = refreshSpecialItem(stack);
                if (updated != null) inventory.setItem(slot, updated);
            }
        }
    }

    private void refreshLegendaryStack(ItemStack stack) {
        lifestealManager.refreshHeartLore(stack);
        String id = getLegendaryId(stack);
        LegendaryItem definition = id == null ? null : registry.getById(id);
        if (definition != null) {
            definition.refreshConfigurableData(stack, this);
        }
    }

    public void refreshLegendaryItemStack(ItemStack stack) {
        refreshLegendaryStack(stack);
    }

    private ItemStack refreshLoadedItem(ItemStack stack) {
        ItemStack updated = refreshSpecialItem(stack);
        if (updated != null) stack = updated;
        refreshLegendaryStack(stack);
        return stack;
    }

    private ItemStack refreshSpecialItem(ItemStack stack) {
        ItemStack updated = charmManager.refreshItem(stack);
        if (updated != null) return updated;
        return physicalStashes.refreshItemModel(stack) ? stack : null;
    }

    void refreshSpecialItems(Inventory inventory) {
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            ItemStack updated = refreshSpecialItem(stack);
            if (updated != null) inventory.setItem(slot, updated);
        }
    }

    private void refreshOnlineSpecialItems() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            refreshSpecialItems(player.getInventory());
            ItemStack cursor = player.getOpenInventory().getCursor();
            ItemStack updated = refreshSpecialItem(cursor);
            if (updated != null) player.getOpenInventory().setCursor(updated);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInventoryOpen(InventoryOpenEvent event) {
        refreshSpecialItems(event.getInventory());
    }

    @EventHandler(ignoreCancelled = true)
    public void onSpecialItemSpawn(ItemSpawnEvent event) {
        ItemStack stack = event.getEntity().getItemStack();
        ItemStack updated = refreshSpecialItem(stack);
        if (updated != null) event.getEntity().setItemStack(updated);
    }

    double getHeartRepairFraction() {
        String path = "item-stats.heart-repair-fraction";
        Object configured = getConfig().get(path);
        if (!(configured instanceof Number number) || !Double.isFinite(number.doubleValue())) {
            warnConfigOnce(path, "Expected a number from 0 to 1; using 1.");
            return 1.0;
        }
        double value = number.doubleValue();
        if (value < 0.0 || value > 1.0) {
            warnConfigOnce(path, "Expected a number from 0 to 1; clamping the value.");
        }
        return Math.max(0.0, Math.min(1.0, value));
    }

    AstralArmorManager getAstralArmor() {
        return astralArmor;
    }

    void warnConfigOnce(String path, String message) {
        if (configWarnings.add(path)) {
            getLogger().warning("Invalid configuration at '" + path + "': " + message);
        }
    }

    private void setHeartsCommand(CommandSourceStack source, String[] args) {
        if (args.length != 3) {
            source.getSender().sendMessage(Component.text(
                    "Usage: /lifesteal set <player> <hearts|reset>",
                    NamedTextColor.RED
            ));
            return;
        }

        org.bukkit.OfflinePlayer target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            target = Bukkit.getOfflinePlayerIfCached(args[1]);
        }
        if (target == null) {
            source.getSender().sendMessage(Component.text(
                    "Player not found. They must be online or have joined this server before.",
                    NamedTextColor.RED
            ));
            return;
        }

        if ("reset".equalsIgnoreCase(args[2])) {
            lifestealManager.resetHeartCount(target);
            source.getSender().sendMessage(Component.text(
                    "Reset " + args[1] + "'s heart count to the configured starting amount.",
                    NamedTextColor.GREEN
            ));
            return;
        }

        try {
            double hearts = Double.parseDouble(args[2]);
            if (!Double.isFinite(hearts) || hearts < 0.0) {
                throw new NumberFormatException();
            }
            lifestealManager.setHeartCount(target, hearts);
            source.getSender().sendMessage(Component.text(
                    "Set " + args[1] + "'s heart count to " + lifestealManager.formatHeartCount(hearts) + " hearts.",
                    NamedTextColor.GREEN
            ));
        } catch (NumberFormatException exception) {
            source.getSender().sendMessage(Component.text(
                    "Heart count must be a non-negative number of hearts or 'reset'.",
                    NamedTextColor.RED
            ));
        }
    }

    private void giveLegendaryCommand(CommandSourceStack source, String[] args) {
        if (args.length != 2 || !(source.getSender() instanceof Player player)) {
            source.getSender().sendMessage(Component.text("Usage: /legendary give <item_id> (players only)", NamedTextColor.RED));
            return;
        }
        String id = args[1].toLowerCase(java.util.Locale.ROOT);
        if ("stash_chest".equals(id)) {
            physicalStashes.giveStashChest(player);
            return;
        }
        if (charmManager.itemIds().contains(id) || "breach_key".equals(id)) {
            ItemStack special = "breach_key".equals(id)
                    ? physicalStashes.breachKeyItem() : charmManager.createItem(id);
            player.getInventory().addItem(special).values()
                    .forEach(stack -> player.getWorld().dropItemNaturally(player.getLocation(), stack));
            player.sendMessage(Component.text("Gave " + id + ".", NamedTextColor.GREEN));
            return;
        }
        LegendaryItem item = registry.getById(id);
        if (item == null) {
            String available = String.join(", ", giveItemIds());
            source.getSender().sendMessage(Component.text("Unknown item ID. Available IDs: " + available, NamedTextColor.RED));
            return;
        }
        if (!claimLegendary(item.id(), player)) {
            player.sendMessage(Component.text("That legendary item is already claimed.", NamedTextColor.RED));
            return;
        }
        Map<Integer, ItemStack> overflow = player.getInventory().addItem(item.createItemStack(this));
        overflow.values().forEach(stack -> player.getWorld().dropItemNaturally(player.getLocation(), stack));
        player.sendMessage(Component.text("Gave " + item.displayName() + " (" + item.id() + ").", NamedTextColor.GREEN));
    }

    private List<String> giveItemIds() {
        List<String> ids = new ArrayList<>(registry.getAll().stream().map(LegendaryItem::id).toList());
        ids.addAll(charmManager.itemIds().stream().sorted().toList());
        ids.add("stash_chest");
        ids.add("breach_key");
        return ids;
    }

    public void trackDroppedLegendary(Item item) {
        String id = getLegendaryId(item.getItemStack());
        if (id == null || stashManager == null) {
            return;
        }
        item.setUnlimitedLifetime(true);
        item.setInvulnerable(true);
        stashManager.updateGroundLocation(id, item.getLocation());
    }

    public void clearDroppedLegendary(String legendaryId) {
        if (stashManager != null) {
            stashManager.clearGroundLocation(legendaryId);
        }
    }

    void spawnBeaconBeam(Location base, Color beamColor) {
        World world = base.getWorld();
        if (world == null) return;

        double x = base.getX();
        double z = base.getZ();
        int startY = base.getBlockY();
        int maxY = Math.min(world.getMaxHeight(), startY + 220);

        Particle.DustOptions beamCore = new Particle.DustOptions(beamColor, 2.5f);

        for (int y = startY; y <= maxY; y += 2) {
            int heightAboveSource = y - startY;
            Location point = new Location(world, x, y, z);

            if (heightAboveSource < 16) {
                if (heightAboveSource % 8 != 0) {
                    continue;
                }
                new ParticleBuilder(Particle.DUST)
                        .location(point)
                        .count(1)
                        .offset(0.04, 0.06, 0.04)
                        .data(new Particle.DustOptions(beamColor, 0.7f))
                        .force(true)
                        .spawn();
                continue;
            }

            new ParticleBuilder(Particle.END_ROD)
                    .location(point)
                    .count(1)
                    .offset(0.05, 0.05, 0.05)
                    .speed(0.0)
                    .force(true)
                    .spawn();

            new ParticleBuilder(Particle.DUST)
                    .location(point)
                    .count(2)
                    .offset(0.12, 0.2, 0.12)
                    .data(beamCore)
                    .force(true)
                    .spawn();
        }
    }

    public Color getLegendaryColor(String legendaryId) {
        return switch (legendaryId) {
            case "astral_sovereign" -> Color.fromRGB(0xFFD700);
            case "mjolnir" -> Color.WHITE;
            case "storm_shuriken" -> Color.fromRGB(0x55FFFF);
            case "astral_excavator" -> Color.fromRGB(0x55FF55);
            case "astral_helmet" -> Color.fromRGB(0x5599FF);
            case "astral_chestplate" -> Color.fromRGB(0x008B8B);
            case "astral_leggings" -> Color.fromRGB(0xCC66FF);
            case "astral_boots" -> Color.fromRGB(0xFF66CC);
            default -> Color.fromRGB(255, 200, 40);
        };
    }

    Set<String> getLegendaryIdsInInventory(Player player) {
        Set<String> ids = new java.util.LinkedHashSet<>();
        for (ItemStack stack : player.getInventory().getContents()) {
            String id = getLegendaryId(stack);
            if (id != null) {
                ids.add(id);
            }
        }
        String cursorId = getLegendaryId(player.getOpenInventory().getCursor());
        if (cursorId != null) {
            ids.add(cursorId);
        }
        return ids;
    }

    private void applyLegendaryOverloadPenalty() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.getGameMode() == org.bukkit.GameMode.CREATIVE) {
                continue;
            }
            int legendaryCount = 0;
            for (ItemStack stack : player.getInventory().getStorageContents()) {
                legendaryCount += getLegendaryItemCount(stack);
            }
            for (ItemStack stack : player.getInventory().getArmorContents()) {
                legendaryCount += getLegendaryItemCount(stack);
            }
            for (ItemStack stack : player.getInventory().getExtraContents()) {
                legendaryCount += getLegendaryItemCount(stack);
            }

            int allowedCount = 1;
            if ("armor_tool".equalsIgnoreCase(getConfig().getString("legendary.overload-rule", "armor_tool"))) {
                allowedCount = hasLegendaryArmor(player) && hasLegendaryTool(player) ? 2 : 1;
            }

            if (legendaryCount > allowedCount) {
                player.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 40, 10, true, true));
                player.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 40, 0, true, true));
                player.addPotionEffect(new PotionEffect(PotionEffectType.NAUSEA, 40, 0, true, true));
                player.damage(2.0);
            }
        }
    }

    private boolean hasLegendaryArmor(Player player) {
        return hasLegendaryCategory(player, true);
    }

    private boolean hasLegendaryTool(Player player) {
        return hasLegendaryCategory(player, false);
    }

    private boolean hasLegendaryCategory(Player player, boolean armor) {
        for (ItemStack[] contents : List.of(
                player.getInventory().getStorageContents(),
                player.getInventory().getArmorContents(),
                player.getInventory().getExtraContents()
        )) {
            for (ItemStack stack : contents) {
                String id = getLegendaryId(stack);
                LegendaryItem item = id == null ? null : registry.getById(id);
                if (item != null && (item.equipmentSlot() != null) == armor) {
                    return true;
                }
            }
        }
        return false;
    }

    public int destroyAllLegendaries() {
            Set<String> destroyedIds = new HashSet<>();
            if (stashManager != null) {
                Set<String> persistedIds = stashManager.getPersistedLegendaryIds();
                destroyedIds.addAll(persistedIds);
                for (String id : persistedIds) {
                    stashManager.discardLegendary(id);
                }
            }
            for (LegendaryItem item : registry.getAll()) {
                if (isCrafted(item.id())) {
                    destroyedIds.add(item.id());
                }
            }
            if (physicalStashes != null) {
                physicalStashes.removeLegendaries(destroyedIds);
            }

            for (Player player : Bukkit.getOnlinePlayers()) {
                clearLegendaryItems(player.getInventory(), destroyedIds);
                clearLegendaryItems(player.getEnderChest(), destroyedIds);
                String cursorId = getLegendaryId(player.getOpenInventory().getCursor());
                if (cursorId != null) {
                    destroyedIds.add(cursorId);
                    player.getOpenInventory().setCursor(null);
                }
            }

            for (World world : Bukkit.getWorlds()) {
                for (Entity entity : world.getEntities()) {
                    if (entity instanceof Item dropped) {
                        String id = getLegendaryId(dropped.getItemStack());
                        if (id != null) {
                            destroyedIds.add(id);
                            dropped.remove();
                        }
                    } else if (entity instanceof Trident trident) {
                        String id = getLegendaryId(trident.getItemStack());
                        if (id != null) {
                            destroyedIds.add(id);
                            trident.remove();
                        }
                    } else if (entity instanceof Snowball projectile && isShurikenProjectile(projectile)) {
                        destroyedIds.add("storm_shuriken");
                        projectile.remove();
                    } else if (entity instanceof ItemFrame itemFrame) {
                        String id = getLegendaryId(itemFrame.getItem());
                        if (id != null) {
                            destroyedIds.add(id);
                            itemFrame.setItem(new ItemStack(org.bukkit.Material.AIR));
                        }
                    }

                    if (entity instanceof LivingEntity living && living.getEquipment() != null) {
                        clearLegendaryEquipment(living, destroyedIds);
                    }
                    if (entity instanceof InventoryHolder holder && !(entity instanceof Player)) {
                        clearLegendaryItems(holder.getInventory(), destroyedIds);
                    }
                }

                for (Chunk chunk : world.getLoadedChunks()) {
                    for (BlockState state : chunk.getTileEntities()) {
                        if (state instanceof Container container) {
                            clearLegendaryItems(container.getInventory(), destroyedIds);
                        }
                    }
                }
            }

            for (String id : destroyedIds) {
                if (stashManager != null) {
                    stashManager.discardLegendary(id);
                }
                destroyLegendary(id, "destroyed by an administrator");
            }
            return destroyedIds.size();
        }

    private void clearLegendaryEquipment(LivingEntity entity, Set<String> destroyedIds) {
        org.bukkit.inventory.EntityEquipment equipment = entity.getEquipment();
        clearEquipmentSlot(equipment.getHelmet(), equipment::setHelmet, destroyedIds);
        clearEquipmentSlot(equipment.getChestplate(), equipment::setChestplate, destroyedIds);
        clearEquipmentSlot(equipment.getLeggings(), equipment::setLeggings, destroyedIds);
        clearEquipmentSlot(equipment.getBoots(), equipment::setBoots, destroyedIds);
        clearEquipmentSlot(equipment.getItemInMainHand(), equipment::setItemInMainHand, destroyedIds);
        clearEquipmentSlot(equipment.getItemInOffHand(), equipment::setItemInOffHand, destroyedIds);
    }

    private void clearEquipmentSlot(
            ItemStack stack,
            java.util.function.Consumer<ItemStack> setter,
            Set<String> destroyedIds
    ) {
        String id = getLegendaryId(stack);
        if (id != null) {
            destroyedIds.add(id);
            setter.accept(null);
        }
    }

    private void clearLegendaryItems(Inventory inventory, Set<String> destroyedIds) {
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            String id = getLegendaryId(stack);
            if (id != null) {
                destroyedIds.add(id);
                inventory.setItem(slot, null);
            }
        }
    }

    private int getLegendaryItemCount(ItemStack stack) {
        return getLegendaryId(stack) == null ? 0 : stack.getAmount();
    }

    public String getHeldLegendaryId(Player player) {
        String mainHandId = getLegendaryId(player.getInventory().getItemInMainHand());
        if (mainHandId != null) {
            return mainHandId;
        }
        return getLegendaryId(player.getInventory().getItemInOffHand());
    }

    private boolean isShurikenProjectile(Snowball projectile) {
        return projectile.getPersistentDataContainer().has(shurikenProjectileKey, PersistentDataType.BYTE);
    }

    public String getLegendaryId(ItemStack stack) {
        if (stack == null || !stack.hasItemMeta()) return null;
        return stack.getItemMeta().getPersistentDataContainer().get(itemKey, PersistentDataType.STRING);
    }

    boolean hasCharm(Player player, String id) {
        return charmManager != null && charmManager.hasCharm(player, id);
    }

    public boolean isCrafted(String id) {
        return getConfig().getBoolean("crafted." + id, false);
    }

    public void markCrafted(String id, boolean crafted) {
        getConfig().set("crafted." + id, crafted);
        saveConfig();
    }

    public boolean claimLegendary(String id, Player owner) {
        if (isCrafted(id)) {
            return false;
        }
        getConfig().set("crafted." + id, true);
        getConfig().set("owners." + id, owner.getUniqueId().toString());
        saveConfig();
        return true;
    }

    public void transferLegendaryOwnership(String id, Player newOwner) {
        String oldOwner = getConfig().getString("owners." + id);
        String newOwnerId = newOwner.getUniqueId().toString();
        getConfig().set("owners." + id, newOwnerId);
        saveConfig();
        if (oldOwner == null || oldOwner.equals(newOwnerId) || isAnnouncementCoolingDown(id)) {
            return;
        }

        LegendaryItem item = registry.getById(id);
        String itemName = item == null ? id : item.displayName();
        Bukkit.broadcast(Component.text("⚡ " + newOwner.getName() + " now wields " + itemName + "!", NamedTextColor.AQUA));
        playOwnershipAnnouncementSound();
        ownershipAnnouncementCooldowns.put(id, System.currentTimeMillis());
    }

    public void announceLegendaryDeath(Player player, Collection<String> itemIds) {
        for (String id : itemIds) {
            if (isAnnouncementCoolingDown(id)) {
                continue;
            }
            LegendaryItem item = registry.getById(id);
            String itemName = item == null ? id : item.displayName();
            Bukkit.broadcast(Component.text("⚡ " + player.getName() + " fell while carrying " + itemName + ".", NamedTextColor.YELLOW));
            playOwnershipAnnouncementSound();
            ownershipAnnouncementCooldowns.put(id, System.currentTimeMillis());
        }
    }

    public void destroyLegendary(String id, String cause) {
        if (!isCrafted(id) || hasLegendaryItem(id)) {
            return;
        }
        clearDroppedLegendary(id);
        getConfig().set("crafted." + id, false);
        getConfig().set("owners." + id, null);
        saveConfig();

        LegendaryItem item = registry.getById(id);
        String itemName = item == null ? id : item.displayName();
        Component title = Component.text("LEGENDARY ITEM DESTROYED", NamedTextColor.RED, TextDecoration.BOLD);
        Component subtitle = Component.text(itemName + " was " + cause + ". It can be forged again.", NamedTextColor.GOLD);
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.showTitle(net.kyori.adventure.title.Title.title(title, subtitle));
        }
        Bukkit.broadcast(Component.text("☄ " + itemName + " has been destroyed (" + cause + ") and may now be forged again!", NamedTextColor.RED, TextDecoration.BOLD));
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_WITHER_DEATH, 1.0f, 0.8f);
        }
    }

    public boolean hasLegendaryItem(String id) {
        if (physicalStashes != null && physicalStashes.containsLegendary(id)) {
            return true;
        }
        if (stashManager != null && stashManager.hasActiveStash(id)) {
            return true;
        }
        for (Player onlinePlayer : Bukkit.getOnlinePlayers()) {
            for (ItemStack stack : onlinePlayer.getInventory().getContents()) {
                if (id.equals(getLegendaryId(stack))) {
                    return true;
                }
            }
            if (id.equals(getLegendaryId(onlinePlayer.getOpenInventory().getCursor()))) {
                return true;
            }
        }
        for (World world : Bukkit.getWorlds()) {
            for (Entity entity : world.getEntities()) {
                if (entity instanceof Item dropped && dropped.isValid()
                        && id.equals(getLegendaryId(dropped.getItemStack()))) {
                    return true;
                }
                if (entity instanceof Trident trident && trident.isValid()
                        && id.equals(getLegendaryId(trident.getItemStack()))) {
                    return true;
                }
                if (entity instanceof Snowball projectile && projectile.isValid()
                        && "storm_shuriken".equals(id) && isShurikenProjectile(projectile)) {
                    return true;
                }
                if (entity instanceof ItemFrame itemFrame
                        && id.equals(getLegendaryId(itemFrame.getItem()))) {
                    return true;
                }
                if (entity instanceof LivingEntity living && living.getEquipment() != null) {
                    for (ItemStack stack : living.getEquipment().getArmorContents()) {
                        if (id.equals(getLegendaryId(stack))) {
                            return true;
                        }
                    }
                    if (id.equals(getLegendaryId(living.getEquipment().getItemInMainHand()))
                            || id.equals(getLegendaryId(living.getEquipment().getItemInOffHand()))) {
                        return true;
                    }
                }
            }
            for (Chunk chunk : world.getLoadedChunks()) {
                for (BlockState state : chunk.getTileEntities()) {
                    if (state instanceof Container container) {
                        for (ItemStack stack : container.getInventory().getContents()) {
                            if (id.equals(getLegendaryId(stack))) {
                                return true;
                            }
                        }
                    }
                }
            }
        }
        return false;
    }

    private boolean isAnnouncementCoolingDown(String id) {
        Long lastAnnounced = ownershipAnnouncementCooldowns.get(id);
        return lastAnnounced != null && System.currentTimeMillis() - lastAnnounced < 30_000L;
    }

    private void playOwnershipAnnouncementSound() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.playSound(player.getLocation(), org.bukkit.Sound.BLOCK_BEACON_POWER_SELECT, 0.8f, 1.2f);
        }
    }

    public NamespacedKey getItemKey() {
        return itemKey;
    }

    public NamespacedKey getShurikenProjectileKey() {
        return shurikenProjectileKey;
    }

    public NamespacedKey getCombatTagKey() {
        return combatTagKey;
    }

    public StashManager getStashManager() {
        return stashManager;
    }

    ServerEvents getServerEvents() {
        return serverEvents;
    }

    public LegendaryRegistry getRegistry() {
        return registry;
    }
}