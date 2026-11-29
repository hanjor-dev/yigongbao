package com.yigongbao.module.production.listener;

import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.module.basic.file.service.FileService;
import com.yigongbao.module.basic.file.vo.FileVO;
import com.yigongbao.module.basic.product.service.ProductService;
import com.yigongbao.module.design.controller.ProcessingApplicationController;
import com.yigongbao.module.design.mapper.DesignPackageMapper;
import com.yigongbao.module.design.mapper.DesignPackageFileMapper;
import com.yigongbao.module.design.service.DesignProductFileService;
import com.yigongbao.module.design.service.impl.ProcessingPackageData;
import com.yigongbao.module.order.mapper.OrderMainMapper;
import com.yigongbao.module.design.dto.ProcessingApplicationSaveDTO;
import com.yigongbao.module.design.helper.DesignQueryHelper;
import com.yigongbao.module.design.helper.PackageProductionQualifications;
import com.yigongbao.module.design.helper.ProcessingApplicationExcelBuilder;
import com.yigongbao.module.design.service.ProcessingApplicationService;
import com.yigongbao.module.design.service.impl.ProcessingApplicationServiceImpl;
import com.yigongbao.module.order.service.OrderCancelApplyService;
import com.yigongbao.module.system.config.service.ConfigService;
import com.yigongbao.module.system.dict.service.DictService;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.*;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringJUnitConfig({ProcessingApplicationCardMySqlTest.Config.class, ProcessingApplicationSaveMySqlTest.Config.class})
@EnabledIfEnvironmentVariable(named = "YGB_PRODUCTION_IT_URL", matches = "jdbc:mysql://(127\\.0\\.0\\.1|localhost):[0-9]+/ygb_production_it_[A-Za-z0-9_]+")
class ProcessingApplicationSaveMySqlTest {
    @TestConfiguration
    @Import({ProcessingPackageData.class, ProcessingApplicationServiceImpl.class, ProcessingApplicationController.class, PackageProductionQualifications.class})
    @ComponentScan(basePackageClasses = ProcessingApplicationServiceImpl.class, useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*\\.(ProcessingApplicationDocuments|ProcessingModelFormats)"))
    static class Config {
        @Bean ObjectMapper json() { return new ObjectMapper().findAndRegisterModules(); }
        @Bean ProcessingApplicationExcelBuilder excel() {
            return new ProcessingApplicationExcelBuilder(new FileSystemResource("../yigongbao-boot/src/main/resources/template/加工申请单.xlsx"));
        }
    }

    @Autowired DesignCompletedListener production;
    @Autowired ProcessingApplicationController controller;
    @Autowired ProcessingApplicationService applications;
    @Autowired JdbcTemplate jdbc;
    @Autowired OrderMainMapper orders;
    @Autowired DesignPackageMapper packages;
    @Autowired DesignPackageFileMapper packageFiles;
    @Autowired ProcessingPackageData packageData;
    @MockBean DesignProductFileService legacyDesignFiles;
    @Autowired ObjectMapper json;
    @MockBean FileService files;
    @MockBean DesignQueryHelper access;
    @MockBean ProductService catalog;
    @MockBean OrderCancelApplyService cancellations;
    @MockBean DictService dictionaries;
    @MockBean ConfigService config;

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "2026-12-05 10:00")
    void fileFailureRollsBackFirstSaveAndEachRevisionUsesCurrentOrderDelivery(String initialDelivery) throws Exception {
        long id = ThreadLocalRandom.current().nextLong(100000000000L, 999999999999L);
        jdbc.update("INSERT INTO order_main(id,order_code,public_order_code,order_type,business_type,org_id,designer_id,status,needs_physical_delivery,is_postal,expected_delivery_date,postal_address) "
                + "VALUES (?,?,?,2,'11.2',1,8,2020,1,1,?,'订单原地址')", id, "QA-" + id, String.valueOf(id), initialDelivery);
        jdbc.update("INSERT INTO design_package(id,order_id,order_code,package_code,package_seq,file_id) VALUES (?,?,?,?,1,'qa-package')",
                id, id, "QA-" + id, "PK-" + id);
        jdbc.update("INSERT INTO design_package_file(id,package_id,file_name,file_ext) VALUES (?,?,'part.stl','stl')", id, id);
        when(access.getCurrentUserId()).thenReturn(8L);
        var product = new com.yigongbao.module.basic.product.vo.ProductVO();
        product.setId(71L);
        product.setProductName("加工模型");
        product.setCategory("17.1");
        product.setCategoryName("模型");
        product.setSpecs(List.of());
        when(catalog.listAllWithSpecs()).thenReturn(List.of(product));
        var form = json.readValue("""
                {"expectedRevision":0,"processingRequirements":"打磨","items":[{"packageFileId":%d,"productCategory":"17.1","productId":71,"groupKey":"a","materialCode":"PROCESS_PLA","colorCode":"PROCESS_WHITE","quantity":2}]}
                """.formatted(id), ProcessingApplicationSaveDTO.class);
        var session = mock(SaSession.class);
        when(session.get("permissions")).thenReturn(List.of("design:ProcessingApplicationEdit","design:ProcessingApplicationView"));
        try (var auth = mockStatic(StpUtil.class)) {
            auth.when(StpUtil::getSession).thenReturn(session);
            var file = new FileVO();
            file.setId("file-a");
            when(files.getById(anyString())).thenReturn(file);
            when(files.uploadTransactionalBytes(any(), anyString(), anyString()))
                    .thenThrow(new BusinessException("模拟文件存储失败")).thenReturn(file);

            var error = assertThrows(BusinessException.class, () -> controller.save(id, id, null, form));
            assertEquals("模拟文件存储失败", error.getMessage());
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM design_processing_application WHERE package_id=?", Integer.class, id));

            var saved = controller.save(id, id, null, form).getData();
            var first = saved.document();
            assertNotNull(first);
            var pkg = packages.selectById(id);
            var order = orders.selectById(id);
            assertFalse(first.confirmed());
            var models = Map.of(id, List.of(packageFiles.selectById(id)));
            when(files.listByIds(List.of("file-a"))).thenReturn(List.of(file));
            var draft = packageData.summaries(order, List.of(pkg), models, true).get(id);
            assertEquals(first.documentId(), draft.document().documentId());
            assertFalse(draft.complete());
            assertNull(packageData.summaries(order, List.of(pkg), models, false).get(id).document());
            assertThrows(BusinessException.class, () -> applications.archiveForCompletion(order, pkg));
            assertTrue(applications.confirm(id, id, null, first.documentId(), saved.revision()).confirmed());
            assertTrue(applications.confirm(id, id, null, first.documentId(), saved.revision()).confirmed());
            var line = saved.items().getFirst();
            assertNull(line.specId());
            if (initialDelivery != null) {
                jdbc.update("UPDATE design_processing_application_item SET spec_id=72,spec_name='历史型' WHERE id=?", line.id());
            }
            var unchanged = new ProcessingApplicationSaveDTO(saved.revision(), null, form.processingRequirements(), null,
                    List.of(new ProcessingApplicationSaveDTO.Item(line.id(), id, line.materialCode(), 2, null,
                            line.groupKey(), line.productCategory(), line.productId(), null, line.colorCode())));
            var replay = controller.save(id, id, null, unchanged).getData();
            assertEquals(saved.revision(), replay.revision());
            assertEquals(first.documentId(), replay.document().documentId());
            assertTrue(replay.document().confirmed());
            assertEquals(initialDelivery == null ? null : 72L, replay.items().getFirst().specId());

            jdbc.update("UPDATE order_main SET expected_delivery_date='2026-12-06 11:30:00', postal_address='订单新地址' WHERE id=?", id);
            var latest = applications.document(id, id, null, saved.revision());
            assertTrue(latest.revision() > saved.revision());
            assertFalse(latest.confirmed());
            var beforeConfirmation = packageData.summaries(orders.selectById(id), List.of(pkg), models, true).get(id);
            assertEquals(latest.documentId(), beforeConfirmation.document().documentId());
            assertFalse(beforeConfirmation.complete());
            var updatedOrder = orders.selectById(id);
            assertThrows(BusinessException.class, () -> applications.confirm(id, id, null, first.documentId(), latest.revision()));
            assertThrows(BusinessException.class, () -> applications.archiveForCompletion(updatedOrder, pkg));
            applications.confirm(id, id, null, latest.documentId(), latest.revision());
            assertTrue(packageData.summaries(updatedOrder, List.of(pkg), models, true).get(id).complete());
            applications.archiveForCompletion(updatedOrder, pkg);
            assertEquals(latest.documentId(), jdbc.queryForObject(
                    "SELECT archived_document_id FROM design_processing_application WHERE package_id=? AND status='ARCHIVED'", Long.class, id));


            production.onDesignCompleted(new com.yigongbao.common.event.DesignCompletedEvent(this, id, List.of(id)));
            var specs = jdbc.queryForList("SELECT p.spec_name FROM production_product p JOIN production_record r ON p.production_record_id=r.id WHERE r.design_package_id=?", String.class, id);
            assertEquals(2, specs.size());
            specs.forEach(name -> assertEquals(initialDelivery == null ? null : "历史型", name));

            var bytes = ArgumentCaptor.forClass(byte[].class);
            verify(files, times(3)).uploadTransactionalBytes(bytes.capture(), anyString(), anyString());
            assertDelivery(bytes.getAllValues().get(1), initialDelivery == null ? "" : initialDelivery, "订单原地址");
            assertDelivery(bytes.getAllValues().get(2), "2026-12-06 11:30", "订单新地址");
        }
    }

    private static void assertDelivery(byte[] bytes, String time, String address) throws Exception {
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            var sheet = workbook.getSheetAt(0);
            assertEquals(time, sheet.getRow(2).getCell(4).getStringCellValue());
            assertTrue(sheet.getRow(20).getCell(1).getStringCellValue().contains(address));
        }
    }
}
