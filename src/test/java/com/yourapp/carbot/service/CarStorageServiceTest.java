package com.yourapp.carbot.service;

import com.yourapp.carbot.service.dto.CarDto;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;

class CarStorageServiceTest {

    @Test
    void preservesSbazarCorrectionsDuringStorage() throws Exception {
        assertThat(normalizeCarType("SEDAN", "Opel Insignia B 2.0 CDTi,Sports Tourer,Business")).isEqualTo("WAGON");
        assertThat(normalizeTransmission("-", "VW T6 Caravelle TDI AUT.KLIMA", "DIESEL")).isNull();
        assertThat(normalizeTransmission("-", "Škoda Yeti Automatická klimatizace", "PETROL")).isNull();
        assertThat(normalizeTransmission("AUTOMATIC", "VW T6 TDI AUT.KLIMA", "DIESEL")).isEqualTo("AUTOMATIC");
        assertThat(normalizeTransmission("-", "BMW M6 Coupé", "PETROL")).isNull();
        assertThat(normalizeTransmission("AUTOMATIC", "Škoda Superb DSG 6ti stupňová", "DIESEL")).isEqualTo("AUTOMATIC");
    }

    @Test
    void doesNotReadBmwXSeriesInsideOtherModelsOrWheelSizes() throws Exception {
        assertThat(normalizeCarType("SUV", "ix20 1.4")).isEqualTo("MINIVAN");
        assertThat(normalizeCarType("SUV", "Hyundai ix-20, SUV")).isEqualTo("MINIVAN");
        assertThat(normalizeCarType("HATCHBACK", "Hyundai ix35")).isEqualTo("SUV");
        assertThat(normalizeCarType("SEDAN", "BMW 320d alu 8x18")).isEqualTo("SEDAN");
        assertThat(normalizeCarType(null, "BMW X2, 20d")).isEqualTo("SUV");
    }

    @Test
    void normalizesBmwF30AndLoganMcvBodyTypes() throws Exception {
        assertThat(normalizeCarType(null, "BMW f30 320d 140kw luxury line")).isEqualTo("SEDAN");
        assertThat(normalizeCarType("SEDAN", "Dacia Logan, 0,9 TCe MCV (možnost odpočtu DPH)")).isEqualTo("WAGON");
        assertThat(normalizeCarType(null, "Dacia Logan MCV 0.9 TCe")).isEqualTo("WAGON");
        assertThat(normalizeCarType(null, "Dacia Logan 0.9 TCe")).isEqualTo("SEDAN");
    }

    @Test
    void fillsAutomaticTransmissionForBmw535dXDrive() throws Exception {
        assertThat(normalizeTransmission("-", "BMW 535d xDrive (F10) | Luxury Line | TOP výbava", "DIESEL"))
                .isEqualTo("AUTOMATIC");
    }

    @Test
    void fillsElectricNiroAndHybridAurisFilters() throws Exception {
        String niro = "Kia e-niro 64kw baterie 2018";
        assertThat(normalizeFuelType("-", niro)).isEqualTo("ELECTRIC");
        assertThat(normalizeTransmission("-", niro, "-")).isEqualTo("AUTOMATIC");
        assertThat(normalizeFuelType("HYBRID", "Kia Niro 1.6 Hybrid")).isEqualTo("HYBRID");
        assertThat(normalizeTransmission("-", "Toyota Auris Touring Sports 1.8 Hybrid Executive", "HYBRID"))
                .isEqualTo("AUTOMATIC");
        assertThat(normalizeTransmission("-", "Toyota Auris Touring Sports 1.6", "PETROL")).isNull();
    }

    @Test
    void fillsKnownVehicleSpecificationsFromIncompleteReport() throws Exception {
        assertThat(normalizeTransmission("-", "Audi Q8, 55 TFSI", "PETROL")).isEqualTo("AUTOMATIC");
        String nissan = "Nissan e-NV200 40kW";
        assertThat(normalizeFuelType("-", nissan)).isEqualTo("ELECTRIC");
        assertThat(normalizeTransmission("-", nissan, "ELECTRIC")).isEqualTo("AUTOMATIC");
        assertThat(normalizeFuelType("DIESEL", "Nissan NV200 1.5 dCi")).isEqualTo("DIESEL");
    }

    private final CarStorageService service = new CarStorageService(null, null);

    @Test
    void fillsVerifiedStelvioAndGlsTransmissions() throws Exception {
        assertThat(normalizeTransmission("-", "stelvio 2.2jtd Q4 140kw 8/2020", "DIESEL")).isEqualTo("AUTOMATIC");
        assertThat(normalizeTransmission("-", "Mercedes-Benz GLS, 450d 4MATIC, PREMIUM+, CARBON", "DIESEL"))
                .isEqualTo("AUTOMATIC");
    }

    @Test
    void fillsVerifiedFordAndHyundaiSpecifications() throws Exception {
        assertThat(normalizeFuelType("-", "Ford S-MAX 2.0TDC-i 135PS TITANIUM STK")).isEqualTo("DIESEL");
        assertThat(normalizeTransmission("-", "Ford Mondeo 2.0i 140PS HYBRID DPH COMBI 1A", "HYBRID"))
                .isEqualTo("AUTOMATIC");
        Method method = CarStorageService.class.getDeclaredMethod("normalizeIncoming", CarDto.class);
        method.setAccessible(true);
        CarDto hyundai = car("Hyundai i30N Performance");
        hyundai.setYear(2019);
        method.invoke(service, hyundai);
        assertThat(hyundai.getFuelType()).isEqualTo("PETROL");
        assertThat(hyundai.getTransmission()).isEqualTo("MANUAL");
        CarDto newerHyundai = car("Hyundai i30 N Performance");
        newerHyundai.setYear(2022);
        method.invoke(service, newerHyundai);
        assertThat(newerHyundai.getTransmission()).isNull();
    }

    @Test
    void correctsPeugeotVelarAndProceedFromLogs() throws Exception {
        String title = "Peugeot e 2008 Aktive Pack 50KWh 100kw po 1.majiteli";
        assertThat(normalizeCarType(null, title)).isEqualTo("SUV");
        assertThat(normalizeFuelType("-", "Range Rover Velar D300R-Dynamic")).isEqualTo("DIESEL");
        assertThat(normalizeFuelType("-", "Kia Proceed 1,6 GT 150kw")).isEqualTo("PETROL");
        Method method = CarStorageService.class.getDeclaredMethod("normalizeIncoming", CarDto.class);
        method.setAccessible(true);
        CarDto peugeot = car(title);
        peugeot.setYear(2008);
        method.invoke(service, peugeot);
        assertThat(peugeot.getYear()).isNull();
    }

    @Test
    void acceptsHummerH3WithValidListingData() throws Exception {
        String title = "Hummer H3, 3.7, 180kW, TZ";
        CarDto hummer = car(title);
        hummer.setSource("SBAZAR");
        hummer.setUrl("https://www.sbazar.cz/inzerat/236611450-hummer-h3-37-180kw-tz");
        assertThat(normalizeBrand(null, title)).isEqualTo("HUMMER");
        assertThat(normalizeCarType(null, title)).isEqualTo("SUV");
        assertThat(isValidForSave(hummer, 129_000)).isTrue();
        assertThat(isValidForSave(hummer, 0)).isFalse();
    }

    @Test
    void correctsPeugeot207SwBodyFromLog() throws Exception {
        assertThat(normalizeCarType("HATCHBACK", "Peugeot 207SW; 1.4i,70KW-90PS")).isEqualTo("WAGON");
        assertThat(normalizeCarType("HATCHBACK", "Peugeot 207 SW 1.4i")).isEqualTo("WAGON");
        assertThat(normalizeCarType("HATCHBACK", "Peugeot 207 1.4i")).isEqualTo("HATCHBACK");
    }

    @Test
    void correctsAsxEdition100FuelAndIx20BodyFromLog() throws Exception {
        assertThat(normalizeFuelType("PETROL", "Mitsubishi ASX 2.2DI-I Edition 100+ 4WD")).isEqualTo("DIESEL");
        assertThat(normalizeFuelType("PETROL", "Mitsubishi ASX 1.6 MIVEC Edition 100+")).isEqualTo("PETROL");
        assertThat(normalizeCarType("HATCHBACK", "Hyundai ix20 R.V. 2014 1.4i + LPG 66KW Klimatizace")).isEqualTo("MINIVAN");
    }

    @Test
    void fillsFilterDataFromDecember21Listings() throws Exception {
        assertThat(normalizeTransmission("-", "Dacia Jogger 110 Tce, rok 24, najeto 27 tis", "PETROL"))
                .isEqualTo("MANUAL");
        assertThat(normalizeTransmission(null, "Dacia Jogger TCe 110", "PETROL")).isEqualTo("MANUAL");
        assertThat(normalizeTransmission("-", "Škoda Superb 1.4 PHEV 160kW 1.MAJ. ČR DPH NEBOURÁN", "PLUGIN_HYBRID"))
                .isEqualTo("AUTOMATIC");
        assertThat(normalizeTransmission(null, "Škoda Superb 1.4 TSI 110kW", "PETROL")).isNull();
        assertThat(normalizeCarType(null, "Vw Caravelle T7 DR 2,0TDi 110kw")).isEqualTo("MINIVAN");
    }

    @Test
    void correctsStelvioAndSierraFromDecember20Logs() throws Exception {
        assertThat(normalizeFuelType("DIESEL", "Alfa Romeo Stelvio 2.0 AT8 - Q4")).isEqualTo("PETROL");
        assertThat(normalizeFuelType("DIESEL", "Alfa Romeo Stelvio 2.2 AT8 - Q4")).isEqualTo("DIESEL");
        String sierra = "GMC SIERRA Z71 5.3 V8 | 360 PS | 4x4 | 6 MÍST | 138 000 KM";
        assertThat(normalizeBrand(null, sierra)).isEqualTo("GMC");
        assertThat(normalizeCarType("SUV", sierra)).isEqualTo("PICKUP");
    }

    @Test
    void fillsFilterDataFromDecember17Listings() throws Exception {
        assertThat(normalizeFuelType(null, "OPEL CROSSLAND 1.2 81kW KOUPENO ČR,1.MAJITEL,23 000 KM"))
                .isEqualTo("PETROL");
        assertThat(normalizeFuelType(null, "Opel Crossland 1.5 Diesel 81 kW")).isEqualTo("DIESEL");
        assertThat(normalizeTransmission("-", "BMW X5 35D, R.V. 2009 210KW", "DIESEL")).isEqualTo("AUTOMATIC");
        assertThat(normalizeCarType(null, "BMW i3 I3s 120Ah Lodge")).isEqualTo("HATCHBACK");
    }

    @Test
    void normalizesVolkswagenUpAndAstroFromDecemberLogs() throws Exception {
        assertThat(normalizeCarType(null, "Volkswagen Up 1,0i (44kW)")).isEqualTo("HATCHBACK");
        assertThat(normalizeCarType(null, "VW up!")).isEqualTo("HATCHBACK");
        String astro = "Chevrolet Astro 4.3 L v6 4x4";
        assertThat(normalizeFuelType(null, astro)).isEqualTo("PETROL");
        assertThat(normalizeFuelType(null, astro + " LPG")).isEqualTo("LPG");
        assertThat(normalizeFuelType("CNG", astro)).isEqualTo("CNG");
        assertThat(normalizeCarType("SUV", astro)).isNull();
        assertThat(normalizeCarType("MINIVAN", astro)).isEqualTo("MINIVAN");
        assertThat(normalizeCarType("MINIVAN", astro + " Cargo")).isNull();
    }

    @Test
    void correctsEx30TravellerAndAstroFromLogs() throws Exception {
        assertThat(normalizeFuelType("-", "Volvo EX30 P8 AWD PLUS AUT")).isEqualTo("ELECTRIC");
        assertThat(normalizeCarType("HATCHBACK", "Peugeot Traveller, 2.0HDi 110kW*5.MÍST*TAŽNÉ")).isEqualTo("MINIVAN");
        assertThat(normalizeFuelType("HYBRID", "GMC SAFARI, CHEVROLET ASTRO")).isNull();
        assertThat(normalizeFuelType("HYBRID", "Chevrolet Astro 4.3 V6 LPG")).isEqualTo("LPG");
        assertThat(normalizeCarType(null, "GMC SAFARI, CHEVROLET ASTRO")).isNull();
        assertThat(normalizeCarType(null, "Chevrolet Astro 7 míst")).isEqualTo("MINIVAN");
        assertThat(normalizeCarType(null, "Chevrolet Astro Cargo")).isNull();
    }

    @Test
    void correctsFuelTypesFromNovember30Log() throws Exception {
        assertThat(normalizeFuelType("HYBRID", "Chevy G30 5.7 V8")).isEqualTo("PETROL");
        assertThat(normalizeFuelType("-", "BMW Řada 2 216d Gran Tourer, Automat")).isEqualTo("DIESEL");

        Method method = CarStorageService.class.getDeclaredMethod("normalizeIncoming", CarDto.class);
        method.setAccessible(true);
        CarDto ceed = car("Kia Ceed");
        ceed.setYear(2015);
        ceed.setFuelType("HYBRID");
        method.invoke(service, ceed);
        assertThat(ceed.getFuelType()).isNull();
    }

    @Test
    void recognizesTruncated9gTronicFromLog() throws Exception {
        assertThat(normalizeTransmission("-", "MERCEDES BENZ C220d W205 AVANTGARDE,143KW,9G-TRONI", "DIESEL"))
                .isEqualTo("AUTOMATIC");
    }

    @Test
    void correctsPatrol30TdFuelFromLog() throws Exception {
        assertThat(normalizeFuelType("PETROL", "PRODAM NISSAN PATROL 3,0TD,116KW,KRATKY,5MIST,3,5T"))
                .isEqualTo("DIESEL");
        assertThat(normalizeFuelType("PETROL", "Nissan Patrol 4.8")).isEqualTo("PETROL");
    }

    @Test
    void correctsAstraSportsTourerAndBmw530dFromLogs() throws Exception {
        assertThat(normalizeCarType("HATCHBACK", "Opel Astra K 2019 SPORTS TOURER+")).isEqualTo("WAGON");
        assertThat(normalizeCarType("HATCHBACK", "Opel Astra K 2019")).isEqualTo("HATCHBACK");
        assertThat(normalizeFuelType("-", "BMW Řada 5 530d xDrive, M Sport, 4X4")).isEqualTo("DIESEL");
        assertThat(normalizeFuelType("PETROL", "BMW Řada 5 530i xDrive")).isEqualTo("PETROL");
    }

    @Test
    void correctsLexusHybridsFromLogs() throws Exception {
        String gs = "Lexus GS 300h";
        String ux = "Lexus UX 250h NAVI/LED/KAMERA/63tis.km/1.maj";
        for (String title : new String[]{gs, ux}) {
            assertThat(normalizeFuelType(null, title)).isEqualTo("HYBRID");
            assertThat(normalizeTransmission(null, title, "HYBRID")).isEqualTo("AUTOMATIC");
        }
        assertThat(normalizeCarType("HATCHBACK", gs)).isEqualTo("SEDAN");
        assertThat(normalizeCarType("SEDAN", ux)).isEqualTo("SUV");
    }

    @Test
    void correctsOutlanderDieselSuvFromLog() throws Exception {
        String title = "Prodám Mitsubishi Outlander 2.2DI-D 130kW - KLIMATIZACE";
        assertThat(normalizeFuelType("PETROL", title)).isEqualTo("DIESEL");
        assertThat(normalizeCarType("HATCHBACK", title)).isEqualTo("SUV");
    }

    @Test
    void correctsAlfa159SwAndPassengerDokkerFromLogs() throws Exception {
        String dokker = "Prodám Dacia Dokker 1.5DCI 55KW - KLIMATIZACE";
        assertThat(normalizeFuelType("PETROL", dokker)).isEqualTo("DIESEL");
        assertThat(normalizeCarType("HATCHBACK", dokker)).isEqualTo("MINIVAN");
        assertThat(normalizeCarType("VAN", "Dacia Dokker Van 1.5 dCi")).isNull();
        assertThat(normalizeCarType("SEDAN", "Alfa Romeo 159 1750 Tbi SW")).isEqualTo("WAGON");
        assertThat(normalizeCarType("SEDAN", "Alfa Romeo 159 1750 Tbi")).isEqualTo("SEDAN");
    }

    @Test
    void normalizesElectricSignalsFromTitles() throws Exception {
        assertThat(normalizeFuelType(null, "Tesla Model Y")).isEqualTo("ELECTRIC");
        assertThat(normalizeFuelType(null, "Polestar 2 EV 350kW AWD 78kWh Performance")).isEqualTo("ELECTRIC");
        assertThat(normalizeFuelType(null, "Nissan LEAF ELEKTRIC VISIA 1 MAJITEL")).isEqualTo("ELECTRIC");
        assertThat(normalizeFuelType(null, "Mini Ostatni Cooper SE elektricky")).isEqualTo("ELECTRIC");
        assertThat(normalizeFuelType(null, "Mazda CX-5 2.2 SkyActive 4WD, BOSE")).isEqualTo("DIESEL");
        assertThat(normalizeFuelType(null, "Mazda CX-3, 2.0 Sky-G 121k Attraction A/T")).isEqualTo("PETROL");
        assertThat(normalizeFuelType("DIESEL", "Chevrolet Matiz 0.8, rok 2009")).isEqualTo("PETROL");
        assertThat(normalizeFuelType(null, "Alfa Romeo 147 GTA 3,2Busso manual")).isEqualTo("PETROL");
        assertThat(normalizeFuelType(null, "Tesla Model 3 Performance")).isEqualTo("ELECTRIC");
        assertThat(normalizeFuelType(null, "Dacia Jogger Expression Eco-G 120")).isEqualTo("LPG");
        assertThat(normalizeFuelType(null, "Ford B-MAX 1.0 74kW ColourLine")).isEqualTo("PETROL");
        assertThat(normalizeFuelType(null, "Citroen C4 1.2 e-THP 81kW")).isEqualTo("PETROL");
        assertThat(normalizeFuelType(null, "Skoda Fabia 1.2 HTP Classic")).isEqualTo("PETROL");
        assertThat(normalizeFuelType(null, "Opel Zafira A 2,0 74 kW")).isEqualTo("DIESEL");
        assertThat(normalizeFuelType(null, "Peugeot 3008 1.2 96kW")).isEqualTo("PETROL");
        assertThat(normalizeFuelType(null, "Fiat 500X 1.6 81kw")).isEqualTo("PETROL");
        assertThat(normalizeFuelType(null, "Mercedes-Benz CL 500")).isEqualTo("PETROL");
        assertThat(normalizeFuelType(null, "Jaguar XK8 4.0 209 kW")).isEqualTo("PETROL");
        assertThat(normalizeFuelType(null, "Nissan Qashqai TEKNA e-POWER 2WD 140kW")).isEqualTo("HYBRID");
        assertThat(normalizeFuelType(null, "BMW Rada 2 225xe iPERFORMANCE F45 165kW")).isEqualTo("HYBRID");
        assertThat(normalizeFuelType(null, "TOP MOTOR 4x4 1.8 T 110 KW SKODA OCTAVIA Super")).isEqualTo("PETROL");
        assertThat(normalizeFuelType(null, "Chevrolet Cruze 1.6 91kW")).isEqualTo("PETROL");
        assertThat(normalizeFuelType(null, "Ford Focus Combi 1.6 85 kW")).isEqualTo("PETROL");
        assertThat(normalizeFuelType(null, "Ford Fiesta ST atmosfera 150PS")).isEqualTo("PETROL");
        assertThat(normalizeFuelType(null, "Ford Fiesta 1.0 Eco Boost 92kW TITANIUM")).isEqualTo("PETROL");
        assertThat(normalizeFuelType(null, "Suzuki SX4 S-Cross 1,4 BoosterJet Premium")).isEqualTo("PETROL");
        assertThat(normalizeFuelType(null, "Dongfeng U-Tour 1,5 T 130 kW ExclusiveFR")).isEqualTo("PETROL");
        assertThat(normalizeFuelType("HYBRID", "Chevrolet Corvette C8 Cabriolet Stingray 2021")).isEqualTo("PETROL");
        assertThat(normalizeFuelType("DIESEL", "Dacia Spring")).isEqualTo("ELECTRIC");
        assertThat(normalizeFuelType("HYBRID", "Renault Mégane E TECH Evolution 60 1 MAJITEL EV")).isEqualTo("ELECTRIC");
        assertThat(normalizeFuelType(null, "Honda e, servisní historie | TOP STAV Ojeté, 11/2020")).isEqualTo("ELECTRIC");
        assertThat(normalizeFuelType("PETROL", "Prodám Dacia Logan 1.5DCi 66KW - KLIMATIZACE")).isEqualTo("DIESEL");
        assertThat(normalizeFuelType("HYBRID", "Citroen C4 Grand Spacetourer 1,2 96KW 1. Maj. 7 míst DPH")).isEqualTo("PETROL");
        assertThat(normalizeFuelType("HYBRID", "Chevrolet Traverse 3.6 V6 AWD")).isEqualTo("PETROL");
        assertThat(normalizeFuelType("HYBRID", "KIA STONIC SE 1,2 DPI SPIN 2023")).isEqualTo("PETROL");
        assertThat(normalizeFuelType(null, "Nissan Qashqai 1,2DIG-T 85kW")).isEqualTo("PETROL");
        assertThat(normalizeFuelType(null, "Land Rover Defender 110 D250 X-DYNAMIC SE AWD AUT")).isEqualTo("DIESEL");
        assertThat(normalizeFuelType(null, "Mitsubishi Outlander I 2.0 148kW")).isEqualTo("PETROL");
        assertThat(normalizeFuelType("HYBRID", "Chevrolet Orlando 1.8i 104kW 7míst, Klima")).isEqualTo("PETROL");
        assertThat(normalizeFuelType(null, "Škoda Superb 1,8 T")).isEqualTo("PETROL");
        assertThat(normalizeFuelType(null, "Volvo XC40, T2 MOMENTUM AUTOMAT-DPH")).isEqualTo("PETROL");
        assertThat(normalizeFuelType("DIESEL", "MERCEDES-BENZ EQV 250 | 2025 | ZÁRUKA")).isEqualTo("ELECTRIC");
        assertThat(normalizeFuelType("DIESEL", "Honda Accord 7G CL9 sedan")).isEqualTo("PETROL");
        assertThat(normalizeFuelType("PETROL", "Dacia LODGY 1,5 BLUE DCi KLIMATIZACE")).isEqualTo("DIESEL");
        assertThat(normalizeFuelType("HYBRID", "Chevrolet Cruze 1.6 86KW R.v.2014 150 TIS KM ECO TEC")).isEqualTo("PETROL");
        assertThat(normalizeFuelType("HYBRID", "Alfa Romeo Mito")).isNull();
        assertThat(normalizeTransmission(null, "Peugeot Rifter ALLURE, 1.5 HDI, manuál", "DIESEL")).isEqualTo("MANUAL");
    }

    @Test
    void normalizesCommonModelBodyTypesBeforeKeepingParserValue() throws Exception {
        assertThat(normalizeCarType("WAGON", "Volkswagen Multivan 2,0 TDI 84kw Startline")).isEqualTo("MINIVAN");
        assertThat(normalizeCarType("MINIVAN", "VW TIGUAN 2.0TDI4x4,Automat,NAVI,TOP STAV")).isEqualTo("SUV");
        assertThat(normalizeCarType("WAGON", "Skoda Yeti 1,4 Tsi 90kw Monte Carlo")).isEqualTo("SUV");
        assertThat(normalizeCarType(null, "Skoda Roomster, 1.2TSi 63kW")).isEqualTo("MINIVAN");
        assertThat(normalizeCarType("HATCHBACK", "Citroen C4 Picasso, 1.6i LPG Tazne")).isEqualTo("MINIVAN");
        assertThat(normalizeCarType("SEDAN", "Audi A6 3.0 TDI 4X4,Avant,quattro")).isEqualTo("WAGON");
        assertThat(normalizeCarType(null, "Fiat Bravo 2011 1.4 66kW LPG")).isEqualTo("HATCHBACK");
        assertThat(normalizeCarType(null, "Chevrolet Matiz 0.8, rok 2009")).isEqualTo("HATCHBACK");
        assertThat(normalizeCarType(null, "Tesla Model 3 Performance")).isEqualTo("SEDAN");
        assertThat(normalizeCarType("HATCHBACK", "Volkswagen T5 2.0Tdi 9mist")).isEqualTo("MINIVAN");
        assertThat(normalizeCarType("HATCHBACK", "Volkswagen T6 2.0 TDI 84 kW")).isEqualTo("MINIVAN");
        assertThat(normalizeCarType(null, "Dacia Jogger Expression Eco-G 120")).isEqualTo("MINIVAN");
        assertThat(normalizeCarType("HATCHBACK", "SsangYong Tivoli XLV 1.6i LPG")).isEqualTo("SUV");
        assertThat(normalizeCarType("HATCHBACK", "Renault Fluence 1.5 dCi")).isEqualTo("SEDAN");
        assertThat(normalizeCarType("COUPE", "Audi S8 TFSi QUATTRO")).isEqualTo("SEDAN");
        assertThat(normalizeCarType("HATCHBACK", "Jaguar XF 2.0 25D")).isEqualTo("SEDAN");
        assertThat(normalizeCarType("CABRIO", "Renault Koleos 4X4 2.0DCi")).isEqualTo("SUV");
        assertThat(normalizeCarType("HATCHBACK", "Fiat 500X 1.6 81kw")).isEqualTo("SUV");
        assertThat(normalizeCarType("HATCHBACK", "Land Rover Freelander 2.0TD4")).isEqualTo("SUV");
        assertThat(normalizeCarType("HATCHBACK", "Dacia Bigster Journey hybrid 155")).isEqualTo("SUV");
        assertThat(normalizeCarType(null, "Mercedes-Benz CL 500")).isEqualTo("COUPE");
        assertThat(normalizeCarType("HATCHBACK", "Jaguar XK8 4.0 209 kW")).isEqualTo("COUPE");
        assertThat(normalizeCarType(null, "Dodge Caliber")).isEqualTo("HATCHBACK");
        assertThat(normalizeCarType("HATCHBACK", "Ford Tourneo Custom 2,0 EcoBlue 96kW 8mist")).isEqualTo("MINIVAN");
        assertThat(normalizeCarType(null, "Ford Tourneo Courier Active, Tourneo, 1.0 EcoBoost")).isEqualTo("MINIVAN");
        assertThat(normalizeCarType("HATCHBACK", "Ford Puma Titanium, 5dverova, 1.0 EcoBoost")).isEqualTo("SUV");
        assertThat(normalizeCarType("HATCHBACK", "Subaru Outback 2.5 lpg r.v. 2006")).isEqualTo("WAGON");
        assertThat(normalizeCarType("HATCHBACK", "Alpina XD3 3.0d")).isEqualTo("SUV");
        assertThat(normalizeCarType("HATCHBACK", "Renault Captur, techno mildhybrid 140 EDC MY25")).isEqualTo("SUV");
        assertThat(normalizeCarType("HATCHBACK", "Skoda Elroq, 55 125 kW Selection")).isEqualTo("SUV");
        assertThat(normalizeCarType("WAGON", "Volkswagen Caddy 2.0TDI 75kW TAZNE CZ DPH")).isEqualTo("MINIVAN");
        assertThat(normalizeCarType("PICKUP", "SUZUKI JIMNY 1.3VVTi - 2016 - 64.000 km")).isEqualTo("SUV");
        assertThat(normalizeCarType(null, "Toyota PROACE VERSO 2,0 D-4D L2 Family AT")).isEqualTo("MINIVAN");
        assertThat(normalizeCarType("VAN", "Renault Trafic")).isEqualTo("MINIVAN");
        assertThat(normalizeCarType("VAN", "Opel Vivaro 2,5 L2H1 WESTFALIA LIFE POSTEL")).isEqualTo("MINIVAN");
        assertThat(normalizeCarType("VAN", "Nissan Primastar 2.0 dCi")).isEqualTo("MINIVAN");
        assertThat(normalizeCarType("PICKUP", "RAM 1500 5.7 V8 401k LIMITED NIGHT RAMB")).isEqualTo("PICKUP");
        assertThat(normalizeCarType("HATCHBACK", "Dongfeng U-Tour 1,5 T 130 kW ExclusiveFR 7mist")).isEqualTo("MINIVAN");
        assertThat(normalizeCarType("HATCHBACK", "Dongfeng Mage 1,5 T 145 kW E2 DCT7")).isEqualTo("SUV");
        assertThat(normalizeCarType("MINIVAN", "Dongfeng T5 EVO 1,5 T 130kW DCT7 DragonEdition")).isEqualTo("SUV");
        assertThat(normalizeCarType("HATCHBACK", "BMW X2 sDrive 18d M-PAKET")).isEqualTo("SUV");
        assertThat(normalizeCarType("HATCHBACK", "Seat Arona 1,6 TDI 85kW FR")).isEqualTo("SUV");
        assertThat(normalizeCarType(null, "Alfa Romeo Stelvio 2.2 JTDm Competizione Q4")).isEqualTo("SUV");
        assertThat(normalizeCarType("HATCHBACK", "Suzuki SX4 S-Cross 1,4 BoosterJet Premium")).isEqualTo("SUV");
        assertThat(normalizeCarType(null, "Skoda Octavia Scout CZ DPH")).isEqualTo("WAGON");
        assertThat(normalizeCarType("HATCHBACK", "BMW Rada 2 225xe iPERFORMANCE F45 165kW")).isEqualTo("MINIVAN");
        assertThat(normalizeCarType("WAGON", "Citroen C8 2.2HDI/AT/CR/Exclusive/7.Mist")).isEqualTo("MINIVAN");
        assertThat(normalizeCarType("WAGON", "Citroen Berlingo 1,6HDi 2xSOUPACKY")).isEqualTo("MINIVAN");
        assertThat(normalizeCarType("WAGON", "Peugeot Partner 1,6HDi 2xSOUPACKY")).isEqualTo("MINIVAN");
        assertThat(normalizeCarType("WAGON", "Renault Twingo 1.2 Dynamique PANORAMA")).isEqualTo("HATCHBACK");
        assertThat(normalizeCarType("MINIVAN", "Chevrolet Corvette C8 Cabriolet Stingray 2021")).isEqualTo("CABRIO");
        assertThat(normalizeCarType("HATCHBACK", "Honda crv 2.2 nafta 2008 rok")).isEqualTo("SUV");
        assertThat(normalizeCarType(null, "Honda e, servisní historie | TOP STAV Ojeté, 11/2020")).isEqualTo("HATCHBACK");
        assertThat(normalizeCarType(null, "Dacia Spring")).isEqualTo("HATCHBACK");
        assertThat(normalizeCarType("HATCHBACK", "Citroen C4 Grand Spacetourer 1,2 96KW")).isEqualTo("MINIVAN");
        assertThat(normalizeCarType("MINIVAN", "Chevrolet Traverse 3.6 V6 AWD")).isEqualTo("SUV");
        assertThat(normalizeCarType("HATCHBACK", "Honda Civic Aerodeck 1.4i 66 kW")).isEqualTo("WAGON");
        assertThat(normalizeCarType("HATCHBACK", "Hyundai i30 cw 1,4i")).isEqualTo("WAGON");
        assertThat(normalizeCarType(null, "Mercedes W211 E320 cdi 6V 7G 2007")).isEqualTo("SEDAN");
        assertThat(normalizeCarType("HATCHBACK", "Nissan Navara 2008")).isEqualTo("PICKUP");
        assertThat(normalizeCarType("HATCHBACK", "Prodám Peugeot 206 cc")).isEqualTo("CABRIO");
        assertThat(normalizeCarType(null, "Prodám Peugeot 307 1.4 benzin 2006")).isEqualTo("HATCHBACK");
    }

    @Test
    void normalizesHondaHybridTransmission() throws Exception {
        assertThat(normalizeTransmission(null, "HONDA CRV 2020 hybrid benzin", "HYBRID")).isEqualTo("AUTOMATIC");
        assertThat(normalizeTransmission(null, "Tesla Model 3 Performance", "ELECTRIC")).isEqualTo("AUTOMATIC");
    }

    @Test
    void normalizesAdditionalBrandsFromFreshLogs() throws Exception {
        assertThat(normalizeBrand("ISUZU", "Isuzu D-Max V-Cross 2.2L")).isEqualTo("ISUZU");
        assertThat(normalizeBrand(null, "Cadillac ATS V")).isEqualTo("CADILLAC");
        assertThat(normalizeBrand(null, "Alpina, XD3 3.0d")).isEqualTo("ALPINA");
        assertThat(normalizeBrand(null, "Lancia Kappa 2.4JTD 10V Klima")).isEqualTo("LANCIA");
    }

    @Test
    void repairsMojibakeBeforeStorageNormalization() throws Exception {
        assertThat(cleanText("BMW X3 M50 xDrive, Nez\u0102\u02C7visl\u0102\u00A9, Ta\u0139\u013En\u0102\u00A9"))
                .isEqualTo("BMW X3 M50 xDrive, Nez\u00E1visl\u00E9, Ta\u017En\u00E9");
        assertThat(cleanText("Toyota ProAce Verso 2.0D, \u00C4\u015AR-1m, Family L2, DPH"))
                .isEqualTo("Toyota ProAce Verso 2.0D, \u010CR-1m, Family L2, DPH");
        assertThat(cleanText("\u0139\u00A0koda Scala 1.0TGI STYLE ACC 2XKOLA LED"))
                .isEqualTo("\u0160koda Scala 1.0TGI STYLE ACC 2XKOLA LED");
        assertThat(cleanText("Citro\u0102\u00ABn C3 1,4 HDi CZ 1 maj DPH"))
                .isEqualTo("Citro\u00EBn C3 1,4 HDi CZ 1 maj DPH");
        assertThat(cleanText("Mlad\u0102\u02C7 Boleslav")).isEqualTo("Mlad\u00E1 Boleslav");
    }

    @Test
    void keepsRealCitroenWithExtraWheelsAndRejectsAirConditioningService() throws Exception {
        CarDto citroen = car("Citroen C3 1,2 i 60kW klima,zaves,2x kola");
        citroen.setBrand("CITROEN");
        citroen.setFuelType("PETROL");
        citroen.setCarType("HATCHBACK");
        assertThat(isValidForSave(citroen, 129_000)).isTrue();

        CarDto berlingo = car("ZACHOVALÉ BERLINGO, 1. MAJITEL, NOVÁ STK, 2x PNEU");
        berlingo.setBrand("CITROEN");
        berlingo.setFuelType("DIESEL");
        berlingo.setCarType("MINIVAN");
        assertThat(isValidForSave(berlingo, 129_000)).isTrue();

        CarDto serviceListing = car("Prodej + montaz + servis klimatizaci dle vykonu");
        serviceListing.setCarType("SEDAN");
        assertThat(isValidForSave(serviceListing, 20_000)).isFalse();
    }

    @Test
    void rejectsTipCarsListingsWhenTitleBrandConflictsWithUrlBrand() throws Exception {
        CarDto mismatchedTipCars = car("Renault Fluence 1.6 16V, Tempomat");
        mismatchedTipCars.setSource("TIPCARS");
        mismatchedTipCars.setBrand("RENAULT");
        mismatchedTipCars.setUrl("https://www.tipcars.com/volkswagen-golf/kombi/benzin/volkswagen-golf-1-4-tsi-navi-park-senzory-7042596.html");

        assertThat(isValidForSave(mismatchedTipCars, 90_000)).isFalse();

        CarDto matchingTipCars = car("Volkswagen Golf 1.4 TSI, Navi, Park. senzory");
        matchingTipCars.setSource("TIPCARS");
        matchingTipCars.setBrand("VOLKSWAGEN");
        matchingTipCars.setUrl("https://www.tipcars.com/volkswagen-golf/kombi/benzin/volkswagen-golf-1-4-tsi-navi-park-senzory-7042596.html");

        assertThat(isValidForSave(matchingTipCars, 90_000)).isTrue();
    }

    @Test
    void keepsSaabWithExtraWheelsAndRamPickup() throws Exception {
        CarDto saab = car("Saab 9-3 2.0TiD 110KW man - 2x KOLA");
        saab.setBrand("SAAB");
        saab.setFuelType("DIESEL");
        saab.setCarType("WAGON");
        assertThat(isValidForSave(saab, 129_000)).isTrue();

        CarDto ram = car("RAM 1500 TRX 6.2 V8");
        ram.setBrand("RAM");
        ram.setFuelType("PETROL");
        ram.setCarType("PICKUP");
        assertThat(isValidForSave(ram, 1_500_000)).isTrue();
    }

    @Test
    void keepsPassengerVansAndRejectsPlainCommercialVans() throws Exception {
        CarDto passengerVivaro = car("Opel Vivaro 2.5 CDTI Tour Cosmo");
        passengerVivaro.setBrand("OPEL");
        passengerVivaro.setFuelType("DIESEL");
        passengerVivaro.setCarType("MINIVAN");
        assertThat(isValidForSave(passengerVivaro, 279_000)).isTrue();

        CarDto cargoVivaro = car("Opel Vivaro 2.0 CDTI L2H1");
        cargoVivaro.setBrand("OPEL");
        cargoVivaro.setFuelType("DIESEL");
        cargoVivaro.setCarType("MINIVAN");
        assertThat(isValidForSave(cargoVivaro, 279_000)).isFalse();

        assertThat(isValidForSave(car("Mitsubishi Fuso 3.0D 2006/sklápěcí korba/3.5t"), 279_000)).isFalse();
    }

    @Test
    void rejectsGenericCarTitles() throws Exception {
        assertThat(looksLikeBadTitle("Osobni automobil")).isTrue();
        assertThat(looksLikeBadTitle("Skoda")).isTrue();
        assertThat(looksLikeBadTitle("BMW")).isTrue();
        assertThat(looksLikeBadTitle("Toyota")).isTrue();
        assertThat(looksLikeBadTitle("Toyota Camry, 2.5 Hybrid Executive REZERVACE")).isTrue();
        assertThat(looksLikeBadTitle("Seat Tarraco, 2,0 TDI 4x4 DSG PŘIPRAVUJEME")).isTrue();
        assertThat(looksLikeBadTitle("BMW X5")).isFalse();
        assertThat(looksLikeBadTitle("Volkswagen Golf")).isFalse();
        assertThat(looksLikeBadTitle("Volkswagen T-Roc, 2.0 TDI 110 kW DSG SPORT")).isFalse();
    }

    @Test
    void keepsPassengerVansFromSeptemberStorageLog() throws Exception {
        for (String title : new String[]{
                "Renault Trafic 1.6,dCi,Bus,8Míst,CZ",
                "Ford Transit Custom 2.0TDCi Trend L2H1 9míst",
                "Ford Transit Custom 2.0TDCi L1H2 9míst"}) {
            assertThat(isValidForSave(car(title), 279_000)).as(title).isTrue();
        }
        for (String title : new String[]{
                "Ford Transit Custom Trend Van 320 L1",
                "Ford Transit 2.2TDCi Trend L2H2 6míst",
                "Renault Trafic, 1,6DCi 92KW L2H1 AC+WEBA NAVI",
                "Mercedes-Benz Sprinter 220D 120Kw CHLAĎÁK-2018",
                "Ford Transit CrewCab 9mist"}) {
            assertThat(isValidForSave(car(title), 279_000)).as(title).isFalse();
        }
    }

    private String normalizeFuelType(String fuelType, String title) throws Exception {
        Method method = CarStorageService.class.getDeclaredMethod("normalizeFuelType", String.class, String.class);
        method.setAccessible(true);
        return (String) method.invoke(service, fuelType, title);
    }

    private String normalizeCarType(String carType, String title) throws Exception {
        Method method = CarStorageService.class.getDeclaredMethod("normalizeCarType", String.class, String.class);
        method.setAccessible(true);
        return (String) method.invoke(service, carType, title);
    }

    private String normalizeTransmission(String transmission, String title, String fuelType) throws Exception {
        Method method = CarStorageService.class.getDeclaredMethod("normalizeTransmission", String.class, String.class, String.class);
        method.setAccessible(true);
        return (String) method.invoke(service, transmission, title, fuelType);
    }

    private String normalizeBrand(String brand, String title) throws Exception {
        Method method = CarStorageService.class.getDeclaredMethod("normalizeBrand", String.class, String.class);
        method.setAccessible(true);
        return (String) method.invoke(service, brand, title);
    }

    private String cleanText(String value) throws Exception {
        Method method = CarStorageService.class.getDeclaredMethod("cleanText", String.class);
        method.setAccessible(true);
        return (String) method.invoke(service, value);
    }

    private CarDto car(String title) {
        return new CarDto("TEST", title, "129000", 129_000, "Praha",
                "https://example.com/car", null);
    }

    private boolean isValidForSave(CarDto car, Integer priceValue) throws Exception {
        Method method = CarStorageService.class.getDeclaredMethod("isValidForSave", CarDto.class, Integer.class);
        method.setAccessible(true);
        return (boolean) method.invoke(service, car, priceValue);
    }

    private boolean looksLikeBadTitle(String title) throws Exception {
        Method method = CarStorageService.class.getDeclaredMethod("looksLikeBadTitle", String.class);
        method.setAccessible(true);
        return (boolean) method.invoke(service, title);
    }
}
