package com.yigongbao.module.order.dto.statistics;

/** Only these server-owned identifiers can appear in the grouping SQL. */
public enum ReportDimension {
    hospital("o.hospital_id","o.hospital_name"),
    hospitalDept("o.hospital_dept_id","o.hospital_dept_name"),
    doctor("o.doctor_id","o.doctor_name"),
    area("o.area_id","o.area_name"),
    org("o.org_id","o.org_name"),
    operatorDept("o.operator_dept_id","o.operator_dept_name"),
    project("i.project_id","i.project_name"),
    bodyPart("i.body_part_id","i.body_part_name"),
    orderType("o.order_type"), businessType("o.business_type"),
    isUrgent("o.is_urgent"), needsPhysicalDelivery("o.needs_physical_delivery");

    public final String column;
    public final String label;
    ReportDimension(String column) { this(column, column); }
    ReportDimension(String column, String label) {
        this.column = column;
        this.label = label;
    }
    public boolean isItem() { return this == project || this == bodyPart; }
}
