import React, { useState } from 'react';
import { Bookmark, Compass, Home, RefreshCw, User, Users } from 'lucide-react';
import { DetailsModal } from '../components/DetailsModal';
import { IosInstallBanner } from '../components/IosInstallBanner';
import { LoginGate } from '../components/LoginGate';
import { TopNotificationBanner } from '../components/TopNotificationBanner';
import { WebDownloadTray } from '../components/WebDownloadTray';
import { WebPlayer } from '../components/WebPlayer';
import { respondFriendRequest } from '../services/sync';
import { joinWatchPartyRoom } from '../services/watchParty';
import { useApp } from '../state/AppContext';
import type { AnimeSearchResult, AppTab } from '../types/ema';
import { DiscoverView } from '../views/DiscoverView';
import { HomeView } from '../views/HomeView';
import { LibraryView } from '../views/LibraryView';
import { ProfileView } from '../views/ProfileView';
import { SocialView } from '../views/SocialView';

export const WebApp: React.FC<{ onOpenLanding: () => void }> = ({ onOpenLanding }) => {
  const { t, lang, session, syncStatus, socialInbox, refreshSocialInbox, openPlayer, defaultMode, showToast } = useApp();
  const [tab, setTab] = useState<AppTab>('home');

  const handleJoinPartyCode = async (code: string) => {
    try {
      const { snapshot } = await joinWatchPartyRoom(code, session?.id || 'guest', session?.name || 'Guest', session?.avatar || null);
      const m = snapshot.media;
      const media: AnimeSearchResult = {
        anime_id: m.media_id,
        anilist_id: m.media_id.split(':')[0],
        miruro_id: m.media_id.split(':')[1] || '',
        mal_id: m.media_id.split(':')[2] || '',
        title: m.title,
        cover_url: m.poster_url || null,
        genres: [],
        media_kind: m.media_type === 'movie' ? 'Movie' : m.media_type === 'series' ? 'Series' : 'Anime',
      };
      openPlayer({
        media,
        episode: m.episode_label || String(m.episode_number || 1),
        episodeList: [m.episode_label || '1'],
        mode: defaultMode,
        joinRoomId: snapshot.room_id,
        preferredSourceId: m.source_id,
      });
    } catch (err) {
      showToast(String((err as Error)?.message || err), 'error');
    }
  };

  const socialBadge =
    (socialInbox?.unread_recommendations_count || 0) +
    (socialInbox?.pending_friend_requests_count || 0) +
    (socialInbox?.pending_watch_invites_count || 0);

  // Balanced 5-tab navigation (NO Downloads tab on Web)
  const navItems: Array<{ id: AppTab; label: string; icon: React.ComponentType<{ className?: string }>; badge?: number }> = [
    { id: 'home', label: t.navHome, icon: Home },
    { id: 'discover', label: t.navDiscover, icon: Compass },
    { id: 'library', label: t.navLibrary, icon: Bookmark },
    { id: 'social', label: t.navSocial, icon: Users, badge: socialBadge },
    { id: 'profile', label: t.navProfile, icon: User },
  ];

  if (!session) {
    return (
      <>
        <LoginGate onOpenLanding={onOpenLanding} />
        <TopNotificationBanner onOpenSocial={() => setTab('social')} onJoinPartyCode={handleJoinPartyCode} />
      </>
    );
  }

  return (
    <div className="min-h-screen bg-[var(--bg-canvas)] text-zinc-100 flex flex-col">
      {/* Top Bar */}
      <header className="sticky top-0 z-30 pt-safe bg-black/80 backdrop-blur-xl border-b border-white/[0.07]">
        <div className="max-w-7xl mx-auto px-4 sm:px-6 h-14 flex items-center justify-between gap-4">
          <button onClick={() => setTab('home')} className="flex items-center gap-2.5 shrink-0">
            <img src="/icons/icon-192.png" alt="E-MA" className="w-8 h-8 rounded-lg border border-white/15" />
            <span className="font-extrabold tracking-tight text-white text-base">E-MA</span>
          </button>

          {/* Desktop Navigation Pill */}
          <nav className="hidden md:flex items-center gap-1 glass-pill rounded-full px-1.5 py-1">
            {navItems.map((n) => {
              const active = tab === n.id;
              return (
                <button
                  key={n.id}
                  onClick={() => setTab(n.id)}
                  className={`relative px-4 py-1.5 rounded-full text-xs font-semibold flex items-center gap-1.5 transition ${
                    active ? 'bg-[var(--accent)] text-[var(--on-accent)]' : 'text-zinc-300 hover:text-white'
                  }`}
                >
                  <n.icon className="w-3.5 h-3.5" />
                  <span>{n.label}</span>
                  {n.badge && n.badge > 0 ? (
                    <span className="px-1.5 py-0.2 rounded-full bg-red-500 text-white text-[10px] font-bold">{n.badge}</span>
                  ) : null}
                </button>
              );
            })}
          </nav>

          {/* Right Status */}
          <div className="flex items-center gap-2.5 shrink-0">
            {session && (
              <div className="hidden sm:flex items-center gap-1.5 text-[11px] text-zinc-400">
                <RefreshCw className={`w-3 h-3 ${syncStatus === 'syncing' ? 'animate-spin text-white' : syncStatus === 'synced' ? 'text-emerald-400' : ''}`} />
                <span>{syncStatus === 'syncing' ? t.syncing : syncStatus === 'synced' ? t.synced : ''}</span>
              </div>
            )}
            <button onClick={() => setTab('profile')} className="flex items-center gap-2">
              {session?.avatar ? (
                <img src={session.avatar} alt={session.name} className="w-8 h-8 rounded-full object-cover border border-white/20" />
              ) : (
                <div className="w-8 h-8 rounded-full bg-white/10 border border-white/15 flex items-center justify-center text-xs font-bold text-white">
                  {session ? session.name.charAt(0).toUpperCase() : <User className="w-4 h-4" />}
                </div>
              )}
            </button>
          </div>
        </div>
      </header>

      {/* Dismissible iOS Safari Install Banner */}
      <IosInstallBanner />

      {/* Main Content */}
      <main className="flex-1 pb-nav-safe md:pb-8">
        {tab === 'home' && <HomeView onOpenDiscover={() => setTab('discover')} onJoinPartyCode={handleJoinPartyCode} />}
        {tab === 'discover' && <DiscoverView />}
        {tab === 'library' && <LibraryView />}
        {tab === 'social' && <SocialView onJoinPartyCode={handleJoinPartyCode} onGoProfile={() => setTab('profile')} />}
        {tab === 'profile' && <ProfileView onOpenLanding={onOpenLanding} />}
      </main>

      {/* Mobile Floating Bottom Navigation Pill */}
      <nav className="md:hidden fixed inset-x-0 bottom-nav-safe z-30 flex justify-center px-4 pointer-events-none">
        <div className="glass-pill pointer-events-auto rounded-full px-2 py-1.5 flex items-center gap-1 max-w-sm w-full justify-between">
          {navItems.map((n) => {
            const active = tab === n.id;
            return (
              <button
                key={n.id}
                onClick={() => setTab(n.id)}
                className={`relative flex-1 py-2 rounded-full flex flex-col items-center justify-center gap-0.5 transition ${
                  active ? 'bg-[var(--accent)] text-[var(--on-accent)]' : 'text-zinc-400'
                }`}
              >
                <n.icon className="w-4 h-4" />
                <span className="text-[10px] font-semibold leading-none">{lang === 'ar' ? n.label.split(' ')[0] : n.label}</span>
                {n.badge && n.badge > 0 ? (
                  <span className="absolute top-1 end-2 w-2 h-2 rounded-full bg-red-500" />
                ) : null}
              </button>
            );
          })}
        </div>
      </nav>

      {/* Modals, Downloads & Video Player */}
      <DetailsModal />
      <WebDownloadTray />
      <WebPlayer />

      {/* Top Notifications & Toasts (3s auto-dismiss with hover-pause & swipe) */}
      <TopNotificationBanner
        onOpenSocial={() => setTab('social')}
        onJoinPartyCode={handleJoinPartyCode}
        onAcceptFriendRequest={(friendshipId) => {
          if (!session) return;
          void respondFriendRequest(session, friendshipId, 'accept').then(() => {
            showToast(lang === 'ar' ? 'تم قبول طلب الصداقة' : 'Friend request accepted', 'success');
            void refreshSocialInbox();
          });
        }}
      />
    </div>
  );
};
