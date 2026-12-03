# Mirage

> **A MySQL-compatible proxy backed by H2.**

Clients think they are talking to MySQL; the backend is actually H2 — a mirage in the desert.

[中文文档](../README.md) · **English**

## Documentation

| Document | Content |
|---|---|
| [STRUCTURE.md](STRUCTURE.md) | Project layout, two independent projects, MC branch version strategy, build structure, jar naming rules, startup strategy |
| [COMPATIBILITY.md](COMPATIBILITY.md) | Velocity compatibility (1.0 ~ 4.x), Java compatibility (11 ~ 26) |
| [TESTING.md](TESTING.md) | Delivery status, per-platform test logs, live verification matrix |
| [CONFIG.md](CONFIG.md) | File locations (standard directories), configuration options, shutdown sequence |
| [LICENSE.md](LICENSE.md) | Apache-2.0 license, third-party components, no GPL contamination |
| [../docs/ARCHITECTURE.md](../docs/ARCHITECTURE.md) | Architecture overview (Chinese) |
| [../frontier/README.md](../frontier/README.md) | Frontier standalone project (Chinese) |
| [../mc/server/nms/README.md](../mc/server/nms/README.md) | NMS plugin (Chinese) |
| [../mc/server/fabric/README.md](../mc/server/fabric/README.md) | Fabric skeleton (Chinese) |

## At a Glance

- **What it is**: A MySQL wire-protocol proxy backed by H2. Zero MySQL code, no GPL contamination.
- **Two deployment modes**:
  1. **Standalone**: `java -jar mirage.jar` (Java 11+) or `java -jar mirage-java8.jar` (Java 8)
  2. **As a Minecraft plugin**: NMS (Leaf optimizations built in), Folia, Velocity
- **Five delivered jars**:

  | jar | Platform | Bytecode |
  |---|---|---|
  | `mirage.jar` | Frontier standalone (H2 2.x) | major 55 (Java 11+) |
  | `mirage-java8.jar` | Frontier standalone (H2 1.4.200) | major 52 (Java 8+) |
  | `mirage-nms.jar` | Bukkit / Spigot / Paper / Leaf (Leaf built in) | major 55 |
  | `mirage-folia.jar` | Folia (regionized multithreading) | major 55 |
  | `mirage-velocity.jar` | Velocity proxy (1.0 ~ 4.x) | major 55 |

- **Configuration**: On first launch, a fully commented `mirage.properties` is generated in the data directory. See [CONFIG.md](CONFIG.md).
- **License**: Apache-2.0. See [LICENSE.md](LICENSE.md).

## Quick Start (Frontier Standalone)

```powershell
cd frontier
build.bat    # Generates out11 / out8
run.bat      # Detects java -version and picks mirage.jar or mirage-java8.jar
```

Or use the prebuilt jars directly:

```bash
java -jar mirage.jar          # Java 11+
java -jar mirage-java8.jar    # Java 8
```

## Quick Start (Minecraft Plugin)

1. Pick the jar for your platform (NMS / Folia / Velocity)
2. Drop it into the server `plugins/` directory
3. Start the server; on first launch a configuration file is generated under `plugins/<plugin-name>/`
4. Connect with `root / root` to `localhost:3306` (**change the password before exposing to the internet**)

See [STRUCTURE.md](STRUCTURE.md) and the platform-specific READMEs for details.

---

## Mirage 9.0.0 (2026-11-30)

**Major version bump** (not a minor update). New capabilities:

| Area | Details |
|---|---|
| **MySQL EVENT scheduler** | CREATE/ALTER/DROP EVENT, ON SCHEDULE AT/EVERY ... [STARTS/ENDS], ENABLE/DISABLE, SHOW EVENTS, information_schema.EVENTS. Event definitions are persisted in an internal table and restored on restart. |
| User variables | SET @a = 1, SET @a := @b + 1, SELECT @a (session scoped, aliases supported) |
| ROW_COUNT() | Rows affected by the previous DML statement |
| CAST | CAST(x AS UNSIGNED/SIGNED) |
| SHOW ... LIKE | SHOW VARIABLES/STATUS LIKE 'pattern' |
| 25 new functions | ELT, FIND_IN_SET, MID, FORMAT, POW, TO_BASE64, FROM_BASE64, ADDDATE, ADDTIME, TIME_TO_SEC, SEC_TO_TIME, MAKETIME, MAKEDATE, TO_DAYS, FROM_DAYS, TIME_FORMAT, WEEKDAY, YEARWEEK, MICROSECOND, UNIX_TIMESTAMP, PERIOD_ADD, PERIOD_DIFF, JSON_CONTAINS, LAST_DAY |
| ALTER TABLE | ADD/DROP COLUMN, MODIFY COLUMN, RENAME COLUMN, ADD/DROP INDEX, ALTER COLUMN SET/DROP DEFAULT, RENAME TO |
| information_schema | tables / columns now honour WHERE filters and column projection; names and values match MySQL casing |
| **Config format** | 9.0.0 slimmed-down layout (frequent options at the top, advanced options below); all legacy keys still work (new key wins, old key used as fallback) |
| **Logging levels** | log.level (log file) and log.console-level (console) are **independent**; DEBUG records per-SQL timing / row counts / error codes and before/after dialect translation |

### Automated verification

| Suite | Cases | Result |
|---|---|---|
| tools/compat-test/CompatTest.java (existing regression) | 120 | **120/120 PASS** |
| tools/compat-test/V9DeepTest.java (9.0.0 specific, Java 11 path) | 74 | **74/74 PASS** |
| tools/compat-test/V9Java8Test.java (9.0.0 specific, Java 8 + H2 1.4.200) | 74 | **74/74 PASS** |

> **Both jars are feature-aligned.** H2 2.x and 1.4.200 ship different built-in function sets
> (e.g. `LAST_DAY` exists only in 2.x). Mirage provides its own implementation and registers it
> as an H2 ALIAS, so `mirage.jar` and `mirage-java8.jar` behave identically.
> The Java 8 path was verified end-to-end on JRE 1.8.0_451.

### EVENT usage

~~~sql
CREATE EVENT ev_cleanup ON SCHEDULE EVERY 1 HOUR
  DO DELETE FROM logs WHERE created_at < NOW() - INTERVAL 7 DAY;

ALTER EVENT ev_cleanup DISABLE;      -- pause
ALTER EVENT ev_cleanup ENABLE;       -- resume
ALTER EVENT ev_cleanup ON SCHEDULE EVERY 30 MINUTE DO ...;
DROP EVENT ev_cleanup;

SHOW EVENTS;
SELECT * FROM information_schema.EVENTS;
~~~
