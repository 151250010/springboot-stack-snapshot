package com.tool.snapshot.agent;

import java.io.*;
import java.lang.instrument.*;
import java.nio.file.*;
import java.util.jar.*;

/**
 * Agent 打包器
 * 动态创建 Agent JAR 文件，包含必要的 MANIFEST.MF
 */
public class AgentPackager {

    private static final String AGENT_JAR_NAME = "snapshot-agent.jar";

    /**
     * 创建 Agent JAR 文件
     * @return Agent JAR 的路径
     */
    public static String createAgentJar() throws IOException {
        // 获取临时目录
        String tempDir = System.getProperty("java.io.tmpdir");
        File agentJar = new File(tempDir, AGENT_JAR_NAME);

        // 如果已存在则删除
        if (agentJar.exists()) {
            agentJar.delete();
        }

        // 创建 JAR 文件
        try (JarOutputStream jos = new JarOutputStream(new FileOutputStream(agentJar))) {
            // 添加 MANIFEST.MF
            Manifest manifest = new Manifest();
            manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
            manifest.getMainAttributes().put(new Attributes.Name("Agent-Class"), "com.tool.snapshot.agent.SnapshotAgent");
            manifest.getMainAttributes().put(new Attributes.Name("Can-Redefine-Classes"), "true");
            manifest.getMainAttributes().put(new Attributes.Name("Can-Retransform-Classes"), "true");
            manifest.getMainAttributes().put(new Attributes.Name("Can-Set-Native-Method-Prefix"), "true");

            JarEntry manifestEntry = new JarEntry(JarFile.MANIFEST_NAME);
            jos.putNextEntry(manifestEntry);
            manifest.write(jos);
            jos.closeEntry();

            // 添加 Agent 类
            addClassToJar(jos, SnapshotAgent.class);
        }

        System.out.println("Agent JAR created: " + agentJar.getAbsolutePath());
        return agentJar.getAbsolutePath();
    }

    /**
     * 将类文件添加到 JAR
     */
    private static void addClassToJar(JarOutputStream jos, Class<?> clazz) throws IOException {
        String className = clazz.getName();
        String path = className.replace('.', '/') + ".class";

        // 通过资源加载类字节码
        try (InputStream is = clazz.getClassLoader().getResourceAsStream(path)) {
            if (is == null) {
                throw new IOException("Cannot find class file: " + path);
            }

            JarEntry entry = new JarEntry(path);
            jos.putNextEntry(entry);
            is.transferTo(jos);
            jos.closeEntry();
        }
    }
}
