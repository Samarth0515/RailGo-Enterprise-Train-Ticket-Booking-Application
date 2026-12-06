import React, { useState, useEffect } from 'react';
import { adminService } from '../../services/adminService';
import { AdminLayout } from '../../components/layout/AdminLayout';
import { Badge } from '../../components/common/Badge';
import { Button } from '../../components/common/Button';
import { Download, Search, AlertTriangle, RefreshCw, CheckCircle2 } from 'lucide-react';

export const AdminBookingsPage = () => {
  const [bookings, setBookings] = useState([]);
  const [exceptions, setExceptions] = useState([]);
  const [loading, setLoading] = useState(true);
  const [search, setSearch] = useState('');
  const [actionBusyId, setActionBusyId] = useState(null);

  const loadAll = async () => {
    setLoading(true);
    try {
      const [bData, eData] = await Promise.all([
        adminService.getAllBookings(),
        adminService.getPaymentExceptions().catch(() => []),
      ]);
      setBookings(bData || []);
      setExceptions(eData || []);
    } catch (err) {
      console.error('Failed to load admin bookings:', err);
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    loadAll();
  }, []);

  const handleRetryRefund = async (refundId) => {
    setActionBusyId(refundId);
    try {
      await adminService.retryFailedRefund(refundId);
      await loadAll();
    } catch (err) {
      alert(err.response?.data?.message || 'Refund retry failed.');
    } finally {
      setActionBusyId(null);
    }
  };

  const handleResolveException = async (exId) => {
    setActionBusyId(`ex-${exId}`);
    try {
      await adminService.resolvePaymentException(exId);
      await loadAll();
    } catch (err) {
      alert(err.response?.data?.message || 'Failed to mark exception resolved.');
    } finally {
      setActionBusyId(null);
    }
  };

  const handleDownloadPdf = async (pnr) => {
    try {
      await adminService.downloadBookingPdf(pnr);
    } catch {
      alert('Failed to download PDF.');
    }
  };

  const filtered = bookings.filter(
    (b) =>
      b.pnr.includes(search) ||
      b.trainName?.toLowerCase().includes(search.toLowerCase()) ||
      b.passengers?.some((p) => p.name.toLowerCase().includes(search.toLowerCase()))
  );

  return (
    <AdminLayout title="Bookings & Passenger Master Audit">
      <div className="space-y-6">
        <div className="bg-white rounded-3xl border border-slate-200/90 p-6 shadow-subtle flex flex-col sm:flex-row items-center justify-between gap-4">
          <div className="relative w-full sm:w-80">
            <Search className="w-4 h-4 text-slate-400 absolute left-3.5 top-1/2 -translate-y-1/2" />
            <input
              type="text"
              placeholder="Search by PNR, passenger, or train..."
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              className="w-full pl-10 pr-4 py-2.5 bg-slate-50 border border-slate-200 rounded-xl text-xs font-semibold text-slate-900 focus:outline-none focus:ring-2 focus:ring-purple-500"
            />
          </div>

          <div className="text-xs text-slate-500 font-semibold">
            Showing <strong className="text-slate-900">{filtered.length}</strong> total platform reservations
          </div>
        </div>

        <div className="bg-white rounded-3xl border border-slate-200/90 shadow-subtle overflow-hidden">
          {loading ? (
            <div className="p-12 text-center text-xs text-slate-400 font-semibold animate-pulse">
              Loading passenger manifests...
            </div>
          ) : (
            <div className="overflow-x-auto">
              <table className="w-full text-left text-xs">
                <thead className="bg-slate-50/80 text-slate-500 uppercase font-bold border-b border-slate-100">
                  <tr>
                    <th className="p-4">PNR</th>
                    <th className="p-4">Train</th>
                    <th className="p-4">Journey Date</th>
                    <th className="p-4">Route</th>
                    <th className="p-4">Passengers</th>
                    <th className="p-4">Total Fare</th>
                    <th className="p-4">Status</th>
                    <th className="p-4 text-right">Ticket</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100 font-medium">
                  {filtered.map((b) => (
                    <tr key={b.pnr} className="hover:bg-slate-50/60 transition-colors">
                      <td className="p-4 font-mono font-bold text-blue-600">
                        {b.pnr}
                      </td>
                      <td className="p-4">
                        <span className="font-bold text-slate-900 block">{b.trainName}</span>
                        <span className="text-[11px] text-slate-400">#{b.trainNumber} • {b.classCode}</span>
                      </td>
                      <td className="p-4 text-slate-700">
                        {b.journeyDate}
                      </td>
                      <td className="p-4 text-slate-600">
                        {b.fromStationCode} → {b.toStationCode}
                      </td>
                      <td className="p-4">
                        <span className="font-bold text-slate-900 block">
                          {b.passengers?.map((p) => p.name).join(', ') || '1 Passenger'}
                        </span>
                        <span className="text-[11px] text-slate-400">
                          {b.passengers?.map((p) => `${p.coachNumber}-${p.seatNumber}`).join(', ')}
                        </span>
                      </td>
                      <td className="p-4 font-bold text-slate-900">
                        ₹{Math.round(b.totalAmount)}
                      </td>
                      <td className="p-4">
                        <Badge variant={b.status === 'CONFIRMED' ? 'success' : 'danger'} size="sm">
                          {b.status}
                        </Badge>
                      </td>
                      <td className="p-4 text-right">
                        <button
                          type="button"
                          onClick={() => handleDownloadPdf(b.pnr)}
                          className="p-1.5 rounded-lg text-slate-400 hover:text-blue-600 hover:bg-blue-50 transition-colors inline-block"
                          title="Download PDF Ticket Slip"
                        >
                          <Download className="w-4 h-4" />
                        </button>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </div>

        {exceptions.length > 0 && (
          <div className="bg-white rounded-3xl border border-amber-200 shadow-subtle p-6 space-y-4">
            <div className="flex items-center justify-between gap-2">
              <div className="flex items-center gap-2 text-amber-800 font-bold text-sm">
                <AlertTriangle className="w-4 h-4 text-amber-600" />
                <span>Payment &amp; Refund Reconciliation Exceptions</span>
              </div>
              <span className="text-xs font-semibold text-slate-500">
                {exceptions.filter((e) => e.status === 'OPEN').length} open
              </span>
            </div>
            <div className="overflow-x-auto">
              <table className="w-full text-left text-xs">
                <thead className="bg-slate-50 text-slate-500 uppercase font-bold border-b border-slate-100">
                  <tr>
                    <th className="p-3">Type</th>
                    <th className="p-3">PNR / Ref</th>
                    <th className="p-3">Amount</th>
                    <th className="p-3">Details</th>
                    <th className="p-3">Status</th>
                    <th className="p-3 text-right">Actions</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100">
                  {exceptions.map((ex) => (
                    <tr key={ex.id}>
                      <td className="p-3 font-bold text-slate-800">{ex.exceptionType}</td>
                      <td className="p-3 font-mono text-slate-700">
                        {ex.pnr || '-'}
                        {ex.refundId && <div className="text-[11px] text-slate-500">{ex.refundId}</div>}
                      </td>
                      <td className="p-3 font-bold">₹{Math.round(ex.amount || 0)}</td>
                      <td className="p-3 text-slate-600 max-w-md">{ex.details}</td>
                      <td className="p-3">
                        <Badge variant={ex.status === 'RESOLVED' ? 'success' : 'warning'} size="sm">
                          {ex.status}
                        </Badge>
                      </td>
                      <td className="p-3 text-right space-x-2">
                        {ex.refundId && ex.status === 'OPEN' && (
                          <Button
                            onClick={() => handleRetryRefund(ex.refundId)}
                            loading={actionBusyId === ex.refundId}
                            variant="outline"
                            size="sm"
                            icon={RefreshCw}
                            className="rounded-xl"
                          >
                            Retry Refund
                          </Button>
                        )}
                        {ex.status === 'OPEN' && (
                          <Button
                            onClick={() => handleResolveException(ex.id)}
                            loading={actionBusyId === `ex-${ex.id}`}
                            variant="ghost"
                            size="sm"
                            icon={CheckCircle2}
                            className="rounded-xl"
                          >
                            Resolve
                          </Button>
                        )}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </div>
        )}
      </div>
    </AdminLayout>
  );
};
