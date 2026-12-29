package com.noval.workbench.infrastructure.config;

import com.noval.gateway.GatewayApplication;
import com.noval.gateway.infrastructure.provider.ProviderBeanConfig;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.transaction.PlatformTransactionManager;

import javax.persistence.EntityManagerFactory;
import javax.sql.DataSource;
import java.util.Properties;

/**
 * 将 gateway 以同进程方式集成进 comic-workbench。
 *
 * <ul>
 *   <li>扫描 com.noval.gateway，但排除 GatewayApplication 与 ProviderBeanConfig
 *       （Provider Bean 由 workbench 侧 GatewayProviderConfig 装配，以便替换 LK888 实现）</li>
 *   <li>为 gateway 单独配置 H2 数据源 / JPA 实体管理器 / 事务管理器，
 *       workbench 原有 SQLite 数据源标记为 @Primary</li>
 *   <li>开启 @Async 支持 gateway 的 LangSmith 追踪方法</li>
 * </ul>
 */
@Configuration
@EnableAsync
@ComponentScan(
        basePackages = "com.noval.gateway",
        excludeFilters = {
                @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE,
                        classes = {GatewayApplication.class, ProviderBeanConfig.class})
        })
@EnableJpaRepositories(
        basePackages = "com.noval.gateway.infrastructure.persistence.repository",
        entityManagerFactoryRef = "gatewayEntityManagerFactory",
        transactionManagerRef = "gatewayTransactionManager")
public class GatewayIntegrationConfig {

    @Bean(name = "gatewayDataSource")
    public DataSource gatewayDataSource(
            @Value("${gateway.datasource.url:jdbc:h2:file:./data/gateway-db;AUTO_SERVER=TRUE}") String url,
            @Value("${gateway.datasource.username:sa}") String username,
            @Value("${gateway.datasource.password:}") String password) {
        return DataSourceBuilder.create()
                .driverClassName("org.h2.Driver")
                .url(url)
                .username(username)
                .password(password)
                .build();
    }

    @Bean(name = "gatewayEntityManagerFactory")
    public LocalContainerEntityManagerFactoryBean gatewayEntityManagerFactory(
            @Qualifier("gatewayDataSource") DataSource gatewayDataSource) {
        LocalContainerEntityManagerFactoryBean em = new LocalContainerEntityManagerFactoryBean();
        em.setDataSource(gatewayDataSource);
        em.setPackagesToScan("com.noval.gateway.infrastructure.persistence.entity");
        em.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        em.setJpaProperties(gatewayHibernateProperties());
        return em;
    }

    @Bean(name = "gatewayTransactionManager")
    public PlatformTransactionManager gatewayTransactionManager(
            @Qualifier("gatewayEntityManagerFactory") EntityManagerFactory entityManagerFactory) {
        return new JpaTransactionManager(entityManagerFactory);
    }

    private Properties gatewayHibernateProperties() {
        Properties properties = new Properties();
        properties.setProperty("hibernate.hbm2ddl.auto", "update");
        properties.setProperty("hibernate.show_sql", "false");
        properties.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect");
        return properties;
    }
}
