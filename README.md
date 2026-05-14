# Spring Boot Stack Snapshot Tool

固定间隔记录 Spring Boot 应用启动过程中的线程堆栈快照，用于分析应用启动耗时情况。

## 功能特性

- **Main 线程堆栈快照**: 固定间隔记录 main 线程堆栈，分析启动耗时
- **全量线程 Dump**: 固定间隔 dump JVM 所有线程，分析异步线程启动情况
- **彩色日志输出**: 不同颜色标识不同类型信息，方便分析
- **自动检测**: 自动发现新启动的 JVM 进程并 attach
- **时间线分析**: 生成启动关键阶段时间线报告

## 编译

```bash
mvn clean package
```

编译后生成 `target/snapshot-tool.jar`

## 使用方式

### 方式 1: 通过脚本启动目标应用

```bash
java -jar snapshot-tool.jar \
  --script /path/to/start.sh \
  --work-dir /path/to/app \
  --main-interval 100 \
  --all-interval 500 \
  --output ./output \
  --timeout 120
```

### 方式 2: 直接 attach 到已有进程

```bash
# 先列出可用的 JVM 进程
java -jar snapshot-tool.jar --list

# attach 到指定 PID
java -jar snapshot-tool.jar \
  --pid 12345 \
  --main-interval 100 \
  --all-interval 500 \
  --output ./output \
  --timeout 120
```

## 参数说明

| 参数 | 说明 | 默认值 |
|------|------|--------|
| `--script, -s` | 目标应用启动脚本路径 | - |
| `--work-dir, -d` | 脚本工作目录 | 当前目录 |
| `--pid, -p` | 直接 attach 到已有 JVM 进程 PID | - |
| `--main-interval, -m` | Main 线程采集间隔 (毫秒) | 100 |
| `--all-interval, -a` | 全部线程采集间隔 (毫秒) | 500 |
| `--output, -o` | 输出目录 | ./snapshot-output |
| `--timeout, -t` | 最大采集时长 (秒) | 120 |
| `--list` | 列出可用的 JVM 进程 | - |
| `--help, -h` | 显示帮助信息 | - |

## 输出示例

工具会在终端和日志文件中输出彩色格式的分析报告：

- 蓝色: 普通信息
- 绿色: 成功信息
- 黄色: 警告信息
- 红色: 错误信息
- 青色: Spring 框架相关
- 品红色: 堆栈快照
- 灰色: JDK 内部调用

## 报告内容

1. **摘要**: 采集时长、快照数、线程数等
2. **Main 线程时间线**: 采样输出 main 线程堆栈快照
3. **线程生命周期**: 新线程创建/终止事件
4. **线程数量变化**: 可视化线程数增长曲线
5. **启动关键阶段**: 识别启动过程中的关键阶段

## 技术实现

- Java 21
- Java Attach API
- Java Agent 动态加载
- 彩色 ANSI 终端输出

## 注意事项

1. 需要 JDK 21 运行环境
2. 使用 Attach API 需要与目标 JVM 相同的用户权限
3. 某些安全策略可能限制 Attach API 使用
