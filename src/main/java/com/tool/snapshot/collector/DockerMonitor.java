package com.tool.snapshot.collector;

import java.io.*;
import java.util.*;

/**
 * Docker 容器监控器
 * 用于检测新启动的 Docker 容器中的 JVM 进程
 */
public class DockerMonitor {

    /**
     * 获取当前所有运行 Java 应用的容器
     * @return Map<容器ID, 容器名称>
     */
    public static Map<String, String> listJavaContainers() {
        Map<String, String> containers = new HashMap<>();

        try {
            // docker ps 列出所有运行中的容器
            ProcessBuilder pb = new ProcessBuilder("docker", "ps", "--format", "{{.ID}}\t{{.Names}}\t{{.Image}}");
            pb.redirectErrorStream(true);
            Process process = pb.start();

            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    line = line.trim();
                    if (line.isEmpty()) continue;

                    String[] parts = line.split("\t", 3);
                    if (parts.length >= 3) {
                        String containerId = parts[0];
                        String containerName = parts[1];
                        String image = parts[2];

                        // 简单判断：包含 java/jdk/openjdk 关键字的镜像名
                        String lowerImage = image.toLowerCase();
                        if (lowerImage.contains("java") || lowerImage.contains("jdk") ||
                            lowerImage.contains("openjdk") || lowerImage.contains("springboot") ||
                            lowerImage.contains("tomcat") || lowerImage.contains("jetty")) {
                            containers.put(containerId, containerName + " (" + image + ")");
                        }
                    }
                }
            }

            process.waitFor();
        } catch (Exception e) {
            System.err.println("Failed to list Docker containers: " + e.getMessage());
        }

        return containers;
    }

    /**
     * 查找新启动的 Java 容器
     * @param knownContainerIds 已知的容器 ID 列表
     * @return 新发现的 Java 容器 Map<容器ID, 容器名称>
     */
    public static Map<String, String> findNewJavaContainers(Set<String> knownContainerIds) {
        Map<String, String> allContainers = listJavaContainers();
        Map<String, String> newContainers = new HashMap<>();

        for (Map.Entry<String, String> entry : allContainers.entrySet()) {
            if (!knownContainerIds.contains(entry.getKey())) {
                newContainers.put(entry.getKey(), entry.getValue());
            }
        }

        return newContainers;
    }

    /**
     * 在容器内查找 JVM 进程的 PID
     * @param containerId 容器 ID
     * @return 容器内 JVM 进程的 PID，找不到返回 -1
     */
    public static int findJvmPidInContainer(String containerId) {
        try {
            // 方式 1: 尝试 jps
            ProcessBuilder pb = new ProcessBuilder("docker", "exec", containerId, "jps", "-q");
            pb.redirectErrorStream(true);
            Process process = pb.start();

            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line = reader.readLine();
                if (line != null && !line.trim().isEmpty()) {
                    return Integer.parseInt(line.trim());
                }
            }

            process.waitFor();

            // 方式 2: 尝试 ps + grep
            pb = new ProcessBuilder("docker", "exec", containerId, "sh", "-c",
                    "ps aux | grep '[j]ava' | head -1 | awk '{print $2}'");
            pb.redirectErrorStream(true);
            process = pb.start();

            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line = reader.readLine();
                if (line != null && !line.trim().isEmpty()) {
                    return Integer.parseInt(line.trim());
                }
            }

            process.waitFor();

        } catch (Exception e) {
            System.err.println("Failed to find JVM PID in container " + containerId + ": " + e.getMessage());
        }

        return -1;
    }

    /**
     * 检查容器内是否有 Java 命令可用
     * @param containerId 容器 ID
     * @return 是否有 JDK 工具
     */
    public static boolean hasJdkToolsInContainer(String containerId) {
        try {
            // 检查 jps 是否可用
            ProcessBuilder pb = new ProcessBuilder("docker", "exec", containerId, "which", "jps");
            pb.redirectErrorStream(true);
            Process process = pb.start();
            int exitCode = process.waitFor();
            return exitCode == 0;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 等待容器内 JVM 进程就绪
     * @param containerId 容器 ID
     * @param timeoutMs 超时时间（毫秒）
     * @return JVM PID，找不到返回 -1
     */
    public static int waitForJvmInContainer(String containerId, long timeoutMs) {
        long start = System.currentTimeMillis();
        while (System.currentTimeMillis() - start < timeoutMs) {
            int pid = findJvmPidInContainer(containerId);
            if (pid > 0) {
                return pid;
            }
            try {
                Thread.sleep(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return -1;
            }
        }
        return -1;
    }
}
