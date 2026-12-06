import api from '../utils/api';

export const adminService = {
  async getDashboardStats() {
    const res = await api.get('/admin/dashboard');
    return res.data;
  },

  async getAllBookings() {
    const res = await api.get('/admin/bookings');
    return res.data;
  },

  async downloadBookingPdf(pnr) {
    const res = await api.get(`/admin/bookings/${encodeURIComponent(pnr)}/ticket-pdf`, {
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

  async getAdminStations() {
    const res = await api.get('/admin/stations');
    return res.data;
  },

  async createStation(data) {
    const res = await api.post('/stations', data);
    return res.data;
  },

  async patchStation(id, data) {
    const res = await api.patch(`/admin/stations/${id}`, data);
    return res.data;
  },

  async getTrainsPage({ q = '', status = '', page = 0, size = 10 } = {}) {
    const params = { page, size };
    if (q && q.trim()) params.q = q.trim();
    if (status) params.status = status;
    const res = await api.get('/admin/trains', { params });
    return res.data;
  },

  async getTrainDetail(id) {
    const res = await api.get(`/admin/trains/${id}`);
    return res.data;
  },

  async createTrain(payload) {
    const res = await api.post('/admin/trains', payload);
    return res.data;
  },

  async updateTrainMetadata(id, payload) {
    const res = await api.patch(`/admin/trains/${id}`, payload);
    return res.data;
  },

  async updateTrainRoute(id, stops) {
    const res = await api.put(`/admin/trains/${id}/route`, { stops });
    return res.data;
  },

  async updateTrainCoaches(id, coaches) {
    const res = await api.put(`/admin/trains/${id}/coaches`, { coaches });
    return res.data;
  },

  async publishTrain(id, payload = { daysAhead: 14 }) {
    const res = await api.post(`/admin/trains/${id}/publish`, payload);
    return res.data;
  },

  async updateTrainStatus(id, status) {
    const res = await api.put(`/admin/trains/${id}/status?status=${encodeURIComponent(status)}`);
    return res.data;
  },

  async getTrainSchedules(id) {
    const res = await api.get(`/admin/trains/${id}/schedules`);
    return res.data;
  },

  async generateTrainSchedules(id, payload) {
    const res = await api.post(`/admin/trains/${id}/schedules`, payload);
    return res.data;
  },

  async updateScheduleStatus(scheduleId, status) {
    const res = await api.patch(`/admin/schedules/${scheduleId}`, { status });
    return res.data;
  },

  async getAllUsers() {
    const res = await api.get('/admin/users');
    return res.data;
  },

  async getPaymentExceptions(status = null) {
    const params = status ? { status } : {};
    const res = await api.get('/admin/payments/exceptions', { params });
    return res.data;
  },

  async resolvePaymentException(id) {
    const res = await api.post(`/admin/payments/exceptions/${id}/resolve`);
    return res.data;
  },

  async retryFailedRefund(refundId) {
    const res = await api.post(`/admin/payments/refunds/${encodeURIComponent(refundId)}/retry`);
    return res.data;
  },

  async reconcileOrder(orderId) {
    const res = await api.post(`/admin/payments/orders/${encodeURIComponent(orderId)}/reconcile`);
    return res.data;
  },

  async getScheduleQuotas(scheduleId) {
    const res = await api.get(`/admin/schedules/${scheduleId}/quotas`);
    return res.data;
  },

  async updateScheduleQuotas(scheduleId, quotas) {
    const res = await api.put(`/admin/schedules/${scheduleId}/quotas`, { quotas });
    return res.data;
  },

  async prepareScheduleChart(scheduleId) {
    const res = await api.post(`/admin/schedules/${scheduleId}/chart-prepare`);
    return res.data;
  },
};
