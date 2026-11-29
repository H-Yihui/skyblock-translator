package com.npctranslator.service.item.domain;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * 整页容器扫描与批量翻译进度模型：集中维护扫描状态、已完成/总行数及完成提示框文本。
 */
public final class PageScanProgress {
    private volatile boolean running;
    private volatile int items;
    private final AtomicInteger linesDone = new AtomicInteger();
    private volatile int linesTotal;
    private volatile String resultText;
    private volatile int resultColor = 0xFF55FF55;
    private volatile long resultUntil;

    /** 开始新一轮整页扫描前初始化状态。 */
    public void begin(int itemCount) {
        this.items = itemCount;
        this.linesTotal = 0;
        this.linesDone.set(0);
        this.resultText = null;
        this.running = true;
    }

    /** 设置待请求的唯一缺失行数上限。 */
    public void setLinesTotal(int total) {
        this.linesTotal = total;
    }

    /** 递增已完成翻译行数。 */
    public int addLinesDone(int delta) {
        return this.linesDone.addAndGet(delta);
    }

    /** 标记本轮扫描任务结束（不覆盖完成横幅）。 */
    public void stop() {
        this.running = false;
    }

    /** 设置顶部提示横幅内容与展示时长。 */
    public void finishBanner(String text, int color, long durationMillis) {
        this.resultText = text;
        this.resultColor = color;
        this.resultUntil = System.currentTimeMillis() + durationMillis;
    }

    public boolean isRunning() { return running; }
    public int items() { return items; }
    public int linesDone() { return linesDone.get(); }
    public int linesTotal() { return linesTotal; }
    public String resultText() { return resultText; }
    public int resultColor() { return resultColor; }
    public long resultUntil() { return resultUntil; }
}
