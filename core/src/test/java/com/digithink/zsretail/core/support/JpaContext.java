package com.digithink.zsretail.core.support;

import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

import javax.persistence.EntityManagerFactory;
import javax.sql.DataSource;

import org.springframework.boot.orm.jpa.hibernate.SpringImplicitNamingStrategy;
import org.springframework.boot.orm.jpa.hibernate.SpringPhysicalNamingStrategy;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;

/**
 * An application's entities and repositories on an in-memory H2 database, with real transactions: core and one application
 * ("store" or "headoffice"), and only the services a test registers. Nothing is scheduled, nothing listens.
 */
public final class JpaContext {

	private static final String ROOT = "com.digithink.zsretail.";

	private JpaContext() {
	}

	/** Each value of {@code beans}: a class (created by Spring) or an instance (e.g. a mock), registered as it is. */
	@SuppressWarnings({ "unchecked", "rawtypes" })
	public static AnnotationConfigApplicationContext start(String database, String application, Map<String, Object> properties,
			Object... beans) {
		AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
		Map<String, Object> all = new HashMap<>(properties);
		all.put("jpa.database", database);
		all.put("jpa.application", ROOT + application);
		context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", all));
		context.register(Database.class);
		for (Object bean : beans) {
			if (bean instanceof Class) {
				context.register((Class<?>) bean);
			} else {
				Class type = org.mockito.Mockito.mockingDetails(bean).isMock()
						? org.mockito.Mockito.mockingDetails(bean).getMockCreationSettings().getTypeToMock()
						: bean.getClass();
				context.registerBean(type.getSimpleName(), type, () -> bean);
			}
		}
		context.refresh();
		return context;
	}

	@Configuration
	@EnableTransactionManagement(proxyTargetClass = true)
	@EnableJpaRepositories(basePackages = { ROOT + "core", "${jpa.application}" })
	static class Database {

		@Bean
		DataSource dataSource(Environment environment) {
			return new DriverManagerDataSource("jdbc:h2:mem:" + environment.getProperty("jpa.database")
					+ ";DB_CLOSE_DELAY=-1;MODE=MSSQLServer;LOCK_TIMEOUT=10000");
		}

		@Bean
		LocalContainerEntityManagerFactoryBean entityManagerFactory(DataSource dataSource, Environment environment) {
			LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
			factory.setDataSource(dataSource);
			factory.setPackagesToScan(ROOT + "core", environment.getProperty("jpa.application"));
			factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
			Properties hibernate = new Properties();
			hibernate.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect");
			hibernate.setProperty("hibernate.hbm2ddl.auto", "create-drop");
			hibernate.setProperty("hibernate.physical_naming_strategy", SpringPhysicalNamingStrategy.class.getName());
			hibernate.setProperty("hibernate.implicit_naming_strategy", SpringImplicitNamingStrategy.class.getName());
			factory.setJpaProperties(hibernate);
			return factory;
		}

		@Bean
		PlatformTransactionManager transactionManager(EntityManagerFactory factory) {
			return new JpaTransactionManager(factory);
		}

		@Bean
		JdbcTemplate jdbcTemplate(DataSource dataSource) {
			return new JdbcTemplate(dataSource);
		}
	}
}
