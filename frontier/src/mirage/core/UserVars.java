package mirage.core;

import java.util.*;

/**
 * MySQL 用户变量（@name）与 ROW_COUNT() 支持。
 *
 * 用户变量作用域 = 当前连接（Session），与 MySQL 一致。
 * 支持写法：
 *   SET @a = 1
 *   SET @a := 1
 *   SET @a = @b + 1
 *   SET @a = 'text'
 *   SELECT @a, @b
 *   SELECT @a := 9
 */
public class UserVars {

    /** 是否是 SET 用户变量语句（SET @x = ...）。 */
    static boolean isSetUserVar(String low) {
        if (low == null || !low.startsWith("set ")) return false;
        String rest = low.substring(4).trim();
        return rest.startsWith("@") && !rest.startsWith("@@");
    }

    /**
     * 解析并执行 SET @name = expr。
     * 支持多个赋值（逗号分隔）：SET @a=1, @b=2
     */
    static QueryResult setUserVars(String sql, Session session) {
        String rest = sql.substring(4).trim();
        if (rest.endsWith(";")) rest = rest.substring(0, rest.length() - 1).trim();
        for (String part : splitTopLevel(rest)) {
            String p = part.trim();
            if (p.isEmpty()) continue;
            // 找赋值符：= 或 :=
            int eq = -1;
            int i = 0;
            while (i < p.length()) {
                char c = p.charAt(i);
                if (c == '\'' || c == (char)34) {
                    char q = c; i++;
                    while (i < p.length() && p.charAt(i) != q) i++;
                    i++; continue;
                }
                if (c == '=') {
                    // := 也命中这里（: 紧邻 =）
                    eq = i; break;
                }
                i++;
            }
            if (eq < 0) continue;
            String lhs = p.substring(0, eq).trim();
            if (lhs.endsWith(":")) lhs = lhs.substring(0, lhs.length() - 1).trim();
            if (!lhs.startsWith("@")) continue;
            String name = lhs.substring(1);
            String expr = p.substring(eq + 1).trim();
            session.setUserVar(name, evalSimple(expr, session));
        }
        return new QueryResult();
    }

    /**
     * 简单表达式求值：字面量 / 其它用户变量 / 数字加减。
     * 复杂表达式交给 H2（H2 不认 @，故这里只处理常见场景）。
     */
    static String evalSimple(String expr, Session session) {
        if (expr == null) return null;
        String s = expr.trim();
        if (s.isEmpty()) return null;
        // 去掉外层括号
        while (s.length() >= 2 && s.charAt(0) == '(' && s.charAt(s.length() - 1) == ')') {
            s = s.substring(1, s.length() - 1).trim();
        }
        // 字符串字面量
        if (s.length() >= 2 && (s.charAt(0) == '\'' || s.charAt(0) == (char)34)) {
            char q = s.charAt(0);
            if (s.charAt(s.length() - 1) == q) return s.substring(1, s.length() - 1);
        }
        // NULL
        if (s.equalsIgnoreCase("NULL")) return null;
        // 纯数字
        if (s.matches("[-+]?\\d+(\\.\\d+)?")) return s;
        // 数字加减：@a + 1 / 1 + @a / @a - 1
        // （必须先于"纯引用"判断，否则 "@a + 10" 会被当成变量名 "a + 10"）
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^@([a-zA-Z0-9_$]+)\\s*([+-])\\s*(\\d+)$").matcher(s);
        if (m.matches()) {
            String base = session.userVar(m.group(1));
            if (base != null && base.matches("[-+]?\\d+(\\.\\d+)?")) {
                double b = Double.parseDouble(base);
                double d = Double.parseDouble(m.group(3));
                double r = m.group(2).equals("+") ? b + d : b - d;
                if (r == Math.floor(r) && !Double.isInfinite(r)) return String.valueOf((long) r);
                return String.valueOf(r);
            }
        }
        m = java.util.regex.Pattern.compile("^(\\d+)\\s*([+-])\\s*@([a-zA-Z0-9_$]+)$").matcher(s);
        if (m.matches()) {
            String base = session.userVar(m.group(3));
            if (base != null && base.matches("[-+]?\\d+(\\.\\d+)?")) {
                double b = Double.parseDouble(m.group(1));
                double d = Double.parseDouble(base);
                double r = m.group(2).equals("+") ? b + d : b - d;
                if (r == Math.floor(r) && !Double.isInfinite(r)) return String.valueOf((long) r);
                return String.valueOf(r);
            }
        }
        // 纯用户变量引用
        if (s.startsWith("@") && !s.startsWith("@@")) {
            return session.userVar(s.substring(1));
        }
        // 函数调用：交给调用方（H2）处理，这里返回原样
        return s;
    }

    /**
     * 处理 SELECT 中的用户变量：SELECT @a / SELECT @a := 9 / SELECT @a, @b
     * 返回 null 表示不是用户变量查询。
     */
    static QueryResult selectUserVars(String sql, Session session) {
        String s = sql.trim();
        if (!s.toLowerCase().startsWith("select")) return null;
        String body = s.substring(6).trim();
        if (body.endsWith(";")) body = body.substring(0, body.length() - 1).trim();
        // 必须全部是用户变量（允许别名）
        List<String> cols = new ArrayList<>();
        List<String> vals = new ArrayList<>();
        for (String part : splitTopLevel(body)) {
            String p = part.trim();
            if (p.isEmpty()) continue;
            String expr = p;
            String alias = null;
            java.util.regex.Matcher am = java.util.regex.Pattern.compile("^(.*?)\\s+as\\s+([\\w\'\"]+)$", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(p);
            if (am.matches()) { expr = am.group(1).trim(); alias = am.group(2).trim(); }
            // 赋值形式：@a := 9
            java.util.regex.Matcher sm = java.util.regex.Pattern.compile("^@([a-zA-Z0-9_$]+)\\s*:=\\s*(.+)$").matcher(expr);
            if (sm.matches()) {
                String name = sm.group(1);
                String v = evalSimple(sm.group(2).trim(), session);
                session.setUserVar(name, v);
                cols.add(alias != null ? alias : expr);
                vals.add(v);
                continue;
            }
            if (!expr.startsWith("@") || expr.startsWith("@@")) return null;
            String name = expr.substring(1);
            if (!name.matches("[a-zA-Z0-9_$]+")) return null;
            cols.add(alias != null ? alias : expr);
            vals.add(session.userVar(name));
        }
        if (cols.isEmpty()) return null;
        QueryResult qr = new QueryResult();
        qr.isResultset = true;
        for (String c : cols) { qr.colNames.add(c); qr.colTypes.add(253); }
        qr.rows.add(vals);
        return qr;
    }

    /** 顶层逗号分割（不切分括号内/字符串内）。 */
    static List<String> splitTopLevel(String s) {
        List<String> r = new ArrayList<>();
        int depth = 0, start = 0;
        char quote = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                if (c == '\\' && i + 1 < s.length()) { i++; continue; }
                if (c == quote) quote = 0;
                continue;
            }
            if (c == '\'' || c == (char)34 || c == (char)96) { quote = c; continue; }
            if (c == '(') depth++;
            else if (c == ')') depth--;
            else if (c == ',' && depth == 0) { r.add(s.substring(start, i)); start = i + 1; }
        }
        r.add(s.substring(start));
        return r;
    }
}