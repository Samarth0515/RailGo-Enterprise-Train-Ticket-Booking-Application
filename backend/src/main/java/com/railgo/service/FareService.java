package com.railgo.service;

import com.railgo.entity.CoachType;
import com.railgo.entity.QuotaCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;

@Service
public class FareService {

    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final BigDecimal MIN_BASE_FARE_PER_PASSENGER = new BigDecimal("120.00");
    private static final BigDecimal DEFAULT_MIN_DISTANCE_KM = new BigDecimal("100.00");

    @Value("${app.booking.reservation-fee:40.0}")
    private double defaultReservationFee;

    @Value("${app.booking.gst-rate-ac:0.05}")
    private double acGstRate;

    @Value("${app.booking.cancellation-fee:100.0}")
    private double defaultCancellationFee;

    @Value("${app.booking.fare-policy-version:2026.1}")
    private String farePolicyVersion = "2026.1";

    public static class FareBreakdown {
        private final BigDecimal baseFareDecimal;
        private final BigDecimal reservationFeeDecimal;
        private final BigDecimal gstDecimal;
        private final BigDecimal totalFareDecimal;
        private final long baseFareMinor;
        private final long reservationFeeMinor;
        private final long gstMinor;
        private final long totalFareMinor;
        private final String policyVersion;

        public FareBreakdown(
                BigDecimal baseFareDecimal,
                BigDecimal reservationFeeDecimal,
                BigDecimal gstDecimal,
                BigDecimal totalFareDecimal,
                String policyVersion) {
            this.baseFareDecimal = baseFareDecimal.setScale(2, RoundingMode.HALF_UP);
            this.reservationFeeDecimal = reservationFeeDecimal.setScale(2, RoundingMode.HALF_UP);
            this.gstDecimal = gstDecimal.setScale(2, RoundingMode.HALF_UP);
            this.totalFareDecimal = totalFareDecimal.setScale(2, RoundingMode.HALF_UP);
            this.baseFareMinor = toMinorUnits(this.baseFareDecimal);
            this.reservationFeeMinor = toMinorUnits(this.reservationFeeDecimal);
            this.gstMinor = toMinorUnits(this.gstDecimal);
            this.totalFareMinor = toMinorUnits(this.totalFareDecimal);
            this.policyVersion = policyVersion;
        }

        public double getBaseFare() {
            return baseFareDecimal.doubleValue();
        }

        public double getReservationFee() {
            return reservationFeeDecimal.doubleValue();
        }

        public double getGst() {
            return gstDecimal.doubleValue();
        }

        public double getTotalFare() {
            return totalFareDecimal.doubleValue();
        }

        public BigDecimal getBaseFareDecimal() {
            return baseFareDecimal;
        }

        public BigDecimal getReservationFeeDecimal() {
            return reservationFeeDecimal;
        }

        public BigDecimal getGstDecimal() {
            return gstDecimal;
        }

        public BigDecimal getTotalFareDecimal() {
            return totalFareDecimal;
        }

        public long getBaseFareMinor() {
            return baseFareMinor;
        }

        public long getReservationFeeMinor() {
            return reservationFeeMinor;
        }

        public long getGstMinor() {
            return gstMinor;
        }

        public long getTotalFareMinor() {
            return totalFareMinor;
        }

        public String getPolicyVersion() {
            return policyVersion;
        }
    }

    public String getFarePolicyVersion() {
        return farePolicyVersion != null && !farePolicyVersion.isBlank() ? farePolicyVersion : "2026.1";
    }

    public FareBreakdown calculateFare(double distanceKm, CoachType coachType, int passengerCount) {
        return calculateFare(distanceKm, coachType, passengerCount, QuotaCode.GENERAL, BigDecimal.ZERO);
    }

    public FareBreakdown calculateFare(
            double distanceKm,
            CoachType coachType,
            int passengerCount,
            QuotaCode quotaCode,
            BigDecimal tatkalFeeRate) {
        BigDecimal dist = distanceKm <= 0
                ? DEFAULT_MIN_DISTANCE_KM
                : BigDecimal.valueOf(distanceKm);
        int count = passengerCount <= 0 ? 1 : passengerCount;

        BigDecimal ratePerKm = BigDecimal.valueOf(coachType.getBaseRatePerKm());
        BigDecimal perPassengerBase = dist.multiply(ratePerKm).setScale(2, RoundingMode.HALF_UP);
        if (perPassengerBase.compareTo(MIN_BASE_FARE_PER_PASSENGER) < 0) {
            perPassengerBase = MIN_BASE_FARE_PER_PASSENGER;
        }

        BigDecimal countBd = BigDecimal.valueOf(count);
        BigDecimal totalBaseFare = perPassengerBase.multiply(countBd).setScale(2, RoundingMode.HALF_UP);
        if (quotaCode == QuotaCode.TATKAL && tatkalFeeRate != null && tatkalFeeRate.compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal surcharge = totalBaseFare.multiply(tatkalFeeRate).setScale(2, RoundingMode.HALF_UP);
            totalBaseFare = totalBaseFare.add(surcharge);
        }

        BigDecimal totalReservationFee = BigDecimal.valueOf(defaultReservationFee)
                .multiply(countBd)
                .setScale(2, RoundingMode.HALF_UP);

        boolean isAc = coachType == CoachType.FIRST_AC
                || coachType == CoachType.TWO_TIER_AC
                || coachType == CoachType.THREE_TIER_AC
                || coachType == CoachType.CHAIR_CAR;

        BigDecimal totalGst = isAc
                ? totalBaseFare.add(totalReservationFee)
                        .multiply(BigDecimal.valueOf(acGstRate))
                        .setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

        BigDecimal totalFare = totalBaseFare.add(totalReservationFee).add(totalGst).setScale(2, RoundingMode.HALF_UP);
        return new FareBreakdown(totalBaseFare, totalReservationFee, totalGst, totalFare, getFarePolicyVersion());
    }

    public double calculateCancellationRefund(double totalAmount, CoachType coachType) {
        BigDecimal total = BigDecimal.valueOf(totalAmount);
        BigDecimal fee = BigDecimal.valueOf(getCancellationFee(coachType));
        BigDecimal refund = total.subtract(fee);
        if (refund.compareTo(BigDecimal.ZERO) < 0) {
            refund = BigDecimal.ZERO;
        }
        return refund.setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    public double getCancellationFee(CoachType coachType) {
        return switch (coachType) {
            case FIRST_AC -> 240.0;
            case TWO_TIER_AC -> 200.0;
            case THREE_TIER_AC, CHAIR_CAR -> 180.0;
            case SLEEPER -> 120.0;
            case SECOND_SEATING -> 60.0;
        };
    }

    public static long toMinorUnits(BigDecimal rupees) {
        return rupees.setScale(2, RoundingMode.HALF_UP).multiply(HUNDRED).longValueExact();
    }

    public static double minorToMajorDouble(long minorUnits) {
        return BigDecimal.valueOf(minorUnits).divide(HUNDRED, 2, RoundingMode.HALF_UP).doubleValue();
    }
}
