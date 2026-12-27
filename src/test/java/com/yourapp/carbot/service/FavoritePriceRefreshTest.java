package com.yourapp.carbot.service;

import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboard;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FavoritePriceRefreshTest {
    @Test
    void checksListingUrlsAndPrices() {
        assertEquals(499000, FavoritePriceReader.extract("TOYOTA_PROVERENE", Jsoup.parse(
                "<title>Corolla – 499 000 Kč s DPH</title>")));
        assertNull(FavoritePriceReader.extract("SBAZAR", Jsoup.parse(
                "<section class=related><span class=price>159 000 Kč</span></section>")));
        assertEquals(395000, FavoritePriceReader.extract("AUTOESA", Jsoup.parse(
                "<div class=detail_price><b class=price>395 000 Kč</b></div>")));
        assertEquals(155000, FavoritePriceReader.extract("TIPCARS", Jsoup.parse(
                "<meta itemprop=price content=155000>")));
        assertTrue(FavoritePriceReader.allowed("BAZOS","https://auto.bazos.cz/inzerat/123/golf.php"));
        assertFalse(FavoritePriceReader.allowed("BAZOS","https://auto.bazos.cz.example.org/inzerat/123/golf.php"));
        assertFalse(FavoritePriceReader.allowed("SBAZAR","https://www.sbazar.cz@localhost/inzerat/123"));
        assertEquals(275000, FavoritePriceReader.extract("BAZOS", Jsoup.parse(
                "<table class=listadvlevo><tr><td>Cena:</td><td><b>275&nbsp;000 Kč</b></td></tr></table>")));
        assertEquals(300000, FavoritePriceReader.extract("SBAZAR", Jsoup.parse(
                "<meta property='product:price:amount' content='300000.00'><div class=price>50000 Kč/měs</div>")));
        assertNull(FavoritePriceReader.extract("SAUTO", Jsoup.parse("<div class=price>50000 Kč/měs</div>")));
        assertNull(FavoritePriceReader.extract("SAUTO", Jsoup.parse("<div class=price>50000 Kč</div><div class=price>150000 Kč</div>")));
        assertNull(FavoritePriceReader.extract("TIPCARS", Jsoup.parse("<meta itemprop=priceCurrency content=EUR><meta itemprop=price content=80000>")));
    }

    @Test
    void refreshesSharedListingOnceRetainsLastValidPriceAndRestrictsHistory() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:refresh;MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        var db = new JdbcTemplate(ds);
        db.execute("CREATE TABLE cars(id BIGINT PRIMARY KEY, source TEXT, price_value INT, price TEXT, title TEXT, url TEXT, listing_status TEXT)");
        db.execute("CREATE TABLE favorite_cars(id BIGINT PRIMARY KEY, chat_id BIGINT, car_id BIGINT)");
        db.execute("CREATE TABLE user_filters(chat_id BIGINT, language_code TEXT, filter_slot INTEGER)");
        db.execute("CREATE TABLE telegram_subscribers(chat_id BIGINT PRIMARY KEY, notifications_paused BOOLEAN DEFAULT FALSE, daily_notification_limit INT, notification_count_date DATE, notifications_sent_today INT)");
        db.execute("INSERT INTO telegram_subscribers(chat_id) VALUES(1),(2),(3)");
        db.execute("INSERT INTO cars VALUES(10,'SBAZAR',300000,'300000 Kč','Golf','https://www.sbazar.cz/inzerat/123-golf','ACTIVE')");
        db.execute("INSERT INTO favorite_cars VALUES(11,1,10),(12,2,10),(13,3,10)");
        for (String file : List.of("V2__premium_car_selection", "V3__premium_access","V4__favorite_price_tracking","V5__favorite_price_history")) {
            new ResourceDatabasePopulator(new ClassPathResource("db/migration/" + file + ".sql")).execute(ds);
        }
        var delivery = new TelegramDeliveryService(null, null) {
            final List<Long> sent = new ArrayList<>();
            @Override
            public boolean sendText(Long chat, String text, ReplyKeyboard keyboard) {
                sent.add(chat);
                return true;
            }
        };
        var reader = new FavoritePriceReader(null) {
            int calls;
            @Override
            Integer read(String source, String url) {
                return ++calls == 1 ? 250000 : null;
            }
        };
        var history = new FavoritePriceHistory(db);
        var task = new FavoritePriceRefresh(db, reader, history, new FavoritePriceAlerts(db, delivery,
                org.mockito.Mockito.mock(com.yourapp.carbot.bot.PremiumAnalytics.class)), null);
        task.refresh();
        assertEquals(0, reader.calls);
        var until = OffsetDateTime.now().plusDays(1);
        db.update("INSERT INTO premium_access(chat_id,premium_until) VALUES(1,?),(2,?)", until, until);
        task.refresh();
        task.refresh();
        assertEquals(1, reader.calls);
        assertEquals(List.of(1L, 2L), delivery.sent);
        assertNull(history.display(3,10,"ru"));
        assertFalse(history.display(4,10,"ru").contains("Golf"));
        assertTrue(history.display(1,10,"ru").contains("↓ 50 000 Kč"));
        db.update("UPDATE favorite_price_checks SET attempted_at=?", until.minusDays(2));
        task.refresh();
        assertEquals(2, reader.calls);
        assertEquals(250000, db.queryForObject("SELECT price_value FROM cars", Integer.class));
        assertEquals(2, db.queryForObject("SELECT COUNT(*) FROM car_price_history", Integer.class));
        db.update("UPDATE cars SET price_value=285000");
        history.capture();
        history.capture();
        assertTrue(history.display(2,10,"uk").contains("↑ 35 000 Kč"));
        assertEquals(3, db.queryForObject("SELECT COUNT(*) FROM car_price_history", Integer.class));
    }
}
