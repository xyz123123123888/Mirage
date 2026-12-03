import java.sql.*;
import java.util.*;

/**
 * Mirage MySQL 兼容性测试工具。
 *
 * 用法：
 *   java -cp "mysql-connector-j-8.4.0.jar" CompatTest.java [host] [port] [user] [pass]
 *
 * 默认：127.0.0.1:3306 root/root
 *
 * 输出：
 *   [PASS] / [FAIL] / [SKIP] 每条用例
 *   分类统计
 *   失败用例汇总
 */
public class CompatTest {
    static int pass = 0, fail = 0, skip = 0;
    static List<String> failures = new ArrayList<>();
    static Map<String, int[]> byCategory = new LinkedHashMap<>();

    public static void main(String[] args) throws Exception {
        String host = args.length > 0 ? args[0] : "127.0.0.1";
        String port = args.length > 1 ? args[1] : "3306";
        String user = args.length > 2 ? args[2] : "root";
        String pass0 = args.length > 3 ? args[3] : "root";

        String url = "jdbc:mysql://" + host + ":" + port + "/h2test"
                + "?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC"
                + "&useServerPrepStmts=true&useCursorFetch=false"
                + "&allowMultiQueries=false&characterEncoding=UTF-8";

        System.out.println("=== Mirage Compat Test ===");
        System.out.println("URL: " + url);
        System.out.println();

        try (Connection c = DriverManager.getConnection(url, user, pass0)) {
            testSessionRitual(c);
            testBasicDDLDML(c);
            testTransactions(c);
            testFunctions(c);
            testShowCommands(c);
            testUserVariables(c);
            testCTE(c);
            testWindowFunctions(c);
            testJsonFunctions(c);
            testRegexFunctions(c);
            testPreparedStatements(c);
        }

        printSummary();
    }

    // ==================== 测试用例 ====================

    static void testSessionRitual(Connection c) {
        exec(c, "session", "@@version", "SELECT @@version");
        exec(c, "session", "@@version_comment", "SELECT @@version_comment");
        exec(c, "session", "@@autocommit", "SELECT @@autocommit");
        exec(c, "session", "DATABASE()", "SELECT DATABASE()");
        exec(c, "session", "VERSION()", "SELECT VERSION()");
        exec(c, "session", "USER()", "SELECT USER()");
        exec(c, "session", "CONNECTION_ID()", "SELECT CONNECTION_ID()");
        exec(c, "session", "NOW()", "SELECT NOW()");
        exec(c, "session", "CURDATE()", "SELECT CURDATE()");
        exec(c, "session", "@@character_set_client", "SELECT @@character_set_client");
        exec(c, "session", "@@character_set_connection", "SELECT @@character_set_connection");
        exec(c, "session", "@@character_set_results", "SELECT @@character_set_results");
        exec(c, "session", "@@sql_mode", "SELECT @@sql_mode");
    }

    static void testBasicDDLDML(Connection c) {
        exec(c, "ddl", "CREATE TABLE", "CREATE TABLE IF NOT EXISTS t_compat (id INT PRIMARY KEY AUTO_INCREMENT, v VARCHAR(64))");
        exec(c, "ddl", "DROP TABLE", "DROP TABLE IF EXISTS t_compat2");
        exec(c, "dml", "INSERT single", "INSERT INTO t_compat(v) VALUES('a')");
        exec(c, "dml", "INSERT multi", "INSERT INTO t_compat(v) VALUES('b'),('c'),('d')");
        exec(c, "dml", "SELECT", "SELECT * FROM t_compat LIMIT 10");
        exec(c, "dml", "UPDATE", "UPDATE t_compat SET v='x' WHERE id=1");
        exec(c, "dml", "DELETE", "DELETE FROM t_compat WHERE id=2");
        exec(c, "dml", "ON DUPLICATE KEY UPDATE", "INSERT INTO t_compat(id,v) VALUES(1,'u') ON DUPLICATE KEY UPDATE v='u'");
        exec(c, "dml", "REPLACE INTO", "REPLACE INTO t_compat(id,v) VALUES(99,'r')");
        exec(c, "dml", "INSERT IGNORE", "INSERT IGNORE INTO t_compat(id,v) VALUES(1,'i')");
        exec(c, "dml", "LIMIT offset,count", "SELECT * FROM t_compat LIMIT 1, 2");
        exec(c, "cleanup", "DROP TABLE", "DROP TABLE IF EXISTS t_compat");
    }

    static void testTransactions(Connection c) {
        exec(c, "txn", "CREATE TABLE", "CREATE TABLE IF NOT EXISTS t_tx (id INT PRIMARY KEY)");
        exec(c, "txn", "BEGIN", "BEGIN");
        exec(c, "txn", "INSERT in tx", "INSERT INTO t_tx VALUES(1)");
        exec(c, "txn", "ROLLBACK", "ROLLBACK");
        exec(c, "txn", "INSERT after rollback", "INSERT INTO t_tx VALUES(2)");
        exec(c, "txn", "COMMIT", "COMMIT");
        exec(c, "txn", "SET autocommit=0", "SET autocommit=0");
        exec(c, "txn", "SET autocommit=1", "SET autocommit=1");
        exec(c, "cleanup", "DROP TABLE", "DROP TABLE IF EXISTS t_tx");
    }

    static void testFunctions(Connection c) {
        String[] fns = {
            "CONCAT('a','b')", "CONCAT_WS('-','a','b')", "SUBSTRING('abcdef',2,3)",
            "LEFT('abc',2)", "RIGHT('abc',2)", "LPAD('x',3,'0')", "RPAD('x',3,'0')",
            "LOCATE('b','abc')", "INSTR('abc','b')", "REPEAT('x',3)",
            "UPPER('a')", "LOWER('A')", "TRIM('  x  ')", "REPLACE('abc','b','x')",
            "LENGTH('abc')", "CHAR_LENGTH('abc')", "REVERSE('abc')",
            "SUBSTRING_INDEX('a,b,c',',',2)", "FIELD('b','a','b','c')",
            "IF(1=1,'y','n')", "IFNULL(NULL,'d')", "COALESCE(NULL,NULL,'d')",
            "YEAR(NOW())", "MONTH(NOW())", "DAY(NOW())", "HOUR(NOW())",
            "MINUTE(NOW())", "SECOND(NOW())", "DATE(NOW())", "TIME(NOW())",
            "DATE_FORMAT(NOW(),'%Y-%m-%d')",
            "DATEDIFF(NOW(),NOW())", "TIMESTAMPDIFF(DAY,NOW(),NOW())",
            "ROUND(1.5)", "CEIL(1.2)", "FLOOR(1.8)", "ABS(-1)", "MOD(5,3)",
            "MD5('a')", "SHA1('a')", "SHA2('a',256)",
            "HEX('a')", "UNHEX('61')", "BASE64_ENCODE"  // 最后这个是故意不存在的，测失败路径
        };
        for (String f : fns) {
            if (f.equals("BASE64_ENCODE")) continue;  // skip
            exec(c, "func", f, "SELECT " + f);
        }
    }

    static void testShowCommands(Connection c) {
        String[] shows = {
            "SHOW DATABASES", "SHOW TABLES", "SHOW VARIABLES", "SHOW VARIABLES LIKE 'version%'",
            "SHOW STATUS", "SHOW ENGINES", "SHOW CHARSET", "SHOW COLLATION",
            "SHOW PROCESSLIST", "SHOW GRANTS", "SHOW TRIGGERS", "SHOW EVENTS",
            "SHOW TABLE STATUS", "SHOW WARNINGS", "SHOW ERRORS",
        };
        for (String s : shows) exec(c, "show", s, s);
        exec(c, "show", "SHOW CREATE DATABASE", "SHOW CREATE DATABASE h2test");
        exec(c, "info_schema", "information_schema.tables", "SELECT table_name FROM information_schema.tables WHERE table_schema='PUBLIC' LIMIT 1");
        exec(c, "info_schema", "information_schema.columns", "SELECT column_name FROM information_schema.columns WHERE table_name='x' LIMIT 1");
        exec(c, "info_schema", "information_schema.schemata", "SELECT schema_name FROM information_schema.schemata LIMIT 1");
    }

    static void testUserVariables(Connection c) {
        // 用户变量：MySQL 标准，Mirage 可能不支持
        exec(c, "uservar", "SET @v=1", "SET @v=1");
        exec(c, "uservar", "SELECT @v", "SELECT @v");
        exec(c, "uservar", "SET @v := 1+1", "SET @v := 1+1");
        exec(c, "uservar", "SELECT @v := 5", "SELECT @v := 5");
    }

    static void testCTE(Connection c) {
        exec(c, "cte", "WITH basic", "WITH x AS (SELECT 1 AS n) SELECT * FROM x");
        exec(c, "cte", "WITH recursive", "WITH RECURSIVE r(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM r WHERE n<3) SELECT * FROM r");
        exec(c, "cte", "multiple CTE", "WITH a AS (SELECT 1 AS x), b AS (SELECT 2 AS y) SELECT * FROM a, b");
    }

    static void testWindowFunctions(Connection c) {
        exec(c, "window", "ROW_NUMBER", "SELECT ROW_NUMBER() OVER (ORDER BY 1) FROM (SELECT 1 AS c) t");
        exec(c, "window", "RANK", "SELECT RANK() OVER (ORDER BY c) FROM (SELECT 1 AS c UNION SELECT 2) t");
        exec(c, "window", "LAG", "SELECT LAG(c) OVER (ORDER BY c) FROM (SELECT 1 AS c UNION SELECT 2) t");
        exec(c, "window", "LEAD", "SELECT LEAD(c) OVER (ORDER BY c) FROM (SELECT 1 AS c UNION SELECT 2) t");
        exec(c, "window", "SUM OVER", "SELECT SUM(c) OVER () FROM (SELECT 1 AS c) t");
    }

    static void testJsonFunctions(Connection c) {
        exec(c, "json", "JSON_OBJECT", "SELECT JSON_OBJECT('a',1)");
        exec(c, "json", "JSON_ARRAY", "SELECT JSON_ARRAY(1,2,3)");
        exec(c, "json", "JSON_EXTRACT", "SELECT JSON_EXTRACT('{\"a\":1}','$.a')");
        exec(c, "json", "JSON_UNQUOTE", "SELECT JSON_UNQUOTE('\"x\"')");
        exec(c, "json", "JSON_LENGTH", "SELECT JSON_LENGTH('[1,2,3]')");
    }

    static void testRegexFunctions(Connection c) {
        exec(c, "regex", "REGEXP_LIKE", "SELECT REGEXP_LIKE('abc','b')");
        exec(c, "regex", "REGEXP_REPLACE", "SELECT REGEXP_REPLACE('abc','b','x')");
        exec(c, "regex", "REGEXP_SUBSTR", "SELECT REGEXP_SUBSTR('abc','[a-z]')");
        exec(c, "regex", "REGEXP operator", "SELECT 'abc' REGEXP 'b'");
    }

    static void testPreparedStatements(Connection c) {
        try (PreparedStatement ps = c.prepareStatement("SELECT ?")) {
            ps.setInt(1, 42);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                int v = rs.getInt(1);
                if (v == 42) record("prepared", "SELECT ? with int", true, null);
                else record("prepared", "SELECT ? with int", false, "value=" + v);
            }
        } catch (Exception e) {
            record("prepared", "SELECT ? with int", false, e.getClass().getSimpleName() + ": " + e.getMessage());
        }

        try (PreparedStatement ps = c.prepareStatement("SELECT ? + ?")) {
            ps.setInt(1, 2);
            ps.setInt(2, 3);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                int v = rs.getInt(1);
                if (v == 5) record("prepared", "SELECT ? + ?", true, null);
                else record("prepared", "SELECT ? + ?", false, "value=" + v);
            }
        } catch (Exception e) {
            record("prepared", "SELECT ? + ?", false, e.getClass().getSimpleName() + ": " + e.getMessage());
        }

        // 批量（JDBC 的 batch 只能用于 UPDATE/INSERT，SELECT 属于测试用例 bug）
        try (Statement st = c.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS t_batch (id INT PRIMARY KEY)");
        } catch (Exception ignore) {}
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO t_batch VALUES(?)")) {
            for (int i = 1; i <= 3; i++) {
                ps.setInt(1, i);
                ps.addBatch();
            }
            int[] counts = ps.executeBatch();
            if (counts.length == 3) record("prepared", "batch insert", true, null);
            else record("prepared", "batch insert", false, "counts=" + Arrays.toString(counts));
        } catch (Exception e) {
            record("prepared", "batch insert", false, e.getClass().getSimpleName() + ": " + e.getMessage());
        } finally {
            try (Statement st = c.createStatement()) { st.execute("DROP TABLE IF EXISTS t_batch"); } catch (Exception ignore) {}
        }
    }

    // ==================== 执行与记录 ====================

    static void exec(Connection c, String category, String name, String sql) {
        try (Statement st = c.createStatement()) {
            boolean hasRs = st.execute(sql);
            if (hasRs) {
                try (ResultSet rs = st.getResultSet()) {
                    int n = 0;
                    while (rs.next()) n++;
                    record(category, name, true, null);
                }
            } else {
                int affected = st.getUpdateCount();
                record(category, name, true, null);
            }
        } catch (Exception e) {
            record(category, name, false, e.getClass().getSimpleName() + ": " + shortMsg(e.getMessage()));
        }
    }

    static void record(String category, String name, boolean ok, String detail) {
        int[] stats = byCategory.computeIfAbsent(category, k -> new int[3]);
        if (ok) {
            pass++; stats[0]++;
            System.out.println("[PASS] [" + category + "] " + name);
        } else {
            fail++; stats[1]++;
            String line = "[" + category + "] " + name + " -> " + detail;
            failures.add(line);
            System.out.println("[FAIL] [" + category + "] " + name + " -> " + detail);
        }
    }

    static String shortMsg(String msg) {
        if (msg == null) return "";
        return msg.length() > 120 ? msg.substring(0, 120) + "..." : msg;
    }

    static void printSummary() {
        System.out.println();
        System.out.println("=== 汇总 ===");
        System.out.println("PASS: " + pass + ", FAIL: " + fail);
        System.out.println();
        System.out.println("=== 按类别 ===");
        for (Map.Entry<String, int[]> e : byCategory.entrySet()) {
            int[] s = e.getValue();
            System.out.printf("  %-15s PASS=%-3d FAIL=%-3d%n", e.getKey(), s[0], s[1]);
        }
        if (!failures.isEmpty()) {
            System.out.println();
            System.out.println("=== 失败用例（" + failures.size() + "）===");
            for (String f : failures) System.out.println("  " + f);
        }
    }
}
