package com.yourapp.carbot.bot;

import java.time.*;
import java.util.*;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class PremiumAnalytics {
    public enum Event { OPEN, BANK, STARS, ACTIVE, FAVORITE, HISTORY, DROP, FILTER2, FILTER3, FILTER4, FILTER5 }
    private final JdbcTemplate db;

    public PremiumAnalytics(JdbcTemplate db) { this.db = db; }

    // Only the most recent occurrence per interval is needed for rolling unique-user counts.
    public void record(long chat, Event event) {
        if (chat <= 0) return;
        try {
            var now = OffsetDateTime.now(ZoneOffset.UTC);
            long bucket = now.toLocalDate().toEpochDay();
            if (event != Event.OPEN && event != Event.BANK && event != Event.STARS) {
                var starts = db.queryForList("""
                        SELECT trial_started_at FROM premium_access WHERE chat_id=? AND trial_started_at>?
                        AND trial_started_at<=? AND premium_until>?
                        """, OffsetDateTime.class, chat, now.minusDays(7), now, now);
                if (starts.isEmpty()) return;
                bucket = Duration.between(starts.get(0), now).toDays() + 1;
            }
            if (db.update("UPDATE premium_events SET occurred_at=? WHERE chat_id=? AND kind=? AND bucket=?",
                    now, chat, event.name(), bucket) == 0) {
                db.update("INSERT INTO premium_events(chat_id,kind,bucket,occurred_at) VALUES(?,?,?,?)",
                        chat, event.name(), bucket, now);
            }
        } catch (DuplicateKeyException ignored) {
            // Another instance recorded this user in the same interval.
        } catch (RuntimeException error) {
            LoggerFactory.getLogger(getClass()).warn("Cannot record Premium event {}", event, error);
        }
    }

    private record Payment(long chat, OffsetDateTime at, boolean stars, OffsetDateTime submitted, int amount) {}

    void recordExpiryClick(long chat) {
        try {
            db.update("""
                    UPDATE premium_surveys SET first_clicked_at=CURRENT_TIMESTAMP
                    WHERE question='expiry' AND chat_id=? AND click_tracked AND sent_at<=CURRENT_TIMESTAMP
                      AND first_clicked_at IS NULL
                    """, chat);
        } catch (RuntimeException e) {
            LoggerFactory.getLogger(PremiumAnalytics.class).warn("Failed to record Premium renewal click", e);
        }
    }

    String report(int days) {
        var now = OffsetDateTime.now(ZoneOffset.UTC);
        var since = days == 0 ? OffsetDateTime.parse("1970-01-01T00:00Z") : now.minusDays(days);
        var tracking = db.queryForObject("SELECT started_at FROM premium_measurement WHERE id=1", OffsetDateTime.class);
        Map<Long, OffsetDateTime> trials = new HashMap<>();
        db.query("SELECT chat_id,trial_started_at FROM premium_access WHERE trial_started_at>=?",
                r -> { trials.put(r.getLong(1), r.getObject(2, OffsetDateTime.class)); }, since.minusDays(7));
        var payments = db.query("""
                SELECT chat_id, reviewed_at, 0, COALESCE(submitted_at,reviewed_at), amount_czk
                FROM premium_bank_requests WHERE status='APPROVED' AND reviewed_at>=?
                UNION ALL SELECT chat_id, COALESCE(reviewed_at,paid_at), 1, paid_at, stars FROM premium_star_payments
                WHERE granted_until IS NOT NULL AND refunded_at IS NULL AND COALESCE(reviewed_at,paid_at)>=?
                """, (r,i) -> new Payment(r.getLong(1), r.getObject(2, OffsetDateTime.class), r.getInt(3)==1,
                        r.getObject(4, OffsetDateTime.class), r.getInt(5)),
                since.minusDays(7), since.minusDays(7));
        Set<Long> buyers = new HashSet<>();
        int bank = 0, stars = 0;
        for (var payment : payments) {
            var start = trials.get(payment.chat());
            if (start != null && !payment.at().isBefore(start)) buyers.add(payment.chat());
            if (!payment.at().isBefore(since)) {
                if (payment.stars()) stars++; else bank++;
            }
        }
        int started = 0, completed = 0, converted = 0;
        for (var entry : trials.entrySet()) {
            if (!entry.getValue().isBefore(since)) started++;
            if (!entry.getValue().plusDays(7).isAfter(now)) {
                completed++;
                if (buyers.contains(entry.getKey())) converted++;
            }
        }
        Map<Event,Set<Long>> users = new EnumMap<>(Event.class);
        for (Event e : Event.values()) users.put(e, new HashSet<>());
        Map<Long,Set<Event>> slots = new HashMap<>();
        int[] active = new int[7];
        db.query("SELECT chat_id,kind,bucket FROM premium_events WHERE occurred_at>=?", r -> {
            long chat = r.getLong(1);
            Event e = Event.valueOf(r.getString(2));
            if (e != Event.OPEN && e != Event.STARS && e != Event.BANK
                    && (!trials.containsKey(chat) || trials.get(chat).isBefore(since))) return;
            users.get(e).add(chat);
            if (e == Event.ACTIVE) active[r.getInt(3)-1]++;
            if (e.name().startsWith("FILTER")) slots.computeIfAbsent(chat, k -> new HashSet<>()).add(e);
        }, since);
        Map<Long,Integer> requests = new HashMap<>();
        Set<Long> answered = new HashSet<>();
        db.query("SELECT chat_id,created_at,answered_at FROM car_selection_requests WHERE created_at>=?", r -> {
            long chat = r.getLong(1);
            var start = trials.get(chat);
            var created = r.getObject(2, OffsetDateTime.class);
            if (start == null || start.isBefore(since) || created.isBefore(start) || !created.isBefore(start.plusDays(7))) return;
            requests.merge(chat, 1, Integer::sum);
            if (r.getObject(3) != null) answered.add(chat);
        }, since);
        StringJoiner activity = new StringJoiner(" · ");
        for (int i=0; i<7; i++) {
            var cutoff = now.minusDays(i);
            long eligible = trials.values().stream().filter(t -> !t.isBefore(since) && !t.isAfter(cutoff)).count();
            activity.add("Д" + (i+1) + " " + active[i] + "/" + eligible);
        }
        return "💎 Premium · " + (days == 0 ? "всё время" : days + " дней")
                + "\nСбор событий с " + tracking.toLocalDate() + " UTC"
                + "\n\nЗа период · пользователей\nОткрыли Premium — " + users.get(Event.OPEN).size()
                + "\nНачали пробу — " + started + "\nЗавершили 7 дней — " + completed
                + "\nИз завершивших уже оплатили — " + converted
                + (completed == 0 ? "" : String.format(Locale.ROOT, " (%.1f%%)", converted*100.0/completed))
                + "\nВыбрали банк / Stars — " + users.get(Event.BANK).size() + " / " + users.get(Event.STARS).size()
                + "\nПодтверждённые платежи банк / Stars — " + bank + " / " + stars
                + "\n\nНачали пробу за период · действия за первые 7 дней"
                + "\nУникальные пользователи по функциям"
                + "\nНастроили 2+ / 3+ / 5 фильтров — " + slots.size() + " / "
                + slots.values().stream().filter(s -> s.size()>=2).count() + " / "
                + slots.values().stream().filter(s -> s.size()==4).count()
                + "\nДобавили в избранное — " + users.get(Event.FAVORITE).size()
                + "\nОткрыли историю цен — " + users.get(Event.HISTORY).size()
                + "\nПолучили уведомление о снижении — " + users.get(Event.DROP).size()
                + "\nПодбор · запросили / получили / повторили — " + requests.size() + " / " + answered.size()
                + " / " + requests.values().stream().filter(n -> n>1).count()
                + "\nАктивны / дошли до дня\n" + activity
                + announcementResults(since, now, trials, buyers)
                + expiryResults(since, now, payments, days)
                + "\n\nОпросы, отправленные за период"
                + surveyResults("benefit", "Что понравилось", since)
                + surveyResults("reason", "Почему не продлили", since);
    }

    private String expiryResults(OffsetDateTime since, OffsetDateTime now, List<Payment> payments, int days) {
        var closed = now.minusDays(7);
        var from = days == 0 ? since : since.minusDays(7);
        var reminders = db.query("""
                SELECT chat_id,sent_at,click_tracked,first_clicked_at FROM premium_surveys
                WHERE question='expiry' AND sent_at BETWEEN ? AND ?
                """, (r,i) -> new Reminder(r.getLong(1), r.getObject(2, OffsetDateTime.class),
                r.getBoolean(3), r.getObject(4, OffsetDateTime.class)), from, now);
        Map<Long, List<Payment>> byChat = new HashMap<>();
        for (var p : payments) byChat.computeIfAbsent(p.chat(), k -> new ArrayList<>()).add(p);
        var recent = new Conversion();
        var completed = new Conversion();
        for (var r : reminders) {
            var first = byChat.getOrDefault(r.chat(), List.of()).stream()
                    .filter(p -> !p.submitted().isBefore(r.sent()) && !p.submitted().isAfter(r.sent().plusDays(7))
                            && !p.submitted().isAfter(now))
                    .min(Comparator.comparing(Payment::submitted)).orElse(null);
            if (!r.sent().isBefore(since)) recent.add(r, first);
            if (!r.sent().isAfter(closed)) completed.add(r, first);
        }
        int failed = db.queryForObject("""
                SELECT COUNT(*) FROM premium_surveys WHERE question='expiry' AND sent_at IS NULL
                    AND attempts>=3 AND attempted_at BETWEEN ? AND ?
                """, Integer.class, since, now);
        return "\n\n📊 Напоминание об окончании пробного Premium"
                + (failed == 0 ? "" : "\nНе доставлено после трёх попыток — " + failed)
                + "\nПредварительно · отправки за выбранный период"
                + (recent.sent == 0 ? " · отправок не было" : recent.summary() + "\nУже оплатили — " + ratio(recent.week, recent.sent))
                + "\nИтог · отправки с " + (days == 0 ? "начала учёта" : from.toLocalDate()) + " по " + closed.toLocalDate() + " (UTC)"
                + (completed.sent == 0 ? " · нет завершённых окон" : completed.summary()
                + "\nЗа 24 ч — " + ratio(completed.day, completed.sent) + " · за 3 дня — " + ratio(completed.three, completed.sent)
                + "\nКонверсия за 7 дней — " + ratio(completed.week, completed.sent)
                + "\nИз них после нажатия — " + completed.viaClick + " · без нажатия — " + completed.withoutClick
                + (completed.tracked == completed.sent ? "" : " · без отслеживания — " + (completed.week - completed.viaClick - completed.withoutClick))
                + "\n🏦 Банк — " + completed.bank + " (" + completed.czk + " Kč) · ⭐ Stars — "
                + (completed.week - completed.bank) + " (" + completed.stars + " ⭐)");
    }

    private record Reminder(long chat, OffsetDateTime sent, boolean tracked, OffsetDateTime click) {}

    private static class Conversion {
        int sent, tracked, clicks, day, three, week, viaClick, withoutClick, bank;
        long czk, stars;

        void add(Reminder r, Payment first) {
            sent++;
            if (r.tracked()) tracked++;
            boolean clicked = r.tracked() && r.click() != null && !r.click().isBefore(r.sent())
                    && !r.click().isAfter(r.sent().plusDays(7));
            if (clicked) clicks++;
            if (first == null) return;
            week++;
            if (!first.submitted().isAfter(r.sent().plusHours(24))) day++;
            if (!first.submitted().isAfter(r.sent().plusDays(3))) three++;
            if (clicked && !r.click().isAfter(first.submitted())) viaClick++;
            else if (r.tracked()) withoutClick++;
            if (first.stars()) stars += first.amount();
            else { bank++; czk += first.amount(); }
        }

        String summary() {
            return "\n📨 Отправлено — " + sent
                    + "\n👆 Нажали «Продолжить Premium» — " + ratio(clicks, tracked);
        }
    }

    private static String ratio(int count, int total) {
        return total == 0 ? "нет данных" : String.format(Locale.ROOT, "%d/%d (%.1f%%)", count, total, 100.0 * count / total);
    }

    private String announcementResults(OffsetDateTime since, OffsetDateTime now,
                                       Map<Long, OffsetDateTime> trials, Set<Long> buyers) {
        record Recipient(long chat, String state, OffsetDateTime sent, Boolean offered, boolean clicked, boolean direct) {}
        var audience = db.query("""
                SELECT r.chat_id,r.state,r.sent_at,r.trial_offered,r.clicked_at IS NOT NULL,r.direct_trial
                FROM premium_announcement_recipients r CROSS JOIN premium_announcement a
                WHERE a.id=1 AND a.started_at>=?
                """, (r,i) -> new Recipient(r.getLong(1), r.getString(2), r.getObject(3, OffsetDateTime.class),
                r.getObject(4, Boolean.class), r.getBoolean(5), r.getBoolean(6)), since);
        String header = "\n\n📢 Рассылка Premium";
        if (audience.isEmpty()) return header + " · за период не запускалась";
        int sent = 0, failed = 0, tracked = 0, clicked = 0, offered = 0, started = 0;
        int direct = 0, standard = 0, paid = 0, day = 0, three = 0, week = 0, partial = 0;
        for (var user : audience) {
            if ("FAILED".equals(user.state())) failed++;
            if (!"SENT".equals(user.state()) || user.sent() == null) continue;
            sent++;
            if (user.offered() != null) {
                tracked++;
                if (user.clicked()) clicked++;
                if (user.offered()) offered++;
            }
            if (now.isBefore(user.sent().plusDays(7))) partial++;
            var start = trials.get(user.chat());
            if (start == null || start.isBefore(user.sent()) || start.isAfter(now)) continue;
            started++;
            if (user.direct()) direct++;
            else if (user.offered() != null) standard++;
            if (buyers.contains(user.chat())) paid++;
            var elapsed = Duration.between(user.sent(), start);
            if (elapsed.compareTo(Duration.ofHours(24)) <= 0) day++;
            if (elapsed.compareTo(Duration.ofDays(3)) <= 0) three++;
            if (elapsed.compareTo(Duration.ofDays(7)) <= 0) week++;
        }
        return header + " · с момента отправки каждому"
                + "\nВ списке / отправлено / ошибок — " + audience.size() + " / " + sent + " / " + failed
                + "\nНажали кнопку анонса — " + ratio(clicked, tracked)
                + "\nАктивировали пробу после отправки — " + ratio(started, sent)
                + "\nИз получивших предложение 7 дней — " + ratio(direct + standard, offered)
                + "\nЧерез анонс / меню или команду — " + (tracked == 0 ? "нет данных" : direct + " / " + standard)
                + (tracked < sent ? "\nСтарые отправки без учёта кликов — " + (sent - tracked)
                + ", активаций без источника — " + (started - direct - standard) : "")
                + "\nАктивации за 24 ч / 3 дня / 7 дней — " + day + " / " + three + " / " + week
                + (partial > 0 ? "\nЕщё не прошло 7 дней у " + partial + " получателей" : "")
                + "\nОплатили после активации — " + ratio(paid, started);
    }

    private String surveyResults(String question, String title, OffsetDateTime since) {
        int[] votes = new int[5];
        var answers = db.queryForList("SELECT answer FROM premium_surveys WHERE question=? AND sent_at>=?",
                Integer.class, question, since);
        for (var vote : answers) if (vote != null) votes[vote]++;
        var result = new StringBuilder("\n\n").append(title).append(" · ответили ")
                .append(Arrays.stream(votes).sum()).append("/").append(answers.size());
        var labels = TrialSurvey.options(question, "ru");
        for (int i=0; i<votes.length; i++) result.append("\n").append(labels[i]).append(" — ").append(votes[i]);
        return result.toString();
    }
}
