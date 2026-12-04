package com.yigongbao.module.design.helper;

import com.yigongbao.common.exception.BusinessException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

@Component
public class ProcessingApplicationExcelBuilder {
    public static final String TEMPLATE_VERSION = "4";
    private static final int PAGE_SIZE = 13;
    private static final int LINES_PER_BLOCK = 6;
    private final Resource template;

    public ProcessingApplicationExcelBuilder(@Value("classpath:template/加工申请单.xlsx") Resource template) {
        this.template = template;
    }

    public byte[] build(ProcessingApplicationSnapshot snapshot) {
        int pages = Math.ceilDiv(snapshot.items().size(), PAGE_SIZE);
        try (var input = template.getInputStream(); var workbook = new XSSFWorkbook(input);
             var output = new ByteArrayOutputStream()) {
            List<String> requirements = printableLines(snapshot.processingRequirements(), 68);
            List<String> address = printableLines(snapshot.postalAddress(), 68);
            CellStyle textStyle = workbook.createCellStyle();
            textStyle.cloneStyleFrom(workbook.getSheetAt(0).getRow(19).getCell(1).getCellStyle());
            textStyle.setWrapText(true);
            for (int page = 1; page < pages; page++) {
                var copy = workbook.cloneSheet(0, "加工申请单-" + (page + 1));
                // POI intentionally drops pageSetup when cloning a sheet; keep the template's paper and orientation.
                copy.getCTWorksheet().setPageSetup(workbook.getSheetAt(0).getCTWorksheet().getPageSetup());
            }
            LocalDate reviewDate = LocalDate.now(ZoneId.of("Asia/Shanghai"));
            CellStyle phoneStyle = workbook.createCellStyle();
            phoneStyle.cloneStyleFrom(cell(workbook.getSheetAt(0).getRow(2), 10).getCellStyle());
            phoneStyle.setAlignment(HorizontalAlignment.LEFT);
            phoneStyle.setVerticalAlignment(VerticalAlignment.CENTER);
            for (int page = 0; page < pages; page++) {
                var sheet = workbook.getSheetAt(page);
                fillHeader(sheet, snapshot, phoneStyle, reviewDate);
                fillFooter(sheet.getRow(19), requirements, textStyle);
                fillFooter(sheet.getRow(20), address, textStyle);
                for (int offset = 0; offset < PAGE_SIZE; offset++) {
                    int index = page * PAGE_SIZE + offset;
                    if (index >= snapshot.items().size()) break;
                    var row = sheet.getRow(5 + offset);
                    var item = snapshot.items().get(index);
                    cell(row, 0).setCellValue(index + 1);
                    cell(row, 1).setCellValue(item.fileName());
                    cell(row, 5).setCellValue(item.combinedMaterialName());
                    cell(row, 7).setCellValue(item.quantity());
                    cell(row, 9).setCellValue(Integer.valueOf(1).equals(snapshot.header().isUrgent()) ? "加急" : "");
                }
                workbook.setPrintArea(page, 0, 13, 0, 22);
                sheet.setFitToPage(true);
                sheet.getPrintSetup().setFitWidth((short) 1);
                sheet.getPrintSetup().setFitHeight((short) 1);
            }
            if (requirements.size() > LINES_PER_BLOCK || address.size() > LINES_PER_BLOCK) {
                var first = workbook.getSheetAt(0);
                var rest = workbook.createSheet("加工说明续页");
                rest.getCTWorksheet().setPageSetup(first.getCTWorksheet().getPageSetup());
                for (int i = 0; i < 14; i++) rest.setColumnWidth(i, first.getColumnWidth(i));
                Row title = rest.createRow(0);
                rest.addMergedRegion(new CellRangeAddress(0, 0, 0, 13));
                cell(title, 0).setCellValue("加工申请单（续页）  " + snapshot.header().orderCode());
                title.setHeightInPoints(24);
                int next = writeContinuation(rest, 1, "加工要求", requirements, textStyle);
                next = writeContinuation(rest, next, "邮寄地址", address, textStyle);
                rest.setRepeatingRows(new CellRangeAddress(0, 0, -1, -1));
                workbook.setPrintArea(workbook.getSheetIndex(rest), 0, 13, 0, next - 1);
                rest.setFitToPage(true);
                rest.getPrintSetup().setFitWidth((short) 1);
                rest.getPrintSetup().setFitHeight((short) 0);
            }
            workbook.write(output);
            return output.toByteArray();
        } catch (IOException e) {
            throw new BusinessException("加工申请单 Excel 生成失败", e);
        }
    }

    private void fillHeader(XSSFSheet sheet, ProcessingApplicationSnapshot snapshot, CellStyle phoneStyle, LocalDate reviewDate) {
        var header = snapshot.header();
        Row first = sheet.getRow(1);
        cell(first, 1).setCellValue(header.orderCode());
        cell(first, 4).setCellValue(header.orgName());
        cell(first, 7).setCellValue(header.areaName());
        cell(first, 10).setCellValue(header.operatorName());
        Row second = sheet.getRow(2);
        cell(second, 1).setCellValue(header.orderDate().toString());
        cell(second, 4).setCellValue(snapshot.deliveryTime() == null ? "" : snapshot.deliveryTime().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")));
        InstructionExcelBuilder.setCellWithWrap(sheet.getWorkbook(), sheet, 2, 7, header.hospitalName());
        var hospitalStyle = cell(second, 7).getCellStyle();
        hospitalStyle.setFont(sheet.getWorkbook().getFontAt(cell(second, 10).getCellStyle().getFontIndex()));
        // H3:I3 比指令单中的医院合并格窄，按实际列宽为中文院名预留行高。
        int width = (sheet.getColumnWidth(7) + sheet.getColumnWidth(8)) / 256 - 2;
        int lines = printableLines(header.hospitalName(), Math.max(2, width)).size();
        second.setHeightInPoints(Math.max(second.getHeightInPoints(), Math.min(409, 20 * lines)));
        var phone = cell(second, 10);
        phone.setCellStyle(phoneStyle);
        phone.setCellValue(header.operatorPhone());
        cell(sheet.getRow(21), 1).setCellValue(header.productName());
        cell(sheet.getRow(21), 4).setCellValue(header.preparerName());
        cell(sheet.getRow(22), 4).setCellValue(header.preparedDate().toString());
        cell(sheet.getRow(22), 7).setCellValue(reviewDate);
    }

    // 主表和续页共用断行规则，给中文宽字符和打印字体替换留出余量。
    private static List<String> printableLines(String value, int maxWidth) {
        if (value == null) return List.of();
        var lines = new ArrayList<String>();
        for (String paragraph : value.split("\\r\\n|\\r|\\n", -1)) {
            int start = 0;
            int width = 0;
            for (int i = 0; i < paragraph.length();) {
                int cp = paragraph.codePointAt(i);
                int units = cp == '\t' ? 8 : cp < 128 ? 1 : 2;
                if (width + units > maxWidth) {
                    lines.add(paragraph.substring(start, i));
                    start = i;
                    width = 0;
                }
                width += units;
                i += Character.charCount(cp);
            }
            lines.add(paragraph.substring(start));
        }
        return lines;
    }

    private static void fillFooter(Row row, List<String> lines, CellStyle style) {
        boolean continues = lines.size() > LINES_PER_BLOCK;
        List<String> first = lines.subList(0, continues ? LINES_PER_BLOCK - 1 : lines.size());
        writeText(row, 1, String.join("\n", first) + (continues ? "\n（接续页）" : ""),
                continues ? LINES_PER_BLOCK : first.size(), style);
    }

    private static int writeContinuation(XSSFSheet sheet, int rowIndex, String label,
                                         List<String> lines, CellStyle style) {
        if (lines.size() <= LINES_PER_BLOCK) return rowIndex;
        for (int start = LINES_PER_BLOCK - 1; start < lines.size(); start += LINES_PER_BLOCK) {
            var row = sheet.createRow(rowIndex++);
            // 每个合并区域独占一行。避免长文本续页逐项扫描此前的全部区域。
            sheet.addMergedRegionUnsafe(new CellRangeAddress(row.getRowNum(), row.getRowNum(), 1, 13));
            cell(row, 0).setCellValue(label);
            var block = lines.subList(start, Math.min(start + LINES_PER_BLOCK, lines.size()));
            writeText(row, 1, String.join("\n", block), block.size(), style);
        }
        return rowIndex;
    }

    private static void writeText(Row row, int column, String text, int lines, CellStyle style) {
        var target = cell(row, column);
        target.setCellStyle(style);
        target.setCellValue(text);
        row.setHeightInPoints(Math.max(row.getHeightInPoints(), lines * 18 + 4));
    }

    private static Cell cell(Row row, int index) {
        return row.getCell(index, Row.MissingCellPolicy.CREATE_NULL_AS_BLANK);
    }
}
