package com.npctranslator.service.translation.provider;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.npctranslator.config.enums.TranslationProvider;
import com.npctranslator.exception.TranslationErrorType;
import com.npctranslator.exception.TranslationException;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Google 免费翻译与 MyMemory 镜像回退客户端，附带会话级内存结果缓存。
 */
public final class GoogleTranslateClient implements TranslationProviderClient {
    private static final Gson GSON = new Gson();
    private static final String USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36";

    private final Map<String, String> memoryCache = new ConcurrentHashMap<>();

    @Override
    public String translate(HttpClient httpClient, String content, String langCode, String langName,
                            String systemPrompt, TranslationProvider provider) throws Exception {
        String cacheKey = langCode + ":" + content;
        String cached = memoryCache.get(cacheKey);
        if (cached != null) return cached;

        String encoded = URLEncoder.encode(content, StandardCharsets.UTF_8);
        String[] urls = new String[] {
                "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=" + langCode + "&dt=t&q=" + encoded,
                "https://translate.googleapis.com/translate_a/single?client=dict-chrome-ex&sl=auto&tl=" + langCode + "&dt=t&q=" + encoded,
                "https://clients5.google.com/translate_a/t?client=dict-chrome-ex&sl=auto&tl=" + langCode + "&q=" + encoded
        };

        for (String url : urls) {
            try {
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create(url))
                        .header("User-Agent", USER_AGENT)
                        .header("Accept", "*/*")
                        .timeout(Duration.ofSeconds(4))
                        .GET()
                        .build();
                HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() == 200) {
                    String parsed = parseGoogleBody(url, response.body());
                    if (parsed != null) {
                        memoryCache.put(cacheKey, parsed);
                        return parsed;
                    }
                }
            } catch (Exception ignored) {
            }
        }

        String myMemoryResult = tryMyMemory(httpClient, encoded, langCode);
        if (myMemoryResult != null) {
            memoryCache.put(cacheKey, myMemoryResult);
            return myMemoryResult;
        }
        throw new TranslationException(TranslationErrorType.RATE_LIMITED, TranslationProvider.GOOGLE, 429,
                "Google Translate failed. (All mirror endpoints rate-limited)");
    }

    /** 清理 Google 内存缓存。 */
    public void clearCache() {
        memoryCache.clear();
    }

    private String parseGoogleBody(String url, String body) {
        if (url.contains("clients5.google.com")) {
            JsonElement el = GSON.fromJson(body, JsonElement.class);
            if (el.isJsonArray()) return el.getAsJsonArray().get(0).getAsString();
            if (el.isJsonPrimitive()) return el.getAsString();
            return null;
        }
        JsonArray jsonArray = GSON.fromJson(body, JsonArray.class);
        JsonArray sentences = jsonArray.get(0).getAsJsonArray();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < sentences.size(); i++) {
            sb.append(sentences.get(i).getAsJsonArray().get(0).getAsString());
        }
        return sb.toString();
    }

    private String tryMyMemory(HttpClient httpClient, String encoded, String langCode) {
        try {
            String myMemoryUrl = "https://api.mymemory.translated.net/get?q=" + encoded + "&langpair=auto|" + langCode;
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(myMemoryUrl))
                    .header("User-Agent", USER_AGENT)
                    .timeout(Duration.ofSeconds(4))
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 200) {
                JsonObject obj = GSON.fromJson(response.body(), JsonObject.class);
                if (obj.has("responseData")) {
                    String res = obj.getAsJsonObject("responseData").get("translatedText").getAsString();
                    if (res != null && !res.isEmpty()) return res;
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }
}
