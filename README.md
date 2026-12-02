# Legends and Lifesteal

A Paper 26.3 plugin adding one-of-a-kind legendary weapons, Astral armor,
custom tracking, and Lifesteal hearts. Install the plugin JAR on the server.
The optional resource pack is needed for the custom item textures and models.

## Legendary collection

Use `/tracker` to open a read-only grid of all Legendary items. Hover over an
item to see its current holder, whether it is on the ground, or its last known
owner when current possession cannot be confirmed. No coordinates are shown.

Relic charms have their own persistent slot. Open `/charm` and click its center
slot to equip, swap, or remove one, or right-click a charm in your hand to
equip it directly. Equipping removes it from your hand; an equipped charm is
returned there when swapping. Charms cannot stack or be placed. Warden's Heart adds
two maximum hearts and reveals nearby sneaking opponents; Miner's Core grants
Haste below Y=0 and additional armor toughness. Alchemist's Flask extends
positive drink and splash potion effects, while Breeze Totem reduces projectile
and explosion damage and enables a double jump on a 12-second cooldown. Their
recipes can be configured under `recipes` in `config.yml`.

The operator setting `/legendary settings` controls the carry rule:

- **One armor + one tool:** one legendary armor item and one legendary
  non-armor item may be carried at once. They can be anywhere in the player's
  inventory; they do not have to be equipped or held. An additional legendary
  item triggers the overload penalty.
- **One overall:** only one legendary item may be carried without triggering
  the overload penalty.

By default, carrying more than the allowed number applies Slowness XI,
Blindness, and Nausea, and deals one heart of damage each second until the
overload is resolved.

Legendary items cannot be stored in Stash Chests, bundles,
shulker boxes, Ender Chests, other containers, crafters, decorated pots,
chiseled bookshelves, minecart inventories, item frames, or armor stands.
Attempts to store them elsewhere eject the item. Mobs and other non-player entities cannot pick them up. Dropped items
are protected from damage, despawning, fire, lava, cactus, explosions, and the
void; void-bound items are rescued to a safe location.

The settings menu also controls whether Legendary items remain in a player's
inventory or drop when they log out. Existing `beacon` settings keep the items
without producing a beam.

All legendary gear has durability and cannot receive extra enchantments. The
Astral Excavator has Efficiency V and nine times Netherite pickaxe durability;
Mjolnir has Wind Burst II. Other legendary items have 10% more durability than
their base material (items without native durability use the Netherite sword
baseline). By default a Heart of Life fully repairs legendary gear in an anvil.
The old 33% default is upgraded; other configured repair fractions are preserved.

## Commands

All commands below are operator-only except `/tracker`, `/charm`, `/stash`, `/unstash`, event commands (which require
`legendary.admin`, granted to operators by default), and `/extract`, which is available to
players when `lifesteal.extract-enabled` is true. Settings menus require an
operator and an in-game player. `/legendary destroyall` can also be run from
console.

| Command | Description |
|---|---|
| `/tracker` | Show the Legendary holder grid. |
| `/charm` | Open the relic charm slot. |
| `/stash` | Remotely open your placed Stash Chest when not combat-tagged or during a Blood Moon. |
| `/stash recover` | Replace a lost unplaced or missing Stash Chest while preserving its contents. |
| `/unstash` | Claim an old-format stash, if one exists. |
| `/lifesteal` or `/lifesteal settings` | Open Lifesteal settings. |
| `/lifesteal give` | Give yourself a Heart of Life. The alias `/lifesteal giveheart` is also accepted. |
| `/lifesteal set <player> <hearts\|reset>` | Set an online or previously seen player's maximum health in full hearts, or reset it to the configured starting value. `/lifesteal sethearts` is also accepted. |
| `/extract <items>` | Extract the specified number of Heart of Life items. Each item costs `lifesteal.extract-cost-hearts` full hearts. You must retain at least one full heart or the configured minimum, whichever is higher. |
| `/legendary settings` | Open settings for carry rule and logout behavior. |
| `/legendary give <item_id>` | Give yourself a custom item, or claim an unclaimed legendary item. Players only. |
| `/legendary destroyall` | Remove all legendary items and release their one-of-one claims. |
| `/legendary reload` | Reload `config.yml`, merge missing defaults, and rebuild recipes. |
| `/legendary event bloodmoon [start\|stop]` | Start or stop a Blood Moon; omitting the action starts it. |
| `/legendary event supplydrop [start\|stop]` | Start or stop a Supply Drop; omitting the action starts it. |

Item IDs accepted by `/legendary give`:
`astral_sovereign`, `mjolnir`, `storm_shuriken`, `astral_helmet`,
`astral_chestplate`, `astral_excavator`, `astral_leggings`, `astral_boots`,
`wardens_heart`, `miners_core`, `alchemists_flask`, `breeze_totem`,
`stash_chest`, and `breach_key`. A given Stash Chest binds to the player and
requires an empty inventory slot; players with an existing Stash Chest cannot
receive another.

Set `lifesteal.extract-enabled: true` in `config.yml` to allow player heart
extraction; set it to `false` to disable `/extract`. Apply the change with
`/legendary reload`. Set `lifesteal.extract-cost-hearts` to configure the
number of full hearts charged for each extracted item.

## Physical Stash Chests

Craft a Stash Chest with the `stash_chest` recipe. It binds to the crafter and
only that player can place or open it. Each owner can have one valid chest;
its 54 inventory slots are saved on the server. Breaking it outside a breach
drops the bound chest item without dropping its contents, so another player can
return it. Only a placed chest can be opened with `/stash`, which is blocked
while combat-tagged or during a Blood Moon. The chest is protected from hoppers,
pistons and explosions.

If a placed Stash Chest block goes missing, its owner is notified and its
contents remain saved. Creative deletion or unexpected removal of an unplaced
chest item produces a warning if the token cannot be seen in loaded player
inventories, open inventories, or dropped items. It may instead have been moved
to storage or an unloaded area. Use `/stash recover` to get a replacement;
this invalidates any old chest item. Recovery is blocked while the chest is
still placed, during a breach, during Blood Moon, and while combat-tagged.

Legendary items cannot be placed in a Stash Chest. Items stored before this
change can still be removed; `/unstash` retrieves an old-format stash.

A non-owner can consume a crafted Breach Key by right-clicking a placed Stash
Chest. The coordinates are broadcast and the owner is alerted. During the
three-minute countdown nobody can open, move or break the chest. At the end,
the chest is destroyed and its contents spill at its location. Breaches and
stash contents persist across restarts. Recipes are configurable under
`recipes.stash_chest` and `recipes.breach_key`.

## Server events

The `events` section of `config.yml` controls Blood Moon duration,
holder glow, red sky particles, and bonus hearts stolen on PvP kills. The bonus
is limited by the victim's available hearts; each full heart lost becomes a
physical Heart of Life for the killer. Holders glow only during Blood Moon when
the holder glow option is enabled. The Overworld gamerules are restored
and its storm is cleared when the event ends or the plugin is disabled.
During a Blood Moon `/stash` is blocked, but the owner may open the chest in person.
Dropped Legendary items glow but no longer produce beacon beams.
`bedrock-holder-particles` adds a
particle marker for Bedrock viewers only, because Bedrock cannot render Java's
glowing outline. Detection requires Geyser-Spigot or Floodgate on the Paper
server. For a proxy, install Floodgate on the backend, enable
`send-floodgate-data` on the proxy, and share its key with the backend.

During Blood Moon, `hostile-spawn-multiplier` (default 3) raises the Overworld's
natural monster cap and reduces its spawn-attempt interval where possible; it
does not duplicate individual mobs. The interval cannot be shorter than one
tick, so the actual increase depends on the world's spawn settings and mob cap.
The previous settings are restored when the event ends. Disabled natural spawning
remains disabled.

On suitable ground, 3% of natural hostile spawns (`unusual-mob-chance`) may be
replaced by a blaze, magma cube, wither skeleton, pillager, vindicator, or
evoker. Each resulting mob has a 5% `crazy-mob-chance` to gain double base
health, Speed II, and Strength II; these buffs last until the mob dies or
despawns. Existing 2% defaults migrate to 5%, while other custom chances remain.

Supply Drops use the configured world, center, radius, unlock delay, and list of
single-entry material-to-amount loot mappings. `physical-hearts` creates individual Heart of
Life items. The drop is removed when emptied or ten minutes after unlocking;
any remaining contents are dropped on the ground on expiry or when stopped.
The chest cannot be broken and remains marked by a glowing transparent outline,
a beacon-like particle beam, and its coordinates on the boss bar until removal.
Geyser cannot render the Java glow effect on Bedrock clients.
Opening the unlocked chest pushes other nearby players away without dealing damage.
Active events do not persist across plugin restarts.

## Crafting recipes

Each recipe is shown in its exact 3×3 crafting-table arrangement. `-` denotes
an empty slot. Ingredient letters are defined under each pattern.

### Astral Sovereign

![Astral Sovereign texture](LegendsAndLifestealPack/assets/legendary/textures/item/astral_sovereign.png)

```text
D | H | D
N | S | N
D | E | D
```

`D` Diamond Block ×4 · `H` Heavy Core ×1 · `N` Nether Star ×2 ·
`S` Netherite Sword ×1 · `E` End Rod ×1

### Mjolnir

![Mjolnir texture](LegendsAndLifestealPack/assets/legendary/textures/item/mjolnir.png)

```text
H | N | H
A | M | A
B | N | B
```

`H` Heavy Core ×2 · `N` Nether Star ×2 · `A` Enchanted Golden Apple ×2 ·
`M` Mace ×1 · `B` Breeze Rod ×2

### Storm Shuriken

![Storm Shuriken texture](LegendsAndLifestealPack/assets/legendary/textures/item/storm_shuriken.png)

```text
P | B | P
E | S | E
P | - | P
```

`P` Prismarine Crystals ×4 · `B` Breeze Rod ×1 · `E` Echo Shard ×2 ·
`S` Snowball ×1 · `-` empty

### Astral Crown (helmet)

![Astral Crown texture](LegendsAndLifestealPack/assets/legendary/textures/item/astral_helmet.png)

```text
E | S | E
N | - | H
- | E | -
```

`E` Echo Shard ×3 · `S` Nether Star ×1 · `N` Netherite Helmet ×1 ·
`H` Heavy Core ×1 · `-` empty

### Astral Chestplate

![Astral Chestplate texture](LegendsAndLifestealPack/assets/legendary/textures/item/astral_chestplate.png)

```text
E | H | E
N | S | N
E | - | E
```

`E` Echo Shard ×4 · `H` Heavy Core ×1 · `N` Nether Star ×2 ·
`S` Netherite Chestplate ×1 · `-` empty

### Astral Excavator

![Astral Excavator texture](LegendsAndLifestealPack/assets/legendary/textures/item/astral_excavator.png)

```text
G | N | G
E | P | E
G | - | G
```

`G` Gold Block ×4 · `N` Nether Star ×1 · `E` Echo Shard ×2 ·
`P` Netherite Pickaxe ×1 · `-` empty

### Astral Greaves (leggings)

![Astral Greaves texture](LegendsAndLifestealPack/assets/legendary/textures/item/astral_leggings.png)

```text
E | N | E
E | L | E
N | - | N
```

`E` Echo Shard ×4 · `N` Nether Star ×3 · `L` Netherite Leggings ×1 ·
`-` empty

### Astral Striders (boots)

![Astral Striders texture](LegendsAndLifestealPack/assets/legendary/textures/item/astral_boots.png)

```text
E | - | E
N | B | N
E | - | E
```

`E` Echo Shard ×4 · `N` Nether Star ×2 · `B` Netherite Boots ×1 ·
`-` empty

### Heart of Life

![Heart of Life texture](LegendsAndLifestealPack/assets/legendary/textures/item/life_heart.png)

```text
E | S | E
D | H | D
E | S | E
```

`E` Echo Shard ×4 · `S` Nether Star ×2 · `D` Diamond Block ×2 ·
`H` Heart of the Sea ×1

A Heart of Life grants one permanent full heart (two health points) up to the
configured maximum. Only player kills cause Lifesteal heart loss/gain. Heart
limits, starting amounts, player balances, and extraction costs are configured
in full hearts. Existing half-heart-unit data is migrated to full hearts on
startup, preserving half-heart values where necessary. Defaults are 20 starting
hearts (twice vanilla health) and a 40-heart maximum (four times vanilla).

## Item abilities

Ability cooldowns are stored on the individual item, not the player, so they
continue counting down through transfers and logout/login. Creative mode
bypasses ability cooldowns except for the Shuriken ride.

| Item | Abilities |
|---|---|
| **Astral Sovereign** | While held: Speed I, Jump Boost I, Night Vision, and double XP dropped by mobs killed by the holder (anyone may collect the orbs). On hit: Regeneration; 15% chance of an astral burst for 2 bonus damage. Sneak + right-click: Absorption for 6 seconds and Regeneration I for 5 seconds (30-second cooldown). |
| **Mjolnir** | Wind Burst II. On hit: real lightning plus four visual lightning strikes (15-second cooldown). Sneak + right-click air while looking upward: launch upward with repeated spiraling lightning (90-second cooldown); blocked for 5 seconds after taking PvP damage. |
| **Storm Shuriken** | Right-click: three-shuriken burst (2.5-second cooldown). Sneak + right-click upward in air: ride a larger Shuriken for 2 seconds (20-second cooldown), with small knockback bursts on takeoff and landing and protection from the following fall. Sneak + right-click the top of a block: radial burst and knockback (8-second cooldown). |
| **Astral Crown** | While worn: Night Vision, 50% shorter Poison, Wither, Slowness, Weakness and Darkness, and 15% extra melee/projectile damage to glowing targets or targets below half health. |
| **Astral Chestplate** | While worn: Resistance I, +2 maximum hearts, and 50% knockback resistance. |
| **Astral Excavator** | Efficiency V; mines a 3×3 plane based on the block face hit. Sneak + right-click: Haste 100 for 10 seconds (60-second cooldown). Durability is 9× a Netherite pickaxe. |
| **Astral Greaves** | While worn: Speed I, one-block steps (with the normal 0.6 base step height), and 10% faster attacks. |
| **Astral Striders** | While worn: Dolphin's Grace and fall-damage immunity. While sneaking and falling: Slow Falling II, ending when sneak is released or the player lands. |

Item-granted potion effects end when their source is no longer held or equipped;
active movement abilities continue normally. There is no full-set armor bonus.

The Shuriken ride's duration, speed, and cooldown are configurable under
`abilities.storm_shuriken.ride`. Its cooldown also applies in Creative mode.
Existing configurations using the old defaults are upgraded to 2 seconds,
speed 1.0, and a 20-second cooldown; custom values are preserved.

Armor bonuses and effects are configured under `item-stats.items` and `effects`.
Health bonuses are in health points (2 points per heart), and the step-height
bonus is added to the player's base step height. Damage and debuff bonuses are
fractions: `0.15` means 15%. On upgrading an existing configuration, the old
default chest health bonus and leggings Speed amplifier migrate to the new
defaults; other custom values remain unchanged. The old helmet water-breathing,
leggings jump-boost and boots speed settings are no longer used.

## Configuration and resource pack

`config.yml` controls the recipes (enable switch, 3×3 rows, and ingredient
materials), weapon attack stats, durability multipliers, Heart of Life anvil
repair fraction, and fixed enchantments. The `effects` section configures
potion types, amplifiers, and durations for held items and armor pieces.
The `abilities` section configures ability cooldowns,
duration, effects, damage, proc chance, projectile count, radius, knockback,
Mjolnir's launch force and visual strikes, its PvP combat-tag window, and the
Excavator's area mining and Haste ability. Potion amplifiers are Bukkit's
zero-based values; the Excavator Haste amplifier is a displayed level (100 is
Haste C). Durations for potion effects are in ticks; ability durations and
cooldowns are in seconds.

Edit the server's `plugins/Legends and Lifesteal/config.yml`, then run
`/legendary reload` as an operator (or restart the server). Missing settings
are merged from defaults without replacing existing values. Recipe, ability,
effect, enchantment, durability, and item-stat changes are applied to existing
loaded items where applicable.

Operators can also change Lifesteal limits and zero-heart action in
`/lifesteal settings`. When a player's hearts reach zero, the default action
is a 24-hour ban; operators can instead choose a kick or no action. Legendary
carry and logout options are in `/legendary settings`.

The custom Heart of Life model is `legendary:life_heart`. Replace
`assets/legendary/textures/item/life_heart.png` in the resource pack with your
own 16×16-or-larger PNG, then reload the pack. Item textures are in
`LegendsAndLifestealPack/assets/legendary/textures/item/`.

To rebuild `LegendsAndLifestealPack.zip` in the project root after editing the
pack, run `powershell -File .\helpers\build_resource_pack.ps1`. The script
replaces the ZIP only after the new archive has been created and checked.
Alternatively, run `python .\helpers\import_weapon_model_v5.py` to import a
standalone PNG or a model from an extracted resource pack. The target dropdown
lists the item definitions in the selected pack. A standalone PNG replaces the
target model's primary texture without replacing its geometry. The importer
rebuilds the ZIP alongside the selected pack folder.

The four relic charms, Stash Chest item, and Breach Key use their matching
`legendary:` item models. Rebuild and reload the resource pack after changing
their PNGs or models. Existing items are updated as they are loaded or accessed.
The placed Stash Chest is an ordinary Ender Chest block; changing its vanilla
block texture would affect every Ender Chest, not just Stash Chests.
