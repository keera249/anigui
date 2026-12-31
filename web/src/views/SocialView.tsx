import React, { useEffect, useState } from 'react';
import { Check, Lock, Play, RefreshCw, Sparkles, Trash2, UserMinus, UserPlus, Users, X } from 'lucide-react';
import { computeTasteMatch, computeWatchStats } from '../services/stats';
import {
  deleteRecommendation,
  dismissWatchPartyInvite,
  fetchFriendLibrary,
  markRecommendationsRead,
  removeFriend,
  respondFriendRequest,
  sendFriendRequest,
} from '../services/sync';
import { useApp } from '../state/AppContext';
import type { AnimeSearchResult, FriendEntry, FriendHistoryItem, LibraryState } from '../types/ema';

export const SocialView: React.FC<{ onJoinPartyCode: (code: string) => void; onGoProfile: () => void }> = ({
  onJoinPartyCode,
  onGoProfile,
}) => {
  const { t, lang, session, socialInbox, refreshSocialInbox, library, history, openDetails, openPlayer, showToast, defaultMode } = useApp();
  const [friendUsername, setFriendUsername] = useState('');
  const [joinCode, setJoinCode] = useState('');
  const [selectedFriend, setSelectedFriend] = useState<{
    entry: FriendEntry;
    locked: boolean;
    lib?: LibraryState;
    hist?: FriendHistoryItem[];
  } | null>(null);
  const [loadingFriend, setLoadingFriend] = useState(false);

  useEffect(() => {
    if (session) void refreshSocialInbox();
  }, [session, refreshSocialInbox]);

  if (!session) {
    return (
      <div className="px-4 sm:px-6 pt-8 pb-8 max-w-2xl mx-auto space-y-5">
        <div className="glass-card rounded-3xl p-8 text-center">
          <Users className="w-10 h-10 text-zinc-400 mx-auto mb-3" />
          <div className="text-base font-bold text-white">{t.friends} &amp; Watch Party</div>
          <p className="text-sm text-zinc-400 mt-2">{t.guestModeNote}</p>
          <button onClick={onGoProfile} className="mt-5 px-6 py-2.5 rounded-xl bg-white text-black font-bold text-sm">
            {t.signIn}
          </button>
        </div>

        <form
          onSubmit={(e) => {
            e.preventDefault();
            if (joinCode.trim()) onJoinPartyCode(joinCode.trim().toUpperCase());
          }}
          className="glass-card rounded-2xl p-4 flex items-center gap-2.5"
        >
          <input
            value={joinCode}
            onChange={(e) => setJoinCode(e.target.value.toUpperCase())}
            placeholder={t.roomCode}
            className="flex-1 bg-transparent text-sm text-white placeholder-zinc-500 outline-none px-2"
          />
          <button type="submit" className="px-4 py-2 rounded-xl bg-white text-black text-xs font-bold">
            {t.joinParty}
          </button>
        </form>
      </div>
    );
  }

  const handleAddFriend = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!friendUsername.trim()) return;
    const res = await sendFriendRequest(session, friendUsername);
    if (res.ok) {
      showToast(lang === 'ar' ? 'تم إرسال الطلب' : `Friend request: ${res.status || 'sent'}`, 'success');
      setFriendUsername('');
      void refreshSocialInbox();
    } else {
      showToast(res.error || 'Error', 'error');
    }
  };

  const inspectFriend = async (friend: FriendEntry) => {
    setLoadingFriend(true);
    const res = await fetchFriendLibrary(session, friend.id);
    setLoadingFriend(false);
    if (!res.ok) {
      showToast(res.error || 'Failed to load friend library', 'error');
      return;
    }
    setSelectedFriend({
      entry: friend,
      locked: Boolean(res.locked),
      lib: res.library,
      hist: res.history,
    });
  };

  return (
    <div className="px-4 sm:px-6 pt-4 pb-8 max-w-4xl mx-auto space-y-6">
      {/* Header + Join Watch Party */}
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h1 className="text-xl font-bold text-white flex items-center gap-2">
          <Users className="w-5 h-5" />
          <span>{t.friends} &amp; Watch Party</span>
        </h1>
        <button
          onClick={() => void refreshSocialInbox()}
          className="glass-card px-3 py-1.5 rounded-full text-xs text-zinc-300 hover:text-white flex items-center gap-1.5"
        >
          <RefreshCw className="w-3.5 h-3.5" />
          <span>{lang === 'ar' ? 'تحديث' : 'Refresh'}</span>
        </button>
      </div>

      {/* Join Watch Party by code */}
      <form
        onSubmit={(e) => {
          e.preventDefault();
          if (joinCode.trim()) onJoinPartyCode(joinCode.trim().toUpperCase());
        }}
        className="glass-card rounded-2xl p-3.5 flex items-center gap-2.5"
      >
        <input
          value={joinCode}
          onChange={(e) => setJoinCode(e.target.value.toUpperCase())}
          placeholder={t.roomCode}
          maxLength={8}
          className="flex-1 bg-transparent text-sm text-white placeholder-zinc-500 outline-none px-2 uppercase tracking-widest"
        />
        <button type="submit" className="px-5 py-2 rounded-xl bg-[var(--accent)] text-[var(--on-accent)] text-xs font-bold">
          {t.joinParty}
        </button>
      </form>

      {/* Active Watch Invites */}
      {(socialInbox?.watch_invites?.length || 0) > 0 && (
        <section className="space-y-2.5">
          <h2 className="text-sm font-bold text-zinc-200">{t.watchInvites}</h2>
          {socialInbox!.watch_invites.map((inv) => (
            <div key={inv.id} className="glass-card rounded-2xl p-3.5 flex items-center gap-3 border-white/25">
              {inv.poster_url && <img src={inv.poster_url} alt={inv.title} className="w-11 h-16 rounded-lg object-cover" />}
              <div className="flex-1 min-w-0">
                <div className="text-sm font-bold text-white truncate">{inv.title}</div>
                <div className="text-xs text-zinc-400">
                  {inv.sender_name} • {inv.episode_label || `EP ${inv.episode_number || 1}`} • #{inv.room_id}
                </div>
              </div>
              <button
                onClick={() => {
                  const media: AnimeSearchResult = {
                    anime_id: inv.media_id,
                    anilist_id: inv.media_id.split(':')[0],
                    miruro_id: inv.media_id.split(':')[1] || '',
                    mal_id: inv.media_id.split(':')[2] || '',
                    title: inv.title,
                    cover_url: inv.poster_url,
                    genres: [],
                    media_kind: inv.media_type === 'movie' ? 'Movie' : inv.media_type === 'series' ? 'Series' : 'Anime',
                  };
                  const ep = inv.episode_label || String(inv.episode_number || 1);
                  openPlayer({ media, episode: ep, episodeList: [ep], mode: defaultMode, joinRoomId: inv.room_id, preferredSourceId: inv.source_id || undefined });
                  void dismissWatchPartyInvite(session, inv.id).then(refreshSocialInbox);
                }}
                className="px-3.5 py-2 rounded-xl bg-white text-black text-xs font-bold flex items-center gap-1"
              >
                <Play className="w-3.5 h-3.5 fill-black" />
                <span>{t.joinParty}</span>
              </button>
              <button
                onClick={() => void dismissWatchPartyInvite(session, inv.id).then(refreshSocialInbox)}
                className="p-2 text-zinc-400 hover:text-white"
              >
                <X className="w-4 h-4" />
              </button>
            </div>
          ))}
        </section>
      )}

      {/* Add Friend */}
      <form onSubmit={handleAddFriend} className="glass-card rounded-2xl p-3.5 flex items-center gap-2.5">
        <UserPlus className="w-4 h-4 text-zinc-400 mx-1" />
        <input
          value={friendUsername}
          onChange={(e) => setFriendUsername(e.target.value)}
          placeholder={t.addFriend + ' (' + t.username + ')'}
          className="flex-1 bg-transparent text-sm text-white placeholder-zinc-500 outline-none"
        />
        <button type="submit" className="px-4 py-2 rounded-xl bg-white/10 hover:bg-white/20 text-white text-xs font-semibold">
          {t.addFriend}
        </button>
      </form>

      {/* Incoming Friend Requests */}
      {(socialInbox?.incoming_requests?.length || 0) > 0 && (
        <section className="space-y-2">
          <h2 className="text-sm font-bold text-zinc-200">{t.requests}</h2>
          {socialInbox!.incoming_requests.map((r) => (
            <div key={r.friendship_id} className="glass-card rounded-2xl p-3 flex items-center justify-between gap-3">
              <div className="flex items-center gap-3">
                <img src={r.avatar || '/avatars/kitsune_mask.jpg'} alt={r.name} className="w-9 h-9 rounded-full object-cover" />
                <div>
                  <div className="text-sm font-semibold text-white">{r.name}</div>
                  <div className="text-[11px] text-zinc-400">@{r.user_id}</div>
                </div>
              </div>
              <div className="flex items-center gap-2">
                <button
                  onClick={() => void respondFriendRequest(session, r.friendship_id, 'accept').then(refreshSocialInbox)}
                  className="p-2 rounded-xl bg-emerald-500/20 text-emerald-300 hover:bg-emerald-500/30"
                >
                  <Check className="w-4 h-4" />
                </button>
                <button
                  onClick={() => void respondFriendRequest(session, r.friendship_id, 'reject').then(refreshSocialInbox)}
                  className="p-2 rounded-xl bg-red-500/15 text-red-300 hover:bg-red-500/25"
                >
                  <X className="w-4 h-4" />
                </button>
              </div>
            </div>
          ))}
        </section>
      )}

      {/* Friends List */}
      <section className="space-y-2.5">
        <h2 className="text-sm font-bold text-zinc-200">
          {t.friends} ({socialInbox?.friends?.length || 0})
        </h2>
        <div className="grid sm:grid-cols-2 gap-3">
          {(socialInbox?.friends || []).map((f) => (
            <div key={f.id} className="glass-card rounded-2xl p-3.5 flex items-center justify-between gap-3">
              <button onClick={() => void inspectFriend(f)} className="flex items-center gap-3 flex-1 text-start min-w-0">
                <img src={f.avatar || '/avatars/shadow_shinobi.jpg'} alt={f.name} className="w-10 h-10 rounded-full object-cover border border-white/10" />
                <div className="min-w-0">
                  <div className="text-sm font-bold text-white truncate">{f.name}</div>
                  <div className="text-[11px] text-zinc-400">@{f.id}</div>
                </div>
              </button>
              <button
                onClick={() => {
                  void removeFriend(session, f.id).then(refreshSocialInbox);
                }}
                className="p-2 text-zinc-500 hover:text-red-400 transition"
                title="Remove"
              >
                <UserMinus className="w-4 h-4" />
              </button>
            </div>
          ))}
        </div>
      </section>

      {/* Recommendations Inbox */}
      {(socialInbox?.recommendations?.length || 0) > 0 && (
        <section className="space-y-2.5">
          <div className="flex items-center justify-between">
            <h2 className="text-sm font-bold text-zinc-200">{t.inbox}</h2>
            <button
              onClick={() => void markRecommendationsRead(session, [], true).then(refreshSocialInbox)}
              className="text-xs text-zinc-400 hover:text-white"
            >
              {lang === 'ar' ? 'تحديد الكل كمقروء' : 'Mark all read'}
            </button>
          </div>
          {socialInbox!.recommendations.map((rec) => (
            <div key={rec.id} className={`glass-card rounded-2xl p-3.5 flex items-center gap-3 ${!rec.is_read ? 'border-white/30' : ''}`}>
              {rec.poster_url && <img src={rec.poster_url} alt={rec.title} className="w-10 h-14 rounded-lg object-cover" />}
              <button
                onClick={() => {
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
                  if (!rec.is_read) void markRecommendationsRead(session, [rec.id]).then(refreshSocialInbox);
                }}
                className="flex-1 min-w-0 text-start"
              >
                <div className="text-sm font-bold text-white truncate">{rec.title}</div>
                <div className="text-xs text-zinc-400">{rec.sender_name}{rec.note ? ` — "${rec.note}"` : ''}</div>
              </button>
              <button
                onClick={() => void deleteRecommendation(session, rec.id).then(refreshSocialInbox)}
                className="p-2 text-zinc-500 hover:text-red-400"
              >
                <Trash2 className="w-4 h-4" />
              </button>
            </div>
          ))}
        </section>
      )}

      {/* Friend Library & Taste Match Modal */}
      {(selectedFriend || loadingFriend) && (
        <div className="fixed inset-0 z-50 bg-black/80 backdrop-blur-md flex items-center justify-center p-4" onClick={() => setSelectedFriend(null)}>
          <div className="glass-card rounded-3xl max-w-lg w-full p-6 border border-white/15 max-h-[80vh] overflow-y-auto" onClick={(e) => e.stopPropagation()}>
            {loadingFriend ? (
              <div className="text-center py-8 text-zinc-400 text-sm">{t.loading}</div>
            ) : selectedFriend ? (
              <div className="space-y-4">
                <div className="flex items-center justify-between">
                  <div className="flex items-center gap-3">
                    <img src={selectedFriend.entry.avatar || '/avatars/shadow_shinobi.jpg'} alt="" className="w-12 h-12 rounded-full object-cover" />
                    <div>
                      <div className="text-base font-bold text-white">{selectedFriend.entry.name}</div>
                      <div className="text-xs text-zinc-400">@{selectedFriend.entry.id}</div>
                    </div>
                  </div>
                  <button onClick={() => setSelectedFriend(null)} className="p-2 text-zinc-400 hover:text-white">
                    <X className="w-5 h-5" />
                  </button>
                </div>

                {selectedFriend.locked ? (
                  <div className="bg-white/[0.04] rounded-2xl p-6 text-center text-zinc-400 text-sm flex flex-col items-center gap-2">
                    <Lock className="w-6 h-6 text-zinc-300" />
                    <span>{lang === 'ar' ? 'هذا الحساب مقفل (خاص).' : 'This profile is private (locked).'}</span>
                  </div>
                ) : selectedFriend.lib ? (
                  (() => {
                    const stats = computeWatchStats(
                      selectedFriend.lib,
                      (selectedFriend.hist || []).map((h) => ({ ep_no: h.ep, anilist_id: h.id, title: h.title, timestamp: h.ts })),
                    );
                    const match = computeTasteMatch(library, history, selectedFriend.lib, selectedFriend.hist || []);
                    return (
                      <>
                        <div className="bg-white/[0.05] rounded-2xl p-4 flex items-center justify-between">
                          <div className="flex items-center gap-2 text-sm text-zinc-200 font-semibold">
                            <Sparkles className="w-4 h-4 text-white" />
                            <span>{t.tasteMatch}</span>
                          </div>
                          <span className="text-2xl font-extrabold text-white">{match.percent}%</span>
                        </div>
                        <div className="grid grid-cols-3 gap-2 text-center">
                          <div className="bg-black/40 border border-white/10 rounded-xl p-3">
                            <div className="text-lg font-bold text-white">{stats.total_hours}h</div>
                            <div className="text-[11px] text-zinc-400">{t.hoursWatched}</div>
                          </div>
                          <div className="bg-black/40 border border-white/10 rounded-xl p-3">
                            <div className="text-lg font-bold text-white">{stats.total_episodes_watched}</div>
                            <div className="text-[11px] text-zinc-400">{t.episodesWatched}</div>
                          </div>
                          <div className="bg-black/40 border border-white/10 rounded-xl p-3">
                            <div className="text-lg font-bold text-white">{stats.completion_rate_percent}%</div>
                            <div className="text-[11px] text-zinc-400">{t.completionRate}</div>
                          </div>
                        </div>
                        {match.sharedTitles.length > 0 && (
                          <div>
                            <div className="text-xs text-zinc-400 mb-2">{lang === 'ar' ? 'أعمال مشتركة' : 'Shared Titles'}</div>
                            <div className="flex flex-wrap gap-1.5">
                              {match.sharedTitles.map((st) => (
                                <button
                                  key={st.anilist_id}
                                  onClick={() => {
                                    setSelectedFriend(null);
                                    openDetails(st);
                                  }}
                                  className="px-2.5 py-1 rounded-full bg-white/10 text-xs text-zinc-200 hover:bg-white/20"
                                >
                                  {st.title}
                                </button>
                              ))}
                            </div>
                          </div>
                        )}
                      </>
                    );
                  })()
                ) : null}
              </div>
            ) : null}
          </div>
        </div>
      )}
    </div>
  );
};
