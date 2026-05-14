package com.tool.snapshot.agent;

import java.io.*;
import java.lang.management.*;
import java.net.*;
import java.nio.charset.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * 线程采集 Agent
 * 通过 Attach API 动态加载到目标 JVM 中
 * 定时采集线程堆栈信息并通过 ServerSocket 发送给工具进程
 */
public class SnapshotAgent {

    private static volatile ScheduledExecutorService scheduler;
    private static volatile ServerSocket serverSocket;
    private static volatile boolean running = false;

    /**
     * Agent 入口方法（通过 Attach API 加载时调用）
     * @param agentArgs 参数格式: "toolPort=18080;mainInterval=100;allInterval=500"
     * @param inst Instrumentation 实例
     */
    public static void agentmain(String agentArgs, java.lang.instrument.Instrumentation inst) {
        System.out.println("[SnapshotAgent] Agent loaded with args: " + agentArgs);

        // 解析参数
        Map<String, String> params = parseArgs(agentArgs);
        int toolPort = Integer.parseInt(params.getOrDefault("toolPort", "18080"));
        long mainInterval = Long.parseLong(params.getOrDefault("mainInterval", "100"));
        long allInterval = Long.parseLong(params.getOrDefault("allInterval", "500"));
        String sessionId = params.getOrDefault("sessionId", "default");

        try {
            startCollection(toolPort, mainInterval, allInterval, sessionId);
        } catch (Exception e) {
            System.err.println("[SnapshotAgent] Failed to start: " + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * 解析 Agent 参数
     */
    private static Map<String, String> parseArgs(String args) {
        Map<String, String> map = new HashMap<>();
        if (args == null || args.isEmpty()) return map;

        for (String pair : args.split(";")) {
            String[] kv = pair.split("=", 2);
            if (kv.length == 2) {
                map.put(kv[0], kv[1]);
            }
        }
        return map;
    }

    /**
     * 启动采集
     */
    private static void startCollection(int toolPort, long mainInterval, long allInterval, String sessionId) throws Exception {
        running = true;
        scheduler = Executors.newScheduledThreadPool(2, r -> {
            Thread t = new Thread(r);
            t.setDaemon(true);
            t.setName("snapshot-collector");
            return t;
        });

        // 连接工具进程
        Socket toolSocket = new Socket("127.0.0.1", toolPort);
        PrintWriter out = new PrintWriter(new BufferedWriter(new OutputStreamWriter(toolSocket.getOutputStream())), true);
        BufferedReader in = new BufferedReader(new InputStreamReader(toolSocket.getInputStream()));

        // 发送会话开始
        out.println("SESSION_START:" + sessionId);

        System.out.println("[SnapshotAgent] Connected to tool on port " + toolPort);

        final PrintWriter finalOut = out;
        final Socket finalSocket = toolSocket;
        final Instant startTime = Instant.now();

        // 采集 Main 线程
        scheduler.scheduleAtFixedRate(() -> {
            try {
                collectMainThread(finalOut, startTime);
            } catch (Exception e) {
                System.err.println("[SnapshotAgent] Main thread collection error: " + e.getMessage());
            }
        }, 0, mainInterval, TimeUnit.MILLISECONDS);

        // 采集全部线程
        scheduler.scheduleAtFixedRate(() -> {
            try {
                collectAllThreads(finalOut, startTime);
            } catch (Exception e) {
                System.err.println("[SnapshotAgent] All threads collection error: " + e.getMessage());
            }
        }, 0, allInterval, TimeUnit.MILLISECONDS);

        // 等待停止信号
        new Thread(() -> {
            try {
                String line;
                while ((line = in.readLine()) != null) {
                    if ("STOP".equals(line)) {
                        stop();
                        finalOut.println("COLLECTION_COMPLETE");
                        finalSocket.close();
                        break;
                    }
                }
            } catch (IOException e) {
                System.err.println("[SnapshotAgent] Communication error: " + e.getMessage());
            }
        }).start();
    }

    /**
     * 采集 Main 线程堆栈
     */
    private static void collectMainThread(PrintWriter out, Instant startTime) {
        ThreadMXBean bean = ManagementFactory.getThreadMXBean();
        long[] ids = bean.getAllThreadIds();

        for (long id : ids) {
            ThreadInfo info = bean.getThreadInfo(id, Integer.MAX_VALUE);
            if (info != null && "main".equals(info.getThreadName())) {
                long elapsed = Duration.between(startTime, Instant.now()).toMillis();
                out.println("MAIN_SNAPSHOT:" + elapsed + ":" + encodeStack(info));
                return;
            }
        }
    }

    /**
     * 采集全部线程
     */
    private static void collectAllThreads(PrintWriter out, Instant startTime) {
        ThreadMXBean bean = ManagementFactory.getThreadMXBean();
        ThreadInfo[] allThreads = bean.dumpAllThreads(true, true);

        long elapsed = Duration.between(startTime, Instant.now()).toMillis();
        Set<String> currentNames = new HashSet<>();

        // 发送线程快照摘要
        out.println("ALL_THREADS:" + elapsed + ":" + allThreads.length);

        for (ThreadInfo info : allThreads) {
            if (info != null) {
                currentNames.add(info.getThreadName());
                // 只发送线程基本信息，不发送完整堆栈（减少网络开销）
                out.println("THREAD_INFO:" + info.getThreadId() + ":" + info.getThreadName() +
                           ":" + info.getThreadState() + ":" + info.isDaemon());
            }
        }

        // 发送已知线程列表（用于检测新线程）
        out.println("THREAD_NAMES:" + String.join(",", currentNames));
    }

    /**
     * 编码线程信息为字符串
     */
    private static String encodeStack(ThreadInfo info) {
        StringBuilder sb = new StringBuilder();
        sb.append(info.getThreadState()).append("|");
        sb.append(info.isSuspended()).append("|");
        sb.append(info.isInNative()).append("|");

        StackTraceElement[] stack = info.getStackTrace();
        if (stack != null) {
            for (int i = 0; i < Math.min(stack.length, 30); i++) {
                if (i > 0) sb.append(";");
                StackTraceElement e = stack[i];
                sb.append(e.getClassName()).append("#")
                  .append(e.getMethodName()).append("(")
                  .append(e.getFileName()).append(":")
                  .append(e.getLineNumber()).append(")");
            }
        }
        return sb.toString();
    }

    /**
     * 停止采集
     */
    public static void stop() {
        running = false;
        if (scheduler != null) {
            scheduler.shutdown();
            try {
                scheduler.awaitTermination(3, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        System.out.println("[SnapshotAgent] Collection stopped");
    }
}
