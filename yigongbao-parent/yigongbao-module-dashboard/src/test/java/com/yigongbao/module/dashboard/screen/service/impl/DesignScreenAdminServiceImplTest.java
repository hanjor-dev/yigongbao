package com.yigongbao.module.dashboard.screen.service.impl;

import com.yigongbao.module.dashboard.screen.dto.ErrorRecordDTO;
import com.yigongbao.module.dashboard.screen.entity.DesignScreenErrorRecordEntity;
import com.yigongbao.module.dashboard.screen.mapper.DesignScreenErrorRecordMapper;
import com.yigongbao.module.dashboard.screen.mapper.DesignScreenNoticeMapper;
import com.yigongbao.module.dashboard.screen.mapper.DesignScreenQueryMapper;
import com.yigongbao.module.dashboard.screen.mapper.DesignScreenVideoMapper;
import com.yigongbao.module.dashboard.screen.vo.DesignScreenAdminVO;
import com.yigongbao.module.order.mapper.OrderMainMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DesignScreenAdminServiceImplTest {

    @Mock
    private DesignScreenErrorRecordMapper errorRecordMapper;
    @Mock
    private DesignScreenNoticeMapper noticeMapper;
    @Mock
    private DesignScreenVideoMapper videoMapper;
    @Mock
    private OrderMainMapper orderMainMapper;
    @Mock
    private DesignScreenQueryMapper queryMapper;

    @InjectMocks
    private DesignScreenAdminServiceImpl adminService;

    @Test
    void createErrorRecord_normalizesNegativeDeductPointsAndSetsMonth() {
        ErrorRecordDTO.Save dto = new ErrorRecordDTO.Save();
        dto.setOccurTime(LocalDateTime.of(2026, 12, 5, 14, 30, 0));
        dto.setDesignerName("张三");
        dto.setErrorType("尺寸偏差");
        dto.setErrorDesc("超出公差");
        dto.setErrorLevel("一般");
        dto.setDeductPoints(new BigDecimal("-3"));

        when(errorRecordMapper.insert(any(DesignScreenErrorRecordEntity.class))).thenAnswer(inv -> {
            DesignScreenErrorRecordEntity e = inv.getArgument(0);
            e.setId(99L);
            return 1;
        });

        Long id = adminService.createErrorRecord(dto, 1L, "李主管");
        assertEquals(99L, id);

        ArgumentCaptor<DesignScreenErrorRecordEntity> captor = ArgumentCaptor.forClass(DesignScreenErrorRecordEntity.class);
        verify(errorRecordMapper).insert(captor.capture());
        DesignScreenErrorRecordEntity saved = captor.getValue();
        assertEquals("2026-12", saved.getOccurMonth());
        assertEquals(new BigDecimal("3.00"), saved.getDeductPoints());
        assertEquals("李主管", saved.getRecorderName());
    }

    @Test
    void templateAndImportExcel_roundTripSucceeds() {
        byte[] templateBytes = adminService.buildErrorRecordTemplate();
        assertNotNull(templateBytes);
        assertTrue(templateBytes.length > 0);

        when(errorRecordMapper.insert(any(DesignScreenErrorRecordEntity.class))).thenReturn(1);

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "template.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                templateBytes);

        DesignScreenAdminVO.ImportResult result = adminService.importErrorRecordsExcel(file, 1L, "李主管");
        assertEquals(1, result.getTotalRows());
        assertEquals(1, result.getSuccessCount());
        assertEquals(0, result.getFailCount());
        assertTrue(result.getErrors().isEmpty());
    }
}
