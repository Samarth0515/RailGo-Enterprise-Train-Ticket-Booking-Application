import React, { useState, useEffect } from 'react';
import { useNavigate, useSearchParams, useLocation } from 'react-router-dom';
import { useAuth } from '../context/AuthContext';
import { userService } from '../services/userService';
import { authService } from '../services/authService';
import { Button } from '../components/common/Button';
import { Badge } from '../components/common/Badge';
import {
  User,
  Bell,
  Lock,
  Check,
  Users,
  Trash2,
  Edit3,
  CheckCheck,
  ShieldAlert,
  MailCheck,
  LogOut,
} from 'lucide-react';

export const ProfilePage = () => {
  const { user, setUser, logoutAll } = useAuth();
  const navigate = useNavigate();
  const [searchParams, setSearchParams] = useSearchParams();
  const location = useLocation();

  const resolveInitialTab = () => {
    const paramTab = (searchParams.get('tab') || '').toUpperCase();
    if (['PROFILE', 'TRAVELERS', 'NOTIFICATIONS', 'PASSWORD'].includes(paramTab)) {
      return paramTab;
    }
    if (location.hash === '#notifications') return 'NOTIFICATIONS';
    return 'PROFILE';
  };

  const [activeTab, setActiveTab] = useState(resolveInitialTab);
  const [profileData, setProfileData] = useState({
    name: user?.name || '',
    mobile: user?.mobile || '',
    dateOfBirth: '',
    gender: 'Male',
    address: '',
    emailVerified: Boolean(user?.emailVerified),
    emailVerifiedAt: null,
    notifyEmailOptIn: false,
    notifySmsOptIn: false,
  });

  const [notifications, setNotifications] = useState([]);
  const [unreadOnlyFilter, setUnreadOnlyFilter] = useState(false);

  const [savedTravelers, setSavedTravelers] = useState([]);
  const [editingTravelerId, setEditingTravelerId] = useState(null);
  const [travelerForm, setTravelerForm] = useState({
    fullName: '',
    age: 28,
    gender: 'MALE',
    seatPreference: '',
    consentGiven: false,
  });
  const [travelerError, setTravelerError] = useState('');
  const [savingTraveler, setSavingTraveler] = useState(false);

  const [loadingProfile, setLoadingProfile] = useState(true);
  const [saving, setSaving] = useState(false);
  const [successMessage, setSuccessMessage] = useState('');
  const [profileError, setProfileError] = useState('');
  const [verifyNotice, setVerifyNotice] = useState('');

  const [passwordData, setPasswordData] = useState({
    currentPassword: '',
    newPassword: '',
    confirmPassword: '',
  });
  const [passwordError, setPasswordError] = useState('');
  const [passwordSuccess, setPasswordSuccess] = useState('');

  useEffect(() => {
    setActiveTab(resolveInitialTab());
  }, [searchParams, location.hash]);

  const selectTab = (tab) => {
    setActiveTab(tab);
    setSearchParams({ tab: tab.toLowerCase() });
  };

  useEffect(() => {
    setLoadingProfile(true);
    Promise.all([
      userService.getProfile().then((res) => {
        setProfileData({
          name: res.name || '',
          mobile: res.mobile || '',
          dateOfBirth: res.dateOfBirth || '',
          gender: res.gender || 'Male',
          address: res.address || '',
          emailVerified: Boolean(res.emailVerified),
          emailVerifiedAt: res.emailVerifiedAt || null,
          notifyEmailOptIn: Boolean(res.notifyEmailOptIn),
          notifySmsOptIn: Boolean(res.notifySmsOptIn),
        });
      }),
      userService.getNotifications().then((data) => setNotifications(data || [])),
      userService.getSavedTravelers().then((data) => setSavedTravelers(data || [])),
    ])
      .catch((err) => console.error('Error loading profile:', err))
      .finally(() => setLoadingProfile(false));
  }, [user?.id]);

  const handleProfileSubmit = async (e) => {
    e.preventDefault();
    setSaving(true);
    setSuccessMessage('');
    setProfileError('');
    try {
      const payload = {
        name: profileData.name,
        mobile: profileData.mobile,
        dateOfBirth: profileData.dateOfBirth || null,
        gender: profileData.gender,
        address: profileData.address,
        notifyEmailOptIn: profileData.notifyEmailOptIn,
        notifySmsOptIn: profileData.notifySmsOptIn,
      };
      const res = await userService.updateProfile(payload);
      setProfileData((prev) => ({
        ...prev,
        name: res.name || prev.name,
        mobile: res.mobile || prev.mobile,
        dateOfBirth: res.dateOfBirth || '',
        gender: res.gender || prev.gender,
        address: res.address || '',
        emailVerified: Boolean(res.emailVerified),
        emailVerifiedAt: res.emailVerifiedAt || null,
        notifyEmailOptIn: Boolean(res.notifyEmailOptIn),
        notifySmsOptIn: Boolean(res.notifySmsOptIn),
      }));
      setUser((prev) => ({
        ...prev,
        name: res.name,
        mobile: res.mobile,
        emailVerified: Boolean(res.emailVerified),
      }));
      setSuccessMessage('Profile and notification preferences saved.');
      setTimeout(() => setSuccessMessage(''), 4000);
    } catch (err) {
      setProfileError(err.response?.data?.message || 'Failed to update profile.');
    } finally {
      setSaving(false);
    }
  };

  const handleRequestEmailVerification = async () => {
    setVerifyNotice('');
    try {
      const res = await authService.requestEmailVerification();
      setVerifyNotice(res.message || 'Verification instructions issued.');
    } catch (err) {
      setVerifyNotice(err.response?.data?.message || 'Could not request verification.');
    }
  };

  const handleTravelerSubmit = async (e) => {
    e.preventDefault();
    setTravelerError('');
    if (!travelerForm.consentGiven) {
      setTravelerError('Consent confirmation is required before storing a traveler profile.');
      return;
    }
    setSavingTraveler(true);
    try {
      const payload = {
        fullName: travelerForm.fullName,
        age: Number(travelerForm.age),
        gender: travelerForm.gender,
        seatPreference: travelerForm.seatPreference || null,
        consentGiven: true,
      };
      if (editingTravelerId) {
        const updated = await userService.updateSavedTraveler(editingTravelerId, payload);
        setSavedTravelers((prev) => prev.map((t) => (t.id === updated.id ? updated : t)));
      } else {
        const created = await userService.createSavedTraveler(payload);
        setSavedTravelers((prev) => [created, ...prev]);
      }
      setEditingTravelerId(null);
      setTravelerForm({
        fullName: '',
        age: 28,
        gender: 'MALE',
        seatPreference: '',
        consentGiven: false,
      });
    } catch (err) {
      setTravelerError(err.response?.data?.message || 'Could not save traveler profile.');
    } finally {
      setSavingTraveler(false);
    }
  };

  const handleEditTraveler = (t) => {
    setEditingTravelerId(t.id);
    setTravelerForm({
      fullName: t.fullName,
      age: t.age,
      gender: t.gender,
      seatPreference: t.seatPreference || '',
      consentGiven: Boolean(t.consentGiven),
    });
    setTravelerError('');
  };

  const handleDeleteTraveler = async (id) => {
    try {
      await userService.deleteSavedTraveler(id);
      setSavedTravelers((prev) => prev.filter((t) => t.id !== id));
      if (editingTravelerId === id) {
        setEditingTravelerId(null);
      }
    } catch (err) {
      setTravelerError(err.response?.data?.message || 'Failed to delete traveler.');
    }
  };

  const handlePasswordSubmit = async (e) => {
    e.preventDefault();
    setPasswordError('');
    setPasswordSuccess('');
    if (passwordData.newPassword !== passwordData.confirmPassword) {
      setPasswordError('New passwords do not match');
      return;
    }

    try {
      await userService.changePassword({
        currentPassword: passwordData.currentPassword,
        newPassword: passwordData.newPassword,
      });
      setPasswordSuccess('Password changed and prior sessions revoked.');
      setPasswordData({ currentPassword: '', newPassword: '', confirmPassword: '' });
    } catch (err) {
      setPasswordError(err.response?.data?.message || 'Current password incorrect');
    }
  };

  const handleLogoutAllDevices = async () => {
    await logoutAll();
    navigate('/login');
  };

  const handleMarkRead = async (id) => {
    try {
      await userService.markNotificationRead(id);
      setNotifications((prev) =>
        prev.map((n) => (n.id === id ? { ...n, isRead: true } : n))
      );
    } catch (err) {
      console.error(err);
    }
  };

  const handleMarkAllRead = async () => {
    try {
      await userService.markAllNotificationsRead();
      setNotifications((prev) => prev.map((n) => ({ ...n, isRead: true })));
    } catch (err) {
      console.error(err);
    }
  };

  const displayedNotifications = unreadOnlyFilter
    ? notifications.filter((n) => !n.isRead)
    : notifications;
  const unreadCount = notifications.filter((n) => !n.isRead).length;

  return (
    <div className="max-w-5xl mx-auto px-4 sm:px-6 lg:px-8 py-10 space-y-8">
      <div>
        <h1 className="text-2xl font-black text-slate-900 tracking-tight">Account, Travelers & Notifications</h1>
        <p className="text-xs sm:text-sm text-slate-500 mt-1">
          Manage your profile, saved travelers, notification preferences, inbox, and session security.
        </p>
      </div>

      <div className="grid grid-cols-1 md:grid-cols-12 gap-8 items-start">
        {/* Left Navigation Card */}
        <div className="md:col-span-4 bg-white rounded-3xl border border-slate-200/90 p-6 shadow-subtle space-y-4">
          <div className="flex items-center gap-3 pb-4 border-b border-slate-100">
            <div className="w-12 h-12 rounded-full bg-blue-600 text-white font-extrabold text-lg flex items-center justify-center">
              {profileData.name ? profileData.name.charAt(0).toUpperCase() : 'U'}
            </div>
            <div className="min-w-0">
              <h3 className="text-sm font-bold text-slate-900 truncate">{profileData.name}</h3>
              <p className="text-xs text-slate-400 truncate">{user?.email}</p>
              <div className="flex flex-wrap gap-1.5 mt-1">
                <Badge variant="info" size="sm">
                  {user?.role === 'ROLE_ADMIN' ? 'Admin' : 'Passenger'}
                </Badge>
                <Badge variant={profileData.emailVerified ? 'success' : 'warning'} size="sm">
                  {profileData.emailVerified ? 'Email Verified' : 'Unverified'}
                </Badge>
              </div>
            </div>
          </div>

          <div className="space-y-1">
            <button
              type="button"
              onClick={() => selectTab('PROFILE')}
              className={`w-full flex items-center gap-3 px-3.5 py-2.5 rounded-xl text-xs font-bold transition-all ${
                activeTab === 'PROFILE'
                  ? 'bg-blue-600 text-white shadow-xs'
                  : 'text-slate-600 hover:bg-slate-50'
              }`}
            >
              <User className="w-4 h-4" />
              <span>Personal & Opt-In Preferences</span>
            </button>

            <button
              type="button"
              onClick={() => selectTab('TRAVELERS')}
              className={`w-full flex items-center justify-between px-3.5 py-2.5 rounded-xl text-xs font-bold transition-all ${
                activeTab === 'TRAVELERS'
                  ? 'bg-blue-600 text-white shadow-xs'
                  : 'text-slate-600 hover:bg-slate-50'
              }`}
            >
              <div className="flex items-center gap-3">
                <Users className="w-4 h-4" />
                <span>Saved Travelers</span>
              </div>
              {savedTravelers.length > 0 && (
                <span className="text-[10px] font-black px-1.5 py-0.5 rounded-full bg-slate-100 text-slate-700">
                  {savedTravelers.length}
                </span>
              )}
            </button>

            <button
              type="button"
              onClick={() => selectTab('NOTIFICATIONS')}
              className={`w-full flex items-center justify-between px-3.5 py-2.5 rounded-xl text-xs font-bold transition-all ${
                activeTab === 'NOTIFICATIONS'
                  ? 'bg-blue-600 text-white shadow-xs'
                  : 'text-slate-600 hover:bg-slate-50'
              }`}
            >
              <div className="flex items-center gap-3">
                <Bell className="w-4 h-4" />
                <span>Notification Inbox</span>
              </div>
              {unreadCount > 0 && (
                <span className="bg-rose-500 text-white text-[10px] font-black px-1.5 py-0.5 rounded-full">
                  {unreadCount}
                </span>
              )}
            </button>

            <button
              type="button"
              onClick={() => selectTab('PASSWORD')}
              className={`w-full flex items-center gap-3 px-3.5 py-2.5 rounded-xl text-xs font-bold transition-all ${
                activeTab === 'PASSWORD'
                  ? 'bg-blue-600 text-white shadow-xs'
                  : 'text-slate-600 hover:bg-slate-50'
              }`}
            >
              <Lock className="w-4 h-4" />
              <span>Security & Sessions</span>
            </button>
          </div>
        </div>

        {/* Right Tab Content */}
        <div className="md:col-span-8 bg-white rounded-3xl border border-slate-200/90 p-6 sm:p-8 shadow-subtle">
          {loadingProfile ? (
            <p className="text-xs font-semibold text-slate-400 animate-pulse py-6">Loading profile...</p>
          ) : activeTab === 'PROFILE' && (
            <form onSubmit={handleProfileSubmit} className="space-y-5">
              <div className="pb-4 border-b border-slate-100 flex flex-wrap items-center justify-between gap-3">
                <div>
                  <h3 className="text-base font-bold text-slate-900">Personal Information & Alerts</h3>
                  <p className="text-xs text-slate-500 mt-0.5">Configure profile details and opt-in external delivery channels.</p>
                </div>
                {!profileData.emailVerified && (
                  <button
                    type="button"
                    onClick={handleRequestEmailVerification}
                    className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-xl text-xs font-bold bg-amber-50 border border-amber-200 text-amber-800 hover:bg-amber-100 transition-colors"
                  >
                    <MailCheck className="w-3.5 h-3.5" />
                    <span>Verify Email</span>
                  </button>
                )}
              </div>

              {verifyNotice && (
                <div className="p-3 bg-blue-50 border border-blue-200 text-blue-800 rounded-xl text-xs font-semibold">
                  {verifyNotice}
                </div>
              )}

              {successMessage && (
                <div className="p-3 bg-emerald-50 border border-emerald-200 text-emerald-800 rounded-xl text-xs font-semibold flex items-center gap-2">
                  <Check className="w-4 h-4 text-emerald-600" />
                  <span>{successMessage}</span>
                </div>
              )}

              {profileError && (
                <div className="p-3 bg-rose-50 border border-rose-200 text-rose-800 rounded-xl text-xs font-semibold">
                  {profileError}
                </div>
              )}

              <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
                <div>
                  <label className="block text-xs font-bold text-slate-700 mb-1">Full Name</label>
                  <input
                    type="text"
                    required
                    minLength={2}
                    maxLength={120}
                    value={profileData.name}
                    onChange={(e) => setProfileData({ ...profileData, name: e.target.value })}
                    className="w-full px-3.5 py-2.5 rounded-xl border border-slate-200 text-xs font-semibold focus:ring-2 focus:ring-blue-500 focus:outline-none"
                  />
                </div>

                <div>
                  <label className="block text-xs font-bold text-slate-700 mb-1">Mobile Number</label>
                  <input
                    type="tel"
                    required
                    value={profileData.mobile}
                    onChange={(e) => setProfileData({ ...profileData, mobile: e.target.value })}
                    className="w-full px-3.5 py-2.5 rounded-xl border border-slate-200 text-xs font-semibold focus:ring-2 focus:ring-blue-500 focus:outline-none"
                  />
                </div>

                <div>
                  <label className="block text-xs font-bold text-slate-700 mb-1">Date of Birth</label>
                  <input
                    type="date"
                    value={profileData.dateOfBirth || ''}
                    onChange={(e) => setProfileData({ ...profileData, dateOfBirth: e.target.value })}
                    className="w-full px-3.5 py-2.5 rounded-xl border border-slate-200 text-xs font-semibold focus:ring-2 focus:ring-blue-500 focus:outline-none"
                  />
                </div>

                <div>
                  <label className="block text-xs font-bold text-slate-700 mb-1">Gender</label>
                  <select
                    value={profileData.gender}
                    onChange={(e) => setProfileData({ ...profileData, gender: e.target.value })}
                    className="w-full px-3 py-2.5 rounded-xl border border-slate-200 text-xs font-semibold focus:ring-2 focus:ring-blue-500 focus:outline-none cursor-pointer"
                  >
                    <option value="Male">Male</option>
                    <option value="Female">Female</option>
                    <option value="Other">Other</option>
                  </select>
                </div>
              </div>

              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">Residential Address</label>
                <textarea
                  rows="2"
                  maxLength={255}
                  value={profileData.address || ''}
                  onChange={(e) => setProfileData({ ...profileData, address: e.target.value })}
                  placeholder="Street, City, State, PIN Code"
                  className="w-full px-3.5 py-2.5 rounded-xl border border-slate-200 text-xs font-semibold focus:ring-2 focus:ring-blue-500 focus:outline-none"
                />
              </div>

              {/* Opt-in Channel Preferences */}
              <div className="p-4 rounded-2xl bg-slate-50 border border-slate-200/80 space-y-2.5 text-xs">
                <p className="font-bold text-slate-800">Notification Channel Preferences (Opt-In Only)</p>
                <p className="text-[11px] text-slate-500">
                  In-app inbox alerts are always recorded. Email and SMS adapters only dispatch when explicitly opted in below and enabled in server configuration.
                </p>
                <label className="flex items-center gap-2.5 cursor-pointer pt-1">
                  <input
                    type="checkbox"
                    checked={profileData.notifyEmailOptIn}
                    onChange={(e) => setProfileData((prev) => ({ ...prev, notifyEmailOptIn: e.target.checked }))}
                  />
                  <span className="font-semibold text-slate-700">Allow transactional email updates (booking confirmations, promotions, refunds)</span>
                </label>
                <label className="flex items-center gap-2.5 cursor-pointer">
                  <input
                    type="checkbox"
                    checked={profileData.notifySmsOptIn}
                    onChange={(e) => setProfileData((prev) => ({ ...prev, notifySmsOptIn: e.target.checked }))}
                  />
                  <span className="font-semibold text-slate-700">Allow transactional SMS alerts (chart preparation &amp; PNR status)</span>
                </label>
              </div>

              <div className="pt-2">
                <Button type="submit" loading={saving} variant="primary" size="md">
                  Save Changes
                </Button>
              </div>
            </form>
          )}

          {activeTab === 'TRAVELERS' && (
            <div className="space-y-6">
              <div className="pb-4 border-b border-slate-100">
                <h3 className="text-base font-bold text-slate-900">Saved Traveler Profiles</h3>
                <p className="text-xs text-slate-500 mt-0.5">
                  Data minimization policy: only full name, age, gender, and optional berth preference are stored. No Aadhaar, PAN, or passport IDs are collected.
                </p>
              </div>

              <form onSubmit={handleTravelerSubmit} className="p-4 rounded-2xl bg-slate-50 border border-slate-200/80 space-y-4">
                <h4 className="text-xs font-bold uppercase tracking-wider text-slate-600">
                  {editingTravelerId ? 'Edit Saved Traveler' : 'Add Saved Traveler'}
                </h4>

                {travelerError && (
                  <div className="p-3 bg-rose-50 border border-rose-200 text-rose-800 rounded-xl text-xs font-semibold">
                    {travelerError}
                  </div>
                )}

                <div className="grid grid-cols-1 sm:grid-cols-12 gap-3">
                  <div className="sm:col-span-5">
                    <label className="block text-[11px] font-bold text-slate-500 mb-1">Full Name</label>
                    <input
                      type="text"
                      required
                      minLength={2}
                      maxLength={120}
                      value={travelerForm.fullName}
                      onChange={(e) => setTravelerForm({ ...travelerForm, fullName: e.target.value })}
                      placeholder="e.g. Ananya Sharma"
                      className="w-full px-3 py-2 rounded-xl border border-slate-200 bg-white text-xs font-semibold"
                    />
                  </div>
                  <div className="sm:col-span-2">
                    <label className="block text-[11px] font-bold text-slate-500 mb-1">Age</label>
                    <input
                      type="number"
                      required
                      min={1}
                      max={120}
                      value={travelerForm.age}
                      onChange={(e) => setTravelerForm({ ...travelerForm, age: Number(e.target.value) })}
                      className="w-full px-3 py-2 rounded-xl border border-slate-200 bg-white text-xs font-semibold"
                    />
                  </div>
                  <div className="sm:col-span-2">
                    <label className="block text-[11px] font-bold text-slate-500 mb-1">Gender</label>
                    <select
                      value={travelerForm.gender}
                      onChange={(e) => setTravelerForm({ ...travelerForm, gender: e.target.value })}
                      className="w-full px-2.5 py-2 rounded-xl border border-slate-200 bg-white text-xs font-semibold"
                    >
                      <option value="MALE">Male</option>
                      <option value="FEMALE">Female</option>
                      <option value="OTHER">Other</option>
                    </select>
                  </div>
                  <div className="sm:col-span-3">
                    <label className="block text-[11px] font-bold text-slate-500 mb-1">Berth Preference</label>
                    <select
                      value={travelerForm.seatPreference}
                      onChange={(e) => setTravelerForm({ ...travelerForm, seatPreference: e.target.value })}
                      className="w-full px-2.5 py-2 rounded-xl border border-slate-200 bg-white text-xs font-semibold"
                    >
                      <option value="">No Preference</option>
                      <option value="LOWER">Lower</option>
                      <option value="MIDDLE">Middle</option>
                      <option value="UPPER">Upper</option>
                      <option value="SIDE_LOWER">Side Lower</option>
                      <option value="SIDE_UPPER">Side Upper</option>
                      <option value="WINDOW">Window</option>
                    </select>
                  </div>
                </div>

                <label className="flex items-start gap-2 text-xs text-slate-700 cursor-pointer">
                  <input
                    type="checkbox"
                    checked={travelerForm.consentGiven}
                    onChange={(e) => setTravelerForm({ ...travelerForm, consentGiven: e.target.checked })}
                    className="mt-0.5"
                  />
                  <span>
                    I consent to RailGo storing this minimal traveler profile strictly for prefilling my future ticket bookings. You may edit or delete it anytime.
                  </span>
                </label>

                <div className="flex items-center gap-2">
                  <Button type="submit" loading={savingTraveler} variant="primary" size="sm" className="rounded-xl">
                    {editingTravelerId ? 'Update Traveler' : 'Save Traveler'}
                  </Button>
                  {editingTravelerId && (
                    <Button
                      type="button"
                      variant="ghost"
                      size="sm"
                      onClick={() => {
                        setEditingTravelerId(null);
                        setTravelerForm({ fullName: '', age: 28, gender: 'MALE', seatPreference: '', consentGiven: false });
                      }}
                    >
                      Cancel Edit
                    </Button>
                  )}
                </div>
              </form>

              {savedTravelers.length === 0 ? (
                <p className="text-xs text-slate-400 text-center py-4">No saved travelers yet.</p>
              ) : (
                <div className="space-y-2.5">
                  {savedTravelers.map((t) => (
                    <div
                      key={t.id}
                      className="flex flex-wrap items-center justify-between gap-3 p-3.5 rounded-2xl border border-slate-200 bg-white text-xs"
                    >
                      <div>
                        <p className="font-bold text-slate-900">{t.fullName}</p>
                        <p className="text-slate-500">
                          {t.age} yrs • {t.gender} {t.seatPreference ? `• Prefers ${t.seatPreference}` : '• No berth preference'}
                        </p>
                      </div>
                      <div className="flex items-center gap-2">
                        <button
                          type="button"
                          onClick={() => handleEditTraveler(t)}
                          className="inline-flex items-center gap-1 px-2.5 py-1.5 rounded-lg border border-slate-200 text-slate-700 hover:bg-slate-50 font-semibold"
                        >
                          <Edit3 className="w-3.5 h-3.5" />
                          <span>Edit</span>
                        </button>
                        <button
                          type="button"
                          onClick={() => handleDeleteTraveler(t.id)}
                          className="inline-flex items-center gap-1 px-2.5 py-1.5 rounded-lg border border-rose-200 text-rose-700 hover:bg-rose-50 font-semibold"
                        >
                          <Trash2 className="w-3.5 h-3.5" />
                          <span>Delete</span>
                        </button>
                      </div>
                    </div>
                  ))}
                </div>
              )}
            </div>
          )}

          {activeTab === 'NOTIFICATIONS' && (
            <div className="space-y-4">
              <div className="pb-4 border-b border-slate-100 flex flex-wrap items-center justify-between gap-3">
                <div>
                  <h3 className="text-base font-bold text-slate-900">Notifications Inbox</h3>
                  <p className="text-xs text-slate-500 mt-0.5">Booking confirmations, queue promotions, chart finalization, and refunds.</p>
                </div>
                <div className="flex items-center gap-2">
                  <button
                    type="button"
                    onClick={() => setUnreadOnlyFilter((prev) => !prev)}
                    className={`px-3 py-1.5 rounded-xl text-xs font-bold border ${
                      unreadOnlyFilter
                        ? 'bg-blue-600 text-white border-blue-600'
                        : 'bg-white text-slate-600 border-slate-200 hover:bg-slate-50'
                    }`}
                  >
                    {unreadOnlyFilter ? 'Unread Only' : 'All Alerts'}
                  </button>
                  {unreadCount > 0 && (
                    <button
                      type="button"
                      onClick={handleMarkAllRead}
                      className="inline-flex items-center gap-1 px-3 py-1.5 rounded-xl text-xs font-bold bg-slate-100 hover:bg-slate-200 text-slate-700"
                    >
                      <CheckCheck className="w-3.5 h-3.5" />
                      <span>Mark All Read</span>
                    </button>
                  )}
                </div>
              </div>

              {displayedNotifications.length === 0 ? (
                <p className="text-xs text-slate-400 py-6 text-center">No notifications match this filter.</p>
              ) : (
                <div className="space-y-3">
                  {displayedNotifications.map((n) => (
                    <div
                      key={n.id}
                      className={`p-4 rounded-2xl border text-xs transition-colors flex items-start justify-between gap-4 ${
                        n.isRead ? 'bg-slate-50 border-slate-200/60' : 'bg-blue-50/50 border-blue-200'
                      }`}
                    >
                      <div>
                        <div className="flex items-center gap-2">
                          <span className="text-[10px] font-black uppercase px-1.5 py-0.5 rounded bg-slate-200/70 text-slate-700">
                            {n.type}
                          </span>
                          <p className="font-bold text-slate-900">{n.title}</p>
                        </div>
                        <p className="text-slate-600 mt-1 leading-relaxed">{n.message}</p>
                        <span className="text-[10px] text-slate-400 mt-2 block">
                          {new Date(n.createdAt).toLocaleString()}
                        </span>
                      </div>

                      {!n.isRead && (
                        <button
                          type="button"
                          onClick={() => handleMarkRead(n.id)}
                          className="text-[11px] font-bold text-blue-600 hover:text-blue-800 bg-white border border-blue-200 px-2.5 py-1 rounded-lg shrink-0"
                        >
                          Mark Read
                        </button>
                      )}
                    </div>
                  ))}
                </div>
              )}
            </div>
          )}

          {activeTab === 'PASSWORD' && (
            <div className="space-y-8">
              <form onSubmit={handlePasswordSubmit} className="space-y-4">
                <div className="pb-4 border-b border-slate-100">
                  <h3 className="text-base font-bold text-slate-900">Change Password</h3>
                  <p className="text-xs text-slate-500 mt-0.5">Updating your password revokes all existing sessions across devices.</p>
                </div>

                {passwordSuccess && (
                  <div className="p-3 bg-emerald-50 border border-emerald-200 text-emerald-800 rounded-xl text-xs font-semibold">
                    {passwordSuccess}
                  </div>
                )}

                {passwordError && (
                  <div className="p-3 bg-rose-50 border border-rose-200 text-rose-800 rounded-xl text-xs font-semibold">
                    {passwordError}
                  </div>
                )}

                <div>
                  <label className="block text-xs font-bold text-slate-700 mb-1">Current Password</label>
                  <input
                    type="password"
                    required
                    value={passwordData.currentPassword}
                    onChange={(e) => setPasswordData({ ...passwordData, currentPassword: e.target.value })}
                    className="w-full px-3.5 py-2.5 rounded-xl border border-slate-200 text-xs focus:ring-2 focus:ring-blue-500 focus:outline-none"
                  />
                </div>

                <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
                  <div>
                    <label className="block text-xs font-bold text-slate-700 mb-1">New Password</label>
                    <input
                      type="password"
                      required
                      minLength={6}
                      value={passwordData.newPassword}
                      onChange={(e) => setPasswordData({ ...passwordData, newPassword: e.target.value })}
                      className="w-full px-3.5 py-2.5 rounded-xl border border-slate-200 text-xs focus:ring-2 focus:ring-blue-500 focus:outline-none"
                    />
                  </div>
                  <div>
                    <label className="block text-xs font-bold text-slate-700 mb-1">Confirm New Password</label>
                    <input
                      type="password"
                      required
                      minLength={6}
                      value={passwordData.confirmPassword}
                      onChange={(e) => setPasswordData({ ...passwordData, confirmPassword: e.target.value })}
                      className="w-full px-3.5 py-2.5 rounded-xl border border-slate-200 text-xs focus:ring-2 focus:ring-blue-500 focus:outline-none"
                    />
                  </div>
                </div>

                <div className="pt-2">
                  <Button type="submit" variant="primary" size="md">
                    Update Password
                  </Button>
                </div>
              </form>

              <div className="p-4 rounded-2xl bg-rose-50/70 border border-rose-200/80 flex flex-wrap items-center justify-between gap-4">
                <div className="flex items-start gap-3 text-xs">
                  <ShieldAlert className="w-5 h-5 text-rose-600 shrink-0 mt-0.5" />
                  <div>
                    <p className="font-bold text-rose-900">Sign Out of All Devices</p>
                    <p className="text-rose-700 mt-0.5">
                      Increments your token version and revokes every active refresh session across all browsers.
                    </p>
                  </div>
                </div>
                <Button
                  type="button"
                  onClick={handleLogoutAllDevices}
                  variant="danger"
                  size="sm"
                  icon={LogOut}
                  className="rounded-xl"
                >
                  Revoke All Sessions
                </Button>
              </div>
            </div>
          )}
        </div>
      </div>
    </div>
  );
};
