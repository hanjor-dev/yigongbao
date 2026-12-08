package com.yigongbao.module.basic.bodyPart;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.module.basic.BasicTestApplication;
import com.yigongbao.module.basic.bodyPart.dto.CreateBodyPartDTO;
import com.yigongbao.module.basic.bodyPart.dto.UpdateBodyPartDTO;
import com.yigongbao.module.basic.bodyPart.service.BodyPartService;
import com.yigongbao.module.basic.code.service.CodeGeneratorService;
import com.yigongbao.module.basic.rebuildProject.dto.CreateRebuildProjectDTO;
import com.yigongbao.module.basic.rebuildProject.dto.UpdateRebuildProjectDTO;
import com.yigongbao.module.basic.rebuildProject.service.RebuildProjectService;
import org.junit.jupiter.api.Test;
import org.apache.ibatis.session.SqlSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(classes = BasicTestApplication.class)
@ActiveProfiles("test")
@Transactional
class BodyPartCategoryTest {
    @Autowired BodyPartService parts;
    @Autowired RebuildProjectService projects;
    @Autowired JdbcTemplate jdbc;
    @Autowired SqlSession session;
    @Autowired ObjectMapper json;
    @MockBean CodeGeneratorService generator;

    @Test
    void createRetainsCategoriesWithoutProjectsAndUpdateDistinguishesOmittedFromEmpty() throws Exception {
        CreateBodyPartDTO create = json.readValue("""
                {"name":"测试部位","allowedCategoryCodes":["13.2","13.2"]}
                """, CreateBodyPartDTO.class);
        parts.createBodyPart(create);
        var part = parts.listAll().stream().filter(p -> p.getName().equals("测试部位")).findFirst().orElseThrow();
        assertEquals(List.of("13.2"), part.getAllowedCategoryCodes());
        var change = new UpdateBodyPartDTO();
        change.setName("更名");
        parts.updateBodyPart(part.getId(), change);
        assertEquals(List.of("13.2"), parts.getDetailById(part.getId()).getAllowedCategoryCodes());
        assertTrue(parts.isCategoryAllowed(part.getId(), "13.2"));
        assertTrue(parts.listOrderCategories().isEmpty());
        change.setAllowedCategoryCodes(List.of());
        parts.updateBodyPart(part.getId(), change);
        assertFalse(parts.isCategoryAllowed(part.getId(), "13.2"));
    }

    @Test
    void orderProjectTreeShowsRenamedBodyPartWithoutRestartingService() {
        jdbc.update("INSERT INTO rebuild_body_part_category VALUES (1,'13.2')");
        jdbc.update("UPDATE rebuild_project SET category_code='13.2' WHERE id=1");
        projects.listByBodyPartId(1L, "13.2", null);
        var edit = new UpdateBodyPartDTO();
        edit.setName("部位新名称");
        edit.setAllowedCategoryCodes(List.of("13.2"));
        parts.updateBodyPart(1L, edit);
        assertEquals("部位新名称", projects.listByBodyPartId(1L, "13.2", null).getFirst().getBodyPartName());
        assertEquals("部位新名称", projects.getDetailById(1L).getBodyPartName());
    }

    @Test
    void canKeepOrRemoveDisabledConfiguredCategoryButCannotAddItAgain() {
        jdbc.update("INSERT INTO rebuild_body_part_category VALUES (1,'13.2')");
        jdbc.update("UPDATE sys_dict SET status=0 WHERE id=4");
        var edit = new UpdateBodyPartDTO();
        edit.setName("新部位名称");
        edit.setRemark("新备注");
        edit.setAllowedCategoryCodes(List.of("13.2"));
        parts.updateBodyPart(1L, edit);
        var part = parts.getDetailById(1L);
        assertEquals("新部位名称", part.getName());
        assertEquals("新备注", part.getRemark());
        assertEquals(List.of("13.2"), part.getAllowedCategoryCodes());
        assertFalse(parts.isCategoryAllowed(1L, "13.2"));
        edit.setAllowedCategoryCodes(List.of());
        parts.updateBodyPart(1L, edit);
        assertTrue(parts.getDetailById(1L).getAllowedCategoryCodes().isEmpty());
        edit.setAllowedCategoryCodes(List.of("13.2"));
        assertThrows(BusinessException.class, () -> parts.updateBodyPart(1L, edit));
    }

    @Test
    void orderOptionsRequireActivePartDictionaryRelationAndRootProject() {
        jdbc.update("INSERT INTO rebuild_body_part_category VALUES (1,'13.2'),(2,'13.2'),(3,'13.2')");
        jdbc.update("UPDATE rebuild_project SET category_code='13.2'");
        jdbc.update("UPDATE rebuild_project SET parent_id=1 WHERE id=2");
        jdbc.update("UPDATE rebuild_body_part SET status=0 WHERE id=3");
        var options = parts.listOrderCategories();
        assertEquals(1, options.size());
        assertEquals(1L, options.getFirst().bodyPartId());
        assertEquals("13.2", options.getFirst().categoryCode());
        assertEquals("导板", options.getFirst().categoryName());
        jdbc.update("UPDATE rebuild_project SET status=0 WHERE id=1");
        session.clearCache();
        assertTrue(parts.listOrderCategories().isEmpty());
        jdbc.update("UPDATE sys_dict SET status=0 WHERE id=76");
        assertFalse(parts.isCategoryAllowed(1L, "13.2"));
    }

    @Test
    void rejectsInvalidConfigurationAndDisallowedProjectWritesWhileKeepingLegacyProjectEditable() {
        var change = new UpdateBodyPartDTO();
        change.setName("测试");
        change.setAllowedCategoryCodes(List.of("7.1"));
        assertThrows(BusinessException.class, () -> parts.updateBodyPart(1L, change));

        var create = new CreateRebuildProjectDTO();
        create.setName("新项目");
        create.setParentId(0L);
        create.setBodyPartId(1L);
        create.setCategoryCode("13.2");
        assertThrows(BusinessException.class, () -> projects.createProject(create));

        jdbc.update("UPDATE rebuild_project SET category_code='13.2', category_name='原名称' WHERE id=1");
        var edit = new UpdateRebuildProjectDTO();
        edit.setBodyPartId(1L);
        edit.setParentId(0L);
        edit.setName("旧项目更名");
        edit.setCategoryCode("13.2");
        projects.updateProject(1L, edit);
        assertEquals("原名称", projects.getById(1L).getCategoryName());
        edit.setBodyPartId(2L);
        assertThrows(BusinessException.class, () -> projects.updateProject(1L, edit));
        projects.updateStatus(1L, 0);
        assertThrows(BusinessException.class, () -> projects.updateStatus(1L, 1));
        jdbc.update("INSERT INTO rebuild_body_part_category VALUES (1,'13.2')");
        session.clearCache();
        projects.updateStatus(1L, 1);
        projects.createProject(create);
        assertEquals("导板", projects.listByBodyPartId(1L, "13.2", "新项目").getFirst().getCategoryName());
        jdbc.update("DELETE FROM rebuild_body_part_category WHERE body_part_id=1");
        session.clearCache();
        assertTrue(projects.listByBodyPartId(1L, "13.2", null).isEmpty());
    }
}
