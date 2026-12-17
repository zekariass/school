package com.nemaz.school.reports.application;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The small pool report jobs run on: two at a time, sixteen waiting, then the job stays queued for the sweeper. */
@Configuration(proxyBeanMethods = false)
class ReportConfig {

	@Bean(destroyMethod = "shutdownNow")
	ThreadPoolExecutor reportWorkerPool() {
		AtomicInteger n = new AtomicInteger();
		return new ThreadPoolExecutor(2, 2, 60, TimeUnit.SECONDS, new ArrayBlockingQueue<>(16), (r) -> {
			Thread t = new Thread(r, "report-worker-" + n.incrementAndGet());
			t.setDaemon(true);
			return t;
		});
	}

}
