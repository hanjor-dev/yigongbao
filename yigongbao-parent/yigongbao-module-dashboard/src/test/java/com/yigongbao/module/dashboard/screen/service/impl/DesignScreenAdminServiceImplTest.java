package com.yigongbao.module.dashboard.screen.service.impl;

import com.yigongbao.module.dashboard.screen.dto.NoticeAndVideoDTO;
import com.yigongbao.module.dashboard.screen.entity.DesignScreenScheduleEntity;
import com.yigongbao.module.dashboard.screen.mapper.DesignScreenNoticeMapper;
import com.yigongbao.module.dashboard.screen.mapper.DesignScreenScheduleMapper;
import com.yigongbao.module.dashboard.screen.mapper.DesignScreenVideoMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DesignScreenAdminServiceImplTest {

    @Mock
    private DesignScreenScheduleMapper scheduleMapper;
    @Mock
    private DesignScreenNoticeMapper noticeMapper;
    @Mock
    private DesignScreenVideoMapper videoMapper;

    @InjectMocks
    private DesignScreenAdminServiceImpl adminService;

    @Test
    void createSchedule_normalizesTaskStatusAndTrimsFields() {
        NoticeAndVideoDTO.ScheduleSave dto = new NoticeAndVideoDTO.ScheduleSave();
        dto.setScheduleDate(LocalDate.of(2026, 12, 10));
        dto.setScheduleTime(" 09:00 ");
        dto.setDeptName(" 设计部 ");
        dto.setTaskContent(" 下颌骨导板设计评审 ");
        dto.setTaskStatus("DOING");

        when(scheduleMapper.insert(any(DesignScreenScheduleEntity.class))).thenAnswer(inv -> {
            DesignScreenScheduleEntity e = inv.getArgument(0);
            e.setId(88L);
            return 1;
        });

        Long id = adminService.createSchedule(dto);
        assertEquals(88L, id);

        ArgumentCaptor<DesignScreenScheduleEntity> captor = ArgumentCaptor.forClass(DesignScreenScheduleEntity.class);
        verify(scheduleMapper).insert(captor.capture());
        DesignScreenScheduleEntity saved = captor.getValue();
        assertEquals("09:00", saved.getScheduleTime());
        assertEquals("设计部", saved.getDeptName());
        assertEquals("下颌骨导板设计评审", saved.getTaskContent());
        assertEquals("doing", saved.getTaskStatus());
        assertEquals(1, saved.getStatus());
    }
}
