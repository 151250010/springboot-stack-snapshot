package com.tool.snapshot;

import com.beust.jcommander.*;
import com.tool.snapshot.agent.AgentPackager;
import com.tool.snapshot.analyzer.SnapshotAnalyzer;
import com.tool.snapshot.collector.*;
import com.tool.snapshot.logger.ColorLogger;

import java.io.*;
import java.util.*;

/**
 * Spring Boot 堆栈快照工具主入口
 *
 * 自动检测运行环境，支持以下场景:
 *
 * 场景 A: 在 Docker 容器内执行
 *   java -jar snapshot-tool.jar --script ./start.sh
 *   → 工具在容器内启动 start.sh，jps 监控同容器内的 JVM 进程，直接 Attach
 *
 * 场景 B: 在宿主机执行 (通过脚本启动新容器)
 *   java -jar snapshot-tool.jar --script ./start.sh --docker
 *   → 工具在宿主机启动 start.sh，docker ps 监控新容器，docker exec Attach
 *
 * 场景 C: 直接 attach 到已有本地进程
 *   java -jar snapshot-tool.jar --pid 12345
 *
 * 场景 D: 直接 attach 到已有容器
 *   java -jar snapshot-tool.jar --container my-container
 */
public class Main {

    @Parameters(commandDescription = "Spring Boot 启动堆栈快照分析工具")
    static class Args {
        @Parameter(names = {"-h", "--help"}, description = "显示帮助信息", help = true)
        private boolean help;

        @Parameter(names = {"-s", "--script"}, description = "目标应用启动脚本路径 (start.sh)")
        private String scriptPath;

        @Parameter(names = {"-d", "--work-dir"}, description = "脚本工作目录")
        private String workDir;

        @Parameter(names = {"-p", "--pid"}, description = "直接 attach 到已有 JVM 进程 PID")
        private Integer pid;

        @Parameter(names = {"-c", "--container"}, description = "Docker 容器名称或 ID")
        private String containerName;

        @Parameter(names = {"--docker"}, description = "强制使用宿主机 Docker 模式")
        private boolean dockerMode = false;

        @Parameter(names = {"-m", "--main-interval"}, description = "Main 线程采集间隔 (毫秒)")
        private long mainInterval = 100;

        @Parameter(names = {"-a", "--all-interval"}, description = "全部线程采集间隔 (毫秒)")
        private long allInterval = 500;

        @Parameter(names = {"-o", "--output"}, description = "输出目录")
        private String outputDir = "./snapshot-output";

        @Parameter(names = {"-t", "--timeout"}, description = "最大采集时长 (秒)")
        private long timeoutSec = 120;

        @Parameter(names = {"--list"}, description = "列出可用的 JVM 进程和容器")
        private boolean listAll = false;
    }

    public static void main(String[] args) {
        Args cliArgs = new Args();
        JCommander jc = JCommander.newBuilder()
                .addObject(cliArgs)
                .build();
        jc.parse(args);

        if (cliArgs.help) {
            jc.usage();
            return;
        }

        if (cliArgs.listAll) {
            listAll(cliArgs);
            return;
        }

        if (cliArgs.scriptPath == null && cliArgs.pid == null && cliArgs.containerName == null) {
            System.err.println("Error: --script, --pid, or --container must be specified");
            jc.usage();
            return;
        }

        try {
            // 根据参数和运行环境自动选择模式
            if (cliArgs.containerName != null) {
                runWithContainer(cliArgs);
            } else if (cliArgs.pid != null) {
                runWithExistingProcess(cliArgs);
            } else if (cliArgs.scriptPath != null) {
                // 自动检测运行环境
                if (cliArgs.dockerMode || !isRunningInContainer()) {
                    // 宿主机模式: 通过 docker 管理容器
                    runWithScriptDocker(cliArgs);
                } else {
                    // 容器内模式: 直接监控同容器内的 JVM
                    runWithScriptInsideContainer(cliArgs);
                }
            }
        } catch (Exception e) {
            System.err.println("Fatal error: " + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * 检测当前是否在 Docker 容器内运行
     */
    private static boolean isRunningInContainer() {
        // 方式 1: 检查 /.dockerenv 文件
        if (new File("/.dockerenv").exists()) {
            return true;
        }

        // 方式 2: 检查 cgroup
        try {
            String cgroup = new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("/proc/1/cgroup")));
            if (cgroup.contains("docker") || cgroup.contains("kubepods")) {
                return true;
            }
        } catch (IOException e) {
            // 忽略
        }

        // 方式 3: 检查环境变量
        String containerEnv = System.getenv("CONTAINER");
        if (containerEnv != null && !containerEnv.isEmpty()) {
            return true;
        }

        return false;
    }

    /**
     * 场景 A: 在 Docker 容器内执行 --script
     * 工具在容器内启动 start.sh，jps 监控同容器内的 JVM，直接 Attach
     */
    private static void runWithScriptInsideContainer(Args args) throws Exception {
        ColorLogger logger = new ColorLogger(args.outputDir);
        logger.title("Spring Boot 堆栈快照工具 - 容器内模式");
        logger.info("运行环境: Docker 容器内");
        logger.info("启动脚本: %s", args.scriptPath);
        logger.info("工作目录: %s", args.workDir != null ? args.workDir : "当前目录");
        logger.info("Main 线程采集间隔: %d ms", args.mainInterval);
        logger.info("全部线程采集间隔: %d ms", args.allInterval);
        logger.info("最大采集时长: %d 秒", args.timeoutSec);

        // 1. 记录当前 Java 进程
        Set<Integer> knownPids = ProcessMonitor.listJavaProcesses().keySet();
        logger.info("当前 Java 进程数: %d", knownPids.size());
        for (Integer pid : knownPids) {
            logger.info("  PID=%d (自身进程，忽略)", pid);
        }

        // 2. 创建 Agent JAR
        String agentJarPath = AgentPackager.createAgentJar();

        // 3. 启动数据采集器
        DataCollector dataCollector = new DataCollector();
        int collectorPort = dataCollector.start();

        // 4. 执行启动脚本
        logger.info("执行启动脚本...");
        ScriptExecutor scriptExecutor = new ScriptExecutor();
        scriptExecutor.execute(args.scriptPath, args.workDir);

        // 5. 等待新 JVM 进程出现
        logger.info("等待目标应用启动...");
        int targetPid = -1;
        long waitStart = System.currentTimeMillis();
        long maxWait = 120000; // 容器内启动可能较慢

        while (System.currentTimeMillis() - waitStart < maxWait) {
            Map<Integer, String> newProcesses = ProcessMonitor.findNewJavaProcesses(knownPids);
            // 过滤掉自身进程
            int currentPid = Math.toIntExact(ProcessHandle.current().pid());
            newProcesses.remove(currentPid);

            if (!newProcesses.isEmpty()) {
                targetPid = newProcesses.keySet().iterator().next();
                logger.success("检测到新 JVM 进程: PID=%d (%s)", targetPid, newProcesses.get(targetPid));
                break;
            }
            Thread.sleep(1000);
        }

        if (targetPid == -1) {
            logger.error("未检测到新启动的 JVM 进程");
            scriptExecutor.terminate();
            dataCollector.stop();
            logger.close();
            return;
        }

        // 6. Attach (同容器内，直接 Attach)
        AttachManager attachManager = new AttachManager();
        try {
            attachManager.connect(targetPid);
            String agentArgs = buildAgentArgs(collectorPort, args);
            attachManager.loadAgent(agentJarPath, agentArgs);
            logger.success("Agent 加载成功，开始采集数据...");
        } catch (Exception e) {
            logger.error("Attach 失败: %s", e.getMessage());
            attachManager.disconnect();
            dataCollector.stop();
            logger.close();
            return;
        }

        collectAndReport(dataCollector, attachManager, logger, args, scriptExecutor);
    }

    /**
     * 场景 B: 在宿主机执行 --script (通过 docker 启动新容器)
     */
    private static void runWithScriptDocker(Args args) throws Exception {
        ColorLogger logger = new ColorLogger(args.outputDir);
        logger.title("Spring Boot 堆栈快照工具 - 宿主机 Docker 模式");
        logger.info("运行环境: 宿主机");
        logger.info("启动脚本: %s", args.scriptPath);
        logger.info("工作目录: %s", args.workDir != null ? args.workDir : "当前目录");
        logger.info("Main 线程采集间隔: %d ms", args.mainInterval);
        logger.info("全部线程采集间隔: %d ms", args.allInterval);
        logger.info("最大采集时长: %d 秒", args.timeoutSec);

        // 1. 记录当前 Java 容器
        Set<String> knownContainers = DockerMonitor.listJavaContainers().keySet();
        logger.info("当前 Java 容器数: %d", knownContainers.size());

        // 2. 创建 Agent JAR
        String agentJarPath = AgentPackager.createAgentJar();

        // 3. 启动数据采集器
        DataCollector dataCollector = new DataCollector();
        int collectorPort = dataCollector.start();

        // 4. 执行启动脚本 (脚本内部会 docker build + docker run)
        logger.info("执行启动脚本...");
        ScriptExecutor scriptExecutor = new ScriptExecutor();
        scriptExecutor.execute(args.scriptPath, args.workDir);

        // 5. 等待新容器出现
        logger.info("等待 Docker 容器启动...");
        String targetContainerId = null;
        long waitStart = System.currentTimeMillis();
        long maxWait = 120000;

        while (System.currentTimeMillis() - waitStart < maxWait) {
            Map<String, String> newContainers = DockerMonitor.findNewJavaContainers(knownContainers);
            if (!newContainers.isEmpty()) {
                targetContainerId = newContainers.keySet().iterator().next();
                logger.success("检测到新容器: %s", newContainers.get(targetContainerId));
                break;
            }
            Thread.sleep(2000);
        }

        if (targetContainerId == null) {
            logger.error("未检测到新启动的 Docker 容器");
            scriptExecutor.terminate();
            dataCollector.stop();
            logger.close();
            return;
        }

        // 6. 等待容器内 JVM 就绪
        logger.info("等待容器内 JVM 启动...");
        int jvmPid = DockerMonitor.waitForJvmInContainer(targetContainerId, 60000);
        if (jvmPid <= 0) {
            logger.error("未能在容器内找到 JVM 进程");
            scriptExecutor.terminate();
            dataCollector.stop();
            logger.close();
            return;
        }
        logger.success("找到容器内 JVM PID: %d", jvmPid);

        // 7. 检查容器内是否有 JDK
        boolean hasJdk = DockerMonitor.hasJdkToolsInContainer(targetContainerId);
        if (!hasJdk) {
            logger.warn("容器内没有 JDK 工具，无法执行 Attach");
            logger.info("建议: 使用 -javaagent 方式启动应用，或在 Dockerfile 中添加 JDK");
            scriptExecutor.terminate();
            dataCollector.stop();
            logger.close();
            return;
        }

        // 8. 通过 docker exec attach
        ContainerAttachManager containerAttach = new ContainerAttachManager(targetContainerId, jvmPid);
        try {
            String containerAgentPath = containerAttach.copyAgentToContainer(agentJarPath);
            String agentArgs = buildAgentArgs(collectorPort, args);
            containerAttach.loadAgentInContainer(containerAgentPath, agentArgs);
            logger.success("Agent 加载成功，开始采集数据...");
        } catch (Exception e) {
            logger.error("容器 Attach 失败: %s", e.getMessage());
            dataCollector.stop();
            logger.close();
            return;
        }

        collectAndReport(dataCollector, null, logger, args, scriptExecutor);
    }

    /**
     * 场景 C: 直接 attach 到本地已有进程
     */
    private static void runWithExistingProcess(Args args) throws Exception {
        ColorLogger logger = new ColorLogger(args.outputDir);
        logger.title("Spring Boot 堆栈快照工具 - 本地 Attach");
        logger.info("目标 PID: %d", args.pid);
        logger.info("Main 线程采集间隔: %d ms", args.mainInterval);
        logger.info("全部线程采集间隔: %d ms", args.allInterval);
        logger.info("最大采集时长: %d 秒", args.timeoutSec);

        String agentJarPath = AgentPackager.createAgentJar();
        DataCollector dataCollector = new DataCollector();
        int collectorPort = dataCollector.start();

        AttachManager attachManager = new AttachManager();
        try {
            attachManager.connect(args.pid);
            String agentArgs = buildAgentArgs(collectorPort, args);
            attachManager.loadAgent(agentJarPath, agentArgs);
            logger.success("Agent 加载成功，开始采集数据...");
        } catch (Exception e) {
            logger.error("Attach 失败: %s", e.getMessage());
            attachManager.disconnect();
            dataCollector.stop();
            logger.close();
            return;
        }

        collectAndReport(dataCollector, attachManager, logger, args, null);
    }

    /**
     * 场景 D: 直接 attach 到已有容器
     */
    private static void runWithContainer(Args args) throws Exception {
        ColorLogger logger = new ColorLogger(args.outputDir);
        logger.title("Spring Boot 堆栈快照工具 - 容器 Attach");
        logger.info("容器: %s", args.containerName);
        logger.info("Main 线程采集间隔: %d ms", args.mainInterval);
        logger.info("全部线程采集间隔: %d ms", args.allInterval);
        logger.info("最大采集时长: %d 秒", args.timeoutSec);

        // 找到 JVM PID
        logger.info("查找容器内 JVM 进程...");
        int jvmPid = DockerMonitor.findJvmPidInContainer(args.containerName);
        if (jvmPid <= 0) {
            logger.error("未能在容器 %s 中找到 JVM 进程", args.containerName);
            logger.close();
            return;
        }
        logger.success("找到容器内 JVM PID: %d", jvmPid);

        String agentJarPath = AgentPackager.createAgentJar();
        DataCollector dataCollector = new DataCollector();
        int collectorPort = dataCollector.start();

        ContainerAttachManager containerAttach = new ContainerAttachManager(args.containerName, jvmPid);
        try {
            String containerAgentPath = containerAttach.copyAgentToContainer(agentJarPath);
            String agentArgs = buildAgentArgs(collectorPort, args);
            containerAttach.loadAgentInContainer(containerAgentPath, agentArgs);
            logger.success("Agent 加载成功，开始采集数据...");
        } catch (Exception e) {
            logger.error("容器 Attach 失败: %s", e.getMessage());
            dataCollector.stop();
            logger.close();
            return;
        }

        collectAndReport(dataCollector, null, logger, args, null);
    }

    /**
     * 通用采集和报告生成流程
     */
    private static void collectAndReport(DataCollector dataCollector, AttachManager attachManager,
                                          ColorLogger logger, Args args, ScriptExecutor scriptExecutor) {
        try {
            logger.info("采集进行中... (按 Ctrl+C 提前停止)");
            boolean completed = dataCollector.waitForCompletion(args.timeoutSec * 1000L);

            if (!completed) {
                logger.warn("达到最大采集时长 (%d 秒)，停止采集", args.timeoutSec);
            }

            dataCollector.stop();
            if (attachManager != null) {
                attachManager.disconnect();
            }

            SnapshotAnalyzer analyzer = new SnapshotAnalyzer(dataCollector, logger);
            analyzer.generateReport();

            logger.success("分析完成！");
        } finally {
            logger.close();
            if (scriptExecutor != null) {
                scriptExecutor.terminate();
            }
        }
    }

    private static String buildAgentArgs(int collectorPort, Args args) {
        return String.format(
                "toolPort=%d;mainInterval=%d;allInterval=%d;sessionId=%d",
                collectorPort,
                args.mainInterval,
                args.allInterval,
                System.currentTimeMillis()
        );
    }

    /**
     * 列出所有可用的 JVM 进程和 Docker 容器
     */
    private static void listAll(Args args) {
        ColorLogger logger = new ColorLogger(args.outputDir);

        boolean inContainer = isRunningInContainer();
        logger.info("当前运行环境: %s", inContainer ? "Docker 容器内" : "宿主机");
        logger.separator();

        logger.title("可用的 JVM 进程");
        Map<Integer, String> processes = ProcessMonitor.listJavaProcesses();
        if (processes.isEmpty()) {
            logger.warn("未找到本地 JVM 进程");
        } else {
            for (Map.Entry<Integer, String> entry : processes.entrySet()) {
                logger.info("  PID=%d | %s", entry.getKey(), entry.getValue());
            }
        }

        logger.separator();

        logger.title("可用的 Java 容器");
        Map<String, String> containers = DockerMonitor.listJavaContainers();
        if (containers.isEmpty()) {
            logger.warn("未找到 Java 容器");
        } else {
            for (Map.Entry<String, String> entry : containers.entrySet()) {
                String containerId = entry.getKey().substring(0, Math.min(12, entry.getKey().length()));
                logger.info("  容器=%s | %s", containerId, entry.getValue());

                boolean hasJdk = DockerMonitor.hasJdkToolsInContainer(entry.getKey());
                logger.info("    JDK 工具: %s", hasJdk ? "可用" : "不可用 (只有 JRE)");
            }
        }

        logger.close();
    }
}
