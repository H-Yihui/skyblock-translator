package com.npctranslator.service.surface.domain;

/**
 * 零阻塞 HUD / 世界 / 阅读表面类型枚举。
 */
public enum HudSurfaceType {
    SIDEBAR_TITLE("侧边栏标题"),
    SIDEBAR_ROW("侧边栏"),
    TAB("TAB"),
    ACTION_BAR("OVERLAY"),
    REGION("REGION"),
    SCREEN_TITLE("TITLE"),
    BOSS_BAR("Boss血条"),
    CONTAINER_TITLE("容器标题"),
    WORLD_TAG("名称与悬浮文字"),
    MOD_WIDGET("其他模组提示"),
    BOOK("书本"),
    HOVER("悬停提示");

    public final String legacyKey;

    HudSurfaceType(String legacyKey) {
        this.legacyKey = legacyKey;
    }
}
