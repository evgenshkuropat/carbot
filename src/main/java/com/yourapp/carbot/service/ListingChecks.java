package com.yourapp.carbot.service;

import com.yourapp.carbot.entity.CarEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;

@Service
public class ListingChecks {
    private final JdbcTemplate db;

    public ListingChecks(JdbcTemplate db) {
        this.db = db;
    }

    // Search never waits for third-party HTTP. Repeated searches share one pending check.
    @Transactional
    public void request(List<CarEntity> results) {
        var cutoff = LocalDateTime.now().minusDays(1);
        var ids = results.stream().filter(c -> c.getCreatedAt().isBefore(cutoff))
                .filter(c -> FavoritePriceReader.allowed(c.getSource(), c.getUrl()))
                .map(c -> new Object[]{c.getId()}).toList();
        if (ids.isEmpty()) return;
        db.batchUpdate("INSERT INTO listing_checks(car_id) VALUES (?) ON CONFLICT DO NOTHING", ids);
        var retry = OffsetDateTime.now().minusDays(1);
        db.batchUpdate("""
                UPDATE listing_checks SET requested_at=CURRENT_TIMESTAMP
                WHERE car_id=? AND requested_at IS NULL AND attempted_at<?
                """, ids.stream().map(id -> new Object[]{id[0], retry}).toList());
    }

    enum Result { VERIFIED, MISSING, UNKNOWN }

    @Transactional
    public void record(long id, String url, Result result) {
        db.update("INSERT INTO listing_checks(car_id) VALUES (?) ON CONFLICT DO NOTHING", id);
        var now = OffsetDateTime.now();
        if (result == Result.MISSING) {
            // Only independent 404/410 responses at least six hours apart can hide a listing.
            db.update("""
                    UPDATE cars SET listing_status=CASE WHEN missing_since<=? THEN 'EXPIRED' ELSE listing_status END,
                        missing_since=COALESCE(missing_since,?)
                    WHERE id=? AND url=? AND listing_status='ACTIVE'
                    """, now.minusHours(6).toLocalDateTime(), now.toLocalDateTime(), id, url);
        } else if (result == Result.VERIFIED) {
            db.update("UPDATE cars SET missing_since=NULL WHERE id=? AND url=? AND missing_since IS NOT NULL", id, url);
        }
        db.update("""
                UPDATE listing_checks SET attempted_at=?, outcome=?,
                    verified_at=CASE WHEN ? THEN CURRENT_TIMESTAMP ELSE verified_at END,
                    requested_at=CASE WHEN EXISTS (SELECT 1 FROM cars c WHERE c.id=car_id
                        AND c.listing_status='ACTIVE' AND c.missing_since IS NOT NULL)
                        THEN CAST(? AS TIMESTAMP WITH TIME ZONE) ELSE NULL END
                WHERE car_id=?
                """, now, result.name(), result == Result.VERIFIED, now.plusHours(6), id);
    }
}
