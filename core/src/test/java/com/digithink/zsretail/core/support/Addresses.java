package com.digithink.zsretail.core.support;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.context.ApplicationContext;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.type.classreading.CachingMetadataReaderFactory;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.classreading.MetadataReaderFactory;
import org.springframework.stereotype.Controller;
import org.springframework.util.ClassUtils;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * 3.12.0, the rights of the API: every address of the application that is not a read, as "POST /item/{id}/adjust-stock".
 * {@link #declared()} reads every controller of the class path, those a setting switches off included: a new one is seen
 * without a context for it. {@link #mapped} reads a started application.
 */
public final class Addresses {

	private Addresses() {
	}

	public static Set<String> declared() {
		Mappings mappings = new Mappings();
		Set<String> writes = new TreeSet<>();
		for (Class<?> controller : controllers()) {
			MethodIntrospector.selectMethods(controller,
					(MethodIntrospector.MetadataLookup<RequestMappingInfo>) method -> AnnotatedElementUtils
							.hasAnnotation(method, RequestMapping.class) ? mappings.of(method, controller) : null)
					.values().forEach(mapping -> add(mapping, writes));
		}
		return writes;
	}

	public static Set<String> mapped(ApplicationContext context) {
		Collection<RequestMappingHandlerMapping> all = context.getBeansOfType(RequestMappingHandlerMapping.class).values();
		Set<String> writes = new TreeSet<>();
		all.forEach(mapping -> mapping.getHandlerMethods().keySet().forEach(info -> add(info, writes)));
		return writes;
	}

	private static void add(RequestMappingInfo mapping, Set<String> writes) {
		Set<RequestMethod> methods = mapping.getMethodsCondition().getMethods();
		if (methods.isEmpty()) {
			methods = EnumSet.of(RequestMethod.POST, RequestMethod.PUT, RequestMethod.PATCH, RequestMethod.DELETE);
		}
		for (RequestMethod method : methods) {
			if (method != RequestMethod.GET && method != RequestMethod.HEAD && method != RequestMethod.OPTIONS) {
				mapping.getPatternsCondition().getPatterns().forEach(path -> writes.add(method + " " + path));
			}
		}
	}

	/** Read from the class files: Spring's own scan leaves out the ones a condition switches off. */
	private static List<Class<?>> controllers() {
		List<Class<?>> found = new ArrayList<>();
		MetadataReaderFactory classes = new CachingMetadataReaderFactory();
		try {
			for (Resource file : new PathMatchingResourcePatternResolver()
					.getResources("classpath*:com/digithink/zsretail/**/*.class")) {
				String from = file.getURL().toString();
				if (from.contains("/test-classes/") || from.contains("-tests.jar")) {
					continue;
				}
				MetadataReader read = classes.getMetadataReader(file);
				if (read.getClassMetadata().isConcrete() && read.getAnnotationMetadata().isAnnotated(Controller.class.getName())) {
					found.add(ClassUtils.resolveClassName(read.getClassMetadata().getClassName(), null));
				}
			}
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
		return found;
	}

	/** Spring's own reading of the annotations of a method and its class. */
	private static final class Mappings extends RequestMappingHandlerMapping {

		RequestMappingInfo of(java.lang.reflect.Method method, Class<?> controller) {
			return getMappingForMethod(method, controller);
		}
	}
}
