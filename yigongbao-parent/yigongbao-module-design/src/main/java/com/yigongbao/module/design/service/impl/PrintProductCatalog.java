package com.yigongbao.module.design.service.impl;

import cn.hutool.core.collection.CollUtil;
import com.yigongbao.common.constant.DictCodeConstants;
import com.yigongbao.module.basic.product.service.ProductService;
import com.yigongbao.module.basic.product.vo.ProductVO;
import java.util.function.Predicate;
import com.yigongbao.module.design.vo.ColorGroupVO;
import com.yigongbao.module.design.vo.DictOptionVO;
import com.yigongbao.module.design.vo.PrintInfoOptionsVO;
import com.yigongbao.module.design.vo.PrintInfoProductVO;
import com.yigongbao.module.design.vo.PrintInfoSpecVO;
import com.yigongbao.module.system.dict.service.DictService;
import com.yigongbao.module.system.dict.vo.DictVO;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class PrintProductCatalog {
    private PrintProductCatalog() {}

    static void populate(PrintInfoOptionsVO vo, ProductService productService, DictService dictService) {
        populateProductsAndMaterials(vo, productService, dictService);
        populateMedicalColors(vo, dictService);
    }

    private static void populateProductsAndMaterials(PrintInfoOptionsVO vo, ProductService productService, DictService dictService) {
        // 查所有 status=1 的产品（含 status=1 的规格），产品无规格时 specs 为空列表
        List<ProductVO> productVOs = productService.listAllWithSpecs();
        List<PrintInfoProductVO> products = productVOs.stream().map(p -> {
            PrintInfoProductVO productVO = new PrintInfoProductVO();
            productVO.setId(p.getId());
            productVO.setProductName(p.getProductName());
            productVO.setCategory(p.getCategory());
            productVO.setCategoryName(p.getCategoryName());
            List<PrintInfoSpecVO> specVOs = p.getSpecs() == null ? Collections.emptyList() :
                    p.getSpecs().stream().map(s -> {
                        PrintInfoSpecVO specVO = new PrintInfoSpecVO();
                        specVO.setId(s.getId());
                        specVO.setSpecName(s.getSpecName());
                        specVO.setCertId(s.getCertId());
                        specVO.setCertNo(s.getCertNo());
                        specVO.setRemark(s.getRemark());
                        return specVO;
                    }).toList();
            productVO.setSpecs(specVOs);
            return productVO;
        }).toList();
        vo.setProducts(products);

        // 查材质列表（dict typeCode=MATERIAL_TYPE），MATERIAL_TYPE_RESIN=树脂 标 isDefault=true
        List<DictVO> materialDicts = dictService.listByTypeCode(DictCodeConstants.MATERIAL_TYPE);
        List<DictOptionVO> materials = materialDicts.stream().map(d -> {
            DictOptionVO opt = new DictOptionVO();
            opt.setCode(d.getDictCode());
            opt.setName(d.getDictName());
            opt.setIsDefault(DictCodeConstants.MATERIAL_TYPE_RESIN.equals(d.getDictCode()));
            return opt;
        }).toList();
        vo.setMaterials(materials);

    }

    private static void populateMedicalColors(PrintInfoOptionsVO vo, DictService dictService) {
        // 查颜色二级节点（dict typeCode=COLOR_TYPE）
        // 二级节点 dictValue 存产品大类 dict_code（如 17.1），供前端按产品分类过滤颜色
        List<DictVO> colorTree = dictService.listTreeByTypeCode(DictCodeConstants.COLOR_TYPE);
        List<ColorGroupVO> colorGroups = new ArrayList<>();
        if (CollUtil.isNotEmpty(colorTree)) {
            DictVO root = colorTree.get(0);
            if (root.getChildren() != null) {
                for (DictVO level2 : root.getChildren()) {
                    ColorGroupVO group = new ColorGroupVO();
                    // 二级节点 dictValue 存对应产品大类 dict_code（如 17.1）；null 表示通用
                    group.setCategoryCode(level2.getDictValue());
                    group.setCategoryName(level2.getDictName());
                    // 颜色本身直接使用二级节点（16.1=白色 等），无三级结构
                    DictOptionVO colorOpt = new DictOptionVO();
                    colorOpt.setCode(level2.getDictCode());
                    colorOpt.setName(level2.getDictName());
                    colorOpt.setIsDefault(true);
                    group.setColors(List.of(colorOpt));
                    colorGroups.add(group);
                }
            }
        }
        vo.setColorGroups(colorGroups);
    }

    /** 加工申请仅展示支持的材质/颜色，补齐基础字典未配置的非器械选项。 */
    static void processingOptions(PrintInfoOptionsVO options, ProductService products, DictService dictionaries) {
        populateProductsAndMaterials(options, products, dictionaries);
        var materials = new ArrayList<>(options.getMaterials().stream()
                .filter(m -> ProcessingApplicationServiceImpl.allowedCombination(m.getName(), null)).toList());
        addFallback(materials, "PROCESS_RESIN", "树脂", name -> "树脂".equals(name) || "光敏树脂".equals(name));
        addFallback(materials, "PROCESS_PLA", "PLA", "PLA"::equalsIgnoreCase);
        options.setMaterials(materials);

        var colors = new ArrayList<DictOptionVO>();
        for (var dict : dictionaries.listByTypeCode(DictCodeConstants.COLOR_TYPE)) {
            if (ProcessingApplicationServiceImpl.allowedCombination(null, dict.getDictName())) {
                colors.add(option(dict.getDictCode(), dict.getDictName()));
            }
        }
        addFallback(colors, "PROCESS_WHITE", "白色", name -> "白".equals(name) || "白色".equals(name));
        addFallback(colors, "PROCESS_CLEAR", "透明", name -> "透明".equals(name) || "透明色".equals(name));
        var common = new ColorGroupVO();
        common.setColors(colors);
        options.setColorGroups(List.of(common));
    }

    private static void addFallback(List<DictOptionVO> list, String code, String name, Predicate<String> matches) {
        if (list.stream().noneMatch(option -> matches.test(option.getName().strip()))) list.add(option(code, name));
    }

    private static DictOptionVO option(String code, String name) {
        var option = new DictOptionVO();
        option.setCode(code);
        option.setName(name);
        return option;
    }
}
