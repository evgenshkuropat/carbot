package com.yourapp.carbot.bot;

import com.yourapp.carbot.service.TelegramDeliveryService;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboard;

import java.time.OffsetDateTime;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class PremiumAccessTest {
    @Test
    void mainMenuHasOnePremiumButtonAndNoSeparateSelection() {
        var factory = new CarBotKeyboardFactory(new com.yourapp.carbot.i18n.MessageService(), "", "", "", "");
        for (String lang : java.util.List.of("ru", "uk", "cs", "en")) {
            var menu = (org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboardMarkup)
                    factory.mainMenuKeyboard(lang);
            var labels = menu.getKeyboard().stream().flatMap(java.util.Collection::stream)
                    .map(button -> button.getText()).toList();
            assertEquals(1, java.util.Collections.frequency(labels, "💎 Premium"));
            assertFalse(labels.contains("Premium"));
            assertFalse(labels.contains(CarSelection.menu(lang)));
            assertFalse(labels.contains(PremiumAccess.MENU));
        }
        assertTrue(CarSelection.handles("Premium"));
        assertTrue(CarSelection.handles("💎 Premium"));
    }

    @Test
    void trialAndRenewalSurviveSubscriptionChanges() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:premium;MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        var db = new JdbcTemplate(ds);
        db.execute("create table telegram_subscribers(chat_id bigint primary key)");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V2__premium_car_selection.sql")).execute(ds);
        db.update("insert into telegram_subscribers values (1,?),(2,null)", OffsetDateTime.now().plusDays(2));
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V3__premium_access.sql")).execute(ds);
        db.execute("CREATE TABLE cars(id BIGINT PRIMARY KEY, price_value INTEGER)");
        db.execute("CREATE TABLE favorite_cars(chat_id BIGINT, car_id BIGINT)");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V4__favorite_price_tracking.sql")).execute(ds);
        var telegram = new TelegramDeliveryService(null, null) {
            String last;
            boolean hasSelection;
            @Override
            public boolean sendText(Long chat, String text, ReplyKeyboard keyboard) {
                last = text;
                hasSelection = keyboard instanceof org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup inline
                        && inline.getKeyboard().stream().flatMap(java.util.Collection::stream)
                        .anyMatch(button -> "premium:pick".equals(button.getCallbackData()));
                return true;
            }
        };
        var premium = new PremiumAccess(db, telegram);
        db.execute("""
                CREATE TABLE user_filters(chat_id bigint, filter_slot int, language_code varchar(8),
                    filter_ready boolean default true, brand varchar, model_query varchar, car_type varchar, location varchar,
                    fuel_type varchar, transmission varchar, max_price int, max_mileage int, year_from int)
                """);
        for (String file : java.util.List.of("V7__premium_stars","V8__premium_bank_requests","V9__star_payment_review"))
            new ResourceDatabasePopulator(new ClassPathResource("db/migration/" + file + ".sql")).execute(ds);
        var bot = new CarSelection(db, telegram, premium);
        var staff = Set.of(99L);
        assertTrue(premium.activeForUpdate(1));
        bot.handle(2, PremiumAccess.MENU, "ru", staff);
        assertFalse(telegram.hasSelection);
        assertFalse(premium.activeForUpdate(2));
        bot.handle(2, "💎 Premium", "uk", staff);
        assertTrue(telegram.last.contains("350 ⭐ · 30 днів"));
        assertTrue(telegram.last.contains("До 5 пошуків"));
        assertFalse(telegram.last.contains("99 Kč"));
        premium.show(2, "uk", false, true);
        assertTrue(telegram.last.contains("99 Kč або 350 ⭐ · 30 днів"));
        bot.handle(2, "/trial", "ru", staff);
        assertTrue(telegram.last.contains("Пробный доступ"));
        bot.handle(2, "Premium", "ru", staff);
        assertTrue(telegram.hasSelection);
        bot.handle(2, "💎 Подбор авто", "ru", staff);
        assertTrue(telegram.hasSelection);
        String sql = "select premium_until from premium_access where chat_id=2";
        var end = db.queryForObject(sql, OffsetDateTime.class);
        assertTrue(end.isAfter(OffsetDateTime.now().plusDays(6)));
        db.update("delete from telegram_subscribers where chat_id=2");
        db.update("insert into telegram_subscribers(chat_id) values(2)");
        bot.handle(2, "/trial", "uk", staff);
        assertEquals(end, db.queryForObject(sql, OffsetDateTime.class));
        bot.handle(2, "/pick Praha", "uk", staff);
        bot.handle(99, "/admin_premium", "ru", staff);
        assertTrue(telegram.last.contains("активации пробы — 1"));
        bot.handle(99, "/admin_premium 2 30", "ru", staff);
        assertEquals(end.plusDays(30), db.queryForObject(sql, OffsetDateTime.class));
        db.update("update premium_access set premium_until=? where chat_id=2", OffsetDateTime.now().minusDays(1));
        bot.handle(2, "/trial", "cs", staff);
        assertFalse(premium.activeForUpdate(2));
        assertTrue(telegram.last.contains("Přístup skončil"));
    }
}
