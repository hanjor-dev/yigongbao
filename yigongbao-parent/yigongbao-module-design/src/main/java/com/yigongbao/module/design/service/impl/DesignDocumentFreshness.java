package com.yigongbao.module.design.service.impl;

import com.yigongbao.module.design.mapper.DesignDrawingMapper;
import com.yigongbao.module.design.mapper.DesignInstructionMapper;

final class DesignDocumentFreshness {
    private DesignDocumentFreshness() {}

    static void invalidate(Long packageId, DesignInstructionMapper instructionMapper, DesignDrawingMapper drawingMapper) {
        instructionMapper.invalidateLatest(packageId);
        drawingMapper.invalidateLatest(packageId);
    }
}
