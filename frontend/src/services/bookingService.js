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

  async cancelBooking(pnr) {
    const res = await api.post(`/bookings/${encodeURIComponent(pnr)}/cancel`);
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
