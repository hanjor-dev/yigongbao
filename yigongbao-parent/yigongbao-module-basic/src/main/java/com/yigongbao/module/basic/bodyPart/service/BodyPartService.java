package com.yigongbao.module.basic.bodyPart.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.yigongbao.module.basic.bodyPart.dto.CreateBodyPartDTO;
import com.yigongbao.module.basic.bodyPart.dto.UpdateBodyPartDTO;
import com.yigongbao.module.basic.bodyPart.entity.BodyPartEntity;
import com.yigongbao.module.basic.bodyPart.vo.BodyPartDetailVO;
import com.yigongbao.module.basic.bodyPart.vo.BodyPartVO;
import com.yigongbao.module.basic.bodyPart.vo.OrderCategoryVO;

import java.util.List;

/**
 * 重建部位 Service 接口
 *
 * @author hanjor
 * @date 2026-03-23
 */
public interface BodyPartService extends IService<BodyPartEntity> {

    /**
     * 获取所有部位平级列表
     *
     * @return 部位列表（按 sort 升序）
     */
    List<BodyPartVO> listAll();

    /** 可下单的启用部位、分类组合，至少包含一个启用的根项目。 */
    List<OrderCategoryVO> listOrderCategories();

    /** 检查是否已为启用部位配置启用的项目分类。 */
    boolean isCategoryAllowed(Long bodyPartId, String categoryCode);

    /**
     * 查询部位详情
     *
     * @param id 部位ID
     * @return 部位详情
     */
    BodyPartDetailVO getDetailById(Long id);

    /**
     * 创建部位
     *
     * @param dto 创建参数
     */
    void createBodyPart(CreateBodyPartDTO dto);

    /**
     * 更新部位
     *
     * @param id  部位ID
     * @param dto 更新参数
     */
    void updateBodyPart(Long id, UpdateBodyPartDTO dto);

    /**
     * 删除部位
     *
     * @param id 部位ID
     */
    void removeBodyPart(Long id);

    /**
     * 修改部位状态
     *
     * @param id     部位ID
     * @param status 状态（0=禁用，1=正常）
     */
    void updateStatus(Long id, Integer status);
}
