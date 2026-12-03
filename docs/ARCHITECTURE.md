# Mirage 架构总览

## 一句话

**Mirage** 是一个 MySQL 兼容代理，后端由 H2 支撑。客户端以为连的是 MySQL，实际是 H2——海市蜃楼。

## 两个独立项目

```
Mirage
├── frontier   前沿独立项目（可独立运行，H2 后端 MySQL 代理）
└── mc         Minecraft 分支（代理 + 服务端）
```

两者**独立演进**。frontier 是"实验室/前沿"，验证协议与存储层；mc 是面向 MC 生态的分发形态。

---

## 一、frontier（前沿独立项目）

**定位**：H2 后端的 MySQL 协议代理，零 MySQL 代码，无 GPL 传染。

**交付**：两个 fat jar（可独立运行）——`mirage.jar`（Java 11+ / H2 2.x）、`mirage-java8.jar`（Java 8 / H2 1.4.200）

**核心能力**：
- MySQL 8.x 协议兼容（握手 / caching_sha2 认证 / 结果集 / 多语句）
- 真实密码校验（RSA full path）
- 多库管理、事务、DDL/DML、MySQL 函数方言翻译
- 数据保护（崩溃恢复 / 完整性校验 / 坏表警告）
- 多 Java 版本（8/17/25 自动降级）

**9.0.0 新增**：
- **MySQL EVENT 事件调度器**（CREATE/ALTER/DROP、AT/EVERY、ENABLE/DISABLE、持久化与重启恢复）
- **用户变量**（`SET @a` / `:=` / 逗号多赋值 / 别名）
- `ROW_COUNT()`、`CAST(x AS UNSIGNED/SIGNED)`、`SHOW VARIABLES/STATUS LIKE`
- **25 个新函数**（ELT / FIND_IN_SET / MID / FORMAT / POW / BASE64 / 日期时间 / JSON_CONTAINS / LAST_DAY ...）
- **ALTER TABLE 补全**（MODIFY / RENAME COLUMN / DROP COLUMN / ADD-DROP INDEX / SET-DROP DEFAULT / RENAME TO）
- **information_schema 重写**（WHERE 过滤 + 列投影 + 大小写对齐 MySQL）
- **精简配置格式**（旧 key 全兼容）+ **日志双级别分离**（文件 / 控制台）+ DEBUG 级深度追踪

**双 jar 能力对齐**：H2 2.x 与 1.4.200 内置函数集不同（如 `LAST_DAY` 仅 2.x 有），
Mirage 对此类函数采用**自带实现 + H2 ALIAS 注册**，保证 `mirage.jar` 与 `mirage-java8.jar` 行为一致。

详见 [../frontier/README.md](../frontier/README.md)。

---

## 二、mc（Minecraft 分支）

**定位**：把 Mirage 作为 MySQL 代理嵌入 MC 生态，让插件/模组以为连的是 MySQL。

### 子分支

| 分支 | 说明 | jar |
|---|---|---|
| **velocity** | 仅 Velocity 端 | `mirage-velocity.jar` |
| **server/nms** | 多版本兼容，**兼容所有同源服务端**（Bukkit/Spigot/Paper/Leaf 等）；内置 Leaf 优化，单 jar | `mirage-nms.jar` |
| **server/folia** | 区域化多线程分支，API 与线程约束远严于 Leaf，**独立项目** | `mirage-folia.jar` |
| **server/fabric** | 仅 1.21.11+，标记**不稳定** | `mirage-fabric-Exptl-<MC版本>.jar` |

### 版本策略

- **NMS**：**一套兼容多个同源服务端**（Bukkit / Spigot / Paper / Leaf 等，都是水龙头改来的）。`plugin.yml` 声明 `folia-supported: true`（Mirage 不碰 MC API，确实满足），在 Folia 上能加载运行；但**内置 Folia 兼容层不再投入维护**——Folia 线程模型与 Paper 差异大，每次更新都需同步改 NMS 兼容层，成本高；已由独立项目 `mc/server/folia/` 专门跟进。NMS 在检测到 Folia 时会打警告，引导用户改用 `mirage-folia.jar`
- **叶子端（Leaf）**：Paper 优化端，**已内置在 mirage-nms.jar 中**，无需单独 jar
- **Folia**：区域化多线程分支，元数据需 `folia-supported: true`；Mirage 不使用任何 Bukkit 调度器，天然兼容
- **Fabric**：仅从 1.21.11 起，逐步推进；**永远标记不稳定**
- **Velocity**：仅开发 Velocity 端
- **字节码统一 Java 11**（H2 2.5.252 的下限），Java 11 ~ 26 的 JVM 均可加载

### 启动策略（参考 Geyser）

1. **优先以最高 API 顺序启动** Mirage
2. **故意阻塞启动速度**——防止绑定 Mirage 的插件/模组（如反作弊）先加载，导致"无 MySQL 连接"而崩溃
3. MC 环境**不做单独版本兼容**（除 Fabric）——用最简单方法跑 1.8+
4. 可用 API 少 → **自研 API 防崩溃**

### 为什么"自研 API"

MC 插件/mod 能用的 API 有限且版本差异大。为保证跨版本稳定，Mirage 不依赖脆弱的外部 API，而是自研轻量 API 层，避免崩溃。

---

## jar 命名规则

```
<项目名>-<平台>.jar
```

| 场景 | jar 名 |
|---|---|
| 前沿独立 | `mirage.jar` |
| NMS 多版本 | `mirage-nms.jar` |
| Folia | `mirage-folia.jar` |
| Velocity 代理 | `mirage-velocity.jar` |
| Fabric（实验） | `mirage-fabric-Exptl-<MC版本>.jar` |
