package com.handy.medialert.csv

import com.handy.medialert.data.entity.FrequencyType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CsvDataParserTest {

    @Test
    fun `parseFrequencyText 中文 每X天`() {
        val result = CsvDataParser.parseFrequencyText("每1天1片")
        assertEquals(Triple(FrequencyType.EVERY_X_DAYS, 1, 1.0), result)
    }

    @Test
    fun `parseFrequencyText 中文 每隔X天`() {
        val result = CsvDataParser.parseFrequencyText("每隔2天0.5片")
        assertEquals(Triple(FrequencyType.EVERY_XTH_DAY, 2, 0.5), result)
    }

    @Test
    fun `parseFrequencyText 英文 every X days`() {
        val result = CsvDataParser.parseFrequencyText("Every 1 days 1片")
        assertEquals(Triple(FrequencyType.EVERY_X_DAYS, 1, 1.0), result)
    }

    @Test
    fun `parseFrequencyText 英文 every Xth day`() {
        val result = CsvDataParser.parseFrequencyText("Every 3th day 2粒")
        assertEquals(Triple(FrequencyType.EVERY_XTH_DAY, 3, 2.0), result)
    }

    @Test
    fun `parseFrequencyText 无法识别返回 null`() {
        assertNull(CsvDataParser.parseFrequencyText("乱码文本"))
        assertNull(CsvDataParser.parseFrequencyText(""))
    }

    @Test
    fun `parseStockDisplay 盒+片`() {
        // 2盒3片, 每盒14 -> 2*14 + 3 = 31
        assertEquals(31.0, CsvDataParser.parseStockDisplay("2盒3片", "盒", "片", 14.0)!!, 0.0001)
    }

    @Test
    fun `parseStockDisplay 仅零散`() {
        // 0.5片, 无整盒
        assertEquals(0.5, CsvDataParser.parseStockDisplay("0.5片", "盒", "片", 14.0)!!, 0.0001)
    }

    @Test
    fun `parseStockDisplay 仅整包装`() {
        // 5瓶, 每瓶10ml -> 50
        assertEquals(50.0, CsvDataParser.parseStockDisplay("5瓶", "瓶", "ml", 10.0)!!, 0.0001)
    }

    @Test
    fun `parseFrequencyText 零剂量拒绝`() {
        // 0 剂量曾是毒数据入口：耗尽日期计算除以 0 导致崩溃，必须拒绝
        assertNull(CsvDataParser.parseFrequencyText("每1天0片"))
        assertNull(CsvDataParser.parseFrequencyText("每隔1天0.0片"))
        assertNull(CsvDataParser.parseFrequencyText("Every 1 days 0tablet"))
    }

    @Test
    fun `parseFrequencyText 频率值越界拒绝`() {
        assertNull(CsvDataParser.parseFrequencyText("每0天1片"))
        assertNull(CsvDataParser.parseFrequencyText("每3651天1片"))
        assertNull(CsvDataParser.parseFrequencyText("每999999999999天1片"))
        // 上限本身合法
        assertEquals(
            Triple(FrequencyType.EVERY_X_DAYS, 3650, 1.0),
            CsvDataParser.parseFrequencyText("每3650天1片")
        )
    }

    @Test
    fun `parseFrequencyText 剂量超大或非有限拒绝`() {
        assertNull(CsvDataParser.parseFrequencyText("每1天1000001片"))
        // 400 位数字解析为 Infinity，必须拒绝
        assertNull(CsvDataParser.parseFrequencyText("每1天${"9".repeat(400)}片"))
        assertNull(CsvDataParser.parseFrequencyText("每1天1.2.3片"))
    }

    @Test
    fun `parseStockDisplay 纯数字库存`() {
        assertEquals(31.0, CsvDataParser.parseStockDisplay("31", "盒", "片", 14.0)!!, 0.0001)
        assertEquals(31.5, CsvDataParser.parseStockDisplay("31.5", "盒", "片", 14.0)!!, 0.0001)
        assertEquals(0.0, CsvDataParser.parseStockDisplay("0", "盒", "片", 14.0)!!, 0.0001)
    }

    @Test
    fun `parseStockDisplay 包装单位与剂型相同不放大`() {
        // packageUnit=支、dosageForm=支、每包10、零散5支：应为 5 而非 5*10=50
        assertEquals(5.0, CsvDataParser.parseStockDisplay("5支", "支", "支", 10.0)!!, 0.0001)
        assertEquals(0.5, CsvDataParser.parseStockDisplay("0.5支", "支", "支", 10.0)!!, 0.0001)
    }

    @Test
    fun `parseStockDisplay 无法解析返回 null 而非静默按零`() {
        assertNull(CsvDataParser.parseStockDisplay("abc", "盒", "片", 14.0))
        assertNull(CsvDataParser.parseStockDisplay("", "盒", "片", 14.0))
        assertNull(CsvDataParser.parseStockDisplay("2盒abc", "盒", "片", 14.0))
        assertNull(CsvDataParser.parseStockDisplay("盒3片", "盒", "片", 14.0))
        assertNull(CsvDataParser.parseStockDisplay("5粒", "盒", "片", 14.0))
    }

    @Test
    fun `parseStockDisplay 负数与非有限返回 null`() {
        assertNull(CsvDataParser.parseStockDisplay("-5", "盒", "片", 14.0))
        assertNull(CsvDataParser.parseStockDisplay("-5片", "盒", "片", 14.0))
        assertNull(CsvDataParser.parseStockDisplay("NaN", "盒", "片", 14.0))
        assertNull(CsvDataParser.parseStockDisplay("Infinity", "盒", "片", 14.0))
        assertNull(CsvDataParser.parseStockDisplay("5片", "盒", "片", Double.NaN))
        assertNull(CsvDataParser.parseStockDisplay("5片", "盒", "片", 0.0))
    }
}
