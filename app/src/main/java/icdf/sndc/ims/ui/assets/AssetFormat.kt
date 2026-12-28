package icdf.sndc.ims.ui.assets

import icdf.sndc.ims.data.remote.ReviewStatus
import icdf.sndc.ims.ui.common.tr
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle

/** 日期與數字的顯示／輸入轉換。日期一律為 yyyy-mm-dd，與 ICDF 檔案及 API 相同。 */
object AssetFormat {
    private val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT)

    /** 早期資產可能在 2000 年以前購置。 */
    val YEARS = 1900..2999

    /** 解析 yyyy-mm-dd；不合法回傳 null。 */
    fun parseDate(text: String): LocalDate? =
        try {
            LocalDate.parse(text.trim(), DATE)
        } catch (e: DateTimeParseException) {
            null
        }

    fun formatDate(date: LocalDate): String = date.format(DATE)

    fun dateError(text: String): String? {
        val date = parseDate(text) ?: return tr("格式須為 yyyy-mm-dd，例如 2024-01-15", "Use the format yyyy-mm-dd, e.g. 2024-01-15")
        return if (date.year in YEARS) null else tr("年份須為 ${YEARS.first} 至 ${YEARS.last}", "Year must be between ${YEARS.first} and ${YEARS.last}")
    }

    /** 日曆元件使用的 UTC 毫秒值 ↔ LocalDate。 */
    fun toEpochMillis(date: LocalDate): Long = date.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()

    fun fromEpochMillis(millis: Long): LocalDate =
        java.time.Instant.ofEpochMilli(millis).atZone(java.time.ZoneOffset.UTC).toLocalDate()

    /** 使用年限為選填：空白代表不計算到期日。 */
    fun usefulLifeError(text: String): String? {
        if (text.isBlank()) return null
        val v = text.trim().toBigDecimalOrNull() ?: return tr("請輸入數字，例如 5 或 2.5", "Enter a number, e.g. 5 or 2.5")
        return when {
            v <= BigDecimal.ZERO -> tr("使用年限必須大於 0", "Useful life must be greater than 0")
            v > BigDecimal("999.9") -> tr("使用年限過大", "Useful life is too large")
            v.stripTrailingZeros().scale() > 1 -> tr("最多一位小數", "At most one decimal place")
            else -> null
        }
    }

    /** 0 以上、最多兩位小數，可含千分位逗號。 */
    fun moneyError(text: String): String? {
        if (text.isBlank()) return null
        val v = decimal(text) ?: return tr("請輸入數字，例如 650 或 1,990.00", "Enter a number, e.g. 650 or 1,990.00")
        return when {
            v < BigDecimal.ZERO -> tr("金額不可為負數", "Value cannot be negative")
            v.stripTrailingZeros().scale() > 2 -> tr("最多兩位小數", "At most two decimal places")
            v.precision() - v.scale() > 14 -> tr("金額過大", "Value is too large")
            else -> null
        }
    }

    fun rateError(text: String): String? {
        if (text.isBlank()) return null
        val v = decimal(text) ?: return tr("請輸入數字，例如 31.25", "Enter a number, e.g. 31.25")
        return when {
            v <= BigDecimal.ZERO -> tr("匯率必須大於 0", "The rate must be greater than 0")
            v.stripTrailingZeros().scale() > 6 -> tr("最多六位小數", "At most six decimal places")
            v.precision() - v.scale() > 8 -> tr("匯率過大", "The rate is too large")
            else -> null
        }
    }

    fun quantityError(text: String): String? {
        val v = text.trim().toIntOrNull() ?: return tr("請輸入整數", "Enter a whole number")
        return if (v > 0) null else tr("數量必須大於 0", "Quantity must be greater than 0")
    }

    private fun decimal(text: String): BigDecimal? = text.replace(",", "").trim().toBigDecimalOrNull()

    fun parseNumber(text: String): Double? = decimal(text)?.toDouble()

    /** 650.0 顯示為 650，2.5 顯示為 2.5。 */
    fun number(value: Double?): String =
        value?.let { BigDecimal.valueOf(it).stripTrailingZeros().toPlainString() } ?: ""

    fun reviewLabel(status: String): String = when (status) {
        ReviewStatus.NEW -> tr("新增", "New")
        ReviewStatus.IN_USE -> tr("使用中", "In use")
        ReviewStatus.MODIFIED -> tr("已修改", "Modified")
        ReviewStatus.DISPOSED -> tr("已報銷", "Written off")
        else -> status
    }
}
