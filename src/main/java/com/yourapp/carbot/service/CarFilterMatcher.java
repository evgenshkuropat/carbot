package com.yourapp.carbot.service;

import com.yourapp.carbot.entity.CarEntity;
import com.yourapp.carbot.entity.UserFilterEntity;
import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.util.Locale;

@Component
public class CarFilterMatcher {


    public boolean matches(CarEntity car, UserFilterEntity filter) {
        return check(car, filter).result();
    }

    public FilterCheckResult check(CarEntity car, UserFilterEntity filter) {
        if (car == null) {
            return new FilterCheckResult(false, false, false, false, false, false, false, false, false, false);
        }

        if (looksTipCarsTitleUrlBrandMismatch(car)) {
            return new FilterCheckResult(false, false, false, false, false, false, false, false, false, false);
        }

        if (filter == null) {
            return new FilterCheckResult(true, true, true, true, true, true, true, true, true, true);
        }

        boolean carTypeOk = matchesCarType(car, filter);
        boolean brandOk = matchesBrand(car, filter);
        boolean modelOk = matchesModelQuery(car, filter);
        boolean maxPriceOk = matchesMaxPrice(car, filter);
        boolean locationOk = matchesLocation(car, filter);
        boolean mileageOk = matchesMaxMileage(car, filter);
        boolean fuelTypeOk = matchesFuelType(car, filter);
        boolean transmissionOk = matchesTransmission(car, filter);
        boolean yearOk = matchesYearFrom(car, filter);

        boolean result = carTypeOk
                && brandOk
                && modelOk
                && maxPriceOk
                && locationOk
                && mileageOk
                && fuelTypeOk
                && transmissionOk
                && yearOk;

        return new FilterCheckResult(
                result,
                carTypeOk,
                brandOk,
                modelOk,
                maxPriceOk,
                locationOk,
                mileageOk,
                fuelTypeOk,
                transmissionOk,
                yearOk
        );
    }

    private boolean matchesCarType(CarEntity car, UserFilterEntity filter) {
        String filterTypes = filter.getCarType();

        if (isBlank(filterTypes) || "ANY".equalsIgnoreCase(filterTypes.trim())) {
            return true;
        }

        String storedType = normalizeToken(car.getCarType());
        String modelType = CarBodyType.modelOverride(car.getTitle());
        String detectedType = modelType == null ? detectCarTypeFromTitle(car.getTitle()) : modelType;

        if (modelType != null || isBlank(storedType)) {
            storedType = detectedType;
        } else if (!isBlank(detectedType) && shouldPreferDetectedCarType(storedType, detectedType, car.getTitle())) {
            storedType = detectedType;
        }

        if (storedType == null || storedType.isBlank()) {
            return false;
        }

        for (String rawType : filterTypes.split(",")) {
            String wanted = normalizeToken(rawType);

            if (wanted != null && !wanted.isBlank() && storedType.equals(wanted)) {
                return true;
            }
        }

        return false;
    }

    private boolean shouldPreferDetectedCarType(String storedType, String detectedType, String rawTitle) {
        if (isBlank(detectedType)) {
            return false;
        }
        if (isBlank(storedType)) {
            return true;
        }
        if (storedType.equals(detectedType)) {
            return false;
        }

        return switch (detectedType) {
            case "SUV" -> storedType.equals("HATCHBACK") || storedType.equals("SEDAN");
            case "MINIVAN" -> storedType.equals("HATCHBACK") || storedType.equals("SEDAN") || storedType.equals("WAGON");
            case "HATCHBACK" -> storedType.equals("MINIVAN")
                    || (storedType.equals("WAGON") && containsAny(" " + normalizeText(rawTitle) + " ", " TWINGO "));
            case "SEDAN" -> storedType.equals("HATCHBACK");
            default -> false;
        };
    }

    private String detectCarTypeFromTitle(String rawTitle) {
        String title = " " + normalizeText(rawTitle) + " ";

        // ВАЖНО: SUV раньше MINIVAN/WAGON/SEDAN
        if (containsAny(title, " YARIS CROSS ", " COROLLA CROSS ")) {
            return "SUV";
        }

        if (containsAny(title, " PROACE VERSO ", " PROACE CITY VERSO ")) {
            return "MINIVAN";
        }

        if (containsAny(title,
                " COROLLA TS ",
                " COROLLA TOURING ",
                " COROLLA KOMBI ",
                " COROLLA COMBI ",
                " COROLLA WAGON ",
                " AVENSIS KOMBI ",
                " AVENSIS COMBI ",
                " AVENSIS WAGON ")) {
            return "WAGON";
        }

        if (containsAny(title, " YARIS ", " AYGO ", " AYGO X ", " AURIS ")) {
            return "HATCHBACK";
        }

        if (containsAny(title, " COROLLA ", " AVENSIS ")) {
            return "SEDAN";
        }

        if (containsAny(title,
                " SUV ",
                " CROSSOVER ",
                " YETI ",
                " KAMIQ ",
                " KAROQ ",
                " KODIAQ ",
                " T-ROC ",
                " TROC ",
                " TIGUAN ",
                " TOUAREG ",
                " QASHQAI ",
                " JUKE ",
                " X-TRAIL ",
                " FORMENTOR ",
                " ATECA ",
                " ARONA ",
                " KUGA ",
                " PUMA ",
                " ECOSPORT ",
                " X1 ",
                " X2 ",
                " X3 ",
                " X4 ",
                " X5 ",
                " X6 ",
                " X7 ",
                " GLA ",
                " GLB ",
                " GLC ",
                " GLE ",
                " GLS ",
                " Q2 ",
                " Q3 ",
                " AUDI Q4 ",
                " Q4 E-TRON ",
                " Q4 ETRON ",
                " Q5 ",
                " Q7 ",
                " Q8 ",
                " XC40 ",
                " XC60 ",
                " XC90 ",
                " EX30 ",
                " EX40 ",
                " EX90 ",
                " CAPTUR ",
                " AUSTRAL ",
                " RAFALE ",
                " SPORTAGE ",
                " SORENTO ",
                " STONIC ",
                " TUCSON ",
                " SANTA FE ",
                " KONA ",
                " IX35 ",
                " DUSTER ",
                " KOLEOS ",
                " KADJAR ",
                " CR-V ",
                " HR-V ",
                " RAV4 ",
                " C-HR ",
                " CHR ",
                " CX-3 ",
                " CX3 ",
                " CX-5 ",
                " CX5 ",
                " C5 AIRCROSS ",
                " EVOQUE ",
                " TARRACO ",
                " MACAN ",
                " CAYENNE ",
                " UX ",
                " NX ",
                " RX ",
                " ENYAQ ",
                " ID.4 ",
                " ID.5 ",
                " EVOQUE ",
                " VELAR ",
                " RANGE ROVER ",
                " DISCOVERY SPORT ",
                " DEFENDER ",
                " EV6 ")) {
            return "SUV";
        }

        if (containsAny(title,
                " MINIVAN ",
                " MPV ",
                " CADDY ",
                " TOURAN ",
                " SHARAN ",
                " ALHAMBRA ",
                " SCENIC ",
                " ESPACE ",
                " C8 ",
                " BERLINGO ",
                " RIFTER ",
                " PARTNER ",
                " PARTNER TEPEE ",
                " ZAFIRA ",
                " MERIVA ",
                " B-MAX ",
                " S-MAX ",
                " GALAXY ",
                " ROOMSTER ",
                " LODGY ",
                " VERSO ",
                " C-MAX ",
                " GRAND C-MAX ",
                " TOURNEO COURIER ",
                " TOURNEO CONNECT ",
                " DOBLO ",
                " COMBO ",
                " VANEO ",
                " DOKKER ",
                " B180 ",
                " B 180 ",
                " B200 ",
                " B 200 ",
                " TRIDY R ",
                " GRAND VOYAGER ",
                " VOYAGER ")) {
            return "MINIVAN";
        }

        if (containsAny(title,
                " KOMBI ",
                " COMBI ",
                " WAGON ",
                " VARIANT ",
                " TOURING ",
                " AVANT ",
                " ESTATE ",
                " GRANDTOUR ",
                " GRAND TOUR ",
                " SPORTS TOURER ",
                " SPORTSWAGON ",
                " SPORTWAGON ",
                " CARAVAN ",
                " SHOOTING BRAKE ",
                " ALLTRACK ",
                " SCOUT ",
                " SW ",
                " V50 ",
                " V60 ",
                " V70 ",
                " V90 ",
                " A4 AVANT ",
                " A6 AVANT ",
                " OCTAVIA COMBI ",
                " SUPERB COMBI ")) {
            return "WAGON";
        }

        if (containsAny(title,
                " HATCHBACK ",
                " SPACEBACK ",
                " TWINGO ",
                " CLIO ",
                " FABIA ",
                " SCALA ",
                " POLO ",
                " GOLF ",
                " FIESTA ",
                " CORSA ",
                " I20 ",
                " I30 ",
                " CEED ",
                " MAZDA 3 ",
                " V40 ",
                " CIVIC ",
                " MEGANE ",
                " C2 ",
                " C3 ",
                " XSARA ",
                " AGILA ",
                " 207 ",
                " 208 ",
                " FIAT 500 ",
                " CITIGO ",
                " SANDERO ",
                " RIO ",
                " SWIFT ",
                " TRIDY A ",
                " TRIDY-A ",
                " A-CLASS ")) {
            return "HATCHBACK";
        }

        if (containsAny(title,
                " SEDAN ",
                " LIMOUSINE ",
                " LIMUZINA ",
                " LIFTBACK ",
                " FASTBACK ",
                " SALOON ",
                " PASSAT ",
                " OCTAVIA ",
                " SUPERB ",
                " ARTEON ",
                " MODEL 3 ",
                " MODEL S ",
                " RADA 7 ",
                " TRIDY S ",
                " S-CLASS ",
                " CLA ",
                " C 250 ",
                " C250 ",
                " S 320 ",
                " S 350 ",
                " 350D ",
                " 750D ",
                " S90 ")) {
            return "SEDAN";
        }

        if (containsAny(title,
                " PICKUP ",
                " PICK-UP ",
                " RANGER ",
                " HILUX ",
                " AMAROK ",
                " NAVARA ",
                " L200 ",
                " GLADIATOR ",
                " DODGE RAM ",
                " RAM 1500 ",
                " RAM 2500 ")) {
            return "PICKUP";
        }

        if (containsAny(title,
                " COUPE ",
                " GRAN COUPE ",
                " MUSTANG ",
                " AMG GT ",
                " SUPRA ",
                " BRZ ",
                " GT86 ",
                " GR86 ",
                " 370Z ",
                " 350Z ",
                " RC F ",
                " TT COUPE ",
                " R8 ")) {
            return "COUPE";
        }

        if (containsAny(title,
                " CABRIO ",
                " KABRIOLET ",
                " EOS ",
                " CABRIOLET ",
                " KABRIO ",
                " ROADSTER ",
                " SPYDER ",
                " SPIDER ",
                " CONVERTIBLE ",
                " MX-5 ",
                " Z4 ",
                " SLK ",
                " BOXSTER ")) {
            return "CABRIO";
        }

        return null;
    }

    private boolean matchesBrand(CarEntity car, UserFilterEntity filter) {
        String filterBrands = filter.getBrand();

        if (isBlank(filterBrands) || "ANY".equalsIgnoreCase(filterBrands.trim())) {
            return true;
        }

        String title = " " + normalizeText(car.getTitle()) + " ";
        String carBrand = normalizeToken(car.getBrand());

        for (String rawBrand : filterBrands.split(",")) {
            String brand = normalizeToken(rawBrand);

            if (brand.isBlank()) {
                continue;
            }

            if (brand.equals("ROVER") || carBrand.equals("ROVER")) {
                if (carBrand.equals(brand)) return true;
                continue;
            }
            if (!carBrand.isBlank() && (carBrand.equals(brand) || carBrand.contains(brand) || brand.contains(carBrand))) {
                return true;
            }

            if (brand.equals("SKODA")) {
                if (containsAny(title, " SKODA ", " OCTAVIA ", " SUPERB ", " FABIA ", " RAPID ", " KODIAQ ", " KAROQ ", " KAMIQ ", " YETI ", " ENYAQ ")) {
                    return true;
                }
                continue;
            }

            if (brand.equals("VOLKSWAGEN")) {
                if (containsAny(title, " VOLKSWAGEN ", " VW ", " GOLF ", " PASSAT ", " TIGUAN ", " TOUAREG ", " POLO ", " T-ROC ", " TROC ", " BORA ")) {
                    return true;
                }
                continue;
            }

            if (brand.equals("MERCEDES")) {
                if (containsAny(title, " MERCEDES ", " BENZ ", " GLA ", " GLB ", " GLC ", " GLE ", " GLS ", " TRIDY A ", " C-KLASA ", " E-KLASA ")) {
                    return true;
                }
                continue;
            }

            if (brand.equals("LAND_ROVER")) {
                if (containsAny(title, " LAND ROVER ", " RANGE ROVER ", " DEFENDER ", " DISCOVERY ", " EVOQUE ", " VELAR ")) {
                    return true;
                }
                continue;
            }

            if (brand.equals("CITROEN")) {
                if (containsAny(title, " CITROEN ", " C2 ", " C3 ", " C4 ", " C5 ", " XSARA ", " BERLINGO ")) {
                    return true;
                }
                continue;
            }

            if (brand.equals("ALFA_ROMEO")) {
                if (containsAny(title, " ALFA ROMEO ", " GIULIETTA ", " GIULIA ", " STELVIO ", " MITO ", " 156 ", " 159 ")) {
                    return true;
                }
                continue;
            }

            if (brand.equals("RENAULT")) {
                if (containsAny(title, " RENAULT ", " CLIO ", " MEGANE ", " SCENIC ",
                        " GRAND SCENIC ", " LAGUNA ", " KANGOO ", " CAPTUR ",
                        " AUSTRAL ", " RAFALE ", " KOLEOS ", " KADJAR ",
                        " TALISMAN ", " FLUENCE ", " LATITUDE ", " SYMBOL ",
                        " TWINGO ", " ZOE ", " DUSTER ", " SANDERO ", " LOGAN ")) {
                    return true;
                }
                continue;
            }

            if (title.contains(" " + brand + " ")) {
                return true;
            }
        }

        return false;
    }

    private boolean matchesModelQuery(CarEntity car, UserFilterEntity filter) {
        String query = normalizeModelText(filter.getModelQuery());

        if (query.isBlank()) {
            return true;
        }

        String haystack = normalizeModelText(
                nullToEmpty(car.getTitle()) + " " +
                        nullToEmpty(car.getBrand())
        );

        if (haystack.isBlank()) {
            return false;
        }

        String compactQuery = query.replace(" ", "");
        String compactHaystack = haystack.replace(" ", "");

        if (!compactQuery.isBlank() && compactHaystack.contains(compactQuery)) {
            return true;
        }

        boolean hasMeaningfulToken = false;

        for (String token : query.split("\\s+")) {
            if (token.isBlank()) {
                continue;
            }

            boolean meaningful = token.length() >= 2 || token.chars().allMatch(Character::isDigit);
            if (!meaningful) {
                continue;
            }

            hasMeaningfulToken = true;
            if (!containsToken(haystack, token)) {
                return false;
            }
        }

        return hasMeaningfulToken;
    }

    private boolean matchesMaxPrice(CarEntity car, UserFilterEntity filter) {
        Integer maxPrice = filter.getMaxPrice();
        Integer priceValue = car.getPriceValue();

        if (maxPrice == null) {
            return true;
        }

        if (priceValue == null) {
            return false;
        }

        return priceValue <= maxPrice;
    }

    private boolean matchesLocation(CarEntity car, UserFilterEntity filter) {
        String filterLocation = filter.getLocation();

        if (isBlank(filterLocation) || "ANY".equalsIgnoreCase(filterLocation.trim())) {
            return true;
        }

        String carLocation = normalizeLocation(car.getLocation());
        String wanted = normalizeLocation(filterLocation);

        // ВАЖНО:
        // если пользователь выбрал регион, а у машины нет локации —
        // такую машину НЕ пропускаем
        if (carLocation.isBlank()) {
            return false;
        }

        if (carLocation.equals(wanted)) {
            return true;
        }

        if (carLocation.contains(wanted) || wanted.contains(carLocation)) {
            return true;
        }

        return sameRegionFamily(carLocation, wanted);
    }

    private boolean sameRegionFamily(String a, String b) {
        if (a.isBlank() || b.isBlank()) {
            return false;
        }

        return (a.contains("PRAHA") && b.contains("PRAHA"))
                || (a.contains("BRNO") && b.contains("JIHOMORAV"))
                || (b.contains("BRNO") && a.contains("JIHOMORAV"))
                || (a.contains("OSTRAVA") && b.contains("MORAVSKOSLEZ"))
                || (b.contains("OSTRAVA") && a.contains("MORAVSKOSLEZ"))
                || (a.contains("PLZEN") && b.contains("PLZENSK"))
                || (b.contains("PLZEN") && a.contains("PLZENSK"))
                || (a.contains("LIBEREC") && b.contains("LIBERECK"))
                || (b.contains("LIBEREC") && a.contains("LIBERECK"))
                || (a.contains("OLOMOUC") && b.contains("OLOMOUCK"))
                || (b.contains("OLOMOUC") && a.contains("OLOMOUCK"))
                || (a.contains("PARDUBICE") && b.contains("PARDUBICK"))
                || (b.contains("PARDUBICE") && a.contains("PARDUBICK"))
                || (a.contains("HRADEC KRALOVE") && b.contains("KRALOVEHRADECK"))
                || (b.contains("HRADEC KRALOVE") && a.contains("KRALOVEHRADECK"))
                || (a.contains("USTI NAD LABEM") && b.contains("USTECK"))
                || (b.contains("USTI NAD LABEM") && a.contains("USTECK"))
                || (a.contains("ZLIN") && b.contains("ZLINSK"))
                || (b.contains("ZLIN") && a.contains("ZLINSK"))
                || (a.contains("JIHLAVA") && b.contains("VYSOCINA"))
                || (b.contains("JIHLAVA") && a.contains("VYSOCINA"))
                || (a.contains("KARLOVY VARY") && b.contains("KARLOVAR"))
                || (b.contains("KARLOVY VARY") && a.contains("KARLOVAR"))
                || (a.contains("CESKE BUDEJOVICE") && b.contains("JIHOCESK"))
                || (b.contains("CESKE BUDEJOVICE") && a.contains("JIHOCESK"))
                || (a.contains("KLADNO") && b.contains("STREDOCESK"))
                || (b.contains("KLADNO") && a.contains("STREDOCESK"))
                || (a.contains("MLADA BOLESLAV") && b.contains("STREDOCESK"))
                || (b.contains("MLADA BOLESLAV") && a.contains("STREDOCESK"))
                || (a.contains("KOLIN") && b.contains("STREDOCESK"))
                || (b.contains("KOLIN") && a.contains("STREDOCESK"))
                || cityBelongsToRegion(a, b)
                || cityBelongsToRegion(b, a);
    }

    private boolean cityBelongsToRegion(String city, String region) {
        if (region.contains("STREDOCESK")) {
            return containsAny(city,
                    "BENESOV", "BEROUN", "KLADNO", "KOLIN", "KUTNA HORA",
                    "MELNIK", "MLADA BOLESLAV", "NYMBURK", "PRIBRAM",
                    "RAKOVNIK", "SLANY");
        }

        if (region.contains("USTECK")) {
            return containsAny(city,
                    "USTI NAD LABEM", "MOST", "TEPLICE", "CHOMUTOV",
                    "DECIN", "LITOMERICE", "LOUNY", "RUMBURK");
        }

        if (region.contains("KRALOVEHRADECK")) {
            return containsAny(city,
                    "HRADEC KRALOVE", "NACHOD", "TRUTNOV", "JICIN",
                    "RYCHNOV NAD KNEZNOU", "DVUR KRALOVE");
        }

        if (region.contains("JIHOMORAV")) {
            return containsAny(city,
                    "BRNO", "BLANSKO", "BRECLAV", "HODONIN",
                    "VYSKOV", "ZNOJMO");
        }

        if (region.contains("MORAVSKOSLEZ")) {
            return containsAny(city,
                    "OSTRAVA", "OPAVA", "KARVINA", "FRYDEK MISTEK",
                    "NOVY JICIN", "BRUNTAL", "HAVIROV", "TRINEC");
        }

        if (region.contains("PLZENSK")) {
            return containsAny(city,
                    "PLZEN", "DOMAZLICE", "KLATOVY", "ROKYCANY",
                    "TACHOV");
        }

        if (region.contains("JIHOCESK")) {
            return containsAny(city,
                    "CESKE BUDEJOVICE", "CESKY KRUMLOV", "JINDRICHUV HRADEC",
                    "PISEK", "PRACHATICE", "STRAKONICE", "TABOR");
        }

        if (region.contains("LIBERECK")) {
            return containsAny(city,
                    "LIBEREC", "CESKA LIPA", "JABLONEC NAD NISOU",
                    "SEMILY", "TURNOV");
        }

        if (region.contains("OLOMOUCK")) {
            return containsAny(city,
                    "OLOMOUC", "PROSTEJOV", "PREROV", "SUMPERK", "JESENIK");
        }

        if (region.contains("PARDUBICK")) {
            return containsAny(city,
                    "PARDUBICE", "CHRUDIM", "SVITAVY", "USTI NAD ORLICI");
        }

        if (region.contains("ZLINSK")) {
            return containsAny(city,
                    "ZLIN", "KROMERIZ", "UHERSKE HRADISTE", "VSETIN");
        }

        if (region.contains("VYSOCINA")) {
            return containsAny(city,
                    "JIHLAVA", "HAVLICKUV BROD", "PELHRIMOV",
                    "TREBIC", "ZDAR NAD SAZAVOU");
        }

        if (region.contains("KARLOVAR")) {
            return containsAny(city,
                    "KARLOVY VARY", "CHEB", "SOKOLOV");
        }

        return false;
    }

    private boolean matchesMaxMileage(CarEntity car, UserFilterEntity filter) {
        Integer maxMileage = filter.getMaxMileage();

        if (maxMileage == null) {
            return true;
        }

        Integer carMileage = car.getMileage();

        if (carMileage == null) {
            return false;
        }

        return carMileage <= maxMileage;
    }

    private boolean matchesFuelType(CarEntity car, UserFilterEntity filter) {
        String wantedFuelType = filter.getFuelType();

        if (isBlank(wantedFuelType) || "ANY".equalsIgnoreCase(wantedFuelType.trim())) {
            return true;
        }

        String carFuelType = normalizeToken(car.getFuelType());
        String wanted = normalizeToken(wantedFuelType);
        String title = " " + normalizeText(car.getTitle()) + " ";

        if (carFuelType.isBlank()) {

            if ("DIESEL".equals(wanted) && containsAny(title,
                    " TDI ", " DCI ", " HDI ", " CDI ",
                    " CRDI ", " TDCI ", " BLUEHDI ",
                    " MULTIJET ", " DIESEL ", " NAFTA ")) {
                return true;
            }

            if ("PETROL".equals(wanted) && containsAny(title,
                    " TSI ", " TFSI ", " MPI ", " TCE ",
                    " ECOBOOST ", " FSI ", " BENZIN ")) {
                return true;
            }

            if ("ELECTRIC".equals(wanted) && containsAny(title,
                    " ELECTRIC ", " ELEKTRO ", " EV ",
                    " BEV ", " KWH ")) {
                return true;
            }

            if ("HYBRID".equals(wanted) && containsAny(title,
                    " HYBRID ", " HEV ", " MHEV ",
                    " PHEV ", " PLUG-IN ")) {
                return true;
            }

            if ("LPG".equals(wanted) && containsAny(title, " LPG ")) {
                return true;
            }

            if ("CNG".equals(wanted) && containsAny(title, " CNG ")) {
                return true;
            }

            return false;
        }

        if (carFuelType.equals(wanted)
                || carFuelType.contains(wanted)
                || wanted.contains(carFuelType)) {
            return true;
        }

        if ("HYBRID".equals(wanted) && "PLUGIN_HYBRID".equals(carFuelType)) {
            return true;
        }

        return false;
    }

    private boolean matchesTransmission(CarEntity car, UserFilterEntity filter) {
        String wantedTransmission = filter.getTransmission();

        if (isBlank(wantedTransmission) || "ANY".equalsIgnoreCase(wantedTransmission.trim())) {
            return true;
        }

        String carTransmission = normalizeToken(car.getTransmission());
        String wanted = normalizeToken(wantedTransmission);
        String fuelType = normalizeToken(car.getFuelType());
        String title = " " + TransmissionText.withoutEquipment(normalizeText(car.getTitle())) + " ";

        if ("AUTOMATIC".equals(wanted)) {
            if ("ELECTRIC".equals(fuelType)) {
                return true;
            }

            if (!carTransmission.isBlank()) {
                return "AUTOMATIC".equals(carTransmission);
            }

            return containsAny(title,
                    " DSG ",
                    " AUTOMAT ",
                    " AUTOMATIC ",
                    " AUT ",
                    " A/T ",
                    " AT ",
                    " CVT ",
                    " E-CVT ",
                    " ECVT ",
                    " TIPTRONIC ",
                    " S TRONIC ",
                    " STRONIC ",
                    " POWERSHIFT ",
                    " 7G-TRONIC ",
                    " 9G-TRONIC ",
                    " XTRONIC ",
                    " X-TRONIC ");
        }

        if ("MANUAL".equals(wanted)) {
            if (!carTransmission.isBlank()) {
                return "MANUAL".equals(carTransmission);
            }

            return containsAny(title,
                    " MANUAL ",
                    " MANUALNI ",
                    " MANUALNI PREVODOVKA ",
                    " MAN ",
                    " 5MT ",
                    " 6MT ",
                    " 5Q ",
                    " 6Q ");
        }

        if (carTransmission.isBlank()) {
            return true; // unknown transmission не отбрасываем
        }

        return carTransmission.equals(wanted);
    }

    private boolean matchesYearFrom(CarEntity car, UserFilterEntity filter) {
        Integer yearFrom = filter.getYearFrom();

        if (yearFrom == null) {
            return true;
        }

        Integer carYear = car.getYear();

        if (carYear == null) {
            return false;
        }

        return carYear >= yearFrom;
    }

    private String normalizeLocation(String value) {
        String normalized = normalizeText(value);

        normalized = normalized
                .replace("HLAVNI MESTO ", "")
                .replace("HLAVNI MESTO PRAHA", "PRAHA")
                .replace("KRAJ", "")
                .replace("OKRES", "")
                .replace("CESKA REPUBLIKA", "")
                .replaceAll("\\b\\d{3}\\s?\\d{2}\\b", "")
                .replaceAll("\\s+", " ")
                .trim();

        if (normalized.equals("PRAHA")) return "PRAHA";
        if (normalized.startsWith("PRAHA ")) return "PRAHA";
        if (normalized.equals("BRNO-MESTO")) return "BRNO";
        if (normalized.equals("BRNO VENKOV")) return "BRNO";
        if (normalized.equals("TEPLICE CITRO")) return "TEPLICE";

        return normalized;
    }

    private String normalizeToken(String value) {
        return normalizeText(value)
                .replace('-', '_')
                .replace(' ', '_')
                .trim();
    }

    private String normalizeModelText(String value) {
        String normalized = normalizeText(value)
                .replaceAll("[^A-Z0-9]+", " ")
                .replaceAll("\\s+", " ")
                .trim();

        return normalized;
    }

    private boolean looksTipCarsTitleUrlBrandMismatch(CarEntity car) {
        if (car == null || !"TIPCARS".equalsIgnoreCase(car.getSource())) {
            return false;
        }

        String urlBrand = extractTipCarsUrlBrand(car.getUrl());
        String carBrand = firstNonBlank(normalizeToken(car.getBrand()), detectBrandFromTitle(car.getTitle()));

        return !urlBrand.isBlank()
                && !carBrand.isBlank()
                && !urlBrand.equals(carBrand);
    }

    private String extractTipCarsUrlBrand(String url) {
        String normalized = normalizeText(url)
                .replace('_', '-')
                .toLowerCase(Locale.ROOT);
        String marker = "tipcars.com/";
        int markerIndex = normalized.indexOf(marker);
        if (markerIndex < 0) {
            return "";
        }

        String path = normalized.substring(markerIndex + marker.length());
        int slashIndex = path.indexOf('/');
        if (slashIndex >= 0) {
            path = path.substring(0, slashIndex);
        }

        return detectBrandFromTitle(path.replace('-', ' '));
    }

    private String detectBrandFromTitle(String title) {
        String source = " " + normalizeText(title) + " ";

        if (containsAny(source, " ALFA ROMEO ", " GIULIA ", " GIULIETTA ", " STELVIO ")) return "ALFA_ROMEO";
        if (containsAny(source, " LAND ROVER ", " RANGE ROVER ", " DEFENDER ", " DISCOVERY ")) return "LAND_ROVER";
        if (containsAny(source, " MERCEDES ", " MERCEDES BENZ ", " MERCEDES-BENZ ", " BENZ ", " CLA ", " GLA ", " GLB ", " GLC ", " GLE ", " GLS ")) return "MERCEDES";
        if (containsAny(source, " VOLKSWAGEN ", " VW ", " GOLF ", " PASSAT ", " TIGUAN ", " TOUAREG ", " POLO ")) return "VOLKSWAGEN";
        if (containsAny(source, " RENAULT ", " CLIO ", " MEGANE ", " SCENIC ", " THALIA ", " FLUENCE ", " CAPTUR ", " KADJAR ", " KOLEOS ", " TWINGO ", " ZOE ")) return "RENAULT";
        if (containsAny(source, " SKODA ", " OCTAVIA ", " SUPERB ", " FABIA ", " KODIAQ ", " KAROQ ", " KAMIQ ", " YETI ", " ENYAQ ")) return "SKODA";
        if (containsAny(source, " CITROEN ", " C2 ", " C3 ", " C4 ", " C5 ", " BERLINGO ")) return "CITROEN";
        if (containsAny(source, " PEUGEOT ", " 3008 ", " 5008 ", " 208 ", " 308 ")) return "PEUGEOT";
        if (containsAny(source, " TOYOTA ", " AYGO ", " YARIS ", " COROLLA ", " RAV4 ")) return "TOYOTA";
        if (containsAny(source, " AUDI ", " A3 ", " A4 ", " A5 ", " A6 ", " Q3 ", " Q5 ", " Q7 ")) return "AUDI";
        if (containsAny(source, " BMW ", " X1 ", " X2 ", " X3 ", " X5 ", " RADA 3 ", " RADA 5 ")) return "BMW";
        if (containsAny(source, " FORD ", " FOCUS ", " FIESTA ", " KUGA ", " MONDEO ")) return "FORD";
        if (containsAny(source, " HYUNDAI ", " I10 ", " I20 ", " I30 ", " TUCSON ", " KONA ")) return "HYUNDAI";
        if (containsAny(source, " KIA ", " CEED ", " SPORTAGE ", " SORENTO ")) return "KIA";
        if (containsAny(source, " OPEL ", " ASTRA ", " CORSA ", " MOKKA ", " ZAFIRA ")) return "OPEL";
        if (containsAny(source, " MAZDA ", " CX-3 ", " CX-5 ", " CX 3 ", " CX 5 ")) return "MAZDA";
        if (containsAny(source, " HONDA ", " CIVIC ", " CR-V ", " HR-V ")) return "HONDA";
        if (containsAny(source, " VOLVO ", " XC40 ", " XC60 ", " XC90 ", " V60 ", " V90 ")) return "VOLVO";
        if (containsAny(source, " SEAT ", " IBIZA ", " LEON ", " ATECA ", " ARONA ")) return "SEAT";
        if (containsAny(source, " DACIA ", " DUSTER ", " LOGAN ", " SANDERO ", " DOKKER ", " JOGGER ")) return "DACIA";
        if (containsAny(source, " FIAT ", " PUNTO ", " 500 ", " 500L ", " 500X ")) return "FIAT";
        if (containsAny(source, " TESLA ", " MODEL 3 ", " MODEL Y ")) return "TESLA";

        return "";
    }

    private String firstNonBlank(String first, String second) {
        return !isBlank(first) ? first : second;
    }

    private String normalizeText(String value) {
        if (value == null) {
            return "";
        }

        String upper = value.trim().toUpperCase(Locale.ROOT);
        String normalized = Normalizer.normalize(upper, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "");

        return normalized.replaceAll("\\s+", " ").trim();
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private boolean containsAny(String source, String... values) {
        if (source == null || source.isBlank()) {
            return false;
        }

        for (String value : values) {
            if (value != null && !value.isBlank() && source.contains(value)) {
                return true;
            }
        }

        return false;
    }

    private boolean containsToken(String source, String token) {
        return (" " + source + " ").contains(" " + token + " ");
    }

    private String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
