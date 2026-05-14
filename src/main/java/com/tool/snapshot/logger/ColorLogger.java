package com.tool.snapshot.logger;

import java.io.*;
import java.time.*;
import java.time.format.*;

/**
 * 彩色日志输出器
 * 支持终端彩色输出和文件日志
 */
public class ColorLogger {

    private final String outputDir;
    private final PrintWriter fileWriter;
    private final DateTimeFormatter formatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");

    // ANSI 颜色码
    public static final String RESET = "\u001B[0m";
    public static final String RED = "\u001B[31m";
    public static final String GREEN = "\u001B[32m";
    public static final String YELLOW = "\u001B[33m";
    public static final String BLUE = "\u001B[34m";
    public static final String MAGENTA = "\u001B[35m";
    public static final String CYAN = "\u001B[36m";
    public static final String WHITE = "\u001B[37m";
    public static final String BOLD = "\u001B[1m";
    public static final String DIM = "\u001B[2m";

    public ColorLogger(String outputDir) {
        this.outputDir = outputDir;
        File dir = new File(outputDir);
        if (!dir.exists()) {
            dir.mkdirs();
        }

        try {
            String timestamp = Instant.now().atZone(ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
            File logFile = new File(dir, "snapshot_" + timestamp + ".log");
            fileWriter = new PrintWriter(new BufferedWriter(new FileWriter(logFile)), true);
            System.out.println(BOLD + CYAN + "日志文件: " + logFile.getAbsolutePath() + RESET);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * 格式化时间戳（相对于开始时间的偏移）
     */
    public String formatTime(long elapsedMs) {
        return String.format("+%05dms", elapsedMs);
    }

    /**
     * 普通信息 - 蓝色
     */
    public void info(String format, Object... args) {
        String message = String.format(format, args);
        println(BLUE + "[INFO]" + RESET + " " + message, "[INFO] " + message);
    }

    /**
     * 成功信息 - 绿色加粗
     */
    public void success(String format, Object... args) {
        String message = String.format(format, args);
        println(GREEN + BOLD + "[SUCCESS]" + RESET + " " + message, "[SUCCESS] " + message);
    }

    /**
     * 警告信息 - 黄色
     */
    public void warn(String format, Object... args) {
        String message = String.format(format, args);
        println(YELLOW + "[WARN]" + RESET + " " + message, "[WARN] " + message);
    }

    /**
     * 错误信息 - 红色加粗
     */
    public void error(String format, Object... args) {
        String message = String.format(format, args);
        println(RED + BOLD + "[ERROR]" + RESET + " " + message, "[ERROR] " + message);
    }

    /**
     * 线程创建事件 - 青色
     */
    public void threadEvent(String threadName, long threadId, String state) {
        String message = String.format("新线程: %s (ID=%d, %s)", threadName, threadId, state);
        println(CYAN + "[THREAD]" + RESET + " " + message, "[THREAD] " + message);
    }

    /**
     * 堆栈快照输出
     */
    public void stackSnapshot(String title, long elapsedMs, StackTraceElement[] stackTrace) {
        String timeStr = formatTime(elapsedMs);

        // 标题
        println(
            MAGENTA + BOLD + "━━━ " + title + " " + timeStr + " ━━━" + RESET,
            "━━━ " + title + " " + timeStr + " ━━━"
        );

        // 堆栈
        if (stackTrace != null && stackTrace.length > 0) {
            for (int i = 0; i < Math.min(stackTrace.length, 25); i++) {
                StackTraceElement element = stackTrace[i];
                String line = String.format("  at %s.%s(%s:%d)",
                        element.getClassName(),
                        element.getMethodName(),
                        element.getFileName(),
                        element.getLineNumber());

                // 根据包名着色
                String coloredLine;
                if (element.getClassName().startsWith("org.springframework")) {
                    coloredLine = CYAN + line + RESET;
                } else if (element.getClassName().startsWith("org.apache")) {
                    coloredLine = YELLOW + line + RESET;
                } else if (element.getClassName().startsWith("java.") ||
                           element.getClassName().startsWith("jdk.")) {
                    coloredLine = DIM + line + RESET;
                } else if (element.getClassName().startsWith("com.")) {
                    coloredLine = GREEN + BOLD + line + RESET;
                } else {
                    coloredLine = WHITE + line + RESET;
                }

                println(coloredLine, line);
            }

            if (stackTrace.length > 25) {
                String more = String.format("  ... 还有 %d 层", stackTrace.length - 25);
                println(DIM + more + RESET, more);
            }
        }

        // 分隔符
        println(
            MAGENTA + BOLD + "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━" + RESET,
            "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"
        );
    }

    /**
     * 线程数量变化
     */
    public void threadCount(long elapsedMs, int count) {
        String timeStr = formatTime(elapsedMs);
        String message = String.format("[%s] 线程总数: %d", timeStr, count);
        println(WHITE + BOLD + message + RESET, message);
    }

    /**
     * 标题
     */
    public void title(String text) {
        String line = "═".repeat(60);
        String consoleOut = "\n" + BOLD + GREEN + line + "\n  " + text + "\n" + line + RESET + "\n";
        String fileOut = "\n" + line + "\n  " + text + "\n" + line + "\n";
        println(consoleOut, fileOut);
    }

    /**
     * 分隔线
     */
    public void separator() {
        String line = "─".repeat(60);
        println(DIM + line + RESET, line);
    }

    /**
     * 输出原始文本
     */
    public void raw(String text) {
        println(text, text);
    }

    /**
     * 输出阶段信息
     */
    public void phase(int index, long elapsedMs, String phaseName) {
        String timeStr = formatTime(elapsedMs);
        String message = String.format("  %d. [%s] %s", index, timeStr, phaseName);

        // 根据阶段类型着色
        String color;
        if (phaseName.contains("Bean")) {
            color = CYAN;
        } else if (phaseName.contains("配置")) {
            color = YELLOW;
        } else if (phaseName.contains("服务器") || phaseName.contains("Tomcat")) {
            color = MAGENTA;
        } else {
            color = WHITE;
        }

        println(color + message + RESET, message);
    }

    private void println(String consoleOutput, String fileOutput) {
        System.out.println(consoleOutput);
        if (fileWriter != null) {
            fileWriter.println(fileOutput);
            fileWriter.flush();
        }
    }

    /**
     * 关闭日志文件
     */
    public void close() {
        if (fileWriter != null) {
            fileWriter.close();
        }
    }
}
