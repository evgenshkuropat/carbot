package com.yourapp.carbot.repository;

import com.yourapp.carbot.entity.CarEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface CarRepository extends JpaRepository<CarEntity, Long> {

    Optional<CarEntity> findByUrl(String url);

    List<CarEntity> findByUrlIn(Collection<String> urls);

    @Query(value = """
            select * from cars
            where source = 'SBAZAR'
              and substring(lower(url), '^https?://(?:www[.])?sbazar[.]cz/inzerat/([0-9]+)(?:[-/?#]|$)')
                  in (:listingIds)
            order by id
            """, nativeQuery = true)
    List<CarEntity> findSbazarListingsByExternalId(@Param("listingIds") Collection<String> listingIds);

    List<CarEntity> findAllByOrderByCreatedAtDesc();

    @Query("""
            select c from CarEntity c
            where c.listingStatus = 'ACTIVE'
              and (:price is null or c.priceValue <= :price)
              and (:mileage is null or c.mileage <= :mileage)
              and (:yearFrom is null or c.year >= :yearFrom)
              and (:cursorId is null or c.createdAt < :cursorTime
                  or (c.createdAt = :cursorTime and c.id < :cursorId))
            order by c.createdAt desc, c.id desc
            """)
    List<CarEntity> searchBatch(@Param("price") Integer price, @Param("mileage") Integer mileage,
                                @Param("yearFrom") Integer yearFrom, @Param("cursorTime") LocalDateTime cursorTime,
                                @Param("cursorId") Long cursorId, Pageable page);

    List<CarEntity> findAllByListingStatusAndCreatedAtAfterOrderByCreatedAtDesc(String listingStatus, LocalDateTime dateTime);

    List<CarEntity> findTop5ByOrderByCreatedAtDesc();

    List<CarEntity> findTop10ByListingStatusOrderByCreatedAtDesc(String listingStatus);

    List<CarEntity> findTop50ByListingStatusOrderByCreatedAtDesc(String status);

    List<CarEntity> findTop50ByOwnerChatIdOrderByCreatedAtDesc(Long ownerChatId);

    List<CarEntity> findTop50BySourceOrderByCreatedAtDesc(String source);

    List<CarEntity> findTop50ByListingStatusAndSourceOrderByCreatedAtDesc(String status, String source);

    List<CarEntity> findTop50ByListingStatusAndLocationContainingIgnoreCaseOrderByCreatedAtDesc(String status, String location);

    List<CarEntity> findTop50ByListingStatusAndPriceValueLessThanEqualOrderByCreatedAtDesc(String status, Integer priceValue);

    List<CarEntity> findTop50ByListingStatusOrderByPriceValueAsc(String status);

    List<CarEntity> findTop50ByListingStatusOrderByPriceValueDesc(String status);

    List<CarEntity> findTop50ByListingStatusAndTitleContainingIgnoreCaseOrderByCreatedAtDesc(String status, String title);

    List<CarEntity> findTop200ByListingStatusOrderByCreatedAtDesc(String status);

    @Query("""
            select c
            from CarEntity c
            where c.listingStatus = 'ACTIVE'
              and c.createdAt >= :since
              and (c.brand is null or c.brand = ''
                   or c.carType is null or c.carType = ''
                   or c.fuelType is null or c.fuelType = ''
                   or c.transmission is null or c.transmission = ''
                   or c.year is null
                   or c.mileage is null
                   or c.location is null or c.location = '')
            order by c.createdAt desc
            """)
    List<CarEntity> findIncompleteFilterCars(@Param("since") LocalDateTime since, Pageable pageable);

    @Query("""
            select count(c)
            from CarEntity c
            where c.listingStatus = 'ACTIVE'
              and c.createdAt >= :since
              and (c.brand is null or c.brand = ''
                   or c.carType is null or c.carType = ''
                   or c.fuelType is null or c.fuelType = ''
                   or c.transmission is null or c.transmission = ''
                   or c.year is null
                   or c.mileage is null
                   or c.location is null or c.location = '')
            """)
    long countIncompleteFilterCars(@Param("since") LocalDateTime since);

    @Query("""
            select c
            from CarEntity c
            where c.listingStatus = 'ACTIVE' and (:source is null or lower(c.source) = lower(:source))
              and (:location is null or lower(c.location) like lower(concat('%', :location, '%')))
              and (:maxPrice is null or c.priceValue <= :maxPrice)
              and (:query is null or lower(c.title) like lower(concat('%', :query, '%')))
            """)
    Page<CarEntity> findFiltered(
            @Param("source") String source,
            @Param("location") String location,
            @Param("maxPrice") Integer maxPrice,
            @Param("query") String query,
            Pageable pageable
    );

    long countBySource(String source);

    long countByListingStatus(String listingStatus);

    long countByCreatedAtAfter(LocalDateTime dateTime);

    long countBySourceAndCreatedAtAfter(String source, LocalDateTime dateTime);

    @Query("""
            select c.source as source, count(c) as total
            from CarEntity c
            where c.source is not null and c.source <> ''
            group by c.source
            order by count(c) desc
            """)
    List<SourceCount> countCarsBySource();

    @Query("""
            select c.source as source, count(c) as total
            from CarEntity c
            where c.source is not null and c.source <> '' and c.createdAt > :dateTime
            group by c.source
            order by count(c) desc
            """)
    List<SourceCount> countCarsBySourceAfter(@Param("dateTime") LocalDateTime dateTime);

    @Query(value = """
            SELECT c.source AS source, count(*) AS total,
                   sum(case when l.outcome='VERIFIED' then 1 else 0 end) AS verified,
                   sum(case when c.listing_status='EXPIRED' then 1 else 0 end) AS expired
            FROM listing_checks l JOIN cars c ON c.id=l.car_id
            WHERE l.attempted_at>=:since
            GROUP BY c.source ORDER BY c.source
            """, nativeQuery = true)
    List<LinkSummary> linkSummary(@Param("since") java.time.OffsetDateTime since);

    interface LinkSummary extends SourceCount {
        long getVerified();
        long getExpired();
    }

    interface SourceCount {
        String getSource();

        long getTotal();
    }
}
