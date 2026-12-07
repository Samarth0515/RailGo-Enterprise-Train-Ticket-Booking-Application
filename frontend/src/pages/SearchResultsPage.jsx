import React, { useState, useEffect, useMemo } from 'react';
import { useSearchParams } from 'react-router-dom';
import { trainService } from '../services/trainService';
import { TrainCard } from '../components/train/TrainCard';
import { FilterSidebar } from '../components/train/FilterSidebar';
import { SearchWidget } from '../components/search/SearchWidget';
import { TrainCardSkeleton } from '../components/common/Skeleton';
import { EmptyState } from '../components/common/EmptyState';
import { ArrowRight, ChevronLeft, ChevronRight, Calendar } from 'lucide-react';

export const SearchResultsPage = () => {
  const [searchParams, setSearchParams] = useSearchParams();
  const from = searchParams.get('from') || 'CSMT';
  const to = searchParams.get('to') || 'PUNE';
  const todayIst = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Kolkata' }).format(new Date());
  const maxIstDate = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Kolkata' }).format(new Date(Date.now() + 60 * 86400000));
  const date = searchParams.get('date') || new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Kolkata' }).format(new Date(Date.now() + 86400000));
  const initialClass = searchParams.get('class') || '';

  const shiftDate = (baseIso, deltaDays) => {
    const [y, m, d] = baseIso.split('-').map(Number);
    const dt = new Date(Date.UTC(y, m - 1, d + deltaDays));
    return dt.toISOString().split('T')[0];
  };

  const navigateToDate = (nextDate) => {
    if (nextDate < todayIst || nextDate > maxIstDate) return;
    const next = new URLSearchParams(searchParams);
    next.set('date', nextDate);
    setSearchParams(next);
  };

  const prevDate = shiftDate(date, -1);
  const nextDate = shiftDate(date, 1);
  const quickDates = [0, 1, 2, 3].map((offset) => shiftDate(date, offset)).filter((d) => d >= todayIst && d <= maxIstDate);

  const [trains, setTrains] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const [selectedQuota, setSelectedQuota] = useState(searchParams.get('quota') || 'GENERAL');

  // Filters state
  const [filters, setFilters] = useState({
    timeSlots: [],
    trainTypes: [],
    classes: initialClass ? [initialClass] : [],
  });

  const [sortBy, setSortBy] = useState('departure');

  useEffect(() => {
    const fetchResults = async () => {
      setLoading(true);
      setError(null);
      try {
        const data = await trainService.searchTrains(from, to, date, initialClass, { quota: selectedQuota });
        setTrains(data || []);
      } catch (err) {
        console.error('Failed to fetch train search results:', err);
        setError(
          err.response?.data?.message ||
          'Could not connect to railway schedule server. Please verify backend is running.'
        );
      } finally {
        setLoading(false);
      }
    };

    fetchResults();
  }, [from, to, date, initialClass, selectedQuota]);

  const resetFilters = () => {
    setFilters({
      timeSlots: [],
      trainTypes: [],
      classes: [],
    });
    setSortBy('departure');
  };

  // Filter and sort results
  const filteredTrains = useMemo(() => {
    let result = [...trains];

    // Filter by Time Slot
    if (filters.timeSlots.length > 0) {
      result = result.filter((train) => {
        const depHour = parseInt(train.departureTime.split(':')[0], 10);
        return filters.timeSlots.some((slot) => {
          if (slot === 'early_morning') return depHour < 6;
          if (slot === 'morning') return depHour >= 6 && depHour < 12;
          if (slot === 'afternoon') return depHour >= 12 && depHour < 18;
          if (slot === 'night') return depHour >= 18;
          return true;
        });
      });
    }

    // Filter by Train Type
    if (filters.trainTypes.length > 0) {
      result = result.filter((train) => filters.trainTypes.includes(train.trainType));
    }

    // Filter by Class
    if (filters.classes.length > 0) {
      result = result.filter((train) =>
        train.classes.some((c) => filters.classes.includes(c.classCode))
      );
    }

    // Sorting
    result.sort((a, b) => {
      if (sortBy === 'departure') {
        return a.departureTime.localeCompare(b.departureTime);
      }
      if (sortBy === 'arrival') {
        return a.arrivalTime.localeCompare(b.arrivalTime);
      }
      if (sortBy === 'duration') {
        return a.duration.localeCompare(b.duration);
      }
      if (sortBy === 'price') {
        const minA = Math.min(...a.classes.map((c) => c.totalFare));
        const minB = Math.min(...b.classes.map((c) => c.totalFare));
        return minA - minB;
      }
      return 0;
    });

    return result;
  }, [trains, filters, sortBy]);

  return (
    <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 py-8 space-y-8">
      {/* Search Bar Modification Widget */}
      <SearchWidget
        initialFrom={from}
        initialTo={to}
        initialDate={date}
        initialClass={initialClass}
        compact
      />

      {/* Header Info & Date Navigation */}
      <div className="flex flex-col md:flex-row md:items-center justify-between gap-4 pb-4 border-b border-slate-200">
        <div>
          <div className="flex items-center gap-2 text-xl sm:text-2xl font-black text-slate-900 tracking-tight">
            <span>{from}</span>
            <ArrowRight className="w-5 h-5 text-blue-600" />
            <span>{to}</span>
          </div>
          <p className="text-xs sm:text-sm text-slate-500 mt-0.5">
            Journey Date: <strong className="text-slate-800">{date}</strong> • Showing {filteredTrains.length} {filteredTrains.length === 1 ? 'train' : 'trains'} available
          </p>
        </div>

        <nav aria-label="Journey date navigation" className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            disabled={prevDate < todayIst}
            onClick={() => navigateToDate(prevDate)}
            className="inline-flex items-center gap-1 px-3 py-1.5 rounded-xl border border-slate-200 bg-white text-xs font-bold text-slate-700 hover:bg-slate-50 disabled:opacity-40 disabled:cursor-not-allowed"
          >
            <ChevronLeft className="w-3.5 h-3.5" />
            <span>Prev Day</span>
          </button>
          {quickDates.map((d) => (
            <button
              key={d}
              type="button"
              onClick={() => navigateToDate(d)}
              className={`inline-flex items-center gap-1 px-2.5 py-1.5 rounded-xl text-xs font-bold transition-colors ${
                d === date
                  ? 'bg-blue-600 text-white shadow-xs'
                  : 'bg-white border border-slate-200 text-slate-600 hover:bg-slate-50'
              }`}
            >
              <Calendar className="w-3 h-3" />
              <span>{d.slice(5)}</span>
            </button>
          ))}
          <button
            type="button"
            disabled={nextDate > maxIstDate}
            onClick={() => navigateToDate(nextDate)}
            className="inline-flex items-center gap-1 px-3 py-1.5 rounded-xl border border-slate-200 bg-white text-xs font-bold text-slate-700 hover:bg-slate-50 disabled:opacity-40 disabled:cursor-not-allowed"
          >
            <span>Next Day</span>
            <ChevronRight className="w-3.5 h-3.5" />
          </button>
        </nav>
      </div>

      {/* Main Grid: Filters + Results */}
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-8 items-start">
        {/* Left Filter Sidebar */}
        <div className="lg:col-span-4">
          <FilterSidebar
            filters={filters}
            setFilters={setFilters}
            sortBy={sortBy}
            setSortBy={setSortBy}
            resetFilters={resetFilters}
          />
        </div>

        {/* Right Results List */}
        <div className="lg:col-span-8 space-y-5">
          {/* Quota Selector Bar */}
          <div className="bg-white rounded-2xl border border-slate-200/90 px-4 py-3 flex flex-wrap items-center justify-between gap-3 shadow-subtle">
            <span className="text-xs font-bold uppercase tracking-wider text-slate-500">Booking Quota</span>
            <div className="flex flex-wrap items-center gap-2">
              {[
                { code: 'GENERAL', label: 'General (GN)' },
                { code: 'TATKAL', label: 'Tatkal (TQ)' },
                { code: 'LADIES', label: 'Ladies (LD)' },
              ].map((q) => (
                <button
                  key={q.code}
                  type="button"
                  onClick={() => setSelectedQuota(q.code)}
                  className={`px-3 py-1.5 rounded-xl text-xs font-bold transition-all ${
                    selectedQuota === q.code
                      ? 'bg-blue-600 text-white shadow-xs'
                      : 'bg-slate-100 text-slate-600 hover:bg-slate-200'
                  }`}
                >
                  {q.label}
                </button>
              ))}
            </div>
          </div>

          {loading ? (
            <>
              <TrainCardSkeleton />
              <TrainCardSkeleton />
              <TrainCardSkeleton />
            </>
          ) : error ? (
            <EmptyState
              title="Search Unavailable"
              description={error}
              actionLabel="Try Again"
              onAction={() => window.location.reload()}
            />
          ) : filteredTrains.length === 0 ? (
            <EmptyState
              title="No Trains Match Your Search"
              description="Try a different date, station pair, or reset your time and class filters."
              actionLabel="Reset All Filters"
              onAction={resetFilters}
            />
          ) : (
            filteredTrains.map((train) => (
              <TrainCard key={train.scheduleId || train.trainId} trainResult={train} />
            ))
          )}
        </div>
      </div>
    </div>
  );
};
