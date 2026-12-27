package com.handy.medialert.scan

/**
 * 把扫码原始文本规范化为本地映射用的 codeKey。
 *
 * 隐私原则：完整 20 位药品追溯码唯一对应具体一盒药，绝不落库；
 * 只截取前 7 位药品标识码（对应药品品种与包装规格，同类包装共享），
 * 其余序列号直接丢弃。
 */
object PackageCodeParser {

    /** 追溯码：20 位纯数字、以 8 开头 */
    private val TRACE_CODE_REGEX = Regex("^8\\d{19}$")

    /** 从任意文本（如二维码 URL）中提取 20 位、以 8 开头的数字串 */
    private val TRACE_CODE_IN_TEXT_REGEX = Regex("(?<!\\d)8\\d{19}(?!\\d)")

    /** RAW 兜底 codeKey 的最大长度，避免把整段 URL/文本塞进主键 */
    private const val MAX_RAW_LENGTH = 64

    /**
     * @return 规范化 codeKey（TRACE:/GTIN:/RAW: 前缀），不可用时返回 null
     */
    fun parse(rawText: String?): String? {
        val text = rawText?.trim().orEmpty()
        if (text.isEmpty()) return null

        // 1. 完整追溯码：只保留前 7 位药品标识码
        if (TRACE_CODE_REGEX.matches(text)) {
            return "TRACE:" + text.substring(0, 7)
        }

        // 2. 二维码等文本中内嵌的追溯码（如查询 URL 里带 code 参数）
        TRACE_CODE_IN_TEXT_REGEX.find(text)?.let { match ->
            return "TRACE:" + match.value.substring(0, 7)
        }

        // 3. 商品条码 EAN-13：13 位纯数字且校验位正确才采信，
        //    校验不过的 13 位数字多半是误读，落到 RAW 兜底
        if (text.length == 13 && text.all { it.isDigit() } && isValidEan13(text)) {
            return "GTIN:$text"
        }

        // 4. 其他非空文本兜底：仍可做本地映射，只是语义不明确
        return "RAW:" + text.take(MAX_RAW_LENGTH)
    }

    /** EAN-13 校验：奇数位（从左起第 1 位）权重 1，偶数位权重 3，校验位使总和为 10 的倍数 */
    private fun isValidEan13(code: String): Boolean {
        var sum = 0
        for (i in 0 until 12) {
            val digit = code[i] - '0'
            sum += if (i % 2 == 0) digit else digit * 3
        }
        val checkDigit = (10 - sum % 10) % 10
        return checkDigit == code[12] - '0'
    }
}
