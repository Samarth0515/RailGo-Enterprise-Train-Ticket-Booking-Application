import React, { createContext, useContext, useState, useEffect, useRef } from 'react';
import { useAuth } from './AuthContext';
import {
  BOOKING_KEY_PREFIX,
  purgeLegacyBrowserStorage,
  purgeAllBookingDrafts,
} from '../utils/tokenStore';

const BookingContext = createContext(null);

const createEmptyBookingState = (ownerUserId = null) => ({
  ownerUserId,
  train: null,
  scheduleId: null,
  fromStation: null,
  toStation: null,
  journeyDate: '',
  departureTime: '',
  arrivalTime: '',
  duration: '',
  coachType: '',
  classCode: '',
  classDisplayName: '',
  quotaCode: 'GENERAL',
  queueBooking: false,
  queueBadge: '',
  maxPassengersAllowed: 6,
  totalFarePerPassenger: 0,
  selectedSeats: [],
  holdId: null,
  holdExpiresAt: null,
  farePolicyVersion: '',
  bookingIdempotencyKey: '',
  passengers: [], // Kept in memory only, never persisted to browser storage
  contactMobile: '',
  contactEmail: '',
  baseFare: 0,
  reservationFee: 0,
  gst: 0,
  totalAmount: 0,
});

const getStorageKeyForUser = (userId) =>
  userId ? `${BOOKING_KEY_PREFIX}u_${userId}` : `${BOOKING_KEY_PREFIX}anon`;

const loadScopedDraft = (userId) => {
  purgeLegacyBrowserStorage();
  try {
    const raw = sessionStorage.getItem(getStorageKeyForUser(userId));
    if (!raw) return createEmptyBookingState(userId || null);
    const parsed = JSON.parse(raw);
    if (userId && parsed.ownerUserId && parsed.ownerUserId !== userId) {
      return createEmptyBookingState(userId);
    }
    return {
      ...createEmptyBookingState(userId || null),
      ...parsed,
      ownerUserId: userId || null,
      passengers: [], // Never restore PII from browser storage
      contactMobile: '',
      contactEmail: '',
    };
  } catch {
    return createEmptyBookingState(userId || null);
  }
};

export const BookingProvider = ({ children }) => {
  const { user, loading: authLoading } = useAuth();
  const currentUserId = user?.id ?? null;
  const previousUserIdRef = useRef(undefined);

  const [bookingState, setBookingState] = useState(() => createEmptyBookingState(null));

  useEffect(() => {
    if (authLoading) return;

    const prevUserId = previousUserIdRef.current;
    previousUserIdRef.current = currentUserId;

    if (prevUserId === undefined) {
      // Initial mount after auth resolves
      setBookingState(loadScopedDraft(currentUserId));
      return;
    }

    if (prevUserId !== currentUserId) {
      // Account login, logout, or cross-tab user switch: wipe previous session draft & PII
      if (prevUserId === null && currentUserId !== null) {
        // User signed in mid-flow from SeatSelectionPage: keep only anonymous train/seat draft if present
        const anonDraft = loadScopedDraft(null);
        purgeAllBookingDrafts();
        setBookingState({
          ...anonDraft,
          ownerUserId: currentUserId,
          passengers: [],
          contactMobile: '',
          contactEmail: '',
        });
      } else {
        purgeAllBookingDrafts();
        setBookingState(createEmptyBookingState(currentUserId));
      }
    }
  }, [currentUserId, authLoading]);

  useEffect(() => {
    if (authLoading) return;
    try {
      const { passengers, contactMobile, contactEmail, ...nonSensitiveDraft } = bookingState;
      const key = getStorageKeyForUser(currentUserId);
      if (nonSensitiveDraft.scheduleId) {
        sessionStorage.setItem(
          key,
          JSON.stringify({ ...nonSensitiveDraft, ownerUserId: currentUserId })
        );
      } else {
        sessionStorage.removeItem(key);
      }
    } catch {
      // Ignore storage errors
    }
  }, [bookingState, currentUserId, authLoading]);

  const updateBookingState = (updates) => {
    setBookingState((prev) => ({
      ...prev,
      ...updates,
      ownerUserId: currentUserId,
    }));
  };

  const clearBooking = () => {
    purgeAllBookingDrafts();
    setBookingState(createEmptyBookingState(currentUserId));
  };

  const resetSeats = () => {
    setBookingState((prev) => ({
      ...prev,
      selectedSeats: [],
      holdId: null,
      holdExpiresAt: null,
      farePolicyVersion: '',
      bookingIdempotencyKey: '',
      passengers: [],
      baseFare: 0,
      reservationFee: 0,
      gst: 0,
      totalAmount: 0,
    }));
  };

  return (
    <BookingContext.Provider
      value={{
        bookingState,
        updateBookingState,
        clearBooking,
        resetSeats,
      }}
    >
      {children}
    </BookingContext.Provider>
  );
};

export const useBooking = () => {
  const context = useContext(BookingContext);
  if (!context) {
    throw new Error('useBooking must be used within a BookingProvider');
  }
  return context;
};
