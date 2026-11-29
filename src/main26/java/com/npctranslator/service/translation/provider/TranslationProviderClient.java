package com.npctranslator.service.translation.provider;

import com.npctranslator.config.enums.TranslationProvider;

import java.net.http.HttpClient;

/**
 * AI / 翻译服务商协议客户端接口。
 */
public interface TranslationProviderClient {
    /** 向指定服务商发起同步文本翻译请求并解析返回结果（需由引擎虚拟线程调用）。 */
    String translate(HttpClient httpClient, String content, String langCode, String langName,
                     String systemPrompt, TranslationProvider provider) throws Exception;
}
