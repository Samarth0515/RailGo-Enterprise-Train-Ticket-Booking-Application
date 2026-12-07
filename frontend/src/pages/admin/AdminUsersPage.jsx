import React, { useState, useEffect, useCallback } from 'react';
import { AdminLayout } from '../../components/layout/AdminLayout';
import { adminService } from '../../services/adminService';
import { useAuth } from '../../context/AuthContext';
import { Badge } from '../../components/common/Badge';
import { Button } from '../../components/common/Button';
import { Users, Mail, Phone, Search, ShieldOff, ShieldCheck, AlertTriangle } from 'lucide-react';

export const AdminUsersPage = () => {
  const { user: currentAdmin } = useAuth();
  const [users, setUsers] = useState([]);
  const [loading, setLoading] = useState(true);
  const [query, setQuery] = useState('');
  const [roleFilter, setRoleFilter] = useState('');
  const [statusFilter, setStatusFilter] = useState('');
  const [busyUserId, setBusyUserId] = useState(null);
  const [feedback, setFeedback] = useState(null);

  const loadUsers = useCallback(async () => {
    setLoading(true);
    try {
      const data = await adminService.getAllUsers({
        query: query.trim() || undefined,
        role: roleFilter || undefined,
        enabled: statusFilter === '' ? undefined : statusFilter === 'ACTIVE',
      });
      setUsers(data);
    } catch (err) {
      setFeedback({ type: 'error', message: err.response?.data?.message || 'Error loading users.' });
    } finally {
      setLoading(false);
    }
  }, [query, roleFilter, statusFilter]);

  useEffect(() => {
    loadUsers();
  }, [roleFilter, statusFilter]);

  const handleToggleStatus = async (u) => {
    const nextEnabled = !u.enabled;
    const actionLabel = nextEnabled ? 'reactivate' : 'disable';
    const reason = window.prompt(
      `Enter audit reason to ${actionLabel} ${u.email}:`,
      nextEnabled ? 'Account verified and restored by operations' : 'Account disabled by administrator review'
    );
    if (!reason || !reason.trim()) return;

    setBusyUserId(u.id);
    setFeedback(null);
    try {
      const res = await adminService.updateUserStatus(u.id, {
        enabled: nextEnabled,
        reason: reason.trim(),
      });
      setFeedback({
        type: 'success',
        message: `${res.advisoryMessage} (Audit ref: ${res.correlationId})`,
      });
      await loadUsers();
    } catch (err) {
      setFeedback({
        type: 'error',
        message: err.response?.data?.message || `Unable to ${actionLabel} user account.`,
      });
    } finally {
      setBusyUserId(null);
    }
  };

  const handleToggleRole = async (u) => {
    const nextRole = u.role === 'ROLE_ADMIN' ? 'ROLE_USER' : 'ROLE_ADMIN';
    const reason = window.prompt(
      `Enter audit reason to change role of ${u.email} to ${nextRole}:`,
      `Role transition to ${nextRole}`
    );
    if (!reason || !reason.trim()) return;

    setBusyUserId(u.id);
    setFeedback(null);
    try {
      const res = await adminService.updateUserRole(u.id, {
        role: nextRole,
        reason: reason.trim(),
      });
      setFeedback({
        type: 'success',
        message: `${res.advisoryMessage} (Audit ref: ${res.correlationId})`,
      });
      await loadUsers();
    } catch (err) {
      setFeedback({
        type: 'error',
        message: err.response?.data?.message || 'Unable to change user role.',
      });
    } finally {
      setBusyUserId(null);
    }
  };

  return (
    <AdminLayout>
      <div className="space-y-6">
        <div className="flex flex-wrap items-center justify-between gap-4">
          <div>
            <h1 className="text-2xl font-black text-slate-900 tracking-tight">User &amp; Role Administration</h1>
            <p className="text-sm text-slate-500 mt-1">
              Manage passenger/operator status with self-lockout and last-admin protection. Confirmed bookings are preserved on disable.
            </p>
          </div>
        </div>

        <form
          onSubmit={(e) => {
            e.preventDefault();
            loadUsers();
          }}
          className="bg-white p-4 rounded-3xl border border-slate-200/80 shadow-subtle flex flex-wrap gap-3 items-center"
        >
          <div className="relative flex-1 min-w-[220px]">
            <Search className="w-4 h-4 text-slate-400 absolute left-3 top-1/2 -translate-y-1/2" />
            <input
              type="text"
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              placeholder="Filter by name, email, or mobile..."
              className="w-full pl-9 pr-3 py-2 text-xs rounded-xl border border-slate-200 focus:outline-none focus:ring-2 focus:ring-blue-500"
            />
          </div>
          <select
            value={roleFilter}
            onChange={(e) => setRoleFilter(e.target.value)}
            className="px-3 py-2 text-xs rounded-xl border border-slate-200 bg-white font-semibold"
          >
            <option value="">All Roles</option>
            <option value="ROLE_USER">Passenger (ROLE_USER)</option>
            <option value="ROLE_ADMIN">Admin (ROLE_ADMIN)</option>
          </select>
          <select
            value={statusFilter}
            onChange={(e) => setStatusFilter(e.target.value)}
            className="px-3 py-2 text-xs rounded-xl border border-slate-200 bg-white font-semibold"
          >
            <option value="">All Statuses</option>
            <option value="ACTIVE">Enabled</option>
            <option value="DISABLED">Disabled</option>
          </select>
          <Button type="submit" size="sm" variant="primary" className="rounded-xl">
            Search
          </Button>
        </form>

        {feedback && (
          <div
            className={`p-4 rounded-2xl border text-xs font-semibold flex items-center gap-2 ${
              feedback.type === 'error'
                ? 'bg-rose-50 border-rose-200 text-rose-700'
                : 'bg-emerald-50 border-emerald-200 text-emerald-700'
            }`}
          >
            {feedback.type === 'error' && <AlertTriangle className="w-4 h-4 shrink-0" />}
            <span>{feedback.message}</span>
          </div>
        )}

        <div className="bg-white rounded-3xl border border-slate-200/80 shadow-subtle overflow-hidden">
          {loading ? (
            <div className="p-16 text-center text-slate-500">Loading registered users...</div>
          ) : (
            <div className="overflow-x-auto">
              <table className="w-full text-left border-collapse">
                <thead className="bg-slate-50 text-slate-500 font-bold text-[11px] uppercase tracking-wider border-b border-slate-200/80">
                  <tr>
                    <th className="p-4">User Details</th>
                    <th className="p-4">Contact</th>
                    <th className="p-4">Bookings</th>
                    <th className="p-4">Role</th>
                    <th className="p-4">Status</th>
                    <th className="p-4 text-right">Controls</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100 text-xs">
                  {users.map((u) => {
                    const isSelf = currentAdmin?.id === u.id;
                    return (
                      <tr key={u.id} className="hover:bg-slate-50/70 transition-colors">
                        <td className="p-4">
                          <div className="flex items-center gap-3">
                            <div className="w-8 h-8 rounded-full bg-blue-100 text-blue-700 flex items-center justify-center font-bold">
                              {u.name?.charAt(0)?.toUpperCase() || <Users className="w-4 h-4" />}
                            </div>
                            <div>
                              <span className="font-bold text-slate-900">
                                {u.name} {isSelf && <span className="text-[10px] text-indigo-600">(You)</span>}
                              </span>
                              <p className="text-[11px] text-slate-400">ID #{u.id}</p>
                            </div>
                          </div>
                        </td>
                        <td className="p-4">
                          <div className="flex flex-col gap-1 text-slate-600">
                            <span className="flex items-center gap-1.5">
                              <Mail className="w-3.5 h-3.5 text-slate-400" />
                              {u.email}
                            </span>
                            <span className="flex items-center gap-1.5 font-mono">
                              <Phone className="w-3.5 h-3.5 text-slate-400" />
                              {u.mobile}
                            </span>
                          </div>
                        </td>
                        <td className="p-4 font-mono">
                          <span className="font-bold text-slate-800">{u.activeBookingsCount || 0} active</span>
                          <span className="text-slate-400"> / {u.bookingCount || 0} total</span>
                        </td>
                        <td className="p-4">
                          <Badge variant={u.role === 'ROLE_ADMIN' ? 'primary' : 'secondary'} size="sm">
                            {u.role}
                          </Badge>
                        </td>
                        <td className="p-4">
                          <Badge variant={u.enabled ? 'success' : 'danger'} size="sm">
                            {u.enabled ? 'ENABLED' : 'DISABLED'}
                          </Badge>
                        </td>
                        <td className="p-4 text-right space-x-2 whitespace-nowrap">
                          <Button
                            variant="outline"
                            size="sm"
                            loading={busyUserId === u.id}
                            onClick={() => handleToggleRole(u)}
                            className="rounded-xl"
                          >
                            {u.role === 'ROLE_ADMIN' ? 'Demote to User' : 'Grant Admin'}
                          </Button>
                          <Button
                            variant={u.enabled ? 'danger' : 'primary'}
                            size="sm"
                            icon={u.enabled ? ShieldOff : ShieldCheck}
                            loading={busyUserId === u.id}
                            onClick={() => handleToggleStatus(u)}
                            className="rounded-xl"
                          >
                            {u.enabled ? 'Disable' : 'Reactivate'}
                          </Button>
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>
          )}
        </div>
      </div>
    </AdminLayout>
  );
};
