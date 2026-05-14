package com.tool.snapshot.collector;

import com.sun.tools.attach.*;

import java.io.*;
import java.util.*;

/**
 * JVM Attach 管理器
 * 负责连接到目标 JVM 并加载采集 Agent
 */
public class AttachManager {

    private VirtualMachine vm;

    /**
     * 连接到目标 JVM
     */
    public void connect(int pid) throws IOException, AttachNotSupportedException {
        System.out.println("Connecting to JVM process: " + pid);

        // 验证 PID 存在
        boolean found = false;
        for (VirtualMachineDescriptor desc : VirtualMachine.list()) {
            if (desc.id().equals(String.valueOf(pid))) {
                found = true;
                break;
            }
        }

        if (!found) {
            throw new AttachNotSupportedException("JVM process not found: PID=" + pid);
        }

        // 连接到目标 JVM
        vm = VirtualMachine.attach(String.valueOf(pid));
        System.out.println("Successfully connected to JVM (PID=" + pid + ")");

        // 打印 JVM 信息
        Properties props = vm.getSystemProperties();
        System.out.println("  Java Version: " + props.getProperty("java.version", "unknown"));
        System.out.println("  VM Name: " + props.getProperty("java.vm.name", "unknown"));
    }

    /**
     * 加载 Agent 到目标 JVM
     * @param agentJarPath Agent JAR 文件路径
     * @param agentArgs Agent 参数
     */
    public void loadAgent(String agentJarPath, String agentArgs) throws IOException, com.sun.tools.attach.AgentLoadException, com.sun.tools.attach.AgentInitializationException {
        if (vm == null) {
            throw new IllegalStateException("Not connected to any JVM");
        }

        System.out.println("Loading agent from: " + agentJarPath);
        System.out.println("Agent args: " + agentArgs);

        vm.loadAgent(agentJarPath, agentArgs);
        System.out.println("Agent loaded successfully");
    }

    /**
     * 断开连接
     */
    public void disconnect() {
        if (vm != null) {
            try {
                vm.detach();
                System.out.println("Disconnected from JVM");
            } catch (IOException e) {
                System.err.println("Error disconnecting: " + e.getMessage());
            }
            vm = null;
        }
    }

    /**
     * 是否已连接
     */
    public boolean isConnected() {
        return vm != null;
    }
}
