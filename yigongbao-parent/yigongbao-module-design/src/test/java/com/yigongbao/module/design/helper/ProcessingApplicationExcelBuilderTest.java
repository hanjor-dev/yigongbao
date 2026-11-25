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
    @ParameterizedTest @ValueSource(ints = {1, 13, 14, 99})
    void keepsTemplateAndPaginatesWithoutSampleData(int size) throws Exception {
        var header = new Header("PUBLIC-1", "机构", "地区", "提单人", LocalDate.now(), "医院", "010", "产品", "设计师", LocalDate.now());
        var items = IntStream.rangeClosed(1, size)
                .mapToObj(i -> new Item(null, (long)i, "=file" + i, "WHITE_RESIN", "白色树脂", 1, null)).toList();
        var snapshot = new ProcessingApplicationSnapshot(header, LocalDateTime.now(), "要求", "地址", items);
        var builder = new ProcessingApplicationExcelBuilder(new org.springframework.core.io.FileSystemResource(
                "../yigongbao-boot/src/main/resources/template/加工申请单.xlsx"));
        try (var wb = new XSSFWorkbook(new ByteArrayInputStream(builder.build(snapshot)))) {
            assertEquals((size + 12) / 13, wb.getNumberOfSheets());
            for (int i = 0; i < wb.getNumberOfSheets(); i++) {
                var sheet = wb.getSheetAt(i);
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
                assertNotEquals(CellType.STRING, sheet.getRow(22).getCell(7).getCellType());
            }
        }
    }
}
