package com.yigongbao.module.design.helper;

import com.yigongbao.common.exception.BusinessException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.format.DateTimeFormatter;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

@Component
public class ProcessingApplicationExcelBuilder {
    public static final String TEMPLATE_VERSION = "1";
    private static final int PAGE_SIZE = 13;
    private final Resource template;

    public ProcessingApplicationExcelBuilder(@Value("classpath:template/加工申请单.xlsx") Resource template) {
        this.template = template;
    }

    public byte[] build(ProcessingApplicationSnapshot snapshot) {
        int pages = Math.ceilDiv(snapshot.items().size(), PAGE_SIZE);
        try (var input = template.getInputStream(); var workbook = new XSSFWorkbook(input);
             var output = new ByteArrayOutputStream()) {
            for (int page = 1; page < pages; page++) {
                var copy = workbook.cloneSheet(0, "加工申请单-" + (page + 1));
                // POI intentionally drops pageSetup when cloning a sheet; keep the template's paper and orientation.
                copy.getCTWorksheet().setPageSetup(workbook.getSheetAt(0).getCTWorksheet().getPageSetup());
            }
            for (int page = 0; page < pages; page++) {
                var sheet = workbook.getSheetAt(page);
                fillHeader(sheet, snapshot);
                for (int offset = 0; offset < PAGE_SIZE; offset++) {
                    int index = page * PAGE_SIZE + offset;
                    if (index >= snapshot.items().size()) break;
                    var row = sheet.getRow(5 + offset);
                    var item = snapshot.items().get(index);
                    cell(row, 0).setCellValue(index + 1);
                    cell(row, 1).setCellValue(item.fileName());
                    cell(row, 5).setCellValue(item.materialName());
                    cell(row, 7).setCellValue(item.quantity());
                    cell(row, 9).setCellValue(item.remark());
                }
                workbook.setPrintArea(page, 0, 13, 0, 22);
                sheet.setFitToPage(true);
                sheet.getPrintSetup().setFitWidth((short) 1);
                sheet.getPrintSetup().setFitHeight((short) 1);
            }
            workbook.write(output);
            return output.toByteArray();
        } catch (IOException e) {
            throw new BusinessException("加工申请单 Excel 生成失败", e);
        }
    }

    private void fillHeader(XSSFSheet sheet, ProcessingApplicationSnapshot snapshot) {
        var header = snapshot.header();
        Row first = sheet.getRow(1);
        cell(first, 1).setCellValue(header.orderCode());
        cell(first, 4).setCellValue(header.orgName());
        cell(first, 7).setCellValue(header.areaName());
        cell(first, 10).setCellValue(header.operatorName());
        Row second = sheet.getRow(2);
        cell(second, 1).setCellValue(header.orderDate().toString());
        cell(second, 4).setCellValue(snapshot.deliveryTime().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")));
        cell(second, 7).setCellValue(header.hospitalName());
        cell(second, 10).setCellValue(header.operatorPhone());
        cell(sheet.getRow(19), 1).setCellValue(snapshot.processingRequirements());
        cell(sheet.getRow(20), 1).setCellValue(snapshot.postalAddress());
        cell(sheet.getRow(21), 1).setCellValue(header.productName());
        cell(sheet.getRow(21), 4).setCellValue(header.preparerName());
        cell(sheet.getRow(22), 4).setCellValue(header.preparedDate().toString());
    }

    private static Cell cell(Row row, int index) {
        return row.getCell(index, Row.MissingCellPolicy.CREATE_NULL_AS_BLANK);
    }
}
