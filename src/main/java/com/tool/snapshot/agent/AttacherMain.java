package com.tool.snapshot.agent;

import java.io.*;

/**
 * 容器内 Attach 入口类
 * 在容器内执行，负责 attach 到容器内的 JVM 进程并加载 Agent
 *
 * 使用方式:
 * docker exec <container> java -cp /tmp/snapshot-agent.jar com.tool.snapshot.agent.AttacherMain <target_pid> <agent_args>
 */
public class AttacherMain {

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("Usage: AttacherMain <target_pid> <agent_args>");
            System.exit(1);
        }

        int targetPid = Integer.parseInt(args[0]);
        String agentArgs = args[1];

        System.out.println("[AttacherMain] Target PID: " + targetPid);
        System.out.println("[AttacherMain] Agent args: " + agentArgs);

        // 使用 Attach API attach 到目标 JVM
        com.sun.tools.attach.VirtualMachine vm = com.sun.tools.attach.VirtualMachine.attach(String.valueOf(targetPid));
        try {
            // 获取当前 JAR 路径作为 Agent 路径
            String agentJarPath = AttacherMain.class.getProtectionDomain().getCodeSource().getLocation().toURI().getPath();
            System.out.println("[AttacherMain] Agent JAR: " + agentJarPath);

            vm.loadAgent(agentJarPath, agentArgs);
            System.out.println("[AttacherMain] Agent loaded successfully");
        } finally {
            vm.detach();
        }
    }
}
