-- V5：資產存放辦公室（智慧導航平面圖上的房間）
--   offices：地點（site_code，對應 App 的 NavLocation.id）＋樓層＋房間代碼，首次存放時才建立。
--   assets.office_id：資產目前存放的辦公室（選填）。
--   asset_office_logs：每次存放／移動／清除的紀錄（changed_by 為 JWT 的 username）。
-- 此 SQL 同時相容 PostgreSQL 與 H2（PostgreSQL mode）。

CREATE TABLE offices (
    id            UUID PRIMARY KEY,
    site_code     VARCHAR(50)  NOT NULL,
    floor         VARCHAR(10)  NOT NULL,
    room_code     VARCHAR(50)  NOT NULL,
    display_name  VARCHAR(100) NULL,
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uk_offices_site_floor_room UNIQUE (site_code, floor, room_code)
);

ALTER TABLE assets ADD COLUMN office_id UUID NULL;
ALTER TABLE assets ADD CONSTRAINT fk_assets_office FOREIGN KEY (office_id) REFERENCES offices (id);
CREATE INDEX idx_assets_office_id ON assets (office_id);

CREATE TABLE asset_office_logs (
    id              UUID PRIMARY KEY,
    asset_id        UUID NOT NULL,
    from_office_id  UUID NULL,
    to_office_id    UUID NULL,
    changed_by      VARCHAR(50) NULL,
    changed_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT fk_asset_office_logs_asset FOREIGN KEY (asset_id) REFERENCES assets (id),
    CONSTRAINT fk_asset_office_logs_from  FOREIGN KEY (from_office_id) REFERENCES offices (id),
    CONSTRAINT fk_asset_office_logs_to    FOREIGN KEY (to_office_id) REFERENCES offices (id)
);

CREATE INDEX idx_asset_office_logs_asset_id ON asset_office_logs (asset_id);
