-- MySQL 8，本地正式订单重编。单独连接，先 USE 本地库，通过 mysql 客户端 SOURCE 本文件。
-- 执行整份文件即写入当前选中的数据库，重复执行会跳过已合规的订单。
-- 不使用 --force。执行写入前停止本地写入方，备份数据库。本文件不在发布增量目录。
-- 公式、作用域和恢复说明见同目录 README-joye-order-code.md。
DROP PROCEDURE IF EXISTS joye_local_recode_v1;
DELIMITER //
CREATE PROCEDURE joye_local_recode_v1(IN p_apply TINYINT)
SQL SECURITY INVOKER
BEGIN
    DECLARE alphabet VARCHAR(23) DEFAULT 'ABCDEFGHJKMNPQRSTUVWXYZ';
    DECLARE finished BOOLEAN DEFAULT FALSE;
    DECLARE current_id BIGINT;
    DECLARE ym CHAR(4);
    DECLARE digest CHAR(64);
    DECLARE slot, stride, tries, col_width INT;
    DECLARE suffix CHAR(6);
    DECLARE candidate CHAR(15);
    DECLARE index_rule VARCHAR(255);
    DECLARE col_charset, col_collation VARCHAR(64);
    DECLARE expected, changed, packages_changed, cards_changed BIGINT DEFAULT 0;
    DECLARE orders CURSOR FOR SELECT order_id, month_key FROM tmp_joye_recode_v1
        WHERE needs_change = 1 ORDER BY order_id;
    DECLARE CONTINUE HANDLER FOR NOT FOUND SET finished = TRUE;
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
        ROLLBACK;
        RESIGNAL;
    END;

    IF p_apply IS NULL OR p_apply NOT IN (0,1) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Expected mode 0 (preview) or 1 (apply)';
    END IF;
    SELECT MAX(character_maximum_length), MAX(character_set_name), MAX(collation_name)
      INTO col_width, col_charset, col_collation
      FROM information_schema.columns
     WHERE table_schema=DATABASE() AND table_name='order_main' AND column_name='public_order_code'
       AND data_type='varchar' AND is_nullable='NO' AND column_default IS NULL AND extra='';
    IF col_width IS NULL OR col_width NOT BETWEEN 12 AND 32 OR NOT EXISTS (
        SELECT 1 FROM information_schema.tables WHERE table_schema=DATABASE()
            AND table_name='order_main' AND engine='InnoDB'
    ) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Unexpected order_main schema; review column and engine before proceeding';
    END IF;

    SET @joye_recode_seed = COALESCE(@joye_recode_seed, HEX(RANDOM_BYTES(32)));
    DROP TEMPORARY TABLE IF EXISTS tmp_joye_recode_v1;
    CREATE TEMPORARY TABLE tmp_joye_recode_v1 (
        order_id BIGINT PRIMARY KEY, old_code VARCHAR(32) NOT NULL, month_key CHAR(4),
        needs_change BOOLEAN NOT NULL, new_code CHAR(15) CHARACTER SET ascii COLLATE ascii_bin,
        UNIQUE KEY (new_code), KEY (needs_change,order_id)
    ) ENGINE=InnoDB;

    -- 先保留所有已经正确的号码，包括软删除订单。合法号码中的年月终身固定。
    INSERT INTO tmp_joye_recode_v1(order_id,old_code,month_key,needs_change,new_code)
    SELECT id, public_order_code,
           IF(issued, SUBSTRING(public_order_code,5,4), DATE_FORMAT(create_time,'%y%m')),
           NOT issued, IF(issued,public_order_code,NULL)
    FROM (
        SELECT id, public_order_code, create_time,
               (REGEXP_LIKE(public_order_code,'^JOYE[0-9]{2}(0[1-9]|1[0-2])[A-HJKMNP-Z][2-9]{6}$','c')
                AND CHAR_LENGTH(public_order_code)=15
                AND BINARY SUBSTRING(public_order_code,9,1) = BINARY SUBSTRING(alphabet,
                    1 + MOD(CAST(CONCAT(SUBSTRING(public_order_code,5,4), RIGHT(public_order_code,6)) AS UNSIGNED),23),1)
               ) AS issued
          FROM order_main
    ) AS source_orders;
    IF EXISTS (SELECT 1 FROM tmp_joye_recode_v1 WHERE needs_change=1
               AND (month_key IS NULL OR RIGHT(month_key,2) NOT BETWEEN '01' AND '12'
                    OR UPPER(LEFT(old_code,4))='JOYE')) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Missing order creation month or malformed existing JOYE code; inspect rows first';
    END IF;
    IF EXISTS (SELECT 1 FROM tmp_joye_recode_v1 GROUP BY month_key HAVING COUNT(*) > 262144) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'A month exceeds the six-digit suffix capacity';
    END IF;
    OPEN orders;
    allocate_loop: LOOP
        FETCH orders INTO current_id, ym;
        IF finished THEN LEAVE allocate_loop; END IF;
        SET digest=SHA2(CONCAT(@joye_recode_seed,':',current_id),256);
        SET slot=MOD(CAST(CONV(LEFT(digest,8),16,10) AS UNSIGNED),262144);
        SET stride=2*MOD(CAST(CONV(SUBSTRING(digest,9,8),16,10) AS UNSIGNED),131072)+1;
        SET tries=0;
        probe: LOOP
            -- 八进制六位 0..7 各位加 2；逐位均无十进制进位。
            SET suffix=CAST(222222 + CAST(CONV(slot,10,8) AS UNSIGNED) AS CHAR);
            SET candidate=CONCAT('JOYE',ym,SUBSTRING(alphabet,
                1 + MOD(CAST(CONCAT(ym,suffix) AS UNSIGNED),23),1),suffix);
            IF NOT EXISTS (SELECT 1 FROM tmp_joye_recode_v1 WHERE new_code=candidate) THEN LEAVE probe; END IF;
            SET slot=MOD(slot+stride,262144), tries=tries+1;
            IF tries>=262144 THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Monthly suffix space exhausted'; END IF;
        END LOOP;
        UPDATE tmp_joye_recode_v1 SET new_code=candidate WHERE order_id=current_id;
    END LOOP;
    CLOSE orders;

    SELECT COUNT(*) INTO expected FROM tmp_joye_recode_v1 WHERE needs_change=1;
    SELECT DATABASE() AS target_schema, p_apply AS apply_requested, COUNT(*) AS formal_orders,
           expected AS to_recode, COUNT(*)-expected AS already_valid FROM tmp_joye_recode_v1;
    DROP TEMPORARY TABLE IF EXISTS tmp_joye_packages_v1;
    CREATE TEMPORARY TABLE tmp_joye_packages_v1 (id BIGINT PRIMARY KEY,
        old_pkg VARCHAR(50) NOT NULL, new_pkg VARCHAR(50) NOT NULL) ENGINE=InnoDB;
    INSERT INTO tmp_joye_packages_v1
        SELECT p.id, p.package_code, CONCAT(m.new_code,SUBSTRING(p.package_code,CHAR_LENGTH(m.old_code)+1))
        FROM design_package p JOIN tmp_joye_recode_v1 m ON m.order_id=p.order_id
        WHERE m.needs_change=1 AND m.old_code<>''
          AND BINARY LEFT(p.package_code,CHAR_LENGTH(m.old_code)+1)=BINARY CONCAT(m.old_code,'-')
          AND REGEXP_LIKE(SUBSTRING(p.package_code,CHAR_LENGTH(m.old_code)+2),'^[0-9]{1,9}$');
    DROP TEMPORARY TABLE IF EXISTS tmp_joye_cards_v1;
    CREATE TEMPORARY TABLE tmp_joye_cards_v1 (id BIGINT PRIMARY KEY,
        old_pkg VARCHAR(50) NOT NULL, new_pkg VARCHAR(50) NOT NULL) ENGINE=InnoDB;
    INSERT INTO tmp_joye_cards_v1
        SELECT r.id, r.design_package_code, CONCAT(m.new_code,SUBSTRING(r.design_package_code,CHAR_LENGTH(m.old_code)+1))
        FROM production_record r JOIN tmp_joye_recode_v1 m ON m.order_id=r.order_id
        WHERE m.needs_change=1 AND m.old_code<>''
          AND BINARY LEFT(r.design_package_code,CHAR_LENGTH(m.old_code)+1)=BINARY CONCAT(m.old_code,'-')
          AND REGEXP_LIKE(SUBSTRING(r.design_package_code,CHAR_LENGTH(m.old_code)+2),'^[0-9]{1,9}$');
    SELECT (SELECT COUNT(*) FROM tmp_joye_packages_v1) AS matching_packages,
           (SELECT COUNT(*) FROM tmp_joye_cards_v1) AS matching_production_records;
    IF p_apply=0 THEN
        SELECT order_id,old_code,new_code FROM tmp_joye_recode_v1 WHERE needs_change=1 ORDER BY order_id LIMIT 20;
    ELSE
        -- 两项 DDL 独立提交；订单更新与对应映射在随后同一个事务中提交。
        SELECT MAX(LOWER(REGEXP_REPLACE(expression, '[[:space:]()`]', '')))
          INTO index_rule FROM information_schema.statistics
         WHERE table_schema=DATABASE() AND table_name='order_main' AND index_name='uk_order_main_public_code'
           AND non_unique=0 AND seq_in_index=1;
        IF index_rule IS NULL OR index_rule NOT IN (
               'casewhenis_deleted=0thenpublic_order_codeelsenullend',
               'casewhenis_deleted=0orchar_lengthpublic_order_code=15thenpublic_order_codeelsenullend')
           OR (SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE()
                AND table_name='order_main' AND index_name='uk_order_main_public_code')<>1 THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Unexpected public code unique index';
        END IF;
        IF col_width<32 OR index_rule='casewhenis_deleted=0thenpublic_order_codeelsenullend' THEN
            -- MySQL 8 的函数索引隐藏列可保留旧宽度；在同一条原子 ALTER 中重建。
            SET @joye_ddl=CONCAT('ALTER TABLE order_main DROP INDEX uk_order_main_public_code, MODIFY public_order_code VARCHAR(32) CHARACTER SET ',
                col_charset,' COLLATE ',col_collation,' NOT NULL COMMENT ''订单虚拟单号'',',
                ' ADD UNIQUE INDEX uk_order_main_public_code ((CASE WHEN is_deleted=0 OR CHAR_LENGTH(public_order_code)=15 THEN public_order_code ELSE NULL END))');
            PREPARE widen_code FROM @joye_ddl;
            EXECUTE widen_code;
            DEALLOCATE PREPARE widen_code;
        END IF;
        CREATE TABLE IF NOT EXISTS joye_local_order_code_map_v1 (
            order_id BIGINT PRIMARY KEY, old_code VARCHAR(32) NOT NULL,
            new_code CHAR(15) CHARACTER SET ascii COLLATE ascii_bin NOT NULL UNIQUE,
            migrated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
        ) ENGINE=InnoDB;
        START TRANSACTION;
        INSERT INTO joye_local_order_code_map_v1(order_id,old_code,new_code)
            SELECT order_id,old_code,new_code FROM tmp_joye_recode_v1 WHERE needs_change=1;
        UPDATE order_main o JOIN tmp_joye_recode_v1 m ON m.order_id=o.id
           SET o.public_order_code=m.new_code
         WHERE m.needs_change=1 AND BINARY o.public_order_code=BINARY m.old_code
           AND DATE_FORMAT(o.create_time,'%y%m')=m.month_key;
        SET changed=ROW_COUNT();
        IF changed<>expected THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Source orders changed, transaction rolled back'; END IF;
        UPDATE design_package p JOIN tmp_joye_packages_v1 m ON m.id=p.id
           SET p.package_code=m.new_pkg,
               p.file_name=CASE WHEN BINARY LEFT(p.file_name,CHAR_LENGTH(m.old_pkg))=BINARY m.old_pkg
                   AND REGEXP_LIKE(SUBSTRING(p.file_name,CHAR_LENGTH(m.old_pkg)+1),'^[.][A-Za-z0-9]{1,10}$')
                   THEN CONCAT(m.new_pkg,SUBSTRING(p.file_name,CHAR_LENGTH(m.old_pkg)+1)) ELSE p.file_name END
         WHERE BINARY p.package_code=BINARY m.old_pkg;
        SET packages_changed=ROW_COUNT();
        UPDATE production_record r JOIN tmp_joye_cards_v1 m ON m.id=r.id
           SET r.design_package_code=m.new_pkg WHERE BINARY r.design_package_code=BINARY m.old_pkg;
        SET cards_changed=ROW_COUNT();
        IF packages_changed<>(SELECT COUNT(*) FROM tmp_joye_packages_v1)
           OR cards_changed<>(SELECT COUNT(*) FROM tmp_joye_cards_v1) THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Source package identifiers changed, transaction rolled back';
        END IF;
        COMMIT;
        SELECT changed AS recoded, packages_changed AS packages_recoded,
               cards_changed AS production_records_recoded;
    END IF;
END//
DELIMITER ;
CALL joye_local_recode_v1(1);
