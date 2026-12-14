"""Verify migration 17 against a disposable MySQL database."""
import unittest
import uuid

from test_production_merged_products import PORT, ROOT, mysql


@unittest.skipUnless(PORT, "set YGB_REPAIR_MYSQL_PORT for MySQL integration tests")
class BodyPartCategoriesTest(unittest.TestCase):
    def test_partial_install_is_completed_once(self):
        db = "ygb_part_categories_it_" + uuid.uuid4().hex[:16]
        mysql(f"CREATE DATABASE {db} CHARACTER SET utf8mb4")
        self.addCleanup(mysql, f"DROP DATABASE {db}")
        mysql((ROOT / "sql/ddl.sql").read_text(encoding="utf-8"), db)
        mysql("""
            INSERT INTO rebuild_body_part (id, name, code, status, is_deleted) VALUES
                (1, '头部', 'head', 1, 0), (2, '手部', 'hand', 0, 0), (3, '旧部位', 'old', 1, 1);
            INSERT INTO sys_dict (id, parent_id, dict_code, dict_name, status, is_deleted) VALUES
                (13, 0, '13', '类型', 1, 0), (131, 13, '13.1', '模型', 1, 0),
                (132, 13, '13.2', '导板', 1, 0), (133, 13, '13.3', '已停用', 0, 0),
                (134, 13, '13.4', '已删除', 1, 1), (14, 0, '14', '其他字典', 1, 0);
            DROP TABLE data_migration_history;
            INSERT INTO rebuild_body_part_category VALUES (1, '13.1');
        """, db)
        migration = (ROOT / "update_deploy_sql/17_2026-12-08-rebuild-body-part-category.sql").read_text(encoding="utf-8")
        pairs = "SELECT body_part_id, category_code FROM rebuild_body_part_category ORDER BY 1, 2"
        mysql(migration, db)
        self.assertEqual(mysql(pairs, db), [('1', '13.1'), ('1', '13.2'), ('2', '13.1'), ('2', '13.2')])
        mysql("DELETE FROM rebuild_body_part_category WHERE body_part_id=1 OR category_code='13.1'", db)
        mysql(migration, db)
        self.assertEqual(mysql(pairs, db), [('2', '13.2')])
