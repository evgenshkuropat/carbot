package com.yourapp.carbot.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

@Service
public class FavoritePriceHistory {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
            .withZone(ZoneId.of("Europe/Prague"));
    private final JdbcTemplate db;

    public FavoritePriceHistory(JdbcTemplate db) {
        this.db = db;
    }

    // Only the scheduler holding the database lock writes snapshots.
    public void capture() {
        db.update("""
                INSERT INTO car_price_history(car_id, price_value)
                SELECT c.id, c.price_value FROM cars c
                JOIN (SELECT DISTINCT f.car_id FROM favorite_cars f
                      JOIN premium_access p ON p.chat_id=f.chat_id
                      WHERE p.premium_until>CURRENT_TIMESTAMP) watched ON watched.car_id=c.id
                WHERE c.price_value>0 AND c.listing_status='ACTIVE'
                AND c.price_value IS DISTINCT FROM (
                    SELECT h.price_value FROM car_price_history h WHERE h.car_id=c.id ORDER BY h.id DESC LIMIT 1
                )
                """);
    }

    private record Labels(String title, String last, String pending, String removed) {}
    private record Point(int price, OffsetDateTime date) {}

    public String display(long chat, long car, String lang) {
        Labels labels = switch (lang) {
            case "ru" -> new Labels("История цен", "Проверка по ссылке", "Ожидаем первую проверку", "Авто больше нет в избранном.");
            case "uk" -> new Labels("Історія цін", "Перевірка за посиланням", "Очікуємо на першу перевірку", "Авто більше немає в обраному.");
            case "cs" -> new Labels("Vývoj ceny", "Kontrola odkazu", "Čekáme na první kontrolu", "Auto již není v oblíbených.");
            default -> new Labels("Price history", "Last direct check", "Waiting for first check", "Car no longer in favorites.");
        };
        var rows = db.queryForList("""
                SELECT c.title, c.price_value, k.checked_at, p.chat_id AS premium_id
                FROM favorite_cars f JOIN cars c ON c.id=f.car_id
                LEFT JOIN favorite_price_checks k ON k.car_id=c.id
                LEFT JOIN premium_access p ON p.chat_id=f.chat_id AND p.premium_until>CURRENT_TIMESTAMP
                WHERE f.chat_id=? AND f.car_id=?
                """, chat, car);
        if (rows.isEmpty()) return labels.removed();
        var carRow = rows.get(0);
        if (carRow.get("premium_id") == null) return null;
        var points = db.query("""
                SELECT price_value, observed_at FROM car_price_history WHERE car_id=? ORDER BY id DESC LIMIT 15
                """, (rs, i) -> new Point(rs.getInt(1), rs.getObject(2, OffsetDateTime.class)), car);
        StringBuilder text = new StringBuilder("📈 ").append(labels.title()).append(" · Praha\n🚗 ")
                .append(carRow.get("title")).append("\n");
        Integer current = (Integer) carRow.get("price_value");
        if (current != null && current > 0) text.append("💰 ").append(money(current)).append("\n");
        Object last = carRow.get("checked_at");
        if (last != null) {
            var instant = last instanceof OffsetDateTime odt ? odt.toInstant() : ((java.sql.Timestamp) last).toInstant();
            text.append(labels.last()).append(" · ").append(DATE.format(instant)).append("\n");
        }
        if (points.isEmpty()) text.append(labels.pending());
        for (int i = 0; i < points.size(); i++) {
            Point point = points.get(i);
            text.append("\n").append(DATE.format(point.date())).append("  ").append(money(point.price()));
            if (i + 1 < points.size()) {
                int delta = point.price() - points.get(i + 1).price();
                text.append(delta < 0 ? "  ↓ " : "  ↑ ").append(money(Math.abs(delta)));
            }
        }
        return text.toString();
    }

    private String money(int amount) {
        return String.format(Locale.ROOT, "%,d Kč", amount).replace(',', ' ');
    }
}
