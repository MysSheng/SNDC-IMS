# REST API 文件（Spring Boot 4.1，規格書 v2.0）

- Base path：`/api/v1`
- 正式環境 Base URL：`https://<電腦名稱>.<tailnet>.ts.net/api/v1`（經 Tailscale；後端本身只監聽 127.0.0.1:8080）
- 格式：JSON（UTF-8），欄位命名採 camelCase
- 時間：`Instant` 以 ISO-8601 UTC 表示，例如 `2026-11-11T08:00:00Z`；日期使用 `YYYY-MM-DD`
- 認證：除 `POST /auth/register`、`POST /auth/login`、`POST /auth/guest`、`GET /health`、API 文件外，所有 API 都需要 `Authorization: Bearer <token>`。
- 權限（規格書第 3.5 節）：`ADMIN` 可使用全部 API。`USER`（免登入檢視）只能使用 `GET`（`GET /managers` 除外）與 `POST /ai/asset-query`，而且回應中的 `unitPrice`、`manager` 一律為 `null`。
- Swagger UI 右上角的「Authorize」可以貼上登入取得的 `accessToken`，用來測試受保護的 API。
- 互動式文件：後端啟動後開啟 `/swagger-ui.html`

## 統一錯誤格式

```json
{
  "timestamp": "2026-11-11T10:00:00Z",
  "status": 400,
  "code": "VALIDATION_ERROR",
  "message": "Request validation failed",
  "details": [{ "field": "quantity", "message": "Quantity must be greater than zero" }]
}
```

| HTTP | code | 情況 |
|---|---|---|
| 401 | `UNAUTHORIZED` | 沒有 Token、Token 無效或已過期 |
| 401 | `INVALID_CREDENTIALS` | 使用者名稱或 PIN 錯誤（不區分是哪一個錯） |
| 403 | `FORBIDDEN` | 已登入但沒有權限（`USER` 呼叫只開放 `ADMIN` 的 API） |
| 403 | `INVALID_REGISTRATION_CODE` | 註冊時團部通行碼錯誤 |
| 409 | `USERNAME_TAKEN` | 使用者名稱已被使用 |
| 429 | `TOO_MANY_ATTEMPTS` | 同一使用者名稱連續登入失敗 5 次，暫停 15 分鐘 |
| 400 | `VALIDATION_ERROR` | 欄位驗證失敗、參照的管理人／位置不存在、分頁或排序參數不合法 |
| 400 | `MALFORMED_REQUEST` | JSON 格式錯誤、日期或 UUID 格式不合法 |
| 404 | `NOT_FOUND` | 資源不存在，或資產已被 Soft Delete |
| 405 | `METHOD_NOT_ALLOWED` | HTTP 方法錯誤 |
| 409 | `ASSET_CODE_DUPLICATE` | 資產編號已存在 |
| 409 | `DELETE_NOT_ALLOWED` | 只有「新增」的資產可以直接刪除，其他要走報銷 |
| 409 | `ASSET_DISPOSED` | 已報銷的資產不能修改 |
| 409 | `WRITE_OFF_NOT_ALLOWED` | 「新增」或「已報銷」的資產不能報銷 |
| 409 | `PENDING_LOCAL_CHANGES` | 匯入會覆蓋尚未審核的本地變更，需帶 `overwritePending=true` |
| 409 | `IMAGE_LIMIT_REACHED` | 每筆資產最多 10 張照片 |
| 404 | `IMPORT_NOT_FOUND` | 匯入預覽不存在、已過期（10 分鐘）、已使用或屬於其他使用者 |
| 409 | `LOCATION_NAME_DUPLICATE` | 位置名稱已存在 |
| 409 | `DATA_CONFLICT` | 其他資料庫唯一性衝突 |
| 404 | `ACTION_NOT_FOUND` | AI 待確認動作不存在、已過期（10 分鐘）、已執行，或屬於其他使用者 |
| 503 | `AI_NOT_CONFIGURED` | 伺服器沒有讀到 `GROQ_API_KEY` |
| 503 | `AI_KEY_REJECTED` | 有讀到金鑰，但 Groq 回傳 401（金鑰無效或已撤銷） |
| 503 | `AI_ACCESS_DENIED` | Groq 回傳 403，常見於伺服器電腦開著 VPN 或網路受限 |
| 503 | `AI_BUSY` | Groq 使用量達上限（HTTP 429） |
| 503 | `AI_UNAVAILABLE` | Groq 逾時或發生錯誤 |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | Content-Type 不是 JSON |
| 500 | `INTERNAL_ERROR` | 未預期的錯誤（不回傳 stack trace） |

## Auth

### `POST /auth/register` → `201` AuthResponse
```json
{ "username": "小明", "pin": "0037", "pinConfirm": "0037", "registrationCode": "團部通行碼" }
```
- `username`：最多 30 個字，經 NFKC 正規化並去除前後空白，區分大小寫，不可重複
- `pin`：剛好 4 位數字，**字串**格式（保留前導零）；後端以 BCrypt 雜湊儲存
- 檢查順序：欄位格式 → 團部通行碼 → PIN 確認 → 使用者名稱是否重複
- 註冊成功即登入，直接回傳 Token

### `POST /auth/login` → `200` AuthResponse
```json
{ "username": "小明", "pin": "0037" }
```

### AuthResponse
```json
{
  "accessToken": "eyJ...",
  "tokenType": "Bearer",
  "expiresAt": "2026-11-12T04:00:00Z",
  "user": { "id": "uuid", "username": "小明", "role": "ADMIN", "createdAt": "2026-11-11T16:00:00Z" }
}
```
Token 為 HS256 JWT，有效期限由 `JWT_EXPIRATION` 設定（預設 12 小時），沒有 Refresh Token；過期後需重新登入。

### `POST /auth/guest` → `200` AuthResponse
免登入檢視：不需要 body，回傳 `role = USER` 的 Token（`user.createdAt` 為 `null`）。

### `GET /auth/me` → `200` `{ "id", "username", "role", "createdAt" }`

## Health

### `GET /health`
`200 {"status":"UP","database":"UP"}`；資料庫無法連線時回傳 `503`，`status` 為 `DOWN`。

## Assets

### AssetRequest（新增與修改共用）

欄位對應 ICDF 資產檔的 29 欄，順序相同。「必填」指手動新增；修改時只要求不可把原本有值的必填欄位清空，因為匯入的資料可能本來就缺少部分欄位。

| 欄位 | ICDF 欄位 | 型別 | 必填 | 規則 |
|---|---|---|---|---|
| techMission | 駐團名稱 | string | ✔ | ≤ 100 |
| acquisitionType | 類型 | string | ✔ | ≤ 100；App 提供當地採購／國內採購 |
| condition | 狀態 | string | ✔ | ≤ 100，例如正常（不是審核狀態） |
| category | 類別 | string | ✔ | ≤ 100 |
| assetCode | 財產編號 | string | ✔ | ≤ 64，正規化後唯一 |
| itemName | 財產名稱 | string | ✔ | ≤ 200 |
| projectName | 計畫別 | string | ✔ | ≤ 200 |
| unit | 單位 | string | ✔ | ≤ 20 |
| fundingSource | 經費來源 | string | ✔ | ≤ 100 |
| unitPrice | 單價 | number | ✔ | ≥ 0，最多兩位小數 |
| specification | 規格 | string | ✔ | ≤ 2000 |
| currency | 幣別 | string | ✔ | ≤ 10；App 提供 USD／NTD |
| exchangeRate | 匯率 | number | ✔ | > 0，最多六位小數 |
| purchaseDate | 購買日期 | date | ✔ | `YYYY-MM-DD`，年份 1900–2999 |
| locationId | 放置地點 | UUID | ✔ | 必須存在 |
| managerId | 保管人 | UUID | ✔ | 必須存在 |
| plateNumber | 車牌號碼 | string | | ≤ 50 |
| usefulLifeYears | 使用年限 | number | | > 0，最多一位小數；未提供則不計算到期日 |
| quantity | 數量 | integer | ✔ | > 0，未提供時為 1 |
| postingDate | 入帳日期 | date | ✔ | 同購買日期 |
| expenseYear | 支帳年度 | string | | ≤ 20 |
| procurementNo | 購案次號 | string | | ≤ 100 |
| scrapDate | 報廢日期 | date | | 同購買日期 |
| impairmentReason | 減損原因 | string | | ≤ 500 |
| handoverPlace | 繳出地點 | string | | ≤ 200 |
| disposalMethod | 處裡方式 | string | | ≤ 200 |
| substituteService | 外交替代役財產 | boolean | ✔ | 檔案中為是／否 |
| regionalProject | 地域司專案計畫 | boolean | ✔ | 檔案中為是／否 |
| description | 備註 | string | | ≤ 2000 |

所有字串都會經過正規化：Unicode NFKC、去除前後空白，空字串視為 null。

### AssetResponse

包含上表所有欄位（`locationId`、`managerId` 改為 `location`、`manager` 物件），另有：

```json
{
  "id": "uuid",
  "location": { "id": "uuid", "name": "第一辦公室" },
  "manager": { "id": "uuid", "name": "李大豪" },
  "expectedExpiryDate": "2029-01-15",
  "expiryStatus": "VALID",
  "reviewStatus": "IN_USE",
  "split": false,
  "office": { "id": "uuid", "siteCode": "data-center", "floor": "1F", "roomCode": "R03", "name": "辦公室 R03" },
  "createdAt": "2026-12-28T08:00:00Z",
  "updatedAt": "2026-12-28T08:00:00Z"
}
```

`reviewStatus` 為審核狀態：`NEW` 新增、`IN_USE` 使用中、`MODIFIED` 已修改、`DISPOSED` 已報銷。只供軟體使用，不會匯出。

`split` 為 `true` 代表這是只報銷部分數量時拆出來的紀錄，`assetCode` 仍為原本的財產編號。

`office` 為存放位置（智慧導航平面圖上的房間），尚未存放時為 `null`；只能用 `PUT /assets/office` 修改，不影響審核狀態，也不會匯出。

`expectedExpiryDate` 的計算方式是購買日期加上使用年限（換算成月數）。

`expiryStatus` 以伺服器時區（`APP_TIMEZONE`）的今天判斷：

| 值 | 意思 |
|---|---|
| `EXPIRED` | 已過使用年限（到期日 ≤ 今天） |
| `EXPIRING_SOON` | 90 天內到期 |
| `VALID` | 使用年限內 |
| `null` | 沒有使用年限（不計算到期日） |

### `POST /assets` → `201` AssetResponse
審核狀態為 `NEW`。

### `GET /assets` → `200` 分頁結果

| Query | 說明 |
|---|---|
| keyword | 名稱、編號或規格部分符合（App 的搜尋框使用此參數） |
| reviewStatus | `NEW`／`IN_USE`／`MODIFIED`／`DISPOSED` |
| itemNames | 名稱完全符合其中任一個，可重複，例如 `?itemNames=辦公椅&itemNames=電腦椅`（AI 助理把「椅子／chair」對應到實際名稱時使用） |
| assetCode | 完全符合 |
| itemName | 部分符合 |
| techMission | 完全符合 |
| expiryStatus | `EXPIRED`／`EXPIRING_SOON`／`VALID` |
| expiresFrom, expiresTo | 預計到期日範圍（含頭尾），`YYYY-MM-DD` |
| purchasedFrom, purchasedTo | 購置日期範圍（含頭尾），`YYYY-MM-DD` |
| minQuantity | 數量 ≥ 此值 |
| managerId, locationId | UUID |
| officeId | 存放辦公室 UUID |
| noOffice | `true`：只列出尚未存放到任何辦公室的資產；與 `officeId` 同時使用時回 `400` |
| page | 從 0 開始，預設 0 |
| size | 1–100，預設 20 |
| sort | `欄位,asc\|desc`；可用欄位：`itemName`、`assetCode`、`quantity`、`purchaseDate`、`expectedExpiryDate`、`createdAt`、`updatedAt`。預設 `itemName,asc` |

```json
{ "items": [ AssetResponse ], "page": 0, "size": 20, "totalItems": 3, "totalPages": 1 }
```

結果一律排除 Soft Deleted 的資料。

### `GET /assets/{id}` → `200` AssetResponse；不存在或已刪除時回傳 `404`

### `PUT /assets/{id}` → `200` AssetResponse
整筆取代：未提供的選填欄位會被清為 `null`，`quantity` 未提供時為 1。`IN_USE` 改為 `MODIFIED`；`NEW` 維持 `NEW`；`DISPOSED` 回 `409 ASSET_DISPOSED`。

### `DELETE /assets/{id}` → `204`
只允許 `NEW` 的資產，其他回 `409 DELETE_NOT_ALLOWED`。

## 審核狀態

### `GET /assets/review/summary` → `200`
`{ "counts": { "NEW": 2, "IN_USE": 120, "MODIFIED": 3, "DISPOSED": 1 } }`

### `POST /assets/review/approve` → `200`
```json
{ "status": "MODIFIED", "ids": ["uuid"] }
```
ICDF 審核通過後，把 `status`（`NEW` 或 `MODIFIED`）的資產更新為 `IN_USE`。狀態已改變的資產會略過：`{ "processed": 3, "skipped": 0 }`。

### `POST /assets/write-off/withdraw` → `200`
`{ "ids": ["uuid"] }`：撤回報銷，恢復成報銷前的狀態；拆分出來的紀錄會併回原資產。

### `POST /assets/review/purge` → `200`
`{ "ids": ["uuid"] }`：**永久刪除** `DISPOSED` 的資產與照片，無法復原。其他狀態的資產會略過。

## 照片

每筆資產最多 10 張，不影響審核狀態。

### `GET /assets/{id}/images` → `200` `[ { "id", "contentType", "fileSize" } ]`
### `POST /assets/{id}/images`（`multipart/form-data`，part 名稱 `file`）→ `201`
### `GET /images/{id}` → `200` 圖片內容
### `DELETE /images/{id}` → `204`

## 存放辦公室

### `PUT /assets/office` → `200`
批次設定資產的存放辦公室，整批在同一個交易中處理。
```json
{
  "assetIds": ["uuid", "uuid"],
  "office": { "siteCode": "data-center", "floor": "1F", "roomCode": "R03", "roomName": "辦公室 R03" }
}
```
| 欄位 | 規則 |
|---|---|
| assetIds | 1–1000 個 UUID；重複的只處理一次 |
| office | `null` 代表清除存放辦公室 |
| office.siteCode | 目前只接受 `data-center`（App 的 `NavLocation.DATA_CENTER.id`） |
| office.floor | `^[0-9]{1,2}F$`，例如 `1F` |
| office.roomCode | `^[A-Za-z0-9_-]{1,50}$`（平面圖 SVG 的 `data-room`） |
| office.roomName | 選填，≤ 100；與目前名稱不同時更新辦公室名稱 |

辦公室（site + floor + roomCode）不存在時自動建立。欄位錯誤回 `400 VALIDATION_ERROR`，`details[0].field` 例如 `office.siteCode`。
```json
{ "updated": 2, "moved": 1, "unchanged": 0, "skipped": ["uuid"] }
```
- `updated`：辦公室實際有變更的筆數；每筆寫一列 `asset_office_logs`（from／to 辦公室、`changed_by` = 登入帳號、時間）。
- `moved`：`updated` 之中原本在另一間辦公室的筆數。
- `unchanged`：原本就在目標辦公室（清除時：本來就沒有）的筆數，不寫紀錄。
- `skipped`：不存在或已刪除的 ID。

### `GET /offices` → `200`
選填 `siteCode`。依地點、樓層、房間代碼排序：
```json
[ { "id": "uuid", "siteCode": "data-center", "floor": "1F", "roomCode": "R03", "name": "辦公室 R03", "assetCount": 12 } ]
```
`assetCount` 為目前存放的未刪除資產筆數。

### `GET /offices/lookup?siteCode=&floor=&roomCode=` → `200`
回傳同上的單一物件；該房間還沒有辦公室資料列（從未存放過資產）時回 `404`，參數格式錯誤時回 `400`。

## 匯入與匯出（規格書第 4.6 節）

### `POST /assets/import/preview`（`multipart/form-data`）→ `200` ImportPreview
part 名稱 `file`：`.xlsx`／`.xls`／`.csv`，上限 10 MB（超過回 `413 FILE_TOO_LARGE`）。只檢查，不寫入。
```json
{
  "token": "uuid 或 null（有錯誤時）",
  "fileName": "ICDF.xlsx",
  "totalRows": 120, "createCount": 10, "updateCount": 110, "removeCount": 2, "removeWithPhotos": 1,
  "pendingCount": 1,
  "pendingChanges": [ { "assetCode": "A-1", "itemName": "冷氣", "reviewStatus": "MODIFIED" } ],
  "newLocations": ["第二辦公室"], "newCustodians": ["王小明"],
  "errorCount": 0,
  "errors": [ { "sheet": "工作表1", "row": 12, "assetCode": "A-1", "message": "…" } ]
}
```
- `removeCount`：檔案中沒有、匯入後會移除的筆數；`removeWithPhotos` 為其中有照片的筆數。
- `pendingCount`：尚未更新為「使用中」、會被覆蓋的本地變更。

### `POST /assets/import/{token}/confirm?overwritePending=` → `200`
`{ "created": 10, "updated": 110, "removed": 2 }`。以檔案內容完全覆蓋，在同一個交易中寫入，所有資產變為 `IN_USE`。財產編號相同的資產保留照片與存放位置。`pendingCount > 0` 時需帶 `overwritePending=true`，否則回 `409 PENDING_LOCAL_CHANGES`。

### `DELETE /assets/import/{token}` → `204`
放棄尚未確認的匯入。

### `POST /assets/export` → `200`（`.xlsx` 或 `.csv`）
```json
{ "ids": ["uuid"], "reviewStatuses": ["NEW", "MODIFIED"], "format": "XLSX" }
```
三個欄位皆選填：`ids` 有值時只匯出那些資產；都沒有時匯出全部。檔案只有 ICDF 的 29 欄，日期為 `yyyy-mm-dd`。沒有符合的資產時回 `404`。

### `POST /assets/export/photos` → `200`（`.zip`）
Body 同上。ZIP 內為同一份 `.xlsx`，加上以 `財產編號_1.jpg` 命名的照片。

### `POST /assets/export/write-off` → `200`（`.xlsx`）
```json
{
  "title": "索馬利蘭政府資料中心與資訊安全能提升計畫 報銷清單",
  "items": [ { "id": "uuid", "quantity": 3, "reason": "超過使用年限且損壞" } ]
}
```
把資產改為 `DISPOSED`，並回傳報銷清單（編號、物品名稱、規格、地點、報廢原因）。清單一個物品一列、不顯示數量：報銷 3 個就有 3 列；一次最多 5000 個物品，超過回 `400 VALIDATION_ERROR`。`quantity` 小於資產數量時拆成兩筆，剩下的數量維持原狀；未提供代表全部。只接受 `IN_USE` 與 `MODIFIED`，任一筆不符合時整批不執行。

## Locations

### `GET /locations` → `200` `[ { "id", "name", "description", "createdAt" } ]`（依名稱排序）

### `POST /locations` → `201`
```json
{ "name": "第一辦公室", "description": "選填，≤ 500" }
```

## Managers

### `GET /managers`（保管人清單，只開放 `ADMIN`） → `200` `[ { "id", "displayName", "userId", "createdAt" } ]`（依名稱排序）

### `POST /managers` → `201`
```json
{ "displayName": "李大豪", "userId": "選填，對應 App 使用者" }
```

### `GET /assets/duplicates` → `200`
名稱相同即視為同一品項，合計數量大於 1 才列入（規格書第 5 節）：
```json
[ { "itemName": "冷氣", "totalQuantity": 5, "recordCount": 2 } ]
```

## AI 助理（Groq）

模型只把自然語言轉成結構化條件；查詢、驗證、執行都在後端進行。修改與刪除一律需要使用者確認，而且只開放 `ADMIN`；刪除只限 `NEW` 的資產。

### `POST /ai/asset-query` → `200` AgentResponse
```json
{ "message": "我想找由李大維技師管理且快要過期的資產",
  "history": [ { "role": "user", "content": "…" }, { "role": "assistant", "content": "…" } ] }
```
- `message` ≤ 500 字；`history` 最多 6 則（App 送回先前回應的 `historyText`），用來理解「把它們刪掉」這類說法。

AgentResponse：

| 欄位 | 說明 |
|---|---|
| intent | `SEARCH`／`COUNT`／`DUPLICATES`／`DELETE`／`UPDATE`／`CLARIFY`／`UNSUPPORTED` |
| reply | 給使用者看的回覆（由後端依資料庫結果組成） |
| historyText | 下一輪送回 `history` 的內容（含條件摘要） |
| filters | 已解析的條件：`keyword`、`assetCode`、`itemName`、`techMission`、`location {id,name}`、`custodian {id,name}`、`expiryStatus`、`purchasedFrom/To`、`expiresFrom/To`、`minQuantity`、`reviewStatus` |
| results, totalResults | SEARCH 的前 20 筆與總筆數；DELETE／UPDATE 時為受影響的資產 |
| summary | COUNT：`{ recordCount, totalQuantity }` |
| duplicates | DUPLICATES：同 `GET /assets/duplicates` |
| pendingAction | DELETE／UPDATE：`{ id, type, description, targets[], changes{欄位中文名稱: 新值}, expiresAt }`，**尚未執行** |

### `POST /ai/actions/{id}/confirm` → `200` AgentResponse（`intent = DONE`）
執行使用者已確認的動作。只會處理 `pendingAction.targets` 列出的資產；確認前已被刪除的會略過。修改後的資料若不符合規則，整批不執行並回傳 `CLARIFY`。

### `DELETE /ai/actions/{id}` → `204`
取消待確認動作。
