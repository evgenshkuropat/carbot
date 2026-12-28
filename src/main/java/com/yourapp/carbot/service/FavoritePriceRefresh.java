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
    private final ListingChecks checks;

    public FavoritePriceRefresh(JdbcTemplate db, FavoritePriceReader reader, FavoritePriceHistory history,
                                FavoritePriceAlerts alerts, SchedulerDatabaseLock lock, ListingChecks checks) {
        this.checks = checks;
        this.db = db;
        this.reader = reader;
        this.history = history;
        this.alerts = alerts;
        this.lock = lock;
    }

    private record Listing(long id, String source, String url, Integer price, boolean favorite) {}

    @Scheduled(initialDelay = 10_000, fixedDelay = 900_000)
    public void scheduled() {
        try (var handle = lock.tryAcquire()) {
            if (handle != null) refresh();
        }
    }

    void refresh() {
        var deadline = System.nanoTime() + java.time.Duration.ofMinutes(2).toNanos();
        var due = db.query("""
                SELECT c.id, c.source, c.url, c.price_value, COUNT(*) OVER () AS backlog,
                       COUNT(k.checked_at) OVER () AS prior_checks, MIN(k.checked_at) OVER () AS oldest_check,
                       ROW_NUMBER() OVER (PARTITION BY c.source ORDER BY k.attempted_at NULLS FIRST,c.id) AS position_in_source
                FROM cars c LEFT JOIN favorite_price_checks k ON k.car_id=c.id
                WHERE c.listing_status='ACTIVE'
                  AND c.source IN ('SAUTO','SBAZAR','BAZOS','TOYOTA_PROVERENE','AUTOESA','TIPCARS')
                  AND (k.attempted_at IS NULL OR k.attempted_at < ?)
                  AND c.id IN (SELECT f.car_id FROM favorite_cars f
                       JOIN premium_access p ON p.chat_id=f.chat_id
                       JOIN telegram_subscribers s ON s.chat_id=f.chat_id
                       WHERE p.premium_until>CURRENT_TIMESTAMP)
                ORDER BY position_in_source, k.attempted_at NULLS FIRST, c.id LIMIT 100
                """, (rs, i) -> {
                    if (i == 0) log.info("FAVORITE_REFRESH backlog={} never_checked={} oldest_success={}",
                            rs.getLong("backlog"), rs.getLong("backlog") - rs.getLong("prior_checks"),
                            rs.getObject("oldest_check", OffsetDateTime.class));
                    return new Listing(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getObject(4, Integer.class), true);
                }, OffsetDateTime.now().minusHours(6));
        var pending = db.query("""
                SELECT c.id,c.source,c.url,c.price_value FROM listing_checks l JOIN cars c ON c.id=l.car_id
                WHERE l.requested_at<=CURRENT_TIMESTAMP AND c.listing_status='ACTIVE'
                ORDER BY ROW_NUMBER() OVER (PARTITION BY c.source ORDER BY l.requested_at,c.id),
                         l.requested_at,c.id LIMIT 10
                """, (r,i) -> new Listing(r.getLong(1), r.getString(2), r.getString(3), r.getObject(4, Integer.class), false));
        int favoriteCount = due.size();
        if (favoriteCount > 0) history.capture();
        var seen = new HashSet<Long>();
        due.forEach(car -> seen.add(car.id()));
        int index = 0;
        for (var item : pending) {
            if (seen.add(item.id())) {
                index = Math.min(index + 5, due.size());
                due.add(index++, item);
            }
        }
        if (due.isEmpty()) return;
        int checked = 0, changed = 0;
        var blocked = new HashSet<String>();
        var contacted = new HashSet<String>();
        for (Listing car : due) {
            if (System.nanoTime() - deadline >= 0) break;
            if (blocked.contains(car.source())) continue;
            try {
                if (!contacted.add(car.source())) Thread.sleep(1500);
                if (car.favorite() && db.update("UPDATE favorite_price_checks SET attempted_at=CURRENT_TIMESTAMP WHERE car_id=?", car.id()) == 0)
                    db.update("INSERT INTO favorite_price_checks(car_id, attempted_at) VALUES (?,CURRENT_TIMESTAMP)", car.id());
                Integer price = reader.read(car.source(), car.url());
                checks.record(car.id(), car.url(), price == null ? ListingChecks.Result.UNKNOWN : ListingChecks.Result.VERIFIED);
                if (price == null || !car.favorite()) continue;
                if (!price.equals(car.price())) {
                    changed += db.update("""
                            UPDATE cars SET price_value=?, price=? WHERE id=? AND url=? AND listing_status='ACTIVE'
                            AND price_value IS NOT DISTINCT FROM ?
                            """, price, price + " Kč", car.id(), car.url(), car.price());
                }
                db.update("UPDATE favorite_price_checks SET checked_at=CURRENT_TIMESTAMP WHERE car_id=?", car.id());
                checked++;
            } catch (FavoritePriceReader.Removed e) {
                checks.record(car.id(), car.url(), ListingChecks.Result.MISSING);
            } catch (FavoritePriceReader.Blocked e) {
                blocked.add(car.source());
                checks.record(car.id(), car.url(), ListingChecks.Result.UNKNOWN);
                log.warn("FAVORITE_REFRESH source={} blocked, skipping remaining requests", car.source());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (IOException e) {
                checks.record(car.id(), car.url(), ListingChecks.Result.UNKNOWN);
                log.warn("FAVORITE_REFRESH car={} failed={}", car.id(), e.getClass().getSimpleName());
            } catch (RuntimeException e) {
                log.warn("FAVORITE_REFRESH car={} failed={}", car.id(), e.getClass().getSimpleName());
            }
        }
        if (favoriteCount == 0) return;
        history.capture();
        log.info("FAVORITE_REFRESH due={} checked={} changed={} alerts={}", favoriteCount, checked, changed, alerts.check());
    }
}
