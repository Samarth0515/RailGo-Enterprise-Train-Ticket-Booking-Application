import React, { useState, useEffect, useCallback } from 'react';
import { useNavigate } from 'react-router-dom';
import { bookingService } from '../services/bookingService';
import { useAuth } from '../context/AuthContext';
import { Button } from '../components/common/Button';
import { Badge } from '../components/common/Badge';
import { Modal } from '../components/common/Modal';
import { EmptyState } from '../components/common/EmptyState';
import {
  Ticket,
  Search,
  Download,
  XCircle,
  Train,
  AlertTriangle,
  AlertCircle,
  RefreshCw,
  X,
  Eye,
  RotateCcw,
  Clock,
  ChevronLeft,
  ChevronRight,
} from 'lucide-react';

export const MyBookingsPage = () => {
  const { isAuthenticated, user } = useAuth();
  const navigate = useNavigate();
  const currentUserId = user?.id ?? null;

  const [bookings, setBookings] = useState([]);
  const [counts, setCounts] = useState({
    allCount: 0,
    upcomingCount: 0,
    completedCount: 0,
    pendingCount: 0,
    cancelledCount: 0,
  });
  const [page, setPage] = useState(0);
  const [totalPages, setTotalPages] = useState(0);
  const [totalElements, setTotalElements] = useState(0);

  const [loading, setLoading] = useState(true);
  const [activeTab, setActiveTab] = useState('ALL');
  const [tripQuery, setTripQuery] = useState('');
  const [appliedQuery, setAppliedQuery] = useState('');

  const [searchPnr, setSearchPnr] = useState('');
  const [pnrSearchLoading, setPnrSearchLoading] = useState(false);
  const [pnrLookupResult, setPnrLookupResult] = useState(null);
  const [pnrLookupError, setPnrLookupError] = useState('');
  const [actionError, setActionError] = useState('');

  const [detailBooking, setDetailBooking] = useState(null);

  const [cancelModalOpen, setCancelModalOpen] = useState(false);
  const [selectedBookingForCancel, setSelectedBookingForCancel] = useState(null);
  const [selectedPassengerIds, setSelectedPassengerIds] = useState([]);
  const [cancelPreview, setCancelPreview] = useState(null);
  const [previewLoading, setPreviewLoading] = useState(false);
  const [cancelling, setCancelling] = useState(false);
  const [cancelResult, setCancelResult] = useState(null);
  const [reconcilingPnr, setReconcilingPnr] = useState(null);

  const loadPagedTrips = useCallback(
    (signal) => {
      if (!isAuthenticated || !currentUserId) {
        setLoading(false);
        return Promise.resolve();
      }
      setLoading(true);
      return bookingService
        .getMyBookingsPaged(
          { tab: activeTab, q: appliedQuery, page, size: 6 },
          { signal }
        )
        .then((res) => {
          if (signal?.aborted) return;
          setBookings(res.items || []);
          setTotalPages(res.totalPages || 0);
          setTotalElements(res.totalElements || 0);
          setCounts({
            allCount: res.allCount || 0,
            upcomingCount: res.upcomingCount || 0,
            completedCount: res.completedCount || 0,
            pendingCount: res.pendingCount || 0,
            cancelledCount: res.cancelledCount || 0,
          });
        })
        .catch((err) => {
          if (err.name !== 'CanceledError' && err.code !== 'ERR_CANCELED') {
            console.error('Error loading bookings:', err);
            setActionError('Could not load your trips at this time.');
          }
        })
        .finally(() => {
          if (!signal?.aborted) {
            setLoading(false);
          }
        });
    },
    [isAuthenticated, currentUserId, activeTab, appliedQuery, page]
  );

  useEffect(() => {
    setBookings([]);
    setPnrLookupResult(null);
    setPnrLookupError('');
    setSearchPnr('');
    setActionError('');
    setDetailBooking(null);
    setSelectedBookingForCancel(null);
    setCancelResult(null);
    setCancelModalOpen(false);
    setPage(0);
  }, [currentUserId]);

  useEffect(() => {
    if (!isAuthenticated || !currentUserId) {
      setLoading(false);
      return undefined;
    }
    const controller = new AbortController();
    loadPagedTrips(controller.signal);
    return () => controller.abort();
  }, [loadPagedTrips, isAuthenticated, currentUserId]);

  const handlePnrSearch = async (e) => {
    e.preventDefault();
    const trimmed = searchPnr.trim();
    if (!trimmed) return;

    setPnrSearchLoading(true);
    setPnrLookupError('');
    setPnrLookupResult(null);
    try {
      const result = await bookingService.getBookingByPnr(trimmed);
      setPnrLookupResult(result);
    } catch {
      setPnrLookupError('No booking found for this PNR under your account.');
    } finally {
      setPnrSearchLoading(false);
    }
  };

  const handleFilterSubmit = (e) => {
    e.preventDefault();
    setPage(0);
    setAppliedQuery(tripQuery.trim());
  };

  const handleTabChange = (tabId) => {
    setActiveTab(tabId);
    setPage(0);
  };

  const handleRebook = (b) => {
    const tomorrow = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Kolkata' }).format(
      new Date(Date.now() + 86400000)
    );
    const params = new URLSearchParams({
      from: b.fromStationCode,
      to: b.toStationCode,
      date: tomorrow,
      ...(b.classCode && { class: b.classCode }),
      ...(b.quotaCode && { quota: b.quotaCode }),
    }).toString();
    navigate(`/search?${params}`);
  };

  const loadCancelPreview = async (pnr, paxIds) => {
    setPreviewLoading(true);
    try {
      const prev = await bookingService.getCancellationPreview(pnr, paxIds);
      setCancelPreview(prev);
    } catch (err) {
      setCancelPreview({
        eligible: false,
        eligibilityReason: err.response?.data?.message || 'Unable to compute cancellation quote.',
      });
    } finally {
      setPreviewLoading(false);
    }
  };

  const openCancelModal = (booking) => {
    const activeIds = (booking.passengers || [])
      .filter((p) => p.status !== 'CANCELLED')
      .map((p) => p.id);
    setSelectedBookingForCancel(booking);
    setSelectedPassengerIds(activeIds);
    setCancelResult(null);
    setCancelPreview(null);
    setActionError('');
    setCancelModalOpen(true);
    loadCancelPreview(booking.pnr, activeIds);
  };

  const handleToggleCancelPassenger = (paxId) => {
    if (!selectedBookingForCancel) return;
    const next = selectedPassengerIds.includes(paxId)
      ? selectedPassengerIds.filter((id) => id !== paxId)
      : [...selectedPassengerIds, paxId];
    setSelectedPassengerIds(next);
    if (next.length > 0) {
      loadCancelPreview(selectedBookingForCancel.pnr, next);
    } else {
      setCancelPreview(null);
    }
  };

  const handleConfirmCancel = async () => {
    if (!selectedBookingForCancel || selectedPassengerIds.length === 0) return;
    setCancelling(true);
    try {
      const idempotencyKey = (typeof crypto !== 'undefined' && crypto.randomUUID)
        ? `cancel-${crypto.randomUUID()}`
        : `cancel-${Date.now()}-${Math.random().toString(36).slice(2)}`;
      const res = await bookingService.cancelBooking(
        selectedBookingForCancel.pnr,
        { passengerIds: selectedPassengerIds },
        idempotencyKey
      );
      setCancelResult(res);
      await loadPagedTrips();
      const freshBooking = await bookingService.getBookingByPnr(selectedBookingForCancel.pnr);
      setPnrLookupResult((prev) => (prev && prev.pnr === freshBooking.pnr ? freshBooking : prev));
      setDetailBooking((prev) => (prev && prev.pnr === freshBooking.pnr ? freshBooking : prev));
    } catch (err) {
      setActionError(err.response?.data?.message || 'Failed to cancel booking.');
      setCancelModalOpen(false);
    } finally {
      setCancelling(false);
    }
  };

  const handleReconcileBooking = async (booking) => {
    if (!booking?.paymentOrder?.orderId) return;
    setReconcilingPnr(booking.pnr);
    setActionError('');
    try {
      await bookingService.reconcilePaymentOrder(booking.paymentOrder.orderId);
      await loadPagedTrips();
      const fresh = await bookingService.getBookingByPnr(booking.pnr);
      setPnrLookupResult((prev) => (prev && prev.pnr === fresh.pnr ? fresh : prev));
      setDetailBooking((prev) => (prev && prev.pnr === fresh.pnr ? fresh : prev));
    } catch (err) {
      setActionError(err.response?.data?.message || 'Unable to verify payment status.');
    } finally {
      setReconcilingPnr(null);
    }
  };

  const handleDownload = async (pnr) => {
    setActionError('');
    try {
      await bookingService.downloadTicketPdf(pnr);
    } catch {
      setActionError('Could not download PDF ticket at this time.');
    }
  };

  return (
    <div className="max-w-6xl mx-auto px-4 sm:px-6 lg:px-8 py-10 space-y-8">
      {/* Top Banner & Owner-Only PNR Lookup */}
      <div className="bg-white rounded-3xl border border-slate-200/90 p-6 sm:p-8 shadow-subtle flex flex-col md:flex-row md:items-center justify-between gap-6">
        <div>
          <h1 className="text-2xl font-black text-slate-900 tracking-tight">My Trips & PNR Lookup</h1>
          <p className="text-xs sm:text-sm text-slate-500 mt-1">
            Upcoming, completed, pending, and cancelled trips classified by journey instants and server state.
          </p>
        </div>

        <form onSubmit={handlePnrSearch} className="flex items-center gap-2 max-w-md w-full">
          <div className="relative flex-1">
            <Search className="w-4 h-4 text-slate-400 absolute left-3.5 top-1/2 -translate-y-1/2" />
            <input
              type="text"
              placeholder="Find your 10-digit PNR..."
              aria-label="Owner PNR lookup"
              value={searchPnr}
              onChange={(e) => setSearchPnr(e.target.value)}
              className="w-full pl-9 pr-3.5 py-2.5 bg-slate-50 border border-slate-200 rounded-xl text-xs font-mono font-bold text-slate-900 focus:outline-none focus:ring-2 focus:ring-blue-500"
            />
          </div>
          <Button
            type="submit"
            loading={pnrSearchLoading}
            variant="primary"
            size="md"
            className="rounded-xl shrink-0"
          >
            Find PNR
          </Button>
        </form>
      </div>

      {actionError && (
        <div role="alert" className="p-3.5 bg-rose-50 border border-rose-200 text-rose-800 rounded-2xl text-xs font-semibold flex items-center gap-2">
          <AlertCircle className="w-4 h-4 text-rose-600 shrink-0" />
          <span>{actionError}</span>
        </div>
      )}

      {pnrLookupError && (
        <div role="status" className="p-3.5 bg-amber-50 border border-amber-200 text-amber-800 rounded-2xl text-xs font-semibold flex items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <AlertCircle className="w-4 h-4 text-amber-600 shrink-0" />
            <span>{pnrLookupError}</span>
          </div>
          <button
            type="button"
            onClick={() => setPnrLookupError('')}
            className="text-amber-700 hover:text-amber-900 p-1"
            aria-label="Dismiss PNR lookup error"
          >
            <X className="w-4 h-4" />
          </button>
        </div>
      )}

      {/* Isolated Owner PNR Lookup Result (never merged into My Trips list) */}
      {pnrLookupResult && (
        <div className="bg-blue-50/70 rounded-3xl border border-blue-200 p-6 shadow-subtle space-y-3">
          <div className="flex items-center justify-between gap-3">
            <div className="flex flex-wrap items-center gap-2">
              <span className="text-[11px] font-black uppercase tracking-wider text-blue-700 bg-blue-100 px-2.5 py-1 rounded-lg">
                PNR Lookup Result
              </span>
              <span className="text-sm font-mono font-bold text-slate-900">{pnrLookupResult.pnr}</span>
              <Badge variant={pnrLookupResult.status === 'CONFIRMED' ? 'success' : pnrLookupResult.status === 'PENDING' ? 'warning' : 'danger'} size="sm">
                {pnrLookupResult.status}
              </Badge>
              <span className="text-[11px] font-semibold text-slate-500">
                Support Ref: {pnrLookupResult.supportReference || `RG-SUP-${pnrLookupResult.pnr}`}
              </span>
            </div>
            <button
              type="button"
              onClick={() => setPnrLookupResult(null)}
              className="text-slate-500 hover:text-slate-800 p-1"
              aria-label="Close PNR lookup result"
            >
              <X className="w-4 h-4" />
            </button>
          </div>
          <div className="flex flex-wrap items-center justify-between gap-3 text-xs text-slate-700">
            <div>
              <strong>{pnrLookupResult.trainName}</strong> (#{pnrLookupResult.trainNumber}) •{' '}
              {pnrLookupResult.fromStationCode} → {pnrLookupResult.toStationCode} •{' '}
              {pnrLookupResult.boardingDate || pnrLookupResult.journeyDate}
            </div>
            <div className="flex items-center gap-2">
              <Button
                onClick={() => setDetailBooking(pnrLookupResult)}
                variant="outline"
                size="sm"
                icon={Eye}
                className="rounded-xl bg-white"
              >
                Timeline
              </Button>
              {(pnrLookupResult.status === 'CONFIRMED' || pnrLookupResult.status === 'CANCELLED') && (
                <Button
                  onClick={() => handleDownload(pnrLookupResult.pnr)}
                  variant="outline"
                  size="sm"
                  icon={Download}
                  className="rounded-xl bg-white"
                >
                  PDF Ticket
                </Button>
              )}
            </div>
          </div>
        </div>
      )}

      {/* Tabs + Trip Filter Bar */}
      <div className="flex flex-col lg:flex-row lg:items-center justify-between gap-4 border-b border-slate-200 pb-3">
        <div role="tablist" aria-label="Trip categories" className="flex flex-wrap items-center gap-2">
          {[
            { id: 'ALL', label: 'All', count: counts.allCount },
            { id: 'UPCOMING', label: 'Upcoming', count: counts.upcomingCount },
            { id: 'COMPLETED', label: 'Completed', count: counts.completedCount },
            { id: 'PENDING', label: 'Pending', count: counts.pendingCount },
            { id: 'CANCELLED', label: 'Cancelled', count: counts.cancelledCount },
          ].map((tab) => (
            <button
              key={tab.id}
              type="button"
              role="tab"
              aria-selected={activeTab === tab.id}
              onClick={() => handleTabChange(tab.id)}
              className={`px-3.5 py-2 rounded-xl text-xs font-bold transition-all inline-flex items-center gap-1.5 ${
                activeTab === tab.id
                  ? 'bg-blue-600 text-white shadow-xs'
                  : 'text-slate-600 hover:text-slate-900 hover:bg-slate-100'
              }`}
            >
              <span>{tab.label}</span>
              <span className={`text-[10px] px-1.5 py-0.5 rounded-full ${
                activeTab === tab.id ? 'bg-blue-500 text-white' : 'bg-slate-200 text-slate-700'
              }`}>
                {tab.count}
              </span>
            </button>
          ))}
        </div>

        <form onSubmit={handleFilterSubmit} className="flex items-center gap-2">
          <input
            type="text"
            value={tripQuery}
            onChange={(e) => setTripQuery(e.target.value)}
            placeholder="Filter by PNR, train, or station..."
            aria-label="Filter trips"
            className="px-3 py-2 bg-white border border-slate-200 rounded-xl text-xs font-semibold text-slate-800 focus:outline-none focus:ring-2 focus:ring-blue-500 w-56"
          />
          <Button type="submit" variant="outline" size="sm" className="rounded-xl">
            Filter
          </Button>
          {appliedQuery && (
            <button
              type="button"
              onClick={() => {
                setTripQuery('');
                setAppliedQuery('');
                setPage(0);
              }}
              className="text-xs font-semibold text-slate-400 hover:text-slate-700 px-1"
            >
              Reset
            </button>
          )}
        </form>
      </div>

      {/* Bookings List */}
      <div className="space-y-4">
        {loading ? (
          <div className="p-12 text-center bg-white rounded-3xl border border-slate-200">
            <p className="text-sm font-semibold text-slate-500 animate-pulse">Loading trips history...</p>
          </div>
        ) : bookings.length === 0 ? (
          <EmptyState
            title="No Bookings Found"
            description="You have no train bookings under this filter. Ready to plan your next journey?"
            actionLabel="Search Trains"
            onAction={() => navigate('/')}
          />
        ) : (
          bookings.map((b) => {
            const isConfirmed = b.status === 'CONFIRMED';
            const isPending = b.status === 'PENDING';
            const isCompleted = b.tripCategory === 'COMPLETED';
            const statusVariant = isConfirmed ? 'success' : isPending ? 'warning' : 'danger';
            return (
              <div
                key={b.pnr}
                className="bg-white rounded-3xl border border-slate-200/90 hover:border-blue-300 p-6 shadow-subtle space-y-4 transition-all"
              >
                <div className="flex flex-wrap items-center justify-between gap-3 pb-3 border-b border-slate-100">
                  <div className="flex items-center gap-3">
                    <div className="w-10 h-10 rounded-2xl bg-blue-50 text-blue-600 flex items-center justify-center font-bold">
                      <Train className="w-5 h-5" />
                    </div>
                    <div>
                      <div className="flex items-center gap-2 flex-wrap">
                        <h3 className="text-base font-bold text-slate-900">{b.trainName}</h3>
                        <span className="text-xs text-slate-400 font-semibold bg-slate-100 px-2 py-0.5 rounded">
                          #{b.trainNumber}
                        </span>
                        {b.tripCategory && (
                          <span className="text-[10px] font-bold uppercase tracking-wider bg-slate-100 text-slate-600 px-2 py-0.5 rounded">
                            {b.tripCategory}
                          </span>
                        )}
                      </div>
                      <span className="text-xs text-slate-500 font-medium">
                        Class: {b.classCode} ({b.coachType}) • Quota: {b.quotaCode || 'GENERAL'} • PNR: <strong className="font-mono text-slate-800">{b.pnr}</strong> • Ref: <span className="font-mono">{b.supportReference || `RG-SUP-${b.pnr}`}</span>
                      </span>
                    </div>
                  </div>

                  <div className="flex items-center gap-3">
                    <Badge variant={statusVariant} size="md">
                      {b.status}
                    </Badge>
                  </div>
                </div>

                {b.operationalAdvisorySource === 'ADMIN_ENTERED' && (
                  <div className={`px-3.5 py-2.5 rounded-2xl border text-xs flex flex-wrap items-center gap-2 ${
                    b.runStatus === 'CANCELLED'
                      ? 'bg-rose-50 border-rose-200 text-rose-800'
                      : 'bg-amber-50 border-amber-200 text-amber-900'
                  }`}>
                    <AlertTriangle className="w-4 h-4 shrink-0" />
                    <span className="font-black uppercase tracking-wider text-[10px] px-1.5 py-0.5 rounded bg-white/70 border border-current">
                      Admin-entered update
                    </span>
                    <span className="font-semibold">
                      {b.runStatus === 'CANCELLED' ? 'Train Run Cancelled. ' : ''}
                      {b.delayMinutes > 0 ? `Delay: +${b.delayMinutes} min. ` : ''}
                      {b.platformOverride ? `Platform: ${b.platformOverride}. ` : ''}
                      {b.rescheduledDepartureTime ? `Revised Dep: ${b.rescheduledDepartureTime}. ` : ''}
                      {b.operationalReason ? `Note: ${b.operationalReason}` : ''}
                    </span>
                  </div>
                )}

                <div className="grid grid-cols-1 sm:grid-cols-3 items-center py-2 gap-4">
                  <div>
                    <span className="text-xl font-black text-slate-900">{b.departureTime}</span>
                    <p className="text-xs font-bold text-slate-800 mt-0.5">{b.fromStationName} ({b.fromStationCode})</p>
                    <span className="text-[11px] text-slate-400">{b.boardingDate || b.journeyDate}</span>
                  </div>

                  <div className="flex flex-col items-center justify-center">
                    <div className="w-full h-0.5 bg-slate-200 relative flex items-center justify-center">
                      <div className="w-2 h-2 rounded-full bg-blue-600 absolute left-0"></div>
                      <div className="w-2 h-2 rounded-full bg-blue-600 absolute right-0"></div>
                    </div>
                  </div>

                  <div className="sm:text-right">
                    <span className="text-xl font-black text-slate-900">{b.arrivalTime}</span>
                    <p className="text-xs font-bold text-slate-800 mt-0.5">{b.toStationName} ({b.toStationCode})</p>
                    <span className="text-[11px] text-slate-400">{b.arrivalDate || b.boardingDate || b.journeyDate}</span>
                  </div>
                </div>

                <div className="pt-2 flex flex-wrap items-center gap-2">
                  <span className="text-xs font-bold text-slate-400">Passengers:</span>
                  {b.passengers?.map((p, idx) => (
                    <span
                      key={p.id || idx}
                      className={`text-xs font-semibold px-2.5 py-1 rounded-lg flex items-center gap-1.5 ${
                        p.status === 'CANCELLED' || p.reservationStatus === 'EXPIRED'
                          ? 'bg-rose-50 text-rose-700'
                          : (p.reservationStatus === 'RAC' || p.reservationStatus === 'WL')
                            ? 'bg-amber-50 text-amber-800'
                            : 'text-slate-700 bg-slate-100'
                      }`}
                    >
                      <span className={p.status === 'CANCELLED' ? 'line-through' : ''}>{p.name}</span>
                      {p.coachNumber && p.seatNumber ? (
                        <strong className={p.status === 'CANCELLED' ? 'text-rose-700' : 'text-blue-700'}>
                          ({p.coachNumber}-{p.seatNumber})
                        </strong>
                      ) : (
                        <span className="text-[10px] font-black uppercase bg-amber-100 text-amber-800 px-1.5 py-0.5 rounded">
                          {p.queueLabel || p.reservationStatus || 'QUEUE'}
                        </span>
                      )}
                      {p.status === 'CANCELLED' && (
                        <span className="text-[10px] font-black uppercase bg-rose-100 px-1.5 py-0.5 rounded">[CANCELLED]</span>
                      )}
                    </span>
                  ))}
                </div>

                {b.refunds?.length > 0 && (
                  <div className="bg-slate-50 rounded-2xl p-3 text-xs space-y-1.5 border border-slate-100">
                    <span className="font-bold text-slate-500 uppercase tracking-wider text-[10px] block">
                      Refund Tracker
                    </span>
                    {b.refunds.map((r) => (
                      <div key={r.refundId} className="flex flex-wrap items-center justify-between gap-2">
                        <span className="font-mono text-slate-700">
                          {r.refundId} • {r.paymentMethod}
                        </span>
                        <div className="flex items-center gap-2">
                          <span className="font-bold text-slate-900">
                            ₹{Math.round(r.amount)} (Fee ₹{Math.round(r.fee)})
                          </span>
                          <Badge
                            variant={r.status === 'SUCCEEDED' ? 'success' : r.status === 'FAILED' ? 'danger' : 'warning'}
                            size="sm"
                          >
                            {r.status}
                          </Badge>
                        </div>
                      </div>
                    ))}
                  </div>
                )}

                <div className="pt-4 border-t border-slate-100 flex flex-wrap items-center justify-between gap-3 text-xs">
                  <div>
                    <span className="text-slate-400">{isPending ? 'Payable Fare:' : 'Total Fare:'}</span>
                    <strong className="text-slate-900 ml-1 text-sm font-bold">₹{Math.round(b.totalAmount)}</strong>
                    {b.cancellationRefund != null && (
                      <span className="text-emerald-700 font-bold ml-3 bg-emerald-50 px-2 py-0.5 rounded">
                        Total Refunded: ₹{Math.round(b.cancellationRefund)}
                      </span>
                    )}
                  </div>

                  <div className="flex flex-wrap items-center gap-2">
                    <Button
                      onClick={() => setDetailBooking(b)}
                      variant="ghost"
                      size="sm"
                      icon={Eye}
                      className="rounded-xl"
                    >
                      Details &amp; Timeline
                    </Button>

                    <Button
                      onClick={() => handleRebook(b)}
                      variant="outline"
                      size="sm"
                      icon={RotateCcw}
                      className="rounded-xl"
                    >
                      Rebook
                    </Button>

                    {isPending && b.paymentOrder?.orderId && (
                      <Button
                        onClick={() => handleReconcileBooking(b)}
                        loading={reconcilingPnr === b.pnr}
                        variant="outline"
                        size="sm"
                        icon={RefreshCw}
                        className="rounded-xl border-amber-300 text-amber-800 hover:bg-amber-50"
                      >
                        Verify Payment
                      </Button>
                    )}

                    {(isConfirmed || b.status === 'CANCELLED') && (
                      <Button
                        onClick={() => handleDownload(b.pnr)}
                        variant="outline"
                        size="sm"
                        icon={Download}
                        className="rounded-xl"
                      >
                        PDF Ticket
                      </Button>
                    )}

                    {isConfirmed && !isCompleted && (
                      <Button
                        onClick={() => openCancelModal(b)}
                        variant="danger"
                        size="sm"
                        icon={XCircle}
                        className="rounded-xl"
                      >
                        Cancel Ticket
                      </Button>
                    )}
                  </div>
                </div>
              </div>
            );
          })
        )}
      </div>

      {/* Pagination Bar */}
      {totalPages > 1 && (
        <div className="flex items-center justify-between bg-white rounded-2xl border border-slate-200 px-5 py-3 text-xs">
          <span className="text-slate-500 font-semibold">
            Showing page {page + 1} of {totalPages} ({totalElements} total trips)
          </span>
          <div className="flex items-center gap-2">
            <Button
              type="button"
              variant="outline"
              size="sm"
              disabled={page <= 0}
              onClick={() => setPage((p) => Math.max(0, p - 1))}
              icon={ChevronLeft}
              className="rounded-xl"
            >
              Prev
            </Button>
            <Button
              type="button"
              variant="outline"
              size="sm"
              disabled={page + 1 >= totalPages}
              onClick={() => setPage((p) => p + 1)}
              className="rounded-xl"
            >
              <span>Next</span>
              <ChevronRight className="w-3.5 h-3.5 ml-1" />
            </Button>
          </div>
        </div>
      )}

      {/* Trip Detail & Timeline Modal */}
      <Modal
        isOpen={!!detailBooking}
        onClose={() => setDetailBooking(null)}
        title={`Trip Details • PNR ${detailBooking?.pnr || ''}`}
        subtitle={`Support Reference: ${detailBooking?.supportReference || `RG-SUP-${detailBooking?.pnr || ''}`}`}
        maxWidth="max-w-2xl"
      >
        {detailBooking && (
          <div className="space-y-5 text-xs">
            <div className="p-4 rounded-2xl bg-slate-50 border border-slate-200 grid grid-cols-2 sm:grid-cols-3 gap-3">
              <div>
                <span className="text-slate-400 font-bold block">Train</span>
                <strong className="text-slate-900">#{detailBooking.trainNumber} {detailBooking.trainName}</strong>
              </div>
              <div>
                <span className="text-slate-400 font-bold block">Route &amp; Dates</span>
                <strong className="text-slate-900">
                  {detailBooking.fromStationCode} ({detailBooking.boardingDate}) → {detailBooking.toStationCode} ({detailBooking.arrivalDate})
                </strong>
              </div>
              <div>
                <span className="text-slate-400 font-bold block">Category / Quota</span>
                <strong className="text-slate-900">
                  {detailBooking.tripCategory || detailBooking.status} • {detailBooking.quotaCode || 'GENERAL'}
                </strong>
              </div>
            </div>

            <div>
              <h4 className="font-bold uppercase tracking-wider text-slate-500 mb-2">Chronological Event &amp; Refund Timeline</h4>
              {detailBooking.timeline?.length > 0 ? (
                <div className="space-y-2 border-l-2 border-blue-200 pl-3">
                  {detailBooking.timeline.map((ev, i) => (
                    <div key={i} className="bg-white p-2.5 rounded-xl border border-slate-100 flex items-start justify-between gap-2">
                      <div>
                        <span className="text-[10px] font-black uppercase text-blue-700 bg-blue-50 px-1.5 py-0.5 rounded mr-2">
                          {ev.eventType}
                        </span>
                        <span className="font-semibold text-slate-800">{ev.summary}</span>
                      </div>
                      <span className="text-[10px] text-slate-400 shrink-0 flex items-center gap-1">
                        <Clock className="w-3 h-3" />
                        {ev.timestamp ? new Date(ev.timestamp).toLocaleString() : '-'}
                      </span>
                    </div>
                  ))}
                </div>
              ) : (
                <p className="text-slate-400 italic">No audit events recorded for this booking.</p>
              )}
            </div>

            <div className="flex justify-end gap-2 pt-2 border-t border-slate-100">
              <Button type="button" variant="outline" size="sm" onClick={() => handleRebook(detailBooking)} icon={RotateCcw}>
                Rebook Same Route
              </Button>
              <Button type="button" variant="primary" size="sm" onClick={() => setDetailBooking(null)}>
                Close
              </Button>
            </div>
          </div>
        )}
      </Modal>

      {/* Cancel Ticket Confirmation Modal */}
      <Modal
        isOpen={cancelModalOpen}
        onClose={() => !cancelling && setCancelModalOpen(false)}
        title="Cancel Train Ticket"
        subtitle={`PNR: ${selectedBookingForCancel?.pnr}`}
        maxWidth="max-w-md"
      >
        {cancelResult ? (
          <div className="space-y-4 text-center py-2">
            <div className="w-12 h-12 rounded-full bg-emerald-100 text-emerald-600 flex items-center justify-center mx-auto">
              <Ticket className="w-6 h-6" />
            </div>
            <h3 className="text-base font-bold text-slate-900">
              {cancelResult.refundStatus === 'FAILED' ? 'Seats Released — Refund Queued for Retry' : 'Cancellation Successful'}
            </h3>
            <p className="text-xs text-slate-600 leading-relaxed">{cancelResult.message}</p>
            <div className="p-3 bg-slate-50 rounded-xl text-xs space-y-1 text-left">
              <div className="flex justify-between">
                <span>Refund ID:</span>
                <strong className="font-mono text-slate-800">{cancelResult.refundId || '-'}</strong>
              </div>
              <div className="flex justify-between">
                <span>Refund Status:</span>
                <strong>{cancelResult.refundStatus || 'SUCCEEDED'} ({cancelResult.paymentMethod || 'ORIGINAL'})</strong>
              </div>
              <div className="flex justify-between text-rose-600">
                <span>Cancellation Fee:</span>
                <strong>- ₹{Math.round(cancelResult.cancellationFee)}</strong>
              </div>
              <div className="flex justify-between text-emerald-700 font-bold pt-1 border-t border-slate-200">
                <span>Refund Amount:</span>
                <strong>₹{Math.round(cancelResult.refundAmount)}</strong>
              </div>
            </div>
            <Button onClick={() => setCancelModalOpen(false)} variant="primary" fullWidth size="md">
              Done
            </Button>
          </div>
        ) : (
          <div className="space-y-4">
            <div className="p-4 bg-amber-50 rounded-2xl border border-amber-200/80 flex items-start gap-3 text-xs text-amber-800">
              <AlertTriangle className="w-5 h-5 text-amber-600 shrink-0 mt-0.5" />
              <div>
                <p className="font-bold">Authoritative Policy &amp; Cutoff Notice</p>
                <p className="mt-1 text-amber-700 leading-relaxed">
                  Selected passenger seats release immediately. Refunds are credited to your original payment method ({cancelPreview?.policyVersion || '2026.1'}).
                </p>
              </div>
            </div>

            {selectedBookingForCancel?.passengers?.filter((p) => p.status !== 'CANCELLED').length > 1 && (
              <div className="space-y-2 text-xs">
                <span className="font-bold text-slate-700 block">Select Passengers to Cancel</span>
                <div className="space-y-1.5 max-h-40 overflow-y-auto">
                  {selectedBookingForCancel.passengers
                    .filter((p) => p.status !== 'CANCELLED')
                    .map((p) => {
                      const checked = selectedPassengerIds.includes(p.id);
                      return (
                        <label
                          key={p.id}
                          className={`flex items-center justify-between p-2.5 rounded-xl border cursor-pointer ${
                            checked ? 'border-rose-300 bg-rose-50/50' : 'border-slate-200 bg-white'
                          }`}
                        >
                          <div className="flex items-center gap-2">
                            <input
                              type="checkbox"
                              checked={checked}
                              onChange={() => handleToggleCancelPassenger(p.id)}
                            />
                            <span className="font-bold text-slate-800">{p.name}</span>
                          </div>
                          <span className="font-mono text-slate-500">
                            {p.coachNumber && p.seatNumber ? `${p.coachNumber}-${p.seatNumber}` : (p.queueLabel || 'QUEUE')}
                          </span>
                        </label>
                      );
                    })}
                </div>
              </div>
            )}

            {previewLoading ? (
              <p className="text-xs text-slate-400 animate-pulse text-center py-2">Calculating server refund quote...</p>
            ) : cancelPreview && !cancelPreview.eligible ? (
              <div className="p-3 bg-rose-50 border border-rose-200 rounded-xl text-xs font-semibold text-rose-700">
                {cancelPreview.eligibilityReason}
              </div>
            ) : cancelPreview ? (
              <div className="space-y-2 text-xs text-slate-600 bg-slate-50 p-3.5 rounded-2xl border border-slate-100">
                <div className="flex justify-between">
                  <span>Captured Fare</span>
                  <strong className="text-slate-900">₹{Math.round(cancelPreview.capturedTotal || 0)}</strong>
                </div>
                {cancelPreview.alreadyRefunded > 0 && (
                  <div className="flex justify-between text-slate-500">
                    <span>Already Refunded</span>
                    <span>₹{Math.round(cancelPreview.alreadyRefunded)}</span>
                  </div>
                )}
                <div className="flex justify-between text-rose-600">
                  <span>Server Cancellation Fee</span>
                  <strong>- ₹{Math.round(cancelPreview.cancellationFee || 0)}</strong>
                </div>
                <div className="flex justify-between text-emerald-700 font-bold pt-1.5 border-t border-slate-200">
                  <span>Net Refund Amount</span>
                  <strong>₹{Math.round(cancelPreview.refundAmount || 0)}</strong>
                </div>
              </div>
            ) : null}

            <div className="pt-2 flex gap-3">
              <Button
                onClick={() => setCancelModalOpen(false)}
                variant="outline"
                fullWidth
                size="md"
                disabled={cancelling}
              >
                Keep Booking
              </Button>
              <Button
                onClick={handleConfirmCancel}
                loading={cancelling}
                disabled={previewLoading || selectedPassengerIds.length === 0 || !cancelPreview?.eligible}
                variant="danger"
                fullWidth
                size="md"
              >
                Confirm Cancel
              </Button>
            </div>
          </div>
        )}
      </Modal>
    </div>
  );
};
