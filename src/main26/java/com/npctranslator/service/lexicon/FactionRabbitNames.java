package com.npctranslator.service.lexicon;

import com.google.gson.*;
import com.npctranslator.log.ModLog;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

/** 仅在已确认的阵营兔子或 Hoppity 兔子提示框中解析专有兔子名称。 */
public final class FactionRabbitNames {
    private static final Map<String,String> NAMES = new HashMap<>();
    private static final Map<String,String> HOPPITY = new HashMap<>();
    private static final Pattern FACTION = Pattern.compile("\\b(?:City|Mountain|Country|Beach|Forest|Water) Faction Rabbit\\b");
    /** Hoppity 兔子的稀有度行（"COMMON RABBIT"、"DIVINE RABBIT"）。 */
    private static final Pattern HOPPITY_RABBIT = Pattern.compile("\\b(?:COMMON|UNCOMMON|RARE|EPIC|LEGENDARY|MYTHIC|DIVINE|SPECIAL) RABBIT\\b");
    static {
        try (InputStream in=FactionRabbitNames.class.getResourceAsStream("/assets/hypixel-npc-and-items-translate/defaults/faction_rabbit_names.json")) {
            if(in!=null) {
                JsonObject root=JsonParser.parseReader(new InputStreamReader(in,StandardCharsets.UTF_8)).getAsJsonObject();
                for(var e:root.getAsJsonObject("names").entrySet()) NAMES.put(e.getKey(),e.getValue().getAsString());
                if(root.has("hoppity")) for(var e:root.getAsJsonObject("hoppity").entrySet()) HOPPITY.put(e.getKey(),e.getValue().getAsString());
                ModLog.DATA.info("阵营兔子名称表加载完成：阵营 {} 条，Hoppity {} 条", NAMES.size(), HOPPITY.size());
            }
        } catch(Exception e) { ModLog.DATA.warn("读取阵营兔子名称表失败：{}", e.getMessage()); }
    }
    private FactionRabbitNames() {}
    public static String tooltipName(List<String> lines) {
        if(lines.isEmpty()) return null;
        String title=lines.get(0);String plain=title.replaceAll("§.","").trim();
        if(!NAMES.containsKey(plain)&&!HOPPITY.containsKey(plain)) return null;
        String body=String.join(" ",lines.subList(1,lines.size())).replaceAll("§.","").replaceAll("\\s+"," ");
        String zh=null;
        if(NAMES.containsKey(plain)&&FACTION.matcher(body).find()) zh=NAMES.get(plain);
        else if(HOPPITY.containsKey(plain)&&HOPPITY_RABBIT.matcher(body).find()) zh=HOPPITY.get(plain);
        if(zh==null) return null;
        var lead=Pattern.compile("^(?:§.)*").matcher(title.trim());
        return (lead.find()?lead.group():"")+zh;
    }
}
