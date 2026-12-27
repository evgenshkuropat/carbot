package com.yourapp.carbot.service;

import com.yourapp.carbot.bot.PremiumAnalytics;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.Locale;

@Service
public class FavoritePriceAlerts {
    private static final Logger log = LoggerFactory.getLogger(FavoritePriceAlerts.class);
    private final JdbcTemplate db;
    private final TelegramDeliveryService telegram;

    private final PremiumAnalytics analytics;

    public FavoritePriceAlerts(JdbcTemplate db, TelegramDeliveryService telegram, PremiumAnalytics analytics) {
        this.analytics = analytics;
        this.db = db;
        this.telegram = telegram;
    }

    private record Change(long id, long chat, int before, int price, String title, String url, String lang) {}

    // Called under the scheduler's cross-instance lock, after all saved price updates.
    public int check() {
        var changes = db.query("""
                SELECT f.id, f.chat_id, f.tracked_price, c.price_value, c.title, c.url,
                       COALESCE(NULLIF(u.language_code,''),'cs') AS lang
                FROM favorite_cars f
                JOIN cars c ON c.id=f.car_id
                JOIN premium_access p ON p.chat_id=f.chat_id
                LEFT JOIN user_filters u ON u.chat_id=f.chat_id AND u.filter_slot=1
                WHERE p.premium_until>CURRENT_TIMESTAMP AND c.listing_status='ACTIVE'
                  AND c.price_value>0 AND (f.tracked_price IS NULL OR f.tracked_price<>c.price_value)
                ORDER BY f.id
                """, (rs, i) -> new Change(rs.getLong("id"), rs.getLong("chat_id"),
                rs.getInt("tracked_price"), rs.getInt("price_value"), rs.getString("title"),
                rs.getString("url"), rs.getString("lang")));
        int sent = 0;
        for (Change c : changes) {
            try {
                if (c.before() > c.price()) {
                    LocalDate day = LocalDate.now();
                    if (!canSend(c, day) || !telegram.sendText(c.chat(), message(c), null)) continue;
                    remember(c);
                    sent++;
                    analytics.record(c.chat(), PremiumAnalytics.Event.DROP);
                    db.update("""
                            UPDATE telegram_subscribers SET notifications_sent_today =
                              CASE WHEN notification_count_date=? THEN COALESCE(notifications_sent_today,0)+1 ELSE 1 END,
                              notification_count_date=? WHERE chat_id=?
                            """, day, day, c.chat());
                } else {
                    // Establish the first known price or follow a price increase silently.
                    remember(c);
                }
            } catch (RuntimeException e) {
                log.error("Favorite price check failed favoriteId={}", c.id(), e);
            }
        }
        return sent;
    }

    private boolean canSend(Change c, LocalDate day) {
        return !db.queryForList("""
                SELECT f.id FROM favorite_cars f
                JOIN telegram_subscribers s ON s.chat_id=f.chat_id
                JOIN premium_access p ON p.chat_id=f.chat_id
                WHERE f.id=? AND f.tracked_price=? AND p.premium_until>CURRENT_TIMESTAMP
                  AND NOT s.notifications_paused
                  AND (COALESCE(s.daily_notification_limit,0)<=0 OR s.notification_count_date IS NULL
                       OR s.notification_count_date<>? OR COALESCE(s.notifications_sent_today,0)<s.daily_notification_limit)
                """, Long.class, c.id(), c.before(), day).isEmpty();
    }

    private void remember(Change c) {
        db.update("UPDATE favorite_cars SET tracked_price=? WHERE id=? AND COALESCE(tracked_price,0)=?",
                c.price(), c.id(), c.before());
    }

    private String message(Change c) {
        String heading = switch (c.lang()) {
            case "uk" -> "Ціна авто з обраного знизилася";
            case "ru" -> "Авто из избранного подешевело";
            case "cs" -> "Auto z oblíbených zlevnilo";
            default -> "Price drop in your favorites";
        };
        int saving = c.before() - c.price();
        return "📉 " + heading + "\n\n🚗 " + c.title() + "\n"
                + money(c.before()) + " → " + money(c.price())
                + "\n🟢 −" + money(saving) + String.format(Locale.ROOT, " (−%.1f%%)", saving * 100.0 / c.before())
                + "\n\n" + c.url();
    }

    private String money(int amount) {
        return String.format(Locale.ROOT, "%,d Kč", amount).replace(',', ' ');
    }
}
