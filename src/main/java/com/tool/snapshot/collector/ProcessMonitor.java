package com.tool.snapshot.collector;

import java.io.*;
import java.util.*;

/**
 * 进程监控器
 * 用于查找新启动的 JVM 进程
 */
public class ProcessMonitor {

    /**
     * 获取当前所有 Java 进程
     * @return Map<PID, 进程名称>
     */
    public static Map<Integer, String> listJavaProcesses() {
        Map<Integer, String> processes = new HashMap<>();

        try {
            // 使用 jps 命令列出 Java 进程
            ProcessBuilder pb = new ProcessBuilder("jps", "-l");
            pb.redirectErrorStream(true);
            Process process = pb.start();

            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    line = line.trim();
                    if (line.isEmpty()) continue;

                    String[] parts = line.split("\\s+", 2);
                    if (parts.length >= 2) {
                        try {
                            int pid = Integer.parseInt(parts[0]);
                            processes.put(pid, parts[1]);
                        } catch (NumberFormatException e) {
                            // 忽略解析错误
                        }
                    }
                }
            }

            process.waitFor();
        } catch (Exception e) {
            // jps 不可用，尝试使用其他方式
            processes = listJavaProcessesFallback();
        }

        return processes;
    }

    /**
     * 备用方案：通过操作系统命令查找 Java 进程
     */
    private static Map<Integer, String> listJavaProcessesFallback() {
        Map<Integer, String> processes = new HashMap<>();
        String os = System.getProperty("os.name").toLowerCase();

        try {
            String[] cmd;
            if (os.contains("win")) {
                cmd = new String[]{"tasklist", "/FI", "IMAGENAME eq java.exe", "/FO", "CSV", "/NH"};
            } else {
                cmd = new String[]{"ps", "-eo", "pid,comm"};
            }

            ProcessBuilder pb = new ProcessBuilder(cmd);
            Process process = pb.start();

            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    // 简单解析，实际使用时可能需要更复杂的逻辑
                    String[] parts = line.split("\\s+");
                    if (parts.length >= 2 && parts[1].toLowerCase().contains("java")) {
                        try {
                            processes.put(Integer.parseInt(parts[0]), parts[1]);
                        } catch (NumberFormatException e) {
                            // 忽略
                        }
                    }
                }
            }

            process.waitFor();
        } catch (Exception e) {
            System.err.println("Failed to list Java processes: " + e.getMessage());
        }

        return processes;
    }

    /**
     * 查找新启动的 Java 进程
     * @param knownPids 已知的 PID 列表
     * @return 新发现的 Java 进程 Map<PID, 进程名称>
     */
    public static Map<Integer, String> findNewJavaProcesses(Set<Integer> knownPids) {
        Map<Integer, String> allProcesses = listJavaProcesses();
        Map<Integer, String> newProcesses = new HashMap<>();

        for (Map.Entry<Integer, String> entry : allProcesses.entrySet()) {
            if (!knownPids.contains(entry.getKey())) {
                newProcesses.put(entry.getKey(), entry.getValue());
            }
        }

        return newProcesses;
    }

    /**
     * 等待指定 PID 的进程启动
     * @param pid 目标 PID
     * @param timeoutMs 超时时间（毫秒）
     * @return 进程是否存活
     */
    public static boolean waitForProcess(int pid, long timeoutMs) {
        long start = System.currentTimeMillis();
        while (System.currentTimeMillis() - start < timeoutMs) {
            try {
                // 尝试发送信号检查进程是否存在（Linux/Mac）
                String os = System.getProperty("os.name").toLowerCase();
                ProcessBuilder pb;

                if (os.contains("win")) {
                    pb = new ProcessBuilder("tasklist", "/FI", "PID eq " + pid, "/NH");
                } else {
                    pb = new ProcessBuilder("kill", "-0", String.valueOf(pid));
                }

                Process process = pb.start();
                int exitCode = process.waitFor();

                if (exitCode == 0) {
                    return true;
                }
            } catch (Exception e) {
                // 进程不存在，继续等待
            }

            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }

        return false;
    }
}
