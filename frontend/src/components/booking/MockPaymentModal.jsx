import React, { useState, useEffect } from 'react';
import { Modal } from '../common/Modal';
import { Button } from '../common/Button';
import { bookingService } from '../../services/bookingService';
import { ShieldCheck, CheckCircle2, XCircle, Clock, RefreshCw, AlertCircle } from 'lucide-react';

/**
 * Server-backed sandbox payment checkout modal.
 * Does not collect or submit raw card numbers, CVV, or client-authored payment outcomes;
 * all transitions go through HMAC-signed sandbox webhooks and provider reconciliation endpoints.
 */
export const MockPaymentModal = ({
  isOpen,
  onClose,
  pendingBooking,
  onConfirmed,
  onFailed,
  onPendingUpdated,
}) => {
  const [processing, setProcessing] = useState(false);
  const [errorMsg, setErrorMsg] = useState('');
  const [orderState, setOrderState] = useState(null);

  useEffect(() => {
    if (isOpen && pendingBooking?.paymentOrder) {
      setOrderState(pendingBooking.paymentOrder);
      setErrorMsg('');
    }
  }, [pendingBooking?.paymentOrder?.orderId, isOpen]);

  const order = orderState || pendingBooking?.paymentOrder;
  const amount = order?.amount ?? pendingBooking?.totalAmount ?? 0;

  const handleSimulate = async (outcome) => {
    if (!order?.orderId) return;
    setProcessing(true);
    setErrorMsg('');
    try {
      const updated = await bookingService.simulateSandboxPayment(
        order.orderId,
        outcome,
        outcome === 'FAILED' ? 'Simulated sandbox bank decline' : null
      );
      setOrderState(updated);
      if (updated.bookingStatus === 'CONFIRMED' && updated.status === 'CAPTURED') {
        onConfirmed?.(updated);
      } else if (updated.status === 'FAILED' || updated.bookingStatus === 'EXPIRED') {
        onFailed?.(updated);
      } else {
        onPendingUpdated?.(updated);
      }
    } catch (err) {
      setErrorMsg(err.response?.data?.message || 'Payment verification request failed.');
    } finally {
      setProcessing(false);
    }
  };

  const handleReconcile = async () => {
    if (!order?.orderId) return;
    setProcessing(true);
    setErrorMsg('');
    try {
      const updated = await bookingService.reconcilePaymentOrder(order.orderId);
      setOrderState(updated);
      if (updated.bookingStatus === 'CONFIRMED' && updated.status === 'CAPTURED') {
        onConfirmed?.(updated);
      } else if (updated.status === 'FAILED' || updated.bookingStatus === 'EXPIRED') {
        onFailed?.(updated);
      } else {
        onPendingUpdated?.(updated);
      }
    } catch (err) {
      setErrorMsg(err.response?.data?.message || 'Unable to reconcile payment order status.');
    } finally {
      setProcessing(false);
    }
  };

  const isOrderPending = order?.status === 'PENDING';
  const isOrderFailed = order?.status === 'FAILED' || order?.status === 'EXPIRED';

  return (
    <Modal
      isOpen={isOpen}
      onClose={() => !processing && onClose()}
      title="Verified Sandbox Checkout"
      subtitle={order ? `Order ${order.orderId} • PNR ${pendingBooking?.pnr}` : 'Authorizing server payment order'}
      maxWidth="max-w-lg"
    >
      <div className="space-y-5">
        {/* Authoritative Server Order Banner */}
        <div className="bg-blue-50/80 border border-blue-100 rounded-2xl p-4 flex items-center justify-between">
          <div>
            <p className="text-xs font-semibold text-blue-600 uppercase tracking-wider">Server-Locked Amount</p>
            <p className="text-2xl font-black text-slate-900 mt-0.5">₹{Math.round(amount)}</p>
            {order && (
              <p className="text-[11px] font-mono text-slate-500 mt-1">
                Provider: {order.provider} ({order.paymentMethod}) • State: <strong>{order.status}</strong>
              </p>
            )}
          </div>
          <div className="flex items-center gap-1.5 text-xs font-bold text-emerald-700 bg-emerald-100/60 px-3 py-1.5 rounded-xl">
            <ShieldCheck className="w-4 h-4" />
            <span>HMAC Signed</span>
          </div>
        </div>

        {errorMsg && (
          <div className="p-3 bg-rose-50 border border-rose-200 text-rose-800 rounded-xl text-xs font-semibold flex items-center gap-2">
            <AlertCircle className="w-4 h-4 shrink-0 text-rose-600" />
            <span>{errorMsg}</span>
          </div>
        )}

        {isOrderPending && (
          <div className="p-4 bg-amber-50 border border-amber-200 rounded-2xl text-xs space-y-2">
            <div className="flex items-center gap-2 font-bold text-amber-800">
              <Clock className="w-4 h-4 text-amber-600" />
              <span>Payment Pending Provider Confirmation</span>
            </div>
            <p className="text-amber-700 leading-relaxed">
              Your seat hold remains reserved while waiting for provider capture. You can complete capture below or trigger server reconciliation.
            </p>
          </div>
        )}

        {isOrderFailed && (
          <div className="p-4 bg-rose-50 border border-rose-200 rounded-2xl text-xs space-y-2">
            <div className="flex items-center gap-2 font-bold text-rose-800">
              <XCircle className="w-4 h-4 text-rose-600" />
              <span>Payment Failed &amp; Hold Released</span>
            </div>
            <p className="text-rose-700 leading-relaxed">
              {order?.failureReason || 'The payment gateway did not capture funds. Held seats have been freed for other passengers.'}
            </p>
          </div>
        )}

        {!isOrderFailed && (
          <div className="bg-slate-50 border border-slate-200/80 rounded-2xl p-4 text-xs text-slate-600 space-y-1.5">
            <p className="font-bold text-slate-800">Sandbox Gateway Controls</p>
            <p>
              No card numbers, CVV, or UPI PINs are stored or trusted by the client. Selecting an outcome below triggers an authoritative HMAC-SHA256 signed provider webhook to verify and confirm your booking.
            </p>
          </div>
        )}

        <div className="space-y-2.5 pt-1">
          {!isOrderFailed && (
            <Button
              onClick={() => handleSimulate('CAPTURED')}
              loading={processing}
              variant="primary"
              size="lg"
              fullWidth
              icon={CheckCircle2}
              className="rounded-2xl shadow-md text-sm"
            >
              Pay ₹{Math.round(amount)} (Simulate Verified Capture)
            </Button>
          )}

          {!isOrderFailed && (
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
              <Button
                onClick={() => handleSimulate('FAILED')}
                disabled={processing}
                variant="outline"
                size="md"
                icon={XCircle}
                className="rounded-xl text-rose-700 border-rose-200 hover:bg-rose-50"
              >
                Simulate Failure
              </Button>

              {isOrderPending ? (
                <Button
                  onClick={handleReconcile}
                  disabled={processing}
                  variant="outline"
                  size="md"
                  icon={RefreshCw}
                  className="rounded-xl text-amber-700 border-amber-200 hover:bg-amber-50"
                >
                  Reconcile Order
                </Button>
              ) : (
                <Button
                  onClick={() => handleSimulate('PENDING')}
                  disabled={processing}
                  variant="outline"
                  size="md"
                  icon={Clock}
                  className="rounded-xl text-amber-700 border-amber-200 hover:bg-amber-50"
                >
                  Simulate Pending
                </Button>
              )}
            </div>
          )}

          {isOrderFailed && (
            <Button
              onClick={onClose}
              variant="primary"
              size="md"
              fullWidth
              className="rounded-2xl"
            >
              Close &amp; Reselect Seats
            </Button>
          )}
        </div>
      </div>
    </Modal>
  );
};
