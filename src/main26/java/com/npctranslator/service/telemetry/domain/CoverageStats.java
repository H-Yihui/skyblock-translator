package com.npctranslator.service.telemetry.domain;

import java.util.List;

/**
 * 运行时翻译覆盖率统计汇总值对象。
 */
public record CoverageStats(
        int covered,
        int missing,
        int percentage,
        List<String> sampleMissing
) {
}
