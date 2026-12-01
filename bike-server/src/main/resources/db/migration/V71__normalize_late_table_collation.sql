-- V57 之后新建的 9 张表未指定 COLLATE，在服务器默认 utf8mb4_0900_ai_ci 下建成，
-- 与其余 utf8mb4_unicode_ci 表做字符串比较/关联时会报 Illegal mix of collations。统一为 utf8mb4_unicode_ci。
-- 欧洲销售、履约配置表由 Java 迁移创建，部分环境可能没有，按表是否存在且排序规则不一致才执行。
SET @previous_foreign_key_checks = @@FOREIGN_KEY_CHECKS;
SET FOREIGN_KEY_CHECKS = 0;

DROP PROCEDURE IF EXISTS bike_v71_normalize;
CREATE PROCEDURE bike_v71_normalize()
BEGIN
    DECLARE done INT DEFAULT 0;
    DECLARE target VARCHAR(64);
    DECLARE pending CURSOR FOR
        SELECT table_name FROM information_schema.tables
        WHERE table_schema = DATABASE() AND table_type = 'BASE TABLE'
          AND table_collation <> 'utf8mb4_unicode_ci'
          AND table_name IN ('bike_pi_fulfillment_profile','bike_factory_sales_order','bike_factory_sales_order_link',
                             'bike_sales_settlement','bike_domestic_sku_order','bike_domestic_order_lock_source',
                             'bike_domestic_stock_out_source','bike_freight_forwarder','bike_part_price');
    DECLARE CONTINUE HANDLER FOR NOT FOUND SET done = 1;
    OPEN pending;
    normalize_loop: LOOP
        FETCH pending INTO target;
        IF done = 1 THEN LEAVE normalize_loop; END IF;
        SET @statement = CONCAT('ALTER TABLE `', target, '` CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci');
        PREPARE normalize_statement FROM @statement;
        EXECUTE normalize_statement;
        DEALLOCATE PREPARE normalize_statement;
    END LOOP;
    CLOSE pending;
END;

CALL bike_v71_normalize();
DROP PROCEDURE bike_v71_normalize;

SET FOREIGN_KEY_CHECKS = @previous_foreign_key_checks;
