ALTER TABLE order_main
    ADD COLUMN visual_model_remark VARCHAR(500) DEFAULT NULL COMMENT '可视化模型整体备注' AFTER designer_remark;
