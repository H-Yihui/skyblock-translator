package com.npctranslator.config.section;

import com.npctranslator.config.enums.TtsEngine;
import com.npctranslator.config.enums.TtsMode;

/** 语音朗读（TTS）配置。 */
public class TtsConfig {
    public boolean enabled = false;
    public TtsMode mode = TtsMode.NPC_ONLY;
    public TtsEngine engine = TtsEngine.GOOGLE_TTS;
    public float speed = 1.0f;
    public float pitch = 1.0f;

    /** 校验语音朗读参数范围与枚举默认值。 */
    public void validate() {
        if (mode == null) mode = TtsMode.NPC_ONLY;
        if (engine == null) engine = TtsEngine.GOOGLE_TTS;
        if (speed <= 0.1f) speed = 1.0f;
        if (pitch <= 0.1f) pitch = 1.0f;
    }
}
