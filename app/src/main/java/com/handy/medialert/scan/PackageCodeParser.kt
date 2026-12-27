package com.handy.medialert.scan

/**
 * 把扫码原始文本规范化为本地映射用的 codeKey。
 *
 * 隐私原则：完整 20 位药品追溯码唯一对应具体一盒药，绝不落库；
 * 只截取前 7 位药品标识码（对应药品品种与包装规格，同类包装共享），
 * 其余序列号直接丢弃。
 *
 * 只接受两类可信包装码：药品追溯码（TRACE）与商品条码（GTIN，
 * 含 UPC-A 补 0 转 GTIN-13）。其余文本（厂家二维码 URL、校验位
 * 错误的数字串等）一律返回 null，避免把任意二维码内容当包装码
 * 绑定到药品模板上造成串绑。
 */
object PackageCodeParser {

    /** 从任意文本（如二维码 URL）中提取 20 位、以 8 开头的数字串 */
    private val TRACE_CODE_IN_TEXT_REGEX = Regex("(?<![0-9])8[0-9]{19}(?![0-9])")

    /**
     * @return 规范化 codeKey（TRACE:/GTIN: 前缀），不可用时返回 null
     */
    fun parse(rawText: String?): String? {
        val text = rawText?.trim().orEmpty()
        if (text.isEmpty()) return null

        // 1. 完整追溯码：20 位纯 ASCII 数字、以 8 开头，只保留前 7 位药品标识码
        if (text.length == 20 && text[0] == '8' && text.all { it.isAsciiDigit() }) {
            return "TRACE:" + text.substring(0, 7)
        }

        // 2. 二维码等文本中内嵌的追溯码（如查询 URL 里带 code 参数）
        TRACE_CODE_IN_TEXT_REGEX.find(text)?.let { match ->
            return "TRACE:" + match.value.substring(0, 7)
        }

        // 3. 商品条码 EAN-13：13 位纯 ASCII 数字且校验位正确才采信，
        //    校验不过的数字串多半是误读或非商品码，直接拒绝
        if (text.length == 13 && text.all { it.isAsciiDigit() } && isValidEan13(text)) {
            return "GTIN:$text"
        }

        // 4. UPC-A：12 位纯 ASCII 数字且校验位正确，补前导 0 转 GTIN-13，
        //    与同一商品的 EAN-13 形式命中同一条映射
        if (text.length == 12 && text.all { it.isAsciiDigit() } && isValidUpcA(text)) {
            return "GTIN:0$text"
        }

        return null
    }

    /** 只认 ASCII 数字：Char.isDigit() 会放行全角数字等 Unicode 数字，校验位计算会错位 */
    private fun Char.isAsciiDigit(): Boolean = this in '0'..'9'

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

    /** UPC-A 校验：奇数位（从左起第 1 位）权重 3，偶数位权重 1，校验位使总和为 10 的倍数 */
    private fun isValidUpcA(code: String): Boolean {
        var sum = 0
        for (i in 0 until 11) {
            val digit = code[i] - '0'
            sum += if (i % 2 == 0) digit * 3 else digit
        }
        val checkDigit = (10 - sum % 10) % 10
        return checkDigit == code[11] - '0'
    }
}
