package com.npctranslator.text;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.network.chat.TextColor;

/** 转换组件与旧式 § 格式码。聊天和提示框使用不同的重置与解析规则。 */
public final class ComponentFormatting {
    // § 格式码到 ChatFormatting 的映射；不用 byCode()，因为部分 MC 版本没有该方法
    private static final Map<Character, ChatFormatting> CODE_TO_FORMAT = new HashMap<>();

    // 原版 16 色的 RGB 到 § 码映射，供 textToFormattedString 还原颜色
    private static final Map<Integer, Character> COLOR_TO_CODE = new HashMap<>();

    static {
        CODE_TO_FORMAT.put('0', ChatFormatting.BLACK);
        CODE_TO_FORMAT.put('1', ChatFormatting.DARK_BLUE);
        CODE_TO_FORMAT.put('2', ChatFormatting.DARK_GREEN);
        CODE_TO_FORMAT.put('3', ChatFormatting.DARK_AQUA);
        CODE_TO_FORMAT.put('4', ChatFormatting.DARK_RED);
        CODE_TO_FORMAT.put('5', ChatFormatting.DARK_PURPLE);
        CODE_TO_FORMAT.put('6', ChatFormatting.GOLD);
        CODE_TO_FORMAT.put('7', ChatFormatting.GRAY);
        CODE_TO_FORMAT.put('8', ChatFormatting.DARK_GRAY);
        CODE_TO_FORMAT.put('9', ChatFormatting.BLUE);
        CODE_TO_FORMAT.put('a', ChatFormatting.GREEN);
        CODE_TO_FORMAT.put('b', ChatFormatting.AQUA);
        CODE_TO_FORMAT.put('c', ChatFormatting.RED);
        CODE_TO_FORMAT.put('d', ChatFormatting.LIGHT_PURPLE);
        CODE_TO_FORMAT.put('e', ChatFormatting.YELLOW);
        CODE_TO_FORMAT.put('f', ChatFormatting.WHITE);
        CODE_TO_FORMAT.put('k', ChatFormatting.OBFUSCATED);
        CODE_TO_FORMAT.put('l', ChatFormatting.BOLD);
        CODE_TO_FORMAT.put('m', ChatFormatting.STRIKETHROUGH);
        CODE_TO_FORMAT.put('n', ChatFormatting.UNDERLINE);
        CODE_TO_FORMAT.put('o', ChatFormatting.ITALIC);
        CODE_TO_FORMAT.put('r', ChatFormatting.RESET);
        // 按原版 16 色顺序建立反查表
        int[] colorCodes = {0x000000,0x0000AA,0x00AA00,0x00AAAA,0xAA0000,0xAA00AA,0xFFAA00,0xAAAAAA,0x555555,0x5555FF,0x55FF55,0x55FFFF,0xFF5555,0xFF55FF,0xFFFF55,0xFFFFFF};
        char[] chars =    {'0','1','2','3','4','5','6','7','8','9','a','b','c','d','e','f'};
        for (int i = 0; i < colorCodes.length; i++) COLOR_TO_CODE.put(colorCodes[i], chars[i]);
    }

    // 颜色类格式集合：出现新颜色码时需要清除此前的装饰
    private static final Set<ChatFormatting> COLOR_FORMATS = new HashSet<>(Arrays.asList(
        ChatFormatting.BLACK, ChatFormatting.DARK_BLUE, ChatFormatting.DARK_GREEN, ChatFormatting.DARK_AQUA,
        ChatFormatting.DARK_RED, ChatFormatting.DARK_PURPLE, ChatFormatting.GOLD, ChatFormatting.GRAY,
        ChatFormatting.DARK_GRAY, ChatFormatting.BLUE, ChatFormatting.GREEN, ChatFormatting.AQUA,
        ChatFormatting.RED, ChatFormatting.LIGHT_PURPLE, ChatFormatting.YELLOW, ChatFormatting.WHITE
    ));

    private ComponentFormatting() {}

    /** 聊天用序列化：每个片段末尾追加 §r，避免样式串到下一段。 */
    public static String textToFormattedString(Component text) {
        StringBuilder sb = new StringBuilder();
        text.visit((style, string) -> {
            // 颜色、装饰、正文与 §r 重置统一由共用方法写出
            appendFormatted(sb, style, string);
            return Optional.empty();
        }, Style.EMPTY);
        return sb.toString();
    }

    /** 按样式写出颜色、装饰、正文，并在片段末尾补 §r 重置。 */
    public static void appendFormatted(StringBuilder sb, Style style, String string) {
        if (style != null && style.getColor() != null) {
            Character c = COLOR_TO_CODE.get(style.getColor().getValue() & 0xFFFFFF);
            if (c != null) sb.append('\u00A7').append(c);
        }
        if (style != null) {
            if (style.isBold()) sb.append("\u00A7l");
            if (style.isItalic()) sb.append("\u00A7o");
            if (style.isUnderlined()) sb.append("\u00A7n");
            if (style.isStrikethrough()) sb.append("\u00A7m");
            if (style.isObfuscated()) sb.append("\u00A7k");
        }
        sb.append(string);
        sb.append("\u00A7r");
    }

    /** 聊天用解析：未知格式码直接丢弃，只保留已知颜色与装饰。 */
    public static MutableComponent formattedStringToText(String formatted) {
        MutableComponent result = Component.empty();
        StringBuilder current = new StringBuilder();
        ChatFormatting currentColor = null;
        boolean bold = false, italic = false, underline = false, strikethrough = false, obfuscated = false;

        for (int i = 0; i < formatted.length(); i++) {
            if (formatted.charAt(i) == '\u00A7' && i + 1 < formatted.length()) {
                // 先把上一段正文连同当时生效的样式写出
                if (current.length() > 0) {
                    MutableComponent segment = Component.literal(current.toString());
                    applyStyle(segment, currentColor, bold, italic, underline, strikethrough, obfuscated);
                    result.append(segment);
                    current.setLength(0);
                }
                char code = Character.toLowerCase(formatted.charAt(i + 1));
                ChatFormatting fmt = CODE_TO_FORMAT.get(code);
                if (fmt != null) {
                    if (COLOR_FORMATS.contains(fmt)) {
                        currentColor = fmt;
                        bold = false; italic = false; underline = false; strikethrough = false; obfuscated = false;
                    } else if (fmt == ChatFormatting.RESET) {
                        currentColor = null;
                        bold = false; italic = false; underline = false; strikethrough = false; obfuscated = false;
                    } else if (fmt == ChatFormatting.BOLD) bold = true;
                    else if (fmt == ChatFormatting.ITALIC) italic = true;
                    else if (fmt == ChatFormatting.UNDERLINE) underline = true;
                    else if (fmt == ChatFormatting.STRIKETHROUGH) strikethrough = true;
                    else if (fmt == ChatFormatting.OBFUSCATED) obfuscated = true;
                }
                i++; // 跳过格式码字符
            } else {
                current.append(formatted.charAt(i));
            }
        }
        // 冲出剩余片段
        if (current.length() > 0) {
            MutableComponent segment = Component.literal(current.toString());
            applyStyle(segment, currentColor, bold, italic, underline, strikethrough, obfuscated);
            result.append(segment);
        }
        return result;
    }

    /** 提示框与缓存键用序列化：保持原样，不追加 §r。 */
    public static String toFormattedString(Component text) {
        StringBuilder sb = new StringBuilder();
        text.visit((style, string) -> {
            TextColor color = style.getColor();
            if (color != null) {
                // 使用反查表将 RGB 还原为 §code
                int rgb = color.getValue() & 0xFFFFFF;
                Character code = COLOR_TO_CODE.get(rgb);
                if (code != null) {
                    sb.append('\u00A7').append(code);
                }
            }
            if (style.isBold()) sb.append("\u00A7l");
            if (style.isItalic()) sb.append("\u00A7o");
            if (style.isUnderlined()) sb.append("\u00A7n");
            if (style.isStrikethrough()) sb.append("\u00A7m");
            if (style.isObfuscated()) sb.append("\u00A7k");
            sb.append(string);
            return Optional.empty();
        }, Style.EMPTY);
        return sb.toString();
    }

    /** 提示框用解析：未知格式码保留为文字，不做丢弃。 */
    public static Component parseColorCodes(String text) {
        MutableComponent root = Component.empty();
        String[] parts = text.split("\u00A7");
        if (parts.length == 0) return Component.literal(text);
        root.append(Component.literal(parts[0]));
        List<ChatFormatting> activeFormats = new ArrayList<>();
        for (int i = 1; i < parts.length; i++) {
            String part = parts[i];
            if (part.isEmpty()) continue;
            char code = Character.toLowerCase(part.charAt(0));
            ChatFormatting format = CODE_TO_FORMAT.get(code);
            if (format != null) {
                if (COLOR_FORMATS.contains(format) || format == ChatFormatting.RESET) activeFormats.clear();
                if (format != ChatFormatting.RESET) activeFormats.add(format);
                if (part.length() > 1) {
                    MutableComponent t = Component.literal(part.substring(1));
                    for (ChatFormatting f : activeFormats) t.withStyle(f);
                    root.append(t);
                }
            } else {
                root.append(Component.literal("\u00A7" + part));
            }
        }
        return root;
    }

    private static void applyStyle(MutableComponent text, ChatFormatting color, boolean bold, boolean italic, boolean underline, boolean strikethrough, boolean obfuscated) {
        Style s = Style.EMPTY;
        if (color != null) s = s.applyFormat(color);
        if (bold) s = s.applyFormat(ChatFormatting.BOLD);
        if (italic) s = s.applyFormat(ChatFormatting.ITALIC);
        if (underline) s = s.applyFormat(ChatFormatting.UNDERLINE);
        if (strikethrough) s = s.applyFormat(ChatFormatting.STRIKETHROUGH);
        if (obfuscated) s = s.applyFormat(ChatFormatting.OBFUSCATED);
        text.withStyle(s);
    }
}
