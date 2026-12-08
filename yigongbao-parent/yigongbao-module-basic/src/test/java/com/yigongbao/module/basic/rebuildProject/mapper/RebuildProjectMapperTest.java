package com.yigongbao.module.basic.rebuildProject.mapper;

import com.yigongbao.module.basic.BasicTestApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

@SpringBootTest(classes = BasicTestApplication.class)
@ActiveProfiles("test")
class RebuildProjectMapperTest {

    @Autowired
    private RebuildProjectMapper mapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    @Transactional
    void rejectsCategoryCodeOwnedByAnotherDictionary() {
        jdbc.update("INSERT INTO sys_dict (id, parent_id, dict_code, dict_name, status, is_deleted) VALUES (8, 7, '7.1', '专业', 1, 0)");
        assertNull(mapper.selectCategoryName("7.1"));
    }

    @Test
    void selectCategoryNameSkipsInvalidRowsBeforeLimit() {
        assertEquals("导板", mapper.selectCategoryName("13.2"));
    }
}
