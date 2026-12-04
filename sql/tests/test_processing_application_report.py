"""Run the read-only audit report against legacy recovery edge cases."""
import sqlite3
import unittest
from pathlib import Path


class ProcessingApplicationReportTest(unittest.TestCase):
    def test_recovery_candidates_match_the_print_process_and_active_pieces(self):
        with sqlite3.connect(":memory:") as db:
            db.create_collation("utf8mb4_bin", lambda a, b: (a > b) - (a < b))
            db.executescript("""
                CREATE TABLE order_main(id, public_order_code, status, order_type, needs_physical_delivery, is_deleted);
                CREATE TABLE design_package(id, order_id, batch_id, is_deleted);
                CREATE TABLE design_package_batch(id, order_id, status, is_deleted);
                CREATE TABLE design_processing_application(id, package_id, order_id, status, archived_document_id, is_deleted);
                CREATE TABLE design_product(order_id,package_id, is_deleted);
                CREATE TABLE design_instruction(order_id,package_id, is_deleted);
                CREATE TABLE design_drawing(order_id,package_id, is_deleted);
                CREATE TABLE production_record(id, design_package_id, order_id, order_type, processing_application_id, status, print_finish_time, processing_center_id, is_deleted);
                CREATE TABLE production_process(production_record_id, process_type, status, end_time, is_deleted);
                CREATE TABLE production_product(production_record_id, status, is_deleted);
                INSERT INTO order_main VALUES(1,'example',3030,2,1,0);
                INSERT INTO design_package VALUES(1,1,NULL,0);
            """)
            # End time, card finish time and piece statuses vary independently.
            cases = [
                ("completed", "end", None, ["cancelled", "in_process"], 41, "可逐卡补转质检"),
                ("completed", None, "end", ["in_process"], 41, "历史在制"),
                ("pending", "end", "end", ["in_process"], 41, "历史在制"),
                ("completed", "end", "end", ["in_process", "pending"], 41, "核实生产件状态"),
                ("completed", "end", "end", ["cancelled"], 41, "核实生产件状态"),
                ("completed", "end", "end", [], 41, "核实生产件状态"),
                ("COMPLETED", "end", "end", ["in_process"], 41, "历史在制"),
                ("completed", "end", "end", ["in_process"], None, "核实认领中心"),
            ]
            for i, (status, end, finish, pieces, center, _) in enumerate(cases, start=1):
                db.execute("INSERT INTO production_record VALUES(?,1,1,2,NULL,3030,?,?,0)", (i, finish, center))
                db.execute("INSERT INTO production_process VALUES(?,'print',?,?,0)", (i, status, end))
                db.executemany("INSERT INTO production_product VALUES(?,?,0)", [(i, p) for p in pieces])
            report = Path(__file__).resolve().parents[1] / "report-processing-application-orders.sql"
            rows = db.execute(report.read_text(encoding="utf-8")).fetchall()
            self.assertEqual(len(cases), len(rows))
            for row, case in zip(rows, cases):
                with self.subTest(case=case):
                    self.assertIn(case[-1], row[-1])

            # 同单有医疗卡时，另一非医疗包仍可能尚未建卡。两种父单均按包筛选。
            db.executescript("""
                INSERT INTO order_main VALUES(2,'mixed',2030,1,1,0);
                INSERT INTO design_package VALUES(21,2,NULL,0), (22,2,NULL,0), (12,1,NULL,0);
                INSERT INTO design_product VALUES(1,12,0);
                INSERT INTO design_processing_application VALUES(9,22,2,'DRAFT',NULL,0);
                INSERT INTO design_package_batch VALUES(50,2,'CANCELLED',0), (51,2,'COMPLETED',1);
                INSERT INTO design_package VALUES(23,2,50,0), (24,2,51,0);
                INSERT INTO production_record VALUES(901,21,2,1,NULL,2030,NULL,NULL,0);
            """)
            cursor = db.execute(report.read_text(encoding="utf-8"))
            columns = [c[0] for c in cursor.description]
            packages = {r[columns.index("package_id")]: r for r in cursor.fetchall()}
            self.assertEqual(set(packages), {1, 22})
            self.assertIn("核实线下交付", packages[22][columns.index("review_reason")])
            self.assertEqual("非医疗器械", packages[22][columns.index("package_business_branch")])
            db.execute("INSERT INTO design_product VALUES(2,22,0)")
            conflict = next(r for r in db.execute(report.read_text(encoding="utf-8")) if r[columns.index("package_id")] == 22)
            self.assertEqual("关联冲突", conflict[columns.index("package_business_branch")])
            self.assertIn("需核对", conflict[columns.index("review_reason")])


if __name__ == "__main__":
    unittest.main()
