package com.tool.snapshot.collector;

import java.io.*;
import java.net.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.*;

/**
 * 数据采集器
 * 监听 Agent 发送的线程快照数据
 */
public class DataCollector {

    // 存储采集到的数据
    private final List<MainThreadSnapshot> mainSnapshots = new CopyOnWriteArrayList<>();
    private final List<AllThreadsSnapshot> allSnapshots = new CopyOnWriteArrayList<>();
    private final Set<String> knownThreads = ConcurrentHashMap.newKeySet();
    private final List<ThreadEvent> threadEvents = new CopyOnWriteArrayList<>();

    private ServerSocket serverSocket;
    private volatile boolean running = false;
    private final Lock lock = new ReentrantLock();
    private final Condition dataAvailable = lock.newCondition();

    private Instant startTime;
    private String sessionId;

    /**
     * 启动数据采集服务器
     * @return 监听的端口号
     */
    public int start() throws IOException {
        // 查找可用端口
        serverSocket = new ServerSocket(0);
        int port = serverSocket.getLocalPort();

        running = true;
        startTime = Instant.now();

        // 启动接收线程
        new Thread(this::acceptConnections, "data-collector").start();

        System.out.println("DataCollector listening on port: " + port);
        return port;
    }

    /**
     * 接受 Agent 连接
     */
    private void acceptConnections() {
        try {
            Socket agentSocket = serverSocket.accept();
            System.out.println("Agent connected");

            BufferedReader in = new BufferedReader(new InputStreamReader(agentSocket.getInputStream()));
            PrintWriter out = new PrintWriter(new BufferedWriter(new OutputStreamWriter(agentSocket.getOutputStream())), true);

            String line;
            while ((line = in.readLine()) != null) {
                processMessage(line, out);
            }
        } catch (IOException e) {
            if (running) {
                System.err.println("Connection error: " + e.getMessage());
            }
        }
    }

    /**
     * 处理 Agent 发送的消息
     */
    private void processMessage(String message, PrintWriter out) {
        if (message.startsWith("SESSION_START:")) {
            sessionId = message.substring("SESSION_START:".length());
            System.out.println("Session started: " + sessionId);

        } else if (message.startsWith("MAIN_SNAPSHOT:")) {
            parseMainThreadSnapshot(message.substring("MAIN_SNAPSHOT:".length()));

        } else if (message.startsWith("ALL_THREADS:")) {
            String[] parts = message.substring("ALL_THREADS:".length()).split(":", 2);
            long elapsed = Long.parseLong(parts[0]);
            int threadCount = Integer.parseInt(parts[1]);

            allSnapshots.add(new AllThreadsSnapshot(elapsed, threadCount));

        } else if (message.startsWith("THREAD_INFO:")) {
            parseThreadInfo(message.substring("THREAD_INFO:".length()));

        } else if (message.startsWith("THREAD_NAMES:")) {
            parseThreadNames(message.substring("THREAD_NAMES:".length()));

        } else if ("COLLECTION_COMPLETE".equals(message)) {
            System.out.println("Collection completed");
            signalDataAvailable();
        }
    }

    /**
     * 解析 Main 线程快照
     */
    private void parseMainThreadSnapshot(String data) {
        String[] parts = data.split(":", 2);
        long elapsed = Long.parseLong(parts[0]);
        String stackData = parts[1];

        String[] stackParts = stackData.split("\\|", 4);
        Thread.State state = Thread.State.valueOf(stackParts[0]);
        boolean suspended = Boolean.parseBoolean(stackParts[1]);
        boolean inNative = Boolean.parseBoolean(stackParts[2]);

        StackTraceElement[] stackTrace = parseStackTrace(stackParts.length > 3 ? stackParts[3] : "");

        mainSnapshots.add(new MainThreadSnapshot(elapsed, state, suspended, inNative, stackTrace));
    }

    /**
     * 解析堆栈跟踪数据
     */
    private StackTraceElement[] parseStackTrace(String data) {
        if (data.isEmpty()) {
            return new StackTraceElement[0];
        }

        String[] elements = data.split(";");
        List<StackTraceElement> list = new ArrayList<>();

        for (String element : elements) {
            try {
                // 格式: ClassName#MethodName(FileName:LineNumber)
                String[] parts = element.split("#", 2);
                String className = parts[0];

                String methodAndFile = parts[1];
                int parenIndex = methodAndFile.indexOf('(');
                String methodName = methodAndFile.substring(0, parenIndex);

                String fileAndLine = methodAndFile.substring(parenIndex + 1, methodAndFile.length() - 1);
                String[] fileParts = fileAndLine.split(":");
                String fileName = fileParts[0];
                int lineNumber = fileParts.length > 1 ? Integer.parseInt(fileParts[1]) : -1;

                list.add(new StackTraceElement(className, methodName, fileName, lineNumber));
            } catch (Exception e) {
                // 忽略解析错误
            }
        }

        return list.toArray(new StackTraceElement[0]);
    }

    /**
     * 解析线程信息
     */
    private void parseThreadInfo(String data) {
        String[] parts = data.split(":");
        if (parts.length >= 4) {
            long threadId = Long.parseLong(parts[0]);
            String threadName = parts[1];
            Thread.State state = Thread.State.valueOf(parts[2]);
            boolean daemon = Boolean.parseBoolean(parts[3]);

            // 检测新线程
            if (!knownThreads.contains(threadName)) {
                knownThreads.add(threadName);
                threadEvents.add(new ThreadEvent(
                        Instant.now(),
                        threadName,
                        threadId,
                        ThreadEventType.CREATED,
                        state
                ));
                System.out.println("New thread created: " + threadName + " (ID=" + threadId + ")");
            }
        }
    }

    /**
     * 解析线程名称列表
     */
    private void parseThreadNames(String data) {
        String[] names = data.split(",");
        knownThreads.clear();
        knownThreads.addAll(Arrays.asList(names));
    }

    /**
     * 发送停止信号
     */
    public void sendStopSignal() throws IOException {
        // 通过已有的连接发送停止信号（这里简化处理，实际需要通过已建立的连接）
        // 在实际实现中，out 引用应该被保存
    }

    /**
     * 信号数据已就绪
     */
    private void signalDataAvailable() {
        lock.lock();
        try {
            dataAvailable.signalAll();
        } finally {
            lock.unlock();
        }
    }

    /**
     * 等待数据采集完成
     */
    public boolean waitForCompletion(long timeoutMs) {
        lock.lock();
        try {
            return dataAvailable.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            lock.unlock();
        }
    }

    /**
     * 停止采集
     */
    public void stop() {
        running = false;
        try {
            if (serverSocket != null && !serverSocket.isClosed()) {
                serverSocket.close();
            }
        } catch (IOException e) {
            System.err.println("Error stopping DataCollector: " + e.getMessage());
        }
    }

    // Getters

    public List<MainThreadSnapshot> getMainSnapshots() {
        return Collections.unmodifiableList(mainSnapshots);
    }

    public List<AllThreadsSnapshot> getAllSnapshots() {
        return Collections.unmodifiableList(allSnapshots);
    }

    public List<ThreadEvent> getThreadEvents() {
        return Collections.unmodifiableList(threadEvents);
    }

    public Instant getStartTime() {
        return startTime;
    }

    public String getSessionId() {
        return sessionId;
    }

    // 数据记录类

    public record MainThreadSnapshot(
            long elapsedMs,
            Thread.State state,
            boolean suspended,
            boolean inNative,
            StackTraceElement[] stackTrace
    ) {}

    public record AllThreadsSnapshot(
            long elapsedMs,
            int threadCount
    ) {}

    public record ThreadEvent(
            Instant timestamp,
            String threadName,
            long threadId,
            ThreadEventType type,
            Thread.State state
    ) {}

    public enum ThreadEventType {
        CREATED,
        TERMINATED
    }
}
