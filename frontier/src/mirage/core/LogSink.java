package mirage.core;

import java.io.PrintStream;

/**
 * 日志出口（可注入）。
 * MC 插件通过 setHandler 把日志接到 plugin.getLogger()，
 * 避免使用 System.out/err 被服务端标为 ERROR 或触发 Nag 警告。
 * 独立运行时 handler 为 null，回退到 System.out/err。
 */
public final class LogSink {
    private LogSink() {}

    public interface Handler {
        void info(String msg);
        void warn(String msg);
        void error(String msg);
    }

    private static volatile Handler handler;

    /**
     * 控制台 / 宿主 logger 的最低输出级别：0=DEBUG 1=INFO 2=WARN 3=ERROR。
     * 由 log.console-level 控制（与日志文件级别 log.level 相互独立）。
     */
    private static volatile int minLevel = 1;

    public static void setHandler(Handler h) { handler = h; }

    /** 设置控制台级别（log.console-level）。 */
    public static void setLevel(String name) {
        if (name == null) return;
        switch (name.trim().toUpperCase()) {
            case "DEBUG": minLevel = 0; break;
            case "INFO":  minLevel = 1; break;
            case "WARN":  minLevel = 2; break;
            case "ERROR": minLevel = 3; break;
            default: break;
        }
    }

    /**
     * 独立运行时的标准输出流。
     *
     * 编码必须与**控制台代码页**一致，否则中文乱码：
     *  - Windows 中文控制台（代码页 936 / GBK）-> 用 GBK
     *  - 现代终端 / UTF-8 代码页（65001）-> 用 UTF-8
     *  - Unix / macOS -> 默认 UTF-8
     *
     * 检测顺序：sun.stdout.encoding -> stdout.encoding -> 平台默认。
     */
    private static final PrintStream OUT = consoleStream(System.out);
    private static final PrintStream ERR = consoleStream(System.err);

    /** 推测控制台使用的字符编码名。 */
    private static String consoleCharset() {
        try {
            String enc = System.getProperty("sun.stdout.encoding");
            if (enc == null || enc.isEmpty()) enc = System.getProperty("stdout.encoding");
            if (enc != null && !enc.isEmpty()) {
                String e = enc.toUpperCase();
                // JDK 18+ 默认 stdout.encoding=UTF-8，但 Windows 控制台仍是 GBK，
                // 此时以 native.encoding / file.encoding 为准
                if (e.startsWith("UTF-8") || e.startsWith("UTF8")) {
                    String nat = System.getProperty("native.encoding");
                    if (nat != null && !nat.isEmpty()) {
                        String n = nat.toUpperCase();
                        if (n.startsWith("GB") || n.startsWith("CP936") || n.startsWith("WINDOWS-936")) return "GBK";
                    }
                    return "UTF-8";
                }
                if (e.startsWith("GB") || e.contains("936")) return "GBK";
                if (e.startsWith("CP1252") || e.startsWith("WINDOWS-1252")) return "windows-1252";
                return enc;
            }
        } catch (Exception ignore) {}
        String os = System.getProperty("os.name", "").toLowerCase();
        if (os.contains("win")) return "GBK";
        return "UTF-8";
    }

    /** 用控制台编码包装标准输出流（失败则退回原流）。 */
    private static PrintStream consoleStream(PrintStream s) {
        try {
            String cs = consoleCharset();
            return new PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), true, cs);
        } catch (Exception e) {
            try {
                return new PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.err), true, "UTF-8");
            } catch (Exception e2) {
                return s;
            }
        }
    }

    // ===== 级别标签与颜色 =====

    private static final String RESET = "\u001B[0m";
    private static final String GRAY = "\u001B[90m";
    private static final String RED = "\u001B[31m";
    private static final String GREEN = "\u001B[32m";
    private static final String YELLOW = "\u001B[33m";

    /** 是否给标签上色（MC 宿主接管时关闭，避免污染宿主日志）。 */
    private static volatile boolean color = true;

    /** 设置是否上色。 */
    public static void setColor(boolean on) { color = on; }

    private static String time() {
        return "[" + new java.text.SimpleDateFormat("HH:mm:ss").format(new java.util.Date()) + "]";
    }

    /** 拼装带时间戳 + 级别标签（+颜色）的日志行。 */
    static String format(String level, String colorCode, String msg) {
        String tag = color ? colorCode + level + RESET : level;
        return time() + " " + tag + "  " + msg;
    }

    /**
     * 原始输出：不含时间戳 / 级别标签 / 颜色。
     * 用于启动横幅这类需要保持原始排版的文本块。
     */
    public static void raw(String msg) {
        Handler h = handler;
        if (h != null) { h.info(msg); return; }
        OUT.println(msg);
    }

    public static void info(String msg) {
        if (minLevel > 1) return;
        String line = format("INFO", GREEN, msg);
        Handler h = handler;
        if (h != null) { h.info(line); return; }
        OUT.println(line);
    }

    public static void warn(String msg) {
        if (minLevel > 2) return;
        String line = format("WARN", YELLOW, msg);
        Handler h = handler;
        if (h != null) { h.warn(line); return; }
        OUT.println(line);
    }

    public static void error(String msg) {
        if (minLevel > 3) return;
        String line = format("ERROR", RED, msg);
        Handler h = handler;
        if (h != null) { h.error(line); return; }
        ERR.println(line);
    }

    /** DEBUG 级别输出（仅 log.level=DEBUG 时可见）。 */
    public static void debug(String msg) {
        if (minLevel > 0) return;
        String line = format("DEBUG", GRAY, msg);
        Handler h = handler;
        if (h != null) { h.info(line); return; }
        OUT.println(line);
    }
}
