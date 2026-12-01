package com.nemaz.school.system.scheduling;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

import org.springframework.aop.Advisor;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.annotation.AnnotationMatchingPointcut;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Role;
import org.springframework.core.Ordered;

/**
 * Registers {@link ScheduledJobRunRecorder} around every {@code @SchedulerLock} method, whether or not scheduling is enabled
 * (tests call jobs directly and see their runs recorded). An infrastructure advisor, so the auto-proxy creator applies it
 * together with the ShedLock and transaction advisors in one proxy.
 */
@Configuration(proxyBeanMethods = false)
public class ScheduledJobRecordingConfig {

	/** Inside the ShedLock proxy ({@code SchedulingConfig.SHEDLOCK_ORDER}), outside transaction advice. */
	static final int RECORDER_ORDER = Ordered.LOWEST_PRECEDENCE - 10;

	@Bean
	@Role(BeanDefinition.ROLE_INFRASTRUCTURE)
	static Advisor scheduledJobRunAdvisor(ObjectProvider<ScheduledJobRunStore> store) {
		DefaultPointcutAdvisor advisor = new DefaultPointcutAdvisor(
				AnnotationMatchingPointcut.forMethodAnnotation(SchedulerLock.class), new ScheduledJobRunRecorder(store));
		advisor.setOrder(RECORDER_ORDER);
		return advisor;
	}

}
