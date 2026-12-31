import React, { useState } from 'react';
import { ArrowLeft, ArrowRight, Globe, Loader2, Lock } from 'lucide-react';
import { IosInstallBanner } from './IosInstallBanner';
import { isValidPin, normalizePinDigits } from '../services/sync';
import { useApp } from '../state/AppContext';

export const LoginGate: React.FC<{ onOpenLanding: () => void }> = ({ onOpenLanding }) => {
  const { t, lang, setLang, login, showToast } = useApp();
  const [username, setUsername] = useState('');
  const [pin, setPin] = useState('');
  const [error, setError] = useState('');
  const [submitting, setSubmitting] = useState(false);

  const BackIcon = lang === 'ar' ? ArrowRight : ArrowLeft;

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError('');
    const cleanUser = username.trim();
    const cleanPin = normalizePinDigits(pin).replace(/\D/g, '').slice(0, 4);
    if (!cleanUser) {
      setError(lang === 'ar' ? 'الرجاء إدخال اسم المستخدم.' : 'Please enter your username.');
      return;
    }
    if (!isValidPin(cleanPin)) {
      setError(lang === 'ar' ? 'يجب أن يتكون رمز PIN من 4 أرقام.' : 'PIN must be exactly 4 digits.');
      return;
    }

    setSubmitting(true);
    try {
      const res = await login(cleanUser, cleanPin);
      if (!res.ok) {
        setError(res.error || (lang === 'ar' ? 'اسم المستخدم أو رمز PIN غير صحيح.' : 'Invalid username or password.'));
      } else {
        setUsername('');
        setPin('');
        showToast(lang === 'ar' ? 'تم تسجيل الدخول بنجاح' : 'Signed in!', 'success');
      }
    } catch {
      setError(lang === 'ar' ? 'تعذر الاتصال بالخادم، حاول مجدداً.' : 'Could not reach server. Please try again.');
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="min-h-screen bg-black text-zinc-100 relative overflow-hidden flex flex-col">
      {/* Subtle OLED Grid & Silver Glow */}
      <div className="absolute inset-0 obsidian-grid opacity-70 pointer-events-none" />
      <div
        className="absolute -top-40 left-1/2 -translate-x-1/2 w-[680px] h-[460px] rounded-full pointer-events-none opacity-25 blur-[120px]"
        style={{ background: 'radial-gradient(circle, rgba(255,255,255,0.45) 0%, rgba(255,255,255,0) 70%)' }}
      />

      {/* Top Bar */}
      <header className="relative z-10 w-full max-w-5xl mx-auto px-5 pt-safe py-5 flex items-center justify-between gap-3">
        <button
          onClick={onOpenLanding}
          className="glass-card px-3 py-1.5 rounded-full text-xs font-medium text-zinc-300 hover:text-white hover:border-white/30 transition flex items-center gap-1.5"
        >
          <BackIcon className="w-3.5 h-3.5" />
          <span>{t.downloadsLanding}</span>
        </button>

        <button
          onClick={() => setLang(lang === 'ar' ? 'en' : 'ar')}
          className="glass-card px-3 py-1.5 rounded-full text-xs font-medium text-zinc-200 hover:border-white/30 transition flex items-center gap-1.5"
        >
          <Globe className="w-3.5 h-3.5" />
          <span>{lang === 'ar' ? 'EN' : 'العربية'}</span>
        </button>
      </header>

      <div className="relative z-10 max-w-md w-full mx-auto">
        <IosInstallBanner />
      </div>

      {/* Centered Liquid Glass Sign-In Card */}
      <main className="relative z-10 flex-1 flex items-center justify-center px-5 py-8 pb-safe">
        <div className="glass-card rounded-3xl p-6 sm:p-8 max-w-md w-full border border-white/15 shadow-2xl">
          <div className="flex flex-col items-center text-center mb-6">
            <img
              src="/icons/icon-192.png"
              alt="E-MA"
              className="w-16 h-16 rounded-2xl border border-white/15 bg-black mb-4 shadow-[0_0_30px_rgba(255,255,255,0.1)]"
            />
            <h1 className="text-2xl font-extrabold text-white tracking-tight">
              {lang === 'ar' ? 'تسجيل الدخول إلى E-MA' : 'Sign in to E-MA'}
            </h1>
            <p className="text-xs sm:text-sm text-zinc-400 mt-1.5 leading-relaxed">
              {lang === 'ar'
                ? 'أدخل اسم المستخدم ورمز PIN الخاص بحسابك للمتابعة'
                : 'Enter your E-MA username and 4-digit PIN to continue'}
            </p>
          </div>

          <form onSubmit={handleSubmit} className="space-y-3.5">
            <label className="block">
              <span className="text-xs font-medium text-zinc-400 block mb-1.5">{t.username}</span>
              <input
                value={username}
                onChange={(e) => setUsername(e.target.value)}
                placeholder={t.username}
                autoCapitalize="none"
                autoCorrect="off"
                autoComplete="username"
                autoFocus
                className="w-full bg-black border border-white/15 rounded-xl px-4 py-3 text-sm text-white placeholder-zinc-600 outline-none focus:border-white/45 transition"
              />
            </label>

            <label className="block">
              <span className="text-xs font-medium text-zinc-400 block mb-1.5">{t.pin4}</span>
              <div className="relative">
                <input
                  value={pin}
                  onChange={(e) => setPin(normalizePinDigits(e.target.value).replace(/\D/g, '').slice(0, 4))}
                  placeholder="••••"
                  inputMode="numeric"
                  type="password"
                  autoComplete="current-password"
                  maxLength={4}
                  className="w-full bg-black border border-white/15 rounded-xl px-4 py-3 text-sm text-white placeholder-zinc-600 outline-none focus:border-white/45 transition tracking-[0.5em] text-center font-semibold"
                />
                <Lock className="w-4 h-4 text-zinc-600 absolute top-1/2 -translate-y-1/2 end-3.5 pointer-events-none" />
              </div>
            </label>

            {error && (
              <div className="rounded-xl bg-red-500/10 border border-red-400/30 px-3.5 py-2.5 text-xs text-red-300 text-center">
                {error}
              </div>
            )}

            <button
              type="submit"
              disabled={submitting}
              className="w-full py-3.5 rounded-xl bg-white text-black font-bold text-sm hover:bg-zinc-200 active:scale-[0.99] disabled:opacity-60 transition flex items-center justify-center gap-2 mt-2 shadow-[0_0_28px_rgba(255,255,255,0.16)]"
            >
              {submitting ? (
                <>
                  <Loader2 className="w-4 h-4 animate-spin" />
                  <span>{t.loading}</span>
                </>
              ) : (
                <span>{t.signIn}</span>
              )}
            </button>
          </form>

          <div className="mt-6 pt-5 border-t border-white/10 text-center">
            <button
              onClick={onOpenLanding}
              className="text-xs text-zinc-400 hover:text-white transition"
            >
              {t.downloadsLanding}
            </button>
          </div>
        </div>
      </main>
    </div>
  );
};
