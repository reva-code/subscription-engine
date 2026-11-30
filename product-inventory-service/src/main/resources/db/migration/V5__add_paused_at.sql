-- ============================================================
-- TMF637 Product Inventory - paused_at column V5
-- Records when a Product was last paused (status=suspended).
-- Existing rows are intentionally not backfilled (NULL).
-- ============================================================

USE jio_product_inventory;

ALTER TABLE product
    ADD COLUMN paused_at DATETIME(6) NULL;
