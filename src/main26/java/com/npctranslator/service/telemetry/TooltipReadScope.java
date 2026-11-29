package com.npctranslator.service.telemetry;

/**
 * 提示框读取重入作用域：在整页扫描或后台采样读取 {@code ItemStack.getTooltipLines} 期间
 * 置位防重入标记，避免 {@code ItemStackMixin} 再次触发单个物品翻译状态机或重复采集。
 */
public final class TooltipReadScope implements AutoCloseable {
    private static final ThreadLocal<Boolean> COLLECTING = ThreadLocal.withInitial(() -> Boolean.FALSE);
    private final boolean previous;

    private TooltipReadScope(boolean previous) {
        this.previous = previous;
    }

    /** 进入采样读取作用域，支持 try-with-resources 自动恢复此前状态。 */
    public static TooltipReadScope enter() {
        boolean prev = Boolean.TRUE.equals(COLLECTING.get());
        COLLECTING.set(Boolean.TRUE);
        return new TooltipReadScope(prev);
    }

    /** 当前线程是否正处于纯采样读取期间。 */
    public static boolean isCollecting() {
        return Boolean.TRUE.equals(COLLECTING.get());
    }

    @Override
    public void close() {
        if (previous) {
            COLLECTING.set(Boolean.TRUE);
        } else {
            COLLECTING.remove();
        }
    }
}
