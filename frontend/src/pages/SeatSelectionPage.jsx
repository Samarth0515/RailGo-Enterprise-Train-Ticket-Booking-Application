import React, { useState, useEffect, useCallback } from 'react';
import { useNavigate } from 'react-router-dom';
import { useBooking } from '../context/BookingContext';
import { useAuth } from '../context/AuthContext';
import { trainService } from '../services/trainService';
import { bookingService } from '../services/bookingService';
import { BookingStepIndicator } from '../components/booking/BookingStepIndicator';
import { CoachSeatMap } from '../components/seat/CoachSeatMap';
import { FareSummaryCard } from '../components/booking/FareSummaryCard';
import { ArrowLeft, AlertCircle } from 'lucide-react';

export const SeatSelectionPage = () => {
  const navigate = useNavigate();
  const { bookingState, updateBookingState } = useBooking();
  const { isAuthenticated } = useAuth();

  const [coaches, setCoaches] = useState([]);
  const [loading, setLoading] = useState(true);
  const [seatMapError, setSeatMapError] = useState('');
  const [lockError, setLockError] = useState('');
  const [locking, setLocking] = useState(false);

  const refreshAuthoritativeQuote = useCallback(async (seatCount) => {
    if (!seatCount || seatCount <= 0) {
      updateBookingState({ baseFare: 0, reservationFee: 0, gst: 0, totalAmount: 0 });
      return;
    }
    try {
      if (isAuthenticated && bookingState.scheduleId && bookingState.fromStation?.id && bookingState.toStation?.id && bookingState.coachType) {
        const quote = await bookingService.getQuote({
          scheduleId: bookingState.scheduleId,
          fromStationId: bookingState.fromStation.id,
          toStationId: bookingState.toStation.id,
          coachType: bookingState.coachType,
          passengerCount: seatCount,
          quotaCode: bookingState.quotaCode || 'GENERAL',
        });
        updateBookingState({
          baseFare: quote.baseFare,
          reservationFee: quote.reservationFee,
          gst: quote.gst,
          totalAmount: quote.totalAmount,
          farePolicyVersion: quote.policyVersion || '',
        });
        return;
      }
    } catch {
      // Fallback to search-card authoritative per-passenger total if anonymous before login
    }
    const totalPerPax = bookingState.totalFarePerPassenger || 0;
    updateBookingState({
      baseFare: Math.round(totalPerPax * seatCount * 0.85),
      reservationFee: 40 * seatCount,
      gst: Math.max(0, Math.round(totalPerPax * seatCount - Math.round(totalPerPax * seatCount * 0.85) - 40 * seatCount)),
      totalAmount: Math.round(totalPerPax * seatCount),
    });
  }, [isAuthenticated, bookingState.scheduleId, bookingState.fromStation?.id, bookingState.toStation?.id, bookingState.coachType, bookingState.totalFarePerPassenger]);

  const fetchSeatMap = useCallback(async () => {
    setLoading(true);
    setSeatMapError('');
    try {
      const data = await trainService.getCoachSeatMap(
        bookingState.scheduleId,
        bookingState.fromStation?.id,
        bookingState.toStation?.id
      );
      const relevantCoaches = data.coaches?.filter(
        c => !bookingState.coachType || c.coachType === bookingState.coachType
      ) || data.coaches;

      setCoaches(relevantCoaches || []);

      const validSeatIds = new Set(
        (relevantCoaches || []).flatMap(c => (c.seats || []).map(s => s.seatId))
      );
      const currentSeats = bookingState.selectedSeats || [];
      const validSelected = currentSeats.filter(s => validSeatIds.has(s.seatId));
      if (validSelected.length !== currentSeats.length) {
        updateBookingState({
          selectedSeats: validSelected,
          passengers: [],
        });
        await refreshAuthoritativeQuote(validSelected.length);
      }
    } catch (err) {
      console.error('Error fetching seat map:', err);
      setSeatMapError(err.response?.data?.message || 'Could not load coach seat map for this train segment.');
    } finally {
      setLoading(false);
    }
  }, [bookingState.scheduleId, bookingState.fromStation?.id, bookingState.toStation?.id, bookingState.coachType]);

  useEffect(() => {
    if (!bookingState.scheduleId) {
      navigate('/');
      return;
    }
    fetchSeatMap();
  }, [bookingState.scheduleId, bookingState.fromStation?.id, bookingState.toStation?.id, bookingState.coachType, navigate]);

  const handleSeatToggle = (seatObj) => {
    setLockError('');
    const exists = bookingState.selectedSeats.some(s => s.seatId === seatObj.seatId);
    let updated;

    if (exists) {
      updated = bookingState.selectedSeats.filter(s => s.seatId !== seatObj.seatId);
    } else {
      if (bookingState.selectedSeats.length >= 6) {
        setLockError('You can select a maximum of 6 passengers per booking.');
        return;
      }
      updated = [...bookingState.selectedSeats, seatObj];
    }

    updateBookingState({ selectedSeats: updated });
    refreshAuthoritativeQuote(updated.length);
  };

  const handleClearSeats = () => {
    setLockError('');
    updateBookingState({
      selectedSeats: [],
      passengers: [],
      baseFare: 0,
      reservationFee: 0,
      gst: 0,
      totalAmount: 0,
    });
  };

  const handleProceed = async () => {
    if (bookingState.selectedSeats.length === 0 || locking) return;

    if (!isAuthenticated) {
      navigate('/login?redirect=/booking/seats');
      return;
    }

    setLocking(true);
    setLockError('');

    try {
      // Release previous user hold cleanly before reserving newly selected seats
      if (bookingState.holdId) {
        try {
          await bookingService.releaseHold(bookingState.holdId);
        } catch {
          // Ignore already expired/released prior holds
        }
      }

      const seatIds = bookingState.selectedSeats.map(s => s.seatId);
      const idempotencyKey = (typeof crypto !== 'undefined' && crypto.randomUUID)
        ? `hold-${crypto.randomUUID()}`
        : `hold-${Date.now()}-${Math.random().toString(36).slice(2)}`;

      const hold = await bookingService.createHold(
        {
          scheduleId: bookingState.scheduleId,
          fromStationId: bookingState.fromStation?.id,
          toStationId: bookingState.toStation?.id,
          coachType: bookingState.coachType,
          seatIds,
          quotaCode: bookingState.quotaCode || 'GENERAL',
        },
        idempotencyKey
      );

      const q = hold.fareQuote || {};
      const confirmKey = (typeof crypto !== 'undefined' && crypto.randomUUID)
        ? `book-${crypto.randomUUID()}`
        : `book-${Date.now()}-${Math.random().toString(36).slice(2)}`;

      updateBookingState({
        holdId: hold.holdId,
        holdExpiresAt: hold.expiresAt,
        farePolicyVersion: q.policyVersion || '',
        bookingIdempotencyKey: confirmKey,
        baseFare: q.baseFare ?? bookingState.baseFare,
        reservationFee: q.reservationFee ?? bookingState.reservationFee,
        gst: q.gst ?? bookingState.gst,
        totalAmount: q.totalAmount ?? bookingState.totalAmount,
      });

      navigate('/booking/passengers');
    } catch (err) {
      console.error('Failed to create seat hold:', err);
      setLockError(
        err.response?.data?.message ||
        'One or more of your selected seats was just held or booked by another passenger. Refreshing live seat map.'
      );
      await fetchSeatMap();
    } finally {
      setLocking(false);
    }
  };

  return (
    <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 py-8 space-y-6">
      <button
        onClick={() => navigate(-1)}
        className="inline-flex items-center gap-2 text-xs font-semibold text-slate-500 hover:text-slate-800 transition-colors"
      >
        <ArrowLeft className="w-4 h-4" />
        <span>Back to search results</span>
      </button>

      <BookingStepIndicator currentStep={1} />

      {(lockError || seatMapError) && (
        <div className="bg-rose-50 border border-rose-200 text-rose-800 px-4 py-3 rounded-2xl flex items-center gap-3 text-xs">
          <AlertCircle className="w-4 h-4 text-rose-600 shrink-0" />
          <span>{lockError || seatMapError}</span>
        </div>
      )}

      <div className="grid grid-cols-1 lg:grid-cols-12 gap-8 items-start">
        <div className="lg:col-span-8">
          {loading ? (
            <div className="bg-white p-12 rounded-3xl border border-slate-200 text-center">
              <p className="text-sm font-semibold text-slate-500 animate-pulse">
                Loading authentic coach layout...
              </p>
            </div>
          ) : (
            <CoachSeatMap
              coaches={coaches}
              selectedSeats={bookingState.selectedSeats}
              onSeatToggle={handleSeatToggle}
              onClearSeats={handleClearSeats}
              onProceed={handleProceed}
              classCode={bookingState.classCode}
            />
          )}
        </div>

        <div className="lg:col-span-4">
          <FareSummaryCard
            train={bookingState.train}
            fromStation={bookingState.fromStation}
            toStation={bookingState.toStation}
            journeyDate={bookingState.journeyDate}
            departureTime={bookingState.departureTime}
            arrivalTime={bookingState.arrivalTime}
            coachType={bookingState.coachType}
            classCode={bookingState.classCode}
            selectedSeats={bookingState.selectedSeats}
            baseFare={bookingState.baseFare}
            reservationFee={bookingState.reservationFee}
            gst={bookingState.gst}
            totalAmount={bookingState.totalAmount}
            totalFarePerPassenger={bookingState.totalFarePerPassenger}
          />
        </div>
      </div>
    </div>
  );
};
