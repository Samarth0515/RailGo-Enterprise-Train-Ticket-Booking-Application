package com.railgo.repository;

import com.railgo.entity.*;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import java.util.List;

@Repository
public interface PassengerRepository extends JpaRepository<Passenger, Long> {
    List<Passenger> findByBooking(Booking booking);

    /**
     * Counts CONFIRMED (CNF) passengers belonging to a specific quota on a schedule+class
     * whose journey overlaps [fromSeq, toSeq).
     */
    @Query("SELECT COUNT(p.id) FROM Passenger p " +
           "WHERE p.booking.trainSchedule = :schedule " +
           "AND p.booking.coachType = :coachType " +
           "AND p.booking.quotaCode = :quotaCode " +
           "AND p.booking.status = com.railgo.entity.BookingStatus.CONFIRMED " +
           "AND p.status = com.railgo.entity.BookingStatus.CONFIRMED " +
           "AND p.reservationStatus = com.railgo.entity.ReservationStatus.CNF " +
           "AND p.booking.fromStopNumber < :toSeq " +
           "AND p.booking.toStopNumber > :fromSeq")
    long countConfirmedQuotaSeatsOverlappingSegment(
            @Param("schedule") TrainSchedule schedule,
            @Param("coachType") CoachType coachType,
            @Param("quotaCode") QuotaCode quotaCode,
            @Param("fromSeq") int fromSeq,
            @Param("toSeq") int toSeq);
}
