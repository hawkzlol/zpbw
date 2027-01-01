# Zero Ping Blinkwarp!

**ZPBW 1.0.7 adds Left Click Etherwarp and Block Exclusions for Minecraft 26.3 and 26.4.** Minecraft 26.2 support ended with [1.0.5](https://github.com/hawkzlol/zpbw/releases/tag/v1.0.5).

Immediately teleports you to your targeted block, and allows you to move around (non camera zpew), when you attempt an etherwarp.

Zero Ping Blinkwarp predicts the result of your etherwarp locally and moves you there immediately, without waiting for the server's teleport response to make the full round trip first.

Unlike older zero ping implementations which effectively left you limited to camera movement while waiting for the real teleport to arrive, Blinkwarp allows you to continue moving, *interact*, click entities, use items, change slots, swing, and generally continue playing normally. Anything that cannot safely be sent yet is held temporarily and replayed in the correct order once the real server teleport arrives.

The goal is not to fake the server teleport or replace Minecraft's normal teleport handling. The real etherwarp use is still sent to the server, the server still performs its own raycast, and the genuine teleport response is still processed normally. Blinkwarp simply predicts the result ahead of time and keeps your client responsive while waiting for that confirmation.

The mod has been tested in a local server lab across different latencies, chained warps, interactions and recovery cases. That does not cover every server or combination of mods. It will remain actively maintained until this game no longer interests me, or I consider the mod to be in a strong enough state to leave as-is.

Use `/zpbw` to open settings or `/zpbw help` to see the available commands.

**Blinkwarp → Etherwarps While Moving** has two choices. **Prefer No Lagback** queues moving follow-ups until the previous landing confirms. **Prefer Maximum Etherwarps** allows moving warps to overlap up to your configured chain maximum and may cause rubberbanding. Both choices allow the configured overlap while stationary. Reset to Optimized Defaults selects Prefer No Lagback.

Server lag compensation and hotbar and replay recovery run automatically. Outbound Prediction remains configurable in General.

## Installation

Download **[ZPBW 1.0.7](https://github.com/hawkzlol/zpbw/releases/tag/v1.0.7)** for your Minecraft version. You need **Java 25**, **Fabric API** and **Fabric Language Kotlin 1.13.13+kotlin.2.4.10 or newer**.

| Minecraft | Download | Minimum Fabric Loader | Minimum Fabric API |
| --- | --- | --- | --- |
| 26.3 | [zpbw-mc26.3-1.0.7.jar](https://github.com/hawkzlol/zpbw/releases/download/v1.0.7/zpbw-mc26.3-1.0.7.jar) | 0.19.5 | 0.165.0+26.3 |
| 26.4 | [zpbw-mc26.4-1.0.7.jar](https://github.com/hawkzlol/zpbw/releases/download/v1.0.7/zpbw-mc26.4-1.0.7.jar) | 0.20.1 | 0.169.1+26.4 |

Put the matching JAR and dependencies in `mods`, removing the previous standalone ZPBW JAR. Keep your configuration. Prediction and NoSneakDelay default to off on a fresh installation. Blackwell is not required.

If ZPBW cannot load `config/zpbw/config.json`, the menu shows a warning and saving pauses. Close Minecraft, back up the file, and fix it or restore a working copy. To start with defaults, rename the file instead. Restart Minecraft to load your settings and resume saving.

## Commands

Every setting below is saved between sessions.

| Command | What it does |
| --- | --- |
| `/zpbw` | Opens the settings menu. |
| `/zpbw help` | Shows the command list. |
| `/zpbw on` / `/zpbw off` | Enables or disables prediction. |
| `/zpbw nosneakdelay` or `/zpbw nsd` | Toggles NoSneakDelay. Add `on` or `off` to set it explicitly. |
| `/zpbw timeout <ticks>` | Sets the timeout for new warps. Values are clamped to 2–20; the default is 20. |
| `/zpbw chainmax [value]` | Shows the overlap limit, or saves a signed integer clamped to 1–5 (default 5). |
| `/zpbw logs` | Copies the report and saves it to `logs/zpbw/latest.txt` in your Minecraft instance. Click **Open report** in chat to view it. If copying fails, the full report also appears in the game console. |

Under General, **Reduced Chat Logs** shows a short message for destination mismatches. **Disable Chat Logs** mutes all automatic ZPBW chat messages and takes precedence over reduced mode. Command replies and debug exports remain available.

**Block Exclusions** lets you search by block name, registry ID or Creative tag. Click a result to exclude it. Turn a row off to allow the block again, or use the minus button to remove a custom entry. Bundled exclusions are the blocks the prediction ray normally passes through. Matching freestanding and wall variants share a switch. **Hide on overlay** hides your custom exclusions from the preview. Bundled switches always apply to both the overlay and prediction. The server still determines where you land.

**LCEW (Left Click Etherwarp)** is off by default. Enable it below Block Exclusions to replace an attack with one Etherwarp when holding an Etherwarp Conduit or a merged AOTE or AOTV. It sneaks for the merged items and returns control to your sneak key after use. Holding attack does not repeat the warp.

**Disable in Puzzles, Bosses & Similar** is enabled by default. It pauses new Blinkwarp predictions in Boulder, Teleport Maze, trap rooms, Maxor's phase, Glacite Mineshafts, Jungle Temple, Dojo and guest islands.

**Overlay** highlights the landing block for an armed Etherwarp item. Enable **Show Always** to preview while holding an eligible item without sneaking. While a Blinkwarp is pending, the highlight previews the next jump from the predicted landing. Set the colors with the visual picker or enter `#RRGGBB` or `#RRGGBBAA`. You can also adjust opacity, outline width, depth, and block shape.

**Sounds** lets you search and preview Minecraft sounds and adjust their volume and pitch. **Blinkwarp** plays the selected sound when the local prediction takes effect. **Play Sound on Failed Guesses.** also replaces a matching nearby server cue when no local sound played. **Etherwarp** waits for the server's matching sound.

If your sound is unavailable, ZPBW keeps your selection and labels the fallback. Preview uses that fallback until your sound returns. If neither is available, Preview is disabled and you can still choose another sound.

NoSneakDelay attempts to send sneak input earlier while preserving packet order. An early input already sent to the server must remain committed through its first natural input tick; movement-key changes during that interval can wait until the following sample. Once the commitment ends, current keys are sampled directly without replaying an older deferred snapshot.

Timeouts count every nonzero server Ping packet and require a minimum number of completed natural client ticks after a warp is issued. Waiting clicks retain their original admission deadline and Ping anchor. Once a queued warp is issued, its minimum response grace starts then, so waiting cannot consume that grace. No fixed tick duration, extra ticks or extra packets are introduced.

## Update notifications

ZPBW checks the latest stable GitHub release once per session. **General** shows the result as soon as it arrives, including the new version if a compatible JAR is available. It also tells you if no compatible release was found or the check failed.

After you join SkyBlock, ZPBW can announce an available update in chat. **Reduced Chat Logs** and **Disable Chat Logs** both silence that announcement. You can still check General without making another request.

If you use ZPBW 1.0.5 on Minecraft 26.3, download 1.0.7 manually. The old checker requires a 26.2 JAR before it can offer an update.

SkyBlock detection reads Minecraft's sidebar and tab list directly. It does not require another SkyBlock mod or inherit another mod's developer overrides.

## Reporting a problem

**Known issue.** With the AutoStep Talisman enabled, releasing sneak immediately after a Blinkwarp may cause lagback.

Run `/zpbw logs` after the problem occurs, **before closing Minecraft**. Review the report, then paste a short excerpt in the [bug report](https://github.com/hawkzlol/zpbw/issues/new?template=bug_report.yml). To share the full report, attach `logs/zpbw/latest.txt` under **Attachments and additional context** only if the export says the file was saved. If the file update failed, any older copy is out of date. Explain what you clicked, what you expected and what happened instead. A short clip can help with movement or interaction problems.

**Allow Debug Logging** in General is on by default. Turn it off to pause capture and reduce processing. The copy button is disabled while capture is paused. Earlier entries stay in memory until you close Minecraft and remain available via `/zpbw logs`. Turn it back on before reproducing an issue. ZPBW writes a report only when you request one. The report includes relevant mod versions, settings and recent prediction events, including coordinates. It excludes chat, account details, server addresses and raw packet payloads. Review the copied text before posting it publicly.

## Building from source

With Java 25 installed, run:

```sh
python tools/verify_supported_native.py
```

This runs a clean build and the tests for Minecraft 26.3 and 26.4. Find both JARs and the verification report in `artifacts/supported-builds/`. The 26.3 build uses Gradle 9.6.0 and Loom 1.17.11. The 26.4 build uses Gradle 9.8.0 and Loom 1.19.7.

Both builds take their version from the top-level `productVersion` in `native-targets.json`. Each completed run keeps the 26.4 test XML and verification reports in `evidence/mc26.4/` relative to its receipt. The receipt links to the 26.3 archive under `artifacts/native-pairs/`. A successful build does not establish in-game compatibility.

Successful Windows and Ubuntu jobs each publish a **zpbw-evidence** artifact in GitHub Actions. It contains receipts, source records, raw test XML and JAR hashes for both versions. Extract it and run `python tools/ci_evidence.py <extracted-directory>` from a trusted checkout, or use the included standalone verifier for a trusted build. The result stays `BUILT_UNQUALIFIED`. CI does not deploy the mod.

# How it works, and why.

Normally, when you etherwarp, your client sends a `ServerboundUseItemPacket` to the server.

The server receives that use, performs the etherwarp raycast, determines where you should land, and sends a `ClientboundPlayerPositionPacket` back to your client containing the resulting teleport.

Only after that packet reaches you does your client actually get placed at the destination.

That means the visible result of an etherwarp normally has to wait for a full client -> server -> client round trip. The higher your latency is, the more noticeable that delay becomes.

Zero Ping Blinkwarp removes that delay from your side of the interaction.

When you attempt an etherwarp, Blinkwarp predicts the destination locally. If a valid destination is found, the real use is sent to the server first. Blinkwarp then relocates your client during the natural source tick, without waiting for the response. Prediction uses the world state available to your client; it is not a guarantee that the server's raycast will produce the same result.

The important difference is what happens after that.

Instead of freezing you in place or only allowing camera movement until the server catches up, Blinkwarp lets your local game continue normally. Movement, clicks, interactions, swings, slot changes and other relevant actions are kept in an ordered queue when they cannot safely be sent yet.

The flow is roughly:

**Use Item -> Predict Destination -> Send Real Use -> Natural Source Tick and Local Teleport -> Hold Dependent Actions -> Receive Real Teleport -> Verify Prediction -> Replay Held Actions**

Once the server's genuine teleport arrives, Blinkwarp checks the authoritative landing position against the position it predicted.

If they match, Minecraft's normal teleport handler is allowed to finish the teleport exactly as it normally would, including its native teleport acknowledgement and movement response. Blinkwarp then releases the actions it had been holding, in their original order.

This means the server still remains authoritative. Blinkwarp does not invent a teleport ID, send a guessed acknowledgement, or pretend that the server has already confirmed something it has not.

<img width="1254" height="1254" alt="image" src="https://github.com/user-attachments/assets/e058340f-ff7c-4142-8409-5c3edff01c1a" />

# Why the packet holding is necessary.

Immediately moving the player locally is the easy part.

The difficult part is everything you do between the prediction and the real server confirmation.

If those packets were simply sent from your predicted position immediately, the server would receive movement and interactions based on a teleport it has not processed yet. Apart from being incorrect packet ordering, this can cause interactions to happen from the wrong position, movement to arrive out of sequence, or server-side checks to reject what the client is doing.

Blinkwarp instead keeps those actions behind the pending teleport.

The server first receives the real etherwarp use and processes the real teleport. Once that teleport comes back and is verified, the held actions are allowed through in the same order they originally happened.

For some interactions Blinkwarp goes further than simply holding the finished network packet. The original Minecraft action itself is deferred, so things such as interaction sequences, selected slots, swings, entity targets and other vanilla behaviour are created at the correct point in the replay rather than being generated early and blindly sent later.

This is what allows Blinkwarp to remain responsive without turning the connection into a pile of incorrectly ordered packets.

# Chaining

Blinkwarp also supports chaining multiple etherwarps without waiting for each previous teleport to finish its round trip first.

A new warp can be predicted from the previous predicted landing position, allowing another etherwarp to happen immediately while earlier server confirmations are still in flight.

Intermediate movement that the server could not have received yet is not blindly replayed between those warps. Blinkwarp keeps the packet stream ordered around the actual etherwarp uses and only releases movement and actions when their corresponding server state has caught up.

Up to **five unconfirmed warps** can overlap by default. In 1.0.3, `/zpbw chainmax [value]` queries or sets this ceiling from one to five. Each genuine confirmation frees a slot for another warp, so continued chaining does not wait for the entire chain to drain. When the configured slots are occupied, additional warp clicks can wait in order; at most one queued click is dispatched per native input tick. Lowering the ceiling preserves already-issued warps and captured waiting clicks. Queued clicks keep their original deadlines and are rechecked before dispatch.

# Prediction failures and recovery

A prediction is never treated as successful just because the client moved locally.

The genuine server teleport is always checked.

If the server sends a different destination, the prediction expires, the connection or world changes, player state becomes invalid, or another condition makes the pending prediction unsafe, Blinkwarp falls back to the authoritative server state.

Dependent queued actions which have not executed yet are cancelled rather than being fired from a position which is no longer valid.

On an actual issued-warp timeout, ZPBW abandons obsolete speculative actions and returns fresh input and physics to the native path. It retains bounded bookkeeping for uncertain issued effects; genuine late responses still use Minecraft's original handlers. Successful warps keep their existing ordering.

After uncertain recovery, new predictions pause while ordinary native gameplay continues. They resume automatically on the same connection after a genuine server position has completed its original native response handling, fresh native input has been sampled, and a normal TickEnd confirms that outstanding work has drained. A minimum of 20 completed native client ticks stabilizes this error-only transition; another native use during recovery restarts that quiet window, so continued clicking cannot reuse the first failure's expired timer. The timer alone cannot resume prediction. Queued incoming positions, new untracked uses, interrupted handlers and ownership/lifecycle changes prevent stale authority from reopening admission. If a refused warp never produces a server position, prediction waits for a later genuine server position; reconnecting is not required. Feature toggles cannot discard unfinished ownership or force this gate open.

An obsolete queued mining continuation ends quietly when the held button/target no longer supports it. It does not discard later independent clicks. Distinct pressed clicks, changed held items and invalid player/world contexts retain their normal validation and cancellation messages.

A server knockback or explosion impulse during a pending prediction also invalidates that prediction. The original native motion handler still runs. A later genuine teleport can supersede the impulse; if no teleport arrives, recovery preserves the received impulse when movement resumes.

Already-sent etherwarp uses obviously cannot be taken back, but Blinkwarp will not manufacture another successful teleport on top of a failed prediction.

**the client predicts, but the server still gets the final say.**

The focused 26.3 local test also found a specific turn-and-place compatibility restriction: the installed server check can deny an ordinary block placement when it evaluates the previous look before the following native movement update. The retained trace shows correct native click/look order and the check's timing-dependent cancellation. Preparing the camera one natural tick earlier completed the tested workload, but this was a private test variant, not a production repair or a guarantee for instantaneous turn-and-place behavior on every server. See [the validation limits](docs/validation-1.0.3.md).

# What this does not remove

Blinkwarp removes the need to wait for network latency before *locally seeing and acting from* the predicted etherwarp destination.

It does not remove network latency itself.

Anything which fundamentally requires the server to create or return something still has to wait for the server. Server-created entities, projectiles, inventory results and other authoritative state do not magically exist early just because your position was predicted.

The purpose of Blinkwarp is to make the period between clicking an etherwarp and receiving its real confirmation feel as close to zero ping as possible, while still preserving the real server packet order underneath it.

## Credits

Developed by OpenAI Codex with assistance from hawkzlol.
