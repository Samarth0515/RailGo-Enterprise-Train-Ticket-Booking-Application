import axios from 'axios';
import {
  getAccessToken,
  setAccessToken,
  clearAccessToken,
  purgeLegacyBrowserStorage,
  purgeAllBookingDrafts,
} from './tokenStore';

const baseURL = import.meta.env.VITE_API_BASE_URL || '/api';

const api = axios.create({
  baseURL,
  withCredentials: true,
  headers: {
    'Content-Type': 'application/json',
  },
});

let unauthorizedHandler = null;
let refreshPromise = null;

export const registerUnauthorizedHandler = (handler) => {
  unauthorizedHandler = handler;
};

export const getCookieValue = (name) => {
  const escaped = name.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  const match = document.cookie.match(new RegExp(`(?:^|; )${escaped}=([^;]*)`));
  return match ? decodeURIComponent(match[1]) : null;
};

export const ensureCsrfToken = async () => {
  let token = getCookieValue('XSRF-TOKEN');
  if (!token) {
    await axios.get(`${baseURL}/auth/csrf`, { withCredentials: true });
    token = getCookieValue('XSRF-TOKEN');
  }
  return token;
};

const performSilentRefresh = async () => {
  if (!refreshPromise) {
    refreshPromise = (async () => {
      const csrfToken = await ensureCsrfToken();
      const res = await axios.post(
        `${baseURL}/auth/refresh`,
        {},
        {
          withCredentials: true,
          headers: csrfToken ? { 'X-XSRF-TOKEN': csrfToken } : {},
        }
      );
      if (res.data?.token) {
        setAccessToken(res.data.token);
      }
      return res.data;
    })().finally(() => {
      refreshPromise = null;
    });
  }
  return refreshPromise;
};

api.interceptors.request.use(
  (config) => {
    const token = getAccessToken();
    if (token) {
      config.headers.Authorization = `Bearer ${token}`;
    }
    const method = (config.method || 'get').toUpperCase();
    if (!['GET', 'HEAD', 'OPTIONS'].includes(method)) {
      const xsrf = getCookieValue('XSRF-TOKEN');
      if (xsrf) {
        config.headers['X-XSRF-TOKEN'] = xsrf;
      }
    }
    return config;
  },
  (error) => Promise.reject(error)
);

api.interceptors.response.use(
  (response) => response,
  async (error) => {
    const originalRequest = error.config;
    const status = error.response?.status;
    const url = originalRequest?.url || '';

    const isAuthMutation =
      url.includes('/auth/login') ||
      url.includes('/auth/register') ||
      url.includes('/auth/refresh') ||
      url.includes('/auth/logout');

    if (status === 401 && originalRequest && !originalRequest._retry && !isAuthMutation) {
      originalRequest._retry = true;
      try {
        const refreshed = await performSilentRefresh();
        if (refreshed?.token) {
          originalRequest.headers.Authorization = `Bearer ${refreshed.token}`;
          return api(originalRequest);
        }
      } catch {
        clearAccessToken();
        purgeLegacyBrowserStorage();
        purgeAllBookingDrafts();
        if (unauthorizedHandler) {
          unauthorizedHandler();
        }
        if (
          !window.location.pathname.includes('/login') &&
          !window.location.pathname.includes('/register')
        ) {
          window.location.href = '/login?expired=true';
        }
      }
    }
    return Promise.reject(error);
  }
);

export default api;
