import React, { useState, useEffect, useCallback } from 'react';
import { useNavigate } from 'react-router-dom';
import { AdminLayout } from '../../components/layout/AdminLayout';
import { adminService } from '../../services/adminService';
import { Badge } from '../../components/common/Badge';
import { Button } from '../../components/common/Button';
import {
  IndianRupee,
  TicketCheck,
  Users,
  Train,
  AlertTriangle,
  TrendingUp,
  RefreshCw,
  ShieldAlert,
  Calendar,
  Percent,
} from 'lucide-react';

export const AdminDashboardPage = () => {
  const navigate = useNavigate();
  const todayIso = new Date().toISOString().slice(0, 10);
  const thirtyDaysAgoIso = new Date(Date.now() - 29 * 86400000).toISOString().slice(0, 10);

  const [fromDate, setFromDate] = useState(thirtyDaysAgoIso);
  const [toDate, setToDate] = useState(todayIso);
  const [stats, setStats] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  const loadStats = useCallback(async (fromVal = fromDate, toVal = toDate) => {
    setLoading(true);
    setError('');
    try {
      const data = await adminService.getDashboardStats({
        from: fromVal || undefined,
        to: toVal || undefined,
      });
      setStats(data);
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to load dashboard intelligence.');
    } finally {
      setLoading(false);
    }
  }, [fromDate, toDate]);

  useEffect(() => {
    loadStats(thirtyDaysAgoIso, todayIso);
  }, []);

  const applyPreset = (days) => {
    const end = new Date();
    const start = new Date(Date.now() - (days - 1) * 86400000);
    const f = start.toISOString().slice(0, 10);
    const t = end.toISOString().slice(0, 10);
    setFromDate(f);
    setToDate(t);
    loadStats(f, t);
  };

  const formatMoney = (val) => `₹${Math.round(Number(val || 0)).toLocaleString('en-IN')}`;

  return (
    <AdminLayout>
      <div className="space-y-8">
        <div className="flex flex-wrap items-center justify-between gap-4">
          <div>
            <h1 className="text-2xl font-black text-slate-900 tracking-tight">System Intelligence &amp; Reconciliation</h1>
            <p className="text-sm text-slate-500 mt-1">
              DB-aggregated seat-leg capacity, payment/refund reconciliation, and operational telemetry.
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-2 bg-white p-2 rounded-2xl border border-slate-200 shadow-subtle">
            <div className="flex items-center gap-1.5 px-2 text-xs font-semibold text-slate-500">
              <Calendar className="w-3.5 h-3.5" />
              <input
                type="date"
                value={fromDate}
                onChange={(e) => setFromDate(e.target.value)}
                aria-label="From date"
                className="border border-slate-200 rounded-lg px-2 py-1 text-xs font-mono text-slate-800"
              />
              <span>to</span>
              <input
                type="date"
                value={toDate}
                onChange={(e) => setToDate(e.target.value)}
                aria-label="To date"
                className="border border-slate-200 rounded-lg px-2 py-1 text-xs font-mono text-slate-800"
              />
            </div>
            <Button size="sm" variant="primary" onClick={() => loadStats(fromDate, toDate)} className="rounded-xl">
              Apply
            </Button>
            <Button size="sm" variant="ghost" onClick={() => applyPreset(7)} className="rounded-xl">
              7D
            </Button>
            <Button size="sm" variant="ghost" onClick={() => applyPreset(30)} className="rounded-xl">
              30D
            </Button>
            <Button size="sm" variant="outline" icon={RefreshCw} onClick={() => loadStats(fromDate, toDate)} className="rounded-xl">
              Refresh
            </Button>
          </div>
        </div>

        {error && (
          <div className="p-4 rounded-2xl bg-rose-50 border border-rose-200 text-rose-700 text-xs font-semibold">
            {error}
          </div>
        )}

        {loading ? (
          <div className="p-16 text-center bg-white rounded-3xl border border-slate-200 text-slate-500 animate-pulse">
            Computing reconciled metrics from database...
          </div>
        ) : stats && (
          <>
            {/* Financial & Operational KPIs */}
            <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-5">
              <div className="bg-white p-6 rounded-3xl border border-slate-200/80 shadow-subtle">
                <div className="flex items-center justify-between">
                  <span className="text-xs font-bold text-slate-400 uppercase tracking-wider">Net Revenue</span>
                  <div className="p-2.5 bg-emerald-50 text-emerald-600 rounded-xl">
                    <IndianRupee className="w-5 h-5" />
                  </div>
                </div>
                <p className="text-3xl font-black text-slate-900 mt-3 tracking-tight">
                  {formatMoney(stats.netRevenue)}
                </p>
                <p className="text-xs text-slate-500 mt-1.5 font-medium">
                  Captured {formatMoney(stats.capturedRevenue)} &minus; Refunded {formatMoney(stats.refundedAmount)}
                </p>
              </div>

              <div className="bg-white p-6 rounded-3xl border border-slate-200/80 shadow-subtle">
                <div className="flex items-center justify-between">
                  <span className="text-xs font-bold text-slate-400 uppercase tracking-wider">Seat-Leg Occupancy</span>
                  <div className="p-2.5 bg-blue-50 text-blue-600 rounded-xl">
                    <Percent className="w-5 h-5" />
                  </div>
                </div>
                <p className="text-3xl font-black text-slate-900 mt-3 tracking-tight">
                  {stats.overallOccupancyRate !== null && stats.overallOccupancyRate !== undefined
                    ? `${stats.overallOccupancyRate}%`
                    : 'N/A'}
                </p>
                <p className="text-xs text-slate-500 mt-1.5 font-medium">
                  {stats.totalSeatLegs > 0
                    ? `${stats.bookedSeatLegs} / ${stats.totalSeatLegs} seat-legs booked`
                    : 'No seat-leg capacity generated in range'}
                </p>
              </div>

              <div className="bg-white p-6 rounded-3xl border border-slate-200/80 shadow-subtle">
                <div className="flex items-center justify-between">
                  <span className="text-xs font-bold text-slate-400 uppercase tracking-wider">Bookings (Range)</span>
                  <div className="p-2.5 bg-indigo-50 text-indigo-600 rounded-xl">
                    <TicketCheck className="w-5 h-5" />
                  </div>
                </div>
                <p className="text-3xl font-black text-slate-900 mt-3 tracking-tight">
                  {stats.totalBookings}
                </p>
                <p className="text-xs text-slate-500 mt-1.5 font-medium">
                  {stats.confirmedBookings} confirmed &bull; {stats.cancelledBookings} cancelled
                  {stats.cancellationRateMeasured !== null && stats.cancellationRateMeasured !== undefined
                    ? ` (${stats.cancellationRateMeasured}%)`
                    : ''}
                </p>
              </div>

              <div className="bg-white p-6 rounded-3xl border border-slate-200/80 shadow-subtle">
                <div className="flex items-center justify-between">
                  <span className="text-xs font-bold text-slate-400 uppercase tracking-wider">Fleet &amp; Users</span>
                  <div className="p-2.5 bg-amber-50 text-amber-600 rounded-xl">
                    <Train className="w-5 h-5" />
                  </div>
                </div>
                <p className="text-3xl font-black text-slate-900 mt-3 tracking-tight">
                  {stats.activeTrains} <span className="text-base font-bold text-slate-400">/ {stats.totalTrains} active</span>
                </p>
                <p className="text-xs text-slate-500 mt-1.5 font-medium">
                  {stats.activeSchedulesInRange} active / {stats.cancelledSchedulesInRange} cancelled runs &bull; {stats.activeUsers} active users
                </p>
              </div>
            </div>

            {/* Secondary Operational & Reconciliation Telemetry Strip */}
            <div className="grid grid-cols-1 md:grid-cols-4 gap-4">
              <div className="bg-white p-4 rounded-2xl border border-slate-200/80 flex items-center justify-between">
                <div>
                  <span className="text-[11px] font-bold uppercase text-slate-400">Hold Conversion</span>
                  <p className="text-lg font-black text-slate-900 mt-0.5">
                    {stats.holdConversionRatePercent !== null && stats.holdConversionRatePercent !== undefined
                      ? `${stats.holdConversionRatePercent}%`
                      : 'N/A'}
                  </p>
                  <p className="text-[11px] text-slate-500">
                    {stats.confirmedHoldsCount} / {stats.totalHoldsCount} holds confirmed
                  </p>
                </div>
                <TrendingUp className="w-5 h-5 text-slate-400" />
              </div>

              <div className="bg-white p-4 rounded-2xl border border-slate-200/80 flex items-center justify-between">
                <div>
                  <span className="text-[11px] font-bold uppercase text-slate-400">Active Queue</span>
                  <p className="text-lg font-black text-slate-900 mt-0.5">
                    RAC: {stats.activeRacCount} &bull; WL: {stats.activeWaitlistCount}
                  </p>
                  <p className="text-[11px] text-slate-500">Live un-promoted queue entries</p>
                </div>
                <Users className="w-5 h-5 text-slate-400" />
              </div>

              <div className="bg-white p-4 rounded-2xl border border-slate-200/80 flex items-center justify-between">
                <div>
                  <span className="text-[11px] font-bold uppercase text-slate-400">Refund Pipeline</span>
                  <p className="text-lg font-black text-slate-900 mt-0.5">
                    {stats.failedRefundCount} failed &bull; {formatMoney(stats.pendingRefundAmount)} pending
                  </p>
                  <p className="text-[11px] text-slate-500">
                    Ledger delta: {formatMoney((stats.ledgerDiscrepancyMinor || 0) / 100)}
                  </p>
                </div>
                <AlertTriangle className={`w-5 h-5 ${stats.failedRefundCount > 0 ? 'text-amber-500' : 'text-slate-400'}`} />
              </div>

              <button
                type="button"
                onClick={() => navigate('/admin/bookings')}
                className="bg-white p-4 rounded-2xl border border-slate-200/80 hover:border-blue-300 flex items-center justify-between text-left transition-colors"
              >
                <div>
                  <span className="text-[11px] font-bold uppercase text-slate-400">Open Exceptions</span>
                  <p className="text-lg font-black text-slate-900 mt-0.5">
                    {stats.openReconciliationExceptions} open
                  </p>
                  <p className="text-[11px] text-blue-600 font-semibold">Review in Bookings &amp; Exceptions &rarr;</p>
                </div>
                <ShieldAlert className={`w-5 h-5 ${stats.openReconciliationExceptions > 0 ? 'text-rose-500' : 'text-emerald-500'}`} />
              </button>
            </div>

            <div className="grid grid-cols-1 lg:grid-cols-3 gap-6">
              {/* Daily Booking & Revenue Trends */}
              <div className="lg:col-span-2 bg-white p-6 rounded-3xl border border-slate-200/80 shadow-subtle">
                <h2 className="font-bold text-slate-900 text-base mb-4">
                  Daily Trend ({stats.filterFrom} to {stats.filterTo})
                </h2>

                {(!stats.recentBookingsTrend || stats.recentBookingsTrend.length === 0) ? (
                  <p className="text-xs text-slate-400 py-8 text-center">No bookings recorded in the selected date window.</p>
                ) : (
                  <div className="space-y-3 max-h-72 overflow-y-auto pr-1">
                    {stats.recentBookingsTrend.map((d, i) => (
                      <div key={i} className="space-y-1">
                        <div className="flex justify-between text-xs font-semibold text-slate-600">
                          <span className="font-mono">{d.date}</span>
                          <span className="text-slate-900 font-bold">
                            {d.bookingsCount} total ({d.confirmedBookings} cnf / {d.cancelledBookings} can) &bull; Net {formatMoney(d.netRevenue)}
                          </span>
                        </div>
                        <div className="w-full h-2.5 bg-slate-100 rounded-full overflow-hidden">
                          <div
                            className="h-full bg-gradient-to-r from-blue-600 to-indigo-600 rounded-full"
                            style={{ width: `${Math.min(100, (d.bookingsCount / Math.max(...stats.recentBookingsTrend.map((x) => x.bookingsCount), 1)) * 100)}%` }}
                          />
                        </div>
                      </div>
                    ))}
                  </div>
                )}
              </div>

              {/* Net Revenue by Class */}
              <div className="bg-white p-6 rounded-3xl border border-slate-200/80 shadow-subtle">
                <h2 className="font-bold text-slate-900 text-base mb-4">Net Revenue by Coach Class</h2>

                {(!stats.classMetrics || stats.classMetrics.length === 0) ? (
                  <p className="text-xs text-slate-400 py-8 text-center">No settled class revenue in selected range.</p>
                ) : (
                  <div className="space-y-3">
                    {stats.classMetrics.map((cm) => (
                      <div key={cm.coachType} className="p-3 bg-slate-50 rounded-xl border border-slate-100 flex items-center justify-between">
                        <div>
                          <span className="text-xs font-black text-slate-800">{cm.coachType}</span>
                          <p className="text-[11px] text-slate-500">
                            {cm.bookingsCount} booking(s) &bull; Gross {formatMoney(cm.grossRevenue)}
                          </p>
                        </div>
                        <span className="text-sm font-black text-slate-900">{formatMoney(cm.netRevenue)}</span>
                      </div>
                    ))}
                  </div>
                )}
              </div>
            </div>

            {/* Train Seat-Leg Capacity & Occupancy (No Fabricated Fallback) */}
            <div className="bg-white rounded-3xl border border-slate-200/80 shadow-subtle p-6">
              <div className="flex flex-wrap items-center justify-between gap-2 mb-4">
                <h2 className="font-bold text-slate-900 text-base">Train Seat-Leg Occupancy &amp; Fleet Utilization</h2>
                <Badge variant={stats.occupancyDataStatus === 'MEASURED' ? 'success' : 'warning'} size="sm">
                  {stats.occupancyDataStatus === 'MEASURED' ? 'MEASURED INVENTORY' : 'NO CAPACITY INVENTORY IN RANGE'}
                </Badge>
              </div>
              <div className="overflow-x-auto">
                <table className="w-full text-left border-collapse">
                  <thead>
                    <tr className="border-b border-slate-200/80 text-[11px] font-bold text-slate-400 uppercase tracking-wider">
                      <th className="py-3 px-4">Train</th>
                      <th className="py-3 px-4">Status</th>
                      <th className="py-3 px-4">Configured Seats</th>
                      <th className="py-3 px-4">Seat-Legs (Booked / Total)</th>
                      <th className="py-3 px-4">Runs (Cancelled)</th>
                      <th className="py-3 px-4">Occupancy %</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-100 text-xs">
                    {(stats.topTrainsOccupancy || []).length === 0 ? (
                      <tr>
                        <td colSpan={6} className="py-8 text-center text-slate-400">
                          No trains registered yet.
                        </td>
                      </tr>
                    ) : (
                      stats.topTrainsOccupancy.map((t) => (
                        <tr key={t.trainNumber} className="hover:bg-slate-50/70">
                          <td className="py-3.5 px-4 font-bold text-slate-900">
                            {t.trainName} <span className="text-slate-400 font-mono">#{t.trainNumber}</span>
                          </td>
                          <td className="py-3.5 px-4">
                            <Badge variant={t.trainStatus === 'ACTIVE' ? 'success' : 'secondary'} size="sm">
                              {t.trainStatus}
                            </Badge>
                          </td>
                          <td className="py-3.5 px-4 font-mono">
                            {t.totalSeats} ({t.totalCoaches} coaches)
                          </td>
                          <td className="py-3.5 px-4 font-bold text-blue-700 font-mono">
                            {t.bookedSeatLegs} / {t.totalSeatLegs}
                          </td>
                          <td className="py-3.5 px-4 font-mono text-slate-600">
                            {t.schedulesCount} ({t.cancelledSchedulesCount})
                          </td>
                          <td className="py-3.5 px-4">
                            {t.occupancyPercentage !== null && t.occupancyPercentage !== undefined ? (
                              <Badge variant={t.occupancyPercentage > 70 ? 'danger' : 'success'} size="sm">
                                {t.occupancyPercentage}%
                              </Badge>
                            ) : (
                              <span className="text-slate-400 font-semibold italic">N/A (No inventory)</span>
                            )}
                          </td>
                        </tr>
                      ))
                    )}
                  </tbody>
                </table>
              </div>
            </div>
          </>
        )}
      </div>
    </AdminLayout>
  );
};
