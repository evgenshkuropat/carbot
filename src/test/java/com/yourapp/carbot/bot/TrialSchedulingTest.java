package com.yourapp.carbot.bot;

import com.yourapp.carbot.service.TelegramDeliveryService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration;
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class TrialSchedulingTest {
    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    static class Jobs {
        @Scheduled(initialDelay = 60000, fixedDelay = 60000)
        void regular() {}

        @Scheduled(scheduler = "trialScheduler", initialDelay = 60000, fixedDelay = 60000)
        void premium() {}
    }

    @Test void premiumAnnouncementStartsAlongsideBothSchedulers() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(TaskExecutionAutoConfiguration.class,
                        TaskSchedulingAutoConfiguration.class))
                .withUserConfiguration(TrialScheduling.class, Jobs.class, PremiumAnnouncement.class)
                .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
                .withBean(TelegramDeliveryService.class, () -> mock(TelegramDeliveryService.class))
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(PremiumAnnouncement.class);
                    assertThat(context.getBean("applicationTaskExecutor"))
                            .isNotSameAs(context.getBean("taskScheduler"))
                            .isNotSameAs(context.getBean("trialScheduler"));
                });
    }

    @Test void trialJobsRunOnTheirOwnScheduler() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(TaskExecutionAutoConfiguration.class,
                        TaskSchedulingAutoConfiguration.class))
                .withUserConfiguration(TrialScheduling.class, Jobs.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    for (String name : new String[]{"taskScheduler", "trialScheduler"}) {
                        var scheduler = context.getBean(name, ThreadPoolTaskScheduler.class);
                        assertThat(scheduler.getScheduledThreadPoolExecutor().getQueue()).hasSize(1);
                    }
                });
    }
}
