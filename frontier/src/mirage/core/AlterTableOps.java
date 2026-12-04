package mirage.core;

import java.util.*;

/**
 * MySQL ALTER TABLE 子句补全（Mirage 9.0.0 新增）。
 *
 * H2 标识符大小写要点（实测 1.4.200 / 2.5.252 一致）：
 *  - H2 把未加引号的标识符存为大写，故 ALTER COLUMN 必须用大写双引号："AGE"
 *  - 但 CREATE INDEX 的列名不能用带引号的大写（会报 Column "AGE" not found），
 *    须用不带引号的原始名（age）
 *  - ADD CONSTRAINT ... UNIQUE (...) 则必须用大写双引号
 */
public class AlterTableOps {

    /** 展开单个 ALTER TABLE 子句为多条 H2 语句。 */
    static List<String> expand(String sql) {
        String s = sql.trim();
        if (s.endsWith(";")) s = s.substring(0, s.length() - 1).trim();

        int tblIdx = indexOfKeyword(s, "TABLE", 0);
        if (tblIdx < 0) return null;
        int tp = skipSpaces(s, tblIdx + 5);
        if (startsWithKeyword(s, tp, "IF EXISTS")) tp = skipSpaces(s, tp + 9);
        String tname = readIdent(s, tp);
        if (tname == null || tname.isEmpty()) return null;
        int bodyStart = skipSpaces(s, tp + identLength(s, tp));
        String body = s.substring(bodyStart).trim();
        if (body.isEmpty()) return null;
        String prefix = s.substring(0, tblIdx + 5).trim() + " " + s.substring(tp, tp + identLength(s, tp));

        List<String> out = new ArrayList<>();

        // ---- RENAME [TO] newtbl ----
        if (startsWithKeyword(body, "RENAME")) {
            String rest = body.substring(6).trim();
            if (startsWithKeyword(rest, "COLUMN")) {
                String r2 = rest.substring(6).trim();
                int oi = skipSpaces(r2, 0);
                String oldN = readIdent(r2, oi);
                if (oldN == null) return null;
                int afterOld = skipSpaces(r2, oi + identLength(r2, oi));
                if (!startsWithKeyword(r2, afterOld, "TO")) return null;
                int ni = skipSpaces(r2, afterOld + 2);
                String newN = readIdent(r2, ni);
                if (newN == null) return null;
                out.add(prefix + " ALTER COLUMN " + qUp(oldN) + " RENAME TO " + qUp(newN));
                return out;
            }
            if (startsWithKeyword(rest, "TO")) {
                int ni = skipSpaces(rest, 2);
                String newT = readIdent(rest, ni);
                if (newT == null) return null;
                out.add(prefix + " RENAME TO " + qUp(newT));
                return out;
            }
            return null;
        }

        // ---- DROP COLUMN / DROP INDEX / DROP KEY ----
        if (startsWithKeyword(body, "DROP")) {
            String rest = body.substring(4).trim();
            if (startsWithKeyword(rest, "COLUMN")) {
                int ci = skipSpaces(rest, 6);
                String col = readIdent(rest, ci);
                if (col == null) return null;
                out.add(prefix + " DROP COLUMN " + qUp(col));
                return out;
            }
            if (startsWithKeyword(rest, "INDEX") || startsWithKeyword(rest, "KEY")) {
                int ci = skipSpaces(rest, startsWithKeyword(rest, "INDEX") ? 5 : 3);
                String idx = readIdent(rest, ci);
                if (idx == null) return null;
                // H2 普通索引用 DROP INDEX（唯一/主键约束才用 DROP CONSTRAINT）
                String tblOnly2 = s.substring(tp, tp + identLength(s, tp));
                out.add("DROP INDEX " + qUp(idx));
                return out;
            }
            if (startsWithKeyword(rest, "PRIMARY KEY")) {
                out.add(prefix + " DROP PRIMARY KEY");
                return out;
            }
            return null;
        }

        // ---- MODIFY [COLUMN] ----
        if (startsWithKeyword(body, "MODIFY")) {
            String rest = body.substring(6).trim();
            if (startsWithKeyword(rest, "COLUMN")) rest = rest.substring(6).trim();
            int ci = skipSpaces(rest, 0);
            String col = readIdent(rest, ci);
            if (col == null) return null;
            int di = skipSpaces(rest, ci + identLength(rest, ci));
            String def = rest.substring(di).trim();
            return buildColumnOps(prefix, col, def);
        }

        // ---- ALTER [COLUMN] col SET DEFAULT / DROP DEFAULT ----
        if (startsWithKeyword(body, "ALTER")) {
            String rest = body.substring(5).trim();
            if (startsWithKeyword(rest, "COLUMN")) rest = rest.substring(6).trim();
            int ci = skipSpaces(rest, 0);
            String col = readIdent(rest, ci);
            if (col == null) return null;
            int ai = skipSpaces(rest, ci + identLength(rest, ci));
            String act = rest.substring(ai).trim();
            if (startsWithKeyword(act, "SET DEFAULT")) {
                String v = act.substring(11).trim();
                out.add(prefix + " ALTER COLUMN " + qUp(col) + " SET DEFAULT " + v);
                return out;
            }
            if (startsWithKeyword(act, "DROP DEFAULT")) {
                out.add(prefix + " ALTER COLUMN " + qUp(col) + " DROP DEFAULT");
                return out;
            }
            return null;
        }

        // ---- ADD ... ----
        if (startsWithKeyword(body, "ADD")) {
            String rest = body.substring(3).trim();
            // ADD PRIMARY KEY (cols)
            if (startsWithKeyword(rest, "PRIMARY KEY")) {
                String cols = readParenList(rest.substring(10).trim());
                if (cols == null) return null;
                out.add(prefix + " ADD PRIMARY KEY (" + qUpCols(cols) + ")");
                return out;
            }
            // ADD UNIQUE [name] (cols)
            if (startsWithKeyword(rest, "UNIQUE")) {
                String r2 = rest.substring(6).trim();
                int ci = skipSpaces(r2, 0);
                String idxName = readIdent(r2, ci);
                String cols = readParenList(r2.substring(ci + (idxName == null ? 0 : identLength(r2, ci))).trim());
                if (cols == null) return null;
                String nm = (idxName == null || cols.startsWith("(")) ? "UQ_" + cols.replaceAll("[^a-zA-Z0-9_]", "") : idxName;
                out.add(prefix + " ADD CONSTRAINT " + qUp(nm) + " UNIQUE (" + qUpCols(cols) + ")");
                return out;
            }
            // ADD {INDEX|KEY} [name] (cols) -> H2 用 CREATE INDEX（列名不带引号）
            if (startsWithKeyword(rest, "INDEX") || startsWithKeyword(rest, "KEY")) {
                int ci = skipSpaces(rest, startsWithKeyword(rest, "INDEX") ? 5 : 3);
                String r2 = rest.substring(ci).trim();
                int ni = skipSpaces(r2, 0);
                String idxName = readIdent(r2, ni);
                String afterName = r2.substring(ni + (idxName == null ? 0 : identLength(r2, ni))).trim();
                String cols = readParenList(afterName);
                if (cols == null) return null;
                String nm = (idxName == null) ? "IDX_" + cols.replaceAll("[^a-zA-Z0-9_]", "") : idxName;
                // H2 普通索引用 CREATE INDEX（不是 constraint）
                // 表名部分不能带 "ALTER TABLE" 前缀，只取表名本身
                String tblOnly = s.substring(tp, tp + identLength(s, tp));
                out.add("CREATE INDEX " + qUp(nm) + " ON " + tblOnly + " (" + plainCols(cols) + ")");
                return out;
            }
            // ADD [COLUMN] col def
            String r3 = rest;
            if (startsWithKeyword(r3, "COLUMN")) r3 = r3.substring(6).trim();
            int ci = skipSpaces(r3, 0);
            String col = readIdent(r3, ci);
            if (col == null) return null;
            int di = skipSpaces(r3, ci + identLength(r3, ci));
            String def = r3.substring(di).trim();
            if (def.isEmpty()) return null;
            String type = SqlRouter.extractColumnType(def);
            if (type == null) return null;
            String pos = "";
            java.util.regex.Matcher fm = java.util.regex.Pattern.compile("(?i)\\s+FIRST\\b").matcher(def);
            if (fm.find()) pos = " FIRST";
            java.util.regex.Matcher am = java.util.regex.Pattern.compile("(?i)\\s+AFTER\\s+(?:[\\w\\u0060]+|\\u0060[^\\u0060]+\\u0060)").matcher(def);
            if (am.find()) pos = " AFTER " + am.group().trim().substring(5).trim();
            String nullable = "";
            if (def.matches("(?is).*\\bNOT\\s+NULL\\b.*")) nullable = " NOT NULL";
            String dv = SqlRouter.extractColumnDefault(def);
            String defaultPart = dv == null ? "" : " DEFAULT " + dv;
            out.add(prefix + " ADD COLUMN " + qUp(col) + " " + type + nullable + defaultPart + pos);
            return out;
        }

        return null;
    }

    /** 构造 CHANGE/MODIFY 列的多条 H2 语句。 */
    static List<String> buildColumnOps(String prefix, String col, String def) {
        String type = SqlRouter.extractColumnType(def);
        if (type == null) return null;
        boolean notNull = def.matches("(?is).*\\bNOT\\s+NULL\\b.*") && !def.matches("(?is).*\\bNULL\\s+DEFAULT\\b.*");
        boolean hasNull = def.matches("(?is).*\\bNULL\\b.*");
        String defaultValue = SqlRouter.extractColumnDefault(def);
        boolean dropDefault = def.matches("(?is).*\\bDEFAULT\\s+NULL\\b.*");
        List<String> out = new ArrayList<>();
        String c = qUp(col);
        out.add(prefix + " ALTER COLUMN " + c + " SET DATA TYPE " + type);
        if (notNull) out.add(prefix + " ALTER COLUMN " + c + " SET NOT NULL");
        else if (hasNull) out.add(prefix + " ALTER COLUMN " + c + " SET NULL");
        if (defaultValue != null) {
            if (dropDefault) out.add(prefix + " ALTER COLUMN " + c + " SET DEFAULT NULL");
            else out.add(prefix + " ALTER COLUMN " + c + " SET DEFAULT " + defaultValue);
        }
        return out;
    }

    /** 读取括号内的列列表（去掉括号）。 */
    static String readParenList(String s) {
        if (s == null) return null;
        int i = s.indexOf('(');
        if (i < 0) return null;
        int depth = 0;
        for (int j = i; j < s.length(); j++) {
            char c = s.charAt(j);
            if (c == '(') depth++;
            else if (c == ')') { depth--; if (depth == 0) return s.substring(i + 1, j); }
        }
        return null;
    }

    /** 大写双引号包裹标识符（H2 未加引号的标识符存为大写）。 */
    static String qUp(String s) {
        return "\"" + s.toUpperCase() + "\"";
    }

    /** 列列表中的每个列名都改成大写双引号。 */
    static String qUpCols(String cols) {
        String[] parts = cols.split(",");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) sb.append(", ");
            String p = parts[i].trim();
            if (p.isEmpty()) continue;
            int as = p.toLowerCase().lastIndexOf(" as ");
            if (as >= 0) p = p.substring(0, as).trim();
            sb.append(qUp(p));
        }
        return sb.toString();
    }

    /** 列列表保持原样（去掉引号），用于 CREATE INDEX。 */
    static String plainCols(String cols) {
        return cols.replace("`", "").replace("\"", "").trim();
    }

    /** 取表引用（表名 + schema 前缀）。 */
    static String tableRef(String s, int tblIdx, int tp, String tname) {
        return s.substring(0, tblIdx + 5).trim() + " " + s.substring(tp, tp + identLength(s, tp));
    }

    static int skipSpaces(String s, int i) {
        while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        return i;
    }

    static boolean startsWithKeyword(String s, int i, String kw) {
        if (s == null || i < 0) return false;
        if (i + kw.length() > s.length()) return false;
        if (!s.regionMatches(true, i, kw, 0, kw.length())) return false;
        int after = i + kw.length();
        if (after >= s.length()) return true;
        char c = s.charAt(after);
        return !Character.isLetterOrDigit(c) && c != (char)95;
    }

    static boolean startsWithKeyword(String s, String kw) {
        return startsWithKeyword(s, 0, kw);
    }

    static int indexOfKeyword(String s, String kw, int from) {
        int n = s.length(), len = kw.length();
        for (int i = from; i + len <= n; i++) {
            if (i > 0) {
                char prev = s.charAt(i - 1);
                if (Character.isLetterOrDigit(prev) || prev == (char)95) continue;
            }
            if (s.regionMatches(true, i, kw, 0, len) && startsWithKeyword(s, i, kw)) return i;
        }
        return -1;
    }

    static String readIdent(String s, int i) {
        if (s == null || i >= s.length()) return null;
        char c = s.charAt(i);
        if (c == (char)96 || c == (char)34) {
            int j = i + 1;
            while (j < s.length()) {
                if (s.charAt(j) == c) return s.substring(i + 1, j);
                j++;
            }
            return null;
        }
        int j = i;
        while (j < s.length()) {
            char d = s.charAt(j);
            if (Character.isLetterOrDigit(d) || d == (char)95) { j++; continue; }
            break;
        }
        return (j == i) ? null : s.substring(i, j);
    }

    static int identLength(String s, int i) {
        if (s == null || i >= s.length()) return 0;
        char c = s.charAt(i);
        if (c == (char)96 || c == (char)34) {
            int j = i + 1;
            while (j < s.length()) {
                if (s.charAt(j) == c) return j - i + 1;
                j++;
            }
            return 0;
        }
        int j = i;
        while (j < s.length()) {
            char d = s.charAt(j);
            if (Character.isLetterOrDigit(d) || d == (char)95) { j++; continue; }
            break;
        }
        return j - i;
    }
}