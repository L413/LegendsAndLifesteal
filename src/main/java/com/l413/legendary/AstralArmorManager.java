package com.l413.legendary;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class AstralArmorManager implements Listener {
    private static final Set<PotionEffectType> HARMFUL = Set.of(
            PotionEffectType.POISON, PotionEffectType.WITHER, PotionEffectType.SLOWNESS,
            PotionEffectType.WEAKNESS, PotionEffectType.DARKNESS
    );
    private final LegendaryPlugin plugin;
    private final Map<UUID, Map<PotionEffectType, Integer>> ownedEffects = new HashMap<>();
    private final Map<UUID, Map<String, ArrayList<TimedEffect>>> timedEffects = new HashMap<>();
    private final Set<UUID> replacingEffects = new HashSet<>();
    private long currentTick;

    private record TimedEffect(PotionEffect effect, long expiresAt) {}

    AstralArmorManager(LegendaryPlugin plugin) {
        this.plugin = plugin;
    }

    void tick() {
        currentTick++;
        for (Player player : Bukkit.getOnlinePlayers()) {
            updatePlayer(player, player.getInventory().getItemInMainHand(), player.getInventory().getItemInOffHand());
        }
    }

    private void updatePlayer(Player player, ItemStack mainHand, ItemStack offHand) {
        if (player.isDead()) {
            cleanup(player);
            return;
        }
        boolean helmet = wearing(player.getInventory().getHelmet(), "astral_helmet");
        boolean chest = wearing(player.getInventory().getChestplate(), "astral_chestplate");
        boolean leggings = wearing(player.getInventory().getLeggings(), "astral_leggings");
        boolean boots = wearing(player.getInventory().getBoots(), "astral_boots");

        updateAttribute(player, Attribute.MAX_HEALTH, "astral_armor_max_health",
                chest ? number("item-stats.items.astral_chestplate.max-health-bonus", 4.0, 0, 1024) : 0,
                AttributeModifier.Operation.ADD_NUMBER);
        updateAttribute(player, Attribute.KNOCKBACK_RESISTANCE, "astral_armor_knockback",
                chest ? number("item-stats.items.astral_chestplate.knockback-resistance-bonus", 0.5, 0, 1) : 0,
                AttributeModifier.Operation.ADD_NUMBER);
        updateAttribute(player, Attribute.STEP_HEIGHT, "astral_armor_step_height",
                leggings ? number("item-stats.items.astral_leggings.step-height-bonus", 0.4, 0, 10) : 0,
                AttributeModifier.Operation.ADD_NUMBER);
        updateAttribute(player, Attribute.ATTACK_SPEED, "astral_armor_attack_speed",
                leggings ? number("item-stats.items.astral_leggings.attack-speed-bonus", 0.1, 0, 10) : 0,
                AttributeModifier.Operation.MULTIPLY_SCALAR_1);

        Map<PotionEffectType, PotionEffect> desired = new HashMap<>();
        if (player.getLocation().getY() < 0 && plugin.hasCharm(player, "miners_core")) {
            mergeEffect(desired, new PotionEffect(PotionEffectType.HASTE, 45, 0, true, false, false));
        }
        boolean sovereign = wearing(mainHand, "astral_sovereign") || wearing(offHand, "astral_sovereign");
        boolean excavator = wearing(mainHand, "astral_excavator") || wearing(offHand, "astral_excavator");
        if (sovereign) addConfiguredEffects(desired, "effects.astral_sovereign", Set.of(), false);
        if (helmet) addConfiguredEffects(desired, "effects.astral_helmet", Set.of("water-breathing"), false);
        if (chest) addConfiguredEffects(desired, "effects.astral_chestplate", Set.of(), false);
        if (leggings) addConfiguredEffects(desired, "effects.astral_leggings", Set.of("jump-boost"), false);
        if (boots) {
            addConfiguredEffects(desired, "effects.astral_boots.passive", Set.of("speed"), true);
            if (player.isSneaking() && !player.isOnGround() && player.getVelocity().getY() < -0.08) {
                addConfiguredEffect(desired, "effects.astral_boots.slow-falling", false);
            }
        }
        Map<String, ArrayList<TimedEffect>> active = timedEffects.get(player.getUniqueId());
        if (active != null) {
            active.entrySet().removeIf(entry ->
                    ("astral_sovereign".equals(entry.getKey()) && !sovereign)
                            || ("astral_excavator".equals(entry.getKey()) && !excavator));
            for (ArrayList<TimedEffect> effects : active.values()) {
                effects.removeIf(effect -> effect.expiresAt() <= currentTick);
                for (TimedEffect effect : effects) {
                    int remaining = (int) Math.min(Integer.MAX_VALUE, effect.expiresAt() - currentTick);
                    mergeEffect(desired, effect.effect().withDuration(remaining));
                }
            }
            active.values().removeIf(ArrayList::isEmpty);
            if (active.isEmpty()) timedEffects.remove(player.getUniqueId());
        }
        reconcileEffects(player, desired);
    }

    private boolean wearing(ItemStack stack, String id) {
        return id.equals(plugin.getLegendaryId(stack));
    }

    private double number(String path, double fallback, double min, double max) {
        Object configured = plugin.getConfig().get(path);
        if (!(configured instanceof Number numeric)) {
            plugin.warnConfigOnce(path, "Expected a number; using " + fallback + ".");
            return fallback;
        }
        double value = numeric.doubleValue();
        if (!Double.isFinite(value) || value < min || value > max) {
            plugin.warnConfigOnce(path, "Expected a number from " + min + " to " + max + "; using " + fallback + ".");
            return fallback;
        }
        return value;
    }

    private void updateAttribute(Player player, Attribute attribute, String name, double value,
                                 AttributeModifier.Operation operation) {
        AttributeInstance instance = player.getAttribute(attribute);
        if (instance == null) {
            plugin.warnConfigOnce(name, "Player does not support attribute " + attribute + ".");
            return;
        }
        NamespacedKey key = new NamespacedKey(plugin, name);
        AttributeModifier existing = instance.getModifier(key);
        boolean removed = false;
        if (existing != null && (value == 0 || existing.getAmount() != value || existing.getOperation() != operation)) {
            instance.removeModifier(existing);
            existing = null;
            removed = true;
        }
        if (value != 0 && existing == null) {
            instance.addTransientModifier(new AttributeModifier(key, value, operation));
        }
        if (removed && attribute == Attribute.MAX_HEALTH && player.getHealth() > instance.getValue()) {
            player.setHealth(instance.getValue());
        }
    }

    private void addConfiguredEffects(Map<PotionEffectType, PotionEffect> effects, String path,
                                      Set<String> excludedKeys, boolean excludeSpeed) {
        var section = plugin.getConfig().getConfigurationSection(path);
        if (section == null) {
            plugin.warnConfigOnce(path, "Expected an effect configuration section.");
            return;
        }
        for (String key : section.getKeys(false)) {
            if (!excludedKeys.contains(key)) addConfiguredEffect(effects, path + "." + key, excludeSpeed);
        }
    }

    private void addConfiguredEffect(Map<PotionEffectType, PotionEffect> effects, String path, boolean excludeSpeed) {
        var section = plugin.getConfig().getConfigurationSection(path);
        if (section == null) {
            plugin.warnConfigOnce(path, "Expected an effect configuration section.");
            return;
        }
        String typeName = section.getString("type", "").toLowerCase(Locale.ROOT);
        NamespacedKey key = NamespacedKey.fromString("minecraft:" + typeName);
        PotionEffectType type = key == null ? null : Registry.POTION_EFFECT_TYPE.get(key);
        int duration = section.getInt("duration-ticks", 0);
        int amplifier = section.getInt("amplifier", 0);
        if (type == null || duration <= 0 || amplifier < 0) {
            plugin.warnConfigOnce(path, "Invalid potion effect type, duration, or amplifier.");
            return;
        }
        if (excludeSpeed && type.equals(PotionEffectType.SPEED)) return;
        PotionEffect effect = new PotionEffect(type, duration, amplifier, true, false, false);
        mergeEffect(effects, effect);
    }

    private void mergeEffect(Map<PotionEffectType, PotionEffect> effects, PotionEffect effect) {
        PotionEffect previous = effects.get(effect.getType());
        if (previous == null || effect.getAmplifier() > previous.getAmplifier()
                || (effect.getAmplifier() == previous.getAmplifier() && effect.getDuration() > previous.getDuration())) {
            effects.put(effect.getType(), effect);
        }
    }

    void applyItemEffects(Player player, String itemId, String path) {
        Map<PotionEffectType, PotionEffect> effects = new HashMap<>();
        addConfiguredEffects(effects, path, Set.of(), false);
        effects.values().forEach(effect -> applyItemEffect(player, itemId, effect));
    }

    void applyItemEffect(Player player, String itemId, PotionEffect effect) {
        PotionEffect marked = new PotionEffect(effect.getType(), effect.getDuration(), effect.getAmplifier(), true, false, false);
        timedEffects.computeIfAbsent(player.getUniqueId(), ignored -> new HashMap<>())
                .computeIfAbsent(itemId, ignored -> new ArrayList<>())
                .add(new TimedEffect(marked, currentTick + effect.getDuration()));
        updatePlayer(player, player.getInventory().getItemInMainHand(), player.getInventory().getItemInOffHand());
    }

    private void reconcileEffects(Player player, Map<PotionEffectType, PotionEffect> desired) {
        UUID id = player.getUniqueId();
        Map<PotionEffectType, Integer> owned = ownedEffects.computeIfAbsent(id, ignored -> new HashMap<>());
        for (PotionEffectType type : new ArrayList<>(owned.keySet())) {
            PotionEffect effect = desired.get(type);
            if (effect == null || effect.getAmplifier() != owned.get(type)) {
                removeOwnedEffect(player, type, owned.remove(type));
            }
        }
        for (PotionEffect effect : desired.values()) {
            PotionEffect current = player.getPotionEffect(effect.getType());
            boolean ours = owned.containsKey(effect.getType()) && isOwned(current, owned.get(effect.getType()));
            if (ours && current.getDuration() > Math.min(20, effect.getDuration() / 2)) continue;
            if (!ours && current != null && current.getAmplifier() >= effect.getAmplifier()) continue;
            if (player.addPotionEffect(effect)) {
                PotionEffect applied = player.getPotionEffect(effect.getType());
                if (isOwned(applied, effect.getAmplifier())) {
                    owned.put(effect.getType(), effect.getAmplifier());
                }
            }
        }
        if (owned.isEmpty()) ownedEffects.remove(id);
    }

    private static boolean isOwned(PotionEffect effect, int amplifier) {
        return effect != null && effect.getAmplifier() == amplifier && effect.isAmbient()
                && !effect.hasParticles() && !effect.hasIcon();
    }

    private PotionEffect withoutOwned(PotionEffect effect, int amplifier) {
        if (effect == null) return null;
        PotionEffect hidden = withoutOwned(effect.getHiddenPotionEffect(), amplifier);
        if (isOwned(effect, amplifier)) return hidden;
        return new PotionEffect(effect.getType(), effect.getDuration(), effect.getAmplifier(), effect.isAmbient(),
                effect.hasParticles(), effect.hasIcon(), hidden);
    }

    private void removeOwnedEffect(Player player, PotionEffectType type, int amplifier) {
        PotionEffect current = player.getPotionEffect(type);
        if (current == null) return;
        PotionEffect remaining = withoutOwned(current, amplifier);
        if (current.equals(remaining)) return;
        player.removePotionEffect(type);
        if (remaining != null) player.addPotionEffect(remaining);
    }

    private void cleanup(Player player) {
        clearEffects(player);
        updateAttribute(player, Attribute.MAX_HEALTH, "astral_armor_max_health", 0, AttributeModifier.Operation.ADD_NUMBER);
        updateAttribute(player, Attribute.KNOCKBACK_RESISTANCE, "astral_armor_knockback", 0, AttributeModifier.Operation.ADD_NUMBER);
        updateAttribute(player, Attribute.STEP_HEIGHT, "astral_armor_step_height", 0, AttributeModifier.Operation.ADD_NUMBER);
        updateAttribute(player, Attribute.ATTACK_SPEED, "astral_armor_attack_speed", 0, AttributeModifier.Operation.MULTIPLY_SCALAR_1);
    }

    private void clearEffects(Player player) {
        timedEffects.remove(player.getUniqueId());
        Map<PotionEffectType, Integer> owned = ownedEffects.remove(player.getUniqueId());
        if (owned != null) owned.forEach((type, amplifier) -> removeOwnedEffect(player, type, amplifier));
    }

    void clearEffects() {
        Bukkit.getOnlinePlayers().forEach(this::clearEffects);
    }

    void shutdown() {
        Bukkit.getOnlinePlayers().forEach(this::cleanup);
        ownedEffects.clear();
        timedEffects.clear();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHeldSlot(PlayerItemHeldEvent event) {
        Player player = event.getPlayer();
        updatePlayer(player, player.getInventory().getItem(event.getNewSlot()), player.getInventory().getItemInOffHand());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSwapHands(PlayerSwapHandItemsEvent event) {
        updatePlayer(event.getPlayer(), event.getMainHandItem(), event.getOffHandItem());
    }

    @EventHandler
    public void onInventoryChange(PlayerInventorySlotChangeEvent event) {
        Player player = event.getPlayer();
        updatePlayer(player, player.getInventory().getItemInMainHand(), player.getInventory().getItemInOffHand());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent event) {
        cleanup(event.getEntity());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        cleanup(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFall(EntityDamageEvent event) {
        if (event.getCause() == EntityDamageEvent.DamageCause.FALL && event.getEntity() instanceof Player player
                && wearing(player.getInventory().getBoots(), "astral_boots")
                && plugin.getConfig().getBoolean("item-stats.items.astral_boots.fall-damage-immunity", true)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onAttack(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof LivingEntity target)) return;
        Player attacker = null;
        if ((event.getCause() == EntityDamageEvent.DamageCause.ENTITY_ATTACK
                || event.getCause() == EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK)
                && event.getDamager() instanceof Player player) {
            attacker = player;
        } else if (event.getCause() == EntityDamageEvent.DamageCause.PROJECTILE
                && event.getDamager() instanceof Projectile projectile
                && projectile.getShooter() instanceof Player player) {
            attacker = player;
        }
        if (attacker == null || attacker.equals(target) || !wearing(attacker.getInventory().getHelmet(), "astral_helmet")) return;
        AttributeInstance maximum = target.getAttribute(Attribute.MAX_HEALTH);
        if (target.isGlowing() || target.hasPotionEffect(PotionEffectType.GLOWING)
                || (maximum != null && target.getHealth() < maximum.getValue() * 0.5)) {
            double bonus = number("item-stats.items.astral_helmet.damage-bonus", 0.15, 0, 10);
            event.setDamage(event.getDamage() * (1 + bonus));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPotionEffect(EntityPotionEffectEvent event) {
        if (!(event.getEntity() instanceof Player player) || replacingEffects.contains(player.getUniqueId())
                || !wearing(player.getInventory().getHelmet(), "astral_helmet")
                || event.getCause() == EntityPotionEffectEvent.Cause.EXPIRATION
                || !HARMFUL.contains(event.getModifiedType())) return;
        PotionEffect effect = event.getNewEffect();
        if (effect == null || effect.isInfinite()) return;
        double reduction = number("item-stats.items.astral_helmet.debuff-duration-reduction", 0.5, 0, 1);
        if (reduction == 0) return;
        PotionEffect shortened = effect.withDuration(Math.max(1, (int) Math.ceil(effect.getDuration() * (1 - reduction))));
        event.setCancelled(true);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || player.isDead()) return;
            replacingEffects.add(player.getUniqueId());
            try {
                player.addPotionEffect(shortened);
            } finally {
                replacingEffects.remove(player.getUniqueId());
            }
        });
    }
}
