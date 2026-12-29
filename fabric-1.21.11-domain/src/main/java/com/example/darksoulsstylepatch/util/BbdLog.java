package com.example.darksoulsstylepatch.util;

/**
 * [G] 统一日志：把高频日志从"同步 System.out、永远开、关不掉"改成"**可分级 + 可一键开关**"。
 *
 * 开关优先级：
 *   1. 启动参数 `-Dbbd.debug=true`（排查时最方便，不用改代码/配置）；
 *   2. 代码/界面里调 {@link #setDebug(boolean)}；
 *   3. 默认**关闭**（只打关键信息 + 错误）。
 *
 * 说明：本类**不自己加 [BBD] 前缀**，保持与原有日志行格式一致（调用处自带 "[BBD] "）。
 */
public final class BbdLog {

    private BbdLog() {}

    /** 高频细节日志开关（默认关；`-Dbbd.debug=true` 打开）。 */
    private static volatile boolean debugEnabled = Boolean.getBoolean("bbd.debug");

    /**
     * 诊断日志开关（测试/排查期用）：输出**完整参数**（领域列表、包内容、指令解析结果、限制模式判定）。
     * 默认关；由客户端 config.json 或服务端 server-config.json 的 `debugLog` 打开，
     * 也可用 `-Dbbd.diag=true` 强制打开。
     */
    // 默认关闭；需要排查时由配置开关 / -Dbbd.diag=true 打开
    private static volatile boolean diagEnabled = Boolean.getBoolean("bbd.diag");

    public static boolean isDebugEnabled() {
        return debugEnabled;
    }

    public static void setDebug(boolean on) {
        debugEnabled = on;
    }

    /** 关键信息（生成耗时、清理数量、用户能感知的动作）→ **默认就打印** ✔。 */
    public static void info(String msg) {
        System.out.println(msg);
    }

    /** 高频细节（每张贴图、每次清单、每次预览轮询）→ **默认不打**，排查时开开关 ✔。 */
    public static void debug(String msg) {
        if (debugEnabled) {
            System.out.println(msg);
        }
    }

    /** 打开诊断日志（只增不减：已通过 -Dbbd.diag 打开时不会被配置关掉）。 */
    public static void setDiagnostics(boolean on) {
        if (on) diagEnabled = true;
    }

    public static boolean isDiagEnabled() {
        return diagEnabled;
    }

    /** 诊断详情（完整参数）→ 默认不打，测试期打开后用于核对"运行起来有没有暗病"。 */
    public static void diag(String msg) {
        if (diagEnabled) {
            System.out.println(msg);
        }
    }

    /** 错误/异常 → 打到 stderr ✔。 */
    public static void error(String msg) {
        System.err.println(msg);
    }

    /**
     * 计时日志：只在**超过阈值**时打印，用于定位"进领域/推送时到底哪一步慢"。
     *
     * @param tag         步骤名（如"进领域资源校验"）
     * @param startNanos  System.nanoTime() 起点
     * @param thresholdMs 超过这么多毫秒才打日志
     */
    public static void timeIfSlow(String tag, long startNanos, long thresholdMs) {
        long ms = (System.nanoTime() - startNanos) / 1_000_000L;
        if (ms >= thresholdMs) {
            diag("[BBD-DIAG][慢] " + tag + " 耗时=" + ms + "ms");
        }
    }
}
