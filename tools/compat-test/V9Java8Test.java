import java.sql.*;
import java.util.*;

/**
 * Mirage Java 8 (H2 1.4.200) path verification.
 * Run with: java -cp mysql-connector-j-8.4.0.jar V9Java8Test.java
 * The test file is compiled by JDK 25 with --release 8 beforehand.
 */
public class V9Java8Test {
    static int pass = 0, fail = 0, skip = 0;
    static Statement s;

    public static void main(String[] a) throws Exception {
        System.out.println("java.version = " + System.getProperty("java.version"));
        String url = "jdbc:mysql://127.0.0.1:3308/h2test?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC";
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
            ok("DROP TABLE IF EXISTS j8t");
            ok("CREATE TABLE j8t (id INT PRIMARY KEY, v VARCHAR(20))");
            ok("INSERT INTO j8t VALUES (1, 'a')");
            chk("SELECT ROW_COUNT()", "1");
            ok("UPDATE j8t SET v = 'x'");
            chk("SELECT ROW_COUNT()", "1");
            chk("SELECT CAST('123' AS UNSIGNED)", "123");
            chk("SELECT CAST('456' AS SIGNED)", "456");

            section("SHOW ... LIKE");
            chk("SHOW VARIABLES LIKE 'sql_mode'", "sql_mode");

            section("9.0.0 new functions");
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

            section("legacy functions (H2 1.4.200 risk)");
            chk("SELECT LAST_DAY('2024-02-10')", "2024-02-29");
            chk("SELECT LAST_DAY('2024-12-01')", "2024-12-31");
            chk("SELECT LAST_DAY('2023-02-10')", "2023-02-28");
            probe("SELECT DATE_FORMAT(NOW(), '%Y-%m-%d')");
            probe("SELECT REVERSE('abc')");
            probe("SELECT SUBSTRING_INDEX('a,b,c', ',', 2)");
            probe("SELECT FIELD('b', 'a', 'b')");
            probe("SELECT MD5('a')");
            probe("SELECT HEX('a')");
            probe("SELECT JSON_EXTRACT('{\"a\":1}', '$.a')");
            probe("SELECT JSON_LENGTH('{\"a\":1}')");
            probe("SELECT DATEDIFF(NOW(), NOW())");
            probe("SELECT TIMESTAMPDIFF(DAY, NOW(), NOW())");
            probe("SELECT IFNULL(NULL, 'x')");
            probe("SELECT GROUP_CONCAT(v SEPARATOR ',') FROM j8t");

            section("ALTER TABLE");
            ok("DROP TABLE IF EXISTS j8a");
            ok("CREATE TABLE j8a (id INT, name VARCHAR(20), age INT)");
            ok("ALTER TABLE j8a ADD COLUMN extra VARCHAR(10)");
            chkCols("SELECT COLUMN_NAME FROM information_schema.columns WHERE TABLE_NAME = 'j8a'", "id,name,age,extra");
            ok("ALTER TABLE j8a MODIFY COLUMN age BIGINT");
            ok("ALTER TABLE j8a RENAME COLUMN name TO nickname");
            chkCols("SELECT COLUMN_NAME FROM information_schema.columns WHERE TABLE_NAME = 'j8a'", "id,nickname,age,extra");
            ok("ALTER TABLE j8a DROP COLUMN extra");
            chkCols("SELECT COLUMN_NAME FROM information_schema.columns WHERE TABLE_NAME = 'j8a'", "id,nickname,age");
            ok("ALTER TABLE j8a ADD INDEX idx_age (age)");
            ok("ALTER TABLE j8a ALTER COLUMN nickname SET DEFAULT 'x'");
            ok("ALTER TABLE j8a DROP INDEX idx_age");
            ok("ALTER TABLE j8a RENAME TO j8a2");
            ok("DROP TABLE j8a2");

            section("information_schema");
            chkCols("SELECT TABLE_NAME FROM information_schema.tables WHERE TABLE_SCHEMA = 'h2test' AND TABLE_NAME = 'j8t'", "j8t");
            chk("SELECT COUNT(*) FROM information_schema.columns WHERE TABLE_NAME = 'j8t'", "2");
            chkCols("SELECT COLUMN_NAME FROM information_schema.columns WHERE TABLE_NAME = 'j8t'", "id,v");

            section("MySQL EVENT");
            ok("DROP EVENT IF EXISTS ev_j8");
            ok("DROP TABLE IF EXISTS ev_log");
            ok("CREATE TABLE ev_log (ts BIGINT, msg VARCHAR(50))");
            ok("CREATE EVENT ev_j8 ON SCHEDULE EVERY 2 SECOND DO INSERT INTO ev_log VALUES (1, 'tick')");
            chkCol("SHOW EVENTS", 2, "ev_j8");
            System.out.println("[INFO] waiting for event execution (max 12s)...");
            Thread.sleep(12000);
            // 事件按周期执行，具体次数取决于调度相位（1 秒精度），断言"至少执行了 3 次"而非精确计数
            chkAtLeast("SELECT COUNT(*) FROM ev_log", 3);
            show("SELECT COUNT(*) AS n FROM ev_log");
            ok("ALTER EVENT ev_j8 DISABLE");
            int before = count("ev_log");
            Thread.sleep(6000);
            int after = count("ev_log");
            if (after == before) { System.out.println("[PASS] DISABLE effective (rows unchanged: " + before + ")"); pass++; }
            else { System.out.println("[FAIL] DISABLE not effective " + before + " -> " + after); fail++; }
            ok("ALTER EVENT ev_j8 ENABLE");
            ok("DROP EVENT ev_j8");
            chk("SELECT COUNT(*) FROM information_schema.events", "0");
            ok("DROP TABLE ev_log");
            ok("DROP TABLE j8t");
        }
        System.out.println();
        System.out.println("=== SUMMARY ===");
        System.out.println("PASS: " + pass + ", FAIL: " + fail + ", PROBE-FAIL: " + skip);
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

    /** 只探测，不计入 pass/fail（用于摸清 H2 版本差异）。 */
    static void probe(String sql) {
        try {
            s.execute(sql);
            System.out.println("[PROBE-OK ] " + cut(sql));
        } catch (Exception e) {
            System.out.println("[PROBE-ERR] " + cut(sql) + "  ==> " + msg(e));
            skip++;
        }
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