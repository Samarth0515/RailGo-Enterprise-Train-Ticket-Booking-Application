import React, { createContext, useContext, useState, useEffect, useCallback } from 'react';
import { authService } from '../services/authService';
import { registerUnauthorizedHandler } from '../utils/api';
import {
  AUTH_EVENT_KEY,
  clearAccessToken,
  purgeLegacyBrowserStorage,
  purgeAllBookingDrafts,
} from '../utils/tokenStore';

const AuthContext = createContext(null);

export const AuthProvider = ({ children }) => {
  const [user, setUser] = useState(null);
  const [loading, setLoading] = useState(true);

  const resetLocalSession = useCallback(() => {
    clearAccessToken();
    purgeLegacyBrowserStorage();
    purgeAllBookingDrafts();
    setUser(null);
  }, []);

  useEffect(() => {
    registerUnauthorizedHandler(resetLocalSession);
    return () => registerUnauthorizedHandler(null);
  }, [resetLocalSession]);

  useEffect(() => {
    let active = true;
    const initAuth = async () => {
      purgeLegacyBrowserStorage();
      const restored = await authService.refreshSession();
      if (active) {
        setUser(restored);
        setLoading(false);
      }
    };
    initAuth();
    return () => {
      active = false;
    };
  }, []);

  useEffect(() => {
    const handleStorageEvent = async (event) => {
      if (event.key !== AUTH_EVENT_KEY || !event.newValue) {
        return;
      }
      try {
        const payload = JSON.parse(event.newValue);
        if (payload.type === 'LOGOUT') {
          resetLocalSession();
        } else if (payload.type === 'LOGIN') {
          if (!user || payload.userId !== user.id) {
            clearAccessToken();
            purgeAllBookingDrafts();
            const switched = await authService.refreshSession();
            setUser(switched);
          }
        }
      } catch {
        // Ignore malformed storage payload
      }
    };

    window.addEventListener('storage', handleStorageEvent);
    return () => window.removeEventListener('storage', handleStorageEvent);
  }, [user, resetLocalSession]);

  const login = async (email, password) => {
    const nextUser = await authService.login(email, password);
    setUser(nextUser);
    return nextUser;
  };

  const register = async (userData) => {
    const nextUser = await authService.register(userData);
    setUser(nextUser);
    return nextUser;
  };

  const logout = async () => {
    setUser(null);
    await authService.logout();
  };

  const logoutAll = async () => {
    setUser(null);
    await authService.logoutAll();
  };

  const isAdmin = user?.role === 'ROLE_ADMIN';
  const isAuthenticated = !!user;

  return (
    <AuthContext.Provider
      value={{
        user,
        loading,
        isAuthenticated,
        isAdmin,
        login,
        register,
        logout,
        logoutAll,
        setUser,
      }}
    >
      {children}
    </AuthContext.Provider>
  );
};

export const useAuth = () => {
  const context = useContext(AuthContext);
  if (!context) {
    throw new Error('useAuth must be used within an AuthProvider');
  }
  return context;
};
