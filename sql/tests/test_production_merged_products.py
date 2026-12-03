"""MySQL 8 integration test. Set YGB_REPAIR_MYSQL_PORT to a disposable local
instance's TCP port and run python -m unittest discover -s sql/tests.
The mysql client uses YGB_REPAIR_MYSQL_USER (default root) and MYSQL_PWD.
Each run creates and removes its own randomly named synthetic database.
"""
import os
import subprocess
import unittest
import uuid
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
REPAIR = ROOT / "update_deploy_sql/repair-production-merged-products.sql"
PORT = os.environ.get("YGB_REPAIR_MYSQL_PORT")


def mysql(sql, database=None):
    cmd = ["mysql", "--no-defaults", "--protocol=TCP", "--host=127.0.0.1",
           f"--port={PORT}", "--user=" + os.getenv("YGB_REPAIR_MYSQL_USER", "root"),
           "--default-character-set=utf8mb4", "--batch", "--raw", "--skip-column-names"]
    if database:
        cmd.append(database)
    result = subprocess.run(cmd, input=sql, encoding="utf-8", capture_output=True)
    if result.returncode:
        raise RuntimeError(result.stderr)
    return [tuple(row.split("\t")) for row in result.stdout.splitlines()]


@unittest.skipUnless(PORT, "set YGB_REPAIR_MYSQL_PORT for the MySQL repair integration tests")
class ProductionMergedProductsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.db = "ygb_production_it_history_" + uuid.uuid4().hex[:16]
        mysql(f"CREATE DATABASE {cls.db} CHARACTER SET utf8mb4")
        cls.addClassCleanup(mysql, f"DROP DATABASE {cls.db}")
        mysql((ROOT / "sql/ddl.sql").read_text(encoding="utf-8"), cls.db)

    def sql(self, sql):
        return mysql(sql, self.db)

    def setUp(self):
        tables = ("production_product_model", "production_product", "production_record",
                  "production_process", "production_process_transfer", "order_flow_status_history",
                  "design_product_file", "design_product", "design_package_file", "design_package", "order_main")
        self.sql("\n".join(f"DELETE FROM {table};" for table in tables))
        self.sql("""
            INSERT INTO order_main (id,order_code,public_order_code,order_type,business_type,org_id)
                VALUES (1,'synthetic-order','synthetic',1,'11.2',1);
            INSERT INTO design_package (id,order_id,order_code,package_code,package_seq,file_id)
                VALUES (10,1,'synthetic-order','pkg-1',1,'test-file');
            INSERT INTO design_product (id,order_id,package_id,product_id,spec_id,product_name,quantity,create_time,update_time)
                VALUES (20,1,10,9,1,'演练成品',1,'2024-01-01','2024-01-01');
            INSERT INTO design_package_file (id,package_id,file_name)
                VALUES (301,10,'甲.stl'),(302,10,'乙.stl');
            INSERT INTO design_product_file (id,design_product_id,package_file_id,package_file_name,sort_order,create_time,update_time)
                VALUES (52,20,302,'乙.stl',1,'2024-01-01','2024-01-01'),
                       (53,20,301,'甲.stl',0,'2024-01-01','2024-01-01');
            INSERT INTO production_record (id,record_no,order_id,order_code,order_type,design_package_id,design_package_code,
                    product_id,production_batch_no,status,total_product_count,flow_card_file_url,create_time)
                VALUES (40,'card-1',1,'synthetic-order',1,10,'pkg-1',9,'batch-1',2030,2,'cached.xlsx','2024-02-01');
            INSERT INTO production_product (id,production_record_id,print_file_id,file_name,product_name,product_no,weight,status)
                VALUES (81,40,301,'甲.stl','演练成品','N-01',1.25,'pending'),
                       (82,40,302,'乙.stl','演练成品','N-02',2.50,'pending');
        """)

    def repair(self, settings=""):
        return self.sql(settings + "\n" + REPAIR.read_text(encoding="utf-8"))

    def test_client_statements_after_dml_do_not_change_receipt(self):
        script = REPAIR.read_text(encoding="utf-8")
        # Model a SQL client executing a harmless statement after each write.
        import re
        script, writes = re.subn(r"(?ms)^(?:INSERT INTO production_product_model|UPDATE production_(?:product|record) [pr] JOIN)\b[^;]*;",
                                 lambda match: match[0] + "\nDO 0;", script)
        self.assertEqual(6, writes)
        self.assertEqual(("APPLIED","2","1","0","0","1","1"), self.sql(script)[-1])
        self.assertEqual([("81","N-01","3.75")], self.active())

    def test_mismatched_saved_model_still_rolls_back(self):
        before = self.snapshot()
        self.sql("CREATE TRIGGER wrong_model BEFORE INSERT ON production_product_model "
                 "FOR EACH ROW SET NEW.file_name='different.stl'")
        try:
            self.assertEqual("ROLLED_BACK_VERIFY_COUNTS", self.repair()[-1][0])
            self.assertEqual(before, self.snapshot())
        finally:
            self.sql("DROP TRIGGER wrong_model")

    def repair_with_review(self, inputs):
        # Same connection as the operator using SOURCE, entering decisions, then SOURCE again.
        script = REPAIR.read_text(encoding="utf-8")
        return self.sql("SET @merge_order='synthetic-order', @merge_apply=0;\n" + script + "\n" + inputs +
                        "\nSET @merge_apply=1;\n" + script)

    def models(self):
        return self.sql("""SELECT production_product_id,design_product_id,print_file_id,file_name,sort_order,
                                  legacy_product_id,legacy_product_no,legacy_weight
                           FROM production_product_model ORDER BY production_product_id,sort_order""")

    def active(self):
        return self.sql("""SELECT id,product_no,weight FROM production_product
                           WHERE is_deleted=0 ORDER BY id""")

    def snapshot(self):
        return [self.sql(f"SELECT * FROM {table} ORDER BY 1,2,3") for table in
                ("production_record", "production_product", "production_product_model")]

    def test_preview_order_scope_and_idempotent_merge_of_numbered_models(self):
        before = self.snapshot()
        self.assertEqual("PREVIEW", self.repair("SET @merge_apply=0;")[-1][0])
        self.repair("SET @merge_order='other-order';")
        self.assertEqual(before, self.snapshot())
        self.repair()
        self.assertEqual([("81", "N-01", "3.75")], self.active())
        self.assertEqual([("81", "20", "301", "甲.stl", "0", "81", "N-01", "1.25"),
                          ("81", "20", "302", "乙.stl", "1", "82", "N-02", "2.50")], self.models())
        self.assertEqual([("1", "NULL")], self.sql("SELECT total_product_count,flow_card_file_url FROM production_record"))
        after = self.snapshot()
        self.repair()
        self.assertEqual(after, self.snapshot())

    def test_bulk_apply_merges_consistent_warehouse_cards_but_skips_changed_design(self):
        for offset, stage, status in [(0, 6010, 'pending_warehouse_in'), (1000, 6030, 'warehouse_out'),
                                      (2000, 6030, 'warehouse_out')]:
            if offset:
                self.sql(f"""
                    INSERT INTO order_main (id,order_code,public_order_code,order_type,business_type,org_id)
                        VALUES ({offset+1},'order-{offset}','pub-{offset}',1,'11.2',1);
                    INSERT INTO design_package (id,order_id,order_code,package_code,package_seq,file_id)
                        VALUES ({offset+10},{offset+1},'order-{offset}','pkg-{offset}',1,'file');
                    INSERT INTO design_product (id,order_id,package_id,product_id,spec_id,product_name,quantity,create_time,update_time)
                        SELECT id+{offset},order_id+{offset},package_id+{offset},product_id,spec_id,product_name,quantity,
                               create_time,update_time FROM design_product WHERE id=20;
                    INSERT INTO design_product_file (id,design_product_id,package_file_id,package_file_name,sort_order,create_time,update_time)
                        SELECT id+{offset},design_product_id+{offset},package_file_id+{offset},package_file_name,sort_order,
                               create_time,update_time FROM design_product_file WHERE design_product_id=20;
                    INSERT INTO production_record (id,record_no,order_id,order_code,order_type,design_package_id,
                            design_package_code,product_id,production_batch_no,status,total_product_count,create_time)
                        VALUES ({offset+40},'card-{offset}',{offset+1},'order-{offset}',1,{offset+10},
                            'pkg-{offset}',9,'batch-{offset}',{stage},2,'2024-02-01');
                    INSERT INTO production_product (id,production_record_id,print_file_id,file_name,product_name,product_no,weight,status)
                        SELECT id+{offset},production_record_id+{offset},print_file_id+{offset},file_name,product_name,
                               CONCAT(product_no,'-{offset}'),weight,status FROM production_product WHERE production_record_id=40;
                """)
            self.sql(f"""
                UPDATE production_record SET status={stage},qualified_count=2 WHERE id={offset+40};
                UPDATE production_product SET status='{status}',qc_result='pass',qc_time=IF(id={offset+81},'2024-02-05',NULL),
                    warehouse_out_time=IF(id={offset+81} AND {stage}=6030,'2024-02-08',NULL)
                    WHERE production_record_id={offset+40};
            """)
        self.sql("UPDATE design_product_file SET update_time='2024-05-01' WHERE design_product_id=2020")
        result = self.repair()
        self.assertEqual(('APPLIED','4','2','0','1','2','2'), result[-1])
        self.assertEqual([('40','6010','1','1'), ('1040','6030','1','1'), ('2040','6030','2','2')],
                         self.sql("SELECT id,status,total_product_count,qualified_count FROM production_record ORDER BY id"))
        self.assertEqual(['81','1081','2081','2082'], [row[0] for row in self.active()])
        self.assertEqual(['N-01','N-02','N-01-1000','N-02-1000'], [row[6] for row in self.models()])
        after = self.snapshot()
        self.assertEqual(('NO_ELIGIBLE_CHANGES','0','0','0','1','0','0'), self.repair()[-1])
        self.assertEqual(after, self.snapshot())

    def test_bulk_mode_does_not_apply_session_manual_overrides(self):
        before = self.snapshot()
        script = REPAIR.read_text(encoding="utf-8")
        result = self.sql("SET @merge_apply=0;\n" + script +
                          "\nINSERT INTO merge_verified_weights VALUES (81,99);\n" + script)
        self.assertEqual("NO_WRITE_BULK_HAS_MANUAL_INPUTS", result[-1][0])
        self.assertEqual(before, self.snapshot())

    def test_first_model_only_backfills_missing_details_and_keeps_whole_weight(self):
        self.sql("DELETE FROM production_product WHERE id=82; UPDATE production_record SET total_product_count=1;")
        self.repair()
        self.assertEqual([("81", "20", "301", "甲.stl", "0", "81", "N-01", "1.25"),
                          ("81", "20", "302", "乙.stl", "1", "NULL", "NULL", "NULL")], self.models())
        self.assertEqual([("81", "N-01", "1.25")], self.active())
        self.assertEqual([("1", )], self.sql("SELECT COUNT(*) FROM production_product"))
        after = self.snapshot()
        self.repair()
        self.assertEqual(after, self.snapshot())

    def test_partial_weight_remains_unknown_with_original_measurements_available(self):
        self.sql("UPDATE production_product SET weight=NULL WHERE id=82")
        self.repair()
        self.assertEqual([("81", "N-01", "NULL")], self.active())
        self.assertEqual(["1.25", "NULL"], [r[-1] for r in self.models()])

    def test_checked_whole_weight_and_alternate_parent_number(self):
        self.sql("UPDATE production_product SET weight=NULL WHERE id=82")
        self.repair_with_review("""
            INSERT INTO merge_manual (old_id,keep_id) VALUES (81,82),(82,82);
            INSERT INTO merge_verified_weights (keep_id,total_weight) VALUES (82,9.31);
        """)
        self.assertEqual([("82", "N-02", "9.31")], self.active())
        self.assertEqual([("82", "20", "301", "甲.stl", "0", "81", "N-01", "1.25"),
                          ("82", "20", "302", "乙.stl", "1", "82", "N-02", "NULL")], self.models())

    def test_numbered_multiple_copies_require_complete_pairing(self):
        self.sql("""
            UPDATE design_product SET quantity=2,update_time='2024-01-01';
            UPDATE production_record SET total_product_count=4;
            INSERT INTO production_product (id,production_record_id,print_file_id,file_name,product_name,product_no,weight,status)
                VALUES (83,40,301,'甲.stl','演练成品','N-03',5.00,'pending'),
                       (84,40,302,'乙.stl','演练成品','N-04',6.25,'pending');
        """)
        before = self.snapshot()
        self.repair()
        self.assertEqual(before, self.snapshot())
        self.repair_with_review("INSERT INTO merge_manual (old_id,keep_id) VALUES (81,81),(84,81);")
        self.assertEqual(before, self.snapshot())
        self.repair_with_review("INSERT INTO merge_manual (old_id,keep_id) VALUES (81,81),(84,81),(82,82),(83,82);")
        self.assertEqual([("81", "N-01", "7.50"), ("82", "N-02", "7.50")], self.active())
        self.assertEqual([("81", "81"), ("81", "84"), ("82", "83"), ("82", "82")],
                         [(r[0], r[5]) for r in self.models()])
        self.assertEqual([("2", )], self.sql("SELECT total_product_count FROM production_record"))

    def test_shipped_card_keeps_original_trace_and_history_after_review(self):
        self.sql("""
            UPDATE production_record SET status=6030,qualified_count=2,unqualified_count=3;
            UPDATE production_product SET status='warehouse_out',current_process_type='warehouse',
                qc_result='pass',qc_time='2024-02-05',qc_user_id=id+10,qc_remark=CONCAT('qc-',id),
                udi_code=CONCAT('udi-',id),udi_di=CONCAT('di-',id),udi_pi=CONCAT('pi-',id),
                udi_generate_time='2024-02-06',warehouse_in_time='2024-02-07',warehouse_in_user_id=id+20,
                warehouse_in_remark=CONCAT('in-',id),warehouse_out_time='2024-02-08',
                warehouse_out_user_id=id+30,warehouse_out_remark=CONCAT('out-',id);
            INSERT INTO order_flow_status_history (id,order_id,order_code,from_status,to_status,action,operator_id)
                VALUES (901,1,'synthetic-order',6020,6030,'WAREHOUSE_OUT',7);
            INSERT INTO production_process (id,production_record_id,process_type,process_name,process_order,status,has_redo,redo_remark)
                VALUES (902,40,'quality_check','质检',3,'completed',1,'先前返工记录');
            INSERT INTO production_process_transfer
                (id,production_record_id,from_process_type,to_process_type,transfer_time,scan_user_id,scan_user_name)
                VALUES (903,40,'quality_check','warehouse','2024-02-07',9,'演练扫码员');
        """)
        trace = """SELECT id,product_no,status,current_process_type,qc_result,qc_time,qc_user_id,qc_remark,
                          udi_code,udi_di,udi_pi,udi_generate_time,warehouse_in_time,warehouse_in_user_id,
                          warehouse_in_remark,warehouse_out_time,warehouse_out_user_id,warehouse_out_remark
                   FROM production_product ORDER BY id"""
        events = ("order_flow_status_history", "production_process", "production_process_transfer")
        original_events = [self.sql("SELECT * FROM " + t) for t in events]
        original_trace = self.sql(trace)
        before = self.snapshot()
        self.repair()
        self.assertEqual(before, self.snapshot())
        self.repair_with_review("""
            INSERT INTO merge_review_cards (card_id,qualified_count,unqualified_count) VALUES (40,1,3);
            INSERT INTO merge_manual (old_id,keep_id) VALUES (81,82),(82,82);
        """)
        self.assertEqual([("82", "N-02", "3.75")], self.active())
        self.assertEqual([("81", "1"), ("82", "0")], self.sql("SELECT id,is_deleted FROM production_product ORDER BY id"))
        self.assertEqual(["N-01", "N-02"], [r[6] for r in self.models()])
        self.assertEqual(original_trace, self.sql(trace))
        self.assertEqual(original_events, [self.sql("SELECT * FROM " + t) for t in events])
        self.assertEqual([("6030", "1", "1", "3")],
                         self.sql("SELECT status,total_product_count,qualified_count,unqualified_count FROM production_record"))
        after = self.snapshot()
        self.repair()
        self.assertEqual(after, self.snapshot())

    def test_reviewed_pass_count_must_match_retained_product(self):
        self.sql("""
            UPDATE production_record SET status=6030,qualified_count=2;
            UPDATE production_product SET status='warehouse_out',qc_result='pass';
        """)
        before = self.snapshot()
        report = self.repair_with_review("""
            INSERT INTO merge_review_cards (card_id,qualified_count,unqualified_count) VALUES (40,0,0);
        """)
        self.assertTrue(any("CHECK_QC_COUNTS" in row for row in report), report)
        self.assertEqual(before, self.snapshot())

    def test_verified_manifest_cannot_take_design_or_files_from_another_package(self):
        self.sql("""
            INSERT INTO design_package (id,order_id,order_code,package_code,package_seq,file_id)
                VALUES (11,1,'synthetic-order','pkg-2',2,'test-file-2');
            INSERT INTO design_product (id,order_id,package_id,product_id,spec_id,quantity)
                VALUES (21,1,11,9,1,1);
            INSERT INTO design_package_file (id,package_id,file_name) VALUES (303,11,'另包模型.stl');
        """)
        before = self.snapshot()
        for design, extra_file in [(21, 304), (20, 303)]:
            with self.subTest(design=design, extra_file=extra_file):
                self.repair_with_review(f"""
                    INSERT INTO merge_review_cards (card_id,qualified_count,unqualified_count) VALUES (40,0,0);
                    INSERT INTO merge_verified_models (card_id,design_id,keep_id,file_id,file_name,sort_order,old_id)
                        VALUES (40,{design},81,301,'甲.stl',0,81),(40,{design},81,302,'乙.stl',1,82),
                               (40,{design},81,{extra_file},'额外模型.stl',2,NULL);
                """)
                self.assertEqual(before, self.snapshot())

    def test_verified_historical_file_list_overrides_changed_design_only_after_review(self):
        self.sql("""
            DELETE FROM production_product WHERE id=82;
            UPDATE production_record SET total_product_count=1;
            UPDATE design_product_file SET package_file_name='后来重新设计.stl',update_time='2024-05-01' WHERE package_file_id=302;
        """)
        before = self.snapshot()
        self.repair()
        self.assertEqual(before, self.snapshot())
        self.repair_with_review("""
            INSERT INTO merge_review_cards (card_id,qualified_count,unqualified_count) VALUES (40,0,0);
            INSERT INTO merge_verified_models (card_id,design_id,keep_id,file_id,file_name,sort_order,old_id)
                VALUES (40,20,81,301,'甲.stl',0,81),(40,20,81,302,'乙.stl',1,NULL);
        """)
        self.assertEqual([("81", "20", "301", "甲.stl", "0", "81", "N-01", "1.25"),
                          ("81", "20", "302", "乙.stl", "1", "NULL", "NULL", "NULL")], self.models())

    def test_soft_deleted_model_cannot_disappear_from_first_only_card(self):
        self.sql("""
            DELETE FROM production_product WHERE id=82;
            UPDATE production_record SET total_product_count=1;
            INSERT INTO design_product_file
                (id,design_product_id,package_file_id,package_file_name,sort_order,create_time,update_time,is_deleted)
                VALUES (54,20,303,'曾用模型.stl',2,'2024-01-01','2024-05-01',1);
        """)
        before = self.snapshot()
        self.repair()
        self.assertEqual(before, self.snapshot())

    def test_verified_manifest_with_an_unweighed_third_model_has_no_total(self):
        self.repair_with_review("""
            INSERT INTO merge_review_cards (card_id,qualified_count,unqualified_count) VALUES (40,0,0);
            INSERT INTO merge_verified_models (card_id,design_id,keep_id,file_id,file_name,sort_order,old_id)
                VALUES (40,20,81,301,'甲.stl',0,81),(40,20,81,302,'乙.stl',1,82),
                       (40,20,81,303,'曾用模型.stl',2,NULL);
        """)
        self.assertEqual([("81", "N-01", "NULL")], self.active())
        self.assertEqual(["1.25", "2.50", "NULL"], [r[-1] for r in self.models()])

    def two_copy_manifest(self, second_copy_extra=""):
        self.sql("""
            UPDATE design_product SET quantity=2,update_time='2024-01-01';
            UPDATE production_product SET print_file_id=301,file_name='甲.stl' WHERE id=82;
            INSERT INTO design_package_file (id,package_id,file_name) VALUES (303,10,'丙.stl'),(304,10,'丁.stl');
            INSERT INTO design_product_file (id,design_product_id,package_file_id,package_file_name,sort_order,create_time,update_time)
                VALUES (54,20,303,'丙.stl',2,'2024-01-01','2024-01-01');
        """)
        return """
            INSERT INTO merge_review_cards (card_id,qualified_count,unqualified_count) VALUES (40,0,0);
            INSERT INTO merge_verified_models (card_id,design_id,keep_id,file_id,file_name,sort_order,old_id)
                VALUES (40,20,81,301,'甲.stl',0,81),(40,20,81,302,'乙.stl',1,NULL),(40,20,81,303,'丙.stl',2,NULL),
                       (40,20,82,301,'甲.stl',0,82),(40,20,82,302,'乙.stl',1,NULL)
        """ + second_copy_extra + ";"

    def test_verified_copy_missing_one_model_blocks_the_whole_card(self):
        manifest = self.two_copy_manifest()
        before = self.snapshot()
        self.repair_with_review(manifest)
        self.assertEqual(before, self.snapshot())

    def test_verified_copy_substituting_one_model_blocks_the_whole_card(self):
        manifest = self.two_copy_manifest(",(40,20,82,304,'丁.stl',2,NULL)")
        before = self.snapshot()
        self.repair_with_review(manifest)
        self.assertEqual(before, self.snapshot())

    def test_verified_copies_with_identical_three_models_can_be_applied(self):
        self.repair_with_review(self.two_copy_manifest(",(40,20,82,303,'丙.stl',2,NULL)"))
        self.assertEqual([("81", "N-01", "1.25"), ("82", "N-02", "2.50")], self.active())
        self.assertEqual([(parent, file) for parent in ("81", "82") for file in ("301", "302", "303")],
                         [(r[0], r[2]) for r in self.models()])
        self.assertEqual([("2",)], self.sql("SELECT total_product_count FROM production_record"))

    def test_reviewed_partial_map_keeps_original_weight_and_can_be_resumed(self):
        self.sql("""
            INSERT INTO production_product_model
                (production_product_id,design_product_id,print_file_id,file_name,sort_order,legacy_product_id,legacy_product_no,legacy_weight)
                VALUES (81,20,301,'甲.stl',0,81,'N-01',1.25);
            UPDATE production_product SET weight=3.75 WHERE id=81;
            UPDATE production_product SET is_deleted=1 WHERE id=82;
            UPDATE production_record SET total_product_count=1;
        """)
        manifest = """
            INSERT INTO merge_review_cards (card_id,qualified_count,unqualified_count) VALUES (40,0,0);
            INSERT INTO merge_verified_models (card_id,design_id,keep_id,file_id,file_name,sort_order,old_id)
                VALUES (40,20,81,301,'甲.stl',0,81),(40,20,81,302,'乙.stl',1,82);
        """
        before = self.snapshot()
        self.repair()
        self.assertEqual(before, self.snapshot())
        self.repair_with_review(manifest)
        self.assertEqual([("81", "N-01", "3.75")], self.active())
        self.assertEqual(["1.25", "2.50"], [r[-1] for r in self.models()])
        after = self.snapshot()
        self.repair_with_review(manifest)
        self.assertEqual(after, self.snapshot())

    def test_whole_weight_confirmed_after_merge_preserves_model_weights(self):
        self.sql("UPDATE production_product SET weight=NULL WHERE id=82")
        self.repair()
        self.assertEqual([("81", "N-01", "NULL")], self.active())
        original_models = self.models()
        self.repair_with_review("INSERT INTO merge_verified_weights (keep_id,total_weight) VALUES (81,7.41);")
        self.assertEqual([("81", "N-01", "7.41")], self.active())
        self.assertEqual(original_models, self.models())

    def test_design_backed_nonmedical_card_is_eligible(self):
        self.sql("UPDATE production_record SET order_type=2; UPDATE order_main SET order_type=2")
        self.repair()
        self.assertEqual([("81", "N-01", "3.75")], self.active())
        self.assertEqual(2, len(self.models()))

    def test_processing_application_card_ignores_even_matching_design_files(self):
        self.sql("UPDATE production_record SET order_type=2,processing_application_id=99; UPDATE order_main SET order_type=2")
        before = self.snapshot()
        self.repair()
        self.assertEqual(before, self.snapshot())


if __name__ == "__main__":
    unittest.main()
