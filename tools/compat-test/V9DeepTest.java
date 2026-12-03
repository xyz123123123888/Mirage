import java.sql.*;
import java.util.*;

/**
 * Mirage 9.0.0 deep test suite.
 *
 * Covers the capabilities added in 9.0.0:
 *   - session user variables (@name)
 *   - ROW_COUNT()
 *   - CAST(x AS UNSIGNED/SIGNED)
 *   - SHOW VARIABLES/STATUS LIKE
 *   - 24 new MySQL functions
 *   - ALTER TABLE sub-clause completion
 *   - information_schema query fixes (WHERE + projection)
 *   - MySQL EVENT scheduler (create / run / disable / enable / drop)
 */
public class V9DeepTest {
    static int pass = 0, fail = 0;
    static Statement s;

    public static void main(String[] a) throws Exception {
        String url = "jdbc:mysql://127.0.0.1:3307/h2test?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC";
        try (Connection c = DriverManager.getConnection(url, "root", "root")) {
            s = c.createStatement();

            section("version");
            chk("SELECT VERSION()", "9.0.0-mirage");

            section("user variables");
            ok("SET @v = 5");
            chk("SELECT @v", "5");
            ok("SET @s = 'hello'");
            chk("SELECT @s", "hello");
            ok("SET @a = 1, @b = 2");
            chk("SELECT @a", "1");
            chk("SELECT @b", "2");
            ok("SET @c := @a + 10");
            chk("SELECT @c", "11");
            chk("SELECT @unknown", null);

            section("ROW_COUNT / CAST");
            ok("DROP TABLE IF EXISTS v9t");
            ok("CREATE TABLE v9t (id INT PRIMARY KEY, v VARCHAR(20))");
            ok("INSERT INTO v9t VALUES (1, 'a')");
            chk("SELECT ROW_COUNT()", "1");
            ok("UPDATE v9t SET v = 'x'");
            chk("SELECT ROW_COUNT()", "1");
            chk("SELECT CAST('123' AS UNSIGNED)", "123");
            chk("SELECT CAST('456' AS SIGNED)", "456");

            section("SHOW ... LIKE");
            chk("SHOW VARIABLES LIKE 'sql_mode'", "sql_mode");

            section("new functions");
            chk("SELECT ELT(2, 'a', 'b', 'c')", "b");
            chk("SELECT FIND_IN_SET('b', 'a,b,c')", "2");
            chk("SELECT FORMAT(1234.5, 2)", "1,234.50");
            chk("SELECT POW(2, 3)", "8.0");
            chk("SELECT TO_BASE64('a')", "YQ==");
            chk("SELECT FROM_BASE64('YQ==')", "a");
            chk("SELECT SEC_TO_TIME(3600)", "01:00:00");
            chk("SELECT TIME_TO_SEC('01:00:00')", "3600");
            chk("SELECT MAKETIME(1,2,3)", "01:02:03");
            chk("SELECT PERIOD_ADD('202401', 1)", "202402");
            chk("SELECT JSON_CONTAINS('{\"a\":1}', '1', '$.a')", "1");
            ok("SELECT ADDDATE(NOW(), INTERVAL 1 DAY)");
            ok("SELECT ADDTIME(NOW(), '01:00:00')");
            ok("SELECT MAKEDATE(2024, 1)");
            ok("SELECT TO_DAYS(NOW())");
            ok("SELECT FROM_DAYS(719162)");
            ok("SELECT TIME_FORMAT('12:30:00', '%H')");
            ok("SELECT WEEKDAY(NOW())");
            ok("SELECT YEARWEEK(NOW())");
            ok("SELECT MICROSECOND(NOW())");
            ok("SELECT UNIX_TIMESTAMP()");
            // LAST_DAY：H2 2.x 内置、1.4.200 自研实现，两条路径均须可用
            chk("SELECT LAST_DAY('2024-02-10')", "2024-02-29");
            chk("SELECT LAST_DAY('2024-12-01')", "2024-12-31");
            chk("SELECT LAST_DAY('2023-02-10')", "2023-02-28");

            section("ALTER TABLE");
            ok("DROP TABLE IF EXISTS a9t");
            ok("CREATE TABLE a9t (id INT, name VARCHAR(20), age INT)");
            ok("ALTER TABLE a9t ADD COLUMN extra VARCHAR(10)");
            chkCols("SELECT COLUMN_NAME FROM information_schema.columns WHERE TABLE_NAME = 'a9t'", "id,name,age,extra");
            ok("ALTER TABLE a9t MODIFY COLUMN age BIGINT");
            ok("ALTER TABLE a9t RENAME COLUMN name TO nickname");
            chkCols("SELECT COLUMN_NAME FROM information_schema.columns WHERE TABLE_NAME = 'a9t'", "id,nickname,age,extra");
            ok("ALTER TABLE a9t DROP COLUMN extra");
            chkCols("SELECT COLUMN_NAME FROM information_schema.columns WHERE TABLE_NAME = 'a9t'", "id,nickname,age");
            ok("ALTER TABLE a9t ADD INDEX idx_age (age)");
            ok("ALTER TABLE a9t ALTER COLUMN nickname SET DEFAULT 'x'");
            ok("ALTER TABLE a9t DROP INDEX idx_age");
            ok("ALTER TABLE a9t RENAME TO a9t2");
            ok("DROP TABLE a9t2");

            section("information_schema");
            chkCols("SELECT TABLE_NAME FROM information_schema.tables WHERE TABLE_SCHEMA = 'h2test' AND TABLE_NAME = 'v9t'", "v9t");
            chk("SELECT COUNT(*) FROM information_schema.columns WHERE TABLE_NAME = 'v9t'", "2");
            chkCols("SELECT COLUMN_NAME FROM information_schema.columns WHERE TABLE_NAME = 'v9t'", "id,v");

            section("MySQL EVENT");
            ok("DROP EVENT IF EXISTS ev_test");
            ok("DROP TABLE IF EXISTS ev_log");
            ok("CREATE TABLE ev_log (ts BIGINT, msg VARCHAR(50))");
            ok("CREATE EVENT ev_test ON SCHEDULE EVERY 2 SECOND DO INSERT INTO ev_log VALUES (1, 'tick')");
            chkCol("SHOW EVENTS", 2, "ev_test");
            System.out.println("[INFO] waiting for event execution (max 12s)...");
            Thread.sleep(12000);
            // 事件按周期执行，具体次数取决于调度相位（1 秒精度），断言"至少执行了 3 次"而非精确计数
            chkAtLeast("SELECT COUNT(*) FROM ev_log", 3);
            show("SELECT COUNT(*) AS n FROM ev_log");
            ok("ALTER EVENT ev_test DISABLE");
            System.out.println("[INFO] disabled; waiting 6s to confirm no more executions");
            int before = count("ev_log");
            Thread.sleep(6000);
            int after = count("ev_log");
            if (after == before) { System.out.println("[PASS] DISABLE effective (rows unchanged: " + before + ")"); pass++; }
            else { System.out.println("[FAIL] DISABLE not effective " + before + " -> " + after); fail++; }
            ok("ALTER EVENT ev_test ENABLE");
            ok("DROP EVENT ev_test");
            chk("SELECT COUNT(*) FROM information_schema.events", "0");
            ok("DROP TABLE ev_log");
            ok("DROP TABLE v9t");
        }
        System.out.println();
        System.out.println("=== SUMMARY ===");
        System.out.println("PASS: " + pass + ", FAIL: " + fail);
        if (fail > 0) System.exit(1);
    }

    static int count(String tbl) {
        try {
            s.execute("SELECT COUNT(*) FROM " + tbl);
            try (ResultSet rs = s.getResultSet()) { return rs.next() ? rs.getInt(1) : -1; }
        } catch (Exception e) { return -1; }
    }

    static void section(String t) { System.out.println(); System.out.println("--- " + t + " ---"); }

    static void ok(String sql) {
        try { s.execute(sql); System.out.println("[PASS] " + cut(sql)); pass++; }
        catch (Exception e) { System.out.println("[FAIL] " + cut(sql) + "  ==> " + msg(e)); fail++; }
    }

    static void chk(String sql, String expect) {
        try {
            boolean hasRs = s.execute(sql);
            if (!hasRs) { System.out.println("[FAIL] " + cut(sql) + "  ==> no result set"); fail++; return; }
            try (ResultSet rs = s.getResultSet()) {
                String got = rs.next() ? rs.getString(1) : null;
                if (expect == null ? got == null : expect.equals(got)) {
                    System.out.println("[PASS] " + cut(sql) + "  -> " + got); pass++;
                } else {
                    System.out.println("[FAIL] " + cut(sql) + "  expected=" + expect + " actual=" + got); fail++;
                }
            }
        } catch (Exception e) { System.out.println("[FAIL] " + cut(sql) + "  ==> " + msg(e)); fail++; }
    }

    /** 断言返回值 >= min（用于按周期执行的事件计数等场景）。 */
    static void chkAtLeast(String sql, int min) {
        try {
            boolean hasRs = s.execute(sql);
            if (!hasRs) { System.out.println("[FAIL] " + cut(sql) + "  ==> no result set"); fail++; return; }
            try (ResultSet rs = s.getResultSet()) {
                String got = rs.next() ? rs.getString(1) : null;
                int v = got == null ? 0 : Integer.parseInt(got);
                if (v >= min) {
                    System.out.println("[PASS] " + cut(sql) + "  -> " + got + " (>= " + min + ")");
                    pass++;
                } else {
                    System.out.println("[FAIL] " + cut(sql) + "  expected >= " + min + " actual=" + got);
                    fail++;
                }
            }
        } catch (Exception e) { System.out.println("[FAIL] " + cut(sql) + "  ==> " + msg(e)); fail++; }
    }

    static void chkCol(String sql, int colIdx, String expect) {
        try {
            boolean hasRs = s.execute(sql);
            if (!hasRs) { System.out.println("[FAIL] " + cut(sql) + "  ==> no result set"); fail++; return; }
            try (ResultSet rs = s.getResultSet()) {
                String got = rs.next() ? rs.getString(colIdx) : null;
                if (expect.equals(got)) { System.out.println("[PASS] " + cut(sql) + "  col" + colIdx + " -> " + got); pass++; }
                else { System.out.println("[FAIL] " + cut(sql) + "  expected=" + expect + " actual=" + got); fail++; }
            }
        } catch (Exception e) { System.out.println("[FAIL] " + cut(sql) + "  ==> " + msg(e)); fail++; }
    }

    static void chkCols(String sql, String expectCsv) {
        try {
            boolean hasRs = s.execute(sql);
            if (!hasRs) { System.out.println("[FAIL] " + cut(sql) + "  ==> no result set"); fail++; return; }
            try (ResultSet rs = s.getResultSet()) {
                List<String> vals = new ArrayList<>();
                while (rs.next()) vals.add(rs.getString(1));
                String got = String.join(",", vals);
                if (expectCsv.equals(got)) { System.out.println("[PASS] " + cut(sql) + "  -> " + got); pass++; }
                else { System.out.println("[FAIL] " + cut(sql) + "  expected=" + expectCsv + " actual=" + got); fail++; }
            }
        } catch (Exception e) { System.out.println("[FAIL] " + cut(sql) + "  ==> " + msg(e)); fail++; }
    }

    static void show(String sql) {
        try {
            s.execute(sql);
            try (ResultSet rs = s.getResultSet()) {
                while (rs.next()) System.out.println("       " + rs.getString(1));
            }
        } catch (Exception e) { System.out.println("       err: " + msg(e)); }
    }

    static String msg(Exception e) {
        String m = e.getMessage() == null ? "" : e.getMessage().split("\n")[0];
        return m;
    }

    static String cut(String x) { return x.length() > 82 ? x.substring(0, 82) + "..." : x; }
}