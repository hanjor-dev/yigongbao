-- 医院 A 本期一张正式单，含同一项目两行、另一个项目一行。
-- 这张单从旧草稿转入，CREATE 在本期，草稿创建时间在上期。
INSERT INTO order_main
  (id, order_code, public_order_code, operator_id, hospital_id, hospital_name, doctor_id, org_id,
   status, business_type, is_urgent, create_time, is_deleted)
VALUES
  (901, 'A-1', 'PUB-A', 71, 1, '医院A', 5, 10, 1020, '11.1', 1, '2024-04-30 12:00:00', 0),
  (902, 'B-1', 'PUB-B', 71, 2, '医院B', NULL, 10, 1020, '11.1', 0, '2024-04-30 13:00:00', 0),
  (903, 'OTHER', 'PUB-OTHER', 72, 3, '医院C', 6, 20, 1020, '11.1', 0, '2024-05-01 10:00:00', 0),
  (904, 'TEST', 'PUB-TEST', 71, 1, '医院A', 5, 10, 1020, '11.2', 0, '2024-05-01 10:00:00', 0),
  (905, 'DRAFT', 'PUB-DRAFT', 71, 1, '医院A', 5, 10, 1010, NULL, 0, '2024-05-01 10:00:00', 0),
  (906, 'DELETED', 'PUB-DELETED', 71, 1, '医院A', 5, 10, 1020, NULL, 0, '2024-05-01 10:00:00', 1),
  (907, 'CANCEL', 'PUB-CANCEL', 71, NULL, NULL, NULL, 10, 9010, NULL, 0, '2024-05-01 10:00:00', 0),
  (908, 'NEXT', 'PUB-NEXT', 71, 1, '医院A', 5, 10, 1020, NULL, 0, '2024-05-02 00:00:00', 0);

INSERT INTO order_flow_status_history (order_id, action, create_time)
VALUES (901, 'CREATE', '2024-05-01 00:00:00');

INSERT INTO order_item (order_id, project_id, project_name, body_part_id, body_part_name, is_deleted)
VALUES (901, 1, '项目一', 10, '部位一', 0),
       (901, 1, '项目一', 10, '部位一', 0),
       (901, 2, '项目二', 20, '部位二', 0),
       (901, 1, '项目一', 20, '部位二', 1),
       (903, 1, '项目一', 10, '部位一', 0);
