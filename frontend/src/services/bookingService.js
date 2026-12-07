import api from '../utils/api';

export const bookingService = {
  async getQuote(payload) {
    const res = await api.post('/bookings/quotes', payload);
    return res.data;
  },

  async createHold(payload, idempotencyKey = null) {
    const headers = idempotencyKey ? { 'Idempotency-Key': idempotencyKey } : {};
    const res = await api.post('/bookings/holds', payload, { headers });
    return res.data;
  },

  async getHold(holdId) {
    const res = await api.get(`/bookings/holds/${encodeURIComponent(holdId)}`);
    return res.data;
  },

  async releaseHold(holdId) {
    const res = await api.delete(`/bookings/holds/${encodeURIComponent(holdId)}`);
    return res.data;
  },

  async lockSeats(scheduleId, seatIds, segment = {}) {
    const payload = { scheduleId, seatIds };
    if (segment.fromStationId != null) payload.fromStationId = segment.fromStationId;
    if (segment.toStationId != null) payload.toStationId = segment.toStationId;
    if (segment.coachType) payload.coachType = segment.coachType;
    const res = await api.post('/bookings/lock-seats', payload);
    return res.data;
  },

  async createBooking(data, idempotencyKey = null) {
    const headers = idempotencyKey ? { 'Idempotency-Key': idempotencyKey } : {};
    const res = await api.post('/bookings', data, { headers });
    return res.data;
  },

  async getBookingByPnr(pnr, options = {}) {
    const res = await api.get(`/bookings/pnr/${encodeURIComponent(pnr)}`, {
      signal: options.signal,
    });
    return res.data;
  },

  async getMyBookings(options = {}) {
    const res = await api.get('/bookings/my-bookings', {
      signal: options.signal,
    });
    return res.data;
  },

  async getMyBookingsPaged({ tab = 'ALL', q = '', page = 0, size = 6 } = {}, options = {}) {
    const params = { tab, page, size };
    if (q && q.trim()) params.q = q.trim();
    const res = await api.get('/bookings/my-bookings/paged', {
      params,
      signal: options.signal,
    });
    return res.data;
  },

  async verifyTicketToken(token) {
    const res = await api.get(`/tickets/verify/${encodeURIComponent(token)}`);
    return res.data;
  },

  async cancelBooking(pnr, payload = null, idempotencyKey = null) {
    const headers = idempotencyKey ? { 'Idempotency-Key': idempotencyKey } : {};
    const res = await api.post(`/bookings/${encodeURIComponent(pnr)}/cancel`, payload || {}, { headers });
    return res.data;
  },

  async getCancellationPreview(pnr, passengerIds = []) {
    const params = {};
    if (Array.isArray(passengerIds) && passengerIds.length > 0) {
      params.passengerIds = passengerIds.join(',');
    }
    const res = await api.get(`/bookings/${encodeURIComponent(pnr)}/cancel-preview`, { params });
    return res.data;
  },

  async createPaymentOrder(pnr, paymentMethod = 'UPI') {
    const res = await api.post('/payments/orders', { pnr, paymentMethod });
    return res.data;
  },

  async getPaymentOrder(orderId) {
    const res = await api.get(`/payments/orders/${encodeURIComponent(orderId)}`);
    return res.data;
  },

  async verifyPaymentCheckout(orderId, payload) {
    const res = await api.post(`/payments/orders/${encodeURIComponent(orderId)}/verify`, payload);
    return res.data;
  },

  async reconcilePaymentOrder(orderId) {
    const res = await api.post(`/payments/orders/${encodeURIComponent(orderId)}/reconcile`);
    return res.data;
  },

  async simulateSandboxPayment(orderId, outcome, failureReason = null) {
    const res = await api.post(`/payments/sandbox/orders/${encodeURIComponent(orderId)}/simulate`, {
      outcome,
      failureReason,
    });
    return res.data;
  },

  async downloadTicketPdf(pnr) {
    const res = await api.get(`/bookings/${encodeURIComponent(pnr)}/ticket-pdf`, {
      responseType: 'blob',
    });
    const blob = new Blob([res.data], { type: 'application/pdf' });
    const url = window.URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.setAttribute('download', `RailGo_Ticket_${pnr}.pdf`);
    document.body.appendChild(link);
    link.click();
    link.parentNode.removeChild(link);
    window.URL.revokeObjectURL(url);
  },
};
