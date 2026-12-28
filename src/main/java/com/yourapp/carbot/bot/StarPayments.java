package com.yourapp.carbot.bot;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.telegram.telegrambots.meta.api.methods.invoices.SendInvoice;
import org.telegram.telegrambots.meta.api.objects.payments.LabeledPrice;
import org.telegram.telegrambots.meta.api.objects.payments.RefundedPayment;
import org.telegram.telegrambots.meta.api.objects.payments.SuccessfulPayment;

import java.time.OffsetDateTime;
import java.time.Instant;
import java.time.ZoneOffset;
import org.telegram.telegrambots.meta.api.objects.payments.star.StarTransaction;
import org.telegram.telegrambots.meta.api.objects.payments.transactionpartner.TransactionPartnerUser;

@Service
public class StarPayments {
    static final int PRICE = 350;
    private static final String PRODUCT = "autocz-premium-30d-v1:";
    private final JdbcTemplate db;
    private final PremiumAccess premium;

    public StarPayments(JdbcTemplate db, PremiumAccess premium) {
        this.db = db;
        this.premium = premium;
    }

    static String offer(String lang) {
        return "⭐ " + PRICE + " · " + switch (lang) {
            case "ru" -> "30 дней";
            case "uk" -> "30 днів";
            case "cs" -> "30 dní";
            default -> "30 days";
        };
    }

    static String terms(String lang) {
        return offer(lang) + ". " + switch (lang) {
            case "ru" -> "Разовый платёж. Администратор вручную добавит 30 дней после проверки оплаты.";
            case "uk" -> "Разова оплата. Адміністратор вручну додасть 30 днів після перевірки оплати.";
            case "cs" -> "Jednorázová platba. Správce po ověření platby ručně přidá 30 dní.";
            default -> "One-time payment. An admin will manually add 30 days after verifying payment.";
        };
    }

    static SendInvoice invoice(long chat, String lang) {
        return SendInvoice.builder().chatId(chat).title("AutoCZ Premium").description(terms(lang))
                .currency("XTR").providerToken("").payload(PRODUCT + chat).startParameter("premium")
                .price(new LabeledPrice("AutoCZ Premium", PRICE)).build();
    }

    private boolean valid(long chat, String payload, Integer amount, String currency) {
        return chat > 0 && (PRODUCT + chat).equals(payload) && Integer.valueOf(PRICE).equals(amount)
                && "XTR".equals(currency);
    }

    public boolean checkout(long chat, String payload, Integer amount, String currency) {
        return valid(chat, payload, amount, currency) && pending(chat).isEmpty() && !db.queryForList(
                "SELECT chat_id FROM telegram_subscribers WHERE chat_id=?", Long.class, chat).isEmpty();
    }

    @Transactional
    public boolean paid(long chat, SuccessfulPayment payment) {
        String id = payment.getTelegramPaymentChargeId();
        if (!valid(chat, payment.getInvoicePayload(), payment.getTotalAmount(), payment.getCurrency())
                || id == null || id.isBlank()) throw new IllegalArgumentException("Invalid AutoCZ Stars receipt");
        return register(chat, id, OffsetDateTime.now(ZoneOffset.UTC));
    }

    private boolean register(long chat, String id, OffsetDateTime paidAt) {
        // Use the same lock as trial activation and manual grants. The unique charge is the replay key.
        db.queryForList("SELECT chat_id FROM telegram_subscribers WHERE chat_id=? FOR UPDATE", Long.class, chat);
        if (!db.queryForList("SELECT chat_id FROM premium_star_payments WHERE charge_id=?", Long.class, id).isEmpty())
            return false;
        db.update("INSERT INTO premium_star_payments(charge_id,chat_id,stars,paid_at) VALUES(?,?,?,?)",
                id, chat, PRICE, paidAt);
        return true;
    }

    // Replayed receipts go to the same manual review queue. Never grant from history.
    @Transactional
    public Long reconcile(StarTransaction event) {
        String id = event.getId();
        if (id == null || id.isBlank() || event.getAmount() == null
                || Math.abs(event.getAmount()) != PRICE || event.getDate() == null
                || (event.getNanoStarAmount() != null && event.getNanoStarAmount() != 0)) return null;
        if (event.getSource() instanceof TransactionPartnerUser source && event.getReceiver() == null
                && event.getAmount() == PRICE && source.getUser() != null) {
            long chat = source.getUser().getId();
            if (!valid(chat, source.getInvoicePayload(), event.getAmount(), "XTR")) return null;
            if (!db.queryForList("SELECT charge_id FROM premium_star_payments WHERE charge_id=?", String.class, id).isEmpty())
                return null;
            var at = Instant.ofEpochSecond(event.getDate()).atOffset(ZoneOffset.UTC);
            return register(chat, id, at) ? chat : null;
        }
        if (event.getReceiver() instanceof TransactionPartnerUser receiver && event.getSource() == null
                && receiver.getUser() != null) {
            long chat = receiver.getUser().getId();
            // The refund shares the original charge ID. Require an exact local receipt match.
            if (db.queryForList("""
                    SELECT charge_id FROM premium_star_payments
                    WHERE chat_id=? AND charge_id=? AND stars=? AND refunded_at IS NULL
                    """, String.class, chat, id, PRICE).isEmpty()) return null;
            return refunded(chat, new RefundedPayment("XTR", PRICE, PRODUCT + chat, id)) ? chat : null;
        }
        return null;
    }

    record Review(long id, long chat) {}
    private static final String PENDING = "granted_until IS NULL AND refunded_at IS NULL";

    java.util.List<Review> pending(long chat) {
        return db.query("SELECT review_id,chat_id FROM premium_star_payments WHERE " + PENDING
                + " AND (?=0 OR chat_id=?) ORDER BY review_id LIMIT 10",
                (r,i) -> new Review(r.getLong(1), r.getLong(2)), chat, chat);
    }

    @Transactional
    public Long approve(long admin, long id) {
        var chats = db.queryForList("SELECT chat_id FROM premium_star_payments WHERE review_id=? AND " + PENDING,
                Long.class, id);
        if (chats.isEmpty() || !premium.subscriber(chats.get(0))) return null;
        long chat = chats.get(0);
        // Same lock order as refunds. Recheck after waiting for the subscriber lock.
        if (db.queryForList("SELECT review_id FROM premium_star_payments WHERE review_id=? AND " + PENDING
                + " FOR UPDATE", Long.class, id).isEmpty()) return null;
        db.update("UPDATE premium_star_payments SET granted_until=?, reviewed_by=?, reviewed_at=CURRENT_TIMESTAMP WHERE review_id=?",
                premium.extend(chat, 30), admin, id);
        return chat;
    }

    @Transactional
    public boolean refunded(long chat, RefundedPayment refund) {
        if (!valid(chat, refund.getInvoicePayload(), refund.getTotalAmount(), refund.getCurrency())) return false;
        db.queryForList("SELECT chat_id FROM telegram_subscribers WHERE chat_id=? FOR UPDATE", Long.class, chat);
        var ends = db.queryForList("""
                SELECT granted_until FROM premium_star_payments
                WHERE chat_id=? AND charge_id=? AND refunded_at IS NULL FOR UPDATE
                """, OffsetDateTime.class, chat, refund.getTelegramPaymentChargeId());
        if (ends.isEmpty()) return false;
        db.update("UPDATE premium_star_payments SET refunded_at=CURRENT_TIMESTAMP WHERE charge_id=?",
                refund.getTelegramPaymentChargeId());
        var now = OffsetDateTime.now();
        var end = ends.get(0);
        if (end != null && end.isAfter(now)) {
            var start = end.minusDays(30);
            var unused = java.time.Duration.between(start.isAfter(now) ? start : now, end);
            var active = db.queryForList("SELECT premium_until FROM premium_access WHERE chat_id=? AND premium_until>CURRENT_TIMESTAMP FOR UPDATE",
                    OffsetDateTime.class, chat);
            if (!active.isEmpty() && !active.get(0).isBefore(end)) {
                // Later purchases move forward when unused days are returned. Keep their
                // boundaries aligned so a second refund cannot consume a bank extension.
                var later = db.query("""
                        SELECT charge_id, granted_until FROM premium_star_payments
                        WHERE chat_id=? AND refunded_at IS NULL AND granted_until>? AND granted_until<=?
                        FOR UPDATE
                        """, (r, i) -> new Object[]{r.getObject(2, OffsetDateTime.class).minus(unused), r.getString(1)},
                        chat, end, active.get(0));
                if (!later.isEmpty()) db.batchUpdate(
                        "UPDATE premium_star_payments SET granted_until=? WHERE charge_id=?", later);
                db.update("UPDATE premium_access SET premium_until=? WHERE chat_id=?",
                        active.get(0).minus(unused), chat);
            }
        }
        return true;
    }

    public String summary() {
        String total = db.queryForObject("SELECT COALESCE(SUM(stars),0) FROM premium_star_payments WHERE refunded_at IS NULL", String.class);
        return "⭐ AutoCZ · " + total + " XTR (без возвратов)\nПоследние 10 платежей\n" +
                String.join("\n", db.query("""
                        SELECT chat_id, stars, paid_at, refunded_at FROM premium_star_payments ORDER BY paid_at DESC LIMIT 10
                        """, (rs, i) -> rs.getObject(3, OffsetDateTime.class).toLocalDate() + " · ID " + rs.getLong(1)
                        + " · " + rs.getInt(2) + " ⭐" + (rs.getObject(4) == null ? "" : " ↩")));
    }
}
