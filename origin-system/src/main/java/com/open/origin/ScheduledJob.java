package com.open.origin;

import org.quartz.DisallowConcurrentExecution;
import org.quartz.Job;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;

/** Quartz entry point. All work happens in the service so the scheduler never touches persistence. */
@DisallowConcurrentExecution
public class ScheduledJob implements Job {
    private final JobService service;

    public ScheduledJob(JobService service) {
        this.service = service;
    }

    @Override
    public void execute(JobExecutionContext context) {
        long id = context.getMergedJobDataMap().getLong("jobId");
        boolean manual = context.getMergedJobDataMap().getBoolean("runNow");
        try {
            service.execute(id, manual);
        } catch (RuntimeException e) {
            // A failed job must not break the scheduler; failures are recorded by the service.
            service.recordUnloggedFailure(id, e);
        }
    }
}
