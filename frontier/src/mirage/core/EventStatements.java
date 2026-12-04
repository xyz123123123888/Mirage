package mirage.core;

import java.util.*;

/**
 * MySQL EVENT 语句处理：CREATE / ALTER / DROP EVENT + SHOW EVENTS。
 *
 * 语法（对齐 MySQL 8）：
 *  CREATE EVENT [IF NOT EXISTS] name ON SCHEDULE {AT ts | EVERY interval [STARTS ts] [ENDS ts]} DO body
 *  ALTER EVENT [IF EXISTS] name [ON SCHEDULE ...] [ENABLE|DISABLE] [DO body]
 *  DROP EVENT [IF EXISTS] name
 */
public class EventStatements {

    /** 处理 CREATE EVENT。返回 null 表示不是本语句。 */
    static QueryResult createEvent(String sql, Session session) {
        if (!startsWithKeyword(sql, "create event")) return null;
        String rest = sql.substring("create event".length()).trim();
        boolean ifNotExists = false;
        if (startsWithKeyword(rest, "if not exists")) {
            ifNotExists = true;
            rest = rest.substring("if not exists".length()).trim();
        }
        // 事件名：标识符（可反引号）
        int nameEnd = identEnd(rest, 0);
        if (nameEnd <= 0) return QueryResult.error(1064, "42000", "Mirage: 事件名缺失");
        String name = unquote(rest.substring(0, nameEnd));
        String tail = rest.substring(nameEnd).trim();

        EventScheduler.EventDef e = EventScheduler.get(name);
        if (e != null) {
            if (ifNotExists) return new QueryResult();   // 已存在且指定 IF NOT EXISTS -> 警告但不报错
            return QueryResult.error(1359, "HY000", "Event '" + name + "' already exists");
        }

        EventScheduler.EventDef def = new EventScheduler.EventDef();
        def.name = name;
        def.definer = (session != null ? session.user : "root") + "@localhost";
        if (!parseSchedule(tail, def)) {
            return QueryResult.error(1064, "42000", "Mirage: 事件调度定义无效");
        }
        // 执行体 = DO 之后的 SQL（parseSchedule 已定位到 DO 之前）
        def.body = extractDoBody(tail);
        if (def.body == null || def.body.isEmpty()) {
            return QueryResult.error(1064, "42000", "Mirage: 事件缺少 DO 执行体");
        }
        EventScheduler.put(def);
        LogSink.info("[Event] 已创建事件 " + name + "（" + def.scheduleType
            + (def.intervalText == null ? "" : " " + def.intervalText) + "）");
        return new QueryResult();
    }

    /** 处理 ALTER EVENT。 */
    static QueryResult alterEvent(String sql) {
        if (!startsWithKeyword(sql, "alter event")) return null;
        String rest = sql.substring("alter event".length()).trim();
        if (startsWithKeyword(rest, "if exists")) rest = rest.substring("if exists".length()).trim();
        int nameEnd = identEnd(rest, 0);
        if (nameEnd <= 0) return QueryResult.error(1064, "42000", "Mirage: 事件名缺失");
        String name = unquote(rest.substring(0, nameEnd));
        String tail = rest.substring(nameEnd).trim();

        EventScheduler.EventDef e = EventScheduler.get(name);
        if (e == null) return QueryResult.error(1359, "HY000", "Event '" + name + "' does not exist");

        if (tail.isEmpty()) return new QueryResult();

        // DO body
        if (startsWithKeyword(tail, "do")) {
            e.body = tail.substring(2).trim();
            EventScheduler.put(e);
            return new QueryResult();
        }
        // ENABLE / DISABLE
        if (startsWithKeyword(tail, "enable")) {
            e.enabled = true;
            e.status = "ENABLED";
            e.nextExecute = null;
            EventScheduler.put(e);
            LogSink.info("[Event] 已启用事件 " + name);
            return new QueryResult();
        }
        if (startsWithKeyword(tail, "disable")) {
            e.enabled = false;
            e.status = "DISABLED";
            EventScheduler.put(e);
            LogSink.info("[Event] 已禁用事件 " + name);
            return new QueryResult();
        }
        // ON SCHEDULE ...
        if (startsWithKeyword(tail, "on schedule")) {
            EventScheduler.EventDef n = e.copy();
            n.body = e.body;
            if (!parseSchedule(tail.substring("on schedule".length()).trim(), n)) {
                return QueryResult.error(1064, "42000", "Mirage: 事件调度定义无效");
            }
            EventScheduler.put(n);
            return new QueryResult();
        }
        return QueryResult.error(1064, "42000", "Mirage: ALTER EVENT 语法不支持");
    }

    /** 处理 DROP EVENT。 */
    static QueryResult dropEvent(String sql) {
        if (!startsWithKeyword(sql, "drop event")) return null;
        String rest = sql.substring("drop event".length()).trim();
        boolean ifExists = false;
        if (startsWithKeyword(rest, "if exists")) {
            ifExists = true;
            rest = rest.substring("if exists".length()).trim();
        }
        int nameEnd = identEnd(rest, 0);
        if (nameEnd <= 0) return QueryResult.error(1064, "42000", "Mirage: 事件名缺失");
        String name = unquote(rest.substring(0, nameEnd));
        boolean r = EventScheduler.remove(name);
        if (!r && !ifExists) return QueryResult.error(1359, "HY000", "Event '" + name + "' does not exist");
        if (r) LogSink.info("[Event] 已删除事件 " + name);
        return new QueryResult();
    }

    /**
     * information_schema.EVENTS 查询：支持 COUNT(*) 聚合与普通列表。
     * 低 = 大小写不敏感后的 SQL
     */
    static QueryResult infoEvents(String sql, Session session) {
        String low = sql == null ? "" : sql.toLowerCase();
        if (low.matches("(?s).*select\\s+count\\s*\\(.*\\).*")) {
            int n = EventScheduler.list().size();
            QueryResult qr = new QueryResult();
            qr.isResultset = true;
            qr.colNames.add("COUNT(*)"); qr.colTypes.add(253);
            qr.rows.add(new ArrayList<>(Collections.singletonList(String.valueOf(n))));
            return qr;
        }
        return showEvents(session);
    }

    /** SHOW EVENTS 结果集（MySQL 列结构）。 */
    static QueryResult showEvents(Session session) {
        QueryResult qr = new QueryResult();
        qr.isResultset = true;
        String[] cols = {"Db","Name","Definer","Time zone","Type","Execute at","Interval value","Interval field",
            "Starts","Ends","Status","Originator","Character set","Collation","Database Collation"};
        for (String c : cols) { qr.colNames.add(c); qr.colTypes.add(253); }
        for (EventScheduler.EventDef e : EventScheduler.list()) {
            List<String> row = new ArrayList<>();
            row.add(session != null ? session.currentDb : "h2test");
            row.add(e.name);
            row.add(e.definer);
            row.add(e.timeZone);
            row.add("AT".equals(e.scheduleType) ? "ONE TIME" : "RECURRING");
            row.add(e.atTime);
            row.add(e.intervalText == null ? null : e.intervalText.replaceAll("(?i)^[0-9]+\\s*", ""));
            row.add(e.intervalText == null ? null : e.intervalText.replaceAll("(?i)[0-9]+\\s*", ""));
            row.add(e.startsAt);
            row.add(e.endsAt);
            row.add(e.status);
            row.add(e.executed + "");
            row.add("utf8mb4");
            row.add("utf8mb4_0900_ai_ci");
            row.add("utf8mb4_0900_ai_ci");
            qr.rows.add(row);
        }
        return qr;
    }

    /**
     * 解析 ON SCHEDULE 子句。
     * tail 形如 "AT '2024-01-02 03:04:05' DO ..." 或 "EVERY 1 HOUR STARTS ... ENDS ... DO ..."
     */
    private static boolean parseSchedule(String tail, EventScheduler.EventDef def) {
        if (tail == null) return false;
        String s = tail.trim();
        // 剥掉 ON SCHEDULE 前缀（CREATE EVENT ... ON SCHEDULE EVERY ...）
        if (startsWithKeyword(s, "ON SCHEDULE")) s = s.substring("ON SCHEDULE".length()).trim();
        if (s.toUpperCase().startsWith("AT")) {
            s = s.substring(2).trim();
            String ts = readQuotedOrToken(s);
            if (ts == null) return false;
            def.scheduleType = "AT";
            def.atTime = normalizeTime(ts);
            def.intervalMillis = 0;
            return true;
        }
        if (!s.toUpperCase().startsWith("EVERY")) return false;
        s = s.substring(5).trim();
        // 间隔：数字 + 单位
        int sp = 0;
        while (sp < s.length() && !Character.isWhitespace(s.charAt(sp))) sp++;
        String num = s.substring(0, sp);
        String rest = s.substring(sp).trim();
        int sp2 = 0;
        while (sp2 < rest.length() && !Character.isWhitespace(rest.charAt(sp2))) sp2++;
        String unit = rest.substring(0, sp2);
        if (num.isEmpty() || unit.isEmpty()) return false;
        def.scheduleType = "EVERY";
        def.intervalText = num + " " + unit;
        def.intervalMillis = EventScheduler.parseInterval(def.intervalText);
        if (def.intervalMillis <= 0) return false;
        rest = rest.substring(sp2).trim();
        // STARTS / ENDS
        while (true) {
            String up = rest.toUpperCase();
            if (up.startsWith("STARTS")) {
                rest = rest.substring(6).trim();
                String ts = readQuotedOrToken(rest);
                if (ts == null) return false;
                def.startsAt = normalizeTime(ts);
                rest = rest.substring(ts.length() + (rest.startsWith("'") ? 2 : 0)).trim();
                continue;
            }
            if (up.startsWith("ENDS")) {
                rest = rest.substring(4).trim();
                String ts = readQuotedOrToken(rest);
                if (ts == null) return false;
                def.endsAt = normalizeTime(ts);
                rest = rest.substring(ts.length() + (rest.startsWith("'") ? 2 : 0)).trim();
                continue;
            }
            break;
        }
        return true;
    }

    /**
     * 提取 DO 之后的执行体。
     * tail 形如 "ON SCHEDULE EVERY 2 SECOND DO INSERT INTO t VALUES (1, 'x')"。
     */
    private static String extractDoBody(String tail) {
        if (tail == null) return null;
        String s = tail.trim();
        // 找 DO 关键字（词边界）
        int i = 0;
        while (i < s.length()) {
            if (s.regionMatches(true, i, "DO", 0, 2)) {
                boolean prevOk = (i == 0) || !(Character.isLetterOrDigit(s.charAt(i - 1)) || s.charAt(i - 1) == '_');
                int after = i + 2;
                boolean nextOk = (after >= s.length()) || !(Character.isLetterOrDigit(s.charAt(after)) || s.charAt(after) == '_');
                if (prevOk && nextOk) {
                    String body = s.substring(after).trim();
                    if (body.endsWith(";")) body = body.substring(0, body.length() - 1).trim();
                    return body;
                }
            }
            i++;
        }
        return null;
    }

    /** 读取引号包裹的时间串，或读到空白为止的裸 token。 */
    private static String readQuotedOrToken(String s) {
        if (s == null || s.isEmpty()) return null;
        if (s.charAt(0) == '\'') {
            int i = 1;
            while (i < s.length() && s.charAt(i) != '\'') i++;
            return s.substring(1, i);
        }
        int j = 0;
        while (j < s.length() && !Character.isWhitespace(s.charAt(j))) j++;
        return j == 0 ? null : s.substring(0, j);
    }

    /** 归一化时间串：MySQL 用 'YYYY-MM-DD HH:MM:SS'。 */
    private static String normalizeTime(String ts) {
        String t = ts.trim().replace('T', ' ');
        if (t.length() == 10) t = t + " 00:00:00";
        if (t.length() == 16) t = t + ":00";
        return t;
    }

    /** 标识符结束位置（支持反引号/双引号/裸标识符）。 */
    private static int identEnd(String s, int from) {
        int i = from;
        if (i >= s.length()) return -1;
        char q = s.charAt(i);
        if (q == (char)96 || q == (char)34) {
            int j = i + 1;
            while (j < s.length() && s.charAt(j) != q) j++;
            return (j < s.length()) ? j + 1 : -1;
        }
        int k = i;
        while (k < s.length()) {
            char d = s.charAt(k);
            if (Character.isLetterOrDigit(d) || d == '_' || d == '$') { k++; continue; }
            break;
        }
        return k;
    }

    /** 去掉标识符的引号。 */
    private static String unquote(String s) {
        if (s == null) return null;
        String t = s.trim();
        if (t.length() >= 2) {
            char f = t.charAt(0), l = t.charAt(t.length() - 1);
            if ((f == (char)96 || f == (char)34) && f == l) return t.substring(1, t.length() - 1);
        }
        return t;
    }

    /** 判断是否以关键字开头（忽略大小写、要求词边界）。 */
    private static boolean startsWithKeyword(String s, String kw) {
        if (s == null) return false;
        String t = s.trim();
        if (t.length() < kw.length()) return false;
        if (!t.regionMatches(true, 0, kw, 0, kw.length())) return false;
        if (t.length() == kw.length()) return true;
        char c = t.charAt(kw.length());
        return !Character.isLetterOrDigit(c) && c != '_';
    }
}