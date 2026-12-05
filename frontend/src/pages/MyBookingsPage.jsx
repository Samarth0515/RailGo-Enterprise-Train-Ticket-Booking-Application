import React, { useState, useEffect } from 'react';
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
  X,
} from 'lucide-react';

export const MyBookingsPage = () => {
  const { isAuthenticated, user } = useAuth();
  const navigate = useNavigate();
  const currentUserId = user?.id ?? null;

  const [bookings, setBookings] = useState([]);
  const [loading, setLoading] = useState(true);
  const [activeTab, setActiveTab] = useState('ALL');
  const [searchPnr, setSearchPnr] = useState('');
  const [pnrSearchLoading, setPnrSearchLoading] = useState(false);
  const [pnrLookupResult, setPnrLookupResult] = useState(null);
  const [pnrLookupError, setPnrLookupError] = useState('');
  const [actionError, setActionError] = useState('');

  const [cancelModalOpen, setCancelModalOpen] = useState(false);
  const [selectedBookingForCancel, setSelectedBookingForCancel] = useState(null);
  const [cancelling, setCancelling] = useState(false);
  const [cancelResult, setCancelResult] = useState(null);

  useEffect(() => {
    setBookings([]);
    setPnrLookupResult(null);
    setPnrLookupError('');
    setSearchPnr('');
    setActionError('');
    setSelectedBookingForCancel(null);
    setCancelResult(null);
    setCancelModalOpen(false);

    if (!isAuthenticated || !currentUserId) {
      setLoading(false);
      return undefined;
    }

    const controller = new AbortController();
    setLoading(true);

    bookingService
      .getMyBookings({ signal: controller.signal })
      .then((data) => {
        if (!controller.signal.aborted) {
          setBookings(data || []);
        }
      })
      .catch((err) => {
        if (err.name !== 'CanceledError' && err.code !== 'ERR_CANCELED') {
          console.error('Error loading bookings:', err);
          setActionError('Could not load your trips at this time.');
        }
      })
      .finally(() => {
        if (!controller.signal.aborted) {
          setLoading(false);
        }
      });

    return () => controller.abort();
  }, [isAuthenticated, currentUserId]);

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

  const openCancelModal = (booking) => {
    setSelectedBookingForCancel(booking);
    setCancelResult(null);
    setActionError('');
    setCancelModalOpen(true);
  };

  const handleConfirmCancel = async () => {
    if (!selectedBookingForCancel) return;
    setCancelling(true);
    try {
      const res = await bookingService.cancelBooking(selectedBookingForCancel.pnr);
      setCancelResult(res);
      const applyCancelled = (b) =>
        b.pnr === selectedBookingForCancel.pnr
          ? {
              ...b,
              status: 'CANCELLED',
              cancellationRefund: res.refundAmount,
              cancelledAt: new Date().toISOString(),
            }
          : b;
      setBookings((prev) => prev.map(applyCancelled));
      setPnrLookupResult((prev) => (prev ? applyCancelled(prev) : null));
    } catch (err) {
      setActionError(err.response?.data?.message || 'Failed to cancel booking.');
      setCancelModalOpen(false);
    } finally {
      setCancelling(false);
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

  const filteredBookings = bookings.filter((b) => {
    if (activeTab === 'UPCOMING') return b.status === 'CONFIRMED';
    if (activeTab === 'CANCELLED') return b.status === 'CANCELLED';
    return true;
  });

  return (
    <div className="max-w-6xl mx-auto px-4 sm:px-6 lg:px-8 py-10 space-y-8">
      {/* Top Banner & Owner-Only PNR Lookup */}
      <div className="bg-white rounded-3xl border border-slate-200/90 p-6 sm:p-8 shadow-subtle flex flex-col md:flex-row md:items-center justify-between gap-6">
        <div>
          <h1 className="text-2xl font-black text-slate-900 tracking-tight">My Trips & PNR Lookup</h1>
          <p className="text-xs sm:text-sm text-slate-500 mt-1">
            Access your own reservation slips, boarding passes, and cancellation requests.
          </p>
        </div>

        <form onSubmit={handlePnrSearch} className="flex items-center gap-2 max-w-md w-full">
          <div className="relative flex-1">
            <Search className="w-4 h-4 text-slate-400 absolute left-3.5 top-1/2 -translate-y-1/2" />
            <input
              type="text"
              placeholder="Find your 10-digit PNR..."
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
        <div className="p-3.5 bg-rose-50 border border-rose-200 text-rose-800 rounded-2xl text-xs font-semibold flex items-center gap-2">
          <AlertCircle className="w-4 h-4 text-rose-600 shrink-0" />
          <span>{actionError}</span>
        </div>
      )}

      {pnrLookupError && (
        <div className="p-3.5 bg-amber-50 border border-amber-200 text-amber-800 rounded-2xl text-xs font-semibold flex items-center justify-between gap-2">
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
            <div className="flex items-center gap-2">
              <span className="text-[11px] font-black uppercase tracking-wider text-blue-700 bg-blue-100 px-2.5 py-1 rounded-lg">
                PNR Lookup Result
              </span>
              <span className="text-sm font-mono font-bold text-slate-900">{pnrLookupResult.pnr}</span>
              <Badge variant={pnrLookupResult.status === 'CONFIRMED' ? 'success' : 'danger'} size="sm">
                {pnrLookupResult.status}
              </Badge>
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
              {pnrLookupResult.journeyDate}
            </div>
            <Button
              onClick={() => handleDownload(pnrLookupResult.pnr)}
              variant="outline"
              size="sm"
              icon={Download}
              className="rounded-xl bg-white"
            >
              PDF Ticket
            </Button>
          </div>
        </div>
      )}

      {/* Tabs */}
      <div className="flex items-center gap-2 border-b border-slate-200 pb-2">
        {[
          { id: 'ALL', label: 'All Trips' },
          { id: 'UPCOMING', label: 'Upcoming Trips' },
          { id: 'CANCELLED', label: 'Cancelled Trips' },
        ].map((tab) => (
          <button
            key={tab.id}
            type="button"
            onClick={() => setActiveTab(tab.id)}
            className={`px-4 py-2 rounded-xl text-xs font-bold transition-all ${
              activeTab === tab.id
                ? 'bg-blue-600 text-white shadow-xs'
                : 'text-slate-600 hover:text-slate-900 hover:bg-slate-100'
            }`}
          >
            {tab.label}
          </button>
        ))}
      </div>

      {/* Bookings List */}
      <div className="space-y-4">
        {loading ? (
          <div className="p-12 text-center bg-white rounded-3xl border border-slate-200">
            <p className="text-sm font-semibold text-slate-500 animate-pulse">Loading trips history...</p>
          </div>
        ) : filteredBookings.length === 0 ? (
          <EmptyState
            title="No Bookings Found"
            description="You have no train bookings under this tab. Ready to plan your next journey?"
            actionLabel="Search Trains"
            onAction={() => navigate('/')}
          />
        ) : (
          filteredBookings.map((b) => {
            const isConfirmed = b.status === 'CONFIRMED';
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
                      <div className="flex items-center gap-2">
                        <h3 className="text-base font-bold text-slate-900">{b.trainName}</h3>
                        <span className="text-xs text-slate-400 font-semibold bg-slate-100 px-2 py-0.5 rounded">
                          #{b.trainNumber}
                        </span>
                      </div>
                      <span className="text-xs text-slate-500 font-medium">
                        Class: {b.classCode} ({b.coachType}) • PNR: <strong className="font-mono text-slate-800">{b.pnr}</strong>
                      </span>
                    </div>
                  </div>

                  <div className="flex items-center gap-3">
                    <Badge variant={isConfirmed ? 'success' : 'danger'} size="md">
                      {b.status}
                    </Badge>
                  </div>
                </div>

                <div className="grid grid-cols-1 sm:grid-cols-3 items-center py-2 gap-4">
                  <div>
                    <span className="text-xl font-black text-slate-900">{b.departureTime}</span>
                    <p className="text-xs font-bold text-slate-800 mt-0.5">{b.fromStationName} ({b.fromStationCode})</p>
                    <span className="text-[11px] text-slate-400">{b.journeyDate}</span>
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
                    <span className="text-[11px] text-slate-400">{b.journeyDate}</span>
                  </div>
                </div>

                <div className="pt-2 flex flex-wrap items-center gap-2">
                  <span className="text-xs font-bold text-slate-400">Passengers:</span>
                  {b.passengers?.map((p, idx) => (
                    <span
                      key={idx}
                      className="text-xs font-semibold text-slate-700 bg-slate-100 px-2.5 py-1 rounded-lg flex items-center gap-1.5"
                    >
                      <span>{p.name}</span>
                      <strong className="text-blue-700">({p.coachNumber}-{p.seatNumber})</strong>
                    </span>
                  ))}
                </div>

                <div className="pt-4 border-t border-slate-100 flex flex-wrap items-center justify-between gap-3 text-xs">
                  <div>
                    <span className="text-slate-400">Total Fare:</span>
                    <strong className="text-slate-900 ml-1 text-sm font-bold">₹{Math.round(b.totalAmount)}</strong>
                    {b.cancellationRefund != null && (
                      <span className="text-emerald-700 font-bold ml-3 bg-emerald-50 px-2 py-0.5 rounded">
                        Refund: ₹{Math.round(b.cancellationRefund)}
                      </span>
                    )}
                  </div>

                  <div className="flex items-center gap-2">
                    <Button
                      onClick={() => handleDownload(b.pnr)}
                      variant="outline"
                      size="sm"
                      icon={Download}
                      className="rounded-xl"
                    >
                      PDF Ticket
                    </Button>

                    {isConfirmed && (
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
            <h3 className="text-base font-bold text-slate-900">Cancellation Successful</h3>
            <p className="text-xs text-slate-600 leading-relaxed">{cancelResult.message}</p>
            <div className="p-3 bg-slate-50 rounded-xl text-xs space-y-1">
              <div className="flex justify-between">
                <span>Original Fare:</span>
                <strong>₹{Math.round(cancelResult.totalAmount)}</strong>
              </div>
              <div className="flex justify-between text-rose-600">
                <span>Cancellation Fee:</span>
                <strong>- ₹{Math.round(cancelResult.cancellationFee)}</strong>
              </div>
              <div className="flex justify-between text-emerald-700 font-bold pt-1 border-t border-slate-200">
                <span>Refund Processed:</span>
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
                <p className="font-bold">Important Cancellation Notice</p>
                <p className="mt-1 text-amber-700 leading-relaxed">
                  Upon cancellation, your seats will be released immediately. Standard cancellation fee will be deducted and the remaining refund will be initiated.
                </p>
              </div>
            </div>

            <div className="space-y-2 text-xs text-slate-600">
              <div className="flex justify-between">
                <span>Total Fare Paid</span>
                <strong className="text-slate-900">₹{Math.round(selectedBookingForCancel?.totalAmount || 0)}</strong>
              </div>
              <div className="flex justify-between text-slate-500">
                <span>Estimated Deduction</span>
                <span>≈ ₹{selectedBookingForCancel?.coachType === 'FIRST_AC' ? '240' : selectedBookingForCancel?.coachType === 'TWO_TIER_AC' ? '200' : '180'}</span>
              </div>
            </div>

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
