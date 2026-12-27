package com.yourapp.carbot.bot;

import java.util.List;
import java.util.ArrayList;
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
    record Method(String code, String label, String destination, boolean online) {}
    private final List<Method> methods;

    public List<Method> methods() { return methods; }

    public BankPayments(JdbcTemplate db, PremiumAccess premium,
            @Value("${PREMIUM_CESKA_ACCOUNT:${bank.0800:}}") String ceska,
            @Value("${PREMIUM_RB_ACCOUNT:${bank.5500:${support.raiffeisen-account:}}}") String rb,
            @Value("${PREMIUM_PRIVATBANK_URL:${PRIVATBANK:${support.privatbank-url:}}}") String privat,
            @Value("${PREMIUM_PAYPAL_URL:${PAYPAL:${support.paypal-url:}}}") String paypal,
            @Value("${PREMIUM_REVOLUT_URL:${REVOLUT:${support.revolut-url:}}}") String revolut) {
        this.db = db;
        this.premium = premium;
        var choices = new ArrayList<Method>();
        if (!rb.isBlank()) choices.add(new Method("rb", "Raiffeisenbank", rb.strip(), false));
        if (!ceska.isBlank()) choices.add(new Method("cs", "Česká spořitelna", ceska.strip(), false));
        if (privat.startsWith("https://")) choices.add(new Method("privat", "PrivatBank", privat.strip(), true));
        if (paypal.startsWith("https://")) choices.add(new Method("paypal", "PayPal", paypal.strip(), true));
        if (revolut.startsWith("https://")) choices.add(new Method("revolut", "Revolut", revolut.strip(), true));
        methods = List.copyOf(choices);
    }

    record Request(long id, long chat, String status, int amount, int days) {}
    private List<Request> find(String where, Object... args) {
        return db.query("SELECT id,chat_id,status,amount_czk,days FROM premium_bank_requests WHERE " + where,
                (r,i) -> new Request(r.getLong(1),r.getLong(2),r.getString(3),r.getInt(4),r.getInt(5)), args);
    }

    @Transactional
    public Request open(long chat) {
        if (methods.isEmpty() || !premium.subscriber(chat)) return null;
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

    boolean awaitingReview(long chat) {
        return !find("chat_id=? AND status='PENDING'", chat).isEmpty();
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

    record Copy(String instructions, String paid, String pending, String approved, String rejected) {}
    static Copy copy(String lang) {
        return switch (lang) {
            case "ru" -> new Copy("Переведите 99 Kč. Укажите номер в поле VS или комментарии к переводу. После оплаты нажмите «Я оплатил».",
                    "Я оплатил", "На проверке. Не платите повторно.", "Оплата подтверждена. Premium +30 дней.", "Перевод не подтверждён. /paysupport");
            case "uk" -> new Copy("Перекажіть 99 Kč. Вкажіть номер у полі VS або в коментарі до переказу. Після оплати натисніть «Я оплатив».",
                    "Я оплатив", "На перевірці. Не платіть повторно.", "Оплату підтверджено. Premium +30 днів.", "Переказ не підтверджено. /paysupport");
            case "cs" -> new Copy("Pošlete 99 Kč. Číslo uveďte jako variabilní symbol nebo do poznámky. Po platbě stiskněte Zaplaceno.",
                    "Zaplaceno", "Čeká na ověření. Neplaťte znovu.", "Platba potvrzena. Premium +30 dní.", "Platba nepotvrzena. /paysupport");
            default -> new Copy("Send 99 Kč. Enter the reference in the VS field or transfer note. After payment, tap I paid.",
                    "I paid", "Under review. Do not pay again.", "Payment confirmed. Premium +30 days.", "Transfer not confirmed. /paysupport");
        };
    }
}
