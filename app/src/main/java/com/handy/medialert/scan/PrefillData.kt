package com.handy.medialert.scan

/**
 * 添加药品表单的预填数据：来自本地包装码映射或 OCR 提取。
 * 所有字段可空，null 表示未识别/未记录，UI 只填充非空字段，
 * 最终以用户在表单中确认后的值为准。
 */
data class PrefillData(
    val genericName: String? = null,
    val brandName: String? = null,
    val specification: String? = null,
    val packageUnit: String? = null,
    val dosageForm: String? = null,
    val packageSize: Double? = null
) {
    /** 是否一个字段都没有（OCR 完全没提取到可用信息） */
    val isEmpty: Boolean
        get() = genericName == null && brandName == null && specification == null &&
            packageUnit == null && dosageForm == null && packageSize == null

    /**
     * 与另一份预填数据合并：已有字段优先，[other] 只补空字段。
     * 用于 OCR「再拍一面」时第二次提取补齐第一次缺失的字段。
     */
    fun mergedWith(other: PrefillData): PrefillData = PrefillData(
        genericName = genericName ?: other.genericName,
        brandName = brandName ?: other.brandName,
        specification = specification ?: other.specification,
        packageUnit = packageUnit ?: other.packageUnit,
        dosageForm = dosageForm ?: other.dosageForm,
        packageSize = packageSize ?: other.packageSize
    )
}
