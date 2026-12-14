package com.yigongbao.module.basic.rebuildProject.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.yigongbao.common.constant.CodeRuleConstants;
import com.yigongbao.common.constant.StatusConstants;
import com.yigongbao.common.enums.ErrorCodeEnum;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.module.basic.bodyPart.entity.BodyPartEntity;
import com.yigongbao.module.basic.bodyPart.service.BodyPartService;
import com.yigongbao.module.basic.code.service.CodeGeneratorService;
import com.yigongbao.module.basic.rebuildProject.convert.RebuildProjectConvert;
import com.yigongbao.module.basic.rebuildProject.dto.CreateRebuildProjectDTO;
import com.yigongbao.module.basic.rebuildProject.dto.RebuildProjectTreeDTO;
import com.yigongbao.module.basic.rebuildProject.dto.UpdateRebuildProjectDTO;
import com.yigongbao.module.basic.rebuildProject.entity.RebuildProjectEntity;
import com.yigongbao.module.basic.rebuildProject.mapper.RebuildProjectMapper;
import com.yigongbao.module.basic.rebuildProject.service.RebuildProjectService;
import com.yigongbao.module.basic.rebuildProject.vo.BodyPartProjectTreeVO;
import com.yigongbao.module.basic.rebuildProject.vo.ProjectOptionItemVO;
import com.yigongbao.module.basic.rebuildProject.vo.RebuildProjectDetailVO;
import com.yigongbao.module.basic.rebuildProject.vo.RebuildProjectVO;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import cn.hutool.core.util.StrUtil;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * 重建项目 Service 实现类
 * 处理项目相关的业务逻辑，包括CRUD、树形结构管理等
 *
 * @author hanjor
 * @date 2026-03-23
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class RebuildProjectServiceImpl extends ServiceImpl<RebuildProjectMapper, RebuildProjectEntity>
        implements RebuildProjectService {

    private final BodyPartService bodyPartService;
    private final CodeGeneratorService codeGeneratorService;

    /** 重建项目缓存（用于 getDetailById 中快速获取父项目名称） */
    private final Map<Long, String> projectNameCache = new ConcurrentHashMap<>();

    /**
     * 获取项目树形结构（按部位分组）
     *
     * @param categoryCode 项目分类编码（可选，传入则精确匹配，不传则返回全部）
     * @param keyword      项目名称关键字（可选，传入则模糊匹配）
     * @return 项目树形列表
     */
    @Override
    public List<RebuildProjectVO> listTree(String categoryCode, String keyword) {
        try {
            Map<Long, String> bodyPartNameMap = bodyPartService.list().stream()
                    .collect(Collectors.toMap(BodyPartEntity::getId, BodyPartEntity::getName));
            LambdaQueryWrapper<RebuildProjectEntity> wrapper = buildQueryWrapper(null, categoryCode, keyword);
            List<RebuildProjectEntity> allList = list(wrapper
                    .orderByAsc(RebuildProjectEntity::getSort)
                    .orderByDesc(RebuildProjectEntity::getCreateTime));
            List<RebuildProjectVO> voList = allList.stream()
                    .map(e -> toVO(e, bodyPartNameMap))
                    .collect(Collectors.toList());
            List<RebuildProjectVO> tree = buildTree(voList);
            return tree;
        } catch (Exception e) {
            log.error("获取项目树形结构异常", e);
            throw e;
        }
    }

    /**
     * 根据部位ID获取项目列表
     *
     * @param bodyPartId   部位ID
     * @param categoryCode 项目分类编码（可选，不传则返回全部）
     * @param keyword      项目名称关键字（可选，传入则模糊匹配）
     * @return 该部位下的项目树
     */
    @Override
    public List<RebuildProjectVO> listByBodyPartId(Long bodyPartId, String categoryCode, String keyword) {
        try {
            BodyPartEntity bodyPart = bodyPartService.getById(bodyPartId);
            if (bodyPart == null) {
                log.warn("部位不存在，bodyPartId={}", bodyPartId);
                throw new BusinessException(ErrorCodeEnum.BODY_PART_NOT_FOUND);
            }
            if (StrUtil.isNotBlank(categoryCode) && !bodyPartService.isCategoryAllowed(bodyPartId, categoryCode)) {
                return List.of();
            }
            Map<Long, String> bodyPartNameMap = Map.of(bodyPartId, bodyPart.getName());
            // 只查询启用状态的项目
            LambdaQueryWrapper<RebuildProjectEntity> wrapper = buildQueryWrapper(bodyPartId, categoryCode, keyword);
            wrapper.eq(RebuildProjectEntity::getStatus, StatusConstants.NORMAL);
            List<RebuildProjectEntity> allList = list(wrapper
                    .orderByAsc(RebuildProjectEntity::getSort));
            List<RebuildProjectVO> voList = allList.stream()
                    .map(e -> toVO(e, bodyPartNameMap))
                    .collect(Collectors.toList());
            List<RebuildProjectVO> tree = buildTree(voList);
            return tree;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("根据部位ID获取项目列表异常，bodyPartId={}", bodyPartId, e);
            throw e;
        }
    }

    /**
     * 获取完整部位-项目树形结构
     *
     * @param bodyPartId   部位ID（可选，传入则只返回该部位）
     * @param categoryCode 项目分类编码（可选，传入则精确匹配，不传则返回全部）
     * @param keyword      项目名称关键字（可选，传入则模糊匹配项目名称）
     * @return 按部位分组的项目树列表
     */
    @Override
    public List<BodyPartProjectTreeVO> listFullTree(String categoryCode, Long bodyPartId, String keyword) {
        try {
            // 1. 查询启用部位（可按 bodyPartId 过滤），按 sort 升序
            LambdaQueryWrapper<BodyPartEntity> partWrapper = new LambdaQueryWrapper<BodyPartEntity>()
                    .eq(BodyPartEntity::getStatus, StatusConstants.NORMAL)
                    .eq(Objects.nonNull(bodyPartId), BodyPartEntity::getId, bodyPartId)
                    .orderByAsc(BodyPartEntity::getSort);
            List<BodyPartEntity> bodyParts = bodyPartService.list(partWrapper);
            if (bodyParts.isEmpty()) {
                return new ArrayList<>();
            }
            // 2. 查询启用的重建项目（可按 categoryCode/keyword/bodyPartId 过滤），按部位+排序
            LambdaQueryWrapper<RebuildProjectEntity> wrapper = buildQueryWrapper(bodyPartId, categoryCode, keyword);
            wrapper.eq(RebuildProjectEntity::getStatus, StatusConstants.NORMAL)
                    .orderByAsc(RebuildProjectEntity::getBodyPartId)
                    .orderByAsc(RebuildProjectEntity::getSort);
            List<RebuildProjectEntity> projects = list(wrapper);
            // 3. 按 bodyPartId 分组
            Map<Long, List<RebuildProjectEntity>> projectsByPart = projects.stream()
                    .collect(Collectors.groupingBy(RebuildProjectEntity::getBodyPartId));
            // 4. 为每个部位构建项目子树，只保留有项目的部位
            List<BodyPartProjectTreeVO> result = new ArrayList<>();
            for (BodyPartEntity part : bodyParts) {
                List<RebuildProjectEntity> partProjects = projectsByPart.getOrDefault(part.getId(), new ArrayList<>());
                List<ProjectOptionItemVO> items = partProjects.stream()
                        .map(this::toOptionItemFromEntity)
                        .collect(Collectors.toList());
                // 构建项目两级树
                Map<Long, List<ProjectOptionItemVO>> childMap = items.stream()
                        .filter(i -> i.getParentId() != null && i.getParentId() > 0)
                        .collect(Collectors.groupingBy(ProjectOptionItemVO::getParentId));
                items.forEach(item -> item.setChildren(childMap.getOrDefault(item.getId(), new ArrayList<>())));
                List<ProjectOptionItemVO> roots = items.stream()
                        .filter(i -> i.getParentId() == null || i.getParentId() == 0)
                        .collect(Collectors.toList());
                if (!roots.isEmpty()) {
                    BodyPartProjectTreeVO partVO = new BodyPartProjectTreeVO();
                    partVO.setBodyPartId(part.getId());
                    partVO.setBodyPartName(part.getName());
                    partVO.setChildren(roots);
                    result.add(partVO);
                }
            }
            return result;
        } catch (Exception e) {
            log.error("获取完整部位-项目树形结构异常", e);
            throw e;
        }
    }

    /**
     * 查询项目详情
     *
     * @param id 项目ID
     * @return 项目详情
     */
    @Override
    public RebuildProjectDetailVO getDetailById(Long id) {
        try {
            RebuildProjectEntity entity = getById(id);
            if (entity == null) {
                log.warn("项目不存在，id={}", id);
                throw new BusinessException(ErrorCodeEnum.REBUILD_PROJECT_NOT_FOUND);
            }
            RebuildProjectDetailVO vo = toDetailVO(entity);
            if (entity.getBodyPartId() != null) {
                BodyPartEntity bodyPart = bodyPartService.getById(entity.getBodyPartId());
                if (bodyPart != null) {
                    vo.setBodyPartName(bodyPart.getName());
                }
            }
            // 填充父项目名称（使用缓存，消除 N+1）
            if (entity.getParentId() != null && entity.getParentId() > 0) {
                vo.setParentName(getProjectNameCache().get(entity.getParentId()));
            }
            return vo;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("查询项目详情异常，id={}", id, e);
            throw e;
        }
    }

    /**
     * 创建项目
     *
     * @param dto 创建参数
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void createProject(CreateRebuildProjectDTO dto) {
        log.info("创建项目，name={}", dto.getName());
        try {
            BodyPartEntity bodyPart = bodyPartService.getById(dto.getBodyPartId());
            if (bodyPart == null) {
                log.warn("部位不存在，bodyPartId={}", dto.getBodyPartId());
                throw new BusinessException(ErrorCodeEnum.BODY_PART_NOT_FOUND);
            }
            if (isNameExistsInParent(dto.getName(), dto.getBodyPartId())) {
                log.warn("项目名称在该部位下已存在，name={}, bodyPartId={}", dto.getName(), dto.getBodyPartId());
                throw new BusinessException(ErrorCodeEnum.REBUILD_PROJECT_NAME_EXISTS);
            }
            RebuildProjectEntity entity = RebuildProjectConvert.toEntity(dto);
            entity.setCategoryName(requireAllowedCategoryName(dto.getBodyPartId(), dto.getCategoryCode()));
            entity.setCode(codeGeneratorService.generate(CodeRuleConstants.PROJECT_NO));
            entity.setLevel(dto.getParentId() == 0 ? 1 : 2);
            entity.setStatus(Objects.requireNonNullElse(dto.getStatus(), StatusConstants.NORMAL));
            entity.setSort(Objects.requireNonNullElse(dto.getSort(), 0));
            entity.setCategoryCode(dto.getCategoryCode());
            entity.setSpecialty(dto.getSpecialty());
            save(entity);
            clearCaches();
            log.info("创建项目成功，id={}", entity.getId());
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("创建项目异常，name={}", dto.getName(), e);
            throw e;
        }
    }

    /**
     * 更新项目
     *
     * @param id  项目ID
     * @param dto 更新参数
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateProject(Long id, UpdateRebuildProjectDTO dto) {
        log.info("更新项目，id={}", id);
        try {
            RebuildProjectEntity entity = getOne(new LambdaQueryWrapper<RebuildProjectEntity>()
                    .eq(RebuildProjectEntity::getId, id).last("FOR UPDATE"));
            if (entity == null) {
                log.warn("项目不存在，id={}", id);
                throw new BusinessException(ErrorCodeEnum.REBUILD_PROJECT_NOT_FOUND);
            }
            if (isNameExistsInParentExcludingId(dto.getName(), dto.getBodyPartId(), id)) {
                log.warn("项目名称在该部位下已存在，name={}, bodyPartId={}", dto.getName(), dto.getBodyPartId());
                throw new BusinessException(ErrorCodeEnum.REBUILD_PROJECT_NAME_EXISTS);
            }
            String categoryCode = dto.getCategoryCode() == null ? entity.getCategoryCode() : dto.getCategoryCode();
            if (!Objects.equals(entity.getBodyPartId(), dto.getBodyPartId())
                    || !Objects.equals(entity.getCategoryCode(), categoryCode)
                    || (Objects.equals(dto.getStatus(), StatusConstants.NORMAL)
                        && !Objects.equals(entity.getStatus(), StatusConstants.NORMAL))) {
                entity.setCategoryName(requireAllowedCategoryName(dto.getBodyPartId(), categoryCode));
            }
            entity.setName(dto.getName());
            entity.setBodyPartId(dto.getBodyPartId());
            entity.setParentId(dto.getParentId());
            entity.setStandardPrice(dto.getStandardPrice());
            entity.setUrgentPrice(dto.getUrgentPrice());
            entity.setEstimatedHours(dto.getEstimatedHours());
            entity.setDescription(dto.getDescription());
            entity.setPoints(dto.getPoints());
            entity.setFormingRequirements(dto.getFormingRequirements());
            entity.setSort(Objects.requireNonNullElse(dto.getSort(), 0));
            entity.setStatus(Objects.requireNonNullElse(dto.getStatus(), entity.getStatus()));
            entity.setRemark(dto.getRemark());
            entity.setCategoryCode(categoryCode);
            entity.setSpecialty(dto.getSpecialty());
            updateById(entity);
            clearCaches();
            log.info("更新项目成功，id={}", id);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("更新项目异常，id={}", id, e);
            throw e;
        }
    }

    /**
     * 删除项目
     *
     * @param id 项目ID
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void removeProject(Long id) {
        log.info("删除项目，id={}", id);
        try {
            RebuildProjectEntity entity = getById(id);
            if (entity == null) {
                log.warn("项目不存在，id={}", id);
                throw new BusinessException(ErrorCodeEnum.REBUILD_PROJECT_NOT_FOUND);
            }
            if (hasChildren(id)) {
                log.warn("该项目存在子项目，id={}", id);
                throw new BusinessException(ErrorCodeEnum.DATA_HAS_CHILDREN);
            }
            // 校验该项目是否被订单明细引用，有则拒绝删除
            Long orderRefCount = baseMapper.countOrderItemReferences(id);
            if (orderRefCount != null && orderRefCount > 0) {
                log.warn("该项目已被订单引用，无法删除，id={}", id);
                throw new BusinessException(ErrorCodeEnum.DATA_HAS_CHILDREN);
            }
            removeById(id);
            clearCaches();
            log.info("删除项目成功，id={}", id);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("删除项目异常，id={}", id, e);
            throw e;
        }
    }

    /**
     * 修改项目状态
     *
     * @param id     项目ID
     * @param status 状态（0=禁用，1=正常）
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateStatus(Long id, Integer status) {
        log.info("修改项目状态，id={}, status={}", id, status);
        try {
            if (status == null || (status != StatusConstants.DISABLED && status != StatusConstants.NORMAL)) {
                log.warn("状态值不合法，status={}", status);
                throw new BusinessException(ErrorCodeEnum.PARAM_ERROR);
            }
            RebuildProjectEntity entity = getOne(new LambdaQueryWrapper<RebuildProjectEntity>()
                    .eq(RebuildProjectEntity::getId, id).last("FOR UPDATE"));
            if (entity == null) {
                log.warn("项目不存在，id={}", id);
                throw new BusinessException(ErrorCodeEnum.REBUILD_PROJECT_NOT_FOUND);
            }
            if (status == StatusConstants.NORMAL && !Objects.equals(entity.getStatus(), status)) {
                entity.setCategoryName(requireAllowedCategoryName(entity.getBodyPartId(), entity.getCategoryCode()));
            }
            entity.setStatus(status);
            updateById(entity);
            clearCaches();
            log.info("修改项目状态成功，id={}, status={}", id, status);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("修改项目状态异常，id={}", id, e);
            throw e;
        }
    }

    @Override
    public String getSpecialtyByProjectId(Long projectId) {
        if (projectId == null) {
            return null;
        }
        RebuildProjectEntity project = getById(projectId);
        return project != null ? project.getSpecialty() : null;
    }

    // ==================== 私有方法 ====================

    /**
     * 构建查询条件
     *
     * @param bodyPartId   部位ID（可选）
     * @param categoryCode 项目分类编码（可选）
     * @param keyword      项目名称关键字（可选，模糊匹配）
     * @return 查询条件
     */
    private LambdaQueryWrapper<RebuildProjectEntity> buildQueryWrapper(Long bodyPartId, String categoryCode, String keyword) {
        LambdaQueryWrapper<RebuildProjectEntity> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Objects.nonNull(bodyPartId), RebuildProjectEntity::getBodyPartId, bodyPartId)
                .eq(StrUtil.isNotBlank(categoryCode), RebuildProjectEntity::getCategoryCode, categoryCode)
                .like(StrUtil.isNotBlank(keyword), RebuildProjectEntity::getName, keyword);
        return wrapper;
    }

    private RebuildProjectVO toVO(RebuildProjectEntity entity, Map<Long, String> bodyPartNameMap) {
        if (entity == null) {
            return null;
        }
        RebuildProjectVO vo = RebuildProjectConvert.toVO(entity);
        if (bodyPartNameMap != null && entity.getBodyPartId() != null) {
            vo.setBodyPartName(bodyPartNameMap.get(entity.getBodyPartId()));
        }
        if (vo.getStatus() != null) {
            vo.setStatusName(StatusConstants.getStatusName(vo.getStatus()));
        }
        return vo;
    }

    private RebuildProjectDetailVO toDetailVO(RebuildProjectEntity entity) {
        if (entity == null) {
            return null;
        }
        RebuildProjectDetailVO vo = new RebuildProjectDetailVO();
        vo.setId(entity.getId());
        vo.setBodyPartId(entity.getBodyPartId());
        vo.setParentId(entity.getParentId());
        vo.setName(entity.getName());
        vo.setCode(entity.getCode());
        vo.setLevel(entity.getLevel());
        vo.setStandardPrice(entity.getStandardPrice());
        vo.setUrgentPrice(entity.getUrgentPrice());
        vo.setEstimatedHours(entity.getEstimatedHours());
        vo.setDescription(entity.getDescription());
        vo.setFormingRequirements(entity.getFormingRequirements());
        vo.setSort(entity.getSort());
        vo.setStatus(entity.getStatus());
        vo.setStatusName(StatusConstants.getStatusName(entity.getStatus()));
        vo.setRemark(entity.getRemark());
        vo.setCategoryCode(entity.getCategoryCode());
        vo.setCategoryName(entity.getCategoryName());
        vo.setSpecialty(entity.getSpecialty());
        vo.setCreateTime(entity.getCreateTime());
        vo.setUpdateTime(entity.getUpdateTime());
        return vo;
    }

    /**
     * 获取项目名称 Map（带本地缓存）
     *
     * @return 项目 ID -> 项目名称 Map
     */
    protected Map<Long, String> getProjectNameCache() {
        if (projectNameCache.isEmpty()) {
            list().forEach(p -> projectNameCache.put(p.getId(), p.getName()));
        }
        return projectNameCache;
    }

    private List<RebuildProjectVO> buildTree(List<RebuildProjectVO> list) {
        Map<Long, List<RebuildProjectVO>> childrenMap = list.stream()
                .filter(item -> item.getParentId() != null && item.getParentId() > 0)
                .collect(Collectors.groupingBy(RebuildProjectVO::getParentId));
        list.forEach(item -> item.setChildren(childrenMap.getOrDefault(item.getId(), new ArrayList<>())));
        return list.stream()
                .filter(item -> item.getParentId() == null || item.getParentId() == 0)
                .collect(Collectors.toList());
    }

    private ProjectOptionItemVO toOptionItemFromEntity(RebuildProjectEntity entity) {
        ProjectOptionItemVO item = new ProjectOptionItemVO();
        item.setId(entity.getId());
        item.setParentId(entity.getParentId());
        item.setName(entity.getName());
        item.setLevel(entity.getLevel());
        return item;
    }

    private boolean hasChildren(Long parentId) {
        return count(new LambdaQueryWrapper<RebuildProjectEntity>()
                .eq(RebuildProjectEntity::getParentId, parentId)) > 0;
    }

    private boolean isNameExistsInParent(String name, Long bodyPartId) {
        return count(new LambdaQueryWrapper<RebuildProjectEntity>()
                .eq(RebuildProjectEntity::getName, name)
                .eq(RebuildProjectEntity::getBodyPartId, bodyPartId)) > 0;
    }

    private boolean isNameExistsInParentExcludingId(String name, Long bodyPartId, Long excludeId) {
        return count(new LambdaQueryWrapper<RebuildProjectEntity>()
                .eq(RebuildProjectEntity::getName, name)
                .eq(RebuildProjectEntity::getBodyPartId, bodyPartId)
                .ne(RebuildProjectEntity::getId, excludeId)) > 0;
    }

    /**
     * 清空本地缓存，确保写操作后下次查询获取最新数据
     */
    private void clearCaches() {
        projectNameCache.clear();
    }

    private String requireAllowedCategoryName(Long bodyPartId, String categoryCode) {
        String categoryName = baseMapper.selectAllowedCategoryNameForUpdate(bodyPartId, categoryCode);
        if (categoryName == null) {
            throw new BusinessException(ErrorCodeEnum.INVALID_PARAMETER, "该部位未启用所选项目分类");
        }
        return categoryName;
    }

    @Override
    public String getCategoryNameByCode(String categoryCode) {
        if (StrUtil.isBlank(categoryCode)) {
            return null;
        }
        return baseMapper.selectCategoryName(categoryCode);
    }

    @Override
    public void exportProjects(HttpServletResponse response) {
        List<RebuildProjectVO> tree = listTree(null, null);
        List<RebuildProjectVO> flatList = tree.stream()
                .flatMap(parent -> {
                    List<RebuildProjectVO> list = new ArrayList<>();
                    list.add(parent);
                    if (parent.getChildren() != null) {
                        list.addAll(parent.getChildren());
                    }
                    return list.stream();
                })
                .collect(Collectors.toList());

        try (SXSSFWorkbook workbook = new SXSSFWorkbook(100)) {
            var sheet = workbook.createSheet("重建项目列表");
            String[] headers = {"项目名称", "项目编码", "所属部位", "项目分类", "层级", "积分权重", "状态"};

            Row headerRow = sheet.createRow(0);
            for (int i = 0; i < headers.length; i++) {
                headerRow.createCell(i).setCellValue(headers[i]);
                sheet.setColumnWidth(i, 4000);
            }

            for (int i = 0; i < flatList.size(); i++) {
                RebuildProjectVO vo = flatList.get(i);
                Row row = sheet.createRow(i + 1);
                row.createCell(0).setCellValue(vo.getName());
                row.createCell(1).setCellValue(vo.getCode());
                row.createCell(2).setCellValue(vo.getBodyPartName());
                row.createCell(3).setCellValue(vo.getCategoryName());
                row.createCell(4).setCellValue(vo.getLevel() == 1 ? "重建项目" : "子重建项目");
                row.createCell(5).setCellValue(vo.getPoints());
                row.createCell(6).setCellValue(vo.getStatusName());
            }

            String filename = URLEncoder.encode("重建项目.xlsx", StandardCharsets.UTF_8);
            response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
            response.setHeader("Content-Disposition", "attachment; filename=" + filename);
            workbook.write(response.getOutputStream());
            log.info("导出重建项目列表: 总数={}", flatList.size());
        } catch (IOException e) {
            log.error("导出重建项目列表失败", e);
            throw new BusinessException(ErrorCodeEnum.SERVER_ERROR);
        }
    }
}
