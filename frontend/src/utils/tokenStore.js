let inMemoryAccessToken = null;

export const LEGACY_BOOKING_KEY = 'railgo_booking_state';
export const BOOKING_KEY_PREFIX = 'railgo_booking_state_';
export const AUTH_EVENT_KEY = 'railgo_auth_event';

export const getAccessToken = () => inMemoryAccessToken;

export const setAccessToken = (token) => {
  inMemoryAccessToken = token || null;
};

export const clearAccessToken = () => {
  inMemoryAccessToken = null;
};

export const purgeLegacyBrowserStorage = () => {
  try {
    localStorage.removeItem('railgo_token');
    localStorage.removeItem('railgo_user');
    localStorage.removeItem(LEGACY_BOOKING_KEY);
    sessionStorage.removeItem(LEGACY_BOOKING_KEY);
  } catch {
    // Ignore storage access errors
  }
};

export const purgeAllBookingDrafts = () => {
  try {
    localStorage.removeItem(LEGACY_BOOKING_KEY);
    sessionStorage.removeItem(LEGACY_BOOKING_KEY);
    const keysToRemove = [];
    for (let i = 0; i < sessionStorage.length; i += 1) {
      const key = sessionStorage.key(i);
      if (key && key.startsWith(BOOKING_KEY_PREFIX)) {
        keysToRemove.push(key);
      }
    }
    keysToRemove.forEach((k) => sessionStorage.removeItem(k));
  } catch {
    // Ignore storage access errors
  }
};
