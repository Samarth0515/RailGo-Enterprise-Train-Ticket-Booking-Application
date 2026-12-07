const RECENT_SEARCHES_KEY = 'railgo_recent_searches';
const MAX_RECENT = 5;

export const getRecentSearches = () => {
  try {
    const raw = localStorage.getItem(RECENT_SEARCHES_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? parsed : [];
  } catch {
    return [];
  }
};

export const saveRecentSearch = ({ from, to, date, classCode = '', quota = 'GENERAL' }) => {
  if (!from || !to || !date) return;
  try {
    const normalized = {
      from: String(from).trim().toUpperCase(),
      to: String(to).trim().toUpperCase(),
      date: String(date).trim(),
      classCode: String(classCode || '').trim(),
      quota: String(quota || 'GENERAL').trim().toUpperCase(),
    };
    const existing = getRecentSearches().filter(
      (item) => !(item.from === normalized.from && item.to === normalized.to && item.date === normalized.date)
    );
    const updated = [normalized, ...existing].slice(0, MAX_RECENT);
    localStorage.setItem(RECENT_SEARCHES_KEY, JSON.stringify(updated));
  } catch {
    // Ignore storage quota errors
  }
};

export const clearRecentSearches = () => {
  try {
    localStorage.removeItem(RECENT_SEARCHES_KEY);
  } catch {
    // Ignore
  }
};
