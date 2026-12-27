package com.handy.medialert.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PackageCodeParserTest {

    @Test
    fun `追溯码只保留前7位药品标识码`() {
        // 20 位、以 8 开头；后 13 位为序列号，必须丢弃不落库
        val traceCode = "8134916" + "0".repeat(12) + "1"
        assertEquals(20, traceCode.length)
        assertEquals("TRACE:8134916", PackageCodeParser.parse(traceCode))
    }

    @Test
    fun `二维码URL中提取追溯码前7位`() {
        val url = "https://www.mashangfangxin.com/drugQueryResult?code=" +
            "8419992" + "0".repeat(12) + "2"
        assertEquals("TRACE:8419992", PackageCodeParser.parse(url))
    }

    @Test
    fun `商品条码EAN13校验通过存完整GTIN`() {
        // 两盒真实药盒的商品条码
        assertEquals("GTIN:6955206300031", PackageCodeParser.parse("6955206300031"))
        assertEquals("GTIN:6943297602400", PackageCodeParser.parse("6943297602400"))
    }

    @Test
    fun `UPC-A校验通过补0转GTIN13`() {
        assertEquals("GTIN:0036000291452", PackageCodeParser.parse("036000291452"))
    }

    @Test
    fun `UPC-A校验位错误返回null`() {
        assertNull(PackageCodeParser.parse("036000291453"))
    }

    @Test
    fun `EAN13校验位错误返回null`() {
        // 末位校验码改错，不应误认为商品条码，也不再做 RAW 兜底绑定
        assertNull(PackageCodeParser.parse("6955206300032"))
    }

    @Test
    fun `非8开头的20位数字返回null`() {
        val code = "9" + "1".repeat(19)
        assertNull(PackageCodeParser.parse(code))
    }

    @Test
    fun `未知文本返回null不做RAW兜底`() {
        assertNull(PackageCodeParser.parse("  HELLO-123  "))
        assertNull(PackageCodeParser.parse("A".repeat(100)))
        assertNull(PackageCodeParser.parse("https://example.com/product/123"))
    }

    @Test
    fun `全角数字不按条码处理`() {
        // Char.isDigit() 会放行全角数字，必须限定 ASCII
        assertNull(PackageCodeParser.parse("６９５５２０６３０００３１"))
    }

    @Test
    fun `空文本返回null`() {
        assertNull(PackageCodeParser.parse(null))
        assertNull(PackageCodeParser.parse(""))
        assertNull(PackageCodeParser.parse("   "))
    }
}
