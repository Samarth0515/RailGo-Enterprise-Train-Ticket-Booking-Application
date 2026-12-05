import React from 'react';
import { Modal } from '../common/Modal';
import { Badge } from '../common/Badge';
import { Train, MapPin, Armchair } from 'lucide-react';

export const TrainRouteModal = ({ isOpen, onClose, train }) => {
  if (!train) return null;

  return (
    <Modal
      isOpen={isOpen}
      onClose={onClose}
      title={`${train.trainName} (#${train.trainNumber})`}
      subtitle={`Route v${train.routeVersion || 1} • Coach Config v${train.coachVersion || 1} • Runs: ${train.runsOnDays}`}
      maxWidth="max-w-3xl"
    >
      <div className="space-y-6 text-xs">
        <div className="flex flex-wrap items-center gap-3 p-3.5 bg-slate-50 rounded-2xl border border-slate-200/80">
          <Badge variant={train.status === 'ACTIVE' ? 'success' : train.status === 'DRAFT' ? 'warning' : 'danger'}>
            {train.status}
          </Badge>
          <span className="font-semibold text-slate-700">
            {train.sourceStation?.name} ({train.sourceStation?.code}) → {train.destinationStation?.name} ({train.destinationStation?.code})
          </span>
          <span className="text-slate-500">• {train.totalDistanceKm} km</span>
          <span className="text-slate-500">• {train.departureTime} → {train.arrivalTime}</span>
        </div>

        <div>
          <h4 className="font-bold uppercase tracking-wider text-slate-400 mb-2 flex items-center gap-1.5">
            <MapPin className="w-3.5 h-3.5 text-purple-600" />
            Ordered Route Timetable ({train.stops?.length || 0} stops)
          </h4>
          <div className="border border-slate-200 rounded-2xl overflow-hidden">
            <table className="w-full text-left">
              <thead className="bg-slate-50 text-slate-500 font-bold border-b border-slate-200">
                <tr>
                  <th className="p-2.5">#</th>
                  <th className="p-2.5">Station</th>
                  <th className="p-2.5">Day</th>
                  <th className="p-2.5">Arrival</th>
                  <th className="p-2.5">Departure</th>
                  <th className="p-2.5">Halt</th>
                  <th className="p-2.5">Km</th>
                  <th className="p-2.5">PF</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {train.stops?.map((s) => (
                  <tr key={s.stopNumber}>
                    <td className="p-2.5 font-mono font-bold text-slate-500">{s.stopNumber}</td>
                    <td className="p-2.5 font-bold text-slate-900">
                      {s.stationName} <span className="font-mono text-purple-700">({s.stationCode})</span>
                    </td>
                    <td className="p-2.5">Day {s.dayNumber}</td>
                    <td className="p-2.5 font-mono">{s.arrivalTime}</td>
                    <td className="p-2.5 font-mono">{s.departureTime}</td>
                    <td className="p-2.5 text-slate-500">{s.haltMinutes ?? 0}m</td>
                    <td className="p-2.5">{s.distanceFromSourceKm}</td>
                    <td className="p-2.5 text-slate-500">{s.platform || '—'}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>

        <div>
          <h4 className="font-bold uppercase tracking-wider text-slate-400 mb-2 flex items-center gap-1.5">
            <Armchair className="w-3.5 h-3.5 text-purple-600" />
            Coach Composition ({train.coaches?.length || 0} coaches)
          </h4>
          <div className="grid grid-cols-2 sm:grid-cols-3 gap-2">
            {train.coaches?.map((c) => (
              <div
                key={c.coachNumber}
                className="p-3 rounded-xl border border-slate-200 bg-slate-50 flex items-center justify-between"
              >
                <div>
                  <span className="font-mono font-bold text-slate-900 block">{c.coachNumber}</span>
                  <span className="text-[11px] text-slate-500">{c.coachType}</span>
                </div>
                <span className="font-bold text-purple-700 bg-purple-50 px-2 py-0.5 rounded-lg">
                  {c.totalSeats} seats
                </span>
              </div>
            ))}
          </div>
        </div>
      </div>
    </Modal>
  );
};
