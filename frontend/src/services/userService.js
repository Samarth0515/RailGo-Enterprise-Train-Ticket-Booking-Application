import api from '../utils/api';

export const userService = {
  async getProfile() {
    const res = await api.get('/users/profile');
    return res.data;
  },

  async updateProfile(payload) {
    const res = await api.put('/users/profile', payload);
    return res.data;
  },

  async changePassword(payload) {
    const res = await api.post('/users/change-password', payload);
    return res.data;
  },

  async getNotifications(unreadOnly = false) {
    const res = await api.get('/users/notifications', {
      params: unreadOnly ? { unreadOnly: true } : {},
    });
    return res.data || [];
  },

  async markNotificationRead(id) {
    await api.put(`/users/notifications/${id}/read`);
    window.dispatchEvent(new Event('railgo:notifications-updated'));
  },

  async markAllNotificationsRead() {
    const res = await api.put('/users/notifications/read-all');
    window.dispatchEvent(new Event('railgo:notifications-updated'));
    return res.data;
  },

  async getUnreadNotificationCount() {
    const res = await api.get('/users/notifications/unread-count');
    return res.data?.unreadCount || 0;
  },

  async getSavedTravelers() {
    const res = await api.get('/users/travelers');
    return res.data || [];
  },

  async createSavedTraveler(payload) {
    const res = await api.post('/users/travelers', payload);
    return res.data;
  },

  async updateSavedTraveler(id, payload) {
    const res = await api.put(`/users/travelers/${id}`, payload);
    return res.data;
  },

  async deleteSavedTraveler(id) {
    await api.delete(`/users/travelers/${id}`);
  },
};
