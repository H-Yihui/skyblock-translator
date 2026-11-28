package com.npctranslator.config.enums;

/** 国内能直连的 OpenAI 兼容服务商。模型名会随服务商更新，以服务商文档为准。 */
public enum ApiPreset {
    DEEPSEEK("DeepSeek 深度求索", "https://api.deepseek.com/v1", "deepseek-flash", "https://platform.deepseek.com/api_keys"),
    QWEN("阿里云百炼（通义千问）", "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus", "https://bailian.console.aliyun.com/"),
    ZHIPU("智谱 GLM", "https://open.bigmodel.cn/api/paas/v4", "glm-5.3", "https://bigmodel.cn/"),
    KIMI("Kimi 月之暗面", "https://api.moonshot.cn/v1", "kimi-k2.6", "https://platform.moonshot.cn/"),
    SILICONFLOW("硅基流动", "https://api.siliconflow.cn/v1", "deepseek-ai/DeepSeek-V3", "https://cloud.siliconflow.cn/"),
    VOLCENGINE("火山方舟（豆包）", "https://ark.cn-beijing.volces.com/api/v3", "", "https://console.volcengine.com/ark"),
    CUSTOM("其他 / 中转站（手动填写）", "", "", "");

    public final String displayName;
    public final String baseUrl;
    public final String model;
    public final String keyPage;

    ApiPreset(String displayName, String baseUrl, String model, String keyPage) {
        this.displayName = displayName;
        this.baseUrl = baseUrl;
        this.model = model;
        this.keyPage = keyPage;
    }

    @Override
    public String toString() {
        return displayName;
    }
}
