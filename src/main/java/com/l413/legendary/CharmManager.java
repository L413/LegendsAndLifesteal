package com.l413.legendary;

import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Event;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerToggleFlightEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scoreboard.Team;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

final class CharmManager implements Listener, CommandExecutor {
    private static final Material CHARM_MATERIAL = Material.ECHO_SHARD;
    private static final int LORE_VERSION = 1;
    private record CharmDefinition(String name, List<String> abilities) {}

    private static final Map<String, CharmDefinition> CHARMS = Map.of(
            "wardens_heart", new CharmDefinition("Warden's Heart", List.of(
                    "+2 maximum hearts while equipped.",
                    "Sneaking enemy players glow within 10 blocks.")),
            "miners_core", new CharmDefinition("Miner's Core", List.of(
                    "Haste I while below Y=0.",
                    "+15% armor toughness while equipped.")),
            "alchemists_flask", new CharmDefinition("Alchemist's Flask", List.of(
                    "+35% duration for positive potion effects",
                    "from drinking or splash potions.")),
            "breeze_totem", new CharmDefinition("Breeze Totem", List.of(
                    "20% less projectile and explosion damage.",
                    "Double jump in survival or adventure.",
                    "Double-jump cooldown: 12 seconds.")));
    private static final Set<PotionEffectType> POSITIVE = Set.of(
            PotionEffectType.SPEED, PotionEffectType.HASTE, PotionEffectType.STRENGTH,
            PotionEffectType.JUMP_BOOST, PotionEffectType.REGENERATION, PotionEffectType.RESISTANCE,
            PotionEffectType.FIRE_RESISTANCE, PotionEffectType.WATER_BREATHING, PotionEffectType.INVISIBILITY,
            PotionEffectType.NIGHT_VISION, PotionEffectType.ABSORPTION, PotionEffectType.HEALTH_BOOST,
            PotionEffectType.SATURATION, PotionEffectType.SLOW_FALLING, PotionEffectType.CONDUIT_POWER,
            PotionEffectType.DOLPHINS_GRACE, PotionEffectType.LUCK, PotionEffectType.HERO_OF_THE_VILLAGE);

    private final LegendaryPlugin plugin;
    private final NamespacedKey kindKey;
    private final NamespacedKey equippedKey;
    private final NamespacedKey loreVersionKey;
    private final NamespacedKey healthKey;
    private final NamespacedKey toughnessKey;
    private final Set<UUID> flightGranted = new HashSet<>();
    private final Set<UUID> replacingEffects = new HashSet<>();
    private final Set<UUID> equippedThisTick = new HashSet<>();
    private final Map<UUID, Long> jumpCooldowns = new HashMap<>();
    private final Map<UUID, ItemStack> equippedCache = new HashMap<>();

    private static final class CharmHolder implements InventoryHolder {
        private Inventory inventory;

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    CharmManager(LegendaryPlugin plugin) {
        this.plugin = plugin;
        kindKey = new NamespacedKey(plugin, "relic_charm");
        equippedKey = new NamespacedKey(plugin, "equipped_charm");
        loreVersionKey = new NamespacedKey(plugin, "charm_lore_version");
        healthKey = new NamespacedKey(plugin, "charm_max_health");
        toughnessKey = new NamespacedKey(plugin, "charm_armor_toughness");
    }

    void registerRecipes() {
        register("wardens_heart", recipe -> {
            recipe.shape("ESE", "SDS", "ESE");
            recipe.setIngredient('E', Material.ECHO_SHARD);
            recipe.setIngredient('S', Material.SCULK_CATALYST);
            recipe.setIngredient('D', Material.DIAMOND);
        });
        register("miners_core", recipe -> {
            recipe.shape("ADA", "DND", "ADA");
            recipe.setIngredient('A', Material.ANCIENT_DEBRIS);
            recipe.setIngredient('D', Material.DEEPSLATE_DIAMOND_ORE);
            recipe.setIngredient('N', Material.NETHERITE_INGOT);
        });
        register("alchemists_flask", recipe -> {
            recipe.shape("GBG", "BSB", "GBG");
            recipe.setIngredient('G', Material.GOLDEN_APPLE);
            recipe.setIngredient('B', Material.BLAZE_ROD);
            recipe.setIngredient('S', Material.BREWING_STAND);
        });
        register("breeze_totem", recipe -> {
            recipe.shape("RFR", "FWF", "RFR");
            recipe.setIngredient('R', Material.BREEZE_ROD);
            recipe.setIngredient('F', Material.FEATHER);
            recipe.setIngredient('W', Material.WIND_CHARGE);
        });
    }

    private void register(String id, Consumer<ShapedRecipe> fallback) {
        NamespacedKey key = new NamespacedKey(plugin, "craft_" + id);
        Bukkit.removeRecipe(key);
        LegendaryRegistry.registerConfiguredRecipe(plugin, key, createItem(id), id, fallback);
    }

    Set<String> itemIds() {
        return CHARMS.keySet();
    }

    ItemStack createItem(String id) {
        CharmDefinition definition = Objects.requireNonNull(CHARMS.get(id), "Unknown charm: " + id);
        ItemStack item = new ItemStack(CHARM_MATERIAL);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.text(definition.name(), NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
        meta.getPersistentDataContainer().set(kindKey, PersistentDataType.STRING, id);
        addLore(meta, definition);
        item.setItemMeta(meta);
        item.setData(DataComponentTypes.MAX_STACK_SIZE, 1);
        item.setData(DataComponentTypes.ITEM_MODEL, new NamespacedKey("legendary", id));
        return item;
    }

    ItemStack refreshItem(ItemStack item) {
        String id = kind(item);
        if (id == null) return null;
        NamespacedKey model = new NamespacedKey("legendary", id);
        ItemMeta meta = item.getItemMeta();
        Integer loreVersion = meta.getPersistentDataContainer().get(loreVersionKey, PersistentDataType.INTEGER);
        if (item.getType() == CHARM_MATERIAL
                && model.equals(item.getData(DataComponentTypes.ITEM_MODEL))
                && Integer.valueOf(1).equals(item.getData(DataComponentTypes.MAX_STACK_SIZE))
                && loreVersion != null && loreVersion >= LORE_VERSION) return null;
        ItemStack updated = item.getType() == CHARM_MATERIAL ? item.clone() : item.withType(CHARM_MATERIAL);
        updated.setData(DataComponentTypes.ITEM_MODEL, model);
        updated.setData(DataComponentTypes.MAX_STACK_SIZE, 1);
        if (loreVersion == null || loreVersion < LORE_VERSION) {
            ItemMeta updatedMeta = updated.getItemMeta();
            addLore(updatedMeta, CHARMS.get(id));
            updated.setItemMeta(updatedMeta);
        }
        return updated;
    }

    private void addLore(ItemMeta meta, CharmDefinition definition) {
        List<Component> existing = meta.lore();
        List<Component> lore = existing == null ? new ArrayList<>() : new ArrayList<>(existing);
        lore.add(Component.text("Charm", NamedTextColor.LIGHT_PURPLE).decoration(TextDecoration.ITALIC, false));
        for (String ability : definition.abilities()) {
            lore.add(Component.text(ability, NamedTextColor.AQUA).decoration(TextDecoration.ITALIC, false));
        }
        lore.add(Component.text("Right-click to equip or use /charm.", NamedTextColor.GRAY)
                .decoration(TextDecoration.ITALIC, false));
        meta.lore(lore);
        meta.getPersistentDataContainer().set(loreVersionKey, PersistentDataType.INTEGER, LORE_VERSION);
    }

    private String kind(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        String id = item.getItemMeta().getPersistentDataContainer().get(kindKey, PersistentDataType.STRING);
        return id != null && CHARMS.containsKey(id) ? id : null;
    }

    private ItemStack equipped(Player player) {
        UUID playerId = player.getUniqueId();
        if (equippedCache.containsKey(playerId)) return equippedCache.get(playerId);
        byte[] bytes = player.getPersistentDataContainer().get(equippedKey, PersistentDataType.BYTE_ARRAY);
        if (bytes == null) {
            equippedCache.put(playerId, null);
            return null;
        }
        try {
            ItemStack item = ItemStack.deserializeBytes(bytes);
            if (kind(item) == null || item.getAmount() != 1) {
                plugin.getLogger().severe("Invalid equipped charm for " + playerId + "; preserving data.");
                equippedCache.put(playerId, null);
                return null;
            }
            ItemStack updated = refreshItem(item);
            if (updated != null) {
                item = updated;
                player.getPersistentDataContainer().set(equippedKey, PersistentDataType.BYTE_ARRAY, item.serializeAsBytes());
            }
            equippedCache.put(playerId, item);
            return item;
        } catch (IllegalArgumentException exception) {
            plugin.getLogger().severe("Cannot read equipped charm for " + playerId + ": " + exception.getMessage());
            equippedCache.put(playerId, null);
            return null;
        }
    }

    boolean hasCharm(Player player, String id) {
        return id.equals(kind(equipped(player)));
    }

    void refreshEquippedModel(Player player) {
        equipped(player);
    }

    private void setEquipped(Player player, ItemStack item) {
        if (item == null) player.getPersistentDataContainer().remove(equippedKey);
        else player.getPersistentDataContainer().set(equippedKey, PersistentDataType.BYTE_ARRAY, item.serializeAsBytes());
        equippedCache.put(player.getUniqueId(), item);
        updateAttributes(player);
        if (!hasCharm(player, "breeze_totem")) releaseFlight(player);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("Only players can use this command.", NamedTextColor.RED));
            return true;
        }
        CharmHolder holder = new CharmHolder();
        holder.inventory = Bukkit.createInventory(holder, 9, Component.text("Charm"));
        ItemStack pane = new ItemStack(Material.BLACK_STAINED_GLASS_PANE);
        ItemMeta meta = pane.getItemMeta();
        meta.displayName(Component.text(" "));
        pane.setItemMeta(meta);
        for (int i = 0; i < 9; i++) if (i != 4) holder.inventory.setItem(i, pane);
        holder.inventory.setItem(4, equipped(player));
        player.openInventory(holder.inventory);
        return true;
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof CharmHolder holder)
                || !(event.getWhoClicked() instanceof Player player)) return;
        if (event.getRawSlot() >= holder.inventory.getSize()) {
            if (event.isShiftClick() || event.getAction() == InventoryAction.COLLECT_TO_CURSOR) {
                event.setCancelled(true);
            }
            return;
        }
        event.setCancelled(true);
        if (event.getRawSlot() != 4 || !(event.isLeftClick() || event.isRightClick())
                || event.isShiftClick()) return;
        ItemStack cursor = event.getCursor();
        if (cursor != null && !cursor.getType().isAir() && (kind(cursor) == null || cursor.getAmount() != 1)) return;
        if (player.getPersistentDataContainer().has(equippedKey, PersistentDataType.BYTE_ARRAY)
                && equipped(player) == null) return;
        ItemStack previous = equipped(player);
        ItemStack next = cursor == null || cursor.getType().isAir() ? null : cursor.clone();
        ItemStack updated = refreshItem(next);
        if (updated != null) next = updated;
        setEquipped(player, next);
        holder.inventory.setItem(4, next);
        event.getView().setCursor(previous);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof CharmHolder
                && event.getRawSlots().stream().anyMatch(slot -> slot < 9)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        ItemStack item = event.getItem();
        if (kind(item) == null || event.getHand() == null) return;
        if (event.useItemInHand() == Event.Result.DENY
                || (event.getAction() == Action.RIGHT_CLICK_BLOCK && event.useInteractedBlock() == Event.Result.DENY)) return;
        event.setCancelled(true);
        Player player = event.getPlayer();
        if (equippedThisTick.contains(player.getUniqueId())) return;
        ItemStack previous = equipped(player);
        if (player.getPersistentDataContainer().has(equippedKey, PersistentDataType.BYTE_ARRAY) && previous == null) {
            player.sendMessage(Component.text("Your equipped charm data is invalid; contact an administrator.", NamedTextColor.RED));
            return;
        }
        if (item.getAmount() != 1) {
            player.sendMessage(Component.text("Separate the charm before equipping it.", NamedTextColor.RED));
            return;
        }
        ItemStack updated = refreshItem(item);
        setEquipped(player, updated == null ? item.clone() : updated);
        if (event.getHand() == EquipmentSlot.HAND) player.getInventory().setItemInMainHand(previous);
        else player.getInventory().setItemInOffHand(previous);
        UUID playerId = player.getUniqueId();
        equippedThisTick.add(playerId);
        Bukkit.getScheduler().runTask(plugin, () -> equippedThisTick.remove(playerId));
        player.sendMessage(Component.text("Charm equipped.", NamedTextColor.GREEN));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (kind(event.getItemInHand()) != null) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(Component.text("Charms cannot be placed.", NamedTextColor.RED));
        }
    }

    void tick() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            updateAttributes(player);
            if (hasCharm(player, "wardens_heart")) {
                for (Player target : player.getWorld().getPlayers()) {
                    if (target.equals(player) || !target.isSneaking()
                            || target.getLocation().distanceSquared(player.getLocation()) > 100) continue;
                    Team team = player.getScoreboard().getEntryTeam(player.getName());
                    if (team != null && team.hasEntry(target.getName())) continue;
                    target.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, 40, 0, true, false, false));
                }
            }
            boolean eligible = hasCharm(player, "breeze_totem") && !player.isDead()
                    && player.getGameMode() != GameMode.CREATIVE && player.getGameMode() != GameMode.SPECTATOR;
            if (!eligible) {
                releaseFlight(player);
            } else if (player.isOnGround() && System.currentTimeMillis() >= jumpCooldowns.getOrDefault(player.getUniqueId(), 0L)
                    && !player.getAllowFlight()) {
                player.setAllowFlight(true);
                flightGranted.add(player.getUniqueId());
            }
        }
    }

    private void updateAttributes(Player player) {
        updateAttribute(player, Attribute.MAX_HEALTH, healthKey, hasCharm(player, "wardens_heart") ? 4 : 0,
                AttributeModifier.Operation.ADD_NUMBER);
        updateAttribute(player, Attribute.ARMOR_TOUGHNESS, toughnessKey, hasCharm(player, "miners_core") ? 0.15 : 0,
                AttributeModifier.Operation.MULTIPLY_SCALAR_1);
    }

    private void updateAttribute(Player player, Attribute attribute, NamespacedKey key, double value,
                                 AttributeModifier.Operation operation) {
        AttributeInstance instance = player.getAttribute(attribute);
        if (instance == null) {
            plugin.warnConfigOnce(key.toString(), "Player does not support attribute " + attribute + ".");
            return;
        }
        AttributeModifier existing = instance.getModifier(key);
        if (existing != null && (value == 0 || existing.getAmount() != value)) {
            instance.removeModifier(existing);
            existing = null;
        }
        if (existing == null && value != 0) instance.addTransientModifier(new AttributeModifier(key, value, operation));
        if (attribute == Attribute.MAX_HEALTH && player.getHealth() > instance.getValue()) player.setHealth(instance.getValue());
    }

    private void releaseFlight(Player player) {
        if (flightGranted.remove(player.getUniqueId())
                && player.getGameMode() != GameMode.CREATIVE && player.getGameMode() != GameMode.SPECTATOR) {
            player.setFlying(false);
            player.setAllowFlight(false);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onFlight(PlayerToggleFlightEvent event) {
        Player player = event.getPlayer();
        if (!flightGranted.contains(player.getUniqueId()) || !hasCharm(player, "breeze_totem")) return;
        event.setCancelled(true);
        if (player.isOnGround()) return;
        releaseFlight(player);
        jumpCooldowns.put(player.getUniqueId(), System.currentTimeMillis() + 12_000L);
        var velocity = player.getLocation().getDirection().setY(0);
        if (velocity.lengthSquared() > 0.000001) velocity.normalize().multiply(0.7);
        player.setVelocity(velocity.setY(0.8));
    }

    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player) || !hasCharm(player, "breeze_totem")) return;
        if (event.getCause() == EntityDamageEvent.DamageCause.PROJECTILE
                || event.getCause() == EntityDamageEvent.DamageCause.BLOCK_EXPLOSION
                || event.getCause() == EntityDamageEvent.DamageCause.ENTITY_EXPLOSION) {
            event.setDamage(event.getDamage() * 0.8);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPotion(EntityPotionEffectEvent event) {
        if (!(event.getEntity() instanceof Player player) || replacingEffects.contains(player.getUniqueId())
                || !hasCharm(player, "alchemists_flask")
                || (event.getCause() != EntityPotionEffectEvent.Cause.POTION_DRINK
                    && event.getCause() != EntityPotionEffectEvent.Cause.POTION_SPLASH)) return;
        PotionEffect effect = event.getNewEffect();
        if (effect == null || effect.isInfinite() || !POSITIVE.contains(effect.getType())) return;
        PotionEffect extended = effect.withDuration((int) Math.min(Integer.MAX_VALUE, Math.ceil(effect.getDuration() * 1.35)));
        event.setCancelled(true);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || player.isDead()) return;
            replacingEffects.add(player.getUniqueId());
            try {
                player.addPotionEffect(extended);
            } finally {
                replacingEffects.remove(player.getUniqueId());
            }
        });
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        updateAttributes(event.getPlayer());
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        Bukkit.getScheduler().runTask(plugin, () -> updateAttributes(event.getPlayer()));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        releaseFlight(event.getPlayer());
        equippedCache.remove(event.getPlayer().getUniqueId());
        equippedThisTick.remove(event.getPlayer().getUniqueId());
    }

    void shutdown() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            releaseFlight(player);
            updateAttribute(player, Attribute.MAX_HEALTH, healthKey, 0, AttributeModifier.Operation.ADD_NUMBER);
            updateAttribute(player, Attribute.ARMOR_TOUGHNESS, toughnessKey, 0, AttributeModifier.Operation.MULTIPLY_SCALAR_1);
        }
    }
}
