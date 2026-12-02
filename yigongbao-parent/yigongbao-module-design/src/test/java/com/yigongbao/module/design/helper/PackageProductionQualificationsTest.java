package com.yigongbao.module.design.helper;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.module.design.mapper.DesignPackageMapper;
import com.yigongbao.module.system.org.mapper.OrgMapper;
import java.util.List;
import java.util.Set;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.*;

class PackageProductionQualificationsTest {
    @Test
    void usesOriginalOrganizationAndOnlyActivePackagesWhenQualificationIsMissing() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:package_qualifications;MODE=MySQL");
        var config = new MybatisConfiguration();
        config.setEnvironment(new Environment("qualification", new JdbcTransactionFactory(), source));
        config.addMapper(DesignPackageMapper.class);
        config.addMapper(OrgMapper.class);
        try (var session = new MybatisSqlSessionFactoryBuilder().build(config).openSession(true);
             var sql = session.getConnection().createStatement()) {
            sql.execute("CREATE TABLE sys_org(id BIGINT PRIMARY KEY, qualification_type INT, is_deleted INT)");
            sql.execute("INSERT INTO sys_org VALUES(41,1,0),(42,2,0),(43,NULL,0),(44,1,1)");
            sql.execute("CREATE TABLE design_package(id BIGINT PRIMARY KEY, order_id BIGINT, batch_id BIGINT, is_deleted INT)");
            sql.execute("CREATE TABLE design_package_batch(id BIGINT PRIMARY KEY, order_id BIGINT, status VARCHAR(24), is_deleted INT)");
            var rules = new PackageProductionQualifications(session.getMapper(OrgMapper.class), session.getMapper(DesignPackageMapper.class), org.mockito.Mockito.mock());
            var medicalOrg = order(100L, 41L);
            var nonMedicalOrg = order(101L, 42L);
            var unknownOrg = order(102L, null);
            var nonMedicalOrder = order(107L, 41L);
            medicalOrg.setOrderType(1);
            nonMedicalOrg.setOrderType(1);
            var remote = order(106L, 41L);
            remote.setOrderType(1);
            remote.setNeedsPhysicalDelivery(2);
            assertEquals(Set.of(100L), rules.medicalOrderIds(List.of(medicalOrg, nonMedicalOrg, unknownOrg,
                    order(103L, 43L), order(104L, 44L), order(105L, 45L), remote, nonMedicalOrder)));
            var pkg = new com.yigongbao.module.design.entity.DesignPackageEntity();
            pkg.setId(4L);
            pkg.setOrderId(102L);
            sql.execute("CREATE TABLE production_record(design_package_id BIGINT, order_id BIGINT, order_type INT, processing_application_id BIGINT, is_deleted INT)");
            sql.execute("CREATE TABLE design_processing_application(package_id BIGINT, order_id BIGINT, status VARCHAR(24), is_deleted INT)");
            for (String table : List.of("design_product","design_instruction","design_drawing"))
                sql.execute("CREATE TABLE " + table + "(package_id BIGINT, order_id BIGINT, is_deleted INT)");
            sql.execute("INSERT INTO design_package_batch VALUES(7,102,'CANCELLED',0),(8,102,'COMPLETED',1)");
            sql.execute("INSERT INTO design_package VALUES(1,102,7,0),(2,102,8,0),(3,102,NULL,1),(4,102,NULL,0),(5,199,NULL,0)");
            sql.execute("INSERT INTO design_product VALUES(1,102,0),(2,102,0),(3,102,0),(5,199,0)");
            sql.execute("INSERT INTO design_package VALUES(7,107,NULL,0)");
            var nonMedicalPkg = new com.yigongbao.module.design.entity.DesignPackageEntity();
            nonMedicalPkg.setId(7L);
            nonMedicalPkg.setOrderId(107L);
            assertThrows(BusinessException.class, () -> rules.requireBranchAllowed(nonMedicalOrder, nonMedicalPkg, 1));
            assertDoesNotThrow(() -> rules.requireBranchAllowed(nonMedicalOrder, nonMedicalPkg, 2));
            sql.execute("INSERT INTO design_product VALUES(7,107,0)");
            session.clearCache();
            assertThrows(BusinessException.class, () -> rules.requireBranchAllowed(nonMedicalOrder, nonMedicalPkg, 1));
            assertThrows(BusinessException.class, () -> rules.requireBranchAllowed(unknownOrg, pkg, 1));
            assertDoesNotThrow(() -> rules.requireBranchAllowed(unknownOrg, pkg, 2));
            unknownOrg.setOrderType(1);
            assertDoesNotThrow(() -> rules.requireBranchAllowed(unknownOrg, pkg, 2));
            sql.execute("INSERT INTO design_package VALUES(6,102,NULL,0)");
            sql.execute("INSERT INTO design_product VALUES(6,102,0)");
            session.clearCache();
            assertThrows(BusinessException.class, () -> rules.requireBranchAllowed(unknownOrg, pkg, 2));

        }
    }

    private static OrderMainEntity order(long id, Long orgId) {
        var order = new OrderMainEntity();
        order.setId(id);
        order.setOrgId(orgId);
        order.setDesignerId(41L);
        order.setOrderType(2);
        order.setNeedsPhysicalDelivery(1);
        return order;
    }
}
