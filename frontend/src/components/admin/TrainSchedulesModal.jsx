import React, { useState, useEffect } from 'react';
import { Modal } from '../common/Modal';
import { Button } from '../common/Button';
import { Badge } from '../common/Badge';
import { adminService } from '../../services/adminService';
import { Calendar, AlertCircle, Sliders, ClipboardCheck } from 'lucide-react';

export const TrainSchedulesModal = ({ isOpen, onClose, train, onSchedulesUpdated }) => {
  const [schedules, setSchedules] = useState([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');
  const [generating, setGenerating] = useState(false);

  const [selectedScheduleId, setSelectedScheduleId] = useState(null);
  const [queueOverview, setQueueOverview] = useState(null);
  const [queueLoading, setQueueLoading] = useState(false);
  const [savingQuotas, setSavingQuotas] = useState(false);
  const [preparingChart, setPreparingChart] = useState(false);
  const [chartResultMsg, setChartResultMsg] = useState('');
  const [quotaEdits, setQuotaEdits] = useState([]);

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

  if (!train) return null;

  return (
    <Modal
      isOpen={isOpen}
      onClose={onClose}
      title={`Manage Schedules — #${train.trainNumber}`}
      subtitle={`${train.trainName} • Runs: ${train.runsOnDays}`}
      maxWidth="max-w-3xl"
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
                      <Badge variant={s.status === 'ACTIVE' ? 'success' : 'danger'} size="sm">
                        {s.status}
                      </Badge>
                    </td>
                    <td className="p-3 text-right space-x-2">
                      <button
                        type="button"
                        onClick={() => handleOpenQuotas(s.id)}
                        className="px-2.5 py-1 rounded-lg font-bold bg-indigo-50 hover:bg-indigo-100 text-indigo-700 transition-colors"
                      >
                        Quotas &amp; Chart
                      </button>
                      <button
                        type="button"
                        onClick={() => handleToggleRunStatus(s)}
                        className={`px-2.5 py-1 rounded-lg font-bold transition-colors ${
                          s.status === 'ACTIVE'
                            ? 'bg-rose-50 hover:bg-rose-100 text-rose-700'
                            : 'bg-emerald-50 hover:bg-emerald-100 text-emerald-700'
                        }`}
                      >
                        {s.status === 'ACTIVE' ? 'Cancel Run' : 'Restore Run'}
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>

        {selectedScheduleId && (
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
      </div>
    </Modal>
  );
};
