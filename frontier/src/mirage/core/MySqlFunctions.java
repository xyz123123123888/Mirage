package mirage.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;

/**
 * 注册到 H2 的 MySQL 兼容函数。
 * 全部以 "FOR \"mirage.core.MySqlFunctions.xxx\"" 方式引用，
 * 避免 H2 在运行时动态编译 Java 源码（Java 25 下会产生 class 69，
 * H2 自身 ClassReader 不支持，报 Unsupported class file major version 69）。
 */
public class MySqlFunctions {

    /** REVERSE(s) */
    public static String reverse(String s) {
        return s == null ? null : new StringBuilder(s).reverse().toString();
    }

    /** SUBSTRING_INDEX(s, delim, count) */
    public static String substringIndex(String s, String delim, int count) {
        if (s == null || delim == null || delim.isEmpty()) return s;
        String[] parts = s.split(java.util.regex.Pattern.quote(delim), -1);
        if (count > 0) {
            if (count >= parts.length) return s;
            return String.join(delim, java.util.Arrays.copyOfRange(parts, 0, count));
        } else {
            int n = -count;
            if (n >= parts.length) return s;
            return String.join(delim, java.util.Arrays.copyOfRange(parts, parts.length - n, parts.length));
        }
    }

    /** FIELD(target, list...) */
    public static int field(String target, String... list) {
        if (target == null) return 0;
        for (int i = 0; i < list.length; i++) {
            if (target.equals(list[i])) return i + 1;
        }
        return 0;
    }

    /** DATE(ts) */
    public static Timestamp date(Timestamp ts) {
        return ts == null ? null : Timestamp.valueOf(ts.toLocalDateTime().toLocalDate().atStartOfDay());
    }

    /** TIME(ts) */
    public static java.sql.Time time(Timestamp ts) {
        return ts == null ? null : java.sql.Time.valueOf(ts.toLocalDateTime().toLocalTime());
    }

    /** MySQL DATE_FORMAT(ts, '%Y-%m-%d')。格式符：%Y %y %m %c %d %e %H %h %i %s %M %b %W %a %T %p %% */
    public static String dateFormat(Timestamp ts, String fmt) {
        if (ts == null) return null;
        String j = fmt.replace("%Y","yyyy").replace("%y","yy")
                .replace("%m","MM").replace("%c","M")
                .replace("%d","dd").replace("%e","d")
                .replace("%H","HH").replace("%h","hh")
                .replace("%i","mm").replace("%s","ss")
                .replace("%M","MMMM").replace("%b","MMM")
                .replace("%W","EEEE").replace("%a","EEE")
                .replace("%T","HH:mm:ss").replace("%p","a")
                .replace("%%","%");
        try {
            return new java.text.SimpleDateFormat(j).format(ts);
        } catch (Exception e) {
            return fmt;
        }
    }

    // ===== 加密 / 编码 =====

    /** MD5(s) - 32 位小写十六进制 */
    public static String md5(String s) {
        if (s == null) return null;
        try {
            return toHex(MessageDigest.getInstance("MD5"), s.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) { return null; }
    }

    /** SHA1(s) - 40 位小写十六进制 */
    public static String sha1(String s) {
        if (s == null) return null;
        try {
            return toHex(MessageDigest.getInstance("SHA-1"), s.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) { return null; }
    }

    /** SHA2(s, bits) - bits 支持 224/256/384/512 */
    public static String sha2(String s, int bits) {
        if (s == null) return null;
        String algo;
        switch (bits) {
            case 224: algo = "SHA-224"; break;
            case 256: algo = "SHA-256"; break;
            case 384: algo = "SHA-384"; break;
            case 512: algo = "SHA-512"; break;
            default: return null;
        }
        try {
            return toHex(MessageDigest.getInstance(algo), s.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) { return null; }
    }

    /** HEX(s) - 按 UTF-8 编码转大写十六进制 */
    public static String hex(String s) {
        if (s == null) return "";
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(String.format("%02X", x & 0xFF));
        return sb.toString();
    }

    /** UNHEX(h) - 十六进制解码为 UTF-8 字符串 */
    public static String unhex(String h) {
        if (h == null) return null;
        int n = h.length();
        if (n % 2 != 0) return null;
        byte[] out = new byte[n / 2];
        for (int i = 0; i < n; i += 2) {
            int hi = Character.digit(h.charAt(i), 16);
            int lo = Character.digit(h.charAt(i + 1), 16);
            if (hi < 0 || lo < 0) return null;
            out[i / 2] = (byte) ((hi << 4) | lo);
        }
        return new String(out, StandardCharsets.UTF_8);
    }

    // ===== JSON 函数（简化版，支持 $.key / $[idx] / 嵌套）=====

    /** JSON_EXTRACT(json, path) */
    public static String jsonExtract(String json, String path) {
        if (json == null || path == null) return null;
        return jsonTraverse(json.trim(), path.trim());
    }

    /** JSON_UNQUOTE(s) - 去掉首尾引号并反转义 */
    public static String jsonUnquote(String s) {
        if (s == null) return null;
        String t = s.trim();
        if (t.length() >= 2 && t.startsWith("\"") && t.endsWith("\"")) {
            t = t.substring(1, t.length() - 1);
            t = t.replace("\\\"", "\"").replace("\\\\", "\\").replace("\\/", "/");
            t = t.replace("\\n", "\n").replace("\\t", "\t").replace("\\r", "\r");
        }
        return t;
    }

    /** JSON_LENGTH(json) - 数组元素数 / 对象键数 / 标量为 1 */
    public static int jsonLength(String json) {
        if (json == null) return 0;
        String t = json.trim();
        if (t.startsWith("[") || t.startsWith("{")) {
            String open = t.substring(0, 1);
            String close = open.equals("[") ? "]" : "}";
            if (t.equals(open + close)) return 0;
            int count = 1; int depth = 0; boolean inStr = false;
            for (int i = 1; i < t.length() - 1; i++) {
                char c = t.charAt(i);
                if (inStr) { if (c == '\\') i++; else if (c == '"') inStr = false; continue; }
                if (c == '"') inStr = true;
                else if (c == '[' || c == '{') depth++;
                else if (c == ']' || c == '}') depth--;
                else if (c == ',' && depth == 0) count++;
            }
            return count;
        }
        return 1;
    }

    // ===== 内部辅助 =====

    private static String toHex(MessageDigest md, byte[] data) {
        byte[] digest = md.digest(data);
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) sb.append(String.format("%02x", b & 0xFF));
        return sb.toString();
    }

    private static String jsonTraverse(String json, String path) {
        if (path.equals("$")) return json;
        String p = path;
        if (p.startsWith("$")) p = p.substring(1);
        String cur = json;
        int i = 0;
        while (i < p.length()) {
            char c = p.charAt(i);
            if (c == '.') {
                i++;
                int start = i;
                while (i < p.length() && p.charAt(i) != '.' && p.charAt(i) != '[') i++;
                String key = p.substring(start, i);
                cur = jsonGetKey(cur, key);
                if (cur == null) return null;
            } else if (c == '[') {
                int end = p.indexOf(']', i);
                if (end < 0) return null;
                int idx;
                try { idx = Integer.parseInt(p.substring(i + 1, end)); } catch (Exception e) { return null; }
                cur = jsonGetIndex(cur, idx);
                if (cur == null) return null;
                i = end + 1;
            } else i++;
        }
        return cur;
    }

    private static String jsonGetKey(String json, String key) {
        String t = json.trim();
        if (!t.startsWith("{")) return null;
        int pos = 1;
        while (pos < t.length()) {
            int k = t.indexOf('"', pos);
            if (k < 0) return null;
            int ke = k + 1;
            while (ke < t.length() && t.charAt(ke) != '"') { if (t.charAt(ke) == '\\') ke++; ke++; }
            String kName = t.substring(k + 1, ke);
            int colon = t.indexOf(':', ke + 1);
            if (colon < 0) return null;
            int vStart = colon + 1;
            while (vStart < t.length() && Character.isWhitespace(t.charAt(vStart))) vStart++;
            int vEnd = findValueEnd(t, vStart);
            if (vEnd < 0) return null;
            if (kName.equals(key)) return t.substring(vStart, vEnd).trim();
            int next = t.indexOf(',', vEnd);
            if (next < 0) return null;
            pos = next + 1;
        }
        return null;
    }

    private static String jsonGetIndex(String json, int idx) {
        String t = json.trim();
        if (!t.startsWith("[")) return null;
        int pos = 1; int cur = 0;
        while (pos < t.length()) {
            while (pos < t.length() && (Character.isWhitespace(t.charAt(pos)) || t.charAt(pos) == ',')) pos++;
            if (pos >= t.length() || t.charAt(pos) == ']') return null;
            int vEnd = findValueEnd(t, pos);
            if (vEnd < 0) return null;
            if (cur == idx) return t.substring(pos, vEnd).trim();
            cur++;
            pos = vEnd;
        }
        return null;
    }

    private static int findValueEnd(String t, int start) {
        char c = t.charAt(start);
        if (c == '"') {
            int i = start + 1;
            while (i < t.length()) { if (t.charAt(i) == '\\') i += 2; else if (t.charAt(i) == '"') return i + 1; else i++; }
            return -1;
        }
        if (c == '{' || c == '[') {
            int depth = 0; boolean inStr = false;
            for (int i = start; i < t.length(); i++) {
                char ch = t.charAt(i);
                if (inStr) { if (ch == '\\') i++; else if (ch == '"') inStr = false; continue; }
                if (ch == '"') inStr = true;
                else if (ch == '{' || ch == '[') depth++;
                else if (ch == '}' || ch == ']') { depth--; if (depth == 0) return i + 1; }
            }
            return -1;
        }
        int i = start;
        while (i < t.length() && t.charAt(i) != ',' && t.charAt(i) != ']' && t.charAt(i) != '}') i++;
        return i;
    }
    // ===== 补全函数（Mirage 9.0.0 新增）=====

    /** ELT(n, str1, str2, ...) - 返回第 n 个字符串（n 从 1 开始）。 */
    public static String elt(int n, String... list) {
        if (n < 1 || n > list.length) return null;
        return list[n - 1];
    }

    /** FIND_IN_SET(str, strlist) - 返回 str 在逗号分隔列表中的位置（1 起），找不到返回 0。 */
    public static int findInSet(String str, String strlist) {
        if (str == null || strlist == null) return 0;
        String[] parts = strlist.split(",", -1);
        for (int i = 0; i < parts.length; i++) {
            if (str.equals(parts[i].trim())) return i + 1;
        }
        return 0;
    }

    /** FORMAT(x, d) - 千分位数字格式化，保留 d 位小数。 */
    public static String format(double x, int d) {
        if (d < 0) d = 0;
        if (d > 30) d = 30;
        java.math.BigDecimal bd = new java.math.BigDecimal(Double.toString(x));
        bd = bd.setScale(d, java.math.RoundingMode.HALF_UP);
        String plain = bd.toPlainString();
        boolean neg = plain.startsWith("-");
        if (neg) plain = plain.substring(1);
        int dot = plain.indexOf('.');
        String intPart = dot < 0 ? plain : plain.substring(0, dot);
        String decPart = dot < 0 ? "" : plain.substring(dot);
        StringBuilder sb = new StringBuilder();
        int c = 0;
        for (int i = intPart.length() - 1; i >= 0; i--) {
            sb.append(intPart.charAt(i));
            c++;
            if (c % 3 == 0 && i > 0) sb.append(',');
        }
        String out = sb.reverse().toString() + decPart;
        return neg ? "-" + out : out;
    }

    /** POW(x, y) - x 的 y 次方。 */
    public static double pow(double x, double y) {
        return Math.pow(x, y);
    }

    /** TO_BASE64(str) - Base64 编码。 */
    public static String toBase64(String s) {
        if (s == null) return null;
        return java.util.Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    /** FROM_BASE64(str) - Base64 解码。 */
    public static String fromBase64(String s) {
        if (s == null) return null;
        try {
            return new String(java.util.Base64.getDecoder().decode(s.trim()), StandardCharsets.UTF_8);
        } catch (Exception e) { return null; }
    }

    /** ADDDATE(date, INTERVAL n unit) - 已在方言层翻译，这里提供同义函数。 */
    public static Timestamp addDate(Timestamp ts, int n, String unit) {
        if (ts == null) return null;
        java.time.LocalDateTime t = ts.toLocalDateTime();
        if (unit == null) return ts;
        String u = unit.toUpperCase();
        if (u.startsWith("SECOND")) t = t.plusSeconds(n);
        else if (u.startsWith("MINUTE")) t = t.plusMinutes(n);
        else if (u.startsWith("HOUR")) t = t.plusHours(n);
        else if (u.startsWith("DAY")) t = t.plusDays(n);
        else if (u.startsWith("WEEK")) t = t.plusWeeks(n);
        else if (u.startsWith("MONTH")) t = t.plusMonths(n);
        else if (u.startsWith("YEAR")) t = t.plusYears(n);
        return Timestamp.valueOf(t);
    }

    /** ADDTIME(t1, t2) - 时间相加。 */
    public static Timestamp addTime(Timestamp ts, String t2) {
        if (ts == null || t2 == null) return null;
        try {
            java.time.LocalTime lt = java.time.LocalTime.parse(t2.length() > 8 ? t2.substring(0, 8) : t2);
            return Timestamp.valueOf(ts.toLocalDateTime().plusNanos(lt.toNanoOfDay()));
        } catch (Exception e) { return null; }
    }

    /** TIME_TO_SEC(t) - 把 TIME 转成秒数。 */
    public static long timeToSec(String t) {
        if (t == null) return 0;
        String[] p = t.trim().split(":");
        try {
            long h = Long.parseLong(p[0]);
            long m = p.length > 1 ? Long.parseLong(p[1]) : 0;
            double sec = p.length > 2 ? Double.parseDouble(p[2]) : 0;
            return h * 3600L + m * 60L + (long) sec;
        } catch (Exception e) { return 0; }
    }

    /** SEC_TO_TIME(n) - 秒数转 TIME 字符串。 */
    public static String secToTime(long n) {
        long h = n / 3600, m = (n % 3600) / 60, s = n % 60;
        return String.format("%02d:%02d:%02d", h, m, s);
    }

    /** MAKETIME(h, m, s) - 由时分秒构造 TIME。 */
    public static String makeTime(int h, int m, int s) {
        return String.format("%02d:%02d:%02d", h, m, s);
    }

    /** MAKEDATE(year, dayofyear) - 由年 + 年内第几天构造日期。 */
    public static String makeDate(int year, int day) {
        try {
            return java.time.LocalDate.ofYearDay(year, day).toString();
        } catch (Exception e) { return null; }
    }

    /** TO_DAYS(date) - 日期距 0000-00-00 的天数。 */
    public static long toDays(Timestamp ts) {
        if (ts == null) return 0;
        return ts.toLocalDateTime().toLocalDate().toEpochDay() + 719162L;
    }

    /** FROM_DAYS(n) - 天数转日期。 */
    public static String fromDays(long n) {
        return java.time.LocalDate.ofEpochDay(n - 719162L).toString();
    }

    /** TIME_FORMAT(t, fmt) - TIME 的格式化（DATE_FORMAT 的 TIME 版）。 */
    public static String timeFormat(String t, String fmt) {
        if (t == null || fmt == null) return null;
        try {
            java.time.LocalTime lt = java.time.LocalTime.parse(t.length() > 8 ? t.substring(0, 8) : t);
            String j = fmt.replace("%H","HH").replace("%h","hh").replace("%i","mm")
                    .replace("%s","ss").replace("%S","ss").replace("%T","HH:mm:ss").replace("%p","a");
            return new java.text.SimpleDateFormat(j).format(new java.util.Date(lt.toNanoOfDay() / 1000000L));
        } catch (Exception e) { return t; }
    }

    /** WEEKDAY(d) - 星期几（0=周一 .. 6=周日）。 */
    public static int weekday(Timestamp ts) {
        if (ts == null) return 0;
        return ts.toLocalDateTime().getDayOfWeek().getValue() - 1;
    }

    /** YEARWEEK(d) - 年 + 周数。 */
    public static int yearWeek(Timestamp ts) {
        if (ts == null) return 0;
        java.time.temporal.WeekFields wf = java.time.temporal.WeekFields.of(java.util.Locale.CHINA);
        return ts.toLocalDateTime().get(wf.weekBasedYear()) * 100 + ts.toLocalDateTime().get(wf.weekOfWeekBasedYear());
    }

    /** MICROSECOND(t) - 微秒部分。 */
    public static int microsecond(Timestamp ts) {
        if (ts == null) return 0;
        return ts.getNanos() / 1000;
    }

    /** UNIX_TIMESTAMP() / UNIX_TIMESTAMP(dt) - Unix 时间戳。 */
    public static long unixTimestamp(Timestamp ts) {
        if (ts == null) return System.currentTimeMillis() / 1000L;
        return ts.getTime() / 1000L;
    }

    /** PERIOD_ADD(p, n) - 期间（YYYYMM）加 n 个月。 */
    public static String periodAdd(String p, int n) {
        if (p == null) return null;
        try {
            int y = Integer.parseInt(p.substring(0, 4));
            int m = Integer.parseInt(p.substring(4, 6));
            int total = y * 12 + (m - 1) + n;
            return String.format("%04d%02d", total / 12, total % 12 + 1);
        } catch (Exception e) { return null; }
    }

    /** PERIOD_DIFF(p1, p2) - 两个期间相差的月数。 */
    public static int periodDiff(String p1, String p2) {
        if (p1 == null || p2 == null) return 0;
        try {
            int y1 = Integer.parseInt(p1.substring(0, 4)), m1 = Integer.parseInt(p1.substring(4, 6));
            int y2 = Integer.parseInt(p2.substring(0, 4)), m2 = Integer.parseInt(p2.substring(4, 6));
            return (y1 * 12 + m1) - (y2 * 12 + m2);
        } catch (Exception e) { return 0; }
    }

    /** JSON_CONTAINS(json, val, path) - 判断路径下是否包含值。 */
    public static int jsonContains(String json, String val, String path) {
        if (json == null || val == null) return 0;
        String found = jsonTraverse(json.trim(), path == null ? "$" : path.trim());
        if (found == null) return 0;
        String target = val.trim();
        if (target.equals(found)) return 1;
        try {
            if (found.equalsIgnoreCase(target)) return 1;
        } catch (Exception ignore) {}
        return 0;
    }
    /** LAST_DAY(d) - 返回日期所在月份的最后一天。
     *  H2 2.x 内置此函数但 H2 1.4.200（Java 8 路径）没有，故自带实现。
     *  返回 java.sql.Date 以对齐 H2 2.x 的 DATE 类型（MySQL LAST_DAY() 也返回 DATE）。 */
    public static java.sql.Date lastDay(Timestamp ts) {
        if (ts == null) return null;
        return java.sql.Date.valueOf(ts.toLocalDateTime().toLocalDate().withDayOfMonth(
                ts.toLocalDateTime().toLocalDate().lengthOfMonth()));
    }
}
