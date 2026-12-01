package com.nemaz.school.system.scheduling;

import java.lang.reflect.Method;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;

import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;

/**
 * Wraps every {@code @SchedulerLock} method and records its start, finish, outcome and duration in
 * {@code scheduled_job_runs}. It runs INSIDE the ShedLock proxy (see {@code SchedulingConfig}), so only runs that took the lock
 * are recorded. It never changes what the job returns and never swallows what it throws: the exception is recorded by its
 * class name only (a message may carry data) and rethrown unchanged.
 */
class ScheduledJobRunRecorder implements MethodInterceptor {

	private final ObjectProvider<ScheduledJobRunStore> store;

	ScheduledJobRunRecorder(ObjectProvider<ScheduledJobRunStore> store) {
		this.store = store;
	}

	@Override
	public Object invoke(MethodInvocation invocation) throws Throwable {
		Method method = invocation.getMethod();
		Object target = invocation.getThis();
		if (target != null) {
			method = AopUtils.getMostSpecificMethod(method, target.getClass());
		}
		SchedulerLock lock = AnnotatedElementUtils.findMergedAnnotation(method, SchedulerLock.class);
		ScheduledJobRunStore runs = this.store.getIfAvailable();
		if (lock == null || runs == null) {
			return invocation.proceed();
		}
		String name = lock.name();
		runs.started(name);
		long start = System.nanoTime();
		Object result;
		try {
			result = invocation.proceed();
		}
		catch (Throwable ex) {
			runs.finished(name, ex, (System.nanoTime() - start) / 1_000_000);
			throw ex;
		}
		runs.finished(name, null, (System.nanoTime() - start) / 1_000_000);
		return result;
	}

}
