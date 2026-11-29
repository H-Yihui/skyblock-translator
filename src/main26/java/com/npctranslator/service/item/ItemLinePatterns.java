package com.npctranslator.service.item;

import java.util.regex.Pattern;

/**
 * {@link ItemLinePlanner} 使用的提示框断行判定、列表符号及裸名称匹配正则常量。
 */
final class ItemLinePatterns {
    static final Pattern SENTENCE_END = Pattern.compile(".*[.!?:。！？：]$");
    static final Pattern LABEL_LINE = Pattern.compile("^[A-Z][A-Za-z' ]{0,25}:(\\s|$).*");
    static final Pattern BULLET_START = Pattern.compile("^[•◆▸►»›*✦✧▪■□●○◇◈❖➤➜→\\-+].*");
    static final Pattern COLOR = Pattern.compile("§[0-9a-fA-Fr]");
    static final Pattern BULLET = Pattern.compile(
            "^((?:§[0-9a-fk-or])*\\s*(?:§[0-9a-fk-or])*(?:[▶•‣›◆➜→∙●■◇◈★✦✧✔✖\\-]\\s*(?:§[0-9a-fk-or])*)?)(.+)$");
    /** "§6Mossy Box §8(Mining)"：名称后括号内带有分类标签。 */
    static final Pattern CATEGORY = Pattern.compile(
            "^(.*?\\S)(\\s*(?:§[0-9a-fk-or])*\\s*\\((?:§[0-9a-fk-or])*)([A-Za-z]+)((?:§[0-9a-fk-or])*\\))\\s*$");
    static final Pattern TO_NAME = Pattern.compile("^((?:§[0-9a-fk-or])*)To ((?:§[0-9a-fk-or])*)(.+)$");
    static final Pattern LEVEL_NAME = Pattern.compile("^((?:§[0-9a-fk-or])*)\\[Lv(\\d+)\\] ?(.+)$");
    static final Pattern LOOSE = Pattern.compile(
            "^([^A-Za-z]*?)([A-Za-z][A-Za-z0-9'’.&\\- ]*?[A-Za-z.])((?:\\s+x[\\d,]+(?:-[\\d,]+)?|\\s*\\(\\d[\\d.,]*%\\)|\\s*[✪➊➋➌➍➎]+)*[^A-Za-z]*)$");

    private ItemLinePatterns() {}
}
