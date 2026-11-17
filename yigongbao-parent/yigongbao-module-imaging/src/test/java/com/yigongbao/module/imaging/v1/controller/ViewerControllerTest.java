package com.yigongbao.module.imaging.v1.controller;

import cn.dev33.satoken.annotation.SaIgnore;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.module.imaging.v1.service.ViewerService;
import com.yigongbao.module.imaging.v1.vo.StlFileVO;
import com.yigongbao.module.order.service.OrderMainService;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ViewerControllerTest {

    private final OrderMainService orderMainService = mock(OrderMainService.class);
    private final ViewerService viewerService = mock(ViewerService.class);
    private final ViewerController controller = new ViewerController(viewerService, orderMainService);

    @Test
    void returnsOneRemarkAlongsideTheExistingFileArrayWithoutLogin() throws Exception {
        OrderMainEntity order = new OrderMainEntity();
        order.setVisualModelRemark("术前规划模型");
        when(orderMainService.getById(1L)).thenReturn(order);
        StlFileVO model = new StlFileVO();
        model.setStlName("model.stl");
        when(viewerService.getStlFileList(1L)).thenReturn(List.of(model));

        assertNotNull(ViewerController.class.getMethod("getStlList", Long.class).getAnnotation(SaIgnore.class));
        MockMvcBuilders.standaloneSetup(controller).build()
                .perform(get("/imaging/v1/stl-list").param("orderId", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].stlName").value("model.stl"))
                .andExpect(jsonPath("$.data[0].remark").doesNotExist())
                .andExpect(jsonPath("$.remark").value("术前规划模型"));
    }

    @Test
    void returnsNullRemarkForLegacyOrders() throws Exception {
        when(orderMainService.getById(1L)).thenReturn(new OrderMainEntity());

        MockMvcBuilders.standaloneSetup(controller).build()
                .perform(get("/imaging/v1/stl-list").param("orderId", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.remark", nullValue()));
    }
}
