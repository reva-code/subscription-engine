-- ============================================================
-- TMF637 Product Inventory - Pause Timestamp V5
-- Records when a Product was paused (status=suspended).
-- Existing rows are not backfilled (NULL = no recorded pause time).
-- ============================================================

USE jio_product_inventory;

ALTER TABLE product
    ADD COLUMN paused_at DATETIME(6) NULL;
