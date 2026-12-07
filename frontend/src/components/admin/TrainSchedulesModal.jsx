import React, { useState, useEffect } from 'react';
import { Modal } from '../common/Modal';
import { Button } from '../common/Button';
import { Badge } from '../common/Badge';
import { adminService } from '../../services/adminService';
import { Calendar, AlertCircle, Sliders, ClipboardCheck, Clock, ShieldAlert, Download, FileSpreadsheet } from 'lucide-react';

export const TrainSchedulesModal = ({ isOpen, onClose, train, onSchedulesUpdated }) => {
  const [schedules, setSchedules] = useState([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');
  const [generating, setGenerating] = useState(false);

  const [selectedScheduleId, setSelectedScheduleId] = useState(null);
  const [panelMode, setPanelMode] = useState('QUOTAS');
  const [queueOverview, setQueueOverview] = useState(null);
  const [queueLoading, setQueueLoading] = useState(false);
  const [savingQuotas, setSavingQuotas] = useState(false);
  const [preparingChart, setPreparingChart] = useState(false);
  const [chartResultMsg, setChartResultMsg] = useState('');
  const [quotaEdits, setQuotaEdits] = useState([]);

  const [opsData, setOpsData] = useState(null);
  const [opsLoading, setOpsLoading] = useState(false);
  const [delayMinutes, setDelayMinutes] = useState(0);
  const [platformOverride, setPlatformOverride] = useState('');
  const [rescheduledDepartureTime, setRescheduledDepartureTime] = useState('');
  const [opReason, setOpReason] = useState('');
  const [savingOps, setSavingOps] = useState(false);

  const [bulkPreview, setBulkPreview] = useState(null);
  const [bulkResult, setBulkResult] = useState(null);
  const [loadingBulk, setLoadingBulk] = useState(false);
  const [executingBulk, setExecutingBulk] = useState(false);

  const [manifestData, setManifestData] = useState(null);
  const [manifestLoading, setManifestLoading] = useState(false);
  const [downloadingManifest, setDownloadingManifest] = useState(false);

  const todayStr = new Date().toISOString().split('T')[0];
  const plus7Str = new Date(Date.now() + 7 * 86400000).toISOString().split('T')[0];
  const [startDate, setStartDate] = useState(todayStr);
  const [endDate, setEndDate] = useState(plus7Str);

  useEffect(() => {
    if (isOpen && train?.id) {
      loadSchedules();
    }
  }, [isOpen, train?.id]);

  const loadSchedules = async () => {
    setLoading(true);
    setError('');
    try {
      const data = await adminService.getTrainSchedules(train.id);
      setSchedules(data || []);
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to load schedules.');
    } finally {
      setLoading(false);
    }
  };

  const handleGenerate = async (e) => {
    e.preventDefault();
    setGenerating(true);
    setError('');
    try {
      const data = await adminService.generateTrainSchedules(train.id, { startDate, endDate });
      setSchedules(data || []);
      if (onSchedulesUpdated) onSchedulesUpdated();
    } catch (err) {
      setError(err.response?.data?.message || 'Could not generate schedules.');
    } finally {
      setGenerating(false);
    }
  };

  const handleToggleRunStatus = async (schedule) => {
    const nextStatus = schedule.status === 'ACTIVE' ? 'CANCELLED' : 'ACTIVE';
    setError('');
    try {
      const updated = await adminService.updateScheduleStatus(schedule.id, nextStatus);
      setSchedules((prev) => prev.map((s) => (s.id === updated.id ? updated : s)));
      if (onSchedulesUpdated) onSchedulesUpdated();
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to update schedule status.');
    }
  };

  const handleOpenQuotas = async (scheduleId) => {
    setSelectedScheduleId(scheduleId);
    setPanelMode('QUOTAS');
    setQueueLoading(true);
    setChartResultMsg('');
    setError('');
    try {
      const overview = await adminService.getScheduleQuotas(scheduleId);
      setQueueOverview(overview);
      const existing = overview.quotas || [];
      if (existing.length > 0) {
        setQuotaEdits(existing.map((q) => ({ ...q })));
      } else {
        const classTypes = [...new Set((train.coaches || []).map((c) => c.coachType))];
        const defaults = (classTypes.length ? classTypes : ['THREE_TIER_AC']).map((ct) => ({
          coachType: ct,
          quotaCode: 'GENERAL',
          allocatedSeats: 0,
          racCapacity: 2,
          waitlistCapacity: 10,
          enabled: true,
        }));
        setQuotaEdits(defaults);
      }
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to load quota and queue details.');
    } finally {
      setQueueLoading(false);
    }
  };

  const handleSaveQuotas = async () => {
    if (!selectedScheduleId || quotaEdits.length === 0) return;
    setSavingQuotas(true);
    setError('');
    try {
      const updated = await adminService.updateScheduleQuotas(
        selectedScheduleId,
        quotaEdits.map((q) => ({
          coachType: q.coachType,
          quotaCode: q.quotaCode,
          allocatedSeats: Number(q.allocatedSeats) || 0,
          racCapacity: Number(q.racCapacity) || 0,
          waitlistCapacity: Number(q.waitlistCapacity) || 0,
          maxPassengersPerBooking: q.maxPassengersPerBooking ? Number(q.maxPassengersPerBooking) : null,
          tatkalFeeRate: q.tatkalFeeRate ? Number(q.tatkalFeeRate) : null,
          enabled: q.enabled !== false,
        }))
      );
      setQueueOverview(updated);
      setQuotaEdits((updated.quotas || []).map((q) => ({ ...q })));
      setChartResultMsg('Quota & RAC/WL capacities saved cleanly.');
    } catch (err) {
      setError(err.response?.data?.message || 'Could not update schedule quotas.');
    } finally {
      setSavingQuotas(false);
    }
  };

  const handlePrepareChart = async () => {
    if (!selectedScheduleId) return;
    setPreparingChart(true);
    setError('');
    try {
      const res = await adminService.prepareScheduleChart(selectedScheduleId);
      await handleOpenQuotas(selectedScheduleId);
      setChartResultMsg(res.message);
      await loadSchedules();
    } catch (err) {
      setError(err.response?.data?.message || 'Chart preparation failed.');
    } finally {
      setPreparingChart(false);
    }
  };

  const handleOpenOperations = async (scheduleId) => {
    setSelectedScheduleId(scheduleId);
    setPanelMode('OPERATIONS');
    setOpsLoading(true);
    setBulkPreview(null);
    setBulkResult(null);
    setChartResultMsg('');
    setError('');
    try {
      const data = await adminService.getScheduleOperations(scheduleId);
      setOpsData(data);
      setDelayMinutes(data.delayMinutes || 0);
      setPlatformOverride(data.platformOverride || '');
      setRescheduledDepartureTime(data.rescheduledDepartureTime || '');
      setOpReason(data.operationalReason || '');
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to load run operations.');
    } finally {
      setOpsLoading(false);
    }
  };

  const handleSaveOperations = async (e) => {
    e.preventDefault();
    if (!selectedScheduleId || !opReason.trim()) {
      setError('Operational reason is required.');
      return;
    }
    setSavingOps(true);
    setError('');
    try {
      const updated = await adminService.updateScheduleOperations(selectedScheduleId, {
        delayMinutes: Number(delayMinutes) || 0,
        platformOverride: platformOverride.trim(),
        rescheduledDepartureTime: rescheduledDepartureTime.trim(),
        reason: opReason.trim(),
      });
      setOpsData(updated);
      setChartResultMsg('Admin-entered operational update saved and affected passengers notified.');
      await loadSchedules();
      onSchedulesUpdated?.();
    } catch (err) {
      setError(err.response?.data?.message || 'Could not update run operations.');
    } finally {
      setSavingOps(false);
    }
  };

  const handlePreviewBulkCancel = async () => {
    if (!selectedScheduleId) return;
    setLoadingBulk(true);
    setError('');
    try {
      const prev = await adminService.previewBulkRunCancellation(selectedScheduleId);
      setBulkPreview(prev);
    } catch (err) {
      setError(err.response?.data?.message || 'Could not load bulk cancellation preview.');
    } finally {
      setLoadingBulk(false);
    }
  };

  const handleExecuteBulkCancel = async () => {
    if (!selectedScheduleId) return;
    const reasonText = opReason.trim() || 'Operational cancellation of dated train run';
    setExecutingBulk(true);
    setError('');
    try {
      const res = await adminService.executeBulkRunCancellation(selectedScheduleId, {
        reason: reasonText,
        waiveCancellationFee: true,
      });
      setBulkResult(res);
      await handleOpenOperations(selectedScheduleId);
      setBulkResult(res);
      await loadSchedules();
      onSchedulesUpdated?.();
    } catch (err) {
      setError(err.response?.data?.message || 'Bulk run cancellation failed.');
    } finally {
      setExecutingBulk(false);
    }
  };

  const handleOpenManifest = async (scheduleId) => {
    setSelectedScheduleId(scheduleId);
    setPanelMode('MANIFEST');
    setManifestLoading(true);
    setError('');
    try {
      const data = await adminService.getScheduleManifest(scheduleId);
      setManifestData(data);
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to load masked reservation manifest.');
    } finally {
      setManifestLoading(false);
    }
  };

  const handleDownloadManifestCsv = async () => {
    if (!selectedScheduleId) return;
    setDownloadingManifest(true);
    try {
      await adminService.downloadScheduleManifestCsv(selectedScheduleId);
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to export masked manifest CSV.');
    } finally {
      setDownloadingManifest(false);
    }
  };

  if (!train) return null;

  return (
    <Modal
      isOpen={isOpen}
      onClose={onClose}
      title={`Manage Schedules — #${train.trainNumber}`}
      subtitle={`${train.trainName} • Runs: ${train.runsOnDays}`}
      maxWidth="max-w-4xl"
    >
      <div className="space-y-5 text-xs">
        {error && (
          <div className="p-3 bg-rose-50 border border-rose-200 text-rose-800 rounded-xl font-semibold flex items-center gap-2">
            <AlertCircle className="w-4 h-4 text-rose-600 shrink-0" />
            <span>{error}</span>
          </div>
        )}

        <form onSubmit={handleGenerate} className="p-4 rounded-2xl bg-slate-50 border border-slate-200/80 flex flex-wrap items-end gap-3">
          <div>
            <label className="block font-bold text-slate-700 mb-1">Start Date</label>
            <input
              type="date"
              required
              min={todayStr}
              value={startDate}
              onChange={(e) => setStartDate(e.target.value)}
              className="px-3 py-2 rounded-xl border border-slate-200 bg-white font-semibold"
            />
          </div>
          <div>
            <label className="block font-bold text-slate-700 mb-1">End Date</label>
            <input
              type="date"
              required
              min={startDate}
              value={endDate}
              onChange={(e) => setEndDate(e.target.value)}
              className="px-3 py-2 rounded-xl border border-slate-200 bg-white font-semibold"
            />
          </div>
          <Button type="submit" loading={generating} variant="primary" size="md" icon={Calendar} className="rounded-xl">
            Generate Matching Runs
          </Button>
        </form>

        <div className="border border-slate-200 rounded-2xl overflow-hidden max-h-80 overflow-y-auto">
          {loading ? (
            <p className="p-8 text-center text-slate-400 font-semibold">Loading schedules...</p>
          ) : schedules.length === 0 ? (
            <p className="p-8 text-center text-slate-400">No dated schedules generated yet.</p>
          ) : (
            <table className="w-full text-left">
              <thead className="bg-slate-50 text-slate-500 font-bold border-b border-slate-200 sticky top-0">
                <tr>
                  <th className="p-3">Journey Date</th>
                  <th className="p-3">Availability</th>
                  <th className="p-3">Booked</th>
                  <th className="p-3">Status</th>
                  <th className="p-3 text-right">Run Control</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {schedules.map((s) => (
                  <tr key={s.id}>
                    <td className="p-3 font-mono font-bold text-slate-900">{s.journeyDate}</td>
                    <td className="p-3 text-slate-600">
                      {s.availableSeats} / {s.totalSeats} seats
                    </td>
                    <td className="p-3 font-semibold text-blue-700">{s.bookedSeats}</td>
                    <td className="p-3">
                      <div className="flex flex-wrap items-center gap-1">
                        <Badge variant={s.status === 'ACTIVE' ? 'success' : 'danger'} size="sm">
                          {s.status}
                        </Badge>
                        {s.delayMinutes > 0 && (
                          <Badge variant="warning" size="sm">+{s.delayMinutes}m</Badge>
                        )}
                        {s.platformOverride && (
                          <Badge variant="primary" size="sm">{s.platformOverride}</Badge>
                        )}
                        {s.chartPrepared && (
                          <Badge variant="secondary" size="sm">CHARTED</Badge>
                        )}
                      </div>
                    </td>
                    <td className="p-3 text-right space-x-1.5 whitespace-nowrap">
                      <button
                        type="button"
                        onClick={() => handleOpenOperations(s.id)}
                        className="px-2 py-1 rounded-lg font-bold bg-amber-50 hover:bg-amber-100 text-amber-800 transition-colors"
                      >
                        Run Ops
                      </button>
                      <button
                        type="button"
                        onClick={() => handleOpenManifest(s.id)}
                        className="px-2 py-1 rounded-lg font-bold bg-slate-100 hover:bg-slate-200 text-slate-700 transition-colors"
                      >
                        Manifest
                      </button>
                      <button
                        type="button"
                        onClick={() => handleOpenQuotas(s.id)}
                        className="px-2 py-1 rounded-lg font-bold bg-indigo-50 hover:bg-indigo-100 text-indigo-700 transition-colors"
                      >
                        Quotas
                      </button>
                      <button
                        type="button"
                        onClick={() => handleToggleRunStatus(s)}
                        className={`px-2 py-1 rounded-lg font-bold transition-colors ${
                          s.status === 'ACTIVE'
                            ? 'bg-rose-50 hover:bg-rose-100 text-rose-700'
                            : 'bg-emerald-50 hover:bg-emerald-100 text-emerald-700'
                        }`}
                      >
                        {s.status === 'ACTIVE' ? 'Cancel' : 'Restore'}
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>

        {selectedScheduleId && panelMode === 'QUOTAS' && (
          <div className="p-4 rounded-2xl bg-slate-50 border border-slate-200 space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex items-center gap-2 font-bold text-slate-800">
                <Sliders className="w-4 h-4 text-indigo-600" />
                <span>Schedule #{selectedScheduleId} Quotas &amp; Queue Management</span>
                {queueOverview?.chartPrepared && (
                  <Badge variant="success" size="sm">CHART PREPARED</Badge>
                )}
              </div>
              <div className="flex items-center gap-2">
                {!queueOverview?.chartPrepared && (
                  <>
                    <Button
                      onClick={handleSaveQuotas}
                      loading={savingQuotas}
                      variant="outline"
                      size="sm"
                      className="rounded-xl bg-white"
                    >
                      Save Quotas
                    </Button>
                    <Button
                      onClick={handlePrepareChart}
                      loading={preparingChart}
                      variant="primary"
                      size="sm"
                      icon={ClipboardCheck}
                      className="rounded-xl"
                    >
                      Finalize Chart &amp; Refund WL
                    </Button>
                  </>
                )}
              </div>
            </div>

            {chartResultMsg && (
              <div className="p-2.5 bg-emerald-50 border border-emerald-200 text-emerald-800 rounded-xl font-semibold">
                {chartResultMsg}
              </div>
            )}

            {queueLoading ? (
              <p className="text-slate-400">Loading quota and queue details...</p>
            ) : (
              <>
                <div className="overflow-x-auto bg-white rounded-xl border border-slate-200">
                  <table className="w-full text-left">
                    <thead className="bg-slate-50 text-slate-500 font-bold border-b border-slate-100">
                      <tr>
                        <th className="p-2">Class</th>
                        <th className="p-2">Quota</th>
                        <th className="p-2">Reserved Seats</th>
                        <th className="p-2">RAC Cap</th>
                        <th className="p-2">WL Cap</th>
                        <th className="p-2">Queued</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-slate-100">
                      {quotaEdits.map((q, idx) => (
                        <tr key={`${q.coachType}-${q.quotaCode}-${idx}`}>
                          <td className="p-2 font-bold">{q.coachType}</td>
                          <td className="p-2 font-bold text-indigo-700">{q.quotaCode}</td>
                          <td className="p-2">
                            <input
                              type="number"
                              min="0"
                              disabled={queueOverview?.chartPrepared}
                              value={q.allocatedSeats}
                              onChange={(e) => {
                                const next = [...quotaEdits];
                                next[idx].allocatedSeats = e.target.value;
                                setQuotaEdits(next);
                              }}
                              className="w-16 px-2 py-1 border border-slate-200 rounded-lg"
                            />
                          </td>
                          <td className="p-2">
                            <input
                              type="number"
                              min="0"
                              disabled={queueOverview?.chartPrepared}
                              value={q.racCapacity}
                              onChange={(e) => {
                                const next = [...quotaEdits];
                                next[idx].racCapacity = e.target.value;
                                setQuotaEdits(next);
                              }}
                              className="w-16 px-2 py-1 border border-slate-200 rounded-lg"
                            />
                          </td>
                          <td className="p-2">
                            <input
                              type="number"
                              min="0"
                              disabled={queueOverview?.chartPrepared}
                              value={q.waitlistCapacity}
                              onChange={(e) => {
                                const next = [...quotaEdits];
                                next[idx].waitlistCapacity = e.target.value;
                                setQuotaEdits(next);
                              }}
                              className="w-16 px-2 py-1 border border-slate-200 rounded-lg"
                            />
                          </td>
                          <td className="p-2 text-slate-500">
                            RAC: {q.activeRacCount || 0} / WL: {q.activeWaitlistCount || 0}
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>

                {queueOverview?.entries?.length > 0 && (
                  <div className="bg-white rounded-xl border border-slate-200 overflow-x-auto max-h-40 overflow-y-auto">
                    <table className="w-full text-left">
                      <thead className="bg-slate-50 text-slate-500 font-bold border-b border-slate-100">
                        <tr>
                          <th className="p-2">PNR</th>
                          <th className="p-2">Passenger</th>
                          <th className="p-2">Class / Quota</th>
                          <th className="p-2">Queue Pos</th>
                          <th className="p-2">Status</th>
                        </tr>
                      </thead>
                      <tbody className="divide-y divide-slate-100">
                        {queueOverview.entries.map((qe) => (
                          <tr key={qe.queueRef}>
                            <td className="p-2 font-mono font-bold text-blue-700">{qe.pnr}</td>
                            <td className="p-2 font-semibold">{qe.passengerName}</td>
                            <td className="p-2">{qe.classCode} / {qe.quotaCode}</td>
                            <td className="p-2 font-bold">{qe.queueType} {qe.currentPosition || qe.originalQueueNumber}</td>
                            <td className="p-2">{qe.status}</td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                )}
              </>
            )}
          </div>
        )}

        {selectedScheduleId && panelMode === 'OPERATIONS' && (
          <div className="p-4 rounded-2xl bg-amber-50/50 border border-amber-200 space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex items-center gap-2 font-bold text-slate-900">
                <Clock className="w-4 h-4 text-amber-600" />
                <span>Schedule #{selectedScheduleId} Run Operations &amp; Bulk Cancellation</span>
                {opsData && (
                  <Badge variant={opsData.runStatus === 'ACTIVE' ? 'success' : 'danger'} size="sm">
                    Run: {opsData.runStatus}
                  </Badge>
                )}
              </div>
              <Button
                type="button"
                variant="outline"
                size="sm"
                icon={ShieldAlert}
                loading={loadingBulk}
                onClick={handlePreviewBulkCancel}
                className="rounded-xl bg-white border-rose-200 text-rose-700 hover:bg-rose-50"
              >
                Preview Bulk Cancel &amp; Refunds
              </Button>
            </div>

            {chartResultMsg && (
              <div className="p-2.5 bg-emerald-50 border border-emerald-200 text-emerald-800 rounded-xl font-semibold">
                {chartResultMsg}
              </div>
            )}

            {opsLoading ? (
              <p className="text-slate-400">Loading dated run state...</p>
            ) : (
              <form onSubmit={handleSaveOperations} className="grid grid-cols-1 sm:grid-cols-4 gap-3 bg-white p-3.5 rounded-xl border border-amber-200/70">
                <div>
                  <label className="block font-bold text-slate-700 mb-1">Delay (min)</label>
                  <input
                    type="number"
                    min="0"
                    max="1440"
                    value={delayMinutes}
                    onChange={(e) => setDelayMinutes(e.target.value)}
                    className="w-full px-2.5 py-1.5 rounded-lg border border-slate-200"
                  />
                </div>
                <div>
                  <label className="block font-bold text-slate-700 mb-1">Platform Override</label>
                  <input
                    type="text"
                    placeholder="e.g. PF-4"
                    value={platformOverride}
                    onChange={(e) => setPlatformOverride(e.target.value)}
                    className="w-full px-2.5 py-1.5 rounded-lg border border-slate-200"
                  />
                </div>
                <div>
                  <label className="block font-bold text-slate-700 mb-1">Revised Dep (HH:mm)</label>
                  <input
                    type="text"
                    placeholder="18:45"
                    value={rescheduledDepartureTime}
                    onChange={(e) => setRescheduledDepartureTime(e.target.value)}
                    className="w-full px-2.5 py-1.5 rounded-lg border border-slate-200"
                  />
                </div>
                <div>
                  <label className="block font-bold text-slate-700 mb-1">Reason (Audit Required)</label>
                  <input
                    type="text"
                    required
                    placeholder="Track maintenance / Fog delay"
                    value={opReason}
                    onChange={(e) => setOpReason(e.target.value)}
                    className="w-full px-2.5 py-1.5 rounded-lg border border-slate-200"
                  />
                </div>
                <div className="sm:col-span-4 flex items-center justify-between pt-1">
                  <span className="text-[11px] text-slate-500">
                    Recorded explicitly as an Admin-entered operational update; notifies active travelers.
                  </span>
                  <Button type="submit" size="sm" variant="primary" loading={savingOps} className="rounded-xl">
                    Save Advisory &amp; Notify
                  </Button>
                </div>
              </form>
            )}

            {bulkPreview && (
              <div className="p-3.5 rounded-xl bg-rose-50 border border-rose-200 space-y-3">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div className="font-bold text-rose-900">
                    Bulk Cancellation Impact Preview: {bulkPreview.activeConfirmedCount} confirmed, {bulkPreview.pendingCount} pending &bull; Refundable total: ₹{Math.round(bulkPreview.totalRefundableAmount || 0)}
                  </div>
                  <Button
                    type="button"
                    size="sm"
                    variant="danger"
                    loading={executingBulk}
                    onClick={handleExecuteBulkCancel}
                    className="rounded-xl"
                  >
                    Confirm Run Cancellation &amp; Refund All
                  </Button>
                </div>
                {bulkPreview.bookings?.length > 0 && (
                  <div className="max-h-32 overflow-y-auto bg-white rounded-lg border border-rose-200">
                    <table className="w-full text-left">
                      <thead className="bg-rose-50/70 text-rose-800 font-bold">
                        <tr>
                          <th className="p-2">PNR</th>
                          <th className="p-2">Traveler</th>
                          <th className="p-2">Status</th>
                          <th className="p-2">Refundable</th>
                        </tr>
                      </thead>
                      <tbody className="divide-y divide-rose-100">
                        {bulkPreview.bookings.map((bk) => (
                          <tr key={bk.pnr}>
                            <td className="p-2 font-mono font-bold">{bk.pnr}</td>
                            <td className="p-2">{bk.accountHolderMasked}</td>
                            <td className="p-2">{bk.status}</td>
                            <td className="p-2 font-bold">₹{Math.round(bk.refundableAmount || 0)}</td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                )}
              </div>
            )}

            {bulkResult && (
              <div className="p-3 rounded-xl bg-emerald-50 border border-emerald-200 text-emerald-900 space-y-1">
                <div className="font-bold">
                  Bulk Run Cancellation {bulkResult.idempotentReplay ? '(Idempotent Replay)' : 'Executed'} &bull; Correlation: {bulkResult.correlationId}
                </div>
                <div>
                  Refunded: {bulkResult.refundSucceededCount} &bull; Failed: {bulkResult.refundFailedCount} &bull; Expired Pending: {bulkResult.expiredPendingCount} &bull; Total Refunded: ₹{Math.round(bulkResult.totalRefundedAmount || 0)}
                </div>
              </div>
            )}

            {opsData?.events?.length > 0 && (
              <div className="bg-white rounded-xl border border-amber-200/70 p-3 space-y-1.5 max-h-36 overflow-y-auto">
                <div className="font-bold text-slate-700">Operational Event Timeline</div>
                {opsData.events.map((ev) => (
                  <div key={ev.id} className="flex flex-wrap items-center justify-between gap-2 text-[11px] border-t border-slate-100 pt-1">
                    <span className="font-bold text-slate-800">{ev.eventType}</span>
                    <span className="text-slate-600">{ev.reason}</span>
                    <span className="font-mono text-indigo-700">{ev.correlationId}</span>
                  </div>
                ))}
              </div>
            )}
          </div>
        )}

        {selectedScheduleId && panelMode === 'MANIFEST' && (
          <div className="p-4 rounded-2xl bg-slate-50 border border-slate-200 space-y-3">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex items-center gap-2 font-bold text-slate-900">
                <FileSpreadsheet className="w-4 h-4 text-blue-600" />
                <span>Schedule #{selectedScheduleId} Masked Chart Manifest (Least-Privilege PII)</span>
              </div>
              <Button
                type="button"
                size="sm"
                variant="primary"
                icon={Download}
                loading={downloadingManifest}
                onClick={handleDownloadManifestCsv}
                className="rounded-xl"
              >
                Download Masked CSV
              </Button>
            </div>

            {manifestLoading ? (
              <p className="text-slate-400">Generating least-privilege manifest...</p>
            ) : manifestData && (
              <>
                <div className="text-[11px] text-slate-600 font-semibold">
                  Entries: {manifestData.totalEntries} (CNF: {manifestData.confirmedCount} &bull; RAC: {manifestData.racCount} &bull; WL: {manifestData.waitlistCount})
                </div>
                <div className="bg-white rounded-xl border border-slate-200 overflow-x-auto max-h-48 overflow-y-auto">
                  <table className="w-full text-left">
                    <thead className="bg-slate-50 text-slate-500 font-bold border-b border-slate-100">
                      <tr>
                        <th className="p-2">PNR</th>
                        <th className="p-2">Passenger (Masked)</th>
                        <th className="p-2">Segment</th>
                        <th className="p-2">Quota / Status</th>
                        <th className="p-2">Seat / Coach</th>
                        <th className="p-2">Contact</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-slate-100">
                      {(manifestData.entries || []).length === 0 ? (
                        <tr>
                          <td colSpan={6} className="p-6 text-center text-slate-400">No confirmed passengers on this schedule.</td>
                        </tr>
                      ) : (
                        manifestData.entries.map((row, idx) => (
                          <tr key={`${row.pnr}-${idx}`}>
                            <td className="p-2 font-mono font-bold text-blue-700">{row.pnr}</td>
                            <td className="p-2 font-semibold">{row.passengerMasked} ({row.age}/{row.gender})</td>
                            <td className="p-2">{row.segment}</td>
                            <td className="p-2">{row.quotaCode} / {row.reservationStatus}</td>
                            <td className="p-2 font-mono">
                              {row.allocatedCoach ? `${row.allocatedCoach}-${row.allocatedSeatNumber}` : `Pos #${row.queuePosition || '-'}`}
                            </td>
                            <td className="p-2 font-mono text-slate-500">{row.contactMasked}</td>
                          </tr>
                        ))
                      )}
                    </tbody>
                  </table>
                </div>
              </>
            )}
          </div>
        )}
      </div>
    </Modal>
  );
};
