package com.npctranslator.service.translation.provider;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.npctranslator.config.ModConfig;
import com.npctranslator.config.enums.GeminiModel;
import com.npctranslator.config.enums.TranslationProvider;
import com.npctranslator.exception.ProviderErrorParser;
import com.npctranslator.exception.TranslationErrorType;
import com.npctranslator.exception.TranslationException;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

/**
 * Google Gemini GenerateContent 协议客户端，支持 429 时自动模型顺延回退。
 */
public final class GeminiClient implements TranslationProviderClient {
    private static final Gson GSON = new Gson();
    private static final String[] SAFETY_CATEGORIES = {
            "HARM_CATEGORY_HARASSMENT",
            "HARM_CATEGORY_HATE_SPEECH",
            "HARM_CATEGORY_SEXUALLY_EXPLICIT",
            "HARM_CATEGORY_DANGEROUS_CONTENT"
    };

    @Override
    public String translate(HttpClient httpClient, String content, String langCode, String langName,
                            String systemPrompt, TranslationProvider provider) throws Exception {
        ModConfig cfg = ModConfig.INSTANCE;
        String apiKey = requireApiKey(cfg);
        JsonObject jsonBody = buildBody(systemPrompt, content);
        GeminiModel[] allModels = GeminiModel.values();
        int startIndex = cfg.api.geminiModel.ordinal();
        int attempts = cfg.api.autoFallbackOnLimit ? allModels.length : 1;

        for (int i = 0; i < attempts; i++) {
            GeminiModel currentModel = allModels[(startIndex + i) % allModels.length];
            String url = "https://generativelanguage.googleapis.com/v1beta/models/" + currentModel.modelId
                    + ":generateContent?key=" + apiKey;
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(jsonBody)))
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 200) {
                JsonObject responseJson = GSON.fromJson(response.body(), JsonObject.class);
                return responseJson.getAsJsonArray("candidates").get(0).getAsJsonObject()
                        .getAsJsonObject("content").getAsJsonArray("parts").get(0).getAsJsonObject()
                        .get("text").getAsString();
            }
            if (response.statusCode() == 429 && i < attempts - 1) {
                continue;
            }
            if (i == attempts - 1) {
                throw ProviderErrorParser.fromHttpFailure(TranslationProvider.GEMINI, response.statusCode(), response.body());
            }
        }
        return content;
    }

    /** 校验并返回 Gemini API Key，未配置时抛出 {@link TranslationException}。 */
    private static String requireApiKey(ModConfig cfg) throws TranslationException {
        if (cfg == null || cfg.api.geminiApiKey == null || cfg.api.geminiApiKey.trim().isEmpty()) {
            throw new TranslationException(TranslationErrorType.MISSING_API_KEY, TranslationProvider.GEMINI, 401,
                    "Gemini API key is missing");
        }
        return cfg.api.geminiApiKey;
    }

    private static JsonObject buildBody(String systemPrompt, String content) {
        JsonObject jsonBody = new JsonObject();

        JsonObject systemInstruction = new JsonObject();
        JsonObject sysPart = new JsonObject();
        sysPart.addProperty("text", systemPrompt);
        JsonArray sysParts = new JsonArray();
        sysParts.add(sysPart);
        systemInstruction.add("parts", sysParts);
        jsonBody.add("systemInstruction", systemInstruction);

        JsonArray contents = new JsonArray();
        JsonObject contentObj = new JsonObject();
        contentObj.addProperty("role", "user");
        JsonArray parts = new JsonArray();
        JsonObject textPart = new JsonObject();
        textPart.addProperty("text", content);
        parts.add(textPart);
        contentObj.add("parts", parts);
        contents.add(contentObj);
        jsonBody.add("contents", contents);

        JsonArray safetySettings = new JsonArray();
        for (String cat : SAFETY_CATEGORIES) {
            JsonObject setting = new JsonObject();
            setting.addProperty("category", cat);
            setting.addProperty("threshold", "BLOCK_NONE");
            safetySettings.add(setting);
        }
        jsonBody.add("safetySettings", safetySettings);
        return jsonBody;
    }
}
