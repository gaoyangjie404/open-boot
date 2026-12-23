package com.open.origin;

import org.quartz.Job;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.simpl.SimpleJobFactory;
import org.quartz.spi.TriggerFiredBundle;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.quartz.SchedulerFactoryBean;

import java.util.Properties;

/** Wires Quartz into Spring with a job factory that injects the business service. */
@Configuration
public class JobConfiguration {
    @Bean
    public SimpleJobFactory jobFactory(ApplicationContext ctx) {
        return new SimpleJobFactory() {
            @Override
            public Job newJob(TriggerFiredBundle bundle, Scheduler scheduler) throws SchedulerException {
                return new ScheduledJob(ctx.getBean(JobService.class));
            }
        };
    }

    @Bean
    public SchedulerFactoryBean scheduler(SimpleJobFactory jobFactory) {
        var factory = new SchedulerFactoryBean();
        factory.setJobFactory(jobFactory);
        factory.setStartupDelay(2);
        factory.setOverwriteExistingJobs(true);
        factory.setQuartzProperties(properties());
        return factory;
    }

    private static Properties properties() {
        var props = new Properties();
        props.setProperty("org.quartz.scheduler.instanceName", "origin-scheduler");
        props.setProperty("org.quartz.scheduler.instanceId", "AUTO");
        props.setProperty("org.quartz.threadPool.threadCount", "4");
        props.setProperty("org.quartz.jobStore.class", "org.quartz.simpl.RAMJobStore");
        return props;
    }
}
