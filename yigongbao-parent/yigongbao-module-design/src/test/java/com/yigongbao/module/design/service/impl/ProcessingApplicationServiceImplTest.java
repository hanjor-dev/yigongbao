package com.yigongbao.module.design.service.impl;

import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.module.design.entity.DesignPackageFileEntity;
import com.yigongbao.module.design.vo.ProcessingApplicationVO.*;
import com.yigongbao.module.system.config.service.ConfigService;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProcessingApplicationServiceImplTest {
    @Test
    void configuredModelsAndAuxiliaryFilesHaveDifferentCoverageRequirements() {
        ConfigService config = mock();
        when(config.getConfigValue("design.package.allowed_extensions")).thenReturn(".STL, AMF,.pdf,.meta");
        when(config.getConfigValue("design.package.auxiliary_extensions")).thenReturn("pdf,.meta");
        var formats = new ProcessingModelFormats(config);
        var auxiliary = formats.auxiliaryExtensions();
        assertTrue(ProcessingModelFormats.allowedExtensions(config).contains(".amf"));
        assertTrue(auxiliary.contains(".pdf"));
        assertTrue(auxiliary.contains(".meta"));
        var model = new DesignPackageFileEntity();
        model.setFileExt("AMF");
        assertTrue(ProcessingApplicationServiceImpl.toPackageFile(model, auxiliary).productionModel());
        model.setFileExt(".meta");
        assertFalse(ProcessingApplicationServiceImpl.toPackageFile(model, auxiliary).productionModel());
    }
    private final List<PackageFile> files = List.of(
            new PackageFile(10L, "same.stl", "stl", true), new PackageFile(11L, "same.stl", "stl", true),
            new PackageFile(12L, "说明.txt", "txt", false));
    private Item line(long id, int qty) {
        return new Item(null, id, "same.stl", "WHITE_RESIN", "白色树脂", qty, null);
    }
    @Test void acceptsAnyNonemptySubsetOfPackageModelsEvenWhenNamesMatch() {
        assertDoesNotThrow(() -> validate(List.of(line(10L, 2))));
        assertDoesNotThrow(() -> validate(List.of(line(10L, 2), line(11L, 1))));
        assertThrows(BusinessException.class, () -> validate(List.of()));
        assertThrows(BusinessException.class, () -> validate(List.of(line(12L, 1))));
        assertThrows(BusinessException.class, () -> validate(List.of(line(99L, 1))));
    }
    @Test void checksWholeCardQuantityAndPostalAddress() {
        assertThrows(BusinessException.class, () -> validate(List.of(line(10L, 99), line(11L, 1))));
        assertThrows(BusinessException.class, () -> ProcessingApplicationServiceImpl.validateComplete(
                "P01", true, " ", files, List.of(line(10L, 2), line(11L, 1))));
    }
    @Test void catalogRowsAcceptProductsWithoutSpecsAndValidateMaterial() {
        var products = mock(com.yigongbao.module.basic.product.service.ProductService.class);
        var dictionaries = mock(com.yigongbao.module.system.dict.service.DictService.class);
        var product = new com.yigongbao.module.basic.product.vo.ProductVO();
        product.setId(71L);
        product.setCategory("17.1");
        product.setCategoryName("导板");
        product.setProductName("导板模型");
        product.setSpecs(List.of());
        when(products.listAllWithSpecs()).thenReturn(List.of(product));
        var catalog = new com.yigongbao.module.design.vo.PrintInfoOptionsVO();
        PrintProductCatalog.processingOptions(catalog, products, dictionaries);
        var request = selection(null, "PROCESS_WHITE");
        var item = ProcessingApplicationServiceImpl.catalogItem(request, files.getFirst(), "PROCESS_PLA", null, catalog);
        assertEquals("导板模型", item.productName());
        assertNull(item.specName());
        assertEquals("白色PLA", item.combinedMaterialName());
        assertDoesNotThrow(() -> ProcessingApplicationServiceImpl.validateComplete("P01", false,
                null, List.of(files.getFirst()), List.of(item, item)));

        assertThrows(BusinessException.class, () -> ProcessingApplicationServiceImpl.catalogItem(
                selection(72L, "PROCESS_CLEAR"), files.getFirst(), "PROCESS_PLA", null, catalog));
        var replacement = new com.yigongbao.module.design.dto.ProcessingApplicationSaveDTO.Item(
                1L, 10L, "PROCESS_PLA", 1, null, "card-a", "17.1", 73L, null, "PROCESS_WHITE");
        catalog.getProducts().getFirst().setId(73L);
        var changed = ProcessingApplicationServiceImpl.catalogItem(replacement, files.getFirst(), "PROCESS_PLA",
                grouped("card-a", 10L, 72L), catalog);
        assertNull(changed.specId());
        assertNull(changed.specName());
        catalog.setProducts(List.of());
        assertEquals(item, ProcessingApplicationServiceImpl.catalogItem(request, files.getFirst(), "PROCESS_PLA", item, catalog));
    }

    private com.yigongbao.module.design.dto.ProcessingApplicationSaveDTO.Item selection(Long spec, String color) {
        return new com.yigongbao.module.design.dto.ProcessingApplicationSaveDTO.Item(1L, 10L, "PROCESS_PLA", 1,
                null, "card-a", "17.1", 71L, spec, color);
    }

    @Test void aModelCanAppearOnMultipleCardsAndRowsOnOneCardMustAgree() {
        var original = grouped("a", 10L, 90L);
        assertThrows(BusinessException.class, () -> ProcessingApplicationServiceImpl.validateGroups(
                List.of(original, grouped("a", 10L, 90L))));
        assertDoesNotThrow(() -> ProcessingApplicationServiceImpl.validateGroups(
                List.of(original, grouped("a", 11L, 91L))));
        assertDoesNotThrow(() -> ProcessingApplicationServiceImpl.validateGroups(
                List.of(original, grouped("b", 10L, 90L), grouped("a", 11L, 90L))));
    }

    private Item grouped(String group, Long modelId, Long specId) {
        return new Item(null, modelId, "model.stl", "15.1", "树脂", 1, null,
                group, "17.1", "模型", 71L, "样件", specId, "标准", "16.1", "白色");
    }

    private void validate(List<Item> items) {
        ProcessingApplicationServiceImpl.validateComplete("P01", false, null, files, items);
    }
}
