import React from 'react';
import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';

import { TrainCard } from '../components/train/TrainCard';
import { AdminDashboardPage } from '../pages/admin/AdminDashboardPage';
import { MyBookingsPage } from '../pages/MyBookingsPage';
import App from '../App';

const mockUseAuth = vi.fn();
const mockUpdateBookingState = vi.fn();
const mockGetDashboardStats = vi.fn();
const mockGetMyBookingsPaged = vi.fn();

vi.mock('../context/AuthContext', () => ({
  useAuth: () => mockUseAuth(),
  AuthProvider: ({ children }) => <>{children}</>,
}));

vi.mock('../context/BookingContext', () => ({
  useBooking: () => ({
    bookingState: { passengers: [], selectedSeats: [] },
    updateBookingState: mockUpdateBookingState,
    clearBooking: vi.fn(),
  }),
  BookingProvider: ({ children }) => <>{children}</>,
}));

vi.mock('../services/adminService', () => ({
  adminService: {
    getDashboardStats: (...args) => mockGetDashboardStats(...args),
  },
}));

vi.mock('../services/bookingService', () => ({
  bookingService: {
    getMyBookingsPaged: (...args) => mockGetMyBookingsPaged(...args),
  },
}));

vi.mock('../services/trainService', () => ({
  trainService: {
    getStations: vi.fn().mockResolvedValue([]),
    getTrainDetails: vi.fn().mockResolvedValue({ stops: [] }),
  },
}));

vi.mock('../services/userService', () => ({
  userService: {
    getUnreadNotificationCount: vi.fn().mockResolvedValue({ unreadCount: 0 }),
  },
}));

describe('RailGo Phase 9 Frontend Verification Suite', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    mockUseAuth.mockReturnValue({
      isAuthenticated: true,
      isAdmin: false,
      loading: false,
      user: { id: 10, name: 'Test Traveler', email: 'traveler@railgo.test', role: 'ROLE_USER' },
      logout: vi.fn(),
    });
  });

  it('renders TrainCard with Admin-entered operational advisory banner and RAC queue badge', () => {
    const trainResult = {
      scheduleId: 101,
      trainId: 12,
      trainNumber: '12951',
      trainName: 'Tejas Rajdhani',
      trainType: 'RAJDHANI',
      fromStationId: 1,
      fromStationCode: 'MMCT',
      fromStationName: 'Mumbai Central',
      departureTime: '17:00',
      toStationId: 2,
      toStationCode: 'NDLS',
      toStationName: 'New Delhi',
      arrivalTime: '08:30',
      duration: '15h 30m',
      distanceKm: 1384,
      stopsCount: 5,
      journeyDate: '2026-12-10',
      boardingDate: '2026-12-10',
      arrivalDate: '2026-12-11',
      runsOnDays: 'ALL',
      operationalAdvisorySource: 'ADMIN_ENTERED',
      delayMinutes: 45,
      platformOverride: 'PF-4',
      operationalReason: 'Track speed restriction',
      classes: [
        {
          coachType: 'THREE_TIER_AC',
          classCode: '3A',
          displayName: 'AC 3 Tier',
          baseFare: 1800,
          totalFare: 1930,
          availableSeats: 0,
          availabilityState: 'RAC',
          statusBadge: 'RAC 2',
          quotaCode: 'GENERAL',
          racAvailable: true,
          waitlistAvailable: false,
        },
      ],
    };

    render(
      <MemoryRouter>
        <TrainCard trainResult={trainResult} />
      </MemoryRouter>
    );

    expect(screen.getByText('Tejas Rajdhani')).toBeInTheDocument();
    expect(screen.getByText(/Admin-entered update/i)).toBeInTheDocument();
    expect(screen.getByText(/Delay: \+45 min/i)).toBeInTheDocument();
    expect(screen.getByText(/Platform: PF-4/i)).toBeInTheDocument();
    expect(screen.getByText('RAC 2')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Book RAC 2 Ticket/i })).toBeInTheDocument();
  });

  it('displays honest N/A occupancy on AdminDashboardPage when inventory capacity denominator is empty', async () => {
    mockUseAuth.mockReturnValue({
      isAuthenticated: true,
      isAdmin: true,
      loading: false,
      user: { id: 1, name: 'Admin User', email: 'admin@railgo.test', role: 'ROLE_ADMIN' },
      logout: vi.fn(),
    });
    mockGetDashboardStats.mockResolvedValue({
      filterFrom: '2026-11-08',
      filterTo: '2026-12-07',
      totalUsers: 2,
      activeUsers: 2,
      disabledUsers: 0,
      totalTrains: 1,
      activeTrains: 0,
      activeSchedulesInRange: 0,
      cancelledSchedulesInRange: 0,
      totalBookings: 0,
      confirmedBookings: 0,
      cancelledBookings: 0,
      cancellationRateMeasured: null,
      capturedRevenue: 0,
      refundedAmount: 0,
      netRevenue: 0,
      pendingRefundAmount: 0,
      failedRefundCount: 0,
      ledgerDiscrepancyMinor: 0,
      totalSeatLegs: 0,
      bookedSeatLegs: 0,
      overallOccupancyRate: null,
      occupancyDataStatus: 'NO_CAPACITY_DATA',
      totalHoldsCount: 0,
      confirmedHoldsCount: 0,
      holdConversionRatePercent: null,
      activeRacCount: 0,
      activeWaitlistCount: 0,
      openReconciliationExceptions: 0,
      recentBookingsTrend: [],
      classMetrics: [],
      topTrainsOccupancy: [
        {
          trainNumber: '12608',
          trainName: 'Draft Express',
          trainStatus: 'DRAFT',
          totalCoaches: 0,
          totalSeats: 0,
          totalSeatLegs: 0,
          bookedSeatLegs: 0,
          schedulesCount: 0,
          cancelledSchedulesCount: 0,
          occupancyPercentage: null,
        },
      ],
    });

    render(
      <MemoryRouter>
        <AdminDashboardPage />
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByText('NO CAPACITY INVENTORY IN RANGE')).toBeInTheDocument();
    });
    expect(screen.getByText('No seat-leg capacity generated in range')).toBeInTheDocument();
    expect(screen.getByText('N/A (No inventory)')).toBeInTheDocument();
    expect(screen.queryByText('100 seats')).not.toBeInTheDocument();
  });

  it('renders MyBookingsPage with admin operational advisory strip and tab counts', async () => {
    mockGetMyBookingsPaged.mockResolvedValue({
      items: [
        {
          pnr: '7788990011',
          trainName: 'Deccan Express',
          trainNumber: '12123',
          coachType: 'THREE_TIER_AC',
          classCode: '3A',
          quotaCode: 'GENERAL',
          fromStationCode: 'CSMT',
          fromStationName: 'Mumbai CSMT',
          toStationCode: 'PUNE',
          toStationName: 'Pune Jn',
          departureTime: '07:00',
          arrivalTime: '10:25',
          boardingDate: '2026-12-10',
          arrivalDate: '2026-12-10',
          status: 'CONFIRMED',
          tripCategory: 'UPCOMING',
          supportReference: 'RG-SUP-7788990011',
          totalAmount: 1615,
          operationalAdvisorySource: 'ADMIN_ENTERED',
          runStatus: 'ACTIVE',
          delayMinutes: 20,
          platformOverride: 'PF-2',
          operationalReason: 'Signal maintenance',
          passengers: [
            { id: 1, name: 'Test Traveler', age: 29, gender: 'MALE', status: 'CONFIRMED', reservationStatus: 'CNF', allocatedCoach: 'B1', allocatedSeatNumber: 12 },
          ],
          timeline: [],
          refunds: [],
        },
      ],
      totalPages: 1,
      totalElements: 1,
      allCount: 1,
      upcomingCount: 1,
      completedCount: 0,
      pendingCount: 0,
      cancelledCount: 0,
    });

    render(
      <MemoryRouter>
        <MyBookingsPage />
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByText('7788990011')).toBeInTheDocument();
    });
    expect(screen.getByText(/Admin-entered update/i)).toBeInTheDocument();
    expect(screen.getByText(/Delay: \+20 min/i)).toBeInTheDocument();
    expect(screen.getByText(/Platform: PF-2/i)).toBeInTheDocument();
  });

  it('redirects unauthenticated access on protected /my-bookings route to /login', async () => {
    mockUseAuth.mockReturnValue({
      isAuthenticated: false,
      isAdmin: false,
      loading: false,
      user: null,
      logout: vi.fn(),
    });

    render(
      <MemoryRouter initialEntries={['/my-bookings']}>
        <App />
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByRole('button', { name: /Sign In/i })).toBeInTheDocument();
    });
  });
});
