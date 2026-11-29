package com.npctranslator.config.section;

import com.npctranslator.config.enums.ButtonPosition;
import com.npctranslator.config.enums.TranslationLanguage;

/** 聊天翻译配置：自动翻译、仅 NPC、输入翻译语言、固定译文与按钮位置。 */
public class ChatConfig {
    public boolean autoTranslate = false;
    public boolean onlyTranslateNpc = true;
    /** 聊天输入框末尾加三个空格时触发翻译的目标语言。 */
    public TranslationLanguage inputTargetLanguage = TranslationLanguage.ENGLISH;
    public boolean showTranslateButton = true;
    public ButtonPosition buttonPosition = ButtonPosition.START;
    /** 替换存在固定译文的聊天系统消息与 NPC 对话。 */
    public boolean fixedTranslation = true;
    /** 词典中已存有译文的聊天消息自动显示中文。 */
    public boolean autoShowStored = true;

    /** 校验并补全聊天配置枚举默认值。 */
    public void validate() {
        if (inputTargetLanguage == null) inputTargetLanguage = TranslationLanguage.ENGLISH;
        if (buttonPosition == null) buttonPosition = ButtonPosition.START;
    }
}
