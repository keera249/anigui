import React, { useCallback, useEffect, useState } from 'react';
import { Loader2, Search, SlidersHorizontal, X } from 'lucide-react';
import { MediaCard } from '../components/MediaCard';
import { GENRE_CATALOG } from '../lib/i18n';
import { fetchAnimeFiltered, fetchCinemaFiltered } from '../services/media';
import { useApp } from '../state/AppContext';
import type { AnimeSearchResult, MediaFilter, SearchFilters } from '../types/ema';

const DEFAULT_FILTERS: SearchFilters = {
  genres: [],
  status: 'any',
  year: '',
  minRating: 0,
  sort: 'popular',
  animeFormat: 'any',
};

export const DiscoverView: React.FC = () => {
  const { t, lang, openDetails } = useApp();
  const [query, setQuery] = useState('');
  const [debouncedQ, setDebouncedQ] = useState('');
  const [mediaFilter, setMediaFilter] = useState<MediaFilter>('all');
  const [filters, setFilters] = useState<SearchFilters>(DEFAULT_FILTERS);
  const [showFilters, setShowFilters] = useState(false);
  const [items, setItems] = useState<AnimeSearchResult[]>([]);
  const [page, setPage] = useState(1);
  const [hasMore, setHasMore] = useState(false);
  const [loading, setLoading] = useState(false);

  useEffect(() => {
    const id = window.setTimeout(() => setDebouncedQ(query), 380);
    return () => window.clearTimeout(id);
  }, [query]);

  const load = useCallback(
    async (nextPage: number, append: boolean) => {
      setLoading(true);
      try {
        const skip = (nextPage - 1) * 50;
        let combined: AnimeSearchResult[] = [];
        let more = false;

        if (mediaFilter === 'anime') {
          const r = await fetchAnimeFiltered(debouncedQ, filters, nextPage, 24);
          combined = r.items;
          more = r.hasMore;
        } else if (mediaFilter === 'movie') {
          const r = await fetchCinemaFiltered('Movie', debouncedQ, filters, skip);
          combined = r.items;
          more = r.hasMore;
        } else if (mediaFilter === 'series') {
          const r = await fetchCinemaFiltered('Series', debouncedQ, filters, skip);
          combined = r.items;
          more = r.hasMore;
        } else {
          const [a, m, s] = await Promise.allSettled([
            fetchAnimeFiltered(debouncedQ, filters, nextPage, 16),
            fetchCinemaFiltered('Movie', debouncedQ, filters, skip),
            fetchCinemaFiltered('Series', debouncedQ, filters, skip),
          ]);
          const seen = new Set<string>();
          for (const res of [a, m, s]) {
            if (res.status === 'fulfilled') {
              more = more || res.value.hasMore;
              for (const it of res.value.items.slice(0, debouncedQ ? 12 : 12)) {
                if (!seen.has(it.anilist_id)) {
                  seen.add(it.anilist_id);
                  combined.push(it);
                }
              }
            }
          }
        }

        setItems((prev) => {
          if (!append) return combined;
          const seen = new Set(prev.map((x) => x.anilist_id));
          return [...prev, ...combined.filter((x) => !seen.has(x.anilist_id))];
        });
        setHasMore(more);
        setPage(nextPage);
      } finally {
        setLoading(false);
      }
    },
    [debouncedQ, mediaFilter, filters],
  );

  useEffect(() => {
    void load(1, false);
  }, [load]);

  const activeFilterCount =
    filters.genres.length +
    (filters.status !== 'any' ? 1 : 0) +
    (filters.year ? 1 : 0) +
    (filters.minRating > 0 ? 1 : 0) +
    (filters.animeFormat !== 'any' ? 1 : 0);

  return (
    <div className="px-4 sm:px-6 pt-4 pb-8 max-w-6xl mx-auto">
      {/* Search + Filter Bar */}
      <div className="flex items-center gap-2.5">
        <div className="flex-1 glass-card rounded-2xl px-4 py-3 flex items-center gap-2.5 focus-within:border-white/35 transition">
          <Search className="w-4 h-4 text-zinc-400 shrink-0" />
          <input
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder={t.searchPlaceholder}
            className="w-full bg-transparent text-sm text-white placeholder-zinc-500 outline-none"
          />
          {query && (
            <button onClick={() => setQuery('')} className="text-zinc-400 hover:text-white">
              <X className="w-4 h-4" />
            </button>
          )}
        </div>
        <button
          onClick={() => setShowFilters((v) => !v)}
          className={`glass-card px-4 py-3 rounded-2xl text-sm font-medium flex items-center gap-2 transition ${
            showFilters || activeFilterCount > 0 ? 'border-white/40 text-white' : 'text-zinc-300'
          }`}
        >
          <SlidersHorizontal className="w-4 h-4" />
          <span className="hidden sm:inline">{t.filters}</span>
          {activeFilterCount > 0 && (
            <span className="px-1.5 py-0.5 text-[10px] rounded-full bg-white text-black font-bold">{activeFilterCount}</span>
          )}
        </button>
      </div>

      {/* Media Kind Tabs */}
      <div className="flex items-center gap-2 mt-4 overflow-x-auto no-scrollbar">
        {(['all', 'anime', 'movie', 'series'] as MediaFilter[]).map((mf) => {
          const label = mf === 'all' ? t.all : mf === 'anime' ? t.anime : mf === 'movie' ? t.movies : t.series;
          const active = mediaFilter === mf;
          return (
            <button
              key={mf}
              onClick={() => setMediaFilter(mf)}
              className={`px-4 py-1.5 rounded-full text-xs font-semibold transition shrink-0 ${
                active ? 'bg-[var(--accent)] text-[var(--on-accent)]' : 'glass-card text-zinc-300 hover:text-white'
              }`}
            >
              {label}
            </button>
          );
        })}
      </div>

      {/* Filter Drawer */}
      {showFilters && (
        <div className="glass-card rounded-3xl p-5 mt-4 space-y-4">
          <div>
            <div className="text-xs font-semibold text-zinc-400 mb-2">{t.genres}</div>
            <div className="flex flex-wrap gap-2">
              {GENRE_CATALOG.map((g) => {
                const selected = filters.genres.includes(g.key);
                return (
                  <button
                    key={g.key}
                    onClick={() =>
                      setFilters((prev) => ({
                        ...prev,
                        genres: selected ? prev.genres.filter((x) => x !== g.key) : [...prev.genres, g.key],
                      }))
                    }
                    className={`px-3 py-1 rounded-full text-xs font-medium transition ${
                      selected ? 'bg-white text-black' : 'bg-white/[0.06] text-zinc-300 hover:bg-white/[0.12]'
                    }`}
                  >
                    {lang === 'ar' ? g.labelAr : g.labelEn}
                  </button>
                );
              })}
            </div>
          </div>

          <div className="grid grid-cols-2 sm:grid-cols-4 gap-3">
            <label className="block">
              <span className="text-xs text-zinc-400 block mb-1">{t.sortBy}</span>
              <select
                value={filters.sort}
                onChange={(e) => setFilters((p) => ({ ...p, sort: e.target.value as SearchFilters['sort'] }))}
                className="w-full bg-black border border-white/15 rounded-xl px-3 py-2 text-xs text-white outline-none"
              >
                <option value="popular">{t.mostPopular}</option>
                <option value="top_rated">{t.topRated}</option>
                <option value="newest">{t.newest}</option>
              </select>
            </label>
            <label className="block">
              <span className="text-xs text-zinc-400 block mb-1">{t.status}</span>
              <select
                value={filters.status}
                onChange={(e) => setFilters((p) => ({ ...p, status: e.target.value as SearchFilters['status'] }))}
                className="w-full bg-black border border-white/15 rounded-xl px-3 py-2 text-xs text-white outline-none"
              >
                <option value="any">{t.any}</option>
                <option value="ongoing">{t.ongoing}</option>
                <option value="completed">{t.completed}</option>
              </select>
            </label>
            <label className="block">
              <span className="text-xs text-zinc-400 block mb-1">{t.year}</span>
              <select
                value={filters.year}
                onChange={(e) => setFilters((p) => ({ ...p, year: e.target.value }))}
                className="w-full bg-black border border-white/15 rounded-xl px-3 py-2 text-xs text-white outline-none"
              >
                <option value="">{t.any}</option>
                <option value="2026">2026</option>
                <option value="2025">2025</option>
                <option value="2024">2024</option>
                <option value="2020-2026">2020–2026</option>
                <option value="2010-2019">2010–2019</option>
                <option value="<2010">&lt; 2010</option>
              </select>
            </label>
            <label className="block">
              <span className="text-xs text-zinc-400 block mb-1">{t.minRating}</span>
              <select
                value={filters.minRating}
                onChange={(e) => setFilters((p) => ({ ...p, minRating: Number(e.target.value) }))}
                className="w-full bg-black border border-white/15 rounded-xl px-3 py-2 text-xs text-white outline-none"
              >
                <option value={0}>{t.any}</option>
                <option value={60}>6.0+</option>
                <option value={70}>7.0+</option>
                <option value={80}>8.0+</option>
                <option value={85}>8.5+</option>
              </select>
            </label>
          </div>

          {activeFilterCount > 0 && (
            <button onClick={() => setFilters(DEFAULT_FILTERS)} className="text-xs text-zinc-400 hover:text-white underline">
              {lang === 'ar' ? 'مسح جميع الفلاتر' : 'Reset all filters'}
            </button>
          )}
        </div>
      )}

      {/* Results Grid */}
      <div className="mt-6 grid grid-cols-2 sm:grid-cols-4 md:grid-cols-5 lg:grid-cols-6 gap-3.5 sm:gap-4">
        {items.map((item) => (
          <MediaCard key={item.anilist_id} item={item} onClick={openDetails} />
        ))}
      </div>

      {!loading && items.length === 0 && (
        <div className="text-center py-20 text-zinc-500 text-sm">{t.noResults}</div>
      )}

      {loading && (
        <div className="flex justify-center py-10">
          <Loader2 className="w-6 h-6 text-white animate-spin" />
        </div>
      )}

      {!loading && hasMore && (
        <div className="flex justify-center mt-8">
          <button
            onClick={() => void load(page + 1, true)}
            className="glass-card px-6 py-2.5 rounded-full text-sm font-semibold text-white hover:border-white/35 transition"
          >
            {t.loadMore}
          </button>
        </div>
      )}
    </div>
  );
};
