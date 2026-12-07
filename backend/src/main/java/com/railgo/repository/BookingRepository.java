package com.railgo.repository;

import com.railgo.entity.Booking;
import com.railgo.entity.BookingStatus;
import com.railgo.entity.User;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface BookingRepository extends JpaRepository<Booking, Long> {
    Optional<Booking> findByPnr(String pnr);
    Optional<Booking> findByPnrAndUserId(String pnr, Long userId);
    Optional<Booking> findByVerificationToken(String verificationToken);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM Booking b WHERE b.pnr = :pnr")
    Optional<Booking> findWithLockByPnr(@Param("pnr") String pnr);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM Booking b WHERE b.pnr = :pnr AND b.user.id = :userId")
    Optional<Booking> findWithLockByPnrAndUserId(@Param("pnr") String pnr, @Param("userId") Long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM Booking b WHERE b.id = :id")
    Optional<Booking> findWithLockById(@Param("id") Long id);
    List<Booking> findByUserOrderByBookingDateDesc(User user);
    List<Booking> findByUserIdOrderByBookingDateDesc(Long userId);
    List<Booking> findByStatusOrderByBookingDateDesc(BookingStatus status);
    List<Booking> findAllByOrderByBookingDateDesc();

    long countByStatus(BookingStatus status);

    @Query("SELECT COUNT(b) FROM Booking b WHERE b.bookingDate >= :startOfDay AND b.bookingDate <= :endOfDay")
    long countTodayBookings(@Param("startOfDay") LocalDateTime startOfDay, @Param("endOfDay") LocalDateTime endOfDay);

    @Query("SELECT COALESCE(SUM(b.totalAmount), 0.0) FROM Booking b WHERE b.status = :status")
    Double sumRevenueByStatus(@Param("status") BookingStatus status);

    @Query("SELECT b FROM Booking b WHERE b.trainSchedule.id = :scheduleId")
    List<Booking> findByScheduleId(@Param("scheduleId") Long scheduleId);

    boolean existsByTrainScheduleTrainId(Long trainId);

    boolean existsByTrainScheduleId(Long scheduleId);

    @Query("SELECT COUNT(b) FROM Booking b WHERE b.fromStation.id = :stationId OR b.toStation.id = :stationId")
    long countByStationId(@Param("stationId") Long stationId);

    @Query("SELECT b.status, COUNT(b) FROM Booking b " +
           "WHERE b.bookingDate >= :fromDt AND b.bookingDate <= :toDt GROUP BY b.status")
    List<Object[]> countGroupedByStatusInRange(
            @Param("fromDt") LocalDateTime fromDt,
            @Param("toDt") LocalDateTime toDt);

    @Query("SELECT COALESCE(SUM(COALESCE(b.totalAmountMinor, 0)), 0), COALESCE(SUM(b.totalAmount), 0.0) " +
           "FROM Booking b WHERE b.bookingDate >= :fromDt AND b.bookingDate <= :toDt " +
           "AND b.status IN (com.railgo.entity.BookingStatus.CONFIRMED, com.railgo.entity.BookingStatus.CANCELLED)")
    List<Object[]> sumSettledBookingTotalsInRange(
            @Param("fromDt") LocalDateTime fromDt,
            @Param("toDt") LocalDateTime toDt);

    @Query("SELECT b.coachType, COUNT(b), COALESCE(SUM(COALESCE(b.totalAmountMinor, 0)), 0), " +
           "COALESCE(SUM(b.totalAmount), 0.0), COALESCE(SUM(COALESCE(b.cancellationRefund, 0.0)), 0.0) " +
           "FROM Booking b WHERE b.bookingDate >= :fromDt AND b.bookingDate <= :toDt " +
           "AND b.status IN (com.railgo.entity.BookingStatus.CONFIRMED, com.railgo.entity.BookingStatus.CANCELLED) " +
           "GROUP BY b.coachType")
    List<Object[]> aggregateRevenueByClassInRange(
            @Param("fromDt") LocalDateTime fromDt,
            @Param("toDt") LocalDateTime toDt);

    @Query("SELECT YEAR(b.bookingDate), MONTH(b.bookingDate), DAY(b.bookingDate), b.status, COUNT(b), " +
           "COALESCE(SUM(COALESCE(b.totalAmountMinor, 0)), 0), COALESCE(SUM(b.totalAmount), 0.0), " +
           "COALESCE(SUM(COALESCE(b.cancellationRefund, 0.0)), 0.0) " +
           "FROM Booking b WHERE b.bookingDate >= :fromDt AND b.bookingDate <= :toDt " +
           "GROUP BY YEAR(b.bookingDate), MONTH(b.bookingDate), DAY(b.bookingDate), b.status " +
           "ORDER BY YEAR(b.bookingDate) ASC, MONTH(b.bookingDate) ASC, DAY(b.bookingDate) ASC")
    List<Object[]> aggregateDailyTrendsInRange(
            @Param("fromDt") LocalDateTime fromDt,
            @Param("toDt") LocalDateTime toDt);

    @Query("SELECT b.user.id, COUNT(b), " +
           "SUM(CASE WHEN b.status = com.railgo.entity.BookingStatus.CONFIRMED THEN 1 ELSE 0 END) " +
           "FROM Booking b GROUP BY b.user.id")
    List<Object[]> aggregateUserBookingCounts();
}
