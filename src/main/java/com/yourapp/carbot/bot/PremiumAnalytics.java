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
            LoggerFactory.getLogger(getClass()).warn("Cannot record Premium event type={}", error.getClass().getSimpleName());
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
            LoggerFactory.getLogger(PremiumAnalytics.class).warn("Failed to record Premium renewal click type={}", e.getClass().getSimpleName());
        }
    }

    String report(int days) {
        return report(days, "ru");
    }

    String report(int days, String lang) {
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
        StringBuilder activity = new StringBuilder();
        for (int i=0; i<7; i++) {
            var cutoff = now.minusDays(i);
            long eligible = trials.values().stream().filter(t -> !t.isBefore(since) && !t.isAfter(cutoff)).count();
            if (i > 0) activity.append(i % 3 == 0 ? "\n" : " · ");
            activity.append(PremiumReportText.DAY.in(lang)).append(i + 1).append(" ").append(active[i]).append("/").append(eligible);
        }
        return "💎 Premium · " + (days == 0 ? PremiumReportText.ALL.in(lang) : days + PremiumReportText.DAYS.in(lang))
                + PremiumReportText.TRACKING.in(lang) + tracking.toLocalDate() + " UTC"
                + PremiumReportText.OPENS.in(lang) + users.get(Event.OPEN).size()
                + PremiumReportText.STARTED.in(lang) + started + PremiumReportText.COMPLETED.in(lang) + completed
                + PremiumReportText.CONVERTED.in(lang) + converted
                + (completed == 0 ? "" : String.format(Locale.ROOT, " (%.1f%%)", converted*100.0/completed))
                + PremiumReportText.METHOD.in(lang) + users.get(Event.BANK).size() + " / " + users.get(Event.STARS).size()
                + PremiumReportText.PAYMENTS.in(lang) + bank + " / " + stars
                + PremiumReportText.COHORT.in(lang)
                + PremiumReportText.UNIQUE.in(lang)
                + PremiumReportText.FILTERS.in(lang) + slots.size() + " / "
                + slots.values().stream().filter(s -> s.size()>=2).count() + " / "
                + slots.values().stream().filter(s -> s.size()==4).count()
                + PremiumReportText.FAVORITES.in(lang) + users.get(Event.FAVORITE).size()
                + PremiumReportText.HISTORY.in(lang) + users.get(Event.HISTORY).size()
                + PremiumReportText.DROPS.in(lang) + users.get(Event.DROP).size()
                + PremiumReportText.SELECTION.in(lang) + requests.size() + " / " + answered.size()
                + " / " + requests.values().stream().filter(n -> n>1).count()
                + PremiumReportText.ACTIVITY.in(lang) + activity
                + announcementResults(lang, since, now, trials, buyers)
                + expiryResults(lang, since, now, payments, days)
                + PremiumReportText.SURVEYS.in(lang)
                + surveyResults(lang, "benefit", PremiumReportText.LIKED.in(lang), since)
                + surveyResults(lang, "reason", PremiumReportText.REASON.in(lang), since);
    }

    private String expiryResults(String lang, OffsetDateTime since, OffsetDateTime now, List<Payment> payments, int days) {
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
        return PremiumReportText.EXPIRY.in(lang)
                + (failed == 0 ? "" : PremiumReportText.FAILED.in(lang) + failed)
                + PremiumReportText.RECENT.in(lang)
                + (recent.sent == 0 ? PremiumReportText.NONE_SENT.in(lang) : recent.summary(lang) + PremiumReportText.PAID.in(lang) + ratio(lang, recent.week, recent.sent))
                + PremiumReportText.FINAL.in(lang) + (days == 0 ? PremiumReportText.BEGINNING.in(lang) : from.toLocalDate()) + PremiumReportText.TO.in(lang) + closed.toLocalDate() + " (UTC)"
                + (completed.sent == 0 ? PremiumReportText.INCOMPLETE.in(lang) : completed.summary(lang)
                + PremiumReportText.HOURS.in(lang) + ratio(lang, completed.day, completed.sent) + PremiumReportText.THREE.in(lang) + ratio(lang, completed.three, completed.sent)
                + PremiumReportText.WEEK.in(lang) + ratio(lang, completed.week, completed.sent)
                + PremiumReportText.CLICKED.in(lang) + completed.viaClick + PremiumReportText.NO_CLICK.in(lang) + completed.withoutClick
                + (completed.tracked == completed.sent ? "" : PremiumReportText.UNTRACKED.in(lang) + (completed.week - completed.viaClick - completed.withoutClick))
                + PremiumReportText.BANK.in(lang) + completed.bank + " (" + completed.czk + " Kč) · ⭐ Stars — "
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

        String summary(String lang) {
            return PremiumReportText.SENT.in(lang) + sent
                    + PremiumReportText.RENEW.in(lang) + ratio(lang, clicks, tracked);
        }
    }

    private static String ratio(String lang, int count, int total) {
        return total == 0 ? PremiumReportText.NO_DATA.in(lang) : String.format(Locale.ROOT, "%d/%d (%.1f%%)", count, total, 100.0 * count / total);
    }

    private String announcementResults(String lang, OffsetDateTime since, OffsetDateTime now,
                                       Map<Long, OffsetDateTime> trials, Set<Long> buyers) {
        record Recipient(long chat, String state, OffsetDateTime sent, Boolean offered, boolean clicked, boolean direct) {}
        var audience = db.query("""
                SELECT r.chat_id,r.state,r.sent_at,r.trial_offered,r.clicked_at IS NOT NULL,r.direct_trial
                FROM premium_announcement_recipients r CROSS JOIN premium_announcement a
                WHERE a.id=1 AND a.started_at>=?
                """, (r,i) -> new Recipient(r.getLong(1), r.getString(2), r.getObject(3, OffsetDateTime.class),
                r.getObject(4, Boolean.class), r.getBoolean(5), r.getBoolean(6)), since);
        String header = PremiumReportText.ANNOUNCEMENT.in(lang);
        if (audience.isEmpty()) return header + PremiumReportText.NO_CAMPAIGN.in(lang);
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
        return header + PremiumReportText.SINCE_SEND.in(lang)
                + PremiumReportText.AUDIENCE.in(lang) + audience.size() + " / " + sent + " / " + failed
                + PremiumReportText.ANNOUNCEMENT_CLICK.in(lang) + ratio(lang, clicked, tracked)
                + PremiumReportText.AFTER_SEND.in(lang) + ratio(lang, started, sent)
                + PremiumReportText.OFFERED.in(lang) + ratio(lang, direct + standard, offered)
                + PremiumReportText.ORIGIN.in(lang) + (tracked == 0 ? PremiumReportText.NO_DATA.in(lang) : direct + " / " + standard)
                + (tracked < sent ? PremiumReportText.LEGACY.in(lang) + (sent - tracked)
                + PremiumReportText.UNKNOWN.in(lang) + (started - direct - standard) : "")
                + PremiumReportText.WINDOWS.in(lang) + day + " / " + three + " / " + week
                + (partial > 0 ? PremiumReportText.PENDING.in(lang) + partial + PremiumReportText.RECIPIENTS.in(lang) : "")
                + PremiumReportText.AFTER_TRIAL.in(lang) + ratio(lang, paid, started);
    }

    private String surveyResults(String lang, String question, String title, OffsetDateTime since) {
        int[] votes = new int[5];
        var answers = db.queryForList("SELECT answer FROM premium_surveys WHERE question=? AND sent_at>=?",
                Integer.class, question, since);
        for (var vote : answers) if (vote != null) votes[vote]++;
        var result = new StringBuilder("\n\n").append(title).append(PremiumReportText.ANSWERS.in(lang))
                .append(Arrays.stream(votes).sum()).append("/").append(answers.size());
        var labels = TrialSurvey.options(question, lang);
        for (int i=0; i<votes.length; i++) result.append("\n").append(labels[i]).append(" — ").append(votes[i]);
        return result.toString();
    }
}
