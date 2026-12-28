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
    void blockedSourceDoesNotStarveOtherSitesInLargeQueue() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:backlog;MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        var db = new JdbcTemplate(ds);
        db.execute("CREATE TABLE cars(id BIGINT PRIMARY KEY, source TEXT, price_value INT, price TEXT, url TEXT, listing_status TEXT)");
        db.execute("CREATE TABLE favorite_cars(chat_id BIGINT, car_id BIGINT)");
        db.execute("CREATE TABLE telegram_subscribers(chat_id BIGINT PRIMARY KEY)");
        db.execute("CREATE TABLE premium_access(chat_id BIGINT PRIMARY KEY, premium_until TIMESTAMP WITH TIME ZONE)");
        db.execute("INSERT INTO telegram_subscribers VALUES (1)");
        db.update("INSERT INTO premium_access VALUES(1,?)", OffsetDateTime.now().plusDays(1));
        for (String file : List.of("V5__favorite_price_history", "V15__listing_checks")) {
            new ResourceDatabasePopulator(new ClassPathResource("db/migration/" + file + ".sql")).execute(ds);
        }
        for (int id = 1; id <= 100; id++) {
            db.update("INSERT INTO cars(id,source,price_value,url,listing_status) VALUES (?,?,200000,?,'ACTIVE')",
                    id, id < 100 ? "SBAZAR" : "SAUTO", "https://example.test/" + id);
            db.update("INSERT INTO favorite_cars VALUES (1,?)", id);
        }
        var called = new ArrayList<String>();
        var reader = new FavoritePriceReader(null) {
            @Override
            Integer read(String source, String url) throws java.io.IOException {
                called.add(source);
                if (source.equals("SBAZAR")) throw new Blocked();
                return 180000;
            }
        };
        var task = new FavoritePriceRefresh(db, reader, new FavoritePriceHistory(db),
                org.mockito.Mockito.mock(FavoritePriceAlerts.class), null, new ListingChecks(db));
        task.refresh();
        assertEquals(List.of("SBAZAR", "SAUTO"), called);
        assertEquals(180000, db.queryForObject("SELECT price_value FROM cars WHERE id=100", Integer.class));
        assertEquals(99, db.queryForObject("SELECT COUNT(*) FROM cars WHERE price_value=200000", Integer.class));
    }

    @Test
    void checksOldSearchHitsOnceAndRequiresTwoSeparatedRemovalResponses() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:availability;MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        var db = new JdbcTemplate(ds);
        db.execute("CREATE TABLE cars(id BIGINT PRIMARY KEY, listing_status TEXT, url TEXT)");
        String url = "https://www.sbazar.cz/inzerat/123-golf";
        db.update("INSERT INTO cars VALUES (1,'ACTIVE',?)", url);
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V15__listing_checks.sql")).execute(ds);
        var checks = new ListingChecks(db);
        var car = org.mockito.Mockito.mock(com.yourapp.carbot.entity.CarEntity.class);
        org.mockito.Mockito.when(car.getId()).thenReturn(1L);
        org.mockito.Mockito.when(car.getSource()).thenReturn("SBAZAR");
        org.mockito.Mockito.when(car.getUrl()).thenReturn(url);
        org.mockito.Mockito.when(car.getCreatedAt()).thenReturn(java.time.LocalDateTime.now());
        checks.request(List.of(car));
        assertEquals(0, db.queryForObject("SELECT count(*) FROM listing_checks", Integer.class));
        org.mockito.Mockito.when(car.getCreatedAt()).thenReturn(java.time.LocalDateTime.now().minusDays(2));
        checks.request(List.of(car));
        checks.request(List.of(car));
        assertEquals(1, db.queryForObject("SELECT count(*) FROM listing_checks", Integer.class));
        checks.record(1, url, ListingChecks.Result.MISSING);
        checks.record(1, url, ListingChecks.Result.MISSING);
        assertEquals("ACTIVE", db.queryForObject("SELECT listing_status FROM cars", String.class));
        assertTrue(db.queryForObject("SELECT requested_at>CURRENT_TIMESTAMP FROM listing_checks", Boolean.class));
        checks.record(1, url, ListingChecks.Result.VERIFIED);
        assertNull(db.queryForObject("SELECT missing_since FROM cars", java.sql.Timestamp.class));
        checks.request(List.of(car));
        assertNull(db.queryForObject("SELECT requested_at FROM listing_checks", OffsetDateTime.class));
        db.update("UPDATE cars SET missing_since=?", java.time.LocalDateTime.now().minusHours(7));
        checks.record(1, url, ListingChecks.Result.UNKNOWN);
        assertEquals("ACTIVE", db.queryForObject("SELECT listing_status FROM cars", String.class));
        checks.record(1, url, ListingChecks.Result.MISSING);
        assertEquals("EXPIRED", db.queryForObject("SELECT listing_status FROM cars", String.class));
        assertNull(db.queryForObject("SELECT requested_at FROM listing_checks", OffsetDateTime.class));
    }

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
        for (String file : List.of("V2__premium_car_selection", "V3__premium_access","V4__favorite_price_tracking","V5__favorite_price_history","V15__listing_checks")) {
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
                org.mockito.Mockito.mock(com.yourapp.carbot.bot.PremiumAnalytics.class)), null, new ListingChecks(db));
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
