package icdf.sndc.ims.ui.assets

import icdf.sndc.ims.data.remote.AssetDto
import icdf.sndc.ims.ui.common.tr

/** 欄位的輸入方式。 */
enum class FieldKind { TEXT, LONG_TEXT, MONEY, RATE, LIFE, QUANTITY, DATE, CHOICE, YES_NO, LOCATION, CUSTODIAN }

/**
 * ICDF 資產檔的一欄。key 與後端 API 欄位名稱一致，方便顯示伺服器回傳的欄位錯誤。
 *
 * @param required 手動新增時必填。
 * @param choices CHOICE：只能選這些；TEXT：常用內容，點選即可帶入，也能自行輸入。
 */
class FieldSpec(
    val key: String,
    private val zh: String,
    private val en: String,
    val kind: FieldKind = FieldKind.TEXT,
    val required: Boolean = true,
    val max: Int = 100,
    val choices: List<String> = emptyList(),
    val default: String = "",
) {
    val label: String get() = tr(zh, en)
}

object Field {
    const val CODE = "assetCode"
    const val NAME = "itemName"
    const val LOCATION = "locationId"
    const val CUSTODIAN = "managerId"
    const val UNIT_PRICE = "unitPrice"
    const val QUANTITY = "quantity"
    const val YES = "true"
    const val NO = "false"

    /** 依 ICDF 檔案的欄位順序；表單與詳情頁共用。 */
    val ALL: List<FieldSpec> = listOf(
        FieldSpec("techMission", "駐團名稱", "Mission", default = "駐索馬利蘭技術團"),
        FieldSpec("acquisitionType", "類型", "Type", FieldKind.CHOICE, choices = listOf("當地採購", "國內採購")),
        FieldSpec("condition", "狀態", "Condition", choices = listOf("正常"), default = "正常"),
        FieldSpec("category", "類別", "Category"),
        FieldSpec(CODE, "財產編號", "Asset code", max = 64),
        FieldSpec(NAME, "財產名稱", "Name", max = 200),
        FieldSpec("projectName", "計畫別", "Project", max = 200),
        FieldSpec("unit", "單位", "Unit", max = 20),
        FieldSpec("fundingSource", "經費來源", "Funding source", choices = listOf("外交部委辦"), default = "外交部委辦"),
        FieldSpec(UNIT_PRICE, "單價", "Unit price", FieldKind.MONEY),
        FieldSpec("specification", "規格", "Specification", FieldKind.LONG_TEXT, max = 2000),
        FieldSpec("currency", "幣別", "Currency", FieldKind.CHOICE, choices = listOf("USD", "NTD")),
        FieldSpec("exchangeRate", "匯率", "Exchange rate", FieldKind.RATE),
        FieldSpec("purchaseDate", "購買日期", "Purchase date", FieldKind.DATE),
        FieldSpec(LOCATION, "放置地點", "Location", FieldKind.LOCATION),
        FieldSpec(CUSTODIAN, "保管人", "Custodian", FieldKind.CUSTODIAN),
        FieldSpec("plateNumber", "車牌號碼", "Plate number", required = false, max = 50),
        FieldSpec("usefulLifeYears", "使用年限", "Useful life (years)", FieldKind.LIFE, required = false),
        FieldSpec(QUANTITY, "數量", "Quantity", FieldKind.QUANTITY, default = "1"),
        FieldSpec("postingDate", "入帳日期", "Posting date", FieldKind.DATE),
        FieldSpec("expenseYear", "支帳年度", "Expense year", required = false, max = 20),
        FieldSpec("procurementNo", "購案次號", "Procurement no.", required = false),
        FieldSpec("scrapDate", "報廢日期", "Scrap date", FieldKind.DATE, required = false),
        FieldSpec("impairmentReason", "減損原因", "Impairment reason", FieldKind.LONG_TEXT, required = false, max = 500),
        FieldSpec("handoverPlace", "繳出地點", "Handover place", required = false, max = 200),
        FieldSpec("disposalMethod", "處裡方式", "Disposal method", required = false, max = 200),
        FieldSpec("substituteService", "外交替代役財產", "Substitute service asset", FieldKind.YES_NO),
        FieldSpec("regionalProject", "地域司專案計畫", "Regional project", FieldKind.YES_NO),
        FieldSpec("description", "備註", "Remarks", FieldKind.LONG_TEXT, required = false, max = 2000),
    )

    /** 資產目前的值，以表單文字表示；空字串代表沒有填。放置地點與保管人回傳名稱。 */
    fun valueOf(a: AssetDto, key: String): String = when (key) {
        "techMission" -> a.techMission
        "acquisitionType" -> a.acquisitionType
        "condition" -> a.condition
        "category" -> a.category
        CODE -> a.assetCode
        NAME -> a.itemName
        "projectName" -> a.projectName
        "unit" -> a.unit
        "fundingSource" -> a.fundingSource
        UNIT_PRICE -> AssetFormat.number(a.unitPrice)
        "specification" -> a.specification
        "currency" -> a.currency
        "exchangeRate" -> AssetFormat.number(a.exchangeRate)
        "purchaseDate" -> a.purchaseDate
        LOCATION -> a.location?.name
        CUSTODIAN -> a.manager?.name
        "plateNumber" -> a.plateNumber
        "usefulLifeYears" -> AssetFormat.number(a.usefulLifeYears)
        QUANTITY -> a.quantity.toString()
        "postingDate" -> a.postingDate
        "expenseYear" -> a.expenseYear
        "procurementNo" -> a.procurementNo
        "scrapDate" -> a.scrapDate
        "impairmentReason" -> a.impairmentReason
        "handoverPlace" -> a.handoverPlace
        "disposalMethod" -> a.disposalMethod
        "substituteService" -> a.substituteService?.toString()
        "regionalProject" -> a.regionalProject?.toString()
        "description" -> a.description
        else -> null
    }.orEmpty()

    fun yesNo(value: String): String = when (value) {
        YES -> tr("是", "Yes")
        NO -> tr("否", "No")
        else -> ""
    }

    /** 內容格式檢查（空白由必填檢查處理）；null 代表正確。 */
    fun formatError(spec: FieldSpec, value: String): String? = when {
        value.isBlank() -> null
        spec.kind == FieldKind.MONEY -> AssetFormat.moneyError(value)
        spec.kind == FieldKind.RATE -> AssetFormat.rateError(value)
        spec.kind == FieldKind.LIFE -> AssetFormat.usefulLifeError(value)
        spec.kind == FieldKind.QUANTITY -> AssetFormat.quantityError(value)
        spec.kind == FieldKind.DATE -> AssetFormat.dateError(value)
        value.trim().length > spec.max -> tr("最多 ${spec.max} 個字", "At most ${spec.max} characters")
        else -> null
    }
}
