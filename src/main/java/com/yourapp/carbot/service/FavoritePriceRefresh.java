package com.yourapp.carbot.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.HashSet;

@Service
public class FavoritePriceRefresh {
    private static final Logger log = LoggerFactory.getLogger(FavoritePriceRefresh.class);
    private final JdbcTemplate db;
    private final FavoritePriceReader reader;
    private final FavoritePriceHistory history;
    private final FavoritePriceAlerts alerts;
    private final SchedulerDatabaseLock lock;

    public FavoritePriceRefresh(JdbcTemplate db, FavoritePriceReader reader, FavoritePriceHistory history,
                                FavoritePriceAlerts alerts, SchedulerDatabaseLock lock) {
        this.db = db;
        this.reader = reader;
        this.history = history;
        this.alerts = alerts;
        this.lock = lock;
    }

    private record Listing(long id, String source, String url, Integer price) {}

    @Scheduled(initialDelay = 10_000, fixedDelay = 900_000)
    public void scheduled() {
        try (var handle = lock.tryAcquire()) {
            if (handle != null) refresh();
        }
    }

    void refresh() {
        var due = db.query("""
                SELECT c.id, c.source, c.url, c.price_value
                FROM cars c LEFT JOIN favorite_price_checks k ON k.car_id=c.id
                WHERE c.listing_status='ACTIVE'
                  AND c.source IN ('SAUTO','SBAZAR','BAZOS','TOYOTA_PROVERENE','AUTOESA','TIPCARS')
                  AND (k.attempted_at IS NULL OR k.attempted_at < ?)
                  AND c.id IN (SELECT f.car_id FROM favorite_cars f
                       JOIN premium_access p ON p.chat_id=f.chat_id
                       JOIN telegram_subscribers s ON s.chat_id=f.chat_id
                       WHERE p.premium_until>CURRENT_TIMESTAMP)
                ORDER BY k.attempted_at NULLS FIRST, c.id LIMIT 20
                """, (rs, i) -> new Listing(rs.getLong(1), rs.getString(2), rs.getString(3),
                        rs.getObject(4, Integer.class)), OffsetDateTime.now().minusHours(6));
        if (due.isEmpty()) return;
        history.capture();
        int checked = 0, changed = 0;
        var blocked = new HashSet<String>();
        var contacted = new HashSet<String>();
        for (Listing car : due) {
            if (blocked.contains(car.source())) continue;
            try {
                if (!contacted.add(car.source())) Thread.sleep(1500);
                if (db.update("UPDATE favorite_price_checks SET attempted_at=CURRENT_TIMESTAMP WHERE car_id=?", car.id()) == 0)
                    db.update("INSERT INTO favorite_price_checks(car_id, attempted_at) VALUES (?,CURRENT_TIMESTAMP)", car.id());
                Integer price = reader.read(car.source(), car.url());
                if (price == null) continue;
                if (!price.equals(car.price())) {
                    changed += db.update("""
                            UPDATE cars SET price_value=?, price=? WHERE id=? AND url=? AND listing_status='ACTIVE'
                            AND price_value IS NOT DISTINCT FROM ?
                            """, price, price + " Kč", car.id(), car.url(), car.price());
                }
                db.update("UPDATE favorite_price_checks SET checked_at=CURRENT_TIMESTAMP WHERE car_id=?", car.id());
                checked++;
            } catch (FavoritePriceReader.Blocked e) {
                blocked.add(car.source());
                log.warn("FAVORITE_REFRESH source={} blocked, skipping remaining requests", car.source());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (IOException | RuntimeException e) {
                log.warn("FAVORITE_REFRESH car={} failed={}", car.id(), e.getClass().getSimpleName());
            }
        }
        history.capture();
        log.info("FAVORITE_REFRESH due={} checked={} changed={} alerts={}", due.size(), checked, changed, alerts.check());
    }
}
