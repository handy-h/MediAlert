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

    /**
     * 剂型后缀规则：[recognized] 为 OCR 识别到的后缀（含常见误读变体），
     * [correct] 为纠正后的正确剂型名，[unit] 为计数单位。
     * 按后缀长度降序匹配，避免「滴眼液」被「液」类短后缀截断，
     * 也避免「颗粒剂」先被「颗粒」截断。
     * 误读变体来自真机反馈：低对比白字（如浅灰底白字通用名）细笔画易被误读。
     */
    private data class DosageSuffix(
        val recognized: String,
        val correct: String,
        val unit: String
    )

    private val DOSAGE_SUFFIXES: List<DosageSuffix> = listOf(
        // 复合剂型必须排在单字后缀（片/胶囊）之前，否则「阿莫西林分散片」
        // 会被单字「片」先截成「阿莫西林分散片」看似没错、但「软胶囊」
        // 会被「胶囊」截掉「软」字，通用名不完整
        DosageSuffix("分散片", "分散片", "片"),
        DosageSuffix("缓释片", "缓释片", "片"),
        DosageSuffix("肠溶片", "肠溶片", "片"),
        DosageSuffix("咀嚼片", "咀嚼片", "片"),
        DosageSuffix("泡腾片", "泡腾片", "片"),
        DosageSuffix("软胶囊", "软胶囊", "粒"),
        DosageSuffix("滴眼液", "滴眼液", "支"),
        DosageSuffix("滴眼夜", "滴眼液", "支"),
        DosageSuffix("口服液", "口服液", "支"),
        DosageSuffix("口服夜", "口服液", "支"),
        DosageSuffix("注射液", "注射液", "支"),
        DosageSuffix("喷雾剂", "喷雾剂", "瓶"),
        DosageSuffix("颗粒剂", "颗粒剂", "袋"),
        DosageSuffix("胶囊", "胶囊", "粒"),
        DosageSuffix("胶襄", "胶囊", "粒"),
        DosageSuffix("胶褒", "胶囊", "粒"),
        DosageSuffix("颗粒", "颗粒", "袋"),
        DosageSuffix("软膏", "软膏", "支"),
        DosageSuffix("眼膏", "眼膏", "支"),
        DosageSuffix("贴膏", "贴膏", "贴"),
        DosageSuffix("片剂", "片剂", "片"),
        DosageSuffix("丸", "丸", "丸"),
        DosageSuffix("散", "散", "袋"),
        DosageSuffix("片", "片", "片")
    )

    /** 商品名候选排除关键词：说明书小标题、企业信息、宣传语等 */
    private val BRAND_EXCLUDE_KEYWORDS = listOf(
        "适应", "用法", "用量", "注意", "企业", "公司", "有限", "制药", "医药",
        "集团", "植物", "提取", "肝脏", "保护", "外用", "处方", "评价",
        "规格", "包装", "贮藏", "有效期", "批准", "国药准字", "OTC", "otc",
        // 说明书套话与适应症表述，防通用名兜底误选
        "说明", "阅读", "用于", "缓解", "症状", "治疗"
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

    /** 行首紧跟包装数量（单字剂型后缀后允许的尾巴），如「24片」「200丸装」 */
    private val PACKAGE_QUANTITY_AT_START_REGEX =
        Regex("^\\d+(?:\\.\\d+)?(粒|片|支|袋|瓶|丸|板|贴|枚)装?")

    /** 用法用量行关键词：这类行里的数字是单次/每日用量，不是每盒数量 */
    private val DOSAGE_INSTRUCTION_KEYWORDS = listOf("一次", "一日", "每日", "每次")

    /** 每盒数量上限：超过视为误读（批号、电话等数字串），不采信 */
    private const val MAX_PACKAGE_SIZE = 10000.0

    fun extract(lines: List<OcrLine>): PrefillData {
        // 去空白便于匹配（中文 OCR 常在字间插入空格），空行丢弃
        val cleaned = lines
            .map { OcrLine(it.text.replace(Regex("\\s+"), ""), it.heightPx) }
            .filter { it.text.isNotEmpty() }
        if (cleaned.isEmpty()) return PrefillData()

        val (suffixGenericName, suffixDosageForm) = extractGenericName(cleaned)
        // 后缀法没找到时兜底：取字高最大的纯中文长行（排除宣传语与商品名短行），
        // 候选仍须用户在表单里确认，宁可多给一个可改的候选也不要整项空白
        val genericName = suffixGenericName
            ?: extractGenericNameFallback(cleaned, extractBrandName(cleaned, null))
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
     * 后缀为误读变体时纠正为正确剂型名（如「…胶襄」→「…胶囊」）。
     * @return 通用名与由后缀推导的计数单位
     */
    private fun extractGenericName(lines: List<OcrLine>): Pair<String?, String?> {
        var best: Triple<String, String, Int>? = null // 通用名、计数单位、字高
        for (line in lines) {
            if (GENERIC_EXCLUDE_KEYWORDS.any { line.text.contains(it) }) continue
            for (suffix in DOSAGE_SUFFIXES) {
                val index = findSuffixIndex(line.text, suffix) ?: continue
                if (index < 2) continue // 后缀前至少 2 个字，如「感冒片」
                val candidate = line.text.substring(0, index)
                    .trimStart { !it.isChineseChar() } + suffix.correct
                if (candidate.length !in 3..30) continue
                if (best == null || line.heightPx > best.third) {
                    best = Triple(candidate, suffix.unit, line.heightPx)
                }
                break // 每行只按最长匹配的后缀判定一次
            }
        }
        return best?.first to best?.second
    }

    /**
     * 在行内找剂型后缀的位置。多字后缀任意位置可命中；
     * 单字后缀（丸/散/片）误命中率太高（如「一片叶子」「散步」类说明文字），
     * 要求位于行尾，或其后紧跟包装数量（如「感冒片24片」「六味地黄丸200丸装」）。
     * 逐个出现位置检查，返回第一个合格位置。
     */
    private fun findSuffixIndex(text: String, suffix: DosageSuffix): Int? {
        var fromIndex = 0
        while (true) {
            val index = text.indexOf(suffix.recognized, fromIndex)
            if (index < 0) return null
            if (suffix.recognized.length > 1) return index
            val rest = text.substring(index + suffix.recognized.length)
            if (rest.isEmpty() || PACKAGE_QUANTITY_AT_START_REGEX.containsMatchIn(rest)) {
                return index
            }
            fromIndex = index + 1
        }
    }

    /**
     * 通用名兜底：后缀法未命中时（如低对比白字整行漏读剂型后缀），
     * 取字高最大、5–20 个汉字、纯中文、不含排除关键词的行。
     * 优先 7 字以上长行；5–6 字行与商品名长度重叠，须排除商品名候选行再取。
     * 长度上限挡住适应症长句，排除词挡住「植物提取肝脏保护」类宣传语。
     */
    private fun extractGenericNameFallback(
        lines: List<OcrLine>,
        brandCandidate: String?
    ): String? {
        val excludeKeywords = GENERIC_EXCLUDE_KEYWORDS + BRAND_EXCLUDE_KEYWORDS
        val candidates = lines.filter { line ->
            line.text.length in 5..20 &&
                line.text.all { it.isChineseChar() } &&
                excludeKeywords.none { line.text.contains(it) }
        }
        return candidates
            .filter { it.text.length >= 7 }
            .maxByOrNull { it.heightPx }?.text
            ?: candidates
                .filter { it.text != brandCandidate }
                .maxByOrNull { it.heightPx }?.text
    }

    /**
     * 规格：优先「规格：xxx」，其次浓度规格，最后独立剂量值。
     * 「净含量」行是整盒重量不是制剂规格，整行排除；
     * 规格标签后的值截断到第一个剂量/浓度表达式，
     * 避免把「228毫克×36粒」整串（含包装数量）当规格。
     */
    private fun extractSpecification(lines: List<OcrLine>): String? {
        val candidates = lines.filter { !it.text.contains("净含量") }
        for (line in candidates) {
            val match = SPEC_LABEL_REGEX.find(line.text) ?: continue
            val value = match.groupValues[1].trim('。', '；', ';', '，', ',')
            val expression = CONCENTRATION_REGEX.find(value)?.value
                ?: DOSE_REGEX.find(value)?.value
            if (expression != null) return expression
            if (value.any { it in '0'..'9' }) {
                // 无剂量表达式时只取第一个标点前的片段，避免拖入后续说明
                return value.substringBefore('，').substringBefore(',')
                    .substringBefore('；').substringBefore(';')
            }
        }
        for (line in candidates) {
            CONCENTRATION_REGEX.find(line.text)?.let { return it.value }
        }
        // 独立剂量值取字高最大者，避免误取贮藏温度、电话等小字数字
        return candidates
            .mapNotNull { line -> DOSE_REGEX.find(line.text)?.let { it.value to line.heightPx } }
            .maxByOrNull { it.second }
            ?.first
    }

    /**
     * 包装数量：优先「每盒36粒」，其次「36粒」「10支装」。
     * @return 每盒数量与计数单位
     */
    private fun extractPackage(lines: List<OcrLine>): Pair<Double?, String?> {
        // 用法用量行（一次2片、一日3次等）整行排除，数字是单次用量不是每盒数量
        val candidates = lines.filter { line ->
            DOSAGE_INSTRUCTION_KEYWORDS.none { line.text.contains(it) }
        }
        for (line in candidates) {
            val match = PACKAGE_PER_BOX_REGEX.find(line.text) ?: continue
            val size = match.groupValues[1].toDoubleOrNull() ?: continue
            if (size > 0 && size <= MAX_PACKAGE_SIZE) return size to match.groupValues[2]
        }
        val best = candidates
            .mapNotNull { line ->
                val match = PACKAGE_REGEX.find(line.text) ?: return@mapNotNull null
                val size = match.groupValues[1].toDoubleOrNull() ?: return@mapNotNull null
                if (size <= 0 || size > MAX_PACKAGE_SIZE) return@mapNotNull null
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
                    DOSAGE_SUFFIXES.none { line.text.endsWith(it.recognized) }
            }
            .maxByOrNull { it.heightPx }
            ?.text
    }

    private fun Char.isChineseChar(): Boolean = this in '一'..'鿿'
}
