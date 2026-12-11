# SplitBody (Fabric, Minecraft Java 26.3)

Your **mouse and camera stay yours** (looking, mining, placing, attacking, scrolling the hotbar), but your
**keyboard (WASD, Jump, Sneak, Sprint) drives someone else's legs** - and someone else's keyboard drives yours.

**Every player needs the mod installed** (it is a client + server mod: `environment: "*"`). It works in
singleplayer-with-LAN and on dedicated servers. A player without the mod keeps normal controls and shows
up as `DOES NOT HAVE THE MOD` in `/splitbody status`.

## Get the jar without installing anything
1. Create a GitHub repo and upload everything in this folder.
2. Open the **Actions** tab -> **Build mod** -> download the `SplitBody` artifact (`build/libs/*.jar`, sources jar excluded).
3. Put the jar and Fabric API in `mods/` on every player's game (and the server).

Local build: `./gradlew build` (Java 25).

## Link modes
- **`ring`** (default): any player count >= 2 in a circle: P1's keys -> P2's legs -> P3's legs -> ... -> P1's legs. Nobody sits out.
- **`pairs`**: strict 2-player swaps. An odd player out is told so and keeps normal controls.

Only Survival/Adventure players are linked. Joining/leaving or switching to Creative/Spectator re-links automatically
(Creative/Spectator players get normal controls back immediately).

## Commands (`/splitbody`, operators - or anyone in singleplayer/LAN)
| Command | What it does |
|---|---|
| `start` | Links every eligible player, turns on split controls (+ shared inventory if enabled) |
| `stop` | Restores normal movement for everyone and splits the shared inventory back up |
| `shuffle` | Immediately randomizes who controls whose legs |
| `mode <ring\|pairs>` | Switches mode (re-links right away if running) |
| `link <driver> <legs>` | Manually forces `<driver>`'s keyboard onto `<legs>`'s body (whoever drove `<legs>` before loses that link) |
| `timer <time\|off>` | Auto-shuffle every X (`180s`, `3m`, `2m30s`, minimum 15s) or off |
| `sharedinv <on\|off>` | Toggles the shared inventory live (default on) |
| `sharedhealth <on\|off>` | One shared health bar per linked group (default **off**) |
| `sharedhunger <on\|off>` | One shared hunger + saturation per linked group, independent of `sharedhealth` (default **off**) |
| `soulbound <on\|off>` | Soulbound Deaths: a real death takes the rest of the dying player's linked group with them (default **off**) |
| `status` | Prints every driver -> legs link, mode, the shared/soulbound toggles and the timer |

## HUD (top-left, synced from the server)
```
Your Keys -> <Name> (Legs)
Your Legs <- <Name> (Keys)
Shared: Inv, Health, Hunger        (or "Shared: OFF")
Soulbound: ON                      (only when enabled)
Shuffle in: 2:41                   (only with a timer; red + a tick sound in the last 10 seconds)
```
When the links shuffle everybody gets a title, an action-bar style subtitle and a sound.

## Shared inventory
Linked players (everyone connected by a link = one group) share one inventory: main inventory, hotbar, armor and offhand.
**Each player keeps their own selected hotbar slot**, so two people can hold and use different items at once.

How it syncs (to avoid the "copy everyone every tick" duplication bugs): the server keeps a canonical copy per group and,
at the end of every tick, compares each member slot by slot. A slot changed by one player is pushed to the others. If several
players change the same stack in one tick (e.g. two people eating from one stack) the changes are **added together**; if two
different new items land in the same slot the loser is moved to a free slot (or dropped) instead of vanishing.

Good to know:
- When a group forms, everybody's items are pooled; the first player's layout wins, other items fill gaps (overflow drops at their feet).
- When a group breaks up (stop, `sharedinv off`, mode change, someone leaves) the items are dealt out round-robin between the players.
- If a linked player dies the shared inventory drops once (as a normal death drop) and everyone's inventory empties; with `keepInventory` nothing changes.

## Shared health, shared hunger, Soulbound Deaths
All three work per **linked group** (everyone connected by a link: the whole ring in `ring` mode, each pair in `pairs` mode) and
are separate toggles, all off by default.

**Shared health** keeps one canonical health value per group. Every tick each alive member's change against it is applied and pushed
to everyone. Damage taken by different players in the same tick adds up. Natural regeneration happens on every body at once, so only
the biggest single gain counts (otherwise a 4-player group would heal 4x as fast). If the shared bar hits 0 (a lethal hit, or several
hits adding up) everyone in the group dies. Dead players are skipped; once the whole group is alive again the bar restarts from the
respawned health. A player who respawns while the others are alive gets the current shared value.

**Shared hunger** does the same for food level (0-20) and saturation (0-saturation limited by food level). Eating, sprinting and
healing by several players in the same tick all add up.

**Soulbound Deaths** (Fabric `AFTER_DEATH`): when a linked player actually dies, every *other* alive member of their group is killed too
(no status effects, a real `kill`). In `ring` mode that is everybody in the ring, in `pairs` mode only their partner - other pairs and
unlinked players are untouched. A guard stops the teammates' deaths from triggering anything again. A `[SplitBody]` chat message says who
died and who went with them, and a Wither death sound plays for the group.

## How the input hook works
- `KeyboardInput.tick` (client mixin, TAIL): the local keys are read; if you drive someone, they are sent as a tiny packet
  (only when they change, plus a 10-tick heartbeat). Your own movement is then cleared.
- The server relays the packet to the target, whose `KeyboardInput` applies it as their own movement. Forward/strafe are relative
  to *their* facing direction, so mouse look stays independent.
- A small `ClientInput.getMoveVector` mixin keeps the movement vector in step with the replaced key presses.
- If remote input stops arriving for 2 seconds (driver disconnected, lag) the legs simply stop.
- If your keys drive someone but nobody drives your legs (only possible with `link`), your own legs stay still.

## Version-sensitive code
All vanilla calls that change between versions are isolated in `McCompat.java` (server) and `client/ClientCompat.java` (client).
No `playNotifySound` (sounds use `ClientboundSoundPacket`) and no `hasImpulse`. The `/splitbody` permission check guards against a
`null` server so `ClientboundCommandsPacket` never crashes on join.

## If the build fails after a Minecraft/Fabric update
Fix the compile errors in `McCompat.java` / `client/ClientCompat.java` first. Likeliest spots: `Input` and `ClientInput`
(`keyPresses`, `getMoveVector`), `GuiGraphicsExtractor.text/fill`, `Player.drop(stack, false, Prediction.SERVER_ONLY)`, `ServerPlayNetworking.canSend`, `FoodData` setters, `Entity.kill(ServerLevel)`,
`ItemStack.matches` / `copyWithCount`, and the Inventory slot accessors.
