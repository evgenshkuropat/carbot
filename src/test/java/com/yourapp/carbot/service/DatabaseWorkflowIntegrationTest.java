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
        NotificationQueue.class,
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

    @Autowired
    private NotificationQueue queue;

    private void createQueue() {
        db.execute("DROP TABLE IF EXISTS car_notifications");
        db.execute("DROP INDEX IF EXISTS cars_search_cursor");
        new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
                new org.springframework.core.io.ClassPathResource("db/migration/V14__notification_queue.sql"))
                .execute(db.getDataSource());
    }

    @Test
    void linkStatsCoverLastOutcomeAndRediscoveredListingsReturnToSearch() {
        db.execute("CREATE TABLE IF NOT EXISTS listing_checks(car_id BIGINT PRIMARY KEY, attempted_at TIMESTAMP WITH TIME ZONE, outcome VARCHAR(16))");
        var car = new CarEntity("SAUTO", "Golf", "250000", 250000, "Praha",
                "https://example.test/returned", null, LocalDateTime.now(),
                "VOLKSWAGEN", 2020, 80000, "PETROL", "AUTOMATIC", "WAGON");
        car.setListingStatus("EXPIRED");
        carRepository.saveAndFlush(car);
        db.update("INSERT INTO listing_checks VALUES (?,CURRENT_TIMESTAMP,'MISSING')", car.getId());
        var summary = carRepository.linkSummary(java.time.OffsetDateTime.now().minusHours(24)).get(0);
        assertThat(summary.getSource()).isEqualTo("SAUTO");
        assertThat(summary.getTotal()).isOne();
        assertThat(summary.getExpired()).isOne();
        assertThat(summary.getVerified()).isZero();
        assertThat(car.confirmImportedListing()).isTrue();
        assertThat(car.getListingStatus()).isEqualTo("ACTIVE");
        car.setListingStatus("REJECTED");
        assertThat(car.confirmImportedListing()).isFalse();
        assertThat(car.getListingStatus()).isEqualTo("REJECTED");
    }

    @Test
    void searchCursorHandlesTiesAndExcludesUnknownNumericFields() {
        var time = LocalDateTime.now().withNano(0);
        for (int i = 0; i < 5; i++) {
            carRepository.save(new CarEntity("TEST", "Car" + i, "250000", i == 2 ? null : 250000,
                    "Praha", "https://example.test/tie" + i, null, time,
                    "SKODA", i == 3 ? null : 2020, i == 4 ? null : 80000, "PETROL", "AUTOMATIC", "WAGON"));
        }
        var page = org.springframework.data.domain.PageRequest.of(0, 1);
        var first = carRepository.searchBatch(250000, 80000, 2020, null, null, page).get(0);
        assertThat(first.getTitle()).isEqualTo("Car1");
        assertThat(carRepository.searchBatch(250000, 80000, 2020, time, first.getId(), page))
                .extracting(CarEntity::getTitle).containsExactly("Car0");
        assertThat(carRepository.searchBatch(null, null, null, null, null,
                org.springframework.data.domain.PageRequest.of(0, 10))).hasSize(5);
    }

    @Test
    void rateLimitDefersOnlyAffectedRecipientWithoutConsumingAttempts() {
        createQueue();
        var car = queue.insert(new CarEntity("TEST", "BMW", "250000", 250000, "Praha",
                "https://example.test/deferred", null, LocalDateTime.now(),
                "BMW", 2020, 80000, "PETROL", "AUTOMATIC", "WAGON"));
        var batch = List.of(car);
        queue.plan(batch, java.util.Map.of(101L, batch, 102L, batch));
        queue.defer(101L, List.of(car.getId()), java.time.Instant.now().plusSeconds(120));
        assertThat(queue.due()).containsOnlyKeys(102L);
        assertThat(db.queryForObject("SELECT attempts FROM car_notifications WHERE chat_id=101", Integer.class))
                .isZero();
    }

    @Test
    void digestRetriesOnlyUndeliveredCardsAfterRestart() {
        db.execute("CREATE TABLE IF NOT EXISTS premium_access(chat_id BIGINT PRIMARY KEY, premium_until TIMESTAMP WITH TIME ZONE)");
        createQueue();
        long chat = 991L;
        var filter = userFilterService.getOrCreate(chat);
        filter.setBrand("BMW");
        filter.setFilterReady(true);
        userFilterService.save(filter);
        var subscriber = new TelegramSubscriberEntity();
        subscriber.setChatId(chat);
        subscriber.setNotificationMode("DIGEST");
        subscriberRepository.save(subscriber);
        var delivered = new java.util.ArrayList<String>();
        var delivery = new TelegramDeliveryService(null, null) {
            int calls;
            @Override
            public void sendTextOrThrow(Long id, String text, ReplyKeyboard keyboard) {
                if (++calls == 2) throw new IllegalStateException("temporary failure");
                assertThat(text.length()).isLessThanOrEqualTo(3500);
                delivered.add(text);
            }
        };
        for (int i = 0; i < 12; i++) {
            queue.insert(new CarEntity("TEST", "BMW " + i, "250000", 250000,
                    "Praha", "https://example.test/" + i + "/" + "x".repeat(900), null, LocalDateTime.now(),
                    "BMW", 2020, 80000, "PETROL", "AUTOMATIC", "WAGON"));
        }
        var first = new CarNotificationService(queue, subscriberRepository, userFilterRepository, new CarFilterMatcher(),
                null, new CarCardFormatter(), delivery, null);
        assertThat(first.drainQueue()).isEqualTo(3);
        assertThat(subscriber.getNotificationsSentToday()).isEqualTo(3);
        db.update("UPDATE car_notifications SET due_at=CURRENT_TIMESTAMP");
        var restarted = new CarNotificationService(queue, subscriberRepository, userFilterRepository, new CarFilterMatcher(),
                null, new CarCardFormatter(), delivery, null);
        assertThat(restarted.drainQueue()).isEqualTo(9);
        assertThat(restarted.drainQueue()).isZero();
        assertThat(subscriber.getNotificationsSentToday()).isEqualTo(12);
        for (int i = 0; i < 12; i++) {
            assertThat(String.join("", delivered)).containsOnlyOnce("https://example.test/" + i + "/" + "x".repeat(900));
        }
    }

    @Test
    void publicCatalogExcludesUnpublishedCarsBeforePagination() {
        for (String status : List.of("ACTIVE", "PENDING", "REJECTED", "INACTIVE")) {
            var car = new CarEntity("USER", "Octavia " + status, "250000", 250000,
                    "Praha", "https://example.test/" + status, null, LocalDateTime.now(),
                    "SKODA", 2020, 80000, "PETROL", "AUTOMATIC", "WAGON");
            car.setListingStatus(status);
            carRepository.save(car);
        }
        var api = new com.yourapp.carbot.controller.CarController(null, carRepository, "");
        var page = api.getCars(null, null, null, null, 0, 1);
        assertThat(page.getTotalElements()).isEqualTo(1);
        assertThat(api.getCars("USER", "Praha", 250000, "Octavia", 1, 1).getContent()).isEmpty();
        for (var results : List.of(page.getContent(), api.getCarsFromDb(), api.getLatestCarsFromDb(),
                api.getCarsBySource("USER"), api.getCarsByLocation("Praha"), api.getCarsByMaxPrice(250000),
                api.getCarsByPriceAsc(), api.getCarsByPriceDesc(), api.searchCarsByTitle("Octavia"))) {
            assertThat(results).extracting("title").containsExactly("Octavia ACTIVE");
        }
        assertThat(carRepository.findTop50BySourceOrderByCreatedAtDesc("USER")).hasSize(4);
    }

    @Test
    void premiumFiltersStayIndependentAndPreservePrimaryAfterExpiry() {
        db.execute("CREATE TABLE IF NOT EXISTS premium_access(chat_id BIGINT PRIMARY KEY, premium_until TIMESTAMP WITH TIME ZONE)");
        createQueue();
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
        var notifications = new CarNotificationService(queue, subscriberRepository, userFilterRepository, new CarFilterMatcher(),
                null, new CarCardFormatter(), delivery, null);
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
        assertThat(notifications.recipients(List.of(bmw, ford, bmw)).get(chat)).hasSize(2);
        for (var car : List.of(bmw, ford)) {
            car.setSource("TEST");
            car.setUrl("https://example.test/" + car.getBrand());
            car.setCreatedAt(LocalDateTime.now());
            queue.insert(car);
        }
        assertThat(notifications.drainQueue()).isEqualTo(2);
        assertThat(notifications.drainQueue()).isZero();
        assertThat(delivery.digest).contains("Нові оголошення");
        ford.setPriceValue(450000);
        assertThat(notifications.recipients(List.of(ford))).isEmpty();
        userFilterService.clearFilter(chat);
        assertThat(userFilterService.getOrCreate(chat).getBrand()).isNull();
        assertThat(userFilterService.primary(chat).getBrand()).isEqualTo("BMW");
        db.update("UPDATE premium_access SET premium_until=? WHERE chat_id=?", java.time.OffsetDateTime.now().minusDays(1), chat);
        assertThat(userFilterService.accessible(chat)).hasSize(1);
        assertThat(userFilterService.getOrCreate(chat).getFilterSlot()).isEqualTo(1);
        ford.setPriceValue(350000);
        assertThat(notifications.recipients(List.of(ford))).isEmpty();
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
