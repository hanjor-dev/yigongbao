package com.yigongbao.module.design.helper;

import com.yigongbao.module.design.vo.ProcessingApplicationVO.*;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.io.ByteArrayInputStream;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.stream.IntStream;
import static org.junit.jupiter.api.Assertions.*;

class ProcessingApplicationExcelBuilderTest {
    @org.junit.jupiter.api.Test
    void printsLongInstructionsAndAddressAcrossContinuationPages() throws Exception {
        var header = new Header("P1", "机构", "地区", "提单人", LocalDate.now(), "医院", "010", "产品", "制表", LocalDate.now(), 0);
        String requirements = String.join("\n", IntStream.rangeClosed(1, 20).mapToObj(i -> "加工要求" + i).toList());
        String address = "收货地址".repeat(120);
        var snapshot = new ProcessingApplicationSnapshot(header, null, requirements, address,
                java.util.List.of(new Item(null, 1L, "a.stl", "WHITE_PLA", "白色PLA", 1, null)));
        var builder = new ProcessingApplicationExcelBuilder(new org.springframework.core.io.FileSystemResource(
                "../yigongbao-boot/src/main/resources/template/加工申请单.xlsx"));
        try (var wb = new XSSFWorkbook(new ByteArrayInputStream(builder.build(snapshot)))) {
            assertEquals(2, wb.getNumberOfSheets());
            var form = wb.getSheetAt(0);
            assertEquals("", form.getRow(2).getCell(4).getStringCellValue());
            assertTrue(form.getRow(19).getHeightInPoints() > 32);
            assertTrue(form.getRow(20).getHeightInPoints() > 28);
            var rest = wb.getSheetAt(1);
            StringBuilder printedRequirements = new StringBuilder(form.getRow(19).getCell(1).getStringCellValue());
            StringBuilder printedAddress = new StringBuilder(form.getRow(20).getCell(1).getStringCellValue());
            for (int i = 1; i <= rest.getLastRowNum(); i++) {
                var row = rest.getRow(i);
                StringBuilder target = row.getCell(0).getStringCellValue().equals("加工要求") ? printedRequirements : printedAddress;
                target.append(row.getCell(1).getStringCellValue());
            }
            assertEquals(requirements.replace("\n", ""), printedRequirements.toString().replace("（接续页）", "").replace("\n", ""));
            assertEquals(address, printedAddress.toString().replace("（接续页）", "").replace("\n", ""));
            assertNotNull(wb.getPrintArea(1));
            assertEquals(0, rest.getPrintSetup().getFitHeight());
        }
    }
    @ParameterizedTest @ValueSource(ints = {1, 13, 14, 99})
    void keepsTemplateAndPaginatesWithoutSampleData(int size) throws Exception {
        var header = new Header("PUBLIC-1", "机构", "浙江省", "提单人", LocalDate.now(), "长医院名称".repeat(6), "010", "产品", "设计师", LocalDate.now(), size > 13 ? 1 : 0);
        var items = IntStream.rangeClosed(1, size)
                .mapToObj(i -> new Item(null, (long)i, "=file" + i, "WHITE_RESIN", "白色树脂", 1, "旧备注")).toList();
        var snapshot = new ProcessingApplicationSnapshot(header, LocalDateTime.now(), "要求", "地址", items);
        var builder = new ProcessingApplicationExcelBuilder(new org.springframework.core.io.FileSystemResource(
                "../yigongbao-boot/src/main/resources/template/加工申请单.xlsx"));
        try (var wb = new XSSFWorkbook(new ByteArrayInputStream(builder.build(snapshot)))) {
            assertEquals((size + 12) / 13, wb.getNumberOfSheets());
            for (int i = 0; i < wb.getNumberOfSheets(); i++) {
                var sheet = wb.getSheetAt(i);
                assertEquals("浙江省", sheet.getRow(1).getCell(7).getStringCellValue());
                var hospital = sheet.getRow(2).getCell(7);
                assertEquals(header.hospitalName(), hospital.getStringCellValue());
                assertTrue(hospital.getCellStyle().getWrapText());
                assertTrue(hospital.getRow().getHeightInPoints() >= 40);
                assertEquals(11, wb.getFontAt(hospital.getCellStyle().getFontIndex()).getFontHeightInPoints());
                for (int row = 0; row < Math.min(13, size - i * 13); row++) {
                    assertEquals(size > 13 ? "加急" : "", sheet.getRow(5 + row).getCell(9).getStringCellValue());
                }
                assertEquals("机构", sheet.getRow(1).getCell(4).getStringCellValue());
                assertEquals(i * 13 + 1, sheet.getRow(5).getCell(0).getNumericCellValue());
                assertEquals(CellType.STRING, sheet.getRow(5).getCell(1).getCellType());
                assertEquals(1, sheet.getRow(5).getCell(7).getNumericCellValue());
                assertNull(sheet.getRow(0).getCell(15));
                assertTrue(wb.getPrintArea(i).endsWith("$A$1:$N$23"));
                assertEquals(org.apache.poi.ss.usermodel.PrintSetup.A4_PAPERSIZE, sheet.getPrintSetup().getPaperSize());
                assertTrue(sheet.getPrintSetup().getLandscape());
                assertTrue(sheet.getNumMergedRegions() > 60);
                assertFalse(sheet.getDataValidations().isEmpty());
                var phone = sheet.getRow(2).getCell(10);
                assertEquals("010", phone.getStringCellValue());
                assertEquals(org.apache.poi.ss.usermodel.HorizontalAlignment.LEFT, phone.getCellStyle().getAlignment());
                assertEquals(org.apache.poi.ss.usermodel.VerticalAlignment.CENTER, phone.getCellStyle().getVerticalAlignment());
                var reviewDate = sheet.getRow(22).getCell(7);
                assertTrue(org.apache.poi.ss.usermodel.DateUtil.isCellDateFormatted(reviewDate));
                assertEquals(LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")), reviewDate.getLocalDateTimeCellValue().toLocalDate());
            }
        }
    }
}
