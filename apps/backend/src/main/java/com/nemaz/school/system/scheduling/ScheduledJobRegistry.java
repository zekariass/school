package com.nemaz.school.system.scheduling;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;
import org.springframework.util.ClassUtils;

/**
 * The names of every {@code @SchedulerLock} method of the application's beans, found once on first use (the health overview
 * lists jobs that have not run yet, too). Independent of {@code school.scheduling.enabled}.
 */
@Component
class ScheduledJobRegistry {

	private final ConfigurableListableBeanFactory beans;

	private volatile Set<String> names;

	ScheduledJobRegistry(ConfigurableListableBeanFactory beans) {
		this.beans = beans;
	}

	Set<String> names() {
		Set<String> found = this.names;
		if (found == null) {
			found = scan();
			this.names = found;
		}
		return found;
	}

	private Set<String> scan() {
		Set<String> found = new TreeSet<>();
		for (String bean : this.beans.getBeanDefinitionNames()) {
			Class<?> type;
			try {
				type = this.beans.getType(bean, false);
			}
			catch (RuntimeException ex) {
				continue;
			}
			if (type == null || !type.getName().startsWith("com.nemaz.school")) {
				continue;
			}
			Map<Method, SchedulerLock> locked = MethodIntrospector.selectMethods(ClassUtils.getUserClass(type),
					(MethodIntrospector.MetadataLookup<SchedulerLock>) (method) -> AnnotatedElementUtils
						.findMergedAnnotation(method, SchedulerLock.class));
			locked.values().forEach((lock) -> found.add(lock.name()));
		}
		return Set.copyOf(found);
	}

}
