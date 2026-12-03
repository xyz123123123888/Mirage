package mirage.core;

import java.sql.*;
import java.util.*;

/**
 * information_schema 查询重写（Mirage 9.0.0 新增）。
 *
 * 关键设计（相比 8.x 的改进）：
 *  - 8.x 用 low.contains(...) 短路匹配，完全忽略 WHERE 与投影，导致：
 *      (1) WHERE 过滤失效；(2) 返回列与 MySQL 结构错位。
 *  - 9.0.0 改为：把 information_schema.X 映射到 H2 的 INFORMATION_SCHEMA.X 直接执行，
 *    WHERE 条件由 H2 原生处理（列名与 MySQL 高度兼容）；
 *    再按 MySQL 的列顺序/投影裁剪输出。
 */
public class InfoSchema {
    /** 单引号字符（避免 Java 字符串里 ' 后紧跟 " 被解析成文本块起始）。 */
    static final String Q = String.valueOf((char)39);

    /** MySQL 8 information_schema.TABLES 的列顺序。 */
    static final String[] TABLES_COLS = {
        "TABLE_CATALOG","TABLE_SCHEMA","TABLE_NAME","TABLE_TYPE","ENGINE","VERSION","ROW_FORMAT",
        "TABLE_ROWS","AVG_ROW_LENGTH","DATA_LENGTH","MAX_DATA_LENGTH","INDEX_LENGTH","DATA_FREE",
        "AUTO_INCREMENT","CREATE_TIME","UPDATE_TIME","CHECK_TIME","TABLE_COLLATION","CHECKSUM",
        "CREATE_OPTIONS","TABLE_COMMENT"
    };

    /**
     * 处理 information_schema 查询。
     * @param sql   原始 SQL
     * @param table 目标表（tables / columns / ...）
     * @return 结果集；null 表示该表不由本类处理
     */
    static QueryResult query(String sql, String table, Session session) throws SQLException {
        if ("tables".equals(table)) return queryTables(sql, session);
        if ("columns".equals(table)) return queryColumns(sql, session);
        return null;
    }

    /**
     * information_schema.COLUMNS：直接交给 H2 执行（列名与 MySQL 兼容），再补 MySQL 专有列。
     */
    static QueryResult queryColumns(String sql, Session session) throws SQLException {
        String h2sql = sql.replaceAll("(?i)information_schema\\s*\\.\\s*columns", "INFORMATION_SCHEMA.COLUMNS");
        // H2 的 INFORMATION_SCHEMA 里标识符存为大写，MySQL 客户端用小写表名/列名过滤会匹配不到。
        // 把 TABLE_NAME / TABLE_SCHEMA 的等值比较改成大小写不敏感。
        h2sql = h2sql.replaceAll("(?i)\\bTABLE_NAME\\s*=\\s*'([^']*)'",
            "UPPER(TABLE_NAME) = UPPER('" + "$1" + "')");
        h2sql = h2sql.replaceAll("(?i)\\bTABLE_SCHEMA\\s*=\\s*'([^']*)'",
            "UPPER(TABLE_SCHEMA) = UPPER('" + "$1" + "')");
        List<String> cols = new ArrayList<>();
        List<Integer> types = new ArrayList<>();
        List<List<String>> rows = new ArrayList<>();
        try (Statement st = session.conn().createStatement(); ResultSet rs = st.executeQuery(h2sql)) {
            ResultSetMetaData md = rs.getMetaData();
            int n = md.getColumnCount();
            // MySQL 的 information_schema 列名是小写
            for (int i = 1; i <= n; i++) { cols.add(md.getColumnLabel(i).toLowerCase()); types.add(253); }
            while (rs.next()) {
                List<String> row = new ArrayList<>();
                for (int i = 1; i <= n; i++) {
                    String v = rs.getString(i);
                    String cn = cols.get(i - 1);
                    if (v != null) {
                        if ("PUBLIC".equalsIgnoreCase(v)) {
                            v = "h2test";
                        } else if ("table_schema".equals(cn) && "INFORMATION_SCHEMA".equalsIgnoreCase(v)) {
                            v = "information_schema";
                        } else if ("column_name".equals(cn) || "table_name".equals(cn)) {
                            // MySQL 保留建表时的原始大小写（通常小写）；H2 统一存大写 -> 转小写
                            v = v.toLowerCase();
                        }
                    }
                    row.add(v);
                }
                rows.add(row);
            }
        }
        QueryResult qr = new QueryResult();
        qr.isResultset = true;
        qr.colNames.addAll(cols);
        qr.colTypes.addAll(types);
        qr.rows.addAll(rows);
        return qr;
    }

    /** information_schema.TABLES：自定义 MySQL 列结构（自行取真实表清单）。 */
    static QueryResult queryTables(String sql, Session session) throws SQLException {
        String schemaFilter = extractQuoted(sql, "TABLE_SCHEMA");
        String nameFilter = extractQuoted(sql, "TABLE_NAME");
        String typeFilter = extractQuoted(sql, "TABLE_TYPE");

        List<String[]> tables = new ArrayList<>();
        try (Statement st = session.conn().createStatement();
             ResultSet rs = st.executeQuery("SELECT TABLE_SCHEMA, TABLE_NAME, TABLE_TYPE FROM INFORMATION_SCHEMA.TABLES")) {
            while (rs.next()) {
                String sc = rs.getString(1);
                String tn = rs.getString(2);
                String ty = rs.getString(3);
                String shownSchema = "PUBLIC".equalsIgnoreCase(sc) ? "h2test" : sc.toLowerCase();
                String shownType = (ty != null && ty.toUpperCase().contains("VIEW")) ? "VIEW" : "BASE TABLE";
                if (!schemaFilter.isEmpty() && !shownSchema.equalsIgnoreCase(schemaFilter)) {
                    if (!(schemaFilter.equalsIgnoreCase("h2test") && "PUBLIC".equalsIgnoreCase(sc))) continue;
                }
                if (!nameFilter.isEmpty() && !tn.equalsIgnoreCase(nameFilter)) continue;
                if (!typeFilter.isEmpty() && !shownType.equalsIgnoreCase(typeFilter)) continue;
                tables.add(new String[]{shownSchema, tn, shownType});
            }
        }

        List<List<String>> out = new ArrayList<>();
        for (String[] r : tables) {
            List<String> row = new ArrayList<>();
            row.add("def");
            row.add(r[0]);
            row.add(r[1].toLowerCase());
            row.add(r[2]);
            row.add("InnoDB");
            row.add("10");
            row.add("Dynamic");
            row.add("0");
            row.add("0");
            row.add("16384");
            row.add("0");
            row.add("0");
            row.add("0");
            row.add("1");
            row.add("2026-01-01 00:00:00");
            row.add(null);
            row.add(null);
            row.add("utf8mb4_0900_ai_ci");
            row.add(null);
            row.add("");
            row.add("");
            out.add(row);
        }
        return project(sql, TABLES_COLS, out);
    }

    /** 按 SELECT 投影裁剪输出列。 */
    static QueryResult project(String sql, String[] allCols, List<List<String>> rows) {
        List<String> cols = new ArrayList<>();
        List<Integer> idx = new ArrayList<>();
        List<String> proj = selectList(sql);
        if (proj == null || proj.contains("*")) {
            for (int i = 0; i < allCols.length; i++) { cols.add(allCols[i]); idx.add(i); }
        } else {
            for (String p : proj) {
                String c = p.trim();
                int as = c.toLowerCase().lastIndexOf(" as ");
                if (as >= 0) c = c.substring(0, as).trim();
                int dot = c.lastIndexOf('.');
                if (dot >= 0) c = c.substring(dot + 1).trim();
                c = c.replace("`", "").replace("\"", "").toUpperCase();
                for (int i = 0; i < allCols.length; i++) {
                    if (allCols[i].equalsIgnoreCase(c)) { cols.add(allCols[i]); idx.add(i); break; }
                }
            }
            if (cols.isEmpty()) {
                for (int i = 0; i < allCols.length; i++) { cols.add(allCols[i]); idx.add(i); }
            }
        }
        QueryResult qr = new QueryResult();
        qr.isResultset = true;
        for (String c : cols) { qr.colNames.add(c); qr.colTypes.add(253); }
        for (List<String> r : rows) {
            List<String> nr = new ArrayList<>();
            for (int i : idx) nr.add(i < r.size() ? r.get(i) : null);
            qr.rows.add(nr);
        }
        return qr;
    }

    /** 提取 SELECT 的投影列表；无法解析返回 null。 */
    static List<String> selectList(String sql) {
        String s = sql.trim();
        int i = s.toLowerCase().indexOf("select");
        if (i < 0) return null;
        int from = s.toLowerCase().indexOf(" from ");
        if (from < 0) return null;
        String body = s.substring(i + 6, from).trim();
        if (body.isEmpty()) return null;
        List<String> out = new ArrayList<>();
        int depth = 0;
        char quote = 0;
        int start = 0;
        for (int j = 0; j < body.length(); j++) {
            char c = body.charAt(j);
            if (quote != 0) {
                if (c == quote) quote = 0;
                continue;
            }
            if (c == '\'' || c == (char)34) { quote = c; continue; }
            if (c == '(') depth++;
            else if (c == ')') depth--;
            else if (c == ',' && depth == 0) { out.add(body.substring(start, j)); start = j + 1; }
        }
        out.add(body.substring(start));
        return out;
    }

    /** 提取 WHERE 里的 key = 'value'。 */
    static String extractQuoted(String sql, String key) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
            "(?i)\\b" + key + "\\s*=\\s*" + Q + "([^" + Q + "]*)" + Q).matcher(sql);
        if (m.find()) return m.group(1);
        return "";
    }
}