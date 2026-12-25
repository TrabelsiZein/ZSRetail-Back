package com.digithink.zsretail.core.support;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.function.Consumer;

import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.MergedBeanDefinitionPostProcessor;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.classreading.MetadataReaderFactory;
import org.springframework.mock.web.MockServletContext;
import org.springframework.scheduling.config.TaskManagementConfigUtils;
import org.springframework.web.context.support.GenericWebApplicationContext;

import com.digithink.zsretail.core.config.ZsRetailApplication;

/**
 * Every bean of one application, created by Spring as at a start, without starting it: an in-memory H2 database, no port, no
 * scheduled task, nothing of the "application ready" listeners, every address on a closed port of this machine. It finds what a
 * read of the code may miss: two beans that need each other, a bean missing with these settings.
 */
public final class WholeContext {

	/** Their start writes in SQL Server's own words (T-SQL): created, their @PostConstruct not run. */
	private static final Set<String> SQL_SERVER_STARTS = new HashSet<>(
			Arrays.asList("ZZDataInitializer", "JdbcCatalogueState"));

	private static final String NOWHERE = "http://127.0.0.1:1";

	private WholeContext() {
	}

	/**
	 * {@code file}: an outside file of configs/customers; {@code check} reads the context, closed after it; {@code lines}: "key=value"
	 * written after the file's own.
	 */
	public static void of(Class<? extends ZsRetailApplication> application, String type, String file, Path folder,
			Consumer<ConfigurableApplicationContext> check, String... lines) {
		boolean[] checked = { false };
		SpringApplication spring = new SpringApplication(application) {
			@Override
			protected void afterRefresh(ConfigurableApplicationContext context, ApplicationArguments args) {
				check.accept(context);
				checked[0] = true;
				throw new Done(); // before the runners and the "ready" listeners: Spring closes the context
			}
		};
		spring.setApplicationContextClass(GenericWebApplicationContext.class);
		spring.setAdditionalProfiles(type);
		spring.setDefaultProperties(ZsRetailApplication.defaults(type));
		spring.addInitializers(WholeContext::nothingStarts);
		spring.setRegisterShutdownHook(false);
		spring.setLogStartupInfo(false);
		Map<String, String> settings = settings(file, type, folder);
		for (String line : lines) {
			settings.put(line.substring(0, line.indexOf('=')), line.substring(line.indexOf('=') + 1));
		}
		try {
			spring.run(settings.entrySet().stream().map(line -> "--" + line.getKey() + "=" + line.getValue())
					.toArray(String[]::new));
		} catch (Done done) {
			// checked
		}
		if (!checked[0]) {
			throw new IllegalStateException("The context was not checked");
		}
	}

	private static Map<String, String> settings(String file, String type, Path folder) {
		Properties given = new Properties();
		try (Reader reader = Files.newBufferedReader(Repo.ROOT.resolve("configs/customers").resolve(file),
				StandardCharsets.UTF_8)) {
			given.load(reader);
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
		Map<String, String> settings = new LinkedHashMap<>();
		given.stringPropertyNames().forEach(key -> settings.put(key, given.getProperty(key)));
		settings.replaceAll((key, value) -> key.endsWith("url") ? NOWHERE : value);
		settings.put("spring.datasource.url", "jdbc:h2:mem:whole-" + type + ";DB_CLOSE_DELAY=-1;MODE=MSSQLServer");
		settings.put("spring.datasource.driverClassName", "org.h2.Driver");
		settings.put("spring.datasource.username", "sa");
		settings.put("spring.datasource.password", "");
		settings.put("spring.jpa.properties.hibernate.dialect", "org.hibernate.dialect.H2Dialect");
		settings.put("spring.jpa.hibernate.ddl-auto", "create-drop");
		settings.put("logging.file.name", "");
		settings.put("app.upload.dir", folder.toString());
		return settings;
	}

	private static void nothingStarts(ConfigurableApplicationContext context) {
		((GenericWebApplicationContext) context).setServletContext(new MockServletContext());
		context.addBeanFactoryPostProcessor(factory -> {
			BeanDefinitionRegistry beans = (BeanDefinitionRegistry) factory;
			beans.removeBeanDefinition(TaskManagementConfigUtils.SCHEDULED_ANNOTATION_PROCESSOR_BEAN_NAME);
		});
		context.getBeanFactory().registerSingleton("testClassesOut", new NoTestClass());
		context.getBeanFactory().addBeanPostProcessor(new MergedBeanDefinitionPostProcessor() {
			@Override
			public void postProcessMergedBeanDefinition(RootBeanDefinition definition, Class<?> type, String name) {
				if (SQL_SERVER_STARTS.contains(type.getSimpleName())) {
					Arrays.asList("init", "prepareTable").forEach(definition::registerExternallyManagedInitMethod);
				}
			}
		});
	}

	/** Asked by the application's own scan: the configurations of the tests, on the same class path, are not its beans. */
	private static final class NoTestClass extends TypeExcludeFilter {

		@Override
		public boolean match(MetadataReader reader, MetadataReaderFactory factory) throws IOException {
			String from = reader.getResource().getURL().toString();
			return from.contains("/test-classes/") || from.contains("-tests.jar");
		}

		@Override
		public boolean equals(Object other) {
			return other instanceof NoTestClass;
		}

		@Override
		public int hashCode() {
			return NoTestClass.class.hashCode();
		}
	}

	private static final class Done extends RuntimeException {

		private static final long serialVersionUID = 1L;
	}
}
