package com.yigongbao.module.basic.file.service.impl;

import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.module.basic.file.config.FileStorageProperties;
import com.yigongbao.module.basic.file.service.OrderFileDisplay;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OrderFileDisplayTest {
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "preview, image/png, 影像.png, image/png, inline",
            "preview, application/octet-stream, bone.stl, model/stl, inline",
            "preview, text/html, document.html, application/octet-stream, attachment",
            "thumbnail, image/png, image.png, image/png, inline"
    })
    void rendersTheGrantedMediaWithItsDisplayName(String mode, String type, String name,
                                                  String expectedType, String disposition) throws Exception {
        StringRedisTemplate redis = mock();
        ValueOperations<String,String> values = mock();
        when(redis.opsForValue()).thenReturn(values);
        var recorder = mock(FileRecorderService.class);
        var storage = mock(org.dromara.x.file.storage.core.FileStorageService.class);
        var service = new FileServiceImpl(storage, recorder, new FileStorageProperties(), null, null, redis);
        String ticket = java.util.UUID.randomUUID().toString();
        when(values.get("file:display:" + ticket)).thenReturn("123\n" + name + "\n" + mode);
        var detail = new com.yigongbao.module.basic.file.entity.FileDetail();
        detail.setContentType(type);
        detail.setThContentType(type);
        detail.setThFilename("thumb.png");
        var file = new org.dromara.x.file.storage.core.FileInfo();
        when(recorder.getDetailById("123")).thenReturn(detail);
        when(recorder.getById("123")).thenReturn(file);
        var download = mock(org.dromara.x.file.storage.core.Downloader.class);
        if (mode.equals("thumbnail")) when(storage.downloadTh(file)).thenReturn(download);
        else when(storage.download(file)).thenReturn(download);
        byte[] original = {0, 1, 31, 127};
        doAnswer(call -> {
            call.<java.io.OutputStream>getArgument(0).write(original);
            return null;
        }).when(download).outputStream(any());
        var response = new MockHttpServletResponse();
        service.downloadDisplayFile(ticket, response);
        assertEquals(expectedType, response.getContentType());
        var header = org.springframework.http.ContentDisposition.parse(response.getHeader("Content-Disposition"));
        assertEquals(disposition, header.getType());
        assertEquals(name, header.getFilename());
        assertArrayEquals(original, response.getContentAsByteArray());
        assertEquals("nosniff", response.getHeader("X-Content-Type-Options"));
    }

    @Test
    void directDownloadFindsTheActualOrderForAnArchivedPackageFile() throws Exception {
        var ds = new org.springframework.jdbc.datasource.DriverManagerDataSource("jdbc:h2:mem:display;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        var jdbc = new org.springframework.jdbc.core.JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE order_main (id BIGINT, order_code VARCHAR, public_order_code VARCHAR)");
        jdbc.execute("CREATE TABLE design_package (id BIGINT, order_id BIGINT, file_id VARCHAR, package_code VARCHAR, package_seq INT)");
        jdbc.execute("CREATE TABLE design_package_file (id BIGINT, package_id BIGINT, file_id VARCHAR)");
        jdbc.update("INSERT INTO order_main VALUES (1, 'REAL', 'PUBLIC')");
        jdbc.update("INSERT INTO design_package VALUES (2, 1, 'archive', 'REAL-003', 3)");
        jdbc.update("INSERT INTO design_package_file VALUES (3, 2, 'model')");
        var configuration = new com.baomidou.mybatisplus.core.MybatisConfiguration();
        configuration.setEnvironment(new org.apache.ibatis.mapping.Environment("test", new org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory(), ds));
        configuration.addMapper(com.yigongbao.module.basic.file.mapper.FileDetailMapper.class);
        try (var session = new com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder().build(configuration).openSession()) {
            var mapper = session.getMapper(com.yigongbao.module.basic.file.mapper.FileDetailMapper.class);
            var recorder = mock(FileRecorderService.class, CALLS_REAL_METHODS);
            org.springframework.test.util.ReflectionTestUtils.setField(recorder, "baseMapper", mapper);
            var file = new com.yigongbao.module.basic.file.entity.FileDetail();
            file.setId("archive");
            file.setExt("zip");
            file.setObjectType("10.4");
            file.setOriginalFilename("REAL-003.zip");
            assertEquals("PUBLIC-003.zip", recorder.downloadName(file));
            file.setId("model");
            file.setExt("stl");
            file.setObjectType("10.19");
            file.setOriginalFilename("REAL-bone.stl");
            assertEquals("PUBLIC-bone.stl", recorder.downloadName(file));
        }
    }

    @Test
    void oldPathIsStreamedUsingOnlyTicketBoundIdAndDisplayName() throws Exception {
        StringRedisTemplate redis = mock();
        ValueOperations<String,String> values = mock();
        when(redis.opsForValue()).thenReturn(values);
        var recorder = mock(FileRecorderService.class);
        var original = new org.dromara.x.file.storage.core.FileInfo();
        original.setId("123");
        original.setUrl("https://storage/REAL-1/REAL-1-03.zip");
        when(recorder.getByUrl("https://storage/REAL-1/REAL-1-03.zip")).thenReturn(original);
        var service = spy(new FileServiceImpl(null, recorder, new FileStorageProperties(), null, null, redis));
        var request = new MockHttpServletRequest();
        request.setContextPath("/api");
        request.setServerName("media.example.test");
        request.setServerPort(8443);
        request.addHeader("X-Forwarded-Proto", "https");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        try {
            String url = OrderFileDisplay.url(service, "https://storage/REAL-1/REAL-1-03.zip", "123", "PUBLIC-03\r\nfolder/name.zip", "REAL-1");
            assertTrue(url.startsWith("https://media.example.test:8443/api/files/public/order-display/"));
            assertFalse(url.contains("REAL-1"));
            String token = url.substring(url.lastIndexOf('/') + 1);
            String key = "file:display:" + token;
            verify(values).set(key, "123\nPUBLIC-03__folder_name.zip\ndownload", Duration.ofMinutes(10));
            when(values.get(key)).thenReturn("123\nPUBLIC-03__folder_name.zip\ndownload", "123\nPUBLIC-03__folder_name.zip", null);
            var response = new MockHttpServletResponse();
            var secondInstance = spy(new FileServiceImpl(null, null, new FileStorageProperties(), null, null, redis));
            doNothing().when(secondInstance).download("123", "PUBLIC-03__folder_name.zip", response);
            secondInstance.downloadDisplayFile(token, response);
            secondInstance.downloadDisplayFile(token, response);
            verify(secondInstance, times(2)).download("123", "PUBLIC-03__folder_name.zip", response);
            assertThrows(BusinessException.class, () -> secondInstance.downloadDisplayFile(token, response));
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
    }
}
