"""Run against an isolated MySQL 8 instance via YGB_REPAIR_MYSQL_PORT."""
import os
import unittest
import uuid
from pathlib import Path

from test_production_merged_products import mysql


ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "update_deploy_sql/repair-order-codes-before-20261214-2130.sql"
PROC = "ygb_cutover_20261214"


def joye(n):
    suffix = str(n)
    letter = "ABCDEFGHJKMNPQRSTUVWXYZ"[int("2612" + suffix) % 23]
    return "JOYE2612" + letter + suffix


@unittest.skipUnless(os.getenv("YGB_REPAIR_MYSQL_PORT"), "requires isolated MySQL 8")
class Cutover(unittest.TestCase):
    def sql(self, statement):
        return mysql(statement, self.db)

    def setUp(self):
        self.db = "ygb_cutover_it_" + uuid.uuid4().hex[:12]
        mysql(f"CREATE DATABASE {self.db} CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci")
        self.addCleanup(mysql, f"DROP DATABASE {self.db}")
        self.sql((ROOT / "sql/ddl.sql").read_text(encoding="utf-8"))
        self.old = joye(583672)
        self.new = joye(583673)
        self.real = "20261214000001"
        self.sql(f"""
            INSERT INTO order_main(id,order_code,public_order_code,create_time,order_type,business_type,org_id,is_deleted)
            VALUES (1,'{self.real}','{self.old}','2026-12-14 21:29:59',1,'11.2',1,0),
                   (2,'20261214000002','{self.new}','2026-12-14 21:30:00',1,'11.2',1,0),
                   (3,'20261214000003','{joye(583674)}','2026-12-14 21:30:01',1,'11.2',1,0),
                   (4,'20261214000004','{joye(583675)}','2026-12-12',1,'11.2',1,1);
            INSERT INTO design_package(id,order_id,order_code,package_code,package_seq,file_id,file_name,create_time)
            VALUES (10,1,'{self.real}','{self.old}-007',7,'zip','{self.old}-007.zip','2026-12-15'),
                   (11,2,'20261214000002','{self.new}-1',1,'other','{self.new}-1.zip','2026-12-15'),
                   (12,1,'{self.real}','{self.real}-2',2,'orig','原名.zip','2026-12-01');
            INSERT INTO file_detail(id,url,original_filename,object_type,object_id)
            VALUES ('zip','/keep/{self.old}.zip','{self.old}-007.zip','10.4',NULL),
                   ('qr','/keep.png','qr_{self.old}.png','10.21','1');
            INSERT INTO design_package_file(id,package_id,file_name,file_path)
            VALUES (20,10,'模型_{self.old}.stl','{self.old}/模型.stl');
            INSERT INTO design_product(id,order_id,package_id,product_id,spec_id,quantity,create_time,update_time)
            VALUES (30,1,10,1,1,1,'2026-12-15','2026-12-15');
            INSERT INTO design_product_file(id,design_product_id,package_file_id,package_file_name,sort_order,create_time,update_time)
            VALUES (40,30,20,'模型_{self.old}.stl',1,'2026-12-15','2026-12-15');
            INSERT INTO design_processing_application(id,order_id,package_id,revision,status,header_snapshot)
            VALUES (50,1,10,1,'DRAFT',JSON_OBJECT('orderCode','{self.old}','orgName','原文'));
            INSERT INTO design_processing_application_item(id,application_id,sort_order,package_file_id,file_name)
            VALUES (60,50,1,20,'模型_{self.old}.stl');
            INSERT INTO production_record(id,record_no,order_id,order_code,order_type,design_package_id,design_package_code,
                product_id,production_batch_no,status,is_deleted)
            VALUES (70,'card',1,'{self.real}',1,10,'{self.old}-007',9,'batch',2030,1);
            INSERT INTO production_product(id,production_record_id,print_file_id,file_name,product_name,status)
            VALUES (80,70,20,'模型_{self.old}.stl','成品','pending');
            INSERT INTO production_product_model(production_product_id,design_product_id,print_file_id,file_name,sort_order)
            VALUES (80,30,20,'模型_{self.old}.stl',1);
            INSERT INTO notification_message(message_type,category,title,content,biz_type,biz_id,receiver_id)
            VALUES ('MESSAGE','ORDER','订单',JSON_OBJECT('fields',JSON_ARRAY(JSON_OBJECT('key','orderCode','value','{self.old}'))),'ORDER',1,1);
        """)

    def snapshot(self):
        return [self.sql(f"SELECT * FROM {t} ORDER BY 1,2") for t in (
            "order_main", "design_package", "design_package_file", "file_detail", "production_record",
            "production_product", "production_product_model", "design_product_file",
            "design_processing_application", "design_processing_application_item")]

    def run_mode(self, mode, token):
        return self.sql(f"CALL {PROC}('{mode}','{token}');")[-1][0]

    def preview(self):
        # Install the procedure without running the file's default entry point.
        setup, _ = SCRIPT.read_text(encoding="utf-8").rsplit(f"CALL {PROC}(", 1)
        results = self.sql(setup + f"CALL {PROC}('PREVIEW',NULL);")
        receipt = results[-1]
        self.assertEqual(("1","0","0"),results[-2])
        self.assertEqual("PREVIEW", receipt[0])
        self.assertEqual(f"CALL {PROC}('APPLY','{receipt[1]}');",receipt[-1])
        return receipt[1]

    def test_whole_script_applies_once_and_returns_rollback(self):
        before = self.snapshot()
        script = SCRIPT.read_text(encoding="utf-8")
        receipt = self.sql(script)[-1]
        self.assertEqual("APPLIED", receipt[0])
        self.assertEqual("2", receipt[2])
        self.assertEqual([(self.real,), (self.new,)], self.sql(
            "SELECT public_order_code FROM order_main WHERE id IN (1,2) ORDER BY id"))
        self.assertEqual([(receipt[3],)], self.sql("SELECT COUNT(*) FROM ygb_code_20261214_backup"))
        after = self.snapshot()
        self.assertEqual("ALREADY_APPLIED", self.sql(script)[-1][0])
        self.assertEqual(after, self.snapshot())
        self.assertEqual("ROLLED_BACK", self.sql(receipt[-1])[-1][0])
        self.assertEqual(before, self.snapshot())

    def test_direct_run_after_previous_preview_and_write_failure(self):
        self.preview()
        before = self.snapshot()
        script = SCRIPT.read_text(encoding="utf-8")
        self.sql("ALTER TABLE order_main ADD CONSTRAINT fail_direct CHECK (public_order_code<>order_code)")
        with self.assertRaisesRegex(RuntimeError, "fail_direct"):
            self.sql(script)
        self.assertEqual(before, self.snapshot())
        for table in ("ygb_code_20261214_backup", "ygb_code_20261214_run"):
            self.assertEqual([("0",)], self.sql(f"SELECT COUNT(*) FROM {table}"))
        self.sql("ALTER TABLE order_main DROP CHECK fail_direct")
        self.assertEqual("APPLIED", self.sql(script)[-1][0])

    def test_scope_names_json_and_reversal(self):
        before = self.snapshot()
        token = self.preview()
        self.assertEqual(before, self.snapshot())
        self.assertEqual("APPLIED", self.run_mode("APPLY", token))
        self.assertEqual([self.real,self.new,joye(583674),"20261214000004"],
                         [r[0] for r in self.sql("SELECT public_order_code FROM order_main ORDER BY id")])
        self.assertEqual([(self.real+"-007",self.real+"-007.zip")],
                         self.sql("SELECT package_code,file_name FROM design_package WHERE id=10"))
        self.assertEqual([(self.real+"-007",)], self.sql("SELECT design_package_code FROM production_record"))
        self.assertEqual([(self.real+"/模型.stl",)], self.sql("SELECT file_path FROM design_package_file"))
        self.assertEqual([(self.new+"-1.zip",)],self.sql("SELECT file_name FROM design_package WHERE id=11"))
        self.assertEqual([("原名.zip",)],self.sql("SELECT file_name FROM design_package WHERE id=12"))
        self.assertEqual([(self.real,"原文")], self.sql(
            "SELECT header_snapshot->>'$.orderCode',header_snapshot->>'$.orgName' FROM design_processing_application"))
        self.assertEqual([(self.real+"-007.zip","/keep/"+self.old+".zip")],
                         self.sql("SELECT original_filename,url FROM file_detail WHERE id='zip'"))
        self.assertEqual([("qr_"+self.real+".png",)], self.sql("SELECT original_filename FROM file_detail WHERE id='qr'"))
        for table, field in [("design_package_file","file_name"),("production_product","file_name"),
                             ("production_product_model","file_name"),("design_product_file","package_file_name"),
                             ("design_processing_application_item","file_name")]:
            self.assertEqual([("模型_"+self.real+".stl",)],self.sql(f"SELECT {field} FROM {table}"))
        after = self.snapshot()
        self.assertEqual("ALREADY_APPLIED", self.run_mode("APPLY",token))
        self.assertEqual(after, self.snapshot())
        self.assertEqual("ROLLED_BACK", self.run_mode("ROLLBACK",token))
        self.assertEqual(before, self.snapshot())

    def test_bad_dates_wrong_order_and_prefix_are_blocked(self):
        self.sql("UPDATE order_main SET create_time=NULL WHERE id=3")
        with self.assertRaisesRegex(RuntimeError, "Missing time"):
            self.preview()
        self.sql("UPDATE order_main SET create_time='2026-12-15' WHERE id=3")
        self.sql("UPDATE production_record SET design_package_id=11 WHERE id=70")
        with self.assertRaisesRegex(RuntimeError, "Production package"):
            self.preview()
        self.sql("UPDATE production_record SET design_package_id=10 WHERE id=70")
        self.sql(f"UPDATE design_package SET package_code='{self.new}-007' WHERE id=10")
        with self.assertRaisesRegex(RuntimeError, "package prefix"):
            self.preview()

    def test_tampered_backup_and_wrong_token(self):
        token = self.preview()
        with self.assertRaisesRegex(RuntimeError, "stale preview"):
            self.run_mode("APPLY","wrong")
        self.run_mode("APPLY",token)
        self.sql("UPDATE ygb_code_20261214_backup SET old_value='edited' WHERE field_name='design_package.file_name'")
        before = self.snapshot()
        with self.assertRaisesRegex(RuntimeError, "backup changed"):
            self.run_mode("ROLLBACK",token)
        self.assertEqual(before,self.snapshot())

    def test_stale_plan_and_changed_rollback_target(self):
        token = self.preview()
        self.sql("UPDATE design_package SET file_name='改名.zip' WHERE id=10")
        with self.assertRaises(RuntimeError):
            self.run_mode("APPLY",token)
        token = self.preview()
        self.run_mode("APPLY",token)
        self.sql("UPDATE production_product_model SET file_name='other.stl'")
        before = self.snapshot()
        with self.assertRaises(RuntimeError):
            self.run_mode("ROLLBACK",token)
        self.assertEqual(before,self.snapshot())

    def test_ambiguous_file_and_invalid_header(self):
        self.sql("UPDATE design_package SET file_id='zip' WHERE id=11")
        with self.assertRaisesRegex(RuntimeError, "file"):
            self.preview()
        self.sql("UPDATE design_package SET file_id='other' WHERE id=11")
        self.sql("UPDATE design_processing_application SET header_snapshot=JSON_OBJECT('orderCode','unknown')")
        with self.assertRaisesRegex(RuntimeError, "header"):
            self.preview()

    def test_rollback_on_write_failure(self):
        token = self.preview()
        before = self.snapshot()
        self.sql("ALTER TABLE order_main ADD CONSTRAINT fail_write CHECK (public_order_code<>order_code)")
        with self.assertRaisesRegex(RuntimeError, "fail_write"):
            self.run_mode("APPLY",token)
        self.assertEqual(before,self.snapshot())
        self.sql("ALTER TABLE order_main DROP CHECK fail_write")
        self.assertEqual("APPLIED",self.run_mode("APPLY",token))
