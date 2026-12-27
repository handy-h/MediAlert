package com.handy.medialert.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 用两盒真实药盒的 OCR 行文本验证字段提取（2026-12-27 实测样本）。
 * 字高为相对值：通用名最大、商品名次之、说明小字最小。
 */
class OcrFieldExtractorTest {

    @Test
    fun `易善复正面加侧面提取正确`() {
        val lines = listOf(
            // 正面
            OcrLine("多烯磷脂酰胆碱胶囊", 120),
            OcrLine("易善复", 80),
            OcrLine("36粒", 40),
            OcrLine("植物提取肝脏保护", 50),
            OcrLine("OTC", 30),
            // 侧面
            OcrLine("规格：228毫克", 36),
            OcrLine("包装：铝塑包装，每盒36粒", 36)
        )
        val result = OcrFieldExtractor.extract(lines)
        assertEquals("多烯磷脂酰胆碱胶囊", result.genericName)
        assertEquals("易善复", result.brandName)
        assertEquals("228毫克", result.specification)
        assertEquals("盒", result.packageUnit)
        // 胶囊的计数单位是「粒」，与包装数量「36粒」一致
        assertEquals("粒", result.dosageForm)
        assertEquals(36.0, result.packageSize!!, 0.0)
    }

    @Test
    fun `联邦亮晶晶玻璃酸钠滴眼液正面提取正确`() {
        val lines = listOf(
            OcrLine("玻璃酸钠滴眼液", 110),
            OcrLine("联邦亮晶晶", 60),
            OcrLine("10支装", 70),
            OcrLine("0.1%（0.4毫升:0.4毫克）", 55),
            OcrLine("珠海联邦制药股份有限公司中山分公司", 28),
            OcrLine("用于干眼症，缓解干眼症状", 34),
            OcrLine("适应症", 34)
        )
        val result = OcrFieldExtractor.extract(lines)
        assertEquals("玻璃酸钠滴眼液", result.genericName)
        assertEquals("联邦亮晶晶", result.brandName)
        assertEquals("0.1%（0.4毫升:0.4毫克）", result.specification)
        assertEquals("盒", result.packageUnit)
        assertEquals("支", result.dosageForm)
        assertEquals(10.0, result.packageSize!!, 0.0)
    }

    @Test
    fun `只有正面时规格可空不猜测`() {
        val lines = listOf(
            OcrLine("多烯磷脂酰胆碱胶囊", 120),
            OcrLine("易善复", 80),
            OcrLine("36粒", 40)
        )
        val result = OcrFieldExtractor.extract(lines)
        assertEquals("多烯磷脂酰胆碱胶囊", result.genericName)
        assertNull(result.specification)
        assertEquals(36.0, result.packageSize!!, 0.0)
    }

    @Test
    fun `再拍一面合并只补空字段`() {
        val front = OcrFieldExtractor.extract(
            listOf(
                OcrLine("多烯磷脂酰胆碱胶囊", 120),
                OcrLine("易善复", 80),
                OcrLine("36粒", 40)
            )
        )
        val side = OcrFieldExtractor.extract(
            listOf(
                OcrLine("规格：228毫克", 36),
                OcrLine("包装：铝塑包装，每盒36粒", 36)
            )
        )
        val merged = front.mergedWith(side)
        assertEquals("多烯磷脂酰胆碱胶囊", merged.genericName)
        assertEquals("易善复", merged.brandName)
        assertEquals("228毫克", merged.specification)
        assertEquals(36.0, merged.packageSize!!, 0.0)
    }

    @Test
    fun `无可用信息时全部为空`() {
        val result = OcrFieldExtractor.extract(
            listOf(
                OcrLine("请仔细阅读说明书并按说明使用", 30),
                OcrLine("注意事项", 30)
            )
        )
        assertTrue(result.isEmpty)
    }

    @Test
    fun `空输入返回空结果`() {
        assertTrue(OcrFieldExtractor.extract(emptyList()).isEmpty)
    }

    @Test
    fun `胶囊误读为胶襄时纠正通用名`() {
        // 真机场景：浅灰底白字通用名细笔画被误读，商品名与包装数量正常
        val result = OcrFieldExtractor.extract(
            listOf(
                OcrLine("多烯磷脂酰胆碱胶襄", 120),
                OcrLine("易善复", 80),
                OcrLine("36粒", 40)
            )
        )
        assertEquals("多烯磷脂酰胆碱胶囊", result.genericName)
        assertEquals("易善复", result.brandName)
        assertEquals("粒", result.dosageForm)
        assertEquals(36.0, result.packageSize!!, 0.0)
    }

    @Test
    fun `滴眼液误读为滴眼夜时纠正通用名`() {
        val result = OcrFieldExtractor.extract(
            listOf(
                OcrLine("玻璃酸钠滴眼夜", 110),
                OcrLine("联邦亮晶晶", 60),
                OcrLine("10支装", 70)
            )
        )
        assertEquals("玻璃酸钠滴眼液", result.genericName)
        assertEquals("支", result.dosageForm)
    }

    @Test
    fun `颗粒剂后缀不被颗粒截断`() {
        val result = OcrFieldExtractor.extract(
            listOf(
                OcrLine("小儿氨酚黄那敏颗粒剂", 100),
                OcrLine("10袋装", 50)
            )
        )
        assertEquals("小儿氨酚黄那敏颗粒剂", result.genericName)
        assertEquals("袋", result.dosageForm)
        assertEquals(10.0, result.packageSize!!, 0.0)
    }

    @Test
    fun `无剂型后缀时兜底取字高最大纯中文长行`() {
        val result = OcrFieldExtractor.extract(
            listOf(
                OcrLine("多烯磷脂酰胆碱", 120),
                OcrLine("易善复", 80),
                OcrLine("36粒", 40),
                OcrLine("植物提取肝脏保护", 50)
            )
        )
        assertEquals("多烯磷脂酰胆碱", result.genericName)
        assertEquals("易善复", result.brandName)
        assertEquals(36.0, result.packageSize!!, 0.0)
    }

    @Test
    fun `复合剂型分散片完整保留通用名`() {
        val result = OcrFieldExtractor.extract(
            listOf(
                OcrLine("阿莫西林分散片", 120),
                OcrLine("规格：0.25克×24片", 36),
                OcrLine("24片装", 50)
            )
        )
        assertEquals("阿莫西林分散片", result.genericName)
        assertEquals("片", result.dosageForm)
        // 规格标签值截断到剂量表达式，不拖入包装数量
        assertEquals("0.25克", result.specification)
        assertEquals(24.0, result.packageSize!!, 0.0)
    }

    @Test
    fun `软胶囊不被胶囊后缀截掉软字`() {
        val result = OcrFieldExtractor.extract(
            listOf(
                OcrLine("维生素E软胶囊", 120),
                OcrLine("60粒装", 50)
            )
        )
        assertEquals("维生素E软胶囊", result.genericName)
        assertEquals("粒", result.dosageForm)
    }

    @Test
    fun `单字后缀不在行尾且后不跟数量时不误取通用名`() {
        // 「片」在说明文字中间出现，不能截出假通用名
        val result = OcrFieldExtractor.extract(
            listOf(
                OcrLine("薄膜衣片除去包衣后显白色详见说明书", 60),
                OcrLine("36粒", 40)
            )
        )
        assertNull(result.genericName)
    }

    @Test
    fun `用法用量行数字不误取为每盒数量`() {
        val result = OcrFieldExtractor.extract(
            listOf(
                OcrLine("多烯磷脂酰胆碱胶囊", 120),
                OcrLine("一次2粒一日3次", 80),
                OcrLine("36粒", 40)
            )
        )
        assertEquals(36.0, result.packageSize!!, 0.0)
    }

    @Test
    fun `只有用法行时包装数量为空`() {
        val result = OcrFieldExtractor.extract(
            listOf(
                OcrLine("多烯磷脂酰胆碱胶囊", 120),
                OcrLine("每日2片", 80)
            )
        )
        assertNull(result.packageSize)
    }

    @Test
    fun `净含量行不误取为规格`() {
        val result = OcrFieldExtractor.extract(
            listOf(
                OcrLine("维生素C咀嚼片", 120),
                OcrLine("净含量：100克", 60),
                OcrLine("60片装", 50)
            )
        )
        assertEquals("维生素C咀嚼片", result.genericName)
        assertNull(result.specification)
        assertEquals(60.0, result.packageSize!!, 0.0)
    }

    @Test
    fun `宣传语不被兜底选为通用名`() {
        val result = OcrFieldExtractor.extract(
            listOf(
                OcrLine("植物提取肝脏保护", 120),
                OcrLine("易善复", 80),
                OcrLine("36粒", 40)
            )
        )
        assertNull(result.genericName)
        assertEquals("易善复", result.brandName)
        assertEquals(36.0, result.packageSize!!, 0.0)
    }
}
