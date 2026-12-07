import React, { useEffect, useState } from 'react';
import { useParams, useLocation, Link } from 'react-router-dom';
import { bookingService } from '../services/bookingService';
import { useBooking } from '../context/BookingContext';
import { useAuth } from '../context/AuthContext';
import { Button } from '../components/common/Button';
import { BookingStepIndicator } from '../components/booking/BookingStepIndicator';
import { CheckCircle2, Download, ArrowRight, Printer, QrCode, Clock, XCircle, RefreshCw, AlertTriangle } from 'lucide-react';
import confetti from 'canvas-confetti';

export const BookingConfirmationPage = () => {
  const { pnr } = useParams();
  const location = useLocation();
  const { clearBooking } = useBooking();
  const { user } = useAuth();
  const currentUserId = user?.id ?? null;

  const [booking, setBooking] = useState(location.state?.booking || null);
  const [loading, setLoading] = useState(!location.state?.booking);
  const [downloading, setDownloading] = useState(false);
  const [reconciling, setReconciling] = useState(false);

  useEffect(() => {
    clearBooking();
  }, []);

  useEffect(() => {
    if (booking?.pnr === pnr && booking?.status === 'CONFIRMED') {
      try {
        confetti({
          particleCount: 80,
          spread: 70,
          origin: { y: 0.6 },
        });
      } catch {
        // ignore
      }
    }
  }, [booking?.pnr, booking?.status, pnr]);

  useEffect(() => {
    if (!currentUserId || !pnr) {
      setBooking(null);
      setLoading(false);
      return undefined;
    }

    if (location.state?.booking?.pnr === pnr) {
      setBooking(location.state.booking);
      setLoading(false);
      return undefined;
    }

    const controller = new AbortController();
    setBooking(null);
    setLoading(true);
    bookingService
      .getBookingByPnr(pnr, { signal: controller.signal })
      .then((data) => {
        if (!controller.signal.aborted) {
          setBooking(data);
        }
      })
      .catch((err) => {
        if (err.name !== 'CanceledError' && err.code !== 'ERR_CANCELED') {
          setBooking(null);
        }
      })
      .finally(() => {
        if (!controller.signal.aborted) {
          setLoading(false);
        }
      });

    return () => controller.abort();
  }, [pnr, currentUserId, location.state]);

  const handleDownloadPdf = async () => {
    if (!booking?.pnr) return;
    setDownloading(true);
    try {
      await bookingService.downloadTicketPdf(booking.pnr);
    } catch (err) {
      alert(err.response?.data?.message || 'Could not download PDF at this time.');
    } finally {
      setDownloading(false);
    }
  };

  const handleReconcileOrder = async () => {
    if (!booking?.paymentOrder?.orderId) return;
    setReconciling(true);
    try {
      await bookingService.reconcilePaymentOrder(booking.paymentOrder.orderId);
      const fresh = await bookingService.getBookingByPnr(booking.pnr);
      setBooking(fresh);
    } catch (err) {
      alert(err.response?.data?.message || 'Unable to verify payment status right now.');
    } finally {
      setReconciling(false);
    }
  };

  if (loading) {
    return (
      <div className="max-w-2xl mx-auto py-20 text-center">
        <p className="text-sm font-semibold text-slate-500 animate-pulse">Loading reservation status...</p>
      </div>
    );
  }

  if (!booking) {
    return (
      <div className="max-w-md mx-auto py-20 text-center space-y-4">
        <h3 className="text-lg font-bold text-slate-900">Booking Record Not Found</h3>
        <p className="text-xs text-slate-500">We could not retrieve details for PNR: {pnr}</p>
        <Link
          to="/"
          className="inline-flex items-center justify-center font-medium rounded-xl transition-all duration-150 bg-blue-600 hover:bg-blue-700 text-white shadow-sm text-sm px-4 py-2.5"
        >
          Return Home
        </Link>
      </div>
    );
  }

  return (
    <div className="max-w-3xl mx-auto px-4 sm:px-6 lg:px-8 py-10 space-y-8">
      <BookingStepIndicator currentStep={5} />

      {/* Authoritative Status Banner */}
      {booking.status === 'CONFIRMED' && (
        <div className="text-center space-y-3">
          <div className="w-16 h-16 rounded-full bg-emerald-100 text-emerald-600 flex items-center justify-center mx-auto shadow-sm animate-in zoom-in-75 duration-200">
            <CheckCircle2 className="w-10 h-10" />
          </div>
          <h1 className="text-3xl font-black text-slate-900 tracking-tight">Booking Confirmed!</h1>
          <p className="text-sm text-slate-500 max-w-md mx-auto">
            Your payment was verified server-side and your reservation is officially confirmed.
          </p>
        </div>
      )}

      {booking.status === 'PENDING' && (
        <div className="text-center space-y-3">
          <div className="w-16 h-16 rounded-full bg-amber-100 text-amber-600 flex items-center justify-center mx-auto shadow-sm">
            <Clock className="w-10 h-10" />
          </div>
          <h1 className="text-3xl font-black text-slate-900 tracking-tight">Payment Pending Verification</h1>
          <p className="text-sm text-slate-500 max-w-md mx-auto">
            Your seats are temporarily held while awaiting verified gateway confirmation. Reconcile status below or retry from My Trips.
          </p>
          {booking.paymentOrder?.orderId && (
            <div className="pt-1">
              <Button
                onClick={handleReconcileOrder}
                loading={reconciling}
                variant="outline"
                size="sm"
                icon={RefreshCw}
                className="rounded-xl border-amber-300 text-amber-800 hover:bg-amber-50"
              >
                Reconcile Payment Status
              </Button>
            </div>
          )}
        </div>
      )}

      {booking.status === 'EXPIRED' && (
        <div className="text-center space-y-3">
          <div className="w-16 h-16 rounded-full bg-rose-100 text-rose-600 flex items-center justify-center mx-auto shadow-sm">
            <AlertTriangle className="w-10 h-10" />
          </div>
          <h1 className="text-3xl font-black text-slate-900 tracking-tight">Reservation Expired</h1>
          <p className="text-sm text-slate-500 max-w-md mx-auto">
            Payment failed or was not captured before hold expiry. Any late capture is refunded automatically.
          </p>
        </div>
      )}

      {booking.status === 'CANCELLED' && (
        <div className="text-center space-y-3">
          <div className="w-16 h-16 rounded-full bg-slate-200 text-slate-700 flex items-center justify-center mx-auto shadow-sm">
            <XCircle className="w-10 h-10" />
          </div>
          <h1 className="text-3xl font-black text-slate-900 tracking-tight">Booking Cancelled</h1>
          <p className="text-sm text-slate-500 max-w-md mx-auto">
            This booking was cancelled and seats were released. See refund status details below.
          </p>
        </div>
      )}

      {/* Ticket Slip Card */}
      <div className="bg-white rounded-3xl border border-slate-200/90 shadow-elevated overflow-hidden">
        {/* PNR Ribbon */}
        <div className="bg-gradient-to-r from-blue-700 to-indigo-700 text-white p-6 flex flex-wrap items-center justify-between gap-4">
          <div>
            <span className="text-xs uppercase tracking-widest text-blue-200 font-bold block">
              Passenger Name Record (PNR)
            </span>
            <span className="text-3xl font-black tracking-wider text-white mt-0.5 block font-mono">
              {booking.pnr}
            </span>
          </div>

          <div className="flex items-center gap-3">
            <span className={`text-white text-xs font-black uppercase px-3 py-1.5 rounded-full shadow-xs ${
              booking.status === 'CONFIRMED'
                ? 'bg-emerald-500'
                : booking.status === 'PENDING'
                  ? 'bg-amber-500'
                  : 'bg-rose-500'
            }`}>
              {booking.status}
            </span>
            <div className="w-12 h-12 bg-white/10 rounded-xl flex items-center justify-center backdrop-blur-xs">
              <QrCode className="w-7 h-7 text-white" />
            </div>
          </div>
        </div>

        {/* Journey Details */}
        <div className="p-6 sm:p-8 space-y-6">
          {/* Train Title */}
          <div className="flex items-center justify-between pb-4 border-b border-slate-100">
            <div>
              <h3 className="text-lg font-bold text-slate-900">{booking.trainName}</h3>
              <p className="text-xs text-slate-500 font-semibold">
                Train #{booking.trainNumber} • Class: {booking.classCode} ({booking.coachType}) • Quota: {booking.quotaCode || 'GENERAL'}
              </p>
            </div>
            <div className="text-right">
              <span className="text-xs font-bold text-slate-400 uppercase">Date of Journey</span>
              <p className="text-sm font-bold text-slate-800">{booking.boardingDate || booking.journeyDate}</p>
              <span className="text-[11px] font-mono text-slate-400 block">
                Support Ref: {booking.supportReference || `RG-SUP-${booking.pnr}`}
              </span>
            </div>
          </div>

          {/* Timing Grid */}
          <div className="grid grid-cols-2 sm:grid-cols-4 gap-4 p-4 rounded-2xl bg-slate-50 border border-slate-100 text-xs">
            <div>
              <span className="text-slate-400 font-semibold block">From Station</span>
              <p className="font-bold text-slate-900 mt-0.5">{booking.fromStationName}</p>
              <span className="text-[11px] text-blue-600 font-bold">({booking.fromStationCode})</span>
            </div>
            <div>
              <span className="text-slate-400 font-semibold block">Departure Time</span>
              <p className="font-bold text-slate-900 mt-0.5">{booking.departureTime} hrs</p>
            </div>
            <div>
              <span className="text-slate-400 font-semibold block">To Station</span>
              <p className="font-bold text-slate-900 mt-0.5">{booking.toStationName}</p>
              <span className="text-[11px] text-indigo-600 font-bold">({booking.toStationCode})</span>
            </div>
            <div>
              <span className="text-slate-400 font-semibold block">Arrival Time</span>
              <p className="font-bold text-slate-900 mt-0.5">{booking.arrivalTime} hrs</p>
            </div>
          </div>

          {/* Passenger Berth Details */}
          <div>
            <h4 className="text-xs font-bold uppercase tracking-wider text-slate-400 mb-3">
              Allocated Passengers & Berths
            </h4>
            <div className="border border-slate-200 rounded-2xl overflow-hidden">
              <table className="w-full text-left text-xs">
                <thead className="bg-slate-50 border-b border-slate-200 text-slate-500 font-bold">
                  <tr>
                    <th className="p-3">#</th>
                    <th className="p-3">Passenger Name</th>
                    <th className="p-3">Age / Gender</th>
                    <th className="p-3">Coach</th>
                    <th className="p-3 text-right">Berth / Status</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100 font-medium">
                  {booking.passengers?.map((p, idx) => (
                    <tr key={p.id || idx}>
                      <td className="p-3 text-slate-400">{idx + 1}</td>
                      <td className="p-3 font-bold text-slate-900">{p.name}</td>
                      <td className="p-3 text-slate-600">{p.age} yrs • {p.gender}</td>
                      <td className="p-3 font-extrabold text-blue-600">{p.coachNumber || 'QUEUE'}</td>
                      <td className="p-3 text-right">
                        <span className={`font-bold px-2 py-0.5 rounded-md ${
                          p.status === 'CANCELLED' || p.reservationStatus === 'EXPIRED'
                            ? 'bg-rose-50 text-rose-700'
                            : (p.reservationStatus === 'RAC' || p.reservationStatus === 'WL')
                              ? 'bg-amber-50 text-amber-800'
                              : 'bg-blue-50 text-blue-800'
                        }`}>
                          {p.seatNumber
                            ? `Seat ${p.seatNumber} (${p.seatType || 'Berth'})`
                            : (p.queueLabel || p.reservationStatus || 'QUEUED')}
                        </span>
                        {p.queueLabel && p.seatNumber && (
                          <span className="ml-2 text-[10px] font-black uppercase px-1.5 py-0.5 rounded bg-emerald-50 text-emerald-700">
                            {p.queueLabel}
                          </span>
                        )}
                        {p.status && p.status !== 'CONFIRMED' && (
                          <span className="ml-2 text-[10px] font-black uppercase px-1.5 py-0.5 rounded bg-slate-100 text-slate-700">
                            {p.status}
                          </span>
                        )}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </div>

          {/* Refund History (if any) */}
          {booking.refunds?.length > 0 && (
            <div className="p-4 rounded-2xl bg-slate-50 border border-slate-200 space-y-2 text-xs">
              <h4 className="font-bold uppercase tracking-wider text-slate-500">Refund Records</h4>
              {booking.refunds.map((r) => (
                <div key={r.refundId} className="flex flex-wrap items-center justify-between gap-2 bg-white px-3 py-2 rounded-xl border border-slate-100">
                  <div>
                    <strong className="font-mono text-slate-800">{r.refundId}</strong>
                    <span className="text-slate-400 ml-2">via {r.paymentMethod}</span>
                  </div>
                  <div className="flex items-center gap-2">
                    <span className="font-bold text-slate-900">₹{Math.round(r.amount)} (Fee ₹{Math.round(r.fee)})</span>
                    <span className={`px-2 py-0.5 rounded-full text-[10px] font-black uppercase ${
                      r.status === 'SUCCEEDED' ? 'bg-emerald-100 text-emerald-700'
                        : r.status === 'FAILED' ? 'bg-rose-100 text-rose-700'
                          : 'bg-amber-100 text-amber-700'
                    }`}>
                      {r.status}
                    </span>
                  </div>
                </div>
              ))}
            </div>
          )}

          {/* Fare Summary Total */}
          <div className="pt-4 border-t border-slate-100 flex flex-wrap items-center justify-between text-xs gap-2">
            <div>
              <span className="text-slate-400">
                {booking.status === 'PENDING' ? 'Payable Amount:' : 'Total Amount:'}
              </span>
              <strong className="text-slate-900 text-sm ml-1.5">₹{Math.round(booking.totalAmount)}</strong>
              <span className="text-slate-400 ml-2">(Policy {booking.farePolicyVersion || '2026.1'})</span>
              <span className="block text-[10px] text-amber-700 font-semibold mt-1">
                Demo Reservation Slip — Not an official government railway ticket.
              </span>
            </div>
            {(booking.paymentOrder || booking.payment) && (
              <span className="text-slate-400">
                Order/Txn:{' '}
                <strong className="font-mono text-slate-600">
                  {booking.payment?.transactionId || booking.paymentOrder?.orderId}
                </strong>
              </span>
            )}
          </div>
        </div>

        {/* Action Buttons */}
        <div className="bg-slate-50 p-6 border-t border-slate-100 flex flex-col sm:flex-row items-center justify-between gap-4">
          <div className="flex items-center gap-2 w-full sm:w-auto">
            {(booking.status === 'CONFIRMED' || booking.status === 'CANCELLED') && (
              <>
                <Button
                  onClick={handleDownloadPdf}
                  loading={downloading}
                  variant="primary"
                  size="md"
                  icon={Download}
                  className="rounded-xl w-full sm:w-auto"
                >
                  Download PDF Ticket
                </Button>
                <Button
                  onClick={() => window.print()}
                  variant="outline"
                  size="md"
                  icon={Printer}
                  className="rounded-xl hidden sm:inline-flex"
                >
                  Print
                </Button>
              </>
            )}
          </div>

          <Link
            to="/my-bookings"
            className="inline-flex items-center justify-center font-medium rounded-xl transition-all duration-150 text-slate-600 hover:text-slate-900 hover:bg-slate-100 text-sm px-4 py-2.5 w-full sm:w-auto"
          >
            <span>View in My Trips</span>
            <ArrowRight className="w-4 h-4 ml-1.5" />
          </Link>
        </div>
      </div>
    </div>
  );
};
