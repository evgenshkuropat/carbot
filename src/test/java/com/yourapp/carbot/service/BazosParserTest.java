package com.yourapp.carbot.service;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;

class BazosParserTest {

    @Test
    void prefersListingPriceOverRepairCosts() throws Exception {
        Method method = BazosParser.class.getDeclaredMethod("extractPrice", org.jsoup.nodes.Document.class, String.class);
        method.setAccessible(true);
        var doc = org.jsoup.Jsoup.parse("<meta name='description' content='Cena: 275 000 Kč, Popis: servis 45000 Kč'>");
        assertThat(method.invoke(new BazosParser(), doc, "servis 45000 Kč")).isEqualTo(275000);
        doc.select("meta").attr("content", "Cena: Dohodou, Popis: servis 45000 Kč");
        assertThat(method.invoke(new BazosParser(), doc, "servis 45000 Kč")).isNull();
    }

    @Test
    void readsDateAndIgnoresClimateControl() throws Exception {
        assertThat(extractYear("BMW", "v provozu od: 21.05.1996")).isEqualTo(1996);
        assertThat(extractTransmission("Aut. klima")).isNull();
        assertThat(extractTransmission("Automatická klima, manuální převodovka")).isEqualTo("MANUAL");
    }

    @Test
    void parsesMillionPricesFromSeptemberListings() throws Exception {
        Method method = BazosParser.class.getDeclaredMethod("extractPriceFromKcPattern", String.class);
        method.setAccessible(true);
        assertThat(method.invoke(new BazosParser(), "1 350 000 Kč")).isEqualTo(1_350_000);
        assertThat(method.invoke(new BazosParser(), "Cena vč. DPH 1.350.000,- CZK")).isEqualTo(1_350_000);
        assertThat(method.invoke(new BazosParser(), "Cena dohodou")).isNull();
    }

    @Test
    void parsesRegistrationDatesNearInspectionDates() throws Exception {
        assertThat(extractYear("Alfa Romeo Stelvio", "do provozu: 30.1.2023, najeto: 29228 km, STK do: 12/2027"))
                .isEqualTo(2023);
        assertThat(extractYear("Alfa Romeo Stelvio", "STK do: 12/2027")).isNull();
    }

    @Test
    void doesNotConfuseServiceDistanceWithOdometer() throws Exception {
        String service = "na olej najeto cca 2 tisice kilometru, na rozvody a filtry cca 20 tisic kilometru.";
        assertThat(extractMileage("Alfa Romeo Giulietta 2010", service)).isNull();
        assertThat(extractMileage("Alfa Romeo Giulietta", service + " Najeto 223 052 km.")).isEqualTo(223052);
    }

    @Test
    void stopsRequestsForTheRunAndDuringCooldownAfterAccessBlock() {
        var requests = new java.util.ArrayList<String>();
        BazosParser blocked = new BazosParser() {
            @Override
            protected org.jsoup.nodes.Document loadDocument(String url) throws java.io.IOException {
                requests.add(url);
                throw new java.io.IOException("Access blocked for url: " + url);
            }
        };

        assertThat(blocked.fetchCars()).isEmpty();
        assertThat(blocked.fetchCars()).isEmpty();
        assertThat(requests).hasSize(1);
    }

    @Test
    void recognizesBazosAccessBlockResponses() throws Exception {
        assertThat(isAccessBlocked(new RuntimeException("Access blocked for url: https://auto.bazos.cz/alfa/"))).isTrue();
        assertThat(isAccessBlocked(new RuntimeException("Connection timed out"))).isFalse();
    }

    @Test
    void doesNotTreatWordAutoAsAutomaticTransmission() throws Exception {
        assertThat(extractTransmission("Prodám auto v dobrém stavu")).isNull();
        assertThat(extractTransmission("Android Auto, servisní historie")).isNull();
        assertThat(extractTransmission("Automatická klimatizace, automatické svícení")).isNull();
        assertThat(extractTransmission("Převodovka automat")).isEqualTo("AUTOMATIC");
        assertThat(extractTransmission("Suzuki Vitara automatická prevodovka")).isEqualTo("AUTOMATIC");
        assertThat(extractTransmission("Peugeot Rifter ALLURE, 1.5 HDI, manuál")).isEqualTo("MANUAL");
        assertThat(extractFuelType("Alfa Romeo Giulietta 1.4 multiair")).isEqualTo("PETROL");
    }

    private final BazosParser parser = new BazosParser();

    @Test
    void prefersMaskedTitleOdometerOverOtherDistances() throws Exception {
        assertThat(extractMileage("Bmw e46 320d 110kw STK 3/28 434xxxkm", "Po opravě ujeto 10000 km"))
                .isEqualTo(434_000);
    }

    @Test
    void ignoresElectricPeugeotModelNumberAsYear() throws Exception {
        String title = "Peugeot e 2008 Aktive Pack 50KWh 100kw po 1.majiteli";
        assertThat(extractYear(title, title)).isNull();
        assertThat(extractYear(title, title + " rok výroby 2021")).isEqualTo(2021);
        assertThat(extractYear("Peugeot e-2008 r.v. 2022", "")).isEqualTo(2022);
    }

    @Test
    void recognizesMazdaAfterEmojiBeforeDescriptionBrand() throws Exception {
        assertThat(extractBrand("▶️MAZDA 6 2.0i,108KW,DIGIKLIMA,TEMPOMAT,ALU,SERVIS◀️",
                "Možná výměna za Alfa Romeo"))
                .isEqualTo("MAZDA");
    }

    @Test
    void recognizesOutlanderDieselSuvFromLog() throws Exception {
        String title = "Prodám Mitsubishi Outlander 2.2DI-D 130kW - KLIMATIZACE";
        assertThat(extractFuelType(title)).isEqualTo("DIESEL");
        assertThat(extractCarType(title, "", "")).isEqualTo("SUV");
    }

    @Test
    void recognizesAlfa159SwAndPassengerDokkerFromLogs() throws Exception {
        String dokker = "Prodám Dacia Dokker 1.5DCI 55KW - KLIMATIZACE";
        assertThat(extractFuelType(dokker)).isEqualTo("DIESEL");
        assertThat(extractCarType(dokker, "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("Alfa Romeo 159 1750 Tbi SW", "", "")).isEqualTo("WAGON");
    }

    @Test
    void resolvesBrandsFromBazosTitlesBeforeNoisyPageText() throws Exception {
        assertThat(extractBrand("2021 TARRACO XCELLENCE 4x4 FACELIFT-mozna vymena,splatky", "tiguan kodiaq skoda"))
                .isEqualTo("SEAT");
        assertThat(extractBrand("Seat Tarraco / Skoda Kodiaq 2.0 TDi DSG bez investic", ""))
                .isEqualTo("SEAT");
        assertThat(extractBrand("Skoda Kodiaq / Seat Tarraco 2.0 TDi DSG bez investic", ""))
                .isEqualTo("SKODA");
        assertThat(extractBrand("SEAT ALHAMBRA 2.0TDI 103KW 7MIST TAZNE Z.", "volkswagen sharan"))
                .isEqualTo("SEAT");
        assertThat(extractBrand("PRODAM MAZDU 6 GH VE VYBORNEM STAVU", ""))
                .isEqualTo("MAZDA");
        assertThat(extractBrand("ID.4 1.st MAX 80kwh 150KW MATRIX HEAD UP 107tkm m2021", "peugeot 2008"))
                .isEqualTo("VOLKSWAGEN");
        assertThat(extractBrand("Toyata Yaris 1.5 16V, Edice Y20, 41 tis km", ""))
                .isEqualTo("TOYOTA");
        assertThat(extractBrand("C-Hr 1.8 hybrid", ""))
                .isEqualTo("TOYOTA");
        assertThat(extractBrand("Hilux,4x4,tazne,1.maj.cr,DPH", ""))
                .isEqualTo("TOYOTA");
        assertThat(extractBrand("C3, 1,4i, 54 kw", "")).isEqualTo("CITROEN");
        assertThat(extractBrand("Abarth 500 Turbo Cabrio 107 kW 2018 CZ puvod", "")).isEqualTo("ABARTH");
        assertThat(extractBrand("Fiat 500 C 1.2 ie paket Abarth", "")).isEqualTo("FIAT");
        assertThat(extractBrand("Prodam Fiat Multipla 1.6/16V CNG/2007/6mist", "")).isEqualTo("FIAT");
        assertThat(extractBrand("Focus combi", "skoda octavia")).isEqualTo("FORD");
        assertThat(extractBrand("Lancia Kappa 2.4JTD 10V Klima, Alcantara, Bez koroze, Servis", ""))
                .isEqualTo("LANCIA");
        assertThat(extractBrand("S4 Quattro BSR 402PS 1.majitel koupeno v CR full servis -DPH", ""))
                .isEqualTo("AUDI");
        assertThat(extractBrand("Prugeot 208,1.2,VTi", ""))
                .isEqualTo("PEUGEOT");
        assertThat(extractBrand("Nissan Pulsar 1.2 85kW 2015 CZ", ""))
                .isEqualTo("NISSAN");
        assertThat(extractBrand("Infiniti FX 37 S Premium 4x4", "")).isEqualTo("INFINITI");
        assertThat(extractBrand("Murano 2006 Z50", "")).isEqualTo("NISSAN");
        assertThat(extractBrand("508 1.6HDI 82kw", "")).isEqualTo("PEUGEOT");
        assertThat(extractBrand("Prodam Hondu HRV, nejvyssi vybava Advance,2022", ""))
                .isEqualTo("HONDA");
        assertThat(extractBrand("Dacia Bigster journey hybrid 155", ""))
                .isEqualTo("DACIA");
        assertThat(extractBrand("Doblo 1,3 jtd,37tis.km,1.maj.CR,odpocet dph", "skoda octavia"))
                .isEqualTo("FIAT");
        assertThat(extractBrand("Orlando 7 mist 1.8 benzin 104kw", ""))
                .isEqualTo("CHEVROLET");
        assertThat(extractBrand("Camaro ZL1", ""))
                .isEqualTo("CHEVROLET");
        assertThat(extractBrand("Prodam Captivu 2007", ""))
                .isEqualTo("CHEVROLET");
        assertThat(extractBrand("Kia Seed 1.6 crdi 94kw", ""))
                .isEqualTo("KIA");
        assertThat(extractBrand("Samurai 1.9TD Long", "peugeot 2008"))
                .isEqualTo("SUZUKI");
        assertThat(extractBrand("Suzuki samuraj 1.3", ""))
                .isEqualTo("SUZUKI");
        assertThat(extractBrand("Grant Vitara", "skoda fabia"))
                .isEqualTo("SUZUKI");
        assertThat(extractBrand("Suzuki Wagon R 1.3i 56 kW, 2002, tazny", ""))
                .isEqualTo("SUZUKI");
        assertThat(extractBrand("Mercedes-AMG GT 43 4MATIC+ Brilliant Blue", ""))
                .isEqualTo("MERCEDES");
        assertThat(extractBrand("Mrcedes-Benz GLC 220D 4MATIC AMG / KUPE /", "bmw"))
                .isEqualTo("MERCEDES");
    }

    @Test
    void resolvesFuelFromSuzukiBazosTitles() throws Exception {
        assertThat(extractFuelType("Suzuki Vitara 1.6 DDiS AllGrip 4x4")).isEqualTo("DIESEL");
        assertThat(extractFuelType("Suzuki Grand Vitara 2.4 VVT")).isEqualTo("PETROL");
        assertThat(extractFuelType("Suzuki Vitara 1.4 BoosterJet AllGrip Mild-Hybrid r2020")).isEqualTo("HYBRID");
        assertThat(extractFuelType("Suzuki Vitara, 1.4 S 103Kw 4X4,TAZNE/NAVI//60tkm TOP STAV")).isEqualTo("PETROL");
        assertThat(extractFuelType("Suzuki Virara 1.6 Ddis")).isEqualTo("DIESEL");
        assertThat(extractFuelType("Suzuki Alto,1.0i,50kw")).isEqualTo("PETROL");
        assertThat(extractFuelType("Prodam Suzuki sx4,1.6")).isEqualTo("PETROL");
        assertThat(extractFuelType("Suzuki Ignis 1.2 PREMIUM 66kW 1.maj.CR")).isEqualTo("PETROL");
        assertThat(extractFuelType("Suzuki Swift 1.3 67kw 2006")).isEqualTo("PETROL");
    }

    @Test
    void resolvesFuelFromBmwAndAudiBazosTitles() throws Exception {
        assertThat(extractFuelType("Audi S3")).isEqualTo("PETROL");
        assertThat(extractFuelType("Audi A4 B5 1.9 TDI S4 LOOK")).isEqualTo("DIESEL");
        assertThat(extractFuelType("BMW. 118d")).isEqualTo("DIESEL");
        assertThat(extractFuelType("BMW 320xd 135kw automat xdrive")).isEqualTo("DIESEL");
        assertThat(extractFuelType("BMW 530xd E61 LCI M-paket")).isEqualTo("DIESEL");
        assertThat(extractFuelType("BMW X5 e70 xDrive40d M Sport, Individual, 3.5t")).isEqualTo("DIESEL");
        assertThat(extractFuelType("X5 M50D, 2018 1majitel")).isEqualTo("DIESEL");
        assertThat(extractFuelType("BMW X6 M50d")).isEqualTo("DIESEL");
        assertThat(extractFuelType("BMW 335i E92 M3 LOOK")).isEqualTo("PETROL");
        assertThat(extractFuelType("BMW M3 MANUAL KOMPRESOR")).isEqualTo("PETROL");
        assertThat(extractFuelType("BMW Z4 3.0 si MANUAL Coupe")).isEqualTo("PETROL");
        assertThat(extractFuelType("Audi A6 Allroad 235 kW")).isEqualTo("DIESEL");
        assertThat(extractFuelType("AUDI 100 C3 QUATTRO 2.2 100KW 2X UZAVERKA RENOVACE"))
                .isEqualTo("PETROL");
    }

    @Test
    void resolvesFuelFromMercedesAndMitsubishiBazosTitles() throws Exception {
        assertThat(extractFuelType("Mercedes-Benz E 350 BLUETEC 4MATIC 12/2016")).isEqualTo("DIESEL");
        assertThat(extractFuelType("Mercedes-Benz 126.500 SEC AMG Paket")).isEqualTo("PETROL");
        assertThat(extractFuelType("Prodam Mitsubishi Eclipse cross 1,5")).isEqualTo("PETROL");
        assertThat(extractFuelType("Alfa Romeo 156 2.0 JTS 16V Selespeed Distinctive Funny car")).isEqualTo("PETROL");
        assertThat(extractFuelType("Alfa Romeo Stelvio 2.0 Turbo 16V AT8-Q4 Veloce T")).isEqualTo("PETROL");
        assertThat(extractFuelType("Alfa Romeo GTV 2.0 TS 114 kW 1999")).isEqualTo("PETROL");
        assertThat(extractFuelType("Alfa Romeo Giulia VELOCE Q4 280PS, 2.0T, ZF8")).isEqualTo("PETROL");
        assertThat(extractFuelType("Alfa Romeo Giulia 2.0 Veloce 206kW 2023")).isEqualTo("PETROL");
        assertThat(extractFuelType("Alfa Romeo Giulietta 1.4 TB")).isEqualTo("PETROL");
        assertThat(extractFuelType("Audi A6 Avant 2.0 45 eTFSI 195kW S-tronic")).isEqualTo("PLUGIN_HYBRID");
        assertThat(extractFuelType("Audi S6 7.2020 257kw, vybava, krasny stav")).isEqualTo("DIESEL");
        assertThat(extractFuelType("Honda HR-V 1.5 benzin hybrid")).isEqualTo("HYBRID");
        assertThat(extractFuelType("Honda CR-V 2.0 e:HEV Advance AWD")).isEqualTo("HYBRID");
        assertThat(extractFuelType("Honda CR-V 2.0i-MMD Elegance AWD")).isEqualTo("HYBRID");
        assertThat(extractFuelType("Honda Jazz 1.4 61kw. r.2005")).isEqualTo("PETROL");
        assertThat(extractFuelType("Honda Civic 7g, EP2, Sport")).isEqualTo("PETROL");
        assertThat(extractFuelType("Honda Civic Type-R FN2 (2007)")).isEqualTo("PETROL");
        assertThat(extractFuelType("Honda Accord Coupe KUZE AUTOMAT PLYN")).isEqualTo("LPG");
        assertThat(extractFuelType("Prodam Honda City 1,4 73 kw")).isEqualTo("PETROL");
        assertThat(extractFuelType("Dacia LODGY 1,5 BLUE DCi KLIMATIZACE")).isEqualTo("DIESEL");
        assertThat(extractFuelType("Chevrolet Cruze 1.6 86KW R.v.2014 150 TIS KM ECO TEC")).isEqualTo("PETROL");
        assertThat(extractFuelType("FIAT 500 1.0 11/2022 DPH 61000km zanovni")).isEqualTo("PETROL");
        assertThat(extractFuelType("Fiat 500 / 0.9 TwinAir / SPORT / 77kW / NAVI")).isEqualTo("PETROL");
        assertThat(extractFuelType("Toyota Yaris Cross, 1.5HEV, Adventure, 4x4")).isEqualTo("HYBRID");
        assertThat(extractFuelType("Peugeot 308 SW 1.2 PT 96 kW 130 Allure CZ DPH")).isEqualTo("PETROL");
        assertThat(extractFuelType("Peugeot 208, 1.2 PureTech, Allure, TOP stav")).isEqualTo("PETROL");
        assertThat(extractFuelType("Peugeot 508 PSE GT / Odpocet DPH")).isEqualTo("PLUGIN_HYBRID");
        assertThat(extractFuelType("PEUGEOT 301 1.2 60kW rok 2016")).isEqualTo("PETROL");
        assertThat(extractFuelType("Prodám Peugeot 301,R.v.2013, 1,6 Nafta.")).isEqualTo("DIESEL");
        assertThat(extractFuelType("Citroen C5 combi,2,2 diesel,125 kW, Webasto")).isEqualTo("DIESEL");
        assertThat(extractFuelType("Fiat Freemont 2.0 MJT AT 4x4 125kW")).isEqualTo("DIESEL");
        assertThat(extractFuelType("Fiat Doblo Maxi 2020 1.6 MJT2 dlouha verze")).isEqualTo("DIESEL");
        assertThat(extractFuelType("Mercedes GLC 350 D 4MATIC, 3.0 V6 nez. topeni")).isEqualTo("DIESEL");
        assertThat(extractFuelType("Mercedes E43 AMG")).isEqualTo("PETROL");
        assertThat(extractFuelType("Mitsubishi Outlander 2.4i+HYBRID 4x4 SERVISKA TAZNE")).isEqualTo("HYBRID");
        assertThat(extractFuelType("MITSUBISHI ECLIPSE CROSS 2.4 PHEV 138kW 4x4-12/2022-49.949KM")).isEqualTo("PLUGIN_HYBRID");
        assertThat(extractFuelType("Ford Kuga 2,5PHEV 165KW TitaniumX, Model 023, LED,B&O,vč.DPH")).isEqualTo("PLUGIN_HYBRID");
        assertThat(extractFuelType("Mitsubishi lancer evo")).isEqualTo("PETROL");
        assertThat(extractFuelType("Infinity g35 Drift")).isEqualTo("PETROL");
        assertThat(extractFuelType("Nissan Primera 1.8 16V 2006")).isEqualTo("PETROL");
        assertThat(extractFuelType("Nissan Micra 1.0 IG-T LED KLIMA")).isEqualTo("PETROL");
        assertThat(extractFuelType("Nissan Micra 1.2 59kw r.v.2011")).isEqualTo("PETROL");
        assertThat(extractFuelType("Nissan 200SX 2,0 16V S14 Racing Edition SR20DET")).isEqualTo("PETROL");
        assertThat(extractFuelType("Seat Leon Cupra 300 ST ACC DCC")).isEqualTo("PETROL");
        assertThat(extractFuelType("Opel Crossland 1.2T 81kW LED LIMITED CARPLAY")).isEqualTo("PETROL");
        assertThat(extractFuelType("Opel Grandland 1.2 Turbo, GS line, CR")).isEqualTo("PETROL");
        assertThat(extractFuelType("Toyota GR86 executive manualni prev. odpocet DPH")).isEqualTo("PETROL");
        assertThat(extractFuelType("Toyota GR Yaris s upravami za skoro 700.000,-")).isEqualTo("PETROL");
        assertThat(extractFuelType("Toyota Yaris 1.8 ST r.v. 2008")).isEqualTo("PETROL");
        assertThat(extractFuelType("BMW e46 330ci, M Packet, 170KW, 231 hp")).isEqualTo("PETROL");
        assertThat(extractFuelType("Mini Cooper")).isEqualTo("PETROL");
        assertThat(extractFuelType("Prodam Toyota Mirai Executive")).isEqualTo("ELECTRIC");
        assertThat(extractFuelType("Renault Twingo Z.E. 60KW rok 12/2023 Urban Night")).isEqualTo("ELECTRIC");
        assertThat(extractFuelType("Opel Corsa, ELECTRO 100kW")).isEqualTo("ELECTRIC");
        assertThat(extractFuelType("Dacia Spring")).isEqualTo("ELECTRIC");
        assertThat(extractFuelType("Renault Mégane E TECH Evolution 60 1 MAJITEL EV")).isEqualTo("ELECTRIC");
        assertThat(extractFuelType("Honda e, servisní historie | TOP STAV Ojeté, 11/2020")).isEqualTo("ELECTRIC");
        assertThat(extractFuelType("Prodám Dacia Logan 1.5DCi 66KW - KLIMATIZACE")).isEqualTo("DIESEL");
        assertThat(extractFuelType("Citroen C4 Grand Spacetourer 1,2 96KW 1. Maj. 7 míst DPH")).isEqualTo("PETROL");
        assertThat(extractFuelType("Chevrolet Traverse 3.6 V6 AWD")).isEqualTo("PETROL");
        assertThat(extractFuelType("KIA STONIC SE 1,2 DPI SPIN 2023")).isEqualTo("PETROL");
        assertThat(extractFuelType("Nissan Qashqai 1,2DIG-T 85kW")).isEqualTo("PETROL");
        assertThat(extractFuelType("Land Rover Defender 110 D250 X-DYNAMIC SE AWD AUT")).isEqualTo("DIESEL");
        assertThat(extractFuelType("Mitsubishi Outlander I 2.0 148kW")).isEqualTo("PETROL");
        assertThat(extractFuelType("Chevrolet Orlando 1.8i 104kW 7míst, Klima")).isEqualTo("PETROL");
        assertThat(extractFuelType("Škoda Superb 1,8 T")).isEqualTo("PETROL");
        assertThat(extractFuelType("Volvo XC40, T2 MOMENTUM AUTOMAT-DPH")).isEqualTo("PETROL");
        assertThat(extractFuelType("MERCEDES-BENZ EQV 250 | 2025 | ZÁRUKA")).isEqualTo("ELECTRIC");
        assertThat(extractFuelType("Honda Accord 7G CL9 sedan")).isEqualTo("PETROL");
        assertThat(extractCarType("Hyundai i30 cw 1,4i", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Mercedes W211 E320 cdi 6V 7G 2007", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Nissan Navara 2008", "", "")).isEqualTo("PICKUP");
        assertThat(extractCarType("Prodám Peugeot 206 cc", "", "")).isEqualTo("CABRIO");
        assertThat(extractFuelType("Renault Grand Scenic 1.6dC MANUAL LED VYHREV KAMERA SERVISKA")).isEqualTo("DIESEL");
        assertThat(extractFuelType("Renault Grand ScĂ©nic 1.6dC MANUĂL LED VĂťHĹEV KAMERA SERVISKA")).isEqualTo("DIESEL");
        assertThat(extractFuelType("VW Passat B8 Variant GTE 1.4TSI 160kW DSG - zaruka Autodraft")).isEqualTo("PLUGIN_HYBRID");
        assertThat(extractFuelType("VW Golf 8 GTE 1.4 TSI Hybrid 150kW DSG - zaruka Autodraft")).isEqualTo("PLUGIN_HYBRID");
        assertThat(extractFuelType("Skoda Octavia IV 2.0TDI 110KW DSG 2021 STYLE")).isEqualTo("DIESEL");
        assertThat(extractFuelType("Skoda Superb IV 2.0TDI L&K 110kW CZ 2025")).isEqualTo("DIESEL");
        assertThat(extractFuelType("Skoda Octavia 4 1.4TSI iV 150kW DSG Sport")).isEqualTo("PLUGIN_HYBRID");
        assertThat(extractFuelType("Skoda Octavia IV 1.5TSi E-TEC 110kW Style DSG")).isEqualTo("HYBRID");
        assertThat(extractFuelType("Skoda Enyaq iV 80 150 kW 45tkm SOH 96,4%")).isEqualTo("ELECTRIC");
        assertThat(extractFuelType("Dacia Lodgy MPV r.2022 1,3benz 96kw 1.majitel")).isEqualTo("PETROL");
        assertThat(extractFuelType("Pekna Dacia Logan MCV 1.2...16V")).isEqualTo("PETROL");
        assertThat(extractFuelType("Citroen C3 1.2 60 kw r.v 2016 115000 km")).isEqualTo("PETROL");
        assertThat(extractFuelType("Fiat Tipo 2017 Lounge 1.6 E-Torq EVO 81 kW - automat 6st.")).isEqualTo("PETROL");
        assertThat(extractFuelType("VOLVO V90 CROSS COUNTRY ULTIMATE B5 173KW 2022 CZ DPH 1MAJ")).isEqualTo("HYBRID");
        assertThat(extractFuelType("Volvo XC 90 B5 AWD INSCRIPTION")).isEqualTo("HYBRID");
        assertThat(extractFuelType("Volvo XC40 B3 5/2026 PLUS BLACK EDITION , DPH , 465km")).isEqualTo("HYBRID");
        assertThat(extractFuelType("Volvo XC60 R-DESIGN D4 140 kW AWD")).isEqualTo("DIESEL");
        assertThat(extractFuelType("Volvo V40 D2 2.0 88kW 2016 Ocean Race")).isEqualTo("DIESEL");
        assertThat(extractFuelType("Volvo XC70 D5 Summum AWD Aut 136 kW")).isEqualTo("DIESEL");
        assertThat(extractFuelType("Volvo XC90 2.4D5 136KW 4x4 AUT SERVISKA")).isEqualTo("DIESEL");
        assertThat(extractFuelType("Volvo XC60 2.0D AUT 5VALEC FACELIFT VYHREV TAZNE")).isEqualTo("DIESEL");
        assertThat(extractFuelType("Volvo V40 2.0D3 5VALEC MANUAL SERVISKA")).isEqualTo("DIESEL");
        assertThat(extractFuelType("XC90 T8")).isEqualTo("PLUGIN_HYBRID");
        assertThat(extractFuelType("S90, 2,0T,T8,408koni,1.maj.odpocet DPH")).isEqualTo("PLUGIN_HYBRID");
        assertThat(extractFuelType("Alfa Romeo GIULIA 2016 2.2,132kW Quadrifoglio body kit")).isEqualTo("DIESEL");
        assertThat(extractFuelType("Alfa Romeo Stelvio - VELOCE TI,2.2 154KW DPH")).isEqualTo("DIESEL");
        assertThat(extractFuelType("BMW M340D DPH")).isEqualTo("DIESEL");
        assertThat(preferExplicitTitleFuelType("VW T6.1 CALIFORNIA BEACH/110KW/DSG/2020/VIRTUAL/Kuchyn/tazne",
                "PLUGIN_HYBRID")).isNull();
        assertThat(extractFuelType("Prodam Fiat Multipla 1.6/16V CNG/2007/6mist")).isEqualTo("CNG");
        assertThat(extractFuelType("Ford Focus 1.6-16V")).isEqualTo("PETROL");
        assertThat(extractFuelType("FORD fiesta 1 .3i 51kw R.V 2008 5 dveri Klima")).isEqualTo("PETROL");
        assertThat(extractFuelType("FIAT 500, 1,2, 51kW, r.v:2015")).isEqualTo("PETROL");
        assertThat(extractFuelType("Fiat Panda 1.1 nova stk")).isEqualTo("PETROL");
        assertThat(extractFuelType("Fiat Panda 1.2 51kW,servisni knizka, klimatizace, kola")).isEqualTo("PETROL");
        assertThat(extractFuelType("Chevrolet Spark 1,0")).isEqualTo("PETROL");
        assertThat(extractFuelType("Chevrolet aveo 1.4")).isEqualTo("PETROL");
        assertThat(extractFuelType("Chevrolet Orlando 2,0 96kw")).isEqualTo("DIESEL");
        assertThat(extractFuelType("Orlando 7 mist 1.8 benzin 104kw")).isEqualTo("PETROL");
        assertThat(extractFuelType("2022 CHEVROLET COLORADO 3.6V6 Z71 Offroad 4WD")).isEqualTo("PETROL");
        assertThat(extractFuelType("Toyota Sienna AWD 2017 7 mist 8AT tazne")).isEqualTo("PETROL");
        assertThat(extractFuelType("Nissan Pixo 1.0 50 kW Pure Drive klima servis")).isEqualTo("PETROL");
        assertThat(extractFuelType("Peugeot 108 1.0benzin servisni hostorie")).isEqualTo("PETROL");
        assertThat(extractFuelType("Opel Corsa 1.4, rok 2018, najeto 156tkm")).isEqualTo("PETROL");
        assertThat(extractFuelType("Opel Mokka 1,2, Ultimate r.v.2022 naj.30000.-km")).isEqualTo("PETROL");
        assertThat(extractFuelType("Prodám Opel Astra H 1.6 85 kW R. V. 2009")).isEqualTo("PETROL");
        assertThat(extractFuelType("Dacia Duster 1.6 SCe 84Kw 1.majitel 109000km uplny servis")).isEqualTo("PETROL");
        assertThat(extractFuelType("Dacia Dokker 1.3 75kw 1.Maj CR DPH")).isEqualTo("PETROL");
        assertThat(extractFuelType("https://auto.bazos.cz/inzerat/219335979/duster-4x4-12-hybrid.php")).isEqualTo("HYBRID");
        assertThat(extractFuelType("Lexus RX 400h")).isEqualTo("HYBRID");
        assertThat(looksAutomaticHybridTitle("Lexus RX 400h", "HYBRID")).isTrue();
        assertThat(extractFuelType("Toyota Aygo")).isEqualTo("PETROL");
        assertThat(looksAutomaticHybridTitle("Toyota Auris 1,8HSD 73kW", "HYBRID")).isTrue();
        assertThat(extractFuelType("Volvo C30 T5- Vyjimecna motorizace 227HP")).isEqualTo("PETROL");
        assertThat(extractFuelType("Civic 1.8l 103kw GT")).isEqualTo("PETROL");
        assertThat(extractFuelType("Mazda MX-5 NC 1.8 2006 93kW")).isEqualTo("PETROL");
        assertThat(extractFuelType("Mazda MX-5 NC 2.0")).isEqualTo("PETROL");
        assertThat(extractFuelType("Mitsubishi Lancer Evolution VII - závodní speciál")).isEqualTo("PETROL");
        assertThat(extractFuelType("Opel Frontera 2.2DTI 85kW")).isEqualTo("DIESEL");
        assertThat(extractFuelType("BMW M2 F87 DCT 460HP")).isEqualTo("PETROL");
        assertThat(extractFuelType("MAZDA 6 2.5 141KW AUTOMAT-KUZE-BOSE-LED-TAZNE-HEAD UP-KAMERA"))
                .isEqualTo("PETROL");
        assertThat(extractFuelType("ALFA ROMEO MITO 1.4 EDICE SUPER 70KW")).isEqualTo("PETROL");
        assertThat(extractFuelType("Mercedes GLK 220")).isEqualTo("DIESEL");
        assertThat(extractFuelType("Mercedes Benz B 180 85kW")).isEqualTo("PETROL");
        assertThat(extractFuelType("Prodám Mercedes Benz CLE 53 AMG")).isEqualTo("PETROL");
        assertThat(extractFuelType("Nissan Qashqai e-POWER 1.5")).isEqualTo("HYBRID");
        assertThat(extractFuelType("Nissan Pulsar 1.6 l Tekna")).isEqualTo("PETROL");
    }

    @Test
    void resolvesCarTypesFromBazosTitles() throws Exception {
        assertThat(extractCarType("Opel Insignia Country Tourer 4x4 tazne manual", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Opel Antara", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("Opel Frontera 2.2DTI 85kW", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("Mercedes W204 C350 200kW AMG line", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Mercedes E220cdi 4matic", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Prodám Mercedes Benz CLE 53 AMG", "", "")).isEqualTo("COUPE");
        assertThat(extractCarType("Infiniti FX 37 S Premium 4x4", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("Murano 2006 Z50", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("JDM Nissan Cedric Y34 Turbo", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Opel Signum 2.2i 114kW", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Opel Campo 2.5 TD 56 kW", "", "")).isEqualTo("PICKUP");
        assertThat(extractCarType("AUDI RS6 C8 441KW", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Peugeot 206 SW1.4i 55kw", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Seat Leon Cupra 300 ST ACC DCC", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Seat Leon1.5 TSi 96kW 1majitel CR Xcellence", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Seat Leon ST 1.2 TSI, 81kW, r2017", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Leon 1,4TSi 92KW ST FR 111tkm NAVI KUZE TEMPOMAT STK", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Benzínový Seat Leon 1,2 TSi STYLE Kombi, LED, ANDROID 2017", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Seat Altea XL 1.6 TDI 77 kW Automat", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("Seat ibiza", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Seat Toledo 1.2 TSI 66 kW, 2016, 111 tis. km", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("SEAT IBIZA 1.0 MPi 55kW KOMBI 2016", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Seat IBIZA combi, 1.2 TSI, 77kW, NOVA STK, TOP STAV", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Suzuki Jimny 1.3 i 2015", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("suzuki jimny 4x4", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("Suzuki Samurai 1.3", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("Suzuki samuraj 1.3", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("Suzuki Ignis 1.2 Spajacie z. za karavan, Bluetooth", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("SUZUKI SPLASH 1,2 AUTOMAT NOVA STK", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Suzuki Spasch 1.0 benzin", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Prodam Suzuki sx4,1.6", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("Prodam Suzuki S X4 1.6", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("Suzuki Virara 1.6 Ddis", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("Suzuki Alto,1.0i,50kw", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Suzuki Wagon R 1.3i 56 kW, 2002, tazny", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Suzuki Kizashi 4X4", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Audi S3", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Jedna z mala AUDI S1 2,0 TFSI 170kW QUATTRO 2018", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Alfa Romeo 75 2.0 Twinspark", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("AR 159 1.75TBi", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Alfa 159Ti 2.4 JTDm 154kw", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("159 1.9 JTDM 110 KW", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Alfa Romeo Tonale 1.6 Mjet FWD / 96kW / A6", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("Alfa Romeo 156 SW 2.4 JTD 20v TI", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Prodam Alfa Romeo 159 1,9 JTDM 110KW Combi", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Alfa Romeo Guilietta", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Volvo C30 T5- Vyjimecna motorizace 227HP", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Honda Accord VIII Tourer 2.2 i-DTEC 110 kW", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Hyundai i30N Performance", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Mini Cooper 1.5 i 2018 F 56", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("BMW 325i e91", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("BMW 330 xD", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("BMW F36 430d 258Hp GC 05/2016 original M-Paket", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("BMW 420D Xdrive 2018", "", "")).isEqualTo("COUPE");
        assertThat(extractCarType("BMW 6 GT xDrive M-Paket", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("BMW F10 523i, 185tis, 3.0, 150kW, automat", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("BMW 530D XDRIVE 210kW FACELIFT 2021 AUTOMAT / HEADup VIRTUAL", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("BMW 530d UVEDENA CENA BEZ DPH", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("BMW 530i xDrive G30 Facelift", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("BMW 420d GranCoupé", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("BMW 750 XDRIVE 400 PS LASER LIGHT M-PACK", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("BMW M340D DPH", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("X5 M50D, 2018 1majitel", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("BMW i3 REx Hybrid 75 kW, 2016", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Audi A6 2.0 TDI AVANT Ultra S-tronic 2015", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("AUDI A8L 50TDI 210kW", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Audi A6 C7 Allroad 3.0 BiTDI 235kW", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("A6C7 avant", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Audi A7 Sportback S-Line 3.0 TDI 180 kW Quattro", "", "")).isEqualTo("SEDAN");
        assertThat(extractTransmission("Mercedes C220d 143kW 2021 w205 9G Tažné")).isEqualTo("AUTOMATIC");
        assertThat(extractCarType("Audi a4b6 2.5tdi V6 120kw", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("S4 Quattro BSR 402PS 1.majitel koupeno v CR full servis -DPH", "", ""))
                .isEqualTo("SEDAN");
        assertThat(extractCarType("Audi S6 Quattro UVEDENA CENA BEZ DPH", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Audi S7 3.0TDi 257kW quattro", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("BMW M2 G87 2026", "", "")).isEqualTo("COUPE");
        assertThat(extractCarType("AUDI 100 C3 QUATTRO 2.2 100KW 2X UZAVERKA RENOVACE", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Audi S6 Avant 55 TDI Nelakovano Nebourano Servis Audi", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Audi A3 / 2018 / 1,6 / 85 kw", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Audi A4 B5 1.9 TDI S4 LOOK", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("BMW M3 MANUAL KOMPRESOR", "", "")).isEqualTo("COUPE");
        assertThat(extractCarType("BMW Z4 3.0 si MANUAL Coupe", "", "")).isEqualTo("COUPE");
        assertThat(extractCarType("BMW 2, F45, Active Tourer, 225i xDrive LUXURY LINE", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("Citroen C 3 1.5 HDi, Edice Origins Since 1919", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("CITROEN C 4 1,6 HDI 88 kW RV 2015 NAJETO 100 TIS WEBASTO", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Citroen c-elysee 1.2", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("citroen c-crosser 4x4 2.4 BENZIN + PLYN ( TOP STAV )", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("Prodam Citroen Jumpy 2.0 HDI Multispace 9.mist", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("Lancia Kappa 2.4JTD 10V Klima, Alcantara, Bez koroze, Servis", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Lancia Ypsilon Gold 1.2i", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Fiat Dobló 1,6Jtd MAXI klima+5dveri+CR+64000km", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("Fiat Talento Kombi 1.6turbo 107kw,novy motor 8mist,zaves", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("Fiat Croma 1,9jtd AUTOMAT 2009", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Fiat Stilo 1.9jtd dovoz, 100tkm, servisni knizka top stav", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Fiat500", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Fiat 500c 1.2 Lounge 2015", "", "")).isEqualTo("CABRIO");
        assertThat(extractCarType("Fiat 500 C 1,2 ie paket Abarth", "", "")).isEqualTo("CABRIO");
        assertThat(extractCarType("FIAT 500 L 1,4 i 70 Kw", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("Fiat 500X - 1.0 FireFly - edice MIRROR", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("Fiat Grande 1,2 i 48 Kw 5 dv 104 tis / km rok 2007", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Abarth 595 Competizione 180k 48tkm, 1. Majitel", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Prodej Fiat Sedici 1.6", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("Prodam Fiat Multipla 1.6/16V CNG/2007/6mist", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("Fiat FIORINO QUBO 1.4 - DPH - pouze 154000 km", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("Fiat Bravo 1,6 JTD, 2008", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Citroen DS4 Exclusive", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Citroen eC4 zaruka elektro", "", "https://auto.bazos.cz/inzerat/219841903/citroen-ec4-zaruka.php")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Citroen DS5 2016 FACELIFT/2.0 HDi AT6 133kW/183tkm/", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("DACIA STEPWAY 1,0 i 66 KW TOP STAV 2017", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Dacia Steepway", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Dacia Bigster journey hybrid 155", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("HONDA ACCORD TOURER VII EXECUTIVE 2.0 i-VTEC", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Honda Accord kombi 2,0i-Vtec slusny stav servis STK", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Seat Leon Sportstourer FR 1.5TSI 110kW DSG", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("2017 Seat Leon 1,2 TSi Kombi STYLE", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Opel Astra Tourer 1,6 CDTi", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Opel Vectra C 1.9 CDTI combi", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Nissan Tiida 1.8 benzin", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Skoda Octavia 3 combi1.6TDi 81kw GreenLine", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Hyundai kom. i30 1.6 benzin", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Honda Accord coupe", "", "")).isEqualTo("COUPE");
        assertThat(extractCarType("Honda Acoord 8G 2.0 I-VTEC", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Prodam Honda City 1,4 73 kw", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Honda Covic 2.2 CTDi,103kw, nova STK.", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Honda N-Box Custom 3/2016 136t km JDM", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("Ford Focus Tunier 2014", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("FUSION FACELIFT,1.4 16V 59KW,ROK 2008", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Ford f-150 5.4 lpgrv. 2010, double cab,2 m korba", "", "")).isEqualTo("PICKUP");
        assertThat(extractCarType("HONDA CIVIC TOURER 1.6i DTEC 2016 KAMERA", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Honda F-RV 1,8 V-Tec 108kW 6-mist", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("Chevrolet Express Limited SE 2500 6.0", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("Chevrolet Trailblazer 4.2i,201kw,/LPG", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("Prodam Captivu 2007", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("Orlando 7 mist 1.8 benzin 104kw", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("Kia Sportage 1.6 CRDi MHEV A7 2024 zaruka KIA 7r 30tis.km", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("Kia XCee'd, Plug-in-Hybrid, 1.6 GDI, 104 kW, DPH", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("2024 KIA EV6 / SoH 100% / top vybava / zaruka / DPH", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("KIA OPTIMA IV combi (JF), 1.7 CRDi", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Kia Seed 1.6 crdi 94kw", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("2022 CHEVROLET COLORADO 3.6V6 Z71 Offroad 4WD", "", "")).isEqualTo("PICKUP");
        assertThat(extractCarType("Chevrolet Impala 2.6 V6 VVT", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("MAZDA RX-8 naj. 31.000km ( vymena )", "", "")).isEqualTo("COUPE");
        assertThat(extractCarType("Opel Astra J Sports Tourer 1.4i Turbo103Kw r.v.10/2015", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("OPEL ASTRA SPORTSTOURER 1.6 CDTi, BEZ KOROZE", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Opel Astra Sedan 1.7 CDTi 100 kW, manual, 2014, Diesel", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Opel Astra J combi 1,7 CDTi 92kW", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Opel Astra K 1,6 CDTI 81kw sport Tourer, Innovation", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Opel Astra K 1,6 CDTI 81kw 2016 ST, Innovation", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Opel Astra K Elegance kombi, 1.2 96 kW", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Prodam Opel Astra ST 1.6 CDTI - rok 2017 - servisovana", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Opel Insignia 2,0d Sports Tourer 125kw rok 2020, odp. DPH", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Opel Insignia Sport Taurer", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("OPEL ASTRA SPORTS TOUER 1.6CDTI 81KW EDITION", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Nissan Primera P12 2.2D", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Nissan Pulsar 1.2 85kW 2015 CZ", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Nissan Elgrand 3.5 V6", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("Nissan Almera 1.5i 72KW 2006", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Nissan note, 1.4lpg, top stav", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("Nissan Cube 1.6i 81 kW panorama", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("Nissan Titan 2017", "", "")).isEqualTo("PICKUP");
        assertThat(extractCarType("OPEL AMPERA PLUGIN-HYBRID ELEKTRO", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Opel Crossland X 1.2i 81kw Inovation", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("Crosland X turbo", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("OPEL VECTRA C 2.2i 16V EDICE", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Prodame Peugeot Travaller", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("Peugeot Traveler DPH", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("Peugeot Traveller 2.0 Blue-HDi Allure L2", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("Peugeot 108 1.0benzin servisni hostorie", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Peugeot 106, 1993, najeto 67 000", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("PEUGEOT 301 1.2 60kW rok 2016", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Peugeot 405 SRI 2,0", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Peugeot 4008 1.8HDI 4x4 MANUAL", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("Toyota Corolla ST 1.8 HEV 103kW e-CVT,2024,35tkm", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Toyota Rav 4 2.0D 85Kw Nova STK, 4x4", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("Toyota CH-R 1.8 hybrid", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("Toyota C-HR, 1.2 Turbo Dynamic CR", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("Toyota Aoris", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Toyota Avensis T25 2.0/93kw/D4D", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Toyota Avensis 1.8i WG Sol", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Toyota and Cruiser HDJ 80 Expedicni", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("Toyota Camry Executive HYBRID", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Toyota Yaris Cross, 1.5HEV, Adventure, 4x4", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("Toyota 4runner - SPECIAL z mise OSN", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("Toyota Prius Plus 7mist+LPG 2013", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("Toyota Prius+, 7 mist, TOP vybava, hybrid", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("Toyota tundra 5.7 2021", "", "")).isEqualTo("PICKUP");
        assertThat(extractCarType("Toyota Sienna AWD 2017 7 mist 8AT tazne", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("Lexus IS 220d", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Toyota Starlet", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Toyota bZ4X 2023 - 19.000km / odpocet DPH", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("Hyundai SantaFe 4 x 4", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("Hyundai IX 20", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("Hyundai Staria 2,2 CRD 149 Kw", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("Toyota Aygo 1.0VVT-i 50kw 4/2013", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Prodám Toyota Mirai Executive", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Škoda Yeti, 2.0 TDi 4X4 Outdoor Nové Rozvody", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("VW ID.3 Pro 150kW IQ.Lights SOH 95,7%", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("VW Passat B8 Varian TDI 110kW DSG", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("VW Arteon SB 2.0 TDI 110kW DSG R-Line", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Volkswagen Amarok 3.0TDi,165kW,TT,4x4,Aventura,Webasto,DPH", "", "")).isEqualTo("PICKUP");
        assertThat(extractCarType("VW GOLF PLUS 1,4 TSi 90 KW TOP STAV", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("VW T6.1 CALIFORNIA BEACH/110KW/DSG/2020/VIRTUAL/Kuchyn/tazne", "", ""))
                .isEqualTo("MINIVAN");
        assertThat(extractCarType("Scirocco 2.0 TSI DSG 155kw r 2012", "", "")).isEqualTo("COUPE");
        assertThat(extractCarType("peugeot rcz", "", "")).isEqualTo("COUPE");
        assertThat(extractCarType("Prodám Peugeot 307 1.4 benzin 2006", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Peugeot 5008 1.6i,digiklima,7 mist,Panorama,1.majit,serviska", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("Volkswagen UP 1.0MPI KLIMA", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Volvo S80 2.4D5 120 kW Klima Tempomat CR", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Volvo S90 B5 AWD 173 kW 6/2023 Inscription CR 1. majitel", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Volvo C70 2.0d 5valec automat 130kW", "", "")).isEqualTo("CABRIO");
        assertThat(extractCarType("Volvo v 90", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Audi A2 1.4 TDI STK 2028", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Renault Talisman 1.6dCI MANUAL VYHREV TAZNE", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Renault Alaskan", "", "")).isEqualTo("PICKUP");
        assertThat(extractCarType("Renault Laguna 2", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("RENAULT TWINGO 1.0i 51kW 2018 POUZE 15 603KM", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Renault Modus 1,2i, 55 kW, r.v. 2007", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("Renault Tvingo 1.0i editovana kolekce", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("Cupra Tavascan Endurance Electric 210kW", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("Kia Magentis 2.0crdi 103kw Top Stav Nova STK", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Kia Stinger GT 3.3 T-GDI 4WD 1. majitel", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Optima", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Kia Venga", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("Kia Carnival 2.9 Crdi 136Kw 7mist", "", "")).isEqualTo("MINIVAN");
    }

    @Test
    void resolvesMercedesAndMazdaBodyTypesFromBazosTitles() throws Exception {
        assertThat(extractCarType("MERCEDES BENZ CLA 200 SHOOTING BRAKE AMG", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("E220 All-Terrain 4Matic", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Mercedes Benz C 220 CDI T BlueEfficiency (W204)", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Mercedes S204 220 CDI 2008", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Mercedes e270cdi rv2000", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Mercedes C200CDI, r.v. 2003, 85kW, automat", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Mercedes-Benz C180 Kompressor W204 115 kW manual", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Mercedes-Benz C 250d 150kW AMG 4MATIC KEYLESS", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Mercedes-Benz GLK 320CDI 165KW PANORAMA KAMERA", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("Mercedes-Benz EQB 250 Progressive 140kW", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("Mercedes E43 AMG", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("MERCEDES-BENZ W246 B180 90kw PRAVIDELNY SERVIS TOP VYBAVA", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("Mercedes-Benz B 250e Progressive Plug-in Hybrid 2021", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("MERCEDES E 220D 4MATIC COMBI PUVOD CR", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Mercedes-Benz C 220 d T AMG Night Paket, 162 kW, 2023", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Mercedes-Benz 126.500 SEC AMG Paket", "", "")).isEqualTo("COUPE");
        assertThat(extractCarType("Mercedes Benz 200d w124/rv.1989/manual/POUZE 88.000km", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Mercedes E350CDI, 4-matic, spickovy stav, NOVA CENA", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Mercedes-Benz Tridy E, 220 D 143kW 4MATIC, AllTERRAIN", "", "")).isEqualTo("WAGON");
        assertThat(extractCarType("Mercedes Benz GL 350 Bluetec AMG paket", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("Mercedes Benz R350i", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("Mercedes Viano Marco Polo 3,0 CDi 150kw Limited Edition", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("MERCEDES C AMG 220D 1.MAJ TOP 2023 WEBASTO", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("PRODAM MAZDU 6 GH VE VYBORNEM STAVU", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Mazda Tribute 3.0 4x4 nova STK", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("Mitsubishi Galant 2.4GDI r.v. 2003 STK do 11/27", "", "")).isEqualTo("SEDAN");
        assertThat(extractCarType("Nabizim k prodei Mitsubishi Outlender", "", "")).isEqualTo("SUV");
        assertThat(extractCarType("AUDI A1 1.2 TFSI 2012", "", "")).isEqualTo("HATCHBACK");
        assertThat(extractCarType("C5 2.2HDI 16V BREAK D. rv.11.2006", "", "")).isEqualTo("WAGON");
    }

    @Test
    void resolvesAlfaRomeoTransmissionAndSkipsPartTitles() throws Exception {
        assertThat(extractTransmission("Alfa Romeo 156 2.0 JTS 16V Selespeed Distinctive Funny car")).isEqualTo("AUTOMATIC");
        assertThat(extractTransmission("Alfa Romeo Stelvio 2.0 Turbo 16V AT8-Q4 Veloce T")).isEqualTo("AUTOMATIC");
        assertThat(extractTransmission("Toyota Corolla ST 1.8 HEV 103kW e-CVT,2024,35tkm")).isEqualTo("AUTOMATIC");
        assertThat(extractTransmission("Honda CR-V 2.0 e:HEV Advance AWD")).isEqualTo("AUTOMATIC");
        assertThat(extractTransmission("Honda CR-V 2.0i-MMD Elegance AWD")).isEqualTo("AUTOMATIC");
        assertThat(extractTransmission("Honda Jazz 1.4 i-VTEC, r.v. 2010, i-Shift")).isEqualTo("AUTOMATIC");
        assertThat(extractTransmission("Honda CRV 2,2 i-DTEC Automat, odpocet DPH")).isEqualTo("AUTOMATIC");
        assertThat(extractTransmission("VOLVO V90 2,0 221kW B6 AWD 4x4 INSCRIPTION Auto 2021 CR DPH"))
                .isEqualTo("AUTOMATIC");
        assertThat(extractTransmission("Toyota Prius 30 2011 lpg 1.8")).isEqualTo("AUTOMATIC");
        assertThat(looksAutomaticHybridTitle("Ford Kuga 2,5PHEV 165KW TitaniumX", "PLUGIN_HYBRID")).isTrue();
        assertThat(looksAutomaticHybridTitle("Ford Kuga 2,5 140kW 4x4 AWD ST-LINE", "HYBRID")).isTrue();
        assertThat(looksAutomaticHybridTitle("CR-V r. 2022 2.0 hybrid 4/4", "HYBRID")).isTrue();
        assertThat(looksAutomaticHybridTitle("TOYOTA C-HR 1.8 Hybrid EXECUTIVE-LED-KAMERA-ACC-CR", "HYBRID")).isTrue();
        assertThat(looksAutomaticHybridTitle("BMW X5 xDrive 45e 290kW 2020", "HYBRID")).isTrue();
        assertThat(looksAutomaticHybridTitle("Dacia Bigster journey hybrid 155", "HYBRID")).isTrue();
        assertThat(looksLikelyFalseManual("BMW X5 xDrive 45e 290kW 2020", "MANUAL")).isTrue();
        assertThat(looksLikelyFalseManual("TOYOTA C-HR 1.8 Hybrid EXECUTIVE-LED-KAMERA-ACC-CR", "MANUAL")).isTrue();
        assertThat(extractTransmission("Ford Kuga ST Line 1,5 110 kW benzin 6-ti st.mech.")).isEqualTo("MANUAL");
        assertThat(extractTransmission("BMW 320i CUPE e92, výkon 125 KW, 6-ti rychlostní")).isEqualTo("MANUAL");
        assertThat(extractTransmission("Citroen Berlingo 1.5 BlueHDi 130S&S MAN 6 SHINE")).isEqualTo("MANUAL");
        assertThat(extractTransmission("Citroen Berlingo 1.6 BlueHDI XTR 100 MAN")).isEqualTo("MANUAL");
        assertThat(extractTransmission("SEAT LEON 2.0TDi Xcellence-AUT-NAVI-LED-COCKPIT-ACC-TAŽNÉ"))
                .isEqualTo("AUTOMATIC");
        assertThat(extractTransmission("Hyundai i30 Kombi 1.6 CRDi 85kW DCT (2018)")).isEqualTo("AUTOMATIC");
        assertThat(extractTransmission("BMW 750 XDRIVE 400 PS LASER LIGHT M-PACK")).isEqualTo("AUTOMATIC");
        assertThat(extractTransmission("Dacia Duster TCe 150 EDC, TOP, DPH")).isEqualTo("AUTOMATIC");
        assertThat(extractTransmission("Audi A6 45 2.0 TFSI 195 kW 4x4 S-Tronic - zaruka Autodraft"))
                .isEqualTo("AUTOMATIC");
        assertThat(extractTransmission("Skoda Octavia 4 combi RS 2.0TDi,147kW,DSG,4x4")).isEqualTo("AUTOMATIC");
        assertThat(extractTransmission("Skoda Octavia IV 2.0TDI 110KW DSG•2021•STYLE")).isEqualTo("AUTOMATIC");
        assertThat(extractTransmission("Ĺ koda Octavia 4 RS combi 2.0TSi,180kW,DSG,Canton,22TKM"))
                .isEqualTo("AUTOMATIC");
        assertThat(extractTransmission("Ĺ koda Octavia 4 combi RS 2.0TDi,147kW,DSG,TaĹľnĂ©,Panorama,DPH"))
                .isEqualTo("AUTOMATIC");
        assertThat(looksLikelyFalseAutomatic("PEUGEOT 207 1.4 i BENZIN 70 kW NOVE ROZVODY", "AUTOMATIC")).isTrue();
        assertThat(looksLikelyFalseAutomatic("Peugeot 308 1.6HDI 88KW 9/2015 LED NAVIGACE P. SERVIS", "AUTOMATIC")).isTrue();
        assertThat(looksLikelyFalseAutomatic("Octavia III 2,0TDi 110KW Edition + NAVI tempomat ALU STK", "AUTOMATIC")).isTrue();
        assertThat(looksLikelyFalseAutomatic("naftova Skoda Octavia 3 SCOUT 2.0 Tdi 135kW 136000km 4x4", "AUTOMATIC")).isTrue();
        assertThat(looksLikelyFalseAutomatic("Alfa Romeo GTV 2.0 V6 Turbo - vyjimecny stav", "AUTOMATIC")).isTrue();
        assertThat(looksLikelyFalseAutomatic("Alfa Romeo Brera 2.4jtd 147kw", "AUTOMATIC")).isTrue();
        assertThat(looksLikelyFalseAutomatic("Alfa Romeo Mito r.v.2011 1.4i 77kw", "AUTOMATIC")).isTrue();
        assertThat(looksLikelyFalseAutomatic("Alfa Romeo MiTo 1.4 Multiair TCT 140k Automat", "AUTOMATIC")).isFalse();
        assertThat(looksLikelyFalseAutomatic("Alfa Romeo 33 QV 1.7 16V", "AUTOMATIC")).isTrue();
        assertThat(looksLikelyFalseAutomatic("Alfa Romeo GT Coupe 1.8 103kw,Rok 2007,176tkm,Klima,Nova STK", "AUTOMATIC")).isTrue();
        assertThat(looksLikelyFalseAutomatic("Alfa Romeo Giulia 2.2 jTDm Super Business plus Aut 8st.", "AUTOMATIC")).isFalse();
        assertThat(looksLikelyFalseAutomatic("Skoda Octavia IV 2.0TDI 110KW DSG•2021•STYLE", "AUTOMATIC")).isFalse();
        assertThat(looksLikelyFalseAutomatic("Fabia, 1.2 TSI Style Combi TAZNE, Aut. klima, Vyhr. sedadla", "AUTOMATIC")).isTrue();
        assertThat(looksLikelyFalseAutomatic("Skoda Rapid, 1.2 TSI SPACEBACK Sport Aut. klima, Vyhr. sedadla", "AUTOMATIC")).isTrue();
        assertThat(looksLikelyFalseAutomatic("SKODA YETI 2.0 Tdi 81 kW 4x4 ALU KOLA, TAZNE, KLIMA", "AUTOMATIC")).isTrue();
        assertThat(looksLikelyFalseAutomatic("SKODA ROOMSTER SCOUT 1.2 Tsi BENZIN TAZNE ZARIZENI", "AUTOMATIC")).isTrue();
        assertThat(looksLikelyFalseAutomatic("Dacia Duster 1.6 16V - BENZIN - 4X4", "AUTOMATIC")).isTrue();
        assertThat(looksLikelyFalseAutomatic("Dacia Duster TCe 150 EDC, TOP, DPH", "AUTOMATIC")).isFalse();
        assertThat(looksLikelyFalseAutomatic("Dacia Sandero Stepway 1.0i 67KW LPG Keyless Vyhrev Kamera", "AUTOMATIC")).isTrue();
        assertThat(looksLikelyFalseAutomatic("Dacia Jogger 1.0 LPG+benzin xtreme", "AUTOMATIC")).isTrue();
        assertThat(looksLikelyFalseAutomatic("Dacia Dokker 1.6 SCe 75kW, 2019", "AUTOMATIC")).isTrue();
        assertThat(looksLikelyFalseAutomatic("Fiat Panda 1,1i,puvod CZ,1.majitel,86tkm", "AUTOMATIC")).isTrue();
        assertThat(looksLikelyFalseAutomatic("Toyota Avensis T25 2.0/93kw/D4D", "AUTOMATIC")).isTrue();
        assertThat(looksLikelyFalseAutomatic("Toyota Auris, 1.6i / EXECUTIVE CR", "AUTOMATIC")).isTrue();
        assertThat(looksLikelyFalseAutomatic("Volkswagen Golf 7 Variant 1.4 TSI 90 kW", "AUTOMATIC")).isTrue();
        assertThat(looksLikelyFalseAutomatic("VW Golf 8 Variant 2.0 TDI 110kW DSG", "AUTOMATIC")).isFalse();
        assertThat(looksLikelyFalseAutomatic("Opel Zafira B", "AUTOMATIC")).isTrue();
        assertThat(looksLikelyFalseAutomatic("Peugeot Partner Tepee 1,6 Hdi 8v 68kw", "AUTOMATIC")).isTrue();
        assertThat(looksLikelyFalseAutomatic("Renault Clio IV 2013, 1.2 16V", "AUTOMATIC")).isTrue();
        assertThat(looksLikelyFalseAutomatic("Citroen Berlingo 1.6 HDI 84KW", "AUTOMATIC")).isTrue();
        assertThat(looksLikelyFalseAutomatic("Seat Leon ST 1.4 TSI 92 kW FR", "AUTOMATIC")).isTrue();
        assertThat(looksLikelyFalseAutomatic("Seat Leon 1.4 TSI 92 kW", "AUTOMATIC")).isTrue();
        assertThat(looksLikelyFalseAutomatic("SEAT LEON FR 2.0 TDI 110KW DSG", "AUTOMATIC")).isFalse();
        assertThat(looksLikelyFalseAutomatic("Seat Alhambra 2.0tdi 103kw Style 2012", "AUTOMATIC")).isTrue();
        assertThat(looksLikelyFalseAutomatic("Seat Alhambra 2.0tdi 103kw DSG", "AUTOMATIC")).isFalse();
        assertThat(looksLikelyFalseAutomatic("Suzuki Samurai 1.9d. SLEVA", "AUTOMATIC")).isTrue();
        assertThat(looksLikelyFalseAutomatic("Vitara 1.6VVT 88kw 4x4 AllGrip Kamera, Tazne, 2016 nove v CR", "AUTOMATIC")).isTrue();
        assertThat(looksLikelyFalseAutomatic("Suzuki Vitara 1.4 4x4 AUTOMAT ALLGRIP SPORT-KAMERA-LED", "AUTOMATIC")).isFalse();
        assertThat(looksLikelyFalseAutomatic("SUZUKI VITARA 1.6 VVT 4X4 ALLGRIP AUTOMAT-KAMERA-TAZNE 17", "AUTOMATIC")).isFalse();
        assertThat(looksLikelyFalseAutomatic("Suzuki SX4 1.9 DDiS 88kW 4x4 klima Nova STK", "AUTOMATIC")).isTrue();
        assertThat(correctLikelyNoisyFuel("Toyota Sienna AWD 2017 7 mist 8AT tazne", "DIESEL")).isEqualTo("PETROL");
        assertThat(correctLikelyNoisyFuel("Toyota Yaris 1.8 ST r.v. 2008", "DIESEL")).isEqualTo("PETROL");
        assertThat(correctLikelyNoisyFuel("benzinovy Nissan Note 2014 pravidelny servis", "DIESEL")).isEqualTo("PETROL");
        assertThat(correctLikelyNoisyFuel("Dacia Sandero Stepway", "DIESEL")).isNull();
        assertThat(correctLikelyNoisyFuel("Navara D22 Kingcab 98kw", "PETROL")).isNull();
        assertThat(correctLikelyNoisyFuel("Opel Grandland X 1 majitel servis", "LPG")).isNull();
        assertThat(correctLikelyNoisyFuel("Hyundai Tucson N-Line 2025 TOP STAV", "HYBRID")).isNull();
        assertThat(correctLikelyNoisyFuel("Honda HR-V 1.5 benzin hybrid", "HYBRID")).isEqualTo("HYBRID");
        assertThat(correctLikelyFalseElectricFuel("TOYOTA COROLLA 2022", "ELECTRIC")).isNull();
        assertThat(correctLikelyFalseElectricFuel("Toyota Mirai Executive", "ELECTRIC")).isEqualTo("ELECTRIC");
        assertThat(correctLikelyFalseElectricFuel("TOYOTA RAV4,Hybrid,Selection,4x4,Tazne", "ELECTRIC")).isEqualTo("HYBRID");
        assertThat(correctLikelyFalseElectricFuel("Mercedes-Benz A-Class, A180 Original Service Book", "ELECTRIC")).isNull();

        assertThat(looksNonCarListing("Alfa Romeo 156 blatniky", "", "", "")).isTrue();
        assertThat(looksNonCarListing("Novy motor Alfa Romeo 2.5 V6 Busso ( rarita )", "", "", "")).isTrue();
        assertThat(looksNonCarListing("Znaky Alfa Romeo 74mm", "", "", "")).isTrue();
        assertThat(looksNonCarListing("Hlinikove kryty pedalu Alfa 159", "", "", "")).isTrue();
        assertThat(looksNonCarListing("TI Zadni pruziny Alfa Romeo 159 1.9JTDm, JTS, 2.0, 2.2, 1.8", "", "", "")).isTrue();
        assertThat(looksNonCarListing("Hlavice radicky Alfa Romeo 159", "", "", "")).isTrue();
        assertThat(looksNonCarListing("JTD Palivovy filtr", "", "", "")).isTrue();
        assertThat(looksNonCarListing(
                "Toyata Yaris 1.5 16V, Edice Y20, 41 tis km",
                "",
                "https://auto.bazos.cz/inzerat/219508952/toyata-yaris-15-16v-edice-y20-41-tis-km.php",
                "Toyata Yaris 1.5 16V, Edice Y20, 41 tis km")).isFalse();
        assertThat(looksNonCarListing("Zadni podbehy Alfa Giulia", "", "", "")).isTrue();
        assertThat(looksNonCarListing("Tmave stinitka Alfa Romeo 147/GT", "", "", "")).isTrue();
        assertThat(looksNonCarListing("Alfa Romeo 159 - tlacitka, ovladace", "", "", "")).isTrue();
        assertThat(looksNonCarListing("Levy halogen Alfa Romeo Giulietta", "", "", "")).isTrue();
        assertThat(looksNonCarListing("Original setrvacnik Lancia Fiat 1.2 8v / 16v", "", "", "")).isTrue();
        assertThat(looksNonCarListing("Sada OEM filtru Alfa 159", "", "", "")).isTrue();
        assertThat(looksNonCarListing("Strecha Toyota MR2, pasy, plasty do masky", "", "", "")).isTrue();
        assertThat(looksNonCarListing("Auto pro vozickare/ZTP/auto s rampou", "", "", "")).isTrue();
        assertThat(looksNonCarListing("Honda CBX 1000", "", "https://auto.bazos.cz/inzerat/218943387/elektricke-auto.php", "")).isTrue();
        assertThat(looksNonCarListing("Mitsubishi MT240", "", "", "")).isTrue();
        assertThat(looksTyreOrWheelListing("18\" ORIGINÁL TOYOTA RAV4 – ZIMNÍ BRIDGESTONE + TPMS", "", "")).isTrue();
        assertThat(looksNonCarListing(
                "S4 Quattro BSR 402PS 1.majitel koupeno v CR full servis -DPH",
                "",
                "https://auto.bazos.cz/inzerat/219539804/s4-quattro-1majitel-koupeno-v-cr-full-servis-odpocet-dph.php",
                ""))
                .isFalse();
        assertThat(looksNonCarListing(
                "Scirocco 2.0 TSI DSG 155kw r 2012",
                "",
                "https://auto.bazos.cz/inzerat/220075516/scirocco-20-tsi-dsg-155kw-r-2012.php",
                ""))
                .isFalse();
        assertThat(looksNonCarListing(
                "Suzuki Kizashi 4X4",
                "",
                "https://auto.bazos.cz/inzerat/220579760/suzuki-kizashi-4x4.php",
                ""))
                .isFalse();
        assertThat(looksNonCarListing(
                "C-Hr 1.8 hybrid",
                "",
                "https://auto.bazos.cz/inzerat/220804547/c-hr-18-hybrid.php",
                ""))
                .isFalse();
        assertThat(looksNonCarListing(
                "Orlando 7 mist 1.8 benzin 104kw",
                "",
                "https://auto.bazos.cz/inzerat/220755116/orlando-7-mist-18-benzin-104kw.php",
                ""))
                .isFalse();
    }

    @Test
    void rejectsBareBrandTitlesButKeepsRealModels() throws Exception {
        assertThat(looksSuspiciousListing("Alfa romeo", "")).isTrue();
        assertThat(looksSuspiciousListing("Seat", "")).isTrue();
        assertThat(looksSuspiciousListing("Alfa Romeo 159", "")).isFalse();
        assertThat(looksSuspiciousListing("SKODA FABIA 3 1,0MPi 44kW Koup.CR,1.majitel,Serv. kniha,2019", "rezervace")).isFalse();
        assertThat(looksSuspiciousListing("SKODA SCALA 1,0TSi 70kW Koup.CR,1.majitel,LED,2022,119tkm", "rezervace")).isFalse();
        assertThat(looksSuspiciousListing("SKODA KAMIQ 1,0TSi 81kW Koup.CR,1.majitel,TAZNE,2022,DPH", "rezervace")).isFalse();
        assertThat(looksSuspiciousListing("SKODA KODIAQ 1,5TSI 110kW SPORTLINE TAZNE Koup.CR,1.majitel", "rezervace")).isFalse();
        assertThat(looksSuspiciousListing("VW ARTEON 2,0TDi 110kW DSG ELEGANCE CR 2022 NYNI PO SERVISE", "rezervace")).isFalse();
        assertThat(looksSuspiciousListing("VW ARTEON 2,0TDi 110kW DSG ELEGANCE ÄŚR 2022 NYNĂŤ PO SERVISE", "rezervace")).isFalse();
        assertThat(looksSuspiciousListing("VW PASSAT 2,0TDi 110kW BUSINESS DSG Koup.CR,1.majitel,2023", "rezervace")).isFalse();
        assertThat(looksSuspiciousListing("VW T-ROC 1,5TSi 110kW MARATON Koup.CR,TAZNE,Vyhr.volant,2022", "rezervace")).isFalse();
        assertThat(looksSuspiciousListing("VW T-ROC 1,5TSi 110kW MARATON Koup.CR,TAZNE,Vyhr.volant,2022", "na splatky bez registru")).isFalse();
        assertThat(looksSuspiciousListing("VW T-ROC 1,5TSi 110kW na splatky", "")).isTrue();
        assertThat(looksSuspiciousListing("SKODA OCTAVIA IV 1,5TSi G-TEC 96kW Koup.CR,50.000km2022", "rezervace")).isFalse();
        assertThat(looksSuspiciousListing("OPEL e-CORSA 100kW ELEGANCE electro Koup.CR,1.majitel,2023", "rezervace")).isFalse();
        assertThat(looksSuspiciousListing("OPEL MOKKA 1,4T 112kW 4x4 Automat,TAZNE,Koup.CR,90.0000km", "rezervace")).isFalse();
        assertThat(looksSuspiciousListing("Peugeot 5008,automat, head up, 7mist", "rezervace")).isFalse();
        assertThat(looksSuspiciousListing("Seat Leon ST FR 1.5 TSI 110kW,2024,39tkm,ZARUKA,CR,1maj,DPH", "")).isFalse();
        assertThat(looksSuspiciousListing("Suzuki Wagon R 1.3i 56 kW, 2002, tazny", "")).isFalse();
        assertThat(looksSuspiciousListing("Seat Leon ST FR 1.5 TSI 110kW,2024,39tkm,ZĂRUKA,ÄŚR,1maj,DPH", "")).isFalse();
        assertThat(looksSuspiciousListing("Suzuki Wagon R 1.3i 56 kW, 2002, taĹľnĂ˝", "")).isFalse();
        assertThat(looksSuspiciousListing("suzuki vitara", "")).isFalse();
    }

    @Test
    void keepsMazdaSixAsCarListing() throws Exception {
        assertThat(looksNonCarListing(
                "PRODAM MAZDU 6 GH VE VYBORNEM STAVU",
                "",
                "https://auto.bazos.cz/inzerat/219096536/prodam-mazdu-6-gh-ve-vybornem-stavu.php",
                ""))
                .isFalse();
    }

    @Test
    void rejectsKnownTitleUrlModelMismatch() throws Exception {
        assertThat(looksTitleUrlMismatch(
                "Doblo 1,4t-jet,88kw,dilna sortimo,1.maj.Cr,odpocet dph",
                "https://auto.bazos.cz/inzerat/218934074/kangoo-15dci-2020-149tiskm1majcrodpocet-dphl3.php"))
                .isTrue();
        assertThat(looksTitleUrlMismatch(
                "CITROEN C4 GRAND PICASSO 1.6i MANUAL LED KEYLESS TAZNE ZAR.",
                "https://auto.bazos.cz/inzerat/219556468/citroen-c4-picasso-16i-manual-led-keyless-go-tazne-zarizeni.php"))
                .isFalse();
        assertThat(looksTitleUrlMismatch(
                "Citroen C4 zaruka elektro",
                "https://auto.bazos.cz/inzerat/219841903/citroen-ec4-zaruka.php"))
                .isFalse();
        assertThat(looksTitleUrlMismatch(
                "AUDI A4 1,9 TDi BEZ DPF , PLNY SERVIS TOP STAV SERVIS",
                "https://auto.bazos.cz/inzerat/221901585/audi-a-4-19-tdi-bez-dpf-klasicka-rotacka-plny-servis-top.php"))
                .isFalse();
        assertThat(looksTitleUrlMismatch(
                "Clio kombi 1,2 benzin, plyn 54 kw, 2018, klima, tempomat CR",
                "https://auto.bazos.cz/inzerat/221267972/yeti-14-tsi-90-kw-r-2011-vyhr-sedacky-tazne-zarizeni.php"))
                .isTrue();
        assertThat(looksBrandMismatch(
                "Fiat Tipo 2017 Lounge 1.6 E-Torq EVO 81 kW - automat 6st.",
                "https://auto.bazos.cz/inzerat/220183066/alfa-romeo-giulietta-2015-14-turbo-turismo-125kw.php"))
                .isTrue();
        assertThat(looksBrandMismatch(
                "Lancer 2.0did sedan (vw tdi) 103kw, 1. majitel",
                "https://auto.bazos.cz/inzerat/219696461/lancer-20did-sedan-vw-tdi-103kw-1-majitel.php"))
                .isFalse();
        assertThat(looksBrandMismatch(
                "Fiat 500 ABARTH UVEDENA CENA BEZ DPH MOZNE SPLATKY",
                "https://auto.bazos.cz/inzerat/220047180/fiat-500-abarth.php"))
                .isFalse();
        assertThat(looksBrandMismatch(
                "Seat Tarraco / Skoda Kodiaq 2.0 TDi DSG bez investic",
                "https://auto.bazos.cz/inzerat/220352139/seat-tarraco-skoda-kodiaq-20-tdi-dsg-bez-investic.php"))
                .isFalse();
        assertThat(looksBrandMismatch(
                "Chevrolet Corvette Targa C5 5,7 V8 AUT naj:100tis.",
                "https://auto.bazos.cz/inzerat/221028492/chevrolet-corvette-targa-c557-v8-autnaj100tis.php"))
                .isFalse();
        assertThat(looksBrandMismatch(
                "Corolla 2,0 GR hybrid,lineassist,1.maj.cr,DPH",
                "https://auto.bazos.cz/inzerat/220995255/transit-20tdci111tiskmwebasto7mistdilnadph1majcr.php"))
                .isTrue();
        assertThat(looksBrandMismatch(
                "Citroen C3 AIRCROSS 1.2 benzin 60kw 10/2018, 112tkm",
                "https://auto.bazos.cz/inzerat/222830607/octavia-iv-20-tdi-85kw-42022-76tkm-cr-1maj.php"))
                .isTrue();
        assertThat(looksModelUrlMismatch(
                "RENAULT TWINGO 1,2 16v CTYRVAL",
                "https://auto.bazos.cz/inzerat/219681639/renault-clio-12-16v-ctyrval.php"))
                .isTrue();
        assertThat(looksModelUrlMismatch(
                "HYUNDAI i10 OBSAH 1,1i, KLIMA",
                "https://auto.bazos.cz/inzerat/220273544/hyundai-i-10-obsah-11i-klima.php"))
                .isFalse();
        assertThat(looksModelUrlMismatch(
                "HYUNDAI IX20 1.4 i BENZIN",
                "https://auto.bazos.cz/inzerat/219505357/hyundai-ix-20-16-i-benzin.php"))
                .isFalse();
    }

    @Test
    void rejectsExplicitMotorFailureFromFreshLogs() throws Exception {
        assertThat(looksBrokenOrForPartsListing("Ochranný rám Toyota Hilux", ""))
                .isTrue();
        assertThat(looksBrokenOrForPartsListing("Opel Astra SW 1.5CDTI DPH CR Motor k.o", ""))
                .isTrue();
        assertThat(looksBrokenOrForPartsListing(
                "Opel Astra 2.0CDTi 121kW 2013 Bose / PDC",
                "vadny dil v doporucenem inzeratu"))
                .isFalse();
        assertThat(looksBrokenOrForPartsListing(
                "Hyundai Ioniq 5, STYLE 77,4 kWh SOH 96,3%; 800V; cerpadlo",
                "vadny dil v doporucenem inzeratu"))
                .isFalse();
        assertThat(looksBrokenOrForPartsListing(
                "HYUNDAI IX55 CRDi 4WD koupeno v CR, jen 167t.KM",
                "nefunkcni polozka v okolnim textu"))
                .isFalse();
        assertThat(looksBrokenOrForPartsListing(
                "Volvo S90 B5 AWD 173 kW 6/2023 Inscription CR 1. majitel",
                "nefunkcni polozka v okolnim textu"))
                .isFalse();
        assertThat(looksBrokenOrForPartsListing(
                "BMW 520d xDrive 2012 135kw",
                "nepojizdny v doporucenem inzeratu"))
                .isFalse();
        assertThat(looksBrokenOrForPartsListing(
                "Fiat 500, 1.2i, CR, PO SERVISU",
                "vadny dil v doporucenem inzeratu"))
                .isFalse();
        assertThat(looksBrokenOrForPartsListing(
                "Fiat 500, 1.2i, ÄŚR, PO SERVISU",
                "vadny dil v doporucenem inzeratu"))
                .isFalse();
        assertThat(looksBrokenOrForPartsListing(
                "Kia Ceed 1.6CRDi,100kW,Exclusive,CR",
                "nahradni dily v doporucenem inzeratu"))
                .isFalse();
    }

    @Test
    void keepsFreshChevroletModelsDespiteNoisyPageText() throws Exception {
        assertThat(looksBrokenOrForPartsListing(
                "Chevrolet Malibu 2.4 LPG",
                "vadny dil v doporucenem inzeratu"))
                .isFalse();
        assertThat(looksBrokenOrForPartsListing(
                "Chevrolet Camaro 3.6 V6 RS",
                "nepojizdny v doporucenem inzeratu"))
                .isFalse();
        assertThat(looksBrokenOrForPartsListing(
                "Chevrolet cruze 1.6 2009",
                "vadny dil v doporucenem inzeratu"))
                .isFalse();
        assertThat(looksBrokenOrForPartsListing(
                "Suzuki Splash 1.2, automat, 2010, 156 000 km",
                "nepojizdny v doporucenem inzeratu"))
                .isFalse();
    }

    @Test
    void correctsFreshRenaultAndGenericListingSignals() throws Exception {
        assertThat(correctLikelyNoisyFuel("1.Majitel Renault Kangoo 1.2...2017", "DIESEL"))
                .isEqualTo("PETROL");
        assertThat(extractTransmission("RENAULT SCENIC 1.5DCi MANUĂL. ALU"))
                .isEqualTo("MANUAL");
        assertThat(looksSuspiciousListing("prodam avto", "")).isTrue();
    }

    @Test
    void resolvesRecentBazosTitleSignals() throws Exception {
        assertThat(extractTransmission("Suzuki Vitara 1,4i BoosterJet 103kw, 4x4, 2016, ELEGANCE, AT"))
                .isEqualTo("AUTOMATIC");
        assertThat(extractMileage("Suzuki Ignis 1.2 CVT automat - 7 300 km, zaruka, odpocet DPH", ""))
                .isEqualTo(7300);
        assertThat(extractFuelType("Toyota Yaris 1.3 koupeno v CR prvni majitel"))
                .isEqualTo("PETROL");
    }

    @Test
    void fixesSeptemberMercedesAndAsxListings() throws Exception {
        assertThat(extractYear("68.000Km Mitsubishi ASX 1.6 / 86kw MIVEC rok 05/2015", ""))
                .isEqualTo(2015);
        assertThat(extractTransmission("Mercedes-Benz C63 S AMG | 2021 | V8 375 kW (510 k)"))
                .isEqualTo("AUTOMATIC");
        assertThat(looksLikelyFalseAutomatic("MITSUBISHI ASX 1.6 MIVEC 86 kW / 2011", "AUTOMATIC"))
                .isTrue();
        assertThat(extractCarType("Mercedes Benz - Marco Polo", "", "")).isEqualTo("MINIVAN");
        assertThat(extractCarType("MERCEDES BENZ TŘÍDY V - KLASSE 4X4", "", "")).isEqualTo("MINIVAN");
        assertThat(looksCommercialVehicle("Mercedes-Benz Sprinter 220D 120Kw CHLAĎÁK-2018", "", ""))
                .isTrue();
        assertThat(looksCommercialVehicle("Mercedes-Benz Sprinter Tourer 9 mist", "", ""))
                .isFalse();
        assertThat(looksCommercialVehicle("Mitsubishi Fuso 3.0D 2006/sklápěcí korba/3.5t", "", ""))
                .isTrue();
    }

    @Test
    void keepsCommercialTransitCustomOutOfPassengerResults() throws Exception {
        assertThat(looksCommercialVehicle(
                "FORD Transit CUSTOM 2,2 tdci 114kw L1 H1 Navigace",
                "",
                "https://auto.bazos.cz/inzerat/219364003/ford-transit-custom-22-tdci-114kw-l1-h1.php"))
                .isTrue();

        assertThat(looksCommercialVehicle(
                "Tourneo Custom Titanium X L2 odpocet DPH nova prevodovka",
                "",
                "https://auto.bazos.cz/inzerat/219087044/tourneo-custom-titanium-x-l2-odpocet-dph.php"))
                .isFalse();

        assertThat(looksCommercialVehicle(
                "PEUGEOT EXPERT 1.6 hdi 2008",
                "",
                "https://auto.bazos.cz/inzerat/219457769/peugeot-expert-16-hdi-2008.php"))
                .isTrue();

        assertThat(looksCommercialVehicle(
                "Elektromobil",
                "",
                "https://auto.bazos.cz/inzerat/221223610/peugeot-eexpert.php"))
                .isTrue();

        assertThat(looksCommercialVehicle(
                "Toyota Proace Verso XL, zakoupena nova v CR",
                "",
                "https://auto.bazos.cz/inzerat/219323068/jsjd.php"))
                .isFalse();

        assertThat(looksCommercialVehicle(
                "Toyota Proace Verso, VIP L1, Webasto, tazne, panorama",
                "",
                "https://auto.bazos.cz/inzerat/221313987/toyota-proace-verso-vip-l1-webasto-tazne-panorama.php"))
                .isFalse();

        assertThat(looksCommercialVehicle(
                "Prodam Citroen Jumpy 2.0 HDI Multispace 9.mist",
                "",
                "https://auto.bazos.cz/inzerat/219797616/prodam-citroen-jumpy-20-hdi-multispace-9mist.php"))
                .isFalse();

        assertThat(looksCommercialVehicle(
                "Mercedes-Benz C180 Kompressor W204 - 115 kW - manual",
                "",
                "https://auto.bazos.cz/inzerat/218778125/mercedes-benz-c180-kompressor-w204-115-kw-manual.php"))
                .isFalse();
        assertThat(looksCommercialVehicle(
                "Mercedes Benz R350i",
                "",
                "https://auto.bazos.cz/inzerat/222001355/mercedes-benz-r350i.php"))
                .isFalse();
        assertThat(looksCommercialVehicle(
                "NISSAN CUBE 1.6i 81 kW PANORAMA TEMPOMAT KAMERA",
                "",
                "https://auto.bazos.cz/inzerat/220573022/nissan-cube-16i-81-kw-panorama-tempomat.php"))
                .isFalse();

        assertThat(looksCommercialVehicle(
                "Citroen HY - W",
                "",
                "https://auto.bazos.cz/inzerat/219491815/citroen-hy-w.php"))
                .isTrue();

        assertThat(looksCommercialVehicle(
                "NISSAN NT400 CABSTAR SKLOPKA 3.0 dci 150 PS",
                "",
                "https://auto.bazos.cz/inzerat/218825089/nissan-nt400-cabstar-sklopka.php"))
                .isTrue();

        assertThat(looksCommercialVehicle(
                "Nakladni Berlingo",
                "",
                "https://auto.bazos.cz/inzerat/218863810/nakladni-berlingo.php"))
                .isTrue();

        assertThat(looksCommercialVehicle(
                "Fiat Doblo Cargo 1,4 70kW-L1H1-2013 2. maj. CR KLIMA-DPH",
                "",
                "https://auto.bazos.cz/inzerat/219715582/fiat-doblo-cargo-14-70kw-l1h1-2013-2-maj-cr-klima-dph.php"))
                .isTrue();
        assertThat(looksCommercialVehicle(
                "Fiat Doblo 2023 1.5 Blue-HDi Kasten 75kW - N1",
                "",
                "https://auto.bazos.cz/inzerat/225058314/fiat-doblo-2023-15-blue-hdi-kasten-75kw-n1.php"))
                .isTrue();

        assertThat(looksCommercialVehicle(
                "Fiat FIORINO QUBO 1.4 - DPH - pouze 154000 km",
                "",
                "https://auto.bazos.cz/inzerat/219170188/fiat-fiorino-qubo-14.php"))
                .isFalse();

        assertThat(looksCommercialVehicle(
                "Mazda Tribute 3.0 4x4 nova STK",
                "",
                "https://auto.bazos.cz/inzerat/219554120/mazda-tribute-30-4x4-nova-stk.php"))
                .isFalse();

        assertThat(looksCommercialVehicle(
                "BMW X 5 3.0 D, 2021 rok, 93 tisic najeto",
                "",
                "https://auto.bazos.cz/inzerat/219905143/bmw-x-5-30-d-2021-rok-93-tisic-najeto.php"))
                .isFalse();

        assertThat(looksCommercialVehicle(
                "BMW 545i V8 MANUAL Mpaket + LPG, sport. podvozek BILSTEIN",
                "",
                "https://auto.bazos.cz/inzerat/220390449/bmw-545i-v8-manual-mpaket-lpg.php"))
                .isFalse();

        assertThat(looksCommercialVehicle(
                "Camaro ZL1",
                "",
                "https://auto.bazos.cz/inzerat/220871593/camaro-zl1.php"))
                .isFalse();
    }

    @Test
    void buildsClassificationProfileFromBazosTitleOnly() throws Exception {
        Object profile = inferTitleProfile(
                "BMW e46 330ci, M Packet, 170KW, 231 hp",
                "https://auto.bazos.cz/inzerat/219160039/bmw-e46-330ci-m-packet-170kw-231-hp.php");

        assertThat(titleProfileValue(profile, "fuelType")).isEqualTo("PETROL");
        assertThat(titleProfileValue(profile, "carType")).isNull();
        assertThat(titleProfileFlag(profile, "strongIdentity")).isTrue();

        Object plugInProfile = inferTitleProfile(
                "VW Golf 8 GTE 1.4 TSI Hybrid 150kW DSG",
                "https://auto.bazos.cz/inzerat/219486608/vw-golf-8-gte-14-tsi-hybrid.php");

        assertThat(titleProfileValue(plugInProfile, "fuelType")).isEqualTo("PLUGIN_HYBRID");
        assertThat(titleProfileValue(plugInProfile, "transmission")).isEqualTo("AUTOMATIC");
        assertThat(titleProfileValue(plugInProfile, "carType")).isEqualTo("HATCHBACK");
        assertThat(titleProfileFlag(plugInProfile, "strongIdentity")).isTrue();
    }

    @Test
    void resolvesApproximateMileageFromBazosTitles() throws Exception {
        assertThat(extractMileage("Nissan Qashqai 1.2 Dig-T, Automat, ČR 2016, 72t.Km", "")).isEqualTo(72000);
        assertThat(extractMileage("Citroen C5 combi diesel 124 xxx km", "")).isEqualTo(124000);
        assertThat(extractMileage("Honda CR-V 2.0 e:HEV Advance AWD, r. 2024, najeto cca 15100", "")).isEqualTo(15100);
        assertThat(extractMileage("Chevrolet Express 5.3 V8 LPG najeto:63tis•2005", "")).isEqualTo(63000);
    }

    @Test
    void prefersYearFromTitleOverNoisyPageText() throws Exception {
        assertThat(extractYear("105.000km MITSUBISHI OUTLANDER III FL 2.0 MIVEC 2016", "r.v.2007"))
                .isEqualTo(2016);
        assertThat(extractYear("Nissan Qashqai 2011 Diesel 81Kw 201tis Km, Po servise a STK", ""))
                .isEqualTo(2011);
        assertThat(extractYear("Nissan Qashqai 2016r 112tis Najezd", "2012"))
                .isEqualTo(2016);
        assertThat(extractYear("Citroen C5 Aircross 1,5 HDI, 72tis.km,r.v.02/22", ""))
                .isEqualTo(2022);
    }

    @Test
    void repairsBazosMojibakeBeforeOutput() throws Exception {
        assertThat(repairMojibake("Ford Kuga 2,0TDCi 140KW 4x4 Nav,Temp,Winterpaket,v\u00C4\u0164. DPH"))
                .isEqualTo("Ford Kuga 2,0TDCi 140KW 4x4 Nav,Temp,Winterpaket,vč. DPH");
        assertThat(repairMojibake("Plze\u0139\u0088-jih")).isEqualTo("Plzeň-jih");
        assertThat(repairMojibake("Honda Jazz 1.2 i 66Kw Nov\u0102\u02C7 STK 65 tkm"))
                .isEqualTo("Honda Jazz 1.2 i 66Kw Nová STK 65 tkm");
        assertThat(repairMojibake("Hyundai i20 1.0 T-GDI 74kW 63tkm - z\u0102\u02C7ruka Autodraft"))
                .isEqualTo("Hyundai i20 1.0 T-GDI 74kW 63tkm - záruka Autodraft");
        assertThat(repairMojibake("Hyundai i30 kombi 1.5T-GDI 117kw|N-LINE|2022|114tkm|Z\u0102\u0081RUKA"))
                .isEqualTo("Hyundai i30 kombi 1.5T-GDI 117kw|N-LINE|2022|114tkm|ZÁRUKA");
    }

    @Test
    void repairsSingleEncodedBazosMojibakeBeforeOutput() throws Exception {
        assertThat(repairMojibake("PlzeĹ-jih"))
                .isEqualTo("Plzeň-jih");
        assertThat(repairMojibake("Audi Q3 1.4TFSI 110KW MANUĂL LED SENZORY SERVISKA TAĹ˝NĂ‰"))
                .isEqualTo("Audi Q3 1.4TFSI 110KW MANUÁL LED SENZORY SERVISKA TAŽNÉ");
        assertThat(repairMojibake("MladĂˇ Boleslav"))
                .isEqualTo("Mladá Boleslav");
        assertThat(repairMojibake("PĹ™erov"))
                .isEqualTo("Přerov");
    }

    @Test
    void repairsFreshBazosMojibakeFromLogs() throws Exception {
        assertThat(repairMojibake("Doma\u0139\u013Elice"))
                .isEqualTo("Doma\u017Elice");
        assertThat(repairMojibake("Prod\u0102\u02C7m Nissan Micra 1.2i automat"))
                .isEqualTo("Prod\u00E1m Nissan Micra 1.2i automat");
        assertThat(repairMojibake("P\u0139\u2122\u0102\u00ADbram"))
                .isEqualTo("P\u0159\u00EDbram");
        assertThat(repairMojibake("Hodon\u0102\u00ADn"))
                .isEqualTo("Hodon\u00EDn");
        assertThat(repairMojibake("\u0102\u0161st\u0102\u00AD nad Labem"))
                .isEqualTo("\u00DAst\u00ED nad Labem");
        assertThat(repairMojibake("\u0139\u00A0umperk"))
                .isEqualTo("\u0160umperk");
        assertThat(repairMojibake("Krom\u00C4\u203A\u0139\u2122\u0102\u00AD\u0139\u013E"))
                .isEqualTo("Krom\u011B\u0159\u00ED\u017E");
        assertThat(repairMojibake("OPEL ASTRA 1.6 CDTI 81 kW | 2019 | TA\u0139\u02DDN\u0102\u2030"))
                .isEqualTo("OPEL ASTRA 1.6 CDTI 81 kW | 2019 | TA\u017DN\u00C9");
    }

    @Test
    void repairsJuneBazosMojibakeFromLogs() throws Exception {
        assertThat(repairMojibake("PEUGEOT 207 1.4 i BENZ\u0102\u0164N 70 kW NOVE ROZVODY"))
                .isEqualTo("PEUGEOT 207 1.4 i BENZ\u00CDN 70 kW NOVE ROZVODY");
        assertThat(repairMojibake("Brunt\u0102\u02C7l"))
                .isEqualTo("Brunt\u00E1l");
        assertThat(repairMojibake("\u00C4\u015AR"))
                .isEqualTo("\u010CR");
        assertThat(repairMojibake("P\u0139\u2122\u0102\u00ADbram"))
                .isEqualTo("P\u0159\u00EDbram");
        assertThat(repairMojibake("VYH\u0139\u0098EV"))
                .isEqualTo("VYH\u0158EV");
        assertThat(repairMojibake("TA\u0139\u02DDN\u0102\u2030 V\u0102\u0165H\u0139\u0098EV"))
                .isEqualTo("TA\u017DN\u00C9 V\u00DDH\u0158EV");
        assertThat(repairMojibake("M\u0102\u00A9gane"))
                .isEqualTo("M\u00E9gane");
        assertThat(repairMojibake("\u0139\u00A0umperk"))
                .isEqualTo("\u0160umperk");
        assertThat(repairMojibake("K\u0139\u00AE\u0139\u02DDE").codePoints().toArray())
                .containsExactly('K', 0x016E, 0x017D, 'E');
        assertThat(repairMojibake("\u0102\u0161st\u0102\u00AD nad Orlic\u0102\u00AD"))
                .isEqualTo("\u00DAst\u00ED nad Orlic\u00ED");
    }

    @Test
    void repairsCurrentBazosMojibakeFromLogs() throws Exception {
        assertThat(repairMojibake("Kr\u0102\u02C7sn\u0102\u02DD Peugeot 207 1.4i 54kw Rozvody Spojka"))
                .isEqualTo("Kr\u00E1sn\u00FD Peugeot 207 1.4i 54kw Rozvody Spojka");
        assertThat(repairMojibake("Ji\u00C4\u0164\u0102\u00ADn"))
                .isEqualTo("Ji\u010D\u00EDn");
        assertThat(repairMojibake("Rychnov nad Kn\u00C4\u203A\u0139\u013Enou"))
                .isEqualTo("Rychnov nad Kn\u011B\u017Enou");
        assertThat(repairMojibake("MANU\u0102\u0081L TA\u0139\u02DDN\u0102\u2030"))
                .isEqualTo("MANU\u00C1L TA\u017DN\u00C9");
        assertThat(repairMojibake("Ĺ koda Superb III combi 2.0 TDi,147kW,DSG,4x4,Sportline,Webas"))
                .isEqualTo("Škoda Superb III combi 2.0 TDi,147kW,DSG,4x4,Sportline,Webas");
        assertThat(repairMojibake("Ĺ koda Superb III combi 2.0 TDi,147kW,DSG,4x4,Sportline,Webas"))
                .isEqualTo("Škoda Superb III combi 2.0 TDi,147kW,DSG,4x4,Sportline,Webas");
        assertThat(repairMojibake("Ĺ koda Enyaq 80iV 82kWH,150kW,LED,TaĹľnĂ©,1.maj,NezĂˇvislĂˇ klima"))
                .isEqualTo("Škoda Enyaq 80iV 82kWH,150kW,LED,Tažné,1.maj,Nezávislá klima");
        assertThat(repairMojibake("Rychnov nad KnÄ›Ĺľnou"))
                .isEqualTo("Rychnov nad Kněžnou");
        assertThat(repairMojibake("Toyota Proace Verso 2.0 D-4D, 9 MĂŤST, LONG"))
                .isEqualTo("Toyota Proace Verso 2.0 D-4D, 9 MÍST, LONG");
        assertThat(repairMojibake("ÄŚeskĂ© BudÄ›jovice"))
                .isEqualTo("České Budějovice");
        assertThat(repairMojibake("JiÄŤĂ­n"))
                .isEqualTo("Jičín");
        assertThat(repairMojibake("UherskĂ© HradiĹˇtÄ›"))
                .isEqualTo("Uherské Hradiště");
        assertThat(repairMojibake("ProstÄ›jov"))
                .isEqualTo("Prostějov");
    }

    @Test
    void repairsJulyBazosMojibakeFromLogs() throws Exception {
        assertThat(repairMojibake("MÄ›lnĂ­k"))
                .isEqualTo("Mělník");
        assertThat(repairMojibake("Renault MĂ©gane CABRIO."))
                .isEqualTo("Renault Mégane CABRIO.");
        assertThat(repairMojibake("JindĹ™ichĹŻv Hradec"))
                .isEqualTo("Jindřichův Hradec");
        assertThat(repairMojibake("Rychnov nad KnÄ›Ĺľnou"))
                .isEqualTo("Rychnov nad Kněžnou");
        assertThat(repairMojibake("NovĂ˝ JiÄŤĂ­n"))
                .isEqualTo("Nový Jičín");
        assertThat(repairMojibake("FrĂ˝dek - MĂ­stek"))
                .isEqualTo("Frýdek - Místek");
        assertThat(repairMojibake("PelhĹ™imov"))
                .isEqualTo("Pelhřimov");
        assertThat(repairMojibake("TĹ™ebĂ­ÄŤ"))
                .isEqualTo("Třebíč");
        assertThat(repairMojibake("Seat Tarraco Style 2.0TDI 110kW DSG TaĹľnĂ© - zĂˇruka Autodraft"))
                .isEqualTo("Seat Tarraco Style 2.0TDI 110kW DSG Tažné - záruka Autodraft");
        assertThat(repairMojibake("Citro\u0102\u00ABn C4 II 1.6 VTi (88 kW) \u00E2\u20AC\u201C 2011, 134 000km"))
                .isEqualTo("Citro\u00EBn C4 II 1.6 VTi (88 kW) \u2013 2011, 134 000km");
        assertThat(repairMojibake("Citroen C4 Picasso 1.6 HDi - po servise za 15.500,- K\u00C4\u0164"))
                .isEqualTo("Citroen C4 Picasso 1.6 HDi - po servise za 15.500,- K\u010D");
        assertThat(repairMojibake("CITRO\u0102\u2039N SPACETOURER,2.0 HDI,130 KW,EAT8,8 M\u0102\u0164ST"))
                .isEqualTo("CITRO\u00CBN SPACETOURER,2.0 HDI,130 KW,EAT8,8 M\u00CDST");
        assertThat(repairMojibake("Berlingo 1,5hdi,84tis.km,1.maj.\u00C4\u015Ar,TOP stav, DPH"))
                .isEqualTo("Berlingo 1,5hdi,84tis.km,1.maj.\u010Cr,TOP stav, DPH");
        assertThat(repairMojibake("B\u0139\u2122eclav"))
                .isEqualTo("B\u0159eclav");
        assertThat(repairMojibake("Hradec Kr\u0102\u02C7lov\u0102\u00A9"))
                .isEqualTo("Hradec Kr\u00E1lov\u00E9");
        assertThat(repairMojibake("Fr\u0102\u00BDdek - M\u0102\u00ADstek"))
                .isEqualTo("Fr\u00FDdek - M\u00EDstek");
        assertThat(repairMojibake("D\u00C4\u203A\u00C4\u0164\u0102\u00ADn"))
                .isEqualTo("D\u011B\u010D\u00EDn");
        assertThat(repairMojibake("Jind\u0139\u2122ich\u0139\u017Bv Hradec"))
                .isEqualTo("Jind\u0159ich\u016Fv Hradec");
        assertThat(repairMojibake("BENZ\u0102\u0164N,TA\u0139\u02DDN\u0102\u2030,V\u0102\u0165ROBY"))
                .isEqualTo("BENZ\u00CDN,TA\u017DN\u00C9,V\u00DDROBY");
        assertThat(repairMojibake("Alfa Romeo Mito 1.4 benz\u0102\u00ADn 166tkm"))
                .isEqualTo("Alfa Romeo Mito 1.4 benz\u00EDn 166tkm");
        assertThat(repairMojibake("Vset\u0102\u00ADn"))
                .isEqualTo("Vset\u00EDn");
        assertThat(repairMojibake("Audi A4 Avant 2.0 TSI 110kW S-tronic 41tkm - z\u0102\u02C7ruka 2 roky"))
                .isEqualTo("Audi A4 Avant 2.0 TSI 110kW S-tronic 41tkm - z\u00E1ruka 2 roky");
        assertThat(repairMojibake("Audi A5 SPORTBACK FL.2023 2.0TDI 150KW 40TDI\u00E2\u20AC\u02D8S-TRONIC\u00E2\u20AC\u02D8Kamera"))
                .isEqualTo("Audi A5 SPORTBACK FL.2023 2.0TDI 150KW 40TDI\u2022S-TRONIC\u2022Kamera");
        assertThat(repairMojibake("BMW \u0139\u0098ada 3 GT 318D MANU\u0102\u0081L KAMERA V\u0102\u0165H\u0139\u0098EV"))
                .isEqualTo("BMW \u0158ada 3 GT 318D MANU\u00C1L KAMERA V\u00DDH\u0158EV");
        assertThat(repairMojibake("BMW 530D XDRIVE M SPORT 210KW M2021 K\u0139\u00AE\u0139\u02DDE TA\u0139\u02DDN\u0102\u2030 Z\u0102\u0081RUKA CZ DPH"))
                .isEqualTo("BMW 530D XDRIVE M SPORT 210KW M2021 K\u016E\u017DE TA\u017DN\u00C9 Z\u00C1RUKA CZ DPH");
        assertThat(repairMojibake("BMW 3 GT 320D 135kW xDrive LUXURY / VELMI P\u00C4\u0161KN\u0102\u0165 STAV VOZU/"))
                .isEqualTo("BMW 3 GT 320D 135kW xDrive LUXURY / VELMI P\u011AKN\u00DD STAV VOZU/");
        assertThat(repairMojibake("\u00C4\u015Aesk\u0102\u02C7 L\u0102\u00ADpa"))
                .isEqualTo("\u010Cesk\u00E1 L\u00EDpa");
        assertThat(repairMojibake("Praha - v\u0102\u00BDchod"))
                .isEqualTo("Praha - v\u00FDchod");
        assertThat(repairMojibake("Opel Astra 1.5D Sports Tourer Elegance 2024 - odpo\u00C4\u0164et DPH"))
                .isEqualTo("Opel Astra 1.5D Sports Tourer Elegance 2024 - odpo\u010Det DPH");
        assertThat(repairMojibake("Opel Vivaro 2.0 CDTI 84 kW (Long, 9 m\u0102\u00ADst) \u00E2\u20AC\u201C L2H1"))
                .isEqualTo("Opel Vivaro 2.0 CDTI 84 kW (Long, 9 m\u00EDst) \u2013 L2H1");
        assertThat(repairMojibake("\u00E2\u015B\u2026Peugeot 308 SW 1.2 81kw PureTech |2021| 69tkm |SERVIS|\u00C4\u015AR"))
                .isEqualTo("\u2705Peugeot 308 SW 1.2 81kw PureTech |2021| 69tkm |SERVIS|\u010CR");
        assertThat(repairMojibake("PEUGEOT 3008 2.0HDi 110KW GT-LINE 1.MAJITEL-PERF.STAV LED\u00E2\u00AD\u0090 -"))
                .isEqualTo("PEUGEOT 3008 2.0HDi 110KW GT-LINE 1.MAJITEL-PERF.STAV LED\u2B50 -");
        assertThat(repairMojibake("Renault Clio Grandtour, 2018, vyh\u0139\u2122.sed, navi ,DPH, Z\u0102\u0081RUKA"))
                .isEqualTo("Renault Clio Grandtour, 2018, vyh\u0159.sed, navi ,DPH, Z\u00C1RUKA");
        assertThat(repairMojibake("P\u0139\u2122edn\u0102\u00AD n\u0102\u02C7razn\u0102\u00ADk"))
                .isEqualTo("P\u0159edn\u00ED n\u00E1razn\u00EDk");
    }

    @Test
    void repairsAugustBazosMojibakeFromLogsToFinalUnicode() throws Exception {
        assertThat(repairMojibake("M\u00C4\u203Aln\u0102\u00ADk")).isEqualTo("M\u011Bln\u00EDk");
        assertThat(repairMojibake("mo\u0139\u013En\u0102\u02C7 v\u0102\u00BDm\u00C4\u203Ana")).isEqualTo("mo\u017En\u00E1 v\u00FDm\u011Bna");
        assertThat(repairMojibake("ODPO\u00C4\u015AET DPH")).isEqualTo("ODPO\u010CET DPH");
        assertThat(repairMojibake("D\u00C4\u203A\u00C4\u0164\u0102\u00ADn")).isEqualTo("D\u011B\u010D\u00EDn");
        assertThat(repairMojibake("Bene\u0139\u02C7ov")).isEqualTo("Bene\u0161ov");
        assertThat(repairMojibake("manu\u0102\u02C7l CZ p\u0139\u017Bvod")).isEqualTo("manu\u00E1l CZ p\u016Fvod");
        assertThat(repairMojibake("\u0139\u00A0umperk")).isEqualTo("\u0160umperk");
        assertThat(repairMojibake("v\u0102\u00BDjime\u00C4\u0164n\u0102\u00BD stav")).isEqualTo("v\u00FDjime\u010Dn\u00FD stav");
        assertThat(repairMojibake("B\u0139\u2122eclav")).isEqualTo("B\u0159eclav");
        assertThat(repairMojibake("\u00C4\u015AERVEN\u0102\u0081")).isEqualTo("\u010CERVEN\u00C1");
        assertThat(repairMojibake("Prod\u0102\u02C7m Alfa Romeo GT")).isEqualTo("Prod\u00E1m Alfa Romeo GT");
        assertThat(repairMojibake("\u00C4\u015Aesk\u0102\u02C7 L\u0102\u00ADpa")).isEqualTo("\u010Cesk\u00E1 L\u00EDpa");
        assertThat(repairMojibake("P\u0139\u2122edn\u0102\u00AD n\u0102\u02C7razn\u0102\u00ADk")).isEqualTo("P\u0159edn\u00ED n\u00E1razn\u00EDk");
        assertThat(repairMojibake("MANU\u0102\u0081L TA\u0139\u02DDN\u0102\u2030")).isEqualTo("MANU\u00C1L TA\u017DN\u00C9");
        assertThat(repairMojibake("Zl\u0102\u00ADn")).isEqualTo("Zl\u00EDn");
        assertThat(repairMojibake("Opel Zafira 1.8i 103 kW 7 m\u0102\u00ADst Klima, Ta\u0139\u013En\u0102\u00A9"))
                .isEqualTo("Opel Zafira 1.8i 103 kW 7 m\u00EDst Klima, Ta\u017En\u00E9");
        assertThat(repairMojibake("Praha - v\u0102\u00BDchod")).isEqualTo("Praha - v\u00FDchod");
        assertThat(repairMojibake("Ji\u00C4\u0164\u0102\u00ADn")).isEqualTo("Ji\u010D\u00EDn");
        assertThat(repairMojibake("Renault Grand Sc\u0102\u00A9nic 1.6dC MANU\u0102\u0081L LED V\u0102\u0165H\u0139\u0098EV KAMERA SERVISKA"))
                .isEqualTo("Renault Grand Sc\u00E9nic 1.6dC MANU\u00C1L LED V\u00DDH\u0158EV KAMERA SERVISKA");
        assertThat(repairMojibake("Peugeot 4008 1.8HDI 4x4 MANU\u0102\u0081L KAMERA TA\u0139\u02DDN\u0102\u2030 V\u0102\u0165H\u0139\u0098EV"))
                .isEqualTo("Peugeot 4008 1.8HDI 4x4 MANU\u00C1L KAMERA TA\u017DN\u00C9 V\u00DDH\u0158EV");
    }

    @Test
    void flagsSuspiciousBazosModelFactsFromLogs() throws Exception {
        assertThat(suspiciousModelFactsReason(
                "Alfa Romeo Stelvio 2.2 JTDM 118kw 160ps Executive Automatic",
                "",
                425_000,
                2006
        )).isEqualTo("suspicious_model_year");

        assertThat(suspiciousModelFactsReason(
                "Giulietta 1.6 JTD,88 kW,bila, facelift",
                "",
                800_000,
                2018
        )).isEqualTo("suspicious_model_price");

        assertThat(suspiciousModelFactsReason(
                "2017 ALFA ROMEO STELVIO 2,2 JTD Q4 154 kW - 4x4 nová STK",
                "",
                385_000,
                2017
        )).isNull();
    }

    private String extractFuelType(String text) throws Exception {
        Method method = BazosParser.class.getDeclaredMethod("extractFuelType", String.class);
        method.setAccessible(true);
        return (String) method.invoke(parser, text);
    }

    private String extractBrand(String title, String text) throws Exception {
        Method method = BazosParser.class.getDeclaredMethod("extractBrand", String.class, String.class);
        method.setAccessible(true);
        return (String) method.invoke(parser, title, text);
    }

    private String extractCarType(String title, String text, String url) throws Exception {
        Method method = BazosParser.class.getDeclaredMethod("extractCarType", String.class, String.class, String.class);
        method.setAccessible(true);
        return (String) method.invoke(parser, title, text, url);
    }

    private String extractTransmission(String text) throws Exception {
        Method method = BazosParser.class.getDeclaredMethod("extractTransmission", String.class);
        method.setAccessible(true);
        return (String) method.invoke(parser, text);
    }

    private boolean looksLikelyFalseAutomatic(String title, String transmission) throws Exception {
        Method method = BazosParser.class.getDeclaredMethod("looksLikelyFalseAutomatic", String.class, String.class);
        method.setAccessible(true);
        return (boolean) method.invoke(parser, title, transmission);
    }

    private boolean looksLikelyFalseManual(String title, String transmission) throws Exception {
        Method method = BazosParser.class.getDeclaredMethod("looksLikelyFalseManual", String.class, String.class);
        method.setAccessible(true);
        return (boolean) method.invoke(parser, title, transmission);
    }

    private boolean looksAutomaticHybridTitle(String title, String fuelType) throws Exception {
        Method method = BazosParser.class.getDeclaredMethod("looksAutomaticHybridTitle", String.class, String.class);
        method.setAccessible(true);
        return (boolean) method.invoke(parser, title, fuelType);
    }

    private String correctLikelyNoisyFuel(String title, String fuelType) throws Exception {
        Method method = BazosParser.class.getDeclaredMethod("correctLikelyNoisyFuel", String.class, String.class);
        method.setAccessible(true);
        return (String) method.invoke(parser, title, fuelType);
    }

    private String correctLikelyFalseElectricFuel(String title, String fuelType) throws Exception {
        Method method = BazosParser.class.getDeclaredMethod("correctLikelyFalseElectricFuel", String.class, String.class);
        method.setAccessible(true);
        return (String) method.invoke(parser, title, fuelType);
    }

    private String preferExplicitTitleFuelType(String title, String fuelType) throws Exception {
        Method method = BazosParser.class.getDeclaredMethod("preferExplicitTitleFuelType", String.class, String.class);
        method.setAccessible(true);
        return (String) method.invoke(parser, title, fuelType);
    }

    private Integer extractMileage(String title, String text) throws Exception {
        Method method = BazosParser.class.getDeclaredMethod("extractMileage", String.class, String.class);
        method.setAccessible(true);
        return (Integer) method.invoke(parser, title, text);
    }

    private Integer extractYear(String title, String text) throws Exception {
        Method method = BazosParser.class.getDeclaredMethod("extractYear", String.class, String.class);
        method.setAccessible(true);
        return (Integer) method.invoke(parser, title, text);
    }

    private String repairMojibake(String value) throws Exception {
        Method method = BazosParser.class.getDeclaredMethod("repairMojibake", String.class);
        method.setAccessible(true);
        return (String) method.invoke(parser, value);
    }

    private String suspiciousModelFactsReason(String title, String text, Integer priceValue, Integer year) throws Exception {
        Method method = BazosParser.class.getDeclaredMethod(
                "suspiciousModelFactsReason",
                String.class,
                String.class,
                Integer.class,
                Integer.class
        );
        method.setAccessible(true);
        return (String) method.invoke(parser, title, text, priceValue, year);
    }

    private boolean looksSuspiciousListing(String title, String text) throws Exception {
        Method method = BazosParser.class.getDeclaredMethod("looksSuspiciousListing", String.class, String.class);
        method.setAccessible(true);
        return (boolean) method.invoke(parser, title, text);
    }

    private boolean looksNonCarListing(String title, String text, String url, String analysisText) throws Exception {
        Method method = BazosParser.class.getDeclaredMethod("looksNonCarListing", String.class, String.class, String.class, String.class);
        method.setAccessible(true);
        return (boolean) method.invoke(parser, title, text, url, analysisText);
    }

    private boolean looksTyreOrWheelListing(String title, String text, String analysisText) throws Exception {
        Method method = BazosParser.class.getDeclaredMethod("looksTyreOrWheelListing", String.class, String.class, String.class);
        method.setAccessible(true);
        return (boolean) method.invoke(parser, title, text, analysisText);
    }

    private boolean looksTitleUrlMismatch(String title, String url) throws Exception {
        Method method = BazosParser.class.getDeclaredMethod("looksTitleUrlMismatch", String.class, String.class);
        method.setAccessible(true);
        return (boolean) method.invoke(parser, title, url);
    }

    private boolean looksBrandMismatch(String title, String url) throws Exception {
        Method method = BazosParser.class.getDeclaredMethod("looksBrandMismatch", String.class, String.class);
        method.setAccessible(true);
        return (boolean) method.invoke(parser, title, url);
    }

    private boolean looksModelUrlMismatch(String title, String url) throws Exception {
        Method method = BazosParser.class.getDeclaredMethod("looksModelUrlMismatch", String.class, String.class);
        method.setAccessible(true);
        return (boolean) method.invoke(parser, title, url);
    }

    private boolean looksBrokenOrForPartsListing(String title, String text) throws Exception {
        Method method = BazosParser.class.getDeclaredMethod("looksBrokenOrForPartsListing", String.class, String.class);
        method.setAccessible(true);
        return (boolean) method.invoke(parser, title, text);
    }

    private boolean looksCommercialVehicle(String title, String text, String url) throws Exception {
        Method method = BazosParser.class.getDeclaredMethod("looksCommercialVehicle", String.class, String.class, String.class);
        method.setAccessible(true);
        return (boolean) method.invoke(parser, title, text, url);
    }

    private boolean isAccessBlocked(Exception exception) throws Exception {
        Method method = BazosParser.class.getDeclaredMethod("isAccessBlocked", Exception.class);
        method.setAccessible(true);
        return (boolean) method.invoke(parser, exception);
    }

    private Object inferTitleProfile(String title, String url) throws Exception {
        Method method = BazosParser.class.getDeclaredMethod("inferTitleProfile", String.class, String.class);
        method.setAccessible(true);
        return method.invoke(parser, title, url);
    }

    private String titleProfileValue(Object profile, String methodName) throws Exception {
        Method method = profile.getClass().getDeclaredMethod(methodName);
        method.setAccessible(true);
        return (String) method.invoke(profile);
    }

    private boolean titleProfileFlag(Object profile, String methodName) throws Exception {
        Method method = profile.getClass().getDeclaredMethod(methodName);
        method.setAccessible(true);
        return (boolean) method.invoke(profile);
    }
}
