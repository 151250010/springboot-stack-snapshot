package com.tool.snapshot.analyzer;

import com.tool.snapshot.collector.DataCollector;
import com.tool.snapshot.collector.DataCollector.MainThreadSnapshot;
import com.tool.snapshot.collector.DataCollector.AllThreadsSnapshot;
import com.tool.snapshot.collector.DataCollector.ThreadEvent;
import com.tool.snapshot.collector.DataCollector.ThreadEventType;
import com.tool.snapshot.logger.ColorLogger;

import java.time.*;
import java.util.*;
import java.util.stream.*;

/**
 * 快照分析器
 * 分析采集到的线程快照数据，生成可视化报告
 */
public class SnapshotAnalyzer {

    private final DataCollector collector;
    private final ColorLogger logger;

    public SnapshotAnalyzer(DataCollector collector, ColorLogger logger) {
        this.collector = collector;
        this.logger = logger;
    }

    /**
     * 生成完整的分析报告
     */
    public void generateReport() {
        logger.title("Spring Boot 启动分析报告");

        printSummary();
        printMainThreadTimeline();
        printThreadLifecycleReport();
        printThreadCountTimeline();
        printKeyPhases();
    }

    /**
     * 打印摘要信息
     */
    private void printSummary() {
        logger.title("┃ 摘要");

        List<MainThreadSnapshot> mainSnapshots = collector.getMainSnapshots();
        List<AllThreadsSnapshot> allSnapshots = collector.getAllSnapshots();
        List<ThreadEvent> events = collector.getThreadEvents();

        if (mainSnapshots.isEmpty() && allSnapshots.isEmpty()) {
            logger.warn("未采集到任何数据");
            return;
        }

        // 计算总时长
        long totalMs = 0;
        if (!mainSnapshots.isEmpty()) {
            totalMs = mainSnapshots.get(mainSnapshots.size() - 1).elapsedMs();
        } else if (!allSnapshots.isEmpty()) {
            totalMs = allSnapshots.get(allSnapshots.size() - 1).elapsedMs();
        }

        long threadCreations = events.stream().filter(e -> e.type() == ThreadEventType.CREATED).count();

        logger.info("采集总时长: %d ms (%.2f 秒)", totalMs, totalMs / 1000.0);
        logger.info("Main 线程快照数: %d (间隔 ~%d ms)",
                mainSnapshots.size(),
                mainSnapshots.size() > 1 ? totalMs / (mainSnapshots.size() - 1) : 0);
        logger.info("全部线程快照数: %d", allSnapshots.size());
        logger.info("新创建线程数: %d", threadCreations);

        // 最终线程数
        if (!allSnapshots.isEmpty()) {
            logger.info("最终线程数: %d", allSnapshots.get(allSnapshots.size() - 1).threadCount());
        }

        logger.separator();
    }

    /**
     * 打印 Main 线程时间线
     */
    private void printMainThreadTimeline() {
        logger.title("┃ Main 线程堆栈时间线");

        List<MainThreadSnapshot> snapshots = collector.getMainSnapshots();

        if (snapshots.isEmpty()) {
            logger.warn("未采集到 Main 线程快照");
            return;
        }

        // 采样输出（最多 10 个快照）
        int step = Math.max(1, snapshots.size() / 10);

        for (int i = 0; i < snapshots.size(); i += step) {
            MainThreadSnapshot snapshot = snapshots.get(i);
            String title = String.format("快照 #%d", i + 1);
            logger.stackSnapshot(title, snapshot.elapsedMs(), snapshot.stackTrace());
        }

        logger.separator();
    }

    /**
     * 打印线程生命周期报告
     */
    private void printThreadLifecycleReport() {
        logger.title("┃ 线程生命周期");

        List<ThreadEvent> events = collector.getThreadEvents();

        if (events.isEmpty()) {
            logger.warn("未检测到线程创建事件");
            return;
        }

        // 按时间排序
        List<ThreadEvent> sortedEvents = events.stream()
                .sorted(Comparator.comparing(ThreadEvent::timestamp))
                .toList();

        for (ThreadEvent event : sortedEvents) {
            String icon = event.type() == ThreadEventType.CREATED ? "➕" : "➖";
            String color;

            if (event.threadName().contains("http-nio") || event.threadName().contains("tomcat")) {
                color = ColorLogger.CYAN; // Web 线程
            } else if (event.threadName().contains("scheduler") || event.threadName().contains("task")) {
                color = ColorLogger.YELLOW; // 调度线程
            } else if (event.threadName().contains("pool") || event.threadName().contains("executor")) {
                color = ColorLogger.MAGENTA; // 线程池
            } else {
                color = ColorLogger.WHITE;
            }

            String message = String.format("  [%s] %s %s (ID=%d) - %s",
                    logger.formatTime(Duration.between(collector.getStartTime(), event.timestamp()).toMillis()),
                    icon,
                    event.threadName(),
                    event.threadId(),
                    event.state());

            logger.raw(color + message + ColorLogger.RESET);
        }

        logger.separator();
    }

    /**
     * 打印线程数量变化时间线
     */
    private void printThreadCountTimeline() {
        logger.title("┃ 线程数量变化");

        List<AllThreadsSnapshot> snapshots = collector.getAllSnapshots();

        if (snapshots.isEmpty()) {
            logger.warn("未采集到线程快照");
            return;
        }

        // 找到最大线程数用于缩放
        int maxThreads = snapshots.stream().mapToInt(AllThreadsSnapshot::threadCount).max().orElse(0);

        // 采样输出（最多 20 个点）
        int step = Math.max(1, snapshots.size() / 20);

        for (int i = 0; i < snapshots.size(); i += step) {
            AllThreadsSnapshot snapshot = snapshots.get(i);
            int barLength = maxThreads > 0 ? (int) ((double) snapshot.threadCount() / maxThreads * 30) : 0;
            String bar = "█".repeat(Math.max(0, barLength));

            String line = String.format("  [%s] %4d 线程 | %s",
                    logger.formatTime(snapshot.elapsedMs()),
                    snapshot.threadCount(),
                    bar);

            logger.raw(ColorLogger.WHITE + line + ColorLogger.RESET);
        }

        logger.separator();
    }

    /**
     * 打印关键阶段分析
     */
    private void printKeyPhases() {
        logger.title("┃ 启动关键阶段分析");

        List<MainThreadSnapshot> snapshots = collector.getMainSnapshots();

        if (snapshots.isEmpty()) {
            logger.warn("无法分析关键阶段");
            return;
        }

        // 分析关键阶段
        List<String> phases = new ArrayList<>();
        Map<String, Long> phaseTimings = new HashMap<>();

        for (MainThreadSnapshot snapshot : snapshots) {
            String phase = identifyPhase(snapshot.stackTrace());
            if (phase != null && !phases.contains(phase)) {
                phases.add(phase);
                phaseTimings.put(phase, snapshot.elapsedMs());
            }
        }

        if (phases.isEmpty()) {
            logger.info("未识别到明确的启动阶段");
            return;
        }

        for (int i = 0; i < phases.size(); i++) {
            String phase = phases.get(i);
            long timing = phaseTimings.get(phase);
            logger.phase(i + 1, timing, phase);
        }

        logger.separator();
    }

    /**
     * 识别当前堆栈所属的启动阶段
     */
    private String identifyPhase(StackTraceElement[] stackTrace) {
        if (stackTrace == null || stackTrace.length == 0) return null;

        for (StackTraceElement element : stackTrace) {
            String className = element.getClassName();

            if (className.contains("AbstractApplicationContext") &&
                element.getMethodName().contains("refresh")) {
                return "Spring 容器刷新";
            }

            if (className.contains("AbstractAutowireCapableBeanFactory") ||
                className.contains("DefaultListableBeanFactory")) {
                return "Bean 创建/注入阶段";
            }

            if (className.contains("AutoConfiguration") ||
                className.contains("EnableAutoConfiguration")) {
                return "自动配置阶段";
            }

            if (className.contains("Tomcat") ||
                className.contains("Jetty") ||
                className.contains("Undertow")) {
                return "嵌入式服务器启动";
            }

            if (className.contains("ClassPathBeanDefinitionScanner")) {
                return "组件扫描阶段";
            }

            if (className.contains("PropertySourcesPlaceholder") ||
                className.contains("Environment")) {
                return "环境/配置加载";
            }

            if (className.contains("DataSource") ||
                className.contains("HikariCP")) {
                return "数据源初始化";
            }

            if (className.contains("SpringApplication") &&
                (element.getMethodName().contains("run") ||
                 element.getMethodName().contains("callRunners"))) {
                return "应用启动入口";
            }
        }

        return null;
    }
}
