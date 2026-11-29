package com.npctranslator.config.enums;

/** Mistral 预设模型枚举（兼容原版配置与调用逻辑）。 */
public enum MistralModel {
    MISTRAL_LARGE_2512("mistral-large-2512", "Mistral Large 2512", "Smartest model | Free tier (low TPS)"),
    MISTRAL_MEDIUM_LATEST("mistral-medium-latest", "Mistral Medium Latest", "Balanced model | Free tier"),
    MISTRAL_SMALL_2603("mistral-small-2603", "Mistral Small 2603", "Fast and effective | Free tier"),
    OPEN_MISTRAL_NEMO("open-mistral-nemo", "Open Mistral Nemo", "Open source model | Free tier"),
    MINISTRAL_3B_2512("ministral-3b-2512", "Ministral 3B 2512", "Ultra fast model | High TPS limit"),
    MINISTRAL_8B_2512("ministral-8b-2512", "Ministral 8B 2512", "Fast small model | High TPS limit"),
    MINISTRAL_14B_2512("ministral-14b-2512", "Ministral 14B 2512", "Medium model"),
    CODESTRAL_2508("codestral-2508", "Codestral 2508", "Code focused model"),
    MAGISTRAL_MEDIUM_2509("magistral-medium-2509", "Magistral Medium 2509", "Magistral model"),
    MAGISTRAL_SMALL_2509("magistral-small-2509", "Magistral Small 2509", "Magistral small model"),
    DEVSTRAL_2512("devstral-2512", "Devstral 2512", "Developer model"),
    LABS_LEANSTRAL_1_5_1("labs-leanstral-1-5-1", "Labs Leanstral", "Experimental model");

    public final String modelId;
    public final String displayName;
    public final String description;

    MistralModel(String modelId, String displayName, String description) {
        this.modelId = modelId;
        this.displayName = displayName;
        this.description = description;
    }

    @Override
    public String toString() {
        return displayName;
    }
}
