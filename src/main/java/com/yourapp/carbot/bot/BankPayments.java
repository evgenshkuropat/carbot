package com.yourapp.carbot.bot;

import java.util.List;
import java.util.stream.Stream;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.PropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@PropertySource(value="file:./rentbot-accounts.local.properties", ignoreResourceNotFound=true)
public class BankPayments {
    private final JdbcTemplate db;
    private final PremiumAccess premium;
    private final String accounts;

    public String accounts() {
        return accounts;
    }

    public BankPayments(JdbcTemplate db, PremiumAccess premium,
            @Value("${PREMIUM_CESKA_ACCOUNT:${bank.0800:}}") String ceska,
            @Value("${PREMIUM_RB_ACCOUNT:${bank.5500:${support.raiffeisen-account:}}}") String rb) {
        this.db = db;
        this.premium = premium;
        accounts = Stream.of(ceska, rb).map(String::trim).filter(s -> !s.isEmpty()).distinct()
                .collect(Collectors.joining("\n"));
    }

    record Request(long id, long chat, String status, int amount, int days) {}
    private List<Request> find(String where, Object... args) {
        return db.query("SELECT id,chat_id,status,amount_czk,days FROM premium_bank_requests WHERE " + where,
                (r,i) -> new Request(r.getLong(1),r.getLong(2),r.getString(3),r.getInt(4),r.getInt(5)), args);
    }

    @Transactional
    public Request open(long chat) {
        if (accounts.isBlank() || !premium.subscriber(chat)) return null;
        String active = "chat_id=? AND status IN ('OPEN','PENDING')";
        var current = find(active, chat);
        if (!current.isEmpty()) return current.get(0);
        db.update("INSERT INTO premium_bank_requests(chat_id) VALUES (?)", chat);
        return find(active, chat).get(0);
    }

    @Transactional
    public Request submit(long chat, long id) {
        if (db.update("UPDATE premium_bank_requests SET status='PENDING', submitted_at=CURRENT_TIMESTAMP " +
                "WHERE id=? AND chat_id=? AND status='OPEN'", id, chat) != 1) return null;
        return find("id=?", id).get(0);
    }

    List<Request> pending() {
        return find("status='PENDING' ORDER BY submitted_at LIMIT 10");
    }

    @Transactional
    public Request review(long admin, long id, boolean approve) {
        var rows = find("id=? AND status='PENDING' FOR UPDATE", id);
        if (rows.isEmpty()) return null;
        var request = rows.get(0);
        if (approve) {
            if (!premium.subscriber(request.chat())) return null;
            premium.extend(request.chat(), request.days());
        }
        db.update("UPDATE premium_bank_requests SET status=?,reviewed_at=CURRENT_TIMESTAMP,reviewed_by=? WHERE id=?",
                approve ? "APPROVED" : "REJECTED", admin, id);
        return request;
    }

    record Copy(String offer, String instructions, String paid, String pending, String approved, String rejected) {}
    static Copy copy(String lang) {
        return switch (lang) {
            case "ru" -> new Copy("Банк · 99 Kč / 30 дней", "Переведите 99 Kč на один из счетов. Укажите VS и нажмите «Я оплатил». Доступ на 30 дней после проверки администратором.",
                    "Я оплатил", "На проверке. Не платите повторно.", "Оплата подтверждена. Premium +30 дней.", "Перевод не подтверждён. /paysupport");
            case "uk" -> new Copy("Банк · 99 Kč / 30 днів", "Перекажіть 99 Kč на один із рахунків. Вкажіть VS і натисніть «Я оплатив». Доступ на 30 днів після перевірки адміністратором.",
                    "Я оплатив", "На перевірці. Не платіть повторно.", "Оплату підтверджено. Premium +30 днів.", "Переказ не підтверджено. /paysupport");
            case "cs" -> new Copy("Převod · 99 Kč / 30 dní", "Pošlete 99 Kč na jeden z účtů. Uveďte VS a stiskněte Zaplaceno. Přístup na 30 dní po ověření správcem.",
                    "Zaplaceno", "Čeká na ověření. Neplaťte znovu.", "Platba potvrzena. Premium +30 dní.", "Platba nepotvrzena. /paysupport");
            default -> new Copy("Bank · 99 Kč / 30 days", "Send 99 Kč to one account. Include the VS and tap I paid. Access for 30 days after admin verification.",
                    "I paid", "Under review. Do not pay again.", "Payment confirmed. Premium +30 days.", "Transfer not confirmed. /paysupport");
        };
    }
}
