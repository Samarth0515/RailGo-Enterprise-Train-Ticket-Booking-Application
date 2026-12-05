import React, { useState, useEffect } from 'react';
import { Modal } from '../common/Modal';
import { Button } from '../common/Button';
import { adminService } from '../../services/adminService';
import { AlertCircle, Plus, Trash2, ArrowUp, ArrowDown, CheckCircle2 } from 'lucide-react';

const DAYS = ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN'];
const TRAIN_TYPES = ['EXPRESS', 'SUPERFAST', 'RAJDHANI', 'VANDE_BHARAT', 'INTERCITY', 'PASSENGER'];
const COACH_TEMPLATES = [
  { coachType: 'FIRST_AC', code: '1A', prefix: 'H', defaultSeats: 24 },
  { coachType: 'TWO_TIER_AC', code: '2A', prefix: 'A', defaultSeats: 48 },
  { coachType: 'THREE_TIER_AC', code: '3A', prefix: 'B', defaultSeats: 64 },
  { coachType: 'SLEEPER', code: 'SL', prefix: 'S', defaultSeats: 72 },
  { coachType: 'CHAIR_CAR', code: 'CC', prefix: 'C', defaultSeats: 75 },
  { coachType: 'SECOND_SEATING', code: '2S', prefix: 'D', defaultSeats: 108 },
];

const createEmptyStop = (stopNumber) => ({
  stationId: '',
  stopNumber,
  arrivalTime: stopNumber === 1 ? '07:00' : '08:00',
  departureTime: stopNumber === 1 ? '07:00' : '08:05',
  distanceFromSourceKm: stopNumber === 1 ? 0 : 50,
  dayNumber: 1,
  haltMinutes: stopNumber === 1 ? 0 : 5,
  platform: '1',
});

export const TrainWizardModal = ({ isOpen, onClose, stations = [], editingTrain = null, onSaved }) => {
  const isEdit = Boolean(editingTrain?.id);
  const hasBookings = Boolean(editingTrain?.hasBookings);

  const [step, setStep] = useState(1);
  const [error, setError] = useState('');
  const [saving, setSaving] = useState(false);

  const [trainNumber, setTrainNumber] = useState('');
  const [trainName, setTrainName] = useState('');
  const [trainType, setTrainType] = useState('EXPRESS');
  const [allDays, setAllDays] = useState(true);
  const [selectedDays, setSelectedDays] = useState(['MON', 'WED', 'FRI']);
  const [scheduleDaysAhead, setScheduleDaysAhead] = useState(14);

  const [stops, setStops] = useState([createEmptyStop(1), createEmptyStop(2)]);
  const [coaches, setCoaches] = useState([
    { coachNumber: 'B1', coachType: 'THREE_TIER_AC', totalSeats: 64 },
    { coachNumber: 'S1', coachType: 'SLEEPER', totalSeats: 72 },
  ]);

  useEffect(() => {
    if (!isOpen) return;
    setStep(1);
    setError('');
    if (editingTrain) {
      setTrainNumber(editingTrain.trainNumber || '');
      setTrainName(editingTrain.trainName || '');
      setTrainType(editingTrain.trainType || 'EXPRESS');
      const isAll = (editingTrain.runsOnDays || 'ALL').toUpperCase() === 'ALL';
      setAllDays(isAll);
      setSelectedDays(
        isAll
          ? ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN']
          : editingTrain.runsOnDays.split(',').map((d) => d.trim().toUpperCase())
      );
      setStops(
        (editingTrain.stops || []).map((s) => ({
          stationId: String(s.stationId),
          stopNumber: s.stopNumber,
          arrivalTime: s.arrivalTime,
          departureTime: s.departureTime,
          distanceFromSourceKm: s.distanceFromSourceKm,
          dayNumber: s.dayNumber,
          haltMinutes: s.haltMinutes ?? 0,
          platform: s.platform || '',
        }))
      );
      setCoaches(
        (editingTrain.coaches || []).map((c) => ({
          coachNumber: c.coachNumber,
          coachType: c.coachType,
          totalSeats: c.totalSeats,
        }))
      );
    } else {
      setTrainNumber('');
      setTrainName('');
      setTrainType('EXPRESS');
      setAllDays(true);
      setSelectedDays(['MON', 'WED', 'FRI']);
      setScheduleDaysAhead(14);
      setStops([createEmptyStop(1), createEmptyStop(2)]);
      setCoaches([
        { coachNumber: 'B1', coachType: 'THREE_TIER_AC', totalSeats: 64 },
        { coachNumber: 'S1', coachType: 'SLEEPER', totalSeats: 72 },
      ]);
    }
  }, [isOpen, editingTrain]);

  const activeStations = stations.filter((s) => s.active !== false);

  const toggleDay = (day) => {
    setSelectedDays((prev) =>
      prev.includes(day) ? prev.filter((d) => d !== day) : [...prev, day]
    );
  };

  const runsOnDaysMask = allDays ? 'ALL' : DAYS.filter((d) => selectedDays.includes(d)).join(',');

  const updateStop = (index, field, value) => {
    setStops((prev) =>
      prev.map((s, idx) => (idx === index ? { ...s, [field]: value } : s))
    );
  };

  const addStop = () => {
    const prev = stops[stops.length - 1];
    setStops([
      ...stops,
      {
        stationId: '',
        stopNumber: stops.length + 1,
        arrivalTime: prev ? prev.departureTime : '10:00',
        departureTime: prev ? prev.departureTime : '10:05',
        distanceFromSourceKm: (Number(prev?.distanceFromSourceKm) || 0) + 50,
        dayNumber: prev?.dayNumber || 1,
        haltMinutes: 5,
        platform: '1',
      },
    ]);
  };

  const removeStop = (index) => {
    if (stops.length <= 2) return;
    setStops(
      stops
        .filter((_, idx) => idx !== index)
        .map((s, idx) => ({ ...s, stopNumber: idx + 1 }))
    );
  };

  const moveStop = (index, dir) => {
    const target = index + dir;
    if (target < 0 || target >= stops.length) return;
    const copy = [...stops];
    const [moved] = copy.splice(index, 1);
    copy.splice(target, 0, moved);
    setStops(copy.map((s, idx) => ({ ...s, stopNumber: idx + 1 })));
  };

  const addCoachFromTemplate = (tpl) => {
    const samePrefix = coaches.filter((c) => c.coachNumber.startsWith(tpl.prefix)).length;
    setCoaches([
      ...coaches,
      {
        coachNumber: `${tpl.prefix}${samePrefix + 1}`,
        coachType: tpl.coachType,
        totalSeats: tpl.defaultSeats,
      },
    ]);
  };

  const updateCoach = (idx, field, value) => {
    setCoaches((prev) =>
      prev.map((c, i) => (i === idx ? { ...c, [field]: value } : c))
    );
  };

  const removeCoach = (idx) => {
    if (coaches.length <= 1) return;
    setCoaches(coaches.filter((_, i) => i !== idx));
  };

  const validateStep = (targetStep) => {
    setError('');
    if (targetStep >= 2) {
      if (!trainNumber.trim() || trainNumber.trim().length < 3) {
        setError('Train number must be 3 to 10 characters.');
        return false;
      }
      if (!trainName.trim()) {
        setError('Train name is required.');
        return false;
      }
      if (!allDays && selectedDays.length === 0) {
        setError('Select at least one operating day or enable Daily (ALL).');
        return false;
      }
    }
    if (targetStep >= 3) {
      if (stops.length < 2) {
        setError('A route must include at least 2 stops.');
        return false;
      }
      const seenStations = new Set();
      for (let i = 0; i < stops.length; i += 1) {
        const s = stops[i];
        if (!s.stationId) {
          setError(`Select a station for stop #${i + 1}.`);
          return false;
        }
        if (seenStations.has(String(s.stationId))) {
          setError('Repeated stations on the same route are not allowed.');
          return false;
        }
        seenStations.add(String(s.stationId));
        if (i === 0 && Number(s.distanceFromSourceKm) !== 0) {
          setError('Origin stop #1 distance must be 0 km.');
          return false;
        }
        if (i > 0 && Number(s.distanceFromSourceKm) <= Number(stops[i - 1].distanceFromSourceKm)) {
          setError(`Stop #${i + 1} distance must be greater than stop #${i}.`);
          return false;
        }
      }
    }
    if (targetStep >= 4) {
      if (coaches.length === 0) {
        setError('Configure at least one coach.');
        return false;
      }
      const seenNumbers = new Set();
      for (const c of coaches) {
        const num = (c.coachNumber || '').trim().toUpperCase();
        if (!num) {
          setError('Every coach must have a coach number (e.g. B1).');
          return false;
        }
        if (seenNumbers.has(num)) {
          setError(`Duplicate coach number: ${num}`);
          return false;
        }
        seenNumbers.add(num);
        if (!c.totalSeats || Number(c.totalSeats) < 1 || Number(c.totalSeats) > 120) {
          setError(`Coach ${num} seats must be between 1 and 120.`);
          return false;
        }
      }
    }
    return true;
  };

  const handleNext = () => {
    const next = step + 1;
    if (validateStep(next)) {
      setStep(next);
    }
  };

  const buildStopPayload = () =>
    stops.map((s, idx) => ({
      stationId: Number(s.stationId),
      stopNumber: idx + 1,
      arrivalTime: s.arrivalTime,
      departureTime: s.departureTime,
      distanceFromSourceKm: Number(s.distanceFromSourceKm),
      dayNumber: Number(s.dayNumber),
      haltMinutes: s.haltMinutes !== '' && s.haltMinutes !== null ? Number(s.haltMinutes) : null,
      platform: s.platform || null,
    }));

  const buildCoachPayload = () =>
    coaches.map((c) => ({
      coachNumber: c.coachNumber.trim().toUpperCase(),
      coachType: c.coachType,
      totalSeats: Number(c.totalSeats),
    }));

  const handleSubmit = async (publishNow) => {
    if (!validateStep(4)) return;
    setSaving(true);
    setError('');
    try {
      if (isEdit) {
        await adminService.updateTrainMetadata(editingTrain.id, {
          trainNumber: trainNumber.trim().toUpperCase(),
          trainName: trainName.trim(),
          trainType,
          runsOnDays: runsOnDaysMask,
        });
        if (!hasBookings) {
          await adminService.updateTrainRoute(editingTrain.id, buildStopPayload());
          await adminService.updateTrainCoaches(editingTrain.id, buildCoachPayload());
        }
        if (publishNow && editingTrain.status !== 'ACTIVE') {
          await adminService.publishTrain(editingTrain.id, { daysAhead: Number(scheduleDaysAhead) || 14 });
        }
      } else {
        await adminService.createTrain({
          trainNumber: trainNumber.trim().toUpperCase(),
          trainName: trainName.trim(),
          trainType,
          runsOnDays: runsOnDaysMask,
          stops: buildStopPayload(),
          coaches: buildCoachPayload(),
          publishNow,
          scheduleDaysAhead: Number(scheduleDaysAhead) || 14,
        });
      }
      if (onSaved) onSaved();
      onClose();
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to save train configuration.');
    } finally {
      setSaving(false);
    }
  };

  const getStationLabel = (id) => {
    const found = stations.find((s) => String(s.id) === String(id));
    return found ? `${found.name} (${found.code})` : 'Select station';
  };

  const totalSeatsPreview = coaches.reduce((sum, c) => sum + (Number(c.totalSeats) || 0), 0);

  return (
    <Modal
      isOpen={isOpen}
      onClose={() => !saving && onClose()}
      title={isEdit ? `Edit Train #${editingTrain.trainNumber}` : 'Create New Train Service'}
      subtitle={`Step ${step} of 4 — ${
        step === 1 ? 'Basic Info & Running Days' : step === 2 ? 'Ordered Route & Timetable' : step === 3 ? 'Coach & Seat Templates' : 'Review & Publish'
      }`}
      maxWidth="max-w-4xl"
    >
      <div className="space-y-5 text-xs">
        {/* Stepper Bar */}
        <div className="grid grid-cols-4 gap-2">
          {[
            { num: 1, label: '1. Identity' },
            { num: 2, label: '2. Route' },
            { num: 3, label: '3. Coaches' },
            { num: 4, label: '4. Preview' },
          ].map((s) => (
            <button
              key={s.num}
              type="button"
              onClick={() => {
                if (s.num < step || validateStep(s.num)) setStep(s.num);
              }}
              className={`py-2 px-3 rounded-xl font-bold text-center transition-colors ${
                step === s.num
                  ? 'bg-purple-600 text-white'
                  : step > s.num
                  ? 'bg-purple-50 text-purple-700'
                  : 'bg-slate-100 text-slate-500'
              }`}
            >
              {s.label}
            </button>
          ))}
        </div>

        {hasBookings && (
          <div className="p-3 bg-amber-50 border border-amber-200 text-amber-800 rounded-xl font-semibold">
            This train already has bookings. Historical ticket snapshots are preserved, and destructive route/coach replacement is locked.
          </div>
        )}

        {error && (
          <div className="p-3 bg-rose-50 border border-rose-200 text-rose-800 rounded-xl font-semibold flex items-center gap-2">
            <AlertCircle className="w-4 h-4 text-rose-600 shrink-0" />
            <span>{error}</span>
          </div>
        )}

        {/* Step 1: Basic Info */}
        {step === 1 && (
          <div className="space-y-4">
            <div className="grid grid-cols-1 sm:grid-cols-3 gap-4">
              <div>
                <label className="block font-bold text-slate-700 mb-1">Train Number</label>
                <input
                  type="text"
                  required
                  disabled={hasBookings}
                  value={trainNumber}
                  onChange={(e) => setTrainNumber(e.target.value.toUpperCase())}
                  placeholder="e.g. 22105"
                  className="w-full px-3 py-2 rounded-xl border border-slate-200 font-mono font-bold uppercase disabled:bg-slate-100"
                />
              </div>
              <div className="sm:col-span-2">
                <label className="block font-bold text-slate-700 mb-1">Train Name</label>
                <input
                  type="text"
                  required
                  value={trainName}
                  onChange={(e) => setTrainName(e.target.value)}
                  placeholder="e.g. Indrayani Superfast Express"
                  className="w-full px-3 py-2 rounded-xl border border-slate-200 font-semibold"
                />
              </div>
            </div>

            <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
              <div>
                <label className="block font-bold text-slate-700 mb-1">Train Type</label>
                <select
                  value={trainType}
                  onChange={(e) => setTrainType(e.target.value)}
                  className="w-full px-3 py-2 rounded-xl border border-slate-200 font-semibold bg-white"
                >
                  {TRAIN_TYPES.map((t) => (
                    <option key={t} value={t}>
                      {t}
                    </option>
                  ))}
                </select>
              </div>
              <div>
                <label className="block font-bold text-slate-700 mb-1">Initial Schedule Window (days)</label>
                <input
                  type="number"
                  min={1}
                  max={60}
                  value={scheduleDaysAhead}
                  onChange={(e) => setScheduleDaysAhead(e.target.value)}
                  className="w-full px-3 py-2 rounded-xl border border-slate-200 font-semibold"
                />
              </div>
            </div>

            <div>
              <div className="flex items-center justify-between mb-2">
                <label className="font-bold text-slate-700">Operating Days</label>
                <label className="inline-flex items-center gap-2 font-semibold text-purple-700 cursor-pointer">
                  <input
                    type="checkbox"
                    checked={allDays}
                    onChange={(e) => setAllDays(e.target.checked)}
                    className="rounded text-purple-600"
                  />
                  <span>Runs Daily (ALL)</span>
                </label>
              </div>
              {!allDays && (
                <div className="flex flex-wrap gap-2">
                  {DAYS.map((d) => {
                    const active = selectedDays.includes(d);
                    return (
                      <button
                        key={d}
                        type="button"
                        onClick={() => toggleDay(d)}
                        className={`px-3 py-1.5 rounded-xl font-bold border transition-colors ${
                          active
                            ? 'bg-purple-600 text-white border-purple-600'
                            : 'bg-white text-slate-600 border-slate-200 hover:bg-slate-50'
                        }`}
                      >
                        {d}
                      </button>
                    );
                  })}
                </div>
              )}
            </div>
          </div>
        )}

        {/* Step 2: Route Stops */}
        {step === 2 && (
          <div className="space-y-3">
            <div className="flex items-center justify-between">
              <p className="text-slate-500">
                Add at least 2 unique stations in sequence. Distances and times must strictly progress.
              </p>
              {!hasBookings && (
                <Button type="button" onClick={addStop} variant="outline" size="sm" icon={Plus} className="rounded-xl">
                  Add Stop
                </Button>
              )}
            </div>

            <div className="space-y-2.5 max-h-80 overflow-y-auto pr-1">
              {stops.map((s, idx) => (
                <div key={idx} className="p-3 rounded-2xl bg-slate-50 border border-slate-200/80 grid grid-cols-1 sm:grid-cols-12 gap-2 items-end">
                  <div className="sm:col-span-4">
                    <label className="block text-[10px] font-bold uppercase text-slate-400 mb-1">
                      Stop #{idx + 1} Station
                    </label>
                    <select
                      disabled={hasBookings}
                      value={s.stationId}
                      onChange={(e) => updateStop(idx, 'stationId', e.target.value)}
                      className="w-full px-2.5 py-2 rounded-xl border border-slate-200 bg-white font-semibold disabled:bg-slate-100"
                    >
                      <option value="">Select station...</option>
                      {activeStations.map((st) => (
                        <option key={st.id} value={st.id}>
                          {st.code} — {st.name}
                        </option>
                      ))}
                    </select>
                  </div>
                  <div className="sm:col-span-2">
                    <label className="block text-[10px] font-bold uppercase text-slate-400 mb-1">Arr (HH:mm)</label>
                    <input
                      type="time"
                      disabled={hasBookings}
                      value={s.arrivalTime}
                      onChange={(e) => updateStop(idx, 'arrivalTime', e.target.value)}
                      className="w-full px-2 py-2 rounded-xl border border-slate-200 bg-white font-mono"
                    />
                  </div>
                  <div className="sm:col-span-2">
                    <label className="block text-[10px] font-bold uppercase text-slate-400 mb-1">Dep (HH:mm)</label>
                    <input
                      type="time"
                      disabled={hasBookings}
                      value={s.departureTime}
                      onChange={(e) => updateStop(idx, 'departureTime', e.target.value)}
                      className="w-full px-2 py-2 rounded-xl border border-slate-200 bg-white font-mono"
                    />
                  </div>
                  <div className="sm:col-span-1">
                    <label className="block text-[10px] font-bold uppercase text-slate-400 mb-1">Day</label>
                    <input
                      type="number"
                      min={1}
                      max={7}
                      disabled={hasBookings}
                      value={s.dayNumber}
                      onChange={(e) => updateStop(idx, 'dayNumber', e.target.value)}
                      className="w-full px-2 py-2 rounded-xl border border-slate-200 bg-white text-center"
                    />
                  </div>
                  <div className="sm:col-span-1">
                    <label className="block text-[10px] font-bold uppercase text-slate-400 mb-1">Km</label>
                    <input
                      type="number"
                      min={0}
                      step="0.1"
                      disabled={hasBookings}
                      value={s.distanceFromSourceKm}
                      onChange={(e) => updateStop(idx, 'distanceFromSourceKm', e.target.value)}
                      className="w-full px-2 py-2 rounded-xl border border-slate-200 bg-white text-center"
                    />
                  </div>
                  <div className="sm:col-span-2 flex items-center justify-end gap-1">
                    <input
                      type="text"
                      disabled={hasBookings}
                      value={s.platform || ''}
                      onChange={(e) => updateStop(idx, 'platform', e.target.value)}
                      placeholder="PF"
                      className="w-12 px-2 py-2 rounded-xl border border-slate-200 bg-white text-center"
                      title="Platform"
                    />
                    {!hasBookings && (
                      <>
                        <button
                          type="button"
                          onClick={() => moveStop(idx, -1)}
                          disabled={idx === 0}
                          className="p-1.5 rounded-lg bg-white border border-slate-200 text-slate-600 disabled:opacity-30"
                          aria-label="Move stop up"
                        >
                          <ArrowUp className="w-3.5 h-3.5" />
                        </button>
                        <button
                          type="button"
                          onClick={() => moveStop(idx, 1)}
                          disabled={idx === stops.length - 1}
                          className="p-1.5 rounded-lg bg-white border border-slate-200 text-slate-600 disabled:opacity-30"
                          aria-label="Move stop down"
                        >
                          <ArrowDown className="w-3.5 h-3.5" />
                        </button>
                        <button
                          type="button"
                          onClick={() => removeStop(idx)}
                          disabled={stops.length <= 2}
                          className="p-1.5 rounded-lg bg-white border border-slate-200 text-rose-600 disabled:opacity-30"
                          aria-label="Remove stop"
                        >
                          <Trash2 className="w-3.5 h-3.5" />
                        </button>
                      </>
                    )}
                  </div>
                </div>
              ))}
            </div>
          </div>
        )}

        {/* Step 3: Coaches */}
        {step === 3 && (
          <div className="space-y-4">
            {!hasBookings && (
              <div>
                <p className="font-bold text-slate-700 mb-2">Quick Class Templates</p>
                <div className="flex flex-wrap gap-2">
                  {COACH_TEMPLATES.map((tpl) => (
                    <button
                      key={tpl.coachType}
                      type="button"
                      onClick={() => addCoachFromTemplate(tpl)}
                      className="px-3 py-1.5 rounded-xl bg-purple-50 hover:bg-purple-100 text-purple-700 font-bold border border-purple-200 transition-colors"
                    >
                      + {tpl.code} ({tpl.defaultSeats} seats)
                    </button>
                  ))}
                </div>
              </div>
            )}

            <div className="space-y-2 max-h-64 overflow-y-auto pr-1">
              {coaches.map((c, idx) => (
                <div key={idx} className="p-3 rounded-2xl bg-slate-50 border border-slate-200/80 grid grid-cols-12 gap-3 items-center">
                  <div className="col-span-3">
                    <label className="block text-[10px] font-bold uppercase text-slate-400 mb-1">Coach #</label>
                    <input
                      type="text"
                      disabled={hasBookings}
                      maxLength={10}
                      value={c.coachNumber}
                      onChange={(e) => updateCoach(idx, 'coachNumber', e.target.value.toUpperCase())}
                      className="w-full px-2.5 py-2 rounded-xl border border-slate-200 bg-white font-mono font-bold uppercase"
                    />
                  </div>
                  <div className="col-span-5">
                    <label className="block text-[10px] font-bold uppercase text-slate-400 mb-1">Class</label>
                    <select
                      disabled={hasBookings}
                      value={c.coachType}
                      onChange={(e) => {
                        const tpl = COACH_TEMPLATES.find((t) => t.coachType === e.target.value);
                        updateCoach(idx, 'coachType', e.target.value);
                        if (tpl) updateCoach(idx, 'totalSeats', tpl.defaultSeats);
                      }}
                      className="w-full px-2.5 py-2 rounded-xl border border-slate-200 bg-white font-semibold"
                    >
                      {COACH_TEMPLATES.map((t) => (
                        <option key={t.coachType} value={t.coachType}>
                          {t.code} — {t.coachType}
                        </option>
                      ))}
                    </select>
                  </div>
                  <div className="col-span-3">
                    <label className="block text-[10px] font-bold uppercase text-slate-400 mb-1">Seats</label>
                    <input
                      type="number"
                      min={1}
                      max={120}
                      disabled={hasBookings}
                      value={c.totalSeats}
                      onChange={(e) => updateCoach(idx, 'totalSeats', e.target.value)}
                      className="w-full px-2.5 py-2 rounded-xl border border-slate-200 bg-white text-center font-bold"
                    />
                  </div>
                  <div className="col-span-1 text-right">
                    {!hasBookings && (
                      <button
                        type="button"
                        onClick={() => removeCoach(idx)}
                        disabled={coaches.length <= 1}
                        className="p-2 rounded-lg text-rose-600 hover:bg-rose-50 disabled:opacity-30 mt-4"
                        aria-label="Remove coach"
                      >
                        <Trash2 className="w-4 h-4" />
                      </button>
                    )}
                  </div>
                </div>
              ))}
            </div>

            <div className="text-right font-bold text-slate-700">
              Total Fleet Capacity: <span className="text-purple-700">{coaches.length} coach(es) • {totalSeatsPreview} seats</span>
            </div>
          </div>
        )}

        {/* Step 4: Preview & Submit */}
        {step === 4 && (
          <div className="space-y-4">
            <div className="p-4 rounded-2xl bg-slate-50 border border-slate-200 space-y-2">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <span className="text-sm font-black text-slate-900">
                  #{trainNumber} — {trainName}
                </span>
                <span className="bg-purple-100 text-purple-800 font-bold px-2.5 py-1 rounded-lg">
                  {trainType} • {runsOnDaysMask}
                </span>
              </div>
              <p className="text-slate-600">
                Route: <strong>{getStationLabel(stops[0]?.stationId)}</strong> →{' '}
                <strong>{getStationLabel(stops[stops.length - 1]?.stationId)}</strong> ({stops.length} stops,{' '}
                {stops[stops.length - 1]?.distanceFromSourceKm} km)
              </p>
              <p className="text-slate-600">
                Coaches: <strong>{coaches.map((c) => `${c.coachNumber} (${c.totalSeats})`).join(', ')}</strong> — Total {totalSeatsPreview} seats
              </p>
            </div>
          </div>
        )}

        {/* Footer Actions */}
        <div className="pt-4 border-t border-slate-100 flex items-center justify-between gap-3">
          <div>
            {step > 1 && (
              <Button type="button" variant="outline" size="md" onClick={() => setStep(step - 1)} disabled={saving}>
                Previous
              </Button>
            )}
          </div>

          <div className="flex items-center gap-2">
            {step < 4 ? (
              <Button type="button" variant="primary" size="md" onClick={handleNext}>
                Next Step
              </Button>
            ) : (
              <>
                <Button
                  type="button"
                  variant="outline"
                  size="md"
                  loading={saving}
                  onClick={() => handleSubmit(false)}
                >
                  {isEdit ? 'Save Changes' : 'Save as Draft'}
                </Button>
                {(!isEdit || editingTrain.status !== 'ACTIVE') && editingTrain?.status !== 'RETIRED' && (
                  <Button
                    type="button"
                    variant="primary"
                    size="md"
                    icon={CheckCircle2}
                    loading={saving}
                    onClick={() => handleSubmit(true)}
                  >
                    {isEdit ? 'Save & Publish Live' : 'Create & Publish Live'}
                  </Button>
                )}
              </>
            )}
          </div>
        </div>
      </div>
    </Modal>
  );
};
