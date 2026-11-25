package com.yigongbao.module.design.service.impl;

import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.module.design.vo.ProcessingApplicationVO.*;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ProcessingApplicationServiceImplTest {
    private final List<PackageFile> files = List.of(
            new PackageFile(10L, "same.stl", "stl", true), new PackageFile(11L, "same.stl", "stl", true),
            new PackageFile(12L, "说明.txt", "txt", false));
    private Item line(long id, int qty) {
        return new Item(null, id, "same.stl", "WHITE_RESIN", "白色树脂", qty, null);
    }
    @Test void coversModelIdsEvenWhenNamesMatch() {
        var failure = assertThrows(BusinessException.class, () -> validate(List.of(line(10L, 2))));
        assertTrue(failure.getMessage().contains("same.stl"));
        assertDoesNotThrow(() -> validate(List.of(line(10L, 2), line(11L, 1))));
    }
    @Test void checksWholeCardQuantityAndPostalAddress() {
        assertThrows(BusinessException.class, () -> validate(List.of(line(10L, 99), line(11L, 1))));
        assertThrows(BusinessException.class, () -> ProcessingApplicationServiceImpl.validateComplete(
                "P01", true, LocalDateTime.now(), " ", files, List.of(line(10L, 2), line(11L, 1))));
    }
    private void validate(List<Item> items) {
        ProcessingApplicationServiceImpl.validateComplete("P01", false, LocalDateTime.now(), null, files, items);
    }
}
