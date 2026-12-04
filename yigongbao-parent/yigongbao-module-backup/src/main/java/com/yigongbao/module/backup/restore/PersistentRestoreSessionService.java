package com.yigongbao.module.backup.restore;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.module.backup.manifest.OrderManifestService;
import com.yigongbao.module.backup.manifest.RelationshipStateHasher;
import com.yigongbao.module.backup.manifest.model.ManifestAsset;
import com.yigongbao.module.backup.manifest.model.OrderManifest;
import com.yigongbao.module.backup.common.enums.BackupErrorCode;
import com.yigongbao.module.backup.restore.entity.RestoreCommitEntity;
import com.yigongbao.module.backup.restore.entity.RestoreObjectEntity;
import com.yigongbao.module.backup.restore.entity.RestorePlanEntity;
import com.yigongbao.module.backup.restore.entity.RestoreSessionEntity;
import com.yigongbao.module.backup.restore.mapper.RestoreCommitMapper;
import com.yigongbao.module.backup.restore.mapper.RestoreObjectMapper;
import com.yigongbao.module.backup.restore.mapper.RestorePlanMapper;
import com.yigongbao.module.backup.restore.mapper.RestoreSessionMapper;
import com.yigongbao.module.basic.file.entity.FileDetail;
import com.yigongbao.module.basic.file.mapper.FileDetailMapper;
import com.yigongbao.module.order.mapper.OrderMainMapper;
import com.yigongbao.module.production.record.entity.ProductionRecordEntity;
import com.yigongbao.module.production.record.mapper.ProductionRecordMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.x.file.storage.core.FileStorageService;
import org.dromara.x.file.storage.core.FileInfo;
import org.dromara.x.file.storage.core.constant.Constant;
import org.dromara.x.file.storage.core.get.RemoteFileInfo;
import org.dromara.x.file.storage.core.presigned.GeneratePresignedUrlResult;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.dao.DuplicateKeyException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Date;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;

/**
 * 基于数据库的线上恢复会话实现。
 *
 * <p>prepare 只生成独立恢复前缀下的 PUT 预签名地址；commit 不删除旧对象，仅把
 * file_detail 指向已确认上传的新对象。因此即使提交后发生业务异常，旧 COS 对象仍
 * 可用于人工核查。</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PersistentRestoreSessionService implements RestoreSessionService {

    private static final int URL_EXPIRE_SECONDS = 30 * 60;
    private static final String STATUS_PREPARED = "PREPARED";
    private static final String STATUS_COMMITTED = "COMMITTED";
    private static final String STATUS_ABORTED = "ABORTED";

    private final RestoreSessionMapper sessionMapper;
    private final RestorePlanMapper planMapper;
    private final RestoreObjectMapper objectMapper;
    private final RestoreCommitMapper commitMapper;
    private final OrderMainMapper orderMapper;
    private final OrderManifestService manifestService;
    private final FileDetailMapper fileMapper;
    private final ProductionRecordMapper productionRecordMapper;
    private final FileStorageService fileStorageService;
    private final ObjectMapper json;

    /** 创建或按 prepare 幂等键返回已存在的不可变恢复计划。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public RestoreSession prepare(Long orderId, PrepareCommand command, String idempotencyKey) {
        requirePrepare(orderId, command, idempotencyKey);
        RestoreSessionEntity existing = sessionMapper.selectOne(new LambdaQueryWrapper<RestoreSessionEntity>()
                .eq(RestoreSessionEntity::getIdempotencyKey, idempotencyKey).last("LIMIT 1"));
        if (existing != null) {
            validateSameRequest(existing, command);
            if (!STATUS_ABORTED.equals(existing.getSessionStatus())) {
                log.info("恢复准备幂等命中｜订单ID={}｜会话ID={}", orderId, existing.getRestoreSessionId());
                return toSession(existing, true);
            }
            // 已终止会话不得重新上传或提交；释放原幂等键以创建新的恢复会话和预签名地址。
            existing.setIdempotencyKey(retiredIdempotencyKey(idempotencyKey, existing.getRestoreSessionId()));
            sessionMapper.updateById(existing);
            log.info("恢复准备发现已终止会话，创建新会话｜订单ID={}｜已终止会话ID={}", orderId, existing.getRestoreSessionId());
        }
        OrderMainEntity order = orderMapper.selectById(orderId);
        if (order == null) {
            log.info("恢复准备跳过｜订单ID={}｜原因=线上订单已删除或不存在", orderId);
            return new RestoreSession("skipped-" + orderId, orderId, "SKIPPED_DELETED",
                    command.manifestRevision(), command.manifestSha256(), command.relationSetHash(),
                    null, Map.of(), Map.of(), List.of(), "线上订单已删除或不存在");
        }
        validateSnapshotDigests(orderId, command);
        OrderManifest manifest = resolveCurrentManifest(orderId, command);
        if (manifest != null) {
            verifyManifest(command, manifest);
            if (command.manifestSchemaVersion() < 2) verifyRelationshipOwnership(command, manifest);
        }
        String externalId = UUID.randomUUID().toString();
        RestoreSessionEntity session = new RestoreSessionEntity();
        session.setOrderId(orderId);
        session.setRestoreSessionId(externalId);
        session.setIdempotencyKey(idempotencyKey);
        session.setRequestDigest(command.requestDigest());
        session.setManifestRevision(command.manifestRevision());
        session.setManifestSha256(command.manifestSha256());
        session.setConflictPolicy(command.conflictPolicy());
        session.setRelationSetHash(command.relationSetHash());
        session.setManifestSchemaVersion(command.manifestSchemaVersion());
        session.setBackupCompleteness(command.backupCompleteness());
        session.setRelationshipStateHash(command.relationshipStateHash());
        session.setSessionStatus(STATUS_PREPARED);
        session.setVersion(0);
        try {
            sessionMapper.insert(session);
        } catch (DuplicateKeyException duplicate) {
            // 两个调度线程同时命中同一幂等键时，以唯一索引裁决；后到请求必须复用前者计划。
            RestoreSessionEntity concurrent = sessionMapper.selectOne(new LambdaQueryWrapper<RestoreSessionEntity>()
                    .eq(RestoreSessionEntity::getIdempotencyKey, idempotencyKey).last("LIMIT 1"));
            if (concurrent != null) {
                validateSameRequest(concurrent, command);
                log.info("恢复准备并发幂等命中｜订单ID={}｜会话ID={}", orderId, concurrent.getRestoreSessionId());
                return toSession(concurrent, true);
            }
            throw duplicate;
        }

        Map<String, TargetPlan> targets = new LinkedHashMap<>();
        for (RestoreAsset asset : planAssets(command, manifest)) {
            FileDetail source = fileMapper.selectById(asset.assetIdentity());
            String platform = source == null ? asset.platform() : source.getPlatform();
            if (blank(platform)) {
                throw new RestoreProtocolException(BackupErrorCode.RESTORE_CONFLICT,
                        "恢复文件记录或存储平台不存在: " + asset.assetIdentity());
            }
            String filename = safeFilename(asset.assetIdentity(), asset.originalFilename());
            String path = "backup-restore/" + orderId + "/" + externalId + "/";
            GeneratePresignedUrlResult signed = fileStorageService.generatePresignedUrl()
                    .setPlatform(platform).setPath(path).setFilename(filename)
                    .setMethod(Constant.GeneratePresignedUrl.Method.PUT)
                    .setExpiration(Date.from(Instant.now().plusSeconds(URL_EXPIRE_SECONDS)))
                    .generatePresignedUrl();
            if (signed == null || blank(signed.getUrl())) {
                throw new RestoreProtocolException(BackupErrorCode.STORAGE_TEMPORARY_UNAVAILABLE,
                        "无法生成恢复上传预签名地址: " + asset.assetIdentity());
            }
            String objectKey = path + filename;
            targets.put(asset.assetIdentity(), new TargetPlan(asset.assetIdentity(), platform, path, filename,
                    objectKey, signed.getUrl(), asset.originalFilename(), asset.size(), asset.sha256(), asset.relations()));
            RestoreObjectEntity object = new RestoreObjectEntity();
            object.setSessionId(session.getId());
            object.setAssetIdentity(asset.assetIdentity());
            object.setOriginalFileId(numericId(asset.assetIdentity()));
            object.setTargetObjectKey(objectKey);
            object.setSizeBytes(asset.size());
            // 历史文件可能未保存源 SHA-256；计划阶段以空串占位，提交阶段再写入本地
            // 解压文件实际计算出的 SHA-256。数据库列非空，不能将 null 交给 MyBatis 跳过。
            object.setSha256(plannedSha256(asset.sha256()));
            object.setEvidenceDigest(sha256(asset.assetIdentity() + "|" + objectKey));
            object.setObjectStatus("PLANNED");
            objectMapper.insert(object);
        }
        RestorePlanEntity plan = new RestorePlanEntity();
        plan.setSessionId(session.getId());
        plan.setRelationSetHash(command.relationSetHash());
        plan.setRelationshipStateHash(command.relationshipStateHash());
        plan.setRelationGapsJson(write(command.relationGaps()));
        plan.setOrderVersionToken(order.getVersion() == null ? "0" : order.getVersion().toString());
        plan.setVersionTokensJson(write(Map.of("order", plan.getOrderVersionToken())));
        plan.setUploadTargetsJson(write(targets));
        plan.setSignedPlanDigest(sha256(externalId + "|" + command.requestDigest() + "|" + write(targets)));
        plan.setPlanStatus("ACTIVE");
        planMapper.insert(plan);
        log.info("恢复准备完成｜订单ID={}｜会话ID={}｜文件数={}｜策略={}", orderId, externalId,
                targets.size(), command.conflictPolicy());
        return toSession(session, plan, targets, List.of(), null);
    }

    /** 查询持久化恢复会话状态，服务重启后仍可用于提交结果确认。 */
    @Override
    public RestoreSession get(String sessionId) {
        // 只读状态查询不应持有数据库行锁；提交和终止操作各自在事务中独占该会话行。
        RestoreSessionEntity session = find(sessionId);
        return toSession(session, false);
    }

    /** 校验全部对象上传证据后原子切换 file_detail 对象地址。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public RestoreSession commit(String sessionId, CommitCommand command, String idempotencyKey) {
        if (command == null || blank(command.signedPlanDigest()) || command.uploads() == null || command.uploads().isEmpty()) {
            throw new IllegalArgumentException("恢复提交计划摘要或上传证据不能为空");
        }
        // 与 abort 共用行锁，避免提交和终止同时观察到 PREPARED 后发生状态覆盖。
        RestoreSessionEntity session = findForUpdate(sessionId);
        if (STATUS_COMMITTED.equals(session.getSessionStatus())) return toSession(session, false);
        if (!STATUS_PREPARED.equals(session.getSessionStatus())) throw new IllegalStateException("恢复会话当前不可提交");
        RestorePlanEntity plan = planMapper.selectOne(new LambdaQueryWrapper<RestorePlanEntity>()
                .eq(RestorePlanEntity::getSessionId, session.getId()).last("LIMIT 1"));
        if (plan == null || !"ACTIVE".equals(plan.getPlanStatus()) || !command.signedPlanDigest().equals(plan.getSignedPlanDigest())) {
            throw new RestoreProtocolException(BackupErrorCode.PLAN_CHANGED, "恢复计划不存在、已失效或摘要不一致");
        }
        Map<String, TargetPlan> targets = readTargets(plan.getUploadTargetsJson());
        revalidateBeforeCommit(session, plan, targets);
        Map<String, UploadedAsset> uploads = new LinkedHashMap<>();
        for (UploadedAsset upload : command.uploads()) {
            if (upload == null || blank(upload.assetIdentity()) || uploads.putIfAbsent(upload.assetIdentity(), upload) != null) {
                throw new IllegalArgumentException("上传证据包含空或重复资产");
            }
        }
        if (!uploads.keySet().equals(targets.keySet())) {
            throw new RestoreProtocolException(BackupErrorCode.OBJECT_EVIDENCE_INVALID, "上传证据与恢复计划对象集合不一致");
        }
        for (TargetPlan target : targets.values()) {
            UploadedAsset upload = uploads.get(target.assetIdentity());
            if (!target.objectKey().equals(upload.objectKey()) || upload.size() < 0 || blank(upload.sha256())) {
                throw new RestoreProtocolException(BackupErrorCode.OBJECT_EVIDENCE_INVALID, "上传证据与计划不一致: " + target.assetIdentity());
            }
            if (target.expectedSize() >= 0 && target.expectedSize() != upload.size()) {
                throw new RestoreProtocolException(BackupErrorCode.OBJECT_EVIDENCE_INVALID, "上传对象大小与备份清单不一致: " + target.assetIdentity());
            }
            if (!blank(target.expectedSha256()) && !target.expectedSha256().equalsIgnoreCase(upload.sha256())) {
                throw new RestoreProtocolException(BackupErrorCode.OBJECT_EVIDENCE_INVALID, "上传对象摘要与备份清单不一致: " + target.assetIdentity());
            }
        }
        for (TargetPlan target : targets.values()) {
            UploadedAsset upload = uploads.get(target.assetIdentity());
            RemoteFileInfo remote = verifyRemoteObject(target, upload);
            String stableUrl = requireStableAccessUrl(remote.getUrl(), target.assetIdentity());
            rebindFile(target, upload, stableUrl);
            rebindUrlOnlyRelations(target, stableUrl);
            RestoreObjectEntity object = objectMapper.selectOne(new LambdaQueryWrapper<RestoreObjectEntity>()
                    .eq(RestoreObjectEntity::getSessionId, session.getId())
                    .eq(RestoreObjectEntity::getAssetIdentity, target.assetIdentity()).last("LIMIT 1"));
            object.setVersionId(upload.versionId()); object.setEtag(upload.etag()); object.setSizeBytes(upload.size());
            object.setSha256(upload.sha256()); object.setEvidenceDigest(sha256(write(upload)));
            object.setObjectStatus("COMMITTED"); objectMapper.updateById(object);
        }
        RestoreCommitEntity commit = new RestoreCommitEntity();
        commit.setIdempotencyKey(blank(idempotencyKey) ? "commit-" + sessionId : idempotencyKey);
        commit.setRestoreSessionId(sessionId); commit.setOrderId(session.getOrderId());
        commit.setRequestDigest(session.getRequestDigest()); commit.setSignedPlanDigest(plan.getSignedPlanDigest());
        commit.setCommitStatus(STATUS_COMMITTED); commit.setResultJson(write(Map.of("objectCount", targets.size())));
        commit.setIdMappingDigest(sha256(String.join(",", targets.keySet()))); commit.setCommittedAt(LocalDateTime.now());
        commitMapper.insert(commit);
        session.setSessionStatus(STATUS_COMMITTED); sessionMapper.updateById(session);
        plan.setPlanStatus("CONSUMED"); planMapper.updateById(plan);
        log.info("恢复提交完成｜订单ID={}｜会话ID={}｜文件数={}", session.getOrderId(), sessionId, targets.size());
        return toSession(session, plan, targets, List.copyOf(uploads.values()), null);
    }

    /** 终止未提交会话；已上传对象保留，便于人工审计和 COS 生命周期规则处理。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public RestoreSession abort(String sessionId, String reason) {
        RestoreSessionEntity session = findForUpdate(sessionId);
        if (STATUS_COMMITTED.equals(session.getSessionStatus())) throw new IllegalStateException("已提交会话不可终止");
        session.setSessionStatus(STATUS_ABORTED); sessionMapper.updateById(session);
        RestorePlanEntity plan = planMapper.selectOne(new LambdaQueryWrapper<RestorePlanEntity>()
                .eq(RestorePlanEntity::getSessionId, session.getId()).last("LIMIT 1"));
        if (plan != null) { plan.setPlanStatus("ABORTED"); planMapper.updateById(plan); }
        log.warn("恢复会话已终止｜订单ID={}｜会话ID={}｜原因={}", session.getOrderId(), sessionId, reason);
        return toSession(session, plan, Map.of(), List.of(), reason);
    }

    /** 将恢复后的对象地址写回原 file_detail ID，既有订单业务关联无需改写。 */
    private void rebindFile(TargetPlan target, UploadedAsset upload, String stableUrl) {
        FileDetail detail = fileMapper.selectIncludingDeleted(target.assetIdentity());
        boolean existing = detail != null;
        if (detail == null) {
            detail = new FileDetail(); detail.setId(target.assetIdentity());
            detail.setOriginalFilename(target.originalFilename());
        }
        detail.setPlatform(target.platform()); detail.setPath(target.path()); detail.setFilename(target.filename());
        // file_detail.url 用远端存储组件返回的稳定访问地址，不能写入临时预签名 URL 或裸对象键。
        detail.setUrl(requireStableAccessUrl(stableUrl, target.assetIdentity())); detail.setSize(upload.size());
        detail.setExt(extension(target.originalFilename()));
        detail.setHashInfo(write(Map.of("sha256", upload.sha256())));
        if (!existing) {
            fileMapper.insert(detail);
        } else {
            // 先恢复历史逻辑删除记录，再由 MyBatis-Plus 写回新的对象定位信息。
            fileMapper.revive(target.assetIdentity());
            markRestoredExistingFile(detail);
            fileMapper.updateById(detail);
        }
    }

    /**
     * 标记既有文件记录已由恢复流程改写。
     *
     * <p>恢复前查询出的实体会携带历史 {@code updateTime}。必须在最终的
     * {@code updateById} 前显式刷新该字段，避免覆盖 {@code revive} SQL 刚写入的更新时间。</p>
     *
     * @param detail 已存在的文件详情记录
     */
    static void markRestoredExistingFile(FileDetail detail) {
        detail.setIsDeleted(0);
        detail.setUpdateTime(LocalDateTime.now());
    }

    /**
     * 大多数订单关系保存 file_detail ID，保留资产身份后无需额外变更；流转卡是例外，
     * 它保存 URL，因此必须在同一提交事务中切换到恢复后的对象键。
     */
    private void rebindUrlOnlyRelations(TargetPlan target, String stableUrl) {
        for (Map<String, Object> relation : target.relations()) {
            if (!"FLOW_CARD".equals(String.valueOf(relation.get("relationKind")))) continue;
            Long relationId = numericId(String.valueOf(relation.get("sourceRecordId")));
            if (relationId == null) throw new RestoreProtocolException(BackupErrorCode.RESTORE_CONFLICT, "流转卡关系标识缺失");
            ProductionRecordEntity record = productionRecordMapper.selectById(relationId);
            if (record == null) throw new RestoreProtocolException(BackupErrorCode.RESTORE_CONFLICT, "流转卡关系已不存在: " + relationId);
            record.setFlowCardFileUrl(requireStableAccessUrl(stableUrl, target.assetIdentity()));
            productionRecordMapper.updateById(record);
        }
    }

    private RestoreSession toSession(RestoreSessionEntity session, boolean includeTargets) {
        RestorePlanEntity plan = planMapper.selectOne(new LambdaQueryWrapper<RestorePlanEntity>()
                .eq(RestorePlanEntity::getSessionId, session.getId()).last("LIMIT 1"));
        Map<String, TargetPlan> targets = plan == null ? Map.of() : readTargets(plan.getUploadTargetsJson());
        return toSession(session, plan, includeTargets ? targets : Map.of(), List.of(), null);
    }
    private RestoreSession toSession(RestoreSessionEntity s, RestorePlanEntity p, Map<String, TargetPlan> targets,
                                     List<UploadedAsset> uploads, String error) {
        Map<String, String> urls = new LinkedHashMap<>();
        Map<String, String> objectKeys = new LinkedHashMap<>();
        targets.forEach((id, target) -> { urls.put(id, target.url()); objectKeys.put(id, target.objectKey()); });
        return new RestoreSession(s.getRestoreSessionId(), s.getOrderId(), s.getSessionStatus(), s.getManifestRevision(),
                s.getManifestSha256(), s.getRelationSetHash(), p == null ? null : p.getSignedPlanDigest(),
                urls, objectKeys, uploads, error);
    }
    private RestoreSessionEntity find(String sessionId) {
        RestoreSessionEntity session = sessionMapper.selectOne(new LambdaQueryWrapper<RestoreSessionEntity>()
                .eq(RestoreSessionEntity::getRestoreSessionId, sessionId).last("LIMIT 1"));
        if (session == null) throw new RestoreProtocolException(BackupErrorCode.SESSION_NOT_FOUND, "恢复会话不存在"); return session;
    }

    /**
     * 在事务内锁定会话行。这样并发的 commit/abort 必须按顺序观察状态，第二个提交会直接命中
     * COMMITTED，而不会再次写入文件关系或重复生成提交审计记录。
     */
    private RestoreSessionEntity findForUpdate(String sessionId) {
        RestoreSessionEntity session = sessionMapper.selectByRestoreSessionIdForUpdate(sessionId);
        if (session == null) throw new RestoreProtocolException(BackupErrorCode.SESSION_NOT_FOUND, "恢复会话不存在");
        return session;
    }

    /**
     * 使用线上存储组件直接读取目标对象元数据，相当于对象存在性/大小 HEAD 校验。
     * 客户端回传的 size、sha256 只作为上传证据，不能单独作为提交依据。
     */
    private RemoteFileInfo verifyRemoteObject(TargetPlan target, UploadedAsset upload) {
        try {
            RemoteFileInfo remote = fileStorageService.getFile(fileInfoForObject(
                    target.platform(), target.path(), target.filename()));
            if (remote == null || remote.getSize() == null) {
                throw new RestoreProtocolException(BackupErrorCode.OBJECT_EVIDENCE_INVALID,
                        "恢复目标对象不存在或无法读取元数据: " + target.assetIdentity());
            }
            if (remote.getSize() != upload.size()) {
                throw new RestoreProtocolException(BackupErrorCode.OBJECT_EVIDENCE_INVALID,
                        "恢复目标对象远端容量与上传证据不一致: " + target.assetIdentity());
            }
            String remoteVersionId = remoteVersionId(remote);
            if (!sameRemoteObjectEvidence(upload.versionId(), remoteVersionId, upload.etag(), remote.getETag())) {
                throw new RestoreProtocolException(BackupErrorCode.OBJECT_EVIDENCE_INVALID,
                        "恢复目标对象版本或 ETag 与上传证据不一致: " + target.assetIdentity());
            }
            requireStableAccessUrl(remote.getUrl(), target.assetIdentity());
            log.info("恢复对象校验通过｜资产ID={}｜对象键={}｜容量={}字节｜版本={}｜ETag={}",
                    target.assetIdentity(), target.objectKey(), remote.getSize(), remoteVersionId, remote.getETag());
            return remote;
        } catch (RestoreProtocolException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            // 预签名上传与服务端元数据读取必须使用完全相同的平台、路径和文件名；
            // 此处保留定位参数和异常栈，便于区分对象路径、COS 权限及网络问题。
            log.warn("恢复对象元数据读取失败｜资产ID={}｜平台={}｜路径={}｜文件名={}｜对象键={}｜异常类型={}｜原因={}",
                    target.assetIdentity(), target.platform(), target.path(), target.filename(), target.objectKey(),
                    ex.getClass().getSimpleName(), ex.getMessage(), ex);
            throw new RestoreProtocolException(BackupErrorCode.STORAGE_TEMPORARY_UNAVAILABLE,
                    "恢复目标对象元数据读取失败: " + target.assetIdentity());
        }
    }

    /**
     * 构造用于服务端对象元数据读取的文件定位信息。
     *
     * <p>{@link FileInfo} 的三参数构造器参数顺序是 {@code basePath/path/filename}，
     * 并不包含平台。恢复对象位于指定 COS 平台时，必须显式设置 platform，避免读取
     * 默认平台或错误的基础目录。</p>
     */
    static FileInfo fileInfoForObject(String platform, String path, String filename) {
        return new FileInfo()
                .setPlatform(platform)
                .setPath(path)
                .setFilename(filename);
    }

    /**
     * 线上业务表中的 URL 字段必须保存可访问的稳定地址，不能降级保存裸 COS 对象键。
     */
    static String requireStableAccessUrl(String url, String assetIdentity) {
        if (blank(url)) {
            throw new RestoreProtocolException(BackupErrorCode.STORAGE_TEMPORARY_UNAVAILABLE,
                    "恢复目标对象未返回可访问地址: " + assetIdentity);
        }
        return url;
    }

    /**
     * HTTP 响应头中的 ETag 常带双引号，而 COS SDK 查询结果通常不带双引号。
     * 比较前仅消除协议表示差异；缺少任意一端时不能把容量相同误当作对象身份相同。
     */
    static boolean sameEtag(String uploadedEtag, String remoteEtag) {
        if (blank(uploadedEtag) || blank(remoteEtag)) {
            return false;
        }
        return normalizeEtag(uploadedEtag).equalsIgnoreCase(normalizeEtag(remoteEtag));
    }

    /**
     * 对象版本是服务端生成的强身份，双方均提供时必须优先匹配；存储未启用版本或 SDK
     * 未返回版本时，才回退到双方均非空的 ETag。当前 FileStorage 只暴露 Content-MD5，
     * 而恢复协议回传 SHA-256，二者不可直接比较，因此不能伪造校验和回退。
     */
    static boolean sameRemoteObjectEvidence(String uploadedVersionId, String remoteVersionId,
                                            String uploadedEtag, String remoteEtag) {
        if (!blank(uploadedVersionId) && !blank(remoteVersionId)) {
            return uploadedVersionId.trim().equals(remoteVersionId.trim());
        }
        return sameEtag(uploadedEtag, remoteEtag);
    }

    /** FileStorage 将 COS 的原始响应头保存在通用 metadata 中。 */
    private static String remoteVersionId(RemoteFileInfo remote) {
        if (remote == null || remote.getMetadata() == null) {
            return null;
        }
        return remote.getMetadata().entrySet().stream()
                .filter(entry -> "x-cos-version-id".equalsIgnoreCase(entry.getKey()))
                .map(Map.Entry::getValue)
                .filter(java.util.Objects::nonNull)
                .map(String::valueOf)
                .filter(value -> !blank(value))
                .findFirst()
                .orElse(null);
    }

    private static String normalizeEtag(String etag) {
        String value = etag == null ? "" : etag.trim();
        if (value.regionMatches(true, 0, "W/", 0, 2)) {
            value = value.substring(2).trim();
        }
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            value = value.substring(1, value.length() - 1);
        }
        return value;
    }
    private List<RestoreAsset> planAssets(PrepareCommand command, OrderManifest currentManifest) {
        if (command.assets() != null && !command.assets().isEmpty()) {
            return command.assets();
        }
        return currentManifest.assets().stream().map(asset -> new RestoreAsset(asset.assetId(), asset.originalFilename(),
                asset.size(), asset.contentSha256(), null, asset.objectKey(), asset.relations())).toList();
    }

    /**
     * 强制恢复允许修复已经丢失的 file_detail：此时当前清单无法解析不应阻断历史包回填。
     * 默认 REJECT 仍必须解析当前清单，以防把历史资产写入已变更的订单关系。
     */
    private OrderManifest resolveCurrentManifest(Long orderId, PrepareCommand command) {
        if (command.manifestSchemaVersion() >= 2) {
            try {
                return manifestService.createRelationshipState(orderId);
            } catch (RuntimeException ex) {
                throw new RestoreProtocolException(BackupErrorCode.RESTORE_CONFLICT,
                        "无法解析线上订单当前关系状态: " + ex.getMessage());
            }
        }
        try {
            return manifestService.createManifest(orderId);
        } catch (RuntimeException ex) {
            if (!"FORCE_OVERWRITE".equals(command.conflictPolicy()) || command.assets() == null || command.assets().isEmpty()) {
                throw new RestoreProtocolException(BackupErrorCode.RESTORE_CONFLICT,
                        "无法解析线上订单当前文件关系: " + ex.getMessage());
            }
            log.warn("强制恢复跳过当前清单校验｜订单ID={}｜原因=线上文件记录/关系已缺失｜详情={}",
                    orderId, ex.getMessage());
            return null;
        }
    }

    /** 校验 ZIP manifest 的资产/关系摘要，拒绝损坏或被篡改的恢复计划输入。 */
    private void validateSnapshotDigests(Long orderId, PrepareCommand command) {
        List<RestoreAsset> assets = command.assets() == null ? List.of() : command.assets();
        if (assets.isEmpty()) return;
        List<String> identities = assets.stream().map(RestoreAsset::assetIdentity).sorted().toList();
        String assetDigest = sha256(write(identities));
        String relationDigest = canonicalRelationSetDigest(assets);
        String relationshipDigest = command.manifestSchemaVersion() >= 2
                ? command.relationshipStateHash() : relationDigest;
        String requestDigest = sha256(orderId + "\n" + command.manifestSha256() + "\n" + assetDigest + "\n" + relationshipDigest);
        // v2 已使用固定字段投影的 relationshipStateHash 绑定关系状态。relationSetHash 是为 v1
        // 保留的原始 Map 摘要，会受 HTTP NON_NULL 是否保留空字段影响，不能再作为 v2 拒绝条件。
        boolean legacyRelationDigestMismatch = command.manifestSchemaVersion() < 2
                && !relationDigest.equals(command.relationSetHash());
        if (!assetDigest.equals(command.assetSetDigest()) || legacyRelationDigestMismatch
                || !requestDigest.equals(command.requestDigest())) {
            log.warn("恢复清单摘要校验失败｜订单ID={}｜资产数={}｜资产摘要[请求={},重算={}]｜关系摘要[请求={},重算={}]｜请求摘要[请求={},重算={}]",
                    orderId, assets.size(), shortHash(command.assetSetDigest()), shortHash(assetDigest),
                    shortHash(command.relationSetHash()), shortHash(relationDigest),
                    shortHash(command.requestDigest()), shortHash(requestDigest));
            throw new RestoreProtocolException(BackupErrorCode.OBJECT_EVIDENCE_INVALID, "恢复清单摘要校验失败");
        }
        if (command.manifestSchemaVersion() >= 2) {
            RelationshipStateHasher.StateDigests state;
            try {
                state = RelationshipStateHasher.summarize(toManifestAssets(command.assets()), toManifestGaps(command.relationGaps()));
            } catch (RuntimeException invalid) {
                throw new RestoreProtocolException(BackupErrorCode.OBJECT_EVIDENCE_INVALID, "恢复 v2 关系状态证据非法");
            }
            if (!state.relationshipStateHash().equals(command.relationshipStateHash())) {
                throw new RestoreProtocolException(BackupErrorCode.OBJECT_EVIDENCE_INVALID, "恢复 v2 关系状态摘要不一致");
            }
        }
        for (RestoreAsset asset : assets) {
            if (blank(asset.assetIdentity()) || asset.size() < 0 || blank(asset.platform())) {
                throw new RestoreProtocolException(BackupErrorCode.OBJECT_EVIDENCE_INVALID, "恢复清单资产字段不完整");
            }
            for (Map<String, Object> relation : asset.relations() == null ? List.<Map<String, Object>>of() : asset.relations()) {
                if (!asset.assetIdentity().equals(String.valueOf(relation.get("originalFileId")))) {
                    throw new RestoreProtocolException(BackupErrorCode.OBJECT_EVIDENCE_INVALID, "恢复清单关联文件标识不一致");
                }
            }
        }
    }

    /**
     * 与备份清单 {@code OrderManifestServiceImpl.relationIdentityDigest} 使用完全相同的数据形状和
     * 规范化规则。不能只对 relations 数组求摘要，否则历史 ZIP 的 relationSetHash 必然不匹配。
     */
    private String canonicalRelationSetDigest(List<RestoreAsset> assets) {
        List<Map<String, Object>> identities = assets.stream().map(asset -> {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("assetIdentity", asset.assetIdentity());
            value.put("relations", asset.relations());
            return value;
        }).toList();
        try {
            ObjectMapper canonical = json.copy()
                    .setSerializationInclusion(JsonInclude.Include.ALWAYS)
                    .configure(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
                    .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
            return sha256(canonical.writeValueAsString(identities));
        } catch (Exception ex) {
            throw new RestoreProtocolException(BackupErrorCode.OBJECT_EVIDENCE_INVALID, "恢复关系摘要计算失败");
        }
    }

    private void verifyManifest(PrepareCommand c, OrderManifest manifest) {
        if (c.manifestSchemaVersion() >= 2) {
            if ("REJECT".equals(c.conflictPolicy())) {
                if (!c.manifestRevision().equals(manifest.revision())
                        || !c.relationshipStateHash().equals(manifest.relationshipStateHash())) {
                    throw new RestoreProtocolException(BackupErrorCode.MANIFEST_CHANGED, "线上订单关系状态已变化，拒绝覆盖恢复");
                }
            } else {
                RestoreRelationshipTransitionPolicy.validateOverwrite(toManifestAssets(c.assets()),
                        toManifestGaps(c.relationGaps()), manifest.assets(), manifest.relationGaps());
            }
            return;
        }
        if ("REJECT".equals(c.conflictPolicy()) && (!c.manifestRevision().equals(manifest.revision())
                || !c.manifestSha256().equals(manifest.revision()))) {
            throw new RestoreProtocolException(BackupErrorCode.MANIFEST_CHANGED, "线上订单文件已变化，拒绝覆盖恢复");
        }
    }

    /**
     * 恢复包不能把任意 file_detail ID 绑定到当前订单。默认冲突策略下，逐条核对当前订单
     * 清单中的关系哈希，确保关系类型、来源记录和原文件 ID 都属于目标订单。
     */
    private void verifyRelationshipOwnership(PrepareCommand command, OrderManifest manifest) {
        if (!"REJECT".equals(command.conflictPolicy()) || command.assets() == null || command.assets().isEmpty()) {
            return;
        }
        Set<String> currentRelationHashes = new HashSet<>();
        for (ManifestAsset asset : manifest.assets()) {
            for (Map<String, Object> relation : asset.relations()) {
                Object hash = relation.get("relationHash");
                if (hash != null) currentRelationHashes.add(String.valueOf(hash));
            }
        }
        for (RestoreAsset asset : command.assets()) {
            for (Map<String, Object> relation : asset.relations() == null ? List.<Map<String, Object>>of() : asset.relations()) {
                String hash = relation.get("relationHash") == null ? null : String.valueOf(relation.get("relationHash"));
                if (blank(hash) || !currentRelationHashes.contains(hash)) {
                    throw new RestoreProtocolException(BackupErrorCode.RESTORE_CONFLICT,
                            "恢复文件关系不属于目标订单或已发生变化: " + asset.assetIdentity());
                }
            }
        }
    }
    private void validateSameRequest(RestoreSessionEntity s, PrepareCommand c) {
        if (!s.getRequestDigest().equals(c.requestDigest())) throw new RestoreProtocolException(BackupErrorCode.IDEMPOTENCY_KEY_REUSED, "幂等键已被其他恢复请求使用");
    }
    static void requirePrepare(Long orderId, PrepareCommand c, String key) {
        if (orderId == null || c == null || blank(c.manifestRevision()) || blank(c.manifestSha256())
                || blank(c.conflictPolicy()) || blank(c.requestDigest()) || blank(c.assetSetDigest())
                || blank(c.relationSetHash()) || blank(key)) throw new IllegalArgumentException("恢复准备参数不完整");
        if (c.manifestSchemaVersion() >= 2 && (blank(c.relationshipStateHash())
                || !("COMPLETE".equals(c.backupCompleteness()) || "INCOMPLETE".equals(c.backupCompleteness())))) {
            throw new IllegalArgumentException("恢复 v2 关系状态参数不完整");
        }
        // 空文件订单无需恢复；拒绝创建注定无法提交的空会话，且此类业务拒绝不应进入重试。
        if (c.assets() == null || c.assets().isEmpty()) {
            throw new RestoreProtocolException(BackupErrorCode.RESTORE_CONFLICT, "恢复订单不含关联文件，无需创建恢复会话");
        }
    }
    private Map<String, TargetPlan> readTargets(String value) {
        try { return json.readValue(value, new TypeReference<LinkedHashMap<String, TargetPlan>>() {}); }
        catch (Exception ex) { throw new IllegalStateException("恢复计划对象数据损坏", ex); }
    }

    private void revalidateBeforeCommit(RestoreSessionEntity session, RestorePlanEntity plan,
                                        Map<String, TargetPlan> targets) {
        if (session.getManifestSchemaVersion() == null || session.getManifestSchemaVersion() < 2) return;
        OrderMainEntity lockedOrder = orderMapper.selectOne(new LambdaQueryWrapper<OrderMainEntity>()
                .eq(OrderMainEntity::getId, session.getOrderId()).last("LIMIT 1 FOR UPDATE"));
        if (lockedOrder == null) {
            throw new RestoreProtocolException(BackupErrorCode.RESTORE_CONFLICT, "提交前订单已删除或不存在");
        }
        OrderManifest current;
        try {
            current = manifestService.createRelationshipStateForUpdate(session.getOrderId());
        } catch (RestoreProtocolException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new RestoreProtocolException(BackupErrorCode.RESTORE_CONFLICT,
                    "提交前无法解析线上订单当前关系状态: " + ex.getMessage());
        }
        if ("REJECT".equals(session.getConflictPolicy())) {
            if (!session.getManifestRevision().equals(current.revision())
                    || !session.getRelationshipStateHash().equals(current.relationshipStateHash())) {
                throw new RestoreProtocolException(BackupErrorCode.MANIFEST_CHANGED, "恢复准备后线上关系状态已变化");
            }
            return;
        }
        List<ManifestAsset> backupAssets = targets.values().stream().map(target -> new ManifestAsset(
                target.assetIdentity(), "RESTORE", target.objectKey(), target.originalFilename(),
                target.expectedSha256(), target.expectedSize(), target.relations())).toList();
        RestoreRelationshipTransitionPolicy.validateOverwrite(backupAssets, readGaps(plan.getRelationGapsJson()),
                current.assets(), current.relationGaps());
    }

    private List<com.yigongbao.module.backup.manifest.model.RelationGap> readGaps(String value) {
        if (blank(value)) return List.of();
        try {
            List<RestoreSessionService.RelationGap> gaps = json.readValue(value, new TypeReference<List<RestoreSessionService.RelationGap>>() {});
            return toManifestGaps(gaps);
        } catch (Exception ex) {
            throw new RestoreProtocolException(BackupErrorCode.OBJECT_EVIDENCE_INVALID, "恢复计划关系缺口证据损坏");
        }
    }

    private static List<ManifestAsset> toManifestAssets(List<RestoreAsset> assets) {
        return (assets == null ? List.<RestoreAsset>of() : assets).stream().map(asset -> new ManifestAsset(
                asset.assetIdentity(), "RESTORE", value(asset.sourceObjectKey(), "restore"),
                asset.originalFilename(), asset.sha256(), asset.size(), asset.relations())).toList();
    }

    private static List<com.yigongbao.module.backup.manifest.model.RelationGap> toManifestGaps(List<RestoreSessionService.RelationGap> gaps) {
        return (gaps == null ? List.<RestoreSessionService.RelationGap>of() : gaps).stream().map(gap -> new com.yigongbao.module.backup.manifest.model.RelationGap(
                gap.relationKind(), gap.sourceRecordId(), gap.relationOwnerKey(), gap.relationValue(),
                gap.originalFileId(), gap.reasonCode(), gap.reason(), gap.relationHash())).toList();
    }

    private static String value(String value, String fallback) { return blank(value) ? fallback : value; }
    private String write(Object value) { try { return json.writeValueAsString(value); } catch (Exception ex) { throw new IllegalStateException("恢复数据序列化失败", ex); } }
    private static String safeFilename(String assetId, String name) { return assetId + "-" + (blank(name) ? "file" : name.replaceAll("[\\\\/:*?\"<>|]", "_")); }
    private static String extension(String name) { int dot = name == null ? -1 : name.lastIndexOf('.'); return dot < 0 ? null : name.substring(dot + 1); }
    private static Long numericId(String value) { try { return Long.valueOf(value); } catch (Exception ignored) { return null; } }
    private static boolean blank(String value) { return value == null || value.isBlank(); }
    /** 为历史缺失哈希的对象生成数据库可持久化的计划值。 */
    static String plannedSha256(String sourceSha256) {
        return sourceSha256 == null ? "" : sourceSha256;
    }

    /** 将已终止会话的幂等键保留为审计键，释放原键供相同恢复请求重新准备。 */
    static String retiredIdempotencyKey(String originalKey, String sessionId) {
        return "aborted-" + sha256((originalKey == null ? "" : originalKey) + "|" + (sessionId == null ? "" : sessionId));
    }

    private static String sha256(String value) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); } catch (Exception ex) { throw new IllegalStateException(ex); } }
    private static String shortHash(String value) { return blank(value) ? "-" : value.substring(0, Math.min(12, value.length())); }
    private record TargetPlan(String assetIdentity, String platform, String path, String filename, String objectKey,
                              String url, String originalFilename, long expectedSize, String expectedSha256,
                              List<Map<String, Object>> relations) {
        private TargetPlan { relations = relations == null ? List.of() : List.copyOf(relations); }
    }
}
