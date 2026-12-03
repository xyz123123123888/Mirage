# Mirage

> **A MySQL-compatible proxy backed by H2.**

客户端以为连的是 MySQL，实际上后端是 H2——正如沙漠中的海市蜃楼。

**中文** · [English](en/README.md)

## 文档导航

| 文档 | 内容 |
|---|---|
| [STRUCTURE.md](STRUCTURE.md) | 项目结构、两个独立项目、MC 分支版本策略、构建结构、jar 命名规则、启动策略 |
| [COMPATIBILITY.md](COMPATIBILITY.md) | Velocity 版本兼容（1.0 ~ 4.x）、Java 版本兼容（11 ~ 26） |
| [TESTING.md](TESTING.md) | 交付状态说明、各平台实测日志、实机验证矩阵 |
| [CONFIG.md](CONFIG.md) | 文件位置（标准目录）、配置项、关闭流程 |
| [LICENSE.md](LICENSE.md) | Apache-2.0 许可证说明、第三方组件、无 GPL 传染 |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | 架构总览 |
| [frontier/README.md](frontier/README.md) | 前沿独立项目详细文档 |
| [mc/server/nms/README.md](mc/server/nms/README.md) | NMS 插件详细文档 |
| [mc/server/fabric/README.md](mc/server/fabric/README.md) | Fabric 源码骨架说明 |

## 兼容性测试

`tools/compat-test` 用真实 JDBC 客户端（mysql-connector-j 8.4.0）跑 **120 条用例**，覆盖协议、认证、DDL/DML、事务、函数、SHOW、information_schema、用户变量、CTE、窗口函数、JSON、正则、预处理。当前 **120/120 PASS**。

9.0.0 新增专项测试 **74 条**（`tools/compat-test/V9DeepTest.java`），覆盖 9.0.0 新增能力：用户变量、`ROW_COUNT()`、`CAST AS UNSIGNED/SIGNED`、`SHOW VARIABLES LIKE`、25 个新函数、ALTER TABLE 补全子句、information_schema 查询修正、**MySQL EVENT 事件调度**（创建/周期执行/ENABLE/DISABLE/DROP）。当前 **74/74 PASS**。

另有 **Java 8 路径专项测试 74 条**（`tools/compat-test/V9Java8Test.java`），在 **JRE 1.8.0_451 + H2 1.4.200** 上端到端验证，当前 **74/74 PASS，PROBE-FAIL 0**。

> **双 jar 能力对齐**：H2 2.x 与 1.4.200 的内置函数集不同（如 `LAST_DAY` 仅 2.x 有）。
> Mirage 对此类函数采用**自带实现 + H2 ALIAS 注册**，保证 `mirage.jar` 与 `mirage-java8.jar` 行为完全一致。

### 9.0.0 新增能力

| 领域 | 内容 |
|---|---|
| 用户变量 | `SET @a = 1` / `SET @a := @b + 1` / `SELECT @a`（会话级作用域，支持别名） |
| ROW_COUNT() | 上一条 DML 影响行数 |
| CAST | `CAST(x AS UNSIGNED/SIGNED)` → BIGINT |
| SHOW 过滤 | `SHOW VARIABLES/STATUS LIKE 'pattern'` |
| 新函数（25） | ELT / FIND_IN_SET / MID / FORMAT / POW / TO_BASE64 / FROM_BASE64 / ADDDATE / ADDTIME / TIME_TO_SEC / SEC_TO_TIME / MAKETIME / MAKEDATE / TO_DAYS / FROM_DAYS / TIME_FORMAT / WEEKDAY / YEARWEEK / MICROSECOND / UNIX_TIMESTAMP / PERIOD_ADD / PERIOD_DIFF / JSON_CONTAINS / LAST_DAY |
| ALTER TABLE | ADD/DROP COLUMN / MODIFY COLUMN / RENAME COLUMN / ADD/DROP INDEX / ALTER COLUMN SET-DROP DEFAULT / RENAME TO |
| information_schema | `tables` / `columns` 支持 WHERE 过滤与列投影，列名/值大小写对齐 MySQL |
| **MySQL EVENT** | CREATE/ALTER/DROP EVENT、ON SCHEDULE AT/EVERY、START/ENDS、ENABLE/DISABLE、SHOW EVENTS、information_schema.EVENTS、事件持久化与重启恢复 |
| **配置格式** | 9.0.0 精简分层（常用项在顶部、危险区在底部）；旧 key 全兼容（新 key 优先，旧 key 回落） |
| **日志分级** | `log.level`（日志文件）与 `log.console-level`（控制台）**互相独立**；DEBUG 级记录 SQL 耗时/行数/错误码与方言翻译对照 |

```
cd tools/compat-test
run.bat    # 默认 127.0.0.1:3306 root/root
```

详见 [tools/compat-test/README.md](tools/compat-test/README.md)。

## 一句话概览

- **是什么**：MySQL 协议代理，后端用 H2 存储。零 MySQL 代码，无 GPL 传染。
- **两种运行方式**：
  1. **独立运行**：`java -jar mirage.jar`（Java 11+）或 `java -jar mirage-java8.jar`（Java 8）
  2. **作为 Minecraft 插件**：NMS（内置 Leaf 优化）、Folia、Velocity 三个产物
- **交付 5 个 jar**：

  | jar | 平台 | 字节码 |
  |---|---|---|
  | `mirage.jar` | 前沿独立（H2 2.x） | major 55（Java 11+） |
  | `mirage-java8.jar` | 前沿独立（H2 1.4.200） | major 52（Java 8+） |
  | `mirage-nms.jar` | Bukkit / Spigot / Paper / Leaf（内置 Leaf 优化） | major 55 |
  | `mirage-folia.jar` | Folia（区域化多线程分支） | major 55 |
  | `mirage-velocity.jar` | Velocity 代理（1.0 ~ 4.x） | major 55 |

- **配置**：首次启动在数据目录自动生成带完整中文注释的 `mirage.properties`，详见 [CONFIG.md](CONFIG.md)
- **许可证**：Apache-2.0，详见 [LICENSE.md](LICENSE.md)

## 快速开始（前沿独立）

```powershell
cd frontier
build.bat    # 生成 out11 / out8
run.bat      # 检测 java -version，自动选 mirage.jar 或 mirage-java8.jar
```

或直接用现成的 jar：

```bash
java -jar mirage.jar          # Java 11+
java -jar mirage-java8.jar    # Java 8
```

## 快速开始（Minecraft 插件）

1. 选择对应平台的 jar（NMS / Folia / Velocity）
2. 放入服务端 `plugins/` 目录
3. 启动服务端，首次启动会在 `plugins/<插件名>/` 下自动生成配置文件
4. 客户端用 `root / root` 连接 `localhost:3306`（**对外暴露前务必改密码**）

详细步骤见 [STRUCTURE.md](STRUCTURE.md) 与各平台 README。
