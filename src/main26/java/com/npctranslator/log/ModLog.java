package com.npctranslator.log;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 模组统一日志门面：所有模块共用名为 {@code NPCTranslator} 的 SLF4J Logger，
 * 并在消息开头附加 {@code [模块名]} 标签，便于通过 {@code (NPCTranslator)} 或
 * {@code (NPCTranslator) [模块名]} 快速检索日志。
 */
public final class ModLog {
    private static final Logger LOGGER = LoggerFactory.getLogger("NPCTranslator");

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
    /** 由 {@code /translate debug} 控制的翻译过程诊断日志。 */
    public static final ModuleLogger DEBUG = of("Debug");
    /** 模组配置读写与设置界面。 */
    public static final ModuleLogger CONFIG = of("Config");
    /** 文本采集、覆盖率统计与问题报告。 */
    public static final ModuleLogger COLLECTOR = of("Collector");
    /** 语音朗读（TTS）播放。 */
    public static final ModuleLogger TTS = of("TTS");

    private ModLog() {}

    /** 按模块名创建带 {@code [模块名]} 前缀的日志封装。 */
    public static ModuleLogger of(String module) {
        return new ModuleLogger("[" + module + "] ");
    }

    /** 绑定固定模块前缀的轻量 SLF4J 包装器。 */
    public static final class ModuleLogger {
        private final String prefix;

        private ModuleLogger(String prefix) {
            this.prefix = prefix;
        }

        public void info(String format, Object... args) {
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
