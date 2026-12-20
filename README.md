# KwekMaceLimiter

One mace per player for **Paper 1.21.11+ / 26.x** (KwekNation orange / yellow / lime theme).

## How it works
- A player who owns a mace **cannot craft or pick up another one** (dropped, chest, vault loot, `/give`...).
- The mace is bound to its owner. If it is **destroyed** (burnt in lava/fire, cactus, void, explosion, despawn after 5 min,
  removed by a lag-clear plugin, durability runs out) the plugin detects it and the owner can **craft one mace again**.
- If someone without a mace picks up another player's dropped mace, it becomes theirs and the old owner may craft a new one
  (`settings.allow-take-from-others`).
- Extra maces in an inventory are dropped, duplicates are removed.

## Commands
| Command | Description | Permission |
|---|---|---|
| `/mace` | Your mace status and where it is | `macelimiter.use` (default) |
| `/mace check <player>` | A player's mace status + location | `macelimiter.admin` |
| `/mace reset <player>` | Let a player craft a new mace | `macelimiter.admin` |
| `/mace give <player>` | Give a registered mace | `macelimiter.admin` |
| `/mace link <player> [force]` | Bind the mace in your main hand to a player and hand it to them | `macelimiter.admin` |
| `/mace unlink all confirm` | Unlink EVERYONE and delete every linked mace (offline players lose theirs when they join) | `macelimiter.admin` |
| `/mace reset all confirm` | Free everyone's licence only (maces they still hold get re-linked) | `macelimiter.admin` |
| `/mace unlink <player>` | Free their licence and take their mace back (it goes to your inventory) | `macelimiter.admin` |
| `/mace world [add\|remove\|list\|mode]` | Switch the limiter off in worlds (duel arenas etc.), stand in the world and run `/mace world add` | `macelimiter.admin` |
| `/mace list` | Everyone who owns a mace | `macelimiter.admin` |
| `/mace reload` | Reload config.yml | `macelimiter.admin` |

Other permissions: `macelimiter.bypass` (ignore the limit, ops by default), `macelimiter.alerts` (staff alerts).

## Disabling it in some worlds (ZelDuels etc.)
In `config.yml` under `worlds:` list the worlds where the limiter must be OFF (wildcards like `duels_*` work), or run `/mace world add` while standing in that world.
In an OFF world nothing is blocked and maces there never change anyone's mace licence.
An unowned mace (duel kit, `/give`d or crafted inside the OFF world) is never linked to a player: when they leave the world it is removed (`worlds.carry-out: remove`) or kept unlinked (`keep`).

## Theme
All colours are in `theme:` in `config.yml`; every message follows. `<sc:"text">` gives small caps.

## Building
`mvn package` -> `target/KwekMaceLimiter.jar`. GitHub Actions builds it on every push.
Drop the jar in your server's `plugins` folder and restart.
