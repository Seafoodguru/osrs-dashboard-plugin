# OSRS Dashboard — RuneLite Plugin

Companion plugin for the dashboard backend. It captures XP, boss kill
counts, and session boundaries from your game client and POSTs them to
your Beelink.

## What it sends

| Event     | Trigger                              | Backend effect                    |
|-----------|--------------------------------------|-----------------------------------|
| `xp`      | `StatChanged` + a full login snapshot | skill_snapshots + skills          |
| `kill`    | "Your X kill count is: N" chat line   | bosses.kc + kill_events           |
| `session` | login / logout (`GameStateChanged`)   | sessions open/close               |

The plugin sends only **raw facts**. XP/hr, dry streaks, projections,
and competition gains are all computed in the backend — the plugin
never does interpretation, so you can change that math without
rebuilding this Java client.

## How kill counts work

Boss kills are detected by **parsing the game chat message** ("Your
Vorkath kill count is: 1,234."), not `ActorDeath`. `ActorDeath` fires
for any actor death near you and several major bosses (Zulrah, Vorkath,
raids) don't fire it cleanly — chat parsing is what every real
kill-count plugin uses. See `KillCountParser.java`. It handles
comma-separated numbers and raid completion wording.

## Setup

You need **JDK 11** and (recommended) **IntelliJ IDEA Community**.

1. Open this folder as a Gradle project in IntelliJ.
2. Run `OsrsDashPluginTest.main()` — this launches a full RuneLite
   client with the plugin side-loaded. No Plugin Hub submission needed
   for personal use.
3. In the client: Settings → **OSRS Dashboard**, and fill in:
   - **Backend URL** — your Beelink, e.g. `https://osrs.gougefam.com`
   - **Ingest Token** — your personal token from `POST /api/groups/join`

That's it. On login the plugin sends a full skill snapshot + opens a
session; from then on it streams XP and kill events.

Build a standalone jar instead: `./gradlew shadowJar`.

## Design notes

- **Batching.** Events are queued and flushed every 10s, not sent one
  by one — `StatChanged` can fire rapidly. See `DashSender`.
- **Offline queue.** A failed flush requeues the batch for the next
  attempt, so a brief Beelink outage or network blip doesn't lose data.
  The queue is bounded (5000 events) so a long outage can't grow it
  without limit — oldest events shed first.
- **No-op filter.** `StatChanged` also fires for stat boosts/drains
  where XP is unchanged; the plugin only sends when total XP moves.
- **Auth.** The token goes in the `X-Ingest-Token` header. The backend
  derives your account from the token, so the plugin never sends an
  account field — it can't post as anyone else.

## Verified vs. to-check

This plugin was developed against the current RuneLite API docs but
**could not be compiled against the RuneLite client in the authoring
environment** (the client jars aren't reachable there).

- **Verified** (compiled + unit-tested standalone): `KillCountParser`
  — 10/10 cases including comma numbers, raids, and non-KC lines.
- **Verified by cross-check**: the JSON event shape matches the
  backend's `validateEvent` and payload handlers exactly; `skill.getName()`
  exists on `net.runelite.api.Skill` and returns proper-case names that
  match the backend's WOM poller.
- **To check when you build**: that `@Schedule` import path and the
  RuneLite event class signatures match your installed client version.
  If anything mismatches it'll be an obvious compile error in IntelliJ
  — the API is stable, but versions do drift.

## Project layout

```
build.gradle                     Gradle build (compileOnly RuneLite client)
runelite-plugin.properties       Plugin Hub metadata (if you ever publish)
src/main/java/com/wolf/osrsdash/
  OsrsDashPlugin.java            main plugin — event subscribers + flush
  OsrsDashConfig.java            settings panel (backend URL, token)
  DashEvent.java                 one ingest event (xp/kill/session)
  DashSender.java                batching HTTP sender + offline queue
  KillCountParser.java           boss KC from chat (unit-tested)
src/test/java/com/wolf/osrsdash/
  OsrsDashPluginTest.java        dev launcher (side-loads into RuneLite)
```

## Next (plugin v1.1)

- Loot events (`NpcLootReceived`) → `boss_drops`, for true dry-streak.
- Quest completion → the reserved `quest` event type.
