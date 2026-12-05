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

  async getAllTrains() {
    const res = await api.get('/admin/trains');
    return res.data;
  },

  async updateTrainStatus(id, status) {
    const res = await api.put(`/admin/trains/${id}/status?status=${status}`);
    return res.data;
  },

  async getAllUsers() {
    const res = await api.get('/admin/users');
    return res.data;
  },
};
