package com.yourapp.carbot.service;

import com.yourapp.carbot.entity.CarEntity;
import com.yourapp.carbot.entity.UserFilterEntity;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CarFilterMatcherTest {

    private final CarFilterMatcher matcher = new CarFilterMatcher();

    @Test
    void filtersLegacyInsigniaByBodyAndIgnoresClimateControl() {
        var filter = new UserFilterEntity();
        var car = car("Opel Insignia B Sports Tourer AUT KLIMA", "SEDAN");
        filter.setCarType("SEDAN");
        assertThat(matcher.matches(car, filter)).isFalse();
        filter.setCarType("WAGON");
        assertThat(matcher.matches(car, filter)).isTrue();
        filter.setTransmission("AUTOMATIC");
        assertThat(matcher.matches(car, filter)).isFalse();
        car.setTransmission("AUTOMATIC");
        assertThat(matcher.matches(car, filter)).isTrue();
    }

    @Test
    void correctsLegacyIx20EvenWhenTheListingSaysSuv() {
        UserFilterEntity filter = new UserFilterEntity();
        filter.setBrand("HYUNDAI");
        for (String title : new String[]{"Hyundai ix20", "HYUNDAI IX-20, SUV", "ix20 1.4", "Hyundai iX 20", "Hyundai ix20,1.6"}) {
            for (String stored : new String[]{"SUV", "HATCHBACK", null}) {
                CarEntity car = car(title, stored);
                car.setBrand("HYUNDAI");
                filter.setCarType("SUV");
                assertThat(matcher.matches(car, filter)).as(title).isFalse();
                filter.setCarType("WAGON,MINIVAN");
                assertThat(matcher.matches(car, filter)).as(title).isTrue();
                assertThat(car.getCarType()).isEqualTo(stored);
            }
        }
    }

    @Test
    void distinguishesSuvModelsFromYearsAndSimilarModelNames() {
        UserFilterEntity filter = new UserFilterEntity();
        filter.setCarType("SUV");
        for (String title : new String[]{"Hyundai ix35", "Hyundai ix-35", "BMW X2", "Peugeot 2008, GT", "Peugeot e-2008"}) {
            assertThat(matcher.matches(car(title, "HATCHBACK"), filter)).as(title).isTrue();
        }
        for (String title : new String[]{"Hyundai i20 2008", "Ford Fiesta 2008", "Peugeot 207 2008", "Hyundai ix200"}) {
            assertThat(matcher.matches(car(title, "HATCHBACK"), filter)).as(title).isFalse();
        }
    }

    @Test
    void doesNotTreatAlfaQ4DrivetrainAsSuvModel() {
        UserFilterEntity filter = new UserFilterEntity();
        filter.setCarType("SUV");

        CarEntity car = new CarEntity();
        car.setTitle("Alfa Romeo 159 2006 3.2 JTS Q4 manual CZ puvod");
        car.setCarType("SEDAN");

        assertThat(matcher.check(car, filter).carTypeOk()).isFalse();
    }

    @Test
    void stillTreatsAudiQ4AsSuv() {
        UserFilterEntity filter = new UserFilterEntity();
        filter.setCarType("SUV");

        CarEntity car = new CarEntity();
        car.setTitle("Audi Q4 e-tron 40");
        car.setCarType("HATCHBACK");

        assertThat(matcher.check(car, filter).carTypeOk()).isTrue();
    }

    @Test
    void doesNotLetKnownMinivansPassStoredWagonFilter() {
        UserFilterEntity filter = new UserFilterEntity();
        filter.setCarType("WAGON");

        assertThat(matcher.check(car("Citroen C8 2.2HDI/AT/CR/Exclusive/7.Mist", "WAGON"), filter).carTypeOk())
                .isFalse();
        assertThat(matcher.check(car("Citroen Berlingo 1,6HDi 2xSOUPACKY", "WAGON"), filter).carTypeOk())
                .isFalse();
        assertThat(matcher.check(car("Peugeot Partner 1,6HDi 2xSOUPACKY", "WAGON"), filter).carTypeOk())
                .isFalse();
    }

    @Test
    void doesNotLetKnownHatchbacksPassStoredWagonFilter() {
        UserFilterEntity filter = new UserFilterEntity();
        filter.setCarType("WAGON");

        assertThat(matcher.check(car("Renault Twingo 1.2 Dynamique PANORAMA", "WAGON"), filter).carTypeOk())
                .isFalse();
    }

    @Test
    void rejectsStoredTipCarsRecordsWhenTitleBrandConflictsWithUrlBrand() {
        UserFilterEntity renaultFilter = new UserFilterEntity();
        renaultFilter.setBrand("RENAULT");

        CarEntity mismatched = car("Renault Thalia 1.2 16V, nova STK", "SEDAN");
        mismatched.setSource("TIPCARS");
        mismatched.setBrand("RENAULT");
        mismatched.setUrl("https://www.tipcars.com/mercedes-benz-cla/kombi/benzin/mercedes-benz-cla-amg-paket-250-e-54002804.html");

        assertThat(matcher.matches(mismatched, renaultFilter)).isFalse();

        UserFilterEntity mercedesFilter = new UserFilterEntity();
        mercedesFilter.setBrand("MERCEDES");

        CarEntity matching = car("Mercedes-Benz CLA AMG paket 250 e", "WAGON");
        matching.setSource("TIPCARS");
        matching.setBrand("MERCEDES");
        matching.setUrl("https://www.tipcars.com/mercedes-benz-cla/kombi/benzin/mercedes-benz-cla-amg-paket-250-e-54002804.html");

        assertThat(matcher.matches(matching, mercedesFilter)).isTrue();
    }

    @Test
    void matchesModelQueryByNormalizedKeywords() {
        UserFilterEntity filter = new UserFilterEntity();
        filter.setBrand("SEAT");
        filter.setModelQuery("Ibiza 1.4");

        CarEntity matching = car("Seat Ibiza 1,4 MPI 16V 114 tis Km", "HATCHBACK");
        matching.setBrand("SEAT");

        CarEntity otherSeat = car("Seat Leon 1,4 TSI", "HATCHBACK");
        otherSeat.setBrand("SEAT");

        assertThat(matcher.matches(matching, filter)).isTrue();
        assertThat(matcher.matches(otherSeat, filter)).isFalse();
    }

    @Test
    void matchesCompactModelQueryWithSeparators() {
        UserFilterEntity filter = new UserFilterEntity();
        filter.setModelQuery("CHR");

        CarEntity car = car("Toyota C-HR Hybrid 1.8", "SUV");
        car.setBrand("TOYOTA");

        assertThat(matcher.matches(car, filter)).isTrue();
    }

    private CarEntity car(String title, String carType) {
        CarEntity car = new CarEntity();
        car.setTitle(title);
        car.setCarType(carType);
        return car;
    }
}
