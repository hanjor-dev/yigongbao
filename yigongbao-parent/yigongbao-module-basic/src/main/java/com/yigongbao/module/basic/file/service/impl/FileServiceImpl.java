package com.yigongbao.module.basic.file.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yigongbao.common.enums.FileBizTypeEnum;
import com.yigongbao.common.enums.ErrorCodeEnum;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.module.basic.file.config.FileStorageProperties;
import com.yigongbao.module.basic.file.entity.FileDetail;
import com.yigongbao.module.basic.file.provider.FileUploadConfigProvider;
import com.yigongbao.module.basic.file.service.FileService;
import com.yigongbao.module.basic.file.service.FileDownloadUrlRequest;
import com.yigongbao.module.basic.file.service.FileDownloadUrlByUrlRequest;
import com.yigongbao.module.basic.file.service.FileDownloadUrlService;
import com.yigongbao.module.basic.file.vo.FileVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.x.file.storage.core.FileInfo;
import org.dromara.x.file.storage.core.FileStorageService;
import org.dromara.x.file.storage.core.Downloader;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 文件存储服务实现类
 *
 * <p>基于 x-file-storage 框架，提供统一的文件存储能力。</p>
 *
 * <h3>核心流程</h3>
 * <pre>
 * 上传：validateFile（全局安全校验）
 *       → bizType 合法性校验
 *       → FileUploadConfigProvider（按业务类型读 sys_config，校验后缀和大小）
 *       → x-file-storage 写入存储平台
 *       → FileRecorder 自动将 FileInfo 持久化到 file_detail 表
 * 下载：通过框架 Downloader 直接写入响应流
 * 删除：保留文件定位信息，存储平台删除成功后由 FileRecorder 删除记录
 * </pre>
 *
 * <h3>校验分层说明</h3>
 * <ul>
 *   <li>{@link #validateFile} — 全局兜底：文件非空、大小不超全局上限（2GB）、文件名安全性</li>
 *   <li>{@link FileUploadConfigProvider} — 业务类型级：后缀白名单和大小上限，配置来自 sys_config</li>
 *   <li>业务提交层（Order/Design）— 只校验必填性和文件 ID 存在性，不重复校验后缀和大小</li>
 * </ul>
 *
 * <h3>模块边界</h3>
 * <p>module-basic 不依赖 module-system。{@link FileUploadConfigProvider} 接口定义在 module-basic，
 * module-system 提供 {@code @Primary} 实现，通过 ConfigService 读取 sys_config 动态返回配置。
 * 单元测试或独立部署时，{@code NoOpFileUploadConfigProvider}（无限制）自动生效。</p>
 *
 * @author hanjor
 * @date 2026-03-25
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class FileServiceImpl implements FileService {

    private static final Set<String> INLINE_MEDIA = Set.of(
            "image/png", "image/jpeg", "image/webp", "image/gif", "image/bmp", "image/tiff", "application/pdf", "application/dicom");

    private final FileStorageService fileStorageService;
    private final FileRecorderService fileRecorderService;
    private final FileStorageProperties fileStorageProperties;
    private final FileUploadConfigProvider fileUploadConfigProvider;
    private final FileDownloadUrlService fileDownloadUrlService;
    private final org.springframework.data.redis.core.StringRedisTemplate displayTickets;

    @Override
    public String createDisplayUrl(String fileId, String originalUrl, String displayFilename) {
        return issueDisplayTicket(fileId, originalUrl, displayFilename, "download");
    }

    @Override
    public String createDisplayPreviewUrl(String fileId, String originalUrl, String displayFilename, boolean thumbnail) {
        return issueDisplayTicket(fileId, originalUrl, displayFilename, thumbnail ? "thumbnail" : "preview");
    }

    private String issueDisplayTicket(String fileId, String originalUrl, String displayFilename, String mode) {
        if (StrUtil.isBlank(displayFilename)) return null;
        // 经典案例迁移会生成新文件 ID，历史业务行中的对象地址仍指向实际文件。
        if (StrUtil.isNotBlank(originalUrl)) {
            FileInfo knownFile = fileRecorderService.getByUrl(originalUrl);
            if (knownFile == null || !originalUrl.equals(knownFile.getUrl()) || StrUtil.isBlank(knownFile.getId())) return null;
            fileId = knownFile.getId();
        }
        if (StrUtil.isBlank(fileId) || fileId.indexOf('\n') >= 0 || fileId.indexOf('\r') >= 0) return null;
        displayFilename = displayFilename.replaceAll("[\\p{Cntrl}/\\\\]", "_");
        String ticket = java.util.UUID.randomUUID().toString();
        displayTickets.opsForValue().set("file:display:" + ticket, fileId + "\n" + displayFilename + "\n" + mode,
                java.time.Duration.ofMinutes(fileStorageProperties.getDownloadUrlExpireMinutes()));
        return fileLinkBase().path("/files/public/order-display/{ticket}").buildAndExpand(ticket).toUriString();
    }

    private ServletUriComponentsBuilder fileLinkBase() {
        var builder = ServletUriComponentsBuilder.fromCurrentContextPath();
        // The native TLS proxy preserves Host (including its port) and forwards the client scheme.
        var request = ((org.springframework.web.context.request.ServletRequestAttributes)
                org.springframework.web.context.request.RequestContextHolder.currentRequestAttributes()).getRequest();
        if ("https".equalsIgnoreCase(request.getHeader("X-Forwarded-Proto"))) builder.scheme("https");
        return builder;
    }

    @Override
    public void downloadDisplayFile(String ticket, jakarta.servlet.http.HttpServletResponse response) throws IOException {
        String value = ticket != null && ticket.matches("[0-9a-f-]{36}") ?
                displayTickets.opsForValue().get("file:display:" + ticket) : null;
        if (value == null) throw new BusinessException(ErrorCodeEnum.ATTACHMENT_NOT_FOUND);
        String[] fields = value.split("\n", 3);
        if (fields.length < 2 || fields[1].isBlank()) throw new BusinessException(ErrorCodeEnum.ATTACHMENT_NOT_FOUND);
        response.setHeader("Cache-Control", "private, no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        if (fields.length == 3 && ("preview".equals(fields[2]) || "thumbnail".equals(fields[2]))) {
            writeFile(fields[0], fields[1], response, true, "thumbnail".equals(fields[2]));
        } else {
            download(fields[0], fields[1], response);
        }
    }

    // ==================== 上传 ====================

    @Override
    public FileVO uploadFile(MultipartFile file, String bizType) {
        return doUpload(file, bizType, null);
    }

    @Override
    public FileVO uploadBytes(byte[] bytes, String filename, String bizType) {
        return doUpload(new ByteArrayMultipartFile(bytes, filename), bizType, null);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY, rollbackFor = Exception.class)
    public FileVO uploadTransactionalFile(MultipartFile file, String bizType) {
        return doUpload(file, bizType, null, true);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY, rollbackFor = Exception.class)
    public FileVO uploadTransactionalBytes(byte[] bytes, String filename, String bizType) {
        return doUpload(new ByteArrayMultipartFile(bytes, filename), bizType, null, true);
    }

    @Override
    public FileVO uploadStream(InputStream inputStream, long size, String filename, String bizType) {
        return doUpload(new com.yigongbao.module.basic.file.util.InputStreamMultipartFile(
                inputStream, size, filename), bizType, null);
    }

    @Override
    public FileVO uploadAndLink(MultipartFile file, String bizType, Long bizId) {
        return doUpload(file, bizType, bizId);
    }

    @Override
    public List<FileVO> uploadMultiple(MultipartFile[] files, String bizType) {
        if (files == null || files.length == 0) {
            return new ArrayList<>();
        }
        List<FileVO> results = new ArrayList<>();
        for (MultipartFile file : files) {
            if (file != null && !file.isEmpty()) {
                results.add(uploadFile(file, bizType));
            }
        }
        return results;
    }

    @Override
    public List<FileVO> uploadMultipleWithBizId(MultipartFile[] files, String bizType, Long bizId) {
        if (files == null || files.length == 0) {
            return new ArrayList<>();
        }
        List<FileVO> results = new ArrayList<>();
        for (MultipartFile file : files) {
            if (file != null && !file.isEmpty()) {
                results.add(uploadAndLink(file, bizType, bizId));
            }
        }
        return results;
    }

    // ==================== 关联 ====================

    @Override
    public FileVO linkFile(String fileId, String bizType, Long bizId) {
        // 1. 校验文件是否存在
        FileDetail detail = fileRecorderService.getDetailById(fileId);
        if (detail == null) {
            log.warn("文件不存在: fileId={}", fileId);
            throw new BusinessException(ErrorCodeEnum.ATTACHMENT_NOT_FOUND);
        }

        // 2. 校验 bizType 是否为合法的字典编码
        FileBizTypeEnum fileBizTypeEnum = FileBizTypeEnum.getByDictCode(bizType);
        if (fileBizTypeEnum == null) {
            log.warn("业务类型不合法: bizType={}", bizType);
            throw new BusinessException(ErrorCodeEnum.PARAM_ERROR, "bizType");
        }

        // 3. 更新文件的业务关联信息
        detail.setObjectType(bizType);
        detail.setObjectId(bizId != null ? bizId.toString() : null);
        fileRecorderService.updateById(detail);

        log.info("关联文件: fileId={}, bizType={}, bizId={}", fileId, bizType, bizId);
        return toFileVOWithDownloadUrl(detail);
    }

    @Override
    public void unlinkByBiz(String bizType, Long bizId) {
        LambdaQueryWrapper<FileDetail> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(FileDetail::getObjectType, bizType)
                .eq(FileDetail::getObjectId, bizId.toString());
        List<FileDetail> details = fileRecorderService.list(wrapper);
        for (FileDetail detail : details) {
            detail.setObjectType(null);
            detail.setObjectId(null);
            fileRecorderService.updateById(detail);
        }
        log.info("解除文件业务关联: bizType={}, bizId={}, count={}", bizType, bizId, details.size());
    }

    // ==================== 查询 ====================

    @Override
    public FileVO getById(String id) {
        return toFileVOWithDownloadUrl(requireDetail(id));
    }

    @Override
    public FileVO getMetadataByUrl(String fileUrl) {
        if (StrUtil.isBlank(fileUrl)) return null;
        return fileRecorderService.listByUrls(List.of(fileUrl)).stream()
                .filter(file -> fileUrl.equals(file.getUrl()))
                .findFirst().map(fileRecorderService::toFileVO).orElse(null);
    }

    private FileDetail requireDetail(String id) {
        FileDetail detail = fileRecorderService.getDetailById(id);
        if (detail == null) {
            log.warn("文件不存在: id={}", id);
            throw new BusinessException(ErrorCodeEnum.ATTACHMENT_NOT_FOUND);
        }
        return detail;
    }

    @Override
    public FileVO getDisplayMetadata(String id) {
        FileDetail detail = requireDetail(id);
        return displayMetadata(detail, fileRecorderService.downloadName(detail));
    }

    @Override
    public List<FileVO> listDisplayMetadata(String bizType, Long bizId) {
        List<FileDetail> details = listDetailsByBiz(bizType, bizId);
        var names = fileRecorderService.downloadNames(details);
        return details.stream().map(detail -> displayMetadata(detail, names.get(detail.getId()))).toList();
    }

    private FileVO displayMetadata(FileDetail detail, String downloadName) {
        if (!FileRecorderService.isOrderFileType(detail.getObjectType())) return toFileVOWithDownloadUrl(detail);
        FileVO view = fileRecorderService.toFileVO(detail);
        view.setFileName(downloadName);
        // 通用查询只有登录校验。使用同一登录边界的地址，避免签发可匿名转发的业务票据。
        var base = fileLinkBase().pathSegment("basic", "file");
        String previewUrl = base.cloneBuilder().pathSegment("preview", detail.getId()).build().encode().toUriString();
        view.setFilePath(null);
        view.setFileUrl(previewUrl);
        view.setDownloadUrl(base.pathSegment("download", detail.getId()).build().encode().toUriString());
        view.setThUrl(StrUtil.isBlank(detail.getThUrl()) ? null : previewUrl + "?thumbnail=true");
        return view;
    }

    @Override
    public List<FileVO> listByIds(List<String> ids) {
        if (CollUtil.isEmpty(ids)) {
            return List.of();
        }
        List<FileDetail> details = fileRecorderService.listByIds(ids);
        return toFileVOListWithDownloadUrls(details);
    }

    @Override
    public List<FileVO> listByBiz(String bizType, Long bizId) {
        return toFileVOListWithDownloadUrls(listDetailsByBiz(bizType, bizId));
    }

    private List<FileDetail> listDetailsByBiz(String bizType, Long bizId) {
        LambdaQueryWrapper<FileDetail> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(FileDetail::getObjectType, bizType)
                .eq(bizId != null, FileDetail::getObjectId,
                        bizId != null ? bizId.toString() : null)
                .orderByDesc(FileDetail::getCreateTime);
        return fileRecorderService.list(wrapper);
    }

    @Override
    public String generateDownloadUrl(String fileUrl, String downloadFilename) {
        if (StrUtil.isBlank(fileUrl) || fileDownloadUrlService == null) {
            return null;
        }
        return fileDownloadUrlService.generate(
                fileStorageService.getFileInfoByUrl(fileUrl), downloadFilename);
    }

    @Override
    public List<String> generateDownloadUrls(List<FileDownloadUrlByUrlRequest> requests) {
        if (CollUtil.isEmpty(requests) || fileDownloadUrlService == null) {
            return List.of();
        }
        List<String> urls = requests.stream()
                .filter(java.util.Objects::nonNull)
                .map(FileDownloadUrlByUrlRequest::fileUrl)
                .filter(StrUtil::isNotBlank)
                .distinct()
                .toList();
        java.util.Map<String, FileInfo> fileInfoMap = fileRecorderService.listByUrls(urls).stream()
                .collect(Collectors.toMap(FileDetail::getUrl, fileRecorderService::toFileInfo,
                        (first, ignored) -> first));
        return requests.stream()
                .map(request -> {
                    if (request == null) {
                        return null;
                    }
                    FileInfo fileInfo = fileInfoMap.get(request.fileUrl());
                    return fileDownloadUrlService.generate(fileInfo, request.downloadName());
                })
                .toList();
    }

    // ==================== 下载 ====================

    @Override
    public void download(String id, jakarta.servlet.http.HttpServletResponse response) throws IOException {
        download(id, null, response);
    }

    @Override
    public void preview(String id, boolean thumbnail, jakarta.servlet.http.HttpServletResponse response) throws IOException {
        response.setHeader("Cache-Control", "private, no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        writeFile(id, null, response, true, thumbnail);
    }

    @Override
    public void download(String id, String downloadFilename,
                         jakarta.servlet.http.HttpServletResponse response) throws IOException {
        writeFile(id, downloadFilename, response, false, false);
    }

    private void writeFile(String id, String downloadFilename, jakarta.servlet.http.HttpServletResponse response,
                           boolean preview, boolean thumbnail) throws IOException {
        FileDetail detail = fileRecorderService.getDetailById(id);
        if (detail == null) {
            log.warn("文件不存在: id={}", id);
            throw new BusinessException(ErrorCodeEnum.ATTACHMENT_NOT_FOUND);
        }
        FileInfo fileInfo = fileRecorderService.getById(id);
        if (fileInfo == null || thumbnail && StrUtil.isBlank(detail.getThFilename())) {
            throw new BusinessException(ErrorCodeEnum.ATTACHMENT_NOT_FOUND);
        }
        String responseFilename = StrUtil.isBlank(downloadFilename) ? fileRecorderService.downloadName(detail) : downloadFilename;
        responseFilename = StrUtil.blankToDefault(responseFilename, "download").replaceAll("[\\p{Cntrl}/\\\\]", "_");
        String type = thumbnail ? detail.getThContentType() : detail.getContentType();
        if (preview && (type == null || "application/octet-stream".equals(type))) {
            String extension = cn.hutool.core.io.FileUtil.extName(responseFilename).toLowerCase(java.util.Locale.ROOT);
            type = switch (extension) {
                case "stl", "obj", "3mf", "ply" -> "model/" + extension;
                case "dcm" -> "application/dicom";
                default -> org.springframework.http.MediaTypeFactory.getMediaType(responseFilename)
                        .map(org.springframework.http.MediaType::toString).orElse("application/octet-stream");
            };
        }
        boolean inline = preview && type != null && (INLINE_MEDIA.contains(type) || type.startsWith("model/") && type.matches("model/[a-zA-Z0-9.+-]+"));
        response.setContentType(inline ? type : "application/octet-stream");
        String encodedFilename = URLEncoder.encode(responseFilename, StandardCharsets.UTF_8)
                .replace("+", "%20");
        response.setHeader("Content-Disposition", (inline ? "inline" : "attachment") + "; filename=" + encodedFilename
                + "; filename*=UTF-8''" + encodedFilename);
        // 使用框架的 outputStream 方法直接将文件写入响应流，避免内存中转
        Downloader downloader = thumbnail ? fileStorageService.downloadTh(fileInfo) : fileStorageService.download(fileInfo);
        downloader.setProgressMonitor((progressSize, allSize) ->
                log.debug("文件下载进度，id={}, progress={}/{}",
                        id, progressSize, allSize));
        downloader.outputStream(response.getOutputStream());
        log.info("下载文件: id={}", id);
    }

    // ==================== 删除 ====================

    @Override
    public byte[] downloadToBytes(String id) throws IOException {
        FileInfo fileInfo = fileRecorderService.getById(id);
        if (fileInfo == null) {
            log.warn("文件不存在: id={}", id);
            throw new BusinessException(ErrorCodeEnum.ATTACHMENT_NOT_FOUND);
        }
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        fileStorageService.download(fileInfo).outputStream(baos);
        return baos.toByteArray();
    }

    // ==================== 删除 ====================

    @Override
    public void deleteById(String id) {
        FileDetail detail = fileRecorderService.getDetailById(id);
        if (detail == null) {
            log.warn("文件不存在: id={}", id);
            throw new BusinessException(ErrorCodeEnum.ATTACHMENT_NOT_FOUND);
        }
        // 框架使用已读取的存储信息删除物理文件，再通知 FileRecorder 删除记录。
        if (!fileStorageService.delete(fileRecorderService.toFileInfo(detail))) {
            throw new BusinessException(ErrorCodeEnum.ATTACHMENT_DELETE_FAILED);
        }
        log.info("删除文件: id={}", id);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void deleteByIdAfterAssociationFailure(String id) {
        deleteById(id);
    }

    // ==================== 校验工具方法 ====================

    /**
     * 将数据库文件记录转换为前端 VO，并补充短时效下载地址。
     */
    private FileVO toFileVOWithDownloadUrl(FileDetail detail) {
        if (detail == null) {
            return null;
        }
        FileVO vo = fileRecorderService.toFileVO(detail);
        if (vo == null || fileDownloadUrlService == null) {
            return vo;
        }
        vo.setDownloadUrl(fileDownloadUrlService.generate(
                fileRecorderService.toFileInfo(detail), detail.getOriginalFilename()));
        return vo;
    }

    /**
     * 批量转换文件记录。数据库查询保持一次完成，签名地址按批次生成，避免 N+1 查询。
     */
    private List<FileVO> toFileVOListWithDownloadUrls(List<FileDetail> details) {
        if (CollUtil.isEmpty(details)) {
            return List.of();
        }
        List<FileVO> result = details.stream()
                .map(fileRecorderService::toFileVO)
                .toList();
        if (fileDownloadUrlService == null) {
            return result;
        }
        List<FileDownloadUrlRequest> requests = details.stream()
                .map(detail -> new FileDownloadUrlRequest(
                        fileRecorderService.toFileInfo(detail), detail.getOriginalFilename()))
                .toList();
        List<String> downloadUrls = fileDownloadUrlService.generateBatch(requests);
        for (int i = 0; i < result.size() && i < downloadUrls.size(); i++) {
            if (result.get(i) != null) {
                result.get(i).setDownloadUrl(downloadUrls.get(i));
            }
        }
        return result;
    }

    /**
     * 解析允许上传的文件扩展名配置字符串为集合
     * <p>对配置值执行 split(",") → trim → toLowerCase → 过滤空串</p>
     *
     * @param config   配置值（逗号分隔，如 ".zip,.rar,.7z"）；为 null/blank 时使用 fallback
     * @param fallback 兜底值（同格式）；config 和 fallback 均为 null/blank 时返回空集合
     * @return 小写扩展名集合，含点（如 {".zip", ".rar", ".7z"}）
     */
    @Override
    public Set<String> parseAllowedExtensions(String config, String fallback) {
        String source = StrUtil.isNotBlank(config) ? config : fallback;
        if (StrUtil.isBlank(source)) {
            return Set.of();
        }
        return Arrays.stream(source.split(","))
                .map(String::trim)
                .map(String::toLowerCase)
                .filter(StrUtil::isNotBlank)
                .collect(Collectors.toSet());
    }

    /**
     * 校验文件列表中每个文件的扩展名是否在允许集合内
     * <p>遍历所有文件，任意一个不符合即抛出异常，并在日志中记录具体文件 ID 和扩展名。</p>
     *
     * @param files        文件列表；为空时直接返回，不校验
     * @param allowedExts  允许的扩展名集合（含点，如 {".pdf", ".docx"}）
     * @param categoryName 文件类别名称，用于日志和异常提示（如 "影像数据包"）
     * @throws BusinessException 任一文件扩展名不合法时抛出 ATTACHMENT_TYPE_NOT_ALLOWED
     */
    @Override
    public void assertAllFileTypesAllowed(List<FileVO> files, Set<String> allowedExts, String categoryName) {
        if (CollUtil.isEmpty(files)) {
            return;
        }
        for (FileVO file : files) {
            String name = file.getFileName();
            if (StrUtil.isBlank(name) || !name.contains(".")) {
                log.warn("{} 文件扩展名不合法，fileId={}, fileName={}", categoryName, file.getId(), name);
                throw new BusinessException(ErrorCodeEnum.ATTACHMENT_TYPE_NOT_ALLOWED);
            }
            String ext = name.substring(name.lastIndexOf('.')).toLowerCase();
            if (!allowedExts.contains(ext)) {
                log.warn("{} 文件类型不允许，fileId={}, ext={}, allowed={}", categoryName, file.getId(), ext, allowedExts);
                throw new BusinessException(ErrorCodeEnum.ATTACHMENT_TYPE_NOT_ALLOWED);
            }
        }
    }

    /**
     * 批量查询文件并同时校验存在性与扩展名
     * <p>一次 DB 查询替代原先两次查询（先查存在性再查文件信息），
     * 任意文件 ID 不存在或文件类型不在允许集合内均抛出异常。</p>
     *
     * @param fileIds      文件 ID 列表；为空时直接返回空列表
     * @param allowedExts  允许的扩展名集合；为空集合时跳过类型校验，只校验存在性
     * @param categoryName 文件类别名称，用于日志和异常提示
     * @return 查询到的文件 VO 列表，顺序与 fileIds 无关
     * @throws BusinessException 任一文件不存在时抛出 ATTACHMENT_NOT_FOUND；
     *                           任一文件类型不允许时抛出 ATTACHMENT_TYPE_NOT_ALLOWED
     */
    @Override
    public List<FileVO> listAndValidate(List<String> fileIds, Set<String> allowedExts, String categoryName) {
        if (CollUtil.isEmpty(fileIds)) {
            return List.of();
        }
        // 一次查询同时用于存在性校验和类型校验
        List<FileVO> found = listByIds(fileIds);
        Set<String> foundIds = found.stream().map(FileVO::getId).collect(Collectors.toSet());
        for (String fileId : fileIds) {
            if (!foundIds.contains(fileId)) {
                log.warn("{} 文件不存在，fileId={}", categoryName, fileId);
                throw new BusinessException(ErrorCodeEnum.ATTACHMENT_NOT_FOUND);
            }
        }
        // allowedExts 为空时跳过类型校验（调用方明确表示不限制类型）
        if (CollUtil.isNotEmpty(allowedExts)) {
            assertAllFileTypesAllowed(found, allowedExts, categoryName);
        }
        return found;
    }

    /**
     * 校验文件大小是否在允许范围内
     * <p>优先使用 maxSizeMbStr（来自 sys_config），解析失败或为空时使用 fallbackMb。</p>
     *
     * @param fileSizeBytes 文件大小（字节）
     * @param maxSizeMbStr  sys_config 中读取的最大大小字符串（MB），可为 null/blank
     * @param fallbackMb    兜底最大大小（MB），当配置值缺失或格式错误时使用
     * @param categoryName  文件类别名称，用于日志和异常提示
     * @throws BusinessException 文件大小超出限制时抛出 ATTACHMENT_SIZE_EXCEEDED
     */
    @Override
    public void assertFileSizeAllowed(long fileSizeBytes, String maxSizeMbStr, int fallbackMb, String categoryName) {
        int maxMb = fallbackMb;
        if (StrUtil.isNotBlank(maxSizeMbStr)) {
            try {
                maxMb = Integer.parseInt(maxSizeMbStr.trim());
            } catch (NumberFormatException e) {
                log.warn("{} 最大文件大小配置值格式错误，使用兜底值 {}MB，configValue={}",
                        categoryName, fallbackMb, maxSizeMbStr);
            }
        }
        long maxBytes = (long) maxMb * 1024 * 1024;
        if (fileSizeBytes > maxBytes) {
            log.warn("{} 文件大小超出限制，size={}bytes, maxSize={}MB", categoryName, fileSizeBytes, maxMb);
            throw new BusinessException(ErrorCodeEnum.ATTACHMENT_SIZE_EXCEEDED);
        }
    }

    // ==================== 私有方法 ====================

    /**
     * 文件上传核心逻辑
     *
     * <p>执行顺序：</p>
     * <ol>
     *   <li>全局安全校验（大小上限 + 文件名安全）</li>
     *   <li>bizType 合法性校验（必须是 FileBizTypeEnum 中已定义的 dict_code）</li>
     *   <li>按业务类型的 configPrefix 动态校验格式和大小（通过 FileUploadConfigProvider 读 sys_config）</li>
     *   <li>调用 x-file-storage 写入存储平台，FileRecorder 自动持久化记录</li>
     *   <li>从 DB 重新查询完整记录（含自动填充字段）并返回 VO</li>
     * </ol>
     *
     * <p>configPrefix 为 null 的业务类型（如订单其他附件）跳过第 3 步，后缀和大小不受限制。</p>
     *
     * @param file    上传的文件
     * @param bizType 业务类型 dict_code（如 "10.1"）
     * @param bizId   业务 ID，null 表示暂不关联
     * @return 文件 VO
     */
    private FileVO doUpload(MultipartFile file, String bizType, Long bizId) {
        return doUpload(file, bizType, bizId, false);
    }

    private FileVO doUpload(MultipartFile file, String bizType, Long bizId, boolean cleanOnRollback) {
        try {
            // 1. 全局文件安全校验（大小上限 + 文件名安全）
            validateFile(file);

            // 2. 校验 bizType 是否为合法的 dict_code
            FileBizTypeEnum fileBizTypeEnum = FileBizTypeEnum.getByDictCode(bizType);
            if (fileBizTypeEnum == null) {
                log.warn("业务类型不合法，bizType={}", bizType);
                throw new BusinessException(ErrorCodeEnum.PARAM_ERROR, "bizType");
            }

            // 3. 按业务类型的 configPrefix 动态校验格式和大小
            // configPrefix 为 null 表示该业务类型不限制后缀和大小，跳过此步骤
            String configPrefix = fileBizTypeEnum.getConfigPrefix();
            if (configPrefix != null) {
                // 3.1 文件后缀校验：从 sys_config 读取允许的扩展名白名单
                String allowedExtConfig = fileUploadConfigProvider.getAllowedExtensions(configPrefix);
                if (StrUtil.isNotBlank(allowedExtConfig)) {
                    Set<String> allowedExts = parseAllowedExtensions(allowedExtConfig, null);
                    String originalFilename = file.getOriginalFilename();
                    String ext = (originalFilename != null && originalFilename.contains("."))
                            ? originalFilename.substring(originalFilename.lastIndexOf('.')).toLowerCase() : "";
                    if (ext.isEmpty() || !allowedExts.contains(ext)) {
                        log.warn("{} 文件类型不允许: ext={}, allowed={}", fileBizTypeEnum.getName(), ext, allowedExts);
                        throw new BusinessException(ErrorCodeEnum.ATTACHMENT_TYPE_NOT_ALLOWED);
                    }
                }
                // 3.2 文件大小校验：从 sys_config 读取该业务类型的大小上限
                Integer maxSizeMb = fileUploadConfigProvider.getMaxSizeMb(configPrefix);
                if (maxSizeMb != null) {
                    long maxBytes = (long) maxSizeMb * 1024 * 1024;
                    if (file.getSize() > maxBytes) {
                        log.warn("{} 文件大小超出限制，size={}bytes, maxSize={}MB",
                                fileBizTypeEnum.getName(), file.getSize(), maxSizeMb);
                        throw new BusinessException(ErrorCodeEnum.ATTACHMENT_SIZE_EXCEEDED);
                    }
                }
            }

            // 4. 上传到存储平台
            // 存储路径格式：{bizTypeCode}/{yyyyMM}/，例如 image_data/202604/
            String datePath = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMM"));
            String storagePath = fileBizTypeEnum.getCode() + "/" + datePath + "/";
            String objectType = fileBizTypeEnum.getDictCode();
            var upload = fileStorageService.of(file)
                    .setPath(storagePath)
                    .setObjectType(objectType)
                    .setObjectId(bizId != null ? bizId.toString() : null);
            if (cleanOnRollback) upload.putAttr(FileRecorderService.CLEAN_ON_ROLLBACK, true);
            FileInfo fileInfo = upload.upload();
            if (fileInfo == null) throw new BusinessException(ErrorCodeEnum.ATTACHMENT_UPLOAD_FAILED);
            log.info("上传文件: id={}, bizType={}, url={}", fileInfo.getId(), bizType, fileInfo.getUrl());

            // 5. 从数据库查询完整记录（含 createTime、createBy 等自动填充字段）
            if (bizId != null) return getDisplayMetadata(fileInfo.getId());
            return getById(fileInfo.getId());
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("上传文件异常，bizType={}", bizType, e);
            throw new BusinessException(ErrorCodeEnum.ATTACHMENT_UPLOAD_FAILED);
        }
    }

    /**
     * 全局文件安全校验
     * <p>校验内容：文件非空、大小不超全局上限（来自 {@link FileStorageProperties}）、文件名安全性。
     * 不校验扩展名白名单，各业务类型的后缀限制由 {@link FileUploadConfigProvider} 在 {@link #doUpload} 中处理。</p>
     *
     * @param file 待校验文件
     * @throws BusinessException 文件为空、超出全局大小限制或文件名含非法字符
     */
    private void validateFile(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ErrorCodeEnum.ATTACHMENT_UPLOAD_FAILED);
        }
        if (file.getSize() > fileStorageProperties.getMaxFileSize()) {
            log.warn("文件大小超出全局限制，size={}, maxSize={}",
                    file.getSize(), fileStorageProperties.getMaxFileSize());
            throw new BusinessException(ErrorCodeEnum.ATTACHMENT_SIZE_EXCEEDED);
        }
        String originalFilename = file.getOriginalFilename();
        if (originalFilename == null) {
            throw new BusinessException(ErrorCodeEnum.ATTACHMENT_FILENAME_ILLEGAL);
        }
        if (!isValidFilename(originalFilename)) {
            log.warn("文件名包含非法字符，fileName={}", originalFilename);
            throw new BusinessException(ErrorCodeEnum.ATTACHMENT_FILENAME_ILLEGAL);
        }
    }

    /**
     * 校验文件名是否安全
     * <p>过滤以下危险字符：</p>
     * <ul>
     *   <li>路径遍历：{@code ..}、{@code /}、{@code \}</li>
     *   <li>Windows 非法字符：{@code < > : " | ? *}</li>
     *   <li>ASCII 控制字符（0x00–0x1F 和 0x7F）</li>
     * </ul>
     *
     * @param filename 原始文件名
     * @return true 表示安全，false 表示包含非法字符
     */
    private boolean isValidFilename(String filename) {
        if (filename == null || filename.isEmpty()) {
            return false;
        }
        // 禁止路径遍历字符
        if (filename.contains("..") || filename.contains("/") || filename.contains("\\")) {
            return false;
        }
        // 禁止 Windows 非法字符
        if (filename.contains("<") || filename.contains(">") || filename.contains(":")
                || filename.contains("\"") || filename.contains("|") || filename.contains("?")
                || filename.contains("*")) {
            return false;
        }
        // 禁止控制字符
        for (char c : filename.toCharArray()) {
            if (c < 0x20 || c == 0x7F) {
                return false;
            }
        }
        return true;
    }

    /**
     * 将 byte[] 包装为 MultipartFile，供 doUpload 统一处理
     */
    private static class ByteArrayMultipartFile implements MultipartFile {

        private final byte[] content;
        private final String filename;

        ByteArrayMultipartFile(byte[] content, String filename) {
            this.content = content;
            this.filename = filename;
        }

        @Override public String getName() { return "file"; }
        @Override public String getOriginalFilename() { return filename; }
        @Override public String getContentType() { return "application/octet-stream"; }
        @Override public boolean isEmpty() { return content == null || content.length == 0; }
        @Override public long getSize() { return content == null ? 0 : content.length; }
        @Override public byte[] getBytes() { return content; }
        @Override public InputStream getInputStream() { return new ByteArrayInputStream(content); }
        @Override public void transferTo(java.io.File dest) throws IOException {
            try (java.io.FileOutputStream fos = new java.io.FileOutputStream(dest)) {
                fos.write(content);
            }
        }
    }
}
