import React, { useState, useEffect } from 'react';
import { adminService } from '../../services/adminService';
import { AdminLayout } from '../../components/layout/AdminLayout';
import { Badge } from '../../components/common/Badge';
import { Button } from '../../components/common/Button';
import { TrainWizardModal } from '../../components/admin/TrainWizardModal';
import { TrainRouteModal } from '../../components/admin/TrainRouteModal';
import { TrainSchedulesModal } from '../../components/admin/TrainSchedulesModal';
import {
  Search,
  Plus,
  Eye,
  Pencil,
  Calendar,
  Rocket,
  Power,
  Archive,
  AlertCircle,
  ChevronLeft,
  ChevronRight,
} from 'lucide-react';

export const AdminTrainsPage = () => {
  const [trains, setTrains] = useState([]);
  const [counts, setCounts] = useState({ total: 0, active: 0, draft: 0, inactive: 0, retired: 0 });
  const [stations, setStations] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  const [search, setSearch] = useState('');
  const [statusFilter, setStatusFilter] = useState('');
  const [page, setPage] = useState(0);
  const [totalPages, setTotalPages] = useState(1);

  const [wizardOpen, setWizardOpen] = useState(false);
  const [editingTrain, setEditingTrain] = useState(null);
  const [routeTrain, setRouteTrain] = useState(null);
  const [scheduleTrain, setScheduleTrain] = useState(null);

  useEffect(() => {
    adminService.getAdminStations()
      .then((data) => setStations(data || []))
      .catch(() => {});
  }, []);

  useEffect(() => {
    fetchTrains();
  }, [statusFilter, page]);

  const fetchTrains = async (overrideSearch = search, overridePage = page) => {
    setLoading(true);
    setError('');
    try {
      const data = await adminService.getTrainsPage({
        q: overrideSearch,
        status: statusFilter,
        page: overridePage,
        size: 10,
      });
      setTrains(data.trains || []);
      setTotalPages(data.totalPages || 1);
      if (data.counts) setCounts(data.counts);
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to load fleet list.');
    } finally {
      setLoading(false);
    }
  };

  const handleSearchSubmit = (e) => {
    e.preventDefault();
    setPage(0);
    fetchTrains(search, 0);
  };

  const openCreateWizard = () => {
    setEditingTrain(null);
    setWizardOpen(true);
  };

  const openEditWizard = async (trainId) => {
    setError('');
    try {
      const detail = await adminService.getTrainDetail(trainId);
      setEditingTrain(detail);
      setWizardOpen(true);
    } catch (err) {
      setError(err.response?.data?.message || 'Could not load train details.');
    }
  };

  const openRouteViewer = async (trainId) => {
    setError('');
    try {
      const detail = await adminService.getTrainDetail(trainId);
      setRouteTrain(detail);
    } catch (err) {
      setError(err.response?.data?.message || 'Could not load train route.');
    }
  };

  const handlePublish = async (train) => {
    setError('');
    try {
      await adminService.publishTrain(train.id, { daysAhead: 14 });
      fetchTrains();
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to publish train.');
    }
  };

  const handleStatusChange = async (train, newStatus) => {
    setError('');
    try {
      await adminService.updateTrainStatus(train.id, newStatus);
      fetchTrains();
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to update train status.');
    }
  };

  const statusBadgeVariant = (status) => {
    switch (status) {
      case 'ACTIVE': return 'success';
      case 'DRAFT': return 'warning';
      case 'INACTIVE': return 'neutral';
      default: return 'danger';
    }
  };

  return (
    <AdminLayout title="Train Fleet & Route Management">
      <div className="space-y-6">
        {/* Status Counts Strip */}
        <div className="grid grid-cols-2 sm:grid-cols-5 gap-3">
          {[
            { label: 'All Trains', key: '', count: counts.total, color: 'text-slate-900 bg-white' },
            { label: 'Active', key: 'ACTIVE', count: counts.active, color: 'text-emerald-700 bg-emerald-50/80' },
            { label: 'Drafts', key: 'DRAFT', count: counts.draft, color: 'text-amber-700 bg-amber-50/80' },
            { label: 'Inactive', key: 'INACTIVE', count: counts.inactive, color: 'text-slate-700 bg-slate-100' },
            { label: 'Retired', key: 'RETIRED', count: counts.retired, color: 'text-rose-700 bg-rose-50/80' },
          ].map((pill) => (
            <button
              key={pill.label}
              type="button"
              onClick={() => {
                setStatusFilter(pill.key);
                setPage(0);
              }}
              className={`p-4 rounded-2xl border text-left transition-all ${pill.color} ${
                statusFilter === pill.key ? 'border-purple-600 ring-2 ring-purple-200' : 'border-slate-200/90'
              }`}
            >
              <span className="text-[11px] font-bold uppercase tracking-wider opacity-75 block">{pill.label}</span>
              <span className="text-2xl font-black mt-0.5 block">{pill.count}</span>
            </button>
          ))}
        </div>

        {/* Search & Add CTA */}
        <div className="bg-white rounded-3xl border border-slate-200/90 p-6 shadow-subtle flex flex-col sm:flex-row items-center justify-between gap-4">
          <form onSubmit={handleSearchSubmit} className="flex items-center gap-2 w-full sm:w-auto">
            <div className="relative w-full sm:w-80">
              <Search className="w-4 h-4 text-slate-400 absolute left-3.5 top-1/2 -translate-y-1/2" />
              <input
                type="text"
                placeholder="Search train #, name, or station..."
                value={search}
                onChange={(e) => setSearch(e.target.value)}
                className="w-full pl-10 pr-4 py-2.5 bg-slate-50 border border-slate-200 rounded-xl text-xs font-semibold text-slate-900 focus:outline-none focus:ring-2 focus:ring-purple-500"
              />
            </div>
            <Button type="submit" variant="outline" size="md" className="rounded-xl">
              Search
            </Button>
          </form>

          <Button
            type="button"
            onClick={openCreateWizard}
            variant="primary"
            size="md"
            icon={Plus}
            className="rounded-xl shrink-0"
          >
            Add Train
          </Button>
        </div>

        {error && (
          <div className="p-3.5 bg-rose-50 border border-rose-200 text-rose-800 rounded-2xl text-xs font-semibold flex items-center gap-2">
            <AlertCircle className="w-4 h-4 text-rose-600 shrink-0" />
            <span>{error}</span>
          </div>
        )}

        {/* Fleet Table */}
        <div className="bg-white rounded-3xl border border-slate-200/90 shadow-subtle overflow-hidden">
          {loading ? (
            <div className="p-12 text-center text-xs text-slate-400 font-semibold animate-pulse">
              Loading train schedules & routes...
            </div>
          ) : trains.length === 0 ? (
            <div className="p-12 text-center text-xs text-slate-400">
              No trains match the selected filter.
            </div>
          ) : (
            <div className="overflow-x-auto">
              <table className="w-full text-left text-xs">
                <thead className="bg-slate-50/80 text-slate-500 uppercase font-bold border-b border-slate-100">
                  <tr>
                    <th className="p-4">Train</th>
                    <th className="p-4">Corridor</th>
                    <th className="p-4">Timings & Days</th>
                    <th className="p-4">Capacity</th>
                    <th className="p-4">Status</th>
                    <th className="p-4 text-right">Actions</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100 font-medium">
                  {trains.map((train) => (
                    <tr key={train.id} className="hover:bg-slate-50/60 transition-colors">
                      <td className="p-4">
                        <span className="font-mono font-bold text-slate-900 block">#{train.trainNumber}</span>
                        <span className="font-bold text-slate-800 block">{train.trainName}</span>
                        <span className="text-[11px] text-blue-700 font-bold">{train.trainType}</span>
                      </td>
                      <td className="p-4 text-slate-600">
                        <div>
                          <span className="font-bold text-slate-900">{train.sourceStation?.code}</span>
                          <span className="mx-1 text-slate-400">→</span>
                          <span className="font-bold text-slate-900">{train.destinationStation?.code}</span>
                        </div>
                        <span className="text-[11px] text-slate-400">
                          {train.stopCount} stops • {train.totalDistanceKm} km
                        </span>
                      </td>
                      <td className="p-4 text-slate-700">
                        <span className="font-mono block">{train.departureTime} → {train.arrivalTime}</span>
                        <span className="text-[11px] text-slate-400">Runs: {train.runsOnDays}</span>
                      </td>
                      <td className="p-4 text-slate-700">
                        <span className="block">{train.coachCount} coaches ({train.totalSeats} seats)</span>
                        <span className="text-[11px] text-slate-400">{train.activeScheduleCount} active run(s)</span>
                      </td>
                      <td className="p-4">
                        <Badge variant={statusBadgeVariant(train.status)} size="sm">
                          {train.status}
                        </Badge>
                      </td>
                      <td className="p-4 text-right">
                        <div className="inline-flex flex-wrap justify-end gap-1.5">
                          <button
                            type="button"
                            onClick={() => openRouteViewer(train.id)}
                            className="inline-flex items-center gap-1 px-2.5 py-1 rounded-xl bg-slate-100 hover:bg-slate-200 text-slate-700 font-bold"
                            title="View Route & Coaches"
                          >
                            <Eye className="w-3.5 h-3.5" />
                            <span>Route</span>
                          </button>

                          {train.status !== 'RETIRED' && (
                            <button
                              type="button"
                              onClick={() => openEditWizard(train.id)}
                              className="inline-flex items-center gap-1 px-2.5 py-1 rounded-xl bg-slate-100 hover:bg-slate-200 text-slate-700 font-bold"
                            >
                              <Pencil className="w-3.5 h-3.5" />
                              <span>Edit</span>
                            </button>
                          )}

                          <button
                            type="button"
                            onClick={() => setScheduleTrain(train)}
                            className="inline-flex items-center gap-1 px-2.5 py-1 rounded-xl bg-blue-50 hover:bg-blue-100 text-blue-700 font-bold"
                          >
                            <Calendar className="w-3.5 h-3.5" />
                            <span>Schedules</span>
                          </button>

                          {(train.status === 'DRAFT' || train.status === 'INACTIVE') && (
                            <button
                              type="button"
                              onClick={() => handlePublish(train)}
                              className="inline-flex items-center gap-1 px-2.5 py-1 rounded-xl bg-emerald-50 hover:bg-emerald-100 text-emerald-700 font-bold"
                            >
                              <Rocket className="w-3.5 h-3.5" />
                              <span>Publish</span>
                            </button>
                          )}

                          {train.status === 'ACTIVE' && (
                            <button
                              type="button"
                              onClick={() => handleStatusChange(train, 'INACTIVE')}
                              className="inline-flex items-center gap-1 px-2.5 py-1 rounded-xl bg-amber-50 hover:bg-amber-100 text-amber-800 font-bold"
                            >
                              <Power className="w-3.5 h-3.5" />
                              <span>Deactivate</span>
                            </button>
                          )}

                          {train.status !== 'RETIRED' && (
                            <button
                              type="button"
                              onClick={() => handleStatusChange(train, 'RETIRED')}
                              className="inline-flex items-center gap-1 px-2.5 py-1 rounded-xl bg-rose-50 hover:bg-rose-100 text-rose-700 font-bold"
                            >
                              <Archive className="w-3.5 h-3.5" />
                              <span>Retire</span>
                            </button>
                          )}
                        </div>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}

          {/* Pagination */}
          {totalPages > 1 && (
            <div className="p-4 border-t border-slate-100 flex items-center justify-between text-xs text-slate-600">
              <span>Page {page + 1} of {totalPages}</span>
              <div className="flex gap-2">
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  icon={ChevronLeft}
                  disabled={page === 0}
                  onClick={() => setPage((p) => Math.max(0, p - 1))}
                >
                  Prev
                </Button>
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  icon={ChevronRight}
                  disabled={page + 1 >= totalPages}
                  onClick={() => setPage((p) => p + 1)}
                >
                  Next
                </Button>
              </div>
            </div>
          )}
        </div>
      </div>

      <TrainWizardModal
        isOpen={wizardOpen}
        onClose={() => setWizardOpen(false)}
        stations={stations}
        editingTrain={editingTrain}
        onSaved={() => fetchTrains()}
      />

      <TrainRouteModal
        isOpen={Boolean(routeTrain)}
        onClose={() => setRouteTrain(null)}
        train={routeTrain}
      />

      <TrainSchedulesModal
        isOpen={Boolean(scheduleTrain)}
        onClose={() => setScheduleTrain(null)}
        train={scheduleTrain}
        onSchedulesUpdated={() => fetchTrains()}
      />
    </AdminLayout>
  );
};
