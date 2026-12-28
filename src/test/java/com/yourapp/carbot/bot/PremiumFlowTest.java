package com.yourapp.carbot.bot;

import com.yourapp.carbot.entity.UserFilterEntity;
import com.yourapp.carbot.i18n.MessageService;
import com.yourapp.carbot.service.TelegramDeliveryService;
import com.yourapp.carbot.service.UserFilterService;
import com.yourapp.carbot.service.UserStateService;
import com.yourapp.carbot.service.UserListingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.util.ReflectionTestUtils;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.payments.SuccessfulPayment;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboard;
import org.telegram.telegrambots.meta.generics.TelegramClient;

import java.time.OffsetDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PremiumFlowTest {
    private final UserFilterEntity profile = new UserFilterEntity();
    private final UserStateService states = mock(UserStateService.class);
    private final UserListingService listings = new UserListingService(null);
    private final Map<Long, List<String>> buttons = new HashMap<>();
    private final Map<Long, String> messages = new HashMap<>();
    private final Map<Long, InlineKeyboardMarkup> keyboards = new HashMap<>();
    private CarTelegramBot bot;
    private JdbcTemplate db;
    private TrialSurvey survey;
    private boolean failDelivery;

    @BeforeEach
    void setup() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        db = new JdbcTemplate(ds);
        db.execute("CREATE TABLE telegram_subscribers(chat_id bigint primary key, notifications_paused boolean default false)");
        db.execute("INSERT INTO telegram_subscribers(chat_id) VALUES (42),(43)");
        db.execute("""
                CREATE TABLE user_filters(chat_id bigint, filter_slot int, language_code varchar(8),
                    filter_ready boolean default true, brand varchar, model_query varchar, car_type varchar, location varchar,
                    fuel_type varchar, transmission varchar, max_price int, max_mileage int, year_from int)
                """);
        db.execute("INSERT INTO user_filters(chat_id,filter_slot,language_code) VALUES (42,1,'ru'),(43,1,'uk')");
        db.execute("CREATE TABLE cars(id bigint primary key, price_value int)");
        db.execute("CREATE TABLE favorite_cars(chat_id bigint, car_id bigint, tracked_price int)");
        for (String file : List.of("V2__premium_car_selection", "V3__premium_access", "V7__premium_stars",
                "V8__premium_bank_requests", "V9__star_payment_review", "V10__premium_analytics", "V11__premium_announcement",
                "V12__premium_announcement_metrics", "V13__premium_expiry_metrics")) {
            new ResourceDatabasePopulator(new ClassPathResource("db/migration/" + file + ".sql")).execute(ds);
        }
        var delivery = new TelegramDeliveryService(null, null) {
            @Override public boolean sendText(Long chat, String text, ReplyKeyboard keyboard) {
                if (failDelivery) return false;
                messages.put(chat, text);
                if (keyboard instanceof InlineKeyboardMarkup markup) keyboards.put(chat, markup);
                buttons.put(chat, keyboard instanceof InlineKeyboardMarkup inline
                        ? inline.getKeyboard().stream().flatMap(Collection::stream).map(b -> b.getCallbackData()).toList()
                        : List.of());
                return true;
            }
        };
        var filters = mock(UserFilterService.class);

        profile.setLanguageCode("ru");
        var ukrainian = new UserFilterEntity();
        ukrainian.setLanguageCode("uk");
        when(filters.primary(anyLong())).thenAnswer(call -> Long.valueOf(43).equals(call.getArgument(0)) ? ukrainian : profile);
        var premium = new PremiumAccess(db, delivery);
        var bank = new BankPayments(db, premium, "test/0800", "test/5500",
                "https://example.org/privat", "https://example.org/paypal", "https://example.org/revolut");
        survey = new TrialSurvey(db, delivery, bank, true);
        var selection = new CarSelection(db, delivery, premium, filters);
        ReflectionTestUtils.setField(selection, "bankEnabled", true);
        bot = new CarTelegramBot("test", mock(TelegramClient.class), new BotInputParser(), null, null,
                delivery, states, filters, null, null, null, null, null, null, null, null, null, listings,
                new CarBotKeyboardFactory(new MessageService(), "", "", "", ""), selection, new StarPayments(db, premium), bank,
                new PremiumAnalytics(db), survey, new PremiumAnnouncement(db, delivery, Runnable::run),
                new MessageService(), "", "99");
        ReflectionTestUtils.setField(bot, "bankEnabled", true);
    }

    private void click(long chat, String data) {
        var update = mock(Update.class, RETURNS_DEEP_STUBS);
        when(update.getPreCheckoutQuery()).thenReturn(null);
        when(update.hasCallbackQuery()).thenReturn(true);
        var query = update.getCallbackQuery();
        when(query.getData()).thenReturn(data);
        when(query.getId()).thenReturn("test");
        when(query.getMessage().getChatId()).thenReturn(chat);
        when(query.getFrom().getId()).thenReturn(chat);
        bot.consume(update);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "ru,Начали пробу,Напоминание,Что понравилось",
            "uk,Почали пробний період,Нагадування,Що сподобалося",
            "cs,Zahájili zkušební období,Připomenutí,Co se líbilo",
            "en,Started trial,Premium trial expiry reminder,What users liked"
    })
    void localizedPremiumScreensAndReports(String language, String trial, String reminder, String surveyTitle) {
        profile.setLanguageCode(language);
        db.update("UPDATE user_filters SET language_code=? WHERE chat_id=42", language);
        for (String action : List.of("filter_premium", "premium:pay", "premium:trial", "premium:pick")) {
            messages.remove(42L);
            click(42, action);
            assertScreen(42L, language, action);
        }
        var sent = OffsetDateTime.now().minusDays(8);
        db.update("INSERT INTO premium_surveys(chat_id,question,attempted_at,sent_at,click_tracked) VALUES (42,'expiry',?,?,true)", sent, sent);
        for (String period : List.of("7", "30", "0")) {
            click(99, "premium_stats:" + period);
            assertScreen(99L, language, "report" + period);
            String report = messages.get(99L);
            assertTrue(report.contains(trial) && report.contains(reminder) && report.contains(surveyTitle), report);
            assertTrue(report.contains(TrialSurvey.options("reason", language)[0]));
            assertEquals(List.of("premium_stats:7", "premium_stats:30", "premium_stats:0"), buttons.get(99L));
        }
    }

    private void assertScreen(long chat, String language, String action) {
        var text = messages.get(chat);
        assertNotNull(text, action);
        assertTrue(text.length() <= 4096 && !text.contains("null"), text);
        var rows = keyboards.get(chat).getKeyboard();
        assertFalse(rows.isEmpty());
        for (var row : rows) {
            for (var button : row) {
                String label = button.getText();
                assertFalse(label.isBlank());
                assertTrue(label.codePointCount(0, label.length()) <= 36 / row.size(), label);
                if (button.getCallbackData() != null)
                    assertTrue(button.getCallbackData().getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 64);
                if (language.equals("en") || language.equals("cs"))
                    assertFalse(label.matches("(?s).*\\p{IsCyrillic}.*"), label);
            }
        }
        if (language.equals("en") || language.equals("cs"))
            assertFalse(text.matches("(?s).*\\p{IsCyrillic}.*"), text);
        if (Boolean.getBoolean("preview.premium")) {
            try {
                var layout = new StringBuilder(text);
                for (var row : rows) layout.append("\n[ ").append(row.stream().map(b -> b.getText())
                        .collect(java.util.stream.Collectors.joining(" | "))).append(" ]");
                java.nio.file.Files.writeString(java.nio.file.Path.of("target", language + "-" + action.replace(':','-') + ".txt"), layout);
            } catch (java.io.IOException e) { throw new AssertionError(e); }
        }
    }

    @Test void callbackLogsDoNotContainUserOrPayload() {
        var logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(CarTelegramBot.class);
        var logs = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        logs.start();
        logger.addAppender(logs);
        try {
            click(42, "filter_premium");
            click(42, "premium:pay");
            for (var event : logs.list) {
                String line = event.getFormattedMessage();
                assertFalse(line.contains("42") || line.contains("filter_premium") || line.contains("premium:pay"), line);
            }
        } finally {
            logger.detachAppender(logs);
            logs.stop();
        }
    }

    private OffsetDateTime until() {
        return db.queryForObject("SELECT MAX(premium_until) FROM premium_access WHERE chat_id=42", OffsetDateTime.class);
    }

    private void trial(long chat, int hoursAgo) {
        var start = OffsetDateTime.now().minusHours(hoursAgo);
        db.update("INSERT INTO premium_access(chat_id,trial_started_at,premium_until,is_trial) VALUES (?,?,?,TRUE)",
                chat, start, start.plusDays(7));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "ru,Пробный период Premium завершился,Продлить Premium,Главное меню",
            "uk,Ваш пробний період Premium завершився,Продовжити Premium,Головне меню",
            "cs,Zkušební doba Premium skončila,Obnovit Premium,Hlavní nabídka",
            "en,Your Premium trial has ended,Renew Premium,Main menu"
    })
    void expiryOfferOnceThenSurveyAfter24Hours(String lang, String title, String renew, String home) {
        profile.setLanguageCode(lang);
        db.update("UPDATE user_filters SET language_code=? WHERE chat_id=42", lang);
        trial(42, 168);
        var end = until();
        survey.runAt(end.minusSeconds(1));
        assertTrue(buttons.get(42L).contains("survey:benefit:0"));
        survey.runAt(end);
        String text = messages.get(42L);
        assertTrue(text.contains(title));
        assertTrue(text.contains("99 Kč") && text.contains("350 ⭐"));
        assertEquals(List.of("premium:renew_expiry", "nav:start"), buttons.get(42L));
        assertEquals(List.of("💎 " + renew, "🏠 " + home),
                keyboards.get(42L).getKeyboard().stream().map(row -> row.get(0).getText()).toList());
        click(42, buttons.get(42L).get(0));
        assertTrue(buttons.get(42L).contains("premium:stars"));
        messages.clear();
        survey.runAt(end.plusSeconds(30));
        survey.runAt(end.plusHours(24).minusSeconds(1));
        assertTrue(messages.isEmpty());
        survey.runAt(end.plusHours(24));
        assertTrue(messages.containsKey(42L));
        assertTrue(buttons.get(42L).contains("survey:reason:0"));
        messages.clear();
        survey.runAt(end.plusHours(25));
        assertTrue(messages.isEmpty());
    }

    @Test void renewalClicksAreUniqueAndPaymentsUseFirstConfirmedActionAfterDelivery() {
        var sent = OffsetDateTime.now().minusDays(9).withNano(0);
        for (long id=42; id<=46; id++) {
            db.update("INSERT INTO premium_surveys(chat_id,question,attempted_at,sent_at,click_tracked) VALUES (?,'expiry',?,?,?)",
                    id, sent, sent, id != 46);
        }
        var analytics = new PremiumAnalytics(db);
        click(42, "premium:pay");
        click(46, "premium:renew_expiry");
        assertTrue(analytics.report(0).contains("Нажали «Продолжить Premium» — 0/4"));
        db.update("UPDATE premium_surveys SET sent_at=? WHERE chat_id=42", OffsetDateTime.now().minusHours(1));
        click(42, "premium:renew_expiry");
        assertTrue(analytics.report(0).contains("Нажали «Продолжить Premium» — 1/4"));
        db.update("UPDATE premium_surveys SET sent_at=? WHERE chat_id=42", sent);
        assertTrue(analytics.report(0).contains("Нажали «Продолжить Premium» — 0/4")); // click on day nine
        db.update("UPDATE premium_surveys SET first_clicked_at=? WHERE chat_id=42", sent.plusHours(1));
        click(42, "premium:renew_expiry");
        click(43, "premium:renew_expiry");
        db.update("""
                INSERT INTO premium_bank_requests(chat_id,status,submitted_at,reviewed_at)
                VALUES (42,'APPROVED',?,CURRENT_TIMESTAMP),(42,'APPROVED',?,CURRENT_TIMESTAMP),
                       (44,'APPROVED',?,CURRENT_TIMESTAMP),(45,'APPROVED',?,CURRENT_TIMESTAMP),
                       (46,'APPROVED',?,CURRENT_TIMESTAMP),(45,'REJECTED',?,CURRENT_TIMESTAMP)
                """, sent.plusHours(24), sent.plusHours(48), sent.plusHours(169), sent.minusHours(1),
                sent.plusHours(168), sent.plusHours(2));
        db.update("""
                INSERT INTO premium_star_payments(charge_id,chat_id,stars,paid_at,granted_until,refunded_at)
                VALUES ('ok',43,350,?,CURRENT_TIMESTAMP,NULL),('back',44,350,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                """, sent.plusHours(72), sent.plusHours(1));
        String report = analytics.report(0);
        assertTrue(report.contains("За 24 ч — 1/5 (20.0%) · за 3 дня — 2/5 (40.0%)"), report);
        assertTrue(report.contains("Конверсия за 7 дней — 3/5 (60.0%)"));
        assertTrue(report.contains("после нажатия — 1 · без нажатия — 1 · без отслеживания — 1"));
        assertTrue(report.contains("Банк — 2 (198 Kč) · ⭐ Stars — 1 (350 ⭐)"));
        assertTrue(analytics.report(7).contains("отправок не было"));
        assertTrue(report.length() < 4096);
    }

    @Test void delayedExpiryAfterDowntimeAndClosedCohorts() {
        trial(42, 168);
        var end = until();
        survey.runAt(end.plusHours(5));
        assertTrue(buttons.get(42L).contains("premium:renew_expiry"));
        messages.clear();
        survey.runAt(end.plusHours(6));
        assertTrue(messages.isEmpty());
        var now = OffsetDateTime.now();
        db.update("UPDATE premium_surveys SET sent_at=? WHERE chat_id=42", now.minusHours(1));
        for (int days : List.of(2, 8, 15)) {
            db.update("INSERT INTO premium_surveys(chat_id,question,attempted_at,sent_at) VALUES (?,'expiry',?,?)",
                    days, now.minusDays(days), now.minusDays(days));
        }
        db.update("INSERT INTO premium_bank_requests(chat_id,status,reviewed_at) VALUES (8,'APPROVED',?)",
                now.minusDays(7).minusHours(1));
        var report = new PremiumAnalytics(db).report(7);
        assertTrue(report.contains("Отправлено — 2"));
        assertTrue(report.contains("Конверсия за 7 дней — 1/1 (100.0%)"), report);
    }

    @Test void expirySkipsPausedPaidAndPendingAndRetriesFailedDelivery() {
        trial(42, 168);
        trial(43, 168);
        var now = OffsetDateTime.now();
        db.update("UPDATE telegram_subscribers SET notifications_paused=TRUE WHERE chat_id=42");
        db.update("INSERT INTO premium_bank_requests(chat_id,status) VALUES(43,'PENDING')");
        survey.runAt(now);
        assertTrue(messages.isEmpty());
        db.update("UPDATE telegram_subscribers SET notifications_paused=FALSE");
        db.update("UPDATE premium_bank_requests SET status='APPROVED'");
        db.update("UPDATE premium_access SET is_trial=FALSE WHERE chat_id=43");
        db.update("INSERT INTO premium_star_payments(chat_id,charge_id,stars) VALUES(42,'pending',350)");
        survey.runAt(now.plusMinutes(1));
        assertTrue(messages.isEmpty());
        db.update("UPDATE premium_star_payments SET refunded_at=CURRENT_TIMESTAMP");
        failDelivery = true;
        survey.runAt(now.plusMinutes(2));
        failDelivery = false;
        survey.runAt(now.plusMinutes(3));
        assertTrue(messages.isEmpty());
        survey.runAt(now.plusMinutes(63));
        assertEquals(Set.of(42L), messages.keySet());
        assertTrue(messages.get(42L).contains("завершился"));
    }

    @Test void surveysArePrivateDeduplicatedAndVisibleInAdminStats() {
        trial(42, 150);
        trial(43, 195);
        survey.run();
        assertTrue(messages.get(42L).contains("последний день"));
        assertTrue(messages.get(43L).contains("не продовжувати"));
        String option = buttons.get(42L).get(2);
        assertEquals("survey:benefit:2", option);
        click(43, option);
        click(42, option);
        click(42, "survey:benefit:4");
        click(43, "survey:reason:0");
        messages.clear();
        survey.run();
        assertTrue(messages.isEmpty());
        click(42, "premium_stats:7");
        assertFalse(messages.containsKey(42L));
        var update = mock(Update.class, RETURNS_DEEP_STUBS);
        when(update.getPreCheckoutQuery()).thenReturn(null);
        when(update.hasMessage()).thenReturn(true);
        when(update.getMessage().getSuccessfulPayment()).thenReturn(null);
        when(update.getMessage().getRefundedPayment()).thenReturn(null);
        when(update.getMessage().getChatId()).thenReturn(99L);
        when(update.getMessage().hasText()).thenReturn(true);
        when(update.getMessage().getText()).thenReturn("/admin_premium_stats");
        bot.consume(update);
        String stats = messages.get(99L);
        assertTrue(stats.contains("Подбор авто — 1"));
        assertTrue(stats.contains("Ничего полезного — 0"));
        assertTrue(stats.contains("Слишком дорого — 1"));
        assertEquals(List.of("premium_stats:7","premium_stats:30","premium_stats:0"), buttons.get(99L));
        click(99, "premium_stats:30");
        assertTrue(messages.get(99L).contains("30 дней"));
    }

    @Test void pausedPaidAndPendingUsersAreSkippedAndFailedDeliveriesRetriedLater() {
        trial(42, 150);
        trial(43, 195);
        db.update("UPDATE telegram_subscribers SET notifications_paused=true WHERE chat_id=42");
        db.update("INSERT INTO premium_bank_requests(chat_id,status) VALUES (43,'PENDING')");
        survey.run();
        assertTrue(messages.isEmpty());
        db.update("UPDATE premium_bank_requests SET status='APPROVED'");
        db.update("UPDATE premium_access SET is_trial=false WHERE chat_id=43");
        db.update("UPDATE telegram_subscribers SET notifications_paused=false");
        failDelivery = true;
        survey.run();
        failDelivery = false;
        survey.run();
        assertTrue(messages.isEmpty());
        db.update("UPDATE premium_surveys SET attempted_at=?", OffsetDateTime.now().minusHours(2));
        survey.run();
        assertEquals(Set.of(42L), messages.keySet());
    }

    @Test void reportCountsUniqueUsersTrialDaysAndOnlyConfirmedPayments() {
        trial(42, 26);
        trial(43, 195);
        var analytics = new PremiumAnalytics(db);
        for (int i=0; i<2; i++) {
            click(42, "filter_premium");
            analytics.record(42, PremiumAnalytics.Event.HISTORY);
            analytics.record(42, PremiumAnalytics.Event.FILTER2);
        }
        analytics.record(43, PremiumAnalytics.Event.HISTORY);
        db.update("INSERT INTO premium_bank_requests(chat_id,status,reviewed_at) VALUES (43,'APPROVED',CURRENT_TIMESTAMP)");
        db.update("INSERT INTO premium_star_payments(charge_id,chat_id,stars,granted_until,refunded_at) VALUES ('refund',43,350,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        String stats = analytics.report(7);
        assertTrue(stats.contains("Открыли Premium — 1"));
        assertTrue(stats.contains("Открыли историю цен — 1"));
        assertTrue(stats.contains("фильтров — 1 / 0 / 0"));
        assertTrue(stats.contains("Д1 0/1 · Д2 1/1 · Д3 0/0"));
        assertTrue(stats.contains("уже оплатили — 1 (100.0%)"));
        assertTrue(stats.contains("платежи банк / Stars — 1 / 0"));
        assertTrue(analytics.report(0).contains("Начали пробу — 2"));
        assertTrue(analytics.report(30).contains("Начали пробу — 2"));
    }

    @Test void onlyAdminCanLaunchOnceAndOfferMatchesTrialEligibility() {
        trial(43, 210);
        db.execute("INSERT INTO telegram_subscribers(chat_id,notifications_paused) VALUES (44,true),(-45,false)");
        click(42, "premium_launch:send");
        assertTrue(messages.isEmpty());
        var update = mock(Update.class, RETURNS_DEEP_STUBS);
        when(update.getPreCheckoutQuery()).thenReturn(null);
        when(update.hasMessage()).thenReturn(true);
        when(update.getMessage().getSuccessfulPayment()).thenReturn(null);
        when(update.getMessage().getRefundedPayment()).thenReturn(null);
        when(update.getMessage().getChatId()).thenReturn(99L);
        when(update.getMessage().hasText()).thenReturn(true);
        when(update.getMessage().getText()).thenReturn("/admin_premium_broadcast");
        bot.consume(update);
        assertEquals(Set.of(99L), messages.keySet());
        assertTrue(messages.get(99L).contains("получателей сейчас: 2"));
        click(99, buttons.get(99L).get(0));
        assertEquals(Set.of(42L,43L,99L), messages.keySet());
        assertTrue(messages.get(42L).contains("бесплатно на 7 дней"));
        assertTrue(messages.get(43L).contains("з’явився"));
        assertFalse(messages.get(43L).contains("7 днів"));
        assertTrue(messages.get(99L).contains("Отправлено: 2"));
        String open = buttons.get(42L).get(0);
        assertEquals("premium_launch:open", open);
        click(42, open);
        click(42, open);
        assertTrue(buttons.get(42L).contains("premium_launch:trial"));
        assertNull(until());
        click(42, "premium_launch:trial");
        click(42, "premium:trial");
        click(99, "premium_stats:7");
        String report = messages.get(99L);
        assertTrue(report.contains("Нажали кнопку анонса — 1/2 (50.0%)"), report);
        assertTrue(report.contains("Активировали пробу после отправки — 1/2 (50.0%)"));
        assertTrue(report.contains("предложение 7 дней — 1/1 (100.0%)"));
        assertTrue(report.contains("Через анонс / меню или команду — 1 / 0"));
        assertTrue(report.length() < 4096);
        messages.clear();
        click(99, "premium_launch:send");
        assertEquals(Set.of(99L), messages.keySet());
    }

    @Test void menuTrialDoesNotBecomeDirectAfterAnnouncementClick() {
        click(99, "premium_launch:send");
        click(42, "premium_launch:open");
        click(42, "filter_premium");
        click(42, "premium:trial");
        click(42, "premium_launch:trial");
        click(43, "filter_premium");
        var report = new PremiumAnalytics(db).report(0);
        assertTrue(report.contains("Нажали кнопку анонса — 1/2 (50.0%)"));
        assertTrue(report.contains("Через анонс / меню или команду — 0 / 1"));
    }

    @Test void legacySendsHaveUnknownSourceAndCumulativeWindowsUseEachSendTime() {
        var now = OffsetDateTime.now();
        db.update("UPDATE premium_announcement SET started_at=?", now.minusDays(10));
        for (long id=1; id<=6; id++) {
            var sent = now.minusDays(10).plusHours(id);
            db.update("INSERT INTO premium_announcement_recipients(chat_id,state,sent_at) VALUES (?,?,?)",
                    id, id == 6 ? "FAILED" : "SENT", sent);
            int hours = new int[]{24,72,168,169,-1,1}[(int)id-1];
            db.update("INSERT INTO premium_access(chat_id,trial_started_at) VALUES (?,?)", id, sent.plusHours(hours));
        }
        db.update("INSERT INTO premium_bank_requests(chat_id,status,reviewed_at) VALUES (1,'APPROVED',CURRENT_TIMESTAMP),(1,'APPROVED',CURRENT_TIMESTAMP)");
        db.update("""
                INSERT INTO premium_star_payments(charge_id,chat_id,stars,granted_until,refunded_at)
                VALUES ('ok',2,350,CURRENT_TIMESTAMP,NULL),('back',3,350,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                """);
        var analytics = new PremiumAnalytics(db);
        assertTrue(analytics.report(7).contains("за период не запускалась"));
        var report = analytics.report(30);
        assertTrue(report.contains("Нажали кнопку анонса — нет данных"));
        assertTrue(report.contains("активаций без источника — 4"));
        assertTrue(report.contains("24 ч / 3 дня / 7 дней — 1 / 2 / 3"));
        assertTrue(report.contains("Оплатили после активации — 2/4 (50.0%)"));
    }

    @Test void ukrainianMenuAndExternalPaymentLinks() {
        click(43, "filter_premium");
        assertEquals(List.of("🎁 Спробувати 7 днів безкоштовно", "💳 Оплатити одразу весь період", "💬 Допомога з оплатою"),
                keyboards.get(43L).getKeyboard().stream().map(row -> row.get(0).getText()).toList());
        for (String code : List.of("privat", "paypal", "revolut")) {
            click(43, "premium:pay");
            click(43, "bank:method:" + code);
            assertEquals("https://example.org/" + code, keyboards.get(43L).getKeyboard().get(0).get(0).getUrl());
            assertTrue(buttons.get(43L).get(1).startsWith("bank:paid:"));
        }
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM premium_bank_requests", Integer.class));
        ReflectionTestUtils.setField(bot, "bankEnabled", false);
        click(43, "premium:pay");
        assertEquals(List.of("premium:stars", "filter_premium"), buttons.get(43L));
    }

    private String guideButton(String name) {
        return buttons.get(42L).stream().filter(data -> data.endsWith(":" + name)).findFirst().orElseThrow();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "ru,Мой Premium,Для чего,Пропустить,Хочу продать старый автомобиль и купить универсал",
            "uk,Мій Premium,Для чого,Пропустити,Хочу продати старе авто й купити універсал",
            "cs,Moje Premium,K čemu,Přeskočit,Chci prodat staré auto a koupit kombi",
            "en,My Premium,How will,Skip,I need a family car"
    })
    void guidedJourneyInEachLanguage(String language, String heading, String question, String skipLabel, String answer) {
        profile.setLanguageCode(language);
        sendMessage(42, "💎 Premium");
        assertTrue(messages.get(42L).contains("99 Kč"));
        click(42, "premium:trial");
        assertTrue(messages.get(42L).contains(heading));
        click(42, "premium:pick");
        click(42, "premium:guided");
        assertTrue(messages.get(42L).contains(question));
        assertTrue(keyboards.get(42L).getKeyboard().get(0).get(0).getText().contains(skipLabel));
        sendMessage(42, answer);
        for (int i=1;i<7;i++) click(42, guideButton("skip"));
        assertTrue(messages.get(42L).contains(answer));
        click(42, guideButton("send"));
        assertTrue(messages.get(99L).contains(answer));
        assertEquals(language,db.queryForObject("SELECT language_code FROM car_selection_requests",String.class));
    }

    @Test void guidedSelectionSkipsEditsAndSubmitsOnce() {
        click(42, "premium:trial");
        click(42, "premium:pick");
        assertTrue(buttons.get(42L).containsAll(List.of("premium:free","premium:guided")));
        click(42, "premium:guided");
        String skip = guideButton("skip");
        click(42, skip);
        click(42, skip);
        assertTrue(messages.get(42L).contains("2/7"));
        sendMessage(42, "200000");
        click(42, guideButton("back"));
        sendMessage(42, "300000");
        click(42, guideButton("review"));
        assertFalse(messages.get(42L).contains("200000"));
        assertFalse(messages.containsKey(99L));
        String submit = guideButton("send");
        click(42, submit);
        click(42, submit);
        assertTrue(messages.get(99L).contains("300000"));
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM car_selection_requests", Integer.class));
        click(42, "filter_premium");
        assertTrue(messages.get(42L).contains("в очереди"));
        assertFalse(buttons.get(42L).contains("premium:pick"));
        sendMessage(99, "/admin_reply 1 Test");
        click(42, "filter_premium");
        assertTrue(messages.get(42L).contains("ответ отправлен"));
        assertTrue(buttons.get(42L).contains("premium:pick"));
    }

    @Test void guideDoesNotSubmitEmptyCancelledOrExpiredRequests() {
        click(42, "premium:trial");
        click(42, "premium:guided");
        for (int i=0;i<7;i++) click(42, guideButton("skip"));
        assertFalse(buttons.get(42L).stream().anyMatch(x -> x.endsWith(":send")));
        click(42, guideButton("cancel"));
        assertTrue(buttons.get(42L).contains("premium:pick"));
        click(42, "premium:guided");
        sendMessage(42, "Kombi");
        click(42, guideButton("review"));
        db.update("UPDATE premium_access SET premium_until=? WHERE chat_id=42",OffsetDateTime.now().minusHours(1));
        click(42, guideButton("send"));
        assertFalse(buttons.get(42L).contains("premium:trial"));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM car_selection_requests", Integer.class));
    }

    @Test void dashboardCountsOnlyReadyConfiguredFiltersAndOwnFavorites() {
        db.update("INSERT INTO user_filters(chat_id,filter_slot,brand,filter_ready) VALUES (42,2,'BMW',TRUE),(42,3,'KIA',FALSE),(43,2,'FORD',TRUE)");
        db.update("INSERT INTO favorite_cars(chat_id,car_id) VALUES(42,1),(43,2)");
        click(42, "premium:trial");
        assertTrue(messages.get(42L).contains("Мой Premium"));
        assertTrue(messages.get(42L).contains("1/5"));
        assertTrue(messages.get(42L).contains("избранном · 1"));
        assertTrue(buttons.get(42L).contains("nav:favorites"));
        db.update("INSERT INTO premium_bank_requests(chat_id,status) VALUES(42,'PENDING')");
        click(42, "filter_premium");
        assertTrue(messages.get(42L).contains("на проверке"));
        assertFalse(buttons.get(42L).contains("premium:pay"));
        db.update("UPDATE premium_bank_requests SET status='REJECTED'");
        click(42, "filter_premium");
        assertTrue(messages.get(42L).contains("не подтверждён"));
        assertTrue(buttons.get(42L).contains("premium:pay"));
    }

    @Test void trialSelectionAcceptsFreeTextWithoutBudgetOrMake() {
        click(42, "premium:trial");
        click(42, "premium:pick");
        click(42, "premium:free");
        assertTrue(messages.get(42L).contains("именно для вас"));
        String wishes = "Езжу по городу.\nНужно место для коляски.";
        sendMessage(42, wishes);
        assertEquals(wishes, db.queryForObject("SELECT wishes FROM car_selection_requests WHERE chat_id=42", String.class));
        assertTrue(messages.get(99L).contains(wishes));
        assertTrue(messages.get(42L).contains("№"));
    }

    @Test void paymentSupportByButtonRequiresAdminAndConfirmation() {
        click(43, "nav:paysupport");
        assertEquals(List.of("nav:close"), buttons.get(43L));
        sendMessage(43, "Платіж за 1 січня");
        assertTrue(messages.get(99L).contains("Платіж"));
        String reply = buttons.get(99L).get(0);
        click(42, reply);
        assertFalse(buttons.containsKey(42L));
        click(99, reply);
        sendMessage(99, "Перевірено");
        assertFalse(messages.get(43L).contains("Перевірено"));
        click(99, buttons.get(99L).get(0));
        assertTrue(messages.get(43L).contains("Перевірено"));
    }

    @Test void grantFromButtonsIsConfirmedOnceAndCanBeCancelled() {
        click(99, "nav:grant");
        sendMessage(99, "42 30");
        String old = buttons.get(99L).get(0);
        click(99, "nav:close");
        click(99, old);
        assertNull(until());
        click(99, "nav:grant");
        sendMessage(99, "42 30");
        String confirm = buttons.get(99L).get(0);
        click(42, confirm);
        assertNull(until());
        click(99, confirm);
        var end = until();
        assertNotNull(end);
        click(99, confirm);
        assertEquals(end, until());
    }

    @Test void pickQueueAndReplyAreAccessibleByButton() {
        click(42, "premium:trial");
        click(42, "premium:pick");
        click(42, "premium:free");
        sendMessage(42, "Kombi");
        click(99, "nav:admin_picks");
        click(99, buttons.get(99L).get(0));
        assertTrue(messages.get(99L).contains("Kombi"));
        click(99, buttons.get(99L).get(0));
        sendMessage(99, "Test reply");
        click(99, buttons.get(99L).get(0));
        assertTrue(messages.get(42L).contains("Test reply"));
    }

    @Test void skipDescriptionCannotAlsoSkipPhotoAndCancelClearsDraft() {
        when(states.getStep(42L)).thenReturn(BotStep.SELL_CONTACT);
        sendMessage(42, "Contact");
        verify(states).setStep(42L, BotStep.SELL_DESCRIPTION);
        when(states.getStep(42L)).thenReturn(BotStep.SELL_DESCRIPTION);
        String skip = BotActions.listing("ru", "description", BotStep.SELL_DESCRIPTION).getKeyboard().get(0).get(0).getCallbackData();
        click(42, skip);
        verify(states).setStep(42L, BotStep.SELL_PHOTO);
        when(states.getStep(42L)).thenReturn(BotStep.SELL_PHOTO);
        click(42, skip);
        verify(states, never()).setStep(42L, BotStep.SELL_CONFIRM);
        click(42, "listing:cancel:SELL_PHOTO:photo");
        assertTrue(listings.findDraft(42L).isEmpty());
    }

    @Test void helpNavigationAndPrivateAdminMenu() {
        click(42, "nav:help");
        assertTrue(buttons.get(42L).containsAll(List.of("nav:filter", "nav:start", "nav:resetfilter")));
        click(42, "nav:admin_picks");
        assertFalse(buttons.get(42L).contains("nav:admin"));
        click(99, "nav:admin_picks");
        assertTrue(buttons.get(99L).contains("nav:admin"));
    }

    @Test void allLanguagesHaveHelpAndAdminActions() {
        var messages = new MessageService();
        var factory = new CarBotKeyboardFactory(messages, "", "", "", "");
        for (String lang : List.of("ru", "uk", "cs", "en")) {
            for (String key : List.of("help.text", "command.unknown", "filter.notConfigured", "favorites.added"))
                assertFalse(messages.get(lang, key).contains("/"));
            String approve = switch (lang) {
                case "ru" -> "Одобрить";
                case "uk" -> "Схвалити";
                case "cs" -> "Schválit";
                default -> "Approve";
            };
            assertEquals("✅ " + approve, factory.sellAdminReviewKeyboard(lang, 1L).getKeyboard().get(0).get(0).getText());
            assertEquals(10, BotActions.dashboard(lang).getKeyboard().size());
            assertEquals(8, factory.helpKeyboard(lang).getKeyboard().size());
            for (boolean admin : List.of(false, true)) {
                var rows = factory.servicesKeyboard(lang, admin).getKeyboard();
                assertEquals(admin, rows.stream().anyMatch(row -> "nav:admin".equals(row.get(0).getCallbackData())));
                assertEquals("nav:help", rows.get(rows.size() - 2).get(0).getCallbackData());
                assertEquals("nav:paysupport", rows.get(rows.size() - 1).get(0).getCallbackData());
            }
        }
    }

    @Test void ukrainianPickCancelReturnsToPremiumWithoutCreatingRequest() {
        click(43, "premium:trial");
        assertTrue(buttons.get(43L).contains("filter_slots"));
        assertFalse(messages.get(43L).contains("/filters"));
        click(43, "premium:pick");
        click(43, "premium:free");
        assertFalse(messages.get(43L).contains("/cancel"));
        var cancel = keyboards.get(43L).getKeyboard().get(0).get(0);
        assertEquals("❌ Скасувати", cancel.getText());
        click(43, cancel.getCallbackData());
        assertTrue(buttons.get(43L).contains("premium:pick"));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM car_selection_requests", Integer.class));
    }

    @Test void trialSelectionAcceptsPlainBudgetAfterClick() {
        click(42, "premium:trial");
        assertTrue(keyboards.get(42L).getKeyboard().stream().flatMap(row -> row.stream())
                .anyMatch(b -> "premium:pick".equals(b.getCallbackData()) && b.getText().startsWith("🚗")));
        click(42, "premium:pick");
        click(42, "premium:free");
        sendMessage(42, "/cancel");
        assertTrue(buttons.get(42L).contains("premium:pick"));
        click(42, "premium:pick");
        click(42, "premium:free");
        sendMessage(42, "300000");
        assertEquals("300000", db.queryForObject("SELECT wishes FROM car_selection_requests WHERE chat_id=42", String.class));
        assertTrue(messages.get(99L).contains("300000"));
        assertTrue(messages.get(42L).contains("№"));
    }

    private void sendMessage(long chat, String text) {
        var update = mock(Update.class, RETURNS_DEEP_STUBS);
        when(update.getPreCheckoutQuery()).thenReturn(null);
        when(update.hasMessage()).thenReturn(true);
        when(update.getMessage().getSuccessfulPayment()).thenReturn(null);
        when(update.getMessage().getRefundedPayment()).thenReturn(null);
        when(update.getMessage().getChatId()).thenReturn(chat);
        when(update.getMessage().hasText()).thenReturn(true);
        when(update.getMessage().getText()).thenReturn(text);
        bot.consume(update);
    }

    @Test void bankRequiresOwnerSubmissionAndAdminApproval() {
        click(42, "filter_premium");
        assertEquals(List.of("premium:trial", "premium:pay", "nav:paysupport"), buttons.get(42L));
        assertFalse(buttons.get(42L).contains("premium:pick"));
        click(42, "premium:pay");
        assertEquals(List.of("bank:method:rb", "bank:method:cs", "bank:method:privat", "bank:method:paypal",
                "bank:method:revolut", "premium:stars", "filter_premium"), buttons.get(42L));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM premium_bank_requests", Integer.class));
        click(42, "bank:method:cs");
        assertTrue(messages.get(42L).contains("test/0800"));
        click(42, "bank:method:rb");
        assertTrue(messages.get(42L).contains("test/5500"));
        assertFalse(messages.get(42L).contains("test/0800"));
        assertTrue(messages.get(42L).contains("99 Kč"));
        String paid = buttons.get(42L).get(0);
        click(43, paid);
        assertFalse(buttons.containsKey(99L));
        click(42, paid);
        String approve = buttons.get(99L).get(0);
        click(42, "premium:pay");
        assertEquals(List.of("nav:paysupport", "filter_premium"), buttons.get(42L));
        click(42, approve);
        assertNull(until());
        click(99, approve);
        var end = until();
        assertNotNull(end);
        click(99, approve);
        assertEquals(end, until());
        click(42, "filter_premium");
        assertTrue(buttons.get(42L).contains("premium:pick"));
        click(42, "premium:pick");
        click(42, "premium:free");
        assertTrue(messages.get(42L).contains("одним сообщением"));
    }

    @Test void starsReceiptDoesNotExtendTrialUntilAdminApproval() {
        click(42, "premium:trial");
        var trial = until();
        assertNotNull(trial);
        var receipt = new SuccessfulPayment();
        receipt.setCurrency("XTR");
        receipt.setInvoicePayload(StarPayments.invoice(42, "ru").getPayload());
        receipt.setTotalAmount(350);
        receipt.setTelegramPaymentChargeId("receipt");
        var update = mock(Update.class, RETURNS_DEEP_STUBS);
        when(update.getPreCheckoutQuery()).thenReturn(null);
        when(update.hasMessage()).thenReturn(true);
        when(update.getMessage().getChatId()).thenReturn(42L);
        when(update.getMessage().getSuccessfulPayment()).thenReturn(receipt);
        bot.consume(update);
        bot.consume(update);
        String approve = buttons.get(99L).get(0);
        click(42, approve);
        assertEquals(trial, until());
        click(42, "filter_premium");
        assertTrue(messages.get(42L).contains("350 ⭐ · оплата на проверке"));
        assertFalse(buttons.get(42L).contains("premium:pay"));
        click(99, approve);
        click(99, approve);
        assertEquals(trial.plusDays(30), until());
        click(42, "filter_premium");
        assertTrue(messages.get(42L).contains("оплата подтверждена"));
        assertTrue(messages.get(42L).contains("Premium активен"));
        db.update("UPDATE premium_star_payments SET refunded_at=CURRENT_TIMESTAMP");
        click(42, "filter_premium");
        assertTrue(messages.get(42L).contains("возврат"));
        db.update("UPDATE premium_access SET premium_until=TIMESTAMP '2020-01-01 00:00:00'");
        click(42, "premium:trial");
        assertFalse(buttons.get(42L).contains("premium:pick"));
        assertTrue(until().isBefore(OffsetDateTime.now()));
    }
}
