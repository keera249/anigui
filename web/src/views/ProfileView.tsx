import React, { useMemo, useState } from 'react';
import { Download, ExternalLink, Globe, KeyRound, LogOut, Palette, RefreshCw, Sparkles } from 'lucide-react';
import { THEME_LIST } from '../lib/theme';
import { availableRecapMonths, computeMonthlyRecap, computeWatchStats, exportMonthlyRecapPng } from '../services/stats';
import { normalizePinDigits, updateProfileAvatar, updateProfilePin } from '../services/sync';
import { useApp } from '../state/AppContext';

const AVATARS = [
  '/avatars/shadow_shinobi.jpg',
  '/avatars/kitsune_mask.jpg',
  '/avatars/cozy_neko.jpg',
  '/avatars/crimson_blade.jpg',
  '/avatars/cyber_runner.jpg',
  '/avatars/moonlight_mage.jpg',
  '/avatars/starlight_rose.jpg',
  '/avatars/storm_ronin.jpg',
];

export const ProfileView: React.FC<{ onOpenLanding: () => void }> = ({ onOpenLanding }) => {
  const { t, lang, setLang, theme, setTheme, session, setSession, login, logout, syncStatus, syncNow, library, history, showToast, defaultMode, setDefaultMode } = useApp();

  const [username, setUsername] = useState('');
  const [pin, setPin] = useState('');
  const [loginErr, setLoginErr] = useState('');
  const [signingIn, setSigningIn] = useState(false);

  const [showAvatars, setShowAvatars] = useState(false);
  const [showPinForm, setShowPinForm] = useState(false);
  const [curPin, setCurPin] = useState('');
  const [newPin, setNewPin] = useState('');

  const months = useMemo(() => availableRecapMonths(history), [history]);
  const [selectedMonthKey, setSelectedMonthKey] = useState(() => `${months[0].year}-${months[0].month}`);

  const stats = useMemo(() => computeWatchStats(library, history), [library, history]);
  const recap = useMemo(() => {
    const [y, m] = selectedMonthKey.split('-').map(Number);
    return computeMonthlyRecap(library, history, { year: y || months[0].year, month: m || months[0].month });
  }, [library, history, selectedMonthKey, months]);

  const handleLogin = async (e: React.FormEvent) => {
    e.preventDefault();
    setLoginErr('');
    setSigningIn(true);
    const res = await login(username, pin);
    setSigningIn(false);
    if (!res.ok) setLoginErr(res.error || 'Invalid credentials');
    else {
      setUsername('');
      setPin('');
      showToast(lang === 'ar' ? 'تم تسجيل الدخول بنجاح' : 'Signed in!', 'success');
    }
  };

  const handlePinChange = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!session) return;
    const res = await updateProfilePin(session, curPin, newPin);
    if (res.ok && res.newPinHash && res.profile) {
      setSession({ ...res.profile, pin_hash: res.newPinHash });
      setCurPin('');
      setNewPin('');
      setShowPinForm(false);
      showToast(lang === 'ar' ? 'تم تحديث الرمز بنجاح' : 'PIN updated!', 'success');
    } else {
      showToast(res.error || 'Failed to update PIN', 'error');
    }
  };

  return (
    <div className="px-4 sm:px-6 pt-4 pb-10 max-w-4xl mx-auto space-y-6">
      {/* Auth / Profile Card */}
      {!session ? (
        <div className="glass-card rounded-3xl p-6 max-w-md mx-auto">
          <div className="flex items-center gap-3 mb-5">
            <img src="/icons/icon-192.png" alt="E-MA" className="w-12 h-12 rounded-2xl border border-white/15" />
            <div>
              <h1 className="text-lg font-bold text-white">{t.signIn}</h1>
              <p className="text-xs text-zinc-400">{t.guestModeNote}</p>
            </div>
          </div>
          <form onSubmit={handleLogin} className="space-y-3">
            <input
              value={username}
              onChange={(e) => setUsername(e.target.value)}
              placeholder={t.username}
              autoCapitalize="none"
              autoCorrect="off"
              className="w-full bg-black border border-white/15 rounded-xl px-4 py-3 text-sm text-white placeholder-zinc-500 outline-none focus:border-white/40"
            />
            <input
              value={pin}
              onChange={(e) => setPin(normalizePinDigits(e.target.value).replace(/\D/g, '').slice(0, 4))}
              placeholder={t.pin4}
              inputMode="numeric"
              type="password"
              maxLength={4}
              className="w-full bg-black border border-white/15 rounded-xl px-4 py-3 text-sm text-white placeholder-zinc-500 outline-none focus:border-white/40 tracking-[0.4em]"
            />
            {loginErr && <div className="text-xs text-red-400">{loginErr}</div>}
            <button
              type="submit"
              disabled={signingIn}
              className="w-full py-3 rounded-xl bg-[var(--accent)] text-[var(--on-accent)] font-bold text-sm hover:opacity-90 disabled:opacity-60 transition"
            >
              {signingIn ? t.loading : t.signIn}
            </button>
          </form>
        </div>
      ) : (
        <div className="glass-card rounded-3xl p-5 sm:p-6 space-y-4">
          <div className="flex flex-wrap items-center justify-between gap-4">
            <div className="flex items-center gap-4">
              <button onClick={() => setShowAvatars((v) => !v)} className="relative group">
                <img
                  src={session.avatar || '/avatars/shadow_shinobi.jpg'}
                  alt={session.name}
                  className="w-16 h-16 rounded-2xl object-cover border border-white/20"
                />
                <span className="absolute inset-x-0 bottom-0 bg-black/75 text-[10px] text-white rounded-b-2xl py-0.5 opacity-0 group-hover:opacity-100 transition">
                  Edit
                </span>
              </button>
              <div>
                <div className="text-xl font-bold text-white flex items-center gap-2">
                  <span>{session.name}</span>
                  {session.is_admin && <span className="text-[10px] px-2 py-0.5 rounded-full bg-white/15 text-zinc-200">ADMIN</span>}
                </div>
                <div className="text-xs text-zinc-400 mt-0.5">@{session.id} • {lang === 'ar' ? stats.badge_ar : stats.badge_en}</div>
              </div>
            </div>

            <div className="flex flex-wrap items-center gap-2">
              <button
                onClick={() => void syncNow(true)}
                className="glass-card px-3.5 py-2 rounded-xl text-xs font-semibold text-white flex items-center gap-1.5 hover:border-white/30"
              >
                <RefreshCw className={`w-3.5 h-3.5 ${syncStatus === 'syncing' ? 'animate-spin' : ''}`} />
                <span>{syncStatus === 'syncing' ? t.syncing : syncStatus === 'synced' ? t.synced : t.syncNow}</span>
              </button>
              <button
                onClick={() => setShowPinForm((v) => !v)}
                className="glass-card px-3 py-2 rounded-xl text-xs text-zinc-300 hover:text-white flex items-center gap-1.5"
              >
                <KeyRound className="w-3.5 h-3.5" />
                <span>{t.changePin}</span>
              </button>
              <button
                onClick={logout}
                className="glass-card px-3 py-2 rounded-xl text-xs text-red-400 hover:text-red-300 flex items-center gap-1.5"
              >
                <LogOut className="w-3.5 h-3.5" />
                <span>{t.signOut}</span>
              </button>
            </div>
          </div>

          {showAvatars && (
            <div className="pt-3 border-t border-white/10">
              <div className="text-xs text-zinc-400 mb-2">{t.changeAvatar}</div>
              <div className="flex flex-wrap gap-2.5">
                {AVATARS.map((url) => (
                  <button
                    key={url}
                    onClick={async () => {
                      const updated = await updateProfileAvatar(session, url);
                      if (updated) {
                        setSession({ ...updated, pin_hash: session.pin_hash });
                        setShowAvatars(false);
                        showToast(lang === 'ar' ? 'تم تغيير الصورة' : 'Avatar updated', 'success');
                      }
                    }}
                    className={`w-12 h-12 rounded-xl overflow-hidden border-2 transition ${
                      session.avatar === url ? 'border-white scale-105' : 'border-transparent hover:border-white/40'
                    }`}
                  >
                    <img src={url} alt="" className="w-full h-full object-cover" />
                  </button>
                ))}
              </div>
            </div>
          )}

          {showPinForm && (
            <form onSubmit={handlePinChange} className="pt-3 border-t border-white/10 flex flex-wrap gap-2.5">
              <input
                value={curPin}
                onChange={(e) => setCurPin(normalizePinDigits(e.target.value).replace(/\D/g, '').slice(0, 4))}
                placeholder={t.currentPin}
                inputMode="numeric"
                type="password"
                className="bg-black border border-white/15 rounded-xl px-3 py-2 text-xs text-white w-36"
              />
              <input
                value={newPin}
                onChange={(e) => setNewPin(normalizePinDigits(e.target.value).replace(/\D/g, '').slice(0, 4))}
                placeholder={t.newPin}
                inputMode="numeric"
                type="password"
                className="bg-black border border-white/15 rounded-xl px-3 py-2 text-xs text-white w-36"
              />
              <button type="submit" className="px-4 py-2 rounded-xl bg-white text-black text-xs font-bold">
                {t.save}
              </button>
            </form>
          )}
        </div>
      )}

      {/* Monthly Watch Recap (E-MA Wrapped) */}
      <section className="glass-card rounded-3xl p-5 sm:p-6 space-y-5">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-2.5">
            <Sparkles className="w-5 h-5 text-white" />
            <h2 className="text-base sm:text-lg font-bold text-white">{t.monthlyRecap}</h2>
          </div>
          <div className="flex items-center gap-2">
            <select
              value={selectedMonthKey}
              onChange={(e) => setSelectedMonthKey(e.target.value)}
              className="bg-black border border-white/15 rounded-xl px-3 py-1.5 text-xs text-white outline-none"
            >
              {months.map((m) => (
                <option key={`${m.year}-${m.month}`} value={`${m.year}-${m.month}`}>
                  {m.year}-{String(m.month).padStart(2, '0')}
                </option>
              ))}
            </select>
            <button
              onClick={() => void exportMonthlyRecapPng(recap, session?.name || 'E-MA Viewer', lang)}
              className="px-3.5 py-1.5 rounded-xl bg-white text-black text-xs font-bold flex items-center gap-1.5 hover:bg-zinc-200 transition"
            >
              <Download className="w-3.5 h-3.5" />
              <span>{t.exportPng}</span>
            </button>
          </div>
        </div>

        <div className="grid grid-cols-2 sm:grid-cols-4 gap-3">
          <div className="bg-black/60 border border-white/10 rounded-2xl p-4">
            <div className="text-2xl font-extrabold text-white">{(recap.total_minutes / 60).toFixed(1)}h</div>
            <div className="text-xs text-zinc-400 mt-1">{t.hoursWatched}</div>
          </div>
          <div className="bg-black/60 border border-white/10 rounded-2xl p-4">
            <div className="text-2xl font-extrabold text-white">{recap.completed_episodes}</div>
            <div className="text-xs text-zinc-400 mt-1">{t.episodesWatched}</div>
          </div>
          <div className="bg-black/60 border border-white/10 rounded-2xl p-4">
            <div className="text-2xl font-extrabold text-white">{recap.completed_movies}</div>
            <div className="text-xs text-zinc-400 mt-1">{t.moviesWatched}</div>
          </div>
          <div className="bg-black/60 border border-white/10 rounded-2xl p-4">
            <div className="text-2xl font-extrabold text-white">{recap.longest_streak_days} {t.days}</div>
            <div className="text-xs text-zinc-400 mt-1">{t.longestStreak}</div>
          </div>
        </div>

        {recap.top_titles.length > 0 && (
          <div className="space-y-2">
            {recap.top_titles.map((tt, idx) => (
              <div key={tt.anilist_id} className="bg-black/40 border border-white/10 rounded-xl px-4 py-2.5 flex items-center justify-between">
                <div className="flex items-center gap-3 min-w-0">
                  <span className="text-xs font-bold text-zinc-500 w-4">#{idx + 1}</span>
                  <span className="text-sm font-semibold text-white truncate">{tt.title}</span>
                </div>
                <span className="text-xs text-zinc-400 shrink-0">{tt.minutes_watched} {t.mins}</span>
              </div>
            ))}
          </div>
        )}
      </section>

      {/* Settings (Web-appropriate only: Theme, Language, Default Mode, Landing link) */}
      <section className="glass-card rounded-3xl p-5 sm:p-6 space-y-5">
        <div>
          <div className="text-sm font-bold text-white flex items-center gap-2 mb-3">
            <Palette className="w-4 h-4" />
            <span>{t.theme}</span>
          </div>
          <div className="grid grid-cols-2 sm:grid-cols-3 gap-2.5">
            {THEME_LIST.map((th) => (
              <button
                key={th.id}
                onClick={() => setTheme(th.id)}
                className={`px-3.5 py-2.5 rounded-xl border flex items-center gap-2.5 text-xs font-semibold transition ${
                  theme === th.id ? 'border-white bg-white/10 text-white' : 'border-white/10 bg-black/40 text-zinc-300 hover:border-white/25'
                }`}
              >
                <span className="w-3.5 h-3.5 rounded-full border border-white/30" style={{ background: th.swatch }} />
                <span>{lang === 'ar' ? th.nameAr : th.nameEn}</span>
              </button>
            ))}
          </div>
        </div>

        <div className="flex flex-wrap items-center justify-between gap-4 pt-4 border-t border-white/10">
          <div className="flex items-center gap-2">
            <Globe className="w-4 h-4 text-zinc-400" />
            <span className="text-sm font-medium text-white">{t.language}</span>
          </div>
          <div className="inline-flex bg-black rounded-full p-1 border border-white/10">
            <button onClick={() => setLang('ar')} className={`px-3.5 py-1 rounded-full text-xs font-semibold ${lang === 'ar' ? 'bg-white text-black' : 'text-zinc-400'}`}>
              العربية
            </button>
            <button onClick={() => setLang('en')} className={`px-3.5 py-1 rounded-full text-xs font-semibold ${lang === 'en' ? 'bg-white text-black' : 'text-zinc-400'}`}>
              English
            </button>
          </div>
        </div>

        <div className="flex flex-wrap items-center justify-between gap-4 pt-4 border-t border-white/10">
          <span className="text-sm font-medium text-white">{t.sub} / {t.dub}</span>
          <div className="inline-flex bg-black rounded-full p-1 border border-white/10">
            <button onClick={() => setDefaultMode('sub')} className={`px-3.5 py-1 rounded-full text-xs font-semibold ${defaultMode === 'sub' ? 'bg-white text-black' : 'text-zinc-400'}`}>
              {t.sub}
            </button>
            <button onClick={() => setDefaultMode('dub')} className={`px-3.5 py-1 rounded-full text-xs font-semibold ${defaultMode === 'dub' ? 'bg-white text-black' : 'text-zinc-400'}`}>
              {t.dub}
            </button>
          </div>
        </div>

        <div className="pt-4 border-t border-white/10">
          <button
            onClick={onOpenLanding}
            className="w-full py-3 rounded-xl glass-card hover:border-white/30 text-sm font-semibold text-zinc-200 flex items-center justify-center gap-2 transition"
          >
            <ExternalLink className="w-4 h-4" />
            <span>{t.downloadsLanding}</span>
          </button>
        </div>
      </section>
    </div>
  );
};
