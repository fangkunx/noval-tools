package com.noval.workbench.infrastructure.config;

import org.sqlite.SQLiteDataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;

/**
 * SQLite 数据源配置（workbench 主数据源）
 */
@Configuration
public class DataSourceConfig {

    /** SQLite busy_timeout，避免后台任务并发写库时立即报 database is locked */
    private static final int SQLITE_BUSY_TIMEOUT_MS = 5000;

    @Bean
    @Primary
    public DataSource dataSource() {
        SQLiteDataSource ds = new SQLiteDataSource();
        ds.setUrl("jdbc:sqlite:workbench.db");
        ds.setBusyTimeout(SQLITE_BUSY_TIMEOUT_MS);
        return ds;
    }

    @Bean
    @Primary
    public PlatformTransactionManager transactionManager(DataSource dataSource) {
        return new DataSourceTransactionManager(dataSource);
    }
}
