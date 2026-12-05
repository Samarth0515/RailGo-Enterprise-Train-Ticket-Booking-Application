import React, { useState, useEffect } from 'react';
import { Modal } from '../common/Modal';
import { Button } from '../common/Button';
import { Badge } from '../common/Badge';
import { adminService } from '../../services/adminService';
import { Calendar, AlertCircle } from 'lucide-react';

export const TrainSchedulesModal = ({ isOpen, onClose, train, onSchedulesUpdated }) => {
  const [schedules, setSchedules] = useState([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');
  const [generating, setGenerating] = useState(false);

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
                    <td className="p-3 text-right">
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
      </div>
    </Modal>
  );
};
