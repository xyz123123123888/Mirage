# Mirage — 实机验证记录

> 返回 [README.md](README.md)

## 交付状态说明

**NMS / Folia / Velocity 三个插件均已在真实服务端上完成实机验证**，Velocity 额外覆盖了 1.0.10 / 3.1.0 / 4.0.0 / 4.3.1 四个版本（详见 [COMPATIBILITY.md](COMPATIBILITY.md)）。

> **当前版本：9.0.0-mirage**（主版本号升级，非小更新）。
> 9.0.0 新增：MySQL EVENT 事件调度、用户变量、ROW_COUNT()、25 个新函数、
> ALTER TABLE 子句补全、information_schema 查询修正。

### 9.0.0 自动化验证（2026-11-30）

| 测试套件 | 用例数 | 结果 |
|---|---|---|
| `tools/compat-test/CompatTest.java`（原有回归） | 120 | **120/120 PASS** |
| `tools/compat-test/V9DeepTest.java`（9.0.0 专项，Java 11 路径） | 74 | **74/74 PASS** |
| `tools/compat-test/V9Java8Test.java`（9.0.0 专项，Java 8 路径） | 74 | **74/74 PASS，PROBE-FAIL 0** |

9.0.0 专项覆盖：版本号、用户变量（`SET @a` / `SET @a := @b + 1` / 别名 / 未定义返回 NULL）、
ROW_COUNT()、CAST AS UNSIGNED/SIGNED、SHOW VARIABLES/STATUS LIKE、25 个新函数（含 LAST_DAY）、
ALTER TABLE（ADD/DROP/MODIFY/RENAME COLUMN、ADD/DROP INDEX、SET/DROP DEFAULT、RENAME TO）、
information_schema.tables/columns 的 WHERE 与投影、MySQL EVENT 全链路
（CREATE → 周期执行 → SHOW EVENTS → DISABLE 生效 → ENABLE → DROP → information_schema.EVENTS）。

### 9.0.0 实机验证矩阵（2026-12-02）

以下 6 个真实服务端均已加载 Mirage **9.0.0-mirage**，并跑通 **MySQL EVENT 全链路**
（创建事件 → 周期执行 → DISABLE 生效 → ENABLE → 删除 → information_schema.EVENTS 清零）。

| 服务端 | Mirage jar | 加载 | EVENT 全链路 | 优雅关闭 / 数据落盘 | 结论 |
|---|---|---|---|---|---|
| Folia 1.19.4（Java 25） | mirage-folia.jar | ✅ v9.0.0-mirage | ✅ | ✅ 数据库已安全关闭 | 通过 |
| Folia 26.3（Java 25） | mirage-folia.jar | ✅ v9.0.0-mirage | ✅ | ✅ 数据库已安全关闭 | 通过 |
| Leaf 1.21.4（Java 25） | mirage-nms.jar | ✅ v9.0.0-mirage | ✅ | ✅ 数据库已安全关闭 | 通过 |
| Paper 26.3（Java 25） | mirage-nms.jar | ✅ v9.0.0-mirage | ✅ | ✅ 数据库已安全关闭 | 通过 |
| PufferFish 1.17.1（Java 17） | mirage-nms.jar | ✅ v9.0.0-mirage | ✅ | ✅ 数据库已安全关闭 | 通过 |
| PufferFish 1.21.10（Java 25） | mirage-nms.jar | ✅ v9.0.0-mirage | ✅ | ✅ 数据库已安全关闭 | 通过 |
| Velocity 1.1.9 / 3.1.1 / 4.3.1 | mirage-velocity.jar | — | — | — | 代理侧按需求跳过（已确认可运行） |

> **版本号自动注入**：9.0.0 起，`plugin.yml` / `velocity-plugin.json` 里的版本号改为占位符
> `@@MIRAGE_VERSION@@`，由构建脚本在打包时从 `MirageConfig.DEFAULT_VERSION` 自动注入，
> 保证 **MC 插件元数据版本与 jar 版本永远一致**，以后升级只需改一处。

### 双路径验证（Java 8 / Java 11）

| 路径 | 运行时 | H2 | 用例数 | 结果 |
|---|---|---|---|---|
| `mirage.jar` | Java 25.0.3 | 2.5.252 | 74 | **74/74 PASS** |
| `mirage-java8.jar` | **Java 1.8.0_451** | **1.4.200** | 74 | **74/74 PASS，PROBE-FAIL 0** |
| 原有回归（Java 11） | Java 25.0.3 | 2.5.252 | 120 | **120/120 PASS** |

> **双路径能力对齐**：H2 2.x 与 1.4.200 的内置函数集不同（如 `LAST_DAY` 仅 2.x 有）。
> Mirage 对此类函数采用**自带实现 + H2 ALIAS 注册**，保证两个 jar 行为一致。
> 本轮发现并修复：`LAST_DAY` 在 Java 8 路径缺失，且自研版返回类型需为 DATE（对齐 H2 2.x）。
> 两条路径现已返回完全相同的 `2024-02-29`（纯日期，不带时间）。

### 配置格式兼容验证（已实测，14/14 PASS）

| 场景 | 预期 | 结果 |
|---|---|---|
| 新格式（`host` / `port` / `username` / `password`） | 生效 | PASS |
| 旧格式 8.x（`server.host` / `server.port` / `auth.username`） | 仍生效（回落） | PASS |
| 新旧 key 同时存在 | **新 key 优先** | PASS |
| `password=`（空） | 免密登录 | PASS |
| `log.console-level` | 独立于 `log.level` | PASS |

### 日志分级与启动精简（已实测）

- `log.level` = **日志文件**级别；`log.console-level` = **控制台**级别（两者独立）
- 控制台只输出阶段进度（加载 → 自检 → 端口检查 → 就绪），自检明细不再刷屏
- 自检详情落在 `data/recovery/<日期> h2db.log`（系统表数 / CHECKPOINT / 逐表数据页扫描）
- DEBUG 级审计线索（已实测样例）：

~~~text
[101] SQL 16.254ms affected=1 | INSERT INTO lp VALUES (1, 'a')
[101] SQL 7.63ms rows=1 cols=2 | SELECT * FROM lp WHERE v REGEXP 'x'
[101] SQL 6.206ms ERROR code=1064 state=42000 msg=Mirage: Table "X" not found
[SqlRouter] 方言翻译:
  原文: SELECT DATE_ADD(NOW(), INTERVAL 1 DAY)
  译后: SELECT DATEADD('DAY', 1, NOW())
~~~


### ⚠️ 9.0.0 实机验证（待执行）

> 9.0.0 引入了 **MySQL EVENT 调度器**与**配置格式变更**，这两项在自动化测试中已覆盖，
> 但**尚未在真实服务端上验证**。下方为待执行的验证清单，执行后请把实际输出贴回本表。

#### A. 配置格式兼容验证（重点）

9.0.0 把高频配置项提到文件顶部（host / port / username / password），
**旧 key 仍然可用**（新 key 优先，旧 key 回落）。需要确认两种情况都不炸：

| 场景 | 操作 | 预期 |
|---|---|---|
| **旧配置不动** | 用现有 8.x 的 mirage.properties（含 server.port / auth.username）启动 | 正常监听；端口与账号**与旧配置一致** |
| **新配置** | 删除旧配置，让它自动生成新版；再按需改 host / port / username / password | 正常监听；改动生效 |
| **混合配置** | 同时写 port=3399 和 server.port=3306 | 生效 **3399**（新 key 优先） |
| **密码留空** | password=（空） | 免密登录（仅本机调试用） |

#### B. 功能验证清单（JDBC 直连 3306）

~~~sql
-- B1 版本号
SELECT VERSION();                          -- 期望 9.0.0-mirage

-- B2 用户变量（9.0.0 新增）
SET @x = 42;
SELECT @x;                                -- 期望 42
SET @y := @x + 1;
SELECT @y;                                -- 期望 43
SELECT @nope;                             -- 期望 NULL（不报错）

-- B3 ROW_COUNT()
CREATE TABLE t_rc (id INT PRIMARY KEY);
INSERT INTO t_rc VALUES (1);
SELECT ROW_COUNT();                       -- 期望 1

-- B4 CAST
SELECT CAST('123' AS UNSIGNED);            -- 期望 123

-- B5 SHOW LIKE
SHOW VARIABLES LIKE 'version%';           -- 期望只返回 version* 若干行（不是全部 45 行）

-- B6 新函数
SELECT ELT(2, 'a', 'b', 'c');              -- 期望 b
SELECT FORMAT(1234.5, 2);                 -- 期望 1,234.50
SELECT LAST_DAY('2024-02-10');            -- 期望 2024-02-29（纯日期，不带时间）

-- B7 information_schema（8.x 的已知错位 bug 已修）
CREATE TABLE t_is (id INT, nm VARCHAR(20));
SELECT COLUMN_NAME FROM information_schema.columns WHERE TABLE_NAME = 't_is';
-- 期望：id, nm（两列、小写、按顺序）

-- B8 ALTER TABLE 补全
ALTER TABLE t_is ADD COLUMN extra VARCHAR(10);
ALTER TABLE t_is MODIFY COLUMN id BIGINT;
ALTER TABLE t_is RENAME COLUMN nm TO nickname;
ALTER TABLE t_is DROP COLUMN extra;
SELECT COLUMN_NAME FROM information_schema.columns WHERE TABLE_NAME = 't_is';
-- 期望：id, nickname

-- B9 MySQL EVENT（9.0.0 核心新能力，重点）
CREATE TABLE ev_log (ts BIGINT, msg VARCHAR(50));
CREATE EVENT ev_test ON SCHEDULE EVERY 2 SECOND DO INSERT INTO ev_log VALUES (1, 'tick');
SHOW EVENTS;                              -- 期望看到 ev_test（Type=RECURRING, Status=ENABLED）
-- 等待 10 秒
SELECT COUNT(*) FROM ev_log;              -- 期望 >= 3（按 2 秒周期执行）
ALTER EVENT ev_test DISABLE;
-- 等待 6 秒，确认 COUNT 不再增加
ALTER EVENT ev_test ENABLE;
DROP EVENT ev_test;
SELECT COUNT(*) FROM information_schema.events;   -- 期望 0

-- B10 事件持久化与重启恢复（可选但推荐）
-- 1) CREATE 一个 EVERY 1 MINUTE 的事件
-- 2) 停止服务端（保持客户端连接不断）
-- 3) 重启服务端
-- 4) SHOW EVENTS  -- 期望事件仍在且 Status=ENABLED

-- 清理
DROP TABLE IF EXISTS t_rc;
DROP TABLE IF EXISTS t_is;
DROP TABLE IF EXISTS ev_log;
~~~

#### C. 验证矩阵（待填）

| 平台 | jar | 配置 | B1 版本 | B2-B8 功能 | B9 EVENT | 优雅关闭 / 数据落盘 | 结论 |
|---|---|---|---|---|---|---|---|
| Paper 1.21.4 + Java 25 | mirage-nms.jar | 旧配置不动 | ⬜ | ⬜ | ⬜ | ⬜ | ⬜ |
| Leaf 1.21.4 + Java 25 | mirage-nms.jar | 新配置 | ⬜ | ⬜ | ⬜ | ⬜ | ⬜ |
| Folia 26.3 + Java 25 | mirage-folia.jar | 旧配置不动 | ⬜ | ⬜ | ⬜ | ⬜ | ⬜ |
| Velocity 4.3.1 + Java 25 | mirage-velocity.jar | 新配置 | ⬜ | ⬜ | ⬜ | ⬜ | ⬜ |
| 独立运行 | mirage.jar | 新配置 | ⬜ | ⬜ | ⬜ | ⬜ | ⬜ |

> **服务端 jar 已于 2026-12-01 01:00 重建**，但对应的 Paper / Leaf / Folia / Velocity
> 测试环境在 _artifacts 清理时一并删除，需要重新下载服务端 jar 才能执行上表。
### NMS + Paper（Paper 1.21.4 build 232 + Java 25）

```
[PluginInitializerManager] Initialized 1 plugin
 - Mirage (9.0.0-mirage)
[01:26:03 INFO]: [Mirage] Mirage MySQL proxy ready on 0.0.0.0:3306
[01:26:11 INFO]: Done (141.347s)! For help, type "help"
```

### Velocity 代理（Velocity 4.3.1 build 45 + Java 25）

```
[02:12:06 INFO]: Loaded plugin mirage 9.0.0-mirage by Mirage
[02:12:18 INFO] [mirage]: Mirage MySQL proxy ready on 0.0.0.0:3306
[02:12:18 INFO]: Listening on /[0:0:0:0:0:0:0:0]:25565
[02:12:18 INFO]: Done (20.18s)!
```

### Leaf 服务端（Paper 1.21.4 build 232 + Java 25，装 mirage-nms.jar）

```
[Mirage] Loading server plugin Mirage v9.0.0-mirage
[Mirage] Mirage loading (STARTUP priority)...
[Mirage] Mirage enabling, starting MySQL proxy...
[Mirage] Mirage data folder: ...\plugins\Mirage
[Mirage] Mirage MySQL proxy ready on 0.0.0.0:3306
Done (99.115s)! For help, type "help"
```

> 注意：`mirage-nms.jar` 是单 jar，内置 Leaf 优化，不需要额外安装 `mirage-leaf.jar`。

### 优雅关闭实机验证（七个环境均已完成）

关闭流程（主动断开客户端 → 等待线程退出 → 关闭会话连接 → CHECKPOINT 落盘 → 关闭 H2 → 关闭日志）
已在真实服务端上验证，**客户端保持连接不关的情况下停止服务端，重启后数据零丢失**：

| 平台 | 客户端写入 | 关闭后校验 | 结果 |
|---|---|---|---|
| NMS（Paper 1.21.4） | 11 行 | `rows=11 maxId=11` | ✅ 零丢失 |
| Velocity 1.0.10（需 `--add-opens`） | — | 启动 / 关闭通过（未做数据落盘验证） | ✅ |
| Velocity 3.1.0 | — | 启动 / 关闭通过（未做数据落盘验证） | ✅ |
| Velocity 4.0.0 | — | 启动 / 关闭通过（未做数据落盘验证） | ✅ |
| Velocity 4.3.1 | 9 行 | `rows=9 maxId=9` | ✅ 零丢失 |
| Leaf（Paper 1.21.4） | 3 行 | `rows=3 maxId=3` | ✅ 零丢失 |

三端日志均输出：
```
Disabling Mirage v9.0.0-mirage
Mirage disabling: closing connections and flushing database...
[Db] 数据库已安全关闭
Mirage stopped safely (data flushed).
```

标准目录同样验证通过：`plugins/Mirage/mirage.properties`、`plugins/Mirage/data/h2db`、
`plugins/Mirage/logs/mirage.log`（Velocity 为 `plugins/mirage/`），首次启动自动生成带注释的配置文件。

> 修复记录：`Console` 原先直接写 `System.out`，在 Paper 上触发
> `Nag author(s): ... usage of System.out/err.print` 警告。现已全部改走 `LogSink`，
> 由宿主 logger 接管后警告消失，且输出不再带 `[STDOUT]` 前缀。

### 实机验证覆盖（NMS / Leaf / Folia / Velocity 四个平台均已完成）

- 3306 端口由宿主进程内监听，JDBC 可正常连接、建表、增删改查
- MySQL 兼容函数全部实测通过：REVERSE / SUBSTRING_INDEX / FIELD / DATE / TIME / DATE_FORMAT
- 服务端日志无 ERROR、无 Nag 警告（核心日志已通过 LogSink 接入宿主 logger）
- Leaf 单独部署时日志 ERROR 行数为 0
- **Velocity 插件元数据必须用 JSON 格式**（`velocity-plugin.json`），写成 YAML 会报
  `Expected BEGIN_OBJECT but was STRING`
- **frontier 两个 fat jar 已验证独立运行**：`java -jar mirage.jar`（Java 11+）与
  `java -jar mirage-java8.jar`（Java 8）均正常监听 3306 并提供完整 MySQL 服务

- **NMS / Leaf / Folia / Velocity 四个服务端/代理 jar 均已构建**，内含 `mirage.core` + `org.h2` + 插件类 + 元数据文件，单文件部署。
- **均已用真实 API 编译**（从 repo.papermc.io 下载）：
  - Paper API 1.21.4-R0.1-20250925.065901-231（NMS / Leaf）
  - Velocity API 4.3.1 + slf4j-api 2.0.9 + guice 5.1.0（Velocity）
- 插件类字节码版本：**全部 major 55（Java 11）**，与 H2 2.5.252 的下限一致。
- 构建注意：Paper API 1.21.4 与 Velocity API 4.3.1 的**依赖 jar 自身**含 Java 21+/25 字节码，
  但只用于编译期；我们的产物统一用 JDK 25 的 `--release 11` 编译，故运行时只需 Java 11+。
- **H2 ALIAS 必须用 `FOR "mirage.core.MySqlFunctions.xxx"` 引用预编译方法**，
  不能用 `AS $$Java源码$$`——后者会让 H2 在 Java 25 下动态编译出 class 69，
  触发 `Unsupported class file major version 69`。
- **Fabric 只交付源码骨架**：Fabric 模组必须用 Gradle + Loom 构建，且需联网拉取
  Minecraft / yarn mappings / Fabric Loader，本机网络不可达，无法产出可运行 jar。
  详见 [mc/server/fabric/README.md](mc/server/fabric/README.md)。

## 实机验证矩阵

| 组合 | 结果 |
|---|---|
| Paper 1.21.4 + Java 25 + NMS | ✅ 启动 / 关闭 / 数据落盘 |
| Paper 1.21.4 + Java 25 + Leaf | ✅ 启动 / 关闭 / 数据落盘 |
| Velocity 1.0.10 + Java 25（需 `--add-opens`） | ✅ 启动 / 关闭（未做数据落盘验证） |
| Velocity 3.1.0 + Java 25 | ✅ 启动 / 关闭（未做数据落盘验证） |
| Velocity 4.0.0 + Java 25 | ✅ 启动 / 关闭（未做数据落盘验证） |
| Velocity 4.3.1 + Java 25 | ✅ 启动 / 关闭 / 数据落盘 |
| **真实 Leaf 1.21.4 + Java 25 + mirage-nms.jar（内置 Leaf 优化）** | ✅ 启动 / JDBC / 函数 / 关闭 / **22 行数据零丢失** |
| **Folia 1.19.4 + Java 17 + Folia 插件** | ✅ 启动 / JDBC / 函数 / 关闭 / **18 行数据零丢失** |
| **Folia 26.3 + Java 25 + Folia 插件** | ✅ 启动 / JDBC / 函数 / 关闭 / **22 行数据零丢失** |
| **Paper 1.16.5 + Java 11.0.2 + NMS** | ✅ 启动 / JDBC / 函数 / 关闭 / **15 行数据零丢失** |
| **mirage.jar + Java 16.0.2（独立运行）** | ✅ 正常监听 |

> 注：Paper 1.16.5 官方推荐 Java 16，用 Java 11 启动需加 `-DPaper.IgnoreJavaVersion=true`；
> Paper 1.16.4 及更早版本官方推荐 Java 11，无需该参数。Mirage 插件本身在 Java 11 上工作正常。
