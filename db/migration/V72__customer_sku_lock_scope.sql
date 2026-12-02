-- 客户实物锁可以归属订单客户或代理商，原有预锁和历史车型锁沿用原约束。
ALTER TABLE bike_inventory_lock
  DROP CHECK ck_lock_scope,
  ADD CONSTRAINT ck_inventory_lock_owner_sku CHECK (
    (scope_type='MODEL_LEGACY' AND sku_id IS NULL)
    OR (scope_type='SKU' AND sku_id IS NOT NULL AND customer_id IS NOT NULL)
    OR (scope_type='CUSTOMER_SKU' AND sku_id IS NOT NULL AND (customer_id IS NOT NULL OR agent_id IS NOT NULL))
  );
