import React, { useEffect, useMemo, useState } from 'react';
import {
  Camera,
  ChevronDown,
  ChevronUp,
  Download,
  ExternalLink,
  Globe,
  Monitor,
  Moon,
  Play,
  PlusSquare,
  RefreshCw,
  Share,
  Smartphone,
  Sparkles,
  Tv,
  Users,
} from 'lucide-react';
import { GITHUB_RELEASES_API, GITHUB_RELEASES_PAGE, platform } from '../platform/adapter';
import { useApp } from '../state/AppContext';

interface ReleaseAsset {
  name: string;
  size: number;
  browser_download_url: string;
}

interface ReleaseMeta {
  tag_name: string;
  html_url: string;
  body: string;
  assets: ReleaseAsset[];
}

const RELEASE_CACHE_KEY = 'ema_latest_release_v1';

function formatBytes(bytes: number): string {
  if (!bytes) return '';
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

export const LandingPage: React.FC<{ onOpenApp: () => void }> = ({ onOpenApp }) => {
  const { lang, setLang, t } = useApp();
  const [release, setRelease] = useState<ReleaseMeta | null>(null);
  const [loadingRel, setLoadingRel] = useState(true);
  const [showChangelog, setShowChangelog] = useState(false);

  useEffect(() => {
    let active = true;
    try {
      const cached = sessionStorage.getItem(RELEASE_CACHE_KEY);
      if (cached) {
        const parsed = JSON.parse(cached) as { ts: number; data: ReleaseMeta };
        if (Date.now() - parsed.ts < 10 * 60 * 1000 && parsed.data?.tag_name) {
          setRelease(parsed.data);
          setLoadingRel(false);
          return;
        }
      }
    } catch {
      // ignore
    }

    fetch(GITHUB_RELEASES_API)
      .then((r) => (r.ok ? r.json() : Promise.reject(new Error(`HTTP ${r.status}`))))
      .then((d: ReleaseMeta) => {
        if (!active || !d?.tag_name) return;
        const clean: ReleaseMeta = {
          tag_name: d.tag_name,
          html_url: d.html_url || GITHUB_RELEASES_PAGE,
          body: d.body || '',
          assets: Array.isArray(d.assets) ? d.assets : [],
        };
        setRelease(clean);
        try {
          sessionStorage.setItem(RELEASE_CACHE_KEY, JSON.stringify({ ts: Date.now(), data: clean }));
        } catch {
          // ignore
        }
      })
      .catch(() => undefined)
      .finally(() => {
        if (active) setLoadingRel(false);
      });

    return () => {
      active = false;
    };
  }, []);

  const assets = useMemo(() => {
    const list = release?.assets || [];
    const apk = list.find((a) => /\.apk$/i.test(a.name));
    const winSetup = list.find((a) => /setup.*\.exe$/i.test(a.name)) || list.find((a) => /\.exe$/i.test(a.name));
    const linuxDeb = list.find((a) => /\.deb$/i.test(a.name)) || list.find((a) => /appimage|linux/i.test(a.name));
    return { apk, winSetup, linuxDeb };
  }, [release]);

  const primaryOsAction = useMemo(() => {
    if (platform.detectedOS === 'android') {
      return {
        label: t.downloadApk,
        href: assets.apk?.browser_download_url || GITHUB_RELEASES_PAGE,
        meta: assets.apk ? `${release?.tag_name || ''} • ${formatBytes(assets.apk.size)}` : t.viewAllReleases,
        icon: Smartphone,
      };
    }
    if (platform.detectedOS === 'windows') {
      return {
        label: `${t.downloadFor} Windows`,
        href: assets.winSetup?.browser_download_url || GITHUB_RELEASES_PAGE,
        meta: assets.winSetup ? `${release?.tag_name || ''} • ${formatBytes(assets.winSetup.size)}` : t.viewAllReleases,
        icon: Monitor,
      };
    }
    if (platform.detectedOS === 'linux') {
      return {
        label: `${t.downloadFor} Linux`,
        href: assets.linuxDeb?.browser_download_url || GITHUB_RELEASES_PAGE,
        meta: assets.linuxDeb ? `${release?.tag_name || ''} • ${formatBytes(assets.linuxDeb.size)}` : t.viewAllReleases,
        icon: Monitor,
      };
    }
    return null;
  }, [assets, release, t]);

  const features = [
    {
      icon: Sparkles,
      title: lang === 'ar' ? 'واجهة Obsidian Black OLED' : 'Obsidian Black OLED UI',
      desc: lang === 'ar' ? 'سواد نقي #000000 مع بطاقات زجاجية سائلة Liquid Glass وتباين مثالي لشاشات OLED.' : 'True #000000 OLED black canvas paired with Liquid Glass surfaces and crisp silver accents.',
    },
    {
      icon: RefreshCw,
      title: lang === 'ar' ? 'مزامنة فورية وتتبع الحلقات' : 'Cross-Device Sync & Tracking',
      desc: lang === 'ar' ? 'مزامنة LWW دقيقة لحالة مشاهدة الحلقات ونقاط التوقف وقوائمك عبر جميع الأجهزة.' : 'LWW watchedEpisodes sync, resume timestamps, deletion tombstones, and status lists everywhere.',
    },
    {
      icon: Users,
      title: lang === 'ar' ? 'حفلات مشاهدة مباشرة' : 'Live Watch Party',
      desc: lang === 'ar' ? 'شاهد مع أصدقائك بتزامن لحظي عبر Firebase مع زر «انتظروني» ودعوات فورية.' : 'Real-time Firebase synced rooms with drift correction, friend invites, and instant wait pings.',
    },
    {
      icon: Moon,
      title: lang === 'ar' ? 'الوضع الليلي للصوت' : 'Night Audio Mode',
      desc: lang === 'ar' ? 'ضغط ديناميكي ذكي لموازنة الحوارات الهادئة والانفجارات العالية ليلاً.' : 'Built-in Web Audio dynamics compressor keeps dialogue crisp and loud scenes comfortable at night.',
    },
    {
      icon: Camera,
      title: lang === 'ar' ? 'التقاط إطار نقي' : 'Clean Frame Capture',
      desc: lang === 'ar' ? 'احفظ أي لقطة عالية الدقة بدون أزرار المشغل أو شريط التقدم بضغطة واحدة.' : 'Save crisp PNG frames straight from the video layer with zero HUD or control overlays.',
    },
    {
      icon: Tv,
      title: lang === 'ar' ? 'ملخصك الشهري E-MA Wrapped' : 'Monthly Watch Recap',
      desc: lang === 'ar' ? 'إحصائيات شهرية لأعمالك المفضلة وسلسلة أيام المشاهدة مع تصدير PNG فاخر.' : 'Monthly watch hours, top titles, favorite genre, streaks, and shareable PNG card export.',
    },
    {
      icon: Download,
      title: lang === 'ar' ? 'التحميل الذكي المتدحرج' : 'Smart Rolling Downloads',
      desc: lang === 'ar' ? 'متاح على تطبيقي Android و Desktop لتحميل الحلقات التالية تلقائياً وحذف المشاهدة.' : 'Available on native Android & Desktop apps to pre-fetch upcoming episodes and auto-clean watched files.',
    },
  ];

  return (
    <div className="min-h-screen bg-black text-zinc-100 relative overflow-hidden">
      {/* Subtle OLED Grid & Silver Glow */}
      <div className="absolute inset-0 obsidian-grid opacity-70 pointer-events-none" />
      <div
        className="absolute -top-40 left-1/2 -translate-x-1/2 w-[780px] h-[520px] rounded-full pointer-events-none opacity-25 blur-[120px]"
        style={{ background: 'radial-gradient(circle, rgba(255,255,255,0.45) 0%, rgba(255,255,255,0) 70%)' }}
      />

      {/* Top Navigation */}
      <header className="relative z-10 max-w-6xl mx-auto px-5 pt-safe py-5 flex items-center justify-between">
        <div className="flex items-center gap-3">
          <img src="/icons/icon-192.png" alt="E-MA" className="w-10 h-10 rounded-xl border border-white/15 bg-black" />
          <div>
            <div className="text-lg font-extrabold tracking-tight text-white leading-none">E-MA</div>
            <div className="text-[11px] text-zinc-400 mt-0.5">{release?.tag_name || 'v2.3.2'}</div>
          </div>
        </div>
        <div className="flex items-center gap-2.5">
          <button
            onClick={() => setLang(lang === 'ar' ? 'en' : 'ar')}
            className="glass-card px-3 py-1.5 rounded-full text-xs font-medium text-zinc-200 hover:border-white/30 transition flex items-center gap-1.5"
          >
            <Globe className="w-3.5 h-3.5" />
            <span>{lang === 'ar' ? 'EN' : 'العربية'}</span>
          </button>
          <button
            onClick={onOpenApp}
            className="px-4 py-1.5 rounded-full bg-white text-black text-xs font-bold hover:bg-zinc-200 transition"
          >
            {t.openWebApp}
          </button>
        </div>
      </header>

      {/* Hero Section */}
      <main className="relative z-10 max-w-6xl mx-auto px-5 pt-10 pb-20">
        <div className="text-center max-w-3xl mx-auto">
          <div className="inline-flex items-center gap-2 px-3.5 py-1.5 rounded-full glass-card text-xs font-medium text-zinc-300 mb-6">
            <span className="w-2 h-2 rounded-full bg-emerald-400 shadow-[0_0_8px_#34d399]" />
            <span>{t.heroBadge}</span>
            {release?.tag_name && <span className="text-zinc-500">• {release.tag_name}</span>}
          </div>

          <h1 className="text-4xl sm:text-6xl font-extrabold tracking-tight text-white leading-[1.15]">
            {t.heroTitle}
          </h1>
          <p className="mt-5 text-base sm:text-lg text-zinc-400 leading-relaxed max-w-2xl mx-auto">
            {t.heroSubtitle}
          </p>

          {/* Primary CTAs */}
          <div className="mt-9 flex flex-col sm:flex-row items-center justify-center gap-3.5">
            <button
              onClick={onOpenApp}
              className="w-full sm:w-auto px-8 py-4 rounded-2xl bg-white text-black font-bold text-base hover:bg-zinc-200 active:scale-[0.98] transition flex items-center justify-center gap-2.5 shadow-[0_0_40px_rgba(255,255,255,0.22)]"
            >
              <Play className="w-5 h-5 fill-black" />
              <span>{t.openWebApp}</span>
            </button>

            {primaryOsAction && (
              <a
                href={primaryOsAction.href}
                target="_blank"
                rel="noopener noreferrer"
                className="w-full sm:w-auto px-7 py-4 rounded-2xl glass-card text-white font-semibold text-base hover:border-white/30 active:scale-[0.98] transition flex items-center justify-center gap-2.5"
              >
                <primaryOsAction.icon className="w-5 h-5 text-zinc-200" />
                <div className="text-start leading-tight">
                  <div>{primaryOsAction.label}</div>
                  {primaryOsAction.meta && <div className="text-[11px] text-zinc-400 font-normal">{primaryOsAction.meta}</div>}
                </div>
              </a>
            )}
          </div>
        </div>

        {/* iOS Home Screen Mini-Guide (Highlighted on iOS, visible as sleek card) */}
        <section className={`mt-12 max-w-2xl mx-auto glass-card rounded-3xl p-5 sm:p-6 ${platform.detectedOS === 'ios' ? 'border-white/35 shadow-[0_0_32px_rgba(255,255,255,0.08)]' : ''}`}>
          <div className="flex items-start gap-4">
            <img src="/icons/apple-touch-icon.png" alt="iOS Icon" className="w-12 h-12 rounded-2xl border border-white/15 shrink-0" />
            <div className="flex-1">
              <div className="flex items-center justify-between gap-2 flex-wrap">
                <h2 className="text-base font-bold text-white">{t.iosGuideTitle}</h2>
                <span className="text-[11px] px-2.5 py-0.5 rounded-full bg-white/10 text-zinc-300">PWA • iOS Safari</span>
              </div>
              <p className="text-sm text-zinc-400 mt-1">{t.iosGuideDesc}</p>
              <div className="grid sm:grid-cols-3 gap-2.5 mt-4">
                <div className="bg-black/50 border border-white/10 rounded-xl p-3 flex items-center gap-2.5 text-xs text-zinc-200">
                  <Share className="w-4 h-4 shrink-0 text-white" />
                  <span>{t.iosStep1}</span>
                </div>
                <div className="bg-black/50 border border-white/10 rounded-xl p-3 flex items-center gap-2.5 text-xs text-zinc-200">
                  <PlusSquare className="w-4 h-4 shrink-0 text-white" />
                  <span>{t.iosStep2}</span>
                </div>
                <div className="bg-black/50 border border-white/10 rounded-xl p-3 flex items-center gap-2.5 text-xs text-zinc-200">
                  <Sparkles className="w-4 h-4 shrink-0 text-white" />
                  <span>{t.iosStep3}</span>
                </div>
              </div>
            </div>
          </div>
        </section>

        {/* All Platforms Dynamic Downloads */}
        <section className="mt-16">
          <div className="flex items-center justify-between mb-5">
            <h2 className="text-xl sm:text-2xl font-bold text-white">{t.allPlatforms}</h2>
            <a
              href={release?.html_url || GITHUB_RELEASES_PAGE}
              target="_blank"
              rel="noopener noreferrer"
              className="text-xs text-zinc-400 hover:text-white flex items-center gap-1 transition"
            >
              <span>{t.viewAllReleases}</span>
              <ExternalLink className="w-3.5 h-3.5" />
            </a>
          </div>
          <div className="grid sm:grid-cols-3 gap-4">
            {/* Android */}
            <a
              href={assets.apk?.browser_download_url || GITHUB_RELEASES_PAGE}
              target="_blank"
              rel="noopener noreferrer"
              className={`glass-card rounded-2xl p-5 hover:border-white/30 transition flex flex-col justify-between ${
                platform.detectedOS === 'android' ? 'border-white/40 bg-white/[0.06]' : ''
              }`}
            >
              <div className="flex items-center justify-between">
                <Smartphone className="w-6 h-6 text-white" />
                <span className="text-[11px] text-zinc-400">{loadingRel ? '...' : release?.tag_name || 'Latest'}</span>
              </div>
              <div className="mt-5">
                <div className="font-bold text-white text-base">Android APK</div>
                <div className="text-xs text-zinc-400 mt-1">{assets.apk ? `${assets.apk.name} • ${formatBytes(assets.apk.size)}` : 'GitHub Releases'}</div>
              </div>
            </a>

            {/* Windows */}
            <a
              href={assets.winSetup?.browser_download_url || GITHUB_RELEASES_PAGE}
              target="_blank"
              rel="noopener noreferrer"
              className={`glass-card rounded-2xl p-5 hover:border-white/30 transition flex flex-col justify-between ${
                platform.detectedOS === 'windows' ? 'border-white/40 bg-white/[0.06]' : ''
              }`}
            >
              <div className="flex items-center justify-between">
                <Monitor className="w-6 h-6 text-white" />
                <span className="text-[11px] text-zinc-400">{loadingRel ? '...' : release?.tag_name || 'Latest'}</span>
              </div>
              <div className="mt-5">
                <div className="font-bold text-white text-base">Windows Desktop</div>
                <div className="text-xs text-zinc-400 mt-1">{assets.winSetup ? `${assets.winSetup.name} • ${formatBytes(assets.winSetup.size)}` : 'GitHub Releases'}</div>
              </div>
            </a>

            {/* Linux */}
            <a
              href={assets.linuxDeb?.browser_download_url || GITHUB_RELEASES_PAGE}
              target="_blank"
              rel="noopener noreferrer"
              className={`glass-card rounded-2xl p-5 hover:border-white/30 transition flex flex-col justify-between ${
                platform.detectedOS === 'linux' ? 'border-white/40 bg-white/[0.06]' : ''
              }`}
            >
              <div className="flex items-center justify-between">
                <Monitor className="w-6 h-6 text-white" />
                <span className="text-[11px] text-zinc-400">{loadingRel ? '...' : release?.tag_name || 'Latest'}</span>
              </div>
              <div className="mt-5">
                <div className="font-bold text-white text-base">Linux (.deb / Binary)</div>
                <div className="text-xs text-zinc-400 mt-1">{assets.linuxDeb ? `${assets.linuxDeb.name} • ${formatBytes(assets.linuxDeb.size)}` : 'GitHub Releases'}</div>
              </div>
            </a>
          </div>

          {release?.body && (
            <div className="mt-4 glass-card rounded-2xl overflow-hidden">
              <button
                onClick={() => setShowChangelog((v) => !v)}
                className="w-full px-5 py-3.5 flex items-center justify-between text-sm font-medium text-zinc-200 hover:bg-white/[0.03] transition"
              >
                <span>{t.changelog} — {release.tag_name}</span>
                {showChangelog ? <ChevronUp className="w-4 h-4" /> : <ChevronDown className="w-4 h-4" />}
              </button>
              {showChangelog && (
                <pre className="px-5 pb-5 text-xs text-zinc-400 whitespace-pre-wrap leading-relaxed font-sans border-t border-white/10 pt-3">
                  {release.body.slice(0, 1400)}
                </pre>
              )}
            </div>
          )}
        </section>

        {/* Feature Highlights */}
        <section className="mt-20">
          <div className="text-center max-w-xl mx-auto mb-10">
            <h2 className="text-2xl sm:text-3xl font-bold text-white">{t.featuresTitle}</h2>
            <p className="text-sm text-zinc-400 mt-2">{t.featuresSubtitle}</p>
          </div>
          <div className="grid sm:grid-cols-2 lg:grid-cols-3 gap-4">
            {features.map((f, idx) => (
              <div key={idx} className="glass-card rounded-2xl p-5 hover:border-white/25 transition">
                <div className="w-10 h-10 rounded-xl bg-white/[0.08] border border-white/10 flex items-center justify-center mb-4">
                  <f.icon className="w-5 h-5 text-white" />
                </div>
                <h3 className="font-bold text-white text-sm sm:text-base">{f.title}</h3>
                <p className="text-xs sm:text-sm text-zinc-400 mt-1.5 leading-relaxed">{f.desc}</p>
              </div>
            ))}
          </div>
        </section>

        <footer className="mt-20 pt-8 border-t border-white/10 flex flex-col sm:flex-row items-center justify-between gap-4 text-xs text-zinc-500">
          <div className="flex items-center gap-2">
            <img src="/icons/icon-192.png" alt="E-MA" className="w-5 h-5 rounded-md opacity-80" />
            <span>E-MA • Obsidian Black Streaming Experience</span>
          </div>
          <a href={GITHUB_RELEASES_PAGE} target="_blank" rel="noopener noreferrer" className="hover:text-zinc-300 transition">
            GitHub Releases
          </a>
        </footer>
      </main>
    </div>
  );
};
