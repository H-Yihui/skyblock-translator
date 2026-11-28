package com.npctranslator.log;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.helpers.MessageFormatter;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 模组统一日志门面：所有模块共用名为 {@code NPCTranslator} 的 SLF4J Logger，
 * 并在消息开头附加 {@code [模块名]} 标签，便于通过 {@code (NPCTranslator)} 或
 * {@code (NPCTranslator) [模块名]} 快速检索日志。
 */
public final class ModLog {
    private static final Logger LOGGER = LoggerFactory.getLogger("NPCTranslator");
    /** {@code /translate debug} 诊断开关；仅开启时输出 {@link #DEBUG} 日志。 */
    private static volatile boolean debugMode = false;
    /** 诊断日志去重集合（超限自动清空），避免高频渲染场景刷屏。 */
    private static final Set<String> DEBUG_SEEN = ConcurrentHashMap.newKeySet();

    /** 客户端初始化、事件注册与界面访问。 */
    public static final ModuleLogger CLIENT = of("Client");
    /** 联网 AI 翻译与自定义 API 请求。 */
    public static final ModuleLogger API = of("API");
    /** 翻译调度引擎。 */
    public static final ModuleLogger ENGINE = of("Engine");
    /** 本地词表、短语库与静态翻译规则加载。 */
    public static final ModuleLogger DATA = of("Data");
    /** 本地翻译缓存词典持久化。 */
    public static final ModuleLogger DICT = of("Dict");
    /** HUD 与其他模组文本异步翻译。 */
    public static final ModuleLogger HUD = of("HUD");
    /** 由 {@code /translate debug} 控制的翻译过程诊断日志（带开关门控与去重）。 */
    public static final ModuleLogger DEBUG = new ModuleLogger("[Debug] ", true);
    /** 模组配置读写与设置界面。 */
    public static final ModuleLogger CONFIG = of("Config");
    /** 文本采集、覆盖率统计与问题报告。 */
    public static final ModuleLogger COLLECTOR = of("Collector");
    /** 语音朗读（TTS）播放。 */
    public static final ModuleLogger TTS = of("TTS");

    private ModLog() {}

    /** 判断 {@code /translate debug} 诊断日志开关是否开启。 */
    public static boolean isDebugMode() {
        return debugMode;
    }

    /** 切换 {@code /translate debug} 诊断日志开关并返回切换后的状态。 */
    public static boolean toggleDebugMode() {
        debugMode = !debugMode;
        return debugMode;
    }

    /** 按模块名创建带 {@code [模块名]} 前缀的日志封装。 */
    public static ModuleLogger of(String module) {
        return new ModuleLogger("[" + module + "] ", false);
    }

    /** 绑定固定模块前缀的轻量 SLF4J 包装器。 */
    public static final class ModuleLogger {
        private final String prefix;
        private final boolean gatedDedup;

        private ModuleLogger(String prefix, boolean gatedDedup) {
            this.prefix = prefix;
            this.gatedDedup = gatedDedup;
        }

        public void info(String format, Object... args) {
            if (gatedDedup) {
                if (!debugMode || !LOGGER.isInfoEnabled()) return;
                String msg = MessageFormatter.arrayFormat(format, args).getMessage();
                if (DEBUG_SEEN.size() > 4000) DEBUG_SEEN.clear();
                if (DEBUG_SEEN.add(msg)) {
                    LOGGER.info(prefix + "{}", msg);
                }
                return;
            }
            if (LOGGER.isInfoEnabled()) {
                LOGGER.info(prefix + format, args);
            }
        }

        public void warn(String format, Object... args) {
            if (LOGGER.isWarnEnabled()) {
                LOGGER.warn(prefix + format, args);
            }
        }

        public void warn(String message, Throwable cause) {
            if (LOGGER.isWarnEnabled()) {
                LOGGER.warn(prefix + message, cause);
            }
        }

        public void error(String format, Object... args) {
            if (LOGGER.isErrorEnabled()) {
                LOGGER.error(prefix + format, args);
            }
        }

        public void error(String message, Throwable cause) {
            if (LOGGER.isErrorEnabled()) {
                LOGGER.error(prefix + message, cause);
            }
        }

        public void debug(String format, Object... args) {
            if (LOGGER.isDebugEnabled()) {
                LOGGER.debug(prefix + format, args);
            }
        }

        public void debug(String message, Throwable cause) {
            if (LOGGER.isDebugEnabled()) {
                LOGGER.debug(prefix + message, cause);
            }
        }
    }
}
