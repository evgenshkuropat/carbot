package com.yourapp.carbot.bot;

import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.time.OffsetDateTime;

import static com.yourapp.carbot.bot.BotActions.label;

record PremiumAccount(int filters, int favorites, Long request, boolean answered, String payment, String reference) {
    static PremiumAccount load(JdbcTemplate db, long chat, boolean active) {
        int filters = active ? db.queryForObject("""
                SELECT COUNT(*) FROM user_filters WHERE chat_id=? AND filter_ready AND filter_slot BETWEEN 1 AND 5
                AND (max_price IS NOT NULL OR max_mileage IS NOT NULL OR year_from IS NOT NULL OR
                     TRIM(CONCAT(car_type,brand,model_query,location,fuel_type,transmission)) <> '')
                """, Integer.class, chat) : 0;
        int favorites = active ? db.queryForObject("SELECT COUNT(*) FROM favorite_cars WHERE chat_id=?", Integer.class, chat) : 0;
        record Pick(long id, boolean done) {}
        Pick pick = db.query("""
                SELECT id,answered_at FROM car_selection_requests WHERE chat_id=?
                ORDER BY CASE WHEN answered_at IS NULL THEN 0 ELSE 1 END,id DESC LIMIT 1
                """, (rs,i) -> new Pick(rs.getLong(1), rs.getObject(2) != null), chat).stream().findFirst().orElse(null);
        record Payment(String state, String ref) {}
        Payment pay = db.query("""
                SELECT state,ref FROM (
                    SELECT status AS state, CONCAT('VS ',id) AS ref, COALESCE(reviewed_at,submitted_at,created_at) AS event_time
                    FROM premium_bank_requests WHERE chat_id=?
                    UNION ALL
                    SELECT CASE WHEN refunded_at IS NOT NULL THEN 'REFUNDED' WHEN granted_until IS NULL THEN 'PENDING'
                                ELSE 'APPROVED' END, CONCAT(stars,' ⭐'), COALESCE(refunded_at,reviewed_at,paid_at)
                    FROM premium_star_payments WHERE chat_id=?
                ) payments ORDER BY CASE WHEN state='PENDING' THEN 0 ELSE 1 END,event_time DESC LIMIT 1
                """, (rs,i) -> new Payment(rs.getString(1), rs.getString(2)), chat, chat)
                .stream().findFirst().orElse(new Payment("", ""));
        return new PremiumAccount(filters, favorites, pick == null ? null : pick.id(), pick != null && pick.done(), pay.state(), pay.ref());
    }

    boolean reviewing() { return payment.equals("PENDING"); }

    String statuses(String lang) {
        StringBuilder text = new StringBuilder();
        if (request != null) {
            text.append("\n🚗 ").append(label(lang, "Подбор", "Підбір", "Výběr auta", "Car request"))
                    .append(" №").append(request).append(" · ").append(answered
                            ? label(lang, "ответ отправлен", "відповідь надіслано", "odpověď odeslána", "reply sent")
                            : label(lang, "в очереди", "у черзі", "ve frontě", "queued"));
        }
        if (!payment.isEmpty()) {
            text.append("\n💳 ").append(reference).append(" · ").append(switch (payment) {
                case "OPEN" -> label(lang, "реквизиты открыты", "реквізити відкрито", "platební údaje zobrazeny", "details viewed");
                case "PENDING" -> label(lang, "оплата на проверке", "оплата на перевірці", "ověřujeme platbu", "under review");
                case "APPROVED" -> label(lang, "оплата подтверждена", "оплату підтверджено", "platba potvrzena", "payment confirmed");
                case "REFUNDED" -> label(lang, "возврат", "повернення коштів", "platba vrácena", "refunded");
                default -> label(lang, "перевод не подтверждён", "переказ не підтверджено", "platba nepotvrzena", "transfer not confirmed");
            });
        }
        return text.toString();
    }

    String dashboard(String lang, boolean trial, String expiry, OffsetDateTime now, OffsetDateTime until) {
        long minutes = Math.max(1, Duration.between(now, until).plusSeconds(59).toMinutes());
        var remaining = new java.util.StringJoiner(" ");
        if (minutes >= 1440) remaining.add(minutes / 1440 + label(lang, " дн.", " дн.", " d", " d"));
        long hours = minutes / 60 % 24;
        if (hours > 0) remaining.add(hours + label(lang, " ч", " год", " h", " h"));
        if (minutes < 1440 && minutes % 60 != 0)
            remaining.add(minutes % 60 + label(lang, " мин", " хв", " min", " min"));
        String time = remaining.toString();
        String title = label(lang, "Мой Premium", "Мій Premium", "Moje Premium", "My Premium");
        String state = trial ? label(lang, "Пробный доступ", "Пробний доступ", "Zkušební přístup", "Free trial")
                : label(lang, "Premium активен", "Premium активний", "Premium je aktivní", "Premium active");
        String text = "💎 " + title + "\n\n🟢 " + state + "\n📅 " + expiry
                + "\n⏳ " + label(lang, "Осталось", "Залишилося", "Zbývá", "Time left") + " · " + time
                + "\n\n🔍 " + label(lang, "Настроено фильтров", "Налаштовано фільтрів", "Nastavené filtry", "Filters set up")
                + " · " + filters + "/5\n⭐ " + label(lang, "Авто в избранном", "Авто в обраному", "Oblíbená auta", "Saved cars")
                + " · " + favorites + statuses(lang);
        if (reviewing()) return text + "\n" + label(lang, "Не платите повторно.", "Не платіть повторно.", "Neplaťte znovu.", "Do not pay again.");
        if (!trial) return text;
        String tip;
        if (minutes <= 1440) tip = label(lang, "После пробного периода останется только фильтр №1. Автопродления нет.",
                "Після пробного періоду залишиться лише фільтр №1. Автопродовження немає.",
                "Po skončení zkušební doby zůstane aktivní jen filtr č. 1. Bez automatického prodloužení.",
                "Only filter #1 stays active after your trial. No automatic renewal.");
        else if (filters < 2) tip = label(lang, "Попробуйте два фильтра, чтобы сравнить разные марки или бюджеты.",
                "Спробуйте два фільтри, щоб порівняти різні марки або бюджети.",
                "Zkuste dva filtry pro porovnání různých značek nebo rozpočtů.",
                "Try two filters to compare different brands or budgets.");
        else if (favorites == 0) tip = label(lang, "Добавьте авто в избранное, чтобы следить за ценой.",
                "Додайте авто в обране, щоб стежити за ціною.", "Přidejte auto do oblíbených a sledujte jeho cenu.",
                "Save a car to track its price.");
        else if (request == null) tip = label(lang, "Не знаете, что выбрать? Попробуйте подбор авто.",
                "Не знаєте, що обрати? Спробуйте підбір авто.", "Nevíte, co vybrat? Zkuste výběr auta.",
                "Not sure what to choose? Try car selection.");
        else return text;
        return text + "\n\n💡 " + tip;
    }
}
