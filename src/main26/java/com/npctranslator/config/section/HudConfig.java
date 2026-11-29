package com.npctranslator.config.section;

/** HUD 与世界悬浮文本配置：侧边栏、手持物品名、世界名称与是否允许调用 AI。 */
public class HudConfig {
    /** 翻译记分板侧边栏。 */
    public boolean translateSidebar = true;
    /** 翻译切换物品时快捷栏上方显示的物品名称。 */
    public boolean translateHeldItemName = true;
    /** 翻译世界中的 NPC 名称、全息文字与 TextDisplay。 */
    public boolean translateWorldText = true;
    /** 侧边栏与手持物品名在未命中本地译文时是否允许后台调用 AI。 */
    public boolean useAi = true;

    /** 校验 HUD 配置。 */
    public void validate() {
    }
}
