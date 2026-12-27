package com.yourapp.carbot.bot;

import com.yourapp.carbot.service.TelegramDeliveryService;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import java.util.Set;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboard;
import static org.junit.jupiter.api.Assertions.*;

class CarSelectionTest {
    @Test
    void manualSelection() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:selection;MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        var db = new JdbcTemplate(ds);
        db.execute("create table telegram_subscribers(chat_id bigint primary key)");
        db.execute("insert into telegram_subscribers values(42)");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V2__premium_car_selection.sql")).execute(ds);
        var telegram = new TelegramDeliveryService(null, null) {
            int prompts, deliveries;
            @Override
            public boolean sendText(Long chat, String text, ReplyKeyboard keyboard) {
                if (chat == 99 && text.contains("kombi")) prompts++;
                if (chat == 42 && text.startsWith("Ваш підбір")) {
                    assertEquals("Ваш підбір №1\n\nA\nB\nC", text);
                    return ++deliveries > 1;
                }
                return true;
            }
        };
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V3__premium_access.sql")).execute(ds);
        db.execute("CREATE TABLE cars(id BIGINT PRIMARY KEY, price_value INTEGER)");
        db.execute("CREATE TABLE favorite_cars(chat_id BIGINT, car_id BIGINT)");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V4__favorite_price_tracking.sql")).execute(ds);
        db.execute("""
                CREATE TABLE user_filters(chat_id bigint, filter_slot int, language_code varchar(8),
                    filter_ready boolean default true, brand varchar, model_query varchar, car_type varchar, location varchar,
                    fuel_type varchar, transmission varchar, max_price int, max_mileage int, year_from int)
                """);
        for (String file : java.util.List.of("V7__premium_stars","V8__premium_bank_requests","V9__star_payment_review"))
            new ResourceDatabasePopulator(new ClassPathResource("db/migration/" + file + ".sql")).execute(ds);
        var bot = new CarSelection(db, telegram, new PremiumAccess(db, telegram));
        var admins = Set.of(99L);
        String count = "select count(*) from car_selection_requests";
        bot.handle(42, "/admin_premium 42 30", "ru", admins);
        bot.handle(42, "/pick kombi", "ru", admins);
        assertEquals(0, db.queryForObject(count, Integer.class));
        bot.handle(99, "/admin_premium 42 30", "ru", admins);
        bot.handle(42, "/pick kombi", "uk", admins);
        bot.handle(42, "/pick kombi", "uk", admins);
        assertEquals(1, db.queryForObject(count, Integer.class));
        assertEquals(1, telegram.prompts);
        bot.handle(42, "/admin_reply 1 test", "uk", admins);
        for (int i=0; i<3; i++) bot.handle(99, "/admin_reply 1 A\nB\nC", "ru", admins);
        assertEquals(2, telegram.deliveries);
        bot.handle(99, "/admin_premium 42 0", "ru", admins);
        bot.handle(42, "/pick kombi", "uk", admins);
        assertEquals(1, db.queryForObject(count, Integer.class));
    }
}
