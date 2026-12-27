package com.yourapp.carbot.bot;

import com.yourapp.carbot.entity.UserFilterEntity;
import com.yourapp.carbot.i18n.MessageService;
import com.yourapp.carbot.service.TelegramDeliveryService;
import com.yourapp.carbot.service.UserFilterService;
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
    private final Map<Long, List<String>> buttons = new HashMap<>();
    private final Map<Long, String> messages = new HashMap<>();
    private CarTelegramBot bot;
    private JdbcTemplate db;

    @BeforeEach
    void setup() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        db = new JdbcTemplate(ds);
        db.execute("CREATE TABLE telegram_subscribers(chat_id bigint primary key)");
        db.execute("INSERT INTO telegram_subscribers VALUES (42),(43)");
        db.execute("CREATE TABLE cars(id bigint primary key, price_value int)");
        db.execute("CREATE TABLE favorite_cars(chat_id bigint, car_id bigint, tracked_price int)");
        for (String file : List.of("V2__premium_car_selection", "V3__premium_access", "V7__premium_stars",
                "V8__premium_bank_requests", "V9__star_payment_review")) {
            new ResourceDatabasePopulator(new ClassPathResource("db/migration/" + file + ".sql")).execute(ds);
        }
        var delivery = new TelegramDeliveryService(null, null) {
            @Override public boolean sendText(Long chat, String text, ReplyKeyboard keyboard) {
                messages.put(chat, text);
                buttons.put(chat, keyboard instanceof InlineKeyboardMarkup inline
                        ? inline.getKeyboard().stream().flatMap(Collection::stream).map(b -> b.getCallbackData()).toList()
                        : List.of());
                return true;
            }
        };
        var filters = mock(UserFilterService.class);
        var profile = new UserFilterEntity();
        profile.setLanguageCode("ru");
        when(filters.primary(anyLong())).thenReturn(profile);
        var premium = new PremiumAccess(db, delivery);
        var selection = new CarSelection(db, delivery, premium);
        ReflectionTestUtils.setField(selection, "bankEnabled", true);
        bot = new CarTelegramBot("test", mock(TelegramClient.class), new BotInputParser(), null, null,
                delivery, null, filters, null, null, null, null, null, null, null, null, null, null,
                null, selection, new StarPayments(db, premium), new BankPayments(db, premium, "test/0800", "test/5500"),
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

    private OffsetDateTime until() {
        return db.queryForObject("SELECT MAX(premium_until) FROM premium_access WHERE chat_id=42", OffsetDateTime.class);
    }

    @Test void bankRequiresOwnerSubmissionAndAdminApproval() {
        click(42, "filter_premium");
        assertTrue(buttons.get(42L).containsAll(List.of("bank:open", "premium:stars", "premium:trial")));
        assertFalse(buttons.get(42L).contains("premium:pick"));
        click(42, "bank:open");
        assertTrue(messages.get(42L).contains("99 Kč"));
        String paid = buttons.get(42L).get(0);
        click(43, paid);
        assertFalse(buttons.containsKey(99L));
        click(42, paid);
        String approve = buttons.get(99L).get(0);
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
        assertTrue(messages.get(42L).contains("/pick"));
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
        click(99, approve);
        click(99, approve);
        assertEquals(trial.plusDays(30), until());
        db.update("UPDATE premium_access SET premium_until=TIMESTAMP '2020-01-01 00:00:00'");
        click(42, "premium:trial");
        assertFalse(buttons.get(42L).contains("premium:pick"));
        assertTrue(until().isBefore(OffsetDateTime.now()));
    }
}
