package com.yms.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.mysql.MySQLContainer;

/** 테스트 애플리케이션 컨텍스트에 독립적인 MySQL 데이터베이스를 연결합니다. */
@TestConfiguration(proxyBeanMethods = false)
public class MysqlTestConfiguration {

    @Bean
    @ServiceConnection
    MySQLContainer mysql() {
        return new MySQLContainer("mysql:8.4").withDatabaseName("yms_test");
    }
}
