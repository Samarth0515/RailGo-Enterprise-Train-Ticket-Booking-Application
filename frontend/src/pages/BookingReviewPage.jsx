import React, { useState, useEffect } from 'react';
import { useNavigate } from 'react-router-dom';
import { useBooking } from '../context/BookingContext';
import { useAuth } from '../context/AuthContext';
import { bookingService } from '../services/bookingService';
import { BookingStepIndicator } from '../components/booking/BookingStepIndicator';
import { HoldCountdownBanner } from '../components/booking/HoldCountdownBanner';
import { MockPaymentModal } from '../components/booking/MockPaymentModal';
import { Button } from '../components/common/Button';
import { Train, Clock, User, ShieldCheck, ArrowLeft, ArrowRight, AlertCircle } from 'lucide-react';

export const BookingReviewPage = () => {
  const navigate = useNavigate();
  const { bookingState, updateBookingState, clearBooking, resetSeats } = useBooking();
  const { isAuthenticated } = useAuth();

  const [showPaymentModal, setShowPaymentModal] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [errorMessage, setErrorMessage] = useState('');
  const [holdStatus, setHoldStatus] = useState('ACTIVE');
  const [releasingHold, setReleasingHold] = useState(false);
  const [selectedPaymentMethod, setSelectedPaymentMethod] = useState('UPI');
  const [pendingBooking, setPendingBooking] = useState(null);

  useEffect(() => {
    if (!bookingState.scheduleId || !bookingState.passengers?.length) {
      navigate('/');
      return;
    }
    if (bookingState.holdId) {
      bookingService.getHold(bookingState.holdId)
        .then((hold) => {
          setHoldStatus(hold.status);
          if (hold.fareQuote) {
            updateBookingState({
              holdExpiresAt: hold.expiresAt,
              baseFare: hold.fareQuote.baseFare,
              reservationFee: hold.fareQuote.reservationFee,
              gst: hold.fareQuote.gst,
              totalAmount: hold.fareQuote.totalAmount,
              farePolicyVersion: hold.fareQuote.policyVersion || bookingState.farePolicyVersion,
            });
          }
        })
        .catch(() => setHoldStatus('EXPIRED'));
    }
  }, [bookingState.scheduleId, bookingState.passengers?.length, bookingState.holdId, navigate]);

  const isHoldExpired = Boolean(
    bookingState.holdId &&
    (holdStatus === 'EXPIRED' || holdStatus === 'RELEASED' ||
      (bookingState.holdExpiresAt && Date.parse(bookingState.holdExpiresAt) <= Date.now()))
  );

  const handleReleaseHoldAndReselect = async () => {
    setReleasingHold(true);
    try {
      if (bookingState.holdId) {
        await bookingService.releaseHold(bookingState.holdId);
      }
    } catch {
      // Ignore already expired/released hold
    } finally {
      resetSeats();
      setReleasingHold(false);
      navigate('/booking/seats');
    }
  };

  const handleContinueToPayment = async () => {
    if (pendingBooking && pendingBooking.status === 'PENDING' && pendingBooking.paymentOrder) {
      setShowPaymentModal(true);
      return;
    }

    setSubmitting(true);
    setErrorMessage('');

    try {
      const idempotencyKey = bookingState.bookingIdempotencyKey || (
        (typeof crypto !== 'undefined' && crypto.randomUUID)
          ? `book-${crypto.randomUUID()}`
          : `book-${Date.now()}-${Math.random().toString(36).slice(2)}`
      );
      if (!bookingState.bookingIdempotencyKey) {
        updateBookingState({ bookingIdempotencyKey: idempotencyKey });
      }

      const payload = {
        scheduleId: bookingState.scheduleId,
        fromStationId: bookingState.fromStation.id,
        toStationId: bookingState.toStation.id,
        coachType: bookingState.coachType,
        quotaCode: bookingState.quotaCode || 'GENERAL',
        allowQueueBooking: Boolean(bookingState.queueBooking),
        holdId: bookingState.holdId || null,
        idempotencyKey,
        passengers: bookingState.passengers.map(p => ({
          name: p.name,
          age: p.age,
          gender: p.gender,
          seatPreference: p.seatPreference,
          seatId: p.seatId,
          coachNumber: p.coachNumber,
          seatNumber: p.seatNumber,
        })),
        paymentMethod: selectedPaymentMethod,
      };

      const response = await bookingService.createBooking(payload, idempotencyKey);
      if (response.holdId && !bookingState.holdId) {
        updateBookingState({
          holdId: response.holdId,
          holdExpiresAt: response.paymentOrder?.expiresAt || bookingState.holdExpiresAt,
        });
      }

      if (response.status === 'CONFIRMED') {
        clearBooking();
        navigate(`/booking/confirmation/${response.pnr}`, { state: { booking: response } });
        return;
      }

      setPendingBooking(response);
      setShowPaymentModal(true);
    } catch (err) {
      console.error('Booking initiation error:', err);
      const msg = err.response?.data?.message || 'Unable to initiate booking order. The hold may have expired or seats changed.';
      setErrorMessage(msg);
      if (msg.toLowerCase().includes('expired') || msg.toLowerCase().includes('released')) {
        setHoldStatus('EXPIRED');
      }
    } finally {
      setSubmitting(false);
    }
  };

  const handlePaymentConfirmed = async () => {
    setShowPaymentModal(false);
    if (!pendingBooking?.pnr) return;
    try {
      const confirmed = await bookingService.getBookingByPnr(pendingBooking.pnr);
      clearBooking();
      navigate(`/booking/confirmation/${confirmed.pnr}`, { state: { booking: confirmed } });
    } catch {
      clearBooking();
      navigate(`/booking/confirmation/${pendingBooking.pnr}`);
    }
  };

  const [lastOrderFailed, setLastOrderFailed] = useState(false);

  const handlePaymentFailed = () => {
    setLastOrderFailed(true);
    setHoldStatus('EXPIRED');
    updateBookingState({ bookingIdempotencyKey: null });
    setErrorMessage('Payment failed at gateway and the seat hold was released. Please reselect seats to try again.');
  };

  return (
    <div className="max-w-5xl mx-auto px-4 sm:px-6 lg:px-8 py-8 space-y-6">
      <button
        onClick={() => navigate(-1)}
        className="inline-flex items-center gap-2 text-xs font-semibold text-slate-500 hover:text-slate-800 transition-colors"
      >
        <ArrowLeft className="w-4 h-4" />
        <span>Back to passenger details</span>
      </button>

      <BookingStepIndicator currentStep={3} />

      <HoldCountdownBanner
        holdId={bookingState.holdId}
        holdExpiresAt={bookingState.holdExpiresAt}
        farePolicyVersion={bookingState.farePolicyVersion}
        holdStatus={holdStatus}
        releasing={releasingHold}
        onRelease={handleReleaseHoldAndReselect}
        onReselect={handleReleaseHoldAndReselect}
      />

      {errorMessage && (
        <div className="bg-rose-50 border border-rose-200 text-rose-800 px-4 py-3 rounded-2xl flex items-center gap-3 text-xs">
          <AlertCircle className="w-4 h-4 text-rose-600 shrink-0" />
          <span>{errorMessage}</span>
        </div>
      )}

      <div className="grid grid-cols-1 md:grid-cols-12 gap-8 items-start">
        {/* Left Itinerary Card */}
        <div className="md:col-span-8 space-y-6">
          {/* Journey Card */}
          <div className="bg-white rounded-3xl border border-slate-200/90 p-6 sm:p-8 shadow-subtle space-y-6">
            <div className="flex items-center justify-between pb-4 border-b border-slate-100">
              <div className="flex items-center gap-3">
                <div className="w-10 h-10 rounded-2xl bg-blue-50 text-blue-600 flex items-center justify-center font-bold">
                  <Train className="w-5 h-5" />
                </div>
                <div>
                  <h3 className="text-lg font-bold text-slate-900 tracking-tight">
                    {bookingState.train?.trainName}
                  </h3>
                  <p className="text-xs text-slate-500 font-semibold">
                    Train #{bookingState.train?.trainNumber} • {bookingState.classDisplayName || bookingState.classCode} ({bookingState.coachType}) • Quota: {bookingState.quotaCode || 'GENERAL'}
                  </p>
                </div>
              </div>

              <span className="text-xs font-bold text-blue-700 bg-blue-50 border border-blue-200 px-3 py-1 rounded-full">
                Date: {bookingState.journeyDate}
              </span>
            </div>

            {/* Departure / Arrival Timeline */}
            <div className="grid grid-cols-3 items-center py-2">
              <div>
                <span className="text-2xl font-black text-slate-900">{bookingState.departureTime}</span>
                <p className="text-sm font-bold text-slate-800 mt-0.5">{bookingState.fromStation?.name}</p>
                <span className="text-xs font-semibold text-slate-400">({bookingState.fromStation?.code})</span>
              </div>

              <div className="flex flex-col items-center">
                <span className="text-xs font-semibold text-slate-400 mb-1 flex items-center gap-1">
                  <Clock className="w-3.5 h-3.5" />
                  {bookingState.duration}
                </span>
                <div className="w-full h-0.5 bg-slate-200 relative">
                  <div className="absolute w-2 h-2 rounded-full bg-blue-600 left-0 -top-[3px]"></div>
                  <div className="absolute w-2 h-2 rounded-full bg-blue-600 right-0 -top-[3px]"></div>
                </div>
              </div>

              <div className="text-right">
                <span className="text-2xl font-black text-slate-900">{bookingState.arrivalTime}</span>
                <p className="text-sm font-bold text-slate-800 mt-0.5">{bookingState.toStation?.name}</p>
                <span className="text-xs font-semibold text-slate-400">({bookingState.toStation?.code})</span>
              </div>
            </div>

            {/* Passengers Table */}
            <div className="pt-4 border-t border-slate-100">
              <h4 className="text-xs font-bold uppercase tracking-wider text-slate-400 mb-3">
                {bookingState.queueBooking ? 'Passengers & Queue Reservation' : 'Held Passenger Berths'}
              </h4>
              <div className="space-y-2">
                {bookingState.passengers?.map((p, idx) => (
                  <div
                    key={idx}
                    className="flex items-center justify-between p-3 rounded-xl bg-slate-50 border border-slate-200/60 text-xs"
                  >
                    <div className="flex items-center gap-2.5">
                      <User className="w-4 h-4 text-blue-600" />
                      <span className="font-bold text-slate-900">{p.name}</span>
                      <span className="text-slate-400">({p.age} yrs • {p.gender})</span>
                    </div>

                    <div className={`font-bold px-2.5 py-0.5 rounded-lg ${
                      p.coachNumber && p.seatNumber
                        ? 'text-blue-700 bg-blue-100/70'
                        : 'text-amber-800 bg-amber-100/80'
                    }`}>
                      {p.coachNumber && p.seatNumber
                        ? `Coach ${p.coachNumber} • Seat ${p.seatNumber} (${p.seatPreference})`
                        : `Queue Ticket (${bookingState.queueBadge || 'RAC / WL'}) — Pending Payment`}
                    </div>
                  </div>
                ))}
              </div>
            </div>

            {/* Cancellation Notice */}
            <div className="p-4 rounded-2xl bg-amber-50/70 border border-amber-200/80 text-xs text-amber-800 space-y-1">
              <p className="font-bold">Indian Railways Cancellation & Refund Guarantee</p>
              <p className="text-amber-700 leading-relaxed">
                Confirmed bookings cancelled outside the cutoff window receive automated refund calculation (exact fee and cutoff previewed before confirming cancellation).
              </p>
            </div>
          </div>
        </div>

        {/* Right Checkout Action Card */}
        <div className="md:col-span-4 space-y-4">
          <div className="bg-white rounded-3xl border border-slate-200/90 p-6 shadow-subtle space-y-5">
            <h3 className="text-sm font-bold uppercase tracking-wider text-slate-400">Payment Breakdown</h3>

            <div className="space-y-2.5 text-xs text-slate-600">
              <div className="flex justify-between">
                <span>Base Fare</span>
                <span className="font-semibold text-slate-900">₹{Math.round(bookingState.baseFare)}</span>
              </div>
              <div className="flex justify-between">
                <span>Reservation Charge</span>
                <span className="font-semibold text-slate-900">₹{Math.round(bookingState.reservationFee)}</span>
              </div>
              <div className="flex justify-between">
                <span>GST (5%)</span>
                <span className="font-semibold text-slate-900">₹{Math.round(bookingState.gst)}</span>
              </div>

              <div className="pt-3 border-t border-slate-200 flex justify-between items-center text-sm">
                <span className="font-extrabold text-slate-900">Grand Total</span>
                <span className="text-2xl font-black text-blue-600">₹{Math.round(bookingState.totalAmount)}</span>
              </div>
            </div>

            {/* Payment Method Selector */}
            <div className="space-y-2 pt-2 border-t border-slate-100">
              <span className="text-xs font-bold text-slate-600 block">Payment Method</span>
              <div className="grid grid-cols-2 gap-2 text-xs">
                {[
                  { id: 'UPI', label: 'UPI / QR' },
                  { id: 'CARD', label: 'Debit / Credit' },
                  { id: 'NET_BANKING', label: 'Net Banking' },
                  { id: 'WALLET', label: 'Wallet' },
                ].map((m) => (
                  <button
                    key={m.id}
                    type="button"
                    disabled={Boolean(pendingBooking)}
                    onClick={() => setSelectedPaymentMethod(m.id)}
                    className={`px-3 py-2 rounded-xl border font-bold transition-all ${
                      selectedPaymentMethod === m.id
                        ? 'border-blue-600 bg-blue-50 text-blue-800'
                        : 'border-slate-200 text-slate-600 hover:bg-slate-50'
                    }`}
                  >
                    {m.label}
                  </button>
                ))}
              </div>
            </div>

            <Button
              onClick={handleContinueToPayment}
              loading={submitting}
              disabled={isHoldExpired}
              variant="primary"
              size="lg"
              fullWidth
              className="rounded-2xl shadow-md text-base"
            >
              <span>
                {isHoldExpired
                  ? 'Hold Expired — Reselect Seats'
                  : pendingBooking?.status === 'PENDING'
                    ? 'Resume Payment Verification'
                    : 'Continue to Payment'}
              </span>
              {!isHoldExpired && <ArrowRight className="w-4 h-4 ml-1.5" />}
            </Button>

            <div className="flex items-center justify-center gap-1.5 text-slate-400 text-xs text-center pt-2">
              <ShieldCheck className="w-4 h-4 text-emerald-600" />
              <span>Verified 256-bit Bank Grade Security</span>
            </div>
          </div>
        </div>
      </div>

      {/* Verified Sandbox Payment Gateway Modal */}
      <MockPaymentModal
        isOpen={showPaymentModal}
        onClose={() => {
          setShowPaymentModal(false);
          if (lastOrderFailed) {
            setPendingBooking(null);
            setLastOrderFailed(false);
          }
        }}
        pendingBooking={pendingBooking}
        onConfirmed={handlePaymentConfirmed}
        onFailed={handlePaymentFailed}
        onPendingUpdated={(updated) => setPendingBooking((prev) => prev ? { ...prev, paymentOrder: updated } : prev)}
      />
    </div>
  );
};
