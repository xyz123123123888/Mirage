package mirage.core;

import java.io.*;
import java.text.SimpleDateFormat;
import java.util.Date;

/** 终端彩色日志。 */
public class Console {
    // ANSI 颜色
    private static final String RESET = "\u001B[0m";
    private static final String GRAY = "\u001B[90m";
    private static final String RED = "\u001B[31m";
    private static final String GREEN = "\u001B[32m";
    private static final String YELLOW = "\u001B[33m";
    private static final String BLUE = "\u001B[34m";
    private static final String CYAN = "\u001B[36m";
    private static final String BOLD = "\u001B[1m";

    static boolean color = true;
    static boolean toConsole = true;
    /** 日志文件最低输出级别：0=DEBUG 1=INFO 2=WARN 3=ERROR（来自 log.level）。 */
    static int minLevel = 1;
    /** 控制台最低输出级别：0=DEBUG 1=INFO（来自 log.console-level），独立于日志文件级别。 */
    static int consoleLevel = 1;

    static void setLevel(String name) {
        minLevel = parseLevel(name, 1);
    }

    /** 控制台级别：只支持 DEBUG / INFO（控制台不刷 WARN/ERROR 细节，避免刷屏）。 */
    static void setConsoleLevel(String name) {
        consoleLevel = parseLevel(name, 1);
        if (consoleLevel > 1) consoleLevel = 1;
    }

    private static int parseLevel(String name, int def) {
        if (name == null) return def;
        switch (name.trim().toUpperCase()) {
            case "DEBUG": return 0;
            case "INFO":  return 1;
            case "WARN":  return 2;
            case "ERROR": return 3;
            default: return def;
        }
    }

    static void disableColor() { color = false; }

    private static String c(String code, String s) { return color ? code + s + RESET : s; }
    private static String ts() { return new SimpleDateFormat("HH:mm:ss").format(new Date()); }

    /**
     * 启动横幅（最先输出）。
     * 包含版本、说明与 Java 运行时信息；细节由后续 INFO 行给出。
     */
    public static void banner(String name, String version) {
        line();
        emit(c(BOLD + CYAN, "  " + name) + " " + c(GRAY, version));
        emit(c(GRAY, "  A MySQL-compatible proxy backed by H2."));
        line();
        info("Java运行时", System.getProperty("java.version"));
        line();
    }

    private static void line() {
        emit(c(GRAY, "  ────────────────────────────────────────"));
    }

    private static void info(String k, String v) {
        emit("  " + c(GRAY, pad(k, 10)) + v);
    }

    /**
     * 横幅等"原始块"输出：不加时间戳 / 级别标签，保持规划中的原始排版。
     * MC 插件接管时同样直出（宿主 logger 会自行加前缀）。
     */
    private static void emit(String s) {
        LogSink.raw(s);
    }

    private static String pad(String s, int n) {
        StringBuilder sb = new StringBuilder(s);
        while (sb.length() < n) sb.append(" ");
        return sb.toString();
    }

    public static void info(String msg) { print(GREEN, "INFO", 1, msg); }
    public static void warn(String msg) { print(YELLOW, "WARN", 2, msg); }
    public static void error(String msg) { print(RED, "ERROR", 3, msg); }
    public static void debug(String msg) { print(GRAY, "DEBUG", 0, msg); }
    public static void conn(String msg) { print(BLUE, "CONN", 1, msg); }

    private static void print(String color, String level, int rank, String msg) {
        if (!toConsole || rank < minLevel || rank < consoleLevel) return;
        // 时间戳 / 级别标签 / 颜色统一由 LogSink 负责，避免重复加前缀
        if (rank >= 3) LogSink.error(msg);
        else if (rank >= 2) LogSink.warn(msg);
        else if (rank == 0) LogSink.debug(msg);
        else LogSink.info(msg);
    }
}
