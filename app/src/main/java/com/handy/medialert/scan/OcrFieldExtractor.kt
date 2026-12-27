package com.handy.medialert.scan

/** OCR 识别出的一行文字。[heightPx] 为文字行包围盒高度，近似字号大小。 */
data class OcrLine(
    val text: String,
    val heightPx: Int
)

/**
 * 从药盒 OCR 文字行中启发式提取预填字段。
 *
 * 原则：宁缺毋滥。提取不到的字段留空，绝不猜测；
 * 提取结果只是预填候选，必须经用户在表单中确认后才保存。
 */
object OcrFieldExtractor {

    /** 剂型后缀 → 计数单位。按后缀长度降序匹配，避免「滴眼液」被「液」类短后缀截断。 */
    private val DOSAGE_SUFFIXES: List<Pair<String, String>> = listOf(
        "滴眼液" to "支",
        "口服液" to "支",
        "注射液" to "支",
        "喷雾剂" to "瓶",
        "胶囊" to "粒",
        "颗粒" to "袋",
        "软膏" to "支",
        "眼膏" to "支",
        "贴膏" to "贴",
        "片剂" to "片",
        "丸" to "丸",
        "散" to "袋",
        "片" to "片"
    )

    /** 商品名候选排除关键词：说明书小标题、企业信息、宣传语等 */
    private val BRAND_EXCLUDE_KEYWORDS = listOf(
        "适应", "用法", "用量", "注意", "企业", "公司", "有限", "制药", "医药",
        "集团", "植物", "提取", "肝脏", "保护", "外用", "处方", "评价",
        "规格", "包装", "贮藏", "有效期", "批准", "国药准字", "OTC", "otc"
    )

    /** 通用名候选排除关键词：带这些词的行是说明文字，不是药名 */
    private val GENERIC_EXCLUDE_KEYWORDS = listOf(
        "规格", "包装", "适应", "用法", "注意", "企业", "公司", "有限公司"
    )

    private val SPEC_LABEL_REGEX = Regex("规格[:：]?(.+)")
    private val CONCENTRATION_REGEX = Regex("\\d+(?:\\.\\d+)?%[（(][^）)]*[）)]")
    private val DOSE_REGEX = Regex(
        "\\d+(?:\\.\\d+)?\\s*(?:毫克|毫升|克|mg|ml|g|μg|ug)(?:\\s*/\\s*\\d+(?:\\.\\d+)?\\s*(?:毫克|毫升|克|mg|ml|g|μg|ug))*",
        RegexOption.IGNORE_CASE
    )
    private val PACKAGE_PER_BOX_REGEX = Regex("每盒(\\d+(?:\\.\\d+)?)(粒|片|支|袋|瓶|丸|板|贴|枚)")
    private val PACKAGE_REGEX = Regex("(\\d+(?:\\.\\d+)?)(粒|片|支|袋|瓶|丸|板|贴|枚)装?")

    fun extract(lines: List<OcrLine>): PrefillData {
        // 去空白便于匹配（中文 OCR 常在字间插入空格），空行丢弃
        val cleaned = lines
            .map { OcrLine(it.text.replace(Regex("\\s+"), ""), it.heightPx) }
            .filter { it.text.isNotEmpty() }
        if (cleaned.isEmpty()) return PrefillData()

        val (genericName, suffixDosageForm) = extractGenericName(cleaned)
        val specification = extractSpecification(cleaned)
        val (packageSize, packageDosageForm) = extractPackage(cleaned)
        val brandName = extractBrandName(cleaned, genericName)

        return PrefillData(
            genericName = genericName,
            brandName = brandName,
            specification = specification,
            // 识别到每盒数量时包装单位按「盒」预填，用户可在表单里改
            packageUnit = if (packageSize != null) "盒" else null,
            // 包装数量里的计数单位（如 36粒 的「粒」）优先于剂型后缀推导
            dosageForm = packageDosageForm ?: suffixDosageForm,
            packageSize = packageSize
        )
    }

    /**
     * 通用名：含剂型后缀、长度适中的行，取字高最大者。
     * 截取到后缀结尾为止，兼容「玻璃酸钠滴眼液10支装」这类同行混排。
     * @return 通用名与由后缀推导的计数单位
     */
    private fun extractGenericName(lines: List<OcrLine>): Pair<String?, String?> {
        var best: Triple<String, String, Int>? = null // 通用名、计数单位、字高
        for (line in lines) {
            if (GENERIC_EXCLUDE_KEYWORDS.any { line.text.contains(it) }) continue
            for ((suffix, unit) in DOSAGE_SUFFIXES) {
                val index = line.text.indexOf(suffix)
                if (index < 2) continue // 后缀前至少 2 个字，如「感冒片」
                val candidate = line.text.substring(0, index + suffix.length)
                    .trimStart { !it.isChineseChar() }
                if (candidate.length !in 3..30) continue
                if (best == null || line.heightPx > best.third) {
                    best = Triple(candidate, unit, line.heightPx)
                }
                break // 每行只按最长匹配的后缀判定一次
            }
        }
        return best?.first to best?.second
    }

    /** 规格：优先「规格：xxx」，其次浓度规格，最后独立剂量值 */
    private fun extractSpecification(lines: List<OcrLine>): String? {
        for (line in lines) {
            val match = SPEC_LABEL_REGEX.find(line.text) ?: continue
            val value = match.groupValues[1].trim('。', '；', ';', '，', ',')
            if (value.any { it.isDigit() }) return value
        }
        for (line in lines) {
            CONCENTRATION_REGEX.find(line.text)?.let { return it.value }
        }
        // 独立剂量值取字高最大者，避免误取贮藏温度、电话等小字数字
        return lines
            .mapNotNull { line -> DOSE_REGEX.find(line.text)?.let { it.value to line.heightPx } }
            .maxByOrNull { it.second }
            ?.first
    }

    /**
     * 包装数量：优先「每盒36粒」，其次「36粒」「10支装」。
     * @return 每盒数量与计数单位
     */
    private fun extractPackage(lines: List<OcrLine>): Pair<Double?, String?> {
        for (line in lines) {
            val match = PACKAGE_PER_BOX_REGEX.find(line.text) ?: continue
            val size = match.groupValues[1].toDoubleOrNull() ?: continue
            if (size > 0) return size to match.groupValues[2]
        }
        val best = lines
            .mapNotNull { line ->
                val match = PACKAGE_REGEX.find(line.text) ?: return@mapNotNull null
                val size = match.groupValues[1].toDoubleOrNull() ?: return@mapNotNull null
                if (size <= 0) return@mapNotNull null
                Triple(size, match.groupValues[2], line.heightPx)
            }
            .maxByOrNull { it.third }
        return best?.first to best?.second
    }

    /** 商品名：2–6 个汉字的短行，排除关键词与通用名行，取字高最大者 */
    private fun extractBrandName(lines: List<OcrLine>, genericName: String?): String? {
        return lines
            .map { line ->
                // 去掉注册商标等符号后再判定
                OcrLine(line.text.trim('®', '™', '©', '·', ' '), line.heightPx)
            }
            .filter { line ->
                line.text.length in 2..6 &&
                    line.text.all { it.isChineseChar() } &&
                    line.text != genericName &&
                    BRAND_EXCLUDE_KEYWORDS.none { line.text.contains(it) } &&
                    // 含剂型后缀的短行更像通用名残片，不是商品名
                    DOSAGE_SUFFIXES.none { line.text.endsWith(it.first) }
            }
            .maxByOrNull { it.heightPx }
            ?.text
    }

    private fun Char.isChineseChar(): Boolean = this in '一'..'鿿'
}
