package com.npctranslator.exception;

import com.npctranslator.client.ClientAccess;
import com.npctranslator.config.enums.TranslationProvider;
import com.npctranslator.log.ModLog;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;

import javax.net.ssl.SSLException;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Supplier;

/**
 * 全局异常处理器：统一分类翻译与网络异常、控制聊天栏限频提示、
 * 构造提示框错误组件，并为触发器入口提供轻量异常边界守卫。
 */
public final class GlobalExceptionHandler {
    private static final long NOTICE_INTERVAL_MS = 10_000L;
    private static final long TRIGGER_WARN_INTERVAL_MS = 10_000L;
    private static final int MAX_WARN_SCENES = 256;
    private static final ConcurrentHashMap<String, Long> LAST_TRIGGER_WARN = new ConcurrentHashMap<>();
    private static volatile long lastErrorNotice = 0L;

    private GlobalExceptionHandler() {}

    /** 解包 {@link CompletionException} 并对异常链分类为标准 {@link TranslationErrorType}。 */
    public static TranslationErrorType classify(Throwable failure) {
        Throwable root = unwrap(failure);
        if (root == null) return TranslationErrorType.UNKNOWN;
        Throwable current = root;
        while (current != null) {
            if (current instanceof TranslationException te) {
                return te.getType();
            }
            if (current instanceof SSLException) {
                return TranslationErrorType.SSL_ERROR;
            }
            if (current instanceof HttpTimeoutException || current instanceof SocketTimeoutException) {
                return TranslationErrorType.TIMEOUT;
            }
            if (current instanceof RejectedExecutionException) {
                return TranslationErrorType.QUEUE_FULL;
            }
            current = current.getCause();
        }
        String msg = root.getMessage();
        if (msg != null) {
            if (msg.contains("401") || msg.contains("403")) return TranslationErrorType.AUTH_FAILED;
            if (msg.contains("429")) return TranslationErrorType.RATE_LIMITED;
        }
        return TranslationErrorType.UNKNOWN;
    }

    /** 判断该异常是否允许重试（证书错误、鉴权失败、缺 Key、禁用 AI 均立即失败不重试）。 */
    public static boolean isRetryable(Throwable failure) {
        TranslationErrorType type = classify(failure);
        return type != TranslationErrorType.SSL_ERROR
                && type != TranslationErrorType.AUTH_FAILED
                && type != TranslationErrorType.AI_DISABLED
                && type != TranslationErrorType.MISSING_API_KEY
                && type != TranslationErrorType.CUSTOM_NOT_CONFIGURED;
    }

    /** 翻译失败时在聊天栏显示红色错误提示（10 秒内最多提示一次，防刷屏）。 */
    public static void notifyChat(Throwable failure) {
        Throwable root = unwrap(failure);
        if (root == null) return;
        long now = System.currentTimeMillis();
        if (now - lastErrorNotice < NOTICE_INTERVAL_MS) return;
        lastErrorNotice = now;
        String msg = root.getMessage() == null ? root.getClass().getSimpleName() : root.getMessage();
        String shortened = ProviderErrorParser.shorten(msg, 160);
        ModLog.API.warn("翻译失败 [{}]：{}", classify(root), shortened);
        Minecraft client = Minecraft.getInstance();
        if (client == null) return;
        client.execute(() -> {
            if (client.player != null) {
                client.player.sendSystemMessage(
                        Component.literal("[翻译失败] " + shortened)
                                .withStyle(ChatFormatting.RED));
            }
        });
    }

    /** 在聊天栏即时提示缺 Key / 未配置 Custom API 错误。 */
    public static void notifyConfigErrorToChat(TranslationErrorType type) {
        ModLog.API.warn("翻译接口配置不完整：{}", type);
        Minecraft client = Minecraft.getInstance();
        if (client == null) return;
        String key = type == TranslationErrorType.CUSTOM_NOT_CONFIGURED
                ? "npctranslator.error.custom_config"
                : "npctranslator.error.config";
        client.execute(() -> {
            ChatComponent chat = ClientAccess.getChatComponent(client);
            if (chat != null) {
                chat.addClientSystemMessage(Component.translatable(key).withStyle(ChatFormatting.RED));
            }
        });
    }

    /** 将异常转换为可展示在物品提示框内的红色粗体错误行。 */
    public static List<Component> toTooltipError(Throwable failure, TranslationProvider provider) {
        TranslationErrorType type = classify(failure);
        if (type == TranslationErrorType.MISSING_API_KEY) {
            return List.of(Component.translatable("npctranslator.error.config")
                    .withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
        }
        if (type == TranslationErrorType.CUSTOM_NOT_CONFIGURED) {
            return List.of(Component.translatable("npctranslator.error.custom_config")
                    .withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
        }
        String providerName = provider == null ? "API" : provider.toString();
        String errorMsgKey = switch (type) {
            case AUTH_FAILED -> "npctranslator.error.api_key_invalid";
            case RATE_LIMITED -> "npctranslator.error.api_limit_exceeded";
            default -> "npctranslator.error.api_general";
        };
        ModLog.API.warn("物品提示框翻译异常 [{}]：{}", type, failure == null ? "" : failure.getMessage());
        return List.of(Component.translatable(errorMsgKey, providerName)
                .withStyle(Style.EMPTY.withColor(ChatFormatting.RED).withBold(true)));
    }

    /** 执行无返回值触发器入口，捕获异常并按场景限频记录警告日志。 */
    public static void runSafe(String scene, ThrowingRunnable action) {
        try {
            action.run();
        } catch (VirtualMachineError err) {
            throw err;
        } catch (Throwable t) {
            warnThrottled(scene, t);
        }
    }

    /** 执行无返回值触发器入口；失败时限频记录日志并安全执行降级回调（用于渲染拦截回退原版绘制）。 */
    public static void runSafe(String scene, ThrowingRunnable action, Runnable fallback) {
        try {
            action.run();
        } catch (VirtualMachineError err) {
            throw err;
        } catch (Throwable t) {
            warnThrottled(scene, t);
            if (fallback != null) {
                try {
                    fallback.run();
                } catch (VirtualMachineError err) {
                    throw err;
                } catch (Throwable fallbackErr) {
                    warnThrottled(scene + ":fallback", fallbackErr);
                }
            }
        }
    }

    /** 执行有返回值同步触发器入口，捕获异常并按场景限频日志后返回降级值。 */
    public static <T> T callSafe(String scene, ThrowingSupplier<T> action, T fallback) {
        try {
            return action.get();
        } catch (VirtualMachineError err) {
            throw err;
        } catch (Throwable t) {
            warnThrottled(scene, t);
            return fallback;
        }
    }

    /** 执行有返回值同步触发器入口，仅在失败时才计算懒加载降级值。 */
    public static <T> T callSafeLazy(String scene, ThrowingSupplier<T> action, Supplier<T> fallbackSupplier) {
        try {
            return action.get();
        } catch (VirtualMachineError err) {
            throw err;
        } catch (Throwable t) {
            warnThrottled(scene, t);
            return fallbackSupplier != null ? fallbackSupplier.get() : null;
        }
    }

    /** 免捕获单参方法引用重载：供高频渲染路径零 GC 分配调用，失败时限频日志并返回降级值。 */
    public static <A, R> R callSafe(String scene, ThrowingFunction<A, R> action, A arg, R fallback) {
        try {
            return action.apply(arg);
        } catch (VirtualMachineError err) {
            throw err;
        } catch (Throwable t) {
            warnThrottled(scene, t);
            return fallback;
        }
    }

    /** 执行异步触发器或业务入口，将同步阶段抛出的异常或空返回值统一收口为失败 {@link CompletableFuture}。 */
    public static <T> CompletableFuture<T> asyncSafe(ThrowingSupplier<CompletableFuture<T>> action) {
        try {
            CompletableFuture<T> future = action.get();
            return future != null
                    ? future
                    : CompletableFuture.failedFuture(new IllegalStateException("异步任务返回了空 Future"));
        } catch (VirtualMachineError err) {
            throw err;
        } catch (Throwable t) {
            return CompletableFuture.failedFuture(t);
        }
    }

    private static void warnThrottled(String scene, Throwable failure) {
        Throwable root = unwrap(failure);
        if (root == null) return;
        String key = (scene == null || scene.isBlank()) ? "unknown" : scene;
        long now = System.currentTimeMillis();
        Long prev = LAST_TRIGGER_WARN.get(key);
        if (prev != null && now - prev < TRIGGER_WARN_INTERVAL_MS) return;
        if (LAST_TRIGGER_WARN.size() >= MAX_WARN_SCENES) {
            LAST_TRIGGER_WARN.clear();
        }
        LAST_TRIGGER_WARN.put(key, now);
        String msg = root.getMessage() == null ? root.getClass().getSimpleName() : root.getMessage();
        String shortened = ProviderErrorParser.shorten(msg, 160);
        ModLog.CLIENT.warn("触发器边界异常 [{}]：{}", key, shortened, root);
    }

    private static Throwable unwrap(Throwable t) {
        Throwable cur = t;
        while (cur instanceof CompletionException && cur.getCause() != null) {
            cur = cur.getCause();
        }
        return cur;
    }

    /** 允许抛出受检异常的无参动作接口。 */
    @FunctionalInterface
    public interface ThrowingRunnable {
        void run() throws Exception;
    }

    /** 允许抛出受检异常的无参供给接口。 */
    @FunctionalInterface
    public interface ThrowingSupplier<T> {
        T get() throws Exception;
    }

    /** 允许抛出受检异常的单参映射接口，配合方法引用避免渲染路径 Lambda 分配。 */
    @FunctionalInterface
    public interface ThrowingFunction<A, R> {
        R apply(A arg) throws Exception;
    }
}
