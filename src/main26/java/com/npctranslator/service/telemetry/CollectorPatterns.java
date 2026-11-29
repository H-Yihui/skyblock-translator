package com.npctranslator.service.telemetry;

import java.util.regex.Pattern;

/**
 * {@link CollectorService} 使用的采集过滤、折叠与格式常量。
 */
final class CollectorPatterns {
    static final String HEADER = "类别\t位置\t英文（数字为 {0}）\t原文示例\t当前译文\n";
    static final int LIMIT = 200000;
    static final Pattern CJK = Pattern.compile("[\\u4e00-\\u9fff]");

    /** 玩家聊天、私聊与频道消息不属于游戏内固定文本，不予采集。 */
    static final Pattern PLAYER_CHAT = Pattern.compile(
            "^(?:(?:Guild|Party|Officer|Co-op|Coop) > |(?:From|To) (?:\\[[A-Z+]+\\] )?[A-Za-z0-9_]{1,16}: "
            + "|(?:\\[\\d+\\] (?:\\S{1,3} )?)?\\[(?:VIP\\+?|MVP\\+{0,2}|YOUTUBE|ADMIN|GM|OWNER|MOD|HELPER|STAFF|PIG\\+{3}|INNIT|MCP|EVENTS)\\] [A-Za-z0-9_]{1,16}(?: \\S{1,4})?: "
            + "|\\[\\d+\\] (?:\\S{1,3} )?[A-Za-z0-9_]{1,16}(?: \\S{1,4})?: )");

    /** Hypixel 为 Tab 列表占位条目生成的随机档案名（例如 "7s8ju6w488"）。 */
    static final Pattern RANDOM_NAME = Pattern.compile("(?=.*\\d)(?=.*[a-z])[a-z0-9]{8,12}");
    static final Pattern NAME_END = Pattern.compile("$|[!.,:;)\\]]| (?:for|to|from|at|each|in|and|with|was|has|have|is)\\b");
    static final Pattern COUNT_X = Pattern.compile("\\{\\d+\\}x ");

    private CollectorPatterns() {}
}
