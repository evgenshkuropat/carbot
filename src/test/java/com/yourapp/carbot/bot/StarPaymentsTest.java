package com.yourapp.carbot.bot;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.telegram.telegrambots.meta.api.objects.payments.RefundedPayment;
import org.telegram.telegrambots.meta.api.objects.payments.SuccessfulPayment;

import java.time.OffsetDateTime;
import static org.junit.jupiter.api.Assertions.*;

class StarPaymentsTest {
    @Test
    void validatesPayerAndExtendsOncePerReceipt() throws Exception {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:stars;MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        var db = new JdbcTemplate(ds);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        db.execute("CREATE TABLE telegram_subscribers(chat_id bigint primary key)");
        db.execute("INSERT INTO telegram_subscribers VALUES (42),(43)");
        db.execute("CREATE TABLE cars(id bigint primary key, price_value int)");
        db.execute("CREATE TABLE favorite_cars(chat_id bigint, car_id bigint, tracked_price int)");
        for (String file : new String[]{"V2__premium_car_selection","V3__premium_access","V7__premium_stars","V9__star_payment_review"}) {
            new ResourceDatabasePopulator(new ClassPathResource("db/migration/" + file + ".sql")).execute(ds);
        }
        var premium = new PremiumAccess(db, null);
        var service = new StarPayments(db, premium);
        var invoice = StarPayments.invoice(42, "ru");
        invoice.validate();
        String payload = invoice.getPayload();
        assertEquals("XTR", invoice.getCurrency());
        assertEquals(1, invoice.getPrices().size());
        assertEquals(350, invoice.getPrices().get(0).getAmount());
        assertTrue(service.checkout(42, payload, 350, "XTR"));
        assertFalse(service.checkout(43, payload, 350, "XTR"));
        assertFalse(service.checkout(42, payload, 349, "XTR"));
        assertFalse(service.checkout(42, payload, 350, "CZK"));
        String sql = "SELECT premium_until FROM premium_access WHERE chat_id=42";
        assertTrue(db.queryForList(sql).isEmpty());
        premium.grant(42, 4);
        var end = db.queryForObject(sql, OffsetDateTime.class);
        var payment = new SuccessfulPayment();
        payment.setCurrency("XTR");
        payment.setInvoicePayload(payload);
        payment.setTotalAmount(350);
        payment.setTelegramPaymentChargeId("first");
        assertThrows(IllegalArgumentException.class, () -> service.paid(43, payment));
        tx.executeWithoutResult(status -> assertTrue(service.paid(42, payment)));
        assertFalse(service.paid(42, payment));
        assertEquals(end, db.queryForObject(sql, OffsetDateTime.class));
        assertFalse(service.checkout(42, payload, 350, "XTR"));
        long first = service.pending(0).get(0).id();
        tx.executeWithoutResult(status -> assertEquals(42L, service.approve(1, first)));
        assertNull(service.approve(2, first));
        assertEquals(end.plusDays(30), db.queryForObject(sql, OffsetDateTime.class));
        payment.setTelegramPaymentChargeId("second");
        assertTrue(service.paid(42, payment));
        service.approve(1, service.pending(42).get(0).id());
        assertEquals(end.plusDays(60), db.queryForObject(sql, OffsetDateTime.class));
        assertTrue(service.summary().contains("700 XTR"));
        var refund = new RefundedPayment("XTR", 350, payload, "first");
        tx.executeWithoutResult(status -> assertTrue(service.refunded(42, refund)));
        assertFalse(service.refunded(42, refund));
        assertFalse(service.paid(42, payment));
        assertEquals(end.plusDays(30), db.queryForObject(sql, OffsetDateTime.class));
        assertTrue(service.summary().contains("350 XTR"));
        payment.setTelegramPaymentChargeId("third");
        service.paid(42, payment);
        long third = service.pending(42).get(0).id();
        assertTrue(service.refunded(42, new RefundedPayment("XTR", 350, payload, "third")));
        assertNull(service.approve(1, third));
        assertEquals(end.plusDays(30), db.queryForObject(sql, OffsetDateTime.class));
    }
}
