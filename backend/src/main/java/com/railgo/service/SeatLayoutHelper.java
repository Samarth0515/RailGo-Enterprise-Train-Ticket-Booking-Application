package com.railgo.service;

import com.railgo.entity.Coach;
import com.railgo.entity.CoachType;
import com.railgo.entity.Seat;
import com.railgo.entity.SeatType;

import java.util.ArrayList;
import java.util.List;

/**
 * Shared berth layout builder for standard Indian coach configurations.
 */
public final class SeatLayoutHelper {

    private SeatLayoutHelper() {}

    public static List<Seat> buildSeatsForCoach(Coach coach) {
        List<Seat> seats = new ArrayList<>();
        int totalSeats = coach.getTotalSeats();
        CoachType coachType = coach.getCoachType();
        for (int i = 1; i <= totalSeats; i++) {
            seats.add(Seat.builder()
                    .coach(coach)
                    .seatNumber(i)
                    .seatType(getBerthTypeForSeatNumber(coachType, i))
                    .build());
        }
        return seats;
    }

    public static SeatType getBerthTypeForSeatNumber(CoachType coachType, int seatNumber) {
        if (coachType == CoachType.CHAIR_CAR || coachType == CoachType.SECOND_SEATING) {
            int mod = seatNumber % 5;
            if (mod == 1 || mod == 0) return SeatType.WINDOW;
            if (mod == 2 || mod == 4) return SeatType.AISLE;
            return SeatType.MIDDLE_CHAIR;
        }

        if (coachType == CoachType.FIRST_AC) {
            int mod = seatNumber % 4;
            if (mod == 1 || mod == 2) return SeatType.LOWER;
            return SeatType.UPPER;
        }

        if (coachType == CoachType.TWO_TIER_AC) {
            int mod = seatNumber % 6;
            if (mod == 1 || mod == 2) return SeatType.LOWER;
            if (mod == 3 || mod == 4) return SeatType.UPPER;
            if (mod == 5) return SeatType.SIDE_LOWER;
            return SeatType.SIDE_UPPER;
        }

        int mod = seatNumber % 8;
        return switch (mod) {
            case 1, 4 -> SeatType.LOWER;
            case 2, 5 -> SeatType.MIDDLE;
            case 3, 6 -> SeatType.UPPER;
            case 7 -> SeatType.SIDE_LOWER;
            default -> SeatType.SIDE_UPPER;
        };
    }
}
