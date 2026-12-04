package mirage.core;

import java.sql.*;
import java.util.*;

/**
 * MySQL EVENT（事件调度器）实现。
 *
 * 支持：
 *  CREATE EVENT [IF NOT EXISTS] name ON SCHEDULE {AT ts | EVERY interval [STARTS ts] [ENDS ts]} DO body
 *  ALTER EVENT name [ON SCHEDULE ...] [ENABLE|DISABLE] [DO body]
 *  DROP EVENT [IF EXISTS] name
 *  SHOW EVENTS / INFORMATION_SCHEMA.EVENTS
 *
 * 调度：守护线程，每秒检查一次到期事件；执行体在独立会话（独立 schema）里跑。
 * 持久化：事件定义存 H2 内部表 MIRAGE_EVENTS，重启后自动恢复。
 */
public class EventScheduler {

    /** 单个事件的定义。 */
    public static class EventDef {
        public String name;
        public String definer = "root@localhost";
        public String timeZone = "SYSTEM";
        public String scheduleType = "EVERY";
        public String atTime;
        public String intervalText;
        public long intervalMillis;
        public String startsAt;
        public String endsAt;
        public String body;
        public boolean enabled = true;
        public long executed = 0;
        public String lastExecuted;
        public String nextExecute;
        public String status = "ENABLED";

        public EventDef copy() {
            EventDef d = new EventDef();
            d.name = name; d.definer = definer; d.timeZone = timeZone;
            d.scheduleType = scheduleType; d.atTime = atTime;
            d.intervalText = intervalText; d.intervalMillis = intervalMillis;
            d.startsAt = startsAt; d.endsAt = endsAt; d.body = body;
            d.enabled = enabled; d.executed = executed;
            d.lastExecuted = lastExecuted; d.nextExecute = nextExecute; d.status = status;
            return d;
        }
    }

    private static final Map<String, EventDef> EVENTS = new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile Thread worker;
    private static volatile boolean running = false;
    static final String STORE_TABLE = "MIRAGE_EVENTS";

    /**
     * 持久化用的独立连接。
     * 不能用 Db.conn：主连接可能已被关闭/替换（DbRecovery 会重建）。
     */
    private static Connection storeConn;

    /** 获取（必要时重建）持久化连接。 */
    private static synchronized Connection store() throws SQLException {
        if (storeConn != null) {
            try {
                if (!storeConn.isClosed()) { storeConn.setAutoCommit(true); return storeConn; }
            } catch (Exception ignore) {}
        }
        storeConn = DriverManager.getConnection(Db.URL, Db.USER, Db.PASSWORD);
        storeConn.setAutoCommit(true);
        return storeConn;
    }

    public static List<EventDef> list() {
        List<EventDef> l = new ArrayList<>(EVENTS.values());
        l.sort(Comparator.comparing(e -> e.name == null ? "" : e.name));
        return l;
    }

    public static EventDef get(String name) {
        if (name == null) return null;
        return EVENTS.get(name.toLowerCase());
    }

    public static void put(EventDef e) {
        if (e == null || e.name == null) return;
        EVENTS.put(e.name.toLowerCase(), e);
        persist(e);
    }

    public static boolean remove(String name) {
        if (name == null) return false;
        boolean r = EVENTS.remove(name.toLowerCase()) != null;
        if (r) unpersist(name);
        return r;
    }

    public static synchronized void start() {
        if (running) return;
        running = true;
        worker = new Thread(EventScheduler::loop, "Mirage-EventScheduler");
        worker.setDaemon(true);
        worker.start();
    }

    public static synchronized void stop() {
        running = false;
        if (worker != null) worker.interrupt();
        worker = null;
        // 关闭持久化连接：否则 H2 认为库仍被占用，
        // 导致后续 Db.shutdown() 的 CHECKPOINT 报 "exclusive mode" 而失败
        try {
            if (storeConn != null) {
                if (!storeConn.isClosed()) storeConn.close();
            }
        } catch (Exception e) {
            LogSink.warn("[EventScheduler] 关闭持久化连接失败: " + e.getMessage());
        }
        storeConn = null;
    }

    private static void loop() {
        while (running) {
            try {
                for (EventDef e : list()) {
                    if (!e.enabled) continue;
                    if (isDue(e)) fire(e);
                }
            } catch (Throwable t) {
                LogSink.warn("[EventScheduler] 调度循环异常: " + t);
            }
            try { Thread.sleep(1000L); } catch (InterruptedException ie) { break; }
        }
    }

    private static boolean isDue(EventDef e) {
        long now = System.currentTimeMillis();
        if (e.endsAt != null && !e.endsAt.isEmpty()) {
            Long end = parseTime(e.endsAt);
            if (end != null && now > end) { e.status = "COMPLETED"; e.enabled = false; persist(e); return false; }
        }
        if ("AT".equals(e.scheduleType)) {
            Long at = parseTime(e.atTime);
            if (at == null) return false;
            if (now >= at) { e.status = "COMPLETED"; e.enabled = false; return true; }
            return false;
        }
        if (e.startsAt != null && !e.startsAt.isEmpty()) {
            Long st = parseTime(e.startsAt);
            if (st != null && now < st) return false;
        }
        if (e.nextExecute == null || e.nextExecute.isEmpty()) {
            e.nextExecute = fmt(now + Math.max(1000L, e.intervalMillis));
            persist(e);
            return false;
        }
        Long nx = parseTime(e.nextExecute);
        if (nx != null && now >= nx) {
            e.nextExecute = fmt(now + Math.max(1000L, e.intervalMillis));
            return true;
        }
        return false;
    }

    private static void fire(EventDef e) {
        e.executed++;
        e.lastExecuted = fmt(System.currentTimeMillis());
        persist(e);
        LogSink.debug("[Event] 开始执行 " + e.name + "（第 " + e.executed + " 次）SQL=" + e.body);
        int id = -FakeMysql.connCounter.incrementAndGet();
        Session s = Session.get(id);
        Session.bind(s);
        try {
            QueryResult qr = SqlRouter.route(e.body, s);
            if (qr != null && qr.isError) {
                LogSink.warn("[Event] " + e.name + " 执行失败: " + qr.errorMsg);
            } else {
                LogSink.debug("[Event] " + e.name + " 执行完成");
            }
        } catch (Throwable t) {
            LogSink.warn("[Event] " + e.name + " 执行异常: " + t);
        } finally {
            Session.unbind();
            Session.remove(id);
        }
    }
    // ===== 持久化 =====

    static void ensureStore() {
        try (Connection c = store(); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS " + STORE_TABLE + " ("
                + "NAME VARCHAR(128) PRIMARY KEY, DEFINER VARCHAR(128), SCHEDULE_TYPE VARCHAR(16), "
                + "AT_TIME VARCHAR(32), INTERVAL_TEXT VARCHAR(64), INTERVAL_MS BIGINT, "
                + "STARTS_AT VARCHAR(32), ENDS_AT VARCHAR(32), BODY CLOB, ENABLED BOOLEAN, "
                + "EXECUTED BIGINT, LAST_EXECUTED VARCHAR(32), NEXT_EXECUTE VARCHAR(32), STATUS VARCHAR(16))");
        } catch (Exception e) {
            LogSink.warn("[EventScheduler] 建内部表失败: " + e.getMessage());
        }
    }

    public static void loadAll() {
        ensureStore();
        try (Connection c = store(); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT NAME,DEFINER,SCHEDULE_TYPE,AT_TIME,INTERVAL_TEXT,INTERVAL_MS,"
                 + "STARTS_AT,ENDS_AT,BODY,ENABLED,EXECUTED,LAST_EXECUTED,NEXT_EXECUTE,STATUS FROM " + STORE_TABLE)) {
            while (rs.next()) {
                EventDef e = new EventDef();
                e.name = rs.getString(1);
                e.definer = rs.getString(2);
                e.scheduleType = rs.getString(3);
                e.atTime = rs.getString(4);
                e.intervalText = rs.getString(5);
                e.intervalMillis = rs.getLong(6);
                e.startsAt = rs.getString(7);
                e.endsAt = rs.getString(8);
                e.body = rs.getString(9);
                e.enabled = rs.getBoolean(10);
                e.executed = rs.getLong(11);
                e.lastExecuted = rs.getString(12);
                e.nextExecute = rs.getString(13);
                e.status = rs.getString(14);
                if (e.name != null) EVENTS.put(e.name.toLowerCase(), e);
            }
        } catch (Exception e) {
            LogSink.warn("[EventScheduler] 恢复事件失败: " + e.getMessage());
        }
    }

    static void persist(EventDef e) {
        if (e == null || e.name == null) return;
        try (Connection c = store(); PreparedStatement ps = c.prepareStatement(
                "MERGE INTO " + STORE_TABLE + " KEY(NAME) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)")) {
            ps.setString(1, e.name);
            ps.setString(2, e.definer);
            ps.setString(3, e.scheduleType);
            ps.setString(4, e.atTime);
            ps.setString(5, e.intervalText);
            ps.setLong(6, e.intervalMillis);
            ps.setString(7, e.startsAt);
            ps.setString(8, e.endsAt);
            ps.setString(9, e.body);
            ps.setBoolean(10, e.enabled);
            ps.setLong(11, e.executed);
            ps.setString(12, e.lastExecuted);
            ps.setString(13, e.nextExecute);
            ps.setString(14, e.status);
            ps.executeUpdate();
        } catch (Exception ex) {
            LogSink.warn("[EventScheduler] 持久化失败: " + ex.getMessage());
        }
    }

    static void unpersist(String name) {
        try (Connection c = store(); PreparedStatement ps = c.prepareStatement(
                "DELETE FROM " + STORE_TABLE + " WHERE NAME=?")) {
            ps.setString(1, name);
            ps.executeUpdate();
        } catch (Exception ex) {
            LogSink.warn("[EventScheduler] 删除持久化失败: " + ex.getMessage());
        }
    }

    // ===== 工具 =====

    static Long parseTime(String t) {
        if (t == null) return null;
        String s = t.trim();
        if (s.isEmpty()) return null;
        String[] fmts = {"yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy-MM-dd"};
        for (String f : fmts) {
            try {
                java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat(f);
                sdf.setLenient(false);
                return sdf.parse(s).getTime();
            } catch (Exception ignore) {}
        }
        try { return Long.parseLong(s); } catch (Exception ignore) { return null; }
    }

    static String fmt(long ms) {
        return new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new java.util.Date(ms));
    }

    public static long parseInterval(String text) {
        if (text == null) return 0;
        String t = text.trim().toUpperCase();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(\\d+)\\s*([A-Z]+)$").matcher(t);
        if (!m.matches()) return 0;
        long n = Long.parseLong(m.group(1));
        String u = m.group(2);
        if (u.startsWith("MICROSECOND")) return n / 1000L;
        if (u.startsWith("SECOND")) return n * 1000L;
        if (u.startsWith("MINUTE")) return n * 60L * 1000L;
        if (u.startsWith("HOUR")) return n * 60L * 60L * 1000L;
        if (u.startsWith("DAY")) return n * 24L * 60L * 60L * 1000L;
        if (u.startsWith("WEEK")) return n * 7L * 24L * 60L * 60L * 1000L;
        if (u.startsWith("MONTH")) return n * 30L * 24L * 60L * 60L * 1000L;
        if (u.startsWith("YEAR")) return n * 365L * 24L * 60L * 60L * 1000L;
        return 0;
    }
}