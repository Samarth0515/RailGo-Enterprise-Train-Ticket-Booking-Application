import React, { useEffect, useState } from 'react';
import { Clock, AlertTriangle, RotateCcw } from 'lucide-react';
import { Button } from '../common/Button';

export const HoldCountdownBanner = ({
  holdId,
  holdExpiresAt,
  farePolicyVersion,
  holdStatus = 'ACTIVE',
  onRelease,
  onReselect,
  releasing = false,
}) => {
  const computeRemaining = () => {
    if (!holdExpiresAt) return 0;
    const ms = Date.parse(holdExpiresAt) - Date.now();
    return Math.max(0, Math.floor(ms / 1000));
  };

  const [remainingSeconds, setRemainingSeconds] = useState(computeRemaining);

  useEffect(() => {
    setRemainingSeconds(computeRemaining());
    if (!holdExpiresAt) return undefined;
    const timer = setInterval(() => {
      setRemainingSeconds(computeRemaining());
    }, 1000);
    return () => clearInterval(timer);
  }, [holdExpiresAt]);

  if (!holdId) return null;

  const isExpired = holdStatus === 'EXPIRED' || holdStatus === 'RELEASED' || remainingSeconds <= 0;
  const mins = String(Math.floor(remainingSeconds / 60)).padStart(2, '0');
  const secs = String(remainingSeconds % 60).padStart(2, '0');
  const isUrgent = !isExpired && remainingSeconds <= 60;

  return (
    <div
      className={`rounded-2xl border px-4 py-3 flex flex-wrap items-center justify-between gap-3 text-xs ${
        isExpired
          ? 'bg-rose-50 border-rose-200 text-rose-900'
          : isUrgent
          ? 'bg-amber-50 border-amber-200 text-amber-900'
          : 'bg-blue-50/80 border-blue-200 text-blue-900'
      }`}
    >
      <div className="flex items-center gap-2.5">
        {isExpired ? (
          <AlertTriangle className="w-4 h-4 text-rose-600 shrink-0" />
        ) : (
          <Clock className={`w-4 h-4 shrink-0 ${isUrgent ? 'text-amber-600' : 'text-blue-600'}`} />
        )}
        <div>
          {isExpired ? (
            <p className="font-bold">
              Seat hold ({holdId}) has expired or been released. Select available seats again to continue.
            </p>
          ) : (
            <p className="font-bold">
              Seat Hold <span className="font-mono">{holdId}</span> active — expires in{' '}
              <span className="font-mono text-sm px-1.5 py-0.5 rounded bg-white/80 border border-current/20">
                {mins}:{secs}
              </span>
              {farePolicyVersion ? (
                <span className="ml-2 font-medium opacity-80">• Server Quote Policy v{farePolicyVersion}</span>
              ) : null}
            </p>
          )}
        </div>
      </div>

      <div className="flex items-center gap-2">
        {isExpired ? (
          onReselect && (
            <Button type="button" size="sm" variant="primary" onClick={onReselect}>
              <RotateCcw className="w-3.5 h-3.5 mr-1" />
              <span>Reselect Seats</span>
            </Button>
          )
        ) : (
          onRelease && (
            <button
              type="button"
              disabled={releasing}
              onClick={onRelease}
              className="px-3 py-1.5 rounded-xl font-bold text-slate-700 bg-white hover:bg-rose-50 hover:text-rose-700 border border-slate-200 transition-colors cursor-pointer disabled:opacity-50"
            >
              {releasing ? 'Releasing...' : 'Release Hold & Reselect'}
            </button>
          )
        )}
      </div>
    </div>
  );
};
