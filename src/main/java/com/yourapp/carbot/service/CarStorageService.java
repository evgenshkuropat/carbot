package com.yourapp.carbot.service;

import com.yourapp.carbot.entity.CarEntity;
import com.yourapp.carbot.repository.CarRepository;
import com.yourapp.carbot.service.dto.CarDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class CarStorageService {

    private static final Logger log = LoggerFactory.getLogger(CarStorageService.class);
    private static final int INCOMPLETE_FILTER_DATA_LOG_LIMIT = 12;
    private static final Pattern SBAZAR_LISTING_URL = Pattern.compile(
            "^https?://(?:www\\.)?sbazar\\.cz/inzerat/([0-9]+)(?:[-/?#]|$)", Pattern.CASE_INSENSITIVE);

    private final CarRepository carRepository;

    private final NotificationQueue queue;

    public CarStorageService(CarRepository carRepository, NotificationQueue queue) {
        this.queue = queue;
        this.carRepository = carRepository;
    }

    public List<CarEntity> saveNewCars(List<CarDto> cars) {

        if (cars == null || cars.isEmpty()) {
            log.info("No cars to save");
            return List.of();
        }

        Set<String> incomingUrls = extractValidUrls(cars);

        if (incomingUrls.isEmpty()) {
            log.info("No valid URLs found in incoming cars");
            return List.of();
        }

        List<CarEntity> existingCars = carRepository.findByUrlIn(incomingUrls);

        Map<String, CarEntity> existingByUrl = new HashMap<>();
        for (CarEntity car : existingCars) {
            if (car != null && car.getUrl() != null) {
                existingByUrl.put(car.getUrl(), car);
            }
        }
        Map<String, CarEntity> existingBySbazarId = new HashMap<>();
        for (CarEntity car : existingByUrl.values()) {
            if ("SBAZAR".equals(car.getSource())) {
                String listingId = sbazarListingId(car.getUrl());
                if (listingId != null) existingBySbazarId.putIfAbsent(listingId, car);
            }
        }
        Set<String> unmatchedSbazarIds = new HashSet<>();
        for (CarDto car : cars) {
            if (car != null && "SBAZAR".equals(clean(car.getSource()))) {
                String listingId = sbazarListingId(clean(car.getUrl()));
                if (listingId != null && !existingBySbazarId.containsKey(listingId)) {
                    unmatchedSbazarIds.add(listingId);
                }
            }
        }
        if (!unmatchedSbazarIds.isEmpty()) {
            for (CarEntity car : carRepository.findSbazarListingsByExternalId(unmatchedSbazarIds)) {
                existingBySbazarId.putIfAbsent(sbazarListingId(car.getUrl()), car);
                existingByUrl.putIfAbsent(car.getUrl(), car);
            }
        }

        int alreadyExistingCount = existingByUrl.size();
        int invalidCount = 0;
        int updatedCount = 0;
        Map<String, Integer> invalidBySource = new LinkedHashMap<>();

        List<CarEntity> savedNewCars = new ArrayList<>();

        for (CarDto car : cars) {

            if (car == null) {
                invalidCount++;
                log.warn("STORAGE SKIP reason=null_car");
                continue;
            }

            normalizeIncoming(car);

            String url = clean(car.getUrl());
            Integer priceValue = extractPriceValue(car.getPrice());

            if (!isValidForSave(car, priceValue)) {
                invalidCount++;
                invalidBySource.merge(safe(car.getSource()), 1, Integer::sum);
                log.warn("STORAGE SKIP reason=invalid_car source={} title={} url={}",
                        safe(car.getSource()),
                        safe(car.getTitle()),
                        safe(url));
                continue;
            }

            String sbazarId = "SBAZAR".equals(car.getSource()) ? sbazarListingId(url) : null;
            CarEntity existing = existingByUrl.get(url);
            if (existing == null && sbazarId != null) {
                existing = existingBySbazarId.get(sbazarId);
            }

            if (existing != null) {
                boolean changed = enrichExisting(existing, car, priceValue);
                changed |= existing.confirmImportedListing();

                if (changed) {
                    try {
                        CarEntity updated = carRepository.save(existing);
                        updatedCount++;

                        log.debug("STORAGE UPDATED source={} title={} url={}",
                                safe(updated.getSource()),
                                safe(updated.getTitle()),
                                safe(updated.getUrl()));
                    } catch (Exception e) {
                        log.error("Failed to update existing car. url={}", url, e);
                    }
                }

                continue;
            }

            try {
                CarEntity entity = toEntity(car, priceValue);
                CarEntity saved = queue.insert(entity);

                savedNewCars.add(saved);
                existingByUrl.put(url, saved);
                if (sbazarId != null) existingBySbazarId.put(sbazarId, saved);

                log.debug("STORAGE SAVED source={} title={} url={}",
                        safe(saved.getSource()),
                        safe(saved.getTitle()),
                        safe(saved.getUrl()));

            } catch (DataIntegrityViolationException e) {
                log.warn("Car already saved concurrently. url={}", url);

            } catch (Exception e) {
                log.error("Failed to save car. url={}", url, e);
            }
        }

        log.info("Incoming cars={}, already existing={}, invalid={}, updated={}, newly saved={}",
                cars.size(),
                alreadyExistingCount,
                invalidCount,
                updatedCount,
                savedNewCars.size()
        );
        invalidBySource.forEach((source, count) ->
                log.info("STORAGE source={} invalid_skipped={}", source, count));
        logIncompleteFilterData(savedNewCars);

        return savedNewCars;
    }

    private void logIncompleteFilterData(List<CarEntity> savedCars) {
        Map<String, List<CarEntity>> carsBySource = new TreeMap<>();
        for (CarEntity car : savedCars) {
            String source = clean(car.getSource());
            carsBySource.computeIfAbsent(source == null ? "UNKNOWN" : source, ignored -> new ArrayList<>()).add(car);
        }
        carsBySource.forEach((source, cars) -> {
            Map<String, Integer> missingByField = new TreeMap<>();
            int incomplete = 0;
            for (CarEntity car : cars) {
                List<String> missing = missingFilterFields(car);
                if (!missing.isEmpty()) {
                    incomplete++;
                    missing.forEach(field -> missingByField.merge(field, 1, Integer::sum));
                }
            }
            log.info("FILTER_COMPLETENESS source={} new_cars={} incomplete={} missing_by_field={}",
                    source, cars.size(), incomplete, missingByField);
        });

        List<CarEntity> incompleteCars = savedCars.stream()
                .filter(this::hasIncompleteFilterData)
                .toList();

        if (incompleteCars.isEmpty()) {
            return;
        }

        log.info("STORAGE incomplete_filter_data count={} sampled={}",
                incompleteCars.size(), Math.min(incompleteCars.size(), INCOMPLETE_FILTER_DATA_LOG_LIMIT));

        incompleteCars.stream()
                .limit(INCOMPLETE_FILTER_DATA_LOG_LIMIT)
                .forEach(car -> log.info(
                        "STORAGE incomplete_filter_data source={} missing={} title={} brand={} carType={} fuelType={} transmission={} year={} mileage={} location={} url={}",
                        safe(car.getSource()),
                        missingFilterFields(car),
                        safe(car.getTitle()),
                        safe(car.getBrand()),
                        safe(car.getCarType()),
                        safe(car.getFuelType()),
                        safe(car.getTransmission()),
                        car.getYear(),
                        car.getMileage(),
                        safe(car.getLocation()),
                        safe(car.getUrl())));
    }

    private boolean hasIncompleteFilterData(CarEntity car) {
        return !missingFilterFields(car).isEmpty();
    }

    private List<String> missingFilterFields(CarEntity car) {
        List<String> missing = new ArrayList<>();

        if (clean(car.getBrand()) == null) missing.add("brand");
        if (clean(car.getCarType()) == null) missing.add("carType");
        if (clean(car.getFuelType()) == null) missing.add("fuelType");
        if (clean(car.getTransmission()) == null) missing.add("transmission");
        if (car.getYear() == null) missing.add("year");
        if (car.getMileage() == null) missing.add("mileage");
        if (clean(car.getLocation()) == null) missing.add("location");

        return missing;
    }

    private void normalizeIncoming(CarDto car) {
        car.setSource(clean(car.getSource()));
        car.setTitle(cleanText(car.getTitle()));
        car.setPrice(clean(car.getPrice()));
        car.setLocation(normalizeLocation(car.getLocation()));
        car.setUrl(clean(car.getUrl()));
        car.setImageUrl(normalizeImageUrl(car.getImageUrl()));
        car.setBrand(normalizeBrand(car.getBrand(), car.getTitle()));
        if (Integer.valueOf(2015).equals(car.getYear())
                && "HYBRID".equalsIgnoreCase(clean(car.getFuelType()))
                && Pattern.compile("\\bkia\\s+cee['’]?d\\b", Pattern.CASE_INSENSITIVE).matcher(safe(car.getTitle())).find()) {
            car.setFuelType(null);
        }
        car.setFuelType(normalizeFuelType(car.getFuelType(), car.getTitle()));
        car.setTransmission(normalizeTransmission(car.getTransmission(), car.getTitle(), car.getFuelType()));
        if (car.getTransmission() == null && Integer.valueOf(2019).equals(car.getYear())
                && isHyundaiI30NPerformance(car.getTitle())) {
            car.setTransmission("MANUAL");
        }
        car.setCarType(normalizeCarType(car.getCarType(), car.getTitle()));

        if (Integer.valueOf(2008).equals(car.getYear()) && PeugeotE2008.MODEL.matcher(safe(car.getTitle())).find()) {
            car.setYear(null);
        }

        if (car.getYear() != null && (car.getYear() < 1990 || car.getYear() > LocalDateTime.now().getYear())) {
            car.setYear(extractYearFromText(car.getTitle() + " " + safe(car.getPrice()) + " " + safe(car.getLocation())));
            if (car.getYear() != null && (car.getYear() < 1990 || car.getYear() > LocalDateTime.now().getYear())) {
                car.setYear(null);
            }
        }

        if (car.getMileage() != null && (car.getMileage() < 0 || car.getMileage() > 500000)) {
            car.setMileage(null);
        }
    }

    private boolean enrichExisting(CarEntity existing, CarDto incoming, Integer priceValue) {
        boolean changed = false;

        changed |= updateIfDifferent(existing::getSource, existing::setSource, incoming.getSource());
        changed |= updateIfDifferent(existing::getTitle, existing::setTitle, incoming.getTitle());
        changed |= updateIfDifferent(existing::getPrice, existing::setPrice, incoming.getPrice());
        changed |= updateIfDifferent(existing::getPriceValue, existing::setPriceValue, priceValue);
        changed |= updateIfDifferent(existing::getLocation, existing::setLocation, normalizeLocation(incoming.getLocation()));
        changed |= updateIfDifferent(existing::getImageUrl, existing::setImageUrl, normalizeImageUrl(incoming.getImageUrl()));

        changed |= updateIfDifferent(existing::getBrand, existing::setBrand, normalizeBrand(incoming.getBrand(), incoming.getTitle()));
        changed |= updateIfDifferent(existing::getYear, existing::setYear, incoming.getYear());
        changed |= updateIfDifferent(existing::getMileage, existing::setMileage, incoming.getMileage());
        changed |= updateIfDifferent(existing::getFuelType, existing::setFuelType, normalizeFuelType(incoming.getFuelType(), incoming.getTitle()));
        changed |= updateIfDifferent(existing::getTransmission, existing::setTransmission,
                normalizeTransmission(incoming.getTransmission(), incoming.getTitle(), incoming.getFuelType()));
        changed |= updateIfDifferent(existing::getCarType, existing::setCarType, normalizeCarType(incoming.getCarType(), incoming.getTitle()));

        return changed;
    }

    private String sbazarListingId(String url) {
        Matcher matcher = SBAZAR_LISTING_URL.matcher(safe(url));
        return matcher.find() ? matcher.group(1) : null;
    }

    private Set<String> extractValidUrls(List<CarDto> cars) {
        Set<String> urls = new LinkedHashSet<>();

        for (CarDto car : cars) {
            if (car == null) {
                continue;
            }

            String url = clean(car.getUrl());
            if (url != null) {
                urls.add(url);
            }
        }

        return urls;
    }

    private boolean isValidForSave(CarDto car, Integer priceValue) {
        String url = clean(car.getUrl());
        String title = clean(car.getTitle());
        String price = clean(car.getPrice());
        String location = normalizeLocation(car.getLocation());
        String source = clean(car.getSource());
        String brand = normalizeBrand(car.getBrand(), car.getTitle());
        String fuelType = normalizeFuelType(car.getFuelType(), car.getTitle());
        String transmission = normalizeTransmission(car.getTransmission(), car.getTitle(), car.getFuelType());
        String carType = normalizeCarType(car.getCarType(), car.getTitle());

        if (url == null || title == null || price == null || priceValue == null) {
            return false;
        }

        if (!url.startsWith("http")) {
            return false;
        }

        if (priceValue <= 0) {
            return false;
        }

        if (looksSourceUrlBrandMismatch(source, url, title, brand)) {
            return false;
        }

        if (looksLikeAccessoryOrPart(title) && !looksLikeRealCar(title)) {
            return false;
        }

        if (looksLikeNonCarService(title) && !looksLikeRealCar(title)) {
            return false;
        }

        if (looksLikeCommercialVehicle(title)) {
            return false;
        }

        if (looksLikeBadTitle(title)) {
            return false;
        }

        if (location != null && looksLikeInvalidLocation(location)) {
            return false;
        }

        return !(brand == null && fuelType == null && transmission == null && carType == null && !looksLikeRealCar(title));
    }

    private boolean looksSourceUrlBrandMismatch(String source, String url, String title, String brand) {
        if (!"TIPCARS".equalsIgnoreCase(safe(source)) || url == null || title == null) {
            return false;
        }

        String urlBrand = extractTipCarsUrlBrand(url);
        String titleBrand = normalizeBrand(brand, title);

        return urlBrand != null
                && titleBrand != null
                && !urlBrand.equals(titleBrand);
    }

    private String extractTipCarsUrlBrand(String url) {
        String normalizedUrl = safe(url).toLowerCase(Locale.ROOT);
        Matcher matcher = Pattern.compile("tipcars\\.com/([^/]+)/").matcher(normalizedUrl);
        if (!matcher.find()) {
            return null;
        }

        return normalizeBrand(null, matcher.group(1).replace('-', ' '));
    }

    private CarEntity toEntity(CarDto car, Integer priceValue) {
        CarEntity entity = new CarEntity();
        entity.setSource(clean(car.getSource()));
        entity.setTitle(clean(car.getTitle()));
        entity.setPrice(clean(car.getPrice()));
        entity.setPriceValue(priceValue);
        entity.setLocation(normalizeLocation(car.getLocation()));
        entity.setUrl(clean(car.getUrl()));
        entity.setImageUrl(normalizeImageUrl(car.getImageUrl()));
        entity.setCreatedAt(LocalDateTime.now());

        entity.setBrand(normalizeBrand(car.getBrand(), car.getTitle()));
        entity.setYear(car.getYear());
        entity.setMileage(car.getMileage());
        entity.setFuelType(normalizeFuelType(car.getFuelType(), car.getTitle()));
        entity.setTransmission(normalizeTransmission(car.getTransmission(), car.getTitle(), car.getFuelType()));
        entity.setCarType(normalizeCarType(car.getCarType(), car.getTitle()));

        return entity;
    }

    private Integer extractPriceValue(String price) {
        if (price == null || price.isBlank()) {
            return null;
        }

        String lower = price.toLowerCase(Locale.ROOT);
        if (lower.contains("dohodou") || lower.contains("nabídněte") || lower.contains("nabidnete") || lower.contains("v textu")) {
            Matcher matcher = Pattern.compile("(\\d[\\d\\s]{2,})").matcher(price);
            if (matcher.find()) {
                String digits = matcher.group(1).replaceAll("\\D", "");
                if (!digits.isBlank()) {
                    try {
                        return Integer.parseInt(digits);
                    } catch (NumberFormatException e) {
                        log.warn("Failed to parse price value from '{}'", price);
                        return null;
                    }
                }
            }
            return null;
        }

        Matcher matcher = Pattern.compile("\\d+").matcher(price);
        StringBuilder digits = new StringBuilder();

        while (matcher.find()) {
            digits.append(matcher.group());
        }

        if (digits.isEmpty()) {
            return null;
        }

        try {
            return Integer.parseInt(digits.toString());
        } catch (NumberFormatException e) {
            log.warn("Failed to parse price value from '{}'", price);
            return null;
        }
    }

    private String normalizeLocation(String location) {
        String value = cleanText(location);
        if (value == null) {
            return null;
        }

        value = value.replace("Lokalita:", "").trim();
        value = value.replaceAll("\\s+", " ").trim();

        if (looksLikeInvalidLocation(value)) {
            return null;
        }

        Matcher matcher = Pattern.compile("\\b\\d{3}\\s?\\d{2}\\s+.+").matcher(value);
        if (matcher.find()) {
            return matcher.group().trim();
        }

        return value;
    }

    private String normalizeImageUrl(String imageUrl) {
        String value = clean(imageUrl);
        if (value == null || "-".equals(value)) {
            return null;
        }

        if (value.startsWith("//")) {
            value = "https:" + value;
        }

        String lower = value.toLowerCase(Locale.ROOT);
        if (!(lower.startsWith("http://") || lower.startsWith("https://"))) {
            return null;
        }

        if (lower.endsWith(".svg")) {
            return null;
        }

        return value;
    }

    private boolean looksLikeInvalidLocation(String location) {
        String lower = location.toLowerCase(Locale.ROOT);

        return lower.equals("okolí: km")
                || lower.equals("okoli: km")
                || lower.equals("okolí")
                || lower.equals("okoli")
                || lower.equals("km")
                || lower.equals("možné v barvě")
                || lower.equals("mozne v barve")
                || lower.equals("půjčení auta")
                || lower.equals("pujceni auta")
                || lower.startsWith("- top -")
                || lower.contains("[8.4. 2026]")
                || lower.contains("hlavní stránka")
                || lower.contains("hlavni stranka")
                || lower.contains("inzerát č.")
                || lower.contains("inzerat c.")
                || lower.contains("inzerát č")
                || lower.contains("inzerat c")
                || lower.contains("všechny rubriky")
                || lower.contains("vsechny rubriky");
    }

    private String normalizeBrand(String brand, String title) {
        if (Pattern.compile("\\bgmc\\s+sierra\\b", Pattern.CASE_INSENSITIVE).matcher(safe(title)).find()) {
            return "GMC";
        }
        if (Pattern.compile("\\bhummer\\s+h3\\b", Pattern.CASE_INSENSITIVE).matcher(safe(title)).find()) {
            return "HUMMER";
        }
        String value = clean(brand);
        if (value != null) {
            String upper = value.toUpperCase(Locale.ROOT)
                    .replace('-', '_')
                    .replace(' ', '_');

            Set<String> allowed = Set.of(
                    "AUDI", "BMW", "MERCEDES", "VOLKSWAGEN", "SKODA", "CITROEN",
                    "TOYOTA", "FORD", "RENAULT", "HYUNDAI", "KIA", "PEUGEOT",
                    "OPEL", "MAZDA", "HONDA", "VOLVO", "SEAT", "DACIA", "FIAT",
                    "TESLA", "CUPRA", "DODGE", "SUBARU", "NISSAN", "SUZUKI",
                    "JEEP", "MINI", "LEXUS", "PORSCHE", "MITSUBISHI", "BYD",
                    "MG", "DS", "LAND_ROVER", "ALFA_ROMEO", "CHEVROLET",
                    "SSANGYONG", "CHRYSLER", "LOTUS", "LAMBORGHINI", "FERRARI",
                    "MASERATI", "JAGUAR", "JAECOO", "OMODA", "SWM", "SMART", "INFINITI", "DONGFENG",
                    "ISUZU", "CADILLAC", "ALPINA", "LANCIA", "SAAB", "RAM", "GMC"
            );

            if (allowed.contains(upper)) {
                return upper;
            }
        }

        String t = safe(title).toLowerCase(Locale.ROOT);

        if (t.contains("škoda") || t.contains("skoda")) return "SKODA";
        if (t.contains("audi")) return "AUDI";
        if (t.contains("bmw")) return "BMW";
        if (t.contains("mercedes")) return "MERCEDES";
        if (t.contains("volkswagen") || t.contains("vw ")) return "VOLKSWAGEN";
        if (t.contains("toyota")) return "TOYOTA";
        if (t.contains("ford")) return "FORD";
        if (t.contains("renault")) return "RENAULT";
        if (t.contains("hyundai")) return "HYUNDAI";
        if (t.contains("kia")) return "KIA";
        if (t.contains("chevrolet") || t.contains("daewoo") || t.contains("calos") || t.contains("corvette") || t.contains("camaro") || t.contains("ssr")) return "CHEVROLET";
        if (t.contains("ssangyong") || t.contains("ssang yong") || t.contains("korando")) return "SSANGYONG";
        if (t.contains("chrysler") || t.contains("pacifica")) return "CHRYSLER";
        if (t.contains("lotus") || t.contains("emira")) return "LOTUS";
        if (t.contains("lamborghini") || t.contains("hurac")) return "LAMBORGHINI";
        if (t.contains("ferrari") || t.contains("california")) return "FERRARI";
        if (t.contains("maserati")) return "MASERATI";
        if (t.contains("jaguar")) return "JAGUAR";
        if (t.contains("jaecoo")) return "JAECOO";
        if (t.contains("omoda")) return "OMODA";
        if (t.contains("dongfeng") || t.contains("u-tour") || t.contains("u tour")) return "DONGFENG";
        if (t.contains("swm")) return "SWM";
        if (t.contains("smart") || t.contains("fortwo")) return "SMART";
        if (t.contains("infiniti") || t.contains("fx35") || t.contains("fx-35")) return "INFINITI";
        if (t.contains("isuzu") || t.contains("d-max") || t.contains("d max")) return "ISUZU";
        if (t.contains("cadillac") || t.contains("ats") || t.contains("ct4")) return "CADILLAC";
        if (t.contains("alpina") || t.contains("xd3")) return "ALPINA";
        if (t.contains("lancia")) return "LANCIA";
        if (t.contains("saab")) return "SAAB";
        if (t.contains("ram 1500") || t.contains("ram 2500") || t.contains("ram 3500")) return "RAM";
        if (t.contains("peugeot")) return "PEUGEOT";
        if (t.contains("opel")) return "OPEL";
        if (t.contains("mazda")) return "MAZDA";
        if (t.contains("honda") || t.contains("acura") || t.contains("rdx")) return "HONDA";
        if (t.contains("volvo")) return "VOLVO";
        if (t.contains("seat")) return "SEAT";
        if (t.contains("dacia") || t.contains("duster") || t.contains("sandero") || t.contains("logan") || t.contains("dokker") || t.contains("lodgy") || t.contains("jogger")) return "DACIA";
        if (t.contains("fiat")) return "FIAT";
        if (t.contains("tesla")) return "TESLA";
        if (t.contains("cupra")) return "CUPRA";
        if (t.contains("dodge")) return "DODGE";
        if (t.contains("subaru")) return "SUBARU";
        if (t.contains("nissan")) return "NISSAN";
        if (t.contains("suzuki")) return "SUZUKI";
        if (t.contains("jeep")) return "JEEP";
        if (t.contains("mini")) return "MINI";
        if (t.contains("lexus")) return "LEXUS";
        if (t.contains("porsche")) return "PORSCHE";
        if (t.contains("mitsubishi")) return "MITSUBISHI";
        if (t.contains("byd")) return "BYD";
        if (t.contains("mg ")) return "MG";
        if (t.contains("ds ")) return "DS";
        if (t.contains("land rover")) return "LAND_ROVER";
        if (t.contains("alfa romeo")) return "ALFA_ROMEO";

        return null;
    }

    private boolean isHyundaiI30NPerformance(String title) {
        return Pattern.compile("\\bhyundai\\s+i30\\s*n\\s+performance\\b", Pattern.CASE_INSENSITIVE)
                .matcher(safe(title)).find();
    }

    private String normalizeFuelType(String fuelType, String title) {
        if (LexusHybridModel.bodyType(title) != null) return "HYBRID";
        String lower = (safe(fuelType) + " " + safe(title)).toLowerCase(Locale.ROOT);
        String titleLower = safe(title).toLowerCase(Locale.ROOT);
        if (Pattern.compile("\\b(?:nissan\\s+e[-\\s]?nv\\s*200|kia\\s+e[-\\s]?niro)\\b").matcher(titleLower).find()) {
            return "ELECTRIC";
        }
        if (Pattern.compile("\\bstelvio\\s+2[.,]0\\s+at8\\b\\W*q4\\b").matcher(titleLower).find()
                && !containsAny(lower, "lpg", "cng")) {
            return "PETROL";
        }

        if (Pattern.compile("\\bford\\s+s[-\\s]?max\\b.*(?<![a-z])tdc[-\\s]i\\b").matcher(titleLower).find()) {
            return "DIESEL";
        }
        if (isHyundaiI30NPerformance(title)) {
            return "PETROL";
        }

        if (Pattern.compile("\\brange\\s+rover\\s+velar\\s+d\\s*300(?=\\b|r[-\\s]*dynamic\\b)").matcher(titleLower).find()) {
            return "DIESEL";
        }
        if (Pattern.compile("\\bkia\\s+pro[\\s'’\\p{Pd}]*ceed\\s+1[.,]6\\s+gt\\s+150\\s*kw\\b").matcher(titleLower).find()) {
            return "PETROL";
        }

        if (Pattern.compile("\\bmitsubishi\\s+asx\\s+2[.,]2\\s*di[-\\s]i\\b").matcher(titleLower).find()
                && titleLower.contains("edition 100+") && titleLower.contains("4wd")) {
            return "DIESEL";
        }

        if (Pattern.compile("\\bvolvo\\s+ex\\s*30\\b").matcher(titleLower).find()) {
            return "ELECTRIC";
        }
        if (containsAny(titleLower, "gmc safari", "chevrolet astro", "chevy astro")
                && "HYBRID".equalsIgnoreCase(clean(fuelType))
                && !titleLower.contains("hybrid")) {
            return normalizeFuelType(null, title);
        }

        if (titleLower.contains("nissan patrol")
                && Pattern.compile("\\b3[.,]0\\s*td\\b").matcher(titleLower).find()) {
            return "DIESEL";
        }

        if (Pattern.compile("\\bbmw\\b.*\\b(?:216|530)\\s*d\\b").matcher(titleLower).find()) {
            return "DIESEL";
        }

        if ("HYBRID".equalsIgnoreCase(clean(fuelType))
                && Pattern.compile("\\b(?:chevy|chevrolet)\\s+g30\\b.*\\b5[.,]7\\s*v8\\b").matcher(titleLower).find()) {
            return "PETROL";
        }

        if (titleLower.contains("dokker") && Pattern.compile("\\b1[.,]5\\s*dci\\b").matcher(titleLower).find()) {
            return "DIESEL";
        }

        // These models are unambiguously electric even when a source sends a stale fuel value.
        if (titleLower.contains("honda e")) {
            return "ELECTRIC";
        }
        if (titleLower.contains("eqv")) {
            return "ELECTRIC";
        }
        if (titleLower.contains("accord") && titleLower.contains("cl9")) {
            return "PETROL";
        }
        if (titleLower.contains("superb")
                && Pattern.compile("\\b1[\\.,]8\\s*t\\b", Pattern.CASE_INSENSITIVE).matcher(titleLower).find()) {
            return "PETROL";
        }
        if (containsAny(titleLower, "xc40", "xc 40") && Pattern.compile("\\bt\s*2\\b", Pattern.CASE_INSENSITIVE).matcher(titleLower).find()) {
            return "PETROL";
        }
        if (titleLower.contains("orlando")
                && Pattern.compile("\\b1[\\.,]8i?\\b", Pattern.CASE_INSENSITIVE).matcher(titleLower).find()) {
            return "PETROL";
        }
        if (titleLower.contains("defender") && containsAny(titleLower, "d250", " d 250")) {
            return "DIESEL";
        }
        if (titleLower.contains("outlander") && Pattern.compile("\\b2[.,]2\\s*di[-\\s]?d\\b").matcher(titleLower).find()) {
            return "DIESEL";
        }
        if (titleLower.contains("outlander")
                && Pattern.compile("\\b2[\\.,]0\\s*148\\s*kw\\b", Pattern.CASE_INSENSITIVE).matcher(titleLower).find()) {
            return "PETROL";
        }
        if (titleLower.contains("dacia spring")) {
            return "ELECTRIC";
        }
        if (containsAny(titleLower, "c4 grand spacetourer", "grand c4 spacetourer")
                && Pattern.compile("\\b1[\\.,]2\\b", Pattern.CASE_INSENSITIVE).matcher(titleLower).find()) {
            return "PETROL";
        }
        if (containsAny(titleLower, "chevrolet traverse", " traverse ")
                && containsAny(titleLower, "3.6", "3,6", "v6")) {
            return "PETROL";
        }
        if (titleLower.contains("stonic")
                && Pattern.compile("\\b1[\\.,]2\\b", Pattern.CASE_INSENSITIVE).matcher(titleLower).find()) {
            return "PETROL";
        }
        if (titleLower.contains("qashqai") && containsAny(titleLower, "dig-t", "dig t")) {
            return "PETROL";
        }
        if (containsAny(titleLower, "megane e-tech", "megane e tech", "mégane e-tech", "mégane e tech")
                && (Pattern.compile("\\bev\\b").matcher(titleLower).find()
                    || containsAny(titleLower, "electric", "elektro", "kwh"))) {
            return "ELECTRIC";
        }
        if (containsAny(titleLower, "dacia logan", "logan")
                && containsAny(titleLower, "dci", "diesel", "nafta")) {
            return "DIESEL";
        }
        if (titleLower.contains("dacia lodgy")
                && containsAny(titleLower, "dci", "blue dci")) {
            return "DIESEL";
        }
        if (titleLower.contains("chevrolet cruze")
                && Pattern.compile("\\b1[\\.,]6\\s+86\\s*kw\\b", Pattern.CASE_INSENSITIVE).matcher(titleLower).find()) {
            return "PETROL";
        }
        if (titleLower.contains("alfa romeo mito") && "HYBRID".equals(clean(fuelType))) {
            return null;
        }

        String value = clean(fuelType);
        if (value != null) {
            String upper = value.toUpperCase(Locale.ROOT)
                    .replace('-', '_')
                    .replace(' ', '_');

            if (containsAny(titleLower, "plug-in hybrid", "plug-inhybrid", "plugin hybrid", "pluginhybrid", "plug in hybrid", "plug-in", "plug in", "phev")) {
                return "PLUGIN_HYBRID";
            }
            if ("PETROL".equals(upper) && containsAny(titleLower, "hybrid", "hev", "mhev", "mild hybrid", "e-tec")) {
                return "HYBRID";
            }

            if ("DIESEL".equals(upper)
                    && containsAny(titleLower, "matiz", "0.8", "0,8")) {
                return "PETROL";
            }

            if ("ELECTRIC".equals(upper)
                    && titleLower.contains("carens")
                    && Pattern.compile("\\b1[\\.,]7\\b", Pattern.CASE_INSENSITIVE).matcher(titleLower).find()) {
                return "DIESEL";
            }

            if ("HYBRID".equals(upper) && containsAny(titleLower, "corvette", "camaro")) {
                return "PETROL";
            }

            if (("ELECTRIC".equals(upper) || "DIESEL".equals(upper))
                    && containsAny(titleLower, "twinspark", "twin spark", "1.8tbi", "1,8tbi", " tbi", "jts", "giulietta sprint")) {
                return "PETROL";
            }

            if ("ELECTRIC".equals(upper)
                    && containsAny(titleLower, "touareg", "passat", "golf", "tiguan", "t-roc", "touran")
                    && !containsAny(titleLower, "id.3", "id3", "id.4", "id4", "id.5", "id5", "e-golf", "egolf", "electric", "elektro", "kwh", "hybrid", "gte", "phev", "plug-in", "plugin")) {
                return containsAny(titleLower, "tdi", "nafta", "naftov", "touareg") ? "DIESEL" : null;
            }

            if ("ELECTRIC".equals(upper)
                    && !containsAny(titleLower, "electric", "elektro", "elektric", "bev", " ev ", "kwh", "e-tron", "etron", "id.3", "id3", "id.4", "id4", "id.5", "id5", "enyaq", "cupra born", "tesla", "polestar", "leaf", "cooper se", "bmw i3", "bmw i5")) {
                return null;
            }

            if (Set.of("PETROL", "DIESEL", "HYBRID", "PLUGIN_HYBRID", "ELECTRIC", "LPG", "CNG").contains(upper)) {
                return upper;
            }
        }

        if (containsAny(lower, "plug-in hybrid", "plug-inhybrid", "plugin hybrid", "pluginhybrid", "plug in hybrid", "plug-in", "plug in", "phev")) {
            return "PLUGIN_HYBRID";
        }

        if ((containsAny(lower, "mazda cx-5", "mazda cx5", "cx-5", "cx5")
                && containsAny(lower, "skyactiv", "skyactive")
                && Pattern.compile("\\b2[\\.,]2\\b", Pattern.CASE_INSENSITIVE).matcher(lower).find())
                || containsAny(lower, "530xd", "750xd", "220cdi")
                || (containsAny(lower, "v 250", "v250", "v 250l", "v250l", "v250d", "v 250d", "v300d", "v 300d") && !containsAny(lower, "benzin", "benz", "petrol", "lpg"))
                || (lower.contains("allroad") && !containsAny(lower, "tfsi", "tsi", "petrol", "benzin", "benz"))) {
            return "DIESEL";
        }

        if (containsAny(lower, "inster", "puma gen-e", "puma gen e", "cupra born", "tesla", "model y", "model 3", "model s", "model x", "polestar", "leaf", "cooper se", "electric", "elektro", "elektric", "bev", " ev ", "kwh")) {
            return "ELECTRIC";
        }

        if (containsAny(lower, "g-tec", "g tec", "gtec")) {
            return "CNG";
        }

        String fuelTokens = " " + lower.replaceAll("[^a-z0-9]+", " ") + " ";

        if (containsAny(lower, "plug-in", "plugin", "phev", "tfsi e", "tsi e")) {
            return "PLUGIN_HYBRID";
        }

        if (containsAny(lower, "hybrid", "mild hybrid", "tsi iv", "tsi i v", "superb iv", "kodiaq iv",
                "e-power", "epower", "225xe", "iperformance", " b5 ")
                || containsAny(fuelTokens, " hev ", " mhev ")) {
            return "HYBRID";
        }

        if (containsAny(lower, "lpg")) {
            return "LPG";
        }

        if (containsAny(lower, "eco-g", "eco g")) {
            return "LPG";
        }

        if (containsAny(lower, "cng")) {
            return "CNG";
        }

        if (containsAny(lower, "diesel", "nafta", "naftov", "tdi", "tdci", "cdi", "crdi", "hdi", "dci", "multijet")
                || (lower.contains("carens") && Pattern.compile("\\b1[\\.,]7\\b", Pattern.CASE_INSENSITIVE).matcher(lower).find())
                || (lower.contains("sorento") && Pattern.compile("\\b2[\\.,]2\\b", Pattern.CASE_INSENSITIVE).matcher(lower).find())
                || (lower.contains("zafira a") && Pattern.compile("\\b2[\\.,]0\\b.*\\b74\\s*kw\\b", Pattern.CASE_INSENSITIVE).matcher(lower).find())
                || Pattern.compile("\\b\\d[\\.,]\\d\\s*d\\b", Pattern.CASE_INSENSITIVE).matcher(lower).find()) {
            return "DIESEL";
        }

        if (containsAny(lower, "sl 600", "sl600", "slk55", "s500", "cl 500", "cl500", "gl 500", "gl500", "w220 320", "w 220 320", "xk8", "v12", "v8", "space star", "spacestar", "eclipse cross 1.5", "eclipse cross 1,5", "mx-5", "mx 5", "x-type", "x type", "busso", "gta", "matiz", "s-max 1.5", "s max 1.5", "s-max 1,5", "s max 1,5", "b-max 1.0", "b max 1.0", "b-max 1,0", "b max 1,0", "focus 1.0", "focus 1,0", "focus combi 1.6", "focus combi 1,6", "fiesta st", "peugeot 3008 1.2", "peugeot 3008 1,2", "fiat 500x 1.6", "fiat 500x 1,6", "e-thp", "ethp", "htp", "sky-g", "sky g", "skyactiv-g", "skyactiv g", "boosterjet", "u-tour 1,5", "u tour 1,5", "mage 1,5", "t5 evo 1,5", "octavia 1.8 t", "octavia 1,8 t", "cruze 1.6", "cruze 1,6")) {
            return "PETROL";
        }

        if (lower.contains("octavia")
                && Pattern.compile("\\b1[\\.,]8\\s*t\\b", Pattern.CASE_INSENSITIVE).matcher(lower).find()) {
            return "PETROL";
        }

        if (Pattern.compile("\\bopel\\s+crossland(?:\\s+x)?\\s+1[.,]2(?:\\s+turbo)?\\s+81\\s*kw\\b")
                .matcher(titleLower).find()) {
            return "PETROL";
        }

        if (Pattern.compile("\\b(?:chevrolet astro|chevy astro|gmc safari)\\b.*\\b4[.,]3\\s*l?\\s*v6\\b")
                .matcher(titleLower).find()) {
            return "PETROL";
        }

        if (containsAny(lower, "petrol", "benzin", "benz", "benzinovy", "benzín", "benzínový", "tsi", "tfsi", "fsi", "gdi", "tgdi", "sce", "puretech", "ecoboost", "eco boost", "1.0eb", "1,0eb", "1.2eb", "1,2eb", "camaro", "corvette", "chevrolet ssr", "civic 1.8", "civic 1,8", "civic ufo", "legend 2.7", "legend 2,7", "twinspark", "twin spark", "1.8tbi", "1,8tbi", "giulietta sprint", " jts")) {
            return "PETROL";
        }

        return null;
    }

    private String normalizeTransmission(String transmission, String title, String fuelType) {
        if (LexusHybridModel.bodyType(title) != null) return "AUTOMATIC";
        String lower = (safe(transmission) + " " + safe(title)).toLowerCase(Locale.ROOT);
        String tokens = " " + lower.replaceAll("[^a-z0-9]+", " ") + " ";

        if (containsAny(tokens, " 6mt ", " 5mt ", " mt ", " 6rychl ", " 6ti ", " mt6 ", " m6 ", " 6m ", " 6mp ")
                || containsAny(lower, "manual", "manuál", "manuální", "manuÄ‚Ë‡l", "manualni", "manuÄ‚Ë‡lnÄ‚Â­", "6ti rychl", "6 rychl", "6ti rychlost", "6 rychlost")) {
            if (lower.contains("silverado")
                    && !containsAny(lower, "manual", "manuĂ„â€šĂ‹â€ˇl", "manualni", " man. ", " 5mt ", " 6mt ", "6ti rychl", "6 rychl")) {
                return null;
            }
            return "MANUAL";
        }

        String titleOnly = safe(title).toLowerCase(Locale.ROOT);
        if (Pattern.compile("\\baudi\\s+q8\\b\\W*55\\s*tfsi\\b").matcher(titleOnly).find()) {
            return "AUTOMATIC";
        }
        if (Pattern.compile("\\bbmw\\s+(?:x5\\s+(?:xdrive\\s*)?35\\s*d|535\\s*d\\s+xdrive)\\b")
                .matcher(titleOnly).find()) {
            return "AUTOMATIC";
        }
        if ((Pattern.compile("\\bstelvio\\b.*\\b2[.,]2\\s*jtdm?\\b.*\\bq4\\b").matcher(titleOnly).find())
                || Pattern.compile("\\bmercedes(?:[-\\s]+benz)?\\s+gls\\b\\W*450\\s*d\\s+4matic\\b").matcher(titleOnly).find()) {
            return "AUTOMATIC";
        }
        if (Pattern.compile("\\bford\\s+mondeo\\b.*\\bhybrid\\b").matcher(titleOnly).find()) {
            return "AUTOMATIC";
        }
        if (containsAny(titleOnly, "9g-troni", "9g troni", "9gtroni")) {
            return "AUTOMATIC";
        }
        String normalizedFuel = normalizeFuelType(fuelType, title);
        if ("HYBRID".equals(normalizedFuel)
                && containsAny(lower, "honda crv", "honda cr-v", "honda hr-v", "honda hrv", "e:hev", "ehev", "full hybrid")
                && !containsAny(lower, "manual", "manualni", "man.", " mt ", "6mt", "5mt")) {
            return "AUTOMATIC";
        }

        boolean titleHasExplicitAutomatic = containsAny(titleOnly, "selespeed", "automat", "automatic", " aut. ", " a/t ", " at6", " at8", "at7", "7at", "at8", "8at", "dsg", "dct", "cvt", "s-tronic", "s tronic", "stronic", "tiptronic");
        if (!titleHasExplicitAutomatic
                && containsAny(titleOnly, "alfa romeo 159", "alfa 159", "alfa romeo 147", "alfa 147", "giulietta", "giuletta", "alfa romeo sportwagon", "accord", "crx", "delsol", "cr-v", "cr v", "crv")) {
            return null;
        }

        if (containsAny(tokens, " aut ", " at ", " mta ")
                || containsAny(lower, "automat", "automatic", "dsg", "dct", "at7", "7at", "at8", "8at", "atled", "tiptronic", "s tronic", "stronic", "cvt")) {
            return "AUTOMATIC";
        }

        String value = clean(transmission);
        if (value != null) {
            String upper = value.toUpperCase(Locale.ROOT)
                    .replace('-', '_')
                    .replace(' ', '_');

            if (Set.of("MANUAL", "AUTOMATIC").contains(upper)) {
                return upper;
            }
        }

        if (Pattern.compile("\\bjogger\\b.*\\b(?:110\\s+tce|tce\\s*110)\\b").matcher(titleOnly).find()) {
            return "MANUAL";
        }
        if ("PLUGIN_HYBRID".equals(normalizedFuel)
                && Pattern.compile("\\bsuperb\\b.*\\b1[.,]4\\b.*\\b160\\s*kw\\b").matcher(titleOnly).find()) {
            return "AUTOMATIC";
        }

        if ("ELECTRIC".equals(normalizedFuel)
                || ("HYBRID".equals(normalizedFuel) && titleOnly.matches(".*\\btoyota\\s+auris\\b.*"))) {
            return "AUTOMATIC";
        }

        return null;
    }

    private String normalizeCarType(String carType, String title) {
        if (PeugeotE2008.MODEL.matcher(safe(title)).find()) {
            return "SUV";
        }
        String lexusBodyType = LexusHybridModel.bodyType(title);
        if (lexusBodyType != null) return lexusBodyType;
        String lower = safe(title).toLowerCase(Locale.ROOT);
        String words = " " + Normalizer.normalize(lower, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").replaceAll("[^a-z0-9]+", " ") + " ";

        if (words.contains(" bmw ") && words.contains(" f30 ")) {
            return "SEDAN";
        }
        if (words.contains(" logan ") && words.contains(" mcv ")) {
            return "WAGON";
        }

        if (words.contains(" hummer h3 ")) {
            return "SUV";
        }
        if (words.contains(" gmc sierra ")) {
            return "PICKUP";
        }
        if (containsAny(words, " vw caravelle ", " volkswagen caravelle ")) {
            return "MINIVAN";
        }

        if (words.contains(" peugeot 207sw ") || words.contains(" peugeot 207 sw ")) {
            return "WAGON";
        }

        if (words.contains(" hyundai ix20 ") || words.contains(" hyundai ix 20 ")) {
            return "MINIVAN";
        }

        if (words.contains(" peugeot traveller ")) {
            return "MINIVAN";
        }
        if (containsAny(words, " gmc safari ", " chevrolet astro ", " chevy astro ")) {
            if (containsAny(words, " cargo ", " nakladni ", " uzitkovy ")) {
                return null;
            }
            if ("MINIVAN".equalsIgnoreCase(clean(carType)) || containsAny(words, " passenger ", " osobni ")
                    || Pattern.compile("\\b[5-8]\\s*mist\\b").matcher(words).find()) {
                return "MINIVAN";
            }
            return null;
        }

        if (containsAny(words, " volkswagen up ", " vw up ", " bmw i3s ", " bmw i3 i3s ", " bmw i3 120ah ", " bmw i3 120 ah ")) {
            return "HATCHBACK";
        }

        if (words.contains(" opel astra ") && words.contains(" sports tourer ")) {
            return "WAGON";
        }

        if (words.contains(" outlander ")) {
            return "SUV";
        }
        if (containsAny(words, " alfa romeo 159 ", " alfa 159 ") && words.contains(" sw ")) {
            return "WAGON";
        }
        if (words.contains(" dokker ") && !"VAN".equalsIgnoreCase(carType)
                && !containsAny(words, " van ", " cargo ", " nakladni ", " uzitkovy ", " l1h1 ", " l2h1 ")) {
            return "MINIVAN";
        }

        if (containsAny(lower, "corvette", "camaro")) {
            return containsAny(lower, "cabrio", "cabriolet", "convertible", "targa")
                    ? "CABRIO"
                    : "COUPE";
        }

        if (containsAny(lower, "i30 cw", "i30-cw")) {
            return "WAGON";
        }

        if (containsAny(lower, "w211", " e320 cdi ", "e 320 cdi")) {
            return "SEDAN";
        }

        if (containsAny(lower, "navara")) {
            return "PICKUP";
        }

        if (containsAny(lower, "206 cc", "206cc")) {
            return "CABRIO";
        }

        if (lower.contains("peugeot 307")
                && !containsAny(lower, "307 sw", "307sw", "307 cc", "307cc", "break", "kombi", "combi", "wagon")) {
            return "HATCHBACK";
        }

        if (containsAny(lower, "picasso", "roomster", "citroen c8", "citroën c8", " c8 ")) {
            return "MINIVAN";
        }

        if (containsAny(lower, "b-max", "b max", "volkswagen t5", "volkswagen t6", "vw t5", "vw t6", "caddy", "berlingo", "peugeot partner", "citroen partner", "citroën partner", "partner tepee", "tourneo custom", "tourneo courier", "tourneo connect", "proace verso", "proace city verso", "renault trafic", "opel vivaro", "nissan primastar", "u-tour", "u tour", "225xe", "active tourer", " f45 ", "jogger")) {
            return "MINIVAN";
        }

        if (containsAny(lower, "dacia spring", "honda e", "matiz", "bravo", "caliber", "twingo")) {
            return "HATCHBACK";
        }

        if (containsAny(lower, "c4 grand spacetourer", "grand c4 spacetourer")) {
            return "MINIVAN";
        }

        if (containsAny(lower, "civic aerodeck", "civic-aerodeck")) {
            return "WAGON";
        }

        if (containsAny(lower, "chevrolet traverse", " traverse ")) {
            return "SUV";
        }

        if (containsAny(lower, "touran", "sharan", "multivan", "c-max", "c max", "grand scenic", "grand scĂ©nic", "scenic", "scĂ©nic", "v 250", "v250", "v 250l", "v250l", "v 250d", "v250d", "v300d", "grandis", "altea")) {
            return "MINIVAN";
        }

        if (containsAny(lower, "land cruiser", "freelander", "koleos", "captur", "elroq", "bigster", "fiat 500x", "500x", "korando", "tivoli", "rdx", "e-tron", "etron", "tiguan", "yeti", "duster", "kodiaq", "karoq", "kamiq", "kuga", "x1", "x2", "x3", "x5", "x6", "x7", "compass", "cherokee", "glk", "glc", "gle", "gls", "gla", "glb", "gl 500", "gl500", "x-trail", "x trail", "pathfinder", "grandland", "grandal", "cx-5", "cx 5", "cx5", "cx-7", "cx 7", "cx7", "niro", "eqa", "mustang mach-e", "mustang mache", "xc40", "xc 40", "xc60", "xc 60", "xc70", "xc 70", "xc90", "xc 90", "arona", "stelvio", "sx4", "s-cross", "s cross", "cr-v", "cr v", "crv", "dongfeng mage", "t5 evo", "dongfeng t5", "jaecoo", "omoda", "swm g1", "swm g01", "inster", "puma", "puma gen-e", "puma gen e", "infiniti fx", "fx35", "fx-35", "jimny", "xd3")) {
            return "SUV";
        }

        if (containsAny(lower, "volvo s60", " s60 ", " s 60 ", "audi s8", " s8 ", "jaguar xf", " xf ", "honda legend", " legend ")) {
            return "SEDAN";
        }

        if (containsAny(lower, "volvo v40", " v40 ", " v 40 ")) {
            return "HATCHBACK";
        }

        if (containsAny(lower, "f-150", "f150")) {
            return "PICKUP";
        }

        if (containsAny(lower, "3000gt", "3000 gt", "cr-z", "cr z", "clk", "xk8", "cl 500", "cl500")) {
            return "COUPE";
        }

        if (containsAny(lower, "smart roadster")) {
            return "CABRIO";
        }

        if (containsAny(lower, "clubman", "outback")) {
            return "WAGON";
        }

        if (containsAny(lower, "proceed", "pro ceed")) {
            return "WAGON";
        }

        if (containsAny(lower, "octavia scout")) {
            return "WAGON";
        }

        if (containsAny(lower, "gran coupe", "grand coupe", "gran coupé", "grand coupé")) {
            return "SEDAN";
        }

        if (containsAny(lower, "ceed", "ceeÂ´d", "cee'd", "cee d")
                && containsAny(lower, " sw", "sw ", "wagon", "kombi", "combi")) {
            return "WAGON";
        }

        if (containsAny(lower, "logan combi", "logan kombi")) {
            return "WAGON";
        }

        if (containsAny(lower, "logan")) {
            return "SEDAN";
        }

        if (containsAny(lower, "skoda rapid", "škoda rapid")) {
            return "HATCHBACK";
        }

        if (containsAny(lower, "opel karl", "astra k", "astra j", "opel astra", "opel corsa", "peugeot 1007", "peugeot 106", "peugeot 206", "peugeot 207", "peugeot 208", "peugeot 308", "mazda 2", "nissan note", "nissan micra", "micra", "kalos", "calos", "ceed", "cee´d", "cee'd", "cee d", "seat leon", "smart fortwo", "citroen c4", "citroën c4")) {
            return "HATCHBACK";
        }

        if (containsAny(lower, "a180", "a 180", "a180d", "a 180d", "a200", "a 200", "a200d", "a 200d", "a35")) {
            return "HATCHBACK";
        }

        if (containsAny(lower, "giulietta", "giuletta")) {
            return "HATCHBACK";
        }

        if (containsAny(lower, "sportwagon")) {
            return "WAGON";
        }

        if (containsAny(lower, "a4", "a6") && containsAny(lower, "avant")) {
            return "WAGON";
        }

        if (containsAny(lower, "fluence")) {
            return "SEDAN";
        }

        String value = clean(carType);
        if (value != null) {
            String upper = value.toUpperCase(Locale.ROOT)
                    .replace('-', '_')
                    .replace(' ', '_');

            if (Set.of("SEDAN", "HATCHBACK", "WAGON", "SUV", "MINIVAN", "COUPE", "CABRIO", "PICKUP").contains(upper)) {
                return upper;
            }
        }

        if (containsAny(lower, "sports tourer", "sport tourer", "combi", "kombi", "avant", "variant", "touring", "wagon", "e61", "f11", "f31", "g31")) {
            return "WAGON";
        }

        if (containsAny(lower, "jaguar x-type", "jaguar x type", "x-type", "x type", "cruze", "mazda 6", "model 3", "model s", "oktavia", "mondeo", "fluence", "insignia", "insignie", "peugeot 408", "c220", "c 220", "c220d", "e220", "e 220", "e220d", "e300", "e 300", "e300cdi", "cla", "cls", "s350", "s 350", "s500", "s 500", "w220", "w 220", "750xd", "730d", "740d", "740i", "750i", "540ix")) {
            return "SEDAN";
        }

        if (containsAny(lower, "hatchback")) {
            return "HATCHBACK";
        }

        if (containsAny(lower, "sedan", "limuz")) {
            return "SEDAN";
        }

        if (containsAny(lower, "suv", "crossover", "4x4")) {
            return "SUV";
        }

        if (containsAny(lower, "mpv", "minivan")) {
            return "MINIVAN";
        }

        if (containsAny(lower, "coupe", "coupé", "gran coupe", "gran coupé", "amg gt", "mustang", "tt", "supra", "370z", "350z")) {
            return "COUPE";
        }

        if (containsAny(lower, "slk", "slk55", "sl600", "sl 600", "cabrio", "roadster", "spider", "spyder", "convertible", "cabriolet")) {
            return "CABRIO";
        }

        if (containsAny(lower, "pickup", "pick-up", "crew cab", "amarok", "ranger", "hilux", "navara", "l200", "gladiator", "ram 1500", "ram 2500", "ram 3500", "dodge ram")) {
            return "PICKUP";
        }

        return null;
    }

    private Integer extractYearFromText(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }

        Matcher matcher = Pattern.compile("\\b(19\\d{2}|20\\d{2})\\b").matcher(text);
        Integer best = null;
        int currentYear = LocalDateTime.now().getYear();

        while (matcher.find()) {
            int year = Integer.parseInt(matcher.group(1));
            if (year >= 1990 && year <= currentYear) {
                best = year;
            }
        }

        return best;
    }

    private boolean containsAny(String text, String... values) {
        if (text == null || text.isBlank() || values == null) {
            return false;
        }

        for (String value : values) {
            if (value != null && !value.isBlank() && text.contains(value)) {
                return true;
            }
        }

        return false;
    }

    private boolean looksLikeRealCar(String title) {
        String t = title.toLowerCase(Locale.ROOT);
        return t.contains("škoda")
                || t.contains("skoda")
                || t.contains("audi")
                || t.contains("bmw")
                || t.contains("mercedes")
                || t.contains("volkswagen")
                || t.contains("vw ")
                || t.contains("toyota")
                || t.contains("ford")
                || t.contains("renault")
                || t.contains("hyundai")
                || t.contains("kia")
                || t.contains("chevrolet")
                || t.contains("corvette")
                || t.contains("camaro")
                || t.contains("citroen")
                || t.contains("citroën")
                || t.contains("peugeot")
                || t.contains("opel")
                || t.contains("mazda")
                || t.contains("honda")
                || t.contains("volvo")
                || t.contains("seat")
                || t.contains("dacia")
                || t.contains("fiat")
                || t.contains("tesla")
                || t.contains("cupra")
                || t.contains("subaru")
                || t.contains("nissan")
                || t.contains("suzuki")
                || t.contains("jeep")
                || t.contains("mini")
                || t.contains("lexus")
                || t.contains("porsche")
                || t.contains("mitsubishi")
                || t.contains("isuzu")
                || t.contains("cadillac")
                || t.contains("alpina")
                || t.contains("land rover")
                || t.contains("alfa romeo")
                || t.contains("saab")
                || t.contains("ram 1500")
                || t.contains("ram 2500")
                || t.contains("ram 3500")
                || t.contains("combi")
                || t.contains("kombi")
                || t.contains("hatchback")
                || t.contains("sedan")
                || t.contains("suv")
                || t.contains("wagon")
                || t.contains("automat")
                || t.contains("dsg")
                || t.contains("diesel")
                || t.contains("nafta")
                || t.contains("benzin")
                || t.contains("benzín")
                || t.contains("hybrid")
                || t.contains("phev")
                || t.contains("elektro")
                || t.contains("electric")
                || t.contains("octavia")
                || t.contains("superb")
                || t.contains("fabia")
                || t.contains("yeti")
                || t.contains("rapid")
                || t.contains("leon")
                || t.contains("cooper")
                || t.contains("captur")
                || t.contains("yaris")
                || t.contains("corsa")
                || t.contains("punto")
                || t.contains("megane")
                || t.contains("berlingo")
                || t.contains("astra")
                || t.contains("thalia")
                || t.contains("sq5")
                || t.contains("gls");
    }

    private boolean looksLikeAccessoryOrPart(String title) {
        String t = title.toLowerCase(Locale.ROOT);

        return t.contains("pneu")
                || t.contains("pneumatik")
                || t.contains("kola")
                || t.contains("disky")
                || t.contains("ráfky")
                || t.contains("rafky")
                || t.contains("bridgestone")
                || t.contains("goodyear")
                || t.contains("continental")
                || t.contains("dunlop")
                || t.contains("michelin")
                || t.contains("pirelli")
                || t.contains("sport maxx")
                || t.contains("efficientgrip")
                || t.contains("turanza")
                || t.contains("ecocontact")
                || t.contains("větrák")
                || t.contains("vetrak")
                || t.contains("střešní okno")
                || t.contains("stresni okno")
                || t.contains("náhradní díly")
                || t.contains("nahradni dily")
                || t.contains("blatník")
                || t.contains("blatnik")
                || t.contains("kapota")
                || t.contains("maska")
                || t.contains("nárazník")
                || t.contains("naraznik")
                || t.contains("světla")
                || t.contains("svetla")
                || t.contains("autorádio")
                || t.contains("autoradio")
                || t.contains("stresni nosic")
                || t.contains("stresni nosnik")
                || t.contains("zamky centralni")
                || t.contains("centralni zamky")
                || t.contains("zamykani zpatecky")
                || t.contains("sterac")
                || t.contains("sterace")
                || t.matches(".*\\b\\d{3}/\\d{2}r\\d{2}\\b.*")
                || t.matches(".*\\b\\d{3}/\\d{2}/r\\d{2}\\b.*");
    }

    private boolean looksLikeNonCarService(String title) {
        String ascii = Normalizer.normalize(title.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "");

        return containsAny(ascii,
                "servis klimatizac",
                "montaz klimatizac",
                "prodej klimatizac");
    }

    private boolean looksLikeCommercialVehicle(String title) {
        String t = title.toLowerCase(Locale.ROOT);

        if (looksLikePassengerVan(title)) {
            return false;
        }

        return t.contains("sprinter")
                || t.contains("dodávka")
                || t.contains("dodavka")
                || t.contains("transit")
                || t.contains("crafter")
                || t.contains("jumper")
                || t.contains("ducato")
                || t.contains("peugeot boxer")
                || t.contains("master")
                || t.contains("vivaro")
                || t.contains("trafic")
                || t.contains("furgon")
                || t.contains("fuso")
                || t.contains("valník")
                || t.contains("valnik")
                || t.contains("plachta")
                || t.contains("užitkové")
                || t.contains("uzitkove")
                || t.contains("karavan")
                || t.contains("obytná auta")
                || t.contains("obytna auta")
                || t.contains("mikrobus")
                || t.contains("autobus");
    }

    private boolean looksLikePassengerVan(String title) {
        String ascii = Normalizer.normalize(title.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "");

        boolean passengerVanModel = containsAny(ascii,
                "transit",
                "vivaro",
                "trafic",
                "primastar");

        if (!passengerVanModel) {
            return false;
        }

        if (containsAny(ascii, "chlad", "furgon", "valnik", "plachta", "crewcab", "crew cab")) {
            return false;
        }

        if (Pattern.compile("\\b[7-9]\\s*[.]?\\s*mist\\b").matcher(ascii).find()) {
            return true;
        }

        return containsAny(ascii,
                " tour ",
                " tourer",
                " life",
                " cosmo",
                " westfalia",
                " passenger",
                " osobni",
                " kombi",
                " combi",
                " 7 mist",
                " 8 mist",
                " 9 mist",
                " 7mist",
                " 8mist",
                " 9mist");
    }

    private boolean looksLikeBadTitle(String title) {
        String ascii = Normalizer.normalize(title.toLowerCase(Locale.ROOT), Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        String t = title.toLowerCase(Locale.ROOT);
        if (looksLikeBrandOnlyTitle(ascii)) {
            return true;
        }

        return t.contains("hledám auto")
                || t.contains("hledam auto")
                || t.equals("osobni automobil")
                || t.contains("rezervace")
                || ascii.contains("rezervace")
                || t.contains("rezervovano")
                || ascii.contains("rezervovano")
                || t.contains("zarezervovano")
                || ascii.contains("zarezervovano")
                || t.contains("zalohovano")
                || ascii.contains("zalohovano")
                || t.contains("pripravujeme")
                || ascii.contains("pripravujeme")
                || t.equals("osobnĂ­ automobil")
                || t.contains("koupím auto")
                || t.contains("koupim auto")
                || t.contains("pronájem auta")
                || t.contains("pronajem auta")
                || t.contains("pronájem")
                || t.contains("pronajem")
                || t.contains("půjčení")
                || t.contains("pujceni")
                || t.contains("hledám")
                || t.contains("hledam")
                || t.contains("motorku")
                || t.contains("motorka")
                || t.contains("motocykl")
                || t.contains("skutr");
    }

    private boolean looksLikeBrandOnlyTitle(String asciiTitle) {
        String compact = asciiTitle
                .replaceAll("[^a-z0-9]+", " ")
                .trim();
        return compact.matches("skoda|audi|bmw|mercedes|mercedes benz|volkswagen|vw|toyota|ford|renault|hyundai|kia|chevrolet|peugeot|opel|mazda|honda|volvo|seat|dacia|fiat|tesla|cupra|subaru|nissan|suzuki|jeep|mini|lexus|porsche|mitsubishi|isuzu|cadillac|alpina|land rover|alfa romeo|citroen|citro n");
    }

    private <T> boolean updateIfDifferent(ValueSupplier<T> getter,
                                          ValueConsumer<T> setter,
                                          T newValue) {
        T current = getter.get();

        if (!Objects.equals(current, newValue)) {
            setter.accept(newValue);
            return true;
        }

        return false;
    }

    private String clean(String value) {
        if (value == null) {
            return null;
        }

        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private String cleanText(String value) {
        String cleaned = clean(value);
        return cleaned == null ? null : repairMojibake(cleaned);
    }

    private String repairMojibake(String value) {
        if (value == null || value.isBlank() || (!looksLikeMojibake(value) && mojibakeScore(value) == 0)) {
            return value;
        }

        String current = value;
        try {
            for (int attempt = 0; attempt < 3; attempt++) {
                if (!looksLikeMojibake(current) && mojibakeScore(current) == 0) {
                    break;
                }

                byte[] bytes = encodeMojibakeBytes(current);
                String repaired = StandardCharsets.UTF_8
                        .newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(bytes))
                        .toString();

                if (mojibakeScore(repaired) < mojibakeScore(current)
                        || (looksLikeMojibake(current) && !looksLikeMojibake(repaired))) {
                    current = repaired.replaceAll("\\s+", " ").trim();
                } else {
                    break;
                }
            }
            return current;
        } catch (Exception e) {
            return current;
        }
    }

    private byte[] encodeMojibakeBytes(String value) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream(value.length());
        Charset windows1250 = Charset.forName("windows-1250");

        for (int offset = 0; offset < value.length(); ) {
            int codePoint = value.codePointAt(offset);
            String ch = new String(Character.toChars(codePoint));

            if (codePoint <= 0xFF) {
                out.write(codePoint);
            } else {
                try {
                    ByteBuffer encoded = windows1250
                            .newEncoder()
                            .onMalformedInput(CodingErrorAction.REPORT)
                            .onUnmappableCharacter(CodingErrorAction.REPORT)
                            .encode(CharBuffer.wrap(ch));
                    while (encoded.hasRemaining()) {
                        out.write(encoded.get() & 0xFF);
                    }
                } catch (Exception e) {
                    out.write(ch.getBytes(StandardCharsets.UTF_8));
                }
            }

            offset += Character.charCount(codePoint);
        }

        return out.toByteArray();
    }

    private boolean looksLikeMojibake(String value) {
        if (value == null || value.isBlank()) {
            return false;
        }

        for (int offset = 0; offset < value.length(); ) {
            int codePoint = value.codePointAt(offset);
            if (codePoint == 0x0102
                    || codePoint == 0x0139
                    || codePoint == 0x00C4
                    || codePoint == 0x00C2
                    || codePoint == 0x015A
                    || codePoint == 0x017B
                    || codePoint == 0x013E
                    || codePoint == 0x0165
                    || codePoint == 0x02C7
                    || codePoint == 0x02DD
                    || codePoint == 0x2030
                    || (codePoint >= 0x0080 && codePoint <= 0x009F)) {
                return true;
            }
            offset += Character.charCount(codePoint);
        }

        return false;
    }

    private int mojibakeScore(String value) {
        if (value == null || value.isBlank()) {
            return 0;
        }

        int score = 0;
        for (int offset = 0; offset < value.length(); ) {
            int codePoint = value.codePointAt(offset);
            if (codePoint == '\u0102'
                    || codePoint == '\u00C4'
                    || codePoint == '\u0139'
                    || codePoint == '\u00C2'
                    || codePoint == '\u00E2'
                    || codePoint == '\uFFFD'
                    || (codePoint >= 0x0080 && codePoint <= 0x009F)) {
                score++;
            }
            offset += Character.charCount(codePoint);
        }
        return score;
    }

    private String safe(String value) {
        return value == null || value.isBlank() ? "-" : value;
    }

    @FunctionalInterface
    private interface ValueSupplier<T> {
        T get();
    }

    @FunctionalInterface
    private interface ValueConsumer<T> {
        void accept(T value);
    }
}
