# CycleMC

PoE-style cycle resets for a Paper server. Every cycle runs for a fixed span,
then the world spawn moves to a fresh location, inventories are archived for
later reclaim, and the Ender Dragon respawns for a new fight.

Also serves a small read-only HTTP endpoint so an external dashboard can read
live server state — see [HTTP API](#http-api) below.

---

## Building

The pom targets **Java 25**. Check what Maven is actually using before
anything else, because `JAVA_HOME` and the `java` on your `PATH` are often
different JDKs:

```bash
mvn -version | grep runtime
```

If it reports anything below 25, point Maven at the right one for the build:

```bash
JAVA_HOME="/c/Program Files/Microsoft/jdk-25.0.3.9-hotspot" mvn clean package
```

The artifact is `target/cyclemc-1.2.0.jar`. Nothing is shaded in — the Paper API
is `provided`, and the HTTP endpoint uses the JDK's built-in server — so the jar
holds only this plugin's classes.

Deploy by dropping it in `plugins/` and restarting. `/reload` is not supported.

---

## Commands

`/cycle <sub>`, permission `cyclemc.use` for the basics and `cyclemc.admin`
for the rest.

| Subcommand | Permission | Does |
|---|---|---|
| `info` | use | current cycle, time remaining, spawn |
| `list` | use | every cycle recorded |
| `claim [n]` | use | recover an archived inventory |
| `tp [n]` | use | travel to a cycle's spawn |
| `milestones` | use | your milestones this cycle |
| `advancements` | use | archived advancement list |
| `next` | admin | force the next cycle |
| `confirm` | admin | approve a pending cycle end |
| `exclusive` | admin | start/end the exclusive period |
| `name`, `loginmsg` | admin | label a cycle |
| `setcooldown` | admin | `/cycle tp` cooldown |
| `reload` | admin | re-read `config.yml` |

`/cycle reload` also cycles the HTTP endpoint, since port, bind address and
token are read once at startup — without that, a reload would leave the old
listener running with the old settings and quietly disagree with the file on
disk.

---

## HTTP API

Off by default. Enable it in `config.yml`:

```yaml
api:
  enabled: true
  token: ""          # required — generate with: openssl rand -hex 32
  bind: "0.0.0.0"
  port: 8123
  refresh-ticks: 20
```

The endpoint **refuses to start while `token` is empty**, even with
`enabled: true`. An open port serving player names and coordinates is not
something to leave one typo away, so this fails closed and logs why.

| Route | Auth | Returns |
|---|---|---|
| `GET /health` | none | plugin name and version |
| `GET /stats` | bearer | TPS, MSPT, uptime, memory, per-world counts |
| `GET /players` | bearer | online players: world, position, ping, gamemode |
| `GET /cycle` | bearer | cycle state, time remaining, full history |

```bash
curl -H "Authorization: Bearer $TOKEN" http://mcserver:8123/stats
```

`/health` is deliberately unauthenticated and touches no Bukkit state, so it
answers while the server is still starting — which is exactly when a monitor
most needs to tell "starting" apart from "dead".

### It is read-only on purpose

Writes go through RCON, which already has command dispatch, permission handling
and a log. A second write path here would be one more thing to secure for no
capability gained.

### How it stays off the main thread

The Bukkit API is main-thread-only, and HTTP handlers run on their own threads,
so **the handlers never touch Bukkit at all**. A repeating task on the main
thread renders each payload to a JSON string; handlers hand back the last string
they were given.

Two things follow, and both matter for something a dashboard polls on a timer:

- A slow or stalled HTTP client can never hold up a tick.
- A burst of requests costs no more main-thread work than a single one.

`refresh-ticks` is therefore the entire cost of the API to the server — request
rate is free. Per-world entity counts are the priciest part of a refresh, so
raise it if you run many worlds or heavy entity loads.

If the port is already taken, the endpoint logs a warning and stays down; cycle
management is unaffected. Responses read `503` until the first snapshot lands,
which is about one tick after startup or a reload.

### Consumer

[`minecraftService`](../minecraftService/) in this repo reads these endpoints
and re-serves them at `/api/minecraft/`, adding RCON command execution behind
an authService token. Its README covers the Docker networking that lets the two
containers reach each other without publishing a port.

---

## Configuration

`config.yml` is documented inline. The settings most worth knowing:

| Key | Default | Notes |
|---|---|---|
| `cycle-duration-days` | 60 | length of a cycle |
| `inventory-mode` | `archive` | `archive`, `keep`, or `drop-chest` |
| `pre-generate-radius-chunks` | 16 | pre-gen around a new spawn; larger means a longer transition |
| `exclusive-period.enabled` | true | locks claims and past-cycle travel after a flip |
| `exclusive-period.end-on-dragon-kill` | true | killing the dragon unlocks early |
| `reset-advancements` | false | **irreversible**, including for offline players |
| `border-radius` | -1 | -1 disables the world border |

State lives in `cycles.yml`, with archived inventories under `inventories/` and
per-player records under `playerdata/`, all inside the plugin's data folder.
