package com.railgo.service;

import com.railgo.dto.AdminDto;
import com.railgo.entity.*;
import com.railgo.exception.BadRequestException;
import com.railgo.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.util.*;

@Service
@RequiredArgsConstructor
public class AdminService {

    private final UserRepository userRepository;
    private final TrainRepository trainRepository;
    private final CoachRepository coachRepository;
    private final BookingRepository bookingRepository;
    private final TrainScheduleRepository trainScheduleRepository;
    private final SeatLegInventoryRepository seatLegInventoryRepository;
    private final PaymentOrderRepository paymentOrderRepository;
    private final RefundRepository refundRepository;
    private final QueueEntryRepository queueEntryRepository;
    private final ReservationHoldRepository reservationHoldRepository;
    private final AdminReconciliationExceptionRepository reconciliationExceptionRepository;
    private final RailwayTimeSupport railwayTimeSupport;

    @Transactional(readOnly = true)
    public AdminDto.DashboardStats getDashboardStats() {
        return getDashboardStats(null, null);
    }

    @Transactional(readOnly = true)
    public AdminDto.DashboardStats getDashboardStats(LocalDate from, LocalDate to) {
        LocalDate today = railwayTimeSupport.today();
        LocalDate effectiveTo = to != null ? to : today;
        LocalDate effectiveFrom = from != null ? from : effectiveTo.minusDays(29);

        if (effectiveFrom.isAfter(effectiveTo)) {
            throw new BadRequestException("'from' date (" + effectiveFrom + ") must not be after 'to' date (" + effectiveTo + ")");
        }

        ZoneId zone = railwayTimeSupport.railwayZone();
        LocalDateTime fromDateTime = effectiveFrom.atStartOfDay();
        LocalDateTime toDateTime = effectiveTo.atTime(LocalTime.MAX);
        Instant fromInstant = effectiveFrom.atStartOfDay(zone).toInstant();
        Instant toInstant = effectiveTo.atTime(LocalTime.MAX).atZone(zone).toInstant();

        // 1. User & Fleet counts via indexed COUNT queries
        long totalUsers = userRepository.count();
        long activeUsers = userRepository.countByEnabledTrue();
        long disabledUsers = userRepository.countByEnabledFalse();
        long totalTrains = trainRepository.count();
        long activeTrains = trainRepository.countByStatus(TrainStatus.ACTIVE);
        long activeSchedulesInRange = trainScheduleRepository.countByJourneyDateBetweenAndStatus(
                effectiveFrom, effectiveTo, TrainStatus.ACTIVE);
        long cancelledSchedulesInRange = trainScheduleRepository.countByJourneyDateBetweenAndStatus(
                effectiveFrom, effectiveTo, TrainStatus.CANCELLED);

        // 2. Booking status counts inside [from, to]
        long confirmedBookings = 0L;
        long pendingBookings = 0L;
        long cancelledBookings = 0L;
        long expiredBookings = 0L;
        for (Object[] row : bookingRepository.countGroupedByStatusInRange(fromDateTime, toDateTime)) {
            BookingStatus st = (BookingStatus) row[0];
            long cnt = ((Number) row[1]).longValue();
            if (st == BookingStatus.CONFIRMED) confirmedBookings = cnt;
            else if (st == BookingStatus.PENDING) pendingBookings = cnt;
            else if (st == BookingStatus.CANCELLED) cancelledBookings = cnt;
            else if (st == BookingStatus.EXPIRED) expiredBookings = cnt;
        }
        long totalBookings = confirmedBookings + pendingBookings + cancelledBookings + expiredBookings;

        long todayBookings = bookingRepository.countTodayBookings(
                today.atStartOfDay(), today.atTime(LocalTime.MAX));

        Double cancellationRateMeasured = totalBookings > 0
                ? Math.round(((double) cancelledBookings / totalBookings) * 1000.0) / 10.0
                : null;
        double cancellationRateCompat = cancellationRateMeasured != null ? cancellationRateMeasured : 0.0;

        // 3. Reconciled Revenue: PaymentOrders (CAPTURED) vs Refunds vs Settled Bookings
        long capturedOrdersMinor = 0L;
        long capturedOrdersCount = 0L;
        List<Object[]> poRows = paymentOrderRepository.sumAmountAndCountByStatusInRange(
                PaymentOrderStatus.CAPTURED, fromInstant, toInstant);
        if (!poRows.isEmpty() && poRows.get(0) != null) {
            Object[] po = poRows.get(0);
            capturedOrdersMinor = po[0] != null ? ((Number) po[0]).longValue() : 0L;
            capturedOrdersCount = po[1] != null ? ((Number) po[1]).longValue() : 0L;
        }

        long bookingGrossMinor = 0L;
        List<Object[]> settledRows = bookingRepository.sumSettledBookingTotalsInRange(fromDateTime, toDateTime);
        if (!settledRows.isEmpty() && settledRows.get(0) != null) {
            Object[] sr = settledRows.get(0);
            long minorSum = sr[0] != null ? ((Number) sr[0]).longValue() : 0L;
            double majorSum = sr[1] != null ? ((Number) sr[1]).doubleValue() : 0.0;
            bookingGrossMinor = minorSum > 0L ? minorSum : Math.round(majorSum * 100.0);
        }

        long capturedRevenueMinor = capturedOrdersCount > 0 ? capturedOrdersMinor : bookingGrossMinor;
        long ledgerDiscrepancyMinor = capturedOrdersCount > 0 ? (capturedOrdersMinor - bookingGrossMinor) : 0L;

        long refundedAmountMinor = 0L;
        long pendingRefundAmountMinor = 0L;
        long failedRefundCount = 0L;
        for (Object[] row : refundRepository.aggregateByStatusInRange(fromInstant, toInstant)) {
            RefundStatus rs = (RefundStatus) row[0];
            long amtMinor = row[1] != null ? ((Number) row[1]).longValue() : 0L;
            long cnt = row[2] != null ? ((Number) row[2]).longValue() : 0L;
            if (rs == RefundStatus.SUCCEEDED) refundedAmountMinor += amtMinor;
            else if (rs == RefundStatus.REQUESTED || rs == RefundStatus.PENDING) pendingRefundAmountMinor += amtMinor;
            else if (rs == RefundStatus.FAILED) failedRefundCount += cnt;
        }
        long netRevenueMinor = capturedRevenueMinor - refundedAmountMinor;

        // 4. Daily Trends (DB-aggregated across [from, to])
        Map<LocalDate, long[]> dayBookingMap = new LinkedHashMap<>();
        Map<LocalDate, long[]> dayMoneyMap = new LinkedHashMap<>(); // [grossMinor, cancelRefundMinor]
        for (Object[] row : bookingRepository.aggregateDailyTrendsInRange(fromDateTime, toDateTime)) {
            int y = ((Number) row[0]).intValue();
            int m = ((Number) row[1]).intValue();
            int d = ((Number) row[2]).intValue();
            LocalDate day = LocalDate.of(y, m, d);
            BookingStatus st = (BookingStatus) row[3];
            long cnt = ((Number) row[4]).longValue();
            long minorSum = row[5] != null ? ((Number) row[5]).longValue() : 0L;
            double majorSum = row[6] != null ? ((Number) row[6]).doubleValue() : 0.0;
            double cancelRefundMajor = row[7] != null ? ((Number) row[7]).doubleValue() : 0.0;
            long gross = minorSum > 0 ? minorSum : Math.round(majorSum * 100.0);
            long refundMinorDay = Math.round(cancelRefundMajor * 100.0);

            long[] counts = dayBookingMap.computeIfAbsent(day, k -> new long[3]);
            counts[0] += cnt;
            if (st == BookingStatus.CONFIRMED) counts[1] += cnt;
            if (st == BookingStatus.CANCELLED) counts[2] += cnt;

            long[] money = dayMoneyMap.computeIfAbsent(day, k -> new long[2]);
            if (st == BookingStatus.CONFIRMED || st == BookingStatus.CANCELLED) {
                money[0] += gross;
            }
            money[1] += refundMinorDay;
        }

        List<AdminDto.DailyBookingMetric> dailyTrends = new ArrayList<>();
        for (Map.Entry<LocalDate, long[]> e : dayBookingMap.entrySet()) {
            LocalDate day = e.getKey();
            long[] counts = e.getValue();
            long[] money = dayMoneyMap.getOrDefault(day, new long[]{0L, 0L});
            double grossMajor = FareService.minorToMajorDouble(money[0]);
            double refundMajor = FareService.minorToMajorDouble(money[1]);
            dailyTrends.add(AdminDto.DailyBookingMetric.builder()
                    .date(day.toString())
                    .bookingsCount(counts[0])
                    .confirmedBookings(counts[1])
                    .cancelledBookings(counts[2])
                    .revenue(grossMajor)
                    .refundedAmount(refundMajor)
                    .netRevenue(FareService.minorToMajorDouble(money[0] - money[1]))
                    .build());
        }

        // 5. Revenue by Class Breakdown (DB-aggregated + refunded subtraction)
        Map<CoachType, Long> classRefundMinorMap = new EnumMap<>(CoachType.class);
        for (Object[] row : refundRepository.sumSucceededRefundsByCoachTypeInRange(fromInstant, toInstant)) {
            if (row[0] instanceof CoachType ct) {
                classRefundMinorMap.put(ct, row[1] != null ? ((Number) row[1]).longValue() : 0L);
            }
        }

        Map<String, Double> revenueByClass = new LinkedHashMap<>();
        List<AdminDto.ClassRevenueMetric> classMetrics = new ArrayList<>();
        for (Object[] row : bookingRepository.aggregateRevenueByClassInRange(fromDateTime, toDateTime)) {
            CoachType ct = (CoachType) row[0];
            long cnt = ((Number) row[1]).longValue();
            long minorSum = row[2] != null ? ((Number) row[2]).longValue() : 0L;
            double majorSum = row[3] != null ? ((Number) row[3]).doubleValue() : 0.0;
            double bookingCancelRefundMajor = row[4] != null ? ((Number) row[4]).doubleValue() : 0.0;
            long grossMinor = minorSum > 0 ? minorSum : Math.round(majorSum * 100.0);
            long refundMinor = classRefundMinorMap.getOrDefault(ct, Math.round(bookingCancelRefundMajor * 100.0));
            long netMinor = grossMinor - refundMinor;

            double netMajor = FareService.minorToMajorDouble(netMinor);
            revenueByClass.put(ct.getDisplayName(), netMajor);
            classMetrics.add(AdminDto.ClassRevenueMetric.builder()
                    .coachType(ct.getCode())
                    .bookingsCount(cnt)
                    .grossRevenue(FareService.minorToMajorDouble(grossMinor))
                    .refundedAmount(FareService.minorToMajorDouble(refundMinor))
                    .netRevenue(netMajor)
                    .build());
        }

        // 6. Real Train Seat-Leg Capacity & Occupancy (NO fabricated defaults!)
        Map<Long, int[]> coachMetaByTrain = new HashMap<>();
        for (Object[] row : coachRepository.aggregateCoachCountsAndSeatsByTrain()) {
            Long trainId = ((Number) row[0]).longValue();
            int coachCnt = ((Number) row[1]).intValue();
            int seatsSum = ((Number) row[2]).intValue();
            coachMetaByTrain.put(trainId, new int[]{coachCnt, seatsSum});
        }

        Map<Long, long[]> scheduleCountsByTrain = new HashMap<>();
        for (Object[] row : trainScheduleRepository.aggregateScheduleCountsByTrainInRange(effectiveFrom, effectiveTo)) {
            Long trainId = ((Number) row[0]).longValue();
            TrainStatus st = (TrainStatus) row[1];
            long cnt = ((Number) row[2]).longValue();
            long[] arr = scheduleCountsByTrain.computeIfAbsent(trainId, k -> new long[2]);
            arr[0] += cnt;
            if (st == TrainStatus.CANCELLED) arr[1] += cnt;
        }

        Map<Long, long[]> legCountsByTrain = new HashMap<>();
        long globalTotalSeatLegs = 0L;
        long globalBookedSeatLegs = 0L;
        for (Object[] row : seatLegInventoryRepository.aggregateSeatLegsByTrainInDateRange(effectiveFrom, effectiveTo)) {
            Long trainId = ((Number) row[0]).longValue();
            SeatLegStatus st = (SeatLegStatus) row[1];
            long cnt = ((Number) row[2]).longValue();
            long[] arr = legCountsByTrain.computeIfAbsent(trainId, k -> new long[2]);
            arr[0] += cnt;
            globalTotalSeatLegs += cnt;
            if (st == SeatLegStatus.BOOKED) {
                arr[1] += cnt;
                globalBookedSeatLegs += cnt;
            }
        }

        List<AdminDto.TrainOccupancyMetric> occupancyMetrics = new ArrayList<>();
        for (Train t : trainRepository.findAll()) {
            int[] coachMeta = coachMetaByTrain.getOrDefault(t.getId(), new int[]{0, 0});
            long[] schedMeta = scheduleCountsByTrain.getOrDefault(t.getId(), new long[]{0L, 0L});
            long[] legMeta = legCountsByTrain.getOrDefault(t.getId(), new long[]{0L, 0L});

            long totalLegs = legMeta[0];
            long bookedLegs = legMeta[1];
            Double occupancyPct = totalLegs > 0
                    ? Math.round(((double) bookedLegs / totalLegs) * 1000.0) / 10.0
                    : null; // Explicit null when no capacity data exists — never fabricated!

            occupancyMetrics.add(AdminDto.TrainOccupancyMetric.builder()
                    .trainId(t.getId())
                    .trainNumber(t.getTrainNumber())
                    .trainName(t.getTrainName())
                    .trainStatus(t.getStatus())
                    .totalCoaches(coachMeta[0])
                    .totalSeats(coachMeta[1]) // Real configured seats (0 if unconfigured — never 100!)
                    .totalSeatLegs(totalLegs)
                    .bookedSeatLegs(bookedLegs)
                    .bookedSeats((int) bookedLegs)
                    .occupancyPercentage(occupancyPct)
                    .schedulesCount(schedMeta[0])
                    .cancelledSchedulesCount(schedMeta[1])
                    .build());
        }

        occupancyMetrics.sort(Comparator.comparing(
                AdminDto.TrainOccupancyMetric::getOccupancyPercentage,
                Comparator.nullsLast(Comparator.reverseOrder())
        ));

        Double overallOccupancy = globalTotalSeatLegs > 0
                ? Math.round(((double) globalBookedSeatLegs / globalTotalSeatLegs) * 1000.0) / 10.0
                : null;

        // 7. Hold conversion, Queue & Reconciliation Exception metrics
        long totalHolds = 0L;
        long confirmedHolds = 0L;
        for (Object[] row : reservationHoldRepository.countGroupedByStatusInRange(fromInstant, toInstant)) {
            HoldStatus hs = (HoldStatus) row[0];
            long cnt = ((Number) row[1]).longValue();
            totalHolds += cnt;
            if (hs == HoldStatus.CONFIRMED) confirmedHolds += cnt;
        }
        Double holdConversionRate = totalHolds > 0
                ? Math.round(((double) confirmedHolds / totalHolds) * 1000.0) / 10.0
                : null;

        long activeRac = queueEntryRepository.countByQueueTypeAndStatus(QueueEntryType.RAC, QueueEntryStatus.QUEUED);
        long activeWl = queueEntryRepository.countByQueueTypeAndStatus(QueueEntryType.WL, QueueEntryStatus.QUEUED);
        long openExceptions = reconciliationExceptionRepository.countByStatus(ReconciliationStatus.OPEN);

        double netMajor = FareService.minorToMajorDouble(netRevenueMinor);

        return AdminDto.DashboardStats.builder()
                .filterFrom(effectiveFrom)
                .filterTo(effectiveTo)
                .totalUsers(totalUsers)
                .activeUsers(activeUsers)
                .disabledUsers(disabledUsers)
                .totalTrains(totalTrains)
                .activeTrains(activeTrains)
                .activeSchedulesInRange(activeSchedulesInRange)
                .cancelledSchedulesInRange(cancelledSchedulesInRange)
                .totalBookings(totalBookings)
                .todayBookings(todayBookings)
                .confirmedBookings(confirmedBookings)
                .pendingBookings(pendingBookings)
                .cancelledBookings(cancelledBookings)
                .expiredBookings(expiredBookings)
                .totalRevenue(netMajor)
                .capturedRevenue(FareService.minorToMajorDouble(capturedRevenueMinor))
                .refundedAmount(FareService.minorToMajorDouble(refundedAmountMinor))
                .netRevenue(netMajor)
                .pendingRefundAmount(FareService.minorToMajorDouble(pendingRefundAmountMinor))
                .failedRefundCount(failedRefundCount)
                .capturedRevenueMinor(capturedRevenueMinor)
                .refundedAmountMinor(refundedAmountMinor)
                .netRevenueMinor(netRevenueMinor)
                .bookingGrossMinor(bookingGrossMinor)
                .ledgerDiscrepancyMinor(ledgerDiscrepancyMinor)
                .cancellationRate(cancellationRateCompat)
                .cancellationRateMeasured(cancellationRateMeasured)
                .totalSeatLegs(globalTotalSeatLegs)
                .bookedSeatLegs(globalBookedSeatLegs)
                .overallOccupancyRate(overallOccupancy)
                .occupancyDataStatus(globalTotalSeatLegs > 0 ? "MEASURED" : "NO_CAPACITY_DATA")
                .totalHoldsCount(totalHolds)
                .confirmedHoldsCount(confirmedHolds)
                .holdConversionRatePercent(holdConversionRate)
                .activeRacCount(activeRac)
                .activeWaitlistCount(activeWl)
                .openReconciliationExceptions(openExceptions)
                .recentBookingsTrend(dailyTrends)
                .topTrainsOccupancy(occupancyMetrics.stream().limit(10).toList())
                .revenueByClass(revenueByClass)
                .classMetrics(classMetrics)
                .build();
    }
}
