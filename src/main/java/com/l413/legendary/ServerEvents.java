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
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

final class ServerEvents implements Listener {
    private static final BlockFace[] HORIZONTAL = {BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST};
    private static final Particle.DustOptions RED_DUST = new Particle.DustOptions(Color.fromRGB(190, 15, 25), 2.5f);
    private final LegendaryPlugin plugin;
    private final LifestealManager lifesteal;
    private final NamespacedKey dropKey;
    private World moonWorld;
    private Boolean daylightRule;
    private Boolean weatherRule;
    private BossBar moonBar;
    private BukkitTask moonTask;
    private long moonEnd;
    private long moonDuration;
    private Location dropLocation;
    private BossBar dropBar;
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
        moonDuration = minutes * 60_000L;
        moonEnd = System.currentTimeMillis() + moonDuration;
        moonBar = BossBar.bossBar(Component.text("Blood Moon", NamedTextColor.RED), 1f, BossBar.Color.RED, BossBar.Overlay.PROGRESS);
        Bukkit.getOnlinePlayers().forEach(p -> p.showBossBar(moonBar));
        announce("The Blood Moon rises!", "The tracker is jammed.");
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
        Bukkit.getOnlinePlayers().forEach(p -> p.hideBossBar(moonBar));
        moonWorld = null;
        moonBar = null;
        moonTask = null;
        if (announce) announce("The Blood Moon has ended.", "The tracker is restored.");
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
        long now = System.currentTimeMillis();
        if (dropLocked) {
            long remaining = Math.max(0, dropUnlock - now);
            if (remaining == 0) {
                for (ItemStack item : dropLoot) chest.getBlockInventory().addItem(item);
                dropLoot = null;
                dropLocked = false;
                dropExpiry = now + 600_000L;
                Bukkit.getOnlinePlayers().forEach(p -> p.hideBossBar(dropBar));
                dropBar = null;
                dropLocation.getWorld().playSound(dropLocation, Sound.ENTITY_PLAYER_LEVELUP, 2f, 1f);
                Bukkit.broadcast(Component.text("Supply Drop at " + coordinates() + " is now unlocked!", NamedTextColor.GREEN));
            } else {
                dropBar.name(Component.text(dropTitle(remaining), NamedTextColor.GOLD));
                dropBar.progress((float) Math.min(1.0, (double) remaining / dropDelay));
                for (int y = 1; y <= 32; y += 2) {
                    dropLocation.getWorld().spawnParticle(Particle.END_ROD, dropLocation.clone().add(0.5, y, 0.5), 1, 0, 0, 0, 0);
                }
            }
        } else if (now >= dropExpiry) {
            removeDrop(true, "The Supply Drop has expired.");
        } else if (chest.getBlockInventory().isEmpty() && chest.getBlockInventory().getViewers().isEmpty()) {
            removeDrop(true, "The Supply Drop has been emptied.");
        }
    }

    private void removeDrop(boolean removeChest, String message) {
        if (dropLocation == null) return;
        if (dropTask != null) dropTask.cancel();
        if (dropBar != null) Bukkit.getOnlinePlayers().forEach(p -> p.hideBossBar(dropBar));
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

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (isDrop(event.getBlock()) && dropLocked) event.setCancelled(true);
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
        if (dropLocked) event.blockList().removeIf(this::isDrop);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplosion(BlockExplodeEvent event) {
        if (dropLocked) event.blockList().removeIf(this::isDrop);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBurn(BlockBurnEvent event) {
        if (dropLocked && isDrop(event.getBlock())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onFlow(BlockFromToEvent event) {
        if (dropLocked && isDrop(event.getToBlock())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        if (dropLocked && event.getBlocks().stream().anyMatch(this::isDrop)) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        if (dropLocked && event.getBlocks().stream().anyMatch(this::isDrop)) event.setCancelled(true);
    }
}
