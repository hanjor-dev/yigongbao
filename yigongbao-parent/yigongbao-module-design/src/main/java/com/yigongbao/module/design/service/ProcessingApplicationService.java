package com.yigongbao.module.design.service;
import java.util.List;

import com.yigongbao.module.design.dto.ProcessingApplicationSaveDTO;
import com.yigongbao.module.design.entity.DesignPackageEntity;
import com.yigongbao.module.design.vo.ProcessingApplicationDocumentVO;
import com.yigongbao.module.design.vo.ProcessingApplicationVO;
import com.yigongbao.common.entity.OrderMainEntity;
import org.springframework.web.multipart.MultipartFile;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

public interface ProcessingApplicationService {
    ProcessingApplicationVO get(Long orderId, Long packageId, Long batchId);
    ProcessingApplicationVO save(Long orderId, Long packageId, Long batchId, ProcessingApplicationSaveDTO dto);
    ProcessingApplicationDocumentVO document(Long orderId, Long packageId, Long batchId, int expectedRevision);
    ProcessingApplicationDocumentVO confirm(Long orderId, Long packageId, Long batchId, Long documentId, int expectedRevision);
    ProcessingApplicationDocumentVO revise(Long orderId, Long packageId, Long batchId, int expectedRevision, MultipartFile file);
    List<ProcessingApplicationDocumentVO> history(Long orderId, Long packageId, Long batchId);
    void download(Long orderId, Long packageId, Long documentId, HttpServletResponse response) throws IOException;
    void archiveForCompletion(OrderMainEntity order, DesignPackageEntity pkg);
    String completionIssue(OrderMainEntity order, DesignPackageEntity pkg);
}
