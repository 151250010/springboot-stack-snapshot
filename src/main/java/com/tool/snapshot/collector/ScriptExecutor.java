package com.tool.snapshot.collector;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * 脚本执行器
 * 执行 start.sh 脚本并捕获输出
 */
public class ScriptExecutor {

    private Process process;
    private final List<String> outputLines = new CopyOnWriteArrayList<>();

    /**
     * 执行脚本
     * @param scriptPath 脚本路径
     * @param workDir 工作目录
     */
    public void execute(String scriptPath, String workDir) throws IOException {
        System.out.println("Executing script: " + scriptPath);

        ProcessBuilder pb;
        String os = System.getProperty("os.name").toLowerCase();

        if (os.contains("win")) {
            pb = new ProcessBuilder("cmd", "/c", scriptPath);
        } else {
            pb = new ProcessBuilder("bash", scriptPath);
        }

        if (workDir != null) {
            pb.directory(new File(workDir));
        }

        pb.redirectErrorStream(true);
        process = pb.start();

        // 读取输出
        new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    outputLines.add(line);
                    System.out.println("[APP] " + line);
                }
            } catch (IOException e) {
                System.err.println("Error reading script output: " + e.getMessage());
            }
        }, "script-output-reader").start();
    }

    /**
     * 获取脚本输出
     */
    public List<String> getOutput() {
        return Collections.unmodifiableList(outputLines);
    }

    /**
     * 是否正在运行
     */
    public boolean isRunning() {
        return process != null && process.isAlive();
    }

    /**
     * 终止脚本
     */
    public void terminate() {
        if (process != null && process.isAlive()) {
            process.destroy();
            try {
                process.waitFor(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * 等待脚本完成
     */
    public int waitFor() throws InterruptedException {
        if (process == null) {
            throw new IllegalStateException("Script not executed");
        }
        return process.waitFor();
    }
}
