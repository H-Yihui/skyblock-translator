package com.npctranslator.config.enums;

/** 聊天消息翻译按钮的放置位置。 */
public enum ButtonPosition {
    START("npctranslator.config.button_position.start"),
    END("npctranslator.config.button_position.end");

    public final String key;

    ButtonPosition(String key) {
        this.key = key;
    }

    @Override
    public String toString() {
        return key;
    }
}
