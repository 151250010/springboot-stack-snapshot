package com.tool.snapshot.collector;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/**
 * 容器 Attach 管理器
 * 通过 docker exec 在容器内执行 attach 操作
 */
public class ContainerAttachManager {

    private final String containerId;
    private final int jvmPid;

    public ContainerAttachManager(String containerId, int jvmPid) {
        this.containerId = containerId;
        this.jvmPid = jvmPid;
    }

    /**
     * 将 Agent JAR 拷贝到容器内
     * @param localJarPath 本地 Agent JAR 路径
     * @return 容器内路径
     */
    public String copyAgentToContainer(String localJarPath) throws IOException, InterruptedException {
        String containerPath = "/tmp/snapshot-agent.jar";

        ProcessBuilder pb = new ProcessBuilder("docker", "cp", localJarPath, containerId + ":" + containerPath);
        pb.redirectErrorStream(true);
        Process process = pb.start();
        int exitCode = process.waitFor();

        if (exitCode != 0) {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String error = reader.lines().reduce((a, b) -> b).orElse("unknown error");
                throw new IOException("Failed to copy agent to container: " + error);
            }
        }

        System.out.println("Agent JAR copied to container: " + containerPath);
        return containerPath;
    }

    /**
     * 在容器内执行 attach
     * @param containerAgentPath 容器内 Agent JAR 路径
     * @param agentArgs Agent 参数
     */
    public void loadAgentInContainer(String containerAgentPath, String agentArgs) throws IOException, InterruptedException {
        // 在容器内执行 attach 命令
        // 使用 jcmd 或 tools.jar 中的 VirtualMachine
        List<String> cmd = new ArrayList<>();
        cmd.add("docker");
        cmd.add("exec");
        cmd.add(containerId);
        cmd.add("jcmd");
        cmd.add(String.valueOf(jvmPid));
        cmd.add("ManagementAgent.agent");
        cmd.add("agent.path=" + containerAgentPath);
        cmd.add("agent.args=" + agentArgs);

        // 注意：jcmd 的 agent 加载方式有限制
        // 更可靠的方式是在容器内运行一个小型 Java 程序来执行 attach
        // 这里使用另一种方案：通过 docker exec 执行 java -jar attach-helper.jar

        // 实际方案：创建一个 attach helper 脚本在容器内执行
        executeAttachHelper(containerAgentPath, agentArgs);
    }

    /**
     * 通过容器内执行 Java attach 的方式来加载 Agent
     */
    private void executeAttachHelper(String containerAgentPath, String agentArgs) throws IOException, InterruptedException {
        // 方案：将 attach 逻辑封装为一个小型 Java 程序，在容器内执行
        // 但容器内可能没有 JDK 工具

        // 更实用的方案：使用 jattach (如果容器内有)
        // 或者使用 Arthas 等现有工具

        // 最简方案：直接在容器内启动一个 attach 进程
        // docker exec <container> java -cp /tmp/snapshot-agent.jar com.tool.snapshot.agent.AttacherMain <pid> <args>

        String cmd = String.format("docker exec %s java -cp %s com.tool.snapshot.agent.AttacherMain %d '%s'",
                containerId, containerAgentPath, jvmPid, agentArgs);

        System.out.println("Executing in container: " + cmd);

        ProcessBuilder pb = new ProcessBuilder("sh", "-c", cmd);
        pb.redirectErrorStream(true);
        Process process = pb.start();

        // 读取输出
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                System.out.println("[CONTAINER] " + line);
            }
        }

        int exitCode = process.waitFor();
        if (exitCode != 0) {
            throw new IOException("Attach helper failed with exit code: " + exitCode);
        }

        System.out.println("Agent loaded in container successfully");
    }

    /**
     * 获取容器 ID
     */
    public String getContainerId() {
        return containerId;
    }

    /**
     * 获取 JVM PID（容器内）
     */
    public int getJvmPid() {
        return jvmPid;
    }
}
