import api, { ensureCsrfToken } from '../utils/api';
import {
  AUTH_EVENT_KEY,
  setAccessToken,
  clearAccessToken,
  purgeLegacyBrowserStorage,
  purgeAllBookingDrafts,
} from '../utils/tokenStore';

const sanitizeUser = (data) => {
  if (!data) return null;
  const { token, refreshToken, ...userInfo } = data;
  return userInfo;
};

const broadcastAuthEvent = (type, userId = null) => {
  try {
    localStorage.setItem(
      AUTH_EVENT_KEY,
      JSON.stringify({ type, userId, ts: Date.now() })
    );
  } catch {
    // Ignore storage errors
  }
};

export const authService = {
  async login(email, password) {
    purgeLegacyBrowserStorage();
    purgeAllBookingDrafts();
    const res = await api.post('/auth/login', { email, password });
    setAccessToken(res.data?.token || null);
    const user = sanitizeUser(res.data);
    broadcastAuthEvent('LOGIN', user?.id ?? null);
    return user;
  },

  async register(data) {
    purgeLegacyBrowserStorage();
    purgeAllBookingDrafts();
    const res = await api.post('/auth/register', data);
    setAccessToken(res.data?.token || null);
    const user = sanitizeUser(res.data);
    broadcastAuthEvent('LOGIN', user?.id ?? null);
    return user;
  },

  async refreshSession() {
    try {
      await ensureCsrfToken();
      const res = await api.post('/auth/refresh', {});
      setAccessToken(res.data?.token || null);
      return sanitizeUser(res.data);
    } catch {
      clearAccessToken();
      return null;
    }
  },

  async getCurrentUser() {
    const res = await api.get('/auth/me');
    return sanitizeUser(res.data);
  },

  async logout() {
    try {
      await ensureCsrfToken();
      await api.post('/auth/logout', {});
    } catch {
      // Proceed with local cleanup even if server session already expired
    } finally {
      clearAccessToken();
      purgeLegacyBrowserStorage();
      purgeAllBookingDrafts();
      broadcastAuthEvent('LOGOUT', null);
    }
  },

  async logoutAll() {
    try {
      await ensureCsrfToken();
      await api.post('/auth/logout-all', {});
    } finally {
      clearAccessToken();
      purgeLegacyBrowserStorage();
      purgeAllBookingDrafts();
      broadcastAuthEvent('LOGOUT', null);
    }
  },

  async forgotPassword(email) {
    const res = await api.post('/auth/forgot-password', { email });
    return res.data;
  },

  async resetPassword(token, newPassword) {
    const res = await api.post('/auth/reset-password', { token, newPassword });
    return res.data;
  },

  async requestEmailVerification() {
    const res = await api.post('/auth/request-email-verification', {});
    return res.data;
  },

  async verifyEmail(token) {
    const res = await api.post('/auth/verify-email', { token });
    return res.data;
  },
};
