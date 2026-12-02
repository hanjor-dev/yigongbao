package com.yigongbao.module.design.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 打印文件数据包 VO
 *
 * @author hanjor
 * @date 2026-04-15
 */
@Data
public class DesignPackageVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 数据包ID
     */
    private Long id;

    /**
     * 订单ID
     */
    private Long orderId;

    private Long batchId;
    /** 按关联资料汇总：空为未办理，1 医疗，2 加工，3 关联冲突。 */
    private Integer productionType;
    private boolean printCancellationHistory;
    private String batchNo;
    private String batchStatus;
    private Boolean isCurrentBatch;
    private Boolean editable;
    private Boolean canDelete;
    private Boolean canEditPrintInfo;
    private Boolean canEditDocuments;
    private String processingStatus;
    private Integer processingRevision;
    private ProcessingApplicationDocumentVO processingApplication;
    private Boolean printInfoCompleted;
    private Integer printInfoCount;
    /** 与包进度用同一批数据计算，供工单的提交校验使用。 */
    @com.fasterxml.jackson.annotation.JsonIgnore
    private String processingIssue;

    /**
     * 订单编号
     */
    private String orderCode;

    /**
     * 虚拟单号
     */
    private String publicOrderCode;

    /**
     * 数据包编号
     */
    private String packageCode;

    /**
     * 序号
     */
    private Integer packageSeq;

    /**
     * 文件ID
     */
    private String fileId;

    /**
     * 原始文件名
     */
    private String fileName;

    /**
     * 文件访问地址
     */
    private String fileUrl;
    private String downloadUrl;

    /**
     * 文件大小（字节）
     */
    private Long fileSize;

    /**
     * 包内文件数量
     */
    private Integer fileCount;

    /**
     * 上传时间
     */
    private LocalDateTime uploadTime;

    /**
     * 包内文件列表
     */
    private List<DesignPackageFileVO> files;

    /**
     * 最新版指令单（无则为 null）
     */
    private DesignDocVersionVO latestInstruction;

    /**
     * 最新版图纸（无则为 null）
     */
    private DesignDocVersionVO latestDrawing;

    /** 各产品分类最新版图纸 */
    private List<DesignDocVersionVO> latestDrawings;
}
