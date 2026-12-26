package com.yourapp.carbot.service;

import com.yourapp.carbot.entity.CarEntity;
import com.yourapp.carbot.entity.UserFilterEntity;
import com.yourapp.carbot.entity.TelegramSubscriberEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboard;
import java.util.List;
import com.yourapp.carbot.repository.CarRepository;
import com.yourapp.carbot.repository.TelegramSubscriberRepository;
import com.yourapp.carbot.repository.UserFilterRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest(properties = {
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.datasource.url=jdbc:h2:mem:carbot;DB_CLOSE_DELAY=-1;NON_KEYWORDS=YEAR",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({
        UserListingService.class,
        UserFilterService.class,
        TelegramSubscriberService.class,
        NotificationSettingsService.class
})
class DatabaseWorkflowIntegrationTest {

    @Autowired
    private UserListingService userListingService;

    @Autowired
    private UserFilterService userFilterService;

    @Autowired
    private NotificationSettingsService notificationSettingsService;

    @Autowired
    private CarRepository carRepository;

    @Autowired
    private UserFilterRepository userFilterRepository;

    @Autowired
    private TelegramSubscriberRepository subscriberRepository;

    @Autowired
    private JdbcTemplate db;

    @Test
    void premiumFiltersStayIndependentAndPreservePrimaryAfterExpiry() {
        db.execute("CREATE TABLE IF NOT EXISTS premium_access(chat_id BIGINT PRIMARY KEY, premium_until TIMESTAMP WITH TIME ZONE)");
        long chat = 888L;
        var first = userFilterService.getOrCreate(chat);
        first.setBrand("BMW");
        first.setLanguageCode("uk");
        userFilterService.save(first);
        assertThat(userFilterService.select(chat, 2)).isFalse();
        db.update("INSERT INTO premium_access VALUES(?,?)", chat, java.time.OffsetDateTime.now().plusDays(1));
        var workflow = new FilterWorkflowService(userFilterService);
        for (int slot = 2; slot <= 5; slot++) {
            assertThat(userFilterService.select(chat, slot)).isTrue();
            var extra = userFilterService.getOrCreate(chat);
            assertThat(extra.getBrand()).isNull();
            assertThat(extra.isFilterReady()).isFalse();
            workflow.toggleBrand(chat, slot == 2 ? "BMW" : "FORD");
            workflow.setMaxPrice(chat, slot * 100000);
            if (slot != 5) workflow.setYearFrom(chat, 2010);
        }
        assertThat(userFilterService.select(chat, 6)).isFalse();
        assertThat(userFilterService.accessible(chat)).hasSize(5);
        assertThat(userFilterService.select(chat, 2)).isTrue();
        assertThat(userFilterService.findByChatId(chat).orElseThrow().getMaxPrice()).isEqualTo(200000);
        assertThat(userFilterService.primary(chat).getMaxPrice()).isNull();
        var subscriber = new TelegramSubscriberEntity();
        subscriber.setChatId(chat);
        subscriber.setNotificationMode("DIGEST");
        subscriberRepository.save(subscriber);
        var delivery = new TelegramDeliveryService(null, null) {
            String digest;
            @Override
            public void sendTextOrThrow(Long id, String text, ReplyKeyboard keyboard) {
                digest = text;
            }
        };
        var notifications = new CarNotificationService(subscriberRepository, userFilterRepository, new CarFilterMatcher(),
                null, new CarCardFormatter(), delivery, null, null);
        var bmw = new CarEntity();
        bmw.setTitle("BMW 320d");
        bmw.setBrand("BMW");
        bmw.setYear(2018);
        bmw.setPriceValue(150000);
        var ford = new CarEntity();
        ford.setTitle("Ford Focus");
        ford.setBrand("FORD");
        ford.setYear(2019);
        ford.setPriceValue(350000);
        assertThat(notifications.notifySubscribers(List.of(bmw, ford, bmw))).isEqualTo(2);
        assertThat(delivery.digest).contains("Нові оголошення");
        ford.setPriceValue(450000);
        assertThat(notifications.notifySubscribers(List.of(ford))).isZero();
        userFilterService.clearFilter(chat);
        assertThat(userFilterService.getOrCreate(chat).getBrand()).isNull();
        assertThat(userFilterService.primary(chat).getBrand()).isEqualTo("BMW");
        db.update("UPDATE premium_access SET premium_until=? WHERE chat_id=?", java.time.OffsetDateTime.now().minusDays(1), chat);
        assertThat(userFilterService.accessible(chat)).hasSize(1);
        assertThat(userFilterService.getOrCreate(chat).getFilterSlot()).isEqualTo(1);
        ford.setPriceValue(350000);
        assertThat(notifications.notifySubscribers(List.of(ford))).isZero();
        assertThat(userFilterService.restorePrimaryIfExpired(chat)).isTrue();
        db.update("UPDATE premium_access SET premium_until=? WHERE chat_id=?", java.time.OffsetDateTime.now().plusDays(1), chat);
        assertThat(userFilterService.select(chat, 4)).isTrue();
        assertThat(userFilterService.getOrCreate(chat).getMaxPrice()).isEqualTo(400000);
    }

    @Test
    void savesUserListingAndRestrictsEditingToTheOwner() {
        long ownerChatId = 101L;
        UserListingService.Draft draft = userListingService.startDraft(ownerChatId);
        draft.brand = "SKODA";
        draft.title = "Octavia Combi";
        draft.priceValue = 350_000;
        draft.year = 2020;
        draft.mileage = 120_000;
        draft.location = "Praha";
        draft.fuelType = "PETROL";
        draft.transmission = "AUTOMATIC";
        draft.carType = "WAGON";
        draft.sellerContact = "+420 123 456 789";

        CarEntity saved = userListingService.submitDraft(ownerChatId, draft.title).orElseThrow();

        assertThat(saved.getId()).isNotNull();
        assertThat(carRepository.findById(saved.getId())).isPresent();
        assertThat(userListingService.startEditing(202L, saved.getId(), "price")).isFalse();
        assertThat(userListingService.startEditing(ownerChatId, saved.getId(), "price")).isTrue();

        UserListingService.UpdateResult result = userListingService.applyEdit(
                ownerChatId,
                userListingService.findEditSession(ownerChatId).orElseThrow(),
                "375000"
        );

        assertThat(result.status()).isEqualTo(UserListingService.UpdateResult.Status.UPDATED);
        assertThat(carRepository.findById(saved.getId()).orElseThrow().getPriceValue()).isEqualTo(375_000);
    }

    @Test
    void persistsAndClearsUserFilter() {
        UserFilterEntity filter = userFilterService.getOrCreate(303L);
        filter.setBrand("SKODA");
        filter.setMaxPrice(400_000);
        userFilterService.save(filter);

        UserFilterEntity persisted = userFilterRepository.findByChatId(303L).orElseThrow();
        assertThat(userFilterService.isConfigured(persisted)).isTrue();
        assertThat(persisted.getUpdatedAt()).isNotNull();

        userFilterService.clearFilter(303L);

        UserFilterEntity cleared = userFilterRepository.findByChatId(303L).orElseThrow();
        assertThat(userFilterService.isConfigured(cleared)).isFalse();
        assertThat(cleared.getBrand()).isNull();
        assertThat(cleared.getMaxPrice()).isNull();
    }

    @Test
    void storesNotificationPreferencesForSubscriber() {
        notificationSettingsService.setMode(404L, "digest");
        notificationSettingsService.setDailyLimit(404L, 15);
        notificationSettingsService.togglePause(404L);

        var subscriber = subscriberRepository.findByChatId(404L).orElseThrow();
        assertThat(subscriber.getNotificationMode()).isEqualTo("DIGEST");
        assertThat(subscriber.getDailyNotificationLimit()).isEqualTo(15);
        assertThat(subscriber.isNotificationsPaused()).isTrue();
        assertThat(subscriber.getCreatedAt()).isBeforeOrEqualTo(LocalDateTime.now());
    }
}
