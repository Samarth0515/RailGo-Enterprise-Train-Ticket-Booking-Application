import api from '../utils/api';

export const trainService = {
  async searchTrains(from, to, date, coachType = '', filters = {}) {
    const params = { from, to, date };
    if (coachType) params.coachType = coachType;
    if (filters.quota) params.quota = filters.quota;
    if (filters.trainType) params.trainType = filters.trainType;
    if (filters.timeSlot) params.timeSlot = filters.timeSlot;
    if (filters.page !== undefined) params.page = filters.page;
    if (filters.size !== undefined) params.size = filters.size;
    const res = await api.get('/trains/search', { params });
    return res.data;
  },

  async getTrainDetails(id) {
    const res = await api.get(`/trains/${id}`);
    return res.data;
  },

  async getCoachSeatMap(scheduleId, fromStationId = null, toStationId = null) {
    const params = {};
    if (fromStationId != null && toStationId != null) {
      params.fromStationId = fromStationId;
      params.toStationId = toStationId;
    }
    const res = await api.get(`/trains/schedule/${scheduleId}/seats`, { params });
    return res.data;
  },

  async getStations(query = '') {
    const endpoint = query ? `/stations/search?q=${encodeURIComponent(query)}` : '/stations';
    const res = await api.get(endpoint);
    return res.data;
  },
};
