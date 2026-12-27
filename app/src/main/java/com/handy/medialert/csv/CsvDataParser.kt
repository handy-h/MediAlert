package com.handy.medialert.csv

import com.handy.medialert.data.entity.FrequencyType

/**
 * CSV 数据解析工具
 * 从 CSV 导入的频率文本 / 库存显示文本解析为结构化数据。
 * 纯函数、无 Android 依赖，便于单元测试。
 *
 * 所有解析入口都做数值校验：非法（非有限、负数、超上限、无法识别）一律返回 null，
 * 绝不把毒数据（0 剂量、NaN、Infinity 等）放进数据库。
 */
object CsvDataParser {

    /** 频率值上限（天）：约 10 年，超出视为坏数据 */
    const val MAX_FREQUENCY_VALUE = 3650

    /** 每日剂量上限：超出视为坏数据 */
    const val MAX_DAILY_DOSAGE = 1_000_000.0

    // 中文和英文频率解析正则（向后兼容旧CSV + 支持新英文CSV）
    private val freqRegexEveryDayZh = Regex("""每(\d+)天([\d.]+).+""")
    private val freqRegexEveryXthZh = Regex("""每隔(\d+)天([\d.]+).+""")
    private val freqRegexEveryDayEn = Regex("""(?i)Every\s+(\d+)\s*days?\s+([\d.]+).+""")
    private val freqRegexEveryXthEn = Regex("""(?i)Every\s+(\d+)th\s*day\s+([\d.]+).+""")

    /**
     * 解析用药频率文本（如 "每1天1片"、"每隔2天0.5片"、"Every 1 days 1片"）
     * @return Triple(频率类型, 频率值, 每日剂量)，无法识别或数值非法时返回 null。
     *         合法范围：frequencyValue 在 1..[MAX_FREQUENCY_VALUE]，
     *         dailyDosage 为有限正数且不超过 [MAX_DAILY_DOSAGE]。
     */
    fun parseFrequencyText(freqText: String): Triple<FrequencyType, Int, Double>? {
        val text = freqText.trim()
        // 先尝试中文正则
        freqRegexEveryDayZh.matchEntire(text)?.let {
            return validated(FrequencyType.EVERY_X_DAYS, it.groupValues[1], it.groupValues[2])
        }
        freqRegexEveryXthZh.matchEntire(text)?.let {
            return validated(FrequencyType.EVERY_XTH_DAY, it.groupValues[1], it.groupValues[2])
        }
        // 再尝试英文正则
        freqRegexEveryDayEn.matchEntire(text)?.let {
            return validated(FrequencyType.EVERY_X_DAYS, it.groupValues[1], it.groupValues[2])
        }
        freqRegexEveryXthEn.matchEntire(text)?.let {
            return validated(FrequencyType.EVERY_XTH_DAY, it.groupValues[1], it.groupValues[2])
        }
        return null
    }

    private fun validated(
        type: FrequencyType,
        freqValueText: String,
        dailyDosageText: String
    ): Triple<FrequencyType, Int, Double>? {
        val freqValue = freqValueText.toIntOrNull() ?: return null
        val dailyDosage = dailyDosageText.toDoubleOrNull() ?: return null
        if (freqValue !in 1..MAX_FREQUENCY_VALUE) return null
        if (!dailyDosage.isFinite() || dailyDosage <= 0.0 || dailyDosage > MAX_DAILY_DOSAGE) return null
        return Triple(type, freqValue, dailyDosage)
    }

    /**
     * 解析库存显示文本回 Double 总剂量单位。
     *
     * 支持的形式：
     * - 纯数字："31"、"31.5"（直接作为总剂量）
     * - 整包装 + 零散："2盒3片"（每盒 14 → 31）
     * - 仅整包装："5瓶"（每瓶 10 → 50）
     * - 仅零散："0.5片"
     *
     * 包装单位与剂型相同时（如同为"支"）按零散解析："5支" → 5，
     * 避免把零散数误当整包装数放大 packageSize 倍。
     *
     * @return 解析结果；无法解析、负数或非有限值时返回 null（调用方应把该行报错，
     *         而不是静默按 0 导入）。
     */
    fun parseStockDisplay(
        stockDisplay: String,
        packageUnit: String,
        dosageForm: String,
        packageSize: Double
    ): Double? {
        if (!packageSize.isFinite() || packageSize <= 0.0) return null
        val text = stockDisplay.trim()
        if (text.isEmpty()) return null

        // 纯数字库存
        text.toDoubleOrNull()?.let { value ->
            return value.takeIf { it.isFinite() && it >= 0.0 }
        }

        val pkgUnit = packageUnit.trim()
        val form = dosageForm.trim()

        // 包装单位与剂型相同：只能按零散解析，避免放大
        if (pkgUnit.isNotEmpty() && pkgUnit == form) {
            return parseLoose(text, form)
        }

        val pkgIndex = if (pkgUnit.isEmpty()) -1 else text.indexOf(pkgUnit)
        if (pkgIndex < 0) {
            // 无整包装部分，只接受零散形式
            return parseLoose(text, form)
        }

        val packages = parseNonNegative(text.substring(0, pkgIndex)) ?: return null
        val remainderText = text.substring(pkgIndex + pkgUnit.length).trim()
        val remainder = if (remainderText.isEmpty()) {
            0.0
        } else {
            parseLoose(remainderText, form) ?: return null
        }
        val total = packages * packageSize + remainder
        return total.takeIf { it.isFinite() && it >= 0.0 }
    }

    /** 解析 "0.5片" 形式的零散库存；不以剂型结尾或数值非法时返回 null */
    private fun parseLoose(text: String, dosageForm: String): Double? {
        if (dosageForm.isEmpty() || !text.endsWith(dosageForm)) return null
        return parseNonNegative(text.removeSuffix(dosageForm))
    }

    private fun parseNonNegative(text: String): Double? {
        val value = text.trim().toDoubleOrNull() ?: return null
        return value.takeIf { it.isFinite() && it >= 0.0 }
    }
}
