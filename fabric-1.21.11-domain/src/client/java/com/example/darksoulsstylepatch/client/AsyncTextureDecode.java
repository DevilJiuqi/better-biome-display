package com.example.darksoulsstylepatch.client;

/**
 * 后台解码工具：把"读文件 + 解压 PNG + 缩放"这类耗时操作挪出主线程。
 *
 * 为什么只能这样：
 *   - 解码（ImageIO / 逐像素转换 / 缩放）是纯 CPU + 内存操作，**可以**在别的线程跑；
 *   - 但"上传成 GL 纹理"必须在渲染线程（OpenGL 上下文在那）。
 * 所以拆成两段：后台解码出像素，主线程只做"贴上去"（通常 1~5ms）。
 *
 * 使用方式（调用方在主线程）：
 * <pre>
 *   Object st = AsyncTextureDecode.poll(key);
 *   if (st == PENDING)   return null;          // 还没好，这一帧先不显示
 *   if (st == FAILED)    { 记失败; return null; }
 *   if (st != NOT_SUBMITTED) { 用 (结果) 上传纹理; }
 *   // 否则：做轻量检查后 submit(key, 解码任务)
 * </pre>
 */
public final class AsyncTextureDecode {

    private AsyncTextureDecode() {}

    /** 这个 key 还没提交过解码任务。 */
    public static final Object NOT_SUBMITTED = new Object();
    /** 正在后台解码。 */
    public static final Object PENDING = new Object();
    /** 解码完成但失败（文件坏了 / 读不出来）。 */
    public static final Object FAILED = new Object();

    /** 单线程：同一时刻只解一张，避免多张图抢 CPU 造成更大的卡顿。 */
    private static final java.util.concurrent.ExecutorService POOL =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "bbd-texture-decode");
                t.setDaemon(true);
                t.setPriority(Thread.MIN_PRIORITY);
                return t;
            });

    private static final java.util.Map<String, java.util.concurrent.CompletableFuture<Object>> JOBS =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 任务表上限：防止"提交后一直没人 poll"导致条目无限堆积（每条可能存着解好的像素）。 */
    private static final int MAX_JOBS = 64;

    /** 提交一个解码任务（同一个 key 只会提交一次）。 */
    public static void submit(String key, java.util.concurrent.Callable<Object> task) {
        if (key == null || task == null) return;
        if (JOBS.containsKey(key)) return;
        if (JOBS.size() >= MAX_JOBS) {
            // 先清掉已完成的（它们的像素已经没人要了）
            JOBS.entrySet().removeIf(e -> e.getValue().isDone());
            if (JOBS.size() >= MAX_JOBS) {
                com.example.darksoulsstylepatch.util.BbdLog.diag(
                        "[BBD-DIAG] 后台解码队列已满，跳过: " + key + " 现有=" + JOBS.size());
                return;
            }
        }
        JOBS.put(key, java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            long t0 = System.nanoTime();
            Object r = null;
            try {
                r = task.call();
            } catch (Throwable e) {
                System.err.println("[BBD] 后台解码失败：" + key + " -> " + e);
            }
            com.example.darksoulsstylepatch.util.BbdLog.timeIfSlow("后台解码 " + key, t0, 5);
            return r;
        }, POOL));
    }

    /**
     * 主线程查询解码状态。
     *
     * @return {@link #NOT_SUBMITTED} / {@link #PENDING} / {@link #FAILED} / 解码结果对象
     */
    public static Object poll(String key) {
        if (key == null) return NOT_SUBMITTED;
        java.util.concurrent.CompletableFuture<Object> fut = JOBS.get(key);
        if (fut == null) return NOT_SUBMITTED;
        if (!fut.isDone()) return PENDING;
        JOBS.remove(key);
        try {
            Object v = fut.get();
            return v == null ? FAILED : v;
        } catch (Throwable e) {
            return FAILED;
        }
    }

    /** 丢弃某个 key 的记录（文件被替换 / 缓存被清时调用，让下次重新解码）。 */
    public static void forget(String key) {
        if (key != null) JOBS.remove(key);
    }

    /** 清空所有记录（退出世界时，避免旧服务器的图串到新服务器）。 */
    public static void clear() {
        JOBS.clear();
    }
}
