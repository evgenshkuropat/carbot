package com.yourapp.carbot.service;

import com.yourapp.carbot.entity.CarEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.UUID;

@Service
public class CarSchedulerService {

    private static final Logger log = LoggerFactory.getLogger(CarSchedulerService.class);

    private final CarParserService carParserService;
    private final CarNotificationService carNotificationService;
    private final ParserRunStatsService parserRunStatsService;
    private final SchedulerDatabaseLock schedulerDatabaseLock;
    private final FavoritePriceAlerts priceAlerts;
    private final FavoritePriceHistory priceHistory;

    private final AtomicBoolean running = new AtomicBoolean(false);

    public CarSchedulerService(CarParserService carParserService,
                               CarNotificationService carNotificationService,
                               ParserRunStatsService parserRunStatsService,
                               SchedulerDatabaseLock schedulerDatabaseLock,
                               FavoritePriceAlerts priceAlerts, FavoritePriceHistory priceHistory) {
        this.priceHistory = priceHistory;
        this.priceAlerts = priceAlerts;
        this.carParserService = carParserService;
        this.carNotificationService = carNotificationService;
        this.parserRunStatsService = parserRunStatsService;
        this.schedulerDatabaseLock = schedulerDatabaseLock;
    }

    @Scheduled(initialDelay = 30_000, fixedDelay = 30 * 60 * 1000)
    public void fetchAndStoreCarsScheduled() {
        runScheduled("regular", carParserService::fetchAndStoreCarsBySource);
    }

    @Scheduled(cron = "0 0 9,21 * * *", zone = "Europe/Prague")
    public void fetchAndStoreTipCarsScheduled() {
        runScheduled("tipcars_xml", onSaved -> {
            List<CarEntity> cars = carParserService.fetchAndStoreTipCars();
            if (!cars.isEmpty()) {
                onSaved.accept(cars);
            }
            return cars;
        });
    }

    private void capturePrices() {
        try {
            priceHistory.capture();
        } catch (RuntimeException e) {
            log.error("Failed to capture favorite prices", e);
        }
    }

    public int syncNow() {
        return runScheduled("manual", carParserService::fetchAndStoreCarsBySource);
    }

    private int runScheduled(String jobName, Function<Consumer<List<CarEntity>>, List<CarEntity>> fetchCars) {
        String runId = UUID.randomUUID().toString().substring(0, 8);

        if (!running.compareAndSet(false, true)) {
            log.warn("[{}] Scheduler skipped: previous run still in progress", runId);
            return 0;
        }

        log.info("[{}] Scheduler started job={}", runId, jobName);

        SchedulerDatabaseLock.LockHandle databaseLock = null;

        try {
            databaseLock = schedulerDatabaseLock.tryAcquire();

            if (databaseLock == null) {
                log.info("[{}] Scheduler skipped: another application instance is running", runId);
                return 0;
            }

            int[] notificationsSent = {0};
            try {
                notificationsSent[0] = carNotificationService.drainQueue();
            } catch (RuntimeException e) {
                log.error("[{}] Retry queue unavailable, continuing import", runId, e);
            }
            capturePrices();
            List<CarEntity> newCars = fetchCars.apply(cars -> {
                try {
                    notificationsSent[0] += carNotificationService.drainQueue();
                } catch (Exception e) {
                    log.error("[{}] Notification step failed source={}", runId, cars.get(0).getSource(), e);
                }
            });
            int newCarsCount = newCars.size();
            capturePrices();
            try {
                log.info("[{}] Favorite price alerts sent={}", runId, priceAlerts.check());
            } catch (Exception e) {
                log.error("[{}] Favorite price check failed", runId, e);
            }

            log.info("[{}] Scheduler finished parsing/storing. New cars saved={}",
                    runId, newCarsCount);

            if (newCarsCount == 0) {
                log.info("[{}] No new cars found, retry deliveries={}", runId, notificationsSent[0]);
                return 0;
            }

            log.info("[{}] Notifications sent={}", runId, notificationsSent[0]);
            return newCarsCount;

        } catch (Exception e) {

            log.error("[{}] Scheduler failed", runId, e);
            if ("manual".equals(jobName)) throw new IllegalStateException("Sync failed", e);
            return 0;

        } finally {

            if (databaseLock != null) {
                databaseLock.close();
            }

            running.set(false);

            log.info("[{}] Scheduler unlocked", runId);
        }
    }
}
