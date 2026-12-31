import React, { useEffect, useMemo, useState } from 'react';
import { Megaphone, Play, Users, X } from 'lucide-react';
import { MediaCard } from '../components/MediaCard';
import { fetchAnimeDiscoveryFeed, fetchCinemaCategory } from '../services/media';
import { extractAnilistId } from '../services/sync';
import { useApp } from '../state/AppContext';
import type { AnimeSearchResult, DiscoveryFeed } from '../types/ema';

interface HomeViewProps {
  onOpenDiscover: () => void;
  onJoinPartyCode: (code: string) => void;
}

export const HomeView: React.FC<HomeViewProps> = ({ onOpenDiscover, onJoinPartyCode }) => {
  const { t, lang, library, history, cwHidden, hideContinueWatching, openDetails, broadcast, dismissBroadcast, openPlayer, defaultMode } = useApp();
  const [animeFeed, setAnimeFeed] = useState<DiscoveryFeed | null>(null);
  const [movies, setMovies] = useState<AnimeSearchResult[]>([]);
  const [series, setSeries] = useState<AnimeSearchResult[]>([]);
  const [loading, setLoading] = useState(true);
  const [quickCode, setQuickCode] = useState('');

  useEffect(() => {
    let active = true;
    setLoading(true);
    Promise.allSettled([
      fetchAnimeDiscoveryFeed(),
      fetchCinemaCategory('Movie', 'trending'),
      fetchCinemaCategory('Series', 'trending'),
    ]).then(([aRes, mRes, sRes]) => {
      if (!active) return;
      if (aRes.status === 'fulfilled') setAnimeFeed(aRes.value);
      if (mRes.status === 'fulfilled') setMovies(mRes.value.slice(0, 16));
      if (sRes.status === 'fulfilled') setSeries(sRes.value.slice(0, 16));
      setLoading(false);
    });
    return () => {
      active = false;
    };
  }, []);

  const continueWatching = useMemo(() => {
    const seen = new Set<string>();
    const out: Array<{ item: AnimeSearchResult; ep: string; ts: number; progress: number; posStr?: string }> = [];
    for (const h of history) {
      const cid = extractAnilistId(h.anilist_id);
      if (!cid || seen.has(cid)) continue;
      const hidden = cwHidden[cid];
      if (hidden && hidden.hidden_at >= h.timestamp) continue;
      seen.add(cid);
      const cat = library.catalog[cid];
      const kind = cid.startsWith('mv_') ? 'Movie' : cid.startsWith('tv_') ? 'Series' : cat?.media_kind || 'Anime';
      const item: AnimeSearchResult = cat || {
        anime_id: cid,
        anilist_id: cid,
        miruro_id: '',
        mal_id: '',
        title: h.title,
        genres: [],
        media_kind: kind,
        imdb_id: cid.startsWith('mv_') || cid.startsWith('tv_') ? cid.slice(3) : null,
      };
      const progress = h.resume?.duration_secs ? Math.min(1, h.resume.pos_secs / h.resume.duration_secs) : 0;
      out.push({ item, ep: h.ep_no, ts: h.timestamp, progress, posStr: h.resume?.pos_str });
      if (out.length >= 16) break;
    }
    return out;
  }, [history, cwHidden, library.catalog]);

  const hero = animeFeed?.trending?.[0] || animeFeed?.latest_releases?.[0] || movies[0];

  const renderRow = (title: string, items: AnimeSearchResult[], onAll?: () => void) => {
    if (!items.length && !loading) return null;
    return (
      <section className="mt-8">
        <div className="flex items-center justify-between px-4 sm:px-6 mb-3.5">
          <h2 className="text-lg sm:text-xl font-bold text-white">{title}</h2>
          {onAll && (
            <button onClick={onAll} className="text-xs font-medium text-zinc-400 hover:text-white transition">
              {t.seeAll}
            </button>
          )}
        </div>
        <div className="flex gap-3.5 overflow-x-auto no-scrollbar px-4 sm:px-6 pb-2">
          {loading && !items.length
            ? Array.from({ length: 6 }).map((_, i) => (
                <div key={i} className="w-[138px] sm:w-[158px] aspect-[2/3] rounded-2xl bg-zinc-900/80 animate-pulse shrink-0 border border-white/5" />
              ))
            : items.map((item) => <MediaCard key={item.anilist_id} item={item} onClick={openDetails} compact />)}
        </div>
      </section>
    );
  };

  return (
    <div className="pb-6">
      {/* Admin Broadcast Banner */}
      {broadcast && (
        <div className="mx-4 sm:mx-6 mt-3 glass-card rounded-2xl p-4 border border-white/20 flex items-start gap-3">
          <Megaphone className="w-5 h-5 text-white shrink-0 mt-0.5" />
          <div className="flex-1 min-w-0">
            <div className="text-sm font-bold text-white">{broadcast.title}</div>
            <div className="text-xs text-zinc-300 mt-1">{broadcast.body}</div>
            {broadcast.action_url && (
              <a
                href={broadcast.action_url}
                target="_blank"
                rel="noopener noreferrer"
                className="inline-block mt-2 text-xs font-semibold text-white underline underline-offset-4"
              >
                {broadcast.action_label || 'Open Link'}
              </a>
            )}
          </div>
          <button onClick={dismissBroadcast} className="p-1 text-zinc-400 hover:text-white">
            <X className="w-4 h-4" />
          </button>
        </div>
      )}

      {/* Hero Spotlight */}
      {hero && (
        <div className="relative mx-4 sm:mx-6 mt-4 rounded-3xl overflow-hidden border border-white/10 min-h-[260px] sm:min-h-[340px] flex items-end bg-[#0E0E11]">
          {(hero.banner_url || hero.cover_url) && (
            <img
              src={hero.banner_url || hero.cover_url || ''}
              alt={hero.title}
              className="absolute inset-0 w-full h-full object-cover opacity-55"
            />
          )}
          <div className="absolute inset-0 bg-gradient-to-t from-black via-black/65 to-transparent" />
          <div className="relative z-10 p-5 sm:p-8 max-w-2xl">
            <div className="inline-flex items-center gap-2 px-2.5 py-1 rounded-full bg-black/70 border border-white/15 text-[11px] font-medium text-zinc-200 mb-3">
              <span>{t.trendingAnime}</span>
              {hero.score ? <span>• ★ {(hero.score / 10).toFixed(1)}</span> : null}
            </div>
            <h1 className="text-2xl sm:text-4xl font-extrabold text-white leading-tight line-clamp-2">{hero.title}</h1>
            {hero.description && (
              <p className="text-xs sm:text-sm text-zinc-300 mt-2 line-clamp-2">{hero.description}</p>
            )}
            <div className="mt-4 flex flex-wrap items-center gap-2.5">
              <button
                onClick={() => openDetails(hero)}
                className="px-5 py-2.5 rounded-xl bg-[var(--accent)] text-[var(--on-accent)] font-bold text-sm hover:opacity-90 transition flex items-center gap-2"
              >
                <Play className="w-4 h-4 fill-current" />
                <span>{t.play}</span>
              </button>
              <form
                onSubmit={(e) => {
                  e.preventDefault();
                  if (quickCode.trim()) onJoinPartyCode(quickCode.trim().toUpperCase());
                }}
                className="flex items-center gap-1.5 glass-card rounded-xl px-2.5 py-1.5"
              >
                <Users className="w-4 h-4 text-zinc-300" />
                <input
                  value={quickCode}
                  onChange={(e) => setQuickCode(e.target.value.toUpperCase())}
                  placeholder={t.roomCode}
                  maxLength={8}
                  className="bg-transparent text-xs text-white placeholder-zinc-500 w-24 outline-none"
                />
                <button type="submit" className="text-xs font-semibold text-white hover:text-zinc-300 px-1.5">
                  {t.joinParty}
                </button>
              </form>
            </div>
          </div>
        </div>
      )}

      {/* Continue Watching */}
      {continueWatching.length > 0 && (
        <section className="mt-8">
          <div className="flex items-center justify-between px-4 sm:px-6 mb-3.5">
            <h2 className="text-lg sm:text-xl font-bold text-white">{t.continueWatching}</h2>
          </div>
          <div className="flex gap-3.5 overflow-x-auto no-scrollbar px-4 sm:px-6 pb-2">
            {continueWatching.map(({ item, ep, ts, progress, posStr }) => (
              <div key={`${item.anilist_id}-${ep}`} className="relative shrink-0 w-[144px] sm:w-[164px]">
                <button
                  onClick={(e) => {
                    e.stopPropagation();
                    hideContinueWatching(item.anilist_id, ep, ts);
                  }}
                  title={t.dismiss}
                  className="absolute top-2 start-2 z-10 w-6 h-6 rounded-full bg-black/80 border border-white/15 flex items-center justify-center text-zinc-300 hover:text-white hover:bg-black"
                >
                  <X className="w-3.5 h-3.5" />
                </button>
                <MediaCard
                  item={item}
                  compact
                  progress={progress}
                  subtitle={`${lang === 'ar' ? 'حلقة' : 'EP'} ${ep}${posStr ? ` • ${posStr}` : ''}`}
                  onClick={() => openPlayer({ media: item, episode: ep, episodeList: [ep], mode: defaultMode })}
                />
              </div>
            ))}
          </div>
        </section>
      )}

      {renderRow(t.latestAnime, animeFeed?.latest_releases || [], onOpenDiscover)}
      {renderRow(t.trendingAnime, animeFeed?.trending || [], onOpenDiscover)}
      {renderRow(t.topRatedAnime, animeFeed?.top_rated || [], onOpenDiscover)}
      {renderRow(t.trendingMovies, movies, onOpenDiscover)}
      {renderRow(t.trendingSeries, series, onOpenDiscover)}
    </div>
  );
};
