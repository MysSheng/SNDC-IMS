-- V6：依 ICDF 正式資產檔（29 欄）與 2026-12-28 確認的需求重新設計資產資料
--   1. 清空現有資產重匯（專案負責人指示）；清空前先把舊資料另存到 *_backup_v5 兩張表。
--      保留帳號、保管人、放置地點、辦公室。
--   2. 欄位對齊 ICDF 檔案；移除舊格式的台幣／美金價值與顏色。
--   3. 新增軟體自用的審核狀態（review_status）與報銷拆分、撤回所需的欄位。
--   4. 取消盤點期別（年度／季度）。
--   5. 帳號加上角色；現有帳號都是以團部通行碼註冊，因此都是 ADMIN。
-- 此 SQL 同時相容 PostgreSQL 與 H2（PostgreSQL mode）。

CREATE TABLE assets_backup_v5 AS
SELECT a.*, m.display_name AS manager_name, l.name AS location_name
FROM assets a
LEFT JOIN managers m ON m.id = a.manager_id
LEFT JOIN locations l ON l.id = a.location_id;

CREATE TABLE asset_periods_backup_v5 AS
SELECT ap.asset_id, p.period_year, p.period_quarter
FROM asset_periods ap
JOIN inventory_periods p ON p.id = ap.period_id;

DELETE FROM asset_images;
DELETE FROM asset_office_logs;
DROP TABLE asset_periods;
DROP TABLE inventory_periods;
DELETE FROM assets;

ALTER TABLE assets DROP COLUMN color;
ALTER TABLE assets DROP COLUMN value_twd;
ALTER TABLE assets DROP COLUMN value_usd;

-- 拆分報銷的紀錄會在編號後加上「#R1」等內部字尾，因此加長
ALTER TABLE assets ALTER COLUMN asset_code SET DATA TYPE VARCHAR(80);

-- ICDF 檔案的欄位（tech_mission＝駐團名稱、acquisition_type＝類型、location＝放置地點、manager＝保管人、description＝備註）
ALTER TABLE assets ADD COLUMN asset_condition     VARCHAR(100)   NULL;  -- 狀態（檔案原有的欄位，不是審核狀態）
ALTER TABLE assets ADD COLUMN category            VARCHAR(100)   NULL;  -- 類別
ALTER TABLE assets ADD COLUMN project_name        VARCHAR(200)   NULL;  -- 計畫別
ALTER TABLE assets ADD COLUMN funding_source      VARCHAR(100)   NULL;  -- 經費來源
ALTER TABLE assets ADD COLUMN unit_price          NUMERIC(16, 2) NULL;  -- 單價
ALTER TABLE assets ADD COLUMN currency            VARCHAR(10)    NULL;  -- 幣別
ALTER TABLE assets ADD COLUMN exchange_rate       NUMERIC(16, 6) NULL;  -- 匯率
ALTER TABLE assets ADD COLUMN plate_number        VARCHAR(50)    NULL;  -- 車牌號碼
ALTER TABLE assets ADD COLUMN posting_date        DATE           NULL;  -- 入帳日期
ALTER TABLE assets ADD COLUMN expense_year        VARCHAR(20)    NULL;  -- 支帳年度
ALTER TABLE assets ADD COLUMN procurement_no      VARCHAR(100)   NULL;  -- 購案次號
ALTER TABLE assets ADD COLUMN scrap_date          DATE           NULL;  -- 報廢日期
ALTER TABLE assets ADD COLUMN impairment_reason   VARCHAR(500)   NULL;  -- 減損原因（報銷時的報廢原因）
ALTER TABLE assets ADD COLUMN handover_place      VARCHAR(200)   NULL;  -- 繳出地點
ALTER TABLE assets ADD COLUMN disposal_method     VARCHAR(200)   NULL;  -- 處裡方式（檔案原字）
ALTER TABLE assets ADD COLUMN substitute_service  BOOLEAN        NULL;  -- 外交替代役財產
ALTER TABLE assets ADD COLUMN regional_project    BOOLEAN        NULL;  -- 地域司專案計畫

-- 軟體自用，不匯出：審核狀態 NEW／IN_USE／MODIFIED／DISPOSED
ALTER TABLE assets ADD COLUMN review_status       VARCHAR(20) DEFAULT 'IN_USE' NOT NULL;
ALTER TABLE assets ADD CONSTRAINT ck_assets_review_status
    CHECK (review_status IN ('NEW', 'IN_USE', 'MODIFIED', 'DISPOSED'));
-- 撤回報銷時用來還原
ALTER TABLE assets ADD COLUMN status_before_disposal VARCHAR(20)  NULL;
ALTER TABLE assets ADD COLUMN reason_before_disposal VARCHAR(500) NULL;
-- 由哪一筆財產編號拆分出來報銷；NULL 代表不是拆分的紀錄
ALTER TABLE assets ADD COLUMN split_from_code     VARCHAR(80) NULL;

CREATE INDEX idx_assets_review_status ON assets (review_status);

ALTER TABLE users ADD COLUMN role VARCHAR(20) DEFAULT 'ADMIN' NOT NULL;
ALTER TABLE users ADD CONSTRAINT ck_users_role CHECK (role IN ('ADMIN', 'USER'));
