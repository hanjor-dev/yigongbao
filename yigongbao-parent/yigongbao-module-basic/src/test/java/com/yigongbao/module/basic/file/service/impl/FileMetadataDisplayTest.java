package com.yigongbao.module.basic.file.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yigongbao.module.basic.file.config.FileStorageProperties;
import com.yigongbao.module.basic.file.controller.FileController;
import com.yigongbao.module.basic.file.entity.FileDetail;
import com.yigongbao.module.basic.file.mapper.FileDetailMapper;
import java.io.OutputStream;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.dromara.x.file.storage.core.Downloader;
import org.dromara.x.file.storage.core.FileInfo;
import org.dromara.x.file.storage.core.upload.UploadPretreatment;
import com.yigongbao.module.basic.file.provider.FileUploadConfigProvider;
import org.dromara.x.file.storage.core.FileStorageService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.ContentDisposition;
import org.springframework.http.MediaType;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

class FileMetadataDisplayTest {
    private final FileRecorderService recorder = mock(FileRecorderService.class, CALLS_REAL_METHODS);
    private final FileStorageService storage = mock();
    private final StringRedisTemplate redis = mock();
    private final FileUploadConfigProvider uploadConfig = mock();
    private final FileServiceImpl service = new FileServiceImpl(storage, recorder, new FileStorageProperties(), uploadConfig, null, redis);
    private final FileDetail detail = new FileDetail();
    private final byte[] bytes = {41, 25, 7};
    private SqlSession session;
    private MockMvc mvc;
    private JdbcTemplate jdbc;
    private final AtomicInteger queries = new AtomicInteger();

    @BeforeEach
    void setUp() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE order_main (id BIGINT, order_code VARCHAR, public_order_code VARCHAR)");
        jdbc.execute("CREATE TABLE order_file (order_id BIGINT, file_id VARCHAR)");
        jdbc.update("INSERT INTO order_main VALUES (42, '202604150001', 'YG8J1K2A')");
        jdbc.update("INSERT INTO order_file VALUES (42, 'moved')");
        var configuration = new MybatisConfiguration();
        configuration.setLocalCacheScope(org.apache.ibatis.session.LocalCacheScope.STATEMENT);
        configuration.setEnvironment(new Environment("test", new JdbcTransactionFactory(), ds));
        configuration.addInterceptor(new QueryCounter(queries));
        configuration.addMapper(FileDetailMapper.class);
        session = new MybatisSqlSessionFactoryBuilder().build(configuration).openSession();
        ReflectionTestUtils.setField(recorder, "baseMapper", session.getMapper(FileDetailMapper.class));
        detail.setId("moved");
        detail.setObjectId("42");
        detail.setObjectType("10.1");
        detail.setPath("classic-cases/202604150001/");
        detail.setUrl("https://media/" + detail.getPath() + "a.png");
        detail.setThUrl(detail.getUrl() + ".thumb.png");
        detail.setThFilename("a.thumb.png");
        detail.setContentType("image/png");
        detail.setThContentType("image/png");
        detail.setExt("png");
        detail.setOriginalFilename("202604150001-scan.png");
        doReturn(detail).when(recorder).getDetailById("moved");
        doReturn(List.of(detail)).when(recorder).list(any(Wrapper.class));
        var file = new FileInfo();
        file.setId(detail.getId());
        file.setUrl(detail.getUrl());
        doReturn(file).when(recorder).getById("moved");
        doReturn(file).when(recorder).getByUrl(detail.getUrl());
        var downloader = mock(Downloader.class);
        when(storage.download(file)).thenReturn(downloader);
        when(storage.downloadTh(file)).thenReturn(downloader);
        doAnswer(call -> { call.<OutputStream>getArgument(0).write(bytes); return null; }).when(downloader).outputStream(any());
        mvc = MockMvcBuilders.standaloneSetup(new FileController(service)).build();
    }

    @AfterEach
    void tearDown() {
        session.close();
        jdbc.execute("DROP ALL OBJECTS");
        RequestContextHolder.resetRequestAttributes();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void genericMetadataReturnsDisplayNamesAndAuthenticatedFileLinks(boolean list) throws Exception {
        var request = list ? post("/api/basic/file/list").contentType(MediaType.APPLICATION_JSON)
                .content("{\"bizType\":\"10.1\",\"bizId\":42}") : get("/api/basic/file/moved");
        var response = mvc.perform(request.contextPath("/api").header("X-Forwarded-Proto", "https")).andReturn().getResponse();
        assertEquals(200, response.getStatus());
        assertFalse(response.getContentAsString().contains("202604150001"), response.getContentAsString());
        var data = new ObjectMapper().readTree(response.getContentAsString()).get("data");
        var view = list ? data.get(0) : data;
        assertEquals("YG8J1K2A-scan.png", view.get("fileName").asText());
        for (String field : List.of("fileUrl", "thUrl", "downloadUrl")) {
            var link = java.net.URI.create(view.get(field).asText());
            assertEquals("https", link.getScheme());
            assertEquals("localhost", link.getHost());
            assertTrue(link.getPath().startsWith("/api/basic/file/"));
            var linked = mvc.perform(get(link).contextPath("/api")).andReturn().getResponse();
            assertEquals(200, linked.getStatus());
            assertArrayEquals(bytes, linked.getContentAsByteArray());
            var disposition = ContentDisposition.parse(linked.getHeader("Content-Disposition"));
            assertEquals("YG8J1K2A-scan.png", disposition.getFilename());
            assertEquals(field.equals("downloadUrl") ? "attachment" : "inline", disposition.getType());
        }
        verifyNoInteractions(redis);
        assertEquals(detail.getUrl(), service.getById("moved").getFileUrl());
        assertEquals(detail.getOriginalFilename(), service.listByBiz("10.1", 42L).getFirst().getFileName());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void linkedUploadReturnsTheSameDisplayMetadataAsTheFileDetail(boolean batch) throws Exception {
        when(uploadConfig.getMaxSizeMb("design.report")).thenReturn(1);
        detail.setObjectType("10.5");
        jdbc.execute("CREATE TABLE file_detail (id VARCHAR, object_id BIGINT, object_type VARCHAR)");
        jdbc.update("INSERT INTO file_detail VALUES ('moved', 42, '10.5')");
        var upload = mock(UploadPretreatment.class, RETURNS_SELF);
        when(storage.of(any())).thenReturn(upload);
        var uploaded = new FileInfo().setId(detail.getId()).setUrl(detail.getUrl());
        when(upload.upload()).thenReturn(uploaded);

        var request = multipart(batch ? "/basic/file/upload-multiple-with-biz" : "/basic/file/upload-and-link")
                .file(new org.springframework.mock.web.MockMultipartFile(batch ? "files" : "file",
                        detail.getOriginalFilename(), "image/png", bytes))
                .param("bizType", "10.5").param("bizId", "42");
        var json = new ObjectMapper();
        var receipt = json.readTree(mvc.perform(request).andReturn().getResponse().getContentAsByteArray()).get("data");
        var row = batch ? receipt.get(0) : receipt;
        assertEquals("YG8J1K2A-scan.png", row.get("fileName").asText());
        assertFalse(receipt.toString().contains("202604150001"));
        var lookup = mvc.perform(get("/basic/file/moved")).andReturn().getResponse();
        assertEquals(json.readTree(lookup.getContentAsByteArray()).get("data"), row);
        var downloaded = mvc.perform(get(java.net.URI.create(row.get("downloadUrl").asText()))).andReturn().getResponse();
        assertArrayEquals(bytes, downloaded.getContentAsByteArray());
        assertEquals(detail.getOriginalFilename(), service.getById("moved").getFileName());
    }

    @Test
    void listProjectsThePersistedFileTypeWhenTheDatabaseMatchesAnEquivalentType() throws Exception {
        var response = mvc.perform(post("/basic/file/list").contentType(MediaType.APPLICATION_JSON)
                .content("{\"bizType\":\"10.1 \",\"bizId\":42}")).andReturn().getResponse();
        assertFalse(response.getContentAsString().contains("202604150001"));
        assertTrue(response.getContentAsString().contains("YG8J1K2A-scan.png"));
    }

    @Intercepts(@Signature(type = StatementHandler.class, method = "prepare", args = {Connection.class, Integer.class}))
    private record QueryCounter(AtomicInteger queries) implements Interceptor {
        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            queries.incrementAndGet();
            return invocation.proceed();
        }
    }

    @Test
    void flowCardAndInstructionUseAllRegisteredOwnersForDownload() throws Exception {
        detail.setObjectType("10.8");
        detail.setObjectId(null);
        detail.setExt("xlsx");
        detail.setOriginalFilename("王小明流转卡.xlsx");
        jdbc.execute("CREATE TABLE design_instruction (order_id BIGINT, template_file_id VARCHAR, revised_file_id VARCHAR)");
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(jdbc.getDataSource());
        jdbc.update("INSERT INTO file_detail (id, url, object_type, ext, original_filename) VALUES (?, ?, '10.8', 'xlsx', ?)",
                detail.getId(), detail.getUrl(), detail.getOriginalFilename());
        doCallRealMethod().when(recorder).getDetailById(detail.getId());
        jdbc.execute("CREATE TABLE production_record (order_id BIGINT, flow_card_file_url VARCHAR_IGNORECASE)");
        jdbc.update("INSERT INTO production_record VALUES (42, ?)", detail.getUrl());
        assertDownloadName("王小明流转卡.xlsx");
        jdbc.update("UPDATE file_detail SET original_filename = '202604150001-流转卡.xlsx' WHERE id = 'moved'");
        assertDownloadName("YG8J1K2A-流转卡.xlsx");
        jdbc.update("INSERT INTO design_instruction VALUES (42, 'moved', 'moved')");
        assertDownloadName("YG8J1K2A-流转卡.xlsx");
        jdbc.update("INSERT INTO production_record VALUES (404, ?)", detail.getUrl());
        assertDownloadName("download.xlsx");
        jdbc.update("DELETE FROM production_record WHERE order_id = 404");
        jdbc.update("INSERT INTO order_main VALUES (43, 'OTHER', 'YGOTHER')");
        jdbc.update("INSERT INTO design_instruction VALUES (43, NULL, 'moved')");
        assertDownloadName("download.xlsx");
        jdbc.update("DELETE FROM design_instruction");
        jdbc.update("UPDATE production_record SET flow_card_file_url = UPPER(flow_card_file_url)");
        assertDownloadName("download.xlsx");
    }

    @Test
    void resolvesEveryFileAssociationUsingThePersistedType() {
        jdbc.execute("CREATE TABLE file_detail (id VARCHAR, object_type VARCHAR, object_id VARCHAR)");
        jdbc.execute("CREATE TABLE design_package (id BIGINT, order_id BIGINT, file_id VARCHAR, package_code VARCHAR, package_seq INT)");
        jdbc.execute("CREATE TABLE design_package_file (id BIGINT, package_id BIGINT, file_id VARCHAR)");
        jdbc.execute("CREATE TABLE design_package_file_screenshot (package_file_id BIGINT, file_id VARCHAR)");
        jdbc.execute("CREATE TABLE design_model (order_id BIGINT, file_id VARCHAR)");
        jdbc.execute("CREATE TABLE design_drawing (order_id BIGINT, template_file_id VARCHAR, revised_file_id VARCHAR)");
        jdbc.execute("CREATE TABLE design_instruction (order_id BIGINT, template_file_id VARCHAR, revised_file_id VARCHAR)");
        jdbc.execute("CREATE TABLE production_record (order_id BIGINT, flow_card_file_url VARCHAR)");
        jdbc.execute("CREATE TABLE design_processing_application (id BIGINT, order_id BIGINT)");
        jdbc.execute("CREATE TABLE design_processing_application_document (application_id BIGINT, file_id VARCHAR)");
        jdbc.update("INSERT INTO order_file VALUES (42,'1'),(42,'2'),(42,'3'),(42,'20')");
        jdbc.update("INSERT INTO design_package VALUES (7,42,'4','202604150001-003',3)");
        jdbc.update("INSERT INTO design_package_file VALUES (8,7,'19')");
        jdbc.update("INSERT INTO design_package_file_screenshot VALUES (8,'18')");
        jdbc.update("INSERT INTO design_model VALUES (42,'6')");
        jdbc.update("INSERT INTO design_drawing VALUES (42,'drawing-template','7'), (42, '7', NULL)");
        jdbc.update("INSERT INTO design_instruction VALUES (42,'8','instruction-revision')");
        jdbc.update("INSERT INTO file_detail VALUES ('5','10.5','42'),('21','10.21','42')");
        jdbc.update("INSERT INTO design_processing_application VALUES (7,42)");
        jdbc.update("INSERT INTO design_processing_application_document VALUES (7,'22')");
        var files = new ArrayList<FileDetail>();
        for (int type : List.of(1, 2, 3, 4, 5, 6, 7, 8, 18, 19, 20, 21, 22)) {
            var file = new FileDetail();
            file.setId(String.valueOf(type));
            file.setObjectType("10." + type);
            file.setOriginalFilename("202604150001-模型.png");
            file.setExt("png");
            files.add(file);
        }
        var names = recorder.downloadNames(files);
        for (FileDetail file : files) {
            assertEquals(file.getId().equals("4") ? "YG8J1K2A-003.png" : "YG8J1K2A-模型.png",
                    names.get(file.getId()), file.getObjectType());
        }
    }

    private void assertDownloadName(String expected) throws Exception {
        var response = mvc.perform(get("/basic/file/download/moved")).andReturn().getResponse();
        assertArrayEquals(bytes, response.getContentAsByteArray());
        assertEquals(expected, ContentDisposition.parse(response.getHeader("Content-Disposition")).getFilename());
    }

    @Test
    void largeFileListResolvesOwnersInBatchesWithoutLosingOrderOrNames() {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
        var files = new ArrayList<FileDetail>();
        for (int i = 0; i < 1003; i++) {
            var file = new FileDetail();
            file.setId("batch-" + i);
            file.setObjectType("10.1");
            file.setExt("png");
            file.setOriginalFilename("202604150001-" + i + ".png");
            files.add(file);
        }
        jdbc.batchUpdate("INSERT INTO order_file VALUES (42, ?)", files, 500,
                (statement, file) -> statement.setString(1, file.getId()));
        jdbc.update("INSERT INTO order_main VALUES (43, 'OTHER', 'YGOTHER')");
        jdbc.update("INSERT INTO order_file VALUES (43, 'batch-1001'), (42, 'batch-0')");
        jdbc.update("DELETE FROM order_file WHERE file_id = 'batch-1002'");
        doReturn(files).when(recorder).list(any(Wrapper.class));
        var views = service.listDisplayMetadata("10.1", 42L);
        assertEquals(1003, views.size());
        for (int i = 0; i < 1001; i++) {
            assertEquals("YG8J1K2A-" + i + ".png", views.get(i).getFileName());
        }
        assertEquals("download.png", views.get(1001).getFileName());
        assertEquals("download.png", views.get(1002).getFileName());
        assertTrue(queries.get() <= 5, "owner SQL statements: " + queries.get());
    }

    @Test
    void unknownOriginalUrlCannotIssueATicketForAnotherFileId() {
        doReturn(null).when(recorder).getByUrl("https://unregistered/file.png");
        assertNull(service.createDisplayUrl("moved", "https://unregistered/file.png", "scan.png"));
        verifyNoInteractions(redis);
    }

    @Test
    void unrelatedFileKeepsItsExistingMetadata() throws Exception {
        detail.setObjectType("10.15");
        var response = mvc.perform(get("/basic/file/moved")).andReturn().getResponse();
        var view = new ObjectMapper().readTree(response.getContentAsString()).get("data");
        assertEquals(detail.getOriginalFilename(), view.get("fileName").asText());
        assertEquals(detail.getUrl(), view.get("fileUrl").asText());
        assertEquals(detail.getPath(), view.get("filePath").asText());
        assertEquals(detail.getThUrl(), view.get("thUrl").asText());
    }

    @Test
    void approvalDownloadUsesTheOrderFileOwnerForItsResponseHeader() throws Exception {
        detail.setObjectType("10.20");
        detail.setObjectId("99");
        jdbc.update("INSERT INTO order_main VALUES (99, 'OTHER', 'WRONG')");
        var response = mvc.perform(get("/basic/file/download/moved")).andReturn().getResponse();
        assertArrayEquals(bytes, response.getContentAsByteArray());
        assertEquals("YG8J1K2A-scan.png", ContentDisposition.parse(response.getHeader("Content-Disposition")).getFilename());
        jdbc.update("INSERT INTO order_file VALUES (99, 'moved')");
        response = mvc.perform(get("/basic/file/download/moved")).andReturn().getResponse();
        assertEquals("download.png", ContentDisposition.parse(response.getHeader("Content-Disposition")).getFilename());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void classicCaseTicketServesTheMovedObjectEvenWhenTheStoredIdIsStale(boolean preview) throws Exception {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
        ValueOperations<String, String> values = mock();
        var tickets = new HashMap<String, String>();
        when(redis.opsForValue()).thenReturn(values);
        doAnswer(call -> tickets.put(call.getArgument(0), call.getArgument(1))).when(values).set(anyString(), anyString(), any(java.time.Duration.class));
        when(values.get(anyString())).thenAnswer(call -> tickets.get(call.<String>getArgument(0)));
        doReturn(null).when(recorder).getDetailById("obsolete");
        String name = "YG8J1K2A-scan.png";
        String url = preview ? service.createDisplayPreviewUrl("obsolete", detail.getUrl(), name, false)
                : service.createDisplayUrl("obsolete", detail.getUrl(), name);
        assertTrue(tickets.containsValue("moved\n" + name + "\n" + (preview ? "preview" : "download")), tickets.toString());
        var response = new MockHttpServletResponse();
        service.downloadDisplayFile(url.substring(url.lastIndexOf('/') + 1), response);
        assertArrayEquals(bytes, response.getContentAsByteArray());
        assertEquals(name, ContentDisposition.parse(response.getHeader("Content-Disposition")).getFilename());
    }
}
