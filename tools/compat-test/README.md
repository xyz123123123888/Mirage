# Mirage MySQL 兼容性测试工具

用真实 JDBC 客户端（mysql-connector-j）跑一组 MySQL 语句，记录 PASS/FAIL。
用于在每次改动后快速确认没有破坏已有能力。

## 用法

```
run.bat                          # 默认 127.0.0.1:3306 root/root
run.bat localhost 3306 root pwd  # 自定义
```

或直接：

```
java -cp "../../frontier/lib/mysql-connector-j-8.4.0.jar" CompatTest.java
```

## 前置条件

- Mirage frontier 已启动（独立模式或 MC 插件模式均可）
- 数据库 `h2test` 已存在（否则先 `CREATE DATABASE h2test`）

## 测试覆盖

| 类别 | 用例 |
|---|---|
| session | 连接仪式（`@@version` / `DATABASE()` / `VERSION()` / `USER()` / `NOW()` 等） |
| ddl | 建表 / 删表 |
| dml | 增删改查 / `ON DUPLICATE KEY UPDATE` / `REPLACE INTO` / `INSERT IGNORE` / `LIMIT offset,count` |
| txn | 事务 / `autocommit` |
| func | 字符串 / 日期 / 数学 / 加密函数 |
| show | 各种 SHOW 命令 / `information_schema` |
| uservar | `SET @v` / `SELECT @v` |
| cte | CTE / 递归 CTE |
| window | 窗口函数 |
| json | JSON 函数 |
| regex | 正则函数 |
| prepared | 服务端预处理 |

## 9.0.0 专项测试（V9DeepTest.java）

新增 71 条用例，覆盖 9.0.0 的新能力：

```
java -cp "../../frontier/lib/mysql-connector-j-8.4.0.jar" V9DeepTest.java
```

| 类别 | 用例 |
|---|---|
| version | 版本号为 9.0.0-mirage |
| uservar | `SET @a = 1` / `SET @s = 'x'` / `SET @a=1, @b=2` / `SET @c := @a + 10` / `SELECT @v AS alias` / 未定义变量返回 NULL |
| rowcount | `ROW_COUNT()` 反映上一条 DML 影响行数 |
| cast | `CAST(x AS UNSIGNED)` / `CAST(x AS SIGNED)` |
| showlike | `SHOW VARIABLES LIKE 'x'` / `SHOW STATUS LIKE 'x'` |
| func | ELT / FIND_IN_SET / FORMAT / POW / TO_BASE64 / FROM_BASE64 / SEC_TO_TIME / TIME_TO_SEC / MAKETIME / PERIOD_ADD / JSON_CONTAINS / ADDDATE / ADDTIME / MAKEDATE / TO_DAYS / FROM_DAYS / TIME_FORMAT / WEEKDAY / YEARWEEK / MICROSECOND / UNIX_TIMESTAMP |
| alter | ADD COLUMN / MODIFY COLUMN / RENAME COLUMN / DROP COLUMN / ADD INDEX / DROP INDEX / ALTER COLUMN SET DEFAULT / RENAME TO |
| infoschema | `information_schema.tables` / `.columns` 的 WHERE 过滤与列投影 |
| event | CREATE EVENT / 周期执行 / SHOW EVENTS / ALTER EVENT DISABLE（确认不再执行）/ ENABLE / DROP EVENT / `information_schema.events` |
| lastday | LAST_DAY（闰年 / 平年 / 大月 / 小月） |

### 日志分级与深度追踪（9.0.0）

Mirage 的日志分两个**互相独立**的级别：

| 配置项 | 作用范围 | 可选值 | 默认 |
|---|---|---|---|
| `log.level` | **日志文件**（`logs/mirage.log`）的详细程度 | `DEBUG` / `INFO` / `WARN` / `ERROR` | `INFO` |
| `log.console-level` | **控制台 / 宿主 logger** 的详细程度 | `DEBUG` / `INFO` | `INFO` |
| `log.queries` | 是否额外记录 SQL 原文（便于按语句检索） | `true` / `false` | `false` |

日志去向：

- `logs/mirage.log` —— 连接生命周期、认证、SQL 执行追踪（耗时/行数/错误码）、方言翻译前后对照
- `data/recovery/<日期> h2db.log` —— 数据库启动自检详情（系统表数、CHECKPOINT、逐表数据页扫描结果）

DEBUG 级追踪样例：

~~~text
[02:34:26.558] [101] SQL 14.799ms rows=1 cols=19 | SELECT @@session.auto_increment_increment ...
[02:34:26.685] [101] SQL 16.254ms affected=1 | INSERT INTO lp VALUES (1, 'a')
[02:34:26.801] [101] SQL 6.206ms ERROR code=1064 state=42000 msg=Mirage: Table "X" not found
[SqlRouter] 方言翻译:
  原文: SELECT DATE_ADD(NOW(), INTERVAL 1 DAY)
  译后: SELECT DATEADD('DAY', 1, NOW())
~~~

### Java 8 路径专项测试（V9Java8Test.java）

`mirage-java8.jar`（Java 8 + H2 1.4.200）的端到端验证，需用 **JRE 8** 运行：

```
# 1) 编译（字节码 52）
javac --release 8 -encoding UTF-8 -cp "../../frontier/lib/mysql-connector-j-8.4.0.jar" -d <outdir> V9Java8Test.java

# 2) 启动 Java 8 实例（端口 3308，库目录 data/h2db-j8）
java -jar mirage-java8.jar

# 3) 跑测试
"<JRE8>\bin\java.exe" -cp "<outdir>;../../frontier/lib/mysql-connector-j-8.4.0.jar" V9Java8Test
```

当前 **74/74 PASS，PROBE-FAIL 0**。

> **双路径能力对齐说明**：H2 2.x 与 1.4.200 的内置函数集不同（例如 `LAST_DAY` 仅 2.x 有）。
> Mirage 对这类函数采用**自带实现 + H2 ALIAS 注册**的方式，保证 `mirage.jar` 与 `mirage-java8.jar`
> 行为完全一致。已知自研对齐项：LAST_DAY。

## 输出示例

```
[PASS] [session] @@version
[PASS] [session] DATABASE()
[FAIL] [uservar] SET @v=1 -> SQLSyntaxErrorException: ...
...
=== 汇总 ===
PASS: 68, FAIL: 12

=== 按类别 ===
  session         PASS=13  FAIL=0
  ddl             PASS=3   FAIL=0
  ...
```

## 用途

作为`docs/CAPABILITY.md` 分析的**可执行基线**：
- 改动前先跑一遍，得到当前 PASS/FAIL
- 改完再跑一遍，对比
- 只增不减 = 安全

配合 `tools/New-PluginJar.ps1`（构建工具）一起使用。
