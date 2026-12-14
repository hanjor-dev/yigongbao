package com.yigongbao.module.imaging.service.impl;

import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.module.design.entity.DesignPackageEntity;
import com.yigongbao.module.design.entity.DesignPackageFileEntity;
import com.yigongbao.module.design.service.DesignPackageFileService;
import com.yigongbao.module.design.service.DesignPackageService;
import com.yigongbao.module.design.service.DesignScreenshotService;
import com.yigongbao.module.imaging.v1.service.impl.ViewerServiceImpl;
import com.yigongbao.module.order.service.OrderMainService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import com.yigongbao.module.imaging.v1.controller.ViewerController;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class ViewerMarkServiceTest {
    @Test
    void acceptsBothNamesOnlyForTheModelsOwnPackage() throws Exception {
        DesignPackageService packages = mock();
        DesignPackageFileService models = mock();
        OrderMainService orders = mock();
        DesignScreenshotService screenshots = mock();
        com.yigongbao.module.imaging.mapper.PartColorMapper colors = mock();
        var viewer = new ViewerServiceImpl(null, packages, models, colors, null, orders, screenshots, null);
        var order = new OrderMainEntity();
        order.setId(7L);
        order.setOrderCode("REAL");
        order.setPublicOrderCode("PUBLIC");
        var pkg = new DesignPackageEntity();
        pkg.setId(8L);
        pkg.setOrderId(7L);
        pkg.setPackageCode("REAL-002");
        pkg.setPackageSeq(2);
        var model = new DesignPackageFileEntity();
        model.setId(9L);
        model.setPackageId(8L);
        model.setFileName("REAL-femur.stl");
        model.setFileUrl("https://storage/models/9.stl");
        var color = new com.yigongbao.module.imaging.entity.PartColorEntity();
        color.setPartDetail("REAL-femur");
        color.setColorCode("255,0,0");
        when(colors.selectList(any())).thenReturn(java.util.List.of(color));
        when(packages.list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(java.util.List.of(pkg));
        when(models.list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(java.util.List.of(model));
        when(models.getById(9L)).thenReturn(model);
        when(packages.getById(8L)).thenReturn(pkg);
        when(orders.getById(7L)).thenReturn(order);
        var image = new MockMultipartFile("file", "view.png", "image/png", new byte[]{1});

        // The drawing fallback must work with package files alone, without any visual-model upload.
        MockMvcBuilders.standaloneSetup(new ViewerController(viewer, orders)).build()
                .perform(post("/imaging/v1/stl").contentType("application/json").content("{\"orderId\":7}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.list[0].stls[0].url").value("https://storage/models/9.stl"))
                .andExpect(jsonPath("$.data.list[0].stls[0].stlName").value("PUBLIC-femur.stl"));
        var group = viewer.getStlData(7L).getList().getFirst();
        assertEquals("PUBLIC-002", group.getGroupId());
        assertEquals("PUBLIC-002", group.getGroupName());
        var row = group.getStls().getFirst();
        assertEquals("PUBLIC-femur.stl", row.getStlName());
        assertEquals("255,0,0", row.getColor());
        assertEquals("https://storage/models/9.stl", row.getUrl());
        viewer.saveMark("REAL-002", "9", image);
        viewer.saveMark(group.getGroupId(), row.getId(), image);
        assertThrows(BusinessException.class, () -> viewer.saveMark("OTHER-002", "9", image));
        assertThrows(BusinessException.class, () -> viewer.saveMark("PUBLIC-002", "invalid", image));
        verify(screenshots, times(2)).saveScreenshot(7L, 8L, 9L, image);
        verifyNoMoreInteractions(screenshots);
    }
}
