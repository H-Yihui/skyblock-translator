package com.npctranslator.config.enums;

/** 语音朗读（TTS）引擎枚举。 */
public enum TtsEngine {
    GOOGLE_TTS("npctranslator.config.tts.engine.google");

    public final String key;

    TtsEngine(String key) {
        this.key = key;
    }

    @Override
    public String toString() {
        return key;
    }
}
