package com.yourapp.carbot.service;

import com.yourapp.carbot.entity.CarEntity;
import com.yourapp.carbot.service.dto.CarDto;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

class CarParserServiceTest {

    @Test
    void storesAndDeliversEachSourceBeforeTheNextParser() {
        ParserRunStatsService stats = new ParserRunStatsService();
        List<String> deliveredSources = new ArrayList<>();

        CarDto firstListing = new CarDto();
        firstListing.setUrl("https://example.com/first");
        CarDto secondListing = new CarDto();
        secondListing.setUrl("https://example.com/second");
        CarEntity firstSaved = new CarEntity();
        firstSaved.setSource("BAZOS");
        CarEntity secondSaved = new CarEntity();
        secondSaved.setSource("SBAZAR");

        CarSourceParser first = new TestParser("BAZOS", () -> List.of(firstListing));
        CarSourceParser second = new TestParser("SBAZAR", () -> {
            assertThat(deliveredSources).containsExactly("BAZOS");
            assertThat(stats.getTotalSaved()).isEqualTo(1);
            return List.of(firstListing, secondListing);
        });
        CarStorageService storage = new CarStorageService(null, null) {
            @Override
            public List<CarEntity> saveNewCars(List<CarDto> cars) {
                if (deliveredSources.isEmpty()) {
                    assertThat(cars).containsExactly(firstListing);
                    return List.of(firstSaved);
                }
                assertThat(cars).containsExactly(secondListing);
                return List.of(secondSaved);
            }
        };

        CarParserService service = new CarParserService(List.of(first, second), storage, stats);
        List<CarEntity> saved = service.fetchAndStoreCarsBySource(
                batch -> batch.forEach(car -> deliveredSources.add(car.getSource())));

        assertThat(saved).containsExactly(firstSaved, secondSaved);
        assertThat(deliveredSources).containsExactly("BAZOS", "SBAZAR");
        assertThat(stats.getTotalParsedUnique()).isEqualTo(2);
        assertThat(stats.getTotalSaved()).isEqualTo(2);
        assertThat(stats.getParserStats().get("SBAZAR").duplicatesSkipped()).isEqualTo(1);
        assertThat(stats.isRunning()).isFalse();
    }

    private record TestParser(String source, Supplier<List<CarDto>> cars) implements CarSourceParser {
        @Override
        public String getSourceName() {
            return source;
        }

        @Override
        public List<CarDto> fetchCars() {
            return cars.get();
        }
    }
}
