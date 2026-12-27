package com.yourapp.carbot.bot;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import static org.junit.jupiter.api.Assertions.*;

class BankPaymentsTest {
    @Test
    void onlyOwnerCanSubmitAndOnlyOneReviewExtendsPremium() throws Exception {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:bank;MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        var db = new JdbcTemplate(ds);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        db.execute("CREATE TABLE telegram_subscribers(chat_id bigint primary key)");
        db.execute("INSERT INTO telegram_subscribers VALUES (42),(43)");
        db.execute("CREATE TABLE cars(id bigint primary key, price_value int)");
        db.execute("CREATE TABLE favorite_cars(chat_id bigint, car_id bigint, tracked_price int)");
        for (String file : new String[]{"V2__premium_car_selection","V3__premium_access","V8__premium_bank_requests"}) {
            new ResourceDatabasePopulator(new ClassPathResource("db/migration/" + file + ".sql")).execute(ds);
        }
        var premium = new PremiumAccess(db, null);
        var bank = new BankPayments(db, premium, "test/0800", "test/5500", "", "", "");
        tx.executeWithoutResult(status -> {
            assertNull(bank.open(999));
            var request = bank.open(42);
            assertEquals(99, request.amount());
            assertEquals(request, bank.open(42));
            assertNull(bank.submit(43, request.id()));
            assertNull(bank.review(1, request.id(), true));
            assertNotNull(bank.submit(42, request.id()));
            assertNull(bank.submit(42, request.id()));
            assertEquals(bank.open(42), bank.pending().get(0));
            assertNotNull(bank.review(1, request.id(), false));
            assertTrue(bank.pending().isEmpty());
            assertNull(bank.review(1, request.id(), true));
            assertEquals(0, db.queryForObject("SELECT count(*) FROM premium_access", Integer.class));
            var until = premium.extend(42, 7);
            var next = bank.open(42);
            assertNotEquals(request.id(), next.id());
            bank.submit(42, next.id());
            assertNotNull(bank.review(1, next.id(), true));
            assertNull(bank.review(2, next.id(), true));
            assertEquals(until.plusDays(30).toEpochSecond(), db.queryForObject(
                    "SELECT premium_until FROM premium_access WHERE chat_id=42", OffsetDateTime.class).toEpochSecond());
        });
    }
}
