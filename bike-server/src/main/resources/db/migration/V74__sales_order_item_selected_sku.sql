ALTER TABLE bike_sales_order_item
    ADD COLUMN selected_sku_id BIGINT NULL COMMENT '下单或办理 PI 时明确选择的商品 SKU',
    ADD CONSTRAINT fk_sales_item_selected_sku FOREIGN KEY (selected_sku_id) REFERENCES bike_production_sku(id);
