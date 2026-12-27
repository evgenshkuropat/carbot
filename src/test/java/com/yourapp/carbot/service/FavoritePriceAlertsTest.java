package com.yourapp.carbot.service;

import com.yourapp.carbot.bot.PremiumAccess;
import com.yourapp.carbot.bot.CarSelection;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboard;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FavoritePriceAlertsTest {
    @Test
    void tracksEachFavoriteAndRetriesOnlyWhileCheaper() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:prices;MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        var db = new JdbcTemplate(ds);
        db.execute("CREATE TABLE cars(id BIGINT PRIMARY KEY, price_value INT, title TEXT, url TEXT, listing_status TEXT)");
        db.execute("CREATE TABLE favorite_cars(id BIGINT PRIMARY KEY, chat_id BIGINT, car_id BIGINT)");
        db.execute("CREATE TABLE user_filters(chat_id BIGINT, language_code TEXT, filter_slot INTEGER)");
        db.execute("CREATE TABLE telegram_subscribers(chat_id BIGINT PRIMARY KEY, notifications_paused BOOLEAN DEFAULT FALSE, daily_notification_limit INT, notification_count_date DATE, notifications_sent_today INT)");
        db.execute("INSERT INTO telegram_subscribers(chat_id) VALUES(1),(2),(3)");
        db.execute("INSERT INTO cars VALUES(10,300000,'Golf','https://example.org/10','ACTIVE')");
        db.execute("INSERT INTO favorite_cars VALUES(11,1,10),(12,2,10),(13,3,10)");
        db.execute("INSERT INTO user_filters VALUES(1,'ru',1),(1,'ru',2)");
        for (String file : List.of("V2__premium_car_selection", "V3__premium_access","V4__favorite_price_tracking")) {
            new ResourceDatabasePopulator(new ClassPathResource("db/migration/" + file + ".sql")).execute(ds);
        }
        var delivery = new TelegramDeliveryService(null, null) {
            final List<String> sent = new ArrayList<>();
            boolean fail;
            @Override
            public boolean sendText(Long chat, String text, ReplyKeyboard keyboard) {
                if (fail) return false;
                sent.add(chat + " " + text);
                return true;
            }
        };
        var alerts = new FavoritePriceAlerts(db, delivery,
                org.mockito.Mockito.mock(com.yourapp.carbot.bot.PremiumAnalytics.class));
        var premium = new PremiumAccess(db, delivery);
        db.update("INSERT INTO premium_access(chat_id,premium_until) VALUES(1,?),(2,?)",
                OffsetDateTime.now().plusDays(1), OffsetDateTime.now().minusDays(1));
        assertEquals(0, alerts.check());
        db.execute("UPDATE cars SET price_value=270000");
        assertEquals(1, alerts.check());
        assertEquals(1, delivery.sent.size());
        assertTrue(delivery.sent.get(0).contains("1 📉 Авто из избранного"));
        assertTrue(delivery.sent.get(0).contains("300 000 Kč → 270 000 Kč"));
        assertTrue(delivery.sent.get(0).contains("30 000 Kč (−10.0%)"));
        assertEquals(0, alerts.check());
        new CarSelection(db, delivery, premium).handle(99, "/admin_premium 2 10", "ru", java.util.Set.of(99L));
        delivery.sent.remove(1); // Admin confirmation
        assertEquals(0, alerts.check());
        db.execute("DELETE FROM favorite_cars WHERE chat_id=2");
        db.execute("UPDATE cars SET price_value=290000");
        assertEquals(0, alerts.check());
        db.execute("UPDATE cars SET price_value=0");
        assertEquals(0, alerts.check());
        db.execute("UPDATE cars SET price_value=260000");
        db.execute("UPDATE telegram_subscribers SET notifications_paused=TRUE");
        assertEquals(0, alerts.check());
        db.execute("UPDATE telegram_subscribers SET notifications_paused=FALSE,daily_notification_limit=1");
        assertEquals(0, alerts.check());
        db.update("UPDATE telegram_subscribers SET notification_count_date=?", LocalDate.now().minusDays(1));
        delivery.fail = true;
        assertEquals(0, alerts.check());
        delivery.fail = false;
        assertEquals(1, alerts.check());
        assertTrue(delivery.sent.get(1).contains("290 000 Kč → 260 000 Kč"));
        assertEquals(2, delivery.sent.size());
        assertEquals(1, db.queryForObject("SELECT notifications_sent_today FROM telegram_subscribers WHERE chat_id=1", Integer.class));
    }
}
