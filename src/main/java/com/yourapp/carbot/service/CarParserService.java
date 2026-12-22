package com.yourapp.carbot.service;

import com.yourapp.carbot.entity.CarEntity;
import com.yourapp.carbot.service.dto.CarDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;

@Service
public class CarParserService {

    private static final Logger log = LoggerFactory.getLogger(CarParserService.class);

    private final List<CarSourceParser> parsers;
    private final CarStorageService carStorageService;
    private final ParserRunStatsService parserRunStatsService;

    public CarParserService(List<CarSourceParser> parsers,
                            CarStorageService carStorageService,
                            ParserRunStatsService parserRunStatsService) {
        this.parsers = parsers;
        this.carStorageService = carStorageService;
        this.parserRunStatsService = parserRunStatsService;

        log.info("Registered car parsers={}", this.parsers.stream()
                .map(CarSourceParser::getSourceName)
                .toList());
    }

    public List<CarDto> findCars() {
        return findCars(parser -> !"TIPCARS".equals(parser.getSourceName()), new LinkedHashMap<>());
    }

    private List<CarDto> findCars(Predicate<CarSourceParser> includeParser, Map<String, Long> parsedAtBySource) {
        return findCars(includeParser, parsedAtBySource, (source, cars) -> {});
    }

    private List<CarDto> findCars(Predicate<CarSourceParser> includeParser, Map<String, Long> parsedAtBySource,
                                  BiConsumer<String, List<CarDto>> onParsed) {
        List<CarDto> allCars = new ArrayList<>();
        Set<String> seenUrls = new HashSet<>();
        List<CarSourceParser> selectedParsers = parsers.stream()
                .filter(includeParser)
                .toList();

        parserRunStatsService.reset();

        log.info("Starting parser run parsers={}", selectedParsers.stream()
                .map(CarSourceParser::getSourceName)
                .toList());

        for (CarSourceParser parser : selectedParsers) {
            String sourceName = parser.getSourceName();
            int batchStart = allCars.size();

            log.info("Starting parser {}", sourceName);
            long parserStarted = System.nanoTime();

            try {
                List<CarDto> parsedCars = parser.fetchCars();

                if (parsedCars == null || parsedCars.isEmpty()) {
                    log.info("Parser {} returned 0 cars", sourceName);
                    parserRunStatsService.recordParserResult(sourceName, 0, 0, 0, 0);
                    continue;
                }

                int addedCount = 0;
                int duplicateCount = 0;
                int invalidCount = 0;

                for (CarDto car : parsedCars) {
                    if (car == null || car.getUrl() == null || car.getUrl().isBlank()) {
                        invalidCount++;
                        continue;
                    }

                    String normalizedUrl = car.getUrl().trim();

                    if (!seenUrls.add(normalizedUrl)) {
                        duplicateCount++;
                        continue;
                    }

                    allCars.add(car);
                    addedCount++;
                }

                parserRunStatsService.recordParserResult(
                        sourceName,
                        parsedCars.size(),
                        addedCount,
                        duplicateCount,
                        invalidCount
                );

                log.info("Parser {} returned={} added={} duplicates_skipped={} invalid_skipped={}",
                        sourceName,
                        parsedCars.size(),
                        addedCount,
                        duplicateCount,
                        invalidCount
                );

            } catch (Exception e) {
                parserRunStatsService.recordParserFailed(sourceName);

                log.error("Parser {} failed", sourceName, e);
            } finally {
                long parserFinished = System.nanoTime();
                parsedAtBySource.put(sourceName, parserFinished);
                log.info("PARSER_TIMING source={} elapsed_ms={}", sourceName,
                        TimeUnit.NANOSECONDS.toMillis(parserFinished - parserStarted));
            }

            if (allCars.size() > batchStart) {
                parserRunStatsService.setTotalParsedUnique(allCars.size());
                onParsed.accept(sourceName, allCars.subList(batchStart, allCars.size()));
            }
        }

        parserRunStatsService.setTotalParsedUnique(allCars.size());

        log.info("Total parsed unique cars={}", allCars.size());
        return allCars;
    }

    public List<CarEntity> fetchAndStoreCars() {
        return fetchAndStoreCars(parser -> !"TIPCARS".equals(parser.getSourceName()));
    }

    public List<CarEntity> fetchAndStoreCarsBySource(Consumer<List<CarEntity>> onSaved) {
        Map<String, Long> parsedAtBySource = new LinkedHashMap<>();
        List<CarEntity> savedCars = new ArrayList<>();
        try {
            findCars(parser -> !"TIPCARS".equals(parser.getSourceName()), parsedAtBySource, (source, cars) -> {
                List<CarEntity> batch;
                try {
                    batch = carStorageService.saveNewCars(cars);
                } catch (Exception e) {
                    log.error("Storage failed source={}", source, e);
                    return;
                }

                log.info("STORAGE_TIMING source={} saved={} parser_finish_to_store_finish_ms={}", source, batch.size(),
                        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - parsedAtBySource.get(source)));
                savedCars.addAll(batch);
                parserRunStatsService.setTotalSaved(savedCars.size());
                parserRunStatsService.recordSavedBySource(countSavedBySource(batch));
                if (!batch.isEmpty()) {
                    onSaved.accept(batch);
                }
            });
            logSavedBySource();
            log.info("Stored new cars={}", savedCars.size());
            return savedCars;
        } finally {
            parserRunStatsService.finish();
        }
    }

    public List<CarEntity> fetchAndStoreTipCars() {
        return fetchAndStoreCars(parser -> "TIPCARS".equals(parser.getSourceName()));
    }

    private List<CarEntity> fetchAndStoreCars(Predicate<CarSourceParser> includeParser) {
        try {
            Map<String, Long> parsedAtBySource = new LinkedHashMap<>();
            List<CarDto> cars = findCars(includeParser, parsedAtBySource);

            if (cars.isEmpty()) {
                log.info("No cars parsed, nothing to store");
                parserRunStatsService.setTotalSaved(0);
                return List.of();
            }

            List<CarEntity> savedCars = carStorageService.saveNewCars(cars);
            long storageFinished = System.nanoTime();
            Map<String, Integer> savedBySource = countSavedBySource(savedCars);
            savedBySource.forEach((source, count) -> {
                Long parsedAt = parsedAtBySource.get(source);
                if (parsedAt != null) {
                    log.info("STORAGE_TIMING source={} saved={} parser_finish_to_store_finish_ms={}", source, count,
                            TimeUnit.NANOSECONDS.toMillis(storageFinished - parsedAt));
                }
            });

            parserRunStatsService.setTotalSaved(savedCars.size());
            parserRunStatsService.recordSavedBySource(savedBySource);
            logSavedBySource();

            log.info("Stored new cars={}", savedCars.size());

            return savedCars;
        } finally {
            parserRunStatsService.finish();
        }
    }

    private Map<String, Integer> countSavedBySource(List<CarEntity> savedCars) {
        Map<String, Integer> savedBySource = new LinkedHashMap<>();

        for (CarEntity car : savedCars) {
            if (car == null || car.getSource() == null || car.getSource().isBlank()) {
                continue;
            }

            savedBySource.merge(car.getSource().trim(), 1, Integer::sum);
        }

        return savedBySource;
    }

    private void logSavedBySource() {
        Map<String, ParserRunStatsService.ParserStats> stats = parserRunStatsService.getParserStats();

        for (Map.Entry<String, ParserRunStatsService.ParserStats> entry : stats.entrySet()) {
            ParserRunStatsService.ParserStats stat = entry.getValue();
            log.info("Parser {} run_summary returned={} parsed_unique={} saved={} parse_duplicates_skipped={} parse_invalid_skipped={}",
                    entry.getKey(),
                    stat.returned(),
                    stat.added(),
                    stat.saved(),
                    stat.duplicatesSkipped(),
                    stat.invalidSkipped());
        }
    }
}
