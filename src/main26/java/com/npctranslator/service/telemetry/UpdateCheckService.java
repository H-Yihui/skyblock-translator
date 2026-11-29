package com.npctranslator.service.telemetry;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.npctranslator.config.ModConfig;
import com.npctranslator.log.ModLog;
import com.npctranslator.service.telemetry.domain.ReleaseInfo;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 模组版本更新检查服务：进服时异步查询一次 GitHub 最新正式版，有新版本则在聊天栏提醒。
 */
public final class UpdateCheckService {
    public static final String REPO = "starlightgl/skyblock-zh-translator";
    public static final String MOD_ID = "hypixel-npc-and-items-translate";
    private static final Pattern NUM = Pattern.compile("\\d+");
    private static volatile boolean checked = false;

    private UpdateCheckService() {}

    /** 玩家加入服务器时按配置触发异步更新检查。 */
    public static void onJoin(Minecraft client) {
        ModConfig c = ModConfig.INSTANCE;
        if (checked || c == null || !c.general.checkUpdates) return;
        checked = true;
        CompletableFuture.runAsync(() -> {
            try {
                String current = currentVersion();
                if (current.isEmpty()) return;
                HttpRequest req = HttpRequest.newBuilder(
                                URI.create("https://api.github.com/repos/" + REPO + "/releases/latest"))
                        .header("Accept", "application/vnd.github+json")
                        .header("User-Agent", "skyblock-zh-translator")
                        .timeout(Duration.ofSeconds(10))
                        .GET().build();
                HttpResponse<String> resp = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(6)).build()
                        .send(req, HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() != 200) {
                    ModLog.CLIENT.debug("更新检查返回非 200 状态码：{}", resp.statusCode());
                    return;
                }
                JsonObject o = JsonParser.parseString(resp.body()).getAsJsonObject();
                String latest = o.get("tag_name").getAsString().replaceFirst("^v", "");
                String url = o.get("html_url").getAsString();
                ReleaseInfo info = new ReleaseInfo(latest, url);
                if (compare(info.tagName(), current) <= 0) return;
                ModLog.CLIENT.info("检测到新版本 {}（当前版本 {}）", info.tagName(), current);
                Thread.sleep(4000); // 先等待服务器进服消息滚屏完毕
                client.execute(() -> {
                    if (client.player == null) return;
                    MutableComponent link = Component.literal("[打开下载页]").withStyle(s -> s
                            .withColor(ChatFormatting.AQUA).withUnderlined(true)
                            .withClickEvent(new ClickEvent.OpenUrl(URI.create(info.htmlUrl())))
                            .withHoverEvent(new HoverEvent.ShowText(Component.literal(info.htmlUrl()))));
                    client.player.sendSystemMessage(Component.literal("[SkyBlock 中文翻译] 有新版本 " + info.tagName()
                            + "（你现在是 " + current + "） ").withStyle(ChatFormatting.GOLD).append(link));
                });
            } catch (Throwable e) {
                ModLog.CLIENT.debug("更新检查失败：{}", e.getMessage());
            }
        });
    }

    /** 返回当前运行 jar 的版本号（去除 "+mc26.x" 构建后缀）。 */
    public static String currentVersion() {
        return FabricLoader.getInstance().getModContainer(MOD_ID)
                .map(c -> c.getMetadata().getVersion().getFriendlyString())
                .orElse("")
                .replaceFirst("\\+.*$", "");
    }

    /** 逐段比较版本号；带有 "-beta"/"-pre"/"-rc" 后缀的版本视为旧于正式版。 */
    static int compare(String a, String b) {
        List<Integer> x = nums(a);
        List<Integer> y = nums(b);
        for (int i = 0; i < Math.max(x.size(), y.size()); i++) {
            int p = i < x.size() ? x.get(i) : -1;
            int q = i < y.size() ? y.get(i) : -1;
            if (p != q) return Integer.compare(p, q);
        }
        boolean preA = a.matches(".*-(beta|pre|rc).*");
        boolean preB = b.matches(".*-(beta|pre|rc).*");
        return preA == preB ? 0 : (preA ? -1 : 1);
    }

    private static List<Integer> nums(String v) {
        String core = v.replaceFirst("-(beta|pre|rc).*$", "");
        List<Integer> out = new ArrayList<>();
        Matcher m = NUM.matcher(core);
        while (m.find()) {
            try {
                out.add(Integer.parseInt(m.group()));
            } catch (NumberFormatException e) {
                out.add(0);
            }
        }
        return out;
    }
}
