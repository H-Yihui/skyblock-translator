package com.npctranslator.service.translation.provider;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.npctranslator.config.ModConfig;
import com.npctranslator.config.TranslationPolicy;
import com.npctranslator.config.enums.GroqModel;
import com.npctranslator.config.enums.MistralModel;
import com.npctranslator.config.enums.OpenRouterModel;
import com.npctranslator.config.enums.TranslationProvider;
import com.npctranslator.exception.ProviderErrorParser;
import com.npctranslator.exception.TranslationErrorType;
import com.npctranslator.exception.TranslationException;
import com.npctranslator.log.ModLog;
import com.npctranslator.text.TranslationUtil;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 统一 OpenAI Chat Completions 兼容客户端，复用请求构建与响应解析以承载
 * {@code CUSTOM}、{@code GROQ}、{@code MISTRAL} 与 {@code OPENROUTER}。
 */
public final class OpenAiCompatibleClient implements TranslationProviderClient {
    private static final Gson GSON = new Gson();
    private static final String OPENROUTER_REFERER = "https://github.com/knutolof06/hypixel-skyblock-npc-and-items-translate";
    private static final String OPENROUTER_TITLE = "Minecraft NPC Translator Mod";

    @Override
    public String translate(HttpClient httpClient, String content, String langCode, String langName,
                            String systemPrompt, TranslationProvider provider) throws Exception {
        if (provider == TranslationProvider.CUSTOM) {
            return translateCustom(httpClient, content, systemPrompt);
        }
        ModConfig cfg = ModConfig.INSTANCE;
        String endpoint = switch (provider) {
            case GROQ -> "https://api.groq.com/openai/v1/chat/completions";
            case MISTRAL -> "https://api.mistral.ai/v1/chat/completions";
            case OPENROUTER -> "https://openrouter.ai/api/v1/chat/completions";
            default -> throw new IllegalArgumentException("不支持的服务商：" + provider);
        };
        String apiKey = requireApiKey(cfg, provider);
        List<String> modelChain = resolveModelChain(cfg, provider);
        int attempts = cfg.api.autoFallbackOnLimit ? modelChain.size() : 1;

        for (int i = 0; i < attempts; i++) {
            String modelId = modelChain.get(i);
            JsonObject jsonBody = buildChatJson(modelId, systemPrompt, content, -1.0f, false);
            HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                    .uri(URI.create(endpoint))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(jsonBody)));
            if (provider == TranslationProvider.OPENROUTER) {
                reqBuilder.header("HTTP-Referer", OPENROUTER_REFERER)
                        .header("X-Title", OPENROUTER_TITLE);
            }
            HttpResponse<String> response = httpClient.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 200) {
                JsonObject responseJson = GSON.fromJson(response.body(), JsonObject.class);
                return responseJson.getAsJsonArray("choices").get(0).getAsJsonObject()
                        .getAsJsonObject("message").get("content").getAsString();
            }
            if (response.statusCode() == 429 && i < attempts - 1) {
                continue;
            }
            if (i == attempts - 1) {
                throw ProviderErrorParser.fromHttpFailure(provider, response.statusCode(), response.body());
            }
        }
        return content;
    }

    private String translateCustom(HttpClient httpClient, String content, String systemPrompt) throws Exception {
        validateCustomConfigured();
        ModConfig cfg = ModConfig.INSTANCE;
        JsonObject jsonBody = buildChatJson(cfg.api.model.trim(), systemPrompt, content, cfg.api.temperature, true);
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(TranslationUtil.chatCompletionsUrl(cfg.api.baseUrl)))
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(Math.max(5, cfg.api.timeoutSeconds)))
                .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(jsonBody)));
        if (cfg.api.apiKey != null && !cfg.api.apiKey.trim().isEmpty()) {
            builder.header("Authorization", "Bearer " + cfg.api.apiKey.trim());
        }

        HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        String rawBody = response.body() == null ? "" : response.body();
        if (response.statusCode() == 200) {
            return ProviderErrorParser.extractChatContent(rawBody);
        }
        String preview = rawBody.length() > 300 ? rawBody.substring(0, 300) : rawBody;
        ModLog.API.warn("Custom API 请求失败，状态码 {}：{}", response.statusCode(), preview);
        throw ProviderErrorParser.fromHttpFailure(TranslationProvider.CUSTOM, response.statusCode(), rawBody);
    }

    /** 校验自定义 OpenAI 兼容接口是否已填写基础地址与模型，未配置时抛出 401 异常。 */
    private static void validateCustomConfigured() throws TranslationException {
        if (!TranslationPolicy.isCustomConfigured()) {
            throw new TranslationException(TranslationErrorType.CUSTOM_NOT_CONFIGURED, TranslationProvider.CUSTOM, 401,
                    "Custom API not configured. Status: 401");
        }
    }

    /** 读取并校验指定服务商的 API Key，缺失时抛出 {@link TranslationException}。 */
    private static String requireApiKey(ModConfig cfg, TranslationProvider provider) throws TranslationException {
        String apiKey = cfg == null ? "" : switch (provider) {
            case GROQ -> cfg.api.groqApiKey;
            case MISTRAL -> cfg.api.mistralApiKey;
            case OPENROUTER -> cfg.api.openRouterApiKey;
            default -> "";
        };
        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new TranslationException(TranslationErrorType.MISSING_API_KEY, provider, 401,
                    provider.name() + " API key is missing");
        }
        return apiKey;
    }

    private static List<String> resolveModelChain(ModConfig cfg, TranslationProvider provider) {
        List<String> chain = new ArrayList<>();
        switch (provider) {
            case GROQ -> {
                GroqModel[] all = GroqModel.values();
                int start = cfg.api.groqModel.ordinal();
                for (int i = 0; i < all.length; i++) chain.add(all[(start + i) % all.length].modelId);
            }
            case MISTRAL -> {
                MistralModel[] all = MistralModel.values();
                int start = cfg.api.mistralModel.ordinal();
                for (int i = 0; i < all.length; i++) chain.add(all[(start + i) % all.length].modelId);
            }
            case OPENROUTER -> {
                OpenRouterModel[] all = OpenRouterModel.values();
                int start = cfg.api.openRouterModel.ordinal();
                for (int i = 0; i < all.length; i++) chain.add(all[(start + i) % all.length].modelId);
            }
            default -> {}
        }
        return chain;
    }

    private static JsonObject buildChatJson(String modelId, String systemPrompt, String content,
                                            float temperature, boolean includeStreamFlag) {
        JsonObject jsonBody = new JsonObject();
        jsonBody.addProperty("model", modelId);
        if (temperature >= 0) {
            jsonBody.addProperty("temperature", temperature);
        }
        if (includeStreamFlag) {
            jsonBody.addProperty("stream", false);
        }
        JsonArray messages = new JsonArray();
        JsonObject systemMessage = new JsonObject();
        systemMessage.addProperty("role", "system");
        systemMessage.addProperty("content", systemPrompt);
        messages.add(systemMessage);
        JsonObject userMessage = new JsonObject();
        userMessage.addProperty("role", "user");
        userMessage.addProperty("content", content);
        messages.add(userMessage);
        jsonBody.add("messages", messages);
        return jsonBody;
    }
}
