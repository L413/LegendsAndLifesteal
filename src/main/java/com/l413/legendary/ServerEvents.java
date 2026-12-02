package com.l413.legendary;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Chest;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.SpawnCategory;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerBedEnterEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.geysermc.floodgate.api.FloodgateApi;
import org.geysermc.geyser.api.GeyserApi;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

final class ServerEvents implements Listener {
    private static final BlockFace[] HORIZONTAL = {BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST};
    private static final Particle.DustOptions RED_DUST = new Particle.DustOptions(Color.fromRGB(190, 15, 25), 2.5f);
    private static final Color DROP_COLOR = Color.fromRGB(255, 200, 40);
    private static final EntityType[] UNUSUAL_MOBS = {
            EntityType.BLAZE, EntityType.MAGMA_CUBE, EntityType.WITHER_SKELETON,
            EntityType.PILLAGER, EntityType.VINDICATOR, EntityType.EVOKER
    };
    private final LegendaryPlugin plugin;
    private final LifestealManager lifesteal;
    private final NamespacedKey dropKey;
    private World moonWorld;
    private Boolean daylightRule;
    private Boolean weatherRule;
    private int monsterSpawnLimit;
    private boolean monsterSpawnLimitChanged;
    private int monsterSpawnInterval;
    private boolean monsterSpawnIntervalChanged;
    private BossBar moonBar;
    private BukkitTask moonTask;
    private long moonEnd;
    private long moonDuration;
    private Location dropLocation;
    private BossBar dropBar;
    private BlockDisplay dropOutline;
    private BukkitTask dropTask;
    private List<ItemStack> dropLoot;
    private String dropId;
    private long dropUnlock;
    private long dropDelay;
    private long dropExpiry;
    private boolean dropLocked;

    ServerEvents(LegendaryPlugin plugin, LifestealManager lifesteal) {
        this.plugin = plugin;
        this.lifesteal = lifesteal;
        this.dropKey = new NamespacedKey(plugin, "supply_drop");
    }

    boolean isBloodMoonActive() {
        return moonWorld != null;
    }

    boolean isStashLocked() {
        return isBloodMoonActive() && plugin.getConfig().getBoolean("events.blood-moon.lock-stash", true);
    }

    int bloodMoonBonusHearts() {
        return isBloodMoonActive() ? Math.max(0, plugin.getConfig().getInt("events.blood-moon.bonus-heart-steal", 1)) : 0;
    }

    void command(CommandSender sender, String[] args) {
        if (args.length < 2 || args.length > 3
                || !(args[1].equalsIgnoreCase("bloodmoon") || args[1].equalsIgnoreCase("supplydrop"))
                || (args.length == 3 && !(args[2].equalsIgnoreCase("start") || args[2].equalsIgnoreCase("stop")))) {
            sender.sendMessage(Component.text("Usage: /legendary event <bloodmoon|supplydrop> [start|stop]", NamedTextColor.YELLOW));
            return;
        }
        boolean start = args.length == 2 || args[2].equalsIgnoreCase("start");
        if (args[1].equalsIgnoreCase("bloodmoon")) {
            if (start) startMoon(sender);
            else if (isBloodMoonActive()) stopMoon(true);
            else error(sender, "No Blood Moon is active.");
        } else {
            if (start) startDrop(sender);
            else if (dropLocation != null) removeDrop(true, "The Supply Drop event was stopped.");
            else error(sender, "No Supply Drop is active.");
        }
    }

    private void startMoon(CommandSender sender) {
        if (isBloodMoonActive()) {
            error(sender, "A Blood Moon is already active.");
            return;
        }
        World world = Bukkit.getWorlds().stream().filter(w -> w.getEnvironment() == World.Environment.NORMAL).findFirst().orElse(null);
        int minutes = plugin.getConfig().getInt("events.blood-moon.duration-minutes", 30);
        if (world == null || minutes <= 0) {
            error(sender, "Blood Moon needs a loaded Overworld and a positive duration.");
            return;
        }
        Boolean daylight = world.getGameRuleValue(GameRules.ADVANCE_TIME);
        Boolean weather = world.getGameRuleValue(GameRules.ADVANCE_WEATHER);
        if (daylight == null || weather == null) {
            error(sender, "Could not read the Overworld time and weather gamerules.");
            return;
        }
        int multiplier = plugin.getConfig().getInt("events.blood-moon.hostile-spawn-multiplier", 3);
        if (multiplier < 1 || multiplier > 10) {
            plugin.warnConfigOnce("events.blood-moon.hostile-spawn-multiplier", "Expected an integer from 1 to 10; using 3.");
            multiplier = 3;
        }
        moonWorld = world;
        daylightRule = daylight;
        weatherRule = weather;
        if (!world.setGameRule(GameRules.ADVANCE_TIME, false)
                || !world.setGameRule(GameRules.ADVANCE_WEATHER, false)) {
            world.setGameRule(GameRules.ADVANCE_TIME, daylightRule);
            world.setGameRule(GameRules.ADVANCE_WEATHER, weatherRule);
            moonWorld = null;
            error(sender, "Could not lock the Overworld time and weather gamerules.");
            return;
        }
        world.setTime(18000);
        world.setStorm(true);
        world.setThundering(true);
        monsterSpawnLimit = world.getSpawnLimit(SpawnCategory.MONSTER);
        monsterSpawnLimitChanged = monsterSpawnLimit >= 0;
        if (monsterSpawnLimitChanged) {
            long boostedLimit = (long) monsterSpawnLimit * multiplier;
            if (boostedLimit > Integer.MAX_VALUE) {
                plugin.warnConfigOnce("events.blood-moon.hostile-spawn-multiplier", "Monster spawn limit exceeded the maximum; clamping it.");
            }
            world.setSpawnLimit(SpawnCategory.MONSTER, (int) Math.min(Integer.MAX_VALUE, boostedLimit));
        } else {
            plugin.getLogger().warning("Could not read the effective monster spawn limit for the Blood Moon.");
        }
        long interval = world.getTicksPerSpawns(SpawnCategory.MONSTER);
        monsterSpawnIntervalChanged = interval > 0 && interval <= Integer.MAX_VALUE;
        if (monsterSpawnIntervalChanged) {
            monsterSpawnInterval = (int) interval;
            world.setTicksPerSpawns(SpawnCategory.MONSTER, Math.max(1, monsterSpawnInterval / multiplier));
        } else if (interval > Integer.MAX_VALUE) {
            plugin.getLogger().warning("Monster spawn interval is too large to adjust for the Blood Moon.");
        }
        moonDuration = minutes * 60_000L;
        moonEnd = System.currentTimeMillis() + moonDuration;
        moonBar = BossBar.bossBar(Component.text("Blood Moon", NamedTextColor.RED), 1f, BossBar.Color.RED, BossBar.Overlay.PROGRESS);
        Bukkit.getOnlinePlayers().forEach(p -> p.showBossBar(moonBar));
        announce("The Blood Moon rises!", "Beware the darkness.");
        moonTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickMoon, 0L, 10L);
    }

    private void tickMoon() {
        long remaining = moonEnd - System.currentTimeMillis();
        if (remaining <= 0) {
            stopMoon(true);
            return;
        }
        moonWorld.setTime(18000);
        moonBar.name(Component.text("Blood Moon ends in " + formatTime(remaining), NamedTextColor.RED));
        moonBar.progress((float) Math.min(1.0, (double) remaining / moonDuration));
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (plugin.getConfig().getBoolean("events.blood-moon.glow-legendary-holders", true)
                    && !plugin.getLegendaryIdsInInventory(player).isEmpty()) {
                player.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, 40, 0, false, false));
                if (plugin.getConfig().getBoolean("events.blood-moon.bedrock-holder-particles", true)) {
                    showBedrockHolderParticles(player);
                }
            }
            if (player.getWorld().equals(moonWorld) && plugin.getConfig().getBoolean("events.blood-moon.red-sky-particles", true)) {
                for (int i = 0; i < 18; i++) {
                    double angle = ThreadLocalRandom.current().nextDouble(Math.PI * 2);
                    double distance = Math.sqrt(ThreadLocalRandom.current().nextDouble()) * 24;
                    double height = 8 + 14 * Math.sqrt(1 - distance * distance / (24 * 24));
                    Location sky = player.getLocation().add(Math.cos(angle) * distance, height, Math.sin(angle) * distance);
                    player.spawnParticle(Particle.DUST, sky, 1, 0, 0, 0, 0, RED_DUST);
                }
            }
        }
    }

    private void showBedrockHolderParticles(Player holder) {
        boolean floodgate = Bukkit.getPluginManager().isPluginEnabled("floodgate");
        boolean geyser = Bukkit.getPluginManager().isPluginEnabled("Geyser-Spigot");
        if (!floodgate && !geyser) {
            plugin.warnConfigOnce("events.blood-moon.bedrock-holder-particles",
                    "Bedrock viewer detection requires Geyser-Spigot or Floodgate on this server.");
            return;
        }
        Location marker = holder.getLocation().add(0.0, 0.9, 0.0);
        for (Player viewer : holder.getWorld().getPlayers()) {
            if (viewer.getLocation().distanceSquared(marker) > 64 * 64) continue;
            boolean bedrock = floodgate && FloodgateApi.getInstance().isFloodgatePlayer(viewer.getUniqueId());
            if (!bedrock && geyser) {
                GeyserApi api = GeyserApi.api();
                bedrock = api != null && api.isBedrockPlayer(viewer.getUniqueId());
            }
            if (bedrock) viewer.spawnParticle(Particle.FLAME, marker, 8, 0.35, 0.65, 0.35, 0.0);
        }
    }

    private void stopMoon(boolean announce) {
        if (moonWorld == null) return;
        if (moonTask != null) moonTask.cancel();
        if (!moonWorld.setGameRule(GameRules.ADVANCE_TIME, daylightRule)) {
            plugin.getLogger().warning("Could not restore the Overworld daylight-cycle gamerule.");
        }
        if (!moonWorld.setGameRule(GameRules.ADVANCE_WEATHER, weatherRule)) {
            plugin.getLogger().warning("Could not restore the Overworld weather-cycle gamerule.");
        }
        moonWorld.setStorm(false);
        moonWorld.setThundering(false);
        if (monsterSpawnLimitChanged) {
            moonWorld.setSpawnLimit(SpawnCategory.MONSTER, monsterSpawnLimit);
            monsterSpawnLimitChanged = false;
        }
        if (monsterSpawnIntervalChanged) {
            moonWorld.setTicksPerSpawns(SpawnCategory.MONSTER, monsterSpawnInterval);
            monsterSpawnIntervalChanged = false;
        }
        Bukkit.getOnlinePlayers().forEach(p -> p.hideBossBar(moonBar));
        moonWorld = null;
        moonBar = null;
        moonTask = null;
        if (announce) announce("The Blood Moon has ended.", "The night returns to normal.");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onNaturalMonsterSpawn(CreatureSpawnEvent event) {
        LivingEntity original = event.getEntity();
        if (!isBloodMoonActive() || !original.getWorld().equals(moonWorld)
                || event.getSpawnReason() != CreatureSpawnEvent.SpawnReason.NATURAL
                || !(original instanceof Enemy)) return;
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!isBloodMoonActive() || !original.getWorld().equals(moonWorld) || !original.isValid()) return;
            LivingEntity mob = original;
            if (ThreadLocalRandom.current().nextDouble() < moonChance("unusual-mob-chance", 0.03)) {
                mob = replaceWithUnusualMob(original);
            }
            makeCrazyWithChance(mob, moonChance("crazy-mob-chance", 0.05));
        });
    }

    private double moonChance(String key, double fallback) {
        String path = "events.blood-moon." + key;
        Object value = plugin.getConfig().get(path);
        if (!(value instanceof Number number) || !Double.isFinite(number.doubleValue())
                || number.doubleValue() < 0 || number.doubleValue() > 1) {
            plugin.warnConfigOnce(path, "Expected a number from 0 to 1; using " + fallback + ".");
            return fallback;
        }
        return number.doubleValue();
    }

    private LivingEntity replaceWithUnusualMob(LivingEntity original) {
        Location origin = original.getLocation();
        if (original.getVehicle() != null || !original.getPassengers().isEmpty()
                || origin.getBlock().isLiquid() || !origin.clone().subtract(0, 0.1, 0).getBlock().getType().isSolid()) {
            return original;
        }
        EntityType type = UNUSUAL_MOBS[ThreadLocalRandom.current().nextInt(UNUSUAL_MOBS.length)];
        Entity spawned = origin.getWorld().spawnEntity(origin, type, CreatureSpawnEvent.SpawnReason.CUSTOM);
        if (!(spawned instanceof Mob replacement) || !spawned.isValid()) return original;
        if (replacement.collidesAt(origin)) {
            replacement.remove();
            return original;
        }
        replacement.setRemoveWhenFarAway(true);
        original.remove();
        return replacement;
    }

    private void makeCrazyWithChance(LivingEntity mob, double chance) {
        if (ThreadLocalRandom.current().nextDouble() >= chance) return;
        AttributeInstance health = mob.getAttribute(Attribute.MAX_HEALTH);
        if (health != null) {
            health.setBaseValue(health.getBaseValue() * 2.0);
            mob.setHealth(health.getValue());
        }
        mob.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, PotionEffect.INFINITE_DURATION, 1));
        mob.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, PotionEffect.INFINITE_DURATION, 1));
    }

    private void startDrop(CommandSender sender) {
        if (dropLocation != null) {
            error(sender, "A Supply Drop is already active.");
            return;
        }
        World world = Bukkit.getWorld(plugin.getConfig().getString("events.supply-drop.world", "world"));
        int radius = plugin.getConfig().getInt("events.supply-drop.radius", 250);
        int centerX = plugin.getConfig().getInt("events.supply-drop.center-x", 0);
        int centerZ = plugin.getConfig().getInt("events.supply-drop.center-z", 0);
        int delay = plugin.getConfig().getInt("events.supply-drop.unlock-delay-seconds", 300);
        if (world == null || radius < 0 || radius > 30_000_000 || delay < 0
                || Math.abs((long) centerX) + radius > 30_000_000L || Math.abs((long) centerZ) + radius > 30_000_000L) {
            error(sender, "Invalid Supply Drop world, center, radius, or unlock delay.");
            return;
        }
        List<ItemStack> loot = readLoot(sender);
        if (loot == null) return;
        Block chosen = null;
        for (int i = 0; i < 15; i++) {
            int x = (int) ThreadLocalRandom.current().nextLong((long) centerX - radius, (long) centerX + radius + 1);
            int z = (int) ThreadLocalRandom.current().nextLong((long) centerZ - radius, (long) centerZ + radius + 1);
            Block surface = world.getHighestBlockAt(x, z);
            Block candidate = surface.getRelative(BlockFace.UP);
            if (!surface.getType().isSolid() || surface.isLiquid()
                    || (surface.getBlockData() instanceof Waterlogged waterlogged && waterlogged.isWaterlogged())
                    || candidate.getY() >= world.getMaxHeight() || !candidate.getType().isAir()
                    || !world.getWorldBorder().isInside(candidate.getLocation().add(0.5, 0, 0.5))) continue;
            boolean adjacentChest = false;
            for (BlockFace face : HORIZONTAL) {
                Material type = candidate.getRelative(face).getType();
                if (type == Material.CHEST || type == Material.TRAPPED_CHEST) adjacentChest = true;
            }
            if (!adjacentChest) {
                chosen = candidate;
                break;
            }
        }
        if (chosen == null) {
            error(sender, "No safe Supply Drop surface was found in 15 attempts.");
            return;
        }
        chosen.setType(Material.CHEST);
        Chest placed = (Chest) chosen.getState();
        String id = UUID.randomUUID().toString();
        placed.getPersistentDataContainer().set(dropKey, PersistentDataType.STRING, id);
        if (!placed.update()) {
            chosen.setType(Material.AIR);
            error(sender, "Could not initialize the Supply Drop chest.");
            return;
        }
        dropLocation = chosen.getLocation();
        dropId = id;
        createDropOutline();
        dropLoot = loot;
        dropLocked = true;
        dropDelay = delay * 1000L;
        dropUnlock = System.currentTimeMillis() + dropDelay;
        dropBar = BossBar.bossBar(Component.text(dropTitle(dropDelay), NamedTextColor.GOLD), 1f, BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS);
        Bukkit.getOnlinePlayers().forEach(p -> p.showBossBar(dropBar));
        Bukkit.broadcast(Component.text(dropTitle(dropDelay), NamedTextColor.GOLD));
        dropTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickDrop, 0L, 10L);
    }

    private List<ItemStack> readLoot(CommandSender sender) {
        List<?> entries = plugin.getConfig().getList("events.supply-drop.loot");
        if (entries == null) {
            error(sender, "Supply Drop loot must be a list of material-to-amount mappings.");
            return null;
        }
        List<ItemStack> items = new ArrayList<>();
        for (Object entry : entries) {
            if (!(entry instanceof Map<?, ?> mapping) || mapping.size() != 1
                    || !(mapping.keySet().iterator().next() instanceof String key)
                    || !(mapping.get(key) instanceof Integer amountValue) || amountValue < 0) {
                error(sender, "Each Supply Drop loot entry must have one material and a nonnegative integer amount: " + entry);
                return null;
            }
            int amount = amountValue;
            if (key.equalsIgnoreCase("physical-hearts")) {
                if (amount > 27 - items.size()) {
                    error(sender, "Supply Drop loot exceeds the 27 chest slots.");
                    return null;
                }
                for (int i = 0; i < amount; i++) items.add(lifesteal.createHeartItem());
            } else {
                Material material = Material.matchMaterial(key);
                if (material == null || !material.isItem() || material.isAir()) {
                    error(sender, "Invalid Supply Drop material: " + key);
                    return null;
                }
                int max = material.getMaxStackSize();
                if (max <= 0 || (amount + (long) max - 1) / max > 27 - items.size()) {
                    error(sender, "Supply Drop loot exceeds the 27 chest slots: " + key);
                    return null;
                }
                while (amount > 0) {
                    int count = Math.min(amount, max);
                    items.add(new ItemStack(material, count));
                    amount -= count;
                }
            }
        }
        if (items.isEmpty()) {
            error(sender, "Supply Drop loot cannot be empty.");
            return null;
        }
        return items;
    }

    private void tickDrop() {
        Chest chest = getDropChest();
        if (chest == null) {
            removeDrop(false, "The Supply Drop chest was removed.");
            return;
        }
        if (dropOutline == null || !dropOutline.isValid()) createDropOutline();
        plugin.spawnBeaconBeam(dropLocation.clone().add(0.5, 1.0, 0.5), DROP_COLOR);
        long now = System.currentTimeMillis();
        if (dropLocked) {
            long remaining = Math.max(0, dropUnlock - now);
            if (remaining == 0) {
                for (ItemStack item : dropLoot) chest.getBlockInventory().addItem(item);
                dropLoot = null;
                dropLocked = false;
                dropExpiry = now + 600_000L;
                dropBar.name(Component.text("Supply Drop at " + coordinates() + " is unlocked", NamedTextColor.GREEN));
                dropBar.color(BossBar.Color.GREEN);
                dropBar.progress(1f);
                dropLocation.getWorld().playSound(dropLocation, Sound.ENTITY_PLAYER_LEVELUP, 2f, 1f);
                Bukkit.broadcast(Component.text("Supply Drop at " + coordinates() + " is now unlocked!", NamedTextColor.GREEN));
            } else {
                dropBar.name(Component.text(dropTitle(remaining), NamedTextColor.GOLD));
                dropBar.progress((float) Math.min(1.0, (double) remaining / dropDelay));
            }
        } else if (now >= dropExpiry) {
            removeDrop(true, "The Supply Drop has expired.");
        } else if (chest.getBlockInventory().isEmpty()) {
            removeDrop(true, "The Supply Drop has been emptied.");
        }
    }

    private void createDropOutline() {
        dropOutline = dropLocation.getWorld().spawn(dropLocation, BlockDisplay.class, display -> {
            display.setPersistent(false);
            display.setInvulnerable(true);
            display.setGravity(false);
            display.setBlock(Bukkit.createBlockData(Material.WHITE_STAINED_GLASS));
            display.setTransformation(new Transformation(
                    new Vector3f(0.025f, 0f, 0.025f), new Quaternionf(),
                    new Vector3f(0.95f, 0.9f, 0.95f), new Quaternionf()));
            display.setGlowColorOverride(DROP_COLOR);
            display.setGlowing(true);
        });
        if (!dropOutline.isValid()) {
            plugin.warnConfigOnce("events.supply-drop.outline", "Could not create the Supply Drop glow display.");
        }
    }

    private void removeDrop(boolean removeChest, String message) {
        if (dropLocation == null) return;
        if (dropTask != null) dropTask.cancel();
        if (dropBar != null) Bukkit.getOnlinePlayers().forEach(p -> p.hideBossBar(dropBar));
        if (dropOutline != null) dropOutline.remove();
        Chest chest = removeChest ? getDropChest() : null;
        if (chest != null) {
            for (var viewer : new ArrayList<>(chest.getBlockInventory().getViewers())) viewer.closeInventory();
            for (ItemStack item : chest.getBlockInventory().getContents()) {
                if (item != null && !item.getType().isAir()) dropLocation.getWorld().dropItemNaturally(dropLocation.clone().add(0.5, 0.5, 0.5), item);
            }
            chest.getBlockInventory().clear();
            dropLocation.getBlock().setType(Material.AIR);
        }
        dropLocation = null;
        dropBar = null;
        dropOutline = null;
        dropTask = null;
        dropLoot = null;
        dropId = null;
        dropLocked = false;
        if (message != null) Bukkit.broadcast(Component.text(message, NamedTextColor.GOLD));
    }

    void shutdown() {
        stopMoon(false);
        removeDrop(true, null);
    }

    private String coordinates() {
        return dropLocation.getBlockX() + ", " + dropLocation.getBlockY() + ", " + dropLocation.getBlockZ();
    }

    private String dropTitle(long remaining) {
        return "Supply Drop at " + coordinates() + " unlocks in " + formatTime(remaining);
    }

    private static String formatTime(long millis) {
        long seconds = (millis + 999) / 1000;
        return String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
    }

    private static void error(CommandSender sender, String message) {
        sender.sendMessage(Component.text(message, NamedTextColor.RED));
    }

    private static void announce(String title, String subtitle) {
        Bukkit.broadcast(Component.text(title + " " + subtitle, NamedTextColor.RED));
        Title display = Title.title(Component.text(title, NamedTextColor.RED), Component.text(subtitle, NamedTextColor.GOLD));
        Bukkit.getOnlinePlayers().forEach(p -> p.showTitle(display));
    }

    private boolean isDrop(Block block) {
        return dropLocation != null && dropLocation.getBlock().equals(block);
    }

    private Chest getDropChest() {
        if (dropLocation != null && dropLocation.getBlock().getState() instanceof Chest chest
                && dropId.equals(chest.getPersistentDataContainer().get(dropKey, PersistentDataType.STRING))) {
            return chest;
        }
        return null;
    }

    private boolean isDropInventory(Inventory inventory) {
        return inventory.getLocation() != null && isDrop(inventory.getLocation().getBlock());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        if (moonBar != null) event.getPlayer().showBossBar(moonBar);
        if (dropBar != null) event.getPlayer().showBossBar(dropBar);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBed(PlayerBedEnterEvent event) {
        if (isBloodMoonActive() && event.getPlayer().getWorld().equals(moonWorld)) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(Component.text("You cannot sleep during the Blood Moon.", NamedTextColor.RED));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent event) {
        if (dropLocked && isDropInventory(event.getInventory())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(Component.text("The Supply Drop is still locked.", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDropOpened(InventoryOpenEvent event) {
        if (dropLocked || !isDropInventory(event.getInventory()) || !(event.getPlayer() instanceof Player opener)) return;
        Location center = dropLocation.clone().add(0.5, 0.5, 0.5);
        World world = center.getWorld();
        world.spawnParticle(Particle.GUST, center, 16, 0.6, 0.3, 0.6, 0.05);
        world.spawnParticle(Particle.CLOUD, center, 24, 0.8, 0.3, 0.8, 0.08);
        world.playSound(center, Sound.ENTITY_WIND_CHARGE_WIND_BURST, 1f, 1f);
        for (Player target : world.getNearbyPlayers(center, 5.0)) {
            if (target.equals(opener) || target.getLocation().distanceSquared(center) > 25.0) continue;
            Vector direction = target.getLocation().toVector().subtract(center.toVector()).setY(0);
            if (direction.lengthSquared() < 1.0e-6) {
                direction = opener.getLocation().getDirection().setY(0);
            }
            if (direction.lengthSquared() < 1.0e-6) direction = new Vector(1, 0, 0);
            target.setVelocity(direction.normalize().multiply(1.25).setY(0.45));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (isDrop(event.getBlock())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (dropLocation == null) return;
        Block block = event.getBlockPlaced();
        if (dropLocked && block.getType() == Material.HOPPER) {
            for (BlockFace face : BlockFace.values()) {
                if (face.isCartesian() && isDrop(block.getRelative(face))) {
                    event.setCancelled(true);
                    return;
                }
            }
        }
        if (block.getType() == Material.CHEST || block.getType() == Material.TRAPPED_CHEST) {
            for (BlockFace face : HORIZONTAL) {
                if (isDrop(block.getRelative(face))) event.setCancelled(true);
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(InventoryMoveItemEvent event) {
        if (dropLocked && (isDropInventory(event.getSource()) || isDropInventory(event.getDestination()))) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityExplosion(EntityExplodeEvent event) {
        if (dropLocation != null) event.blockList().removeIf(this::isDrop);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplosion(BlockExplodeEvent event) {
        if (dropLocation != null) event.blockList().removeIf(this::isDrop);
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityChangeBlock(EntityChangeBlockEvent event) {
        if (isDrop(event.getBlock())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBurn(BlockBurnEvent event) {
        if (isDrop(event.getBlock())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onFlow(BlockFromToEvent event) {
        if (isDrop(event.getToBlock())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        if (dropLocation != null && event.getBlocks().stream().anyMatch(this::isDrop)) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        if (dropLocation != null && event.getBlocks().stream().anyMatch(this::isDrop)) event.setCancelled(true);
    }
}
