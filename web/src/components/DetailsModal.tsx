import React, { useEffect, useMemo, useState } from 'react';
import { Check, CheckCircle2, Circle, Download, Loader2, Play, Send, Star, X } from 'lucide-react';
import { findGenreLabel } from '../lib/i18n';
import { NextEpisodeCountdownBanner } from './NextEpisodeCountdownBanner';
import {
  fetchAnimeDetailsById,
  fetchAnimeFranchise,
  fetchCinemaMeta,
  fetchMiruroEpisodes,
  resolveMiruroShowId,
} from '../services/media';
import { fetchNextEpisodeInfo } from '../services/nextEpisode';
import { extractAnilistId, sendRecommendation } from '../services/sync';
import { useApp } from '../state/AppContext';
import type { AnimeSearchResult, FranchiseEntry, NextEpisodeInfo, SeriesEpisodeMeta } from '../types/ema';

export const DetailsModal: React.FC = () => {
  const {
    t,
    lang,
    selectedMedia,
    openDetails,
    openPlayer,
    library,
    history,
    isEpisodeWatched,
    setEpisodeWatched,
    setStatusList,
    toggleCollectionItem,
    session,
    socialInbox,
    showToast,
    defaultMode,
    webDownloads,
    startWebDownload,
  } = useApp();

  const [detail, setDetail] = useState<AnimeSearchResult | null>(selectedMedia);
  const [episodes, setEpisodes] = useState<string[]>([]);
  const [seriesMeta, setSeriesMeta] = useState<SeriesEpisodeMeta[]>([]);
  const [selectedSeason, setSelectedSeason] = useState<number>(1);
  const [franchise, setFranchise] = useState<FranchiseEntry[]>([]);
  const [nextEpisode, setNextEpisode] = useState<NextEpisodeInfo | null>(null);
  const [loadingEps, setLoadingEps] = useState(false);
  const [showRec, setShowRec] = useState(false);
  const [recNote, setRecNote] = useState('');
  const [recTargets, setRecTargets] = useState<string[]>([]);

  useEffect(() => {
    if (!selectedMedia) {
      setDetail(null);
      setEpisodes([]);
      setSeriesMeta([]);
      setFranchise([]);
      setNextEpisode(null);
      setShowRec(false);
      return;
    }

    let active = true;
    setDetail(selectedMedia);
    setEpisodes([]);
    setSeriesMeta([]);
    setFranchise([]);
    setNextEpisode(null);
    setLoadingEps(true);

    const loadAll = async () => {
      try {
        if (selectedMedia.media_kind === 'Movie') {
          if (selectedMedia.imdb_id) {
            const { item } = await fetchCinemaMeta(selectedMedia.imdb_id, 'Movie');
            if (active && item) setDetail((prev) => ({ ...(prev || selectedMedia), ...item }));
          }
          if (active) setEpisodes(['1']);
        } else if (selectedMedia.media_kind === 'Series') {
          const imdb = selectedMedia.imdb_id || selectedMedia.anilist_id.replace(/^tv_/, '');
          if (imdb.startsWith('tt')) {
            const { item, episodes: eps } = await fetchCinemaMeta(imdb, 'Series');
            if (!active) return;
            if (item) setDetail((prev) => ({ ...(prev || selectedMedia), ...item }));
            setSeriesMeta(eps);
            setEpisodes(eps.map((e) => e.token));
            if (eps[0]) setSelectedSeason(eps[0].season);
            void fetchNextEpisodeInfo(item ? { ...selectedMedia, ...item } : selectedMedia, eps).then((info) => {
              if (active) setNextEpisode(info);
            });
          }
        } else {
          const [alMeta, rels, miruroEps, nextEp] = await Promise.allSettled([
            fetchAnimeDetailsById(selectedMedia.anilist_id),
            fetchAnimeFranchise(selectedMedia.anilist_id),
            resolveMiruroShowId(selectedMedia).then(async (mid) => {
              const eps = await fetchMiruroEpisodes(mid);
              return { mid, eps };
            }),
            fetchNextEpisodeInfo(selectedMedia),
          ]);
          if (!active) return;
          if (alMeta.status === 'fulfilled' && alMeta.value) {
            setDetail((prev) => ({ ...(prev || selectedMedia), ...alMeta.value! }));
          }
          if (rels.status === 'fulfilled') setFranchise(rels.value);
          if (nextEp.status === 'fulfilled') setNextEpisode(nextEp.value);
          if (miruroEps.status === 'fulfilled') {
            setDetail((prev) => (prev ? { ...prev, miruro_id: miruroEps.value.mid } : prev));
            setEpisodes(miruroEps.value.eps);
          } else if (selectedMedia.total_episodes) {
            setEpisodes(Array.from({ length: Math.min(selectedMedia.total_episodes, 200) }, (_, i) => String(i + 1)));
          }
        }
      } finally {
        if (active) setLoadingEps(false);
      }
    };

    void loadAll();
    return () => {
      active = false;
    };
  }, [selectedMedia]);

  const cid = detail ? extractAnilistId(detail.anilist_id || detail.anime_id) : '';
  const currentStatusId = useMemo(
    () => library.status_lists.find((l) => l.items.some((i) => extractAnilistId(i) === cid))?.id || '',
    [library.status_lists, cid],
  );

  const seasons = useMemo(() => {
    const s = Array.from(new Set(seriesMeta.map((e) => e.season))).sort((a, b) => a - b);
    return s.length > 0 ? s : [1];
  }, [seriesMeta]);

  const visibleEpisodes = useMemo(() => {
    if (detail?.media_kind === 'Series' && seriesMeta.length > 0) {
      return seriesMeta.filter((e) => e.season === selectedSeason).map((e) => ({ token: e.token, label: `E${e.episode}`, title: e.title }));
    }
    return episodes.map((ep) => ({ token: ep, label: `${ep}`, title: '' }));
  }, [detail?.media_kind, seriesMeta, selectedSeason, episodes]);

  if (!selectedMedia || !detail) return null;

  const resumeByEp = new Map<string, number>();
  for (const h of history) {
    if (extractAnilistId(h.anilist_id) === cid && h.resume?.duration_secs) {
      resumeByEp.set(h.ep_no, Math.min(1, h.resume.pos_secs / h.resume.duration_secs));
    }
  }

  const nextEp =
    episodes.find((ep) => !isEpisodeWatched(cid, ep)) || episodes[0] || '1';

  const handlePlay = (ep: string) => {
    openPlayer({
      media: detail,
      episode: ep,
      episodeList: episodes.length > 0 ? episodes : [ep],
      seriesMeta: seriesMeta.length > 0 ? seriesMeta : undefined,
      mode: defaultMode,
    });
    openDetails(null);
  };

  const handleRecommend = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!session || recTargets.length === 0) return;
    const res = await sendRecommendation(session, {
      receiver_ids: recTargets,
      media_id: detail.anime_id || detail.anilist_id,
      media_type: detail.media_kind === 'Movie' ? 'movie' : detail.media_kind === 'Series' ? 'series' : 'anime',
      title: detail.title,
      poster_url: detail.cover_url,
      note: recNote,
    });
    if (res.ok) {
      showToast(lang === 'ar' ? 'تم إرسال الاقتراح!' : 'Recommendation sent!', 'success');
      setShowRec(false);
      setRecNote('');
      setRecTargets([]);
    } else {
      showToast(res.error || 'Error', 'error');
    }
  };

  return (
    <div className="fixed inset-0 z-40 bg-black/85 backdrop-blur-md flex items-end sm:items-center justify-center p-0 sm:p-4" onClick={() => openDetails(null)}>
      <div
        className="w-full sm:max-w-3xl max-h-[92vh] sm:max-h-[88vh] bg-[#0B0B0E] border border-white/15 rounded-t-3xl sm:rounded-3xl overflow-y-auto shadow-2xl"
        onClick={(e) => e.stopPropagation()}
      >
        {/* Banner */}
        <div className="relative h-52 sm:h-64 bg-black overflow-hidden">
          {(detail.banner_url || detail.cover_url) && (
            <img src={detail.banner_url || detail.cover_url || ''} alt={detail.title} className="w-full h-full object-cover opacity-55" />
          )}
          <div className="absolute inset-0 bg-gradient-to-t from-[#0B0B0E] via-[#0B0B0E]/45 to-transparent" />
          <button
            onClick={() => openDetails(null)}
            className="absolute top-4 end-4 w-9 h-9 rounded-full bg-black/75 border border-white/15 flex items-center justify-center text-white hover:bg-black"
          >
            <X className="w-5 h-5" />
          </button>

          <div className="absolute bottom-4 inset-x-5 flex items-end gap-4">
            {detail.cover_url && (
              <img src={detail.cover_url} alt={detail.title} className="w-24 sm:w-28 aspect-[2/3] rounded-2xl object-cover border border-white/20 shadow-xl shrink-0" />
            )}
            <div className="flex-1 min-w-0 pb-1">
              <div className="flex flex-wrap items-center gap-2 text-[11px] text-zinc-300 mb-1">
                <span className="px-2 py-0.5 rounded bg-white/15 font-semibold">{detail.media_kind.toUpperCase()}</span>
                {detail.season_year && <span>{detail.season_year}</span>}
                {detail.score ? (
                  <span className="flex items-center gap-1">
                    <Star className="w-3 h-3 fill-amber-400 text-amber-400" />
                    {(detail.score / 10).toFixed(1)}
                  </span>
                ) : null}
              </div>
              <h2 className="text-xl sm:text-2xl font-extrabold text-white line-clamp-2">{detail.title}</h2>
            </div>
          </div>
        </div>

        {/* Body */}
        <div className="p-5 sm:p-6 space-y-5">
          {/* Primary Actions */}
          <div className="flex flex-wrap items-center gap-2.5">
            <button
              onClick={() => handlePlay(nextEp)}
              className="px-6 py-3 rounded-2xl bg-[var(--accent)] text-[var(--on-accent)] font-bold text-sm hover:opacity-90 transition flex items-center gap-2"
            >
              <Play className="w-4 h-4 fill-current" />
              <span>{detail.media_kind === 'Movie' ? t.play : `${t.play} ${nextEp}`}</span>
            </button>

            <button
              onClick={() => startWebDownload(detail, detail.media_kind === 'Movie' ? '1' : nextEp, defaultMode)}
              className="glass-card rounded-2xl px-4 py-3 text-xs font-semibold text-zinc-100 hover:border-white/30 flex items-center gap-1.5"
            >
              <Download className="w-3.5 h-3.5" />
              <span>{detail.media_kind === 'Movie' ? t.download : `${t.download} ${nextEp}`}</span>
            </button>

            <select
              value={currentStatusId}
              onChange={(e) => setStatusList(detail, e.target.value || null)}
              className="glass-card rounded-2xl px-4 py-3 text-xs font-semibold text-white outline-none bg-[#0E0E11]"
            >
              <option value="">{lang === 'ar' ? '+ إضافة إلى قائمة' : '+ Add to list'}</option>
              {library.status_lists.map((l) => (
                <option key={l.id} value={l.id}>
                  {l.name}
                </option>
              ))}
            </select>

            {session && (socialInbox?.friends?.length || 0) > 0 && (
              <button
                onClick={() => setShowRec((v) => !v)}
                className="glass-card rounded-2xl px-4 py-3 text-xs font-semibold text-zinc-200 hover:border-white/30 flex items-center gap-1.5"
              >
                <Send className="w-3.5 h-3.5" />
                <span>{t.recommend}</span>
              </button>
            )}
          </div>

          {/* Recommend Drawer */}
          {showRec && socialInbox && (
            <form onSubmit={handleRecommend} className="glass-card rounded-2xl p-4 space-y-3">
              <div className="flex flex-wrap gap-2">
                {socialInbox.friends.map((f) => {
                  const sel = recTargets.includes(f.id);
                  return (
                    <button
                      type="button"
                      key={f.id}
                      onClick={() => setRecTargets((p) => (sel ? p.filter((x) => x !== f.id) : [...p, f.id]))}
                      className={`px-3 py-1 rounded-full text-xs font-medium ${sel ? 'bg-white text-black' : 'bg-white/10 text-zinc-300'}`}
                    >
                      {f.name}
                    </button>
                  );
                })}
              </div>
              <div className="flex gap-2">
                <input
                  value={recNote}
                  onChange={(e) => setRecNote(e.target.value)}
                  maxLength={80}
                  placeholder={lang === 'ar' ? 'ملاحظة قصيرة...' : 'Short note...'}
                  className="flex-1 bg-black border border-white/15 rounded-xl px-3 py-2 text-xs text-white outline-none"
                />
                <button type="submit" className="px-4 py-2 rounded-xl bg-white text-black text-xs font-bold">
                  {t.save}
                </button>
              </div>
            </form>
          )}

          {/* Collections Chips */}
          {library.collections.length > 0 && (
            <div className="flex flex-wrap gap-1.5">
              {library.collections.map((c) => {
                const inCol = c.items.includes(cid);
                return (
                  <button
                    key={c.id}
                    onClick={() => toggleCollectionItem(detail, c.id)}
                    className={`px-3 py-1 rounded-full text-xs font-medium flex items-center gap-1 border transition ${
                      inCol ? 'border-emerald-400/50 bg-emerald-500/15 text-emerald-300' : 'border-white/10 bg-white/[0.04] text-zinc-400 hover:text-white'
                    }`}
                  >
                    {inCol && <Check className="w-3 h-3" />}
                    <span>{c.name}</span>
                  </button>
                );
              })}
            </div>
          )}

          {/* Description & Genres */}
          {detail.description && <p className="text-xs sm:text-sm text-zinc-300 leading-relaxed">{detail.description}</p>}
          {detail.genres.length > 0 && (
            <div className="flex flex-wrap gap-1.5">
              {detail.genres.map((g) => (
                <span key={g} className="px-2.5 py-1 rounded-lg bg-white/[0.06] border border-white/10 text-[11px] text-zinc-300">
                  {findGenreLabel(g, lang)}
                </span>
              ))}
            </div>
          )}

          {/* Live Next Episode Countdown Banner */}
          {detail.media_kind !== 'Movie' && (
            <NextEpisodeCountdownBanner info={nextEpisode} lang={lang} />
          )}

          {/* Episodes Grid */}
          {detail.media_kind !== 'Movie' && (
            <div>
              <div className="flex items-center justify-between gap-2 mb-3">
                <h3 className="text-sm font-bold text-white">{t.episodes}</h3>
                {detail.media_kind === 'Series' && seasons.length > 1 && (
                  <select
                    value={selectedSeason}
                    onChange={(e) => setSelectedSeason(Number(e.target.value))}
                    className="bg-black border border-white/15 rounded-xl px-3 py-1 text-xs text-white outline-none"
                  >
                    {seasons.map((s) => (
                      <option key={s} value={s}>
                        {t.season} {s}
                      </option>
                    ))}
                  </select>
                )}
              </div>

              {loadingEps ? (
                <div className="flex items-center gap-2 text-xs text-zinc-400 py-4">
                  <Loader2 className="w-4 h-4 animate-spin" />
                  <span>{t.loading}</span>
                </div>
              ) : (
                <div className="grid grid-cols-3 sm:grid-cols-5 md:grid-cols-6 gap-2">
                  {visibleEpisodes.map((ep) => {
                    const watched = isEpisodeWatched(cid, ep.token);
                    const prog = resumeByEp.get(ep.token) || 0;
                    const dlTask = webDownloads.find((d) => d.id === `${cid}:${ep.token}`);
                    const dlActive = dlTask && (dlTask.phase === 'resolving' || dlTask.phase === 'downloading' || dlTask.phase === 'merging');
                    return (
                      <div
                        key={ep.token}
                        className={`relative rounded-xl border overflow-hidden transition ${
                          watched
                            ? 'bg-[var(--watched-bg)] border-[var(--watched-border)]'
                            : 'bg-white/[0.04] border-white/10 hover:border-white/30'
                        }`}
                      >
                        <button
                          onClick={() => handlePlay(ep.token)}
                          className="w-full px-3 py-3 text-center flex flex-col items-center gap-0.5"
                        >
                          <span className={`text-sm font-bold ${watched ? 'text-[var(--watched)]' : 'text-white'}`}>{ep.label}</span>
                          {ep.title && <span className="text-[10px] text-zinc-400 line-clamp-1">{ep.title}</span>}
                        </button>
                        <button
                          onClick={(e) => {
                            e.stopPropagation();
                            startWebDownload(detail, ep.token, defaultMode);
                          }}
                          title={t.download}
                          className="absolute top-1 start-1 p-0.5 text-zinc-400 hover:text-white"
                        >
                          {dlActive ? (
                            <Loader2 className="w-3.5 h-3.5 animate-spin text-white" />
                          ) : (
                            <Download className="w-3.5 h-3.5 opacity-70 hover:opacity-100" />
                          )}
                        </button>
                        <button
                          onClick={(e) => {
                            e.stopPropagation();
                            setEpisodeWatched(detail, ep.token, !watched, episodes, !watched);
                          }}
                          title={watched ? t.unmarkWatched : t.markWatched}
                          className="absolute top-1 end-1 p-0.5 text-zinc-400 hover:text-white"
                        >
                          {watched ? <CheckCircle2 className="w-3.5 h-3.5 text-[var(--watched)]" /> : <Circle className="w-3.5 h-3.5 opacity-50" />}
                        </button>
                        {dlActive && dlTask.percent > 0 && (
                          <div className="absolute inset-x-0 bottom-0 h-0.5 bg-white/15">
                            <div className="h-full bg-white" style={{ width: `${Math.min(100, dlTask.percent)}%` }} />
                          </div>
                        )}
                        {!dlActive && prog > 0 && !watched && (
                          <div className="absolute inset-x-0 bottom-0 h-0.5 bg-white/15">
                            <div className="h-full bg-[var(--progress)]" style={{ width: `${Math.max(5, prog * 100)}%` }} />
                          </div>
                        )}
                      </div>
                    );
                  })}
                </div>
              )}
            </div>
          )}

          {/* Watch Order / Related */}
          {franchise.length > 0 && (
            <div>
              <h3 className="text-sm font-bold text-white mb-2.5">{t.watchOrder}</h3>
              <div className="flex gap-2.5 overflow-x-auto no-scrollbar pb-1">
                {franchise.map((rel) => (
                  <button
                    key={`${rel.anilist_id}-${rel.relation_type}`}
                    onClick={() =>
                      openDetails({
                        anime_id: `${rel.anilist_id}::`,
                        anilist_id: rel.anilist_id,
                        miruro_id: '',
                        mal_id: '',
                        title: rel.title,
                        format: rel.format,
                        cover_url: rel.cover_url,
                        score: rel.score,
                        total_episodes: rel.total_episodes,
                        season_year: rel.season_year,
                        genres: [],
                        media_kind: rel.media_kind,
                      })
                    }
                    className="w-28 shrink-0 text-start group"
                  >
                    <div className="aspect-[2/3] rounded-xl overflow-hidden bg-zinc-900 border border-white/10 group-hover:border-white/30">
                      {rel.cover_url && <img src={rel.cover_url} alt={rel.title} className="w-full h-full object-cover" />}
                    </div>
                    <div className="text-[10px] text-zinc-400 mt-1">{rel.relation_type}</div>
                    <div className="text-xs font-semibold text-zinc-200 line-clamp-1">{rel.title}</div>
                  </button>
                ))}
              </div>
            </div>
          )}
        </div>
      </div>
    </div>
  );
};
