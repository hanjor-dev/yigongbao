package com.yigongbao.module.design.service;

import com.yigongbao.module.design.dto.ProcessingApplicationSaveDTO;
import com.yigongbao.module.design.entity.DesignPackageEntity;
import com.yigongbao.module.design.vo.ProcessingApplicationDocumentVO;
import com.yigongbao.module.design.vo.ProcessingApplicationVO;
import com.yigongbao.common.entity.OrderMainEntity;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

public interface ProcessingApplicationService {
    ProcessingApplicationVO get(Long orderId, Long packageId, Long batchId);
    ProcessingApplicationVO saveDraft(Long orderId, Long packageId, Long batchId, ProcessingApplicationSaveDTO dto);
    ProcessingApplicationDocumentVO document(Long orderId, Long packageId, Long batchId, int expectedRevision);
    void download(Long orderId, Long packageId, Long documentId, HttpServletResponse response) throws IOException;
    void archiveForCompletion(OrderMainEntity order, DesignPackageEntity pkg);
    String completionIssue(OrderMainEntity order, DesignPackageEntity pkg);
}
