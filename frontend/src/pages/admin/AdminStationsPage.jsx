import React, { useState, useEffect } from 'react';
import { adminService } from '../../services/adminService';
import { AdminLayout } from '../../components/layout/AdminLayout';
import { Button } from '../../components/common/Button';
import { Badge } from '../../components/common/Badge';
import { Modal } from '../../components/common/Modal';
import { Plus, Search, Pencil, AlertCircle, Power } from 'lucide-react';

export const AdminStationsPage = () => {
  const [stations, setStations] = useState([]);
  const [loading, setLoading] = useState(true);
  const [search, setSearch] = useState('');
  const [pageError, setPageError] = useState('');

  const [modalOpen, setModalOpen] = useState(false);
  const [editingStation, setEditingStation] = useState(null);
  const [formData, setFormData] = useState({ code: '', name: '', city: '', state: '' });
  const [formError, setFormError] = useState('');
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    fetchStations();
  }, []);

  const fetchStations = async () => {
    setLoading(true);
    setPageError('');
    try {
      const data = await adminService.getAdminStations();
      setStations(data || []);
    } catch {
      setPageError('Failed to load stations directory.');
    } finally {
      setLoading(false);
    }
  };

  const openCreateModal = () => {
    setEditingStation(null);
    setFormData({ code: '', name: '', city: '', state: '' });
    setFormError('');
    setModalOpen(true);
  };

  const openEditModal = (station) => {
    setEditingStation(station);
    setFormData({
      code: station.code || '',
      name: station.name || '',
      city: station.city || '',
      state: station.state || '',
    });
    setFormError('');
    setModalOpen(true);
  };

  const handleSaveStation = async (e) => {
    e.preventDefault();
    setSaving(true);
    setFormError('');
    try {
      if (editingStation) {
        const updated = await adminService.patchStation(editingStation.id, formData);
        setStations((prev) => prev.map((s) => (s.id === updated.id ? updated : s)));
      } else {
        const created = await adminService.createStation(formData);
        setStations((prev) => [...prev, created].sort((a, b) => a.code.localeCompare(b.code)));
      }
      setModalOpen(false);
    } catch (err) {
      setFormError(err.response?.data?.message || 'Failed to save station details.');
    } finally {
      setSaving(false);
    }
  };

  const handleToggleActive = async (station) => {
    setPageError('');
    try {
      const updated = await adminService.patchStation(station.id, { active: !station.active });
      setStations((prev) => prev.map((s) => (s.id === updated.id ? updated : s)));
    } catch (err) {
      setPageError(err.response?.data?.message || 'Could not update station status.');
    }
  };

  const filtered = stations.filter(
    (s) =>
      s.code.toLowerCase().includes(search.toLowerCase()) ||
      s.name.toLowerCase().includes(search.toLowerCase()) ||
      s.city.toLowerCase().includes(search.toLowerCase())
  );

  const activeCount = stations.filter((s) => s.active !== false).length;
  const inactiveCount = stations.length - activeCount;

  return (
    <AdminLayout title="Railway Stations Directory">
      <div className="space-y-6">
        <div className="bg-white rounded-3xl border border-slate-200/90 p-6 shadow-subtle flex flex-col md:flex-row items-center justify-between gap-4">
          <div className="relative w-full md:w-80">
            <Search className="w-4 h-4 text-slate-400 absolute left-3.5 top-1/2 -translate-y-1/2" />
            <input
              type="text"
              placeholder="Search station code, name, or city..."
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              className="w-full pl-10 pr-4 py-2.5 bg-slate-50 border border-slate-200 rounded-xl text-xs font-semibold text-slate-900 focus:outline-none focus:ring-2 focus:ring-purple-500"
            />
          </div>

          <div className="flex items-center gap-4 w-full md:w-auto justify-between md:justify-end">
            <div className="flex items-center gap-2 text-xs font-semibold text-slate-600">
              <span className="bg-emerald-50 text-emerald-700 px-2.5 py-1 rounded-lg">
                Active: {activeCount}
              </span>
              <span className="bg-slate-100 text-slate-600 px-2.5 py-1 rounded-lg">
                Inactive: {inactiveCount}
              </span>
            </div>

            <Button
              onClick={openCreateModal}
              variant="primary"
              size="md"
              icon={Plus}
              className="rounded-xl shrink-0"
            >
              Add Station
            </Button>
          </div>
        </div>

        {pageError && (
          <div className="p-3.5 bg-rose-50 border border-rose-200 text-rose-800 rounded-2xl text-xs font-semibold flex items-center gap-2">
            <AlertCircle className="w-4 h-4 text-rose-600 shrink-0" />
            <span>{pageError}</span>
          </div>
        )}

        <div className="bg-white rounded-3xl border border-slate-200/90 shadow-subtle overflow-hidden">
          {loading ? (
            <div className="p-12 text-center text-xs text-slate-400 font-semibold animate-pulse">
              Loading stations directory...
            </div>
          ) : (
            <div className="overflow-x-auto">
              <table className="w-full text-left text-xs">
                <thead className="bg-slate-50/80 text-slate-500 uppercase font-bold border-b border-slate-100">
                  <tr>
                    <th className="p-4">Code</th>
                    <th className="p-4">Station Name</th>
                    <th className="p-4">City / State</th>
                    <th className="p-4">Trains</th>
                    <th className="p-4">Status</th>
                    <th className="p-4 text-right">Actions</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100 font-medium">
                  {filtered.map((s) => {
                    const isActive = s.active !== false;
                    return (
                      <tr key={s.id || s.code} className="hover:bg-slate-50/60 transition-colors">
                        <td className="p-4 font-mono font-bold text-purple-700">{s.code}</td>
                        <td className="p-4 font-bold text-slate-900">{s.name}</td>
                        <td className="p-4 text-slate-600">
                          {s.city}, <span className="text-slate-400">{s.state}</span>
                        </td>
                        <td className="p-4 text-slate-600">
                          {s.referencedTrainCount ?? 0} route(s)
                        </td>
                        <td className="p-4">
                          <Badge variant={isActive ? 'success' : 'neutral'} size="sm">
                            {isActive ? 'ACTIVE' : 'INACTIVE'}
                          </Badge>
                        </td>
                        <td className="p-4 text-right space-x-2">
                          <button
                            type="button"
                            onClick={() => openEditModal(s)}
                            className="inline-flex items-center gap-1 px-2.5 py-1 rounded-xl bg-slate-100 hover:bg-slate-200 text-slate-700 font-bold transition-colors"
                          >
                            <Pencil className="w-3.5 h-3.5" />
                            <span>Edit</span>
                          </button>
                          <button
                            type="button"
                            onClick={() => handleToggleActive(s)}
                            className={`inline-flex items-center gap-1 px-2.5 py-1 rounded-xl font-bold transition-colors ${
                              isActive
                                ? 'bg-rose-50 hover:bg-rose-100 text-rose-700'
                                : 'bg-emerald-50 hover:bg-emerald-100 text-emerald-700'
                            }`}
                          >
                            <Power className="w-3.5 h-3.5" />
                            <span>{isActive ? 'Deactivate' : 'Activate'}</span>
                          </button>
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>
          )}
        </div>

        <Modal
          isOpen={modalOpen}
          onClose={() => !saving && setModalOpen(false)}
          title={editingStation ? `Edit Station ${editingStation.code}` : 'Add Railway Station'}
          subtitle={
            editingStation
              ? 'Update station metadata (duplicate codes are rejected case-insensitively)'
              : 'Register a new station node in the RailGo network'
          }
        >
          <form onSubmit={handleSaveStation} className="space-y-4 text-xs">
            {formError && (
              <div className="p-3 bg-rose-50 border border-rose-200 text-rose-800 rounded-xl font-semibold flex items-center gap-2">
                <AlertCircle className="w-4 h-4 text-rose-600 shrink-0" />
                <span>{formError}</span>
              </div>
            )}

            <div>
              <label className="block font-bold text-slate-700 mb-1">Station Code (2–10 chars)</label>
              <input
                type="text"
                required
                minLength={2}
                maxLength={10}
                value={formData.code}
                onChange={(e) => setFormData({ ...formData, code: e.target.value.toUpperCase() })}
                placeholder="e.g. ADI"
                className="w-full px-3 py-2 rounded-xl border border-slate-200 uppercase font-mono font-bold focus:ring-2 focus:ring-purple-500 focus:outline-none"
              />
            </div>
            <div>
              <label className="block font-bold text-slate-700 mb-1">Station Name</label>
              <input
                type="text"
                required
                value={formData.name}
                onChange={(e) => setFormData({ ...formData, name: e.target.value })}
                placeholder="e.g. Ahmedabad Junction"
                className="w-full px-3 py-2 rounded-xl border border-slate-200 font-semibold focus:ring-2 focus:ring-purple-500 focus:outline-none"
              />
            </div>
            <div className="grid grid-cols-2 gap-3">
              <div>
                <label className="block font-bold text-slate-700 mb-1">City</label>
                <input
                  type="text"
                  required
                  value={formData.city}
                  onChange={(e) => setFormData({ ...formData, city: e.target.value })}
                  className="w-full px-3 py-2 rounded-xl border border-slate-200 focus:ring-2 focus:ring-purple-500 focus:outline-none"
                />
              </div>
              <div>
                <label className="block font-bold text-slate-700 mb-1">State</label>
                <input
                  type="text"
                  required
                  value={formData.state}
                  onChange={(e) => setFormData({ ...formData, state: e.target.value })}
                  className="w-full px-3 py-2 rounded-xl border border-slate-200 focus:ring-2 focus:ring-purple-500 focus:outline-none"
                />
              </div>
            </div>
            <div className="pt-2 flex gap-2">
              <Button
                type="button"
                variant="outline"
                size="md"
                fullWidth
                onClick={() => setModalOpen(false)}
                disabled={saving}
              >
                Cancel
              </Button>
              <Button type="submit" loading={saving} variant="primary" fullWidth size="md">
                {editingStation ? 'Save Changes' : 'Register Station'}
              </Button>
            </div>
          </form>
        </Modal>
      </div>
    </AdminLayout>
  );
};
