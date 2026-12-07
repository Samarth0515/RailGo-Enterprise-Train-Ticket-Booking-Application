import React, { useState, useEffect, useCallback } from 'react';
import { AdminLayout } from '../../components/layout/AdminLayout';
import { adminService } from '../../services/adminService';
import { Badge } from '../../components/common/Badge';
import { Button } from '../../components/common/Button';
import { ShieldCheck, Search, RefreshCw, ChevronLeft, ChevronRight, Code2 } from 'lucide-react';

export const AdminAuditLogsPage = () => {
  const [logs, setLogs] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [page, setPage] = useState(0);
  const [totalPages, setTotalPages] = useState(1);
  const [totalElements, setTotalElements] = useState(0);

  const [query, setQuery] = useState('');
  const [entityType, setEntityType] = useState('');
  const [action, setAction] = useState('');
  const [fromDate, setFromDate] = useState('');
  const [toDate, setToDate] = useState('');
  const [expandedDiffId, setExpandedDiffId] = useState(null);

  const loadLogs = useCallback(async (targetPage = page) => {
    setLoading(true);
    setError('');
    try {
      const data = await adminService.queryAuditLogs({
        query: query.trim() || undefined,
        entityType: entityType || undefined,
        action: action.trim() || undefined,
        from: fromDate || undefined,
        to: toDate || undefined,
        page: targetPage,
        size: 20,
      });
      setLogs(data.logs || []);
      setPage(data.page || 0);
      setTotalPages(data.totalPages || 1);
      setTotalElements(data.totalElements || 0);
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to load immutable audit logs.');
    } finally {
      setLoading(false);
    }
  }, [query, entityType, action, fromDate, toDate, page]);

  useEffect(() => {
    loadLogs(page);
  }, [page]);

  const handleSearch = (e) => {
    e.preventDefault();
    setPage(0);
    loadLogs(0);
  };

  return (
    <AdminLayout>
      <div className="space-y-6">
        <div className="flex flex-wrap items-center justify-between gap-4">
          <div>
            <h1 className="text-2xl font-black text-slate-900 tracking-tight">Immutable Admin Audit Trail</h1>
            <p className="text-sm text-slate-500 mt-1">
              Append-only operational, fleet, account, and manifest export logs with correlation IDs and redacted diffs.
            </p>
          </div>
          <Button
            variant="outline"
            size="sm"
            icon={RefreshCw}
            onClick={() => loadLogs(page)}
            className="rounded-xl"
          >
            Refresh
          </Button>
        </div>

        <form onSubmit={handleSearch} className="bg-white p-4 rounded-3xl border border-slate-200/80 shadow-subtle grid grid-cols-1 md:grid-cols-6 gap-3 items-end">
          <div className="md:col-span-2">
            <label className="block text-[11px] font-bold text-slate-500 uppercase mb-1">Search Summary / Reason / Correlation</label>
            <div className="relative">
              <Search className="w-4 h-4 text-slate-400 absolute left-3 top-1/2 -translate-y-1/2" />
              <input
                type="text"
                value={query}
                onChange={(e) => setQuery(e.target.value)}
                placeholder="CORR-..., PNR, reason, actor email..."
                className="w-full pl-9 pr-3 py-2 text-xs rounded-xl border border-slate-200 focus:outline-none focus:ring-2 focus:ring-blue-500"
              />
            </div>
          </div>

          <div>
            <label className="block text-[11px] font-bold text-slate-500 uppercase mb-1">Entity Type</label>
            <select
              value={entityType}
              onChange={(e) => setEntityType(e.target.value)}
              className="w-full px-3 py-2 text-xs rounded-xl border border-slate-200 bg-white font-semibold"
            >
              <option value="">All Entities</option>
              <option value="TRAIN_SCHEDULE">TRAIN_SCHEDULE</option>
              <option value="TRAIN">TRAIN</option>
              <option value="STATION">STATION</option>
              <option value="USER">USER</option>
            </select>
          </div>

          <div>
            <label className="block text-[11px] font-bold text-slate-500 uppercase mb-1">From Date</label>
            <input
              type="date"
              value={fromDate}
              onChange={(e) => setFromDate(e.target.value)}
              className="w-full px-3 py-2 text-xs rounded-xl border border-slate-200"
            />
          </div>

          <div>
            <label className="block text-[11px] font-bold text-slate-500 uppercase mb-1">To Date</label>
            <input
              type="date"
              value={toDate}
              onChange={(e) => setToDate(e.target.value)}
              className="w-full px-3 py-2 text-xs rounded-xl border border-slate-200"
            />
          </div>

          <Button type="submit" variant="primary" size="sm" className="rounded-xl h-[34px]">
            Filter Logs
          </Button>
        </form>

        {error && (
          <div className="p-4 rounded-2xl bg-rose-50 border border-rose-200 text-rose-700 text-xs font-semibold">
            {error}
          </div>
        )}

        <div className="bg-white rounded-3xl border border-slate-200/80 shadow-subtle overflow-hidden">
          {loading ? (
            <div className="p-12 text-center text-slate-500 text-sm">Loading audit records...</div>
          ) : logs.length === 0 ? (
            <div className="p-12 text-center text-slate-400 text-sm">No audit logs match the selected filters.</div>
          ) : (
            <div className="overflow-x-auto">
              <table className="w-full text-left border-collapse">
                <thead className="bg-slate-50 text-slate-500 font-bold text-[11px] uppercase tracking-wider border-b border-slate-200/80">
                  <tr>
                    <th className="p-4">Timestamp</th>
                    <th className="p-4">Actor</th>
                    <th className="p-4">Action</th>
                    <th className="p-4">Target</th>
                    <th className="p-4">Summary &amp; Reason</th>
                    <th className="p-4">Correlation</th>
                    <th className="p-4 text-right">Diff</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100 text-xs">
                  {logs.map((log) => (
                    <React.Fragment key={log.id}>
                      <tr className="hover:bg-slate-50/70 transition-colors">
                        <td className="p-4 font-mono text-[11px] text-slate-500 whitespace-nowrap">
                          {log.createdAt ? new Date(log.createdAt).toLocaleString() : '-'}
                        </td>
                        <td className="p-4">
                          <div className="font-semibold text-slate-800">{log.actorEmail || `admin#${log.actorUserId}`}</div>
                          <div className="text-[11px] text-slate-400">ID #{log.actorUserId}</div>
                        </td>
                        <td className="p-4">
                          <Badge variant="primary" size="sm">{log.action}</Badge>
                        </td>
                        <td className="p-4 font-mono text-slate-700">
                          {log.entityType} #{log.entityId}
                        </td>
                        <td className="p-4 max-w-md">
                          <p className="text-slate-800 font-medium">{log.summary}</p>
                          {log.reason && (
                            <p className="text-[11px] text-slate-500 mt-1">
                              <span className="font-bold">Reason:</span> {log.reason}
                            </p>
                          )}
                        </td>
                        <td className="p-4 font-mono text-[11px] text-indigo-700">
                          {log.correlationId || '-'}
                        </td>
                        <td className="p-4 text-right">
                          {log.redactedDiff ? (
                            <button
                              type="button"
                              onClick={() => setExpandedDiffId(expandedDiffId === log.id ? null : log.id)}
                              className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg bg-slate-100 hover:bg-slate-200 text-slate-700 font-semibold"
                            >
                              <Code2 className="w-3.5 h-3.5" />
                              {expandedDiffId === log.id ? 'Hide' : 'View'}
                            </button>
                          ) : (
                            <span className="text-slate-300">-</span>
                          )}
                        </td>
                      </tr>
                      {expandedDiffId === log.id && log.redactedDiff && (
                        <tr className="bg-slate-900 text-slate-100">
                          <td colSpan={7} className="p-4">
                            <pre className="text-[11px] font-mono whitespace-pre-wrap break-all">{log.redactedDiff}</pre>
                          </td>
                        </tr>
                      )}
                    </React.Fragment>
                  ))}
                </tbody>
              </table>
            </div>
          )}

          <div className="px-4 py-3 border-t border-slate-100 flex items-center justify-between text-xs text-slate-500">
            <span>Showing {logs.length} of {totalElements} audit entries</span>
            <div className="flex items-center gap-2">
              <Button
                variant="outline"
                size="sm"
                icon={ChevronLeft}
                disabled={page <= 0}
                onClick={() => setPage((p) => Math.max(0, p - 1))}
                className="rounded-xl"
              >
                Prev
              </Button>
              <span className="font-semibold px-2">
                Page {page + 1} / {Math.max(1, totalPages)}
              </span>
              <Button
                variant="outline"
                size="sm"
                icon={ChevronRight}
                disabled={page + 1 >= totalPages}
                onClick={() => setPage((p) => p + 1)}
                className="rounded-xl"
              >
                Next
              </Button>
            </div>
          </div>
        </div>
      </div>
    </AdminLayout>
  );
};
