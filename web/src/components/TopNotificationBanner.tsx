import React, { useCallback, useEffect, useRef, useState } from 'react';
import { Bell, Check, Play, Send, UserPlus, Users, X } from 'lucide-react';
import { useApp, type ToastItem, type TopNotificationItem } from '../state/AppContext';

const AUTO_DISMISS_MS = 3000;
const EXIT_ANIM_MS = 220;

interface HoverSwipeProps {
  id: string | number;
  onDismiss: () => void;
  children: React.ReactNode;
  className?: string;
  onClick?: () => void;
}

const AutoDismissSlideCard: React.FC<HoverSwipeProps> = ({ id, onDismiss, children, className = '', onClick }) => {
  const [entered, setEntered] = useState(false);
  const [exiting, setExiting] = useState(false);
  const [dragOffset, setDragOffset] = useState<{ x: number; y: number }>({ x: 0, y: 0 });

  const remainingRef = useRef(AUTO_DISMISS_MS);
  const startedAtRef = useRef<number>(0);
  const timerRef = useRef<number | null>(null);
  const exitTimerRef = useRef<number | null>(null);
  const hoveredRef = useRef(false);
  const dismissedRef = useRef(false);
  const touchStartRef = useRef<{ x: number; y: number } | null>(null);

  const clearTimers = useCallback(() => {
    if (timerRef.current !== null) {
      window.clearTimeout(timerRef.current);
      timerRef.current = null;
    }
    if (exitTimerRef.current !== null) {
      window.clearTimeout(exitTimerRef.current);
      exitTimerRef.current = null;
    }
  }, []);

  const triggerDismiss = useCallback(() => {
    if (dismissedRef.current) return;
    dismissedRef.current = true;
    clearTimers();
    setExiting(true);
    exitTimerRef.current = window.setTimeout(() => {
      onDismiss();
    }, EXIT_ANIM_MS);
  }, [clearTimers, onDismiss]);

  const startCountdown = useCallback(() => {
    if (dismissedRef.current || hoveredRef.current) return;
    if (timerRef.current !== null) window.clearTimeout(timerRef.current);
    startedAtRef.current = Date.now();
    timerRef.current = window.setTimeout(() => {
      triggerDismiss();
    }, Math.max(0, remainingRef.current));
  }, [triggerDismiss]);

  const pauseCountdown = useCallback(() => {
    if (timerRef.current !== null) {
      window.clearTimeout(timerRef.current);
      timerRef.current = null;
      const elapsed = Date.now() - startedAtRef.current;
      remainingRef.current = Math.max(0, remainingRef.current - elapsed);
    }
  }, []);

  useEffect(() => {
    remainingRef.current = AUTO_DISMISS_MS;
    dismissedRef.current = false;
    hoveredRef.current = false;
    setExiting(false);
    setDragOffset({ x: 0, y: 0 });
    const raf = window.requestAnimationFrame(() => setEntered(true));
    startCountdown();
    return () => {
      window.cancelAnimationFrame(raf);
      clearTimers();
    };
  }, [id, clearTimers, startCountdown]);

  const handleMouseEnter = () => {
    hoveredRef.current = true;
    pauseCountdown();
  };

  const handleMouseLeave = () => {
    hoveredRef.current = false;
    startCountdown();
  };

  const handleTouchStart = (e: React.TouchEvent) => {
    const touch = e.touches[0];
    if (!touch) return;
    touchStartRef.current = { x: touch.clientX, y: touch.clientY };
    pauseCountdown();
  };

  const handleTouchMove = (e: React.TouchEvent) => {
    const start = touchStartRef.current;
    const touch = e.touches[0];
    if (!start || !touch) return;
    const dx = touch.clientX - start.x;
    const dy = Math.min(0, touch.clientY - start.y);
    setDragOffset({ x: dx, y: dy });
  };

  const handleTouchEnd = () => {
    const { x, y } = dragOffset;
    touchStartRef.current = null;
    if (y < -32 || Math.abs(x) > 56) {
      triggerDismiss();
    } else {
      setDragOffset({ x: 0, y: 0 });
      startCountdown();
    }
  };

  const isVisible = entered && !exiting;
  const translateY = exiting ? -24 : isVisible ? dragOffset.y : -24;
  const translateX = dragOffset.x;

  return (
    <div
      role="status"
      onMouseEnter={handleMouseEnter}
      onMouseLeave={handleMouseLeave}
      onTouchStart={handleTouchStart}
      onTouchMove={handleTouchMove}
      onTouchEnd={handleTouchEnd}
      onClick={onClick}
      className={`pointer-events-auto transition-all duration-200 ease-out ${className}`}
      style={{
        opacity: isVisible ? 1 : 0,
        transform: `translate3d(${translateX}px, ${translateY}px, 0)`,
      }}
    >
      {children}
    </div>
  );
};

interface TopNotificationBannerProps {
  onOpenSocial: () => void;
  onJoinPartyCode: (code: string) => void;
  onAcceptFriendRequest?: (friendshipId: number) => void;
}

export const TopNotificationBanner: React.FC<TopNotificationBannerProps> = ({
  onOpenSocial,
  onJoinPartyCode,
  onAcceptFriendRequest,
}) => {
  const { t, topNotifications, dismissTopNotification, openDetails, toasts, dismissToast } = useApp();
  const activeNotif: TopNotificationItem | null = topNotifications[0] || null;

  if (!activeNotif && toasts.length === 0) return null;

  const renderIcon = (item: TopNotificationItem) => {
    if (item.kind === 'friend_request') return <UserPlus className="w-4 h-4 text-emerald-300 shrink-0" />;
    if (item.kind === 'recommendation') return <Send className="w-4 h-4 text-sky-300 shrink-0" />;
    if (item.kind === 'watch_invite') return <Users className="w-4 h-4 text-amber-300 shrink-0" />;
    return <Bell className="w-4 h-4 text-white shrink-0" />;
  };

  return (
    <div className="fixed top-[calc(0.75rem+env(safe-area-inset-top))] inset-x-0 z-[65] flex flex-col items-center gap-2 pointer-events-none px-4">
      {activeNotif && (
        <AutoDismissSlideCard
          key={activeNotif.id}
          id={activeNotif.id}
          onDismiss={() => dismissTopNotification(activeNotif.id)}
          className="w-full max-w-md glass-pill rounded-2xl p-3 border border-white/20 shadow-2xl cursor-pointer"
          onClick={() => {
            if (activeNotif.kind === 'watch_invite' && activeNotif.watchInvite) {
              onJoinPartyCode(activeNotif.watchInvite.room_id);
            } else if (activeNotif.kind === 'recommendation' && activeNotif.recommendation) {
              const rec = activeNotif.recommendation;
              openDetails({
                anime_id: rec.media_id,
                anilist_id: rec.media_id.split(':')[0],
                miruro_id: rec.media_id.split(':')[1] || '',
                mal_id: rec.media_id.split(':')[2] || '',
                title: rec.title,
                cover_url: rec.poster_url,
                genres: [],
                media_kind: rec.media_type === 'movie' ? 'Movie' : rec.media_type === 'series' ? 'Series' : 'Anime',
              });
            } else {
              onOpenSocial();
            }
            dismissTopNotification(activeNotif.id);
          }}
        >
          <div className="flex items-start gap-2.5">
            {activeNotif.avatar ? (
              <img src={activeNotif.avatar} alt="" className="w-8 h-8 rounded-full object-cover border border-white/15 shrink-0" />
            ) : (
              <div className="w-8 h-8 rounded-full bg-white/10 flex items-center justify-center shrink-0">
                {renderIcon(activeNotif)}
              </div>
            )}
            <div className="flex-1 min-w-0">
              <div className="text-xs font-bold text-white truncate">{activeNotif.title}</div>
              <div className="text-[11px] text-zinc-300 line-clamp-2">{activeNotif.body}</div>
            </div>
            <button
              type="button"
              onClick={(e) => {
                e.stopPropagation();
                dismissTopNotification(activeNotif.id);
              }}
              aria-label={t.dismiss}
              className="p-1 rounded-lg text-zinc-400 hover:text-white hover:bg-white/10 shrink-0"
            >
              <X className="w-3.5 h-3.5" />
            </button>
          </div>
          <div className="flex items-center justify-end gap-2 mt-2">
            {activeNotif.kind === 'friend_request' && activeNotif.friendRequest && onAcceptFriendRequest && (
              <button
                type="button"
                onClick={(e) => {
                  e.stopPropagation();
                  onAcceptFriendRequest(activeNotif.friendRequest!.friendship_id);
                  dismissTopNotification(activeNotif.id);
                }}
                className="px-3 py-1 rounded-full bg-white text-black text-[11px] font-bold flex items-center gap-1"
              >
                <Check className="w-3 h-3" />
                <span>{t.accept}</span>
              </button>
            )}
            {activeNotif.kind === 'watch_invite' && activeNotif.watchInvite && (
              <button
                type="button"
                onClick={(e) => {
                  e.stopPropagation();
                  onJoinPartyCode(activeNotif.watchInvite!.room_id);
                  dismissTopNotification(activeNotif.id);
                }}
                className="px-3 py-1 rounded-full bg-white text-black text-[11px] font-bold flex items-center gap-1"
              >
                <Play className="w-3 h-3 fill-black" />
                <span>{t.joinNow}</span>
              </button>
            )}
            <button
              type="button"
              onClick={(e) => {
                e.stopPropagation();
                if (activeNotif.kind === 'recommendation' && activeNotif.recommendation) {
                  const rec = activeNotif.recommendation;
                  openDetails({
                    anime_id: rec.media_id,
                    anilist_id: rec.media_id.split(':')[0],
                    miruro_id: rec.media_id.split(':')[1] || '',
                    mal_id: rec.media_id.split(':')[2] || '',
                    title: rec.title,
                    cover_url: rec.poster_url,
                    genres: [],
                    media_kind: rec.media_type === 'movie' ? 'Movie' : rec.media_type === 'series' ? 'Series' : 'Anime',
                  });
                } else {
                  onOpenSocial();
                }
                dismissTopNotification(activeNotif.id);
              }}
              className="px-3 py-1 rounded-full bg-white/10 text-zinc-200 hover:bg-white/20 text-[11px] font-semibold"
            >
              {activeNotif.kind === 'recommendation' ? t.open : t.view}
            </button>
          </div>
        </AutoDismissSlideCard>
      )}

      {toasts.map((toast: ToastItem) => (
        <AutoDismissSlideCard
          key={toast.id}
          id={toast.id}
          onDismiss={() => dismissToast(toast.id)}
          className={`glass-pill px-4 py-2 rounded-full text-xs font-semibold flex items-center gap-2 ${
            toast.tone === 'error'
              ? 'text-red-300 border-red-400/40'
              : toast.tone === 'success'
                ? 'text-emerald-300 border-emerald-400/40'
                : 'text-white'
          }`}
        >
          <span>{toast.message}</span>
        </AutoDismissSlideCard>
      ))}
    </div>
  );
};
