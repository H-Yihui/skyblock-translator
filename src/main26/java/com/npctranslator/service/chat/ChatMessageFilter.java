package com.npctranslator.service.chat;

import com.npctranslator.service.chat.domain.ChatMessageParts;
import com.npctranslator.text.TranslationUtil;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 聊天消息前缀拆分与前置语言过滤器（纯 Java 实现，支持链式调用与无头单元测试）。
 * <p>
 * 仅在内部判定副本上进行清洗与术语屏蔽，绝不修改外部传入正文，避免把包含玩家名的中文聊天或
 * 以中文为主、夹杂 SkyBlock 专有名词的消息误送往 AI 造成“中文翻中文”。
 */
public final class ChatMessageFilter {
    /** Hypixel 玩家公屏、频道、私聊聊天头正则（匹配到 ": " 结束）。 */
    private static final Pattern PLAYER_CHAT_PREFIX = Pattern.compile(
            "^(?:"
            + "(?:Guild|Party|Officer|Co-op|Coop) > (?:\\S{1,3} ){0,2}(?:\\[[A-Za-z0-9+ ]{1,16}\\] )?[A-Za-z0-9_]{1,16}(?: (?:\\[[^\\]]{1,16}\\]|\\S{1,4}))?: "
            + "|(?:From|To) (?:\\[[A-Za-z0-9+ ]{1,16}\\] )?[A-Za-z0-9_]{1,16}: "
            + "|(?:\\[\\d+\\] (?:\\S{1,3} ){0,2})?\\[(?:VIP\\+?|MVP\\+{0,2}|YOUTUBE|ADMIN|GM|OWNER|MOD|HELPER|STAFF|PIG\\+{3}|INNIT|MCP|EVENTS)\\] [A-Za-z0-9_]{1,16}(?: (?:\\[[^\\]]{1,16}\\]|\\S{1,4}))?: "
            + "|\\[\\d+\\] (?:\\S{1,3} ){0,2}[A-Za-z0-9_]{1,16}(?: (?:\\[[^\\]]{1,16}\\]|\\S{1,4}))?: "
            + ")");
    private static final Pattern NPC_PREFIX = Pattern.compile("^\\[NPC\\] [^:]{1,40}: ");
    private static final Pattern URL_PATTERN = Pattern.compile("https?://\\S+|www\\.\\S+");
    private static final Pattern RESOURCE_ID_PATTERN = Pattern.compile("\\b[a-z0-9_.-]+:[a-z0-9_/.-]+\\b");
    private static final Pattern COMMAND_PATTERN = Pattern.compile("(?:^|\\s)/[A-Za-z0-9_]+");
    private static final Pattern ENGLISH_WORD = Pattern.compile("[A-Za-z][A-Za-z']+");
    private static final Pattern ROMAN = Pattern.compile("[IVXLCDM]+");
    private static final String DEFAULT_LANGUAGE = "zh-CN";

    private final String rawText;
    private boolean stripPrefix;
    private String langCode = DEFAULT_LANGUAGE;
    private TranslationUtil.GlossaryIndex glossaryIndex;
    private int minForeignWordsWhenChinese = 2;

    private ChatMessageFilter(String rawText) {
        this.rawText = rawText == null ? "" : rawText;
    }

    /** 创建针对指定聊天文本的链式过滤器。 */
    public static ChatMessageFilter of(String text) {
        return new ChatMessageFilter(text);
    }

    /** 将带 § 格式码的完整聊天字符串拆分为「原样前缀 + 正文」。 */
    public static ChatMessageParts split(String formatted) {
        if (formatted == null || formatted.isEmpty()) {
            return new ChatMessageParts("", "", false);
        }
        String plain = TranslationUtil.stripColorCodes(formatted);
        PlainSplit plainSplit = matchPrefix(plain);
        if (plainSplit == null) {
            return new ChatMessageParts("", formatted, false);
        }
        int cut = mapPlainEndToFormattedIndex(formatted, plainSplit.endIndex());
        return new ChatMessageParts(formatted.substring(0, cut), formatted.substring(cut), plainSplit.playerChat());
    }

    /** 在检测前剥离玩家/频道/私聊或 NPC 聊天头，仅检查正文内容。 */
    public ChatMessageFilter stripPrefix() {
        this.stripPrefix = true;
        return this;
    }

    /** 设置当前配置的目标翻译语言代码（例如 "zh-CN"、"en"）。 */
    public ChatMessageFilter targetLanguage(String langCode) {
        if (langCode != null && !langCode.trim().isEmpty()) {
            this.langCode = langCode.trim();
        }
        return this;
    }

    /** 传入 SkyBlock 术语索引；仅当正文已含汉字时用于识别并放行夹杂的游戏专有名词。 */
    public ChatMessageFilter excludeGlossary(TranslationUtil.GlossaryIndex glossaryIndex) {
        this.glossaryIndex = glossaryIndex;
        return this;
    }

    /** 设置正文含汉字时仍触发翻译所需的最低非术语普通英文词数（默认 2，最小为 1）。 */
    public ChatMessageFilter minForeignWordsWhenChinese(int minWords) {
        this.minForeignWordsWhenChinese = Math.max(1, minWords);
        return this;
    }

    /** 返回去色码并按需剥离前缀后的待检测纯文本正文。 */
    public String inspectedBody() {
        String plain = TranslationUtil.stripColorCodes(rawText).trim();
        if (!stripPrefix || plain.isEmpty()) {
            return plain;
        }
        PlainSplit plainSplit = matchPrefix(plain);
        return plainSplit == null ? plain : plain.substring(plainSplit.endIndex()).trim();
    }

    /** 判断聊天消息正文是否需要执行翻译。 */
    public boolean needsTranslation() {
        String body = inspectedBody();
        if (body.isEmpty() || body.startsWith("/")) {
            return false;
        }
        String cleaned = TextCleaner.of(body)
                .removeUrls()
                .removeResourceIds()
                .removeCommands()
                .result();
        if (cleaned.isEmpty()) {
            return false;
        }
        String normalizedLang = langCode == null || langCode.isEmpty()
                ? DEFAULT_LANGUAGE
                : langCode.toLowerCase(Locale.ROOT);
        if (normalizedLang.startsWith("en")) {
            return containsNonAsciiLetter(cleaned);
        }
        if (!normalizedLang.startsWith("zh")) {
            return TranslationUtil.needsTranslation(cleaned) || containsNonAsciiLetter(cleaned);
        }
        return needsTranslationForChinese(cleaned);
    }

    private boolean needsTranslationForChinese(String cleaned) {
        boolean hasChinese = containsChinese(cleaned);
        if (!hasChinese) {
            return containsOtherForeignLetters(cleaned, 1) || TranslationUtil.needsTranslation(cleaned);
        }
        // 中日/中韩/中俄等包含非汉字外文脚本且达到阈值时仍交由 AI 翻译
        if (containsOtherForeignLetters(cleaned, minForeignWordsWhenChinese)) {
            return true;
        }
        // 纯中文快速短路，不触发术语表扫描
        if (!ENGLISH_WORD.matcher(cleaned).find()) {
            return false;
        }
        String residual = glossaryIndex != null ? maskGlossaryTerms(cleaned, glossaryIndex) : cleaned;
        return countMeaningfulEnglishWords(residual) >= minForeignWordsWhenChinese;
    }

    private static PlainSplit matchPrefix(String plain) {
        Matcher playerMatcher = PLAYER_CHAT_PREFIX.matcher(plain);
        if (playerMatcher.find()) {
            return new PlainSplit(playerMatcher.end(), true);
        }
        Matcher npcMatcher = NPC_PREFIX.matcher(plain);
        if (npcMatcher.find()) {
            return new PlainSplit(npcMatcher.end(), false);
        }
        return null;
    }

    private static int mapPlainEndToFormattedIndex(String formatted, int targetPlainEnd) {
        int i = 0;
        int plainPos = 0;
        int len = formatted.length();
        while (plainPos < targetPlainEnd && i < len) {
            if (isColorCodeAt(formatted, i)) {
                i += 2;
            } else {
                i++;
                plainPos++;
            }
        }
        // 将紧贴 ": " 后面的单个 §r 重置码归入前缀，防止拆分出的正文以孤立重置码开头
        if (i + 1 < len && formatted.charAt(i) == '\u00A7' && Character.toLowerCase(formatted.charAt(i + 1)) == 'r') {
            i += 2;
        }
        return i;
    }

    private static boolean isColorCodeAt(String s, int idx) {
        if (idx + 1 >= s.length() || s.charAt(idx) != '\u00A7') {
            return false;
        }
        char c = Character.toLowerCase(s.charAt(idx + 1));
        return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'k' && c <= 'o') || c == 'r';
    }

    private static boolean containsChinese(String s) {
        return s.codePoints().anyMatch(ChatMessageFilter::isChineseCodePoint);
    }

    private static boolean containsNonAsciiLetter(String s) {
        return s.codePoints().anyMatch(cp -> cp > 0x7F && Character.isLetter(cp));
    }

    private static boolean containsOtherForeignLetters(String s, int minCount) {
        int[] count = { 0 };
        s.codePoints().forEach(cp -> {
            if (cp > 0x7F && Character.isLetter(cp) && !isChineseCodePoint(cp)) {
                count[0]++;
            }
        });
        return count[0] >= minCount;
    }

    private static boolean isChineseCodePoint(int cp) {
        return (cp >= 0x4E00 && cp <= 0x9FFF)
                || (cp >= 0x3400 && cp <= 0x4DBF)
                || (cp >= 0xF900 && cp <= 0xFAFF);
    }

    private static String maskGlossaryTerms(String text, TranslationUtil.GlossaryIndex index) {
        Map<String, String> hits = index.hits(text, 80);
        if (hits.isEmpty()) {
            return text;
        }
        StringBuilder sb = new StringBuilder(text);
        String lowerText = text.toLowerCase(Locale.ROOT);
        for (String term : hits.keySet()) {
            String lowerTerm = term.toLowerCase(Locale.ROOT);
            boolean multiWord = term.indexOf(' ') >= 0;
            boolean longTerm = term.length() >= 5;
            int from = 0;
            while (true) {
                int at = lowerText.indexOf(lowerTerm, from);
                if (at < 0) {
                    break;
                }
                int end = at + lowerTerm.length();
                if (hasAsciiWordBoundary(lowerText, lowerTerm, at, end)) {
                    // 仅屏蔽多词术语、较长术语或原文大写开头的术语，避免误放行 "sell/good/book" 等短小写普通词
                    boolean upperStart = Character.isUpperCase(text.charAt(at));
                    if (multiWord || longTerm || upperStart) {
                        for (int k = at; k < end; k++) {
                            sb.setCharAt(k, ' ');
                        }
                    }
                }
                from = at + 1;
            }
        }
        return sb.toString();
    }

    private static boolean hasAsciiWordBoundary(String text, String term, int start, int end) {
        boolean leftOk = start == 0 || !isAsciiLetter(text.charAt(start - 1)) || !isAsciiLetter(term.charAt(0));
        boolean rightOk = end >= text.length() || !isAsciiLetter(text.charAt(end)) || !isAsciiLetter(term.charAt(term.length() - 1));
        return leftOk && rightOk;
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static int countMeaningfulEnglishWords(String text) {
        Matcher m = ENGLISH_WORD.matcher(text);
        int count = 0;
        while (m.find()) {
            String w = m.group();
            if (ROMAN.matcher(w).matches()) {
                continue;
            }
            if (w.length() <= 2) {
                continue;
            }
            // 跳过常见全大写短缩写（如 VIP、MVP、AFK、NPC、DPS、SHIFT 等）
            if (w.length() <= 5 && w.equals(w.toUpperCase(Locale.ROOT))) {
                continue;
            }
            count++;
        }
        return count;
    }

    private record PlainSplit(int endIndex, boolean playerChat) {}

    /** 判定阶段专用链式文本清洗器，只在副本上移除 URL、资源 ID 与斜杠指令。 */
    private static final class TextCleaner {
        private String text;

        private TextCleaner(String text) {
            this.text = text;
        }

        private static TextCleaner of(String text) {
            return new TextCleaner(text);
        }

        private TextCleaner removeUrls() {
            this.text = URL_PATTERN.matcher(this.text).replaceAll(" ");
            return this;
        }

        private TextCleaner removeResourceIds() {
            this.text = RESOURCE_ID_PATTERN.matcher(this.text).replaceAll(" ");
            return this;
        }

        private TextCleaner removeCommands() {
            this.text = COMMAND_PATTERN.matcher(this.text).replaceAll(" ");
            return this;
        }

        private String result() {
            return this.text.trim();
        }
    }
}
