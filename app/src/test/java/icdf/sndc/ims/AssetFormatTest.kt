package icdf.sndc.ims

import icdf.sndc.ims.ui.assets.AssetFormat
import icdf.sndc.ims.ui.assets.Field
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AssetFormatTest {

    /** 欄位名稱與順序必須和 ICDF 資產檔完全相同。 */
    @Test
    fun fieldsFollowTheOfficialColumns() {
        assertEquals(
            listOf(
                "駐團名稱", "類型", "狀態", "類別", "財產編號", "財產名稱", "計畫別", "單位", "經費來源", "單價",
                "規格", "幣別", "匯率", "購買日期", "放置地點", "保管人", "車牌號碼", "使用年限", "數量", "入帳日期",
                "支帳年度", "購案次號", "報廢日期", "減損原因", "繳出地點", "處裡方式", "外交替代役財產", "地域司專案計畫", "備註",
            ),
            Field.ALL.map { it.label },
        )
    }

    @Test
    fun optionalFieldsAreExactlyThoseInTheSpec() {
        assertEquals(
            setOf("車牌號碼", "使用年限", "支帳年度", "購案次號", "報廢日期", "減損原因", "繳出地點", "處裡方式", "備註"),
            Field.ALL.filterNot { it.required }.map { it.label }.toSet(),
        )
    }

    @Test
    fun datesUseIsoFormat() {
        assertNull(AssetFormat.dateError("2024-01-15"))
        assertNull(AssetFormat.dateError("1998-12-31"))
        assertNotNull(AssetFormat.dateError("2024/01/15"))
        assertNotNull(AssetFormat.dateError("2024-02-30"))
        assertNotNull(AssetFormat.dateError("1899-12-31"))
        assertNotNull(AssetFormat.dateError(""))
    }

    @Test
    fun usefulLifeAllowsOneDecimal() {
        assertNull(AssetFormat.usefulLifeError("5"))
        assertNull(AssetFormat.usefulLifeError("2.5"))
        assertNotNull(AssetFormat.usefulLifeError("2.55"))
        assertNotNull(AssetFormat.usefulLifeError("0"))
        assertNotNull(AssetFormat.usefulLifeError("abc"))
        assertNull(AssetFormat.usefulLifeError(""))
    }

    @Test
    fun moneyAllowsTwoDecimals() {
        assertNull(AssetFormat.moneyError("1,990.00"))
        assertEquals(1990.0, AssetFormat.parseNumber("1,990.00")!!, 0.0)
        assertNotNull(AssetFormat.moneyError("-1"))
        assertNotNull(AssetFormat.moneyError("1.234"))
        assertNotNull(AssetFormat.moneyError("abc"))
    }

    @Test
    fun exchangeRateMustBePositive() {
        assertNull(AssetFormat.rateError("31.255"))
        assertNotNull(AssetFormat.rateError("0"))
        assertNotNull(AssetFormat.rateError("1.1234567"))
    }

    @Test
    fun calendarMillisRoundTrip() {
        val d = java.time.LocalDate.of(2024, 1, 15)
        assertEquals(d, AssetFormat.fromEpochMillis(AssetFormat.toEpochMillis(d)))
        assertEquals("2024-01-15", AssetFormat.formatDate(d))
    }

    @Test
    fun formatsNumbersWithoutTrailingZeros() {
        assertEquals("5", AssetFormat.number(5.0))
        assertEquals("2.5", AssetFormat.number(2.5))
        assertEquals("", AssetFormat.number(null))
    }
}
