package com.yigongbao.module.system.org.service.impl;

import com.yigongbao.common.constant.StatusConstants;
import com.yigongbao.module.system.org.entity.OrgEntity;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;

/** 机构导出工作表。写入时累计列宽，使已刷入磁盘的行也参与宽度计算。 */
final class OrgExportSheet {
    private record Column(String title, int minWidth, int maxWidth) {}

    private static final Column[] COLUMNS = {
            new Column("机构名称", 32, 64), new Column("机构编码", 17, 30),
            new Column("机构类型", 14, 24), new Column("地区", 16, 32),
            new Column("联系人", 12, 24), new Column("联系电话", 18, 30),
            new Column("邮箱", 24, 48), new Column("状态", 10, 14),
            new Column("创建时间", 24, 24)
    };
    private final Sheet sheet;
    private final CellStyle textStyle;
    private final CellStyle dateStyle;
    private final int[] widths = new int[COLUMNS.length];
    private int nextRow = 1;

    OrgExportSheet(Sheet sheet) {
        this.sheet = sheet;
        Workbook workbook = sheet.getWorkbook();
        Font headingFont = workbook.createFont();
        headingFont.setBold(true);
        headingFont.setColor(IndexedColors.WHITE.getIndex());
        CellStyle heading = workbook.createCellStyle();
        heading.setFont(headingFont);
        heading.setFillForegroundColor(IndexedColors.DARK_TEAL.getIndex());
        heading.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        heading.setAlignment(HorizontalAlignment.LEFT);
        heading.setVerticalAlignment(VerticalAlignment.CENTER);
        heading.setIndention((short) 1);

        textStyle = workbook.createCellStyle();
        textStyle.setVerticalAlignment(VerticalAlignment.CENTER);
        textStyle.setWrapText(true);
        dateStyle = workbook.createCellStyle();
        dateStyle.setVerticalAlignment(VerticalAlignment.CENTER);
        dateStyle.setDataFormat(workbook.createDataFormat().getFormat("yyyy-mm-dd hh:mm:ss"));

        sheet.createFreezePane(1, 1);
        sheet.setDefaultRowHeightInPoints(20);
        Row header = sheet.createRow(0);
        header.setHeightInPoints(28);
        for (int i = 0; i < COLUMNS.length; i++) {
            Cell cell = header.createCell(i);
            cell.setCellValue(COLUMNS[i].title());
            cell.setCellStyle(heading);
            widths[i] = COLUMNS[i].minWidth();
        }
    }

    void addOrg(OrgEntity org, String typeName, String areaName) {
        Row row = sheet.createRow(nextRow++);
        String[] values = {org.getOrgName(), org.getOrgCode(), typeName, areaName, org.getContact(),
                org.getPhone(), org.getEmail(), StatusConstants.getStatusName(org.getStatus())};
        for (int i = 0; i < values.length; i++) {
            Cell cell = row.createCell(i);
            cell.setCellStyle(textStyle);
            String value = values[i];
            if (value != null) {
                cell.setCellValue(value);
                // 中文按双字符宽度估算，额外留白避免内容紧贴列边缘。
                int width = value.codePoints().map(ch -> ch < 128 ? 1 : 2).sum() + 3;
                widths[i] = Math.max(widths[i], Math.min(width, COLUMNS[i].maxWidth()));
            }
        }

        Cell date = row.createCell(values.length);
        date.setCellStyle(dateStyle);
        if (org.getCreateTime() != null) {
            date.setCellValue(org.getCreateTime());
        }
    }

    void finish() {
        for (int i = 0; i < widths.length; i++) {
            sheet.setColumnWidth(i, widths[i] * 256);
        }
        sheet.setAutoFilter(new CellRangeAddress(0, nextRow - 1, 0, COLUMNS.length - 1));
    }
}
